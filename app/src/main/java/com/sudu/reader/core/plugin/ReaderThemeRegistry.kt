package com.sudu.reader.core.plugin

import com.sudu.reader.pluginapi.ReaderThemePalette

/**
 * Registry of built-in and plugin-provided reading palettes.
 */
class ReaderThemeRegistry(
    themes: List<ReaderThemePalette>
) {
    val allThemes: List<ReaderThemePalette> = themes.distinctBy { it.id.lowercase() }
    private val byId: Map<String, ReaderThemePalette> = allThemes.associateBy { it.id.lowercase() }

    fun resolve(themeId: String): ReaderThemePalette {
        return byId[themeId.lowercase()] ?: allThemes.first()
    }
}
