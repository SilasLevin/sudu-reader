package com.sudu.reader.engine.txt

import com.sudu.reader.engine.model.ChapterMeta
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset

object TxtChapterParser {

    /** Maximum byte size for a single unsplit section to keep pagination snappy on huge TXT files. */
    private const val VIRTUAL_SECTION_BYTES = 24 * 1024L
    private const val MAX_SINGLE_CHAPTER_BEFORE_SPLIT = 120 * 1024L

    private val CHAPTER_PATTERNS = listOf(
        // Chinese standard chapter titles: 第一章 某某 / 第123回 / 卷一 / 第十节
        Regex("""^\s*第[零〇一二两三四五六七八九十百千万亿\d]+[章节回卷集部篇节](?:[\s　:：、.\-—].*)?$"""),
        // Chinese prologues / epilogues / extras
        Regex("""^\s*(?:序章|序言|楔子|引子|前言|序幕|尾声|后记|终章|番外|正文)(?:[\s　:：、.\-—].*)?$"""),
        // English chapter / part titles
        Regex("""^\s*(?:Chapter|CHAPTER|Part|PART|Prologue|Epilogue|Section)\s*[\dIVXLCDM]*(?:[\s:.\-—].*)?$"""),
        // Bracketed numeric chapters: 【一】 标题 / (01) 标题
        Regex("""^\s*[【\[（(][零一二三四五六七八九十百千万\d]+[】\]）)][\s　]+.{1,36}$""")
    )

    fun isChapterHeading(line: String): Boolean {
        val trimmed = line.trim()
        if (trimmed.isEmpty() || trimmed.length > 64) return false
        return CHAPTER_PATTERNS.any { it.matches(trimmed) }
    }

    fun parseChapters(file: File, charset: Charset): List<ChapterMeta> {
        val fileLength = file.length()
        if (!file.exists() || fileLength == 0L) {
            return listOf(
                ChapterMeta(
                    index = 0,
                    title = file.nameWithoutExtension.ifBlank { "正文" },
                    sourceRef = "0",
                    startByteOffset = 0L,
                    endByteOffset = 0L,
                    estimatedCharCount = 0
                )
            )
        }

        val isUtf16 = charset == Charsets.UTF_16LE || charset == Charsets.UTF_16BE
        val headings = if (isUtf16) {
            scanUtf16Headings(file, charset)
        } else {
            scanByteLineHeadings(file, charset)
        }

        val rawChapters = buildRawChapters(headings, fileLength, file.nameWithoutExtension)
        val balanced = splitOversizedChapters(file, charset, isUtf16, rawChapters)

        return balanced.mapIndexed { idx, item ->
            item.copy(index = idx, sourceRef = item.startByteOffset.toString())
        }
    }

    private data class HeadingHit(val title: String, val byteOffset: Long)

    private fun scanByteLineHeadings(file: File, charset: Charset): List<HeadingHit> {
        val hits = mutableListOf<HeadingHit>()
        val lineBuf = ByteArrayOutputStream(256)
        BufferedInputStream(file.inputStream(), 64 * 1024).use { input ->
            var offset = 0L
            var lineStart = 0L
            val chunk = ByteArray(16 * 1024)
            while (true) {
                val read = input.read(chunk)
                if (read <= 0) break
                for (i in 0 until read) {
                    val b = chunk[i]
                    if (b == '\n'.code.toByte()) {
                        processLineBuffer(lineBuf, lineStart, charset, hits)
                        lineBuf.reset()
                        lineStart = offset + 1
                    } else if (lineBuf.size() < 512) {
                        // Headings are short; cap buffer per line for speed and memory safety
                        lineBuf.write(b.toInt())
                    }
                    offset++
                }
            }
            if (lineBuf.size() > 0) {
                processLineBuffer(lineBuf, lineStart, charset, hits)
            }
        }
        return hits
    }

    private fun processLineBuffer(
        lineBuf: ByteArrayOutputStream,
        lineStart: Long,
        charset: Charset,
        hits: MutableList<HeadingHit>
    ) {
        if (lineBuf.size() == 0 || lineBuf.size() >= 512) return
        val bytes = lineBuf.toByteArray()
        var start = 0
        if (lineStart == 0L && bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()
        ) {
            start = 3
        }
        val line = String(bytes, start, bytes.size - start, charset).trimEnd('\r').trim()
        if (isChapterHeading(line)) {
            hits.add(HeadingHit(title = line, byteOffset = lineStart))
        }
    }

