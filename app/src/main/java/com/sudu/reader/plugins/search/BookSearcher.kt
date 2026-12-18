package com.sudu.reader.plugins.search

import com.sudu.reader.pluginapi.BookSource
import com.sudu.reader.pluginapi.ContentBlock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

data class SearchHit(
    val chapterIndex: Int,
    val chapterTitle: String,
    val blockIndex: Int,
    val charOffset: Int,
    val matchLength: Int,
    val snippet: String,
    val highlightStartInSnippet: Int,
    val highlightEndInSnippet: Int
)

object BookSearcher {

    private const val MAX_RESULTS = 300
    private const val CONTEXT_BEFORE = 22
    private const val CONTEXT_AFTER = 38

    suspend fun search(
        source: BookSource,
        query: String,
        maxResults: Int = MAX_RESULTS
    ): List<SearchHit> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()

        val hits = mutableListOf<SearchHit>()
        for (chapter in source.chapters) {
            coroutineContext.ensureActive()
            val blocks = source.loadChapterBlocks(chapter.index)
            for ((blockIdx, block) in blocks.withIndex()) {
                val text = when (block) {
                    is ContentBlock.Heading -> block.text
                    is ContentBlock.Paragraph -> block.text
                    is ContentBlock.Quote -> block.text
                    is ContentBlock.Image, ContentBlock.Divider -> continue
                }
                var searchFrom = 0
                while (searchFrom < text.length) {
                    val found = text.indexOf(trimmed, startIndex = searchFrom, ignoreCase = true)
                    if (found < 0) break

                    val snippetStart = (found - CONTEXT_BEFORE).coerceAtLeast(0)
                    val snippetEnd = (found + trimmed.length + CONTEXT_AFTER).coerceAtMost(text.length)
                    val prefix = if (snippetStart > 0) "…" else ""
                    val suffix = if (snippetEnd < text.length) "…" else ""
                    val snippet = prefix + text.substring(snippetStart, snippetEnd) + suffix
                    val hlStart = prefix.length + (found - snippetStart)
                    val hlEnd = hlStart + trimmed.length

                    hits.add(
                        SearchHit(
                            chapterIndex = chapter.index,
                            chapterTitle = chapter.title,
                            blockIndex = blockIdx,
                            charOffset = found,
                            matchLength = trimmed.length,
                            snippet = snippet,
                            highlightStartInSnippet = hlStart,
                            highlightEndInSnippet = hlEnd
                        )
                    )
                    if (hits.size >= maxResults) return@withContext hits
                    searchFrom = found + trimmed.length.coerceAtLeast(1)
                }
            }
        }
        hits
    }
}
