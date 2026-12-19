package com.sudu.reader.core.data.importer

import com.sudu.reader.core.engine.epub.EpubFormatProvider
import com.sudu.reader.core.engine.epub.EpubPackageParser
import com.sudu.reader.core.engine.epub.EpubXhtmlParser
import com.sudu.reader.pluginapi.ContentBlock
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

class StarterBookTest {

    private fun starterBooksDir(): File {
        val prop = System.getProperty("sudu.starterBooksDir")
        assertNotNull("Expected sudu.starterBooksDir system property to be configured by Gradle", prop)
        return File(prop!!, "starter_books")
    }

    @Test
    fun packagedChineseStarterEpubIsValidAndFullyParseable() {
        val epubFile = File(starterBooksDir(), "starter_guide_zh.epub")
        assertStarterEpubValid(
            epubFile = epubFile,
            expectedTitle = "欢迎来到素读",
            expectedAuthor = "素读",
            expectedChapterCount = 6,
            expectedFirstChapterTitle = "第一章 你好，这里是素读",
            expectedLastChapterTitle = "第六章 开始你的静心阅读"
        )
    }

    @Test
    fun packagedEnglishStarterEpubIsValidAndFullyParseable() {
        val epubFile = File(starterBooksDir(), "starter_guide_en.epub")
        assertStarterEpubValid(
            epubFile = epubFile,
            expectedTitle = "Welcome to SuDu",
            expectedAuthor = "SuDu",
            expectedChapterCount = 6,
            expectedFirstChapterTitle = "Chapter 1 · Hello, Welcome to SuDu",
            expectedLastChapterTitle = "Chapter 6 · Start Your Quiet Reading"
        )
    }

    private fun assertStarterEpubValid(
        epubFile: File,
        expectedTitle: String,
        expectedAuthor: String,
        expectedChapterCount: Int,
        expectedFirstChapterTitle: String,
        expectedLastChapterTitle: String
    ) {
        assertTrue("Packaged EPUB must exist: ${epubFile.absolutePath}", epubFile.isFile)
        assertTrue("Packaged EPUB must not be empty", epubFile.length() > 1024L)

        // Verify EPUB ZIP header magic bytes
        val header = epubFile.inputStream().use { input ->
            ByteArray(16).also { buf -> input.read(buf) }
        }
        assertTrue("Must sniff as EPUB/ZIP", EpubFormatProvider.sniffMagicBytes(header))

        // Verify EPUB spec: 'mimetype' must be the very first entry and uncompressed (STORED)
        ZipInputStream(epubFile.inputStream()).use { zis ->
            val firstEntry = zis.nextEntry
            assertNotNull("EPUB archive must contain entries", firstEntry)
            assertEquals("mimetype", firstEntry!!.name)
            assertEquals(ZipEntry.STORED, firstEntry.method)
            assertEquals("application/epub+zip", zis.readBytes().toString(Charsets.US_ASCII))
        }

        val pngMagic = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
        )

