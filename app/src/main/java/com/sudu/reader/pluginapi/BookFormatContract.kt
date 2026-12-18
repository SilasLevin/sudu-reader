package com.sudu.reader.pluginapi

import java.io.File

/**
 * Metadata extracted when importing a book file into the local library.
 */
data class ImportedBookMetadata(
    val title: String,
    val author: String = "",
    val coverPath: String? = null,
    val encoding: String = "UTF-8",
    val totalChapters: Int = 1
)

/**
 * Contract for supporting a book or comic file format (e.g., EPUB, TXT, CBZ, Markdown, PDF).
 * Register additional providers from a [SuDuPlugin.bookFormats] override to extend import & reading
 * without modifying core importer or reader files.
 */
interface BookFormatProvider {
    /** Stable uppercase identifier stored in the database (e.g., "EPUB", "TXT", "CBZ"). */
    val formatId: String

    /** Human-readable badge/label shown on covers or menus. */
    val displayName: String

    /** Lowercase file extensions without leading dot (e.g., setOf("cbz", "zip")). */
    val fileExtensions: Set<String>

    /** MIME types accepted in SAF pickers and folder scanning. */
    val mimeTypes: Set<String>

    /**
     * Quick check used during folder scan or file import before copying/parsing.
     * [headerBytes] may be empty during folder listing, or up to the first 16 bytes during import.
     */
    fun matches(fileName: String?, mimeType: String?, headerBytes: ByteArray = ByteArray(0)): Boolean {
        val ext = fileName?.substringAfterLast('.', missingDelimiterValue = "")?.lowercase()
        if (!ext.isNullOrEmpty() && ext in fileExtensions) return true
        if (!mimeType.isNullOrBlank()) {
            val cleanMime = mimeType.substringBefore(';').trim().lowercase()
            if (mimeTypes.any { it.equals(cleanMime, ignoreCase = true) }) return true
        }
        return false
    }

    /**
     * Fallback content sniff when neither filename extension nor MIME type matched.
     * Return true only if [headerBytes] strongly identifies this format (e.g. magic bytes).
     */
    fun sniffMagicBytes(headerBytes: ByteArray): Boolean = false

    /**
     * Parses metadata and optionally writes a cover thumbnail into [coversDir] (named "$contentHash.jpg").
     * Return null if [file] is invalid or corrupt for this format.
     */
    fun inspectMetadata(
        file: File,
        fallbackTitle: String,
        contentHash: String,
        coversDir: File
    ): ImportedBookMetadata?

    /** Opens a readable [BookSource] for an already-imported file. */
    fun openSource(file: File, encoding: String): BookSource
}
