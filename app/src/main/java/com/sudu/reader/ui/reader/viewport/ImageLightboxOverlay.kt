package com.sudu.reader.ui.reader.viewport

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sudu.reader.R
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Full-screen high-resolution Image Lightbox for inline illustrations inside text-heavy EPUBs.
 * Supports pinch-to-zoom (1x..5x), double-tap zoom (1x <-> 2.5x), single-finger pan when zoomed,
 * and single-tap / downward swipe / Back press to dismiss smoothly.
 */
@Composable
fun ImageLightboxOverlay(
    entryPath: String,
    altText: String,
    loadHighResImage: suspend (entryPath: String, maxW: Int, maxH: Int) -> Bitmap?,
    onDismiss: () -> Unit
) {
    BackHandler(onBack = onDismiss)

    var bitmap by remember(entryPath) { mutableStateOf<Bitmap?>(null) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }
    val dismissDragY = remember { Animatable(0f) }

    val scope = rememberCoroutineScope()

    LaunchedEffect(entryPath) {
        bitmap = loadHighResImage(entryPath, 2400, 3200)
    }

    fun clampOffsets(targetScale: Float, x: Float, y: Float): Offset {
        val maxX = ((containerSize.width * (targetScale - 1f)) / 2f).coerceAtLeast(0f)
        val maxY = ((containerSize.height * (targetScale - 1f)) / 2f).coerceAtLeast(0f)
        return Offset(x.coerceIn(-maxX, maxX), y.coerceIn(-maxY, maxY))
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xEB0A0A0A))
            .onSizeChanged { containerSize = it }
            .pointerInput(entryPath) {
                var lastTapTime = 0L
                var lastTapPos = Offset.Zero
                var pendingSingleTapJob: Job? = null

                awaitEachGesture {
                    val firstDown = awaitFirstDown(requireUnconsumed = false)
                    val downPos = firstDown.position
                    var moved = false
                    var multiTouch = false
                    var totalDragY = 0f

                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break

                        if (pressed.size >= 2) {
                            multiTouch = true
                            moved = true
                            pendingSingleTapJob?.cancel()
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val centroid = event.calculateCentroid(useCurrent = true)

                            val oldScale = scale
                            val newScale = (oldScale * zoomChange).coerceIn(1f, 5f)
                            val cx = containerSize.width / 2f
                            val cy = containerSize.height / 2f
                            val scaleFactor = newScale / oldScale
                            val nextX = (offsetX + panChange.x) * scaleFactor + (centroid.x - cx) * (1f - scaleFactor)
                            val nextY = (offsetY + panChange.y) * scaleFactor + (centroid.y - cy) * (1f - scaleFactor)

                            scale = newScale
                            val clamped = clampOffsets(newScale, nextX, nextY)
                            offsetX = clamped.x
                            offsetY = clamped.y
                            event.changes.forEach { it.consume() }
                        } else if (!multiTouch) {
                            val change = pressed.first()
                            val delta = change.position - change.previousPosition
                            if (abs(change.position.x - downPos.x) > 14f || abs(change.position.y - downPos.y) > 14f) {
                                moved = true
                                pendingSingleTapJob?.cancel()
                            }
                            if (moved) {
                                if (scale > 1.02f) {
                                    val clamped = clampOffsets(scale, offsetX + delta.x, offsetY + delta.y)
                                    offsetX = clamped.x
                                    offsetY = clamped.y
                                } else {
                                    totalDragY += delta.y
                                    scope.launch { dismissDragY.snapTo(totalDragY.coerceAtLeast(0f)) }
                                }
                                change.consume()
                            }
                        }
                    }

                    if (!moved && !multiTouch) {
                        val now = System.currentTimeMillis()
                        val isDoubleTap = (now - lastTapTime) < 320L &&
                            (downPos - lastTapPos).getDistance() < 140f
                        if (isDoubleTap) {
                            pendingSingleTapJob?.cancel()
                            lastTapTime = 0L
                            if (scale > 1.05f) {
                                scale = 1f
                                offsetX = 0f
                                offsetY = 0f
                            } else {
                                val targetScale = 2.5f
                                val cx = containerSize.width / 2f
                                val cy = containerSize.height / 2f
                                val clamped = clampOffsets(
                                    targetScale,
                                    (cx - downPos.x) * (targetScale - 1f),
                                    (cy - downPos.y) * (targetScale - 1f)
                                )
                                scale = targetScale
                                offsetX = clamped.x
                                offsetY = clamped.y
                            }
                        } else {
                            lastTapTime = now
                            lastTapPos = downPos
                            pendingSingleTapJob?.cancel()
                            pendingSingleTapJob = scope.launch {
                                delay(330L)
                                if (scale <= 1.05f) {
                                    onDismiss()
                                }
                            }
                        }
                    } else if (scale <= 1.02f) {
                        if (totalDragY > 180f) {
                            onDismiss()
                        } else {
                            scope.launch { dismissDragY.animateTo(0f, tween(180)) }
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        val bmp = bitmap
        if (bmp != null && !bmp.isRecycled) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = altText,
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
        } else {
            CircularProgressIndicator(color = Color.White)
        }

        // Top-right close button
        Surface(
            color = Color(0x66000000),
            shape = CircleShape,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .displayCutoutPadding()
                .statusBarsPadding()
                .padding(16.dp)
        ) {
            IconButton(onClick = onDismiss) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.action_close),
                    tint = Color.White
                )
            }
        }

        // Bottom hint or alt caption
        Text(
            text = altText.ifBlank { stringResource(R.string.reader_image_zoom_hint) },
            color = Color(0xCCFFFFFF),
            fontSize = 12.sp,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 24.dp, vertical = 28.dp)
        )
    }
}
