package com.sudu.reader.engine.epub

import com.sudu.reader.engine.model.ChapterMeta
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.File
import java.io.StringReader
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

data class EpubManifestItem(
    val id: String,
    val href: String,
    val fullPath: String,
    val mediaType: String,
    val properties: String
)

data class EpubPackageInfo(
    val title: String,
    val author: String,
    val coverEntryPath: String?,
    val chapters: List<ChapterMeta>
)

object EpubPackageParser {

    fun parse(file: File): EpubPackageInfo {
        ZipFile(file).use { zip ->
            return parse(zip, fallbackTitle = file.nameWithoutExtension)
        }
    }

    fun parse(zip: ZipFile, fallbackTitle: String = "Untitled"): EpubPackageInfo {
        val entryMap = buildEntryLookup(zip)
        val opfPath = findOpfPath(zip, entryMap)
            ?: throw IllegalArgumentException("Invalid EPUB: missing OPF package document")

        val opfDir = opfPath.substringBeforeLast('/', missingDelimiterValue = "")
        val opfEntry = findZipEntry(zip, entryMap, opfPath)
            ?: throw IllegalArgumentException("Invalid EPUB: OPF entry not found ($opfPath)")

        val opfDoc = parseXmlSafe(zip.getInputStream(opfEntry).bufferedReader().use { it.readText() })
            ?: throw IllegalArgumentException("Invalid EPUB: unable to parse OPF XML")

        // 1. Metadata
        val title = findFirstTextByLocalName(opfDoc, "title")?.takeIf { it.isNotBlank() }
            ?: fallbackTitle.ifBlank { "Untitled" }
        val author = findFirstTextByLocalName(opfDoc, "creator")?.takeIf { it.isNotBlank() } ?: ""

        var metaCoverId: String? = null
        val metaNodes = opfDoc.getElementsByTagName("*")
        for (i in 0 until metaNodes.length) {
            val el = metaNodes.item(i) as? Element ?: continue
            if (localName(el) == "meta") {
                val name = el.getAttribute("name")
                if (name.equals("cover", ignoreCase = true)) {
                    metaCoverId = el.getAttribute("content").takeIf { it.isNotBlank() }
                }
            }
        }

        // 2. Manifest
        val manifestById = linkedMapOf<String, EpubManifestItem>()
        val manifestItems = mutableListOf<EpubManifestItem>()
        for (i in 0 until metaNodes.length) {
            val el = metaNodes.item(i) as? Element ?: continue
            if (localName(el) == "item") {
                val id = el.getAttribute("id")
                val href = el.getAttribute("href")
                val mediaType = el.getAttribute("media-type")
                val properties = el.getAttribute("properties")
                if (id.isNotBlank() && href.isNotBlank()) {
                    val fullPath = EpubXhtmlParser.resolveZipPath(opfDir, href)
                    val item = EpubManifestItem(id, href, fullPath, mediaType, properties)
                    manifestById[id] = item
                    manifestItems.add(item)
                }
            }
        }

        // 3. Spine
        val spineIds = mutableListOf<String>()
        var spineTocId: String? = null
        for (i in 0 until metaNodes.length) {
            val el = metaNodes.item(i) as? Element ?: continue
            when (localName(el)) {
                "spine" -> spineTocId = el.getAttribute("toc").takeIf { it.isNotBlank() }
                "itemref" -> {
                    val idref = el.getAttribute("idref")
                    val linear = el.getAttribute("linear")
                    if (idref.isNotBlank() && !linear.equals("no", ignoreCase = true)) {
                        spineIds.add(idref)
                    }
                }
            }
        }

        // 4. TOC titles map (normalized zip path -> title)
        val tocTitles = linkedMapOf<String, String>()
        // 4a. EPUB 3 Nav
        val navItem = manifestItems.firstOrNull {
            it.properties.split(Regex("\\s+")).any { prop -> prop.equals("nav", ignoreCase = true) }
        }
        if (navItem != null) {
            val navEntry = findZipEntry(zip, entryMap, navItem.fullPath)
            if (navEntry != null) {
                val navHtml = zip.getInputStream(navEntry).bufferedReader().use { it.readText() }
                val navDir = navItem.fullPath.substringBeforeLast('/', missingDelimiterValue = "")
                extractNavTitles(navHtml, navDir, tocTitles)
            }
        }
        // 4b. EPUB 2 NCX fallback / supplement
        val ncxItem = spineTocId?.let { manifestById[it] }
            ?: manifestItems.firstOrNull { it.mediaType.equals("application/x-dtbncx+xml", ignoreCase = true) }
        if (ncxItem != null && tocTitles.isEmpty()) {
            val ncxEntry = findZipEntry(zip, entryMap, ncxItem.fullPath)
            if (ncxEntry != null) {
                val ncxXml = zip.getInputStream(ncxEntry).bufferedReader().use { it.readText() }
                val ncxDir = ncxItem.fullPath.substringBeforeLast('/', missingDelimiterValue = "")
                extractNcxTitles(ncxXml, ncxDir, tocTitles)
            }
        }

        // 5. Build ChapterMeta list from Spine
        val spineItems = spineIds.mapNotNull { manifestById[it] }
            .ifEmpty {
                manifestItems.filter {
                    it.mediaType.contains("html", ignoreCase = true) ||
                        it.href.endsWith(".xhtml", ignoreCase = true) ||
                        it.href.endsWith(".html", ignoreCase = true)
                }
            }

        val chapters = spineItems.mapIndexed { idx, item ->
            val entry = findZipEntry(zip, entryMap, item.fullPath)
            val entrySize = entry?.size?.takeIf { it > 0 } ?: 1024L
            val titleFromToc = tocTitles[item.fullPath.lowercase()]
            val chapterTitle = titleFromToc ?: run {
                val snippetTitle = entry?.let {
                    runCatching {
                        zip.getInputStream(it).bufferedReader().use { reader ->
                            val chars = CharArray(4096)
                            val read = reader.read(chars)
                            if (read > 0) EpubXhtmlParser.extractTitle(String(chars, 0, read)) else null
                        }
                    }.getOrNull()
                }
                snippetTitle?.takeIf { it.isNotBlank() && !it.equals("unknown", ignoreCase = true) }
                    ?: "Section ${idx + 1}"
            }
            ChapterMeta(
                index = idx,
                title = chapterTitle,
                sourceRef = item.fullPath,
                estimatedCharCount = (entrySize / 2L).coerceAtLeast(100L).toInt()
            )
        }

        // 6. Cover image resolution (EPUB 3 cover-image -> EPUB 2 meta cover -> heuristic -> first spine image)
        val coverItem = manifestItems.firstOrNull {
            it.properties.split(Regex("\\s+")).any { prop -> prop.equals("cover-image", ignoreCase = true) }
        } ?: metaCoverId?.let { id ->
            manifestById[id]?.takeIf { it.mediaType.startsWith("image/", ignoreCase = true) }
        } ?: manifestItems.firstOrNull {
            it.mediaType.startsWith("image/", ignoreCase = true) &&
                (it.id.contains("cover", ignoreCase = true) || it.href.contains("cover", ignoreCase = true))
        }

        val coverPath = coverItem?.fullPath?.takeIf { findZipEntry(zip, entryMap, it) != null }
            ?: findFirstSpineImage(zip, entryMap, chapters)

        return EpubPackageInfo(
            title = title,
            author = author,
            coverEntryPath = coverPath,
            chapters = chapters
        )
    }

