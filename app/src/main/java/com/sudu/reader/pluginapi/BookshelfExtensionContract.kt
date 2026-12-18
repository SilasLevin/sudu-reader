package com.sudu.reader.pluginapi

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import kotlinx.coroutines.flow.StateFlow

/**
 * Safe control surface passed to bookshelf plugins.
 */
interface BookshelfController {
    val books: StateFlow<List<BookInfo>>
    fun openBook(bookId: Long)
    fun showMessage(message: String)
}

/**
 * Contributes an icon/button to the Bookshelf top app bar.
 */
interface BookshelfTopAction {
    val id: String
    val order: Int get() = 100

    @Composable
    fun RenderAction(controller: BookshelfController)
}

/**
 * Contributes an item to the per-book long-press action bottom sheet.
 */
interface BookshelfBookAction {
    val id: String
    val label: String
    val icon: ImageVector
    val order: Int get() = 100

    fun onClick(book: BookInfo, controller: BookshelfController)
}
