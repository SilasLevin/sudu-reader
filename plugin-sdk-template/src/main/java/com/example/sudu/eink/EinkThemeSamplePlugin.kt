package com.example.sudu.eink

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.sudu.reader.pluginapi.BookInfo
import com.sudu.reader.pluginapi.ChapterMeta
import com.sudu.reader.pluginapi.ContentBlock
import com.sudu.reader.pluginapi.ContentTransformer
import com.sudu.reader.pluginapi.PluginCategory
import com.sudu.reader.pluginapi.PluginContext
import com.sudu.reader.pluginapi.PluginMetadata
import com.sudu.reader.pluginapi.PluginStorage
import com.sudu.reader.pluginapi.ReaderThemePalette
import com.sudu.reader.pluginapi.SuDuPlugin
import kotlinx.coroutines.launch

/**
 * Reference standalone `.suduplugin` demonstrating:
 * 1. Registering a custom reading theme ([ReaderThemePalette]).
 * 2. Reading packaged read-only assets via [PluginContext.openAsset].
 * 3. Filtering chapter content via [ContentTransformer].
 * 4. Rendering a live Compose settings panel persisted in [PluginStorage].
 */
class EinkThemeSamplePlugin : SuDuPlugin {

    override val metadata = PluginMetadata(
        id = PLUGIN_ID,
        name = "E-Ink Crisp Theme",
        summary = "High-contrast black-on-white E-Ink palette with optional asset-driven text cleanup.",
        version = "1.0.0",
        author = "SuDu Community",
        category = PluginCategory.APPEARANCE,
        capabilities = listOf("Theme", "Content Cleanup")
    )

    private var pluginContext: PluginContext? = null
    private var rules: List<String> = emptyList()

    override fun onInitialize(context: PluginContext) {
        pluginContext = context
        rules = loadRulesFromAssets(context)
    }

    override fun readerThemes(): List<ReaderThemePalette> = listOf(
        ReaderThemePalette(
            id = "ext_eink_crisp",
            displayName = "E-Ink",
            background = Color(0xFFFFFFFF),
            text = Color(0xFF000000),
            secondaryText = Color(0xFF424242),
            divider = Color(0xFFCCCCCC),
            accent = Color(0xFF000000),
            overlaySurface = Color(0xF8FFFFFF),
            isDark = false
        )
    )

    override fun contentTransformers(): List<ContentTransformer> = listOf(
        object : ContentTransformer {
            override val priority: Int = 80

            override suspend fun transform(
                book: BookInfo,
                chapter: ChapterMeta,
                blocks: List<ContentBlock>
            ): List<ContentBlock> {
                val ctx = pluginContext ?: return blocks
                if (rules.isEmpty()) return blocks
                val enabled = ctx.storage.get(KEY_CLEANUP_ENABLED) != "false"
                if (!enabled) return blocks
                return blocks.filterNot { block ->
                    block is ContentBlock.Paragraph && rules.any { keyword -> block.text.contains(keyword) }
                }
            }
        }
    )

    override val hasSettings: Boolean = true

    @Composable
    override fun SettingsContent(context: PluginContext) {
        val scope = rememberCoroutineScope()
        val prefs by context.storage.observeScope(PluginStorage.GLOBAL_SCOPE)
            .collectAsState(initial = emptyMap())
        val cleanupEnabled = prefs[KEY_CLEANUP_ENABLED] != "false"

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Filter promo lines (${rules.size} rules)",
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Text(
                        text = "Loaded from bundled assets/cleanup_rules.txt",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = cleanupEnabled,
                    onCheckedChange = { checked ->
                        scope.launch {
                            context.storage.put(KEY_CLEANUP_ENABLED, checked.toString())
                        }
                    }
                )
            }
        }
    }

    internal fun loadRulesFromAssets(context: PluginContext): List<String> {
        return context.openAsset(RULES_ASSET_PATH)?.use { input ->
            input.bufferedReader(Charsets.UTF_8)
                .lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }
                .toList()
        }.orEmpty()
    }

    companion object {
        const val PLUGIN_ID = "example.eink-theme"
        const val KEY_CLEANUP_ENABLED = "cleanup_enabled"
        const val RULES_ASSET_PATH = "cleanup_rules.txt"
    }
}
