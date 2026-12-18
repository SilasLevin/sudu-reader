package com.sudu.reader.ui.reader

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.sudu.reader.data.prefs.ReadingMode
import com.sudu.reader.engine.pagination.PaginationConfig
import com.sudu.reader.ui.reader.panels.BrightnessSheet
import com.sudu.reader.ui.reader.panels.InBookSearchSheet
import com.sudu.reader.ui.reader.panels.ReaderOverlayChrome
import com.sudu.reader.ui.reader.panels.TocAndBookmarkSheet
import com.sudu.reader.ui.reader.panels.TypographySheet
import com.sudu.reader.ui.reader.viewport.ImageLightboxOverlay
import com.sudu.reader.ui.reader.viewport.PaginatedReaderView
import com.sudu.reader.ui.reader.viewport.VerticalScrollReaderView
import com.sudu.reader.ui.theme.toPalette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ReaderScreen(
    viewModel: ReaderViewModel,
    volumeKeyHandler: VolumeKeyHandler,
    onNavigateBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val palette = remember(settings.readerTheme) { settings.readerTheme.toPalette() }

    val context = LocalContext.current
    val activity = context as? Activity
    val lifecycleOwner = LocalLifecycleOwner.current

    var menuVisible by remember { mutableStateOf(false) }
    var showTocSheet by remember { mutableStateOf(false) }
    var showTypographySheet by remember { mutableStateOf(false) }
    var showBrightnessSheet by remember { mutableStateOf(false) }
    var showSearchSheet by remember { mutableStateOf(false) }
    var lightboxImage by remember { mutableStateOf<Pair<String, String>?>(null) }

    // Live clock & battery for subtle reader footer
    val clockFormat = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    var clockText by remember { mutableStateOf(clockFormat.format(Date())) }
    var batteryPercent by remember { mutableIntStateOf(-1) }

    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_TIME_TICK, Intent.ACTION_TIME_CHANGED -> {
                        clockText = clockFormat.format(Date())
                    }
                    Intent.ACTION_BATTERY_CHANGED -> {
                        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                        if (level >= 0 && scale > 0) {
                            batteryPercent = (level * 100) / scale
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
            if (level >= 0 && scale > 0) batteryPercent = (level * 100) / scale
        }
        onDispose {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    // Save reading progress immediately on pause/stop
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
    DisposableEffect(activity, menuVisible, palette.isDark, settings.keepScreenOn, settings.followSystemBrightness, settings.customBrightness) {
        val window = activity?.window
        if (window != null) {
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.isAppearanceLightStatusBars = !palette.isDark
            controller.isAppearanceLightNavigationBars = !palette.isDark
            if (menuVisible) {
                controller.show(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.hide(WindowInsetsCompat.Type.systemBars())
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
        onDispose { }
    }

    // Restore system bars, brightness & screen-on flag when leaving ReaderScreen
    DisposableEffect(activity) {
        onDispose {
            val window = activity?.window ?: return@onDispose
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            controller.show(WindowInsetsCompat.Type.systemBars())
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            val lp = window.attributes
            lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            window.attributes = lp
        }
    }

    // Volume key page turning in paginated mode
    val volumeInterceptActive = settings.volumeKeyPageTurn &&
        settings.readingMode == ReadingMode.PAGINATED &&
        !showTocSheet && !showTypographySheet && !showBrightnessSheet && !showSearchSheet &&
        lightboxImage == null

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

    // Toast feedback for edge pages & bookmarks
    LaunchedEffect(Unit) {
        viewModel.toastEvents.collect { event ->
            val msgRes = when (event) {
                ReaderToastEvent.FIRST_PAGE -> R.string.reader_first_page
                ReaderToastEvent.LAST_PAGE -> R.string.reader_last_page
                ReaderToastEvent.BOOKMARK_ADDED -> R.string.reader_bookmark_added
                ReaderToastEvent.BOOKMARK_REMOVED -> R.string.reader_bookmark_removed
            }
            Toast.makeText(context, context.getString(msgRes), Toast.LENGTH_SHORT).show()
        }
    }

    BackHandler(enabled = menuVisible) {
        menuVisible = false
    }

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
            constraints.maxWidth,
            constraints.maxHeight,
            settings.fontSizeSp,
            settings.lineHeightMultiplier,
            settings.paragraphSpacingDp,
            settings.horizontalMarginDp,
            settings.verticalMarginDp,
            settings.firstLineIndent,
            settings.fontFamily,
            density.density,
            density.fontScale
        ) {
            val hMarginPx = with(density) { horizontalMargin.toPx() }
            val vMarginPx = with(density) { verticalMargin.toPx() }
            val headerPx = with(density) { headerHeight.toPx() }
            val footerPx = with(density) { footerHeight.toPx() }
            val contentW = (constraints.maxWidth - hMarginPx * 2f).coerceAtLeast(100f)
            val contentH = (constraints.maxHeight - headerPx - footerPx - vMarginPx).coerceAtLeast(120f)
            PaginationConfig(
                contentWidthPx = contentW,
                contentHeightPx = contentH,
                fullViewportWidthPx = constraints.maxWidth.toFloat(),
                fullViewportHeightPx = (constraints.maxHeight - footerPx).coerceAtLeast(120f),
                fontSizePx = with(density) { settings.fontSizeSp.sp.toPx() },
                lineHeightMultiplier = settings.lineHeightMultiplier,
                paragraphSpacingPx = with(density) { settings.paragraphSpacingDp.dp.toPx() },
                firstLineIndent = settings.firstLineIndent,
                fontFamily = settings.fontFamily
            )
        }

        LaunchedEffect(paginationConfig) {
            viewModel.updatePaginationConfig(paginationConfig)
        }

        when {
            state.isLoading -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = palette.accent)
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(text = stringResource(R.string.reader_loading), color = palette.secondaryText)
                    }
                }
            }

            state.errorMessage != null -> {
                Box(
                    modifier = Modifier.fillMaxSize().padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(text = stringResource(R.string.reader_error), color = palette.text)
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(onClick = onNavigateBack) {
                            Text(stringResource(R.string.action_back))
                        }
                    }
                }
            }

            else -> {
                if (settings.readingMode == ReadingMode.PAGINATED) {
                    val page = state.currentPage
                    if (page != null) {
                        PaginatedReaderView(
                            currentPage = page,
                            previousPage = state.previousPage,
                            nextPage = state.nextPage,
                            chapterTitle = state.currentChapterTitle,
                            overallProgress = state.overallProgress,
                            clockText = clockText,
                            batteryPercent = batteryPercent,
                            config = paginationConfig,
                            horizontalMargin = horizontalMargin,
                            headerHeight = headerHeight,
                            footerHeight = footerHeight,
                            palette = palette,
                            pageTurnAnimation = settings.pageTurnAnimation,
                            loadImage = viewModel::loadImage,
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
                                menuVisible = false
                                lightboxImage = path to alt
                            }
                        )
                    } else {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = palette.accent)
                        }
                    }
                } else {
                    VerticalScrollReaderView(
                        chapterIndex = state.currentChapterIndex,
                        totalChapters = state.chapters.size.coerceAtLeast(1),
                        chapterTitle = state.currentChapterTitle,
                        blocks = state.currentChapterBlocks,
                        anchorBlockIndex = state.anchorPosition.blockIndex,
                        scrollJumpToken = state.scrollJumpToken,
                        overallProgress = state.overallProgress,
                        clockText = clockText,
                        batteryPercent = batteryPercent,
                        settings = settings,
                        palette = palette,
                        loadImage = viewModel::loadImage,
                        onBlockVisibleChanged = viewModel::onVerticalScrollPositionChanged,
                        onPreviousChapter = {
                            if (state.currentChapterIndex > 0) {
                                viewModel.jumpToChapter(state.currentChapterIndex - 1)
                            }
                        },
                        onNextChapter = {
                            if (state.currentChapterIndex + 1 < state.chapters.size) {
                                viewModel.jumpToChapter(state.currentChapterIndex + 1)
                            }
                        },
                        onToggleMenu = { menuVisible = !menuVisible },
                        onOpenInlineImage = { path, alt ->
                            menuVisible = false
                            lightboxImage = path to alt
                        }
                    )
                }
            }
        }
        }

        // Top & bottom reader chrome overlay (spans full screen outside cutout padding)
        if (!state.isLoading && state.errorMessage == null) {
            ReaderOverlayChrome(
                    visible = menuVisible,
                    bookTitle = state.book?.title.orEmpty(),
                    chapterTitle = state.currentChapterTitle,
                    chapterIndex = state.currentChapterIndex,
                    totalChapters = state.chapters.size.coerceAtLeast(1),
                    overallProgress = state.overallProgress,
                    isBookmarked = state.isCurrentPositionBookmarked,
                    readingMode = settings.readingMode,
                    palette = palette,
                    onBack = {
                        viewModel.saveProgressImmediately()
                        onNavigateBack()
                    },
                    onOpenSearch = {
                        menuVisible = false
                        showSearchSheet = true
                    },
                    onToggleBookmark = viewModel::toggleCurrentBookmark,
                    onPrevChapter = {
                        if (state.currentChapterIndex > 0) {
                            viewModel.jumpToChapter(state.currentChapterIndex - 1)
                        }
                    },
                    onNextChapter = {
                        if (state.currentChapterIndex + 1 < state.chapters.size) {
                            viewModel.jumpToChapter(state.currentChapterIndex + 1)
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
                    onToggleReadingMode = {
                        val nextMode = if (settings.readingMode == ReadingMode.PAGINATED) {
                            ReadingMode.VERTICAL_SCROLL
                        } else {
                            ReadingMode.PAGINATED
                        }
                        viewModel.setReadingMode(nextMode)
                    }
                )
        }

        // Full-screen High-Res Lightbox for inline illustrations
        lightboxImage?.let { (path, alt) ->
            ImageLightboxOverlay(
                entryPath = path,
                altText = alt,
                loadHighResImage = viewModel::loadImage,
                onDismiss = { lightboxImage = null }
            )
        }
    }

    if (showTocSheet) {
        TocAndBookmarkSheet(
            chapters = state.chapters,
            currentChapterIndex = state.currentChapterIndex,
            bookmarks = state.bookmarks,
            onSelectChapter = viewModel::jumpToChapter,
            onSelectBookmark = viewModel::jumpToPosition,
            onDeleteBookmark = viewModel::deleteBookmark,
            onDismiss = { showTocSheet = false }
        )
    }

    if (showTypographySheet) {
        TypographySheet(
            settings = settings,
            onDismiss = { showTypographySheet = false },
            onThemeSelected = viewModel::setTheme,
            onFontSizeChange = viewModel::setFontSize,
            onLineHeightChange = viewModel::setLineHeight,
            onParagraphSpacingChange = viewModel::setParagraphSpacing,
            onHorizontalMarginChange = viewModel::setHorizontalMargin,
            onFontFamilySelected = viewModel::setFontFamily,
            onFirstLineIndentChange = viewModel::setFirstLineIndent,
            onReadingModeSelected = viewModel::setReadingMode,
            onPageAnimationSelected = viewModel::setPageTurnAnimation,
            onVolumeKeysChange = viewModel::setVolumeKeyPageTurn,
            onKeepScreenOnChange = viewModel::setKeepScreenOn
        )
    }

    if (showBrightnessSheet) {
        BrightnessSheet(
            followSystem = settings.followSystemBrightness,
            brightness = settings.customBrightness,
            onDismiss = { showBrightnessSheet = false },
            onFollowSystemChange = viewModel::setFollowSystemBrightness,
            onBrightnessChange = viewModel::setCustomBrightness
        )
    }

    if (showSearchSheet) {
        InBookSearchSheet(
            initialQuery = state.searchQuery,
            results = state.searchResults,
            isSearching = state.isSearching,
            onSearch = viewModel::performSearch,
            onSelectHit = viewModel::jumpToPosition,
            onDismiss = { showSearchSheet = false }
        )
    }
}