    private fun findFirstSpineImage(
        zip: ZipFile,
        entryMap: Map<String, ZipEntry>,
        chapters: List<ChapterMeta>
    ): String? {
        for (chapter in chapters.take(2)) {
            val entry = findZipEntry(zip, entryMap, chapter.sourceRef) ?: continue
            val html = runCatching { zip.getInputStream(entry).bufferedReader().use { it.readText() } }.getOrNull()
                ?: continue
            val baseDir = chapter.sourceRef.substringBeforeLast('/', missingDelimiterValue = "")
            val blocks = EpubXhtmlParser.parse(html, baseDir)
            val firstImage = blocks.firstOrNull { it is com.sudu.reader.engine.model.ContentBlock.Image }
                as? com.sudu.reader.engine.model.ContentBlock.Image
            if (firstImage != null && findZipEntry(zip, entryMap, firstImage.entryPath) != null) {
                return firstImage.entryPath
            }
        }
        return null
    }

    private fun findOpfPath(zip: ZipFile, entryMap: Map<String, ZipEntry>): String? {
        val containerEntry = findZipEntry(zip, entryMap, "META-INF/container.xml")
        if (containerEntry != null) {
            val xml = zip.getInputStream(containerEntry).bufferedReader().use { it.readText() }
            val doc = parseXmlSafe(xml)
            if (doc != null) {
                val nodes = doc.getElementsByTagName("*")
                for (i in 0 until nodes.length) {
                    val el = nodes.item(i) as? Element ?: continue
                    if (localName(el) == "rootfile") {
                        val fullPath = el.getAttribute("full-path")
                        if (fullPath.isNotBlank()) return fullPath
                    }
                }
            }
        }
        // Fallback: locate first .opf entry directly
        return entryMap.values.firstOrNull { it.name.endsWith(".opf", ignoreCase = true) }?.name
    }

