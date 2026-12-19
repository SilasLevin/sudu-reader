package com.sudu.reader.plugins.comic

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Unified pinch-zoom, optional double-tap zoom, pan, and real-time horizontal drag/dismiss
 * gesture container shared by full-image comic pages and the inline illustration lightbox.
 */
@Composable
internal fun ZoomableImageBox(
    key: Any,
    bitmap: Bitmap?,
    contentDescription: String,
    maxScale: Float,
    doubleTapScale: Float,
    indicatorColor: Color,
    showLoadingIndicator: Boolean = true,
    enableDoubleTapZoom: Boolean = true,
    enableVerticalDismiss: Boolean = false,
    onScaleChanged: (Float) -> Unit = {},
    onSingleTapAt1x: (tapPos: Offset, containerSize: IntSize) -> Unit = { _, _ -> },
    onSingleTapZoomed: () -> Unit = {},
    onHorizontalDragDelta: ((deltaX: Float) -> Unit)? = null,
    onHorizontalDragEnd: (() -> Unit)? = null,
    onHorizontalDragCancel: (() -> Unit)? = null,
    onHorizontalSwipeAt1x: (deltaX: Float) -> Unit = {},
    onZoomedEdgeOverDragX: (overDragX: Float) -> Unit = {},
    onVerticalDismiss: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var scale by remember(key) { mutableFloatStateOf(1f) }
    var offsetX by remember(key) { mutableFloatStateOf(0f) }
    var offsetY by remember(key) { mutableFloatStateOf(0f) }
    val dismissDragY = remember(key) { Animatable(0f) }

    val latestOnScale by rememberUpdatedState(onScaleChanged)
    val latestOnSingleTap1x by rememberUpdatedState(onSingleTapAt1x)
    val latestOnSingleTapZoomed by rememberUpdatedState(onSingleTapZoomed)
    val latestOnDragDelta by rememberUpdatedState(onHorizontalDragDelta)
    val latestOnDragEnd by rememberUpdatedState(onHorizontalDragEnd)
    val latestOnDragCancel by rememberUpdatedState(onHorizontalDragCancel)
    val latestOnSwipe1x by rememberUpdatedState(onHorizontalSwipeAt1x)
    val latestOnEdgeOverDrag by rememberUpdatedState(onZoomedEdgeOverDragX)
    val latestOnVerticalDismiss by rememberUpdatedState(onVerticalDismiss)

    fun clampOffsets(targetScale: Float, x: Float, y: Float): Offset {
        val maxX = ((containerSize.width * (targetScale - 1f)) / 2f).coerceAtLeast(0f)
        val maxY = ((containerSize.height * (targetScale - 1f)) / 2f).coerceAtLeast(0f)
        return Offset(x.coerceIn(-maxX, maxX), y.coerceIn(-maxY, maxY))
    }

    fun resetZoom() {
        scale = 1f
        offsetX = 0f
        offsetY = 0f
        latestOnScale(1f)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .onSizeChanged { containerSize = it }
            .pointerInput(key, enableDoubleTapZoom, enableVerticalDismiss) {
                var lastTapTime = 0L
                var lastTapPos = Offset.Zero
                var pendingSingleTapJob: Job? = null

                awaitEachGesture {
                    val firstDown = awaitFirstDown(requireUnconsumed = false)
                    val downPos = firstDown.position
                    var moved = false
                    var multiTouch = false
                    var totalDragX = 0f
                    var totalDragY = 0f
                    var edgeOverDragX = 0f
                    var forwardingHorizontalDrag = false
                    var forwardingEdgeTurn = false
                    var initialHorizontalFlushed = false

                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break

                        if (pressed.size >= 2) {
                            if (forwardingHorizontalDrag || forwardingEdgeTurn) {
                                forwardingHorizontalDrag = false
                                forwardingEdgeTurn = false
                                latestOnDragCancel?.invoke()
                            }
                            multiTouch = true
                            moved = true
                            pendingSingleTapJob?.cancel()

                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val centroid = event.calculateCentroid(useCurrent = true)

                            val oldScale = scale
                            val newScale = (oldScale * zoomChange).coerceIn(1f, maxScale)
                            val cx = containerSize.width / 2f
                            val cy = containerSize.height / 2f
                            val ratio = newScale / oldScale
                            val nextX = (offsetX + panChange.x) * ratio + (centroid.x - cx) * (1f - ratio)
                            val nextY = (offsetY + panChange.y) * ratio + (centroid.y - cy) * (1f - ratio)

                            scale = newScale
                            val clamped = clampOffsets(newScale, nextX, nextY)
                            offsetX = clamped.x
                            offsetY = clamped.y
                            latestOnScale(newScale)
                            event.changes.forEach { it.consume() }
                        } else if (!multiTouch) {
                            val change = pressed.first()
                            val delta = change.position - change.previousPosition
                            if (!moved && (change.position - downPos).getDistance() > 14f) {
                                moved = true
                                pendingSingleTapJob?.cancel()
                            }
                            if (moved) {
                                if (scale > 1.03f) {
                                    val maxX = ((containerSize.width * (scale - 1f)) / 2f).coerceAtLeast(0f)
                                    val dragHost = latestOnDragDelta
                                    if (forwardingEdgeTurn && dragHost != null) {
                                        val prevOver = edgeOverDragX
                                        edgeOverDragX += delta.x
                                        // If user pulls back across 0, cancel the edge turn and return to pan
                                        if ((prevOver > 0f && edgeOverDragX <= 0f) || (prevOver < 0f && edgeOverDragX >= 0f)) {
                                            dragHost(-prevOver)
                                            forwardingEdgeTurn = false
                                            edgeOverDragX = 0f
                                        } else {
                                            dragHost(delta.x)
                                        }
                                    } else {
                                        val desiredX = offsetX + delta.x
                                        val clamped = clampOffsets(scale, desiredX, offsetY + delta.y)
                                        offsetX = clamped.x
                                        offsetY = clamped.y

                                        val excess = when {
                                            desiredX > maxX -> desiredX - maxX
                                            desiredX < -maxX -> desiredX + maxX
                                            else -> 0f
                                        }
                                        if (excess != 0f) {
                                            edgeOverDragX += excess
                                            if (dragHost != null && abs(edgeOverDragX) > 24f) {
                                                forwardingEdgeTurn = true
                                                dragHost(edgeOverDragX)
                                            }
                                        } else {
                                            edgeOverDragX = 0f
                                        }
                                    }
                                } else {
                                    totalDragX += delta.x
                                    totalDragY += delta.y
                                    val dragHost = latestOnDragDelta
                                    if (dragHost != null && !enableVerticalDismiss) {
                                        forwardingHorizontalDrag = true
                                        if (!initialHorizontalFlushed) {
                                            initialHorizontalFlushed = true
                                            dragHost(change.position.x - downPos.x)
                                        } else {
                                            dragHost(delta.x)
                                        }
                                    } else if (enableVerticalDismiss) {
                                        scope.launch { dismissDragY.snapTo(totalDragY.coerceAtLeast(0f)) }
                                    }
                                }
                                change.consume()
                            }
                        }
                    }

                    if (multiTouch && scale < 1.03f) {
                        resetZoom()
                    }

                    if (!moved && !multiTouch) {
                        if (!enableDoubleTapZoom) {
                            if (scale <= 1.05f) {
                                latestOnSingleTap1x(downPos, containerSize)
                            } else {
                                latestOnSingleTapZoomed()
                            }
                        } else {
                            val now = System.currentTimeMillis()
                            val isDoubleTap = (now - lastTapTime) < 320L &&
                                (downPos - lastTapPos).getDistance() < 140f
                            if (isDoubleTap) {
                                pendingSingleTapJob?.cancel()
                                lastTapTime = 0L
                                if (scale > 1.05f) {
                                    resetZoom()
                                } else {
                                    val cx = containerSize.width / 2f
                                    val cy = containerSize.height / 2f
                                    val clamped = clampOffsets(
                                        doubleTapScale,
                                        (cx - downPos.x) * (doubleTapScale - 1f),
                                        (cy - downPos.y) * (doubleTapScale - 1f)
                                    )
                                    scale = doubleTapScale
                                    offsetX = clamped.x
                                    offsetY = clamped.y
                                    latestOnScale(doubleTapScale)
                                }
                            } else {
                                lastTapTime = now
                                lastTapPos = downPos
                                pendingSingleTapJob?.cancel()
                                pendingSingleTapJob = scope.launch {
                                    delay(330L)
                                    if (scale <= 1.05f) {
                                        latestOnSingleTap1x(downPos, containerSize)
                                    } else {
                                        latestOnSingleTapZoomed()
                                    }
                                }
                            }
                        }
                    } else if (forwardingHorizontalDrag || forwardingEdgeTurn) {
                        latestOnDragEnd?.invoke()
                    } else if (scale > 1.03f) {
                        if (abs(edgeOverDragX) > 150f) {
                            resetZoom()
                            latestOnEdgeOverDrag(edgeOverDragX)
                        }
                    } else if (!multiTouch) {
                        if (enableVerticalDismiss && totalDragY > 180f) {
                            latestOnVerticalDismiss()
                        } else {
                            if (enableVerticalDismiss) {
                                scope.launch { dismissDragY.animateTo(0f, tween(180)) }
                            }
                            val swipeThreshold = containerSize.width * 0.16f
                            if (abs(totalDragX) > swipeThreshold && abs(totalDragX) > abs(totalDragY)) {
                                latestOnSwipe1x(totalDragX)
                            }
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        if (bitmap != null && !bitmap.isRecycled) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = contentDescription,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offsetX
                        translationY = offsetY + dismissDragY.value
                    }
            )
        } else if (showLoadingIndicator) {
            CircularProgressIndicator(color = indicatorColor)
        }
    }
}
