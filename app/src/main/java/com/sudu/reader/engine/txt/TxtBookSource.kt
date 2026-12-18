package com.sudu.reader.engine.txt

import com.sudu.reader.engine.BookSource
import com.sudu.reader.engine.model.BookFormat
import com.sudu.reader.engine.model.ChapterMeta
import com.sudu.reader.engine.model.ContentBlock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.Charset

class TxtBookSource(
    private val file: File,
    private val charset: Charset,
    override val chapters: List<ChapterMeta>
) : BookSource {

    override val format: BookFormat = BookFormat.TXT

    private val lock = Any()
    private var raf: RandomAccessFile? = null

    private fun ensureRaf(): RandomAccessFile {
        return raf ?: RandomAccessFile(file, "r").also { raf = it }
    }

    override suspend fun loadChapterBlocks(chapterIndex: Int): List<ContentBlock> =
        withContext(Dispatchers.IO) {
            val chapter = chapters.getOrNull(chapterIndex) ?: return@withContext emptyList()
            val length = (chapter.endByteOffset - chapter.startByteOffset).coerceAtLeast(0L)
            if (length == 0L) return@withContext emptyList()

            val bytes = ByteArray(length.toInt())
            synchronized(lock) {
                val r = ensureRaf()
                r.seek(chapter.startByteOffset)
                r.readFully(bytes)
            }

            var start = 0
            if (chapter.startByteOffset == 0L) {
                if (bytes.size >= 3 &&
                    bytes[0] == 0xEF.toByte() &&
                    bytes[1] == 0xBB.toByte() &&
                    bytes[2] == 0xBF.toByte()
                ) {
                    start = 3
                } else if (bytes.size >= 2 &&
                    ((bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) ||
                        (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()))
                ) {
                    start = 2
                }
            }

            val rawText = String(bytes, start, bytes.size - start, charset)
            parseChapterTextToBlocks(rawText, chapter.title)
        }

    override fun close() {
        synchronized(lock) {
            runCatching { raf?.close() }
            raf = null
        }
    }

    companion object {
        fun open(file: File, encodingName: String? = null): TxtBookSource {
            val charset = encodingName?.let { runCatching { Charset.forName(it) }.getOrNull() }
                ?: EncodingDetector.detect(file)
            val chapters = TxtChapterParser.parseChapters(file, charset)
            return TxtBookSource(file, charset, chapters)
        }

        fun parseChapterTextToBlocks(rawText: String, chapterTitle: String): List<ContentBlock> {
            val lines = rawText.replace("\r\n", "\n").replace('\r', '\n').split('\n')
            val blocks = mutableListOf<ContentBlock>()
            var firstNonEmptyHandled = false

            for (rawLine in lines) {
                val trimmed = rawLine.trim { it.isWhitespace() || it == '\u3000' || it == '\u00A0' }
                if (trimmed.isEmpty()) continue

                if (!firstNonEmptyHandled) {
                    firstNonEmptyHandled = true
                    if (trimmed == chapterTitle || TxtChapterParser.isChapterHeading(trimmed)) {
                        blocks.add(ContentBlock.Heading(level = 1, text = trimmed))
                        continue
                    } else if (chapterTitle.isNotBlank()) {
                        blocks.add(ContentBlock.Heading(level = 1, text = chapterTitle))
                    }
                }
                blocks.add(ContentBlock.Paragraph(text = trimmed))
            }

            if (blocks.isEmpty() && chapterTitle.isNotBlank()) {
                blocks.add(ContentBlock.Heading(level = 1, text = chapterTitle))
            }
            return blocks
        }
    }
}
