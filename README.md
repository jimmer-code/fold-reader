# 对页 · Fold Reader

[![License: MIT](https://img.shields.io/badge/license-MIT-lightgrey)](LICENSE) ![Android](https://img.shields.io/badge/platform-Android-3ddc84) ![Status](https://img.shields.io/badge/status-v0.1-orange)

专为折叠屏（小米 18 Fold）做的纯离线 EPUB 阅读器。打开内屏，就像翻开一本真正的纸书：左右两页并排排版；放进一本书的中英两个版本，可以左右逐段对齐着读。

## 有什么

- **真双页排版**：内屏按纸书的跨页方式左右两页排版。
- **中英对照**：自动配对同一本书的中英译本，左右段落齐平，读原文时随时对照译文。
- **完全离线**：不联网，也不依赖任何 Google 服务，书只存在你自己手机里。
- 四套护眼纸色主题，0.5dp 细边框，动效克制。

## 技术

- Kotlin 2.3 + Jetpack Compose + Room，只打 arm64-v8a。
- `:core-epub`：纯 Kotlin JVM 模块，负责 EPUB 解析、块标注、双语对齐、脚注和配对推荐。
- `:reader-engine`：WebView 虚拟资源服务和单页、双页、对照三种分页引擎。
- `:app`：书架、阅读页、折叠屏适配。
- 测试只使用代码生成的合成 EPUB，不用真实书籍。

## 构建

```bash
./gradlew assembleDebug test
```

需要 JDK 21。需求与架构见 [`SPEC.md`](SPEC.md)。

---

## English

**Fold Reader** is an offline EPUB reader for foldable phones. On the inner screen it lays books out as true two-page spreads, and it can pair a book's Chinese and English editions and align them paragraph by paragraph side by side. No network, no Google services. Kotlin + Compose, with a pure-JVM EPUB core and a WebView-based pagination engine. Early stage (v0.1).

## License

[MIT](LICENSE)
