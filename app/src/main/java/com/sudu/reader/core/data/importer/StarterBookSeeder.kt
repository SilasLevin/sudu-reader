package com.sudu.reader.core.data.importer

import com.sudu.reader.core.data.db.dao.BookDao
import com.sudu.reader.core.data.prefs.ReaderPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale

sealed interface StarterSeedingStatus {
    data object Running : StarterSeedingStatus
    data class Seeded(val bookId: Long) : StarterSeedingStatus
    data object Completed : StarterSeedingStatus
}

/**
 * Seeds the built-in interactive starter guide EPUB ("欢迎来到素读" / "Welcome to SuDu")
 * into an empty bookshelf on first install, and supports restoring/reopening it on demand
 * from Settings without duplicating an existing copy.
 */
class StarterBookSeeder(
    private val isSeeded: suspend () -> Boolean,
    private val markSeeded: suspend () -> Unit,
    private val countBooks: suspend () -> Int,
    private val importAsset: suspend (assetPath: String, displayName: String) -> BookImporter.SingleImportResult,
    private val localeProvider: () -> Locale = { Locale.getDefault() }
) {
    private val mutex = Mutex()
    private val _seedingStatus = MutableStateFlow<StarterSeedingStatus>(StarterSeedingStatus.Running)

    /**
     * Tracks initial seeding progress so the Bookshelf UI avoids flashing an empty-shelf
     * placeholder before the starter book is inserted and emitted by Room.
     */
    val seedingStatus: StateFlow<StarterSeedingStatus> = _seedingStatus.asStateFlow()

    fun resolveAssetPath(locale: Locale = localeProvider()): String {
        return if (locale.language.equals("zh", ignoreCase = true)) {
            ASSET_PATH_ZH
        } else {
            ASSET_PATH_EN
        }
    }

    /**
     * Called by the Bookshelf once the freshly seeded book has appeared in Room's observable list,
     * transitioning [seedingStatus] to [StarterSeedingStatus.Completed] so subsequent user deletions
     * immediately reveal the empty shelf state.
     */
    fun acknowledgeSeededBookObserved() {
        if (_seedingStatus.value is StarterSeedingStatus.Seeded) {
            _seedingStatus.value = StarterSeedingStatus.Completed
        }
    }

    /**
     * Imports the locale-appropriate starter guide exactly once when the library is empty
     * and seeding has never completed before.
     *
     * - Existing users who already have books are left untouched (and marked seeded).
     * - Users who later delete the guide will never have it re-added automatically.
     */
    suspend fun seedIfNeeded(): Long? = mutex.withLock {
        var resolvedStatus: StarterSeedingStatus = StarterSeedingStatus.Completed
        try {
            if (isSeeded()) {
                return@withLock null
            }
            if (countBooks() > 0) {
                markSeeded()
                return@withLock null
            }

            val assetPath = resolveAssetPath()
            val displayName = assetPath.substringAfterLast('/')
            when (val result = importAsset(assetPath, displayName)) {
                is BookImporter.SingleImportResult.Imported -> {
                    markSeeded()
                    resolvedStatus = StarterSeedingStatus.Seeded(result.bookId)
                    result.bookId
                }
                is BookImporter.SingleImportResult.Duplicate -> {
                    markSeeded()
                    resolvedStatus = StarterSeedingStatus.Seeded(result.existingBookId)
                    result.existingBookId
                }
                BookImporter.SingleImportResult.UnsupportedOrFailed -> null
            }
        } finally {
            _seedingStatus.value = resolvedStatus
        }
    }

    /**
     * Ensures the current-locale starter guide is present in the library and returns its book ID.
     * Relies on [BookImporter]'s SHA-256 deduplication so an existing copy is reopened as-is
     * (preserving reading progress and bookmarks), while a previously deleted guide is restored.
     */
    suspend fun ensureGuideBookAvailable(): Long? = mutex.withLock {
        val assetPath = resolveAssetPath()
        val displayName = assetPath.substringAfterLast('/')
        when (val result = importAsset(assetPath, displayName)) {
            is BookImporter.SingleImportResult.Imported -> {
                markSeeded()
                if (_seedingStatus.value is StarterSeedingStatus.Running) {
                    _seedingStatus.value = StarterSeedingStatus.Seeded(result.bookId)
                }
                result.bookId
            }
            is BookImporter.SingleImportResult.Duplicate -> {
                markSeeded()
                if (_seedingStatus.value is StarterSeedingStatus.Running) {
                    _seedingStatus.value = StarterSeedingStatus.Completed
                }
                result.existingBookId
            }
            BookImporter.SingleImportResult.UnsupportedOrFailed -> null
        }
    }

    companion object {
        const val ASSET_PATH_ZH = "starter_books/starter_guide_zh.epub"
        const val ASSET_PATH_EN = "starter_books/starter_guide_en.epub"

        fun create(
            bookDao: BookDao,
            preferences: ReaderPreferences,
            importer: BookImporter
        ): StarterBookSeeder = StarterBookSeeder(
            isSeeded = preferences::isStarterBookSeeded,
            markSeeded = preferences::markStarterBookSeeded,
            countBooks = bookDao::countBooks,
            importAsset = { assetPath, displayName ->
                importer.importAsset(
                    assetPath = assetPath,
                    displayName = displayName,
                    mimeType = "application/epub+zip"
                )
            }
        )
    }
}
