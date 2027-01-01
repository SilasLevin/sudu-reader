package com.sudu.reader.core.engine.txt

import com.sudu.reader.pluginapi.ChapterMeta
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset

object TxtChapterParser {

    private const val VIRTUAL_SECTION_BYTES = 24 * 1024L
    private const val MAX_SINGLE_CHAPTER_BEFORE_SPLIT = 120 * 1024L
    private const val VOLUME_HEADER_ONLY_GAP_BYTES = 140L

    private val VOLUME_PATTERNS = listOf(
        Regex("""^\s*第[零〇一二两三四五六七八九十百千万亿\d０-９]+[卷部集](?:[\s　:：、.\-—].*)?$"""),
        Regex("""^\s*卷[零〇一二两三四五六七八九十百千万亿\d０-９]+(?:[\s　:：、.\-—].*)?$"""),
        Regex("""^\s*(?:Volume|VOLUME|Vol\.?|Book|BOOK|Part|PART)\s*[\dIVXLCDM]+(?:[\s:.\-—].*)?$""")
    )

    private val CHAPTER_PATTERNS = listOf(
        Regex("""^\s*(?:正文[\s　]+)?第[零〇一二两三四五六七八九十百千万亿\d０-９]+[章节回篇话幕折](?:[\s　:：、.\-—].*)?$"""),
        Regex("""^\s*(?:序章|序言|楔子|引子|前言|序幕|尾声|后记|终章|番外|外传|后传|正文)(?:[\s　:：、.\-—\d一二三四五六七八九十].*)?$"""),
        Regex("""^\s*(?:Chapter|CHAPTER|Prologue|Epilogue|Section)\s*[\dIVXLCDM]*(?:[\s:.\-—].*)?$"""),
        Regex("""^\s*[【\[（(][零一二三四五六七八九十百千万\d０-９]+[】\]）)][\s　]+.{1,36}$""")
    )

    fun isVolumeHeading(line: String): Boolean {
        val trimmed = line.trim()
        if (trimmed.isEmpty() || trimmed.length > 64) return false
        return VOLUME_PATTERNS.any { it.matches(trimmed) }
    }

    fun isChapterHeading(line: String): Boolean {
        val trimmed = line.trim()
        if (trimmed.isEmpty() || trimmed.length > 64) return false
        return CHAPTER_PATTERNS.any { it.matches(trimmed) } || VOLUME_PATTERNS.any { it.matches(trimmed) }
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

        val rawChapters = buildRawChapters(headings, fileLength, file.nameWithoutExtension, charset)
        val balanced = splitOversizedChapters(file, isUtf16, rawChapters, charset)

        return balanced.mapIndexed { idx, item ->
            item.copy(index = idx, sourceRef = item.startByteOffset.toString())
        }
    }

