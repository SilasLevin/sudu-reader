# AGENTS.md — SuDu (素读) AI Vibe-Coding Architecture Guide

> **Core Philosophy**: SuDu is a "ready-to-live-in house with modular wiring."
> Keep `core/` minimal, stable, and 100% offline. Put **all new features, reading modes, comic enhancements, formats, themes, and personal customizations** inside `plugins/<your-plugin>/` implementing `SuDuPlugin`.

---

## 1. Directory Map

```text
plugin-api/src/main/java/com/sudu/reader/pluginapi/   # STABLE PUBLIC SDK MODULE (read these 7 files first!)
├── HostAbi.kt                    # Shared ABI version constants (PLUGIN_API_VERSION, COMPOSE_ABI)
├── SuDuPlugin.kt                 # Root plugin interface + PluginMetadata + PluginContext (+ openAsset/listAssets)
├── BookModels.kt                 # BookInfo, ChapterMeta, ContentBlock, ReaderPage, BookSource
├── BookFormatContract.kt         # BookFormatProvider (for adding CBZ, PDF, Markdown, etc.)
├── ReaderExtensionContract.kt    # ContentTransformer, ReaderViewportPlugin, PaginatedPageInterceptor,
│                                 # InlineImageOverlayHandler, ReaderAction/Panel/Overlay, ReaderController
├── BookshelfExtensionContract.kt # BookshelfTopAction, BookshelfBookAction, BookshelfController
└── PluginStorage.kt              # Scoped key-value persistence (zero Room migrations needed!)

app/src/main/java/com/sudu/reader/
├── MainActivity.kt               # Thin Compose NavHost shell + VolumeKeyHandler + ACTION_VIEW (.epub/.txt/.suduplugin)
├── SuDuApplication.kt            # Boots AppContainer -> BootCrashGuard -> ExternalPluginLoader -> PluginHost
├── core/                         # MINIMAL BASE HOUSE (avoid modifying unless fixing core bugs)
│   ├── data/                     # Room DB (books, shelf_groups, plugin_kv), DataStore, BookImporter
│   ├── engine/                   # Built-in EPUB/TXT providers + NativePaginator
│   ├── plugin/                   # PluginHost, PluginPreferences, BookFormatRegistry, ReaderThemeRegistry
│   │   └── external/             # .suduplugin manifest, ECDSA+TOFU verifier, read-only installer,
│   │                             # CoreBlockingClassLoader, DexClassLoader runtime, BootCrashGuard
│   └── ui/                       # Bookshelf, Core Paginated Reader, Settings, PluginManagerScreen
└── plugins/                      # BUILT-IN PLUGINS (compiled into :app; reserved IDs)
    ├── PluginCatalog.kt          # Single 1-line-per-plugin registration file
    ├── comic/                    # Reference: PaginatedPageInterceptor + InlineImageOverlayHandler
    ├── verticalscroll/           # Reference: ReaderViewportPlugin (custom reading mode)
    ├── bookmarks/                # Reference: ReaderAction (TOP+BOTTOM) + ReaderPanel + PluginStorage
    └── search/                   # Reference: ReaderAction (TOP) + ReaderPanel + BookSource iteration

plugin-sdk-template/              # STANDALONE .suduplugin TEMPLATE (one-command build & ECDSA signing)
```

---

## 2. Hard Rules for AI Agents

1. **Prefer adding a plugin over editing `core/`**:
   - New feature / tool / format / reading mode / theme / text filter? Create `plugins/<name>/` and register 1 line in `plugins/PluginCatalog.kt`.
   - Do **not** scatter feature flags or `when` branches inside `ReaderScreen`, `ReaderViewModel`, `BookshelfScreen`, or `BookImporter`.
2. **Never touch Room schema / migrations for plugin data**:
   - Use `context.storage` (`PluginStorage`)! It is automatically isolated by `pluginId` and supports reactive `Flow` observation (`observeScope`).
   - Store per-book data under `PluginStorage.bookScope(bookId)` — core automatically cleans up all plugin data when a book is deleted.
   - Use `SimpleRecordCodec.encode/decode` for zero-dependency structured records.
3. **Only import `com.sudu.reader.pluginapi.*` inside plugins**:
   - Plugins must NOT depend on `core.data.db.*`, `core.ui.*`, or internal ViewModels.
   - If a plugin legitimately needs a new read/write capability from core, add a small, clean method to `pluginapi/` first.
4. **Keep core 100% offline by default**:
   - `AndroidManifest.xml` intentionally declares **no** `INTERNET` permission.
   - Only if the user explicitly asks for an online plugin (e.g. AI assistant, WebDAV sync, online book source), add `<uses-permission android:name="android.permission.INTERNET" />` to `AndroidManifest.xml` and note it clearly to the user.
5. **Respect the restart-to-apply toggle model**:
   - Every plugin registered in `PluginCatalog.kt` automatically gets an on/off switch in **Settings -> Plugins**.
   - Never assume another plugin is enabled; disabled plugins never have `onInitialize` called.

---

## 3. Adding a New Plugin in 3 Steps

### Step 1: Create `plugins/<feature>/<Feature>Plugin.kt`
Override ONLY the hooks you need on `SuDuPlugin`:

