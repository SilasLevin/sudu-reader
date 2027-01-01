package com.sudu.reader.core.engine.epub

import com.sudu.reader.pluginapi.ContentBlock
import com.sudu.reader.pluginapi.InlineSpanStyle
import com.sudu.reader.pluginapi.StyledSpan

/**
 * Tolerant pure-Kotlin XHTML/HTML parser designed for reflowable & comic EPUBs.
 * Zero external dependencies and zero network/DTD resolution.
 */
object EpubXhtmlParser {

    private val SKIP_CONTENT_TAGS = setOf("head", "style", "script", "title", "noscript", "rp")

    private val BLOCK_TAGS = setOf(
        "p", "div", "section", "article", "header", "footer", "main", "aside",
        "li", "dt", "dd", "tr", "td", "th", "figcaption", "pre",
        "h1", "h2", "h3", "h4", "h5", "h6", "blockquote"
    )

    fun extractTitle(xhtml: String): String? {
        val titleMatch = Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(xhtml)
        val raw = titleMatch?.groupValues?.getOrNull(1)?.let { decodeEntities(it).trim() }
        if (!raw.isNullOrBlank()) return raw

        val hMatch = Regex("""<h[1-3][^>]*>(.*?)</h[1-3]>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(xhtml)
        return hMatch?.groupValues?.getOrNull(1)
            ?.replace(Regex("<[^>]+>"), "")
            ?.let { decodeEntities(it).trim() }
            ?.takeIf { it.isNotBlank() }
    }

    fun parse(xhtml: String, baseEntryDir: String): List<ContentBlock> {
        val blocks = mutableListOf<ContentBlock>()

        val bodyStartMatch = Regex("""<body\b[^>]*>""", RegexOption.IGNORE_CASE).find(xhtml)
        val bodyEndIdx = xhtml.lastIndexOf("</body>", ignoreCase = true)
        val content = if (bodyStartMatch != null) {
            val start = bodyStartMatch.range.last + 1
            if (bodyEndIdx > start) xhtml.substring(start, bodyEndIdx) else xhtml.substring(start)
        } else {
            xhtml
        }

        val currentText = StringBuilder()
        val currentSpans = mutableListOf<StyledSpan>()
        val openStyleStarts = ArrayDeque<Pair<InlineSpanStyle, Int>>()

        var currentHeadingLevel = 0
        var quoteDepth = 0
        var preDepth = 0
        var rtStartPos = -1
        var skipDepth = 0
        var skipTagName: String? = null

        fun flushCurrentBlock() {
            val raw = currentText.toString()
            currentText.clear()
            rtStartPos = -1

            val normalized = if (preDepth > 0) {
                normalizePreformattedText(raw, currentSpans)
            } else {
                normalizeParagraphText(raw, currentSpans)
            }
            currentSpans.clear()

            if (openStyleStarts.isNotEmpty()) {
                val styles = openStyleStarts.map { it.first }
                openStyleStarts.clear()
                styles.forEach { openStyleStarts.addLast(it to 0) }
            }

            if (normalized.first.isEmpty()) return

            when {
                currentHeadingLevel > 0 -> blocks.add(ContentBlock.Heading(currentHeadingLevel, normalized.first))
                quoteDepth > 0 -> blocks.add(ContentBlock.Quote(normalized.first, normalized.second))
                else -> blocks.add(ContentBlock.Paragraph(normalized.first, normalized.second))
            }
        }

        fun closeInlineStyle(style: InlineSpanStyle) {
            val endPos = currentText.length
            val idx = openStyleStarts.indexOfLast { it.first == style }
            if (idx >= 0) {
                val (_, startPos) = openStyleStarts.removeAt(idx)
                if (endPos > startPos) {
                    currentSpans.add(StyledSpan(startPos, endPos, style))
                }
            }
        }

        var i = 0
        val len = content.length
        while (i < len) {
            val ch = content[i]
            if (ch == '<') {
                if (content.startsWith("<!--", i)) {
                    val end = content.indexOf("-->", i + 4)
                    i = if (end >= 0) end + 3 else len
                    continue
                }
                if (content.startsWith("<![CDATA[", i)) {
                    val end = content.indexOf("]]>", i + 9)
                    if (end >= 0) {
                        if (skipDepth == 0) currentText.append(content.substring(i + 9, end))
                        i = end + 3
                    } else {
                        i = len
                    }
                    continue
                }
                if (i + 1 < len && (content[i + 1] == '?' || content[i + 1] == '!')) {
                    val end = content.indexOf('>', i + 2)
                    i = if (end >= 0) end + 1 else len
                    continue
                }

                val tagEnd = findTagEnd(content, i + 1)
                if (tagEnd < 0) {
                    if (skipDepth == 0) currentText.append(ch)
                    i++
                    continue
                }

                val rawTag = content.substring(i + 1, tagEnd).trim()
                i = tagEnd + 1
                if (rawTag.isEmpty()) continue

                val isClosing = rawTag.startsWith("/")
                val isSelfClosing = !isClosing && rawTag.endsWith("/")
                val tagBody = rawTag.removePrefix("/").removeSuffix("/").trim()
                val nameEnd = tagBody.indexOfFirst { it.isWhitespace() }.let { if (it < 0) tagBody.length else it }
                val rawName = tagBody.substring(0, nameEnd).lowercase()
                val tagName = rawName.substringAfter(':')
                val attrText = if (nameEnd < tagBody.length) tagBody.substring(nameEnd) else ""

                if (skipDepth > 0) {
                    if (isClosing && tagName == skipTagName) {
                        skipDepth--
                        if (skipDepth == 0) skipTagName = null
                    } else if (!isClosing && !isSelfClosing && tagName == skipTagName) {
                        skipDepth++
                    }
                    continue
                }

                if (!isClosing && !isSelfClosing && tagName in SKIP_CONTENT_TAGS) {
                    skipDepth = 1
                    skipTagName = tagName
                    continue
                }

                if (isClosing) {
                    when (tagName) {
                        "h1", "h2", "h3", "h4", "h5", "h6" -> {
                            flushCurrentBlock()
                            currentHeadingLevel = 0
                        }
                        "blockquote" -> {
                            flushCurrentBlock()
                            quoteDepth = (quoteDepth - 1).coerceAtLeast(0)
                        }
                        "pre" -> {
                            flushCurrentBlock()
                            preDepth = (preDepth - 1).coerceAtLeast(0)
                        }
                        "rt" -> {
                            if (rtStartPos >= 0) {
                                val hasRtText = currentText.substring(rtStartPos).any { !it.isWhitespace() }
                                if (hasRtText) {
                                    currentText.append(')')
                                } else if (rtStartPos > 0 && currentText[rtStartPos - 1] == '(') {
                                    currentText.setLength(rtStartPos - 1)
                                }
                                rtStartPos = -1
                            }
                        }
                        "b", "strong" -> closeInlineStyle(InlineSpanStyle.BOLD)
                        "i", "em", "cite" -> closeInlineStyle(InlineSpanStyle.ITALIC)
                        "u" -> closeInlineStyle(InlineSpanStyle.UNDERLINE)
                        in BLOCK_TAGS -> flushCurrentBlock()
                    }
                } else {
                    when (tagName) {
                        "img", "image" -> {
                            val attrs = parseAttributes(attrText)
                            val src = attrs["src"] ?: attrs["xlink:href"] ?: attrs["href"]
                            if (!src.isNullOrBlank()) {
                                flushCurrentBlock()
                                val resolved = resolveZipPath(baseEntryDir, src)
                                val alt = decodeEntities(attrs["alt"].orEmpty()).trim()
                                blocks.add(ContentBlock.Image(entryPath = resolved, alt = alt))
                            }
                        }
                        "br" -> if (preDepth > 0) currentText.append('\n') else if (currentText.isNotEmpty()) flushCurrentBlock()
                        "hr" -> {
                            flushCurrentBlock()
                            blocks.add(ContentBlock.Divider)
                        }
                        "h1", "h2", "h3", "h4", "h5", "h6" -> {
                            flushCurrentBlock()
                            if (!isSelfClosing) currentHeadingLevel = tagName[1].digitToInt()
                        }
                        "blockquote" -> {
                            flushCurrentBlock()
                            if (!isSelfClosing) quoteDepth++
                        }
                        "pre" -> {
                            flushCurrentBlock()
                            if (!isSelfClosing) preDepth++
                        }
                        "rt" -> {
                            if (!isSelfClosing) {
                                currentText.append('(')
                                rtStartPos = currentText.length
                            }
                        }
                        "b", "strong" -> if (!isSelfClosing) openStyleStarts.addLast(InlineSpanStyle.BOLD to currentText.length)
                        "i", "em", "cite" -> if (!isSelfClosing) openStyleStarts.addLast(InlineSpanStyle.ITALIC to currentText.length)
                        "u" -> if (!isSelfClosing) openStyleStarts.addLast(InlineSpanStyle.UNDERLINE to currentText.length)
                        "li" -> {
                            flushCurrentBlock()
                            if (!isSelfClosing) currentText.append("• ")
                        }
                        in BLOCK_TAGS -> flushCurrentBlock()
                    }
                }
            } else {
                val nextTag = content.indexOf('<', i).let { if (it < 0) len else it }
                if (skipDepth == 0) {
                    currentText.append(decodeEntities(content.substring(i, nextTag)))
                }
                i = nextTag
            }
        }

        flushCurrentBlock()
        return blocks
    }

    private fun findTagEnd(text: String, startIndex: Int): Int {
        var inSingle = false
        var inDouble = false
        for (i in startIndex until text.length) {
            when (text[i]) {
                '\'' -> if (!inDouble) inSingle = !inSingle
                '"' -> if (!inSingle) inDouble = !inDouble
                '>' -> if (!inSingle && !inDouble) return i
            }
        }
        return -1
    }

    private fun parseAttributes(attrText: String): Map<String, String> {
        if (attrText.isBlank()) return emptyMap()
        val result = mutableMapOf<String, String>()
        val regex = Regex("""([\w:-]+)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""")
        for (match in regex.findAll(attrText)) {
            val key = match.groupValues[1].lowercase()
            val value = match.groupValues[2].ifEmpty {
                match.groupValues[3].ifEmpty { match.groupValues[4] }
            }
            result[key] = decodeEntities(value)
        }
        return result
    }

    private fun normalizeParagraphText(
        raw: String,
        rawSpans: List<StyledSpan>
    ): Pair<String, List<StyledSpan>> {
        if (raw.isEmpty()) return "" to emptyList()
        val out = StringBuilder(raw.length)
        val indexMap = IntArray(raw.length + 1) { -1 }

        var lastWasSpace = true
        for (idx in raw.indices) {
            indexMap[idx] = out.length
            val c = raw[idx]
            val isWs = c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == '\u00A0' || c == '\u3000'
            if (isWs) {
                if (!lastWasSpace) {
                    out.append(' ')
                    lastWasSpace = true
                }
            } else {
                out.append(c)
                lastWasSpace = false
            }
        }
        indexMap[raw.length] = out.length

        while (out.isNotEmpty() && out[out.length - 1] == ' ') {
            out.deleteCharAt(out.length - 1)
        }
        val finalText = out.toString()
        if (finalText.isEmpty()) return "" to emptyList()

        val mappedSpans = rawSpans.mapNotNull { span ->
            val s = indexMap[span.start.coerceIn(0, raw.length)].coerceIn(0, finalText.length)
            val e = indexMap[span.end.coerceIn(0, raw.length)].coerceIn(0, finalText.length)
            if (e > s) StyledSpan(s, e, span.style) else null
        }
        return finalText to mappedSpans
    }

    private fun normalizePreformattedText(
        raw: String,
        rawSpans: List<StyledSpan>
    ): Pair<String, List<StyledSpan>> {
        if (raw.isEmpty()) return "" to emptyList()
        val normalized = raw.replace("\r\n", "\n").replace('\r', '\n')
        val lines = normalized.split('\n')
        val firstNonBlank = lines.indexOfFirst { it.isNotBlank() }
        if (firstNonBlank < 0) return "" to emptyList()
        val lastNonBlank = lines.indexOfLast { it.isNotBlank() }
        val trimPrefixLen = lines.take(firstNonBlank).sumOf { it.length + 1 }
        val finalText = lines.subList(firstNonBlank, lastNonBlank + 1)
            .joinToString("\n") { it.trimEnd() }
        if (finalText.isEmpty()) return "" to emptyList()
        val mappedSpans = rawSpans.mapNotNull { span ->
            val s = (span.start - trimPrefixLen).coerceIn(0, finalText.length)
            val e = (span.end - trimPrefixLen).coerceIn(s, finalText.length)
            if (e > s) StyledSpan(s, e, span.style) else null
        }
        return finalText to mappedSpans
    }

    fun resolveZipPath(baseDir: String, relativeHref: String): String {
        val cleanHref = relativeHref.substringBefore('#').substringBefore('?')
        val decodedHref = try {
            java.net.URLDecoder.decode(cleanHref, "UTF-8")
        } catch (_: Exception) {
            cleanHref
        }
        val combined = when {
            decodedHref.startsWith("/") -> decodedHref.removePrefix("/")
            baseDir.isEmpty() -> decodedHref
            else -> "$baseDir/$decodedHref"
        }
        val segments = ArrayDeque<String>()
        for (part in combined.split('/')) {
            when (part) {
                "", "." -> continue
                ".." -> if (segments.isNotEmpty()) segments.removeLast()
                else -> segments.addLast(part)
            }
        }
        return segments.joinToString("/")
    }

    fun decodeEntities(input: String): String {
        if (!input.contains('&')) return input
        val sb = StringBuilder(input.length)
        var i = 0
        while (i < input.length) {
            if (input[i] == '&') {
                val semi = input.indexOf(';', i + 1)
                if (semi in (i + 2)..(i + 12)) {
                    val decoded = decodeSingleEntity(input.substring(i + 1, semi))
                    if (decoded != null) {
                        sb.append(decoded)
                        i = semi + 1
                        continue
                    }
                }
            }
            sb.append(input[i])
            i++
        }
        return sb.toString()
    }

    private fun decodeSingleEntity(entity: String): String? {
        if (entity.startsWith("#x", ignoreCase = true)) {
            val code = entity.substring(2).toIntOrNull(16) ?: return null
            return runCatching { String(Character.toChars(code)) }.getOrNull()
        }
        if (entity.startsWith("#")) {
            val code = entity.substring(1).toIntOrNull(10) ?: return null
            return runCatching { String(Character.toChars(code)) }.getOrNull()
        }
        return when (entity) {
            "amp" -> "&"
            "lt" -> "<"
            "gt" -> ">"
            "quot" -> "\""
            "apos" -> "'"
            "nbsp", "ensp", "emsp" -> " "
            "mdash" -> "—"
            "ndash" -> "–"
            "hellip" -> "…"
            "lsquo" -> "‘"
            "rsquo" -> "’"
            "ldquo" -> "“"
            "rdquo" -> "”"
            "laquo" -> "«"
            "raquo" -> "»"
            "middot" -> "·"
            "bull" -> "•"
            "copy" -> "©"
            "reg" -> "®"
            "trade" -> "™"
            "times" -> "×"
            "divide" -> "÷"
            else -> null
        }
    }
}
