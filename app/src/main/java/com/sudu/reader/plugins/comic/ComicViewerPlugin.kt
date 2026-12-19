package com.sudu.reader.plugins.comic

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sudu.reader.R
import com.sudu.reader.pluginapi.InlineImageOverlayHandler
import com.sudu.reader.pluginapi.PaginatedPageInterceptor
import com.sudu.reader.pluginapi.PaginatedPageTurnHost
import com.sudu.reader.pluginapi.PluginCategory
import com.sudu.reader.pluginapi.PluginMetadata
import com.sudu.reader.pluginapi.ReaderController
import com.sudu.reader.pluginapi.ReaderImageDefaults
import com.sudu.reader.pluginapi.ReaderPage
import com.sudu.reader.pluginapi.ReaderSessionState
import com.sudu.reader.pluginapi.ReaderThemePalette
import com.sudu.reader.pluginapi.SuDuPlugin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Built-in reference plugin: Comic full-page pinch zoom & inline illustration lightbox.
 *
 * Isolates all comic/image-centric gesture complexity outside core pagination:
 * - [PaginatedPageInterceptor]: takes over single-image comic pages for 1x..4x pinch zoom,
 *   pan, and zoomed edge over-drag paging while seamlessly driving the host's unified
 *   SLIDE/COVER/NONE page-turn animations with 0ms tap responsiveness.
 * - [InlineImageOverlayHandler]: opens a high-res zoomable lightbox when tapping inline images.
 */
class ComicViewerPlugin : SuDuPlugin {

    override val metadata = PluginMetadata(
        id = "comic-viewer",
        name = "Comic & Image Zoom",
        summary = "Pinch-to-zoom and edge over-drag paging for full-page comics, plus a high-res lightbox for inline illustrations.",
        version = "1.0.0",
        author = "SuDu",
        category = PluginCategory.COMIC_MEDIA,
        enabledByDefault = true,
        capabilities = listOf("Comic Pages", "Image Lightbox"),
        nameRes = R.string.plugin_comic_name,
        summaryRes = R.string.plugin_comic_summary,
        capabilityResIds = listOf(
            R.string.plugin_comic_cap_page,
            R.string.plugin_comic_cap_lightbox
        )
    )

    override fun paginatedPageInterceptors(): List<PaginatedPageInterceptor> = listOf(
        object : PaginatedPageInterceptor {
            override fun handlesPage(page: ReaderPage): Boolean = page.isFullImagePage

            @Composable
            override fun RenderPage(
                page: ReaderPage,
                state: ReaderSessionState,
                palette: ReaderThemePalette,
                horizontalMargin: Dp,
                footerHeight: Dp,
                controller: ReaderController,
                pageTurnHost: PaginatedPageTurnHost,
                isActivePage: Boolean,
                onToggleMenu: () -> Unit
            ) {
                ComicFullImagePageView(
                    page = page,
                    state = state,
                    palette = palette,
                    horizontalMargin = horizontalMargin,
                    footerHeight = footerHeight,
                    controller = controller,
                    pageTurnHost = pageTurnHost,
                    isActivePage = isActivePage,
                    onToggleMenu = onToggleMenu
                )
            }
        }
    )

    override fun inlineImageOverlayHandler(): InlineImageOverlayHandler = object : InlineImageOverlayHandler {
        @Composable
        override fun RenderLightbox(
            entryPath: String,
            altText: String,
            controller: ReaderController,
            onDismiss: () -> Unit
        ) {
            ComicImageLightbox(
                entryPath = entryPath,
                altText = altText,
                controller = controller,
                onDismiss = onDismiss
            )
        }
    }
}

