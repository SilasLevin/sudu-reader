package com.sudu.reader.core.ui.reader

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.sudu.reader.core.data.db.entity.BookEntity
import com.sudu.reader.core.data.prefs.ReaderPreferences
import com.sudu.reader.core.data.prefs.ReaderSettings
import com.sudu.reader.core.data.repository.BookRepository
import com.sudu.reader.core.engine.pagination.NativePaginator
import com.sudu.reader.core.engine.pagination.PaginationConfig
import com.sudu.reader.core.plugin.PluginHost
import com.sudu.reader.pluginapi.BookSource
import com.sudu.reader.pluginapi.ContentBlock
import com.sudu.reader.pluginapi.PageElement
import com.sudu.reader.pluginapi.ReaderImageDefaults
import com.sudu.reader.pluginapi.ReaderPage
import com.sudu.reader.pluginapi.ReaderSessionState
import com.sudu.reader.pluginapi.ReaderVisualSettings
import com.sudu.reader.pluginapi.ReadingPosition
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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

sealed class ReaderOpenError {
    data object BookNotFound : ReaderOpenError()
    data object FileMissing : ReaderOpenError()
    data class MissingFormatPlugin(val formatId: String) : ReaderOpenError()
    data class ParseFailed(val detail: String?) : ReaderOpenError()
}

data class ReaderCoreUiState(
    val isLoading: Boolean = true,
    val errorMessage: String? = null,
    val openError: ReaderOpenError? = null,
    val jumpHistory: List<ReadingPosition> = emptyList(),
    val session: ReaderSessionState = ReaderSessionState()
) {
    val canJumpBack: Boolean get() = jumpHistory.isNotEmpty()
}

sealed class ReaderToastMessage {
    data object FirstPage : ReaderToastMessage()
    data object LastPage : ReaderToastMessage()
    data class Text(val message: String) : ReaderToastMessage()
}

/**
 * Slimmed core reader ViewModel: handles book lifecycle, content transformers, pagination/caching,
 * navigation, and progress persistence. Bookmarks, search, comic zoom, and scroll mode live in plugins.
 */
