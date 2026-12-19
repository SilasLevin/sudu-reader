package com.sudu.reader.plugins.bookmarks

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sudu.reader.R
import com.sudu.reader.pluginapi.ContentBlock
import com.sudu.reader.pluginapi.CoreReadingModes
import com.sudu.reader.pluginapi.PageElement
import com.sudu.reader.pluginapi.PluginCategory
import com.sudu.reader.pluginapi.PluginContext
import com.sudu.reader.pluginapi.PluginMetadata
import com.sudu.reader.pluginapi.PluginStorage
import com.sudu.reader.pluginapi.ReaderActionContribution
import com.sudu.reader.pluginapi.ReaderActionLocation
import com.sudu.reader.pluginapi.ReaderController
import com.sudu.reader.pluginapi.ReaderPanelContribution
import com.sudu.reader.pluginapi.ReaderSessionState
import com.sudu.reader.pluginapi.ReaderThemePalette
import com.sudu.reader.pluginapi.ReadingPosition
import com.sudu.reader.pluginapi.SimpleRecordCodec
import com.sudu.reader.pluginapi.SuDuPlugin
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class BookmarkRecord(
    val key: String,
    val chapterIndex: Int,
    val chapterTitle: String,
    val blockIndex: Int,
    val charOffset: Int,
    val snippet: String,
    val progress: Float,
    val createdAt: Long
) {
    fun encode(): String = SimpleRecordCodec.encode(
        mapOf(
            "chapterIndex" to chapterIndex.toString(),
            "chapterTitle" to chapterTitle,
            "blockIndex" to blockIndex.toString(),
            "charOffset" to charOffset.toString(),
            "snippet" to snippet,
            "progress" to progress.toString(),
            "createdAt" to createdAt.toString()
        )
    )

    companion object {
        fun decode(key: String, raw: String): BookmarkRecord? {
            val map = SimpleRecordCodec.decode(raw)
            val chapterIndex = map["chapterIndex"]?.toIntOrNull() ?: return null
            val blockIndex = map["blockIndex"]?.toIntOrNull() ?: return null
            val charOffset = map["charOffset"]?.toIntOrNull() ?: 0
            val progress = map["progress"]?.toFloatOrNull() ?: 0f
            val createdAt = map["createdAt"]?.toLongOrNull() ?: 0L
            return BookmarkRecord(
                key = key,
                chapterIndex = chapterIndex,
                chapterTitle = map["chapterTitle"].orEmpty(),
                blockIndex = blockIndex,
                charOffset = charOffset,
                snippet = map["snippet"].orEmpty(),
                progress = progress,
                createdAt = createdAt
            )
        }
    }
}

/**
 * Built-in reference plugin: Bookmarks.
 *
 * Demonstrates:
 * - Scoped per-book persistence via [PluginStorage] (zero Room migrations needed)
 * - Stateful TOP_BAR toggle action + BOTTOM_BAR quick-panel action
 * - Custom [ReaderPanelContribution] bottom sheet with jump & delete
 */
class BookmarksPlugin : SuDuPlugin {

    override val metadata = PluginMetadata(
        id = "bookmarks",
        name = "Bookmarks",
        summary = "Save and manage reading spots with one tap, and jump back anytime.",
        version = "1.0.0",
        author = "SuDu",
        category = PluginCategory.READING_TOOL,
        enabledByDefault = true,
        capabilities = listOf("Top Bar Toggle", "Bottom Bar Entry", "Scoped Storage"),
        nameRes = R.string.plugin_bookmarks_name,
        summaryRes = R.string.plugin_bookmarks_summary,
        capabilityResIds = listOf(
            R.string.plugin_bookmarks_cap_top,
            R.string.plugin_bookmarks_cap_bottom,
            R.string.plugin_bookmarks_cap_storage
        )
    )

    private lateinit var pluginContext: PluginContext

    override fun onInitialize(context: PluginContext) {
        pluginContext = context
    }

