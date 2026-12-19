package com.sudu.reader.core.plugin.external

import android.content.Context

interface CrashGuardStore {
    fun getInt(key: String, defaultValue: Int): Int
    fun getBoolean(key: String, defaultValue: Boolean): Boolean
    fun putInt(key: String, value: Int)
    fun putBoolean(key: String, value: Boolean)
}

class SharedPreferencesCrashGuardStore(context: Context) : CrashGuardStore {
    private val prefs = context.getSharedPreferences("sudu_plugin_boot_guard", Context.MODE_PRIVATE)

    override fun getInt(key: String, defaultValue: Int): Int = prefs.getInt(key, defaultValue)

    override fun getBoolean(key: String, defaultValue: Boolean): Boolean =
        prefs.getBoolean(key, defaultValue)

    override fun putInt(key: String, value: Int) {
        // Synchronous commit so crash counts survive immediate process crashes.
        prefs.edit().putInt(key, value).commit()
    }

    override fun putBoolean(key: String, value: Boolean) {
        prefs.edit().putBoolean(key, value).commit()
    }
}

/**
 * Boot-time crash circuit breaker for external `.suduplugin` packages.
 *
 * Lifecycle:
 * 1. [beginBoot] runs synchronously before loading external plugins. If the previous
 *    [MAX_CONSECUTIVE_CRASHES] startups crashed before [markBootStable] ran, Safe Mode activates
 *    and external plugins are skipped so the app never gets trapped in a crash loop.
 * 2. [MainActivity] calls [markBootStable] shortly after rendering its initial UI cleanly,
 *    resetting the crash counter back to 0.
 * 3. Users can exit Safe Mode anytime from Plugin Manager via [clearSafeMode] + restart.
 */
class BootCrashGuard(
    private val store: CrashGuardStore,
    private val maxConsecutiveCrashes: Int = MAX_CONSECUTIVE_CRASHES
) {
    @Volatile
    var isSafeModeActive: Boolean = false
        private set

    fun beginBoot(hasEnabledExternalPlugins: Boolean): Boolean {
        if (!hasEnabledExternalPlugins) {
            store.putInt(KEY_CONSECUTIVE_CRASHES, 0)
            store.putBoolean(KEY_SAFE_MODE, false)
            isSafeModeActive = false
            return false
        }

        val alreadyInSafeMode = store.getBoolean(KEY_SAFE_MODE, false)
        val previousCrashes = store.getInt(KEY_CONSECUTIVE_CRASHES, 0)

        if (alreadyInSafeMode || previousCrashes >= maxConsecutiveCrashes) {
            store.putBoolean(KEY_SAFE_MODE, true)
            isSafeModeActive = true
            return true
        }

        // Record an in-flight boot attempt; cleared once MainActivity settles cleanly.
        store.putInt(KEY_CONSECUTIVE_CRASHES, previousCrashes + 1)
        isSafeModeActive = false
        return false
    }

    fun markBootStable() {
        if (!isSafeModeActive) {
            store.putInt(KEY_CONSECUTIVE_CRASHES, 0)
        }
    }

    fun clearSafeMode() {
        store.putInt(KEY_CONSECUTIVE_CRASHES, 0)
        store.putBoolean(KEY_SAFE_MODE, false)
        isSafeModeActive = false
    }

    companion object {
        const val MAX_CONSECUTIVE_CRASHES = 2
        private const val KEY_CONSECUTIVE_CRASHES = "consecutive_crashes"
        private const val KEY_SAFE_MODE = "safe_mode_active"
    }
}
