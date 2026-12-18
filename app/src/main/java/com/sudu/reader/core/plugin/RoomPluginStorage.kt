package com.sudu.reader.core.plugin

import com.sudu.reader.core.data.db.dao.PluginKvDao
import com.sudu.reader.core.data.db.entity.PluginKvEntity
import com.sudu.reader.pluginapi.PluginStorage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class RoomPluginStorage(
    private val dao: PluginKvDao,
    private val pluginId: String
) : PluginStorage {

    override fun observeScope(scope: String): Flow<Map<String, String>> {
        return dao.observeScope(pluginId, scope).map { rows ->
            linkedMapOf<String, String>().apply {
                for (row in rows) {
                    put(row.entryKey, row.value)
                }
            }
        }
    }

    override suspend fun get(key: String, scope: String): String? {
        return dao.getValue(pluginId, scope, key)
    }

    override suspend fun getAll(scope: String): Map<String, String> {
        val rows = dao.getScope(pluginId, scope)
        return linkedMapOf<String, String>().apply {
            for (row in rows) {
                put(row.entryKey, row.value)
            }
        }
    }

    override suspend fun put(key: String, value: String, scope: String) {
        dao.upsert(
            PluginKvEntity(
                pluginId = pluginId,
                scope = scope,
                entryKey = key,
                value = value,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    override suspend fun delete(key: String, scope: String) {
        dao.delete(pluginId, scope, key)
    }

    override suspend fun clearScope(scope: String) {
        dao.clearScope(pluginId, scope)
    }
}