class ReaderViewModel(
    private val bookId: Long,
    private val repository: BookRepository,
    val preferences: ReaderPreferences,
    private val pluginHost: PluginHost
) : ViewModel() {

    val settings: StateFlow<ReaderSettings> = preferences.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = ReaderSettings()
    )

    val visualSettings: StateFlow<ReaderVisualSettings> = settings
        .map { it.toVisualSettings() }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = ReaderVisualSettings()
        )

    private val _uiState = MutableStateFlow(ReaderCoreUiState())
    val uiState: StateFlow<ReaderCoreUiState> = _uiState.asStateFlow()

    val sessionState: StateFlow<ReaderSessionState> = _uiState
        .map { it.session }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = ReaderSessionState()
        )

    private val _toastMessages = MutableSharedFlow<ReaderToastMessage>(extraBufferCapacity = 4)
    val toastMessages: SharedFlow<ReaderToastMessage> = _toastMessages.asSharedFlow()

    private val paginator = NativePaginator()
    private var currentBookEntity: BookEntity? = null
    private var _bookSource: BookSource? = null
    val bookSource: BookSource? get() = _bookSource

    private var chapterPrefixSums: LongArray = longArrayOf(0L, 1L)
    private val blocksCache = LinkedHashMap<Int, List<ContentBlock>>(8, 0.75f, true)
    private val pagesCache = LinkedHashMap<Int, List<ReaderPage>>(8, 0.75f, true)
    private var lastPaginationConfig: PaginationConfig? = null

    private var saveProgressJob: Job? = null
    private var paginateJob: Job? = null
    private var prefetchJob: Job? = null

    init {
        openBook()
    }

    fun updateSystemStatus(clockText: String, batteryPercent: Int) {
        _uiState.update { st ->
            st.copy(session = st.session.copy(clockText = clockText, batteryPercent = batteryPercent))
        }
    }

    fun showToast(message: String) {
        _toastMessages.tryEmit(ReaderToastMessage.Text(message))
    }

    private fun openBook() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null, openError = null) }
            val book = repository.getBookById(bookId)
            if (book == null) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = "Book not found",
                        openError = ReaderOpenError.BookNotFound
                    )
                }
                return@launch
            }
            val file = File(book.filePath)
            if (!file.exists()) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        session = it.session.copy(book = book.toBookInfo()),
                        errorMessage = "Book file missing",
                        openError = ReaderOpenError.FileMissing
                    )
                }
                return@launch
            }
            if (pluginHost.formatRegistry.findById(book.format) == null) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        session = it.session.copy(book = book.toBookInfo()),
                        errorMessage = "No enabled format provider for '${book.format}'",
                        openError = ReaderOpenError.MissingFormatPlugin(book.format)
                    )
                }
                return@launch
            }

            val sourceResult = withContext(Dispatchers.IO) {
                runCatching { pluginHost.formatRegistry.openSource(book) }
            }

            val source = sourceResult.getOrNull()
            if (source == null || source.chapters.isEmpty()) {
                val detail = sourceResult.exceptionOrNull()?.message
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        session = it.session.copy(book = book.toBookInfo()),
                        errorMessage = detail ?: "Unable to parse book",
                        openError = ReaderOpenError.ParseFailed(detail)
                    )
                }
                return@launch
            }

            currentBookEntity = book
            _bookSource = source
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
                    session = st.session.copy(
                        book = book.toBookInfo(),
                        chapters = source.chapters,
                        currentChapterIndex = safeChapter,
                        currentChapterBlocks = initialBlocks,
                        anchorPosition = initialAnchor,
                        overallProgress = book.progress
                    )
                )
            }

            lastPaginationConfig?.let { cfg -> repaginateAroundCurrent(cfg) }
        }
    }

    fun updatePaginationConfig(config: PaginationConfig) {
        if (config == lastPaginationConfig) return
        lastPaginationConfig = config
        if (_bookSource == null) return
        repaginateAroundCurrent(config)
    }

    private fun repaginateAroundCurrent(config: PaginationConfig) {
        paginateJob?.cancel()
        paginateJob = viewModelScope.launch {
            pagesCache.clear()
            val s = _uiState.value.session
            val chapterIdx = s.currentChapterIndex
            val anchor = s.anchorPosition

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
        val source = _bookSource ?: return emptyList()
        val chapterMeta = source.chapters.getOrNull(chapterIndex) ?: return emptyList()
        val rawBlocks = source.loadChapterBlocks(chapterIndex)
        val bookInfo = currentBookEntity?.toBookInfo()
        val blocks = if (bookInfo != null) {
            pluginHost.applyContentTransformers(bookInfo, chapterMeta, rawBlocks)
        } else {
            rawBlocks
        }
        blocksCache[chapterIndex] = blocks
        if (blocksCache.size > 10) {
            val cur = _uiState.value.session.currentChapterIndex
            val oldest = blocksCache.keys.firstOrNull { abs(it - cur) > 2 }
            if (oldest != null) blocksCache.remove(oldest)
        }
        return blocks
    }

    private suspend fun paginateChapterCached(
        chapterIndex: Int,
        config: PaginationConfig
    ): List<ReaderPage> {
        pagesCache[chapterIndex]?.let { return it }
        val source = _bookSource ?: return emptyList()
        if (chapterIndex !in source.chapters.indices) return emptyList()

        val blocks = loadBlocksCached(chapterIndex)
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
            val cur = _uiState.value.session.currentChapterIndex
            val oldest = pagesCache.keys.firstOrNull { abs(it - cur) > 2 }
            if (oldest != null) pagesCache.remove(oldest)
        }
        return pages
    }

    private fun prefetchNeighbors(chapterIndex: Int, config: PaginationConfig) {
        val source = _bookSource ?: return
        prefetchJob?.cancel()
        prefetchJob = viewModelScope.launch {
            if (chapterIndex + 1 < source.chapters.size) paginateChapterCached(chapterIndex + 1, config)
            if (chapterIndex - 1 >= 0) paginateChapterCached(chapterIndex - 1, config)
            if (chapterIndex + 2 < source.chapters.size) paginateChapterCached(chapterIndex + 2, config)
            refreshNeighborPeeks()

            val snap = _uiState.value.session
            prefetchPageImages(snap.currentPage)
            prefetchPageImages(snap.nextPage)
            prefetchPageImages(snap.previousPage)

            val lookAheadNext = when {
                snap.currentPageIndex + 2 < snap.currentPages.size -> snap.currentPages.getOrNull(snap.currentPageIndex + 2)
                snap.currentPageIndex + 1 < snap.currentPages.size -> pagesCache[chapterIndex + 1]?.firstOrNull()
                else -> pagesCache[chapterIndex + 1]?.getOrNull(1) ?: pagesCache[chapterIndex + 2]?.firstOrNull()
            }
            prefetchPageImages(lookAheadNext)
        }
    }

    private suspend fun prefetchPageImages(page: ReaderPage?) {
        if (page == null) return
        val fullSlice = page.singleImageSlice
        if (fullSlice != null) {
            loadImage(
                fullSlice.entryPath,
                ReaderImageDefaults.COMIC_MAX_WIDTH_PX,
                ReaderImageDefaults.COMIC_MAX_HEIGHT_PX
            )
            return
        }
        for (element in page.elements) {
            if (element is PageElement.ImageSlice) {
                loadImage(
                    element.entryPath,
                    (element.widthPx * 1.6f).toInt().coerceAtLeast(320),
                    (element.heightPx * 1.6f).toInt().coerceAtLeast(320)
                )
            }
        }
    }

    private fun refreshNeighborPeeks() {
        val s = _uiState.value.session
        val prev = when {
            s.currentPageIndex > 0 -> s.currentPages.getOrNull(s.currentPageIndex - 1)
            s.currentChapterIndex > 0 -> pagesCache[s.currentChapterIndex - 1]?.lastOrNull()
            else -> null
        }
        val next = when {
            s.currentPageIndex + 1 < s.currentPages.size -> s.currentPages.getOrNull(s.currentPageIndex + 1)
            s.currentChapterIndex + 1 < s.chapters.size -> pagesCache[s.currentChapterIndex + 1]?.firstOrNull()
            else -> null
        }
        _uiState.update { it.copy(session = it.session.copy(previousPage = prev, nextPage = next)) }
    }

    fun goToNextPage() {
        val s = _uiState.value.session
        val cfg = lastPaginationConfig ?: return
        if (s.currentPageIndex + 1 < s.currentPages.size) {
            val cachedBlocks = blocksCache[s.currentChapterIndex]
            if (cachedBlocks != null) {
                commitPageStateSync(
                    chapterIndex = s.currentChapterIndex,
                    pageIndex = s.currentPageIndex + 1,
                    pages = s.currentPages,
                    blocks = cachedBlocks,
                    config = cfg,
                    saveProgress = true
                )
                prefetchNeighbors(s.currentChapterIndex, cfg)
            } else {
                viewModelScope.launch {
                    applyCurrentPageState(s.currentChapterIndex, s.currentPageIndex + 1, s.currentPages, cfg, saveProgress = true)
                    prefetchNeighbors(s.currentChapterIndex, cfg)
                }
            }
        } else if (s.currentChapterIndex + 1 < s.chapters.size) {
            val nextChapter = s.currentChapterIndex + 1
            val cachedPages = pagesCache[nextChapter]
            val cachedBlocks = blocksCache[nextChapter]
            if (cachedPages != null && cachedBlocks != null) {
                commitPageStateSync(
                    chapterIndex = nextChapter,
                    pageIndex = 0,
                    pages = cachedPages,
                    blocks = cachedBlocks,
                    config = cfg,
                    saveProgress = true
                )
                prefetchNeighbors(nextChapter, cfg)
            } else {
                viewModelScope.launch {
                    val pages = paginateChapterCached(nextChapter, cfg)
                    applyCurrentPageState(nextChapter, 0, pages, cfg, saveProgress = true)
                    prefetchNeighbors(nextChapter, cfg)
                }
            }
        } else {
            _toastMessages.tryEmit(ReaderToastMessage.LastPage)
        }
    }

    fun goToPreviousPage() {
        val s = _uiState.value.session
        val cfg = lastPaginationConfig ?: return
        if (s.currentPageIndex > 0) {
            val cachedBlocks = blocksCache[s.currentChapterIndex]
            if (cachedBlocks != null) {
                commitPageStateSync(
                    chapterIndex = s.currentChapterIndex,
                    pageIndex = s.currentPageIndex - 1,
                    pages = s.currentPages,
                    blocks = cachedBlocks,
                    config = cfg,
                    saveProgress = true
                )
                prefetchNeighbors(s.currentChapterIndex, cfg)
            } else {
                viewModelScope.launch {
                    applyCurrentPageState(s.currentChapterIndex, s.currentPageIndex - 1, s.currentPages, cfg, saveProgress = true)
                    prefetchNeighbors(s.currentChapterIndex, cfg)
                }
            }
        } else if (s.currentChapterIndex > 0) {
            val prevChapter = s.currentChapterIndex - 1
            val cachedPages = pagesCache[prevChapter]
            val cachedBlocks = blocksCache[prevChapter]
            if (cachedPages != null && cachedBlocks != null) {
                commitPageStateSync(
                    chapterIndex = prevChapter,
                    pageIndex = (cachedPages.lastIndex).coerceAtLeast(0),
                    pages = cachedPages,
                    blocks = cachedBlocks,
                    config = cfg,
                    saveProgress = true
                )
                prefetchNeighbors(prevChapter, cfg)
            } else {
                viewModelScope.launch {
                    val pages = paginateChapterCached(prevChapter, cfg)
                    applyCurrentPageState(prevChapter, (pages.lastIndex).coerceAtLeast(0), pages, cfg, saveProgress = true)
                    prefetchNeighbors(prevChapter, cfg)
                }
            }
        } else {
            _toastMessages.tryEmit(ReaderToastMessage.FirstPage)
        }
    }

    fun jumpToChapter(chapterIndex: Int) {
        val source = _bookSource ?: return
        val safeIdx = chapterIndex.coerceIn(0, source.chapters.lastIndex)
        jumpToPositionInternal(ReadingPosition(safeIdx, 0, 0), recordHistory = true)
    }

    fun jumpToPosition(position: ReadingPosition) {
        jumpToPositionInternal(position, recordHistory = true)
    }

    fun jumpBack() {
        val history = _uiState.value.jumpHistory
        val previous = history.lastOrNull() ?: return
        _uiState.update { it.copy(jumpHistory = history.dropLast(1)) }
        jumpToPositionInternal(previous, recordHistory = false)
    }

    private fun recordJumpOrigin(targetChapter: Int, targetBlock: Int) {
        val current = _uiState.value.session.anchorPosition
        val isSignificant = current.chapterIndex != targetChapter || abs(current.blockIndex - targetBlock) >= 2
        if (!isSignificant) return
        _uiState.update { st ->
            val updated = (st.jumpHistory + current).takeLast(MAX_JUMP_HISTORY)
            st.copy(jumpHistory = updated)
        }
    }

    private fun jumpToPositionInternal(position: ReadingPosition, recordHistory: Boolean) {
        val source = _bookSource ?: return
        val safeChapter = position.chapterIndex.coerceIn(0, source.chapters.lastIndex)
        if (recordHistory) {
            recordJumpOrigin(safeChapter, position.blockIndex)
        }
        viewModelScope.launch {
            val blocks = loadBlocksCached(safeChapter)
            val cfg = lastPaginationConfig
            if (cfg != null) {
                val pages = paginateChapterCached(safeChapter, cfg)
                val targetPage = NativePaginator.findPageForPosition(pages, position.blockIndex, position.charOffset)
                applyCurrentPageState(
                    chapterIndex = safeChapter,
                    pageIndex = targetPage,
                    pages = pages,
                    config = cfg,
                    saveProgress = true,
                    bumpScrollToken = true,
                    overrideAnchor = position.copy(chapterIndex = safeChapter)
                )
                prefetchNeighbors(safeChapter, cfg)
            } else {
                val progress = computeOverallProgress(safeChapter, 0f)
                _uiState.update { st ->
                    st.copy(
                        session = st.session.copy(
                            currentChapterIndex = safeChapter,
                            currentChapterBlocks = blocks,
                            anchorPosition = position.copy(chapterIndex = safeChapter),
                            overallProgress = progress,
                            scrollJumpToken = st.session.scrollJumpToken + 1
                        )
                    )
                }
                scheduleSaveProgress()
            }
        }
    }

    fun previewChapterForProgress(fraction: Float): Pair<Int, String>? {
        val chapters = _uiState.value.session.chapters
        if (chapters.isEmpty()) return null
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
        return targetChapter to chapters[targetChapter].title
    }

    fun computeProgressForPage(page: ReaderPage): Float {
        val intraFraction = if (page.totalPagesInChapter <= 1) {
            1f
        } else {
            page.pageIndexInChapter.toFloat() / (page.totalPagesInChapter - 1).toFloat()
        }
        return computeOverallProgress(page.chapterIndex, intraFraction)
    }

    fun jumpToOverallProgress(fraction: Float) {
        val chapters = _uiState.value.session.chapters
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
                val targetBlock = pages.getOrNull(pageIdx)?.startBlockIndex ?: 0
                recordJumpOrigin(targetChapter, targetBlock)
                applyCurrentPageState(targetChapter, pageIdx, pages, cfg, saveProgress = true, bumpScrollToken = true)
                prefetchNeighbors(targetChapter, cfg)
            } else {
                jumpToChapter(targetChapter)
            }
        }
    }

    fun reportScrollBlockVisible(firstVisibleBlockIndex: Int) {
        val s = _uiState.value.session
        val blocks = s.currentChapterBlocks
        if (blocks.isEmpty()) return
        val safeBlock = firstVisibleBlockIndex.coerceIn(0, blocks.lastIndex)
        val intraFraction = if (blocks.size <= 1) 1f else safeBlock.toFloat() / (blocks.size - 1).toFloat()
        val progress = computeOverallProgress(s.currentChapterIndex, intraFraction)
        val anchor = ReadingPosition(s.currentChapterIndex, safeBlock, 0)
        val pageIdx = if (s.currentPages.isNotEmpty()) {
            NativePaginator.findPageForPosition(s.currentPages, safeBlock, 0)
        } else {
            s.currentPageIndex
        }
        _uiState.update { st ->
            st.copy(
                session = st.session.copy(
                    anchorPosition = anchor,
                    currentPageIndex = pageIdx,
                    overallProgress = progress
                )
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
        bumpScrollToken: Boolean = false,
        overrideAnchor: ReadingPosition? = null
    ) {
        val blocks = loadBlocksCached(chapterIndex)
        commitPageStateSync(
            chapterIndex = chapterIndex,
            pageIndex = pageIndex,
            pages = pages,
            blocks = blocks,
            config = config,
            saveProgress = saveProgress,
            bumpScrollToken = bumpScrollToken,
            overrideAnchor = overrideAnchor
        )
    }

    private fun commitPageStateSync(
        chapterIndex: Int,
        pageIndex: Int,
        pages: List<ReaderPage>,
        blocks: List<ContentBlock>,
        config: PaginationConfig,
        saveProgress: Boolean,
        bumpScrollToken: Boolean = false,
        overrideAnchor: ReadingPosition? = null
    ) {
        val safePageIdx = pageIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
        val page = pages.getOrNull(safePageIdx)
        val anchor = overrideAnchor ?: if (page != null) {
            ReadingPosition(chapterIndex, page.startBlockIndex, page.startCharOffset)
        } else {
            ReadingPosition(chapterIndex, 0, 0)
        }
        val intraFraction = if (pages.size <= 1) 1f else safePageIdx.toFloat() / (pages.size - 1).toFloat()
        val progress = computeOverallProgress(chapterIndex, intraFraction)

        val prev = when {
            safePageIdx > 0 -> pages.getOrNull(safePageIdx - 1)
            chapterIndex > 0 -> pagesCache[chapterIndex - 1]?.lastOrNull()
            else -> null
        }
        val next = when {
            safePageIdx + 1 < pages.size -> pages.getOrNull(safePageIdx + 1)
            chapterIndex + 1 < _uiState.value.session.chapters.size -> pagesCache[chapterIndex + 1]?.firstOrNull()
            else -> null
        }

        _uiState.update { st ->
            st.copy(
                session = st.session.copy(
                    currentChapterIndex = chapterIndex,
                    currentPageIndex = safePageIdx,
                    currentPages = pages,
                    previousPage = prev,
                    nextPage = next,
                    currentChapterBlocks = blocks,
                    anchorPosition = anchor,
                    overallProgress = progress,
                    scrollJumpToken = if (bumpScrollToken) st.session.scrollJumpToken + 1 else st.session.scrollJumpToken
                )
            )
        }
        if (saveProgress) scheduleSaveProgress()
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
        viewModelScope.launch(NonCancellable) { persistProgressNow() }
    }

    private suspend fun persistProgressNow() {
        val s = _uiState.value.session
        val book = s.book ?: return
        repository.saveReadingProgress(
            bookId = book.id,
            chapterIndex = s.anchorPosition.chapterIndex,
            blockIndex = s.anchorPosition.blockIndex,
            charOffset = s.anchorPosition.charOffset,
            progress = s.overallProgress,
            totalChapters = s.chapters.size.coerceAtLeast(1)
        )
    }

    fun getCachedImage(entryPath: String, maxWidthPx: Int, maxHeightPx: Int): Bitmap? {
        return _bookSource?.getCachedImageBitmap(entryPath, maxWidthPx, maxHeightPx)
    }

    suspend fun loadImage(entryPath: String, maxWidthPx: Int, maxHeightPx: Int): Bitmap? {
        return _bookSource?.loadImageBitmap(entryPath, maxWidthPx, maxHeightPx)
    }

    fun updatePreference(block: suspend ReaderPreferences.() -> Unit) {
        viewModelScope.launch { preferences.block() }
    }

    override fun onCleared() {
        super.onCleared()
        _bookSource?.close()
        _bookSource = null
    }

    companion object {
        private const val MAX_JUMP_HISTORY = 20

        fun factory(
            bookId: Long,
            repository: BookRepository,
            preferences: ReaderPreferences,
            pluginHost: PluginHost
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return ReaderViewModel(bookId, repository, preferences, pluginHost) as T
            }
        }
    }
}
