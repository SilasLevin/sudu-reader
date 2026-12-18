package com.sudu.reader.core.ui.reader.viewport

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.sudu.reader.core.data.prefs.PageTurnAnimation
import com.sudu.reader.core.engine.pagination.PaginationConfig
import com.sudu.reader.core.plugin.PluginHost
import com.sudu.reader.pluginapi.ReaderController
import com.sudu.reader.pluginapi.ReaderPage
import com.sudu.reader.pluginapi.ReaderSessionState
import com.sudu.reader.pluginapi.ReaderThemePalette
import kotlinx.coroutines.launch

/**
 * Clean, core horizontal paginated viewport supporting:
 * - Classic 3-zone tap (left=prev, center=menu, right=next) & horizontal drag page turning.
 * - Three page-turn animations: SLIDE, COVER (with soft page shadow), and NONE.
 * - Plugin page interception: if an enabled plugin (such as ComicViewerPlugin) claims the
 *   current page via [com.sudu.reader.pluginapi.PaginatedPageInterceptor], it renders and handles
 *   specialized gestures directly without bloating core paging logic.
 */
@Composable
fun PaginatedReaderView(
    session: ReaderSessionState,
    currentPage: ReaderPage,
    config: PaginationConfig,
    horizontalMargin: Dp,
    headerHeight: Dp,
    footerHeight: Dp,
    palette: ReaderThemePalette,
    pageTurnAnimation: PageTurnAnimation,
    pluginHost: PluginHost,
    controller: ReaderController,
    loadImage: suspend (entryPath: String, maxW: Int, maxH: Int) -> Bitmap?,
    onNextPage: () -> Unit,
    onPreviousPage: () -> Unit,
    onToggleMenu: () -> Unit,
    onOpenInlineImage: (entryPath: String, alt: String) -> Unit,
    modifier: Modifier = Modifier
) {
    // Allow specialized plugins (e.g. ComicViewerPlugin) to take over matching pages cleanly
    val interceptor = remember(currentPage, pluginHost) {
        pluginHost.findPageInterceptor(currentPage)
    }
    if (interceptor != null) {
        interceptor.RenderPage(
            page = currentPage,
            state = session,
            palette = palette,
            horizontalMargin = horizontalMargin,
            footerHeight = footerHeight,
            controller = controller,
            onToggleMenu = onToggleMenu
        )
        return
    }

    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    val latestCurrentPage by rememberUpdatedState(currentPage)
    val latestPrevPage by rememberUpdatedState(session.previousPage)
    val latestNextPage by rememberUpdatedState(session.nextPage)
    val latestAnim by rememberUpdatedState(pageTurnAnimation)
    val latestOnNext by rememberUpdatedState(onNextPage)
    val latestOnPrev by rememberUpdatedState(onPreviousPage)
    val latestOnToggleMenu by rememberUpdatedState(onToggleMenu)
    val latestOnOpenImage by rememberUpdatedState(onOpenInlineImage)

    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    val dragOffsetX = remember { Animatable(0f) }
    var isAnimatingTurn by remember { mutableStateOf(false) }

    fun animatePageTurn(forward: Boolean) {
        if (isAnimatingTurn) return
        val w = viewportSize.width.toFloat().coerceAtLeast(1f)
        if (forward && latestNextPage == null) {
            latestOnNext()
            return
        }
        if (!forward && latestPrevPage == null) {
            latestOnPrev()
            return
        }
        if (latestAnim == PageTurnAnimation.NONE) {
            if (forward) latestOnNext() else latestOnPrev()
            return
        }
        scope.launch {
            isAnimatingTurn = true
            try {
                dragOffsetX.animateTo(if (forward) -w else w, animationSpec = tween(durationMillis = 220))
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
                awaitEachGesture {
                    val firstDown = awaitFirstDown(requireUnconsumed = false)
                    if (isAnimatingTurn) return@awaitEachGesture

                    val downPos = firstDown.position
                    var moved = false

                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break

                        val change = pressed.first()
                        val delta = change.position - change.previousPosition
                        if ((change.position - downPos).getDistance() > 14f) {
                            moved = true
                        }
                        if (moved) {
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

                    if (!moved) {
                        val width = viewportSize.width.toFloat().coerceAtLeast(1f)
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
                    } else {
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
        val previousPage = session.previousPage
        val nextPage = session.nextPage

        if (dx < -0.5f && nextPage != null) {
            val nextTx = when (pageTurnAnimation) {
                PageTurnAnimation.SLIDE -> widthPx + dx
                PageTurnAnimation.COVER, PageTurnAnimation.NONE -> 0f
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { translationX = nextTx }
            ) {
                ReaderPageSurface(
                    page = nextPage,
                    chapterTitle = session.currentChapterTitle,
                    overallProgress = session.overallProgress,
                    clockText = session.clockText,
                    batteryPercent = session.batteryPercent,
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
                    chapterTitle = session.currentChapterTitle,
                    overallProgress = session.overallProgress,
                    clockText = session.clockText,
                    batteryPercent = session.batteryPercent,
                    config = config,
                    horizontalMargin = horizontalMargin,
                    headerHeight = headerHeight,
                    footerHeight = footerHeight,
                    palette = palette,
                    loadImage = loadImage
                )
            }
        }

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
            ReaderPageSurface(
                page = currentPage,
                chapterTitle = session.currentChapterTitle,
                overallProgress = session.overallProgress,
                clockText = session.clockText,
                batteryPercent = session.batteryPercent,
                config = config,
                horizontalMargin = horizontalMargin,
                headerHeight = headerHeight,
                footerHeight = footerHeight,
                palette = palette,
                loadImage = loadImage
            )

            if (dx < -0.5f && pageTurnAnimation == PageTurnAnimation.COVER) {
                PageEdgeShadow(modifier = Modifier.align(Alignment.CenterEnd))
            }
        }

        if (dx > 0.5f && previousPage != null && pageTurnAnimation == PageTurnAnimation.COVER) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { translationX = -widthPx + dx }
            ) {
                ReaderPageSurface(
                    page = previousPage,
                    chapterTitle = session.currentChapterTitle,
                    overallProgress = session.overallProgress,
                    clockText = session.clockText,
                    batteryPercent = session.batteryPercent,
                    config = config,
                    horizontalMargin = horizontalMargin,
                    headerHeight = headerHeight,
                    footerHeight = footerHeight,
                    palette = palette,
                    loadImage = loadImage
                )
                PageEdgeShadow(modifier = Modifier.align(Alignment.CenterEnd))
            }
        }
    }
}

@Composable
private fun PageEdgeShadow(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxHeight()
            .width(14.dp)
            .graphicsLayer { translationX = 14.dp.toPx() }
            .background(Brush.horizontalGradient(listOf(Color(0x38000000), Color.Transparent)))
    )
}
