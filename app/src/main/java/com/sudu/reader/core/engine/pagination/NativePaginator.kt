package com.sudu.reader.core.engine.pagination

import android.graphics.Typeface
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.LeadingMarginSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import com.sudu.reader.pluginapi.ContentBlock
import com.sudu.reader.pluginapi.InlineSpanStyle
import com.sudu.reader.pluginapi.PageElement
import com.sudu.reader.pluginapi.ReaderFontChoice
import com.sudu.reader.pluginapi.ReaderPage
import com.sudu.reader.pluginapi.StyledSpan
import com.sudu.reader.pluginapi.TextBlockKind

data class PaginationConfig(
    val contentWidthPx: Float,
    val contentHeightPx: Float,
    val fullViewportWidthPx: Float,
    val fullViewportHeightPx: Float,
    val fontSizePx: Float,
    val lineHeightMultiplier: Float,
    val paragraphSpacingPx: Float,
    val firstLineIndent: Boolean,
    val fontFamily: ReaderFontChoice,
    val justifyText: Boolean = true
)

data class MeasuredLine(
    val startChar: Int,
    val endChar: Int,
    val topPx: Float,
    val bottomPx: Float
) {
    val heightPx: Float get() = bottomPx - topPx
}

interface TextMeasurer {
    fun measureLines(
        text: String,
        spans: List<StyledSpan>,
        kind: TextBlockKind,
        headingLevel: Int,
        availableWidthPx: Int,
        indentFirstLine: Boolean,
        config: PaginationConfig
    ): List<MeasuredLine>
}

class AndroidTextMeasurer : TextMeasurer {
    override fun measureLines(
        text: String,
        spans: List<StyledSpan>,
        kind: TextBlockKind,
        headingLevel: Int,
        availableWidthPx: Int,
        indentFirstLine: Boolean,
        config: PaginationConfig
    ): List<MeasuredLine> {
        if (text.isEmpty() || availableWidthPx <= 0) return emptyList()

        val paint = createTextPaint(kind, headingLevel, config)
        val spannable = buildSpannable(
            text = text,
            spans = spans,
            indentPx = if (indentFirstLine && kind == TextBlockKind.PARAGRAPH) {
                (config.fontSizePx * 2f).toInt()
            } else {
                0
            }
        )
        val justificationMode = if (config.justifyText && kind != TextBlockKind.HEADING) {
            Layout.JUSTIFICATION_MODE_INTER_WORD
        } else {
            Layout.JUSTIFICATION_MODE_NONE
        }
        val layout = StaticLayout.Builder
            .obtain(spannable, 0, spannable.length, paint, availableWidthPx)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, config.lineHeightMultiplier)
            .setJustificationMode(justificationMode)
            .setIncludePad(false)
            .build()