| Goal | Hook(s) to Override | Reference Implementation |
| --- | --- | --- |
| New book/comic format (CBZ, PDF, MD) | `bookFormats()` | `core/engine/epub/EpubFormatProvider.kt` |
| Text filter (繁简转换, 净化, 高亮) | `contentTransformers()` | See snippet below |
| New reading mode (日漫右翻, 条漫, 双栏) | `readerViewports()` | `plugins/verticalscroll/VerticalScrollPlugin.kt` |
| Special page gestures / image viewer | `paginatedPageInterceptors()`, `inlineImageOverlayHandler()` | `plugins/comic/ComicViewerPlugin.kt` |
| Reader toolbar button + bottom sheet | `readerActions()`, `readerPanels()` | `plugins/bookmarks/BookmarksPlugin.kt` & `plugins/search/InBookSearchPlugin.kt` |
| Floating HUD (TTS bar, Pomodoro timer) | `readerOverlays()` | Implement `ReaderOverlayContribution` |
| New color theme | `readerThemes()` | `core/ui/theme/Color.kt` |
| Bookshelf bar or book-menu action | `bookshelfTopActions()`, `bookshelfBookActions()` | `pluginapi/BookshelfExtensionContract.kt` |
| Plugin-specific config screen | `hasSettings = true` + `SettingsContent(context)` | Rendered inside `PluginManagerScreen` |

### Step 2: Register 1 line in `plugins/PluginCatalog.kt`
```kotlin
object PluginCatalog {
    fun createAll(): List<SuDuPlugin> = listOf(
        ComicViewerPlugin(),
        VerticalScrollPlugin(),
        BookmarksPlugin(),
        InBookSearchPlugin(),
        MyNewPlugin() // <-- add here!
    )
}
```

### Step 3: Build & Verify
```powershell
.\gradlew.bat testDebugUnitTest --offline
.\gradlew.bat assembleDebug --offline
```
(Omit `--offline` if you added a new Maven dependency in `gradle/libs.versions.toml`.)

### Alternative: Packaging a Standalone `.suduplugin` (No App Recompile Needed)
1. Publish `:plugin-api` locally once: `.\gradlew.bat :plugin-api:publishToMavenLocal --offline`
2. Develop inside `plugin-sdk-template/` (or a copy of it), using `compileOnly` for host Compose/SDK dependencies and `bundleIntoDex` + `implementation` for plugin-only pure-Kotlin libraries.
3. Run `..\gradlew.bat -p plugin-sdk-template testDebugUnitTest packageSuduPlugin` (optionally generate a signing key with `generatePluginKey` and pass `-PsuduSigningKey=signing/plugin-private.p8`).
4. Share the generated `.suduplugin` file and import it directly inside **Settings -> Plugins -> Import .suduplugin** (or tap it in Files/WeChat -> Open with SuDu).

---

## 4. Minimal Copy-Pasteable Templates

### Example A: Content Transformer Plugin (e.g. Text Cleanup / Replacement)
```kotlin
package com.sudu.reader.plugins.cleanup

import com.sudu.reader.pluginapi.*

class TextCleanupPlugin : SuDuPlugin {
    override val metadata = PluginMetadata(
        id = "text-cleanup",
        name = "正文净化",
        summary = "自动过滤常见水字数广告行。",
        category = PluginCategory.READING_TOOL,
        enabledByDefault = true,
        capabilities = listOf("内容管道")
    )

    override fun contentTransformers() = listOf(
        object : ContentTransformer {
            override suspend fun transform(
                book: BookInfo,
                chapter: ChapterMeta,
                blocks: List<ContentBlock>
            ): List<ContentBlock> = blocks.filterNot {
                it is ContentBlock.Paragraph && it.text.contains("求月票")
            }
        }
    )
}
```

### Example B: Custom Reading Theme Plugin
```kotlin
package com.sudu.reader.plugins.einktheme

import androidx.compose.ui.graphics.Color
import com.sudu.reader.pluginapi.*

class EinkThemePlugin : SuDuPlugin {
    override val metadata = PluginMetadata(
        id = "eink-theme",
        name = "墨水屏高对比主题",
        summary = "提供纯白底纯黑字的极简高对比主题。",
        category = PluginCategory.APPEARANCE,
        capabilities = listOf("阅读主题")
    )

    override fun readerThemes() = listOf(
        ReaderThemePalette(
            id = "eink_crisp",
            displayName = "墨水",
            background = Color(0xFFFFFFFF),
            text = Color(0xFF000000),
            secondaryText = Color(0xFF444444),
            divider = Color(0xFFCCCCCC),
            accent = Color(0xFF000000),
            overlaySurface = Color(0xF5FFFFFF),
            isDark = false
        )
    )
}
```

---

## 5. Tech Stack & Conventions
- **Language / UI**: Kotlin 2.0 + Jetpack Compose + Material 3 (minSdk 26, targetSdk 35, Java 17)
- **Persistence**: Room (`version = 1`: `books`, `shelf_groups`, `plugin_kv`) + DataStore Preferences
- **Zero Heavy Dependencies**: Pure Kotlin EPUB/TXT parsers, Android native `StaticLayout` pagination with cached `Canvas` rendering in `PageCanvas.kt`.
- **Testing**: JVM JUnit4 tests in `app/src/test/java/com/sudu/reader/`. Always add a JVM unit test when introducing non-UI plugin logic (parsers, transformers, storage codecs).
