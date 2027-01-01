package com.sudu.reader.core.plugin.external

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * Persisted metadata for an installed external `.suduplugin` package.
 */
data class InstalledExternalPlugin(
    val manifest: ExternalPluginManifest,
    val packageSha256: String,
    val installRelativeDir: String,
    val dexFileNames: List<String>,
    val signerFingerprint: String?,
    val installedAtEpochMs: Long
) {
    val isSigned: Boolean
        get() = !signerFingerprint.isNullOrBlank()

    fun resolveInstallDir(pluginsRootDir: File): File = File(pluginsRootDir, installRelativeDir)

    fun resolveDexFiles(pluginsRootDir: File): List<File> {
        val dir = resolveInstallDir(pluginsRootDir)
        return dexFileNames.map { File(dir, it) }
    }

    fun resolveAssetsDir(pluginsRootDir: File): File =
        File(resolveInstallDir(pluginsRootDir), "assets")

    fun toJsonMap(): Map<String, Any?> = linkedMapOf(
        "manifest" to manifest.toJsonMap(),
        "packageSha256" to packageSha256,
        "installRelativeDir" to installRelativeDir,
        "dexFileNames" to dexFileNames,
        "signerFingerprint" to signerFingerprint,
        "installedAtEpochMs" to installedAtEpochMs
    )

    companion object {
        fun fromJsonMap(map: Map<String, Any?>): InstalledExternalPlugin {
            @Suppress("UNCHECKED_CAST")
            val manifestMap = map["manifest"] as? Map<String, Any?>
                ?: throw IllegalArgumentException("Missing 'manifest' object in registry entry")
            val manifest = ExternalPluginManifest.fromJsonMap(manifestMap)
            val packageSha256 = map["packageSha256"] as? String
                ?: throw IllegalArgumentException("Missing 'packageSha256'")
            val installRelativeDir = map["installRelativeDir"] as? String
                ?: throw IllegalArgumentException("Missing 'installRelativeDir'")
            val dexList = (map["dexFileNames"] as? List<*>)
                ?.mapNotNull { it as? String }
                ?.takeIf { it.isNotEmpty() }
                ?: listOf(PluginSignatureVerifier.MAIN_DEX_ENTRY)
            val signerFingerprint = (map["signerFingerprint"] as? String)?.takeIf { it.isNotBlank() }
            val installedAt = (map["installedAtEpochMs"] as? Number)?.toLong() ?: 0L

            return InstalledExternalPlugin(
                manifest = manifest,
                packageSha256 = packageSha256,
                installRelativeDir = installRelativeDir,
                dexFileNames = dexList,
                signerFingerprint = signerFingerprint,
                installedAtEpochMs = installedAt
            )
        }
    }
}

/**
 * Atomic JSON file registry storing installed external `.suduplugin` records under `filesDir/external_plugins/`.
 * Synchronous reads at `Application.onCreate()` require zero Room schema migrations.
 */