    private fun extractNavTitles(navHtml: String, navDir: String, out: MutableMap<String, String>) {
        // Focus on <nav ... toc ...> if available, else all <a> links
        val tocNavRegex = Regex(
            """<nav\b[^>]*toc[^>]*>(.*?)</nav>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        val scope = tocNavRegex.find(navHtml)?.groupValues?.getOrNull(1) ?: navHtml
        val linkRegex = Regex(
            """<a\b[^>]*href\s*=\s*["']([^"']+)["'][^>]*>(.*?)</a>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        for (match in linkRegex.findAll(scope)) {
            val href = match.groupValues[1]
            val text = EpubXhtmlParser.decodeEntities(
                match.groupValues[2].replace(Regex("<[^>]+>"), "")
            ).replace(Regex("\\s+"), " ").trim()
            if (text.isNotBlank()) {
                val resolved = EpubXhtmlParser.resolveZipPath(navDir, href).lowercase()
                out.putIfAbsent(resolved, text)
            }
        }
    }

    private fun extractNcxTitles(ncxXml: String, ncxDir: String, out: MutableMap<String, String>) {
        val doc = parseXmlSafe(ncxXml) ?: return
        val nodes = doc.getElementsByTagName("*")
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as? Element ?: continue
            if (localName(el) == "navPoint") {
                var label: String? = null
                var src: String? = null
                val children = el.childNodes
                for (j in 0 until children.length) {
                    val child = children.item(j) as? Element ?: continue
                    when (localName(child)) {
                        "navLabel" -> label = findFirstTextByLocalName(child, "text")?.trim()
                        "content" -> src = child.getAttribute("src").takeIf { it.isNotBlank() }
                    }
                }
                if (!label.isNullOrBlank() && !src.isNullOrBlank()) {
                    val resolved = EpubXhtmlParser.resolveZipPath(ncxDir, src).lowercase()
                    out.putIfAbsent(resolved, label)
                }
            }
        }
    }

    fun buildEntryLookup(zip: ZipFile): Map<String, ZipEntry> {
        val map = HashMap<String, ZipEntry>()
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            val entry = entries.nextElement()
            map[entry.name.lowercase()] = entry
        }
        return map
    }

    fun findZipEntry(zip: ZipFile, entryMap: Map<String, ZipEntry>, path: String): ZipEntry? {
        return zip.getEntry(path)
            ?: entryMap[path.lowercase()]
            ?: entryMap[path.removePrefix("/").lowercase()]
    }

    private fun parseXmlSafe(xmlText: String): Document? {
        return runCatching {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = false
                isValidating = false
            }
            val builder = factory.newDocumentBuilder()
            // Never fetch external DTDs over network (strict offline safety)
            builder.setEntityResolver { _, _ -> InputSource(StringReader("")) }
            builder.parse(InputSource(StringReader(xmlText.removePrefix("\uFEFF"))))
        }.getOrNull()
    }

    private fun findFirstTextByLocalName(doc: Document, name: String): String? {
        val nodes = doc.getElementsByTagName("*")
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as? Element ?: continue
            if (localName(el) == name) {
                val text = el.textContent?.trim()
                if (!text.isNullOrBlank()) return text
            }
        }
        return null
    }

    private fun findFirstTextByLocalName(root: Element, name: String): String? {
        val nodes = root.getElementsByTagName("*")
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as? Element ?: continue
            if (localName(el) == name) {
                val text = el.textContent?.trim()
                if (!text.isNullOrBlank()) return text
            }
        }
        return null
    }

    private fun localName(el: Element): String {
        val name = el.tagName ?: el.nodeName ?: ""
        return name.substringAfter(':').lowercase()
    }
}
