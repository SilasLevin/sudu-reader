package com.sudu.reader.pluginapi

import android.graphics.Bitmap
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.flow.StateFlow

/**
 * Color palette for a reading theme. Core provides 5 built-in themes; plugins may register more.
 */
data class ReaderThemePalette(
    val id: String,
    val displayName: String,
    val background: Color,
    val text: Color,
    val secondaryText: Color,
    val divider: Color,
    val accent: Color,
    val overlaySurface: Color,
    val isDark: Boolean,
    @StringRes val displayNameRes: Int? = null
) {
    @Composable
    fun resolveDisplayName(): String = displayNameRes?.let { stringResource(it) } ?: displayName
}

enum class ReaderFontChoice {
    SANS,
    SERIF,
    MONO
}

/**
 * Read-only typography & layout settings exposed to viewport and overlay plugins.
 */
data class ReaderVisualSettings(
    val readerThemeId: String = "paper_day",
    val readingModeId: String = CoreReadingModes.PAGINATED,
    val fontSizeSp: Float = 19f,
    val lineHeightMultiplier: Float = 1.65f,
    val paragraphSpacingDp: Float = 12f,
    val horizontalMarginDp: Float = 20f,
    val verticalMarginDp: Float = 16f,
    val firstLineIndent: Boolean = true,
    val fontFamily: ReaderFontChoice = ReaderFontChoice.SERIF
)

object CoreReadingModes {
    const val PAGINATED: String = "paginated"
}

/**
 * Shared target decode dimensions so prefetching and page renderers hit the same cache key.
 */
object ReaderImageDefaults {
    const val COMIC_MAX_WIDTH_PX: Int = 1800
    const val COMIC_MAX_HEIGHT_PX: Int = 2600
}

/**
 * Live reading session state observed by reader plugins (viewports, actions, panels, overlays).
 */
data class ReaderSessionState(
    val book: BookInfo? = null,
    val chapters: List<ChapterMeta> = emptyList(),
    val currentChapterIndex: Int = 0,
    val currentPageIndex: Int = 0,
    val currentPages: List<ReaderPage> = emptyList(),
    val previousPage: ReaderPage? = null,
    val nextPage: ReaderPage? = null,
    val currentChapterBlocks: List<ContentBlock> = emptyList(),
    val anchorPosition: ReadingPosition = ReadingPosition(),
    val overallProgress: Float = 0f,
    val scrollJumpToken: Int = 0,
    val clockText: String = "",
    val batteryPercent: Int = -1
) {
    val currentPage: ReaderPage?
        get() = currentPages.getOrNull(currentPageIndex)

    val currentChapterTitle: String
        get() = chapters.getOrNull(currentChapterIndex)?.title ?: book?.title.orEmpty()
}

/**
 * Safe control surface passed to reader plugins to read state, navigate, load images, and manage panels.
 */
interface ReaderController {
    val state: StateFlow<ReaderSessionState>
    val visualSettings: StateFlow<ReaderVisualSettings>
    val bookSource: BookSource?

    fun jumpToChapter(chapterIndex: Int)
    fun jumpToPosition(position: ReadingPosition)
    fun goToNextPage()
    fun goToPreviousPage()
    fun reportScrollBlockVisible(blockIndex: Int)
    /** Synchronous in-memory cache lookup so pages can render cached bitmaps on frame 0. */
    fun getCachedImage(entryPath: String, maxWidthPx: Int, maxHeightPx: Int): Bitmap? = null
    suspend fun loadImage(entryPath: String, maxWidthPx: Int, maxHeightPx: Int): Bitmap?
    fun showToast(message: String)
    fun closeMenu()
    fun openPanel(panelId: String)
    fun closePanel()
}

/**
 * Intercepts and transforms chapter [ContentBlock] items after loading and before pagination/rendering.
 * Examples: Simplified/Traditional Chinese conversion, text cleanup rules, annotation highlights.
 */
interface ContentTransformer {
    /** Lower values execute earlier. */
    val priority: Int get() = 100

    suspend fun transform(
        book: BookInfo,
        chapter: ChapterMeta,
        blocks: List<ContentBlock>
    ): List<ContentBlock>
}

/**
 * Registers an alternative full reading viewport/mode (e.g., Vertical Scroll, Webtoon, RTL Manga).
 */
interface ReaderViewportPlugin {
    val modeId: String
    val displayName: String
    @get:StringRes
    val displayNameRes: Int? get() = null
    val icon: ImageVector
    val supportsVolumeKeyPageTurn: Boolean get() = false

    @Composable
    fun resolveDisplayName(): String = displayNameRes?.let { stringResource(it) } ?: displayName

    @Composable
    fun RenderViewport(
        controller: ReaderController,
        palette: ReaderThemePalette,
        onToggleMenu: () -> Unit,
        onInlineImageTap: (entryPath: String, alt: String) -> Unit
    )
}

/**
 * Connects a [PaginatedPageInterceptor] to the host paginated viewport's real-time
 * horizontal drag & page-turn animations (SLIDE / COVER / NONE).
 */
interface PaginatedPageTurnHost {
    fun onHorizontalDragDelta(deltaX: Float)
    fun onHorizontalDragEnd()
    fun onHorizontalDragCancel()
    fun requestAnimatedPageTurn(forward: Boolean)
}

/**
 * Optionally takes over rendering & gesture handling for matching pages in paginated mode
 * (e.g., ComicViewerPlugin takes over full-image comic pages for pinch-zoom & over-drag paging)
 * while still participating in the host's unified page-turn slide/cover animations.
 */
interface PaginatedPageInterceptor {
    val priority: Int get() = 100

    fun handlesPage(page: ReaderPage): Boolean

    @Composable
    fun RenderPage(
        page: ReaderPage,
        state: ReaderSessionState,
        palette: ReaderThemePalette,
        horizontalMargin: Dp,
        footerHeight: Dp,
        controller: ReaderController,
        pageTurnHost: PaginatedPageTurnHost,
        isActivePage: Boolean,
        onToggleMenu: () -> Unit
    )
}

/**
 * Handles tapping on an inline illustration inside text pages (e.g., opening a high-res zoom lightbox).
 */
interface InlineImageOverlayHandler {
    @Composable
    fun RenderLightbox(
        entryPath: String,
        altText: String,
        controller: ReaderController,
        onDismiss: () -> Unit
    )
}

enum class ReaderActionLocation {
    TOP_BAR,
    BOTTOM_BAR
}

/**
 * Contributes an action button to the reader top bar or bottom quick-action bar.
 */
interface ReaderActionContribution {
    val id: String
    val location: ReaderActionLocation
    val order: Int get() = 100

    @Composable
    fun RenderAction(
        controller: ReaderController,
        palette: ReaderThemePalette
    )
}

/**
 * Contributes a modal bottom sheet or panel opened via [ReaderController.openPanel].
 */
interface ReaderPanelContribution {
    val panelId: String

    @Composable
    fun RenderPanel(
        controller: ReaderController,
        palette: ReaderThemePalette,
        onDismiss: () -> Unit
    )
}

/**
 * Contributes a persistent or conditional overlay layered above the reader viewport
 * (e.g., TTS mini-player bar, reading timer HUD, dictionary card).
 */
interface ReaderOverlayContribution {
    val overlayId: String

    @Composable
    fun RenderOverlay(
        controller: ReaderController,
        palette: ReaderThemePalette
    )
}
