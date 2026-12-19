package com.sudu.reader.core.engine.txt

import com.sudu.reader.pluginapi.ContentBlock
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.charset.Charset

class TxtChapterParserTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun splitsChineseChaptersAndPreservesPreface() = runTest {
        val file = tempFolder.newFile("novel_gbk.txt")
        val text = buildString {
            appendLine("这是一段较长的书籍简介与作者自序，用来测试正文第一章之前的前言是否会被自动保留下来。")
            appendLine("本书讲述了一段关于阅读与时光的安静故事。")
            appendLine()
            appendLine("第一章 初遇书页")
            appendLine("    清晨的阳光透过窗棂洒在桌面上。")
            appendLine("    翻开第一页，墨香扑面而来。")
            appendLine()
            appendLine("第二章 午后静读")
            appendLine("    午后的雨声淅淅沥沥，最适合静心读书。")
        }
        val gbk = Charset.forName("GB18030")
        file.writeBytes(text.toByteArray(gbk))

        val source = TxtBookSource.open(file)
        source.use {
            assertEquals(3, it.chapters.size)
            assertEquals("前言", it.chapters[0].title)
            assertEquals("第一章 初遇书页", it.chapters[1].title)
            assertEquals("第二章 午后静读", it.chapters[2].title)

            val ch1Blocks = it.loadChapterBlocks(1)
            assertTrue(ch1Blocks.first() is ContentBlock.Heading)
            assertEquals("第一章 初遇书页", (ch1Blocks.first() as ContentBlock.Heading).text)
            assertEquals(3, ch1Blocks.size)
            assertEquals(
                "清晨的阳光透过窗棂洒在桌面上。",
                (ch1Blocks[1] as ContentBlock.Paragraph).text
            )
        }
    }

    @Test
    fun splitsOversizedUnchapteredTxtIntoVirtualSections() {
        val file = tempFolder.newFile("huge_flat.txt")
        val paragraph = "这是一段没有标准章节标题的长文测试段落，用来验证超长文本会被自动拆分成轻量的虚拟章节。\n"
        val sb = StringBuilder()
        repeat(1500) { sb.append(paragraph) }
        file.writeText(sb.toString(), Charsets.UTF_8)

        val chapters = TxtChapterParser.parseChapters(file, Charsets.UTF_8)
        assertTrue("Expected multiple virtual sections, got ${chapters.size}", chapters.size >= 4)
        assertEquals(0L, chapters.first().startByteOffset)
        assertEquals(file.length(), chapters.last().endByteOffset)
    }

    @Test
    fun attachesVolumeHeadersToFollowingChaptersWithoutEmptyRows() {
        val file = tempFolder.newFile("volumes.txt")
        val text = buildString {
            appendLine("卷一 缘起")
            appendLine("第一章 冥冥之契")
            appendLine("那艘死里逃生的水手们仍有余悸。")
            appendLine("第二章 与月同舟")
            appendLine("海风拂过甲板。")
            appendLine("卷二 天府纵横")
            appendLine("第三章 魔道")
            appendLine("风起云涌。")
        }
        file.writeText(text, Charsets.UTF_8)

        val chapters = TxtChapterParser.parseChapters(file, Charsets.UTF_8)
        assertEquals(3, chapters.size)
        assertEquals("第一章 冥冥之契", chapters[0].title)
        assertEquals("卷一 缘起", chapters[0].volumeTitle)
        assertEquals("第二章 与月同舟", chapters[1].title)
        assertEquals("卷一 缘起", chapters[1].volumeTitle)
        assertEquals("第三章 魔道", chapters[2].title)
        assertEquals("卷二 天府纵横", chapters[2].volumeTitle)
    }
}
