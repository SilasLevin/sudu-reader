package com.sudu.reader.plugins.verticalscroll

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sudu.reader.R
import com.sudu.reader.pluginapi.ContentBlock
import com.sudu.reader.pluginapi.InlineSpanStyle
import com.sudu.reader.pluginapi.PluginCategory
import com.sudu.reader.pluginapi.PluginMetadata
import com.sudu.reader.pluginapi.ReaderController
import com.sudu.reader.pluginapi.ReaderFontChoice
import com.sudu.reader.pluginapi.ReaderThemePalette
import com.sudu.reader.pluginapi.ReaderViewportPlugin
import com.sudu.reader.pluginapi.StyledSpan
import com.sudu.reader.pluginapi.SuDuPlugin
import kotlinx.coroutines.flow.distinctUntilChanged
import java.util.Locale

/**
 * Built-in reference plugin: Vertical continuous scroll reading mode.
 *
 * Demonstrates registering a custom [ReaderViewportPlugin]. Vibecoders can copy this
 * pattern to build Webtoon seamless strip mode, RTL Japanese manga mode, or two-column tablet mode.
 */
class VerticalScrollPlugin : SuDuPlugin {

    override val metadata = PluginMetadata(
        id = "vertical-scroll",
        name = "Vertical Scroll Mode",
        summary = "Continuous vertical scrolling mode for long articles, technical books, or webtoons.",
        version = "1.0.0",
        author = "SuDu",
        category = PluginCategory.READING_MODE,
        enabledByDefault = true,
        capabilities = listOf("Reading Mode"),
        nameRes = R.string.plugin_scroll_name,
        summaryRes = R.string.plugin_scroll_summary,
        capabilityResIds = listOf(R.string.plugin_scroll_cap_mode)
    )

    override fun readerViewports(): List<ReaderViewportPlugin> = listOf(
        object : ReaderViewportPlugin {
            override val modeId: String = MODE_ID
            override val displayName: String = "Vertical Scroll"
            override val displayNameRes: Int = R.string.mode_scroll
            override val icon: ImageVector = Icons.Rounded.SwapVert
            override val supportsVolumeKeyPageTurn: Boolean = false

            @Composable
            override fun RenderViewport(
                controller: ReaderController,
                palette: ReaderThemePalette,
                onToggleMenu: () -> Unit,
                onInlineImageTap: (entryPath: String, alt: String) -> Unit
            ) {
                VerticalScrollViewport(
                    controller = controller,
                    palette = palette,
                    onToggleMenu = onToggleMenu,
                    onInlineImageTap = onInlineImageTap
                )
            }
        }
    )

    companion object {
        const val MODE_ID: String = "vertical_scroll"
    }
}

@Composable
private fun VerticalScrollViewport(
    controller: ReaderController,
    palette: ReaderThemePalette,
    onToggleMenu: () -> Unit,
    onInlineImageTap: (entryPath: String, alt: String) -> Unit
) {
    val state by controller.state.collectAsState()
    val visual by controller.visualSettings.collectAsState()
    val blocks = state.currentChapterBlocks
    val chapterIndex = state.currentChapterIndex
    val totalChapters = state.chapters.size.coerceAtLeast(1)

    val listState = rememberLazyListState()

    LaunchedEffect(chapterIndex, state.scrollJumpToken) {
        val target = state.anchorPosition.blockIndex.coerceIn(0, (blocks.size - 1).coerceAtLeast(0))
        listState.scrollToItem(target)
    }

    LaunchedEffect(listState, chapterIndex) {
        snapshotFlow { listState.firstVisibleItemIndex }
            .distinctUntilChanged()
            .collect { idx ->
                if (idx in blocks.indices) {
                    controller.reportScrollBlockVisible(idx)
                }
            }
    }

    val composeFontFamily = when (visual.fontFamily) {
        ReaderFontChoice.SANS -> FontFamily.SansSerif
        ReaderFontChoice.SERIF -> FontFamily.Serif
        ReaderFontChoice.MONO -> FontFamily.Monospace
    }
    val lineHeightSp = (visual.fontSizeSp * visual.lineHeightMultiplier).sp

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .padding(horizontal = visual.horizontalMarginDp.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Text(
                text = state.currentChapterTitle,
                color = palette.secondaryText,
                fontSize = 11.5.sp,
                maxLines = 1
            )
        }

        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(
                horizontal = visual.horizontalMarginDp.dp,
                vertical = visual.verticalMarginDp.dp
            ),
            verticalArrangement = Arrangement.spacedBy(visual.paragraphSpacingDp.dp),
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
                            1 -> visual.fontSizeSp * 1.38f
                            2 -> visual.fontSizeSp * 1.24f
                            else -> visual.fontSizeSp * 1.14f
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
                                fontSize = visual.fontSizeSp.sp,
                                lineHeight = lineHeightSp,
                                textIndent = if (visual.firstLineIndent) {
                                    TextIndent(firstLine = (visual.fontSizeSp * 2f).sp)
                                } else {
                                    TextIndent.None
                                }
                            )
                        )
                    }

                    is ContentBlock.Quote -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Min)
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .fillMaxHeight()
                                    .padding(vertical = 2.dp)
                                    .background(palette.accent.copy(alpha = 0.6f), RoundedCornerShape(2.dp))
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = buildStyledText(block.text, block.spans),
                                style = TextStyle(
                                    color = palette.secondaryText,
                                    fontFamily = composeFontFamily,
                                    fontStyle = FontStyle.Italic,
                                    fontSize = (visual.fontSizeSp * 0.94f).sp,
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
                            loadImage = controller::loadImage,
                            onClick = { onInlineImageTap(block.entryPath, block.alt) }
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

            item {
                val prevEnabled = chapterIndex > 0
                val nextEnabled = chapterIndex + 1 < totalChapters
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 28.dp, bottom = 36.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = { if (prevEnabled) controller.jumpToChapter(chapterIndex - 1) },
                        enabled = prevEnabled,
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (prevEnabled) palette.divider else palette.divider.copy(alpha = 0.4f)
                        ),
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.reader_prev_chapter),
                            color = if (prevEnabled) palette.text else palette.secondaryText.copy(alpha = 0.42f)
                        )
                    }
                    OutlinedButton(
                        onClick = { if (nextEnabled) controller.jumpToChapter(chapterIndex + 1) },
                        enabled = nextEnabled,
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (nextEnabled) palette.divider else palette.divider.copy(alpha = 0.4f)
                        ),
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.reader_next_chapter),
                            color = if (nextEnabled) palette.text else palette.secondaryText.copy(alpha = 0.42f)
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .padding(horizontal = visual.horizontalMarginDp.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val pct = String.format(Locale.US, "%.1f%%", state.overallProgress * 100f)
            Text(
                text = "${chapterIndex + 1} / $totalChapters   $pct",
                color = palette.secondaryText,
                fontSize = 11.sp
            )
            Text(
                text = if (state.batteryPercent >= 0) "${state.clockText}   ${state.batteryPercent}%" else state.clockText,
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
    LaunchedEffect(entryPath) { bmp = loadImage(entryPath, 1400, 1800) }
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
