package com.sudu.reader.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.sudu.reader.data.db.entity.BookEntity
import com.sudu.reader.data.db.entity.BookmarkEntity
import com.sudu.reader.data.db.entity.ShelfGroupEntity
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

    @Query("UPDATE books SET groupId = :groupId WHERE id = :bookId")
    suspend fun updateGroup(bookId: Long, groupId: Long?)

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
interface BookmarkDao {
    @Query("SELECT * FROM bookmarks WHERE bookId = :bookId ORDER BY createdAt DESC")
    fun observeBookmarksForBook(bookId: Long): Flow<List<BookmarkEntity>>

    @Query("SELECT * FROM bookmarks WHERE bookId = :bookId")
    suspend fun getBookmarksForBook(bookId: Long): List<BookmarkEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(bookmark: BookmarkEntity): Long

    @Query("DELETE FROM bookmarks WHERE id = :bookmarkId")
    suspend fun deleteById(bookmarkId: Long)
}
