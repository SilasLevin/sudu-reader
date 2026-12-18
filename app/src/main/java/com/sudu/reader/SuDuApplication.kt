package com.sudu.reader

import android.app.Application
import com.sudu.reader.data.db.AppDatabase
import com.sudu.reader.data.importer.BookImporter
import com.sudu.reader.data.prefs.ReaderPreferences
import com.sudu.reader.data.repository.BookRepository

class AppContainer(application: Application) {
    val database: AppDatabase = AppDatabase.getInstance(application)
    val preferences: ReaderPreferences = ReaderPreferences(application)
    val bookImporter: BookImporter = BookImporter(application, database.bookDao())
    val bookRepository: BookRepository = BookRepository(database, bookImporter)
}

class SuDuApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
