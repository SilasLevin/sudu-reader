package com.sudu.reader.core.ui.reader.panels

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.VerticalAlignBottom
import androidx.compose.material.icons.rounded.VerticalAlignTop
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sudu.reader.R
import com.sudu.reader.pluginapi.ChapterMeta
import com.sudu.reader.pluginapi.ReaderThemePalette
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class TocSection(
    val volumeTitle: String?,
    val chapters: List<ChapterMeta>
)

internal data class TocListLayout(
    val sections: List<TocSection>,
    val chapterIndexToItemIndex: Map<Int, Int>,
    val itemIndexToTitle: List<String>,
    val totalItems: Int
)

/**
 * Groups consecutive chapters sharing the same non-blank [ChapterMeta.volumeTitle] into
 * sections and precomputes exact LazyColumn item indices for sticky headers and fast scrubbing.
 */
internal fun buildTocListLayout(chapters: List<ChapterMeta>): TocListLayout {
    if (chapters.isEmpty()) {
        return TocListLayout(emptyList(), emptyMap(), emptyList(), 0)
    }

    val sections = mutableListOf<TocSection>()
    var currentVolume = chapters.first().volumeTitle?.takeIf { it.isNotBlank() }
    var bucket = mutableListOf<ChapterMeta>()

    for (chapter in chapters) {
        val vol = chapter.volumeTitle?.takeIf { it.isNotBlank() }
        if (vol != currentVolume && bucket.isNotEmpty()) {
            sections.add(TocSection(currentVolume, bucket))
            bucket = mutableListOf()
            currentVolume = vol
        }
        bucket.add(chapter)
    }
    if (bucket.isNotEmpty()) {
        sections.add(TocSection(currentVolume, bucket))
    }

    val chapterToItem = HashMap<Int, Int>(chapters.size)
    val itemTitles = ArrayList<String>(chapters.size + sections.size)
    var itemIdx = 0
    for (section in sections) {
        if (section.volumeTitle != null) {
            itemTitles.add(section.volumeTitle)
            itemIdx++
        }
        for (chapter in section.chapters) {
            chapterToItem[chapter.index] = itemIdx
            itemTitles.add(chapter.title)
            itemIdx++
        }
    }

    return TocListLayout(
        sections = sections,
        chapterIndexToItemIndex = chapterToItem,
        itemIndexToTitle = itemTitles,
        totalItems = itemIdx
    )
}