class ExternalPluginRegistry(
    val pluginsRootDir: File
) {
    private val registryFile: File = File(pluginsRootDir, "registry.json")
    private val lock = Any()
    private val _plugins = MutableStateFlow(readFromDiskLocked())

    val plugins: StateFlow<List<InstalledExternalPlugin>> = _plugins.asStateFlow()

    fun getAll(): List<InstalledExternalPlugin> = synchronized(lock) {
        val current = readFromDiskLocked()
        _plugins.value = current
        current
    }

    fun findById(pluginId: String): InstalledExternalPlugin? =
        getAll().firstOrNull { it.manifest.id == pluginId }

    fun upsert(record: InstalledExternalPlugin) {
        synchronized(lock) {
            val current = readFromDiskLocked().filterNot { it.manifest.id == record.manifest.id } + record
            val sorted = current.sortedBy { it.manifest.id }
            writeToDiskLocked(sorted)
            _plugins.value = sorted
        }
    }

    fun remove(pluginId: String): InstalledExternalPlugin? {
        synchronized(lock) {
            val existingList = readFromDiskLocked()
            val removed = existingList.firstOrNull { it.manifest.id == pluginId } ?: return null
            val remaining = existingList.filterNot { it.manifest.id == pluginId }
            writeToDiskLocked(remaining)
            _plugins.value = remaining
            return removed
        }
    }

    /**
     * Deletes version directories (and optional OAT/VDEX cache directories) that are no longer
     * referenced by any installed plugin (e.g. previous versions left behind after upgrade or uninstall).
     * Safe to run once at application startup before any `DexClassLoader` is created.
     */
    fun pruneOrphanedDirectories(optimizedDexDir: File? = null) {
        synchronized(lock) {
            val currentRecords = readFromDiskLocked()

            if (pluginsRootDir.exists()) {
                val activeCanonicalPaths = currentRecords
                    .mapNotNull { runCatching { it.resolveInstallDir(pluginsRootDir).canonicalPath }.getOrNull() }
                    .toSet()

                val children = pluginsRootDir.listFiles().orEmpty()
                for (pluginIdDir in children) {
                    if (!pluginIdDir.isDirectory) continue
                    if (pluginIdDir.name == "staging") {
                        deleteRecursivelyUnlockingReadOnly(pluginIdDir)
                        continue
                    }
                    val versionDirs = pluginIdDir.listFiles().orEmpty()
                    for (versionDir in versionDirs) {
                        val canonical = runCatching { versionDir.canonicalPath }.getOrNull()
                        if (canonical == null || canonical !in activeCanonicalPaths) {
                            deleteRecursivelyUnlockingReadOnly(versionDir)
                        }
                    }
                    if (pluginIdDir.listFiles().isNullOrEmpty()) {
                        pluginIdDir.setWritable(true)
                        pluginIdDir.delete()
                    }
                }
            }

            if (optimizedDexDir != null && optimizedDexDir.exists() && optimizedDexDir.isDirectory) {
                val activeOatDirNames = currentRecords
                    .map { "${it.manifest.id}_${it.packageSha256.take(12)}" }
                    .toSet()
                for (oatChild in optimizedDexDir.listFiles().orEmpty()) {
                    if (oatChild.name !in activeOatDirNames) {
                        deleteRecursivelyUnlockingReadOnly(oatChild)
                    }
                }
            }
        }
    }

    private fun readFromDiskLocked(): List<InstalledExternalPlugin> {
        if (!registryFile.exists()) return emptyList()
        return runCatching {
            val root = MinimalJson.parseObject(registryFile.readText(Charsets.UTF_8))
            val items = root["plugins"] as? List<*> ?: return emptyList()
            items.mapNotNull { entry ->
                @Suppress("UNCHECKED_CAST")
                val map = entry as? Map<String, Any?> ?: return@mapNotNull null
                runCatching { InstalledExternalPlugin.fromJsonMap(map) }.getOrNull()
            }
        }.getOrDefault(emptyList())
    }

    private fun writeToDiskLocked(records: List<InstalledExternalPlugin>) {
        pluginsRootDir.mkdirs()
        val payload = linkedMapOf(
            "schemaVersion" to 1,
            "plugins" to records.map { it.toJsonMap() }
        )
        val tmpFile = File(pluginsRootDir, "registry.json.tmp")
        tmpFile.writeText(MinimalJson.encode(payload), Charsets.UTF_8)
        if (registryFile.exists() && !tmpFile.renameTo(registryFile)) {
            registryFile.delete()
            if (!tmpFile.renameTo(registryFile)) {
                registryFile.writeText(tmpFile.readText(Charsets.UTF_8), Charsets.UTF_8)
                tmpFile.delete()
            }
        } else if (!registryFile.exists()) {
            tmpFile.renameTo(registryFile)
        }
    }

    companion object {
        fun deleteRecursivelyUnlockingReadOnly(target: File) {
            if (!target.exists()) return
            if (target.isDirectory) {
                target.setWritable(true)
                target.listFiles()?.forEach { deleteRecursivelyUnlockingReadOnly(it) }
            }
            target.setWritable(true)
            target.delete()
        }
    }
}