        val lines = ArrayList<MeasuredLine>(layout.lineCount)
        for (i in 0 until layout.lineCount) {
            lines.add(
                MeasuredLine(
                    startChar = layout.getLineStart(i),
                    endChar = layout.getLineEnd(i),
                    topPx = layout.getLineTop(i).toFloat(),
                    bottomPx = layout.getLineBottom(i).toFloat()
                )
            )
        }
        return lines
    }

    companion object {
        fun createTextPaint(
            kind: TextBlockKind,
            headingLevel: Int,
            config: PaginationConfig,
            color: Int = 0xFF000000.toInt()
        ): TextPaint {
            val baseTypeface = when (config.fontFamily) {
                ReaderFontChoice.SANS -> Typeface.SANS_SERIF
                ReaderFontChoice.SERIF -> Typeface.SERIF
                ReaderFontChoice.MONO -> Typeface.MONOSPACE
            }
            val sizeMultiplier = when (kind) {
                TextBlockKind.HEADING -> when (headingLevel) {
                    1 -> 1.38f
                    2 -> 1.24f
                    else -> 1.14f
                }
                TextBlockKind.QUOTE -> 0.94f
                TextBlockKind.PARAGRAPH -> 1.0f
            }
            val typeface = when (kind) {
                TextBlockKind.HEADING -> Typeface.create(baseTypeface, Typeface.BOLD)
                TextBlockKind.QUOTE -> Typeface.create(baseTypeface, Typeface.ITALIC)
                TextBlockKind.PARAGRAPH -> baseTypeface
            }
            return TextPaint(TextPaint.ANTI_ALIAS_FLAG or TextPaint.SUBPIXEL_TEXT_FLAG).apply {
                this.textSize = config.fontSizePx * sizeMultiplier
                this.typeface = typeface
                this.color = color
            }
        }

        fun buildSpannable(
            text: String,
            spans: List<StyledSpan>,
            indentPx: Int
        ): SpannableString {
            val spannable = SpannableString(text)
            if (indentPx > 0 && text.isNotEmpty()) {
                spannable.setSpan(
                    LeadingMarginSpan.Standard(indentPx, 0),
                    0,
                    text.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
            for (span in spans) {
                val s = span.start.coerceIn(0, text.length)
                val e = span.end.coerceIn(s, text.length)
                if (e <= s) continue
                val what: Any = when (span.style) {
                    InlineSpanStyle.BOLD -> StyleSpan(Typeface.BOLD)
                    InlineSpanStyle.ITALIC -> StyleSpan(Typeface.ITALIC)
                    InlineSpanStyle.UNDERLINE -> UnderlineSpan()
                }
                spannable.setSpan(what, s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            return spannable
        }
    }
}

class NativePaginator(
    private val textMeasurer: TextMeasurer = AndroidTextMeasurer()
) {

    fun paginateChapter(
        chapterIndex: Int,
        blocks: List<ContentBlock>,
        config: PaginationConfig,
        imageDimensionsProvider: (entryPath: String) -> Pair<Int, Int>? = { null }
    ): List<ReaderPage> {
        if (config.contentWidthPx <= 32f || config.contentHeightPx <= 32f) {
            return emptyList()
        }

        // Fast path for single-image pages (e.g. comic / picture book pages)
        if (blocks.size == 1 && blocks.first() is ContentBlock.Image) {
            val img = blocks.first() as ContentBlock.Image
            val fullW = config.fullViewportWidthPx.coerceAtLeast(config.contentWidthPx)
            val fullH = config.fullViewportHeightPx.coerceAtLeast(config.contentHeightPx)
            val dims = imageDimensionsProvider(img.entryPath)
            val (fitW, fitH) = fitImageAspect(dims, fullW, fullH)
            val left = (fullW - fitW) / 2f
            val top = (fullH - fitH) / 2f
            return listOf(
                ReaderPage(
                    chapterIndex = chapterIndex,
                    pageIndexInChapter = 0,
                    totalPagesInChapter = 1,
                    elements = listOf(
                        PageElement.ImageSlice(
                            blockIndex = 0,
                            entryPath = img.entryPath,
                            alt = img.alt,
                            topPx = top,
                            heightPx = fitH,
                            widthPx = fitW,
                            leftPx = left
                        )
                    ),
                    startBlockIndex = 0,
                    startCharOffset = 0,
                    endBlockIndex = 0,
                    endCharOffset = 0
                )
            )
        }

        val pagesElements = mutableListOf<List<PageElement>>()
        var currentElements = mutableListOf<PageElement>()
        var cursorY = 0f

        val maxW = config.contentWidthPx
        val maxH = config.contentHeightPx
        val quoteInsetPx = config.fontSizePx * 1.1f

        fun commitPage() {
            if (currentElements.isNotEmpty()) {
                pagesElements.add(currentElements)
                currentElements = mutableListOf()
                cursorY = 0f
            }
        }

        for ((blockIndex, block) in blocks.withIndex()) {
            when (block) {
                is ContentBlock.Heading -> {
                    val headingSpacingTop = if (currentElements.isEmpty()) 0f else config.paragraphSpacingPx * 1.4f
                    val headingSpacingBottom = config.paragraphSpacingPx * 1.2f
                    val lines = textMeasurer.measureLines(
                        text = block.text,
                        spans = emptyList(),
                        kind = TextBlockKind.HEADING,
                        headingLevel = block.level,
                        availableWidthPx = maxW.toInt(),
                        indentFirstLine = false,
                        config = config
                    )
                    if (lines.isEmpty()) continue
                    val totalHeadingHeight = lines.last().bottomPx
                    if (currentElements.isNotEmpty() &&
                        cursorY + headingSpacingTop + totalHeadingHeight + config.fontSizePx * 2f > maxH
                    ) {
                        commitPage()
                    } else {
                        cursorY += headingSpacingTop
                    }
                    layoutTextLinesAcrossPages(
                        blockIndex = blockIndex,
                        kind = TextBlockKind.HEADING,
                        headingLevel = block.level,
                        fullText = block.text,
                        fullSpans = emptyList(),
                        lines = lines,
                        maxH = maxH,
                        getCursorY = { cursorY },
                        setCursorY = { cursorY = it },
                        addElement = { currentElements.add(it) },
                        commitPage = { commitPage() }
                    )
                    cursorY += headingSpacingBottom
                }

                is ContentBlock.Paragraph -> {
                    val lines = textMeasurer.measureLines(
                        text = block.text,
                        spans = block.spans,
                        kind = TextBlockKind.PARAGRAPH,
                        headingLevel = 0,
                        availableWidthPx = maxW.toInt(),
                        indentFirstLine = config.firstLineIndent,
                        config = config
                    )
                    if (lines.isEmpty()) continue
                    layoutTextLinesAcrossPages(
                        blockIndex = blockIndex,
                        kind = TextBlockKind.PARAGRAPH,
                        headingLevel = 0,
                        fullText = block.text,
                        fullSpans = block.spans,
                        lines = lines,
                        maxH = maxH,
                        getCursorY = { cursorY },
                        setCursorY = { cursorY = it },
                        addElement = { currentElements.add(it) },
                        commitPage = { commitPage() }
                    )
                    cursorY += config.paragraphSpacingPx
                }

                is ContentBlock.Quote -> {
                    val availW = (maxW - quoteInsetPx).coerceAtLeast(64f).toInt()
                    val lines = textMeasurer.measureLines(
                        text = block.text,
                        spans = block.spans,
                        kind = TextBlockKind.QUOTE,
                        headingLevel = 0,
                        availableWidthPx = availW,
                        indentFirstLine = false,
                        config = config
                    )
                    if (lines.isEmpty()) continue
                    layoutTextLinesAcrossPages(
                        blockIndex = blockIndex,
                        kind = TextBlockKind.QUOTE,
                        headingLevel = 0,
                        fullText = block.text,
                        fullSpans = block.spans,
                        lines = lines,
                        maxH = maxH,
                        getCursorY = { cursorY },
                        setCursorY = { cursorY = it },
                        addElement = { currentElements.add(it) },
                        commitPage = { commitPage() }
                    )
                    cursorY += config.paragraphSpacingPx * 1.15f
                }

                is ContentBlock.Image -> {
                    val dims = imageDimensionsProvider(block.entryPath)
                    val maxImgH = maxH * 0.82f
                    val (fitW, fitH) = fitImageAspect(dims, maxW, maxImgH)

                    if (currentElements.isNotEmpty() && cursorY + fitH > maxH) {
                        commitPage()
                    }
                    val left = (maxW - fitW) / 2f
                    val top = if (currentElements.isEmpty() && fitH >= maxH * 0.65f) {
                        (maxH - fitH) / 2f
                    } else {
                        cursorY
                    }
                    currentElements.add(
                        PageElement.ImageSlice(
                            blockIndex = blockIndex,
                            entryPath = block.entryPath,
                            alt = block.alt,
                            topPx = top,
                            heightPx = fitH,
                            widthPx = fitW,
                            leftPx = left
                        )
                    )
                    cursorY = top + fitH + config.paragraphSpacingPx
                }

                ContentBlock.Divider -> {
                    val divHeight = config.paragraphSpacingPx * 1.4f
                    if (currentElements.isNotEmpty() && cursorY + divHeight > maxH) {
                        commitPage()
                    }
                    currentElements.add(
                        PageElement.DividerSlice(
                            blockIndex = blockIndex,
                            topPx = cursorY,
                            heightPx = divHeight
                        )
                    )
                    cursorY += divHeight
                }
            }
        }

        commitPage()

        if (pagesElements.isEmpty()) {
            return listOf(
                ReaderPage(
                    chapterIndex = chapterIndex,
                    pageIndexInChapter = 0,
                    totalPagesInChapter = 1,
                    elements = emptyList(),
                    startBlockIndex = 0,
                    startCharOffset = 0,
                    endBlockIndex = 0,
                    endCharOffset = 0
                )
            )
        }

        val totalPages = pagesElements.size
        return pagesElements.mapIndexed { pageIdx, elems ->
            val first = elems.first()
            val last = elems.last()
            val startChar = (first as? PageElement.TextSlice)?.startCharInBlock ?: 0
            val endChar = (last as? PageElement.TextSlice)?.endCharInBlock ?: 0
            ReaderPage(
                chapterIndex = chapterIndex,
                pageIndexInChapter = pageIdx,
                totalPagesInChapter = totalPages,
                elements = elems,
                startBlockIndex = first.blockIndex,
                startCharOffset = startChar,
                endBlockIndex = last.blockIndex,
                endCharOffset = endChar
            )
        }
    }

    private inline fun layoutTextLinesAcrossPages(
        blockIndex: Int,
        kind: TextBlockKind,
        headingLevel: Int,
        fullText: String,
        fullSpans: List<StyledSpan>,
        lines: List<MeasuredLine>,
        maxH: Float,
        getCursorY: () -> Float,
        setCursorY: (Float) -> Unit,
        addElement: (PageElement) -> Unit,
        commitPage: () -> Unit
    ) {
        var lineIdx = 0
        val totalLines = lines.size
        while (lineIdx < totalLines) {
            var curY = getCursorY()
            val firstLineHeight = lines[lineIdx].heightPx
            if (curY > 0f && curY + firstLineHeight > maxH) {
                commitPage()
                curY = 0f
            }

            val sliceFirstLine = lineIdx
            val baseTop = lines[sliceFirstLine].topPx
            var sliceLastLine = sliceFirstLine

            while (sliceLastLine + 1 < totalLines) {
                val candidateHeight = lines[sliceLastLine + 1].bottomPx - baseTop
                if (curY + candidateHeight <= maxH) {
                    sliceLastLine++
                } else {
                    break
                }
            }

            val sliceHeight = lines[sliceLastLine].bottomPx - baseTop
            val startChar = lines[sliceFirstLine].startChar.coerceIn(0, fullText.length)
            val endChar = lines[sliceLastLine].endChar.coerceIn(startChar, fullText.length)
            val sliceText = fullText.substring(startChar, endChar)
            val sliceSpans = sliceSpansForRange(fullSpans, startChar, endChar)

            addElement(
                PageElement.TextSlice(
                    blockIndex = blockIndex,
                    kind = kind,
                    text = sliceText,
                    startCharInBlock = startChar,
                    endCharInBlock = endChar,
                    spans = sliceSpans,
                    isFirstSliceOfBlock = (sliceFirstLine == 0),
                    topPx = curY,
                    heightPx = sliceHeight,
                    headingLevel = headingLevel
                )
            )
            setCursorY(curY + sliceHeight)
            lineIdx = sliceLastLine + 1
            if (lineIdx < totalLines) {
                commitPage()
            }
        }
    }

    private fun sliceSpansForRange(
        spans: List<StyledSpan>,
        startChar: Int,
        endChar: Int
    ): List<StyledSpan> {
        if (spans.isEmpty()) return emptyList()
        val result = mutableListOf<StyledSpan>()
        for (span in spans) {
            val s = maxOf(span.start, startChar)
            val e = minOf(span.end, endChar)
            if (e > s) {
                result.add(StyledSpan(s - startChar, e - startChar, span.style))
            }
        }
        return result
    }

    private fun fitImageAspect(
        dimensions: Pair<Int, Int>?,
        maxWidth: Float,
        maxHeight: Float
    ): Pair<Float, Float> {
        val (srcW, srcH) = dimensions ?: return maxWidth to (maxHeight * 0.55f).coerceAtMost(maxWidth * 0.75f)
        if (srcW <= 0 || srcH <= 0) return maxWidth to (maxHeight * 0.5f)
        val scale = minOf(maxWidth / srcW.toFloat(), maxHeight / srcH.toFloat())
        return (srcW * scale) to (srcH * scale)
    }

    companion object {
        fun findPageForPosition(
            pages: List<ReaderPage>,
            blockIndex: Int,
            charOffset: Int
        ): Int {
            if (pages.isEmpty()) return 0
            for (i in pages.indices) {
                val p = pages[i]
                val afterStart = blockIndex > p.startBlockIndex ||
                    (blockIndex == p.startBlockIndex && charOffset >= p.startCharOffset)
                val beforeEnd = blockIndex < p.endBlockIndex ||
                    (blockIndex == p.endBlockIndex && charOffset <= p.endCharOffset)
                if (afterStart && beforeEnd) return i
            }
            var best = 0
            for (i in pages.indices) {
                val p = pages[i]
                if (p.startBlockIndex < blockIndex ||
                    (p.startBlockIndex == blockIndex && p.startCharOffset <= charOffset)
                ) {
                    best = i
                }
            }
            return best
        }
    }
}
