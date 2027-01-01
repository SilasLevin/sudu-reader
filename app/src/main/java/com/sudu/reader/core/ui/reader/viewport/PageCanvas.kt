package com.sudu.reader.core.ui.reader.viewport

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sudu.reader.core.engine.pagination.AndroidTextMeasurer
import com.sudu.reader.core.engine.pagination.PaginationConfig
import com.sudu.reader.pluginapi.PageElement
import com.sudu.reader.pluginapi.ReaderPage
import com.sudu.reader.pluginapi.ReaderThemePalette
import com.sudu.reader.pluginapi.TextBlockKind
import java.util.Locale

private data class PreparedTextLayout(
    val element: PageElement.TextSlice,
    val layout: StaticLayout,
    val isQuote: Boolean
)

/**
 * High-performance native Canvas page surface.
 * Pre-computes and caches [StaticLayout] instances per (page, config, palette) so
 * page-turn animations draw at full refresh rate without per-frame layout allocations.
 */
@Composable
fun ReaderPageSurface(
    page: ReaderPage,
    chapterTitle: String,
    overallProgress: Float,
    clockText: String,
    batteryPercent: Int,
    config: PaginationConfig,
    horizontalMargin: Dp,
    headerHeight: Dp,
    footerHeight: Dp,
    palette: ReaderThemePalette,
    loadImage: suspend (entryPath: String, maxW: Int, maxH: Int) -> Bitmap?,
    getCachedImage: (entryPath: String, maxW: Int, maxH: Int) -> Bitmap? = { _, _, _ -> null },
    modifier: Modifier = Modifier
) {
    val imageSlices = remember(page) {
        page.elements.filterIsInstance<PageElement.ImageSlice>()
    }

    val imageBitmaps = remember(page.chapterIndex, page.pageIndexInChapter) {
        mutableStateMapOf<String, Bitmap>().apply {
            for (slice in imageSlices) {
                val cached = getCachedImage(
                    slice.entryPath,
                    (slice.widthPx * 1.6f).toInt().coerceAtLeast(320),
                    (slice.heightPx * 1.6f).toInt().coerceAtLeast(320)
                )
                if (cached != null && !cached.isRecycled) {
                    this[slice.entryPath] = cached
                }
            }
        }
    }

    LaunchedEffect(page, imageSlices) {
        for (slice in imageSlices) {
            if (!imageBitmaps.containsKey(slice.entryPath)) {
                val bmp = loadImage(
                    slice.entryPath,
                    (slice.widthPx * 1.6f).toInt().coerceAtLeast(320),
                    (slice.heightPx * 1.6f).toInt().coerceAtLeast(320)
                )
                if (bmp != null) {
                    imageBitmaps[slice.entryPath] = bmp
                }
            }
        }
    }

    val quoteInsetPx = config.fontSizePx * 1.1f

    // Pre-build StaticLayouts once per page/config/palette change instead of every Canvas draw frame
    val preparedTextLayouts = remember(page, config, palette) {
        val textColorArgb = palette.text.toArgb()
        val quoteColorArgb = palette.secondaryText.toArgb()
        page.elements.filterIsInstance<PageElement.TextSlice>().map { element ->
            val paint = AndroidTextMeasurer.createTextPaint(
                kind = element.kind,
                headingLevel = element.headingLevel,
                config = config,
                color = if (element.kind == TextBlockKind.QUOTE) quoteColorArgb else textColorArgb
            )
            val indentPx = if (config.firstLineIndent &&
                element.kind == TextBlockKind.PARAGRAPH &&
                element.isFirstSliceOfBlock
            ) {
                (config.fontSizePx * 2f).toInt()
            } else {
                0
            }
            val availWidth = if (element.kind == TextBlockKind.QUOTE) {
                (config.contentWidthPx - quoteInsetPx).coerceAtLeast(64f).toInt()
            } else {
                config.contentWidthPx.toInt().coerceAtLeast(64)
            }
            val spannable = AndroidTextMeasurer.buildSpannable(
                text = element.text,
                spans = element.spans,
                indentPx = indentPx
            )
            val justificationMode = if (config.justifyText && element.kind != TextBlockKind.HEADING) {
                Layout.JUSTIFICATION_MODE_INTER_WORD
            } else {
                Layout.JUSTIFICATION_MODE_NONE
            }
            val layout = StaticLayout.Builder
                .obtain(spannable, 0, spannable.length, paint, availWidth)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(0f, config.lineHeightMultiplier)
                .setJustificationMode(justificationMode)
                .setIncludePad(false)
                .build()
            PreparedTextLayout(
                element = element,
                layout = layout,
                isQuote = element.kind == TextBlockKind.QUOTE
            )
        }
    }

    val dividerSlices = remember(page) {
        page.elements.filterIsInstance<PageElement.DividerSlice>()
    }

    val bitmapPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    }

    val dividerPaint = remember(palette) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.divider.toArgb()
            strokeWidth = 2f
        }
    }

    val quoteBarPaint = remember(palette) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.accent.copy(alpha = 0.55f).toArgb()
            style = Paint.Style.FILL
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        // Subtle header (hidden for full-image comic pages so the image fits fullViewportHeightPx without clipping)
        if (!page.isFullImagePage) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(headerHeight)
                    .padding(horizontal = horizontalMargin),
                contentAlignment = Alignment.CenterStart
            ) {
                Text(
                    text = chapterTitle,
                    color = palette.secondaryText,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Native text & inline image canvas
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = if (page.isFullImagePage) 0.dp else horizontalMargin)
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawIntoCanvas { canvas ->
                    val native = canvas.nativeCanvas
                    for (prepared in preparedTextLayouts) {
                        val el = prepared.element
                        native.save()
                        if (prepared.isQuote) {
                            native.drawRoundRect(
                                0f,
                                el.topPx + 4f,
                                6f,
                                el.topPx + el.heightPx - 4f,
                                3f,
                                3f,
                                quoteBarPaint
                            )
                            native.translate(quoteInsetPx, el.topPx)
                        } else {
                            native.translate(0f, el.topPx)
                        }
                        prepared.layout.draw(native)
                        native.restore()
                    }

                    for (element in imageSlices) {
                        val bmp = imageBitmaps[element.entryPath]
                        val dst = RectF(
                            element.leftPx,
                            element.topPx,
                            element.leftPx + element.widthPx,
                            element.topPx + element.heightPx
                        )
                        if (bmp != null && !bmp.isRecycled) {
                            native.drawBitmap(bmp, null, dst, bitmapPaint)
                        } else {
                            native.drawRoundRect(dst, 12f, 12f, dividerPaint)
                        }
                    }

                    for (element in dividerSlices) {
                        val y = element.topPx + element.heightPx / 2f
                        val inset = size.width * 0.22f
                        native.drawLine(inset, y, size.width - inset, y, dividerPaint)
                    }
                }
            }
        }

        // Subtle footer (page count, progress %, live time, battery)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(footerHeight)
                .padding(horizontal = horizontalMargin),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val pct = String.format(Locale.US, "%.1f%%", overallProgress * 100f)
            Text(
                text = "${page.pageIndexInChapter + 1} / ${page.totalPagesInChapter}   $pct",
                color = palette.secondaryText,
                fontSize = 11.sp
            )
            Text(
                text = if (batteryPercent >= 0) "$clockText   $batteryPercent%" else clockText,
                color = palette.secondaryText,
                fontSize = 11.sp
            )
        }
    }
}

fun findTappedInlineImage(
    page: ReaderPage,
    tapX: Float,
    tapY: Float,
    contentLeftPx: Float,
    contentTopPx: Float
): PageElement.ImageSlice? {
    val localX = tapX - contentLeftPx
    val localY = tapY - contentTopPx
    return page.elements.filterIsInstance<PageElement.ImageSlice>().firstOrNull { img ->
        localX >= img.leftPx &&
            localX <= img.leftPx + img.widthPx &&
            localY >= img.topPx &&
            localY <= img.topPx + img.heightPx
    }
}
