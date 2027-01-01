package com.sudu.reader.core.plugin

import android.content.ContextWrapper
import androidx.compose.ui.graphics.Color
import com.sudu.reader.core.engine.epub.EpubFormatProvider
import com.sudu.reader.core.engine.txt.TxtFormatProvider
import com.sudu.reader.core.ui.bookshelf.formatFileSizeReadable
import com.sudu.reader.core.ui.reader.panels.buildTocListLayout
import com.sudu.reader.core.ui.settings.buildDiagnosticsSummary
import com.sudu.reader.core.ui.theme.CoreReaderThemes
import com.sudu.reader.pluginapi.BookFormatProvider
import com.sudu.reader.pluginapi.BookInfo
import com.sudu.reader.pluginapi.BookSource
import com.sudu.reader.pluginapi.ChapterMeta
import com.sudu.reader.pluginapi.ContentBlock
import com.sudu.reader.pluginapi.ContentTransformer
import com.sudu.reader.pluginapi.HostAbi
import com.sudu.reader.pluginapi.ImportedBookMetadata
import com.sudu.reader.pluginapi.PageElement
import com.sudu.reader.pluginapi.PluginContext
import com.sudu.reader.pluginapi.PluginMetadata
import com.sudu.reader.pluginapi.PluginStorage
import com.sudu.reader.pluginapi.ReaderPage
import com.sudu.reader.pluginapi.ReaderThemePalette
import com.sudu.reader.pluginapi.ReadingPosition
import com.sudu.reader.pluginapi.SimpleRecordCodec
import com.sudu.reader.pluginapi.SuDuPlugin
import com.sudu.reader.plugins.PluginCatalog
import com.sudu.reader.plugins.bookmarks.BookmarkRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginArchitectureTest {

    private class InMemoryPluginStorage : PluginStorage {
        private val scopes = MutableStateFlow<Map<String, Map<String, String>>>(emptyMap())

        override fun observeScope(scope: String): Flow<Map<String, String>> =
            scopes.map { it[scope].orEmpty() }

        override suspend fun get(key: String, scope: String): String? =
            scopes.value[scope]?.get(key)

        override suspend fun getAll(scope: String): Map<String, String> =
            scopes.value[scope].orEmpty()

        override suspend fun put(key: String, value: String, scope: String) {
            val all = scopes.value.toMutableMap()
            val cur = all[scope].orEmpty().toMutableMap()
            cur[key] = value
            all[scope] = cur
            scopes.value = all
        }

        override suspend fun delete(key: String, scope: String) {
            val all = scopes.value.toMutableMap()
            val cur = all[scope].orEmpty().toMutableMap()
            cur.remove(key)
            all[scope] = cur
            scopes.value = all
        }

        override suspend fun clearScope(scope: String) {
            val all = scopes.value.toMutableMap()
            all.remove(scope)
            scopes.value = all
        }
    }

    private fun dummyContext() = ContextWrapper(null)

    @Test
    fun disabledPluginsNeverInitializeOrContributeHooks() {
        var initializedCount = 0
        val samplePlugin = object : SuDuPlugin {
            override val metadata = PluginMetadata(id = "sample-theme", name = "Sample", summary = "Test")
            override fun onInitialize(context: PluginContext) {
                initializedCount++
            }
            override fun readerThemes(): List<ReaderThemePalette> = listOf(
                ReaderThemePalette(
                    id = "custom_cyan",
                    displayName = "青色",
                    background = Color.Cyan,
                    text = Color.Black,
                    secondaryText = Color.Gray,
                    divider = Color.LightGray,
                    accent = Color.Blue,
                    overlaySurface = Color.White,
                    isDark = false
                )
            )
        }

        val disabledHost = PluginHost(
            appContext = dummyContext(),
            catalog = listOf(samplePlugin),
            enabledPluginIds = emptySet(),
            coreFormats = listOf(EpubFormatProvider, TxtFormatProvider),
            coreThemes = CoreReaderThemes.all,
            storageFactory = { InMemoryPluginStorage() }
        )

        assertEquals(0, initializedCount)
        assertTrue(disabledHost.activePluginIds.isEmpty())
        // Disabled theme gracefully falls back to core PaperDay
        assertEquals(CoreReaderThemes.PaperDay.id, disabledHost.themeRegistry.resolve("custom_cyan").id)

        val enabledHost = PluginHost(
            appContext = dummyContext(),
            catalog = listOf(samplePlugin),
            enabledPluginIds = setOf("sample-theme"),
            coreFormats = listOf(EpubFormatProvider, TxtFormatProvider),
            coreThemes = CoreReaderThemes.all,
            storageFactory = { InMemoryPluginStorage() }
        )

        assertEquals(1, initializedCount)
        assertEquals("custom_cyan", enabledHost.themeRegistry.resolve("custom_cyan").id)
    }

    @Test
    fun contentTransformersRunInPriorityOrder() = runTest {
        val second = object : SuDuPlugin {
            override val metadata = PluginMetadata(id = "t2", name = "T2", summary = "")
            override fun contentTransformers() = listOf(object : ContentTransformer {
                override val priority = 200
                override suspend fun transform(book: BookInfo, chapter: ChapterMeta, blocks: List<ContentBlock>) =
                    blocks.map { if (it is ContentBlock.Paragraph) it.copy(text = it.text + "!") else it }
            })
        }
        val first = object : SuDuPlugin {
            override val metadata = PluginMetadata(id = "t1", name = "T1", summary = "")
            override fun contentTransformers() = listOf(object : ContentTransformer {
                override val priority = 50
                override suspend fun transform(book: BookInfo, chapter: ChapterMeta, blocks: List<ContentBlock>) =
                    blocks.map { if (it is ContentBlock.Paragraph) it.copy(text = it.text.replace("旧词", "新词")) else it }
            })
        }

        val host = PluginHost(
            appContext = dummyContext(),
            catalog = listOf(second, first),
            enabledPluginIds = setOf("t1", "t2"),
            coreFormats = listOf(EpubFormatProvider, TxtFormatProvider),
            coreThemes = CoreReaderThemes.all,
            storageFactory = { InMemoryPluginStorage() }
        )

        val book = BookInfo(1L, "Test", "", "TXT", "", null, 100L, "UTF-8", 1, 0f, ReadingPosition())
        val chapter = ChapterMeta(0, "Ch1", "0")
        val out = host.applyContentTransformers(book, chapter, listOf(ContentBlock.Paragraph("这是旧词")))

        assertEquals("这是新词!", (out.first() as ContentBlock.Paragraph).text)
    }

    @Test
    fun formatRegistrySniffsEpubAndTxtWhileRejectingUnsupportedPdf() {
        val registry = BookFormatRegistry(listOf(EpubFormatProvider, TxtFormatProvider))

        val zipHeader = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00)
        assertEquals("EPUB", registry.resolveForImport("unknown_file", "application/octet-stream", zipHeader)?.formatId)

        val utf8Text = "第一章 风起青萍之末".toByteArray(Charsets.UTF_8)
        assertEquals("TXT", registry.resolveForImport("opaque_id", "application/octet-stream", utf8Text)?.formatId)

        val pdfHeader = "%PDF-1.7\n".toByteArray(Charsets.US_ASCII)
        assertNull(registry.resolveForImport("paper.pdf", "application/pdf", pdfHeader))
        assertNull(registry.resolveForImport("opaque_binary", "application/octet-stream", pdfHeader))
    }

    @Test
    fun builtInCatalogWiresAllFourReferencePluginsCleanly() {
        val catalog = PluginCatalog.createAll()
        assertEquals(4, catalog.size)

        val host = PluginHost(
            appContext = dummyContext(),
            catalog = catalog,
            enabledPluginIds = catalog.map { it.metadata.id }.toSet(),
            coreFormats = listOf(EpubFormatProvider, TxtFormatProvider),
            coreThemes = CoreReaderThemes.all,
            storageFactory = { InMemoryPluginStorage() }
        )

        assertEquals(1, host.readerViewports.size)
        assertEquals("vertical_scroll", host.readerViewports.first().modeId)
        assertEquals(2, host.readerTopActions.size) // search + bookmark toggle
        assertEquals(1, host.readerBottomActions.size) // bookmarks sheet button
        assertEquals(2, host.readerPanels.size) // bookmarks + search
        assertNotNull(host.inlineImageOverlayHandler)

        val comicPage = ReaderPage(
            chapterIndex = 0, pageIndexInChapter = 0, totalPagesInChapter = 1,
            elements = listOf(PageElement.ImageSlice(0, "img/1.jpg", "", 0f, 100f, 100f, 0f)),
            startBlockIndex = 0, startCharOffset = 0, endBlockIndex = 0, endCharOffset = 0
        )
        val textPage = ReaderPage(
            chapterIndex = 0, pageIndexInChapter = 0, totalPagesInChapter = 1,
            elements = listOf(
                PageElement.TextSlice(
                    0, com.sudu.reader.pluginapi.TextBlockKind.PARAGRAPH, "正文",
                    0, 2, emptyList(), true, 0f, 20f
                )
            ),
            startBlockIndex = 0, startCharOffset = 0, endBlockIndex = 0, endCharOffset = 2
        )
        assertNotNull(host.findPageInterceptor(comicPage))
        assertNull(host.findPageInterceptor(textPage))
    }

    @Test
    fun simpleRecordCodecAndBookmarkRecordRoundTripSpecialCharacters() {
        val original = mapOf(
            "title" to "第一章 = 起始\n换行测试\\斜杠",
            "empty" to ""
        )
        val encoded = SimpleRecordCodec.encode(original)
        val decoded = SimpleRecordCodec.decode(encoded)
        assertEquals(original, decoded)

        val bm = BookmarkRecord(
            key = "bm_1",
            chapterIndex = 3,
            chapterTitle = "第四章 = 夜雨",
            blockIndex = 12,
            charOffset = 45,
            snippet = "夜雨寄北\n君问归期未有期",
            progress = 0.42f,
            createdAt = 1700000000000L
        )
        val restored = BookmarkRecord.decode(bm.key, bm.encode())
        assertEquals(bm, restored)
        assertFalse(encoded.isEmpty())
    }

    @Test
    fun builtInThemesAndPluginsExposeLocalizedStringResources() {
        for (theme in CoreReaderThemes.all) {
            assertNotNull("Missing displayNameRes on theme ${theme.id}", theme.displayNameRes)
        }
        for (plugin in PluginCatalog.createAll()) {
            val meta = plugin.metadata
            assertNotNull("Missing nameRes on plugin ${meta.id}", meta.nameRes)
            assertNotNull("Missing summaryRes on plugin ${meta.id}", meta.summaryRes)
            assertEquals(meta.capabilities.size, meta.capabilityResIds.size)
            for (vp in plugin.readerViewports()) {
                assertNotNull("Missing displayNameRes on viewport ${vp.modeId}", vp.displayNameRes)
            }
        }
    }

    @Test
    fun tocListLayoutGroupsVolumesAndMapsExactItemIndices() {
        val chapters = listOf(
            ChapterMeta(0, "前言", "0", volumeTitle = null),
            ChapterMeta(1, "第一章", "1", volumeTitle = "卷一 缘起"),
            ChapterMeta(2, "第二章", "2", volumeTitle = "卷一 缘起"),
            ChapterMeta(3, "第三章", "3", volumeTitle = "卷二 天府纵横")
        )
        val layout = buildTocListLayout(chapters)

        assertEquals(3, layout.sections.size)
        assertNull(layout.sections[0].volumeTitle)
        assertEquals("卷一 缘起", layout.sections[1].volumeTitle)
        assertEquals("卷二 天府纵横", layout.sections[2].volumeTitle)

        // Expected LazyColumn items: [0:前言, 1:卷一 缘起, 2:第一章, 3:第二章, 4:卷二 天府纵横, 5:第三章]
        assertEquals(6, layout.totalItems)
        assertEquals(0, layout.chapterIndexToItemIndex[0])
        assertEquals(2, layout.chapterIndexToItemIndex[1])
        assertEquals(3, layout.chapterIndexToItemIndex[2])
        assertEquals(5, layout.chapterIndexToItemIndex[3])
        assertEquals("卷一 缘起", layout.itemIndexToTitle[1])
        assertEquals("第三章", layout.itemIndexToTitle[5])
    }

    @Test
    fun formatRegistryPrioritizesExplicitExtensionOverGenericMimeType() {
        val fakeMdProvider = object : BookFormatProvider {
            override val formatId = "MD"
            override val displayName = "MD"
            override val fileExtensions = setOf("md", "markdown")
            override val mimeTypes = setOf("text/markdown")
            override fun inspectMetadata(
                file: java.io.File,
                fallbackTitle: String,
                contentHash: String,
                coversDir: java.io.File
            ): ImportedBookMetadata? = null
            override fun openSource(file: java.io.File, encoding: String): BookSource =
                throw UnsupportedOperationException()
        }
        val registry = BookFormatRegistry(listOf(EpubFormatProvider, TxtFormatProvider, fakeMdProvider))

        val mdBytes = "# Hello Markdown\nBody text".toByteArray(Charsets.UTF_8)
        // Android SAF frequently reports text/plain for .md files; explicit extension must win over TXT MIME.
        assertEquals("MD", registry.matchForScan("README.md", "text/plain")?.formatId)
        assertEquals("MD", registry.resolveForImport("README.md", "text/plain", mdBytes)?.formatId)
        assertEquals("TXT", registry.resolveForImport("notes.txt", "text/plain", mdBytes)?.formatId)
        assertEquals("EPUB / TXT / MD", registry.displayFormatNames())
    }

    @Test
    fun formatFileSizeReadableAndDiagnosticsSummaryAreWellFormed() {
        assertEquals("512 B", formatFileSizeReadable(512L))
        assertEquals("1.5 KB", formatFileSizeReadable(1536L))
        assertEquals("2.50 MB", formatFileSizeReadable((2.5 * 1024 * 1024).toLong()))

        val host = PluginHost(
            appContext = dummyContext(),
            catalog = PluginCatalog.createAll(),
            enabledPluginIds = setOf("bookmarks", "in-book-search"),
            coreFormats = listOf(EpubFormatProvider, TxtFormatProvider),
            coreThemes = CoreReaderThemes.all,
            storageFactory = { InMemoryPluginStorage() }
        )
        val diag = buildDiagnosticsSummary(host)
        assertTrue(diag.contains("pluginApi=${HostAbi.PLUGIN_API_VERSION}"))
        assertTrue(diag.contains("EPUB / TXT"))
        assertTrue(diag.contains("bookmarks"))
        assertTrue(diag.contains("External Plugins (0)"))
    }
}
