package com.sudu.reader.pluginapi

import android.graphics.Bitmap
import java.io.Closeable

/**
 * Public read-only snapshot of a book in the library.
 * Plugins receive this instead of core Room entities so database internals can evolve safely.
 */
data class BookInfo(
    val id: Long,
    val title: String,
    val author: String,
    val formatId: String,
    val filePath: String,
    val coverPath: String?,
    val fileSize: Long,
    val encoding: String,
    val totalChapters: Int,
    val progress: Float,
    val currentPosition: ReadingPosition
)

data class ReadingPosition(
    val chapterIndex: Int = 0,
    val blockIndex: Int = 0,
    val charOffset: Int = 0
)

data class ChapterMeta(
    val index: Int,
    val title: String,
    /** Format-defined chapter reference (e.g. EPUB zip entry path, TXT byte offset). */
    val sourceRef: String,
    val startByteOffset: Long = 0L,
    val endByteOffset: Long = 0L,
    val estimatedCharCount: Int = 0,
    /** Optional enclosing volume/part heading (e.g. EPUB nested TOC or TXT volume header). */
    val volumeTitle: String? = null
)

enum class InlineSpanStyle {
    BOLD,
    ITALIC,
    UNDERLINE
}

data class StyledSpan(
    val start: Int,
    val end: Int,
    val style: InlineSpanStyle
)

sealed class ContentBlock {
    data class Heading(
        val level: Int,
        val text: String
    ) : ContentBlock()

    data class Paragraph(
        val text: String,
        val spans: List<StyledSpan> = emptyList()
    ) : ContentBlock()

    data class Quote(
        val text: String,
        val spans: List<StyledSpan> = emptyList()
    ) : ContentBlock()

    data class Image(
        val entryPath: String,
        val alt: String = ""
    ) : ContentBlock()

    data object Divider : ContentBlock()
}

enum class TextBlockKind {
    HEADING,
    PARAGRAPH,
    QUOTE
}

sealed class PageElement {
    abstract val blockIndex: Int
    abstract val topPx: Float
    abstract val heightPx: Float

    data class TextSlice(
        override val blockIndex: Int,
        val kind: TextBlockKind,
        val text: String,
        val startCharInBlock: Int,
        val endCharInBlock: Int,
        val spans: List<StyledSpan>,
        val isFirstSliceOfBlock: Boolean,
        override val topPx: Float,
        override val heightPx: Float,
        val headingLevel: Int = 0
    ) : PageElement()

    data class ImageSlice(
        override val blockIndex: Int,
        val entryPath: String,
        val alt: String,
        override val topPx: Float,
        override val heightPx: Float,
        val widthPx: Float,
        val leftPx: Float
    ) : PageElement()

    data class DividerSlice(
        override val blockIndex: Int,
        override val topPx: Float,
        override val heightPx: Float
    ) : PageElement()
}

data class ReaderPage(
    val chapterIndex: Int,
    val pageIndexInChapter: Int,
    val totalPagesInChapter: Int,
    val elements: List<PageElement>,
    val startBlockIndex: Int,
    val startCharOffset: Int,
    val endBlockIndex: Int,
    val endCharOffset: Int
) {
    /** True when the page contains only a single image (e.g. comic / picture-book page). */
    val isFullImagePage: Boolean
        get() = elements.size == 1 && elements.first() is PageElement.ImageSlice

    val singleImageSlice: PageElement.ImageSlice?
        get() = if (isFullImagePage) elements.first() as? PageElement.ImageSlice else null
}

/**
 * Unified abstraction over an open book file (EPUB, TXT, or any plugin-supplied format such as CBZ/PDF/MD).
 */
interface BookSource : Closeable {
    val formatId: String
    val chapters: List<ChapterMeta>

    suspend fun loadChapterBlocks(chapterIndex: Int): List<ContentBlock>

    suspend fun getImageDimensions(entryPath: String): Pair<Int, Int>? = null

    /** Synchronous in-memory bitmap cache lookup for flicker-free page turns. */
    fun getCachedImageBitmap(entryPath: String, maxWidthPx: Int, maxHeightPx: Int): Bitmap? = null

    suspend fun loadImageBitmap(entryPath: String, maxWidthPx: Int, maxHeightPx: Int): Bitmap? = null

    fun chapterWeightPrefixSums(): LongArray {
        val sums = LongArray(chapters.size + 1)
        var acc = 0L
        for (i in chapters.indices) {
            sums[i] = acc
            acc += chapters[i].estimatedCharCount.coerceAtLeast(1).toLong()
        }
        sums[chapters.size] = acc.coerceAtLeast(1L)
        return sums
    }
}
