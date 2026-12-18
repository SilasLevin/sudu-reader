package com.sudu.reader.core.plugin

import android.content.Context
import com.sudu.reader.core.data.db.dao.PluginKvDao
import com.sudu.reader.pluginapi.BookFormatProvider
import com.sudu.reader.pluginapi.BookInfo
import com.sudu.reader.pluginapi.BookshelfBookAction
import com.sudu.reader.pluginapi.BookshelfTopAction
import com.sudu.reader.pluginapi.ChapterMeta
import com.sudu.reader.pluginapi.ContentBlock
import com.sudu.reader.pluginapi.ContentTransformer
import com.sudu.reader.pluginapi.InlineImageOverlayHandler
import com.sudu.reader.pluginapi.PaginatedPageInterceptor
import com.sudu.reader.pluginapi.PluginContext
import com.sudu.reader.pluginapi.PluginStorage
import com.sudu.reader.pluginapi.ReaderActionContribution
import com.sudu.reader.pluginapi.ReaderActionLocation
import com.sudu.reader.pluginapi.ReaderOverlayContribution
import com.sudu.reader.pluginapi.ReaderPage
import com.sudu.reader.pluginapi.ReaderPanelContribution
import com.sudu.reader.pluginapi.ReaderThemePalette
import com.sudu.reader.pluginapi.ReaderViewportPlugin
import com.sudu.reader.pluginapi.SuDuPlugin

data class LoadedPlugin(
    val plugin: SuDuPlugin,
    val context: PluginContext
)

/**
 * Boot-time plugin runtime that initializes all enabled plugins and exposes their
 * merged extension points cleanly to the core app.
 *
 * Disabled plugins are never initialized and have zero UI or runtime footprint.
 */
class PluginHost(
    appContext: Context,
    val catalog: List<SuDuPlugin>,
    enabledPluginIds: Set<String>,
    coreFormats: List<BookFormatProvider>,
    coreThemes: List<ReaderThemePalette>,
    private val pluginKvDao: PluginKvDao? = null,
    storageFactory: ((pluginId: String) -> PluginStorage)? = null
) {
    val activePlugins: List<LoadedPlugin>
    val activePluginIds: Set<String>

    val formatRegistry: BookFormatRegistry
    val themeRegistry: ReaderThemeRegistry
    val contentTransformers: List<ContentTransformer>
    val readerViewports: List<ReaderViewportPlugin>
    val paginatedPageInterceptors: List<PaginatedPageInterceptor>
    val inlineImageOverlayHandler: InlineImageOverlayHandler?
    val readerTopActions: List<ReaderActionContribution>
    val readerBottomActions: List<ReaderActionContribution>
    val readerPanels: Map<String, ReaderPanelContribution>
    val readerOverlays: List<ReaderOverlayContribution>
    val bookshelfTopActions: List<BookshelfTopAction>
    val bookshelfBookActions: List<BookshelfBookAction>

    private val contextsById: Map<String, PluginContext>

    init {
        val loaded = mutableListOf<LoadedPlugin>()
        val ctxMap = linkedMapOf<String, PluginContext>()

        for (plugin in catalog) {
            val id = plugin.metadata.id
            if (id !in enabledPluginIds) continue

            val storage = storageFactory?.invoke(id)
                ?: requireNotNull(pluginKvDao) { "Either pluginKvDao or storageFactory must be provided" }
                    .let { RoomPluginStorage(it, id) }

            val context = object : PluginContext {
                override val appContext: Context = appContext
                override val storage: PluginStorage = storage
            }
            plugin.onInitialize(context)
            loaded.add(LoadedPlugin(plugin, context))
            ctxMap[id] = context
        }

        activePlugins = loaded
        activePluginIds = loaded.map { it.plugin.metadata.id }.toSet()
        contextsById = ctxMap

        val formats = buildList {
            addAll(coreFormats)
            loaded.forEach { addAll(it.plugin.bookFormats()) }
        }
        formatRegistry = BookFormatRegistry(formats)

        val themes = buildList {
            addAll(coreThemes)
            loaded.forEach { addAll(it.plugin.readerThemes()) }
        }
        themeRegistry = ReaderThemeRegistry(themes)

        contentTransformers = loaded
            .flatMap { it.plugin.contentTransformers() }
            .sortedBy { it.priority }

        readerViewports = loaded
            .flatMap { it.plugin.readerViewports() }
            .distinctBy { it.modeId }

        paginatedPageInterceptors = loaded
            .flatMap { it.plugin.paginatedPageInterceptors() }
            .sortedBy { it.priority }

        inlineImageOverlayHandler = loaded
            .firstNotNullOfOrNull { it.plugin.inlineImageOverlayHandler() }

        val allReaderActions = loaded.flatMap { it.plugin.readerActions() }
        readerTopActions = allReaderActions
            .filter { it.location == ReaderActionLocation.TOP_BAR }
            .sortedBy { it.order }
        readerBottomActions = allReaderActions
            .filter { it.location == ReaderActionLocation.BOTTOM_BAR }
            .sortedBy { it.order }

        readerPanels = loaded
            .flatMap { it.plugin.readerPanels() }
            .associateBy { it.panelId }

        readerOverlays = loaded.flatMap { it.plugin.readerOverlays() }

        bookshelfTopActions = loaded
            .flatMap { it.plugin.bookshelfTopActions() }
            .sortedBy { it.order }

        bookshelfBookActions = loaded
            .flatMap { it.plugin.bookshelfBookActions() }
            .sortedBy { it.order }
    }

    fun contextFor(pluginId: String): PluginContext? = contextsById[pluginId]

    fun findViewport(modeId: String): ReaderViewportPlugin? =
        readerViewports.firstOrNull { it.modeId == modeId }

    fun findPageInterceptor(page: ReaderPage): PaginatedPageInterceptor? =
        paginatedPageInterceptors.firstOrNull { it.handlesPage(page) }

    suspend fun applyContentTransformers(
        book: BookInfo,
        chapter: ChapterMeta,
        blocks: List<ContentBlock>
    ): List<ContentBlock> {
        if (contentTransformers.isEmpty()) return blocks
        var current = blocks
        for (transformer in contentTransformers) {
            current = transformer.transform(book, chapter, current)
        }
        return current
    }

    suspend fun notifyBookDeleted(bookId: Long) {
        val scope = PluginStorage.bookScope(bookId)
        pluginKvDao?.clearScopeForAllPlugins(scope)
        for (loaded in activePlugins) {
            runCatching { loaded.plugin.onBookDeleted(bookId, loaded.context) }
        }
    }
}
