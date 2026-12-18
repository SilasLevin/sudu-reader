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
        return orderedProviders.firstOrNull { it.matches(fileName, mimeType) }
    }

    fun resolveForImport(
        fileName: String?,
        mimeType: String?,
        headerBytes: ByteArray
    ): BookFormatProvider? {
        // 1. Explicit extension or MIME match
        orderedProviders.firstOrNull { it.matches(fileName, mimeType, headerBytes) }?.let { return it }
        // 2. Content magic-byte sniff (e.g. ZIP/EPUB opened via opaque content:// URI)
        return orderedProviders.firstOrNull { it.sniffMagicBytes(headerBytes) }
    }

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
