package com.sudu.reader.engine.model

enum class BookFormat {
    EPUB,
    TXT;

    companion object {
        fun fromExtensionOrMime(fileName: String?, mimeType: String?): BookFormat? {
            val lowerName = fileName?.lowercase().orEmpty()
            return when {
                lowerName.endsWith(".epub") -> EPUB
                lowerName.endsWith(".txt") -> TXT
                mimeType.equals("application/epub+zip", ignoreCase = true) -> EPUB
                mimeType?.startsWith("text/plain", ignoreCase = true) == true -> TXT
                else -> null
            }
        }

        fun fromStorage(value: String): BookFormat =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: TXT
    }
}

data class ReadingPosition(
    val chapterIndex: Int = 0,
    val blockIndex: Int = 0,
    val charOffset: Int = 0
)

data class ChapterMeta(
    val index: Int,
    val title: String,
    /** For EPUB: zip entry path; for TXT: byte offset identifier */
    val sourceRef: String,
    val startByteOffset: Long = 0L,
    val endByteOffset: Long = 0L,
    val estimatedCharCount: Int = 0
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
    /**
     * Automatically detects single-image full pages (e.g. EPUB comics / picture books)
     * so the viewport enables direct in-place pinch & double-tap zoom without opening a lightbox.
     */
    val isFullImagePage: Boolean
        get() = elements.size == 1 && elements.first() is PageElement.ImageSlice

    val singleImageSlice: PageElement.ImageSlice?
        get() = if (isFullImagePage) elements.first() as? PageElement.ImageSlice else null
}

data class SearchHit(
    val chapterIndex: Int,
    val chapterTitle: String,
    val blockIndex: Int,
    val charOffset: Int,
    val matchLength: Int,
    val snippet: String,
    val highlightStartInSnippet: Int,
    val highlightEndInSnippet: Int
)
