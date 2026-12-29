package app.foldreader.engine

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.Rect
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.View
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
import app.foldreader.core.BilingualAligner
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
    highlights: List<ReaderHighlight>,
    onSelection: (TextSelection) -> Unit,
    onHighlightClick: (Long) -> Unit,
) {
    val context = LocalContext.current
    val latestPageState = rememberUpdatedState(onPageStateChanged)
    val latestToggleHud = rememberUpdatedState(onToggleHud)
    val latestFootnote = rememberUpdatedState(onFootnoteClicked)
    val latestSelection = rememberUpdatedState(onSelection)
    val latestClick = rememberUpdatedState(onHighlightClick)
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
            swapSides = {
                currentMode.value in listOf(ReaderMode.BILINGUAL_SIDE_BY_SIDE, ReaderMode.BILINGUAL_INTERLEAVED) &&
                    currentTypography.value.swapBilingualSides
            },
            onSelection = { latestSelection.value(it) },
            onHighlightClick = { latestClick.value(it) },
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
        object : WebView(context) {
            override fun startActionMode(callback: ActionMode.Callback, type: Int): ActionMode? {
                if (type != ActionMode.TYPE_FLOATING) return super.startActionMode(callback, type)
                return super.startActionMode(SelectionActions(callback, this), type)
            }
        }.apply {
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
                    spineCount = source.primaryPackage.spine.size,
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
        controller.onLocate = { locator, secondary, length ->
            val primaryIndex = if (secondary && source.secondaryPackage != null) {
                BilingualAligner.mapChapterIndex(source.secondaryPackage, source.primaryPackage, locator.chapterIndex)
            } else locator.chapterIndex
            val target = ReaderJson.encodeLocator(locator)
            val modeJson = ReaderJson.encodeMode(currentMode.value)
            val style = ReaderJson.encodeTypography(currentTypography.value)
            evaluate(webView, "window.FoldReaderHost?.locate($primaryIndex, $target, $secondary, $length, $modeJson, $style)")
        }
        controller.onReload = { webView.reload() }
        onDispose {
            controller.onNextPage = null
            controller.onPrevPage = null
            controller.onGoToChapter = null
            controller.onGoToProgressInChapter = null
            controller.onLocate = null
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

    LaunchedEffect(pageReady, highlights) {
        if (pageReady) {
            val json = ReaderJson.format.encodeToString(highlights)
            evaluate(webView, "window.FoldReaderHost?.setHighlights($json)")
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

private class SelectionActions(
    private val delegate: ActionMode.Callback,
    private val view: WebView,
) : ActionMode.Callback2() {
    override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
        if (!delegate.onCreateActionMode(mode, menu)) return false
        menu.add(Menu.NONE, SELECTION, 0, "划线")
        menu.add(Menu.NONE, PARAGRAPH, 1, "整段划线")
        return true
    }

    override fun onPrepareActionMode(mode: ActionMode, menu: Menu) = delegate.onPrepareActionMode(mode, menu)

    override fun onGetContentRect(mode: ActionMode, view: View, rect: Rect) {
        if (delegate is ActionMode.Callback2) delegate.onGetContentRect(mode, view, rect)
        else super.onGetContentRect(mode, view, rect)
    }

    override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
        if (item.itemId != SELECTION && item.itemId != PARAGRAPH) return delegate.onActionItemClicked(mode, item)
        view.evaluateJavascript("window.FoldReaderHost?.annotate(${item.itemId == PARAGRAPH})") { mode.finish() }
        return true
    }

    override fun onDestroyActionMode(mode: ActionMode) = delegate.onDestroyActionMode(mode)

    private companion object {
        const val SELECTION = 0x465201
        const val PARAGRAPH = 0x465202
    }
}
