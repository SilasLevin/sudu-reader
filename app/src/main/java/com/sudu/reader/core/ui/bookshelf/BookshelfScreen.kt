package com.sudu.reader.core.ui.bookshelf

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sudu.reader.R
import com.sudu.reader.core.data.db.entity.BookEntity
import com.sudu.reader.core.data.db.entity.ShelfGroupEntity
import com.sudu.reader.core.data.prefs.BookshelfSort
import com.sudu.reader.core.data.prefs.BookshelfViewMode
import com.sudu.reader.core.plugin.PluginHost
import com.sudu.reader.core.ui.bookshelf.components.BookGridItem
import com.sudu.reader.core.ui.bookshelf.components.BookListItem
import com.sudu.reader.pluginapi.BookInfo
import com.sudu.reader.pluginapi.BookshelfController
import kotlinx.coroutines.flow.StateFlow

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun BookshelfScreen(
    viewModel: BookshelfViewModel,
    pluginHost: PluginHost,
    onOpenBook: (Long) -> Unit,
    onOpenSettings: () -> Unit
) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    val bookshelfController = remember(viewModel, onOpenBook) {
        object : BookshelfController {
            override val books: StateFlow<List<BookInfo>> = viewModel.allBookInfos
            override fun openBook(bookId: Long) = onOpenBook(bookId)
            override fun showMessage(message: String) = viewModel.emitMessage(message)
        }
    }

    val supportedMimeTypes = remember(pluginHost) {
        pluginHost.formatRegistry.supportedPickerMimeTypes()
    }

    var searchExpanded by remember { mutableStateOf(false) }
    var showImportMenu by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }

    var activeBookForSheet by remember { mutableStateOf<BookEntity?>(null) }
    var bookToEdit by remember { mutableStateOf<BookEntity?>(null) }
    var bookToMove by remember { mutableStateOf<BookEntity?>(null) }
    var bookToDelete by remember { mutableStateOf<BookEntity?>(null) }

    var showCreateGroupDialog by remember { mutableStateOf(false) }
    var groupToManage by remember { mutableStateOf<ShelfGroupEntity?>(null) }
    var groupToRename by remember { mutableStateOf<ShelfGroupEntity?>(null) }
    var groupToDelete by remember { mutableStateOf<ShelfGroupEntity?>(null) }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) viewModel.importFiles(uris)
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) viewModel.importFolder(treeUri)
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is BookshelfEvent.ImportFinished -> {
                    val s = event.summary
                    val msg = when {
                        s.importedCount > 0 && s.skippedDuplicateCount > 0 ->
                            context.getString(
                                R.string.bookshelf_import_result_with_skipped,
                                s.importedCount,
                                s.skippedDuplicateCount
                            )
                        s.importedCount > 0 ->
                            context.getString(R.string.bookshelf_import_result, s.importedCount)
                        s.skippedDuplicateCount > 0 ->
                            context.getString(
                                R.string.bookshelf_import_result_with_skipped,
                                0,
                                s.skippedDuplicateCount
                            )
                        s.failedCount > 0 -> context.getString(R.string.bookshelf_import_failed)
                        else -> context.getString(R.string.bookshelf_import_none)
                    }
                    snackbarHostState.showSnackbar(msg)
                }
                is BookshelfEvent.Message -> snackbarHostState.showSnackbar(event.text)
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground
                ),
                title = {
                    if (searchExpanded) {
                        TextField(
                            value = state.searchQuery,
                            onValueChange = viewModel::updateSearchQuery,
                            placeholder = {
                                Text(
                                    text = stringResource(R.string.bookshelf_search_hint),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            },
                            singleLine = true,
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.bookshelf_title),
                            style = MaterialTheme.typography.headlineSmall
                        )
                    }
                },
                actions = {
                    if (searchExpanded) {
                        IconButton(onClick = {
                            viewModel.updateSearchQuery("")
                            searchExpanded = false
                        }) {
                            Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.action_close))
                        }
                    } else {
                        pluginHost.bookshelfTopActions.forEach { action ->
                            action.RenderAction(bookshelfController)
                        }
                        IconButton(onClick = { searchExpanded = true }) {
                            Icon(Icons.Rounded.Search, contentDescription = stringResource(R.string.action_search))
                        }
                        Box {
                            IconButton(onClick = { showImportMenu = true }) {
                                Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.bookshelf_import_button))
                            }
                            DropdownMenu(
                                expanded = showImportMenu,
                                onDismissRequest = { showImportMenu = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.bookshelf_import_files)) },
                                    leadingIcon = { Icon(Icons.Rounded.UploadFile, contentDescription = null) },
                                    onClick = {
                                        showImportMenu = false
                                        filePickerLauncher.launch(supportedMimeTypes)
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.bookshelf_import_folder)) },
                                    leadingIcon = { Icon(Icons.Rounded.FolderOpen, contentDescription = null) },
                                    onClick = {
                                        showImportMenu = false
                                        folderPickerLauncher.launch(null)
                                    }
                                )
                            }
                        }
                        IconButton(onClick = onOpenSettings) {
                            Icon(Icons.Rounded.Settings, contentDescription = stringResource(R.string.action_settings))
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            AnimatedVisibility(visible = state.isImporting) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = stringResource(R.string.bookshelf_importing),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                }
            }

            // Group filter chips row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = state.selectedFilter is GroupFilter.All,
                    onClick = { viewModel.selectFilter(GroupFilter.All) },
                    label = { Text(stringResource(R.string.group_all)) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                )
                FilterChip(
                    selected = state.selectedFilter is GroupFilter.Ungrouped,
                    onClick = { viewModel.selectFilter(GroupFilter.Ungrouped) },
                    label = { Text(stringResource(R.string.group_ungrouped)) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                )
                state.groups.forEach { group ->
                    val selected = (state.selectedFilter as? GroupFilter.Custom)?.groupId == group.id
                    Surface(
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                        contentColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        shape = RoundedCornerShape(8.dp),
                        border = if (selected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.combinedClickable(
                            onClick = { viewModel.selectFilter(GroupFilter.Custom(group.id)) },
                            onLongClick = { groupToManage = group }
                        )
                    ) {
                        Text(
                            text = group.name,
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                        )
                    }
                }
                IconButton(
                    onClick = { showCreateGroupDialog = true },
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CreateNewFolder,
                        contentDescription = stringResource(R.string.group_new),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // Sort & View mode control bar
            if (state.totalBookCount > 0) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Box {
                        TextButton(onClick = { showSortMenu = true }) {
                            Icon(Icons.AutoMirrored.Rounded.Sort, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = when (state.sort) {
                                    BookshelfSort.RECENT -> stringResource(R.string.sort_recent)
                                    BookshelfSort.ADDED -> stringResource(R.string.sort_added)
                                    BookshelfSort.TITLE -> stringResource(R.string.sort_title)
                                },
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                        DropdownMenu(
                            expanded = showSortMenu,
                            onDismissRequest = { showSortMenu = false }
                        ) {
                            BookshelfSort.entries.forEach { sortOption ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            when (sortOption) {
                                                BookshelfSort.RECENT -> stringResource(R.string.sort_recent)
                                                BookshelfSort.ADDED -> stringResource(R.string.sort_added)
                                                BookshelfSort.TITLE -> stringResource(R.string.sort_title)
                                            }
                                        )
                                    },
                                    onClick = {
                                        showSortMenu = false
                                        viewModel.setSort(sortOption)
                                    }
                                )
                            }
                        }
                    }

                    IconButton(onClick = viewModel::toggleViewMode) {
                        Icon(
                            imageVector = if (state.viewMode == BookshelfViewMode.GRID) {
                                Icons.AutoMirrored.Rounded.List
                            } else {
                                Icons.Rounded.GridView
                            },
                            contentDescription = if (state.viewMode == BookshelfViewMode.GRID) {
                                stringResource(R.string.view_list)
                            } else {
                                stringResource(R.string.view_grid)
                            },
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (state.books.isEmpty()) {
                if (!state.isInitializing) {
                    EmptyShelfState(
                        hasAnyBooks = state.totalBookCount > 0,
                        onImportFiles = { filePickerLauncher.launch(supportedMimeTypes) },
                        onImportFolder = { folderPickerLauncher.launch(null) }
                    )
                }
            } else if (state.viewMode == BookshelfViewMode.GRID) {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 104.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(state.books, key = { it.id }) { book ->
                        BookGridItem(
                            book = book,
                            onClick = { onOpenBook(book.id) },
                            onLongClick = { activeBookForSheet = book }
                        )
                    }
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(state.books, key = { it.id }) { book ->
                        BookListItem(
                            book = book,
                            onClick = { onOpenBook(book.id) },
                            onMoreClick = { activeBookForSheet = book }
                        )
                    }
                }
            }
        }
    }

    activeBookForSheet?.let { book ->
        BookActionSheet(
            book = book,
            pluginActions = pluginHost.bookshelfBookActions,
            controller = bookshelfController,
            onEdit = { bookToEdit = book },
            onMoveGroup = { bookToMove = book },
            onDelete = { bookToDelete = book },
            onDismiss = { activeBookForSheet = null }
        )
    }

    bookToEdit?.let { book ->
        EditBookDialog(
            book = book,
            onSave = { title, author -> viewModel.updateBookMetadata(book.id, title, author) },
            onDismiss = { bookToEdit = null }
        )
    }

    bookToMove?.let { book ->
        MoveBookToGroupDialog(
            groups = state.groups,
            onSelectGroup = { groupId -> viewModel.moveBookToGroup(book.id, groupId) },
            onDismiss = { bookToMove = null }
        )
    }

    bookToDelete?.let { book ->
        DeleteBookDialog(
            book = book,
            onConfirm = { viewModel.deleteBook(book) },
            onDismiss = { bookToDelete = null }
        )
    }

    if (showCreateGroupDialog) {
        CreateGroupDialog(
            onCreate = viewModel::createGroup,
            onDismiss = { showCreateGroupDialog = false }
        )
    }

    groupToManage?.let { group ->
        GroupActionSheet(
            group = group,
            onRename = { groupToRename = group },
            onDelete = { groupToDelete = group },
            onDismiss = { groupToManage = null }
        )
    }

    groupToRename?.let { group ->
        RenameGroupDialog(
            group = group,
            onRename = { newName -> viewModel.renameGroup(group.id, newName) },
            onDismiss = { groupToRename = null }
        )
    }

    groupToDelete?.let { group ->
        DeleteGroupDialog(
            group = group,
            onConfirm = { viewModel.deleteGroup(group.id) },
            onDismiss = { groupToDelete = null }
        )
    }
}

@Composable
private fun EmptyShelfState(
    hasAnyBooks: Boolean,
    onImportFiles: () -> Unit,
    onImportFolder: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.MenuBook,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.65f),
            modifier = Modifier.size(56.dp)
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = if (hasAnyBooks) {
                stringResource(R.string.bookshelf_empty_search)
            } else {
                stringResource(R.string.bookshelf_empty_title)
            },
            style = MaterialTheme.typography.titleLarge.copy(
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Medium
            ),
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center
        )
        if (!hasAnyBooks) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.bookshelf_empty_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(24.dp))
            Button(onClick = onImportFiles, shape = RoundedCornerShape(12.dp)) {
                Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.bookshelf_import_files))
            }
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedButton(onClick = onImportFolder, shape = RoundedCornerShape(12.dp)) {
                Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.bookshelf_import_folder))
            }
        }
    }
}
