package com.sudu.reader.core.plugin.external

import android.content.Context
import com.sudu.reader.pluginapi.HostAbi
import com.sudu.reader.pluginapi.PluginContext
import com.sudu.reader.pluginapi.PluginStorage
import com.sudu.reader.pluginapi.SuDuPlugin
import dalvik.system.DexClassLoader
import java.io.File
import java.io.InputStream
import java.io.PrintWriter
import java.io.StringWriter

/**
 * [PluginContext] implementation for external `.suduplugin` packages, exposing read-only access
 * to files packaged under `assets/` with path-traversal protection.
 */
class AssetBackedPluginContext(
    override val appContext: Context,
    override val storage: PluginStorage,
    private val assetsRootDir: File?
) : PluginContext {

    override fun openAsset(relativePath: String): InputStream? {
        val root = assetsRootDir ?: return null
        if (!root.exists() || !root.isDirectory) return null
        val normalized = relativePath.trimStart('/')
        if (!ExternalPluginInstaller.isSafeEntryPath(normalized)) return null
        val target = File(root, normalized)
        val rootCanonical = runCatching { root.canonicalPath }.getOrNull() ?: return null
        val targetCanonical = runCatching { target.canonicalPath }.getOrNull() ?: return null
        if (!targetCanonical.startsWith(rootCanonical + File.separator)) return null
        if (!target.exists() || !target.isFile) return null
        return runCatching { target.inputStream() }.getOrNull()
    }

    override fun listAssets(dirPath: String): List<String> {
        val root = assetsRootDir ?: return emptyList()
        if (!root.exists() || !root.isDirectory) return emptyList()
        val normalizedDir = dirPath.trim().trim('/')
        if (normalizedDir.isNotEmpty() && !ExternalPluginInstaller.isSafeEntryPath(normalizedDir)) {
            return emptyList()
        }
        val base = if (normalizedDir.isEmpty()) root else File(root, normalizedDir)
        val rootCanonical = runCatching { root.canonicalPath }.getOrNull() ?: return emptyList()
        val baseCanonical = runCatching { base.canonicalPath }.getOrNull() ?: return emptyList()
        if (baseCanonical != rootCanonical && !baseCanonical.startsWith(rootCanonical + File.separator)) {
            return emptyList()
        }
        if (!base.exists() || !base.isDirectory) return emptyList()

        return base.walkTopDown()
            .filter { it.isFile }
            .mapNotNull { file ->
                runCatching {
                    file.canonicalPath
                        .removePrefix(rootCanonical + File.separator)
                        .replace(File.separatorChar, '/')
                }.getOrNull()
            }
            .sorted()
            .toList()
    }
}

sealed class ExternalPluginLoadOutcome {
    data class Loaded(
        val record: InstalledExternalPlugin,
        val plugin: SuDuPlugin,
        val assetsDir: File,
        val compatibility: AbiCompatibility
    ) : ExternalPluginLoadOutcome()

    data class Incompatible(
        val record: InstalledExternalPlugin,
        val compatibility: AbiCompatibility.IncompatibleApiVersion
    ) : ExternalPluginLoadOutcome()

    data class Failed(
        val record: InstalledExternalPlugin,
        val errorMessage: String,
        val stackTrace: String
    ) : ExternalPluginLoadOutcome()
}

/**
 * Loads installed `.suduplugin` DEX files through [CoreBlockingClassLoader] + [DexClassLoader]
 * with strict manifest-ID verification and full Throwable isolation.
 */
class ExternalPluginLoader(
    private val pluginsRootDir: File,
    private val optimizedDexDir: File,
    private val hostClassLoader: ClassLoader,
    private val hostApiVersion: Int = HostAbi.PLUGIN_API_VERSION,
    private val hostComposeAbi: String = HostAbi.COMPOSE_ABI
) {
    fun load(record: InstalledExternalPlugin): ExternalPluginLoadOutcome {
        val compat = record.manifest.checkCompatibility(
            hostApiVersion = hostApiVersion,
            hostComposeAbi = hostComposeAbi
        )
        if (compat is AbiCompatibility.IncompatibleApiVersion) {
            return ExternalPluginLoadOutcome.Incompatible(record, compat)
        }

        return try {
            val dexFiles = record.resolveDexFiles(pluginsRootDir)
            if (dexFiles.isEmpty() || dexFiles.any { !it.exists() || !it.isFile }) {
                return ExternalPluginLoadOutcome.Failed(
                    record = record,
                    errorMessage = "Missing DEX payload on disk; please reinstall this plugin.",
                    stackTrace = "Missing files: ${dexFiles.filterNot { it.exists() }.map { it.name }}"
                )
            }

            // Re-assert read-only permissions before loading (Android 14+ targetSdk 35 requirement).
            dexFiles.forEach { file ->
                if (file.canWrite()) {
                    file.setReadOnly()
                }
            }

            val optDir = File(optimizedDexDir, "${record.manifest.id}_${record.packageSha256.take(12)}")
            optDir.mkdirs()

            val dexPath = dexFiles.joinToString(File.pathSeparator) { it.absolutePath }
            val blockingParent = CoreBlockingClassLoader(hostClassLoader)
            val dexClassLoader = DexClassLoader(
                dexPath,
                optDir.absolutePath,
                null,
                blockingParent
            )

            val rawClass = dexClassLoader.loadClass(record.manifest.entryClass)
            if (!SuDuPlugin::class.java.isAssignableFrom(rawClass)) {
                return ExternalPluginLoadOutcome.Failed(
                    record = record,
                    errorMessage = "Entry class '${record.manifest.entryClass}' does not implement SuDuPlugin.",
                    stackTrace = "Actual class: ${rawClass.name}"
                )
            }

            val constructor = rawClass.getDeclaredConstructor()
            constructor.isAccessible = true
            val instance = constructor.newInstance() as SuDuPlugin

            // Security check: prevent manifest spoofing a different plugin ID (e.g. targeting another
            // plugin's scoped PluginStorage or impersonating a built-in plugin).
            val runtimeId = instance.metadata.id
            if (runtimeId != record.manifest.id) {
                return ExternalPluginLoadOutcome.Failed(
                    record = record,
                    errorMessage = "Plugin metadata ID mismatch: manifest='${record.manifest.id}', runtime='$runtimeId'.",
                    stackTrace = "Refused to initialize mismatched plugin instance."
                )
            }

            ExternalPluginLoadOutcome.Loaded(
                record = record,
                plugin = instance,
                assetsDir = record.resolveAssetsDir(pluginsRootDir),
                compatibility = compat
            )
        } catch (t: Throwable) {
            ExternalPluginLoadOutcome.Failed(
                record = record,
                errorMessage = "${t.javaClass.simpleName}: ${t.message ?: "Unknown load error"}",
                stackTrace = stackTraceToString(t)
            )
        }
    }

    private fun stackTraceToString(t: Throwable): String {
        val sw = StringWriter()
        t.printStackTrace(PrintWriter(sw))
        return sw.toString().take(4000)
    }
}
