package com.sudu.reader

import android.app.Application
import com.sudu.reader.core.data.db.AppDatabase
import com.sudu.reader.core.data.importer.BookImporter
import com.sudu.reader.core.data.prefs.ReaderPreferences
import com.sudu.reader.core.data.repository.BookRepository
import com.sudu.reader.core.engine.epub.EpubFormatProvider
import com.sudu.reader.core.engine.txt.TxtFormatProvider
import com.sudu.reader.core.plugin.PluginHost
import com.sudu.reader.core.plugin.PluginPreferences
import com.sudu.reader.core.ui.theme.CoreReaderThemes
import com.sudu.reader.plugins.PluginCatalog

class AppContainer(application: Application) {
    val database: AppDatabase = AppDatabase.getInstance(application)
    val preferences: ReaderPreferences = ReaderPreferences(application)
    val pluginPreferences: PluginPreferences = PluginPreferences(application)

    val pluginHost: PluginHost = run {
        val catalog = PluginCatalog.createAll()
        val enabledIds = pluginPreferences.readEnabledIdsAtBoot(catalog)
        PluginHost(
            appContext = application.applicationContext,
            catalog = catalog,
            enabledPluginIds = enabledIds,
            coreFormats = listOf(EpubFormatProvider, TxtFormatProvider),
            coreThemes = CoreReaderThemes.all,
            pluginKvDao = database.pluginKvDao()
        )
    }

    val bookImporter: BookImporter = BookImporter(
        context = application,
        bookDao = database.bookDao(),
        formatRegistry = pluginHost.formatRegistry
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
        container = AppContainer(this)
    }

    /** Rebuilds [AppContainer] and [PluginHost] from the latest saved [PluginPreferences]. */
    fun reloadContainer() {
        container = AppContainer(this)
    }
}
