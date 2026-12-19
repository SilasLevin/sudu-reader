package com.example.sudu.eink

import android.content.Context
import com.sudu.reader.pluginapi.BookInfo
import com.sudu.reader.pluginapi.ChapterMeta
import com.sudu.reader.pluginapi.ContentBlock
import com.sudu.reader.pluginapi.PluginContext
import com.sudu.reader.pluginapi.PluginStorage
import com.sudu.reader.pluginapi.ReadingPosition
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream

class EinkThemeSamplePluginTest {

    private class MapStorage : PluginStorage {
        private val data = mutableMapOf<String, String>()
        override fun observeScope(scope: String): Flow<Map<String, String>> = emptyFlow()
        override suspend fun get(key: String, scope: String): String? = data["$scope:$key"]
        override suspend fun getAll(scope: String): Map<String, String> = emptyMap()
        override suspend fun put(key: String, value: String, scope: String) { data["$scope:$key"] = value }
        override suspend fun delete(key: String, scope: String) { data.remove("$scope:$key") }
        override suspend fun clearScope(scope: String) = Unit
    }

    @Test
    fun filtersParagraphsMatchingAssetRulesAndRespectsToggle() = runTest {
        val storage = MapStorage()
        val ctx = object : PluginContext {
            override val appContext: Context
                get() = throw UnsupportedOperationException()
            override val storage: PluginStorage = storage
            override fun openAsset(relativePath: String): InputStream? {
                if (relativePath == EinkThemeSamplePlugin.RULES_ASSET_PATH) {
                    return ByteArrayInputStream("# comment\n求月票\n".toByteArray(Charsets.UTF_8))
                }
                return null
            }
        }

        val plugin = EinkThemeSamplePlugin()
        plugin.onInitialize(ctx)

        assertEquals(1, plugin.readerThemes().size)
        assertEquals("ext_eink_crisp", plugin.readerThemes().first().id)

        val transformer = plugin.contentTransformers().single()
        val book = BookInfo(1L, "Test", "", "TXT", "", null, 10L, "UTF-8", 1, 0f, ReadingPosition())
        val chapter = ChapterMeta(0, "Ch1", "0")
        val input = listOf(
            ContentBlock.Paragraph("正文第一段"),
            ContentBlock.Paragraph("大家记得求月票支持一下")
        )

        val filtered = transformer.transform(book, chapter, input)
        assertEquals(1, filtered.size)
        assertEquals("正文第一段", (filtered.single() as ContentBlock.Paragraph).text)

        storage.put(EinkThemeSamplePlugin.KEY_CLEANUP_ENABLED, "false")
        val unfiltered = transformer.transform(book, chapter, input)
        assertEquals(2, unfiltered.size)
    }
}
