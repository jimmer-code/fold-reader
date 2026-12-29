# FoldReader（对页）需求与架构规格书 SPEC.md

> 版本 v0.2 | 2026-12-30 | 唯一需求与接口真相源。
> 目标设备：小米 18 Fold（国行 HyperOS，无 Google 服务，外屏 `1168×1712 @ 440dpi`，内屏 `2364×1672 @ 440dpi`）。

## 1. 一句话定位

专为大折叠屏打造的**纯离线本地 EPUB 阅读器**。核心亮点只有两件做到极致的事：
1. **内屏真双页（纸书展开模式）**：左右双栏真实翻页，尊重折叠屏中缝（Hinge），绝不切碎公式/图片/表格。
2. **中英译本左右对照（像素级段落齐平翻页）**：左页原文、右页译文，同段落顶部严格水平齐平，翻页零漂移；合上外屏无缝切回单栏且精确保留阅读锚点。

第一版聚焦阅读本体，**不做** Mac 服务端同步、不做云同步、不做划线/查词（放二期）。

## 2. 核心设计原则

- **零解压秒开**：EPUB 书库里包含高达 3,600+ 张公式图片的大书（如 *The Elements of Quantitative Investing*）。严禁导入时解压全部文件到磁盘；必须通过 `ZipFile` 索引 + `shouldInterceptRequest` 虚拟域名直接按需流式读取。
- **双语对齐双策略**：
  1. **精确 1:1 结构对齐（Structural）**：针对 `immersive-read-rea` 译出的中英文成对 EPUB（实测内部 XHTML 文件名、DOM 树和元素 `id` 100% 相同），按顺序为所有可读块级节点注入确定性 `data-fr-block="b0", "b1"...`，零误差精确配对。
  2. **异构 EPUB 兜底对齐（Fallback）**：针对第三方不同出版商的中英文 EPUB 对，按目录/相对位置匹配章节，再在章内用改进的 Gale-Church 动态规划（考虑中英字符长度比 ~2.8:1 与标题/引文标签权重）生成 1:1 / 1:2 / 2:1 对齐组。
- **双语翻页零漂移**：中英对照模式在单 WebView 内构建对称双栏行网格（每对 `(leftBlock, rightBlock)` 同行顶部对齐），再用确定性 JS 分页器按可视高度切分为离散 `.fr-spread` 页面水平翻页，彻底消灭双 WebView 滚动漂移问题。超长单体块安全拆分，不丢文字。
- **内外屏无缝衔接**：任何阅读位置统一由 `ReadingLocator(chapterIndex, blockId, charOffset, progressInChapter)` 表达。折叠/展开、横竖屏切换、改字号、切模式（单页 ↔ 双页 ↔ 中英对照）均自动恢复到同一段落。
- **克制的排版与视觉**：中性极简纸墨审美，4 套护眼主题（纸白 / 暖米 / 墨灰 / 纯夜），0.5dp 细边框，无花哨装饰与多余动画（翻页 220ms ease-out 或瞬切可选），数字用等宽对齐。

## 3. 模块划分与契约

Gradle 多模块（Kotlin 2.3.10 + AGP 9.0.0 + Compose BOM 2026.01.01 + JDK 21，包名 `app.foldreader`）：

```
:core-epub (纯 Kotlin JVM)
    ↑
:reader-engine (Android Library — WebView 双栏/双语排版引擎)
    ↑
:app (Android Application — Room + SAF 导入 + 书架 + 阅读壳 + 设置)
```

