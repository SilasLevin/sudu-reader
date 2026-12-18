package com.sudu.reader.data.repository

import android.net.Uri
import com.sudu.reader.data.db.AppDatabase
import com.sudu.reader.data.db.entity.BookEntity
import com.sudu.reader.data.db.entity.BookmarkEntity
import com.sudu.reader.data.db.entity.ShelfGroupEntity
import com.sudu.reader.data.importer.BookImporter
import com.sudu.reader.data.importer.ImportSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File

class BookRepository(
    private val database: AppDatabase,
    private val importer: BookImporter
) {
    private val bookDao = database.bookDao()
    private val groupDao = database.shelfGroupDao()
    private val bookmarkDao = database.bookmarkDao()

    fun observeAllBooks(): Flow<List<BookEntity>> = bookDao.observeAllBooks()

    fun observeBookById(bookId: Long): Flow<BookEntity?> = bookDao.observeBookById(bookId)

    suspend fun getBookById(bookId: Long): BookEntity? = bookDao.getBookById(bookId)

    fun observeAllGroups(): Flow<List<ShelfGroupEntity>> = groupDao.observeAllGroups()

    fun observeBookmarks(bookId: Long): Flow<List<BookmarkEntity>> =
        bookmarkDao.observeBookmarksForBook(bookId)

    suspend fun importFiles(uris: List<Uri>): ImportSummary = importer.importUris(uris)

    suspend fun importFolder(treeUri: Uri): ImportSummary = importer.importTreeUri(treeUri)

    suspend fun importExternalUri(uri: Uri): BookImporter.SingleImportResult =
        importer.importSingleUri(uri)

    suspend fun saveReadingProgress(
        bookId: Long,
        chapterIndex: Int,
        blockIndex: Int,
        charOffset: Int,
        progress: Float,
        totalChapters: Int
    ) {
        bookDao.updateReadingProgress(
            bookId = bookId,
            chapterIndex = chapterIndex,
            blockIndex = blockIndex,
            charOffset = charOffset,
            progress = progress.coerceIn(0f, 1f),
            totalChapters = totalChapters.coerceAtLeast(1),
            lastReadAt = System.currentTimeMillis()
        )
    }

    suspend fun updateBookMetadata(bookId: Long, title: String, author: String) {
        bookDao.updateMetadata(bookId, title.trim(), author.trim())
    }

    suspend fun moveBookToGroup(bookId: Long, groupId: Long?) {
        bookDao.updateGroup(bookId, groupId)
    }

    suspend fun deleteBook(book: BookEntity) = withContext(Dispatchers.IO) {
        bookDao.deleteById(book.id)
        runCatching { File(book.filePath).delete() }
        book.coverPath?.let { path -> runCatching { File(path).delete() } }
    }

    suspend fun createGroup(name: String): Long {
        return groupDao.insert(ShelfGroupEntity(name = name.trim()))
    }

    suspend fun renameGroup(groupId: Long, newName: String) {
        groupDao.rename(groupId, newName.trim())
    }

    suspend fun deleteGroup(groupId: Long) {
        groupDao.deleteById(groupId)
    }

    suspend fun addBookmark(bookmark: BookmarkEntity): Long = bookmarkDao.insert(bookmark)

    suspend fun deleteBookmark(bookmarkId: Long) = bookmarkDao.deleteById(bookmarkId)
}
