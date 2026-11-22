package app.foldreader.engine

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.foldreader.core.AlignmentStrategy
import app.foldreader.core.EpubPackage
import app.foldreader.core.FootnoteContent
import app.foldreader.core.ReadingLocator
import kotlinx.serialization.Serializable
import java.io.File

@Serializable
enum class ReaderMode {
    SINGLE_PAGE,
    DUAL_PAGE,
    BILINGUAL_SIDE_BY_SIDE,
    BILINGUAL_INTERLEAVED,
}

@Serializable
enum class ReaderTheme(
    val displayName: String,
    val backgroundHex: String,
    val surfaceHex: String,
    val textHex: String,
    val mutedTextHex: String,
    val borderHex: String,
    val accentHex: String,
    val isDark: Boolean,
) {
    PAPER("纸白", "#FAF9F6", "#F2F0EA", "#1C1B18", "#6B6860", "#E2DFD7", "#2B59C3", false),
    SEPIA("暖米", "#F4ECD8", "#EAE0C8", "#2B251D", "#6F6455", "#DDD1B6", "#8B4A1E", false),
    DIM("墨灰", "#232426", "#2B2D30", "#D6D4CE", "#8F8D86", "#3A3C40", "#D9A05B", true),
    DARK("纯夜", "#0E0F10", "#17191B", "#C8C6C0", "#7D7B75", "#26282B", "#E0A85C", true),
}

@Serializable
data class ReaderTypographyConfig(
    val fontSizeSp: Float = 18f,
    val lineHeight: Float = 1.65f,
    val marginHorizontalDp: Int = 24,
    val marginVerticalDp: Int = 20,
    val hingeGutterDp: Int = 36,
    val swapBilingualSides: Boolean = false,
    val animatePageTurn: Boolean = true,
    val theme: ReaderTheme = ReaderTheme.PAPER,
)

@Serializable
data class ReaderPageState(
    val chapterIndex: Int = 0,
    val chapterTitle: String = "",
    val pageInChapter: Int = 0,
    val totalPagesInChapter: Int = 1,
    val spreadStep: Int = 1,
    val progressInChapter: Float = 0f,
    val overallProgress: Float = 0f,
    val anchorBlockId: String? = null,
    val alignmentStrategy: AlignmentStrategy? = null,
)

data class ReaderSessionSource(
    val primaryFile: File,
    val primaryPackage: EpubPackage,
    val secondaryFile: File? = null,
    val secondaryPackage: EpubPackage? = null,
)

class ReaderController {
    internal var onNextPage: (() -> Unit)? = null
    internal var onPrevPage: (() -> Unit)? = null
    internal var onGoToChapter: ((Int, String?) -> Unit)? = null
    internal var onGoToProgressInChapter: ((Float) -> Unit)? = null
    internal var onReload: (() -> Unit)? = null

    fun nextPage() {
        onNextPage?.invoke()
    }

    fun prevPage() {
        onPrevPage?.invoke()
    }

    fun goToChapter(chapterIndex: Int, blockId: String? = null) {
        onGoToChapter?.invoke(chapterIndex, blockId)
    }

    fun goToProgressInChapter(fraction: Float) {
        onGoToProgressInChapter?.invoke(fraction.coerceIn(0f, 1f))
    }

    fun reload() {
        onReload?.invoke()
    }
}

@Composable
fun FoldReaderCanvas(
    source: ReaderSessionSource,
    mode: ReaderMode,
    typography: ReaderTypographyConfig,
    initialLocator: ReadingLocator,
    controller: ReaderController,
    onPageStateChanged: (ReaderPageState) -> Unit,
    onToggleHud: () -> Unit,
    onFootnoteClicked: (FootnoteContent) -> Unit,
    modifier: Modifier = Modifier,
) {
    ReaderCanvasRuntime(
        source = source,
        mode = mode,
        typography = typography,
        initialLocator = initialLocator,
        controller = controller,
        onPageStateChanged = onPageStateChanged,
        onToggleHud = onToggleHud,
        onFootnoteClicked = onFootnoteClicked,
        modifier = modifier,
    )
}
