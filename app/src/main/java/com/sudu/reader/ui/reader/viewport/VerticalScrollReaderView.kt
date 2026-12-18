package com.sudu.reader.ui.reader.viewport

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sudu.reader.R
import com.sudu.reader.data.prefs.ReaderFontFamily
import com.sudu.reader.data.prefs.ReaderSettings
import com.sudu.reader.engine.model.ContentBlock
import com.sudu.reader.engine.model.InlineSpanStyle
import com.sudu.reader.engine.model.StyledSpan
import com.sudu.reader.ui.theme.ReaderThemePalette
import kotlinx.coroutines.flow.distinctUntilChanged

@Composable
fun VerticalScrollReaderView(
    chapterIndex: Int,
    totalChapters: Int,
    chapterTitle: String,
    blocks: List<ContentBlock>,
    anchorBlockIndex: Int,
    scrollJumpToken: Int,
    overallProgress: Float,
    clockText: String,
    batteryPercent: Int,
    settings: ReaderSettings,
    palette: ReaderThemePalette,
    loadImage: suspend (entryPath: String, maxW: Int, maxH: Int) -> Bitmap?,
    onBlockVisibleChanged: (Int) -> Unit,
    onPreviousChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onToggleMenu: () -> Unit,
    onOpenInlineImage: (entryPath: String, alt: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()

    // Jump to anchor block when chapter changes or user navigates from TOC / Bookmark / Search
    LaunchedEffect(chapterIndex, scrollJumpToken) {
        val target = anchorBlockIndex.coerceIn(0, (blocks.size - 1).coerceAtLeast(0))
        listState.scrollToItem(target)
    }

    LaunchedEffect(listState, chapterIndex) {
        snapshotFlow { listState.firstVisibleItemIndex }
            .distinctUntilChanged()
            .collect { idx ->
                if (idx in blocks.indices) {
                    onBlockVisibleChanged(idx)
                }
            }
    }

    val composeFontFamily = when (settings.fontFamily) {
        ReaderFontFamily.SANS -> FontFamily.SansSerif
        ReaderFontFamily.SERIF -> FontFamily.Serif
        ReaderFontFamily.MONO -> FontFamily.Monospace
    }

    val lineHeightSp = (settings.fontSizeSp * settings.lineHeightMultiplier).sp

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        // Subtle header
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .padding(horizontal = settings.horizontalMarginDp.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Text(
                text = chapterTitle,
                color = palette.secondaryText,
                fontSize = 11.5.sp,
                maxLines = 1
            )
        }

        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(
                horizontal = settings.horizontalMarginDp.dp,
                vertical = settings.verticalMarginDp.dp
            ),
            verticalArrangement = Arrangement.spacedBy(settings.paragraphSpacingDp.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onToggleMenu
                )
        ) {
            itemsIndexed(blocks) { _, block ->
                when (block) {
                    is ContentBlock.Heading -> {
                        val sizeSp = when (block.level) {
                            1 -> settings.fontSizeSp * 1.38f
                            2 -> settings.fontSizeSp * 1.24f
                            else -> settings.fontSizeSp * 1.14f
                        }
                        Text(
                            text = block.text,
                            color = palette.text,
                            fontFamily = composeFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = sizeSp.sp,
                            lineHeight = (sizeSp * 1.38f).sp,
                            modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)
                        )
                    }

                    is ContentBlock.Paragraph -> {
                        Text(
                            text = buildStyledText(block.text, block.spans),
                            style = TextStyle(
                                color = palette.text,
                                fontFamily = composeFontFamily,
                                fontSize = settings.fontSizeSp.sp,
                                lineHeight = lineHeightSp,
                                textIndent = if (settings.firstLineIndent) {
                                    TextIndent(firstLine = (settings.fontSizeSp * 2f).sp)
                                } else {
                                    TextIndent.None
                                }
                            )
                        )
                    }

                    is ContentBlock.Quote -> {
                        Row(modifier = Modifier.fillMaxWidth()) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .height(24.dp)
                                    .background(palette.accent.copy(alpha = 0.6f), RoundedCornerShape(2.dp))
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = buildStyledText(block.text, block.spans),
                                style = TextStyle(
                                    color = palette.secondaryText,
                                    fontFamily = composeFontFamily,
                                    fontStyle = FontStyle.Italic,
                                    fontSize = (settings.fontSizeSp * 0.94f).sp,
                                    lineHeight = lineHeightSp
                                ),
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    is ContentBlock.Image -> {
                        ScrollInlineImage(
                            entryPath = block.entryPath,
                            alt = block.alt,
                            loadImage = loadImage,
                            onClick = { onOpenInlineImage(block.entryPath, block.alt) }
                        )
                    }

                    ContentBlock.Divider -> {
                        HorizontalDivider(
                            color = palette.divider,
                            modifier = Modifier.padding(horizontal = 48.dp, vertical = 8.dp)
                        )
                    }
                }
            }

            // Chapter navigation footer at bottom of vertical scroll
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 28.dp, bottom = 36.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = onPreviousChapter,
                        enabled = chapterIndex > 0,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(stringResource(R.string.reader_prev_chapter), color = palette.text)
                    }
                    OutlinedButton(
                        onClick = onNextChapter,
                        enabled = chapterIndex + 1 < totalChapters,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(stringResource(R.string.reader_next_chapter), color = palette.text)
                    }
                }
            }
        }

        // Subtle footer
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .padding(horizontal = settings.horizontalMarginDp.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val pct = String.format(java.util.Locale.US, "%.1f%%", overallProgress * 100f)
            Text(
                text = "${chapterIndex + 1} / $totalChapters   $pct",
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

@Composable
private fun ScrollInlineImage(
    entryPath: String,
    alt: String,
    loadImage: suspend (entryPath: String, maxW: Int, maxH: Int) -> Bitmap?,
    onClick: () -> Unit
) {
    var bmp by remember(entryPath) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(entryPath) {
        bmp = loadImage(entryPath, 1400, 1800)
    }
    val current = bmp
    if (current != null && !current.isRecycled) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp)
                .clip(RoundedCornerShape(6.dp))
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Image(
                bitmap = current.asImageBitmap(),
                contentDescription = alt,
                contentScale = ContentScale.FillWidth,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

private fun buildStyledText(text: String, spans: List<StyledSpan>) = buildAnnotatedString {
    append(text)
    for (span in spans) {
        val s = span.start.coerceIn(0, text.length)
        val e = span.end.coerceIn(s, text.length)
        if (e <= s) continue
        val style = when (span.style) {
            InlineSpanStyle.BOLD -> SpanStyle(fontWeight = FontWeight.Bold)
            InlineSpanStyle.ITALIC -> SpanStyle(fontStyle = FontStyle.Italic)
            InlineSpanStyle.UNDERLINE -> SpanStyle(textDecoration = TextDecoration.Underline)
        }
        addStyle(style, s, e)
    }
}
