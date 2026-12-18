package com.sudu.reader.ui.reader

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.sudu.reader.data.db.entity.BookEntity
import com.sudu.reader.data.db.entity.BookmarkEntity
import com.sudu.reader.data.prefs.PageTurnAnimation
import com.sudu.reader.data.prefs.ReaderFontFamily
import com.sudu.reader.data.prefs.ReaderPreferences
import com.sudu.reader.data.prefs.ReaderSettings
import com.sudu.reader.data.prefs.ReaderThemeId
import com.sudu.reader.data.prefs.ReadingMode
import com.sudu.reader.data.repository.BookRepository
import com.sudu.reader.engine.BookSource
import com.sudu.reader.engine.epub.EpubBookSource
import com.sudu.reader.engine.model.BookFormat
import com.sudu.reader.engine.model.ChapterMeta
import com.sudu.reader.engine.model.ContentBlock
import com.sudu.reader.engine.model.PageElement
import com.sudu.reader.engine.model.ReaderPage
import com.sudu.reader.engine.model.ReadingPosition
import com.sudu.reader.engine.model.SearchHit
import com.sudu.reader.engine.pagination.NativePaginator
import com.sudu.reader.engine.pagination.PaginationConfig
import com.sudu.reader.engine.search.BookSearcher
import com.sudu.reader.engine.txt.TxtBookSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class ReaderUiState(
    val isLoading: Boolean = true,
    val errorMessage: String? = null,
    val book: BookEntity? = null,
    val chapters: List<ChapterMeta> = emptyList(),
    val currentChapterIndex: Int = 0,
    val currentPageIndex: Int = 0,
    val currentPages: List<ReaderPage> = emptyList(),
    val previousPage: ReaderPage? = null,
    val nextPage: ReaderPage? = null,
    val currentChapterBlocks: List<ContentBlock> = emptyList(),
    val anchorPosition: ReadingPosition = ReadingPosition(),
    val overallProgress: Float = 0f,
    val bookmarks: List<BookmarkEntity> = emptyList(),
    val isCurrentPositionBookmarked: Boolean = false,
    val searchQuery: String = "",
    val searchResults: List<SearchHit> = emptyList(),
    val isSearching: Boolean = false,
    val scrollJumpToken: Int = 0
) {
    val currentPage: ReaderPage?
        get() = currentPages.getOrNull(currentPageIndex)

    val currentChapterTitle: String
        get() = chapters.getOrNull(currentChapterIndex)?.title ?: book?.title.orEmpty()
}

enum class ReaderToastEvent {
    FIRST_PAGE,
    LAST_PAGE,
    BOOKMARK_ADDED,
    BOOKMARK_REMOVED
}

