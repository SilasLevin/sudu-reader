package com.sudu.reader.core.engine.epub

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.sudu.reader.pluginapi.BookFormatProvider
import com.sudu.reader.pluginapi.BookSource
import com.sudu.reader.pluginapi.ImportedBookMetadata
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * Core EPUB format implementation using the exact same [BookFormatProvider] contract
 * that external/vibecoded format plugins (CBZ, PDF, Markdown, etc.) use.
 */
object EpubFormatProvider : BookFormatProvider {

    override val formatId: String = "EPUB"
    override val displayName: String = "EPUB"
    override val fileExtensions: Set<String> = setOf("epub")
    override val mimeTypes: Set<String> = setOf("application/epub+zip")

    override fun sniffMagicBytes(headerBytes: ByteArray): Boolean {
        return headerBytes.size >= 4 &&
            headerBytes[0] == 0x50.toByte() &&
            headerBytes[1] == 0x4B.toByte() &&
            headerBytes[2] == 0x03.toByte() &&
            headerBytes[3] == 0x04.toByte()
    }

    override fun inspectMetadata(
        file: File,
        fallbackTitle: String,
        contentHash: String,
        coversDir: File
    ): ImportedBookMetadata? {
        return runCatching {
            ZipFile(file).use { zip ->
                val entryMap = EpubPackageParser.buildEntryLookup(zip)
                val info = EpubPackageParser.parse(zip, fallbackTitle)
                val coverPath = info.coverEntryPath?.let { coverEntry ->
                    extractCoverToCache(zip, entryMap, coverEntry, contentHash, coversDir)
                }
                ImportedBookMetadata(
                    title = info.title.ifBlank { fallbackTitle },
                    author = info.author,
                    coverPath = coverPath,
                    encoding = "UTF-8",
                    totalChapters = info.chapters.size.coerceAtLeast(1)
                )
            }
        }.getOrNull()
    }

    override fun openSource(file: File, encoding: String): BookSource = EpubBookSource.open(file)

    private fun extractCoverToCache(
        zip: ZipFile,
        entryMap: Map<String, ZipEntry>,
        coverEntryPath: String,
        hash: String,
        coversDir: File
    ): String? {
        return runCatching {
            val entry = EpubPackageParser.findZipEntry(zip, entryMap, coverEntryPath) ?: return null
            val bytes = zip.getInputStream(entry).use { it.readBytes() }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            val opts = BitmapFactory.Options().apply {
                inSampleSize = EpubBookSource.calculateInSampleSize(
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
}
