package com.sudu.reader.core.plugin

import com.sudu.reader.core.data.db.entity.BookEntity
import com.sudu.reader.pluginapi.BookFormatProvider
import com.sudu.reader.pluginapi.BookSource
import java.io.File

/**
 * Central registry combining core book formats (EPUB, TXT) with any plugin-contributed formats.
 * Eliminates hardcoded format switches across BookImporter, BookshelfScreen, and ReaderViewModel.
 */
class BookFormatRegistry(
    providers: List<BookFormatProvider>
) {
    private val orderedProviders: List<BookFormatProvider> = providers.distinctBy { it.formatId.uppercase() }
    private val byId: Map<String, BookFormatProvider> = orderedProviders.associateBy { it.formatId.uppercase() }

    val allProviders: List<BookFormatProvider> get() = orderedProviders

    fun findById(formatId: String): BookFormatProvider? = byId[formatId.uppercase()]

    fun matchForScan(fileName: String?, mimeType: String?): BookFormatProvider? {
        findByExtension(fileName)?.let { return it }
        return orderedProviders.firstOrNull { it.matches(fileName, mimeType) }
    }

    fun resolveForImport(
        fileName: String?,
        mimeType: String?,
        headerBytes: ByteArray
    ): BookFormatProvider? = resolveCandidatesForImport(fileName, mimeType, headerBytes).firstOrNull()

    /**
     * Resolves candidate [BookFormatProvider]s in strict specificity order:
     * 1. Explicit file extension match across all providers (prevents generic MIME types like
     *    `text/plain` on `.md` files from shadowing extension-specific format plugins).
     * 2. Explicit MIME or custom [BookFormatProvider.matches] match.
     * 3. Fallback magic-byte sniffing.
     */
    fun resolveCandidatesForImport(
        fileName: String?,
        mimeType: String?,
        headerBytes: ByteArray
    ): List<BookFormatProvider> {
        val extMatch = findByExtension(fileName)
        if (extMatch != null) {
            return listOf(extMatch)
        }
        val candidates = linkedSetOf<BookFormatProvider>()
        for (provider in orderedProviders) {
            if (provider.matches(fileName, mimeType, headerBytes)) {
                candidates.add(provider)
            }
        }
        for (provider in orderedProviders) {
            if (provider.sniffMagicBytes(headerBytes)) {
                candidates.add(provider)
            }
        }
        return candidates.toList()
    }

    private fun findByExtension(fileName: String?): BookFormatProvider? {
        val ext = fileName
            ?.substringAfterLast('.', missingDelimiterValue = "")
            ?.trim()
            ?.lowercase()
            ?.takeIf { it.isNotEmpty() }
            ?: return null
        return orderedProviders.firstOrNull { ext in it.fileExtensions }
    }

    fun displayFormatNames(): String =
        orderedProviders.joinToString(" / ") { it.displayName }

    fun supportedPickerMimeTypes(): Array<String> {
        val mimes = linkedSetOf<String>()
        orderedProviders.forEach { mimes.addAll(it.mimeTypes) }
        mimes.add("application/octet-stream")
        return mimes.toTypedArray()
    }

    fun openSource(book: BookEntity): BookSource {
        val provider = findById(book.format)
            ?: throw IllegalStateException("No enabled format provider for '${book.format}'")
        return provider.openSource(File(book.filePath), book.encoding)
    }
}