/**
 * Full-screen reader-themed Table of Contents overlay:
 * - Slides in smoothly from the right and supports interactive right-swipe dismissal revealing
 *   the live reading page underneath.
 * - Top bar with pure Contents title + dynamic Go-to-Bottom / Go-to-Top jump button.
 * - Book title & total chapter count header, sticky volume headers, chapter rows with estimated
 *   character count (automatically hidden for image-only comic chapters), right-edge fast
 *   scrollbar with live chapter preview pill, and floating Locate-Current-Chapter button.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TocOverlay(
    visible: Boolean,
    bookTitle: String,
    chapters: List<ChapterMeta>,
    currentChapterIndex: Int,
    palette: ReaderThemePalette,
    onSelectChapter: (Int) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val latestOnDismiss by rememberUpdatedState(onDismiss)
    val latestOnSelectChapter by rememberUpdatedState(onSelectChapter)

    var isMounted by remember { mutableStateOf(visible) }
    var isAnimatingClose by remember { mutableStateOf(false) }
    // 0f = fully offscreen right, 1f = fully open
    val openFraction = remember { Animatable(0f) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    val layout = remember(chapters) { buildTocListLayout(chapters) }
    val currentItemIndex = layout.chapterIndexToItemIndex[currentChapterIndex] ?: -1
    val listState = rememberLazyListState()

    fun animatedDismiss() {
        if (isAnimatingClose) return
        scope.launch {
            isAnimatingClose = true
            try {
                openFraction.animateTo(0f, tween(220, easing = FastOutSlowInEasing))
                isMounted = false
                latestOnDismiss()
            } finally {
                isAnimatingClose = false
            }
        }
    }

    LaunchedEffect(visible) {
        if (visible) {
            isMounted = true
            isAnimatingClose = false
            if (currentItemIndex >= 0) {
                listState.scrollToItem((currentItemIndex - 2).coerceAtLeast(0))
            }
            openFraction.animateTo(1f, tween(260, easing = FastOutSlowInEasing))
        } else if (isMounted) {
            openFraction.animateTo(0f, tween(200, easing = FastOutSlowInEasing))
            isMounted = false
        }
    }

    if (!isMounted && !visible) return

    BackHandler(enabled = visible || isMounted) {
        animatedDismiss()
    }

    val showFastScrollbar = layout.totalItems > 15
    val scrollbarStripWidthDp = 28.dp
    val scrollbarStripWidthPx = with(density) { scrollbarStripWidthDp.toPx() }
    val stickyHeaderBg = remember(palette) {
        lerp(palette.background, palette.divider, 0.22f)
    }

    val canScrollList by remember(layout.totalItems) {
        derivedStateOf {
            listState.canScrollForward || listState.canScrollBackward
        }
    }

    val showGoTop by remember(layout.totalItems) {
        derivedStateOf {
            if (layout.totalItems <= 1) {
                false
            } else {
                !listState.canScrollForward ||
                    listState.firstVisibleItemIndex >= (layout.totalItems * 0.6f).toInt().coerceAtLeast(1)
            }
        }
    }

    val isCurrentChapterVisible by remember(currentItemIndex) {
        derivedStateOf {
            if (currentItemIndex < 0) {
                true
            } else {
                listState.layoutInfo.visibleItemsInfo.any { it.index == currentItemIndex }
            }
        }
    }

    var isDraggingScrollbar by remember { mutableStateOf(false) }
    var scrubPreviewTitle by remember { mutableStateOf("") }
    var scrubThumbCenterY by remember { mutableFloatStateOf(0f) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { containerSize = it }
    ) {
        // Dimmed scrim over the underlying reader page while TOC slides in/out
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.36f * openFraction.value.coerceIn(0f, 1f)))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { animatedDismiss() }
                )
        )

        // Full-screen sliding TOC panel
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val width = if (size.width > 0f) size.width else containerSize.width.toFloat()
                    translationX = (1f - openFraction.value) * width
                }
                .pointerInput(showFastScrollbar) {
                    val touchSlop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        if (isAnimatingClose) return@awaitEachGesture

                        val widthPx = size.width.toFloat().coerceAtLeast(1f)
                        // Reserve right-edge strip for the vertical fast scrollbar
                        if (showFastScrollbar && down.position.x > widthPx - scrollbarStripWidthPx) {
                            return@awaitEachGesture
                        }

                        val downPos = down.position
                        var swipingRight = false
                        var decided = false
                        var liveFraction = openFraction.value
                        var velocityX = 0f
                        var lastNano = 0L

                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val active = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!active.pressed) break

                            val totalDx = active.position.x - downPos.x
                            val totalDy = active.position.y - downPos.y

                            if (!decided) {
                                if (abs(totalDx) > touchSlop || abs(totalDy) > touchSlop) {
                                    decided = true
                                    if (totalDx > 0f && totalDx > abs(totalDy) * 1.15f) {
                                        swipingRight = true
                                        lastNano = System.nanoTime()
                                    } else {
                                        // Vertical scroll or leftward swipe: hand off untouched to LazyColumn
                                        return@awaitEachGesture
                                    }
                                }
                            }

                            if (swipingRight) {
                                val stepDx = active.position.x - active.previousPosition.x
                                val now = System.nanoTime()
                                if (lastNano != 0L) {
                                    val dtSec = ((now - lastNano) / 1_000_000_000f).coerceIn(0.004f, 0.1f)
                                    velocityX = velocityX * 0.45f + (stepDx / dtSec) * 0.55f
                                }
                                lastNano = now

                                liveFraction = (1f - totalDx.coerceAtLeast(0f) / widthPx).coerceIn(0f, 1f)
                                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                    openFraction.snapTo(liveFraction)
                                }
                                active.consume()
                            }
                        }

                        if (swipingRight) {
                            if (liveFraction < 0.72f || velocityX > 650f) {
                                animatedDismiss()
                            } else {
                                scope.launch {
                                    openFraction.animateTo(1f, tween(180, easing = FastOutSlowInEasing))
                                }
                            }
                        }
                    }
                }
        ) {
            // Subtle left-edge drop shadow visible when sliding back to reveal the reading page
            if (openFraction.value < 0.995f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .fillMaxHeight()
                        .width(16.dp)
                        .graphicsLayer { translationX = -16.dp.toPx() }
                        .background(Brush.horizontalGradient(listOf(Color.Transparent, Color(0x40000000))))
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(palette.background)
                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
            ) {
                // Top Bar: Back + Pure "Contents" title + Dynamic "Bottom / Top" jump button
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .height(54.dp)
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { animatedDismiss() }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                            tint = palette.text
                        )
                    }

                    Spacer(modifier = Modifier.width(4.dp))

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.reader_toc),
                            color = palette.text,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Box(
                            modifier = Modifier
                                .width(20.dp)
                                .height(2.5.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(palette.accent)
                        )
                    }

                    Spacer(modifier = Modifier.weight(1f))

                    if (layout.totalItems > 1 && canScrollList) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    scope.launch {
                                        val target = if (showGoTop) 0 else (layout.totalItems - 1).coerceAtLeast(0)
                                        listState.scrollToItem(target)
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                imageVector = if (showGoTop) {
                                    Icons.Rounded.VerticalAlignTop
                                } else {
                                    Icons.Rounded.VerticalAlignBottom
                                },
                                contentDescription = stringResource(
                                    if (showGoTop) R.string.toc_go_top else R.string.toc_go_bottom
                                ),
                                tint = palette.secondaryText,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = stringResource(
                                    if (showGoTop) R.string.toc_go_top else R.string.toc_go_bottom
                                ),
                                color = palette.secondaryText,
                                fontSize = 10.5.sp
                            )
                        }
                    }
                }

                // Book Title & Chapter Count Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = bookTitle,
                        color = palette.text,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = stringResource(R.string.toc_total_chapters, chapters.size),
                        color = palette.secondaryText,
                        fontSize = 12.sp
                    )
                }

                HorizontalDivider(
                    color = palette.divider.copy(alpha = 0.65f),
                    thickness = 0.5.dp
                )

                // Chapter list + Right-edge Fast Scrollbar + Floating Locate-Current button
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    val navBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(bottom = navBottomPadding + 76.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        layout.sections.forEachIndexed { secIdx, section ->
                            val volumeTitle = section.volumeTitle
                            if (volumeTitle != null) {
                                stickyHeader(key = "vol_${secIdx}_$volumeTitle") {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(stickyHeaderBg)
                                            .padding(
                                                start = 20.dp,
                                                end = if (showFastScrollbar) 32.dp else 20.dp,
                                                top = 8.dp,
                                                bottom = 8.dp
                                            )
                                    ) {
                                        Text(
                                            text = volumeTitle,
                                            color = palette.secondaryText,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }

                            items(
                                items = section.chapters,
                                key = { "ch_${it.index}" }
                            ) { chapter ->
                                val isCurrent = chapter.index == currentChapterIndex
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            latestOnSelectChapter(chapter.index)
                                            animatedDismiss()
                                        }
                                        .padding(
                                            start = 20.dp,
                                            end = if (showFastScrollbar) 32.dp else 20.dp,
                                            top = 14.dp,
                                            bottom = 14.dp
                                        )
                                ) {
                                    Text(
                                        text = chapter.title,
                                        color = if (isCurrent) palette.accent else palette.text,
                                        fontSize = 15.sp,
                                        fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (chapter.estimatedCharCount > 0) {
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            text = stringResource(R.string.toc_char_count, chapter.estimatedCharCount),
                                            color = if (isCurrent) {
                                                palette.accent.copy(alpha = 0.78f)
                                            } else {
                                                palette.secondaryText.copy(alpha = 0.85f)
                                            },
                                            fontSize = 12.sp
                                        )
                                    }
                                }
                                HorizontalDivider(
                                    color = palette.divider.copy(alpha = 0.45f),
                                    thickness = 0.5.dp,
                                    modifier = Modifier.padding(
                                        start = 20.dp,
                                        end = if (showFastScrollbar) 32.dp else 20.dp
                                    )
                                )
                            }
                        }
                    }

                    // Right-edge draggable fast scrollbar
                    if (showFastScrollbar) {
                        var trackHeightPx by remember { mutableIntStateOf(0) }
                        val thumbHeightDp = 42.dp
                        val thumbHeightPx = with(density) { thumbHeightDp.toPx() }

                        val scrollFraction by remember(layout.totalItems) {
                            derivedStateOf {
                                val visibleCount = listState.layoutInfo.visibleItemsInfo.size.coerceAtLeast(1)
                                val maxFirst = (layout.totalItems - visibleCount).coerceAtLeast(1)
                                (listState.firstVisibleItemIndex.toFloat() / maxFirst.toFloat()).coerceIn(0f, 1f)
                            }
                        }

                        var dragFraction by remember { mutableFloatStateOf(0f) }
                        val effectiveFraction = if (isDraggingScrollbar) dragFraction else scrollFraction
                        val usableTrackPx = (trackHeightPx - thumbHeightPx).coerceAtLeast(1f)
                        val thumbTopPx = effectiveFraction * usableTrackPx

                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .fillMaxHeight()
                                .navigationBarsPadding()
                                .width(scrollbarStripWidthDp)
                                .padding(vertical = 8.dp)
                                .onSizeChanged { trackHeightPx = it.height }
                                .pointerInput(layout.totalItems) {
                                    awaitEachGesture {
                                        val down = awaitFirstDown(requireUnconsumed = false)
                                        isDraggingScrollbar = true

                                        fun scrubToY(y: Float) {
                                            val usable = (size.height - thumbHeightPx).coerceAtLeast(1f)
                                            val frac = ((y - thumbHeightPx / 2f) / usable).coerceIn(0f, 1f)
                                            dragFraction = frac
                                            scrubThumbCenterY = frac * usable + thumbHeightPx / 2f
                                            val targetIdx = (frac * (layout.totalItems - 1))
                                                .roundToInt()
                                                .coerceIn(0, (layout.totalItems - 1).coerceAtLeast(0))
                                            scrubPreviewTitle = layout.itemIndexToTitle.getOrElse(targetIdx) { "" }
                                            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                                listState.scrollToItem(targetIdx)
                                            }
                                        }

                                        scrubToY(down.position.y)
                                        down.consume()

                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val active = event.changes.firstOrNull { it.id == down.id } ?: break
                                            if (!active.pressed) break
                                            scrubToY(active.position.y)
                                            active.consume()
                                        }
                                        isDraggingScrollbar = false
                                    }
                                }
                        ) {
                            // Subtle vertical rail track while dragging
                            if (isDraggingScrollbar) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.CenterEnd)
                                        .padding(end = 6.dp)
                                        .fillMaxHeight()
                                        .width(2.dp)
                                        .clip(RoundedCornerShape(1.dp))
                                        .background(palette.divider.copy(alpha = 0.55f))
                                )
                            }

                            // Scrollbar thumb pill
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .offset { IntOffset(x = 0, y = thumbTopPx.roundToInt()) }
                                    .padding(end = 4.dp)
                                    .width(if (isDraggingScrollbar) 6.dp else 4.dp)
                                    .height(thumbHeightDp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(
                                        if (isDraggingScrollbar) {
                                            palette.accent
                                        } else {
                                            palette.secondaryText.copy(alpha = 0.42f)
                                        }
                                    )
                            )
                        }

                        // Floating chapter title preview pill while fast-scrubbing
                        if (isDraggingScrollbar && scrubPreviewTitle.isNotBlank()) {
                            Surface(
                                color = palette.overlaySurface,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(0.75.dp, palette.divider),
                                shadowElevation = 4.dp,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .offset {
                                        val maxY = (trackHeightPx - 48.dp.roundToPx()).coerceAtLeast(0)
                                        val y = (scrubThumbCenterY - 20.dp.toPx()).roundToInt().coerceIn(8, maxY)
                                        IntOffset(x = -36.dp.roundToPx(), y = y)
                                    }
                                    .widthIn(max = 240.dp)
                            ) {
                                Text(
                                    text = scrubPreviewTitle,
                                    color = palette.text,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }

                    // Floating "Locate Current Chapter" pill when scrolled away from current chapter
                    androidx.compose.animation.AnimatedVisibility(
                        visible = !isCurrentChapterVisible && !isDraggingScrollbar && currentItemIndex >= 0,
                        enter = fadeIn() + scaleIn(initialScale = 0.9f),
                        exit = fadeOut() + scaleOut(targetScale = 0.9f),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .navigationBarsPadding()
                            .padding(
                                end = if (showFastScrollbar) 34.dp else 20.dp,
                                bottom = 20.dp
                            )
                    ) {
                        Surface(
                            color = palette.overlaySurface,
                            shape = RoundedCornerShape(22.dp),
                            border = BorderStroke(0.75.dp, palette.divider),
                            shadowElevation = 4.dp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(22.dp))
                                .clickable {
                                    scope.launch {
                                        val target = (currentItemIndex - 2).coerceAtLeast(0)
                                        if (abs(listState.firstVisibleItemIndex - target) > 40) {
                                            listState.scrollToItem(target)
                                        } else {
                                            listState.animateScrollToItem(target)
                                        }
                                    }
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.MyLocation,
                                    contentDescription = null,
                                    tint = palette.accent,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = stringResource(R.string.toc_locate_current),
                                    color = palette.text,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
