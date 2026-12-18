package com.sudu.reader.core.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.sudu.reader.core.data.db.dao.BookDao
import com.sudu.reader.core.data.db.dao.PluginKvDao
import com.sudu.reader.core.data.db.dao.ShelfGroupDao
import com.sudu.reader.core.data.db.entity.BookEntity
import com.sudu.reader.core.data.db.entity.PluginKvEntity
import com.sudu.reader.core.data.db.entity.ShelfGroupEntity

@Database(
    entities = [
        BookEntity::class,
        ShelfGroupEntity::class,
        PluginKvEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun bookDao(): BookDao
    abstract fun shelfGroupDao(): ShelfGroupDao
    abstract fun pluginKvDao(): PluginKvDao

    companion object {
        @Volatile
        private var instance: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "sudu_reader.db"
                ).build().also { instance = it }
            }
        }
    }
}
