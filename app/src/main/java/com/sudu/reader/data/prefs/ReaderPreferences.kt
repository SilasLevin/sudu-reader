package com.sudu.reader.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.readerDataStore: DataStore<Preferences> by preferencesDataStore(name = "sudu_reader_prefs")

enum class AppThemeMode { SYSTEM, LIGHT, DARK }

enum class ReaderThemeId { PAPER_DAY, SEPIA, SAGE, WARM_NIGHT, OLED_BLACK }

enum class ReaderFontFamily { SANS, SERIF, MONO }

enum class ReadingMode { PAGINATED, VERTICAL_SCROLL }

enum class PageTurnAnimation { SLIDE, COVER, NONE }

enum class BookshelfSort { RECENT, ADDED, TITLE }

enum class BookshelfViewMode { GRID, LIST }

data class ReaderSettings(
    val appThemeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val readerTheme: ReaderThemeId = ReaderThemeId.PAPER_DAY,
    val fontSizeSp: Float = 19f,
    val lineHeightMultiplier: Float = 1.65f,
    val paragraphSpacingDp: Float = 12f,
    val horizontalMarginDp: Float = 20f,
    val verticalMarginDp: Float = 16f,
    val firstLineIndent: Boolean = true,
    val fontFamily: ReaderFontFamily = ReaderFontFamily.SERIF,
    val readingMode: ReadingMode = ReadingMode.PAGINATED,
    val pageTurnAnimation: PageTurnAnimation = PageTurnAnimation.SLIDE,
    val volumeKeyPageTurn: Boolean = true,
    val keepScreenOn: Boolean = false,
    val followSystemBrightness: Boolean = true,
    val customBrightness: Float = 0.5f,
    val bookshelfSort: BookshelfSort = BookshelfSort.RECENT,
    val bookshelfViewMode: BookshelfViewMode = BookshelfViewMode.GRID
)

class ReaderPreferences(private val context: Context) {

    private object Keys {
        val APP_THEME_MODE = stringPreferencesKey("app_theme_mode")
        val READER_THEME = stringPreferencesKey("reader_theme")
        val FONT_SIZE_SP = floatPreferencesKey("font_size_sp")
        val LINE_HEIGHT_MULTIPLIER = floatPreferencesKey("line_height_multiplier")
        val PARAGRAPH_SPACING_DP = floatPreferencesKey("paragraph_spacing_dp")
        val HORIZONTAL_MARGIN_DP = floatPreferencesKey("horizontal_margin_dp")
        val VERTICAL_MARGIN_DP = floatPreferencesKey("vertical_margin_dp")
        val FIRST_LINE_INDENT = booleanPreferencesKey("first_line_indent")
        val FONT_FAMILY = stringPreferencesKey("font_family")
        val READING_MODE = stringPreferencesKey("reading_mode")
        val PAGE_TURN_ANIMATION = stringPreferencesKey("page_turn_animation")
        val VOLUME_KEY_PAGE_TURN = booleanPreferencesKey("volume_key_page_turn")
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        val FOLLOW_SYSTEM_BRIGHTNESS = booleanPreferencesKey("follow_system_brightness")
        val CUSTOM_BRIGHTNESS = floatPreferencesKey("custom_brightness")
        val BOOKSHELF_SORT = stringPreferencesKey("bookshelf_sort")
        val BOOKSHELF_VIEW_MODE = stringPreferencesKey("bookshelf_view_mode")
    }

    val settingsFlow: Flow<ReaderSettings> = context.readerDataStore.data.map { prefs ->
        ReaderSettings(
            appThemeMode = enumOrDefault(prefs[Keys.APP_THEME_MODE], AppThemeMode.SYSTEM),
            readerTheme = enumOrDefault(prefs[Keys.READER_THEME], ReaderThemeId.PAPER_DAY),
            fontSizeSp = (prefs[Keys.FONT_SIZE_SP] ?: 19f).coerceIn(14f, 32f),
            lineHeightMultiplier = (prefs[Keys.LINE_HEIGHT_MULTIPLIER] ?: 1.65f).coerceIn(1.2f, 2.2f),
            paragraphSpacingDp = (prefs[Keys.PARAGRAPH_SPACING_DP] ?: 12f).coerceIn(4f, 28f),
            horizontalMarginDp = (prefs[Keys.HORIZONTAL_MARGIN_DP] ?: 20f).coerceIn(10f, 40f),
            verticalMarginDp = (prefs[Keys.VERTICAL_MARGIN_DP] ?: 16f).coerceIn(8f, 32f),
            firstLineIndent = prefs[Keys.FIRST_LINE_INDENT] ?: true,
            fontFamily = enumOrDefault(prefs[Keys.FONT_FAMILY], ReaderFontFamily.SERIF),
            readingMode = enumOrDefault(prefs[Keys.READING_MODE], ReadingMode.PAGINATED),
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
    suspend fun updateReaderTheme(theme: ReaderThemeId) = edit { it[Keys.READER_THEME] = theme.name }
    suspend fun updateFontSize(sizeSp: Float) = edit { it[Keys.FONT_SIZE_SP] = sizeSp.coerceIn(14f, 32f) }
    suspend fun updateLineHeight(multiplier: Float) = edit { it[Keys.LINE_HEIGHT_MULTIPLIER] = multiplier.coerceIn(1.2f, 2.2f) }
    suspend fun updateParagraphSpacing(dp: Float) = edit { it[Keys.PARAGRAPH_SPACING_DP] = dp.coerceIn(4f, 28f) }
    suspend fun updateHorizontalMargin(dp: Float) = edit { it[Keys.HORIZONTAL_MARGIN_DP] = dp.coerceIn(10f, 40f) }
    suspend fun updateVerticalMargin(dp: Float) = edit { it[Keys.VERTICAL_MARGIN_DP] = dp.coerceIn(8f, 32f) }
    suspend fun updateFirstLineIndent(enabled: Boolean) = edit { it[Keys.FIRST_LINE_INDENT] = enabled }
    suspend fun updateFontFamily(family: ReaderFontFamily) = edit { it[Keys.FONT_FAMILY] = family.name }
    suspend fun updateReadingMode(mode: ReadingMode) = edit { it[Keys.READING_MODE] = mode.name }
    suspend fun updatePageTurnAnimation(anim: PageTurnAnimation) = edit { it[Keys.PAGE_TURN_ANIMATION] = anim.name }
    suspend fun updateVolumeKeyPageTurn(enabled: Boolean) = edit { it[Keys.VOLUME_KEY_PAGE_TURN] = enabled }
    suspend fun updateKeepScreenOn(enabled: Boolean) = edit { it[Keys.KEEP_SCREEN_ON] = enabled }
    suspend fun updateFollowSystemBrightness(follow: Boolean) = edit { it[Keys.FOLLOW_SYSTEM_BRIGHTNESS] = follow }
    suspend fun updateCustomBrightness(value: Float) = edit { it[Keys.CUSTOM_BRIGHTNESS] = value.coerceIn(0.05f, 1.0f) }
    suspend fun updateBookshelfSort(sort: BookshelfSort) = edit { it[Keys.BOOKSHELF_SORT] = sort.name }
    suspend fun updateBookshelfViewMode(mode: BookshelfViewMode) = edit { it[Keys.BOOKSHELF_VIEW_MODE] = mode.name }

    private suspend fun edit(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.readerDataStore.edit(block)
    }

    private inline fun <reified T : Enum<T>> enumOrDefault(raw: String?, default: T): T {
        if (raw == null) return default
        return enumValues<T>().firstOrNull { it.name == raw } ?: default
    }
}
