package com.sudu.reader.pluginapi

import android.content.Context
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginApiContractTest {

    @Test
    fun hostAbiConstantsAreWellFormed() {
        assertTrue(HostAbi.PLUGIN_API_VERSION >= 1)
        assertTrue(HostAbi.COMPOSE_ABI.isNotBlank())
    }

    @Test
    fun pluginContextAssetDefaultsAreEmptyAndSafe() {
        val dummyStorage = object : PluginStorage {
            override fun observeScope(scope: String): Flow<Map<String, String>> = emptyFlow()
            override suspend fun get(key: String, scope: String): String? = null
            override suspend fun getAll(scope: String): Map<String, String> = emptyMap()
            override suspend fun put(key: String, value: String, scope: String) = Unit
            override suspend fun delete(key: String, scope: String) = Unit
            override suspend fun clearScope(scope: String) = Unit
        }

        val ctx = object : PluginContext {
            override val appContext: Context
                get() = throw UnsupportedOperationException("Not needed in JVM unit test")
            override val storage: PluginStorage = dummyStorage
        }

        assertNull(ctx.openAsset("rules.json"))
        assertEquals(emptyList<String>(), ctx.listAssets())
        assertEquals(emptyList<String>(), ctx.listAssets("fonts"))
    }

    @Test
    fun simpleRecordCodecRoundTripsSpecialCharacters() {
        val original = linkedMapOf(
            "title" to "Line 1\nLine 2=Value\\End",
            "author" to "SuDu=Tester"
        )
        val encoded = SimpleRecordCodec.encode(original)
        assertEquals(original, SimpleRecordCodec.decode(encoded))
    }
}
