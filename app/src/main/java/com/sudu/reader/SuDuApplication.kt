package com.sudu.reader

import android.app.Application
import com.sudu.reader.core.data.db.AppDatabase
import com.sudu.reader.core.data.importer.BookImporter
import com.sudu.reader.core.data.importer.StarterBookSeeder
import com.sudu.reader.core.data.prefs.ReaderPreferences
import com.sudu.reader.core.data.repository.BookRepository
import com.sudu.reader.core.engine.epub.EpubFormatProvider
import com.sudu.reader.core.engine.txt.TxtFormatProvider
import com.sudu.reader.core.plugin.ExternalPluginBootInput
import com.sudu.reader.core.plugin.PluginHost
import com.sudu.reader.core.plugin.PluginPreferences
import com.sudu.reader.core.plugin.external.BootCrashGuard
import com.sudu.reader.core.plugin.external.ExternalPluginInstaller
import com.sudu.reader.core.plugin.external.ExternalPluginLoader
import com.sudu.reader.core.plugin.external.ExternalPluginRegistry
import com.sudu.reader.core.plugin.external.SharedPreferencesCrashGuardStore
import com.sudu.reader.core.ui.theme.CoreReaderThemes
import com.sudu.reader.plugins.PluginCatalog
import java.io.File

class AppContainer(
    application: Application,
    pruneOrphans: Boolean = true
) {
    val database: AppDatabase = AppDatabase.getInstance(application)
    val preferences: ReaderPreferences = ReaderPreferences(application)
    val pluginPreferences: PluginPreferences = PluginPreferences(application)

    val bootCrashGuard: BootCrashGuard = BootCrashGuard(
        store = SharedPreferencesCrashGuardStore(application.applicationContext)
    )

    private val optimizedDexDir: File = File(application.codeCacheDir, "external_plugin_oat")

    val externalPluginRegistry: ExternalPluginRegistry = ExternalPluginRegistry(
        pluginsRootDir = File(application.filesDir, "external_plugins")
    ).also { registry ->
        if (pruneOrphans) {
            registry.pruneOrphanedDirectories(optimizedDexDir = optimizedDexDir)
        }
    }

    val externalPluginInstaller: ExternalPluginInstaller = ExternalPluginInstaller(
        registry = externalPluginRegistry
    )

    private val externalPluginLoader: ExternalPluginLoader = ExternalPluginLoader(
        pluginsRootDir = externalPluginRegistry.pluginsRootDir,
        optimizedDexDir = optimizedDexDir,
        hostClassLoader = application.classLoader
    )

    val pluginHost: PluginHost = run {
        val catalog = PluginCatalog.createAll()
        val installedExternal = externalPluginRegistry.getAll()

        val defaultsById = linkedMapOf<String, Boolean>().apply {
            catalog.forEach { put(it.metadata.id, it.metadata.enabledByDefault) }
            installedExternal.forEach { putIfAbsent(it.manifest.id, true) }
        }
        val enabledIds = pluginPreferences.readEnabledIdsAtBootByDefaults(defaultsById)
        val builtInIds = catalog.map { it.metadata.id }.toSet()

        val hasEnabledExternal = installedExternal.any { record ->
            record.manifest.id !in builtInIds && record.manifest.id in enabledIds
        }
        val safeMode = bootCrashGuard.beginBoot(hasEnabledExternalPlugins = hasEnabledExternal)

        val externalInputs = installedExternal.map { record ->
            val id = record.manifest.id
            when {
                id in builtInIds || id !in enabledIds -> ExternalPluginBootInput(record = record)
                safeMode -> ExternalPluginBootInput(record = record, skippedForSafeMode = true)
                else -> ExternalPluginBootInput(
                    record = record,
                    outcome = externalPluginLoader.load(record)
                )
            }
        }

        PluginHost(
            appContext = application.applicationContext,
            catalog = catalog,
            enabledPluginIds = enabledIds,
            coreFormats = listOf(EpubFormatProvider, TxtFormatProvider),
            coreThemes = CoreReaderThemes.all,
            pluginKvDao = database.pluginKvDao(),
            externalInputs = externalInputs,
            isSafeMode = safeMode
        )
    }

    val bookImporter: BookImporter = BookImporter(
        context = application,
        bookDao = database.bookDao(),
        formatRegistry = pluginHost.formatRegistry
    )

    val starterBookSeeder: StarterBookSeeder = StarterBookSeeder.create(
        bookDao = database.bookDao(),
        preferences = preferences,
        importer = bookImporter
    )

    val bookRepository: BookRepository = BookRepository(
        database = database,
        importer = bookImporter,
        onBookDeleted = { bookId -> pluginHost.notifyBookDeleted(bookId) }
    )
}

class SuDuApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this, pruneOrphans = true)
    }

    /** Rebuilds [AppContainer] and [PluginHost] from the latest saved [PluginPreferences]. */
    fun reloadContainer() {
        // Avoid deleting previously-loaded DEX dirs while the same process is transitioning.
        container = AppContainer(this, pruneOrphans = false)
    }
}