    private data class HeadingHit(
        val title: String,
        val byteOffset: Long,
        val lineEndByteOffset: Long,
        val isVolume: Boolean
    )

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
                        processLineBuffer(lineBuf, lineStart, offset + 1, charset, hits)
                        lineBuf.reset()
                        lineStart = offset + 1
                    } else if (lineBuf.size() < 512) {
                        lineBuf.write(b.toInt())
                    }
                    offset++
                }
            }
            if (lineBuf.size() > 0) {
                processLineBuffer(lineBuf, lineStart, offset, charset, hits)
            }
        }
        return hits
    }

    private fun processLineBuffer(
        lineBuf: ByteArrayOutputStream,
        lineStart: Long,
        lineEnd: Long,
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
        val isVolume = isVolumeHeading(line)
        if (isVolume || isChapterHeading(line)) {
            hits.add(HeadingHit(title = line, byteOffset = lineStart, lineEndByteOffset = lineEnd, isVolume = isVolume))
        }
    }

    private fun scanUtf16Headings(file: File, charset: Charset): List<HeadingHit> {
        val hits = mutableListOf<HeadingHit>()
        val isLe = charset == Charsets.UTF_16LE
        val lineBuf = ByteArrayOutputStream(320)
        BufferedInputStream(file.inputStream(), 64 * 1024).use { input ->
            var offset = 0L
            var lineStart = 0L
            var skippedBom = false
            val pair = ByteArray(2)
            while (true) {
                val b0 = input.read()
                if (b0 < 0) break
                val b1 = input.read()
                if (b1 < 0) break
                pair[0] = b0.toByte()
                pair[1] = b1.toByte()

                if (!skippedBom && offset == 0L) {
                    skippedBom = true
                    if ((isLe && pair[0] == 0xFF.toByte() && pair[1] == 0xFE.toByte()) ||
                        (!isLe && pair[0] == 0xFE.toByte() && pair[1] == 0xFF.toByte())
                    ) {
                        offset = 2L
                        lineStart = 2L
                        continue
                    }
                }

                val ch = if (isLe) {
                    ((b1 and 0xFF) shl 8) or (b0 and 0xFF)
                } else {
                    ((b0 and 0xFF) shl 8) or (b1 and 0xFF)
                }
                offset += 2L

                if (ch == '\n'.code) {
                    val len = lineBuf.size()
                    if (len in 2..300) {
                        val line = String(lineBuf.toByteArray(), charset).trimEnd('\r').trim()
                        val isVolume = isVolumeHeading(line)
                        if (isVolume || isChapterHeading(line)) {
                            hits.add(
                                HeadingHit(
                                    title = line,
                                    byteOffset = lineStart,
                                    lineEndByteOffset = offset,
                                    isVolume = isVolume
                                )
                            )
                        }
                    }
                    lineBuf.reset()
                    lineStart = offset
                } else if (lineBuf.size() < 304) {
                    lineBuf.write(b0)
                    lineBuf.write(b1)
                }
            }
            val tailLen = lineBuf.size()
            if (tailLen in 2..300) {
                val line = String(lineBuf.toByteArray(), charset).trimEnd('\r').trim()
                val isVolume = isVolumeHeading(line)
                if (isVolume || isChapterHeading(line)) {
                    hits.add(
                        HeadingHit(
                            title = line,
                            byteOffset = lineStart,
                            lineEndByteOffset = offset,
                            isVolume = isVolume
                        )
                    )
                }
            }
        }
        return hits
    }

    private fun buildRawChapters(
        headings: List<HeadingHit>,
        fileLength: Long,
        fallbackTitle: String,
        charset: Charset
    ): List<ChapterMeta> {
        if (headings.isEmpty()) {
            return listOf(
                ChapterMeta(
                    index = 0,
                    title = fallbackTitle.ifBlank { "正文" },
                    sourceRef = "0",
                    startByteOffset = 0L,
                    endByteOffset = fileLength,
                    estimatedCharCount = estimateChars(fileLength, charset)
                )
            )
        }

        val hasNonVolumeChapters = headings.any { !it.isVolume }
        val chapters = mutableListOf<ChapterMeta>()
        if (headings.first().byteOffset > 64L) {
            val end = headings.first().byteOffset
            chapters.add(
                ChapterMeta(
                    index = 0,
                    title = "前言",
                    sourceRef = "0",
                    startByteOffset = 0L,
                    endByteOffset = end,
                    estimatedCharCount = estimateChars(end, charset)
                )
            )
        }

        var activeVolume: String? = null
        for (i in headings.indices) {
            val hit = headings[i]
            val start = hit.byteOffset
            val end = if (i + 1 < headings.size) headings[i + 1].byteOffset else fileLength
            if (end <= start) continue

            if (hit.isVolume && hasNonVolumeChapters) {
                activeVolume = hit.title
                val nextHit = headings.getOrNull(i + 1)
                val bodyAfterHeading = (end - hit.lineEndByteOffset).coerceAtLeast(0L)
                // Pure volume header line right before a chapter -> attach as sticky volume group
                // instead of polluting the TOC with an empty 1-line chapter.
                if (nextHit != null && !nextHit.isVolume && bodyAfterHeading < VOLUME_HEADER_ONLY_GAP_BYTES) {
                    continue
                }
            }

            chapters.add(
                ChapterMeta(
                    index = chapters.size,
                    title = hit.title,
                    sourceRef = start.toString(),
                    startByteOffset = start,
                    endByteOffset = end,
                    estimatedCharCount = estimateChars(end - start, charset),
                    volumeTitle = if (hasNonVolumeChapters) activeVolume else null
                )
            )
        }
        return chapters
    }

    private fun splitOversizedChapters(
        file: File,
        isUtf16: Boolean,
        chapters: List<ChapterMeta>,
        charset: Charset
    ): List<ChapterMeta> {
        val result = mutableListOf<ChapterMeta>()
        for (chapter in chapters) {
            val size = chapter.endByteOffset - chapter.startByteOffset
            if (size <= MAX_SINGLE_CHAPTER_BEFORE_SPLIT) {
                result.add(chapter)
            } else {
                val parts = if (isUtf16) {
                    splitUtf16ByteRangeAtNewlines(
                        file = file,
                        rangeStart = chapter.startByteOffset,
                        rangeEnd = chapter.endByteOffset,
                        isLe = charset == Charsets.UTF_16LE
                    )
                } else {
                    splitByteRangeAtNewlines(file, chapter.startByteOffset, chapter.endByteOffset)
                }
                parts.forEachIndexed { partIdx, (start, end) ->
                    val partTitle = when {
                        chapters.size == 1 -> "第 ${partIdx + 1} 节"
                        partIdx == 0 -> chapter.title
                        else -> "${chapter.title} (${partIdx + 1})"
                    }
                    result.add(
                        ChapterMeta(
                            index = result.size,
                            title = partTitle,
                            sourceRef = start.toString(),
                            startByteOffset = start,
                            endByteOffset = end,
                            estimatedCharCount = estimateChars(end - start, charset),
                            volumeTitle = chapter.volumeTitle
                        )
                    )
                }
            }
        }
        return result
    }

    private fun splitUtf16ByteRangeAtNewlines(
        file: File,
        rangeStart: Long,
        rangeEnd: Long,
        isLe: Boolean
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
            val sectionBytes = VIRTUAL_SECTION_BYTES * 2L
            while (cursor + 1 < rangeEnd) {
                val b0 = input.read()
                if (b0 < 0) break
                val b1 = input.read()
                if (b1 < 0) break
                cursor += 2L
                val ch = if (isLe) {
                    ((b1 and 0xFF) shl 8) or (b0 and 0xFF)
                } else {
                    ((b0 and 0xFF) shl 8) or (b1 and 0xFF)
                }
                if (cursor - currentStart >= sectionBytes && ch == '\n'.code) {
                    parts.add(currentStart to cursor)
                    currentStart = cursor
                }
            }
            if (currentStart < rangeEnd) {
                parts.add(currentStart to rangeEnd)
            }
        }
        return parts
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

    private fun estimateChars(byteCount: Long, charset: Charset): Int {
        val divisor = if (charset == Charsets.UTF_8) 3L else 2L
        return (byteCount / divisor).coerceAtLeast(1L).toInt()
    }
}
