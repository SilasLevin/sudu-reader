package com.sudu.reader.data.importer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.sudu.reader.data.db.dao.BookDao
import com.sudu.reader.data.db.entity.BookEntity
import com.sudu.reader.engine.epub.EpubPackageParser
import com.sudu.reader.engine.model.BookFormat
import com.sudu.reader.engine.txt.EncodingDetector
import com.sudu.reader.engine.txt.TxtChapterParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.ZipFile
import kotlin.math.abs

data class ImportSummary(
    val importedCount: Int = 0,
    val skippedDuplicateCount: Int = 0,
    val failedCount: Int = 0,
    val firstBookId: Long? = null
)

class BookImporter(
    private val context: Context,
    private val bookDao: BookDao
) {
    private val booksDir: File
        get() = File(context.filesDir, "books").apply { mkdirs() }

    private val coversDir: File
        get() = File(context.filesDir, "covers").apply { mkdirs() }

    suspend fun importUris(uris: List<Uri>): ImportSummary = withContext(Dispatchers.IO) {
        var imported = 0
        var skipped = 0
        var failed = 0
        var firstBookId: Long? = null

        for (uri in uris) {
            when (val res = importSingleUri(uri)) {
                is SingleImportResult.Imported -> {
                    imported++
                    if (firstBookId == null) firstBookId = res.bookId
                }
                is SingleImportResult.Duplicate -> {
                    skipped++
                    if (firstBookId == null) firstBookId = res.existingBookId
                }
                SingleImportResult.UnsupportedOrFailed -> failed++
            }
        }

        ImportSummary(
            importedCount = imported,
            skippedDuplicateCount = skipped,
            failedCount = failed,
            firstBookId = firstBookId
        )
    }

    /**
     * Recursively scans a user-selected SAF folder (ACTION_OPEN_DOCUMENT_TREE) via DocumentsContract
     * without requiring broad external storage permissions.
     */
    suspend fun importTreeUri(treeUri: Uri): ImportSummary = withContext(Dispatchers.IO) {
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val matchedUris = mutableListOf<Uri>()
        collectBookUrisFromFolder(treeUri, rootDocId, matchedUris, depth = 0)
        if (matchedUris.isEmpty()) {
            return@withContext ImportSummary()
        }
        importUris(matchedUris)
    }

    private fun collectBookUrisFromFolder(
        treeUri: Uri,
        parentDocId: String,
        out: MutableList<Uri>,
        depth: Int
    ) {
        if (depth > 8 || out.size >= 500) return
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        runCatching {
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
                while (cursor.moveToNext()) {
                    val docId = cursor.getString(idCol) ?: continue
                    val name = cursor.getString(nameCol) ?: ""
                    val mime = cursor.getString(mimeCol) ?: ""
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        collectBookUrisFromFolder(treeUri, docId, out, depth + 1)
                    } else if (BookFormat.fromExtensionOrMime(name, mime) != null) {
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                        out.add(docUri)
                    }
                }
            }
        }
    }

    sealed class SingleImportResult {
        data class Imported(val bookId: Long) : SingleImportResult()
        data class Duplicate(val existingBookId: Long) : SingleImportResult()
        data object UnsupportedOrFailed : SingleImportResult()
    }

    suspend fun importSingleUri(uri: Uri): SingleImportResult = withContext(Dispatchers.IO) {
        val displayName = resolveDisplayName(uri)
        val mimeType = context.contentResolver.getType(uri)
        var format = BookFormat.fromExtensionOrMime(displayName, mimeType)

        // Copy stream to a temporary staging file while computing SHA-256 content hash
        val tempFile = File.createTempFile("import_", ".tmp", context.cacheDir)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var totalBytes = 0L
            val firstBytes = ByteArray(4)
            var firstBytesRead = 0

            val inputStream = context.contentResolver.openInputStream(uri)
                ?: return@withContext SingleImportResult.UnsupportedOrFailed

            inputStream.use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        if (firstBytesRead < 4) {
                            val toCopy = minOf(4 - firstBytesRead, read)
                            System.arraycopy(buffer, 0, firstBytes, firstBytesRead, toCopy)
                            firstBytesRead += toCopy
                        }
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                        totalBytes += read
                    }
                }
            }

            if (totalBytes == 0L) return@withContext SingleImportResult.UnsupportedOrFailed

            // Detect EPUB ZIP signature PK\x03\x04 if extension/mime was ambiguous
            if (format == null) {
                val isZip = firstBytesRead >= 4 &&
                    firstBytes[0] == 0x50.toByte() &&
                    firstBytes[1] == 0x4B.toByte() &&
                    firstBytes[2] == 0x03.toByte() &&
                    firstBytes[3] == 0x04.toByte()
                format = if (isZip) BookFormat.EPUB else BookFormat.TXT
            }

            val hash = digest.digest().joinToString("") { "%02x".format(it) }

            // Content deduplication check
            val existing = bookDao.getBookByHash(hash)
            if (existing != null) {
                return@withContext SingleImportResult.Duplicate(existing.id)
            }

            val ext = if (format == BookFormat.EPUB) "epub" else "txt"
            val destFile = File(booksDir, "$hash.$ext")
            tempFile.copyTo(destFile, overwrite = true)

            val fallbackTitle = displayName
                ?.substringBeforeLast('.')
                ?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: "Untitled"

            val entity = when (format) {
                BookFormat.EPUB -> buildEpubEntity(destFile, hash, totalBytes, fallbackTitle)
                BookFormat.TXT -> buildTxtEntity(destFile, hash, totalBytes, fallbackTitle)
            }

            if (entity == null) {
                destFile.delete()
                return@withContext SingleImportResult.UnsupportedOrFailed
            }

            val newId = bookDao.insert(entity)
            SingleImportResult.Imported(newId)
        } catch (_: Exception) {
            SingleImportResult.UnsupportedOrFailed
        } finally {
            tempFile.delete()
        }
    }

    private fun buildEpubEntity(
        destFile: File,
        hash: String,
        fileSize: Long,
        fallbackTitle: String
    ): BookEntity? {
        return runCatching {
            ZipFile(destFile).use { zip ->
                val entryMap = EpubPackageParser.buildEntryLookup(zip)
                val info = EpubPackageParser.parse(zip, fallbackTitle)
                val coverPath = info.coverEntryPath?.let { coverEntryPath ->
                    extractCoverToCache(zip, entryMap, coverEntryPath, hash)
                }
                BookEntity(
                    title = info.title.ifBlank { fallbackTitle },
                    author = info.author,
                    format = BookFormat.EPUB.name,
                    filePath = destFile.absolutePath,
                    coverPath = coverPath,
                    coverSeed = abs(hash.hashCode()) % 6,
                    contentHash = hash,
                    fileSize = fileSize,
                    encoding = "UTF-8",
                    totalChapters = info.chapters.size.coerceAtLeast(1)
                )
            }
        }.getOrNull()
    }

    private fun buildTxtEntity(
        destFile: File,
        hash: String,
        fileSize: Long,
        fallbackTitle: String
    ): BookEntity {
        val charset = EncodingDetector.detect(destFile)
        val chapters = TxtChapterParser.parseChapters(destFile, charset)
        return BookEntity(
            title = fallbackTitle,
            author = "",
            format = BookFormat.TXT.name,
            filePath = destFile.absolutePath,
            coverPath = null,
            coverSeed = abs(hash.hashCode()) % 6,
            contentHash = hash,
            fileSize = fileSize,
            encoding = charset.name(),
            totalChapters = chapters.size.coerceAtLeast(1)
        )
    }

    private fun extractCoverToCache(
        zip: ZipFile,
        entryMap: Map<String, java.util.zip.ZipEntry>,
        coverEntryPath: String,
        hash: String
    ): String? {
        return runCatching {
            val entry = EpubPackageParser.findZipEntry(zip, entryMap, coverEntryPath) ?: return null
            val bytes = zip.getInputStream(entry).use { it.readBytes() }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            val opts = BitmapFactory.Options().apply {
                inSampleSize = com.sudu.reader.engine.epub.EpubBookSource.calculateInSampleSize(
                    bounds.outWidth,
                    bounds.outHeight,
                    480,
                    720
                )
            }
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
            val coverFile = File(coversDir, "$hash.jpg")
            FileOutputStream(coverFile).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out)
            }
            bitmap.recycle()
            coverFile.absolutePath
        }.getOrNull()
    }

    private fun resolveDisplayName(uri: Uri): String? {
        if (uri.scheme == "file") {
            return uri.lastPathSegment
        }
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) return cursor.getString(idx)
                    }
                }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }
}
