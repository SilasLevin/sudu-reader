package com.sudu.reader.core.engine.epub

import com.sudu.reader.pluginapi.ChapterMeta
import com.sudu.reader.pluginapi.ContentBlock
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

private data class EpubTocEntry(
    val title: String,
    val volumeTitle: String? = null
)

object EpubPackageParser {

    private const val SMALL_CHAPTER_PEEK_BYTES = 2400L

    private val HTML_NOISE_TAG_REGEX = Regex(
        """<(head|script|style)\b[^>]*>.*?</\1>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val HTML_TAG_REGEX = Regex("""<[^>]+>""")
    private val IMAGE_TAG_REGEX = Regex("""<(?:[a-z0-9_-]+:)?(?:img|image)\b""", RegexOption.IGNORE_CASE)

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

        val title = findFirstTextByLocalName(opfDoc, "title")?.takeIf { it.isNotBlank() }
            ?: fallbackTitle.ifBlank { "Untitled" }
        val author = findFirstTextByLocalName(opfDoc, "creator")?.takeIf { it.isNotBlank() } ?: ""

        var metaCoverId: String? = null
        val allNodes = opfDoc.getElementsByTagName("*")
        for (i in 0 until allNodes.length) {
            val el = allNodes.item(i) as? Element ?: continue
            if (localName(el) == "meta" && el.getAttribute("name").equals("cover", ignoreCase = true)) {
                metaCoverId = el.getAttribute("content").takeIf { it.isNotBlank() }
            }
        }

        val manifestById = linkedMapOf<String, EpubManifestItem>()
        val manifestItems = mutableListOf<EpubManifestItem>()
        for (i in 0 until allNodes.length) {
            val el = allNodes.item(i) as? Element ?: continue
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

        val spineIds = mutableListOf<String>()
        var spineTocId: String? = null
        for (i in 0 until allNodes.length) {
            val el = allNodes.item(i) as? Element ?: continue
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

        val tocEntries = linkedMapOf<String, EpubTocEntry>()
        val navItem = manifestItems.firstOrNull {
            it.properties.split(Regex("\\s+")).any { prop -> prop.equals("nav", ignoreCase = true) }
        }
        if (navItem != null) {
            val navEntry = findZipEntry(zip, entryMap, navItem.fullPath)
            if (navEntry != null) {
                val navHtml = zip.getInputStream(navEntry).bufferedReader().use { it.readText() }
                val navDir = navItem.fullPath.substringBeforeLast('/', missingDelimiterValue = "")
                extractNavEntries(navHtml, navDir, tocEntries)
            }
        }
        val ncxItem = spineTocId?.let { manifestById[it] }
            ?: manifestItems.firstOrNull { it.mediaType.equals("application/x-dtbncx+xml", ignoreCase = true) }
        if (ncxItem != null && tocEntries.isEmpty()) {
            val ncxEntry = findZipEntry(zip, entryMap, ncxItem.fullPath)
            if (ncxEntry != null) {
                val ncxXml = zip.getInputStream(ncxEntry).bufferedReader().use { it.readText() }
                val ncxDir = ncxItem.fullPath.substringBeforeLast('/', missingDelimiterValue = "")
                extractNcxEntries(ncxXml, ncxDir, tocEntries)
            }
        }

        val spineItems = spineIds.mapNotNull { manifestById[it] }
            .ifEmpty {
                manifestItems.filter {
                    it.mediaType.contains("html", ignoreCase = true) ||
                        it.href.endsWith(".xhtml", ignoreCase = true) ||
                        it.href.endsWith(".html", ignoreCase = true)
                }
            }

        var inheritedVolume: String? = null
        val chapters = spineItems.mapIndexed { idx, item ->
            val entry = findZipEntry(zip, entryMap, item.fullPath)
            val entrySize = entry?.size?.takeIf { it > 0 } ?: 1024L
            val tocEntry = tocEntries[item.fullPath.lowercase()]
            if (tocEntry?.volumeTitle != null) {
                inheritedVolume = tocEntry.volumeTitle
            }

            var smallEntryHtml: String? = null
            if (entry != null && entrySize <= SMALL_CHAPTER_PEEK_BYTES) {
                smallEntryHtml = runCatching {
                    zip.getInputStream(entry).bufferedReader().use { it.readText() }
                }.getOrNull()
            }

            val chapterTitle = tocEntry?.title ?: run {
                val snippetTitle = smallEntryHtml?.let { EpubXhtmlParser.extractTitle(it) } ?: entry?.let {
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

            val estimatedChars = if (smallEntryHtml != null) {
                estimateSmallHtmlCharCount(smallEntryHtml)
            } else {
                (entrySize / 4L).coerceAtLeast(100L).toInt()
            }

            ChapterMeta(
                index = idx,
                title = chapterTitle,
                sourceRef = item.fullPath,
                estimatedCharCount = estimatedChars,
                volumeTitle = tocEntry?.volumeTitle ?: inheritedVolume
            )
        }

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

    /**
     * Counts readable characters for small HTML entries and returns 0 for image-only
     * comic/illustration pages so the TOC automatically hides misleading word counts.
     */
    private fun estimateSmallHtmlCharCount(html: String): Int {
        val withoutNoise = HTML_NOISE_TAG_REGEX.replace(html, "")
        val hasImage = IMAGE_TAG_REGEX.containsMatchIn(withoutNoise)
        val plain = EpubXhtmlParser.decodeEntities(HTML_TAG_REGEX.replace(withoutNoise, ""))
            .replace(Regex("\\s+"), "")
        return if (hasImage && plain.length < 40) 0 else plain.length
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
            val firstImage = blocks.firstOrNull { it is ContentBlock.Image } as? ContentBlock.Image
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
        return entryMap.values.firstOrNull { it.name.endsWith(".opf", ignoreCase = true) }?.name
    }

    private fun extractNavEntries(navHtml: String, navDir: String, out: MutableMap<String, EpubTocEntry>) {
        val doc = parseXmlSafe(navHtml)
        if (doc != null) {
            val navElements = mutableListOf<Element>()
            val allNodes = doc.getElementsByTagName("*")
            for (i in 0 until allNodes.length) {
                val el = allNodes.item(i) as? Element ?: continue
                if (localName(el) == "nav") navElements.add(el)
            }
            val tocNav = navElements.firstOrNull { nav ->
                val attrs = nav.attributes
                (0 until attrs.length).any { idx ->
                    val attr = attrs.item(idx)
                    attr.nodeValue.orEmpty().contains("toc", ignoreCase = true)
                }
            } ?: navElements.firstOrNull()

            val rootOl = tocNav?.let { findDirectChildElement(it, "ol") }
            if (rootOl != null) {
                walkNavList(rootOl, navDir, currentVolume = null, out = out)
                if (out.isNotEmpty()) return
            }
        }

        // Fallback regex for non-XML-compliant HTML5 nav files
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
                match.groupValues[2].replace(HTML_TAG_REGEX, "")
            ).replace(Regex("\\s+"), " ").trim()
            if (text.isNotBlank()) {
                val resolved = EpubXhtmlParser.resolveZipPath(navDir, href).lowercase()
                out.putIfAbsent(resolved, EpubTocEntry(title = text))
            }
        }
    }

    private fun walkNavList(
        olElement: Element,
        navDir: String,
        currentVolume: String?,
        out: MutableMap<String, EpubTocEntry>
    ) {
        val children = olElement.childNodes
        for (i in 0 until children.length) {
            val li = children.item(i) as? Element ?: continue
            if (localName(li) != "li") continue

            val linkEl = findDirectChildElement(li, "a")
            val spanEl = findDirectChildElement(li, "span")
            val childOl = findDirectChildElement(li, "ol")

            val label = cleanNavText(linkEl?.textContent ?: spanEl?.textContent)
            val href = linkEl?.getAttribute("href")?.takeIf { it.isNotBlank() }

            if (childOl != null && hasDirectChildElement(childOl, "li")) {
                val nestedVolume = label.takeIf { it.isNotBlank() } ?: currentVolume
                // Populate children first so if a volume header shares the first chapter's href,
                // the child chapter's own title + volumeTitle wins cleanly.
                walkNavList(childOl, navDir, currentVolume = nestedVolume, out = out)
                if (!href.isNullOrBlank() && label.isNotBlank()) {
                    val resolved = EpubXhtmlParser.resolveZipPath(navDir, href).lowercase()
                    out.putIfAbsent(resolved, EpubTocEntry(title = label, volumeTitle = currentVolume))
                }
            } else if (!href.isNullOrBlank() && label.isNotBlank()) {
                val resolved = EpubXhtmlParser.resolveZipPath(navDir, href).lowercase()
                out.putIfAbsent(resolved, EpubTocEntry(title = label, volumeTitle = currentVolume))
            }
        }
    }

    private fun extractNcxEntries(ncxXml: String, ncxDir: String, out: MutableMap<String, EpubTocEntry>) {
        val doc = parseXmlSafe(ncxXml) ?: return
        val allNodes = doc.getElementsByTagName("*")
        var navMap: Element? = null
        for (i in 0 until allNodes.length) {
            val el = allNodes.item(i) as? Element ?: continue
            if (localName(el) == "navmap") {
                navMap = el
                break
            }
        }
        val root = navMap ?: doc.documentElement ?: return
        walkNcxNavPoints(root, ncxDir, currentVolume = null, out = out)
    }

    private fun walkNcxNavPoints(
        parent: Element,
        ncxDir: String,
        currentVolume: String?,
        out: MutableMap<String, EpubTocEntry>
    ) {
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val el = children.item(i) as? Element ?: continue
            if (localName(el) != "navpoint") continue

            var label: String? = null
            var src: String? = null
            val childPoints = mutableListOf<Element>()
            val inner = el.childNodes
            for (j in 0 until inner.length) {
                val child = inner.item(j) as? Element ?: continue
                when (localName(child)) {
                    "navlabel" -> label = cleanNavText(findFirstTextByLocalName(child, "text"))
                    "content" -> src = child.getAttribute("src").takeIf { it.isNotBlank() }
                    "navpoint" -> childPoints.add(child)
                }
            }

            if (childPoints.isNotEmpty()) {
                val nestedVolume = label?.takeIf { it.isNotBlank() } ?: currentVolume
                walkNcxNavPoints(el, ncxDir, currentVolume = nestedVolume, out = out)
                if (!label.isNullOrBlank() && !src.isNullOrBlank()) {
                    val resolved = EpubXhtmlParser.resolveZipPath(ncxDir, src).lowercase()
                    out.putIfAbsent(resolved, EpubTocEntry(title = label, volumeTitle = currentVolume))
                }
            } else if (!label.isNullOrBlank() && !src.isNullOrBlank()) {
                val resolved = EpubXhtmlParser.resolveZipPath(ncxDir, src).lowercase()
                out.putIfAbsent(resolved, EpubTocEntry(title = label, volumeTitle = currentVolume))
            }
        }
    }

    private fun cleanNavText(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return raw.replace(Regex("\\s+"), " ").trim()
    }

    private fun findDirectChildElement(parent: Element, targetLocalName: String): Element? {
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i) as? Element ?: continue
            if (localName(child) == targetLocalName) return child
        }
        return null
    }

    private fun hasDirectChildElement(parent: Element, targetLocalName: String): Boolean =
        findDirectChildElement(parent, targetLocalName) != null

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