@Composable
private fun ComicFullImagePageView(
    page: ReaderPage,
    state: ReaderSessionState,
    palette: ReaderThemePalette,
    horizontalMargin: Dp,
    footerHeight: Dp,
    controller: ReaderController,
    pageTurnHost: PaginatedPageTurnHost,
    isActivePage: Boolean,
    onToggleMenu: () -> Unit
) {
    val slice = page.singleImageSlice
    val pageKey = "${page.chapterIndex}_${page.pageIndexInChapter}_${slice?.entryPath.orEmpty()}"
    var bitmap by remember(pageKey) {
        mutableStateOf(
            slice?.let {
                controller.getCachedImage(
                    it.entryPath,
                    ReaderImageDefaults.COMIC_MAX_WIDTH_PX,
                    ReaderImageDefaults.COMIC_MAX_HEIGHT_PX
                )
            }
        )
    }
    var showSpinner by remember(pageKey) { mutableStateOf(false) }
    var scale by remember(pageKey) { mutableFloatStateOf(1f) }

    LaunchedEffect(pageKey) {
        val current = bitmap
        if (current != null && !current.isRecycled) {
            showSpinner = false
            return@LaunchedEffect
        }
        val spinnerJob = launch {
            delay(140L)
            showSpinner = true
        }
        val loaded = if (slice != null) {
            controller.loadImage(
                slice.entryPath,
                ReaderImageDefaults.COMIC_MAX_WIDTH_PX,
                ReaderImageDefaults.COMIC_MAX_HEIGHT_PX
            )
        } else {
            null
        }
        spinnerJob.cancel()
        bitmap = loaded
        showSpinner = false
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        if (isActivePage) {
            ZoomableImageBox(
                key = pageKey,
                bitmap = bitmap,
                contentDescription = slice?.alt.orEmpty(),
                maxScale = 4f,
                doubleTapScale = 2.2f,
                indicatorColor = palette.accent,
                showLoadingIndicator = showSpinner,
                enableDoubleTapZoom = false,
                onScaleChanged = { scale = it },
                onSingleTapAt1x = { tapPos, size ->
                    val width = size.width.toFloat().coerceAtLeast(1f)
                    when {
                        tapPos.x < width / 3f -> pageTurnHost.requestAnimatedPageTurn(forward = false)
                        tapPos.x > width * 2f / 3f -> pageTurnHost.requestAnimatedPageTurn(forward = true)
                        else -> onToggleMenu()
                    }
                },
                onSingleTapZoomed = onToggleMenu,
                onHorizontalDragDelta = pageTurnHost::onHorizontalDragDelta,
                onHorizontalDragEnd = pageTurnHost::onHorizontalDragEnd,
                onHorizontalDragCancel = pageTurnHost::onHorizontalDragCancel,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            )
        } else {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                val previewBmp = bitmap
                if (previewBmp != null && !previewBmp.isRecycled) {
                    Image(
                        bitmap = previewBmp.asImageBitmap(),
                        contentDescription = slice?.alt.orEmpty(),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                } else if (showSpinner) {
                    CircularProgressIndicator(color = palette.accent)
                }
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
            val pct = String.format(Locale.US, "%.1f%%", state.overallProgress * 100f)
            val zoomTag = if (isActivePage && scale > 1.05f) "  ${String.format(Locale.US, "%.1fx", scale)}" else ""
            Text(
                text = "${page.pageIndexInChapter + 1} / ${page.totalPagesInChapter}   $pct$zoomTag",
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
private fun ComicImageLightbox(
    entryPath: String,
    altText: String,
    controller: ReaderController,
    onDismiss: () -> Unit
) {
    BackHandler(onBack = onDismiss)

    var bitmap by remember(entryPath) {
        mutableStateOf(
            controller.getCachedImage(entryPath, 2400, 3200)
                ?: controller.getCachedImage(
                    entryPath,
                    ReaderImageDefaults.COMIC_MAX_WIDTH_PX,
                    ReaderImageDefaults.COMIC_MAX_HEIGHT_PX
                )
        )
    }
    LaunchedEffect(entryPath) {
        if (bitmap == null || bitmap!!.isRecycled) {
            bitmap = controller.loadImage(entryPath, 2400, 3200)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xEB0A0A0A)),
        contentAlignment = Alignment.Center
    ) {
        ZoomableImageBox(
            key = entryPath,
            bitmap = bitmap,
            contentDescription = altText,
            maxScale = 5f,
            doubleTapScale = 2.5f,
            indicatorColor = Color.White,
            enableDoubleTapZoom = true,
            enableVerticalDismiss = true,
            onSingleTapAt1x = { _, _ -> onDismiss() },
            onVerticalDismiss = onDismiss,
            modifier = Modifier.fillMaxSize()
        )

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