        ZipFile(epubFile).use { zip ->
            val entryMap = EpubPackageParser.buildEntryLookup(zip)
            val info = EpubPackageParser.parse(zip)

            assertEquals(expectedTitle, info.title)
            assertEquals(expectedAuthor, info.author)
            assertEquals("OEBPS/images/cover.png", info.coverEntryPath)
            assertEquals(expectedChapterCount, info.chapters.size)
            assertEquals(expectedFirstChapterTitle, info.chapters.first().title)
            assertEquals(expectedLastChapterTitle, info.chapters.last().title)

            // Verify cover image is a valid PNG inside the archive
            val coverEntry = EpubPackageParser.findZipEntry(zip, entryMap, info.coverEntryPath!!)
            assertNotNull("Cover image entry must exist", coverEntry)
            val coverHeader = zip.getInputStream(coverEntry!!).use { it.readNBytes(8) }
            assertArrayEquals("Cover must be a valid PNG", pngMagic, coverHeader)

            val referencedImages = mutableSetOf<String>()
            for (chapter in info.chapters) {
                assertTrue("Chapter '${chapter.title}' should have estimated chars > 0", chapter.estimatedCharCount > 0)
                val entry = EpubPackageParser.findZipEntry(zip, entryMap, chapter.sourceRef)
                assertNotNull("Chapter entry must exist: ${chapter.sourceRef}", entry)

                val xhtml = zip.getInputStream(entry!!).bufferedReader(Charsets.UTF_8).use { it.readText() }
                assertFalse("Starter guide must not hardcode placeholder repo URL", xhtml.contains("YOUR_USERNAME"))

                val baseDir = chapter.sourceRef.substringBeforeLast('/', missingDelimiterValue = "")
                val blocks = EpubXhtmlParser.parse(xhtml, baseDir)
                assertTrue("Chapter '${chapter.title}' should produce blocks", blocks.size >= 3)
                assertTrue("Chapter '${chapter.title}' should start with a Heading", blocks.first() is ContentBlock.Heading)
                assertTrue("Chapter '${chapter.title}' should contain paragraphs", blocks.any { it is ContentBlock.Paragraph })

                for (img in blocks.filterIsInstance<ContentBlock.Image>()) {
                    referencedImages.add(img.entryPath)
                    assertTrue("Inline image alt text should be non-blank", img.alt.isNotBlank())
                    val imgEntry = EpubPackageParser.findZipEntry(zip, entryMap, img.entryPath)
                    assertNotNull("Referenced image must exist in EPUB: ${img.entryPath}", imgEntry)
                    val imgHeader = zip.getInputStream(imgEntry!!).use { it.readNBytes(8) }
                    assertArrayEquals("Inline image ${img.entryPath} must be valid PNG", pngMagic, imgHeader)
                }
            }

            assertTrue("Should embed gestures diagram", "OEBPS/images/gestures.png" in referencedImages)
            assertTrue("Should embed architecture diagram", "OEBPS/images/architecture.png" in referencedImages)
        }
    }

    @Test
    fun seedsChineseGuideOnFreshInstallInChineseLocale() = runTest {
        var seeded = false
        val importedAssets = mutableListOf<String>()

        val seeder = StarterBookSeeder(
            isSeeded = { seeded },
            markSeeded = { seeded = true },
            countBooks = { 0 },
            importAsset = { path, _ ->
                importedAssets.add(path)
                BookImporter.SingleImportResult.Imported(42L)
            },
            localeProvider = { Locale.SIMPLIFIED_CHINESE }
        )

        assertEquals(StarterSeedingStatus.Running, seeder.seedingStatus.value)
        val bookId = seeder.seedIfNeeded()
        assertEquals(42L, bookId)
        assertTrue(seeded)
        assertEquals(listOf(StarterBookSeeder.ASSET_PATH_ZH), importedAssets)
        assertEquals(StarterSeedingStatus.Seeded(42L), seeder.seedingStatus.value)

        seeder.acknowledgeSeededBookObserved()
        assertEquals(StarterSeedingStatus.Completed, seeder.seedingStatus.value)
    }

    @Test
    fun seedsEnglishGuideOnFreshInstallInNonChineseLocale() = runTest {
        var seeded = false
        val importedAssets = mutableListOf<String>()

        val seeder = StarterBookSeeder(
            isSeeded = { seeded },
            markSeeded = { seeded = true },
            countBooks = { 0 },
            importAsset = { path, _ ->
                importedAssets.add(path)
                BookImporter.SingleImportResult.Imported(7L)
            },
            localeProvider = { Locale.US }
        )

        val bookId = seeder.seedIfNeeded()
        assertEquals(7L, bookId)
        assertTrue(seeded)
        assertEquals(listOf(StarterBookSeeder.ASSET_PATH_EN), importedAssets)
    }

    @Test
    fun doesNotReSeedAfterUserDeletesGuideBook() = runTest {
        var importCalls = 0
        val seeder = StarterBookSeeder(
            isSeeded = { true },
            markSeeded = {},
            countBooks = { 0 },
            importAsset = { _, _ ->
                importCalls++
                BookImporter.SingleImportResult.Imported(99L)
            },
            localeProvider = { Locale.SIMPLIFIED_CHINESE }
        )

        assertNull(seeder.seedIfNeeded())
        assertEquals(0, importCalls)
        assertEquals(StarterSeedingStatus.Completed, seeder.seedingStatus.value)
    }

    @Test
    fun skipsSeedingForExistingUserWithBooksAndMarksSeeded() = runTest {
        var seeded = false
        var importCalls = 0
        val seeder = StarterBookSeeder(
            isSeeded = { seeded },
            markSeeded = { seeded = true },
            countBooks = { 3 },
            importAsset = { _, _ ->
                importCalls++
                BookImporter.SingleImportResult.Imported(10L)
            },
            localeProvider = { Locale.SIMPLIFIED_CHINESE }
        )

        assertNull(seeder.seedIfNeeded())
        assertTrue("Existing non-empty library should be marked seeded", seeded)
        assertEquals(0, importCalls)
        assertEquals(StarterSeedingStatus.Completed, seeder.seedingStatus.value)
    }

    @Test
    fun doesNotMarkSeededWhenImportFailsButCompletesStatus() = runTest {
        var seeded = false
        val seeder = StarterBookSeeder(
            isSeeded = { seeded },
            markSeeded = { seeded = true },
            countBooks = { 0 },
            importAsset = { _, _ -> BookImporter.SingleImportResult.UnsupportedOrFailed },
            localeProvider = { Locale.US }
        )

        assertNull(seeder.seedIfNeeded())
        assertFalse("Failed import should not permanently mark seeded", seeded)
        assertEquals(StarterSeedingStatus.Completed, seeder.seedingStatus.value)
    }

    @Test
    fun ensureGuideBookAvailableRestoresDeletedBookAndReusesExistingDuplicate() = runTest {
        var seeded = true
        var bookPresent = false
        var nextId = 100L
        var existingId = 0L

        val seeder = StarterBookSeeder(
            isSeeded = { seeded },
            markSeeded = { seeded = true },
            countBooks = { if (bookPresent) 1 else 0 },
            importAsset = { _, _ ->
                if (!bookPresent) {
                    bookPresent = true
                    existingId = nextId++
                    BookImporter.SingleImportResult.Imported(existingId)
                } else {
                    BookImporter.SingleImportResult.Duplicate(existingId)
                }
            },
            localeProvider = { Locale.SIMPLIFIED_CHINESE }
        )

        // First call restores the deleted guide
        val restoredId = seeder.ensureGuideBookAvailable()
        assertEquals(100L, restoredId)

        // Second call finds existing copy via hash deduplication without creating a second book
        val reopenedId = seeder.ensureGuideBookAvailable()
        assertEquals(100L, reopenedId)
    }

    @Test
    fun concurrentSeedIfNeededCallsOnlyImportOnce() = runTest {
        var seeded = false
        val importCount = AtomicInteger(0)

        val seeder = StarterBookSeeder(
            isSeeded = { seeded },
            markSeeded = { seeded = true },
            countBooks = { 0 },
            importAsset = { _, _ ->
                delay(20)
                val count = importCount.incrementAndGet()
                BookImporter.SingleImportResult.Imported(count.toLong())
            },
            localeProvider = { Locale.US }
        )

        val results = listOf(
            async { seeder.seedIfNeeded() },
            async { seeder.seedIfNeeded() },
            async { seeder.seedIfNeeded() }
        ).awaitAll()

        assertEquals(1, importCount.get())
        assertEquals(listOf(1L), results.filterNotNull())
    }
}
