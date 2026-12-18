package com.sudu.reader.ui.reader.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BrightnessHigh
import androidx.compose.material.icons.rounded.BrightnessLow
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sudu.reader.R
import com.sudu.reader.data.prefs.PageTurnAnimation
import com.sudu.reader.data.prefs.ReaderFontFamily
import com.sudu.reader.data.prefs.ReaderSettings
import com.sudu.reader.data.prefs.ReaderThemeId
import com.sudu.reader.data.prefs.ReadingMode
import com.sudu.reader.ui.theme.toPalette

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TypographySheet(
    settings: ReaderSettings,
    onDismiss: () -> Unit,
    onThemeSelected: (ReaderThemeId) -> Unit,
    onFontSizeChange: (Float) -> Unit,
    onLineHeightChange: (Float) -> Unit,
    onParagraphSpacingChange: (Float) -> Unit,
    onHorizontalMarginChange: (Float) -> Unit,
    onFontFamilySelected: (ReaderFontFamily) -> Unit,
    onFirstLineIndentChange: (Boolean) -> Unit,
    onReadingModeSelected: (ReadingMode) -> Unit,
    onPageAnimationSelected: (PageTurnAnimation) -> Unit,
    onVolumeKeysChange: (Boolean) -> Unit,
    onKeepScreenOnChange: (Boolean) -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 4.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 5 Eye-Care Reading Themes
            SectionLabel(stringResource(R.string.setting_theme))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                ReaderThemeId.entries.forEach { themeId ->
                    val themePalette = themeId.toPalette()
                    val selected = settings.readerTheme == themeId
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onThemeSelected(themeId) }
                            .padding(horizontal = 4.dp, vertical = 4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .background(themePalette.background)
                                .border(
                                    width = if (selected) 2.5.dp else 1.dp,
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                    shape = CircleShape
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (selected) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = themePalette.accent,
                                    modifier = Modifier.size(20.dp)
                                )
                            } else {
                                Text("Aa", color = themePalette.text, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = when (themeId) {
                                ReaderThemeId.PAPER_DAY -> stringResource(R.string.theme_paper_day)
                                ReaderThemeId.SEPIA -> stringResource(R.string.theme_sepia)
                                ReaderThemeId.SAGE -> stringResource(R.string.theme_sage)
                                ReaderThemeId.WARM_NIGHT -> stringResource(R.string.theme_warm_night)
                                ReaderThemeId.OLED_BLACK -> stringResource(R.string.theme_oled_black)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            HorizontalDivider()

            // Typography Sliders
            LabeledSlider(
                label = stringResource(R.string.setting_font_size),
                valueText = "${settings.fontSizeSp.toInt()} sp",
                value = settings.fontSizeSp,
                range = 14f..32f,
                steps = 17,
                onValueChange = onFontSizeChange
            )

            LabeledSlider(
                label = stringResource(R.string.setting_line_height),
                valueText = String.format(java.util.Locale.US, "%.2fx", settings.lineHeightMultiplier),
                value = settings.lineHeightMultiplier,
                range = 1.2f..2.2f,
                steps = 9,
                onValueChange = onLineHeightChange
            )

            LabeledSlider(
                label = stringResource(R.string.setting_paragraph_spacing),
                valueText = "${settings.paragraphSpacingDp.toInt()} dp",
                value = settings.paragraphSpacingDp,
                range = 4f..28f,
                steps = 11,
                onValueChange = onParagraphSpacingChange
            )

            LabeledSlider(
                label = stringResource(R.string.setting_margins),
                valueText = "${settings.horizontalMarginDp.toInt()} dp",
                value = settings.horizontalMarginDp,
                range = 10f..40f,
                steps = 14,
                onValueChange = onHorizontalMarginChange
            )

            // Font Family
            SectionLabel(stringResource(R.string.setting_font_family))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ReaderFontFamily.entries.forEach { family ->
                    FilterChip(
                        selected = settings.fontFamily == family,
                        onClick = { onFontFamilySelected(family) },
                        label = {
                            Text(
                                when (family) {
                                    ReaderFontFamily.SERIF -> stringResource(R.string.font_serif)
                                    ReaderFontFamily.SANS -> stringResource(R.string.font_sans)
                                    ReaderFontFamily.MONO -> stringResource(R.string.font_mono)
                                }
                            )
                        }
                    )
                }
            }

            HorizontalDivider()

            // Reading Mode & Page Turn Animation
            SectionLabel(stringResource(R.string.setting_reading_mode))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilterChip(
                    selected = settings.readingMode == ReadingMode.PAGINATED,
                    onClick = { onReadingModeSelected(ReadingMode.PAGINATED) },
                    label = { Text(stringResource(R.string.mode_paginated)) }
                )
                FilterChip(
                    selected = settings.readingMode == ReadingMode.VERTICAL_SCROLL,
                    onClick = { onReadingModeSelected(ReadingMode.VERTICAL_SCROLL) },
                    label = { Text(stringResource(R.string.mode_scroll)) }
                )
            }

            if (settings.readingMode == ReadingMode.PAGINATED) {
                SectionLabel(stringResource(R.string.setting_page_animation))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PageTurnAnimation.entries.forEach { anim ->
                        FilterChip(
                            selected = settings.pageTurnAnimation == anim,
                            onClick = { onPageAnimationSelected(anim) },
                            label = {
                                Text(
                                    when (anim) {
                                        PageTurnAnimation.SLIDE -> stringResource(R.string.anim_slide)
                                        PageTurnAnimation.COVER -> stringResource(R.string.anim_cover)
                                        PageTurnAnimation.NONE -> stringResource(R.string.anim_none)
                                    }
                                )
                            }
                        )
                    }
                }
            }

            HorizontalDivider()

            // Switches
            LabeledSwitch(
                label = stringResource(R.string.setting_first_line_indent),
                checked = settings.firstLineIndent,
                onCheckedChange = onFirstLineIndentChange
            )
            LabeledSwitch(
                label = stringResource(R.string.setting_volume_keys),
                checked = settings.volumeKeyPageTurn,
                onCheckedChange = onVolumeKeysChange
            )
            LabeledSwitch(
                label = stringResource(R.string.setting_keep_screen_on),
                checked = settings.keepScreenOn,
                onCheckedChange = onKeepScreenOnChange
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrightnessSheet(
    followSystem: Boolean,
    brightness: Float,
    onDismiss: () -> Unit,
    onFollowSystemChange: (Boolean) -> Unit,
    onBrightnessChange: (Float) -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.reader_brightness),
                    style = MaterialTheme.typography.titleMedium
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.reader_follow_system_brightness),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Switch(
                        checked = followSystem,
                        onCheckedChange = onFollowSystemChange
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(Icons.Rounded.BrightnessLow, contentDescription = null)
                Slider(
                    value = brightness.coerceIn(0.05f, 1f),
                    onValueChange = {
                        if (followSystem) onFollowSystemChange(false)
                        onBrightnessChange(it)
                    },
                    valueRange = 0.05f..1f,
                    modifier = Modifier.weight(1f)
                )
                Icon(Icons.Rounded.BrightnessHigh, contentDescription = null)
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun LabeledSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = label, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            steps = steps
        )
    }
}

@Composable
private fun LabeledSwitch(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
