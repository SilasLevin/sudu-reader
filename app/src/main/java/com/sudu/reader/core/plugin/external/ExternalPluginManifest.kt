package com.sudu.reader.core.plugin.external

import com.sudu.reader.pluginapi.HostAbi
import com.sudu.reader.pluginapi.PluginCategory
import com.sudu.reader.pluginapi.PluginMetadata
import java.util.Locale

data class LocalizedPluginStrings(
    val name: String? = null,
    val summary: String? = null,
    val capabilities: List<String>? = null
)

sealed class AbiCompatibility {
    data object Compatible : AbiCompatibility()

    /**
     * Soft mismatch: `pluginApiVersion` matches, while Kotlin/Compose BOM differs.
     * Allowed to load with a warning badge and guarded by [BootCrashGuard].
     */
    data class ComposeAbiWarning(
        val pluginComposeAbi: String,
        val hostComposeAbi: String
    ) : AbiCompatibility()

    /** Hard mismatch: `pluginApiVersion` differs from [HostAbi.PLUGIN_API_VERSION]. */
    data class IncompatibleApiVersion(
        val pluginApiVersion: Int,
        val hostApiVersion: Int
    ) : AbiCompatibility()

    val isLoadable: Boolean
        get() = this !is IncompatibleApiVersion
}

/**
 * Parsed representation of `manifest.json` inside a `.suduplugin` archive.
 */
