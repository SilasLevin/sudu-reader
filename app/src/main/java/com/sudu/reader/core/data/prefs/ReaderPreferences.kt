package com.sudu.reader.core.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.sudu.reader.pluginapi.CoreReadingModes
import com.sudu.reader.pluginapi.ReaderFontChoice
import com.sudu.reader.pluginapi.ReaderVisualSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.readerDataStore: DataStore<Preferences> by preferencesDataStore(name = "sudu_reader_prefs")

enum class AppThemeMode { SYSTEM, LIGHT, DARK }

enum class PageTurnAnimation { SLIDE, COVER, NONE }

enum class BookshelfSort { RECENT, ADDED, TITLE, PROGRESS }

enum class BookshelfViewMode { GRID, LIST }

data class ReaderSettings(
    val appThemeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val readerThemeId: String = "paper_day",
    val lastLightThemeId: String = "paper_day",
    val lastDarkThemeId: String = "warm_night",
    val readingModeId: String = CoreReadingModes.PAGINATED,
    val fontSizeSp: Float = 19f,
    val lineHeightMultiplier: Float = 1.65f,
    val paragraphSpacingDp: Float = 12f,
    val horizontalMarginDp: Float = 20f,
    val verticalMarginDp: Float = 16f,
    val firstLineIndent: Boolean = true,
    val justifyText: Boolean = true,
    val fontFamily: ReaderFontChoice = ReaderFontChoice.SERIF,
    val pageTurnAnimation: PageTurnAnimation = PageTurnAnimation.SLIDE,
    val volumeKeyPageTurn: Boolean = true,
    val keepScreenOn: Boolean = false,
    val followSystemBrightness: Boolean = true,
    val customBrightness: Float = 0.5f,
    val bookshelfSort: BookshelfSort = BookshelfSort.RECENT,
    val bookshelfViewMode: BookshelfViewMode = BookshelfViewMode.GRID
) {
    fun toVisualSettings(): ReaderVisualSettings = ReaderVisualSettings(
        readerThemeId = readerThemeId,
        readingModeId = readingModeId,
        fontSizeSp = fontSizeSp,
        lineHeightMultiplier = lineHeightMultiplier,
        paragraphSpacingDp = paragraphSpacingDp,
        horizontalMarginDp = horizontalMarginDp,
        verticalMarginDp = verticalMarginDp,
        firstLineIndent = firstLineIndent,
        fontFamily = fontFamily
    )
}

class ReaderPreferences(private val context: Context) {

    private object Keys {
        val APP_THEME_MODE = stringPreferencesKey("app_theme_mode")
        val READER_THEME_ID = stringPreferencesKey("reader_theme")
        val LAST_LIGHT_THEME_ID = stringPreferencesKey("last_light_theme")
        val LAST_DARK_THEME_ID = stringPreferencesKey("last_dark_theme")
        val READING_MODE_ID = stringPreferencesKey("reading_mode")
        val FONT_SIZE_SP = floatPreferencesKey("font_size_sp")
        val LINE_HEIGHT_MULTIPLIER = floatPreferencesKey("line_height_multiplier")
        val PARAGRAPH_SPACING_DP = floatPreferencesKey("paragraph_spacing_dp")
        val HORIZONTAL_MARGIN_DP = floatPreferencesKey("horizontal_margin_dp")
        val VERTICAL_MARGIN_DP = floatPreferencesKey("vertical_margin_dp")
        val FIRST_LINE_INDENT = booleanPreferencesKey("first_line_indent")
        val JUSTIFY_TEXT = booleanPreferencesKey("justify_text")
        val FONT_FAMILY = stringPreferencesKey("font_family")
        val PAGE_TURN_ANIMATION = stringPreferencesKey("page_turn_animation")
        val VOLUME_KEY_PAGE_TURN = booleanPreferencesKey("volume_key_page_turn")
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        val FOLLOW_SYSTEM_BRIGHTNESS = booleanPreferencesKey("follow_system_brightness")
        val CUSTOM_BRIGHTNESS = floatPreferencesKey("custom_brightness")
        val BOOKSHELF_SORT = stringPreferencesKey("bookshelf_sort")
        val BOOKSHELF_VIEW_MODE = stringPreferencesKey("bookshelf_view_mode")
        val STARTER_BOOK_SEEDED = booleanPreferencesKey("starter_book_seeded")
    }