    override fun readerActions(): List<ReaderActionContribution> = listOf(
        object : ReaderActionContribution {
            override val id: String = "bookmarks_toggle"
            override val location: ReaderActionLocation = ReaderActionLocation.TOP_BAR
            override val order: Int = 20

            @Composable
            override fun RenderAction(controller: ReaderController, palette: ReaderThemePalette) {
                val state by controller.state.collectAsState()
                val visual by controller.visualSettings.collectAsState()
                val scope = rememberCoroutineScope()
                val bookId = state.book?.id
                val bookmarks by remember(bookId) {
                    if (bookId == null) flowOf(emptyList())
                    else observeBookmarks(pluginContext.storage, bookId)
                }.collectAsState(initial = emptyList())

                val matching = remember(bookmarks, state, visual.readingModeId) {
                    findMatchingBookmark(bookmarks, state, visual.readingModeId)
                }
                val addedMsg = stringResource(R.string.reader_bookmark_added)
                val removedMsg = stringResource(R.string.reader_bookmark_removed)
                val imagePlaceholder = stringResource(R.string.reader_bookmark_image_placeholder)

                IconButton(
                    onClick = {
                        if (bookId == null) return@IconButton
                        scope.launch {
                            val bookScope = PluginStorage.bookScope(bookId)
                            if (matching != null) {
                                pluginContext.storage.delete(matching.key, bookScope)
                                controller.showToast(removedMsg)
                            } else {
                                val now = System.currentTimeMillis()
                                val key = "bm_${state.anchorPosition.chapterIndex}_${state.anchorPosition.blockIndex}_$now"
                                val record = BookmarkRecord(
                                    key = key,
                                    chapterIndex = state.anchorPosition.chapterIndex,
                                    chapterTitle = state.currentChapterTitle,
                                    blockIndex = state.anchorPosition.blockIndex,
                                    charOffset = state.anchorPosition.charOffset,
                                    snippet = extractCurrentSnippet(state, imagePlaceholder),
                                    progress = state.overallProgress,
                                    createdAt = now
                                )
                                pluginContext.storage.put(key, record.encode(), bookScope)
                                controller.showToast(addedMsg)
                            }
                        }
                    }
                ) {
                    Icon(
                        imageVector = if (matching != null) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                        contentDescription = stringResource(R.string.reader_bookmarks),
                        tint = if (matching != null) palette.accent else palette.text
                    )
                }
            }
        },
        object : ReaderActionContribution {
            override val id: String = "bookmarks_list_btn"
            override val location: ReaderActionLocation = ReaderActionLocation.BOTTOM_BAR
            override val order: Int = 10

            @Composable
            override fun RenderAction(controller: ReaderController, palette: ReaderThemePalette) {
                TextButton(onClick = { controller.openPanel(PANEL_ID) }) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Rounded.Bookmarks,
                            contentDescription = stringResource(R.string.reader_bookmarks),
                            tint = palette.text,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = stringResource(R.string.reader_bookmarks),
                            color = palette.secondaryText,
                            fontSize = 11.sp
                        )
                    }
                }
            }
        }
    )

    override fun readerPanels(): List<ReaderPanelContribution> = listOf(
        object : ReaderPanelContribution {
            override val panelId: String = PANEL_ID

            @OptIn(ExperimentalMaterial3Api::class)
            @Composable
            override fun RenderPanel(
                controller: ReaderController,
                palette: ReaderThemePalette,
                onDismiss: () -> Unit
            ) {
                val state by controller.state.collectAsState()
                val scope = rememberCoroutineScope()
                val bookId = state.book?.id
                val bookmarks by remember(bookId) {
                    if (bookId == null) flowOf(emptyList())
                    else observeBookmarks(pluginContext.storage, bookId)
                }.collectAsState(initial = emptyList())

                ModalBottomSheet(
                    onDismissRequest = onDismiss,
                    modifier = Modifier.statusBarsPadding()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .fillMaxHeight(0.72f)
                    ) {
                        Text(
                            text = "${stringResource(R.string.reader_bookmarks)} (${bookmarks.size})",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

                        if (bookmarks.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                                    .padding(32.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = stringResource(R.string.reader_no_bookmarks),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            val dateFormat = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }
                            LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f)) {
                                items(bookmarks, key = { it.key }) { bm ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                controller.jumpToPosition(
                                                    ReadingPosition(bm.chapterIndex, bm.blockIndex, bm.charOffset)
                                                )
                                                onDismiss()
                                            }
                                            .padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = bm.chapterTitle,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f, fill = false)
                                                )
                                                Text(
                                                    text = String.format(Locale.US, "%.1f%%", bm.progress * 100f),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            Spacer(modifier = Modifier.height(4.dp))
                                            Text(
                                                text = bm.snippet,
                                                style = MaterialTheme.typography.bodyMedium,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Spacer(modifier = Modifier.height(4.dp))
                                            Text(
                                                text = dateFormat.format(Date(bm.createdAt)),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        IconButton(
                                            onClick = {
                                                if (bookId != null) {
                                                    scope.launch {
                                                        pluginContext.storage.delete(bm.key, PluginStorage.bookScope(bookId))
                                                    }
                                                }
                                            }
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.DeleteOutline,
                                                contentDescription = stringResource(R.string.action_delete),
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    HorizontalDivider(
                                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f),
                                        modifier = Modifier.padding(horizontal = 20.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    )

    companion object {
        const val PANEL_ID: String = "bookmarks_list"

        fun observeBookmarks(storage: PluginStorage, bookId: Long) =
            storage.observeScope(PluginStorage.bookScope(bookId)).map { entries ->
                entries.mapNotNull { (k, v) -> BookmarkRecord.decode(k, v) }
                    .sortedByDescending { it.createdAt }
            }

        internal fun findMatchingBookmark(
            bookmarks: List<BookmarkRecord>,
            state: ReaderSessionState,
            readingModeId: String
        ): BookmarkRecord? {
            val page = state.currentPage
            if (page != null && readingModeId == CoreReadingModes.PAGINATED) {
                return bookmarks.firstOrNull { bm ->
                    bm.chapterIndex == page.chapterIndex &&
                        (bm.blockIndex > page.startBlockIndex ||
                            (bm.blockIndex == page.startBlockIndex && bm.charOffset >= page.startCharOffset)) &&
                        (bm.blockIndex < page.endBlockIndex ||
                            (bm.blockIndex == page.endBlockIndex && bm.charOffset <= page.endCharOffset))
                }
            }
            return bookmarks.firstOrNull {
                it.chapterIndex == state.currentChapterIndex && it.blockIndex == state.anchorPosition.blockIndex
            }
        }

        private fun extractCurrentSnippet(state: ReaderSessionState, imagePlaceholder: String): String {
            val page = state.currentPage
            if (page != null) {
                val textSlice = page.elements.filterIsInstance<PageElement.TextSlice>()
                    .firstOrNull { it.text.isNotBlank() }
                if (textSlice != null) {
                    return textSlice.text.replace('\n', ' ').trim().take(72)
                }
                if (page.isFullImagePage) return imagePlaceholder
            }
            val block = state.currentChapterBlocks.getOrNull(state.anchorPosition.blockIndex)
            return when (block) {
                is ContentBlock.Heading -> block.text.take(72)
                is ContentBlock.Paragraph -> block.text.take(72)
                is ContentBlock.Quote -> block.text.take(72)
                is ContentBlock.Image -> imagePlaceholder
                else -> state.currentChapterTitle
            }
        }
    }
}
