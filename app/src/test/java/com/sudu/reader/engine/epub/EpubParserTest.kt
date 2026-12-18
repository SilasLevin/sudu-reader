package com.sudu.reader.engine.epub

import com.sudu.reader.engine.model.ContentBlock
import com.sudu.reader.engine.model.InlineSpanStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class EpubParserTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun parsesInlineTextStylesAndInlineImages() {
        val html = """
            <?xml version="1.0" encoding="utf-8"?>
            <html xmlns="http://www.w3.org/1999/xhtml">
              <head><title>Chapter One</title><style>p { color: red; }</style></head>
              <body>
                <h1>第一章&nbsp;风起</h1>
                <p>这是<b>加粗</b>与<em>斜体</em>&mdash;测试文本。</p>
                <blockquote>静水深流&#xFF0C;素心若雪。</blockquote>
                <img src="../images/scene1.jpg" alt="山川插图"/>
                <hr/>
              </body>
            </html>
        """.trimIndent()

        val blocks = EpubXhtmlParser.parse(html, baseEntryDir = "OEBPS/text")
        assertEquals(5, blocks.size)

        val heading = blocks[0] as ContentBlock.Heading
        assertEquals(1, heading.level)
        assertEquals("第一章 风起", heading.text)

        val para = blocks[1] as ContentBlock.Paragraph
        assertEquals("这是加粗与斜体—测试文本。", para.text)
        assertTrue(para.spans.any { it.style == InlineSpanStyle.BOLD && para.text.substring(it.start, it.end) == "加粗" })
        assertTrue(para.spans.any { it.style == InlineSpanStyle.ITALIC && para.text.substring(it.start, it.end) == "斜体" })

        val quote = blocks[2] as ContentBlock.Quote
        assertEquals("静水深流，素心若雪。", quote.text)

        val img = blocks[3] as ContentBlock.Image
        assertEquals("OEBPS/images/scene1.jpg", img.entryPath)
        assertEquals("山川插图", img.alt)

        assertTrue(blocks[4] is ContentBlock.Divider)
    }

    @Test
    fun parsesSvgComicPageIntoSingleImageBlock() {
        val comicXhtml = """
            <html xmlns="http://www.w3.org/1999/xhtml" xmlns:svg="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink">
              <body>
                <svg:svg viewBox="0 0 1200 1800">
                  <svg:image width="1200" height="1800" xlink:href="../images/page_01.png"/>
                </svg:svg>
              </body>
            </html>
        """.trimIndent()

        val blocks = EpubXhtmlParser.parse(comicXhtml, baseEntryDir = "OEBPS/pages")
        assertEquals(1, blocks.size)
        val img = blocks.first() as ContentBlock.Image
        assertEquals("OEBPS/images/page_01.png", img.entryPath)
    }

    @Test
    fun parsesMinimalValidEpubArchive() {
        val epubFile = createSyntheticEpub(tempFolder.newFile("sample.epub"))
        val info = EpubPackageParser.parse(epubFile)

        assertEquals("山居笔记", info.title)
        assertEquals("林清", info.author)
        assertEquals("OEBPS/images/cover.jpg", info.coverEntryPath)
        assertEquals(2, info.chapters.size)
        assertEquals("序曲：清晨", info.chapters[0].title)
        assertEquals("漫画插页", info.chapters[1].title)
    }

    private fun createSyntheticEpub(target: File): File {
        ZipOutputStream(FileOutputStream(target)).use { zos ->
            fun put(path: String, content: ByteArray) {
                zos.putNextEntry(ZipEntry(path))
                zos.write(content)
                zos.closeEntry()
            }
            put("mimetype", "application/epub+zip".toByteArray())
            put(
                "META-INF/container.xml",
                """
                <?xml version="1.0"?>
                <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                  <rootfiles>
                    <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
                  </rootfiles>
                </container>
                """.trimIndent().toByteArray()
            )
            put(
                "OEBPS/content.opf",
                """
                <?xml version="1.0" encoding="utf-8"?>
                <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:title>山居笔记</dc:title>
                    <dc:creator>林清</dc:creator>
                  </metadata>
                  <manifest>
                    <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
                    <item id="cover-img" href="images/cover.jpg" media-type="image/jpeg" properties="cover-image"/>
                    <item id="ch1" href="text/ch1.xhtml" media-type="application/xhtml+xml"/>
                    <item id="ch2" href="text/comic.xhtml" media-type="application/xhtml+xml"/>
                  </manifest>
                  <spine>
                    <itemref idref="ch1"/>
                    <itemref idref="ch2"/>
                  </spine>
                </package>
                """.trimIndent().toByteArray()
            )
            put(
                "OEBPS/nav.xhtml",
                """
                <html xmlns="http://www.w3.org/1999/xhtml"><body>
                  <nav epub:type="toc"><ol>
                    <li><a href="text/ch1.xhtml">序曲：清晨</a></li>
                    <li><a href="text/comic.xhtml">漫画插页</a></li>
                  </ol></nav>
                </body></html>
                """.trimIndent().toByteArray()
            )
            put("OEBPS/images/cover.jpg", byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()))
            put("OEBPS/text/ch1.xhtml", "<html><body><h1>序曲</h1><p>山中无甲子。</p></body></html>".toByteArray())
            put(
                "OEBPS/text/comic.xhtml",
                "<html><body><svg><image xlink:href=\"../images/cover.jpg\"/></svg></body></html>".toByteArray()
            )
        }
        return target
    }
}
