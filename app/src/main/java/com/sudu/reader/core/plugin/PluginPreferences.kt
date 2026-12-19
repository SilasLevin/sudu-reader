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
 * Persists per-plugin enable/disable switches for both built-in and external `.suduplugin` plugins.
 *
 * Each plugin is keyed individually (`plugin_enabled_<id>`) so newly installed or vibecoded plugins
 * inherit their default enabled state without overwriting existing user preferences.
 */
class PluginPreferences(private val context: Context) {

    private fun keyFor(pluginId: String) = booleanPreferencesKey("plugin_enabled_$pluginId")

    fun observeEnabledIds(catalog: List<SuDuPlugin>): Flow<Set<String>> =
        observeEnabledIdsByDefaults(catalog.associate { it.metadata.id to it.metadata.enabledByDefault })

    fun observeEnabledIdsByDefaults(defaultsById: Map<String, Boolean>): Flow<Set<String>> =
        context.pluginDataStore.data.map { prefs -> resolveEnabledSet(prefs, defaultsById) }

    /**
     * Synchronous snapshot read once during Application.onCreate() so the booted
     * PluginHost initializes only the user's enabled plugins (restart-to-apply model).
     */
    fun readEnabledIdsAtBoot(catalog: List<SuDuPlugin>): Set<String> =
        readEnabledIdsAtBootByDefaults(catalog.associate { it.metadata.id to it.metadata.enabledByDefault })

    fun readEnabledIdsAtBootByDefaults(defaultsById: Map<String, Boolean>): Set<String> = runBlocking {
        val prefs = context.pluginDataStore.data.first()
        resolveEnabledSet(prefs, defaultsById)
    }

    suspend fun setPluginEnabled(pluginId: String, enabled: Boolean) {
        context.pluginDataStore.edit { prefs ->
            prefs[keyFor(pluginId)] = enabled
        }
    }

    suspend fun clearPluginPreference(pluginId: String) {
        context.pluginDataStore.edit { prefs ->
            prefs.remove(keyFor(pluginId))
        }
    }

    private fun resolveEnabledSet(prefs: Preferences, defaultsById: Map<String, Boolean>): Set<String> {
        return defaultsById.mapNotNull { (pluginId, defaultEnabled) ->
            val enabled = prefs[keyFor(pluginId)] ?: defaultEnabled
            if (enabled) pluginId else null
        }.toSet()
    }
}
