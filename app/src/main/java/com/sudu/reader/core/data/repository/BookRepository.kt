package com.sudu.reader.core.data.repository

import android.net.Uri
import com.sudu.reader.core.data.db.AppDatabase
import com.sudu.reader.core.data.db.entity.BookEntity
import com.sudu.reader.core.data.db.entity.ShelfGroupEntity
import com.sudu.reader.core.data.importer.BookImporter
import com.sudu.reader.core.data.importer.ImportSummary
import com.sudu.reader.core.engine.txt.TxtChapterParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.charset.Charset

class BookRepository(
    database: AppDatabase,
    private val importer: BookImporter,
    private val onBookDeleted: suspend (Long) -> Unit = {}
) {
    private val bookDao = database.bookDao()
    private val groupDao = database.shelfGroupDao()

    fun observeAllBooks(): Flow<List<BookEntity>> = bookDao.observeAllBooks()

    fun observeBookById(bookId: Long): Flow<BookEntity?> = bookDao.observeBookById(bookId)

    suspend fun getBookById(bookId: Long): BookEntity? = bookDao.getBookById(bookId)

    fun observeAllGroups(): Flow<List<ShelfGroupEntity>> = groupDao.observeAllGroups()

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

    suspend fun updateBookCover(book: BookEntity, imageUri: Uri): Boolean = withContext(Dispatchers.IO) {
        val newPath = importer.saveCustomCover(
            uri = imageUri,
            contentHash = book.contentHash,
            previousCoverPath = book.coverPath
        ) ?: return@withContext false
        bookDao.updateCoverPath(book.id, newPath)
        true
    }

    suspend fun clearBookCover(book: BookEntity) = withContext(Dispatchers.IO) {
        importer.deleteCoverFileIfManaged(book.coverPath)
        bookDao.updateCoverPath(book.id, null)
    }

    suspend fun updateTxtEncoding(book: BookEntity, encodingName: String): Boolean = withContext(Dispatchers.IO) {
        if (!book.format.equals("TXT", ignoreCase = true)) return@withContext false
        val charset = runCatching { Charset.forName(encodingName) }.getOrNull() ?: return@withContext false
        val file = File(book.filePath)
        if (!file.exists()) return@withContext false
        val chapters = runCatching { TxtChapterParser.parseChapters(file, charset) }.getOrNull()
            ?: return@withContext false
        bookDao.updateEncodingAndChapters(book.id, charset.name(), chapters.size.coerceAtLeast(1))
        true
    }

    suspend fun resetReadingProgress(bookId: Long) {
        bookDao.resetReadingProgress(bookId)
    }

    suspend fun moveBookToGroup(bookId: Long, groupId: Long?) {
        bookDao.updateGroup(bookId, groupId)
    }

    suspend fun moveBooksToGroup(bookIds: Collection<Long>, groupId: Long?) {
        if (bookIds.isEmpty()) return
        bookDao.updateGroupBatch(bookIds.toList(), groupId)
    }

    suspend fun deleteBook(book: BookEntity) = withContext(Dispatchers.IO) {
        bookDao.deleteById(book.id)
        onBookDeleted(book.id)
        runCatching { File(book.filePath).delete() }
        book.coverPath?.let { path -> runCatching { File(path).delete() } }
    }

    suspend fun deleteBooks(books: Collection<BookEntity>) = withContext(Dispatchers.IO) {
        for (book in books) {
            deleteBook(book)
        }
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
}
