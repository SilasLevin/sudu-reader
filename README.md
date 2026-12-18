# 素读 SuDu — 轻量、可自由改造的离线安卓阅读器

> **一间已经能舒适入住的房子，同时预留了标准电路与开关 —— 你可以用 AI（Vibe-Coding）按自己的喜好随时加装、拆改任何功能。**

素读（SuDu）是一款 100% 离线、零第三方重依赖的开源安卓阅读器（Kotlin + Jetpack Compose）。
核心底座保持极简稳固，**书与漫画的差异化体验、扩展阅读模式与辅助工具全部通过统一的 `SuDuPlugin` 接口插件化**，并内置可视化**插件管理开关**（打开/关闭后一键重启生效）。

---

## 核心底座 vs 内置示范插件

### 1. Core 核心底座（稳定承重结构）
- **本地书架**：SAF 单/多文件导入、文件夹递归导入、外部应用直开（`ACTION_VIEW`）、SHA-256 内容去重、自动封面、自定义分组、搜索、排序与网格/列表双视图。
- **格式引擎（`BookFormatRegistry`）**：原生内置纯 Kotlin **EPUB** 与 **TXT**（UTF-8 / UTF-16 / GB18030 自动识别 + 中英文自动分章），外部格式插件可同级接入。
- **原生分页阅读器**：基于 Android `StaticLayout`（带页面布局缓存，翻页丝滑无掉帧），支持目录跳转、全书加权进度条、5 套护眼主题、字号/行距/段距/边距/字体/首行缩进、平移/覆盖/无动画翻页、独立亮度、音量键翻页与防息屏。
- **插件宿主与管理（设置 → 插件管理）**：按需启用/停用已集成的插件，未启用的插件启动时不加载、零界面入侵。

### 2. 首批内置示范插件（默认全部开启，可随时关闭）
| 插件 ID | 名称 | 分类 | 说明（同时作为 AI 改造样板） |
| --- | --- | --- | --- |
| `comic-viewer` | **漫画与插图缩放** | 漫画看图 | 整页漫画支持页内双指/双击缩放与边缘过拖翻页；正文插图点击打开高清灯箱 |
| `vertical-scroll` | **上下滚动阅读** | 阅读模式 | 提供连续竖向滚动阅读模式（关闭后阅读器变为纯左右分页） |
| `bookmarks` | **书签** | 阅读工具 | 顶栏一键收藏 + 底栏书签列表面板，使用 `PluginStorage` 零迁移持久化 |
| `in-book-search` | **书内全文搜索** | 阅读工具 | 顶栏全文检索入口，跨章节高亮匹配片段并一键跳转 |

---

## 插件接口支持哪 6 类扩展？

所有插件均只需实现 `pluginapi/SuDuPlugin.kt`（所有钩子默认空实现，按需重写）：
1. **书籍格式 (`bookFormats`)**：接入 CBZ/ZIP 漫画包、PDF、Markdown 等新格式，自动融入导书、文件夹扫描与打开流程。
2. **内容管道 (`contentTransformers`)**：在章节渲染前拦截处理 `ContentBlock`（如繁简转换、广告净化、词汇替换、批注注入）。
3. **阅读模式 (`readerViewports`)**：注册全新阅读视图（如日漫从右到左翻页、条漫无缝拼接、平板双栏）。
4. **单页与看图拦截 (`paginatedPageInterceptors` / `inlineImageOverlayHandler`)**：接管特定页面手势与插图浮层。
5. **阅读器 UI 与主题 (`readerActions` / `readerPanels` / `readerOverlays` / `readerThemes`)**：向顶栏/底栏注入按钮、弹出面板、悬浮层（TTS 播放条/番茄钟）或自定义配色主题。
6. **书架扩展与插件存储 (`bookshelfTopActions` / `bookshelfBookActions` / `PluginStorage`)**：扩展书架菜单，并使用按 `pluginId` 自动隔离的持久化存储（**无需改动 Room 数据库迁移**）。

---

## 用 Vibe-Coding 改造你的专属阅读器

1. Clone 本仓库并用你喜欢的 AI 编程工具打开（仓库根目录的 [`AGENTS.md`](AGENTS.md) 已写好完整架构地图与插件模板，AI 会自动遵守边界）。
2. 直接告诉 AI 你想加什么，例如：
   - *“请阅读 `AGENTS.md`，在 `plugins/cbz/` 下写一个 CBZ/ZIP 漫画包格式插件并注册到 `PluginCatalog.kt`。”*
   - *“请阅读 `AGENTS.md`，在 `plugins/tts/` 下写一个基于 Android `TextToSpeech` 的离线听书插件，带悬浮播放控制条。”*
   - *“请阅读 `AGENTS.md`，在 `plugins/timer/` 下写一个阅读计时与番茄钟浮层插件，并用 `PluginStorage` 记录每日阅读分钟数。”*
   - *“请阅读 `AGENTS.md`，在 `plugins/rtl_manga/` 下写一个从右到左翻页的日漫阅读模式插件。”*
3. 构建安装：
   ```powershell
   .\gradlew.bat testDebugUnitTest
   .\gradlew.bat assembleDebug
   ```
4. 在 App 内打开 **设置 → 插件管理**，即可像家里的电闸一样自由开关每个插件（修改后点击「立即重启」生效）。

---

## 隐私与离线约定

素读核心默认 **零网络权限**（`AndroidManifest.xml` 中不声明 `INTERNET`）。若你计划通过 vibecoding 增加联网插件（如 AI 伴读、WebDAV 同步、在线书源），只需在 `AndroidManifest.xml` 中按需补充 `android.permission.INTERNET` 即可。
