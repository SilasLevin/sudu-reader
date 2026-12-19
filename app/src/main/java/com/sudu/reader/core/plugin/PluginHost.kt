package com.sudu.reader.core.plugin

import android.content.Context
import com.sudu.reader.core.data.db.dao.PluginKvDao
import com.sudu.reader.core.plugin.external.AbiCompatibility
import com.sudu.reader.core.plugin.external.AssetBackedPluginContext
import com.sudu.reader.core.plugin.external.ExternalPluginLoadOutcome
import com.sudu.reader.core.plugin.external.InstalledExternalPlugin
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
import com.sudu.reader.pluginapi.PluginMetadata
import com.sudu.reader.pluginapi.PluginStorage
import com.sudu.reader.pluginapi.ReaderActionContribution
import com.sudu.reader.pluginapi.ReaderActionLocation
import com.sudu.reader.pluginapi.ReaderOverlayContribution
import com.sudu.reader.pluginapi.ReaderPage
import com.sudu.reader.pluginapi.ReaderPanelContribution
import com.sudu.reader.pluginapi.ReaderThemePalette
import com.sudu.reader.pluginapi.ReaderViewportPlugin
import com.sudu.reader.pluginapi.SuDuPlugin
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

enum class PluginSourceKind {
    BUILT_IN,
    EXTERNAL
}

enum class PluginRuntimeState {
    ACTIVE,
    DISABLED,
    SAFE_MODE_SKIPPED,
    INCOMPATIBLE,
    LOAD_FAILED
}

data class ManagedPluginEntry(
    val id: String,
    val metadata: PluginMetadata,
    val source: PluginSourceKind,
    val runtimeState: PluginRuntimeState,
    val plugin: SuDuPlugin? = null,
    val externalRecord: InstalledExternalPlugin? = null,
    val compatibility: AbiCompatibility = AbiCompatibility.Compatible,
    val errorMessage: String? = null,
    val errorDetail: String? = null
)

data class ExternalPluginBootInput(
    val record: InstalledExternalPlugin,
    val outcome: ExternalPluginLoadOutcome? = null,
    val skippedForSafeMode: Boolean = false
)

data class LoadedPlugin(
    val plugin: SuDuPlugin,
    val context: PluginContext,
    val source: PluginSourceKind = PluginSourceKind.BUILT_IN
)

/**
 * Boot-time plugin runtime that initializes all enabled built-in and external `.suduplugin`
 * plugins and exposes their merged extension points cleanly to the core app.
 *
 * Disabled plugins are never initialized and have zero UI or runtime footprint.
 * External plugin initialization and hook collection are fully isolated with Throwable guards
 * so a faulty external plugin never breaks the host app or other plugins.
 */
