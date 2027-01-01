package com.sudu.reader.core.ui.bookshelf

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sudu.reader.R
import com.sudu.reader.core.data.db.entity.BookEntity
import com.sudu.reader.core.data.db.entity.ShelfGroupEntity
import com.sudu.reader.pluginapi.BookshelfBookAction
import com.sudu.reader.pluginapi.BookshelfController
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Extracted modal sheets & dialogs for [BookshelfScreen] to keep screen files concise and modular.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun BookActionSheet(
    book: BookEntity,
    pluginActions: List<BookshelfBookAction>,
    controller: BookshelfController,
    onDetails: () -> Unit,
    onEdit: () -> Unit,
    onMoveGroup: () -> Unit,
    onSelectMultiple: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.padding(bottom = 24.dp)) {
            Text(
                text = book.title,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.book_details)) },
                leadingContent = { Icon(Icons.Rounded.Info, contentDescription = null) },
                modifier = Modifier.combinedClickable(onClick = { onDismiss(); onDetails() })
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.book_edit_info)) },
                leadingContent = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                modifier = Modifier.combinedClickable(onClick = { onDismiss(); onEdit() })
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.book_move_group)) },
                leadingContent = { Icon(Icons.AutoMirrored.Rounded.DriveFileMove, contentDescription = null) },
                modifier = Modifier.combinedClickable(onClick = { onDismiss(); onMoveGroup() })
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.bookshelf_batch_manage)) },
                leadingContent = { Icon(Icons.Rounded.Checklist, contentDescription = null) },
                modifier = Modifier.combinedClickable(onClick = { onDismiss(); onSelectMultiple() })
            )
            val bookInfo = remember(book) { book.toBookInfo() }
            pluginActions.forEach { action ->
                ListItem(
                    headlineContent = { Text(action.label) },
                    leadingContent = { Icon(action.icon, contentDescription = null) },
                    modifier = Modifier.combinedClickable(onClick = {
                        onDismiss()
                        action.onClick(bookInfo, controller)
                    })
                )
            }
            ListItem(
                headlineContent = {
                    Text(
                        text = stringResource(R.string.book_delete),
                        color = MaterialTheme.colorScheme.error
                    )
                },
                leadingContent = {
                    Icon(
                        Icons.Rounded.DeleteOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error
                    )
                },
                modifier = Modifier.combinedClickable(onClick = { onDismiss(); onDelete() })
            )
        }
    }
}

