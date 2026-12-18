package com.sudu.reader.engine

import android.graphics.Bitmap
import com.sudu.reader.engine.model.BookFormat
import com.sudu.reader.engine.model.ChapterMeta
import com.sudu.reader.engine.model.ContentBlock
import java.io.Closeable

interface BookSource : Closeable {
    val format: BookFormat
    val chapters: List<ChapterMeta>

    suspend fun loadChapterBlocks(chapterIndex: Int): List<ContentBlock>

    suspend fun getImageDimensions(entryPath: String): Pair<Int, Int>? = null

    suspend fun loadImageBitmap(entryPath: String, maxWidthPx: Int, maxHeightPx: Int): Bitmap? = null

    fun chapterWeightPrefixSums(): LongArray {
        val sums = LongArray(chapters.size + 1)
        var acc = 0L
        for (i in chapters.indices) {
            sums[i] = acc
            acc += chapters[i].estimatedCharCount.coerceAtLeast(1).toLong()
        }
        sums[chapters.size] = acc.coerceAtLeast(1L)
        return sums
    }
}
