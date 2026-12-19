# SuDu External Plugin SDK Template (`.suduplugin`)

Build standalone plugins for **SuDu (素读)** that users can import directly on their phone without recompiling the app.

## Prerequisites

1. JDK 17 + Android SDK (API 35 + `build-tools`).
2. Ensure `com.sudu.reader:plugin-api:1.0.0` is available:
   - **Inside the SuDu repo**: run `..\gradlew.bat :plugin-api:publishToMavenLocal` (or `../gradlew :plugin-api:publishToMavenLocal` on macOS/Linux) once.
   - **Standalone repository**: replace `com.sudu.reader:plugin-api:1.0.0` in `build.gradle.kts` with the JitPack coordinate `com.github.SilasLevin.sudu-reader:plugin-api:v1.0.0` (or download `plugin-api-1.0.0.aar` from the [SuDu Releases](https://github.com/SilasLevin/sudu-reader/releases) page into `libs/` and use `compileOnly(files("libs/plugin-api-1.0.0.aar"))`).
3. Copy `local.properties` (with `sdk.dir=...`) into this folder if running standalone.

## Quick Start

1. Edit the plugin metadata block at the top of `build.gradle.kts` (`suduPluginId`, `suduPluginName`, `suduPluginEntryClass`, etc.).
2. Implement `SuDuPlugin` under `src/main/java/...` (use `compileOnly` for host-provided Compose/AndroidX/Coroutines/plugin-api dependencies; add any plugin-specific pure-Kotlin third-party library to both `implementation` and `bundleIntoDex`).
3. Put optional static files (dictionaries, rule lists, JSON, fonts) under `src/main/pluginAssets/` and read them via `context.openAsset("...")`.
4. Run unit tests and build an unsigned development package:

```powershell
..\gradlew.bat -p . testDebugUnitTest packageSuduPlugin
```

Output: `build/outputs/suduplugin/<id>-<version>.suduplugin`

## Signing Your Plugin (Recommended for Distribution / TOFU Updates)

Signing lets SuDu verify authenticity and enforce TOFU (Trust On First Use) so future updates with the same plugin ID must be signed by your same key.

```powershell
# 1. Generate an ECDSA P-256 key pair once (NEVER commit signing/plugin-private.p8!)
..\gradlew.bat -p . generatePluginKey

# 2. Build a signed .suduplugin package
..\gradlew.bat -p . packageSuduPlugin "-PsuduSigningKey=signing/plugin-private.p8"
```

Output: `build/outputs/suduplugin/<id>-<version>-signed.suduplugin`

## Hard Boundaries

- **Never** import `com.sudu.reader.core.*` or `com.sudu.reader.plugins.*` — SuDu blocks those packages at runtime via `CoreBlockingClassLoader`.
- **Never** reuse built-in plugin IDs (`comic-viewer`, `vertical-scroll`, `bookmarks`, `in-book-search`).
- **Keep `SuDuPlugin.metadata.id` identical to `suduPluginId`** in `build.gradle.kts` — mismatches are rejected at load time.
- **No native C++ `.so` libraries** — `.suduplugin` packages support pure Kotlin/JVM, Jetpack Compose UI, Android platform APIs (`PdfRenderer`, `TextToSpeech`, `ZipFile`), and bundled `assets/`.

## Publishing Your Plugin

1. Upload your built `.suduplugin` file (signed package recommended for TOFU update protection) to your own GitHub repository's **Releases** page.
2. Share it in the SuDu community directory: https://github.com/SilasLevin/sudu-reader/discussions/categories/plugins
3. Fill in the plugin form template with the summary, screenshot(s), Release download URL, and ECDSA public key fingerprint (or package SHA-256).