@Composable
internal fun EditBookDialog(
    book: BookEntity,
    onSave: (title: String, author: String) -> Unit,
    onDismiss: () -> Unit
) {
    var titleInput by remember(book.id) { mutableStateOf(book.title) }
    var authorInput by remember(book.id) { mutableStateOf(book.author) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.book_edit_info)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = titleInput,
                    onValueChange = { titleInput = it },
                    label = { Text(stringResource(R.string.book_title_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = authorInput,
                    onValueChange = { authorInput = it },
                    label = { Text(stringResource(R.string.book_author_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(titleInput, authorInput); onDismiss() },
                enabled = titleInput.isNotBlank()
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MoveBookToGroupDialog(
    groups: List<ShelfGroupEntity>,
    onSelectGroup: (Long?) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.book_move_group)) },
        text = {
            Column {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.group_ungrouped)) },
                    modifier = Modifier.combinedClickable(onClick = { onSelectGroup(null); onDismiss() })
                )
                groups.forEach { group ->
                    ListItem(
                        headlineContent = { Text(group.name) },
                        modifier = Modifier.combinedClickable(onClick = { onSelectGroup(group.id); onDismiss() })
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}

@Composable
internal fun DeleteBookDialog(
    book: BookEntity,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.book_delete)) },
        text = { Text(stringResource(R.string.book_delete_confirm, book.title)) },
        confirmButton = {
            TextButton(onClick = { onConfirm(); onDismiss() }) {
                Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}

@Composable
internal fun BatchDeleteBooksDialog(
    count: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.bookshelf_batch_delete_title)) },
        text = { Text(stringResource(R.string.bookshelf_batch_delete_confirm, count)) },
        confirmButton = {
            TextButton(onClick = { onConfirm(); onDismiss() }) {
                Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}

private val TXT_ENCODING_CHOICES = listOf(
    "UTF-8",
    "GB18030",
    "Big5",
    "UTF-16LE",
    "UTF-16BE",
    "Shift_JIS"
)

internal fun formatFileSizeReadable(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    return String.format(Locale.US, "%.2f MB", mb)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BookDetailsDialog(
    book: BookEntity,
    onPickCover: () -> Unit,
    onClearCover: () -> Unit,
    onChangeTxtEncoding: (String) -> Unit,
    onResetProgress: () -> Unit,
    onDismiss: () -> Unit
) {
    val dateFormat = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }
    val isTxt = book.format.equals("TXT", ignoreCase = true)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.book_details)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = book.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                if (book.author.isNotBlank()) {
                    Text(
                        text = book.author,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

                DetailInfoRow(stringResource(R.string.book_detail_format), book.format)
                DetailInfoRow(stringResource(R.string.book_detail_size), formatFileSizeReadable(book.fileSize))
                DetailInfoRow(
                    stringResource(R.string.book_detail_chapters),
                    stringResource(R.string.toc_total_chapters, book.totalChapters)
                )
                DetailInfoRow(
                    stringResource(R.string.book_detail_progress),
                    String.format(Locale.US, "%.1f%%", book.progress.coerceIn(0f, 1f) * 100f)
                )
                if (book.addedAt > 0L) {
                    DetailInfoRow(
                        stringResource(R.string.book_detail_added_at),
                        dateFormat.format(Date(book.addedAt))
                    )
                }
                if (book.lastReadAt > 0L) {
                    DetailInfoRow(
                        stringResource(R.string.book_detail_last_read),
                        dateFormat.format(Date(book.lastReadAt))
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

                // Custom cover controls
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { onDismiss(); onPickCover() },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Image, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.book_change_cover))
                    }
                    if (book.coverPath != null) {
                        TextButton(onClick = { onClearCover(); onDismiss() }) {
                            Text(stringResource(R.string.book_reset_cover))
                        }
                    }
                }

                // TXT encoding switcher (helps rescue mis-detected GBK / Big5 / Shift-JIS / UTF-16 novels)
                if (isTxt) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                    Text(
                        text = stringResource(R.string.book_detail_txt_encoding, book.encoding),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        TXT_ENCODING_CHOICES.forEach { enc ->
                            val isCurrent = book.encoding.equals(enc, ignoreCase = true)
                            FilterChip(
                                selected = isCurrent,
                                onClick = {
                                    if (!isCurrent) {
                                        onChangeTxtEncoding(enc)
                                        onDismiss()
                                    }
                                },
                                label = { Text(enc) }
                            )
                        }
                    }
                }

                // Reset reading progress
                if (book.progress > 0.001f || book.lastReadAt > 0L) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                    TextButton(
                        onClick = { onResetProgress(); onDismiss() },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.book_reset_progress))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        }
    )
}

@Composable
private fun DetailInfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
internal fun CreateGroupDialog(
    onCreate: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.group_new)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                placeholder = { Text(stringResource(R.string.group_name_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onCreate(name); onDismiss() },
                enabled = name.isNotBlank()
            ) {
                Text(stringResource(R.string.group_create))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun GroupActionSheet(
    group: ShelfGroupEntity,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.padding(bottom = 24.dp)) {
            Text(
                text = group.name,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.group_rename)) },
                leadingContent = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                modifier = Modifier.combinedClickable(onClick = { onDismiss(); onRename() })
            )
            ListItem(
                headlineContent = {
                    Text(stringResource(R.string.group_delete), color = MaterialTheme.colorScheme.error)
                },
                leadingContent = {
                    Icon(
                        Icons.Rounded.DeleteOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error
                    )
                },
                modifier = Modifier.combinedClickable(onClick = { onDismiss(); onDelete() })
            )
        }
    }
}

@Composable
internal fun RenameGroupDialog(
    group: ShelfGroupEntity,
    onRename: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var newName by remember(group.id) { mutableStateOf(group.name) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.group_rename)) },
        text = {
            OutlinedTextField(
                value = newName,
                onValueChange = { newName = it },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onRename(newName); onDismiss() },
                enabled = newName.isNotBlank()
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}

@Composable
internal fun DeleteGroupDialog(
    group: ShelfGroupEntity,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.group_delete)) },
        text = { Text(stringResource(R.string.group_delete_confirm, group.name)) },
        confirmButton = {
            TextButton(onClick = { onConfirm(); onDismiss() }) {
                Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}
