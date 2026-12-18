package com.sudu.reader.plugins.comic

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sudu.reader.R
import com.sudu.reader.pluginapi.InlineImageOverlayHandler
import com.sudu.reader.pluginapi.PaginatedPageInterceptor
import com.sudu.reader.pluginapi.PluginCategory
import com.sudu.reader.pluginapi.PluginMetadata
import com.sudu.reader.pluginapi.ReaderController
import com.sudu.reader.pluginapi.ReaderPage
import com.sudu.reader.pluginapi.ReaderSessionState
import com.sudu.reader.pluginapi.ReaderThemePalette
import com.sudu.reader.pluginapi.SuDuPlugin
import java.util.Locale

/**
 * Built-in reference plugin: Comic full-page zoom & inline illustration lightbox.
 *
 * Isolates all comic/image-centric gesture complexity outside core pagination:
 * - [PaginatedPageInterceptor]: takes over single-image comic pages for 1x..4x pinch zoom,
 *   2.2x double-tap zoom, pan, and zoomed edge over-drag paging.
 * - [InlineImageOverlayHandler]: opens a high-res zoomable lightbox when tapping inline images.
 */
class ComicViewerPlugin : SuDuPlugin {

    override val metadata = PluginMetadata(
        id = "comic-viewer",
        name = "漫画与插图缩放",
        summary = "针对整页漫画启用页内双指/双击缩放与边缘过拖翻页，并为正文插图提供高清查看灯箱。",
        version = "1.0.0",
        author = "SuDu",
        category = PluginCategory.COMIC_MEDIA,
        enabledByDefault = true,
        capabilities = listOf("漫画页接管", "插图灯箱")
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
                onToggleMenu: () -> Unit
            ) {
                ComicFullImagePageView(
                    page = page,
                    state = state,
                    palette = palette,
                    horizontalMargin = horizontalMargin,
                    footerHeight = footerHeight,
                    controller = controller,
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
    onToggleMenu: () -> Unit
) {
    val pageKey = "${page.chapterIndex}_${page.pageIndexInChapter}"
    var bitmap by remember(pageKey) { mutableStateOf<Bitmap?>(null) }
    var scale by remember(pageKey) { mutableFloatStateOf(1f) }

    LaunchedEffect(pageKey) {
        val slice = page.singleImageSlice
        bitmap = if (slice != null) {
            controller.loadImage(slice.entryPath, 2400, 3200)
        } else {
            null
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        ZoomableImageBox(
            key = pageKey,
            bitmap = bitmap,
            contentDescription = page.singleImageSlice?.alt.orEmpty(),
            maxScale = 4f,
            doubleTapScale = 2.2f,
            indicatorColor = palette.accent,
            onScaleChanged = { scale = it },
            onSingleTapAt1x = { tapPos, size ->
                val width = size.width.toFloat().coerceAtLeast(1f)
                when {
                    tapPos.x < width / 3f -> {
                        controller.closeMenu()
                        controller.goToPreviousPage()
                    }
                    tapPos.x > width * 2f / 3f -> {
                        controller.closeMenu()
                        controller.goToNextPage()
                    }
                    else -> onToggleMenu()
                }
            },
            onSingleTapZoomed = onToggleMenu,
            onHorizontalSwipeAt1x = { deltaX ->
                controller.closeMenu()
                if (deltaX < 0f) controller.goToNextPage() else controller.goToPreviousPage()
            },
            onZoomedEdgeOverDragX = { overDragX ->
                controller.closeMenu()
                if (overDragX < 0f) controller.goToNextPage() else controller.goToPreviousPage()
            },
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(footerHeight)
                .padding(horizontal = horizontalMargin),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val pct = String.format(Locale.US, "%.1f%%", state.overallProgress * 100f)
            val zoomTag = if (scale > 1.05f) "  ${String.format(Locale.US, "%.1fx", scale)}" else ""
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

    var bitmap by remember(entryPath) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(entryPath) {
        bitmap = controller.loadImage(entryPath, 2400, 3200)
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
