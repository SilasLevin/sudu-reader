package com.sudu.reader.core.ui.theme

import androidx.compose.ui.graphics.Color
import com.sudu.reader.R
import com.sudu.reader.pluginapi.ReaderThemePalette

// Warm Minimalist Paper-Inspired App Palette (Light)
val PaperBgLight = Color(0xFFFAF7F2)
val PaperSurfaceLight = Color(0xFFFFFFFF)
val PaperSurfaceVariantLight = Color(0xFFF1EBE1)
val PaperPrimaryLight = Color(0xFF8C4A32)
val PaperOnPrimaryLight = Color(0xFFFFFFFF)
val PaperPrimaryContainerLight = Color(0xFFF3DFD6)
val PaperOnPrimaryContainerLight = Color(0xFF3A180C)
val PaperSecondaryLight = Color(0xFF5A6B5C)
val PaperOnBgLight = Color(0xFF23201C)
val PaperOnSurfaceVariantLight = Color(0xFF6E665C)
val PaperOutlineLight = Color(0xFFDDD5C7)

// Warm Minimalist Paper-Inspired App Palette (Dark)
val PaperBgDark = Color(0xFF161513)
val PaperSurfaceDark = Color(0xFF201E1B)
val PaperSurfaceVariantDark = Color(0xFF2B2824)
val PaperPrimaryDark = Color(0xFFD68C6E)
val PaperOnPrimaryDark = Color(0xFF2B1309)
val PaperPrimaryContainerDark = Color(0xFF4A2719)
val PaperOnPrimaryContainerDark = Color(0xFFF8DDD2)
val PaperSecondaryDark = Color(0xFF8CA490)
val PaperOnBgDark = Color(0xFFE8E3DB)
val PaperOnSurfaceVariantDark = Color(0xFFA39B90)
val PaperOutlineDark = Color(0xFF3A3630)

// Refined literary tones for auto-generated TXT covers
data class CoverPalette(
    val background: Color,
    val spine: Color,
    val title: Color,
    val accent: Color
)

val LiteraryCoverPalettes = listOf(
    CoverPalette(Color(0xFFEDE4D3), Color(0xFFD8CBB4), Color(0xFF2E261E), Color(0xFF9C5236)),
    CoverPalette(Color(0xFFDCE5DB), Color(0xFFC3D1C2), Color(0xFF202F23), Color(0xFF476B4E)),
    CoverPalette(Color(0xFFE6DDD9), Color(0xFFD0C2BC), Color(0xFF2E2220), Color(0xFF8C4A3B)),
    CoverPalette(Color(0xFFDDE2E6), Color(0xFFC2CBD2), Color(0xFF1E262E), Color(0xFF445D75)),
    CoverPalette(Color(0xFFECE2C8), Color(0xFFD7C8A3), Color(0xFF322818), Color(0xFF8C6B2E)),
    CoverPalette(Color(0xFFE4DFE6), Color(0xFFCBC3D0), Color(0xFF29222E), Color(0xFF665173))
)

/**
 * 5 built-in eye-care reading palettes.
 * Plugins may register additional [ReaderThemePalette] items via `SuDuPlugin.readerThemes()`.
 */
object CoreReaderThemes {
    val PaperDay = ReaderThemePalette(
        id = "paper_day",
        displayName = "Paper",
        displayNameRes = R.string.theme_paper_day,
        background = Color(0xFFFAF7F0),
        text = Color(0xFF26231F),
        secondaryText = Color(0xFF7B7368),
        divider = Color(0xFFE5DEC9),
        accent = Color(0xFF8C4A32),
        overlaySurface = Color(0xF5F5EFE4),
        isDark = false
    )

    val Sepia = ReaderThemePalette(
        id = "sepia",
        displayName = "Sepia",
        displayNameRes = R.string.theme_sepia,
        background = Color(0xFFF2E8D5),
        text = Color(0xFF3A2F23),
        secondaryText = Color(0xFF7D6D5B),
        divider = Color(0xFFDFD1B8),
        accent = Color(0xFF8A4E2C),
        overlaySurface = Color(0xF5EAE0CC),
        isDark = false
    )

    val Sage = ReaderThemePalette(
        id = "sage",
        displayName = "Sage",
        displayNameRes = R.string.theme_sage,
        background = Color(0xFFE3EDDF),
        text = Color(0xFF243326),
        secondaryText = Color(0xFF5D7260),
        divider = Color(0xFFC8DAC2),
        accent = Color(0xFF3D6B48),
        overlaySurface = Color(0xF5D9E6D4),
        isDark = false
    )

    val WarmNight = ReaderThemePalette(
        id = "warm_night",
        displayName = "Night",
        displayNameRes = R.string.theme_warm_night,
        background = Color(0xFF1E1D1B),
        text = Color(0xFFC8C2B8),
        secondaryText = Color(0xFF827C74),
        divider = Color(0xFF33302C),
        accent = Color(0xFFD08A68),
        overlaySurface = Color(0xF5262421),
        isDark = true
    )

    val OledBlack = ReaderThemePalette(
        id = "oled_black",
        displayName = "OLED",
        displayNameRes = R.string.theme_oled_black,
        background = Color(0xFF000000),
        text = Color(0xFFB5B0A8),
        secondaryText = Color(0xFF6B6761),
        divider = Color(0xFF242321),
        accent = Color(0xFFD08A68),
        overlaySurface = Color(0xF5141414),
        isDark = true
    )

    val all: List<ReaderThemePalette> = listOf(PaperDay, Sepia, Sage, WarmNight, OledBlack)
}
