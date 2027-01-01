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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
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
import com.sudu.reader.pluginapi.PaginatedPageTurnHost
import com.sudu.reader.pluginapi.ReaderController
import com.sudu.reader.pluginapi.ReaderPage
import com.sudu.reader.pluginapi.ReaderSessionState
import com.sudu.reader.pluginapi.ReaderThemePalette
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

/**
 * Unified horizontal paginated viewport supporting:
 * - Classic 3-zone tap (left=prev, center=menu, right=next) & 1:1 horizontal drag page turning.
 * - Three page-turn animations: SLIDE, COVER (with soft page shadow), and NONE.
 * - Seamless plugin page interception (e.g., ComicViewerPlugin) inside the same 3-page sliding
 *   container so comic & text pages share identical page-turn physics with zero flicker.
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
    getCachedImage: (entryPath: String, maxW: Int, maxH: Int) -> Bitmap? = { _, _, _ -> null },
    progressForPage: (ReaderPage) -> Float = { session.overallProgress },
    onNextPage: () -> Unit,
    onPreviousPage: () -> Unit,
    onToggleMenu: () -> Unit,
    onOpenInlineImage: (entryPath: String, alt: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    val currentPageKey = currentPage.chapterIndex to currentPage.pageIndexInChapter
    val currentInterceptor = remember(currentPage, pluginHost) {
        pluginHost.findPageInterceptor(currentPage)
    }

    val latestCurrentPage by rememberUpdatedState(currentPage)
    val latestPrevPage by rememberUpdatedState(session.previousPage)
    val latestNextPage by rememberUpdatedState(session.nextPage)
    val latestAnim by rememberUpdatedState(pageTurnAnimation)
    val latestOnNext by rememberUpdatedState(onNextPage)
    val latestOnPrev by rememberUpdatedState(onPreviousPage)
    val latestOnToggleMenu by rememberUpdatedState(onToggleMenu)
    val latestOnOpenImage by rememberUpdatedState(onOpenInlineImage)
    val latestController by rememberUpdatedState(controller)

    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    val dragOffsetX = remember { Animatable(0f) }
    var liveDragX by remember { mutableFloatStateOf(0f) }
    var dragVelocityX by remember { mutableFloatStateOf(0f) }
    var lastDragNano by remember { mutableLongStateOf(0L) }
    var isAnimatingTurn by remember { mutableStateOf(false) }
    // Keeps the outgoing slide parked until Compose receives the newly committed page key,
    // preventing any 1-frame snap-back flicker across chapter boundaries.
    var pendingCommitFromKey by remember { mutableStateOf<Pair<Int, Int>?>(null) }

    suspend fun commitPageAndResetOffset(forward: Boolean) {
        val oldKey = latestCurrentPage.chapterIndex to latestCurrentPage.pageIndexInChapter
        pendingCommitFromKey = oldKey
        if (forward) latestOnNext() else latestOnPrev()
        withTimeoutOrNull(250L) {
            snapshotFlow { latestCurrentPage.chapterIndex to latestCurrentPage.pageIndexInChapter }
                .first { it != oldKey }
        }
        dragOffsetX.snapTo(0f)
        liveDragX = 0f
        pendingCommitFromKey = null
    }

    fun applyHorizontalDragDelta(deltaX: Float) {
        if (isAnimatingTurn) return
        val w = viewportSize.width.toFloat().coerceAtLeast(1f)
        val now = System.nanoTime()
        if (lastDragNano != 0L) {
            val dtSec = ((now - lastDragNano) / 1_000_000_000f).coerceIn(0.004f, 0.1f)
            dragVelocityX = dragVelocityX * 0.45f + (deltaX / dtSec) * 0.55f
        }
        lastDragNano = now

        val newDrag = liveDragX + deltaX
        val clampedDrag = when {
            newDrag < 0f && latestNextPage == null -> newDrag.coerceAtLeast(-w * 0.14f)
            newDrag > 0f && latestPrevPage == null -> newDrag.coerceAtMost(w * 0.14f)
            else -> newDrag.coerceIn(-w, w)
        }
        liveDragX = clampedDrag
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            dragOffsetX.snapTo(clampedDrag)
        }
    }

    fun cancelHorizontalDrag() {
        dragVelocityX = 0f
        lastDragNano = 0L
        if (isAnimatingTurn) return
        if (abs(liveDragX) < 0.5f && abs(dragOffsetX.value) < 0.5f) {
            liveDragX = 0f
            return
        }
        scope.launch {
            isAnimatingTurn = true
            try {
                dragOffsetX.animateTo(0f, tween(150))
                liveDragX = 0f
            } finally {
                isAnimatingTurn = false
            }
        }
    }

    fun finishHorizontalDrag() {
        val velocity = dragVelocityX
        dragVelocityX = 0f
        lastDragNano = 0L
        if (isAnimatingTurn) return

        val w = viewportSize.width.toFloat().coerceAtLeast(1f)
        val threshold = w * 0.15f
        val dx = liveDragX
        val shouldGoNext = dx < -threshold || (dx < -w * 0.04f && velocity < -650f)
        val shouldGoPrev = dx > threshold || (dx > w * 0.04f && velocity > 650f)

        scope.launch {
            isAnimatingTurn = true
            try {
                when {
                    shouldGoNext && latestNextPage != null -> {
                        if (latestAnim == PageTurnAnimation.NONE) {
                            latestOnNext()
                            dragOffsetX.snapTo(0f)
                            liveDragX = 0f
                        } else {
                            dragOffsetX.animateTo(-w, tween(180))
                            commitPageAndResetOffset(forward = true)
                        }
                    }
                    shouldGoPrev && latestPrevPage != null -> {
                        if (latestAnim == PageTurnAnimation.NONE) {
                            latestOnPrev()
                            dragOffsetX.snapTo(0f)
                            liveDragX = 0f
                        } else {
                            dragOffsetX.animateTo(w, tween(180))
                            commitPageAndResetOffset(forward = false)
                        }
                    }
                    else -> {
                        if (shouldGoNext && latestNextPage == null) latestOnNext()
                        if (shouldGoPrev && latestPrevPage == null) latestOnPrev()
                        dragOffsetX.animateTo(0f, tween(160))
                        liveDragX = 0f
                    }
                }
            } finally {
                isAnimatingTurn = false
            }
        }
    }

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
                commitPageAndResetOffset(forward = forward)
            } finally {
                isAnimatingTurn = false
            }
        }
    }

    val pageTurnHost = remember {
        object : PaginatedPageTurnHost {
            override fun onHorizontalDragDelta(deltaX: Float) {
                latestController.closeMenu()
                applyHorizontalDragDelta(deltaX)
            }

            override fun onHorizontalDragEnd() = finishHorizontalDrag()

            override fun onHorizontalDragCancel() = cancelHorizontalDrag()

            override fun requestAnimatedPageTurn(forward: Boolean) {
                latestController.closeMenu()
                animatePageTurn(forward)
            }
        }
    }

    val horizontalMarginPx = with(density) { horizontalMargin.toPx() }
    val headerHeightPx = with(density) { headerHeight.toPx() }

    val textGestureModifier = if (currentInterceptor == null) {
        Modifier.pointerInput(currentPage.chapterIndex, currentPage.pageIndexInChapter) {
            awaitEachGesture {
                val firstDown = awaitFirstDown(requireUnconsumed = false)
                if (isAnimatingTurn) return@awaitEachGesture

                val downPos = firstDown.position
                var moved = false
                var initialFlushed = false

                while (true) {
                    val event = awaitPointerEvent()
                    val pressed = event.changes.filter { it.pressed }
                    if (pressed.isEmpty()) break

                    val change = pressed.first()
                    val delta = change.position - change.previousPosition
                    if (!moved && (change.position - downPos).getDistance() > 14f) {
                        moved = true
                    }
                    if (moved) {
                        if (!initialFlushed) {
                            initialFlushed = true
                            latestController.closeMenu()
                            applyHorizontalDragDelta(change.position.x - downPos.x)
                        } else {
                            applyHorizontalDragDelta(delta.x)
                        }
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
                    finishHorizontalDrag()
                }
            }
        }
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(palette.background)
            .onSizeChanged { viewportSize = it }
            .then(textGestureModifier)
    ) {
        val widthPx = viewportSize.width.toFloat().coerceAtLeast(1f)
        val rawDx = if (pendingCommitFromKey != null && currentPageKey != pendingCommitFromKey) {
            0f
        } else {
            dragOffsetX.value
        }
        val dx = if (pageTurnAnimation == PageTurnAnimation.NONE) 0f else rawDx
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
                PaginatedPageSlot(
                    page = nextPage,
                    session = session,
                    config = config,
                    horizontalMargin = horizontalMargin,
                    headerHeight = headerHeight,
                    footerHeight = footerHeight,
                    palette = palette,
                    pluginHost = pluginHost,
                    controller = controller,
                    pageTurnHost = pageTurnHost,
                    isActivePage = false,
                    loadImage = loadImage,
                    getCachedImage = getCachedImage,
                    progressForPage = progressForPage,
                    onToggleMenu = onToggleMenu
                )
            }
        }

        if (dx > 0.5f && previousPage != null && pageTurnAnimation == PageTurnAnimation.SLIDE) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { translationX = -widthPx + dx }
            ) {
                PaginatedPageSlot(
                    page = previousPage,
                    session = session,
                    config = config,
                    horizontalMargin = horizontalMargin,
                    headerHeight = headerHeight,
                    footerHeight = footerHeight,
                    palette = palette,
                    pluginHost = pluginHost,
                    controller = controller,
                    pageTurnHost = pageTurnHost,
                    isActivePage = false,
                    loadImage = loadImage,
                    getCachedImage = getCachedImage,
                    progressForPage = progressForPage,
                    onToggleMenu = onToggleMenu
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
            PaginatedPageSlot(
                page = currentPage,
                session = session,
                config = config,
                horizontalMargin = horizontalMargin,
                headerHeight = headerHeight,
                footerHeight = footerHeight,
                palette = palette,
                pluginHost = pluginHost,
                controller = controller,
                pageTurnHost = pageTurnHost,
                isActivePage = true,
                loadImage = loadImage,
                getCachedImage = getCachedImage,
                progressForPage = progressForPage,
                onToggleMenu = onToggleMenu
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
                PaginatedPageSlot(
                    page = previousPage,
                    session = session,
                    config = config,
                    horizontalMargin = horizontalMargin,
                    headerHeight = headerHeight,
                    footerHeight = footerHeight,
                    palette = palette,
                    pluginHost = pluginHost,
                    controller = controller,
                    pageTurnHost = pageTurnHost,
                    isActivePage = false,
                    loadImage = loadImage,
                    getCachedImage = getCachedImage,
                    progressForPage = progressForPage,
                    onToggleMenu = onToggleMenu
                )
                PageEdgeShadow(modifier = Modifier.align(Alignment.CenterEnd))
            }
        }
    }
}

@Composable
private fun PaginatedPageSlot(
    page: ReaderPage,
    session: ReaderSessionState,
    config: PaginationConfig,
    horizontalMargin: Dp,
    headerHeight: Dp,
    footerHeight: Dp,
    palette: ReaderThemePalette,
    pluginHost: PluginHost,
    controller: ReaderController,
    pageTurnHost: PaginatedPageTurnHost,
    isActivePage: Boolean,
    loadImage: suspend (entryPath: String, maxW: Int, maxH: Int) -> Bitmap?,
    getCachedImage: (entryPath: String, maxW: Int, maxH: Int) -> Bitmap?,
    progressForPage: (ReaderPage) -> Float,
    onToggleMenu: () -> Unit
) {
    val pageProgress = remember(page, session.overallProgress, isActivePage) {
        if (isActivePage) session.overallProgress else progressForPage(page)
    }
    val interceptor = remember(page, pluginHost) {
        pluginHost.findPageInterceptor(page)
    }
    if (interceptor != null) {
        val pageSession = if (isActivePage) session else session.copy(overallProgress = pageProgress)
        interceptor.RenderPage(
            page = page,
            state = pageSession,
            palette = palette,
            horizontalMargin = horizontalMargin,
            footerHeight = footerHeight,
            controller = controller,
            pageTurnHost = pageTurnHost,
            isActivePage = isActivePage,
            onToggleMenu = onToggleMenu
        )
    } else {
        val chapterTitle = session.chapters.getOrNull(page.chapterIndex)?.title ?: session.currentChapterTitle
        ReaderPageSurface(
            page = page,
            chapterTitle = chapterTitle,
            overallProgress = pageProgress,
            clockText = session.clockText,
            batteryPercent = session.batteryPercent,
            config = config,
            horizontalMargin = horizontalMargin,
            headerHeight = headerHeight,
            footerHeight = footerHeight,
            palette = palette,
            loadImage = loadImage,
            getCachedImage = getCachedImage
        )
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