class PluginHost(
    appContext: Context,
    val catalog: List<SuDuPlugin>,
    enabledPluginIds: Set<String>,
    coreFormats: List<BookFormatProvider>,
    coreThemes: List<ReaderThemePalette>,
    private val pluginKvDao: PluginKvDao? = null,
    storageFactory: ((pluginId: String) -> PluginStorage)? = null,
    externalInputs: List<ExternalPluginBootInput> = emptyList(),
    val isSafeMode: Boolean = false
) {
    val builtInPluginIds: Set<String> = catalog.map { it.metadata.id }.toSet()
    val allEntries: List<ManagedPluginEntry>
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
        val entries = mutableListOf<ManagedPluginEntry>()
        val ctxMap = linkedMapOf<String, PluginContext>()

        fun createStorage(pluginId: String): PluginStorage =
            storageFactory?.invoke(pluginId)
                ?: requireNotNull(pluginKvDao) { "Either pluginKvDao or storageFactory must be provided" }
                    .let { RoomPluginStorage(it, pluginId) }

        fun createContext(pluginId: String, assetsDir: File?): PluginContext {
            val storage = createStorage(pluginId)
            return if (assetsDir != null) {
                AssetBackedPluginContext(appContext, storage, assetsDir)
            } else {
                object : PluginContext {
                    override val appContext: Context = appContext
                    override val storage: PluginStorage = storage
                }
            }
        }

        // 1. Built-in compiled plugins (reserved IDs)
        for (plugin in catalog) {
            val id = plugin.metadata.id
            if (id !in enabledPluginIds) {
                entries.add(
                    ManagedPluginEntry(
                        id = id,
                        metadata = plugin.metadata,
                        source = PluginSourceKind.BUILT_IN,
                        runtimeState = PluginRuntimeState.DISABLED,
                        plugin = plugin
                    )
                )
                continue
            }

            val context = createContext(id, assetsDir = null)
            plugin.onInitialize(context)
            loaded.add(LoadedPlugin(plugin, context, PluginSourceKind.BUILT_IN))
            ctxMap[id] = context
            entries.add(
                ManagedPluginEntry(
                    id = id,
                    metadata = plugin.metadata,
                    source = PluginSourceKind.BUILT_IN,
                    runtimeState = PluginRuntimeState.ACTIVE,
                    plugin = plugin
                )
            )
        }

        // 2. External installed `.suduplugin` entries (isolated per plugin)
        for (input in externalInputs) {
            val record = input.record
            val id = record.manifest.id
            val manifestMeta = record.manifest.toPluginMetadata()
            val compat = record.manifest.checkCompatibility()

            // Defense-in-depth: never allow an external plugin to shadow a built-in plugin ID.
            if (id in builtInPluginIds) {
                entries.add(
                    ManagedPluginEntry(
                        id = id,
                        metadata = manifestMeta,
                        source = PluginSourceKind.EXTERNAL,
                        runtimeState = PluginRuntimeState.LOAD_FAILED,
                        externalRecord = record,
                        compatibility = compat,
                        errorMessage = "Reserved built-in plugin ID '$id' cannot be overridden."
                    )
                )
                continue
            }

            if (id !in enabledPluginIds) {
                entries.add(
                    ManagedPluginEntry(
                        id = id,
                        metadata = manifestMeta,
                        source = PluginSourceKind.EXTERNAL,
                        runtimeState = if (compat.isLoadable) PluginRuntimeState.DISABLED else PluginRuntimeState.INCOMPATIBLE,
                        externalRecord = record,
                        compatibility = compat
                    )
                )
                continue
            }

            if (input.skippedForSafeMode) {
                entries.add(
                    ManagedPluginEntry(
                        id = id,
                        metadata = manifestMeta,
                        source = PluginSourceKind.EXTERNAL,
                        runtimeState = PluginRuntimeState.SAFE_MODE_SKIPPED,
                        externalRecord = record,
                        compatibility = compat
                    )
                )
                continue
            }

            when (val outcome = input.outcome) {
                null -> {
                    entries.add(
                        ManagedPluginEntry(
                            id = id,
                            metadata = manifestMeta,
                            source = PluginSourceKind.EXTERNAL,
                            runtimeState = PluginRuntimeState.DISABLED,
                            externalRecord = record,
                            compatibility = compat
                        )
                    )
                }
                is ExternalPluginLoadOutcome.Incompatible -> {
                    entries.add(
                        ManagedPluginEntry(
                            id = id,
                            metadata = manifestMeta,
                            source = PluginSourceKind.EXTERNAL,
                            runtimeState = PluginRuntimeState.INCOMPATIBLE,
                            externalRecord = record,
                            compatibility = outcome.compatibility,
                            errorMessage = "Requires plugin API v${outcome.compatibility.pluginApiVersion} " +
                                "(host is v${outcome.compatibility.hostApiVersion})."
                        )
                    )
                }
                is ExternalPluginLoadOutcome.Failed -> {
                    entries.add(
                        ManagedPluginEntry(
                            id = id,
                            metadata = manifestMeta,
                            source = PluginSourceKind.EXTERNAL,
                            runtimeState = PluginRuntimeState.LOAD_FAILED,
                            externalRecord = record,
                            compatibility = compat,
                            errorMessage = outcome.errorMessage,
                            errorDetail = outcome.stackTrace
                        )
                    )
                }
                is ExternalPluginLoadOutcome.Loaded -> {
                    val context = createContext(id, assetsDir = outcome.assetsDir)
                    val initResult = runCatching {
                        outcome.plugin.onInitialize(context)
                        // Eagerly probe hook methods under isolation so broken bytecode fails here cleanly.
                        collectHooksSnapshot(outcome.plugin)
                    }
                    if (initResult.isFailure) {
                        val err = initResult.exceptionOrNull()
                        entries.add(
                            ManagedPluginEntry(
                                id = id,
                                metadata = manifestMeta,
                                source = PluginSourceKind.EXTERNAL,
                                runtimeState = PluginRuntimeState.LOAD_FAILED,
                                externalRecord = record,
                                compatibility = outcome.compatibility,
                                errorMessage = err?.let { "${it.javaClass.simpleName}: ${it.message}" }
                                    ?: "Plugin initialization failed",
                                errorDetail = err?.let { throwableTrace(it) }
                            )
                        )
                    } else {
                        loaded.add(LoadedPlugin(outcome.plugin, context, PluginSourceKind.EXTERNAL))
                        ctxMap[id] = context
                        entries.add(
                            ManagedPluginEntry(
                                id = id,
                                metadata = manifestMeta,
                                source = PluginSourceKind.EXTERNAL,
                                runtimeState = PluginRuntimeState.ACTIVE,
                                plugin = outcome.plugin,
                                externalRecord = record,
                                compatibility = outcome.compatibility
                            )
                        )
                    }
                }
            }
        }

        allEntries = entries
        activePlugins = loaded
        activePluginIds = loaded.map { it.plugin.metadata.id }.toSet()
        contextsById = ctxMap

        val formats = buildList {
            addAll(coreFormats)
            loaded.forEach { addAll(safeList(it) { p -> p.bookFormats() }) }
        }
        formatRegistry = BookFormatRegistry(formats)

        val themes = buildList {
            addAll(coreThemes)
            loaded.forEach { addAll(safeList(it) { p -> p.readerThemes() }) }
        }
        themeRegistry = ReaderThemeRegistry(themes)

        contentTransformers = loaded
            .flatMap { safeList(it) { p -> p.contentTransformers() } }
            .sortedBy { it.priority }

        readerViewports = loaded
            .flatMap { safeList(it) { p -> p.readerViewports() } }
            .distinctBy { it.modeId }

        paginatedPageInterceptors = loaded
            .flatMap { safeList(it) { p -> p.paginatedPageInterceptors() } }
            .sortedBy { it.priority }

        inlineImageOverlayHandler = loaded
            .firstNotNullOfOrNull { runCatching { it.plugin.inlineImageOverlayHandler() }.getOrNull() }

        val allReaderActions = loaded.flatMap { safeList(it) { p -> p.readerActions() } }
        readerTopActions = allReaderActions
            .filter { it.location == ReaderActionLocation.TOP_BAR }
            .sortedBy { it.order }
        readerBottomActions = allReaderActions
            .filter { it.location == ReaderActionLocation.BOTTOM_BAR }
            .sortedBy { it.order }

        readerPanels = loaded
            .flatMap { safeList(it) { p -> p.readerPanels() } }
            .associateBy { it.panelId }

        readerOverlays = loaded.flatMap { safeList(it) { p -> p.readerOverlays() } }

        bookshelfTopActions = loaded
            .flatMap { safeList(it) { p -> p.bookshelfTopActions() } }
            .sortedBy { it.order }

        bookshelfBookActions = loaded
            .flatMap { safeList(it) { p -> p.bookshelfBookActions() } }
            .sortedBy { it.order }
    }

    fun contextFor(pluginId: String): PluginContext? = contextsById[pluginId]

    fun findViewport(modeId: String): ReaderViewportPlugin? =
        readerViewports.firstOrNull { it.modeId == modeId }

    fun findPageInterceptor(page: ReaderPage): PaginatedPageInterceptor? =
        paginatedPageInterceptors.firstOrNull { runCatching { it.handlesPage(page) }.getOrDefault(false) }

    suspend fun applyContentTransformers(
        book: BookInfo,
        chapter: ChapterMeta,
        blocks: List<ContentBlock>
    ): List<ContentBlock> {
        if (contentTransformers.isEmpty()) return blocks
        var current = blocks
        for (transformer in contentTransformers) {
            current = runCatching { transformer.transform(book, chapter, current) }
                .getOrDefault(current)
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

    private fun <T> safeList(loaded: LoadedPlugin, selector: (SuDuPlugin) -> List<T>): List<T> =
        runCatching { selector(loaded.plugin) }.getOrDefault(emptyList())

    private fun collectHooksSnapshot(plugin: SuDuPlugin) {
        plugin.bookFormats()
        plugin.readerThemes()
        plugin.contentTransformers()
        plugin.readerViewports()
        plugin.paginatedPageInterceptors()
        plugin.inlineImageOverlayHandler()
        plugin.readerActions()
        plugin.readerPanels()
        plugin.readerOverlays()
        plugin.bookshelfTopActions()
        plugin.bookshelfBookActions()
    }

    private fun throwableTrace(t: Throwable): String {
        val sw = StringWriter()
        t.printStackTrace(PrintWriter(sw))
        return sw.toString().take(4000)
    }
}