    private fun scanUtf16Headings(file: File, charset: Charset): List<HeadingHit> {
        val hits = mutableListOf<HeadingHit>()
        val allBytes = file.readBytes()
        val isLe = charset == Charsets.UTF_16LE
        var pos = 0
        if (allBytes.size >= 2 &&
            ((isLe && allBytes[0] == 0xFF.toByte() && allBytes[1] == 0xFE.toByte()) ||
                (!isLe && allBytes[0] == 0xFE.toByte() && allBytes[1] == 0xFF.toByte()))
        ) {
            pos = 2
        }
        var lineStart = pos
        while (pos + 1 < allBytes.size) {
            val ch = if (isLe) {
                ((allBytes[pos + 1].toInt() and 0xFF) shl 8) or (allBytes[pos].toInt() and 0xFF)
            } else {
                ((allBytes[pos].toInt() and 0xFF) shl 8) or (allBytes[pos + 1].toInt() and 0xFF)
            }
            pos += 2
            if (ch == '\n'.code) {
                val len = (pos - 2) - lineStart
                if (len in 2..300) {
                    val line = String(allBytes, lineStart, len, charset).trimEnd('\r').trim()
                    if (isChapterHeading(line)) {
                        hits.add(HeadingHit(title = line, byteOffset = lineStart.toLong()))
                    }
                }
                lineStart = pos
            }
        }
        if (lineStart < allBytes.size) {
            val len = allBytes.size - lineStart
            if (len in 2..300) {
                val line = String(allBytes, lineStart, len, charset).trimEnd('\r').trim()
                if (isChapterHeading(line)) {
                    hits.add(HeadingHit(title = line, byteOffset = lineStart.toLong()))
                }
            }
        }
        return hits
    }

    private fun buildRawChapters(
        headings: List<HeadingHit>,
        fileLength: Long,
        fallbackTitle: String
    ): List<ChapterMeta> {
        if (headings.isEmpty()) {
            return listOf(
                ChapterMeta(
                    index = 0,
                    title = fallbackTitle.ifBlank { "正文" },
                    sourceRef = "0",
                    startByteOffset = 0L,
                    endByteOffset = fileLength,
                    estimatedCharCount = estimateChars(fileLength)
                )
            )
        }

        val chapters = mutableListOf<ChapterMeta>()
        // Include leading preface text before the first chapter if meaningful
        if (headings.first().byteOffset > 64L) {
            val end = headings.first().byteOffset
            chapters.add(
                ChapterMeta(
                    index = 0,
                    title = "前言",
                    sourceRef = "0",
                    startByteOffset = 0L,
                    endByteOffset = end,
                    estimatedCharCount = estimateChars(end)
                )
            )
        }

        for (i in headings.indices) {
            val start = headings[i].byteOffset
            val end = if (i + 1 < headings.size) headings[i + 1].byteOffset else fileLength
            if (end > start) {
                chapters.add(
                    ChapterMeta(
                        index = chapters.size,
                        title = headings[i].title,
                        sourceRef = start.toString(),
                        startByteOffset = start,
                        endByteOffset = end,
                        estimatedCharCount = estimateChars(end - start)
                    )
                )
            }
        }
        return chapters
    }

    private fun splitOversizedChapters(
        file: File,
        charset: Charset,
        isUtf16: Boolean,
        chapters: List<ChapterMeta>
    ): List<ChapterMeta> {
        val result = mutableListOf<ChapterMeta>()
        for (chapter in chapters) {
            val size = chapter.endByteOffset - chapter.startByteOffset
            if (size <= MAX_SINGLE_CHAPTER_BEFORE_SPLIT || isUtf16) {
                result.add(chapter)
            } else {
                // Split along newline boundaries into manageable virtual parts
                val parts = splitByteRangeAtNewlines(file, chapter.startByteOffset, chapter.endByteOffset)
                parts.forEachIndexed { partIdx, (start, end) ->
                    val partTitle = if (chapters.size == 1) {
                        "第 ${partIdx + 1} 节"
                    } else if (partIdx == 0) {
                        chapter.title
                    } else {
                        "${chapter.title} (${partIdx + 1})"
                    }
                    result.add(
                        ChapterMeta(
                            index = result.size,
                            title = partTitle,
                            sourceRef = start.toString(),
                            startByteOffset = start,
                            endByteOffset = end,
                            estimatedCharCount = estimateChars(end - start)
                        )
                    )
                }
            }
        }
        return result
    }

    private fun splitByteRangeAtNewlines(
        file: File,
        rangeStart: Long,
        rangeEnd: Long
    ): List<Pair<Long, Long>> {
        val parts = mutableListOf<Pair<Long, Long>>()
        file.inputStream().use { raw ->
            var skipped = 0L
            while (skipped < rangeStart) {
                val n = raw.skip(rangeStart - skipped)
                if (n <= 0) break
                skipped += n
            }
            val input = BufferedInputStream(raw, 32 * 1024)
            var currentStart = rangeStart
            var cursor = rangeStart
            val buf = ByteArray(8192)
            while (cursor < rangeEnd) {
                val toRead = minOf(buf.size.toLong(), rangeEnd - cursor).toInt()
                val read = input.read(buf, 0, toRead)
                if (read <= 0) break
                for (i in 0 until read) {
                    cursor++
                    if (cursor - currentStart >= VIRTUAL_SECTION_BYTES && buf[i] == '\n'.code.toByte()) {
                        parts.add(currentStart to cursor)
                        currentStart = cursor
                    }
                }
            }
            if (currentStart < rangeEnd) {
                parts.add(currentStart to rangeEnd)
            }
        }
        return parts
    }

    private fun estimateChars(byteCount: Long): Int = (byteCount / 2L).coerceAtLeast(1L).toInt()
}
