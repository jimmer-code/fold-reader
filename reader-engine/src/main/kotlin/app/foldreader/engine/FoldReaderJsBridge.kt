package app.foldreader.engine

import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import app.foldreader.core.EpubArchive
import app.foldreader.core.EpubPackage
import app.foldreader.core.FootnoteResolver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Small, versioned JavaScript bridge. Every callback is marshalled back to the
 * main thread before it reaches Compose, while footnote parsing runs on IO.
 */
class FoldReaderJsBridge(
    private val source: ReaderSessionSource,
    private val primaryArchive: EpubArchive,
    private val secondaryArchive: EpubArchive?,
    private val swapSides: () -> Boolean,
    private val onPageStateChanged: (ReaderPageState) -> Unit,
    private val onToggleHud: () -> Unit,
    private val onFootnoteClicked: (app.foldreader.core.FootnoteContent) -> Unit,
    private val onRequestNextChapter: () -> Unit,
    private val onRequestPrevChapter: () -> Unit,
    private val onSelection: (TextSelection) -> Unit,
    private val onHighlightClick: (Long) -> Unit,
    private val onInternalLinkClicked: (chapterIndex: Int, fragment: String?, side: String) -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val spineCount = source.primaryPackage.spine.size

    @JavascriptInterface
    fun onSelection(payload: String) {
        val selection = ReaderJson.decodeSelection(payload) ?: return
        val book = if (selection.secondary) source.secondaryPackage ?: return else source.primaryPackage
        if (selection.locator.chapterIndex in book.spine.indices) {
            mainHandler.post { onSelection(selection) }
        }
    }

    @JavascriptInterface
    fun onHighlightClick(id: String) {
        val key = id.toLongOrNull() ?: return
        mainHandler.post { onHighlightClick(key) }
    }

    @JavascriptInterface
    fun onPageState(serializedState: String) {
        val state = ReaderJson.decodePageStateOrNull(serializedState) ?: return
        val normalized = state.copy(
            progressInChapter = ReaderProgress.clampChapterProgress(state.progressInChapter),
            overallProgress = ReaderProgress.overallProgress(
                chapterIndex = state.chapterIndex,
                progressInChapter = state.progressInChapter,
                spineCount = spineCount,
            ),
        )
        mainHandler.post { onPageStateChanged(normalized) }
    }

    @JavascriptInterface
    fun onToggleHud() {
        mainHandler.post(onToggleHud)
    }

    @JavascriptInterface
    fun onRequestNextChapter() {
        mainHandler.post(onRequestNextChapter)
    }

    @JavascriptInterface
    fun onRequestPrevChapter() {
        mainHandler.post(onRequestPrevChapter)
    }

    @JavascriptInterface
    fun onInternalLinkClicked(side: String, chapterHref: String, targetHref: String) {
        val packageAndArchive = archiveAndPackageForSide(side) ?: return
        val (archive, pkg) = packageAndArchive
        val targetPath = targetHref.substringBefore('#').substringBefore('?')
        val targetFragment = targetHref.substringAfter('#', missingDelimiterValue = "").ifBlank { null }
        val resolvedPath = if (targetPath.isBlank()) {
            chapterHref
        } else {
            archive.resolveRelative(chapterHref, targetPath)
        }
        val match = pkg.spine.indexOfFirst { spineItem ->
            val spineHref = spineItem.href.trimStart('/')
            val candidate = resolvedPath.trimStart('/')
            spineHref == candidate ||
                spineHref.substringAfterLast('/') == candidate.substringAfterLast('/')
        }
        if (match >= 0) {
            val callbackIndex = if (pkg === source.secondaryPackage) {
                mapRightChapterToLeft(match, pkg)
            } else {
                match
            }
            mainHandler.post { onInternalLinkClicked(callbackIndex, targetFragment, side) }
        }
    }

    @JavascriptInterface
    fun onFootnoteClicked(side: String, chapterHref: String, targetHref: String, linkText: String) {
        val packageAndArchive = archiveAndPackageForSide(side) ?: return
        val (archive, _) = packageAndArchive
        ioScope.launch {
            val content = FootnoteResolver.resolve(
                archive = archive,
                currentChapterHref = chapterHref,
                targetHref = targetHref,
                linkLabel = linkText,
            ) ?: return@launch
            mainHandler.post { onFootnoteClicked(content) }
        }
    }

    fun close() {
        ioScope.cancel()
        mainHandler.removeCallbacksAndMessages(null)
    }

    private fun archiveAndPackageForSide(side: String): Pair<EpubArchive, EpubPackage>? {
        val rightSide = side.equals("right", ignoreCase = true)
        val useSecondary = if (rightSide) !swapSides() else swapSides()
        return if (useSecondary) {
            val archive = secondaryArchive ?: return null
            val pkg = source.secondaryPackage ?: return null
            archive to pkg
        } else {
            primaryArchive to source.primaryPackage
        }
    }

    private fun mapRightChapterToLeft(rightIndex: Int, rightPackage: EpubPackage): Int {
        val leftPackage = source.primaryPackage
        val rightHref = rightPackage.spine.getOrNull(rightIndex)?.href?.trimStart()
        if (!rightHref.isNullOrBlank()) {
            leftPackage.spine.indexOfFirst { it.href.trimStart('/') == rightHref.trimStart('/') }
                .takeIf { it >= 0 }
                ?.let { return it }
        }
        if (rightPackage.spine.size <= 1 || leftPackage.spine.size <= 1) return 0
        return (rightIndex.toDouble() * (leftPackage.spine.lastIndex.toDouble() / rightPackage.spine.lastIndex))
            .toInt()
            .coerceIn(0, leftPackage.spine.lastIndex)
    }
}
