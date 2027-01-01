# 素读 SuDu — 纯离线、可自由插拔外部插件的开源安卓阅读器

[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Offline](https://img.shields.io/badge/Network-100%25%20Offline-brightgreen.svg)](#隐私与离线承诺)
[![CI](https://github.com/SilasLevin/sudu-reader/actions/workflows/ci.yml/badge.svg)](https://github.com/SilasLevin/sudu-reader/actions/workflows/ci.yml)

> **一间已经能舒适入住的房子，同时预留了标准电路与开关 —— 既可以直接导入他人发布的 `.suduplugin` 插件包，也可以用 AI（Vibe-Coding）按自己的喜好随时加装、拆改任何功能。**

素读（SuDu）是一款 **100% 离线、零网络权限、零第三方重依赖**的原生安卓阅读器（Kotlin + Jetpack Compose）。
核心底座保持极简稳固，**书与漫画的差异化体验、扩展阅读模式与辅助工具全部通过统一的 `SuDuPlugin` 接口插件化**，支持可视化开关、免重编译导入外部 `.suduplugin` 插件包与启动崩溃熔断保护。

---

## 下载与安装

前往 [Releases 页面](https://github.com/SilasLevin/sudu-reader/releases/latest) 下载最新资产（所有历史版本均保留，最新为 **v1.1.0**，完全兼容 v1.0.0 `.suduplugin` 插件）：
- **`sudu-v1.1.0-preview.apk`**：安卓预览安装包（debug 签名，可直接安装体验，要求 Android 8.0 / API 26 及以上）。
- **`example.eink-theme-1.0.0.suduplugin`**：官方示例外部插件（墨水屏高对比主题 + 规则文本净化，未签名，可用于测试外部插件导入流程）。
- **`plugin-api-1.0.0.aar`**：独立的插件开发 SDK 包，供离线开发外部插件时 `compileOnly` 引用。

> 需要 CBZ 漫画包、PDF、Markdown、日漫/条漫模式、离线听书（TTS）、阅读统计、读书笔记、繁简转换或护眼主题包？前往官方插件合集 [**SuDu Plugins**](https://github.com/SilasLevin/sudu-plugins/releases) 或 [社区插件目录](https://github.com/SilasLevin/sudu-reader/discussions/categories/plugins) 下载 `.suduplugin` 并在 App 内直接导入！

首次安装打开 App 后，书架会自动导入图文并茂的内置引导书 **《欢迎来到素读》**（中/英文跟随系统语言），带你快速熟悉手势、导书、插件与 AI 定制玩法；你也可以随时长按移除，或在 **设置 → 使用指南** 一键重新打开。

---

## 核心底座 vs 内置示范插件

### 1. Core 核心底座（稳定承重结构）
- **本地书架**：SAF 单/多文件导入、文件夹递归导入、外部应用直开（`ACTION_VIEW`）、SHA-256 内容去重、自动与自定义封面、自定义分组（带计数）、批量多选移动/删除、书籍详情（含 TXT 编码热切换与进度重置）、搜索、排序（最近/添加/书名/进度）与网格/列表双视图。
- **格式引擎（`BookFormatRegistry`）**：原生内置纯 Kotlin **EPUB**（支持注音 `<ruby>`、`<pre>` 代码/诗歌换行与非 UTF-8 编码自动识别）与 **TXT**（UTF-8 / UTF-16 流式扫描与大文件切分 / GB18030 自动识别 + 中英文自动分章），外部格式插件按扩展名优先同级接入。
- **原生分页阅读器**：基于 Android `StaticLayout`（带页面布局缓存与原生正文两端对齐），支持目录跳转、带实时章节预览的全书加权进度条、跳转历史一键返回原位置、顶栏日/夜间主题一键切换、5 套护眼主题、字号/行距/段距/边距/字体/首行缩进/一键恢复默认排版、平移/覆盖/无动画翻页、独立亮度、音量键翻页与防息屏。
- **可视化插件宿主（设置 → 插件管理）**：内置插件与外部 `.suduplugin` 统一管理，支持多选插件包批量导入审核、按需启停并一键重启生效、以及一键复制无隐私泄露的环境诊断信息；未启用的插件启动时不加载、零界面入侵。

### 2. 首批内置示范插件（默认全部开启，可随时关闭）
| 插件 ID | 名称 | 分类 | 说明（同时作为 AI 改造样板） |
| --- | --- | --- | --- |
| `comic-viewer` | **漫画与插图缩放** | 漫画看图 | 整页漫画支持页内双指/双击缩放与边缘过拖翻页；正文插图点击打开高清灯箱 |
| `vertical-scroll` | **上下滚动阅读** | 阅读模式 | 提供连续竖向滚动阅读模式（关闭后阅读器变为纯左右分页） |
| `bookmarks` | **书签** | 阅读工具 | 顶栏一键收藏 + 底栏书签列表面板，使用 `PluginStorage` 零迁移持久化 |
| `in-book-search` | **书内全文搜索** | 阅读工具 | 顶栏全文检索入口，跨章节高亮匹配片段并一键跳转 |

---

## 独立外部插件生态（`.suduplugin`）

无需重新编译素读 App，即可在手机端直接安装、更新、卸载独立的 `.suduplugin` 插件包（**设置 → 插件管理 → 导入插件**，或在文件管理器/微信中点击插件包选择「用素读打开」）。

### 6 类扩展接口（`plugin-api`）
所有内置与外部插件均实现 [`plugin-api`](plugin-api/) 下的 `SuDuPlugin`（钩子默认空实现，按需重写）：
1. **书籍格式 (`bookFormats`)**：接入 CBZ/ZIP 漫画包、PDF、Markdown 等新格式，自动融入导书、文件夹扫描与打开流程。
2. **内容管道 (`contentTransformers`)**：在章节渲染前拦截处理 `ContentBlock`（繁简转换、广告净化、词汇替换、批注注入）。
3. **阅读模式 (`readerViewports`)**：注册全新阅读视图（日漫从右到左翻页、条漫无缝拼接、平板双栏）。
4. **单页与看图拦截 (`paginatedPageInterceptors` / `inlineImageOverlayHandler`)**：接管特定页面手势与插图浮层。
5. **阅读器 UI 与主题 (`readerActions` / `readerPanels` / `readerOverlays` / `readerThemes`)**：向顶栏/底栏注入按钮、弹出面板、悬浮层（TTS 播放条/番茄钟）或自定义配色主题。
6. **书架扩展与插件存储 (`bookshelfTopActions` / `bookshelfBookActions` / `PluginStorage`)**：扩展书架菜单，使用按 `pluginId` 隔离的持久化存储（**无需改动 Room 数据库迁移**），并可通过 `PluginContext.openAsset()` 读取随包静态资产。

### 安全与稳定性机制
- **ECDSA P-256 签名与 TOFU 校验**：首次安装签名插件后记录作者公钥指纹，后续同 ID 更新必须匹配同一签名，防篡改与伪冒；未签名包会明确提示 SHA-256 与风险确认。
- **内部包加载隔离**：通过 `CoreBlockingClassLoader` 阻止外部插件访问 `com.sudu.reader.core.*` 与内置插件内部实现。
- **启动崩溃熔断安全模式**：若外部插件导致连续启动异常，安全模式会自动暂停所有外部插件，确保你始终能进入书架并排查、关闭或卸载问题插件。

---

## 社区插件去哪找 / 怎么发布？

我们采用**「插件包各自托管，插件目录集中汇总」**的轻量模式：

- **浏览与下载插件**：打开 App 内 **设置 → 插件管理**，点击右上角「社区插件目录」图标，或直接访问 [GitHub Discussions · Plugins](https://github.com/SilasLevin/sudu-reader/discussions/categories/plugins)。
- **发布你的插件（3 步）**：
  1. 使用 [`plugin-sdk-template/`](plugin-sdk-template/) 模板开发插件（独立仓库可引用 JitPack 坐标 `com.github.SilasLevin.sudu-reader:plugin-api:v1.0.0`，或从 Releases 下载 `plugin-api-1.0.0.aar` 放入 `libs/`）。
  2. 运行 `generatePluginKey`（仅首次）与 `packageSuduPlugin` 打包并签名 `.suduplugin`（切勿提交 `signing/plugin-private.p8`），将插件包上传到**你自己 GitHub 仓库的 Releases**。
  3. 前往本仓库 [Discussions · Plugins](https://github.com/SilasLevin/sudu-reader/discussions/categories/plugins) 按表单模板发帖，填入简介、截图、Release 下载链接与公钥指纹即可被社区用户发现。

---

## 用 AI（Vibe-Coding）定制你的专属插件

即使不熟悉安卓开发，也可以在 App 内打开 **设置 → 插件管理**，滑到底部找到 **「用 AI 定制 .suduplugin 插件」** 卡片：
1. 点击 **复制提示词**（已预填本仓库地址、架构约束与打包命令），粘贴给你常用的 AI 编程助手。
2. 在末尾写下你的想法，例如：
   - *“开发一个支持 CBZ/ZIP 漫画包的格式插件，打包成 `.suduplugin`。”*
   - *“做一个基于 Android `TextToSpeech` 的离线听书插件，带悬浮播放控制条。”*
   - *“做一个阅读计时与番茄钟浮层插件，并用 `PluginStorage` 记录每日阅读分钟数。”*
   - *“做一个从右到左翻页的日漫阅读模式插件。”*
3. 把 AI 生成的 `.suduplugin` 传到手机导入并重启即可生效。如果你想直接改造整个 App，也可以克隆本仓库并让 AI 先阅读 [`AGENTS.md`](AGENTS.md)。

---

## 从源码构建

### Windows（PowerShell）
```powershell
.\gradlew.bat :plugin-api:testDebugUnitTest :plugin-api:publishToMavenLocal
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
.\gradlew.bat -p plugin-sdk-template testDebugUnitTest packageSuduPlugin
```

### macOS / Linux
```bash
./gradlew :plugin-api:testDebugUnitTest :plugin-api:publishToMavenLocal
./gradlew :app:testDebugUnitTest :app:assembleDebug
./gradlew -p plugin-sdk-template testDebugUnitTest packageSuduPlugin
```

---

## 问题反馈与交流

- **Bug 反馈与功能建议**：前往 [GitHub Issues](https://github.com/SilasLevin/sudu-reader/issues/new/choose) 选择对应表单提交（如遇外部插件加载报错，可在 App 内 **设置 → 插件管理 → 查看错误 → 复制日志** 后粘贴到表单中）。
- **社区插件广场**：浏览或发布 `.suduplugin` 插件请前往 [Discussions · Plugins](https://github.com/SilasLevin/sudu-reader/discussions/categories/plugins)。
- **使用答疑与讨论**：前往 [GitHub Discussions](https://github.com/SilasLevin/sudu-reader/discussions) 交流使用技巧与 AI 改造经验。

---

## 隐私与离线承诺

素读核心在 `AndroidManifest.xml` 中**不声明任何网络权限（无 `INTERNET`）**，所有书籍、阅读进度、书签与外部插件数据均 100% 保存在你的设备本地。若你希望自行二次开发联网功能（如 AI 伴读、WebDAV 同步、在线书源），可按需在 `AndroidManifest.xml` 中自行补充权限。

## 开源协议

本项目基于 [MIT License](LICENSE) 开源。