data class ExternalPluginManifest(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val id: String,
    val name: String,
    val summary: String,
    val version: String,
    val versionCode: Int,
    val author: String,
    val category: PluginCategory = PluginCategory.READING_TOOL,
    val capabilities: List<String> = emptyList(),
    val entryClass: String,
    val pluginApiVersion: Int = HostAbi.PLUGIN_API_VERSION,
    val targetComposeAbi: String = HostAbi.COMPOSE_ABI,
    val locales: Map<String, LocalizedPluginStrings> = emptyMap()
) {
    fun checkCompatibility(
        hostApiVersion: Int = HostAbi.PLUGIN_API_VERSION,
        hostComposeAbi: String = HostAbi.COMPOSE_ABI
    ): AbiCompatibility {
        if (pluginApiVersion != hostApiVersion) {
            return AbiCompatibility.IncompatibleApiVersion(
                pluginApiVersion = pluginApiVersion,
                hostApiVersion = hostApiVersion
            )
        }
        if (targetComposeAbi.isNotBlank() && targetComposeAbi != hostComposeAbi) {
            return AbiCompatibility.ComposeAbiWarning(
                pluginComposeAbi = targetComposeAbi,
                hostComposeAbi = hostComposeAbi
            )
        }
        return AbiCompatibility.Compatible
    }

    fun resolveLocalized(locale: Locale = Locale.getDefault()): LocalizedPluginStrings {
        if (locales.isEmpty()) return LocalizedPluginStrings()
        val langTag = locale.toLanguageTag()
        val langCountry = if (locale.country.isNotBlank()) "${locale.language}-${locale.country}" else locale.language
        val match = locales.entries.firstOrNull { it.key.equals(langTag, ignoreCase = true) }?.value
            ?: locales.entries.firstOrNull { it.key.equals(langCountry, ignoreCase = true) }?.value
            ?: locales.entries.firstOrNull { it.key.equals(locale.language, ignoreCase = true) }?.value
        return match ?: LocalizedPluginStrings()
    }

    fun toPluginMetadata(locale: Locale = Locale.getDefault()): PluginMetadata {
        val loc = resolveLocalized(locale)
        return PluginMetadata(
            id = id,
            name = loc.name?.takeIf { it.isNotBlank() } ?: name,
            summary = loc.summary?.takeIf { it.isNotBlank() } ?: summary,
            version = version,
            author = author,
            category = category,
            enabledByDefault = true,
            capabilities = loc.capabilities?.takeIf { it.isNotEmpty() } ?: capabilities
        )
    }

    fun toJsonMap(): Map<String, Any?> = linkedMapOf(
        "schemaVersion" to schemaVersion,
        "id" to id,
        "name" to name,
        "summary" to summary,
        "version" to version,
        "versionCode" to versionCode,
        "author" to author,
        "category" to category.name,
        "capabilities" to capabilities,
        "entryClass" to entryClass,
        "pluginApiVersion" to pluginApiVersion,
        "targetComposeAbi" to targetComposeAbi,
        "locales" to locales.mapValues { (_, loc) ->
            linkedMapOf<String, Any?>().apply {
                loc.name?.let { put("name", it) }
                loc.summary?.let { put("summary", it) }
                loc.capabilities?.let { put("capabilities", it) }
            }
        }
    )

    fun toJson(): String = MinimalJson.encode(toJsonMap())

    companion object {
        const val CURRENT_SCHEMA_VERSION: Int = 1

        private val PLUGIN_ID_REGEX = Regex("^[a-z0-9][a-z0-9._-]{2,63}$")
        private val ENTRY_CLASS_REGEX = Regex("^[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+$")
        private val FORBIDDEN_ENTRY_PREFIXES = listOf(
            "com.sudu.reader.core.",
            "com.sudu.reader.plugins.",
            "com.sudu.reader.pluginapi.",
            "android.",
            "androidx.",
            "java.",
            "javax.",
            "kotlin.",
            "kotlinx."
        )

        fun parse(rawJson: String): Result<ExternalPluginManifest> = runCatching {
            val map = MinimalJson.parseObject(rawJson)
            fromJsonMap(map)
        }

        fun fromJsonMap(map: Map<String, Any?>): ExternalPluginManifest {
            val schemaVersion = map.requireInt("schemaVersion", defaultValue = CURRENT_SCHEMA_VERSION)
            require(schemaVersion == CURRENT_SCHEMA_VERSION) {
                "Unsupported manifest schemaVersion=$schemaVersion (expected $CURRENT_SCHEMA_VERSION)"
            }

            val id = map.requireNonBlankString("id").trim()
            require(PLUGIN_ID_REGEX.matches(id)) {
                "Invalid plugin id '$id': must be 3-64 chars of [a-z0-9._-] starting with letter or digit"
            }

            val name = map.requireNonBlankString("name").trim()
            val summary = map.optionalString("summary")?.trim().orEmpty()
            val version = map.requireNonBlankString("version").trim()
            val versionCode = map.requireInt("versionCode")
            require(versionCode >= 1) { "versionCode must be >= 1, got $versionCode" }

            val author = map.optionalString("author")?.trim()?.takeIf { it.isNotEmpty() } ?: "Unknown"

            val categoryRaw = map.optionalString("category")?.trim()
            val category = if (categoryRaw.isNullOrEmpty()) {
                PluginCategory.READING_TOOL
            } else {
                PluginCategory.entries.firstOrNull { it.name.equals(categoryRaw, ignoreCase = true) }
                    ?: throw IllegalArgumentException("Unknown plugin category '$categoryRaw'")
            }

            val capabilities = map.optionalStringList("capabilities")

            val entryClass = map.requireNonBlankString("entryClass").trim()
            require(ENTRY_CLASS_REGEX.matches(entryClass)) {
                "Invalid entryClass '$entryClass': must be a fully-qualified class name"
            }
            require(FORBIDDEN_ENTRY_PREFIXES.none { entryClass.startsWith(it) }) {
                "entryClass '$entryClass' uses a reserved package prefix"
            }

            val pluginApiVersion = map.requireInt("pluginApiVersion")
            require(pluginApiVersion >= 1) { "pluginApiVersion must be >= 1" }

            val targetComposeAbi = map.optionalString("targetComposeAbi")?.trim().orEmpty()

            val locales = parseLocales(map["locales"])

            return ExternalPluginManifest(
                schemaVersion = schemaVersion,
                id = id,
                name = name,
                summary = summary,
                version = version,
                versionCode = versionCode,
                author = author,
                category = category,
                capabilities = capabilities,
                entryClass = entryClass,
                pluginApiVersion = pluginApiVersion,
                targetComposeAbi = targetComposeAbi,
                locales = locales
            )
        }

        private fun parseLocales(raw: Any?): Map<String, LocalizedPluginStrings> {
            if (raw == null) return emptyMap()
            @Suppress("UNCHECKED_CAST")
            val obj = raw as? Map<String, Any?>
                ?: throw IllegalArgumentException("'locales' must be a JSON object")
            val out = linkedMapOf<String, LocalizedPluginStrings>()
            for ((lang, value) in obj) {
                @Suppress("UNCHECKED_CAST")
                val locMap = value as? Map<String, Any?> ?: continue
                out[lang] = LocalizedPluginStrings(
                    name = locMap.optionalString("name"),
                    summary = locMap.optionalString("summary"),
                    capabilities = if (locMap.containsKey("capabilities")) {
                        locMap.optionalStringList("capabilities")
                    } else {
                        null
                    }
                )
            }
            return out
        }

        private fun Map<String, Any?>.requireNonBlankString(key: String): String {
            val value = this[key] as? String
                ?: throw IllegalArgumentException("Missing required string field '$key'")
            require(value.isNotBlank()) { "Field '$key' must not be blank" }
            return value
        }

        private fun Map<String, Any?>.optionalString(key: String): String? = this[key] as? String

        private fun Map<String, Any?>.requireInt(key: String, defaultValue: Int? = null): Int {
            val raw = this[key]
            if (raw == null) {
                return defaultValue ?: throw IllegalArgumentException("Missing required integer field '$key'")
            }
            val num = raw as? Number
                ?: throw IllegalArgumentException("Field '$key' must be an integer")
            val longVal = num.toLong()
            require(num.toDouble() == longVal.toDouble() && longVal in Int.MIN_VALUE..Int.MAX_VALUE) {
                "Field '$key' must be a valid 32-bit integer"
            }
            return longVal.toInt()
        }

        private fun Map<String, Any?>.optionalStringList(key: String): List<String> {
            val raw = this[key] ?: return emptyList()
            val list = raw as? List<*>
                ?: throw IllegalArgumentException("Field '$key' must be a JSON array of strings")
            return list.mapNotNull { (it as? String)?.trim()?.takeIf { s -> s.isNotEmpty() } }
        }
    }
}
