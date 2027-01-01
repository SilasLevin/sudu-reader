package com.sudu.reader.core.engine.epub

import com.sudu.reader.pluginapi.ContentBlock
import com.sudu.reader.pluginapi.InlineSpanStyle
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
        assertTrue(info.chapters[0].estimatedCharCount > 0)
        assertEquals("漫画插页", info.chapters[1].title)
        assertEquals(0, info.chapters[1].estimatedCharCount)
    }

    @Test
    fun parsesNestedVolumesFromNavAndNcx() {
        val navEpub = createNestedNavEpub(tempFolder.newFile("nested_nav.epub"))
        val navInfo = EpubPackageParser.parse(navEpub)
        assertEquals(3, navInfo.chapters.size)
        assertEquals("第一章 初见", navInfo.chapters[0].title)
        assertEquals("卷一 缘起", navInfo.chapters[0].volumeTitle)
        assertEquals("第二章 启程", navInfo.chapters[1].title)
        assertEquals("卷一 缘起", navInfo.chapters[1].volumeTitle)
        assertEquals("第三章 破晓", navInfo.chapters[2].title)
        assertEquals("卷二 天府纵横", navInfo.chapters[2].volumeTitle)

        val ncxEpub = createNestedNcxEpub(tempFolder.newFile("nested_ncx.epub"))
        val ncxInfo = EpubPackageParser.parse(ncxEpub)
        assertEquals(2, ncxInfo.chapters.size)
        assertEquals("Chapter 1", ncxInfo.chapters[0].title)
        assertEquals("Part I", ncxInfo.chapters[0].volumeTitle)
        assertEquals("Chapter 2", ncxInfo.chapters[1].title)
        assertEquals("Part II", ncxInfo.chapters[1].volumeTitle)
    }

    @Test
    fun parsesRubyAnnotationsAndPreservesPreformattedLines() {
        val html = """
            <html><body>
              <p>学习<ruby>漢字<rp>(</rp><rt>かんじ</rt><rp>)</rp></ruby>与<ruby><rb>素读</rb><rt>sù dú</rt></ruby>及<ruby>空<rt></rt></ruby>。</p>
              <pre>
            fun hello() {
                println("SuDu")
            }
              </pre>
            </body></html>
        """.trimIndent()

        val blocks = EpubXhtmlParser.parse(html, baseEntryDir = "OEBPS")
        assertEquals(2, blocks.size)
        val rubyPara = blocks[0] as ContentBlock.Paragraph
        assertEquals("学习漢字(かんじ)与素读(sù dú)及空。", rubyPara.text)

        val preBlock = blocks[1] as ContentBlock.Paragraph
        val lines = preBlock.text.split('\n')
        assertEquals(3, lines.size)
        assertEquals("fun hello() {", lines[0])
        assertEquals("    println(\"SuDu\")", lines[1])
        assertEquals("}", lines[2])
    }

    @Test
    fun calculateInSampleSizeCapsExtremeAspectRatioImagesAndDecodesGbkXhtml() {
        // Normal portrait page fits comfortably at 1x
        assertEquals(1, EpubBookSource.calculateInSampleSize(1200, 1800, 1800, 2600))
        // Tall webtoon strip (800 x 12000) must be sampled down so decoded height <= 4096
        val tallSample = EpubBookSource.calculateInSampleSize(800, 12000, 1800, 2600)
        assertTrue("Expected tall webtoon inSampleSize >= 4, got $tallSample", tallSample >= 4)
        assertTrue(12000 / tallSample <= 4096)

        // Wide panoramic spread (9000 x 1200) must be sampled down so decoded width <= 4096
        val wideSample = EpubBookSource.calculateInSampleSize(9000, 1200, 1800, 2600)
        assertTrue("Expected wide spread inSampleSize >= 4, got $wideSample", wideSample >= 4)
        assertTrue(9000 / wideSample <= 4096)

        // Non-UTF-8 GBK XHTML chapter with XML encoding declaration
        val gbkXml = """<?xml version="1.0" encoding="gbk"?><html><body><p>山河远阔，人间烟火。</p></body></html>"""
        val gbkBytes = gbkXml.toByteArray(java.nio.charset.Charset.forName("GB18030"))
        val decodedGbk = EpubBookSource.decodeXhtmlBytes(gbkBytes)
        assertTrue(decodedGbk.contains("山河远阔，人间烟火。"))

        // UTF-8 BOM stripped cleanly
        val utf8BomBytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            "<p>素读</p>".toByteArray(Charsets.UTF_8)
        assertEquals("<p>素读</p>", EpubBookSource.decodeXhtmlBytes(utf8BomBytes))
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

    private fun createNestedNavEpub(target: File): File {
        ZipOutputStream(FileOutputStream(target)).use { zos ->
            fun put(path: String, content: String) {
                zos.putNextEntry(ZipEntry(path))
                zos.write(content.toByteArray())
                zos.closeEntry()
            }
            put("mimetype", "application/epub+zip")
            put(
                "META-INF/container.xml",
                """<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                  <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
                </container>""".trimIndent()
            )
            put(
                "OEBPS/content.opf",
                """<package xmlns="http://www.idpf.org/2007/opf" version="3.0">
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>千秋契</dc:title></metadata>
                  <manifest>
                    <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
                    <item id="c1" href="c1.xhtml" media-type="application/xhtml+xml"/>
                    <item id="c2" href="c2.xhtml" media-type="application/xhtml+xml"/>
                    <item id="c3" href="c3.xhtml" media-type="application/xhtml+xml"/>
                  </manifest>
                  <spine><itemref idref="c1"/><itemref idref="c2"/><itemref idref="c3"/></spine>
                </package>""".trimIndent()
            )
            put(
                "OEBPS/nav.xhtml",
                """<html xmlns="http://www.w3.org/1999/xhtml"><body>
                  <nav epub:type="toc"><ol>
                    <li>
                      <a href="c1.xhtml">卷一 缘起</a>
                      <ol>
                        <li><a href="c1.xhtml">第一章 初见</a></li>
                        <li><a href="c2.xhtml">第二章 启程</a></li>
                      </ol>
                    </li>
                    <li>
                      <span>卷二 天府纵横</span>
                      <ol>
                        <li><a href="c3.xhtml">第三章 破晓</a></li>
                      </ol>
                    </li>
                  </ol></nav>
                </body></html>""".trimIndent()
            )
            put("OEBPS/c1.xhtml", "<html><body><p>正文一</p></body></html>")
            put("OEBPS/c2.xhtml", "<html><body><p>正文二</p></body></html>")
            put("OEBPS/c3.xhtml", "<html><body><p>正文三</p></body></html>")
        }
        return target
    }

    private fun createNestedNcxEpub(target: File): File {
        ZipOutputStream(FileOutputStream(target)).use { zos ->
            fun put(path: String, content: String) {
                zos.putNextEntry(ZipEntry(path))
                zos.write(content.toByteArray())
                zos.closeEntry()
            }
            put("mimetype", "application/epub+zip")
            put(
                "META-INF/container.xml",
                """<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                  <rootfiles><rootfile full-path="content.opf" media-type="application/oebps-package+xml"/></rootfiles>
                </container>""".trimIndent()
            )
            put(
                "content.opf",
                """<package xmlns="http://www.idpf.org/2007/opf" version="2.0">
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Book</dc:title></metadata>
                  <manifest>
                    <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
                    <item id="c1" href="c1.xhtml" media-type="application/xhtml+xml"/>
                    <item id="c2" href="c2.xhtml" media-type="application/xhtml+xml"/>
                  </manifest>
                  <spine toc="ncx"><itemref idref="c1"/><itemref idref="c2"/></spine>
                </package>""".trimIndent()
            )
            put(
                "toc.ncx",
                """<ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1">
                  <navMap>
                    <navPoint id="p1">
                      <navLabel><text>Part I</text></navLabel>
                      <content src="c1.xhtml"/>
                      <navPoint id="ch1">
                        <navLabel><text>Chapter 1</text></navLabel>
                        <content src="c1.xhtml"/>
                      </navPoint>
                    </navPoint>
                    <navPoint id="p2">
                      <navLabel><text>Part II</text></navLabel>
                      <content src="c2.xhtml"/>
                      <navPoint id="ch2">
                        <navLabel><text>Chapter 2</text></navLabel>
                        <content src="c2.xhtml"/>
                      </navPoint>
                    </navPoint>
                  </navMap>
                </ncx>""".trimIndent()
            )
            put("c1.xhtml", "<html><body><p>Hello one</p></body></html>")
            put("c2.xhtml", "<html><body><p>Hello two</p></body></html>")
        }
        return target
    }
}
