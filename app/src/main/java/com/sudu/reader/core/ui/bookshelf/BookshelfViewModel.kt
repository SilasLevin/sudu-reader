package com.sudu.reader.core.ui.bookshelf

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.sudu.reader.core.data.db.entity.BookEntity
import com.sudu.reader.core.data.db.entity.ShelfGroupEntity
import com.sudu.reader.core.data.importer.ImportSummary
import com.sudu.reader.core.data.importer.StarterBookSeeder
import com.sudu.reader.core.data.importer.StarterSeedingStatus
import com.sudu.reader.core.data.prefs.BookshelfSort
import com.sudu.reader.core.data.prefs.BookshelfViewMode
import com.sudu.reader.core.data.prefs.ReaderPreferences
import com.sudu.reader.core.data.repository.BookRepository
import com.sudu.reader.pluginapi.BookInfo
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed class GroupFilter {
    data object All : GroupFilter()
    data object Ungrouped : GroupFilter()
    data class Custom(val groupId: Long) : GroupFilter()
}

data class BookshelfUiState(
    val books: List<BookEntity> = emptyList(),
    val totalBookCount: Int = 0,
    val ungroupedCount: Int = 0,
    val groupBookCounts: Map<Long, Int> = emptyMap(),
    val groups: List<ShelfGroupEntity> = emptyList(),
    val selectedFilter: GroupFilter = GroupFilter.All,
    val searchQuery: String = "",
    val sort: BookshelfSort = BookshelfSort.RECENT,
    val viewMode: BookshelfViewMode = BookshelfViewMode.GRID,
    val isSelectionMode: Boolean = false,
    val selectedBookIds: Set<Long> = emptySet(),
    val isImporting: Boolean = false,
    val isInitializing: Boolean = true
)

sealed class BookshelfEvent {
    data class ImportFinished(val summary: ImportSummary) : BookshelfEvent()
    data class Message(val text: String) : BookshelfEvent()
}

private data class ShelfAuxState(
    val query: String,
    val importing: Boolean,
    val seedingStatus: StarterSeedingStatus,
    val selectionMode: Boolean,
    val selectedIds: Set<Long>
)

