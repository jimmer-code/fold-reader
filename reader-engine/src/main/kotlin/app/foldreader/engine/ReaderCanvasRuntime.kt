package app.foldreader.engine

import android.annotation.SuppressLint
import android.graphics.Color
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import app.foldreader.core.FootnoteContent
import app.foldreader.core.ReadingLocator
import kotlinx.serialization.builtins.serializer

@Composable
@SuppressLint("SetJavaScriptEnabled")
internal fun ReaderCanvasRuntime(
    source: ReaderSessionSource,
    mode: ReaderMode,
    typography: ReaderTypographyConfig,
    initialLocator: ReadingLocator,
    controller: ReaderController,
    onPageStateChanged: (ReaderPageState) -> Unit,
    onToggleHud: () -> Unit,
    onFootnoteClicked: (FootnoteContent) -> Unit,
    modifier: Modifier,
) {
    val context = LocalContext.current
    val latestPageState = rememberUpdatedState(onPageStateChanged)
    val latestToggleHud = rememberUpdatedState(onToggleHud)
    val latestFootnote = rememberUpdatedState(onFootnoteClicked)
    val currentMode = rememberUpdatedState(mode)
    val currentTypography = rememberUpdatedState(typography)
    var pageReady by remember { mutableStateOf(false) }
    var skipNextModeSync by remember { mutableStateOf(true) }
    val currentChapter = remember { mutableIntStateOf(initialLocator.chapterIndex) }

    val server = remember(
        source.primaryFile,
        source.primaryPackage,
        source.secondaryFile,
        source.secondaryPackage,
    ) {
        EpubVirtualServer(
            context = context,
            primaryFile = source.primaryFile,
            primaryPackage = source.primaryPackage,
            secondaryFile = source.secondaryFile,
            secondaryPackage = source.secondaryPackage,
        )
    }
    lateinit var webViewRef: WebView
    val bridge = remember(server) {
        FoldReaderJsBridge(
            source = source,
            primaryArchive = server.primaryArchive,
            secondaryArchive = server.secondaryArchive,
            swapSides = { currentTypography.value.swapBilingualSides },
            onPageStateChanged = { state ->
                currentChapter.intValue = state.chapterIndex
                latestPageState.value(state)
            },
            onToggleHud = { latestToggleHud.value() },
            onFootnoteClicked = { content: FootnoteContent -> latestFootnote.value(content) },
            onRequestNextChapter = {
                val next = currentChapter.intValue + 1
                if (next < maxOf(1, source.primaryPackage.spine.size)) {
                    evaluate(webViewRef, "window.FoldReaderHost && window.FoldReaderHost.goToChapter($next, null);")
                }
            },
            onRequestPrevChapter = {
                val previous = (currentChapter.intValue - 1).coerceAtLeast(0)
                if (currentChapter.intValue > 0) {
                    evaluate(webViewRef, "window.FoldReaderHost && window.FoldReaderHost.goToChapter($previous, null, true);")
                }
            },
            onInternalLinkClicked = { chapterIndex, fragment, _ ->
                val fragmentJson = fragment?.let { ReaderJson.format.encodeToString(String.serializer(), it) } ?: "null"
                evaluate(webViewRef, "window.FoldReaderHost && window.FoldReaderHost.goToChapterAnchor($chapterIndex, $fragmentJson);")
            },
        )
    }
    val webView = remember(server, bridge) {
        WebView(context).apply {
            setBackgroundColor(Color.parseColor(typography.theme.backgroundHex))
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = false
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.setSupportZoom(false)
            settings.cacheMode = WebSettings.LOAD_NO_CACHE
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            webViewClient = server
            addJavascriptInterface(bridge, "FoldReader")
        }
    }
    webViewRef = webView

    DisposableEffect(server, bridge, webView) {
        server.onPageFinishedListener = { view, _ ->
            pageReady = true
            skipNextModeSync = true
            val config = ReaderJson.encodeConfig(
                ReaderWebConfig(
                    mode = currentMode.value,
                    typography = currentTypography.value,
                    initialLocator = initialLocator,
                    spineCount = maxOf(
                        source.primaryPackage.spine.size,
                        source.secondaryPackage?.spine?.size ?: 0,
                    ),
                    hasSecondary = source.secondaryPackage != null && source.secondaryFile != null,
                ),
            )
            evaluate(view, "window.FoldReaderHost && window.FoldReaderHost.configure($config);")
        }
        webView.loadUrl(EpubVirtualServer.SHELL_URL)
        controller.onNextPage = { evaluate(webView, "window.FoldReaderHost && window.FoldReaderHost.nextPage();") }
        controller.onPrevPage = { evaluate(webView, "window.FoldReaderHost && window.FoldReaderHost.prevPage();") }
        controller.onGoToChapter = { index, blockId ->
            val blockJson = blockId?.let { ReaderJson.format.encodeToString(String.serializer(), it) } ?: "null"
            evaluate(webView, "window.FoldReaderHost && window.FoldReaderHost.goToChapter($index, $blockJson);")
        }
        controller.onGoToProgressInChapter = { fraction ->
            evaluate(webView, "window.FoldReaderHost && window.FoldReaderHost.goToProgressInChapter(${fraction.coerceIn(0f, 1f)});")
        }
        controller.onReload = { webView.reload() }
        onDispose {
            controller.onNextPage = null
            controller.onPrevPage = null
            controller.onGoToChapter = null
            controller.onGoToProgressInChapter = null
            controller.onReload = null
            server.onPageFinishedListener = null
            bridge.close()
            server.close()
            webView.removeJavascriptInterface("FoldReader")
            webView.stopLoading()
            webView.destroy()
        }
    }

    LaunchedEffect(pageReady, mode, typography) {
        if (pageReady && !skipNextModeSync) {
            val modeJson = ReaderJson.encodeMode(mode)
            val typographyJson = ReaderJson.encodeTypography(typography)
            evaluate(
                webView,
                "window.FoldReaderHost && window.FoldReaderHost.setMode($modeJson, $typographyJson);",
            )
        } else if (pageReady) {
            skipNextModeSync = false
        }
    }

    AndroidView(
        factory = { webView },
        update = { view ->
            view.setBackgroundColor(Color.parseColor(typography.theme.backgroundHex))
        },
        modifier = modifier,
    )
}

private fun evaluate(webView: WebView?, script: String) {
    if (webView == null || script.isBlank()) return
    webView.post { webView.evaluateJavascript(script, null) }
}
