package com.sudu.reader.core.plugin.external

import com.sudu.reader.core.data.db.dao.PluginKvDao
import com.sudu.reader.pluginapi.HostAbi
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

enum class ImportRejectionReason {
    INVALID_ARCHIVE,
    SECURITY_VIOLATION,
    INVALID_MANIFEST,
    RESERVED_BUILTIN_ID,
    INCOMPATIBLE_API_VERSION,
    INVALID_SIGNATURE,
    TOFU_SIGNER_MISMATCH
}

sealed class PackageInspectionResult {
    data class ReadyToInstall(
        val manifest: ExternalPluginManifest,
        val packageSha256: String,
        val signatureStatus: SignatureStatus,
        val abiCompatibility: AbiCompatibility,
        val tofuDecision: TofuDecision,
        val existingRecord: InstalledExternalPlugin?,
        val dexEntryNames: List<String>,
        val assetCount: Int,
        val stagedFile: File
    ) : PackageInspectionResult()

    data class Rejected(
        val reason: ImportRejectionReason,
        val detail: String
    ) : PackageInspectionResult()
}

/**
 * Validates, stages, installs (read-only for Android 14+ compliance), and uninstalls `.suduplugin` archives.
 */
class ExternalPluginInstaller(
    val registry: ExternalPluginRegistry,
    private val hostApiVersion: Int = HostAbi.PLUGIN_API_VERSION,
    private val hostComposeAbi: String = HostAbi.COMPOSE_ABI
) {
    private val stagingDir: File
        get() = File(registry.pluginsRootDir, "staging")

    /**
     * Copies an arbitrary [InputStream] (e.g. from Android SAF or ACTION_VIEW) to a staged file
     * with a compressed-size guard, then validates the package.
     */
    fun inspectStream(
        inputStream: InputStream,
        reservedBuiltInIds: Set<String>
    ): PackageInspectionResult {
        stagingDir.mkdirs()
        val stagedFile = File(stagingDir, "stage_${System.nanoTime()}.suduplugin")
        val copyResult = runCatching {
            var totalCopied = 0L
            stagedFile.outputStream().use { out ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val read = inputStream.read(buf)
                    if (read <= 0) break
                    totalCopied += read
                    if (totalCopied > MAX_COMPRESSED_BYTES) {
                        throw SecurityException("Plugin archive exceeds ${MAX_COMPRESSED_BYTES / (1024 * 1024)} MB limit")
                    }
                    out.write(buf, 0, read)
                }
            }
            if (totalCopied == 0L) {
                throw IllegalArgumentException("Empty plugin file")
            }
        }
        if (copyResult.isFailure) {
            stagedFile.delete()
            val ex = copyResult.exceptionOrNull()
            val reason = if (ex is SecurityException) {
                ImportRejectionReason.SECURITY_VIOLATION
            } else {
                ImportRejectionReason.INVALID_ARCHIVE
            }
            return PackageInspectionResult.Rejected(reason, ex?.message ?: "Failed to read plugin file")
        }

        val inspection = inspectFile(stagedFile, reservedBuiltInIds)
        if (inspection is PackageInspectionResult.Rejected) {
            stagedFile.delete()
        }
        return inspection
    }

    /**
     * Validates a `.suduplugin` file on disk without modifying the installed registry.
     */
    fun inspectFile(
        packageFile: File,
        reservedBuiltInIds: Set<String>
    ): PackageInspectionResult {
        if (!packageFile.exists() || !packageFile.isFile || packageFile.length() == 0L) {
            return PackageInspectionResult.Rejected(
                ImportRejectionReason.INVALID_ARCHIVE,
                "Plugin file does not exist or is empty"
            )
        }
        if (packageFile.length() > MAX_COMPRESSED_BYTES) {
            return PackageInspectionResult.Rejected(
                ImportRejectionReason.SECURITY_VIOLATION,
                "Plugin archive exceeds ${MAX_COMPRESSED_BYTES / (1024 * 1024)} MB limit"
            )
        }

        val packageSha256 = runCatching { sha256File(packageFile) }
            .getOrElse {
                return PackageInspectionResult.Rejected(
                    ImportRejectionReason.INVALID_ARCHIVE,
                    "Failed to hash archive: ${it.message}"
                )
            }

        val entries = when (val readOutcome = readAndValidateZipEntries(packageFile)) {
            is ZipReadOutcome.Success -> readOutcome.entries
            is ZipReadOutcome.Failure -> {
                return PackageInspectionResult.Rejected(readOutcome.reason, readOutcome.detail)
            }
        }

        val manifestBytes = entries[PluginSignatureVerifier.MANIFEST_ENTRY]
            ?: return PackageInspectionResult.Rejected(
                ImportRejectionReason.INVALID_MANIFEST,
                "Missing required manifest.json in archive"
            )

        val dexNames = entries.keys
            .filter { DEX_ENTRY_REGEX.matches(it) }
            .sortedWith(DEX_NAME_COMPARATOR)
        if (PluginSignatureVerifier.MAIN_DEX_ENTRY !in dexNames) {
            return PackageInspectionResult.Rejected(
                ImportRejectionReason.INVALID_ARCHIVE,
                "Missing required classes.dex in archive"
            )
        }

        val manifest = ExternalPluginManifest.parse(manifestBytes.toString(Charsets.UTF_8))
            .getOrElse {
                return PackageInspectionResult.Rejected(
                    ImportRejectionReason.INVALID_MANIFEST,
                    it.message ?: "Invalid manifest.json"
                )
            }

        if (manifest.id in reservedBuiltInIds) {
            return PackageInspectionResult.Rejected(
                ImportRejectionReason.RESERVED_BUILTIN_ID,
                "Plugin ID '${manifest.id}' is reserved by a built-in SuDu plugin"
            )
        }

        val abiCompatibility = manifest.checkCompatibility(
            hostApiVersion = hostApiVersion,
            hostComposeAbi = hostComposeAbi
        )
        if (abiCompatibility is AbiCompatibility.IncompatibleApiVersion) {
            return PackageInspectionResult.Rejected(
                ImportRejectionReason.INCOMPATIBLE_API_VERSION,
                "Plugin requires API v${abiCompatibility.pluginApiVersion}, " +
                    "but this SuDu build supports API v${abiCompatibility.hostApiVersion}"
            )
        }

        val signatureStatus = PluginSignatureVerifier.verifyEntries(entries)
        if (signatureStatus is SignatureStatus.Invalid) {
            return PackageInspectionResult.Rejected(
                ImportRejectionReason.INVALID_SIGNATURE,
                signatureStatus.reason
            )
        }

        val existing = registry.findById(manifest.id)
        val tofuDecision = PluginSignatureVerifier.evaluateTofu(
            existing = existing,
            incomingSignature = signatureStatus,
            incomingVersionCode = manifest.versionCode
        )
        if (tofuDecision is TofuDecision.RejectedSignerMismatch) {
            val existingShort = PluginSignatureVerifier.formatShortFingerprint(tofuDecision.existingFingerprint)
            val incomingShort = tofuDecision.incomingFingerprint
                ?.let { PluginSignatureVerifier.formatShortFingerprint(it) }
                ?: "UNSIGNED"
            return PackageInspectionResult.Rejected(
                ImportRejectionReason.TOFU_SIGNER_MISMATCH,
                "Signer key mismatch for '${manifest.id}' (installed=$existingShort, incoming=$incomingShort). " +
                    "Uninstall the existing plugin first if you intend to replace it with a different author's build."
            )
        }

        val assetCount = entries.keys.count { it.startsWith(ASSETS_PREFIX) && it.length > ASSETS_PREFIX.length }

        return PackageInspectionResult.ReadyToInstall(
            manifest = manifest,
            packageSha256 = packageSha256,
            signatureStatus = signatureStatus,
            abiCompatibility = abiCompatibility,
            tofuDecision = tofuDecision,
            existingRecord = existing,
            dexEntryNames = dexNames,
            assetCount = assetCount,
            stagedFile = packageFile
        )
    }

    /**
     * Commits an inspected package into an immutable content-addressed directory and marks DEX files read-only
     * for Android 14+ (`targetSdk = 35`) compliance.
     */
    fun commitInstall(
        inspection: PackageInspectionResult.ReadyToInstall,
        deleteStagedFile: Boolean = true
    ): Result<InstalledExternalPlugin> = runCatching {
        val entries = when (val readOutcome = readAndValidateZipEntries(inspection.stagedFile)) {
            is ZipReadOutcome.Success -> readOutcome.entries
            is ZipReadOutcome.Failure -> throw IllegalStateException(readOutcome.detail)
        }

        val shortHash = inspection.packageSha256.take(16)
        val relativeDir = "${inspection.manifest.id}/$shortHash"
        val targetDir = File(registry.pluginsRootDir, relativeDir)

        // If reinstalling the exact same content hash, recreate cleanly only if not already intact;
        // if an identical read-only install exists, reuse it safely (avoids touching live mapped DEX).
        val alreadyIntact = targetDir.exists() && inspection.dexEntryNames.all {
            val f = File(targetDir, it)
            f.exists() && f.length() == entries[it]?.size?.toLong()
        }

        if (!alreadyIntact) {
            if (targetDir.exists()) {
                ExternalPluginRegistry.deleteRecursivelyUnlockingReadOnly(targetDir)
            }
            targetDir.mkdirs()

            // Write manifest.json for diagnostics
            File(targetDir, PluginSignatureVerifier.MANIFEST_ENTRY).apply {
                writeBytes(entries.getValue(PluginSignatureVerifier.MANIFEST_ENTRY))
                setReadOnly()
            }

            // Write DEX files and lock them strictly read-only BEFORE DexClassLoader ever touches them.
            for (dexName in inspection.dexEntryNames) {
                val dexBytes = entries.getValue(dexName)
                val dexFile = File(targetDir, dexName)
                dexFile.writeBytes(dexBytes)
                dexFile.setReadOnly()
            }

            // Extract optional assets/ preserving relative structure safely.
            val assetsDir = File(targetDir, "assets")
            val assetsCanonical = assetsDir.canonicalPath
            for ((path, content) in entries) {
                if (!path.startsWith(ASSETS_PREFIX) || path.length <= ASSETS_PREFIX.length) continue
                val relAsset = path.removePrefix(ASSETS_PREFIX)
                val outFile = File(assetsDir, relAsset)
                val outCanonical = outFile.canonicalPath
                require(outCanonical.startsWith(assetsCanonical + File.separator)) {
                    "Asset path escaped target directory: $path"
                }
                outFile.parentFile?.mkdirs()
                outFile.writeBytes(content)
                outFile.setReadOnly()
            }
        }

        val signerFingerprint = (inspection.signatureStatus as? SignatureStatus.Verified)?.signerFingerprint
        val record = InstalledExternalPlugin(
            manifest = inspection.manifest,
            packageSha256 = inspection.packageSha256,
            installRelativeDir = relativeDir,
            dexFileNames = inspection.dexEntryNames,
            signerFingerprint = signerFingerprint,
            installedAtEpochMs = System.currentTimeMillis()
        )
        registry.upsert(record)

        if (deleteStagedFile && inspection.stagedFile.parentFile?.canonicalPath == stagingDir.canonicalPath) {
            inspection.stagedFile.delete()
        }
        record
    }

    fun discardStaged(inspection: PackageInspectionResult.ReadyToInstall) {
        if (inspection.stagedFile.parentFile?.canonicalPath == stagingDir.canonicalPath) {
            inspection.stagedFile.delete()
        }
    }

    /**
     * Uninstalls an external plugin from the registry and optionally clears its scoped [PluginStorage] data.
     * Note: On-disk DEX directories are deleted immediately if [deleteFilesNow] is true, or deferred to
     * boot-time orphan pruning if the plugin is currently loaded in this process.
     */
    suspend fun uninstall(
        pluginId: String,
        clearPluginData: Boolean,
        pluginKvDao: PluginKvDao?,
        deleteFilesNow: Boolean = false
    ): Boolean {
        val removed = registry.remove(pluginId) ?: return false
        if (clearPluginData) {
            pluginKvDao?.clearPlugin(pluginId)
        }
        if (deleteFilesNow) {
            val dir = removed.resolveInstallDir(registry.pluginsRootDir)
            ExternalPluginRegistry.deleteRecursivelyUnlockingReadOnly(dir)
            val parent = dir.parentFile
            if (parent != null && parent.listFiles().isNullOrEmpty()) {
                parent.setWritable(true)
                parent.delete()
            }
        }
        return true
    }

    private sealed class ZipReadOutcome {
        data class Success(val entries: Map<String, ByteArray>) : ZipReadOutcome()
        data class Failure(val reason: ImportRejectionReason, val detail: String) : ZipReadOutcome()
    }

    private fun readAndValidateZipEntries(zipFile: File): ZipReadOutcome {
        val entries = linkedMapOf<String, ByteArray>()
        var totalUncompressedBytes = 0L
        var entryCount = 0

        return try {
            ZipInputStream(FileInputStream(zipFile).buffered()).use { zis ->
                var entry: ZipEntry? = zis.nextEntry
                while (entry != null) {
                    entryCount++
                    if (entryCount > MAX_ENTRY_COUNT) {
                        return ZipReadOutcome.Failure(
                            ImportRejectionReason.SECURITY_VIOLATION,
                            "Archive contains too many entries (limit $MAX_ENTRY_COUNT)"
                        )
                    }

                    val rawName = entry.name
                    if (!isSafeEntryPath(rawName)) {
                        return ZipReadOutcome.Failure(
                            ImportRejectionReason.SECURITY_VIOLATION,
                            "Unsafe archive entry path: '$rawName'"
                        )
                    }

                    if (!entry.isDirectory) {
                        if (entries.containsKey(rawName)) {
                            return ZipReadOutcome.Failure(
                                ImportRejectionReason.SECURITY_VIOLATION,
                                "Duplicate archive entry detected: '$rawName'"
                            )
                        }

                        val baos = ByteArrayOutputStream()
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val read = zis.read(buf)
                            if (read <= 0) break
                            totalUncompressedBytes += read
                            if (totalUncompressedBytes > MAX_UNCOMPRESSED_BYTES) {
                                return ZipReadOutcome.Failure(
                                    ImportRejectionReason.SECURITY_VIOLATION,
                                    "Uncompressed plugin size exceeds ${MAX_UNCOMPRESSED_BYTES / (1024 * 1024)} MB limit"
                                )
                            }
                            baos.write(buf, 0, read)
                        }
                        entries[rawName] = baos.toByteArray()
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }

            if (entries.isEmpty()) {
                ZipReadOutcome.Failure(
                    ImportRejectionReason.INVALID_ARCHIVE,
                    "File is not a valid ZIP/.suduplugin archive"
                )
            } else {
                ZipReadOutcome.Success(entries)
            }
        } catch (e: Exception) {
            ZipReadOutcome.Failure(
                ImportRejectionReason.INVALID_ARCHIVE,
                "Failed to read archive: ${e.message}"
            )
        }
    }

    private fun sha256File(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        val sb = StringBuilder(64)
        for (b in digest.digest()) {
            sb.append(String.format("%02x", b))
        }
        return sb.toString()
    }

    companion object {
        const val ASSETS_PREFIX = "assets/"
        const val MAX_COMPRESSED_BYTES: Long = 30L * 1024 * 1024
        const val MAX_UNCOMPRESSED_BYTES: Long = 50L * 1024 * 1024
        const val MAX_ENTRY_COUNT: Int = 2048

        private val DEX_ENTRY_REGEX = Regex("^classes([2-9]|[1-9][0-9]*)?\\.dex$")
        private val DEX_NAME_COMPARATOR = Comparator<String> { a, b ->
            dexIndex(a).compareTo(dexIndex(b))
        }

        private fun dexIndex(name: String): Int {
            if (name == PluginSignatureVerifier.MAIN_DEX_ENTRY) return 1
            return name.removePrefix("classes").removeSuffix(".dex").toIntOrNull() ?: Int.MAX_VALUE
        }

        fun isSafeEntryPath(path: String): Boolean {
            if (path.isEmpty()) return false
            if (path.startsWith("/") || path.startsWith("\\")) return false
            if (path.contains('\\') || path.contains('\u0000')) return false
            if (path.length >= 2 && path[1] == ':') return false // Windows drive prefix
            val segments = path.split('/')
            for (seg in segments) {
                if (seg == ".." || seg == ".") return false
            }
            return true
        }
    }
}
