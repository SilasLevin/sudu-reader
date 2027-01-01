package com.sudu.reader.core.plugin.external

import android.content.ContextWrapper
import androidx.compose.ui.graphics.Color
import com.sudu.reader.core.engine.epub.EpubFormatProvider
import com.sudu.reader.core.engine.txt.TxtFormatProvider
import com.sudu.reader.core.plugin.ExternalPluginBootInput
import com.sudu.reader.core.plugin.PluginHost
import com.sudu.reader.core.plugin.PluginRuntimeState
import com.sudu.reader.core.plugin.PluginSourceKind
import com.sudu.reader.core.ui.theme.CoreReaderThemes
import com.sudu.reader.pluginapi.HostAbi
import com.sudu.reader.pluginapi.PluginCategory
import com.sudu.reader.pluginapi.PluginContext
import com.sudu.reader.pluginapi.PluginMetadata
import com.sudu.reader.pluginapi.PluginStorage
import com.sudu.reader.pluginapi.ReaderThemePalette
import com.sudu.reader.pluginapi.SuDuPlugin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.KeyPair
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ExternalPluginRuntimeTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class NoopStorage : PluginStorage {
        override fun observeScope(scope: String): Flow<Map<String, String>> = emptyFlow()
        override suspend fun get(key: String, scope: String): String? = null
        override suspend fun getAll(scope: String): Map<String, String> = emptyMap()
        override suspend fun put(key: String, value: String, scope: String) = Unit
        override suspend fun delete(key: String, scope: String) = Unit
        override suspend fun clearScope(scope: String) = Unit
    }

    private class InMemoryCrashGuardStore : CrashGuardStore {
        private val ints = mutableMapOf<String, Int>()
        private val bools = mutableMapOf<String, Boolean>()
        override fun getInt(key: String, defaultValue: Int): Int = ints[key] ?: defaultValue
        override fun getBoolean(key: String, defaultValue: Boolean): Boolean = bools[key] ?: defaultValue
        override fun putInt(key: String, value: Int) { ints[key] = value }
        override fun putBoolean(key: String, value: Boolean) { bools[key] = value }
    }

    private fun sampleManifest(
        id: String = "alice.eink-theme",
        version: String = "1.0.0",
        versionCode: Int = 1,
        entryClass: String = "com.alice.eink.EinkPlugin",
        pluginApiVersion: Int = HostAbi.PLUGIN_API_VERSION,
        targetComposeAbi: String = HostAbi.COMPOSE_ABI
    ) = ExternalPluginManifest(
        id = id,
        name = "E-Ink Theme",
        summary = "High contrast crisp theme",
        version = version,
        versionCode = versionCode,
        author = "Alice",
        category = PluginCategory.APPEARANCE,
        capabilities = listOf("Theme"),
        entryClass = entryClass,
        pluginApiVersion = pluginApiVersion,
        targetComposeAbi = targetComposeAbi,
        locales = mapOf(
            "zh" to LocalizedPluginStrings(
                name = "墨水屏主题",
                summary = "极简高对比黑白主题",
                capabilities = listOf("阅读主题")
            )
        )
    )

    private fun buildPluginArchive(
        fileName: String,
        manifest: ExternalPluginManifest = sampleManifest(),
        dexBytes: ByteArray = byteArrayOf(0x64, 0x65, 0x78, 0x0A, 0x30, 0x33, 0x35, 0x00),
        extraEntries: Map<String, ByteArray> = emptyMap(),
        keyPair: KeyPair? = null,
        tamperAfterSign: Pair<String, ByteArray>? = null
    ): File {
        val entries = linkedMapOf<String, ByteArray>()
        entries[PluginSignatureVerifier.MANIFEST_ENTRY] = manifest.toJson().toByteArray(Charsets.UTF_8)
        entries[PluginSignatureVerifier.MAIN_DEX_ENTRY] = dexBytes
        entries.putAll(extraEntries)

        if (keyPair != null) {
            val digestManifest = PluginSignatureVerifier.buildCanonicalDigestManifest(entries)
            val signature = PluginSignatureVerifier.signDigestManifest(digestManifest, keyPair.private)
            entries[PluginSignatureVerifier.DIGEST_MANIFEST_ENTRY] = digestManifest
            entries[PluginSignatureVerifier.PUBLIC_KEY_ENTRY] =
                PluginSignatureVerifier.encodePublicKeyPem(keyPair.public)
            entries[PluginSignatureVerifier.SIGNATURE_ENTRY] = signature
        }

        if (tamperAfterSign != null) {
            entries[tamperAfterSign.first] = tamperAfterSign.second
        }

        val outFile = tempFolder.newFile(fileName)
        ZipOutputStream(outFile.outputStream().buffered()).use { zos ->
            for ((path, content) in entries) {
                zos.putNextEntry(ZipEntry(path))
                zos.write(content)
                zos.closeEntry()
            }
        }
        return outFile
    }

    @Test
    fun minimalJsonRoundTripsNestedStructuresAndEscapes() {
        val manifest = sampleManifest()
        val raw = manifest.toJson()
        val parsed = ExternalPluginManifest.parse(raw).getOrThrow()
        assertEquals(manifest, parsed)

        val zhMeta = parsed.toPluginMetadata(Locale.SIMPLIFIED_CHINESE)
        assertEquals("墨水屏主题", zhMeta.name)
        assertEquals(listOf("阅读主题"), zhMeta.capabilities)

        val enMeta = parsed.toPluginMetadata(Locale.US)
        assertEquals("E-Ink Theme", enMeta.name)
    }

    @Test
    fun manifestRejectsInvalidIdsAndForbiddenEntryClasses() {
        val badId = sampleManifest(id = "Bad ID!").toJson()
        assertTrue(ExternalPluginManifest.parse(badId).isFailure)

        val forbiddenEntry = sampleManifest(entryClass = "com.sudu.reader.core.HackPlugin").toJson()
        assertTrue(ExternalPluginManifest.parse(forbiddenEntry).isFailure)

        val incompatibleApi = sampleManifest(pluginApiVersion = HostAbi.PLUGIN_API_VERSION + 1)
        assertTrue(incompatibleApi.checkCompatibility() is AbiCompatibility.IncompatibleApiVersion)

        val composeMismatch = sampleManifest(targetComposeAbi = "kotlin-2.1.0-compose-2025.01.00")
        assertTrue(composeMismatch.checkCompatibility() is AbiCompatibility.ComposeAbiWarning)
        assertTrue(composeMismatch.checkCompatibility().isLoadable)
    }

    @Test
    fun signatureVerifierHandlesUnsignedValidAndTamperedArchives() {
        val keyPair = PluginSignatureVerifier.generateEcKeyPair()
        val baseEntries = linkedMapOf(
            "manifest.json" to sampleManifest().toJson().toByteArray(Charsets.UTF_8),
            "classes.dex" to "fake-dex".toByteArray(),
            "assets/rules.txt" to "rule=1".toByteArray()
        )

        assertEquals(SignatureStatus.Unsigned, PluginSignatureVerifier.verifyEntries(baseEntries))

        val digestManifest = PluginSignatureVerifier.buildCanonicalDigestManifest(baseEntries)
        val signedEntries = LinkedHashMap(baseEntries).apply {
            put(PluginSignatureVerifier.DIGEST_MANIFEST_ENTRY, digestManifest)
            put(PluginSignatureVerifier.PUBLIC_KEY_ENTRY, PluginSignatureVerifier.encodePublicKeyPem(keyPair.public))
            put(PluginSignatureVerifier.SIGNATURE_ENTRY, PluginSignatureVerifier.signDigestManifest(digestManifest, keyPair.private))
        }

        val verified = PluginSignatureVerifier.verifyEntries(signedEntries)
        assertTrue(verified is SignatureStatus.Verified)

        // Tamper payload bytes -> invalid
        val tampered = LinkedHashMap(signedEntries).apply {
            put("classes.dex", "evil-dex".toByteArray())
        }
        assertTrue(PluginSignatureVerifier.verifyEntries(tampered) is SignatureStatus.Invalid)

        // Inject extra unsigned file -> invalid
        val extraFile = LinkedHashMap(signedEntries).apply {
            put("assets/injected.txt", "surprise".toByteArray())
        }
        assertTrue(PluginSignatureVerifier.verifyEntries(extraFile) is SignatureStatus.Invalid)
    }

    @Test
    fun installerEnforcesTofuReservedIdsZipSlipAndReadOnlyDex() = runTest {
        val rootDir = tempFolder.newFolder("external_plugins")
        val registry = ExternalPluginRegistry(rootDir)
        val installer = ExternalPluginInstaller(registry)
        val reservedBuiltIns = setOf("comic-viewer", "vertical-scroll", "bookmarks", "in-book-search")

        // 1. Reserved built-in ID is rejected
        val reservedPkg = buildPluginArchive("reserved.suduplugin", manifest = sampleManifest(id = "bookmarks"))
        val reservedRes = installer.inspectFile(reservedPkg, reservedBuiltIns)
        assertTrue(reservedRes is PackageInspectionResult.Rejected)
        assertEquals(
            ImportRejectionReason.RESERVED_BUILTIN_ID,
            (reservedRes as PackageInspectionResult.Rejected).reason
        )

        // 2. Zip-Slip is rejected
        val zipSlipFile = tempFolder.newFile("zipslip.suduplugin")
        ZipOutputStream(zipSlipFile.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("../evil.dex"))
            zos.write("boom".toByteArray())
            zos.closeEntry()
        }
        val zipSlipRes = installer.inspectFile(zipSlipFile, reservedBuiltIns)
        assertTrue(zipSlipRes is PackageInspectionResult.Rejected)
        assertEquals(
            ImportRejectionReason.SECURITY_VIOLATION,
            (zipSlipRes as PackageInspectionResult.Rejected).reason
        )

        // 3. Valid signed v1 installs cleanly with read-only DEX and assets
        val aliceKey = PluginSignatureVerifier.generateEcKeyPair()
        val v1Pkg = buildPluginArchive(
            fileName = "alice_v1.suduplugin",
            manifest = sampleManifest(version = "1.0.0", versionCode = 1),
            extraEntries = mapOf("assets/palettes/eink.json" to """{"bg":"#FFFFFF"}""".toByteArray()),
            keyPair = aliceKey
        )
        val v1Inspect = installer.inspectFile(v1Pkg, reservedBuiltIns) as PackageInspectionResult.ReadyToInstall
        assertTrue(v1Inspect.tofuDecision is TofuDecision.AllowedNewSigned)
        val v1Record = installer.commitInstall(v1Inspect, deleteStagedFile = false).getOrThrow()

        val installedDex = v1Record.resolveDexFiles(rootDir).single()
        assertTrue(installedDex.exists())
        assertFalse("DEX file must be read-only for Android 14+ compliance", installedDex.canWrite())

        // Asset context reads asset and blocks path traversal
        val assetCtx = AssetBackedPluginContext(ContextWrapper(null), NoopStorage(), v1Record.resolveAssetsDir(rootDir))
        assertEquals(listOf("palettes/eink.json"), assetCtx.listAssets())
        assertEquals("""{"bg":"#FFFFFF"}""", assetCtx.openAsset("palettes/eink.json")?.use { it.reader().readText() })
        assertNull(assetCtx.openAsset("../classes.dex"))

        // 4. TOFU rejects update signed by a different key (Bob)
        val bobKey = PluginSignatureVerifier.generateEcKeyPair()
        val bobPkg = buildPluginArchive(
            fileName = "bob_spoof.suduplugin",
            manifest = sampleManifest(version = "2.0.0", versionCode = 2),
            keyPair = bobKey
        )
        val bobRes = installer.inspectFile(bobPkg, reservedBuiltIns)
        assertTrue(bobRes is PackageInspectionResult.Rejected)
        assertEquals(
            ImportRejectionReason.TOFU_SIGNER_MISMATCH,
            (bobRes as PackageInspectionResult.Rejected).reason
        )

        // 5. TOFU rejects unsigned update over signed install
        val unsignedPkg = buildPluginArchive(
            fileName = "unsigned_v2.suduplugin",
            manifest = sampleManifest(version = "2.0.0", versionCode = 2),
            keyPair = null
        )
        val unsignedRes = installer.inspectFile(unsignedPkg, reservedBuiltIns)
        assertTrue(unsignedRes is PackageInspectionResult.Rejected)
        assertEquals(
            ImportRejectionReason.TOFU_SIGNER_MISMATCH,
            (unsignedRes as PackageInspectionResult.Rejected).reason
        )

        // 6. Same signer (Alice) v2 succeeds and orphan pruning cleans v1 dir
        val aliceV2Pkg = buildPluginArchive(
            fileName = "alice_v2.suduplugin",
            manifest = sampleManifest(version = "2.0.0", versionCode = 2),
            dexBytes = byteArrayOf(0x64, 0x65, 0x78, 0x0A, 0x30, 0x33, 0x39, 0x00),
            keyPair = aliceKey
        )
        val v2Inspect = installer.inspectFile(aliceV2Pkg, reservedBuiltIns) as PackageInspectionResult.ReadyToInstall
        assertTrue(v2Inspect.tofuDecision is TofuDecision.AllowedUpdateSameSigner)
        val v2Record = installer.commitInstall(v2Inspect, deleteStagedFile = false).getOrThrow()

        assertTrue(v1Record.resolveInstallDir(rootDir).exists())
        assertTrue(v2Record.resolveInstallDir(rootDir).exists())

        // Simulate OAT dirs for both v1 (orphaned) and v2 (active)
        val oatRoot = tempFolder.newFolder("external_plugin_oat")
        val v1Oat = File(oatRoot, "${v1Record.manifest.id}_${v1Record.packageSha256.take(12)}").apply { mkdirs() }
        val v2Oat = File(oatRoot, "${v2Record.manifest.id}_${v2Record.packageSha256.take(12)}").apply { mkdirs() }

        registry.pruneOrphanedDirectories(optimizedDexDir = oatRoot)
        assertFalse("Old v1 dir should be pruned on next boot", v1Record.resolveInstallDir(rootDir).exists())
        assertTrue(v2Record.resolveInstallDir(rootDir).exists())
        assertFalse("Old v1 OAT cache dir should be pruned on next boot", v1Oat.exists())
        assertTrue("Active v2 OAT cache dir must be preserved", v2Oat.exists())

        // 7. Uninstall removes registry record
        assertTrue(installer.uninstall(v2Record.manifest.id, clearPluginData = false, pluginKvDao = null, deleteFilesNow = true))
        assertNull(registry.findById(v2Record.manifest.id))
    }

    @Test
    fun coreBlockingClassLoaderPermitsPluginApiAndBlocksHostInternals() {
        val loader = CoreBlockingClassLoader(this::class.java.classLoader!!)

        val allowed = loader.loadClass("com.sudu.reader.pluginapi.SuDuPlugin")
        assertEquals(SuDuPlugin::class.java, allowed)

        for (blockedName in listOf(
            "com.sudu.reader.core.plugin.PluginHost",
            "com.sudu.reader.plugins.PluginCatalog",
            "com.sudu.reader.MainActivity"
        )) {
            try {
                loader.loadClass(blockedName)
                fail("Expected ClassNotFoundException for blocked class $blockedName")
            } catch (_: ClassNotFoundException) {
                // expected
            }
        }
    }

    @Test
    fun bootCrashGuardEntersSafeModeAfterConsecutiveStartupCrashes() {
        val store = InMemoryCrashGuardStore()
        val guard = BootCrashGuard(store, maxConsecutiveCrashes = 2)

        // Boot 1 crashes before markBootStable
        assertFalse(guard.beginBoot(hasEnabledExternalPlugins = true))
        // Boot 2 crashes before markBootStable
        assertFalse(guard.beginBoot(hasEnabledExternalPlugins = true))
        // Boot 3 triggers Safe Mode automatically
        assertTrue(guard.beginBoot(hasEnabledExternalPlugins = true))
        assertTrue(guard.isSafeModeActive)

        // User clears Safe Mode -> next boot runs normally and stabilizes
        guard.clearSafeMode()
        assertFalse(guard.beginBoot(hasEnabledExternalPlugins = true))
        guard.markBootStable()
        assertFalse(guard.beginBoot(hasEnabledExternalPlugins = true))
    }

    @Test
    fun pluginHostIsolatesBrokenExternalPluginAndRespectsSafeMode() {
        val goodRecord = InstalledExternalPlugin(
            manifest = sampleManifest(id = "alice.good-theme"),
            packageSha256 = "aaaa1111bbbb2222",
            installRelativeDir = "alice.good-theme/aaaa1111",
            dexFileNames = listOf("classes.dex"),
            signerFingerprint = null,
            installedAtEpochMs = 1L
        )
        val brokenRecord = InstalledExternalPlugin(
            manifest = sampleManifest(id = "bob.broken"),
            packageSha256 = "cccc3333dddd4444",
            installRelativeDir = "bob.broken/cccc3333",
            dexFileNames = listOf("classes.dex"),
            signerFingerprint = null,
            installedAtEpochMs = 2L
        )

        val goodPlugin = object : SuDuPlugin {
            override val metadata = goodRecord.manifest.toPluginMetadata()
            override fun readerThemes() = listOf(
                ReaderThemePalette(
                    id = "ext_eink",
                    displayName = "E-Ink",
                    background = Color.White,
                    text = Color.Black,
                    secondaryText = Color.DarkGray,
                    divider = Color.LightGray,
                    accent = Color.Black,
                    overlaySurface = Color.White,
                    isDark = false
                )
            )
        }
        val crashingPlugin = object : SuDuPlugin {
            override val metadata = brokenRecord.manifest.toPluginMetadata()
            override fun onInitialize(context: PluginContext) {
                throw IllegalStateException("Boom during init")
            }
        }

        val host = PluginHost(
            appContext = ContextWrapper(null),
            catalog = emptyList(),
            enabledPluginIds = setOf(goodRecord.manifest.id, brokenRecord.manifest.id),
            coreFormats = listOf(EpubFormatProvider, TxtFormatProvider),
            coreThemes = CoreReaderThemes.all,
            storageFactory = { NoopStorage() },
            externalInputs = listOf(
                ExternalPluginBootInput(
                    record = goodRecord,
                    outcome = ExternalPluginLoadOutcome.Loaded(
                        record = goodRecord,
                        plugin = goodPlugin,
                        assetsDir = tempFolder.newFolder("good_assets"),
                        compatibility = AbiCompatibility.Compatible
                    )
                ),
                ExternalPluginBootInput(
                    record = brokenRecord,
                    outcome = ExternalPluginLoadOutcome.Loaded(
                        record = brokenRecord,
                        plugin = crashingPlugin,
                        assetsDir = tempFolder.newFolder("broken_assets"),
                        compatibility = AbiCompatibility.Compatible
                    )
                )
            )
        )

        assertTrue(goodRecord.manifest.id in host.activePluginIds)
        assertFalse(brokenRecord.manifest.id in host.activePluginIds)
        assertEquals("ext_eink", host.themeRegistry.resolve("ext_eink").id)

        val brokenEntry = host.allEntries.first { it.id == brokenRecord.manifest.id }
        assertEquals(PluginSourceKind.EXTERNAL, brokenEntry.source)
        assertEquals(PluginRuntimeState.LOAD_FAILED, brokenEntry.runtimeState)
        assertNotNull(brokenEntry.errorMessage)
        assertTrue(brokenEntry.errorMessage!!.contains("Boom during init"))

        // Safe Mode skips external plugins cleanly
        val safeHost = PluginHost(
            appContext = ContextWrapper(null),
            catalog = emptyList(),
            enabledPluginIds = setOf(goodRecord.manifest.id),
            coreFormats = listOf(EpubFormatProvider, TxtFormatProvider),
            coreThemes = CoreReaderThemes.all,
            storageFactory = { NoopStorage() },
            externalInputs = listOf(
                ExternalPluginBootInput(record = goodRecord, skippedForSafeMode = true)
            ),
            isSafeMode = true
        )
        assertTrue(safeHost.isSafeMode)
        assertTrue(safeHost.activePluginIds.isEmpty())
        assertEquals(
            PluginRuntimeState.SAFE_MODE_SKIPPED,
            safeHost.allEntries.single().runtimeState
        )
    }

    @Test
    fun endToEndTemplateSignedAndUnsignedPackagesVerifyWithHostInstaller() = runTest {
        val templateOutDir = File("../plugin-sdk-template/build/outputs/suduplugin")
        val signedPkg = File(templateOutDir, "example.eink-theme-1.0.0-signed.suduplugin")
        val unsignedPkg = File(templateOutDir, "example.eink-theme-1.0.0.suduplugin")
        if (!signedPkg.exists() || !unsignedPkg.exists()) {
            return@runTest
        }

        val rootDir = tempFolder.newFolder("e2e_external_plugins")
        val registry = ExternalPluginRegistry(rootDir)
        val installer = ExternalPluginInstaller(registry)
        val reservedBuiltIns = setOf("comic-viewer", "vertical-scroll", "bookmarks", "in-book-search")

        // 1. Inspect and install the REAL d8-compiled, ECDSA-signed .suduplugin from plugin-sdk-template
        val inspectSigned = installer.inspectFile(signedPkg, reservedBuiltIns)
        assertTrue("Expected ReadyToInstall, got $inspectSigned", inspectSigned is PackageInspectionResult.ReadyToInstall)
        val ready = inspectSigned as PackageInspectionResult.ReadyToInstall
        assertEquals("example.eink-theme", ready.manifest.id)
        assertEquals("com.example.sudu.eink.EinkThemeSamplePlugin", ready.manifest.entryClass)
        assertEquals(AbiCompatibility.Compatible, ready.abiCompatibility)
        assertTrue("Expected Verified ECDSA signature", ready.signatureStatus is SignatureStatus.Verified)
        assertTrue(ready.tofuDecision is TofuDecision.AllowedNewSigned)
        assertEquals(1, ready.assetCount)

        val installed = installer.commitInstall(ready, deleteStagedFile = false).getOrThrow()
        val dexFile = installed.resolveDexFiles(rootDir).single()
        assertTrue(dexFile.exists())
        assertFalse("Installed classes.dex must be read-only", dexFile.canWrite())
        // Verify authentic Android DEX magic header ("dex\n")
        val magic = dexFile.inputStream().use { input -> ByteArray(4).also { input.read(it) } }
        assertEquals("dex\n", String(magic, Charsets.US_ASCII))

        // Verify packaged asset is readable via AssetBackedPluginContext
        val assetCtx = AssetBackedPluginContext(ContextWrapper(null), NoopStorage(), installed.resolveAssetsDir(rootDir))
        val rulesText = assetCtx.openAsset("cleanup_rules.txt")?.use { it.reader(Charsets.UTF_8).readText() }
        assertNotNull(rulesText)
        assertTrue(rulesText!!.contains("求月票"))

        // 2. Verify TOFU blocks replacing the signed install with the unsigned package of the same ID
        val unsignedOverwrite = installer.inspectFile(unsignedPkg, reservedBuiltIns)
        assertTrue(unsignedOverwrite is PackageInspectionResult.Rejected)
        assertEquals(
            ImportRejectionReason.TOFU_SIGNER_MISMATCH,
            (unsignedOverwrite as PackageInspectionResult.Rejected).reason
        )
    }
}
