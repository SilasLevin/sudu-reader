package com.sudu.reader.core.engine.epub

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import com.sudu.reader.pluginapi.BookSource
import com.sudu.reader.pluginapi.ChapterMeta
import com.sudu.reader.pluginapi.ContentBlock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

class EpubBookSource(
    private val zipFile: ZipFile,
    private val entryMap: Map<String, ZipEntry>,
    override val chapters: List<ChapterMeta>
) : BookSource {

    override val formatId: String = "EPUB"

    private val zipLock = Any()

    // Dynamic in-memory LRU cache (32..96 MB) so prev + current + next comic pages stay warm without eviction
    private val bitmapCache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 1024L / 6L).toInt().coerceIn(32 * 1024, 96 * 1024)
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    private val dimensionCache = HashMap<String, Pair<Int, Int>>()

    override suspend fun loadChapterBlocks(chapterIndex: Int): List<ContentBlock> =
        withContext(Dispatchers.IO) {
            val chapter = chapters.getOrNull(chapterIndex) ?: return@withContext emptyList()
            val html = readEntryText(chapter.sourceRef) ?: return@withContext emptyList()
            val baseDir = chapter.sourceRef.substringBeforeLast('/', missingDelimiterValue = "")
            val blocks = EpubXhtmlParser.parse(html, baseDir)
            if (blocks.isEmpty()) {
                listOf(ContentBlock.Heading(level = 1, text = chapter.title))
            } else {
                blocks
            }
        }

    override suspend fun getImageDimensions(entryPath: String): Pair<Int, Int>? =
        withContext(Dispatchers.IO) {
            synchronized(dimensionCache) {
                dimensionCache[entryPath]?.let { return@withContext it }
            }
            val bytes = readEntryBytes(entryPath) ?: return@withContext null
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            if (options.outWidth > 0 && options.outHeight > 0) {
                val pair = options.outWidth to options.outHeight
                synchronized(dimensionCache) { dimensionCache[entryPath] = pair }
                pair
            } else {
                null
            }
        }

    override fun getCachedImageBitmap(
        entryPath: String,
        maxWidthPx: Int,
        maxHeightPx: Int
    ): Bitmap? {
        val targetW = maxWidthPx.coerceAtLeast(128)
        val targetH = maxHeightPx.coerceAtLeast(128)
        val cacheKey = "$entryPath@${targetW}x${targetH}"
        return bitmapCache.get(cacheKey)?.takeIf { !it.isRecycled }
    }

    override suspend fun loadImageBitmap(
        entryPath: String,
        maxWidthPx: Int,
        maxHeightPx: Int
    ): Bitmap? {
        getCachedImageBitmap(entryPath, maxWidthPx, maxHeightPx)?.let { return it }
        return withContext(Dispatchers.IO) {
            val targetW = maxWidthPx.coerceAtLeast(128)
            val targetH = maxHeightPx.coerceAtLeast(128)
            val cacheKey = "$entryPath@${targetW}x${targetH}"
            bitmapCache.get(cacheKey)?.let { if (!it.isRecycled) return@withContext it }

            val bytes = readEntryBytes(entryPath) ?: return@withContext null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null

            synchronized(dimensionCache) {
                dimensionCache[entryPath] = bounds.outWidth to bounds.outHeight
            }

            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, targetW, targetH)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bitmap = runCatching {
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
            }.getOrNull() ?: return@withContext null

            bitmapCache.put(cacheKey, bitmap)
            bitmap
        }
    }

    private fun readEntryText(path: String): String? {
        val bytes = readEntryBytes(path) ?: return null
        return bytes.toString(Charsets.UTF_8)
    }

    private fun readEntryBytes(path: String): ByteArray? = synchronized(zipLock) {
        val entry = EpubPackageParser.findZipEntry(zipFile, entryMap, path) ?: return null
        runCatching {
            zipFile.getInputStream(entry).use { it.readBytes() }
        }.getOrNull()
    }

    override fun close() {
        bitmapCache.evictAll()
        synchronized(zipLock) {
            runCatching { zipFile.close() }
        }
    }

    companion object {
        fun open(file: File): EpubBookSource {
            val zip = ZipFile(file)
            val entryMap = EpubPackageParser.buildEntryLookup(zip)
            val info = EpubPackageParser.parse(zip, fallbackTitle = file.nameWithoutExtension)
            return EpubBookSource(zip, entryMap, info.chapters)
        }

        fun calculateInSampleSize(srcW: Int, srcH: Int, reqW: Int, reqH: Int): Int {
            var inSampleSize = 1
            if (srcH > reqH || srcW > reqW) {
                val halfH = srcH / 2
                val halfW = srcW / 2
                while ((halfH / inSampleSize) >= reqH && (halfW / inSampleSize) >= reqW) {
                    inSampleSize *= 2
                }
            }
            return inSampleSize.coerceAtLeast(1)
        }
    }
}
