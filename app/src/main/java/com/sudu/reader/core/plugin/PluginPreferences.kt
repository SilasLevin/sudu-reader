package com.sudu.reader.core.plugin

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import com.sudu.reader.pluginapi.SuDuPlugin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking

private val Context.pluginDataStore: DataStore<Preferences> by preferencesDataStore(name = "sudu_plugin_prefs")

/**
 * Persists per-plugin enable/disable switches.
 *
 * Each plugin is keyed individually (`plugin_enabled_<id>`) so newly vibecoded plugins
 * automatically inherit their [com.sudu.reader.pluginapi.PluginMetadata.enabledByDefault]
 * without overwriting the user's choices for existing plugins.
 */
class PluginPreferences(private val context: Context) {

    private fun keyFor(pluginId: String) = booleanPreferencesKey("plugin_enabled_$pluginId")

    fun observeEnabledIds(catalog: List<SuDuPlugin>): Flow<Set<String>> =
        context.pluginDataStore.data.map { prefs -> resolveEnabledSet(prefs, catalog) }

    /**
     * Synchronous snapshot read once during Application.onCreate() so the booted
     * PluginHost initializes only the user's enabled plugins (restart-to-apply model).
     */
    fun readEnabledIdsAtBoot(catalog: List<SuDuPlugin>): Set<String> = runBlocking {
        val prefs = context.pluginDataStore.data.first()
        resolveEnabledSet(prefs, catalog)
    }

    suspend fun setPluginEnabled(pluginId: String, enabled: Boolean) {
        context.pluginDataStore.edit { prefs ->
            prefs[keyFor(pluginId)] = enabled
        }
    }

    private fun resolveEnabledSet(prefs: Preferences, catalog: List<SuDuPlugin>): Set<String> {
        return catalog.mapNotNull { plugin ->
            val enabled = prefs[keyFor(plugin.metadata.id)] ?: plugin.metadata.enabledByDefault
            if (enabled) plugin.metadata.id else null
        }.toSet()
    }
}
