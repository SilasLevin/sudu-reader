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
    val groups: List<ShelfGroupEntity> = emptyList(),
    val selectedFilter: GroupFilter = GroupFilter.All,
    val searchQuery: String = "",
    val sort: BookshelfSort = BookshelfSort.RECENT,
    val viewMode: BookshelfViewMode = BookshelfViewMode.GRID,
    val isImporting: Boolean = false,
    val isInitializing: Boolean = true
)

sealed class BookshelfEvent {
    data class ImportFinished(val summary: ImportSummary) : BookshelfEvent()
    data class Message(val text: String) : BookshelfEvent()
}

class BookshelfViewModel(
    private val repository: BookRepository,
    private val preferences: ReaderPreferences,
    private val starterBookSeeder: StarterBookSeeder
) : ViewModel() {

    private val selectedFilter = MutableStateFlow<GroupFilter>(GroupFilter.All)
    private val searchQuery = MutableStateFlow("")
    private val isImporting = MutableStateFlow(false)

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

    val uiState: StateFlow<BookshelfUiState> = combine(
        repository.observeAllBooks(),
        repository.observeAllGroups(),
        preferences.settingsFlow,
        selectedFilter,
        combine(searchQuery, isImporting, starterBookSeeder.seedingStatus) { q, imp, status ->
            Triple(q, imp, status)
        }
    ) { allBooks, groups, settings, filter, (query, importing, seedingStatus) ->
        if (seedingStatus is StarterSeedingStatus.Seeded && allBooks.any { it.id == seedingStatus.bookId }) {
            starterBookSeeder.acknowledgeSeededBookObserved()
        }
        val waitingForSeededBook = when (seedingStatus) {
            StarterSeedingStatus.Running -> allBooks.isEmpty()
            is StarterSeedingStatus.Seeded -> allBooks.isEmpty()
            StarterSeedingStatus.Completed -> false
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
        }

        BookshelfUiState(
            books = sorted,
            totalBookCount = allBooks.size,
            groups = groups,
            selectedFilter = filter,
            searchQuery = query,
            sort = settings.bookshelfSort,
            viewMode = settings.bookshelfViewMode,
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
