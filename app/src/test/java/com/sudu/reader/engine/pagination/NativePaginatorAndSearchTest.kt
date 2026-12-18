package com.sudu.reader.engine.pagination

import com.sudu.reader.data.prefs.ReaderFontFamily
import com.sudu.reader.engine.BookSource
import com.sudu.reader.engine.model.BookFormat
import com.sudu.reader.engine.model.ChapterMeta
import com.sudu.reader.engine.model.ContentBlock
import com.sudu.reader.engine.model.InlineSpanStyle
import com.sudu.reader.engine.model.PageElement
import com.sudu.reader.engine.model.StyledSpan
import com.sudu.reader.engine.model.TextBlockKind
import com.sudu.reader.engine.search.BookSearcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativePaginatorAndSearchTest {

    /** Deterministic fixed-width JVM measurer for fast, repeatable pagination tests. */
    private class FixedCharTextMeasurer(
        private val charsPerLine: Int = 10,
        private val lineHeightPx: Float = 20f
    ) : TextMeasurer {
        override fun measureLines(
            text: String,
            spans: List<StyledSpan>,
            kind: TextBlockKind,
            headingLevel: Int,
            availableWidthPx: Int,
            indentFirstLine: Boolean,
            config: PaginationConfig
        ): List<MeasuredLine> {
            val lines = mutableListOf<MeasuredLine>()
            var pos = 0
            var top = 0f
            while (pos < text.length) {
                val cap = if (pos == 0 && indentFirstLine && kind == TextBlockKind.PARAGRAPH) {
                    (charsPerLine - 2).coerceAtLeast(1)
                } else {
                    charsPerLine
                }
                val end = (pos + cap).coerceAtMost(text.length)
                lines.add(MeasuredLine(pos, end, top, top + lineHeightPx))
                pos = end
                top += lineHeightPx
            }
            return lines
        }
    }

    private val baseConfig = PaginationConfig(
        contentWidthPx = 400f,
        contentHeightPx = 100f, // 5 lines per page at 20px/line
        fullViewportWidthPx = 440f,
        fullViewportHeightPx = 600f,
        fontSizePx = 18f,
        lineHeightMultiplier = 1.5f,
        paragraphSpacingPx = 10f,
        firstLineIndent = true,
        fontFamily = ReaderFontFamily.SERIF
    )

    @Test
    fun splitsLongParagraphAcrossPagesAndRemapsSpans() {
        val paginator = NativePaginator(FixedCharTextMeasurer(charsPerLine = 10, lineHeightPx = 20f))
        // 80 chars -> ~9 lines -> splits across 2 pages (5 lines on page 0, 4 lines on page 1)
        val longText = "0123456789".repeat(8)
        val boldSpanOnSecondPage = StyledSpan(start = 52, end = 60, style = InlineSpanStyle.BOLD)

        val pages = paginator.paginateChapter(
            chapterIndex = 0,
            blocks = listOf(ContentBlock.Paragraph(longText, listOf(boldSpanOnSecondPage))),
            config = baseConfig
        )

        assertEquals(2, pages.size)

        val firstSlice = pages[0].elements.first() as PageElement.TextSlice
        val secondSlice = pages[1].elements.first() as PageElement.TextSlice

        assertTrue(firstSlice.isFirstSliceOfBlock)
        assertFalse(secondSlice.isFirstSliceOfBlock)
        assertEquals(0, firstSlice.startCharInBlock)
        assertEquals(firstSlice.endCharInBlock, secondSlice.startCharInBlock)
        assertEquals(longText.length, secondSlice.endCharInBlock)
        assertEquals(longText, firstSlice.text + secondSlice.text)

        // Verify bold span was remapped onto page 1 relative coordinates
        assertEquals(1, secondSlice.spans.size)
        val mapped = secondSlice.spans.first()
        assertEquals(
            longText.substring(52, 60),
            secondSlice.text.substring(mapped.start, mapped.end)
        )

        // Position anchor lookup locates exact page
        assertEquals(0, NativePaginator.findPageForPosition(pages, blockIndex = 0, charOffset = 10))
        assertEquals(1, NativePaginator.findPageForPosition(pages, blockIndex = 0, charOffset = 55))
    }

    @Test
    fun singleImageChapterProducesFullImageComicPage() {
        val paginator = NativePaginator(FixedCharTextMeasurer())
        val pages = paginator.paginateChapter(
            chapterIndex = 3,
            blocks = listOf(ContentBlock.Image("OEBPS/images/manga_03.jpg", "Page 3")),
            config = baseConfig,
            imageDimensionsProvider = { 800 to 1200 }
        )

        assertEquals(1, pages.size)
        val page = pages.first()
        assertTrue(page.isFullImagePage)
        val slice = page.singleImageSlice!!
        // 800x1200 aspect fitted into full viewport 440x600 -> scale 0.5 -> 400x600 centered horizontally
        assertEquals(400f, slice.widthPx, 0.5f)
        assertEquals(600f, slice.heightPx, 0.5f)
        assertEquals(20f, slice.leftPx, 0.5f)
        assertEquals(0f, slice.topPx, 0.5f)
    }

    @Test
    fun mixedTextAndInlineImagePageIsNotComicPage() {
        val paginator = NativePaginator(FixedCharTextMeasurer())
        val tallConfig = baseConfig.copy(contentHeightPx = 500f)
        val pages = paginator.paginateChapter(
            chapterIndex = 0,
            blocks = listOf(
                ContentBlock.Paragraph("短段落文字"),
                ContentBlock.Image("OEBPS/images/fig1.png", "插图一")
            ),
            config = tallConfig,
            imageDimensionsProvider = { 400 to 200 }
        )

        assertEquals(1, pages.size)
        assertFalse(pages.first().isFullImagePage)
        assertEquals(2, pages.first().elements.size)
    }

    @Test
    fun bookSearcherFindsMatchesWithAccurateSnippetHighlight() = runTest {
        val fakeSource = object : BookSource {
            override val format = BookFormat.TXT
            override val chapters = listOf(
                ChapterMeta(0, "第一章", "0"),
                ChapterMeta(1, "第二章", "1")
            )
            override suspend fun loadChapterBlocks(chapterIndex: Int): List<ContentBlock> = when (chapterIndex) {
                0 -> listOf(
                    ContentBlock.Heading(1, "第一章 静读"),
                    ContentBlock.Paragraph("夜深人静时，翻开素读离线阅读器，文字如水般流淌。")
                )
                else -> listOf(
                    ContentBlock.Paragraph("明日继续素读新篇章。")
                )
            }
            override fun close() {}
        }

        val hits = BookSearcher.search(fakeSource, "素读")
        assertEquals(2, hits.size)
        assertEquals(0, hits[0].chapterIndex)
        assertEquals(1, hits[0].blockIndex)
        assertEquals(
            "素读",
            hits[0].snippet.substring(hits[0].highlightStartInSnippet, hits[0].highlightEndInSnippet)
        )
        assertEquals(1, hits[1].chapterIndex)
        assertEquals(
            "素读",
            hits[1].snippet.substring(hits[1].highlightStartInSnippet, hits[1].highlightEndInSnippet)
        )
    }
}
