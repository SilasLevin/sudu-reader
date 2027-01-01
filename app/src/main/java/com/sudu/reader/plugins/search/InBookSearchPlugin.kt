package com.sudu.reader.plugins.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sudu.reader.R
import com.sudu.reader.pluginapi.PluginCategory
import com.sudu.reader.pluginapi.PluginMetadata
import com.sudu.reader.pluginapi.ReaderActionContribution
import com.sudu.reader.pluginapi.ReaderActionLocation
import com.sudu.reader.pluginapi.ReaderController
import com.sudu.reader.pluginapi.ReaderPanelContribution
import com.sudu.reader.pluginapi.ReaderThemePalette
import com.sudu.reader.pluginapi.ReadingPosition
import com.sudu.reader.pluginapi.SuDuPlugin
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Built-in reference plugin: Full-text in-book search.
 *
 * Demonstrates:
 * - Adding a Reader TOP_BAR action button + modal panel
 * - Iterating book chapters via [ReaderController.bookSource] cleanly without touching core ViewModel
 */
class InBookSearchPlugin : SuDuPlugin {

    override val metadata = PluginMetadata(
        id = "in-book-search",
        name = "In-Book Search",
        summary = "Search keywords across all chapters with highlighted context snippets and instant jump.",
        version = "1.0.0",
        author = "SuDu",
        category = PluginCategory.READING_TOOL,
        enabledByDefault = true,
        capabilities = listOf("Top Bar Entry", "Full-Text Search"),
        nameRes = R.string.plugin_search_name,
        summaryRes = R.string.plugin_search_summary,
        capabilityResIds = listOf(
            R.string.plugin_search_cap_top,
            R.string.plugin_search_cap_fulltext
        )
    )

    override fun readerActions(): List<ReaderActionContribution> = listOf(
        object : ReaderActionContribution {
            override val id: String = "in_book_search_action"
            override val location: ReaderActionLocation = ReaderActionLocation.TOP_BAR
            override val order: Int = 10

            @Composable
            override fun RenderAction(controller: ReaderController, palette: ReaderThemePalette) {
                IconButton(onClick = { controller.openPanel(PANEL_ID) }) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = stringResource(R.string.reader_search),
                        tint = palette.text
                    )
                }
            }
        }
    )

    private var cachedBookId: Long? = null
    private var cachedQuery: String = ""
    private var cachedSubmittedQuery: String = ""
    private var cachedResults: List<SearchHit> = emptyList()

    override suspend fun onBookDeleted(bookId: Long, context: com.sudu.reader.pluginapi.PluginContext) {
        if (cachedBookId == bookId) {
            cachedBookId = null
            cachedQuery = ""
            cachedSubmittedQuery = ""
            cachedResults = emptyList()
        }
    }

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
                val scope = rememberCoroutineScope()
                val focusManager = LocalFocusManager.current
                val keyboardController = LocalSoftwareKeyboardController.current
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                val sessionState by controller.state.collectAsState()
                val activeBookId = sessionState.book?.id

                val sameBook = activeBookId != null && activeBookId == cachedBookId
                var query by remember(activeBookId) { mutableStateOf(if (sameBook) cachedQuery else "") }
                var submittedQuery by remember(activeBookId) { mutableStateOf(if (sameBook) cachedSubmittedQuery else "") }
                var results by remember(activeBookId) { mutableStateOf(if (sameBook) cachedResults else emptyList()) }
                var isSearching by remember(activeBookId) { mutableStateOf(false) }
                var searchJob by remember(activeBookId) { mutableStateOf<Job?>(null) }

                LaunchedEffect(activeBookId) {
                    if (activeBookId != cachedBookId) {
                        cachedBookId = activeBookId
                        cachedQuery = ""
                        cachedSubmittedQuery = ""
                        cachedResults = emptyList()
                    }
                }

                fun triggerSearch(q: String) {
                    searchJob?.cancel()
                    val trimmed = q.trim()
                    submittedQuery = trimmed
                    cachedBookId = activeBookId
                    cachedQuery = q
                    cachedSubmittedQuery = trimmed
                    if (trimmed.isEmpty()) {
                        results = emptyList()
                        cachedResults = emptyList()
                        isSearching = false
                        return
                    }
                    focusManager.clearFocus(force = true)
                    keyboardController?.hide()
                    val source = controller.bookSource ?: return
                    searchJob = scope.launch {
                        isSearching = true
                        val found = BookSearcher.search(source, trimmed)
                        results = found
                        cachedBookId = activeBookId
                        cachedQuery = q
                        cachedSubmittedQuery = trimmed
                        cachedResults = found
                        isSearching = false
                    }
                }

                ModalBottomSheet(
                    onDismissRequest = onDismiss,
                    sheetState = sheetState,
                    modifier = Modifier.statusBarsPadding()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .fillMaxHeight(0.82f)
                            .padding(horizontal = 16.dp)
                    ) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = {
                                query = it
                                cachedQuery = it
                                if (it.isBlank()) {
                                    triggerSearch("")
                                }
                            },
                            placeholder = { Text(stringResource(R.string.reader_search_hint)) },
                            singleLine = true,
                            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                            trailingIcon = {
                                if (query.isNotEmpty()) {
                                    IconButton(onClick = {
                                        query = ""
                                        triggerSearch("")
                                    }) {
                                        Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.action_close))
                                    }
                                }
                            },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { triggerSearch(query) }),
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(modifier = Modifier.height(8.dp))

                        if (isSearching) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Text(
                                text = stringResource(R.string.reader_search_searching),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 8.dp)
                            )
                        } else if (submittedQuery.isNotBlank()) {
                            Text(
                                text = if (results.isEmpty()) {
                                    stringResource(R.string.reader_search_empty)
                                } else {
                                    stringResource(R.string.reader_search_count, results.size)
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 6.dp)
                            )
                        }

                        if (results.isEmpty() && !isSearching) {
                            Box(
                                modifier = Modifier.fillMaxWidth().weight(1f),
                                contentAlignment = Alignment.Center
                            ) {
                                if (submittedQuery.isNotBlank()) {
                                    Text(
                                        text = stringResource(R.string.reader_search_empty),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        } else {
                            val highlightColor = MaterialTheme.colorScheme.primary
                            val highlightBg = MaterialTheme.colorScheme.primaryContainer
                            LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f)) {
                                items(results) { hit ->
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                keyboardController?.hide()
                                                controller.jumpToPosition(
                                                    ReadingPosition(
                                                        chapterIndex = hit.chapterIndex,
                                                        blockIndex = hit.blockIndex,
                                                        charOffset = hit.charOffset
                                                    )
                                                )
                                                onDismiss()
                                            }
                                            .padding(vertical = 12.dp, horizontal = 4.dp)
                                    ) {
                                        Text(
                                            text = hit.chapterTitle,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            text = buildAnnotatedString {
                                                append(hit.snippet)
                                                val s = hit.highlightStartInSnippet.coerceIn(0, hit.snippet.length)
                                                val e = hit.highlightEndInSnippet.coerceIn(s, hit.snippet.length)
                                                if (e > s) {
                                                    addStyle(
                                                        SpanStyle(
                                                            color = highlightColor,
                                                            background = highlightBg,
                                                            fontWeight = FontWeight.SemiBold
                                                        ),
                                                        s,
                                                        e
                                                    )
                                                }
                                            },
                                            style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 3,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                                }
                            }
                        }
                    }
                }
            }
        }
    )

    companion object {
        const val PANEL_ID: String = "in_book_search"
    }
}
