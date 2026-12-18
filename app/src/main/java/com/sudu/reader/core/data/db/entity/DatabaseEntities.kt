package com.sudu.reader.core.data.db.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.sudu.reader.pluginapi.BookInfo
import com.sudu.reader.pluginapi.ReadingPosition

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
) {
    fun toBookInfo(): BookInfo = BookInfo(
        id = id,
        title = title,
        author = author,
        formatId = format,
        filePath = filePath,
        coverPath = coverPath,
        fileSize = fileSize,
        encoding = encoding,
        totalChapters = totalChapters,
        progress = progress,
        currentPosition = ReadingPosition(
            chapterIndex = currentChapterIndex,
            blockIndex = currentBlockIndex,
            charOffset = currentCharOffset
        )
    )
}

/**
 * Generic scoped key-value table for plugins (bookmarks, highlights, reading stats, custom config).
 * Keeps core schema frozen at version = 1 so plugin authors never need Room migrations.
 */
@Entity(
    tableName = "plugin_kv",
    primaryKeys = ["pluginId", "scope", "entryKey"],
    indices = [Index(value = ["scope"])]
)
data class PluginKvEntity(
    val pluginId: String,
    val scope: String,
    val entryKey: String,
    val value: String,
    val updatedAt: Long = System.currentTimeMillis()
)
