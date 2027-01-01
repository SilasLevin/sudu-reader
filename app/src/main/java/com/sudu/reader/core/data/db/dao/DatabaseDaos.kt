package com.sudu.reader.core.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.sudu.reader.core.data.db.entity.BookEntity
import com.sudu.reader.core.data.db.entity.PluginKvEntity
import com.sudu.reader.core.data.db.entity.ShelfGroupEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface BookDao {
    @Query("SELECT * FROM books ORDER BY CASE WHEN lastReadAt > 0 THEN lastReadAt ELSE addedAt END DESC")
    fun observeAllBooks(): Flow<List<BookEntity>>

    @Query("SELECT * FROM books WHERE id = :bookId")
    fun observeBookById(bookId: Long): Flow<BookEntity?>

    @Query("SELECT * FROM books WHERE id = :bookId")
    suspend fun getBookById(bookId: Long): BookEntity?

    @Query("SELECT * FROM books WHERE contentHash = :hash LIMIT 1")
    suspend fun getBookByHash(hash: String): BookEntity?

    @Query("SELECT COUNT(*) FROM books")
    suspend fun countBooks(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(book: BookEntity): Long

    @Update
    suspend fun update(book: BookEntity)

    @Query(
        """
        UPDATE books
        SET currentChapterIndex = :chapterIndex,
            currentBlockIndex = :blockIndex,
            currentCharOffset = :charOffset,
            progress = :progress,
            totalChapters = :totalChapters,
            lastReadAt = :lastReadAt
        WHERE id = :bookId
        """
    )
    suspend fun updateReadingProgress(
        bookId: Long,
        chapterIndex: Int,
        blockIndex: Int,
        charOffset: Int,
        progress: Float,
        totalChapters: Int,
        lastReadAt: Long
    )

    @Query("UPDATE books SET title = :title, author = :author WHERE id = :bookId")
    suspend fun updateMetadata(bookId: Long, title: String, author: String)

    @Query("UPDATE books SET coverPath = :coverPath WHERE id = :bookId")
    suspend fun updateCoverPath(bookId: Long, coverPath: String?)

    @Query("UPDATE books SET encoding = :encoding, totalChapters = :totalChapters WHERE id = :bookId")
    suspend fun updateEncodingAndChapters(bookId: Long, encoding: String, totalChapters: Int)

    @Query(
        """
        UPDATE books
        SET currentChapterIndex = 0,
            currentBlockIndex = 0,
            currentCharOffset = 0,
            progress = 0.0,
            lastReadAt = 0
        WHERE id = :bookId
        """
    )
    suspend fun resetReadingProgress(bookId: Long)

    @Query("UPDATE books SET groupId = :groupId WHERE id = :bookId")
    suspend fun updateGroup(bookId: Long, groupId: Long?)

    @Query("UPDATE books SET groupId = :groupId WHERE id IN (:bookIds)")
    suspend fun updateGroupBatch(bookIds: List<Long>, groupId: Long?)

    @Query("DELETE FROM books WHERE id = :bookId")
    suspend fun deleteById(bookId: Long)
}

@Dao
interface ShelfGroupDao {
    @Query("SELECT * FROM shelf_groups ORDER BY sortOrder ASC, createdAt ASC")
    fun observeAllGroups(): Flow<List<ShelfGroupEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(group: ShelfGroupEntity): Long

    @Query("UPDATE shelf_groups SET name = :name WHERE id = :groupId")
    suspend fun rename(groupId: Long, name: String)

    @Query("DELETE FROM shelf_groups WHERE id = :groupId")
    suspend fun deleteById(groupId: Long)
}

@Dao
interface PluginKvDao {
    @Query("SELECT * FROM plugin_kv WHERE pluginId = :pluginId AND scope = :scope ORDER BY updatedAt DESC")
    fun observeScope(pluginId: String, scope: String): Flow<List<PluginKvEntity>>

    @Query("SELECT value FROM plugin_kv WHERE pluginId = :pluginId AND scope = :scope AND entryKey = :key LIMIT 1")
    suspend fun getValue(pluginId: String, scope: String, key: String): String?

    @Query("SELECT * FROM plugin_kv WHERE pluginId = :pluginId AND scope = :scope ORDER BY updatedAt DESC")
    suspend fun getScope(pluginId: String, scope: String): List<PluginKvEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: PluginKvEntity)

    @Query("DELETE FROM plugin_kv WHERE pluginId = :pluginId AND scope = :scope AND entryKey = :key")
    suspend fun delete(pluginId: String, scope: String, key: String)

    @Query("DELETE FROM plugin_kv WHERE pluginId = :pluginId AND scope = :scope")
    suspend fun clearScope(pluginId: String, scope: String)

    @Query("DELETE FROM plugin_kv WHERE scope = :scope")
    suspend fun clearScopeForAllPlugins(scope: String)

    @Query("DELETE FROM plugin_kv WHERE pluginId = :pluginId")
    suspend fun clearPlugin(pluginId: String)
}
