package com.sudu.reader.ui.reader.viewport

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
import com.sudu.reader.engine.model.PageElement
import com.sudu.reader.engine.model.ReaderPage
import com.sudu.reader.engine.model.TextBlockKind
import com.sudu.reader.engine.pagination.AndroidTextMeasurer
import com.sudu.reader.engine.pagination.PaginationConfig
import com.sudu.reader.ui.theme.ReaderThemePalette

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
    modifier: Modifier = Modifier
) {
    val imageBitmaps = remember(page.chapterIndex, page.pageIndexInChapter) {
        mutableStateMapOf<String, Bitmap>()
    }

    val imageSlices = remember(page) {
        page.elements.filterIsInstance<PageElement.ImageSlice>()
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
        // Subtle header (chapter title)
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

        // Native text & inline image canvas
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = if (page.isFullImagePage) 0.dp else horizontalMargin)
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val textColorArgb = palette.text.toArgb()
                val quoteColorArgb = palette.secondaryText.toArgb()
                val quoteInsetPx = config.fontSizePx * 1.1f

                drawIntoCanvas { canvas ->
                    val native = canvas.nativeCanvas
                    for (element in page.elements) {
                        when (element) {
                            is PageElement.TextSlice -> {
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
                                val layout = StaticLayout.Builder
                                    .obtain(spannable, 0, spannable.length, paint, availWidth)
                                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                                    .setLineSpacing(0f, config.lineHeightMultiplier)
                                    .setIncludePad(false)
                                    .build()

                                native.save()
                                if (element.kind == TextBlockKind.QUOTE) {
                                    native.drawRoundRect(
                                        0f,
                                        element.topPx + 4f,
                                        6f,
                                        element.topPx + element.heightPx - 4f,
                                        3f,
                                        3f,
                                        quoteBarPaint
                                    )
                                    native.translate(quoteInsetPx, element.topPx)
                                } else {
                                    native.translate(0f, element.topPx)
                                }
                                layout.draw(native)
                                native.restore()
                            }

                            is PageElement.ImageSlice -> {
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

                            is PageElement.DividerSlice -> {
                                val y = element.topPx + element.heightPx / 2f
                                val inset = size.width * 0.22f
                                native.drawLine(inset, y, size.width - inset, y, dividerPaint)
                            }
                        }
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
            val pct = String.format(java.util.Locale.US, "%.1f%%", overallProgress * 100f)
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
