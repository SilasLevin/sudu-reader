package com.sudu.reader.ui.reader.viewport

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sudu.reader.data.prefs.PageTurnAnimation
import com.sudu.reader.engine.model.ReaderPage
import com.sudu.reader.engine.pagination.PaginationConfig
import com.sudu.reader.ui.theme.ReaderThemePalette
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Unified horizontal paginated viewport supporting:
 * 1. Classic 3-zone tap (left=prev, center=menu, right=next) & horizontal drag page turning.
 * 2. Three switchable page-turn animations: SLIDE, COVER (with soft page shadow), and NONE.
 * 3. Automatic Dual-Mode Image Zoom:
 *    - Full-image comic pages (page.isFullImagePage): direct in-place pinch (1x..4x) & double-tap (2.2x) zoom,
 *      pan when zoomed, edge over-drag to turn page, and normal 3-zone tap / drag when at 1.0x!
 *    - Mixed text + illustration pages: tapping an inline image opens the high-res ImageLightboxOverlay.
 */
@Composable
fun PaginatedReaderView(
    currentPage: ReaderPage,
    previousPage: ReaderPage?,
    nextPage: ReaderPage?,
    chapterTitle: String,
    overallProgress: Float,
    clockText: String,
    batteryPercent: Int,
    config: PaginationConfig,
    horizontalMargin: Dp,
    headerHeight: Dp,
    footerHeight: Dp,
    palette: ReaderThemePalette,
    pageTurnAnimation: PageTurnAnimation,
    loadImage: suspend (entryPath: String, maxW: Int, maxH: Int) -> Bitmap?,
    onNextPage: () -> Unit,
    onPreviousPage: () -> Unit,
    onToggleMenu: () -> Unit,
    onOpenInlineImage: (entryPath: String, alt: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    val latestCurrentPage by rememberUpdatedState(currentPage)
    val latestPrevPage by rememberUpdatedState(previousPage)
    val latestNextPage by rememberUpdatedState(nextPage)
    val latestAnim by rememberUpdatedState(pageTurnAnimation)
    val latestOnNext by rememberUpdatedState(onNextPage)
    val latestOnPrev by rememberUpdatedState(onPreviousPage)
    val latestOnToggleMenu by rememberUpdatedState(onToggleMenu)
    val latestOnOpenImage by rememberUpdatedState(onOpenInlineImage)

    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    val dragOffsetX = remember { Animatable(0f) }
    var isAnimatingTurn by remember { mutableStateOf(false) }

    // In-place zoom state for full-image comic pages (resets cleanly on page change)
    var comicScale by remember(currentPage.chapterIndex, currentPage.pageIndexInChapter) { mutableFloatStateOf(1f) }
    var comicOffsetX by remember(currentPage.chapterIndex, currentPage.pageIndexInChapter) { mutableFloatStateOf(0f) }
    var comicOffsetY by remember(currentPage.chapterIndex, currentPage.pageIndexInChapter) { mutableFloatStateOf(0f) }

    // High-res bitmap for full-image comic page
    var comicBitmap by remember(currentPage.chapterIndex, currentPage.pageIndexInChapter) {
        mutableStateOf<Bitmap?>(null)
    }
    LaunchedEffect(currentPage.chapterIndex, currentPage.pageIndexInChapter, viewportSize) {
        val singleImg = currentPage.singleImageSlice
        if (singleImg != null && viewportSize.width > 0 && viewportSize.height > 0) {
            comicBitmap = loadImage(
                singleImg.entryPath,
                (viewportSize.width * 2.2f).toInt().coerceAtMost(2400),
                (viewportSize.height * 2.2f).toInt().coerceAtMost(3200)
            )
        } else {
            comicBitmap = null
        }
    }

    fun clampComicOffsets(targetScale: Float, x: Float, y: Float): Offset {
        val maxX = ((viewportSize.width * (targetScale - 1f)) / 2f).coerceAtLeast(0f)
        val maxY = ((viewportSize.height * (targetScale - 1f)) / 2f).coerceAtLeast(0f)
        return Offset(x.coerceIn(-maxX, maxX), y.coerceIn(-maxY, maxY))
    }

    fun animatePageTurn(forward: Boolean) {
        if (isAnimatingTurn) return
        val w = viewportSize.width.toFloat().coerceAtLeast(1f)
        if (forward && latestNextPage == null) {
            latestOnNext() // emits LAST_PAGE toast
            return
        }
        if (!forward && latestPrevPage == null) {
            latestOnPrev() // emits FIRST_PAGE toast
            return
        }
        if (latestAnim == PageTurnAnimation.NONE) {
            if (forward) latestOnNext() else latestOnPrev()
            return
        }
        scope.launch {
            isAnimatingTurn = true
            try {
                val target = if (forward) -w else w
                dragOffsetX.animateTo(target, animationSpec = tween(durationMillis = 220))
                if (forward) latestOnNext() else latestOnPrev()
                dragOffsetX.snapTo(0f)
            } finally {
                isAnimatingTurn = false
            }
        }
    }

    val horizontalMarginPx = with(density) { horizontalMargin.toPx() }
    val headerHeightPx = with(density) { headerHeight.toPx() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(palette.background)
            .onSizeChanged { viewportSize = it }
            .pointerInput(currentPage.chapterIndex, currentPage.pageIndexInChapter) {
                var lastTapTime = 0L
                var lastTapPos = Offset.Zero
                var pendingSingleTapJob: Job? = null

                awaitEachGesture {
                    val firstDown = awaitFirstDown(requireUnconsumed = false)
                    if (isAnimatingTurn) return@awaitEachGesture

                    val downPos = firstDown.position
                    val isComicPage = latestCurrentPage.isFullImagePage
                    var moved = false
                    var multiTouch = false
                    var edgeOverDragX = 0f

                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break

                        // 2-finger pinch zoom directly on full-image comic pages
                        if (pressed.size >= 2 && isComicPage) {
                            multiTouch = true
                            moved = true
                            pendingSingleTapJob?.cancel()

                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val centroid = event.calculateCentroid(useCurrent = true)

                            val oldScale = comicScale
                            val newScale = (oldScale * zoomChange).coerceIn(1f, 4f)
                            val cx = viewportSize.width / 2f
                            val cy = viewportSize.height / 2f
                            val ratio = newScale / oldScale
                            val nextX = (comicOffsetX + panChange.x) * ratio + (centroid.x - cx) * (1f - ratio)
                            val nextY = (comicOffsetY + panChange.y) * ratio + (centroid.y - cy) * (1f - ratio)

                            comicScale = newScale
                            val clamped = clampComicOffsets(newScale, nextX, nextY)
                            comicOffsetX = clamped.x
                            comicOffsetY = clamped.y
                            event.changes.forEach { it.consume() }
                        } else if (!multiTouch) {
                            val change = pressed.first()
                            val delta = change.position - change.previousPosition
                            val distFromDown = (change.position - downPos).getDistance()
                            if (distFromDown > 14f) {
                                moved = true
                                pendingSingleTapJob?.cancel()
                            }

                            if (moved) {
                                if (isComicPage && comicScale > 1.03f) {
                                    // Pan zoomed comic image; track edge over-drag for seamless next/prev page
                                    val maxX = ((viewportSize.width * (comicScale - 1f)) / 2f).coerceAtLeast(0f)
                                    val desiredX = comicOffsetX + delta.x
                                    val clamped = clampComicOffsets(comicScale, desiredX, comicOffsetY + delta.y)
                                    comicOffsetX = clamped.x
                                    comicOffsetY = clamped.y

                                    if (desiredX > maxX) {
                                        edgeOverDragX += (desiredX - maxX)
                                    } else if (desiredX < -maxX) {
                                        edgeOverDragX += (desiredX + maxX)
                                    } else {
                                        edgeOverDragX = 0f
                                    }
                                    change.consume()
                                } else {
                                    // Normal horizontal page turn drag
                                    val newDrag = dragOffsetX.value + delta.x
                                    val clampedDrag = when {
                                        newDrag < 0f && latestNextPage == null -> newDrag.coerceAtLeast(-viewportSize.width * 0.14f)
                                        newDrag > 0f && latestPrevPage == null -> newDrag.coerceAtMost(viewportSize.width * 0.14f)
                                        else -> newDrag.coerceIn(-viewportSize.width.toFloat(), viewportSize.width.toFloat())
                                    }
                                    scope.launch { dragOffsetX.snapTo(clampedDrag) }
                                    change.consume()
                                }
                            }
                        }
                    }

                    // Gesture ended: resolve tap, double-tap, edge over-drag, or page-turn snap
                    if (!moved && !multiTouch) {
                        val width = viewportSize.width.toFloat().coerceAtLeast(1f)
                        if (isComicPage) {
                            val now = System.currentTimeMillis()
                            val isDoubleTap = (now - lastTapTime) < 320L &&
                                (downPos - lastTapPos).getDistance() < 140f
                            if (isDoubleTap) {
                                pendingSingleTapJob?.cancel()
                                lastTapTime = 0L
                                if (comicScale > 1.05f) {
                                    comicScale = 1f
                                    comicOffsetX = 0f
                                    comicOffsetY = 0f
                                } else {
                                    val target = 2.2f
                                    val cx = viewportSize.width / 2f
                                    val cy = viewportSize.height / 2f
                                    val clamped = clampComicOffsets(
                                        target,
                                        (cx - downPos.x) * (target - 1f),
                                        (cy - downPos.y) * (target - 1f)
                                    )
                                    comicScale = target
                                    comicOffsetX = clamped.x
                                    comicOffsetY = clamped.y
                                }
                            } else {
                                lastTapTime = now
                                lastTapPos = downPos
                                pendingSingleTapJob?.cancel()
                                pendingSingleTapJob = scope.launch {
                                    delay(330L)
                                    if (comicScale <= 1.05f) {
                                        when {
                                            downPos.x < width / 3f -> animatePageTurn(forward = false)
                                            downPos.x > width * 2f / 3f -> animatePageTurn(forward = true)
                                            else -> latestOnToggleMenu()
                                        }
                                    } else {
                                        latestOnToggleMenu()
                                    }
                                }
                            }
                        } else {
                            // Text / mixed page: check inline illustration hit FIRST, then 3-zone tap
                            val tappedImage = findTappedInlineImage(
                                page = latestCurrentPage,
                                tapX = downPos.x,
                                tapY = downPos.y,
                                contentLeftPx = horizontalMarginPx,
                                contentTopPx = headerHeightPx
                            )
                            if (tappedImage != null) {
                                latestOnOpenImage(tappedImage.entryPath, tappedImage.alt)
                            } else {
                                when {
                                    downPos.x < width / 3f -> animatePageTurn(forward = false)
                                    downPos.x > width * 2f / 3f -> animatePageTurn(forward = true)
                                    else -> latestOnToggleMenu()
                                }
                            }
                        }
                    } else if (isComicPage && comicScale > 1.03f) {
                        // Edge over-drag while zoomed turns page cleanly
                        if (edgeOverDragX < -150f && latestNextPage != null) {
                            comicScale = 1f
                            comicOffsetX = 0f
                            comicOffsetY = 0f
                            latestOnNext()
                        } else if (edgeOverDragX > 150f && latestPrevPage != null) {
                            comicScale = 1f
                            comicOffsetX = 0f
                            comicOffsetY = 0f
                            latestOnPrev()
                        }
                    } else if (!multiTouch) {
                        // Snap or finish drag page turn
                        val w = viewportSize.width.toFloat().coerceAtLeast(1f)
                        val threshold = w * 0.16f
                        val dx = dragOffsetX.value
                        scope.launch {
                            isAnimatingTurn = true
                            try {
                                when {
                                    dx < -threshold && latestNextPage != null -> {
                                        if (latestAnim != PageTurnAnimation.NONE) {
                                            dragOffsetX.animateTo(-w, tween(180))
                                        }
                                        latestOnNext()
                                        dragOffsetX.snapTo(0f)
                                    }
                                    dx > threshold && latestPrevPage != null -> {
                                        if (latestAnim != PageTurnAnimation.NONE) {
                                            dragOffsetX.animateTo(w, tween(180))
                                        }
                                        latestOnPrev()
                                        dragOffsetX.snapTo(0f)
                                    }
                                    else -> {
                                        if (dx < -threshold && latestNextPage == null) latestOnNext()
                                        if (dx > threshold && latestPrevPage == null) latestOnPrev()
                                        dragOffsetX.animateTo(0f, tween(160))
                                    }
                                }
                            } finally {
                                isAnimatingTurn = false
                            }
                        }
                    }
                }
            }
    ) {
        val widthPx = viewportSize.width.toFloat().coerceAtLeast(1f)
        val dx = if (pageTurnAnimation == PageTurnAnimation.NONE) 0f else dragOffsetX.value

        // Render underneath / neighbor page during active drag or turn animation
        if (dx < -0.5f && nextPage != null) {
            val nextTx = when (pageTurnAnimation) {
                PageTurnAnimation.SLIDE -> widthPx + dx
                PageTurnAnimation.COVER -> 0f
                PageTurnAnimation.NONE -> 0f
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { translationX = nextTx }
            ) {
                ReaderPageSurface(
                    page = nextPage,
                    chapterTitle = chapterTitle,
                    overallProgress = overallProgress,
                    clockText = clockText,
                    batteryPercent = batteryPercent,
                    config = config,
                    horizontalMargin = horizontalMargin,
                    headerHeight = headerHeight,
                    footerHeight = footerHeight,
                    palette = palette,
                    loadImage = loadImage
                )
            }
        }

        if (dx > 0.5f && previousPage != null && pageTurnAnimation == PageTurnAnimation.SLIDE) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { translationX = -widthPx + dx }
            ) {
                ReaderPageSurface(
                    page = previousPage,
                    chapterTitle = chapterTitle,
                    overallProgress = overallProgress,
                    clockText = clockText,
                    batteryPercent = batteryPercent,
                    config = config,
                    horizontalMargin = horizontalMargin,
                    headerHeight = headerHeight,
                    footerHeight = footerHeight,
                    palette = palette,
                    loadImage = loadImage
                )
            }
        }

        // Current page layer
        val currentTx = when {
            dx < 0f -> dx
            dx > 0f && pageTurnAnimation == PageTurnAnimation.SLIDE -> dx
            else -> 0f
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { translationX = currentTx }
        ) {
            if (currentPage.isFullImagePage) {
                ComicFullImagePage(
                    bitmap = comicBitmap,
                    alt = currentPage.singleImageSlice?.alt.orEmpty(),
                    scale = comicScale,
                    offsetX = comicOffsetX,
                    offsetY = comicOffsetY,
                    page = currentPage,
                    overallProgress = overallProgress,
                    clockText = clockText,
                    batteryPercent = batteryPercent,
                    horizontalMargin = horizontalMargin,
                    footerHeight = footerHeight,
                    palette = palette
                )
            } else {
                ReaderPageSurface(
                    page = currentPage,
                    chapterTitle = chapterTitle,
                    overallProgress = overallProgress,
                    clockText = clockText,
                    batteryPercent = batteryPercent,
                    config = config,
                    horizontalMargin = horizontalMargin,
                    headerHeight = headerHeight,
                    footerHeight = footerHeight,
                    palette = palette,
                    loadImage = loadImage
                )
            }

            // Soft right-edge paper shadow during Cover page turn (moving forward)
            if (dx < -0.5f && pageTurnAnimation == PageTurnAnimation.COVER) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .fillMaxHeight()
                        .width(14.dp)
                        .graphicsLayer { translationX = 14.dp.toPx() }
                        .background(
                            Brush.horizontalGradient(
                                listOf(Color(0x38000000), Color.Transparent)
                            )
                        )
                )
            }
        }

        // Incoming previous page sliding OVER current page for COVER animation
        if (dx > 0.5f && previousPage != null && pageTurnAnimation == PageTurnAnimation.COVER) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { translationX = -widthPx + dx }
            ) {
                ReaderPageSurface(
                    page = previousPage,
                    chapterTitle = chapterTitle,
                    overallProgress = overallProgress,
                    clockText = clockText,
                    batteryPercent = batteryPercent,
                    config = config,
                    horizontalMargin = horizontalMargin,
                    headerHeight = headerHeight,
                    footerHeight = footerHeight,
                    palette = palette,
                    loadImage = loadImage
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .fillMaxHeight()
                        .width(14.dp)
                        .graphicsLayer { translationX = 14.dp.toPx() }
                        .background(
                            Brush.horizontalGradient(
                                listOf(Color(0x38000000), Color.Transparent)
                            )
                        )
                )
            }
        }
    }
}

@Composable
private fun ComicFullImagePage(
    bitmap: Bitmap?,
    alt: String,
    scale: Float,
    offsetX: Float,
    offsetY: Float,
    page: ReaderPage,
    overallProgress: Float,
    clockText: String,
    batteryPercent: Int,
    horizontalMargin: Dp,
    footerHeight: Dp,
    palette: ReaderThemePalette
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds(),
            contentAlignment = Alignment.Center
        ) {
            if (bitmap != null && !bitmap.isRecycled) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = alt,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = offsetX
                            translationY = offsetY
                        }
                )
            } else {
                CircularProgressIndicator(color = palette.accent)
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(footerHeight)
                .padding(horizontal = horizontalMargin),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val pct = String.format(java.util.Locale.US, "%.1f%%", overallProgress * 100f)
            val zoomTag = if (scale > 1.05f) "  ${String.format(java.util.Locale.US, "%.1fx", scale)}" else ""
            Text(
                text = "${page.pageIndexInChapter + 1} / ${page.totalPagesInChapter}   $pct$zoomTag",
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
