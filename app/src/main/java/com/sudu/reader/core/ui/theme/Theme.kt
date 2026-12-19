package com.sudu.reader.core.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.sudu.reader.core.data.prefs.AppThemeMode

val LocalIsAppDarkTheme = compositionLocalOf { false }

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

    val view = LocalView.current
    if (!view.isInEditMode) {
        LaunchedEffect(view, darkTheme) {
            val window = (view.context as? Activity)?.window ?: return@LaunchedEffect
            val insetsController = WindowCompat.getInsetsController(window, view)
            insetsController.isAppearanceLightStatusBars = !darkTheme
            insetsController.isAppearanceLightNavigationBars = !darkTheme
        }
    }

    CompositionLocalProvider(LocalIsAppDarkTheme provides darkTheme) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme,
            typography = SuDuTypography,
            content = content
        )
    }
}
