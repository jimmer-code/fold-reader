# fold-reader（对页）

专为小米 18 Fold 打造的纯离线本地 EPUB 阅读器：内屏真双页纸书排版 + 中英译本左右段落齐平对照。

- 需求与架构唯一真相源：[`SPEC.md`](SPEC.md)。不要擅自增减第一版范围。
- 隐私红线：用户个人书库（`~/workspace/读书/`）里的真实图书**绝不进 Git**；所有自动化测试必须使用代码生成的合成 EPUB fixture。
- 技术栈：Gradle 多模块，Kotlin 2.3.10，AGP 9.0.0（内置 Kotlin），Compose BOM 2026.01.01，Room 2.8.4 + KSP 2.3.4，JDK 21，包名 `app.foldreader`，只打 `arm64-v8a`，零 Google 服务依赖。
- 模块边界（严格遵守，并发开发不越界）：
  - `:core-epub`：纯 Kotlin JVM 模块（无 Android 依赖），负责 EPUB 解析、块标注、双语对齐、脚注解析、配对推荐。
  - `:reader-engine`：Android Library 模块，负责 WebView 虚拟资源服务、单页/真双页/中英左右齐平分页引擎与 JS Bridge。
  - `:app`：Android App 模块，负责 Room、DataStore、SAF 导入、书架、阅读页 HUD、折叠屏适配与截图测试。
- 构建与检查：`./gradlew assembleDebug test`（拉依赖需代理 `127.0.0.1:7890`）。
- 界面风格：中性极简纸墨审美，不用 `·` 作花哨分隔符（保持干净间距或 `|`），细边框 `0.5dp`，4 套护眼纸色主题，克制动效。