### 3.1 `:core-epub` 职责与公开接口（包 `app.foldreader.core`）
- `EpubBookParser`：直接读取 `File`（`ZipFile`），解析 `META-INF/container.xml` → `.opf` → 元数据（标题、作者、语言、唯一标识、封面 href）、manifest、spine、目录树（优先 EPUB 3 `nav.xhtml`，回退 EPUB 2 `toc.ncx`，再回退 spine）。
- `EpubArchive`：线程安全封装 `ZipFile`，提供 `listEntries()`、`readBytes(normalizedPath)`、`resolveRelative(basePath, relativeHref)`、`extractCover()`。
- `BlockAnnotator`：用轻量安全 XML/HTML 解析器（兼容 HTML5 实体与非严格 XHTML）提取可读块级元素，为每个块打上确定性 `data-fr-block="b{N}"` 并保留原始内联格式（公式 MathML、图片、上标脚注链接、代码、表格）。
- `BilingualAligner`：输入左/右两本 `EpubPackage` + `EpubArchive`，自动判定：
  - `AlignmentStrategy.STRUCTURAL_EXACT`（spine 数量相同且章节块结构一致/高度吻合）；
  - `AlignmentStrategy.FALLBACK_DP`（章节映射 + Gale-Church 风格 DP 段落对齐）。
  输出 `ChapterAlignment(leftChapterIndex, rightChapterIndex, strategy, rows: List<AlignedRow>)`，每行含 `rowId`, `leftBlocks: List<BlockFragment>`, `rightBlocks: List<BlockFragment>`。
- `FootnoteResolver`：给定章节路径与点击的链接 `href`（同文件 `#fn1` 或跨文件 `notes.xhtml#fn1`），识别是否为脚注/尾注并返回清洗后的脚注标题 + HTML 片段（不跳转阅读位置）。
- `BookPairMatcher`：根据书名标准化（去中英文括号后缀、作者后缀）、作者、以及可选的 spine/文件名重合度，给出双语配对推荐分数。

### 3.2 `:reader-engine` 职责与公开接口（包 `app.foldreader.engine`）
- `ReaderMode`：`SINGLE_PAGE`（单页）、`DUAL_PAGE`（内屏真双页纸书）、`BILINGUAL_SIDE_BY_SIDE`（内屏中英左右对照）、`BILINGUAL_INTERLEAVED`（外屏逐段穿插对照）。
- `ReaderTheme`：`PAPER`（纸白 `#FAF9F6` / `#1C1B18`）、`SEPIA`（暖米 `#F4ECD8` / `#2B251D`）、`DIM`（墨灰 `#232426` / `#D6D4CE`）、`DARK`（纯夜 `#0E0F10` / `#C8C6C0`）。
- `ReaderTypographyConfig`：`fontSizeSp`, `lineHeight`, `marginHorizontalDp`, `marginVerticalDp`, `hingeGutterDp`, `swapBilingualSides`, `animatePageTurn`, `theme`。
- `EpubVirtualServer`：基于 `WebViewClient.shouldInterceptRequest` 拦截 `https://book.foldreader.local/`：
  - `/primary/<entryPath>` 与 `/secondary/<entryPath>` 直接从对应 `EpubArchive` 零解压读取图片、CSS、字体等资源；
  - `/shell/single.html`、`/shell/dual.html`、`/shell/bilingual.html` 加载内置排版内核；
  - `/api/chapter-data?index=N`（或通过安全 JSON 注入）把经过 `BlockAnnotator` / `BilingualAligner` 处理后的章节内容及相对资源基准 URL 喂给前端分页引擎。
- `FoldReaderWebView`（Android View + Compose 包装 `FoldReaderCanvas`）：
  - **单页 / 真双页模式**：基于 CSS Multi-Column 精确分页（`column-width` + `column-gap` 匹配 `hingeGutterDp`），双页模式下页码按 2 页（1 spread）步进；强制 `img, svg, table, pre, figure { max-width: 100%; max-height: calc(100vh - var(--v-chrome)); break-inside: avoid; }` 防止撕裂。
  - **中英左右对照模式**：将 `AlignedRow` 渲染为左右严格齐平的行，再由确定性 JS 分页器按可视页高切分为离散 `.fr-spread` 全屏页；点击任一侧段落轻高亮对应译文/原文，长按/点击脚注经 JS Bridge 回调 `onFootnoteClick(FootnoteContent)`。
  - **手势与翻页**：左区点击上一页、右区点击下一页、中区点击呼出/隐藏 HUD、左右滑动翻页、支持外部传入 `nextPage()` / `prevPage()`（供音量键调用）。跨章自动衔接（第一章末下一页进第二章第一页，反之回上一章末页）。
  - **页眉页脚**：内置极简微弱运行页眉（书名/章名）与页脚（当前章页码 + 全书进度百分比），高度克制不抢正文。

