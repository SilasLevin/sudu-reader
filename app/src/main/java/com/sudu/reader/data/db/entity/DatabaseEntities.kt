package com.sudu.reader.data.db.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "shelf_groups")
data class ShelfGroupEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val sortOrder: Int = 0,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "books",
    foreignKeys = [
        ForeignKey(
            entity = ShelfGroupEntity::class,
            parentColumns = ["id"],
            childColumns = ["groupId"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [
        Index(value = ["contentHash"], unique = true),
        Index(value = ["groupId"])
    ]
)
data class BookEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val author: String = "",
    val format: String,
    val filePath: String,
    val coverPath: String? = null,
    val coverSeed: Int = 0,
    val contentHash: String,
    val fileSize: Long = 0L,
    val encoding: String = "UTF-8",
    val groupId: Long? = null,
    val currentChapterIndex: Int = 0,
    val currentBlockIndex: Int = 0,
    val currentCharOffset: Int = 0,
    val progress: Float = 0f,
    val totalChapters: Int = 1,
    val addedAt: Long = System.currentTimeMillis(),
    val lastReadAt: Long = 0L
)

@Entity(
    tableName = "bookmarks",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["bookId"])]
)
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val bookId: Long,
    val chapterIndex: Int,
    val chapterTitle: String,
    val blockIndex: Int,
    val charOffset: Int,
    val snippet: String,
    val progress: Float,
    val createdAt: Long = System.currentTimeMillis()
)
