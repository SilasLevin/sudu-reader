package com.sudu.reader.pluginapi

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import java.io.InputStream

enum class PluginCategory {
    READING_TOOL,
    COMIC_MEDIA,
    READING_MODE,
    BOOK_FORMAT,
    APPEARANCE,
    BOOKSHELF
}

data class PluginMetadata(
    val id: String,
    val name: String,
    val summary: String,
    val version: String = "1.0.0",
    val author: String = "SuDu",
    val category: PluginCategory = PluginCategory.READING_TOOL,
    val enabledByDefault: Boolean = true,
    val capabilities: List<String> = emptyList(),
    @StringRes val nameRes: Int? = null,
    @StringRes val summaryRes: Int? = null,
    val capabilityResIds: List<Int> = emptyList()
) {
    @Composable
    fun resolveName(): String = nameRes?.let { stringResource(it) } ?: name

    @Composable
    fun resolveSummary(): String = summaryRes?.let { stringResource(it) } ?: summary

    @Composable
    fun resolveCapabilities(): List<String> =
        if (capabilityResIds.isNotEmpty()) {
            capabilityResIds.map { stringResource(it) }
        } else {
            capabilities
        }
}

/**
 * Runtime context provided to an enabled plugin during [SuDuPlugin.onInitialize].
 */
interface PluginContext {
    val appContext: Context
    val storage: PluginStorage

    /**
     * Opens a read-only asset packaged under `assets/` inside an external `.suduplugin` archive.
     * Built-in plugins or plugins without packaged assets return `null`.
     */
    fun openAsset(relativePath: String): InputStream? = null

    /**
     * Lists relative asset paths under `assets/<dirPath>` inside an external `.suduplugin` archive.
     * Pass an empty string to list all packaged assets.
     */
    fun listAssets(dirPath: String = ""): List<String> = emptyList()
}

/**
 * Root contract for every SuDu plugin.
 *
 * All extension hooks have empty default implementations, so a plugin only overrides
 * the exact capabilities it needs. Register new plugins in `plugins/PluginCatalog.kt`.
 * Users can toggle any registered plugin on/off inside Settings -> Plugins (takes effect on restart).
 */
interface SuDuPlugin {
    val metadata: PluginMetadata

    /** Called once at application startup if this plugin is enabled. */
    fun onInitialize(context: PluginContext) {}

    /** Optional hook when a book is removed (scoped PluginStorage is already cleared automatically). */
    suspend fun onBookDeleted(bookId: Long, context: PluginContext) {}

    // 1. Book format extensions (e.g., CBZ, PDF, Markdown)
    fun bookFormats(): List<BookFormatProvider> = emptyList()

    // 2. Chapter content transformation pipeline (e.g., S2T, text cleanup, highlight injection)
    fun contentTransformers(): List<ContentTransformer> = emptyList()

    // 3. Reader viewport / reading mode extensions (e.g., Vertical Scroll, RTL Manga)
    fun readerViewports(): List<ReaderViewportPlugin> = emptyList()

    // 4. Paginated page renderer & inline image lightbox interceptors (e.g., Comic Zoom Viewer)
    fun paginatedPageInterceptors(): List<PaginatedPageInterceptor> = emptyList()
    fun inlineImageOverlayHandler(): InlineImageOverlayHandler? = null

    // 5. Reader UI slots (toolbar actions, modal panels, floating overlays) & custom themes
    fun readerActions(): List<ReaderActionContribution> = emptyList()
    fun readerPanels(): List<ReaderPanelContribution> = emptyList()
    fun readerOverlays(): List<ReaderOverlayContribution> = emptyList()
    fun readerThemes(): List<ReaderThemePalette> = emptyList()

    // 6. Bookshelf extensions
    fun bookshelfTopActions(): List<BookshelfTopAction> = emptyList()
    fun bookshelfBookActions(): List<BookshelfBookAction> = emptyList()

    // Optional plugin-specific settings UI rendered inside Plugin Manager
    val hasSettings: Boolean get() = false

    @Composable
    fun SettingsContent(context: PluginContext) {}
}
