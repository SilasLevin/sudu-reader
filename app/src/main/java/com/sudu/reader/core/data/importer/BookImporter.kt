package com.sudu.reader.core.data.importer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.sudu.reader.core.data.db.dao.BookDao
import com.sudu.reader.core.data.db.entity.BookEntity
import com.sudu.reader.core.engine.epub.EpubBookSource
import com.sudu.reader.core.plugin.BookFormatRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import kotlin.math.abs

data class ImportSummary(
    val importedCount: Int = 0,
    val skippedDuplicateCount: Int = 0,
    val failedCount: Int = 0,
    val firstBookId: Long? = null
)

/**
 * Format-agnostic local book importer driven by [BookFormatRegistry].
 * Any plugin registering a [com.sudu.reader.pluginapi.BookFormatProvider] automatically
 * participates in file picking, folder scanning, external ACTION_VIEW intents, and deduplication.
 */
class BookImporter(
    private val context: Context,
    private val bookDao: BookDao,
    private val formatRegistry: BookFormatRegistry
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
                    } else if (formatRegistry.matchForScan(name, mime) != null) {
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
        val inputStream = runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
            ?: return@withContext SingleImportResult.UnsupportedOrFailed
        importStream(
            inputStream = inputStream,
            displayName = displayName,
            mimeType = mimeType
        )
    }

    suspend fun importAsset(
        assetPath: String,
        displayName: String? = assetPath.substringAfterLast('/'),
        mimeType: String? = null
    ): SingleImportResult = withContext(Dispatchers.IO) {
        val inputStream = runCatching { context.assets.open(assetPath) }.getOrNull()
            ?: return@withContext SingleImportResult.UnsupportedOrFailed
        importStream(
            inputStream = inputStream,
            displayName = displayName,
            mimeType = mimeType
        )
    }

    suspend fun importStream(
        inputStream: InputStream,
        displayName: String?,
        mimeType: String? = null
    ): SingleImportResult = withContext(Dispatchers.IO) {
        val tempFile = File.createTempFile("import_", ".tmp", context.cacheDir)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var totalBytes = 0L
            val headerBuffer = ByteArray(16)
            var headerRead = 0

            inputStream.use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        if (headerRead < headerBuffer.size) {
                            val toCopy = minOf(headerBuffer.size - headerRead, read)
                            System.arraycopy(buffer, 0, headerBuffer, headerRead, toCopy)
                            headerRead += toCopy
                        }
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                        totalBytes += read
                    }
                }
            }

            if (totalBytes == 0L) return@withContext SingleImportResult.UnsupportedOrFailed

            val headerBytes = if (headerRead == headerBuffer.size) headerBuffer else headerBuffer.copyOf(headerRead)
            val candidates = formatRegistry.resolveCandidatesForImport(displayName, mimeType, headerBytes)
            if (candidates.isEmpty()) return@withContext SingleImportResult.UnsupportedOrFailed

            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            val existing = bookDao.getBookByHash(hash)
            if (existing != null) {
                return@withContext SingleImportResult.Duplicate(existing.id)
            }

            val fallbackTitle = displayName
                ?.substringBeforeLast('.')
                ?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: "Untitled"

            var matchedProvider: com.sudu.reader.pluginapi.BookFormatProvider? = null
            var matchedDestFile: File? = null
            var matchedMetadata: com.sudu.reader.pluginapi.ImportedBookMetadata? = null

            for (provider in candidates) {
                val ext = provider.fileExtensions.firstOrNull() ?: provider.formatId.lowercase()
                val destFile = File(booksDir, "$hash.$ext")
                tempFile.copyTo(destFile, overwrite = true)
                val metadata = runCatching {
                    provider.inspectMetadata(destFile, fallbackTitle, hash, coversDir)
                }.getOrNull()
                if (metadata != null) {
                    matchedProvider = provider
                    matchedDestFile = destFile
                    matchedMetadata = metadata
                    break
                } else {
                    destFile.delete()
                }
            }

            val provider = matchedProvider ?: return@withContext SingleImportResult.UnsupportedOrFailed
            val destFile = matchedDestFile ?: return@withContext SingleImportResult.UnsupportedOrFailed
            val metadata = matchedMetadata ?: return@withContext SingleImportResult.UnsupportedOrFailed

            val entity = BookEntity(
                title = metadata.title.ifBlank { fallbackTitle },
                author = metadata.author,
                format = provider.formatId,
                filePath = destFile.absolutePath,
                coverPath = metadata.coverPath,
                coverSeed = abs(hash.hashCode()) % 6,
                contentHash = hash,
                fileSize = totalBytes,
                encoding = metadata.encoding,
                totalChapters = metadata.totalChapters.coerceAtLeast(1)
            )

            val newId = bookDao.insert(entity)
            SingleImportResult.Imported(newId)
        } catch (_: Exception) {
            SingleImportResult.UnsupportedOrFailed
        } finally {
            tempFile.delete()
        }
    }

    suspend fun saveCustomCover(
        uri: Uri,
        contentHash: String,
        previousCoverPath: String?
    ): String? = withContext(Dispatchers.IO) {
        val bytes = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > 20L * 1024 * 1024) return@use null
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            }
        }.getOrNull() ?: return@withContext null

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = EpubBookSource.calculateInSampleSize(bounds.outWidth, bounds.outHeight, 480, 720)
        }
        val bitmap = runCatching {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
        }.getOrNull() ?: return@withContext null

        val newCoverFile = File(coversDir, "${contentHash}_custom_${System.currentTimeMillis()}.jpg")
        val saved = runCatching {
            FileOutputStream(newCoverFile).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out)
            }
        }.isSuccess
        bitmap.recycle()
        if (!saved) {
            newCoverFile.delete()
            return@withContext null
        }
        deleteCoverFileIfManaged(previousCoverPath)
        newCoverFile.absolutePath
    }

    fun deleteCoverFileIfManaged(coverPath: String?) {
        if (coverPath.isNullOrBlank()) return
        runCatching {
            val file = File(coverPath)
            val coversCanonical = coversDir.canonicalPath
            if (file.canonicalPath.startsWith(coversCanonical + File.separator)) {
                file.delete()
            }
        }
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