### 3.3 `:app` 职责（包 `app.foldreader.app`）
- **本地存储（Room + DataStore）**：
  - `BookEntity`：导入后复制到 `filesDir/books/<sha256>.epub`（按 SHA-256 去重），封面缓存 `filesDir/covers/<sha256>.jpg`，记录 `pairedBookId`、上次 `ReadingLocator`、阅读模式偏好、导入与最近打开时间。
  - `BookmarkEntity`：书签（章节号、blockId、章节名、摘录、时间）。
  - `ReaderPreferencesStore`：DataStore 保存主题、字号、行距、边距、中缝宽、双语左右顺序、外屏双语策略、音量键翻页、屏幕常亮。
- **SAF 本地导入与双语配对**：
  - 支持多选 `.epub` 文件导入（`OpenMultipleDocuments`）与整目录扫描导入（`OpenDocumentTree`），后台协程进度提示 + 去重。
  - 支持书架长按/菜单**手动配对/解绑双语书**，也支持直接「为本书导入对照译本/原版」；导入多本或存在高分匹配时在书架顶部展示克制的「发现可配对中英文书」建议条，一键配对。
- **自适应折叠屏 UI（小米 18 Fold）**：
  - 使用 `androidx.window` 监听 `WindowLayoutInfo` / `FoldingFeature`（准确识别中缝位置、宽度与展开态）及窗口宽度断点（`>= 600dp` 视为内屏大屏）。
  - **书架页**：外屏 2 列卡片/列表切换，内屏 4 列精致书架网格；已配对的双语书显示精致「双语」标识（点击默认进入双语对照，也可切单语）；支持搜索书名/作者、按最近阅读/书名排序、删除书籍。
  - **阅读页**：全屏沉浸（隐藏系统状态栏/导航栏，点中区呼出 HUD）；顶部栏含返回、标题、模式切换（单页 / 真双页 / 中英对照 / 外屏逐段对照）、左右互换、书签、目录；底部栏含章内进度条、上一章/下一章、排版设置面板。
  - **目录与书签抽屉**：内屏侧滑双 Tab 抽屉，外屏底部/全屏抽屉，支持多级折叠目录跳转。
  - **脚注浮层**：点击正文脚注后以克制卡片浮在当前页面上方，可滚动查看完整脚注，关闭回到原地。
- **测试与截图验收**：
  - `:core-epub` 纯 JVM 单元测试（合成 EPUB2/3、1:1 对齐、异构 DP 对齐、脚注、配对算法）。
  - `:reader-engine` 与 `:app` 单元测试 + Compose UI 测试 + 支持小米 18 Fold 外屏（`1168×1712`）与内屏（`2364×1672`）双分辨率截图验收。

## 4. 非目标（第一版明确不做）

- 不做 Mac 服务端 / 网络同步 / 云盘（纯手机本地离线）。
- 不做划线高亮、笔记导出、内置词典与在线翻译（二期再加）。
- 不做 PDF / MOBI / AZW3 解析（专注把 EPUB 2/3 做到极致）。
- 不依赖 Google Play Services（国行小米 18 Fold 离线可用）。

## 5. v0.2 阅读、检索与笔记

- `:core-epub` 按章从 `EpubArchive` 读取文本。检索与正文复用块编号，`charOffset` 按块内 DOM 文本的 UTF-16 代码单元计数。每条结果含章节、阅读进度、摘要与命中范围。
- `:reader-engine` 支持选文和整段划线，提供琥珀、青灰、苔绿、朱砂四种颜色。双语划线保留选文所属版本和对侧摘录，互换左右后仍可点击编辑。定位命中时短暂高亮。长代码可跨页，宽表格在页内滚动，公式图片按页缩放。
- `:app` 通过 Room 1 → 2 迁移保留书库、进度、配对和书签。阅读索引新增「笔记与划线」和「全书搜索」，支持按章浏览、关键词筛选、双书搜索和跳转。通过 SAF `CreateDocument` 导出本书和配对书的 Markdown 笔记。
- 书架置顶最近阅读，显示进度和本地统计。正文就绪后按阅读页前台活跃时间累计时长，在章节末页停留 300 毫秒即记录完成，按书籍和章节去重。
