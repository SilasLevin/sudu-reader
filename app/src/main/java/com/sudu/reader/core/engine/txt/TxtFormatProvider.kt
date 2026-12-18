package com.sudu.reader.core.engine.txt

import com.sudu.reader.pluginapi.BookFormatProvider
import com.sudu.reader.pluginapi.BookSource
import com.sudu.reader.pluginapi.ImportedBookMetadata
import java.io.File

/**
 * Core plain-text (.txt) format provider with GB18030/UTF-8/UTF-16 auto-detection
 * and automatic Chinese/English chapter splitting.
 */
object TxtFormatProvider : BookFormatProvider {

    override val formatId: String = "TXT"
    override val displayName: String = "TXT"
    override val fileExtensions: Set<String> = setOf("txt")
    override val mimeTypes: Set<String> = setOf("text/plain")

    override fun sniffMagicBytes(headerBytes: ByteArray): Boolean {
        if (headerBytes.isEmpty()) return false
        // Reject known binary container signatures (PDF, PNG, JPEG, GIF, ZIP)
        if (headerBytes.size >= 4) {
            val b0 = headerBytes[0].toInt() and 0xFF
            val b1 = headerBytes[1].toInt() and 0xFF
            val b2 = headerBytes[2].toInt() and 0xFF
            val b3 = headerBytes[3].toInt() and 0xFF
            val isPdf = b0 == 0x25 && b1 == 0x50 && b2 == 0x44 && b3 == 0x46 // %PDF
            val isPng = b0 == 0x89 && b1 == 0x50 && b2 == 0x4E && b3 == 0x47
            val isZip = b0 == 0x50 && b1 == 0x4B && b2 == 0x03 && b3 == 0x04
            val isJpeg = b0 == 0xFF && b1 == 0xD8 && b2 == 0xFF
            if (isPdf || isPng || isZip || isJpeg) return false
        }
        // Accept UTF-16 BOM explicitly
        if (headerBytes.size >= 2 &&
            ((headerBytes[0] == 0xFF.toByte() && headerBytes[1] == 0xFE.toByte()) ||
                (headerBytes[0] == 0xFE.toByte() && headerBytes[1] == 0xFF.toByte()))
        ) {
            return true
        }
        // Otherwise require no NUL bytes in header sample
        return headerBytes.none { it == 0.toByte() }
    }

    override fun inspectMetadata(
        file: File,
        fallbackTitle: String,
        contentHash: String,
        coversDir: File
    ): ImportedBookMetadata {
        val charset = EncodingDetector.detect(file)
        val chapters = TxtChapterParser.parseChapters(file, charset)
        return ImportedBookMetadata(
            title = fallbackTitle,
            author = "",
            coverPath = null,
            encoding = charset.name(),
            totalChapters = chapters.size.coerceAtLeast(1)
        )
    }

    override fun openSource(file: File, encoding: String): BookSource {
        return TxtBookSource.open(file, encoding)
    }
}