    val settingsFlow: Flow<ReaderSettings> = context.readerDataStore.data.map { prefs ->
        ReaderSettings(
            appThemeMode = enumOrDefault(prefs[Keys.APP_THEME_MODE], AppThemeMode.SYSTEM),
            readerThemeId = normalizeThemeId(prefs[Keys.READER_THEME_ID]),
            lastLightThemeId = normalizeThemeId(prefs[Keys.LAST_LIGHT_THEME_ID], fallback = "paper_day"),
            lastDarkThemeId = normalizeThemeId(prefs[Keys.LAST_DARK_THEME_ID], fallback = "warm_night"),
            readingModeId = normalizeReadingModeId(prefs[Keys.READING_MODE_ID]),
            fontSizeSp = (prefs[Keys.FONT_SIZE_SP] ?: 19f).coerceIn(14f, 32f),
            lineHeightMultiplier = (prefs[Keys.LINE_HEIGHT_MULTIPLIER] ?: 1.65f).coerceIn(1.2f, 2.2f),
            paragraphSpacingDp = (prefs[Keys.PARAGRAPH_SPACING_DP] ?: 12f).coerceIn(4f, 28f),
            horizontalMarginDp = (prefs[Keys.HORIZONTAL_MARGIN_DP] ?: 20f).coerceIn(10f, 40f),
            verticalMarginDp = (prefs[Keys.VERTICAL_MARGIN_DP] ?: 16f).coerceIn(8f, 32f),
            firstLineIndent = prefs[Keys.FIRST_LINE_INDENT] ?: true,
            justifyText = prefs[Keys.JUSTIFY_TEXT] ?: true,
            fontFamily = enumOrDefault(prefs[Keys.FONT_FAMILY], ReaderFontChoice.SERIF),
            pageTurnAnimation = enumOrDefault(prefs[Keys.PAGE_TURN_ANIMATION], PageTurnAnimation.SLIDE),
            volumeKeyPageTurn = prefs[Keys.VOLUME_KEY_PAGE_TURN] ?: true,
            keepScreenOn = prefs[Keys.KEEP_SCREEN_ON] ?: false,
            followSystemBrightness = prefs[Keys.FOLLOW_SYSTEM_BRIGHTNESS] ?: true,
            customBrightness = (prefs[Keys.CUSTOM_BRIGHTNESS] ?: 0.5f).coerceIn(0.05f, 1.0f),
            bookshelfSort = enumOrDefault(prefs[Keys.BOOKSHELF_SORT], BookshelfSort.RECENT),
            bookshelfViewMode = enumOrDefault(prefs[Keys.BOOKSHELF_VIEW_MODE], BookshelfViewMode.GRID)
        )
    }

