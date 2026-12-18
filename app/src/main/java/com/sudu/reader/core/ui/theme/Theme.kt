package com.sudu.reader.core.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.sudu.reader.core.data.prefs.AppThemeMode

private val LightColorScheme = lightColorScheme(
    primary = PaperPrimaryLight,
    onPrimary = PaperOnPrimaryLight,
    primaryContainer = PaperPrimaryContainerLight,
    onPrimaryContainer = PaperOnPrimaryContainerLight,
    secondary = PaperSecondaryLight,
    secondaryContainer = PaperPrimaryContainerLight,
    onSecondaryContainer = PaperOnPrimaryContainerLight,
    background = PaperBgLight,
    onBackground = PaperOnBgLight,
    surface = PaperSurfaceLight,
    onSurface = PaperOnBgLight,
    surfaceVariant = PaperSurfaceVariantLight,
    onSurfaceVariant = PaperOnSurfaceVariantLight,
    outline = PaperOutlineLight,
    outlineVariant = PaperOutlineLight
)

private val DarkColorScheme = darkColorScheme(
    primary = PaperPrimaryDark,
    onPrimary = PaperOnPrimaryDark,
    primaryContainer = PaperPrimaryContainerDark,
    onPrimaryContainer = PaperOnPrimaryContainerDark,
    secondary = PaperSecondaryDark,
    secondaryContainer = PaperPrimaryContainerDark,
    onSecondaryContainer = PaperOnPrimaryContainerDark,
    background = PaperBgDark,
    onBackground = PaperOnBgDark,
    surface = PaperSurfaceDark,
    onSurface = PaperOnBgDark,
    surfaceVariant = PaperSurfaceVariantDark,
    onSurfaceVariant = PaperOnSurfaceVariantDark,
    outline = PaperOutlineDark,
    outlineVariant = PaperOutlineDark
)

private val SuDuTypography = Typography(
    headlineSmall = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp
    )
)

@Composable
fun SuDuTheme(
    appThemeMode: AppThemeMode = AppThemeMode.SYSTEM,
    content: @Composable () -> Unit
) {
    val darkTheme = when (appThemeMode) {
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
        AppThemeMode.LIGHT -> false
        AppThemeMode.DARK -> true
    }

    MaterialTheme(
        colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme,
        typography = SuDuTypography,
        content = content
    )
}