class ReaderViewModel(
    private val bookId: Long,
    private val repository: BookRepository,
    private val preferences: ReaderPreferences
) : ViewModel() {

    val settings: StateFlow<ReaderSettings> = preferences.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = ReaderSettings()
    )

    private val _uiState = MutableStateFlow(ReaderUiState())
    val uiState: StateFlow<ReaderUiState> = _uiState.asStateFlow()

    private val _toastEvents = MutableSharedFlow<ReaderToastEvent>(extraBufferCapacity = 4)
    val toastEvents: SharedFlow<ReaderToastEvent> = _toastEvents.asSharedFlow()

    private val paginator = NativePaginator()
    private var bookSource: BookSource? = null
    private var chapterPrefixSums: LongArray = longArrayOf(0L, 1L)

    private val blocksCache = LinkedHashMap<Int, List<ContentBlock>>(8, 0.75f, true)
    private val pagesCache = LinkedHashMap<Int, List<ReaderPage>>(8, 0.75f, true)
    private var lastPaginationConfig: PaginationConfig? = null

    private var saveProgressJob: Job? = null
    private var searchJob: Job? = null
    private var paginateJob: Job? = null

    init {
        openBook()
        observeBookmarks()
    }

    private fun observeBookmarks() {
        viewModelScope.launch {
            repository.observeBookmarks(bookId).collect { list ->
                _uiState.update { st ->
                    st.copy(
                        bookmarks = list,
                        isCurrentPositionBookmarked = findMatchingBookmark(list, st) != null
                    )
                }
            }
        }
    }

    private fun openBook() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            val book = repository.getBookById(bookId)
            if (book == null) {
                _uiState.update { it.copy(isLoading = false, errorMessage = "Book not found") }
                return@launch
            }
            val file = File(book.filePath)
            if (!file.exists()) {
                _uiState.update { it.copy(isLoading = false, errorMessage = "Book file missing") }
                return@launch
            }

            val sourceResult = withContext(Dispatchers.IO) {
                runCatching {
                    when (BookFormat.fromStorage(book.format)) {
                        BookFormat.EPUB -> EpubBookSource.open(file)
                        BookFormat.TXT -> TxtBookSource.open(file, book.encoding)
                    }
                }
            }

            val source = sourceResult.getOrNull()
            if (source == null || source.chapters.isEmpty()) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        book = book,
                        errorMessage = sourceResult.exceptionOrNull()?.message ?: "Unable to parse book"
                    )
                }
                return@launch
            }

            bookSource = source
            chapterPrefixSums = source.chapterWeightPrefixSums()

            val safeChapter = book.currentChapterIndex.coerceIn(0, source.chapters.lastIndex)
            val initialAnchor = ReadingPosition(
                chapterIndex = safeChapter,
                blockIndex = book.currentBlockIndex.coerceAtLeast(0),
                charOffset = book.currentCharOffset.coerceAtLeast(0)
            )

            val initialBlocks = loadBlocksCached(safeChapter)
            _uiState.update { st ->
                st.copy(
                    isLoading = false,
                    book = book,
                    chapters = source.chapters,
                    currentChapterIndex = safeChapter,
                    currentChapterBlocks = initialBlocks,
                    anchorPosition = initialAnchor,
                    overallProgress = book.progress,
                    isCurrentPositionBookmarked = findMatchingBookmark(st.bookmarks, safeChapter, initialAnchor) != null
                )
            }

            lastPaginationConfig?.let { cfg ->
                repaginateAroundCurrent(cfg)
            }
        }
    }

    fun updatePaginationConfig(config: PaginationConfig) {
        if (config == lastPaginationConfig) return
        lastPaginationConfig = config
        if (bookSource == null) return
        repaginateAroundCurrent(config)
    }

    private fun repaginateAroundCurrent(config: PaginationConfig) {
        paginateJob?.cancel()
        paginateJob = viewModelScope.launch {
            pagesCache.clear()
            val state = _uiState.value
            val chapterIdx = state.currentChapterIndex
            val anchor = state.anchorPosition

            val pages = paginateChapterCached(chapterIdx, config)
            val targetPageIdx = NativePaginator.findPageForPosition(
                pages = pages,
                blockIndex = anchor.blockIndex,
                charOffset = anchor.charOffset
            )
            applyCurrentPageState(chapterIdx, targetPageIdx, pages, config, saveProgress = false)
            prefetchNeighbors(chapterIdx, config)
        }
    }

    private suspend fun loadBlocksCached(chapterIndex: Int): List<ContentBlock> {
        blocksCache[chapterIndex]?.let { return it }
        val source = bookSource ?: return emptyList()
        val blocks = source.loadChapterBlocks(chapterIndex)
        blocksCache[chapterIndex] = blocks
        if (blocksCache.size > 10) {
            val oldest = blocksCache.keys.firstOrNull { kotlin.math.abs(it - _uiState.value.currentChapterIndex) > 2 }
            if (oldest != null) blocksCache.remove(oldest)
        }
        return blocks
    }

    private suspend fun paginateChapterCached(
        chapterIndex: Int,
        config: PaginationConfig
    ): List<ReaderPage> {
        pagesCache[chapterIndex]?.let { return it }
        val source = bookSource ?: return emptyList()
        if (chapterIndex !in source.chapters.indices) return emptyList()

        val blocks = loadBlocksCached(chapterIndex)

        // Pre-fetch image bounds on Dispatchers.IO so pagination itself is non-blocking
        val imageDims = mutableMapOf<String, Pair<Int, Int>>()
        for (block in blocks) {
            if (block is ContentBlock.Image && !imageDims.containsKey(block.entryPath)) {
                source.getImageDimensions(block.entryPath)?.let { dims ->
                    imageDims[block.entryPath] = dims
                }
            }
        }

        val pages = withContext(Dispatchers.Default) {
            paginator.paginateChapter(
                chapterIndex = chapterIndex,
                blocks = blocks,
                config = config,
                imageDimensionsProvider = { path -> imageDims[path] }
            )
        }
        pagesCache[chapterIndex] = pages
        if (pagesCache.size > 8) {
            val oldest = pagesCache.keys.firstOrNull { kotlin.math.abs(it - _uiState.value.currentChapterIndex) > 2 }
            if (oldest != null) pagesCache.remove(oldest)
        }
        return pages
    }

    private fun prefetchNeighbors(chapterIndex: Int, config: PaginationConfig) {
        val source = bookSource ?: return
        viewModelScope.launch {
            if (chapterIndex + 1 < source.chapters.size) {
                paginateChapterCached(chapterIndex + 1, config)
            }
            if (chapterIndex - 1 >= 0) {
                paginateChapterCached(chapterIndex - 1, config)
            }
            refreshNeighborPeeks()
        }
    }

    private fun refreshNeighborPeeks() {
        val st = _uiState.value
        val prev = when {
            st.currentPageIndex > 0 -> st.currentPages.getOrNull(st.currentPageIndex - 1)
            st.currentChapterIndex > 0 -> pagesCache[st.currentChapterIndex - 1]?.lastOrNull()
            else -> null
        }
        val next = when {
            st.currentPageIndex + 1 < st.currentPages.size -> st.currentPages.getOrNull(st.currentPageIndex + 1)
            st.currentChapterIndex + 1 < st.chapters.size -> pagesCache[st.currentChapterIndex + 1]?.firstOrNull()
            else -> null
        }
        _uiState.update { it.copy(previousPage = prev, nextPage = next) }
    }

    fun goToNextPage() {
        val st = _uiState.value
        val cfg = lastPaginationConfig ?: return
        if (st.currentPageIndex + 1 < st.currentPages.size) {
            viewModelScope.launch {
                applyCurrentPageState(
                    chapterIndex = st.currentChapterIndex,
                    pageIndex = st.currentPageIndex + 1,
                    pages = st.currentPages,
                    config = cfg,
                    saveProgress = true
                )
            }
        } else if (st.currentChapterIndex + 1 < st.chapters.size) {
            val nextChapter = st.currentChapterIndex + 1
            viewModelScope.launch {
                val pages = paginateChapterCached(nextChapter, cfg)
                applyCurrentPageState(nextChapter, 0, pages, cfg, saveProgress = true)
                prefetchNeighbors(nextChapter, cfg)
            }
        } else {
            _toastEvents.tryEmit(ReaderToastEvent.LAST_PAGE)
        }
    }

    fun goToPreviousPage() {
        val st = _uiState.value
        val cfg = lastPaginationConfig ?: return
        if (st.currentPageIndex > 0) {
            viewModelScope.launch {
                applyCurrentPageState(
                    chapterIndex = st.currentChapterIndex,
                    pageIndex = st.currentPageIndex - 1,
                    pages = st.currentPages,
                    config = cfg,
                    saveProgress = true
                )
            }
        } else if (st.currentChapterIndex > 0) {
            val prevChapter = st.currentChapterIndex - 1
            viewModelScope.launch {
                val pages = paginateChapterCached(prevChapter, cfg)
                applyCurrentPageState(
                    chapterIndex = prevChapter,
                    pageIndex = (pages.lastIndex).coerceAtLeast(0),
                    pages = pages,
                    config = cfg,
                    saveProgress = true
                )
                prefetchNeighbors(prevChapter, cfg)
            }
        } else {
            _toastEvents.tryEmit(ReaderToastEvent.FIRST_PAGE)
        }
    }

    fun jumpToChapter(chapterIndex: Int) {
        val source = bookSource ?: return
        val safeIdx = chapterIndex.coerceIn(0, source.chapters.lastIndex)
        jumpToPosition(ReadingPosition(safeIdx, 0, 0))
    }

    fun jumpToPosition(position: ReadingPosition) {
        val source = bookSource ?: return
        val safeChapter = position.chapterIndex.coerceIn(0, source.chapters.lastIndex)
        viewModelScope.launch {
            val blocks = loadBlocksCached(safeChapter)
            val cfg = lastPaginationConfig
            if (cfg != null) {
                val pages = paginateChapterCached(safeChapter, cfg)
                val targetPage = NativePaginator.findPageForPosition(pages, position.blockIndex, position.charOffset)
                applyCurrentPageState(safeChapter, targetPage, pages, cfg, saveProgress = true, bumpScrollToken = true)
                prefetchNeighbors(safeChapter, cfg)
            } else {
                val progress = computeOverallProgress(safeChapter, 0f)
                _uiState.update { st ->
                    st.copy(
                        currentChapterIndex = safeChapter,
                        currentChapterBlocks = blocks,
                        anchorPosition = position.copy(chapterIndex = safeChapter),
                        overallProgress = progress,
                        scrollJumpToken = st.scrollJumpToken + 1,
                        isCurrentPositionBookmarked = findMatchingBookmark(
                            st.bookmarks,
                            safeChapter,
                            position.copy(chapterIndex = safeChapter)
                        ) != null
                    )
                }
                scheduleSaveProgress()
            }
        }
    }

    fun jumpToOverallProgress(fraction: Float) {
        val chapters = _uiState.value.chapters
        if (chapters.isEmpty()) return
        val clamped = fraction.coerceIn(0f, 1f)
        val totalWeight = chapterPrefixSums.last().coerceAtLeast(1L)
        val targetWeight = (clamped * totalWeight).toLong()

        var targetChapter = 0
        for (i in chapters.indices) {
            if (chapterPrefixSums[i + 1] >= targetWeight) {
                targetChapter = i
                break
            }
            targetChapter = i
        }
        val chapterStart = chapterPrefixSums[targetChapter]
        val chapterLen = (chapterPrefixSums[targetChapter + 1] - chapterStart).coerceAtLeast(1L)
        val intraFraction = ((targetWeight - chapterStart).toFloat() / chapterLen.toFloat()).coerceIn(0f, 1f)

        viewModelScope.launch {
            val cfg = lastPaginationConfig
            if (cfg != null) {
                val pages = paginateChapterCached(targetChapter, cfg)
                val pageIdx = ((pages.size - 1) * intraFraction).toInt().coerceIn(0, (pages.size - 1).coerceAtLeast(0))
                applyCurrentPageState(targetChapter, pageIdx, pages, cfg, saveProgress = true, bumpScrollToken = true)
                prefetchNeighbors(targetChapter, cfg)
            } else {
                jumpToChapter(targetChapter)
            }
        }
    }

    /** Called by VerticalScrollReaderView as the user scrolls through blocks in the current chapter. */
    fun onVerticalScrollPositionChanged(firstVisibleBlockIndex: Int) {
        val st = _uiState.value
        val blocks = st.currentChapterBlocks
        if (blocks.isEmpty()) return
        val safeBlock = firstVisibleBlockIndex.coerceIn(0, blocks.lastIndex)
        val intraFraction = if (blocks.size <= 1) 1f else safeBlock.toFloat() / (blocks.size - 1).toFloat()
        val progress = computeOverallProgress(st.currentChapterIndex, intraFraction)
        val anchor = ReadingPosition(st.currentChapterIndex, safeBlock, 0)
        val pageIdx = if (st.currentPages.isNotEmpty()) {
            NativePaginator.findPageForPosition(st.currentPages, safeBlock, 0)
        } else {
            st.currentPageIndex
        }
        _uiState.update {
            it.copy(
                anchorPosition = anchor,
                currentPageIndex = pageIdx,
                overallProgress = progress,
                isCurrentPositionBookmarked = findMatchingBookmark(it.bookmarks, st.currentChapterIndex, anchor) != null
            )
        }
        scheduleSaveProgress()
    }

    private suspend fun applyCurrentPageState(
        chapterIndex: Int,
        pageIndex: Int,
        pages: List<ReaderPage>,
        config: PaginationConfig,
        saveProgress: Boolean,
        bumpScrollToken: Boolean = false
    ) {
        val safePageIdx = pageIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
        val page = pages.getOrNull(safePageIdx)
        val blocks = loadBlocksCached(chapterIndex)
        val anchor = if (page != null) {
            ReadingPosition(chapterIndex, page.startBlockIndex, page.startCharOffset)
        } else {
            ReadingPosition(chapterIndex, 0, 0)
        }
        val intraFraction = if (pages.size <= 1) {
            1f
        } else {
            safePageIdx.toFloat() / (pages.size - 1).toFloat()
        }
        val progress = computeOverallProgress(chapterIndex, intraFraction)

        val prev = when {
            safePageIdx > 0 -> pages.getOrNull(safePageIdx - 1)
            chapterIndex > 0 -> pagesCache[chapterIndex - 1]?.lastOrNull()
            else -> null
        }
        val next = when {
            safePageIdx + 1 < pages.size -> pages.getOrNull(safePageIdx + 1)
            chapterIndex + 1 < _uiState.value.chapters.size -> pagesCache[chapterIndex + 1]?.firstOrNull()
            else -> null
        }

        _uiState.update { st ->
            st.copy(
                currentChapterIndex = chapterIndex,
                currentPageIndex = safePageIdx,
                currentPages = pages,
                previousPage = prev,
                nextPage = next,
                currentChapterBlocks = blocks,
                anchorPosition = anchor,
                overallProgress = progress,
                scrollJumpToken = if (bumpScrollToken) st.scrollJumpToken + 1 else st.scrollJumpToken,
                isCurrentPositionBookmarked = findMatchingBookmark(st.bookmarks, chapterIndex, anchor) != null
            )
        }
        if (saveProgress) {
            scheduleSaveProgress()
        }
        // Keep config referenced to avoid unused warnings
        if (lastPaginationConfig == null) lastPaginationConfig = config
    }

    private fun computeOverallProgress(chapterIndex: Int, intraChapterFraction: Float): Float {
        if (chapterPrefixSums.size <= 1) return 0f
        val safeIdx = chapterIndex.coerceIn(0, chapterPrefixSums.size - 2)
        val total = chapterPrefixSums.last().coerceAtLeast(1L).toFloat()
        val start = chapterPrefixSums[safeIdx].toFloat()
        val weight = (chapterPrefixSums[safeIdx + 1] - chapterPrefixSums[safeIdx]).coerceAtLeast(1L).toFloat()
        return ((start + weight * intraChapterFraction.coerceIn(0f, 1f)) / total).coerceIn(0f, 1f)
    }

    private fun scheduleSaveProgress() {
        saveProgressJob?.cancel()
        saveProgressJob = viewModelScope.launch {
            delay(400)
            persistProgressNow()
        }
    }

    fun saveProgressImmediately() {
        viewModelScope.launch(NonCancellable) {
            persistProgressNow()
        }
    }

    private suspend fun persistProgressNow() {
        val st = _uiState.value
        val book = st.book ?: return
        repository.saveReadingProgress(
            bookId = book.id,
            chapterIndex = st.anchorPosition.chapterIndex,
            blockIndex = st.anchorPosition.blockIndex,
            charOffset = st.anchorPosition.charOffset,
            progress = st.overallProgress,
            totalChapters = st.chapters.size.coerceAtLeast(1)
        )
    }

    fun toggleCurrentBookmark() {
        val st = _uiState.value
        val existing = findMatchingBookmark(st.bookmarks, st)
        viewModelScope.launch {
            if (existing != null) {
                repository.deleteBookmark(existing.id)
                _toastEvents.emit(ReaderToastEvent.BOOKMARK_REMOVED)
            } else {
                val snippet = extractCurrentSnippet(st)
                repository.addBookmark(
                    BookmarkEntity(
                        bookId = bookId,
                        chapterIndex = st.anchorPosition.chapterIndex,
                        chapterTitle = st.currentChapterTitle,
                        blockIndex = st.anchorPosition.blockIndex,
                        charOffset = st.anchorPosition.charOffset,
                        snippet = snippet,
                        progress = st.overallProgress
                    )
                )
                _toastEvents.emit(ReaderToastEvent.BOOKMARK_ADDED)
            }
        }
    }

    fun deleteBookmark(bookmarkId: Long) {
        viewModelScope.launch { repository.deleteBookmark(bookmarkId) }
    }

    private fun extractCurrentSnippet(st: ReaderUiState): String {
        val page = st.currentPage
        if (page != null) {
            val textSlice = page.elements.filterIsInstance<PageElement.TextSlice>()
                .firstOrNull { it.text.isNotBlank() }
            if (textSlice != null) {
                return textSlice.text.replace('\n', ' ').trim().take(72)
            }
            if (page.isFullImagePage) return "[图片]"
        }
        val block = st.currentChapterBlocks.getOrNull(st.anchorPosition.blockIndex)
        return when (block) {
            is ContentBlock.Heading -> block.text.take(72)
            is ContentBlock.Paragraph -> block.text.take(72)
            is ContentBlock.Quote -> block.text.take(72)
            is ContentBlock.Image -> "[图片]"
            else -> st.currentChapterTitle
        }
    }

    private fun findMatchingBookmark(
        bookmarks: List<BookmarkEntity>,
        state: ReaderUiState
    ): BookmarkEntity? {
        val page = state.currentPage
        if (page != null && settings.value.readingMode == ReadingMode.PAGINATED) {
            return bookmarks.firstOrNull { bm ->
                bm.chapterIndex == page.chapterIndex &&
                    (bm.blockIndex > page.startBlockIndex ||
                        (bm.blockIndex == page.startBlockIndex && bm.charOffset >= page.startCharOffset)) &&
                    (bm.blockIndex < page.endBlockIndex ||
                        (bm.blockIndex == page.endBlockIndex && bm.charOffset <= page.endCharOffset))
            }
        }
        return findMatchingBookmark(bookmarks, state.currentChapterIndex, state.anchorPosition)
    }

    private fun findMatchingBookmark(
        bookmarks: List<BookmarkEntity>,
        chapterIndex: Int,
        anchor: ReadingPosition
    ): BookmarkEntity? {
        return bookmarks.firstOrNull {
            it.chapterIndex == chapterIndex && it.blockIndex == anchor.blockIndex
        }
    }

    fun performSearch(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
        searchJob?.cancel()
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            _uiState.update { it.copy(searchResults = emptyList(), isSearching = false) }
            return
        }
        val source = bookSource ?: return
        searchJob = viewModelScope.launch {
            _uiState.update { it.copy(isSearching = true) }
            val hits = BookSearcher.search(source, trimmed)
            _uiState.update { it.copy(searchResults = hits, isSearching = false) }
        }
    }

    suspend fun loadImage(entryPath: String, maxWidthPx: Int, maxHeightPx: Int): Bitmap? {
        return bookSource?.loadImageBitmap(entryPath, maxWidthPx, maxHeightPx)
    }

    // Preference shortcuts
    fun setTheme(theme: ReaderThemeId) = viewModelScope.launch { preferences.updateReaderTheme(theme) }
    fun setFontSize(sp: Float) = viewModelScope.launch { preferences.updateFontSize(sp) }
    fun setLineHeight(mult: Float) = viewModelScope.launch { preferences.updateLineHeight(mult) }
    fun setParagraphSpacing(dp: Float) = viewModelScope.launch { preferences.updateParagraphSpacing(dp) }
    fun setHorizontalMargin(dp: Float) = viewModelScope.launch { preferences.updateHorizontalMargin(dp) }
    fun setFirstLineIndent(enabled: Boolean) = viewModelScope.launch { preferences.updateFirstLineIndent(enabled) }
    fun setFontFamily(family: ReaderFontFamily) = viewModelScope.launch { preferences.updateFontFamily(family) }
    fun setReadingMode(mode: ReadingMode) = viewModelScope.launch { preferences.updateReadingMode(mode) }
    fun setPageTurnAnimation(anim: PageTurnAnimation) = viewModelScope.launch { preferences.updatePageTurnAnimation(anim) }
    fun setVolumeKeyPageTurn(enabled: Boolean) = viewModelScope.launch { preferences.updateVolumeKeyPageTurn(enabled) }
    fun setKeepScreenOn(enabled: Boolean) = viewModelScope.launch { preferences.updateKeepScreenOn(enabled) }
    fun setFollowSystemBrightness(follow: Boolean) = viewModelScope.launch { preferences.updateFollowSystemBrightness(follow) }
    fun setCustomBrightness(value: Float) = viewModelScope.launch { preferences.updateCustomBrightness(value) }

    override fun onCleared() {
        super.onCleared()
        bookSource?.close()
        bookSource = null
    }

    companion object {
        fun factory(
            bookId: Long,
            repository: BookRepository,
            preferences: ReaderPreferences
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return ReaderViewModel(bookId, repository, preferences) as T
            }
        }
    }
}