    suspend fun updateAppThemeMode(mode: AppThemeMode) = edit { it[Keys.APP_THEME_MODE] = mode.name }
    suspend fun updateReaderThemeId(themeId: String, isDark: Boolean? = null) = edit {
        it[Keys.READER_THEME_ID] = themeId
        when (isDark) {
            true -> it[Keys.LAST_DARK_THEME_ID] = themeId
            false -> it[Keys.LAST_LIGHT_THEME_ID] = themeId
            null -> Unit
        }
    }
    suspend fun updateReadingModeId(modeId: String) = edit { it[Keys.READING_MODE_ID] = modeId }
    suspend fun updateFontSize(sizeSp: Float) = edit { it[Keys.FONT_SIZE_SP] = sizeSp.coerceIn(14f, 32f) }
    suspend fun updateLineHeight(multiplier: Float) = edit { it[Keys.LINE_HEIGHT_MULTIPLIER] = multiplier.coerceIn(1.2f, 2.2f) }
    suspend fun updateParagraphSpacing(dp: Float) = edit { it[Keys.PARAGRAPH_SPACING_DP] = dp.coerceIn(4f, 28f) }
    suspend fun updateHorizontalMargin(dp: Float) = edit { it[Keys.HORIZONTAL_MARGIN_DP] = dp.coerceIn(10f, 40f) }
    suspend fun updateVerticalMargin(dp: Float) = edit { it[Keys.VERTICAL_MARGIN_DP] = dp.coerceIn(8f, 32f) }
    suspend fun updateFirstLineIndent(enabled: Boolean) = edit { it[Keys.FIRST_LINE_INDENT] = enabled }
    suspend fun updateJustifyText(enabled: Boolean) = edit { it[Keys.JUSTIFY_TEXT] = enabled }
    suspend fun updateFontFamily(family: ReaderFontChoice) = edit { it[Keys.FONT_FAMILY] = family.name }
    suspend fun updatePageTurnAnimation(anim: PageTurnAnimation) = edit { it[Keys.PAGE_TURN_ANIMATION] = anim.name }
    suspend fun updateVolumeKeyPageTurn(enabled: Boolean) = edit { it[Keys.VOLUME_KEY_PAGE_TURN] = enabled }
    suspend fun updateKeepScreenOn(enabled: Boolean) = edit { it[Keys.KEEP_SCREEN_ON] = enabled }
    suspend fun updateFollowSystemBrightness(follow: Boolean) = edit { it[Keys.FOLLOW_SYSTEM_BRIGHTNESS] = follow }
    suspend fun updateCustomBrightness(value: Float) = edit { it[Keys.CUSTOM_BRIGHTNESS] = value.coerceIn(0.05f, 1.0f) }
    suspend fun updateBookshelfSort(sort: BookshelfSort) = edit { it[Keys.BOOKSHELF_SORT] = sort.name }
    suspend fun updateBookshelfViewMode(mode: BookshelfViewMode) = edit { it[Keys.BOOKSHELF_VIEW_MODE] = mode.name }

    suspend fun resetTypographyDefaults() = edit {
        val defaults = ReaderSettings()
        it[Keys.FONT_SIZE_SP] = defaults.fontSizeSp
        it[Keys.LINE_HEIGHT_MULTIPLIER] = defaults.lineHeightMultiplier
        it[Keys.PARAGRAPH_SPACING_DP] = defaults.paragraphSpacingDp
        it[Keys.HORIZONTAL_MARGIN_DP] = defaults.horizontalMarginDp
        it[Keys.VERTICAL_MARGIN_DP] = defaults.verticalMarginDp
        it[Keys.FIRST_LINE_INDENT] = defaults.firstLineIndent
        it[Keys.JUSTIFY_TEXT] = defaults.justifyText
        it[Keys.FONT_FAMILY] = defaults.fontFamily.name
    }

    suspend fun isStarterBookSeeded(): Boolean =
        context.readerDataStore.data.map { it[Keys.STARTER_BOOK_SEEDED] ?: false }.first()

    suspend fun markStarterBookSeeded() = edit { it[Keys.STARTER_BOOK_SEEDED] = true }

    private suspend fun edit(block: (MutablePreferences) -> Unit) {
        context.readerDataStore.edit(block)
    }

    private fun normalizeThemeId(raw: String?, fallback: String = "paper_day"): String =
        raw?.lowercase()?.takeIf { it.isNotBlank() } ?: fallback

    private fun normalizeReadingModeId(raw: String?): String =
        raw?.lowercase()?.takeIf { it.isNotBlank() } ?: CoreReadingModes.PAGINATED

    private inline fun <reified T : Enum<T>> enumOrDefault(raw: String?, default: T): T {
        if (raw == null) return default
        return enumValues<T>().firstOrNull { it.name == raw } ?: default
    }
}
