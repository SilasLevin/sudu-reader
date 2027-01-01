package com.sudu.reader.core.ui.reader

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.os.BatteryManager
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.sudu.reader.R
import com.sudu.reader.VolumeKeyHandler
import com.sudu.reader.core.engine.pagination.PaginationConfig
import com.sudu.reader.core.plugin.PluginHost
import com.sudu.reader.core.ui.reader.panels.BrightnessSheet
import com.sudu.reader.core.ui.reader.panels.ReaderOverlayChrome
import com.sudu.reader.core.ui.reader.panels.TocOverlay
import com.sudu.reader.core.ui.reader.panels.TypographySheet
import com.sudu.reader.core.ui.reader.viewport.PaginatedReaderView
import com.sudu.reader.core.ui.theme.LocalIsAppDarkTheme
import com.sudu.reader.pluginapi.BookSource
import com.sudu.reader.pluginapi.CoreReadingModes
import com.sudu.reader.pluginapi.ReaderController
import com.sudu.reader.pluginapi.ReaderSessionState
import com.sudu.reader.pluginapi.ReaderVisualSettings
import com.sudu.reader.pluginapi.ReadingPosition
import kotlinx.coroutines.flow.StateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ReaderScreen(
    viewModel: ReaderViewModel,
    pluginHost: PluginHost,
    volumeKeyHandler: VolumeKeyHandler,
    onOpenPlugins: () -> Unit = {},
    onNavigateBack: () -> Unit
) {
    val coreState by viewModel.uiState.collectAsState()
    val session = coreState.session
    val settings by viewModel.settings.collectAsState()
    val palette = remember(settings.readerThemeId, pluginHost) {
        pluginHost.themeRegistry.resolve(settings.readerThemeId)
    }

    val context = LocalContext.current
    val activity = context as? Activity
    val lifecycleOwner = LocalLifecycleOwner.current

    var menuVisible by remember { mutableStateOf(false) }
    var showTocSheet by remember { mutableStateOf(false) }
    var showTypographySheet by remember { mutableStateOf(false) }
    var showBrightnessSheet by remember { mutableStateOf(false) }
    var activePluginPanelId by remember { mutableStateOf<String?>(null) }
    var lightboxImage by remember { mutableStateOf<Pair<String, String>?>(null) }

    val controller = remember(viewModel) {
        object : ReaderController {
            override val state: StateFlow<ReaderSessionState> = viewModel.sessionState
            override val visualSettings: StateFlow<ReaderVisualSettings> = viewModel.visualSettings
            override val bookSource: BookSource? get() = viewModel.bookSource

            override fun jumpToChapter(chapterIndex: Int) = viewModel.jumpToChapter(chapterIndex)
            override fun jumpToPosition(position: ReadingPosition) = viewModel.jumpToPosition(position)
            override fun goToNextPage() = viewModel.goToNextPage()
            override fun goToPreviousPage() = viewModel.goToPreviousPage()
            override fun reportScrollBlockVisible(blockIndex: Int) = viewModel.reportScrollBlockVisible(blockIndex)
            override fun getCachedImage(entryPath: String, maxWidthPx: Int, maxHeightPx: Int): Bitmap? =
                viewModel.getCachedImage(entryPath, maxWidthPx, maxHeightPx)
            override suspend fun loadImage(entryPath: String, maxWidthPx: Int, maxHeightPx: Int): Bitmap? =
                viewModel.loadImage(entryPath, maxWidthPx, maxHeightPx)
            override fun showToast(message: String) = viewModel.showToast(message)
            override fun closeMenu() { menuVisible = false }
            override fun openPanel(panelId: String) {
                menuVisible = false
                activePluginPanelId = panelId
            }
            override fun closePanel() { activePluginPanelId = null }
        }
    }

    // Live clock & battery pushed into session state for both core & viewport plugins
    val clockFormat = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    DisposableEffect(context) {
        var latestClock = clockFormat.format(Date())
        var latestBattery = -1
        viewModel.updateSystemStatus(latestClock, latestBattery)

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_TIME_TICK, Intent.ACTION_TIME_CHANGED -> {
                        latestClock = clockFormat.format(Date())
                        viewModel.updateSystemStatus(latestClock, latestBattery)
                    }
                    Intent.ACTION_BATTERY_CHANGED -> {
                        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                        if (level >= 0 && scale > 0) {
                            latestBattery = (level * 100) / scale
                            viewModel.updateSystemStatus(latestClock, latestBattery)
                        }
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_BATTERY_CHANGED)
        }
        val stickyBattery = context.registerReceiver(receiver, filter)
        stickyBattery?.let {
            val level = it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = it.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            if (level >= 0 && scale > 0) {
                latestBattery = (level * 100) / scale
                viewModel.updateSystemStatus(latestClock, latestBattery)
            }
        }
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }

    // Persist reading progress immediately on pause/stop/dispose
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP || event == Lifecycle.Event.ON_PAUSE) {
                viewModel.saveProgressImmediately()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.saveProgressImmediately()
        }
    }

    // Immersive full-screen bars + keep screen on + independent brightness
    DisposableEffect(
        activity, menuVisible, showTocSheet, palette.isDark,
        settings.keepScreenOn, settings.followSystemBrightness, settings.customBrightness
    ) {
        val window = activity?.window
        if (window != null) {
            val insetsController = WindowCompat.getInsetsController(window, window.decorView)
            insetsController.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insetsController.isAppearanceLightStatusBars = !palette.isDark
            insetsController.isAppearanceLightNavigationBars = !palette.isDark
            if (menuVisible || showTocSheet) {
                insetsController.show(WindowInsetsCompat.Type.systemBars())
            } else {
                insetsController.hide(WindowInsetsCompat.Type.systemBars())
            }

            if (settings.keepScreenOn) {
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }

            val lp = window.attributes
            lp.screenBrightness = if (settings.followSystemBrightness) {
                WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            } else {
                settings.customBrightness.coerceIn(0.05f, 1f)
            }
            window.attributes = lp
        }
        onDispose {}
    }

    // Restore window chrome & system bar icon contrast on leaving ReaderScreen
    val isAppDarkTheme = LocalIsAppDarkTheme.current
    val latestIsAppDarkTheme by rememberUpdatedState(isAppDarkTheme)
    DisposableEffect(activity) {
        onDispose {
            val window = activity?.window ?: return@onDispose
            val insetsController = WindowCompat.getInsetsController(window, window.decorView)
            insetsController.show(WindowInsetsCompat.Type.systemBars())
            insetsController.isAppearanceLightStatusBars = !latestIsAppDarkTheme
            insetsController.isAppearanceLightNavigationBars = !latestIsAppDarkTheme
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            val lp = window.attributes
            lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            window.attributes = lp
        }
    }

    val activeViewport = remember(settings.readingModeId, pluginHost) {
        if (settings.readingModeId == CoreReadingModes.PAGINATED) null
        else pluginHost.findViewport(settings.readingModeId)
    }
    val effectiveModeId = activeViewport?.modeId ?: CoreReadingModes.PAGINATED
    val supportsVolumePaging = activeViewport?.supportsVolumeKeyPageTurn ?: true

    val volumeInterceptActive = settings.volumeKeyPageTurn &&
        supportsVolumePaging &&
        !showTocSheet && !showTypographySheet && !showBrightnessSheet &&
        activePluginPanelId == null && lightboxImage == null

    DisposableEffect(volumeInterceptActive) {
        if (volumeInterceptActive) {
            volumeKeyHandler.register(
                onVolumeUp = {
                    menuVisible = false
                    viewModel.goToPreviousPage()
                },
                onVolumeDown = {
                    menuVisible = false
                    viewModel.goToNextPage()
                }
            )
        } else {
            volumeKeyHandler.unregister()
        }
        onDispose { volumeKeyHandler.unregister() }
    }

    LaunchedEffect(Unit) {
        viewModel.toastMessages.collect { msg ->
            val text = when (msg) {
                ReaderToastMessage.FirstPage -> context.getString(R.string.reader_first_page)
                ReaderToastMessage.LastPage -> context.getString(R.string.reader_last_page)
                is ReaderToastMessage.Text -> msg.message
            }
            Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
        }
    }

    BackHandler(enabled = menuVisible) { menuVisible = false }

    val headerHeight = 28.dp
    val footerHeight = 28.dp
    val density = LocalDensity.current

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .displayCutoutPadding()
        ) {
            val horizontalMargin = settings.horizontalMarginDp.dp
            val verticalMargin = settings.verticalMarginDp.dp

            val paginationConfig = remember(
                constraints.maxWidth, constraints.maxHeight,
                settings.fontSizeSp, settings.lineHeightMultiplier,
                settings.paragraphSpacingDp, settings.horizontalMarginDp,
                settings.verticalMarginDp, settings.firstLineIndent,
                settings.justifyText, settings.fontFamily,
                density.density, density.fontScale
            ) {
                val hMarginPx = with(density) { horizontalMargin.toPx() }
                val vMarginPx = with(density) { verticalMargin.toPx() }
                val headerPx = with(density) { headerHeight.toPx() }
                val footerPx = with(density) { footerHeight.toPx() }
                PaginationConfig(
                    contentWidthPx = (constraints.maxWidth - hMarginPx * 2f).coerceAtLeast(100f),
                    contentHeightPx = (constraints.maxHeight - headerPx - footerPx - vMarginPx).coerceAtLeast(120f),
                    fullViewportWidthPx = constraints.maxWidth.toFloat(),
                    fullViewportHeightPx = (constraints.maxHeight - footerPx).coerceAtLeast(120f),
                    fontSizePx = with(density) { settings.fontSizeSp.sp.toPx() },
                    lineHeightMultiplier = settings.lineHeightMultiplier,
                    paragraphSpacingPx = with(density) { settings.paragraphSpacingDp.dp.toPx() },
                    firstLineIndent = settings.firstLineIndent,
                    fontFamily = settings.fontFamily,
                    justifyText = settings.justifyText
                )
            }

            LaunchedEffect(paginationConfig) {
                viewModel.updatePaginationConfig(paginationConfig)
            }

            when {
                coreState.isLoading -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = palette.accent)
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(text = stringResource(R.string.reader_loading), color = palette.secondaryText)
                        }
                    }
                }

                coreState.errorMessage != null -> {
                    val openError = coreState.openError
                    val detailText = when (openError) {
                        is ReaderOpenError.MissingFormatPlugin ->
                            stringResource(R.string.reader_error_missing_format_plugin, openError.formatId)
                        ReaderOpenError.FileMissing ->
                            stringResource(R.string.reader_error_file_missing)
                        ReaderOpenError.BookNotFound ->
                            stringResource(R.string.reader_error_book_not_found)
                        is ReaderOpenError.ParseFailed ->
                            openError.detail?.takeIf { it.isNotBlank() }
                        null -> null
                    }
                    Box(
                        modifier = Modifier.fillMaxSize().padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.reader_error),
                                color = palette.text,
                                fontSize = 17.sp,
                                textAlign = TextAlign.Center
                            )
                            if (!detailText.isNullOrBlank()) {
                                Text(
                                    text = detailText,
                                    color = palette.secondaryText,
                                    fontSize = 13.5.sp,
                                    textAlign = TextAlign.Center
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                OutlinedButton(onClick = onNavigateBack) {
                                    Text(stringResource(R.string.action_back))
                                }
                                if (openError is ReaderOpenError.MissingFormatPlugin) {
                                    Button(onClick = onOpenPlugins) {
                                        Text(stringResource(R.string.reader_error_open_plugins))
                                    }
                                }
                            }
                        }
                    }
                }

                activeViewport != null -> {
                    activeViewport.RenderViewport(
                        controller = controller,
                        palette = palette,
                        onToggleMenu = { menuVisible = !menuVisible },
                        onInlineImageTap = { path, alt ->
                            if (pluginHost.inlineImageOverlayHandler != null) {
                                menuVisible = false
                                lightboxImage = path to alt
                            }
                        }
                    )
                }

                else -> {
                    val page = session.currentPage
                    if (page != null) {
                        PaginatedReaderView(
                            session = session,
                            currentPage = page,
                            config = paginationConfig,
                            horizontalMargin = horizontalMargin,
                            headerHeight = headerHeight,
                            footerHeight = footerHeight,
                            palette = palette,
                            pageTurnAnimation = settings.pageTurnAnimation,
                            pluginHost = pluginHost,
                            controller = controller,
                            loadImage = viewModel::loadImage,
                            getCachedImage = viewModel::getCachedImage,
                            progressForPage = viewModel::computeProgressForPage,
                            onNextPage = {
                                menuVisible = false
                                viewModel.goToNextPage()
                            },
                            onPreviousPage = {
                                menuVisible = false
                                viewModel.goToPreviousPage()
                            },
                            onToggleMenu = { menuVisible = !menuVisible },
                            onOpenInlineImage = { path, alt ->
                                if (pluginHost.inlineImageOverlayHandler != null) {
                                    menuVisible = false
                                    lightboxImage = path to alt
                                } else {
                                    menuVisible = !menuVisible
                                }
                            }
                        )
                    } else {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = palette.accent)
                        }
                    }
                }
            }
        }

        // Plugin persistent/floating overlays (e.g., TTS mini-bar, reading timer HUD)
        if (!coreState.isLoading && coreState.errorMessage == null) {
            pluginHost.readerOverlays.forEach { overlay ->
                overlay.RenderOverlay(controller, palette)
            }

            // Top & bottom reader chrome
            ReaderOverlayChrome(
                visible = menuVisible,
                bookTitle = session.book?.title.orEmpty(),
                chapterTitle = session.currentChapterTitle,
                chapterIndex = session.currentChapterIndex,
                totalChapters = session.chapters.size.coerceAtLeast(1),
                overallProgress = session.overallProgress,
                readingModeId = effectiveModeId,
                palette = palette,
                pluginHost = pluginHost,
                controller = controller,
                canJumpBack = coreState.canJumpBack,
                onJumpBack = viewModel::jumpBack,
                previewChapterForProgress = viewModel::previewChapterForProgress,
                onToggleDayNight = {
                    val targetTheme = if (palette.isDark) {
                        val candidate = pluginHost.themeRegistry.resolve(settings.lastLightThemeId)
                        if (!candidate.isDark) candidate else pluginHost.themeRegistry.resolve("paper_day")
                    } else {
                        val candidate = pluginHost.themeRegistry.resolve(settings.lastDarkThemeId)
                        if (candidate.isDark) candidate else pluginHost.themeRegistry.resolve("warm_night")
                    }
                    viewModel.updatePreference { updateReaderThemeId(targetTheme.id, targetTheme.isDark) }
                },
                onBack = {
                    viewModel.saveProgressImmediately()
                    onNavigateBack()
                },
                onPrevChapter = {
                    if (session.currentChapterIndex > 0) {
                        viewModel.jumpToChapter(session.currentChapterIndex - 1)
                    }
                },
                onNextChapter = {
                    if (session.currentChapterIndex + 1 < session.chapters.size) {
                        viewModel.jumpToChapter(session.currentChapterIndex + 1)
                    }
                },
                onSeekProgress = viewModel::jumpToOverallProgress,
                onOpenToc = {
                    menuVisible = false
                    showTocSheet = true
                },
                onOpenBrightness = {
                    menuVisible = false
                    showBrightnessSheet = true
                },
                onOpenTypography = {
                    menuVisible = false
                    showTypographySheet = true
                },
                onCycleReadingMode = {
                    val modes = listOf(CoreReadingModes.PAGINATED) + pluginHost.readerViewports.map { it.modeId }
                    val idx = modes.indexOf(effectiveModeId).coerceAtLeast(0)
                    val nextMode = modes[(idx + 1) % modes.size]
                    viewModel.updatePreference { updateReadingModeId(nextMode) }
                }
            )
        }

        // Full-screen reader-themed TOC overlay with interactive right-swipe back to reading page
        TocOverlay(
            visible = showTocSheet,
            bookTitle = session.book?.title.orEmpty(),
            chapters = session.chapters,
            currentChapterIndex = session.currentChapterIndex,
            palette = palette,
            onSelectChapter = viewModel::jumpToChapter,
            onDismiss = { showTocSheet = false }
        )

        // Plugin-provided inline image lightbox (e.g., ComicViewerPlugin)
        val imageOverlayHandler = pluginHost.inlineImageOverlayHandler
        val currentLightbox = lightboxImage
        if (imageOverlayHandler != null && currentLightbox != null) {
            imageOverlayHandler.RenderLightbox(
                entryPath = currentLightbox.first,
                altText = currentLightbox.second,
                controller = controller,
                onDismiss = { lightboxImage = null }
            )
        }
    }

    if (showTypographySheet) {
        TypographySheet(
            settings = settings,
            activeThemeId = palette.id,
            activeReadingModeId = effectiveModeId,
            availableThemes = pluginHost.themeRegistry.allThemes,
            extraViewports = pluginHost.readerViewports,
            onDismiss = { showTypographySheet = false },
            onThemeSelected = { id ->
                val resolved = pluginHost.themeRegistry.resolve(id)
                viewModel.updatePreference { updateReaderThemeId(resolved.id, resolved.isDark) }
            },
            onFontSizeChange = { sp -> viewModel.updatePreference { updateFontSize(sp) } },
            onLineHeightChange = { m -> viewModel.updatePreference { updateLineHeight(m) } },
            onParagraphSpacingChange = { dp -> viewModel.updatePreference { updateParagraphSpacing(dp) } },
            onHorizontalMarginChange = { dp -> viewModel.updatePreference { updateHorizontalMargin(dp) } },
            onVerticalMarginChange = { dp -> viewModel.updatePreference { updateVerticalMargin(dp) } },
            onFontFamilySelected = { fam -> viewModel.updatePreference { updateFontFamily(fam) } },
            onFirstLineIndentChange = { en -> viewModel.updatePreference { updateFirstLineIndent(en) } },
            onJustifyTextChange = { en -> viewModel.updatePreference { updateJustifyText(en) } },
            onResetTypography = { viewModel.updatePreference { resetTypographyDefaults() } },
            onReadingModeSelected = { mode -> viewModel.updatePreference { updateReadingModeId(mode) } },
            onPageAnimationSelected = { anim -> viewModel.updatePreference { updatePageTurnAnimation(anim) } }
        )
    }

    if (showBrightnessSheet) {
        BrightnessSheet(
            followSystem = settings.followSystemBrightness,
            brightness = settings.customBrightness,
            onDismiss = { showBrightnessSheet = false },
            onFollowSystemChange = { f -> viewModel.updatePreference { updateFollowSystemBrightness(f) } },
            onBrightnessChange = { v -> viewModel.updatePreference { updateCustomBrightness(v) } }
        )
    }

    // Active plugin modal panel (e.g., Bookmarks sheet, In-Book Search sheet)
    activePluginPanelId?.let { panelId ->
        pluginHost.readerPanels[panelId]?.RenderPanel(
            controller = controller,
            palette = palette,
            onDismiss = { activePluginPanelId = null }
        )
    }
}
