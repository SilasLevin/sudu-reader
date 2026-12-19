package com.sudu.reader.core.ui.reader.panels

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.ViewCarousel
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sudu.reader.R
import com.sudu.reader.core.plugin.PluginHost
import com.sudu.reader.pluginapi.CoreReadingModes
import com.sudu.reader.pluginapi.ReaderController
import com.sudu.reader.pluginapi.ReaderThemePalette

@Composable
fun ReaderOverlayChrome(
    visible: Boolean,
    bookTitle: String,
    chapterTitle: String,
    chapterIndex: Int,
    totalChapters: Int,
    overallProgress: Float,
    readingModeId: String,
    palette: ReaderThemePalette,
    pluginHost: PluginHost,
    controller: ReaderController,
    onBack: () -> Unit,
    onPrevChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onSeekProgress: (Float) -> Unit,
    onOpenToc: () -> Unit,
    onOpenBrightness: () -> Unit,
    onOpenTypography: () -> Unit,
    onCycleReadingMode: () -> Unit
) {
    Box(modifier = Modifier.fillMaxSize()) {
        // Top Bar
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn() + slideInVertically { -it },
            exit = fadeOut() + slideOutVertically { -it },
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Surface(
                color = palette.overlaySurface,
                shadowElevation = 4.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                            .height(56.dp)
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = stringResource(R.string.action_back),
                                tint = palette.text
                            )
                        }
                        Column(modifier = Modifier.weight(1f).padding(horizontal = 4.dp)) {
                            Text(
                                text = bookTitle,
                                color = palette.text,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = chapterTitle,
                                color = palette.secondaryText,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        // Plugin-contributed top bar actions (e.g., Search, Bookmark Toggle, TTS)
                        pluginHost.readerTopActions.forEach { action ->
                            action.RenderAction(controller, palette)
                        }
                    }
                    HorizontalDivider(color = palette.divider, thickness = 0.5.dp)
                }
            }
        }

        // Bottom Bar
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn() + slideInVertically { it },
            exit = fadeOut() + slideOutVertically { it },
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            var sliderValue by remember { mutableFloatStateOf(overallProgress) }
            var isDragging by remember { mutableStateOf(false) }

            LaunchedEffect(overallProgress) {
                if (!isDragging) sliderValue = overallProgress
            }

            Surface(
                color = palette.overlaySurface,
                shadowElevation = 6.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                        .padding(top = 6.dp, bottom = 10.dp)
                ) {
                    HorizontalDivider(color = palette.divider, thickness = 0.5.dp)
                    Spacer(modifier = Modifier.height(6.dp))

                    // Chapter & Progress Slider row
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = onPrevChapter, enabled = chapterIndex > 0) {
                            Text(
                                text = stringResource(R.string.reader_prev_chapter),
                                color = if (chapterIndex > 0) palette.text else palette.secondaryText.copy(alpha = 0.45f),
                                fontSize = 13.sp
                            )
                        }
                        Slider(
                            value = sliderValue.coerceIn(0f, 1f),
                            onValueChange = {
                                isDragging = true
                                sliderValue = it
                            },
                            onValueChangeFinished = {
                                isDragging = false
                                onSeekProgress(sliderValue)
                            },
                            colors = SliderDefaults.colors(
                                thumbColor = palette.accent,
                                activeTrackColor = palette.accent,
                                inactiveTrackColor = palette.divider
                            ),
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onNextChapter, enabled = chapterIndex + 1 < totalChapters) {
                            Text(
                                text = stringResource(R.string.reader_next_chapter),
                                color = if (chapterIndex + 1 < totalChapters) palette.text else palette.secondaryText.copy(alpha = 0.45f),
                                fontSize = 13.sp
                            )
                        }
                    }

                    // Bottom quick action bar (core items + optional mode toggle + plugin actions)
                    val extraViewportCount = pluginHost.readerViewports.size
                    val totalItems = 3 + (if (extraViewportCount > 0) 1 else 0) + pluginHost.readerBottomActions.size
                    val rowModifier = if (totalItems > 5) {
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 8.dp)
                    } else {
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp)
                    }

                    Row(
                        modifier = rowModifier,
                        horizontalArrangement = if (totalItems > 5) Arrangement.spacedBy(4.dp) else Arrangement.SpaceEvenly
                    ) {
                        ChromeActionItem(
                            icon = Icons.AutoMirrored.Rounded.FormatListBulleted,
                            label = stringResource(R.string.reader_toc),
                            palette = palette,
                            onClick = onOpenToc
                        )
                        ChromeActionItem(
                            icon = Icons.Rounded.Brightness6,
                            label = stringResource(R.string.reader_brightness),
                            palette = palette,
                            onClick = onOpenBrightness
                        )
                        ChromeActionItem(
                            icon = Icons.Rounded.TextFields,
                            label = stringResource(R.string.reader_typography),
                            palette = palette,
                            onClick = onOpenTypography
                        )
                        if (extraViewportCount > 0) {
                            val nextViewport = if (readingModeId == CoreReadingModes.PAGINATED) {
                                pluginHost.readerViewports.first()
                            } else {
                                val currentIdx = pluginHost.readerViewports.indexOfFirst { it.modeId == readingModeId }
                                pluginHost.readerViewports.getOrNull(currentIdx + 1)
                            }
                            ChromeActionItem(
                                icon = nextViewport?.icon ?: Icons.Rounded.ViewCarousel,
                                label = nextViewport?.resolveDisplayName() ?: stringResource(R.string.mode_paginated),
                                palette = palette,
                                onClick = onCycleReadingMode
                            )
                        }
                        pluginHost.readerBottomActions.forEach { action ->
                            action.RenderAction(controller, palette)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ChromeActionItem(
    icon: ImageVector,
    label: String,
    palette: ReaderThemePalette,
    onClick: () -> Unit
) {
    TextButton(onClick = onClick) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = palette.text,
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = label,
                color = palette.secondaryText,
                fontSize = 11.sp
            )
        }
    }
}
