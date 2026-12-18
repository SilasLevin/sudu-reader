package com.sudu.reader.plugins

import com.sudu.reader.pluginapi.SuDuPlugin
import com.sudu.reader.plugins.bookmarks.BookmarksPlugin
import com.sudu.reader.plugins.comic.ComicViewerPlugin
import com.sudu.reader.plugins.search.InBookSearchPlugin
import com.sudu.reader.plugins.verticalscroll.VerticalScrollPlugin

/**
 * Single registration point for all compiled-in plugins.
 *
 * To add a new plugin via vibecoding:
 * 1. Create a self-contained folder under `com.sudu.reader.plugins.<your_plugin>` implementing [SuDuPlugin].
 * 2. Append one line instantiating your plugin to [createAll] below.
 * 3. Build & run — your plugin automatically appears in Settings -> Plugins with an on/off toggle!
 */
object PluginCatalog {
    fun createAll(): List<SuDuPlugin> = listOf(
        ComicViewerPlugin(),
        VerticalScrollPlugin(),
        BookmarksPlugin(),
        InBookSearchPlugin()
    )
}
