package com.sudu.reader.core.plugin.external

/**
 * Filtering parent [ClassLoader] placed between the host application's [ClassLoader] and an
 * external plugin's `DexClassLoader`.
 *
 * Enforces the `pluginapi/` boundary at runtime:
 * - Allows `com.sudu.reader.pluginapi.*` and all shared host Android/AndroidX/Compose/Kotlin/JDK classes.
 * - Blocks internal host packages (`com.sudu.reader.core.*`, `com.sudu.reader.plugins.*`, and root
 *   app classes such as `MainActivity` / `SuDuApplication` / `AppContainer` / `BuildConfig`),
 *   preventing external plugins from coupling to private core internals.
 */
class CoreBlockingClassLoader(
    hostClassLoader: ClassLoader
) : ClassLoader(hostClassLoader) {

    @Throws(ClassNotFoundException::class)
    override fun loadClass(name: String, resolve: Boolean): Class<*> {
        if (isBlockedHostClass(name)) {
            throw ClassNotFoundException(
                "External SuDu plugins cannot access host internal class '$name'. " +
                    "Use com.sudu.reader.pluginapi.* contracts instead."
            )
        }
        return super.loadClass(name, resolve)
    }

    companion object {
        private val BLOCKED_PREFIXES = listOf(
            "com.sudu.reader.core.",
            "com.sudu.reader.plugins."
        )

        private val BLOCKED_EXACT = setOf(
            "com.sudu.reader.MainActivity",
            "com.sudu.reader.SuDuApplication",
            "com.sudu.reader.AppContainer",
            "com.sudu.reader.VolumeKeyHandler",
            "com.sudu.reader.BuildConfig",
            "com.sudu.reader.R"
        )

        fun isBlockedHostClass(className: String): Boolean {
            if (className.startsWith("com.sudu.reader.pluginapi.")) return false
            if (BLOCKED_PREFIXES.any { className.startsWith(it) }) return true
            if (className in BLOCKED_EXACT) return true
            if (className.startsWith("com.sudu.reader.R$")) return true
            return false
        }
    }
}