class BookshelfViewModel(
    private val repository: BookRepository,
    private val preferences: ReaderPreferences,
    private val starterBookSeeder: StarterBookSeeder
) : ViewModel() {

    private val selectedFilter = MutableStateFlow<GroupFilter>(GroupFilter.All)
    private val searchQuery = MutableStateFlow("")
    private val isImporting = MutableStateFlow(false)
    private val isSelectionMode = MutableStateFlow(false)
    private val selectedBookIds = MutableStateFlow<Set<Long>>(emptySet())

    private val _events = MutableSharedFlow<BookshelfEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<BookshelfEvent> = _events.asSharedFlow()

    init {
        viewModelScope.launch {
            starterBookSeeder.seedIfNeeded()
        }
    }

    val allBookInfos: StateFlow<List<BookInfo>> = repository.observeAllBooks()
        .map { list -> list.map { it.toBookInfo() } }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    private val auxState = combine(
        searchQuery,
        isImporting,
        starterBookSeeder.seedingStatus,
        isSelectionMode,
        selectedBookIds
    ) { q, imp, status, selMode, selIds ->
        ShelfAuxState(q, imp, status, selMode, selIds)
    }

    val uiState: StateFlow<BookshelfUiState> = combine(
        repository.observeAllBooks(),
        repository.observeAllGroups(),
        preferences.settingsFlow,
        selectedFilter,
        auxState
    ) { allBooks, groups, settings, filter, aux ->
        val (query, importing, seedingStatus, selectionMode, rawSelectedIds) = aux
        if (seedingStatus is StarterSeedingStatus.Seeded && allBooks.any { it.id == seedingStatus.bookId }) {
            starterBookSeeder.acknowledgeSeededBookObserved()
        }
        val waitingForSeededBook = when (seedingStatus) {
            StarterSeedingStatus.Running -> allBooks.isEmpty()
            is StarterSeedingStatus.Seeded -> allBooks.isEmpty()
            StarterSeedingStatus.Completed -> false
        }

        val allIds = allBooks.mapTo(HashSet(allBooks.size)) { it.id }
        val activeSelectedIds = if (selectionMode) rawSelectedIds.filterTo(LinkedHashSet()) { it in allIds } else emptySet()

        var ungroupedCount = 0
        val groupCounts = HashMap<Long, Int>()
        for (book in allBooks) {
            val gid = book.groupId
            if (gid == null) {
                ungroupedCount++
            } else {
                groupCounts[gid] = (groupCounts[gid] ?: 0) + 1
            }
        }

        val trimmedQuery = query.trim()

        val filtered = allBooks.filter { book ->
            val groupMatch = when (filter) {
                GroupFilter.All -> true
                GroupFilter.Ungrouped -> book.groupId == null
                is GroupFilter.Custom -> book.groupId == filter.groupId
            }
            val queryMatch = if (trimmedQuery.isEmpty()) {
                true
            } else {
                book.title.contains(trimmedQuery, ignoreCase = true) ||
                    book.author.contains(trimmedQuery, ignoreCase = true)
            }
            groupMatch && queryMatch
        }

        val sorted = when (settings.bookshelfSort) {
            BookshelfSort.RECENT -> filtered.sortedByDescending {
                if (it.lastReadAt > 0L) it.lastReadAt else it.addedAt
            }
            BookshelfSort.ADDED -> filtered.sortedByDescending { it.addedAt }
            BookshelfSort.TITLE -> filtered.sortedBy { it.title.lowercase() }
            BookshelfSort.PROGRESS -> filtered.sortedWith(
                compareByDescending<BookEntity> { it.progress }
                    .thenByDescending { if (it.lastReadAt > 0L) it.lastReadAt else it.addedAt }
            )
        }

        BookshelfUiState(
            books = sorted,
            totalBookCount = allBooks.size,
            ungroupedCount = ungroupedCount,
            groupBookCounts = groupCounts,
            groups = groups,
            selectedFilter = filter,
            searchQuery = query,
            sort = settings.bookshelfSort,
            viewMode = settings.bookshelfViewMode,
            isSelectionMode = selectionMode && allBooks.isNotEmpty(),
            selectedBookIds = activeSelectedIds,
            isImporting = importing,
            isInitializing = waitingForSeededBook
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = BookshelfUiState()
    )

    fun selectFilter(filter: GroupFilter) {
        selectedFilter.value = filter
    }

    fun updateSearchQuery(query: String) {
        searchQuery.value = query
    }

    fun enterSelectionMode(initialBookId: Long? = null) {
        isSelectionMode.value = true
        selectedBookIds.value = if (initialBookId != null) setOf(initialBookId) else emptySet()
    }

    fun toggleBookSelection(bookId: Long) {
        if (!isSelectionMode.value) return
        val next = selectedBookIds.value.toMutableSet()
        if (!next.add(bookId)) {
            next.remove(bookId)
        }
        selectedBookIds.value = next
    }

    fun toggleSelectAllVisible() {
        val visibleIds = uiState.value.books.map { it.id }.toSet()
        if (visibleIds.isEmpty()) return
        val current = selectedBookIds.value
        selectedBookIds.value = if (visibleIds.all { it in current }) {
            current - visibleIds
        } else {
            current + visibleIds
        }
    }

    fun clearSelection() {
        isSelectionMode.value = false
        selectedBookIds.value = emptySet()
    }

    fun moveSelectedBooksToGroup(groupId: Long?) {
        val ids = selectedBookIds.value.toList()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            repository.moveBooksToGroup(ids, groupId)
            clearSelection()
        }
    }

    fun deleteSelectedBooks() {
        val ids = selectedBookIds.value.toList()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            val targets = ids.mapNotNull { repository.getBookById(it) }
            if (targets.isNotEmpty()) {
                repository.deleteBooks(targets)
            }
            clearSelection()
        }
    }

    fun setSort(sort: BookshelfSort) {
        viewModelScope.launch { preferences.updateBookshelfSort(sort) }
    }

    fun toggleViewMode() {
        val next = if (uiState.value.viewMode == BookshelfViewMode.GRID) {
            BookshelfViewMode.LIST
        } else {
            BookshelfViewMode.GRID
        }
        viewModelScope.launch { preferences.updateBookshelfViewMode(next) }
    }

    fun emitMessage(text: String) {
        _events.tryEmit(BookshelfEvent.Message(text))
    }

    fun importFiles(uris: List<Uri>) {
        if (uris.isEmpty() || isImporting.value) return
        viewModelScope.launch {
            isImporting.value = true
            try {
                val summary = repository.importFiles(uris)
                _events.emit(BookshelfEvent.ImportFinished(summary))
            } finally {
                isImporting.value = false
            }
        }
    }

    fun importFolder(treeUri: Uri) {
        if (isImporting.value) return
        viewModelScope.launch {
            isImporting.value = true
            try {
                val summary = repository.importFolder(treeUri)
                _events.emit(BookshelfEvent.ImportFinished(summary))
            } finally {
                isImporting.value = false
            }
        }
    }

    fun updateBookMetadata(bookId: Long, title: String, author: String) {
        if (title.isBlank()) return
        viewModelScope.launch { repository.updateBookMetadata(bookId, title, author) }
    }

    fun updateBookCover(book: BookEntity, imageUri: Uri, successMessage: String, failMessage: String) {
        viewModelScope.launch {
            val ok = repository.updateBookCover(book, imageUri)
            emitMessage(if (ok) successMessage else failMessage)
        }
    }

    fun clearBookCover(book: BookEntity, message: String) {
        viewModelScope.launch {
            repository.clearBookCover(book)
            emitMessage(message)
        }
    }

    fun updateTxtEncoding(book: BookEntity, encodingName: String, successMessage: String, failMessage: String) {
        viewModelScope.launch {
            val ok = repository.updateTxtEncoding(book, encodingName)
            emitMessage(if (ok) successMessage else failMessage)
        }
    }

    fun resetReadingProgress(bookId: Long, message: String) {
        viewModelScope.launch {
            repository.resetReadingProgress(bookId)
            emitMessage(message)
        }
    }

    fun moveBookToGroup(bookId: Long, groupId: Long?) {
        viewModelScope.launch { repository.moveBookToGroup(bookId, groupId) }
    }

    fun deleteBook(book: BookEntity) {
        viewModelScope.launch { repository.deleteBook(book) }
    }

    fun createGroup(name: String) {
        if (name.isBlank()) return
        viewModelScope.launch { repository.createGroup(name) }
    }

    fun renameGroup(groupId: Long, newName: String) {
        if (newName.isBlank()) return
        viewModelScope.launch { repository.renameGroup(groupId, newName) }
    }

    fun deleteGroup(groupId: Long) {
        viewModelScope.launch {
            if ((selectedFilter.value as? GroupFilter.Custom)?.groupId == groupId) {
                selectedFilter.value = GroupFilter.All
            }
            repository.deleteGroup(groupId)
        }
    }

    companion object {
        fun factory(
            repository: BookRepository,
            preferences: ReaderPreferences,
            starterBookSeeder: StarterBookSeeder
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return BookshelfViewModel(repository, preferences, starterBookSeeder) as T
            }
        }
    }
}
