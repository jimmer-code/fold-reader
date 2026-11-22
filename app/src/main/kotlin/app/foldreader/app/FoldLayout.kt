package app.foldreader.app

import android.app.Activity
import android.graphics.Rect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.window.layout.DisplayFeature
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import app.foldreader.engine.ReaderMode
import kotlinx.coroutines.flow.collectLatest

data class FoldLayoutState(
    val windowWidthDp: Float = 0f,
    val isExpandedInnerScreen: Boolean = false,
    val isVerticalHinge: Boolean = false,
    val hingeWidthDp: Float = 0f,
    val hingeBounds: Rect? = null,
) {
    val isOuterScreen: Boolean get() = !isExpandedInnerScreen
    val isInnerScreen: Boolean get() = isExpandedInnerScreen
    val hasVerticalHinge: Boolean get() = isVerticalHinge

    constructor(
        windowWidthDp: Int,
        isExpandedInnerScreen: Boolean = windowWidthDp >= 600,
        isVerticalHinge: Boolean = false,
        hingeWidthDp: Float = 0f,
        hingeBounds: Rect? = null,
    ) : this(
        windowWidthDp = windowWidthDp.toFloat(),
        isExpandedInnerScreen = isExpandedInnerScreen,
        isVerticalHinge = isVerticalHinge,
        hingeWidthDp = hingeWidthDp,
        hingeBounds = hingeBounds,
    )

    companion object {
        fun from(
            windowWidthDp: Float,
            displayFeatures: List<DisplayFeature> = emptyList(),
            density: Float = 1f,
        ): FoldLayoutState {
            val foldingFeature = displayFeatures.filterIsInstance<FoldingFeature>()
                .firstOrNull { it.orientation == FoldingFeature.Orientation.VERTICAL }
            val widthPx = foldingFeature?.bounds?.width()?.toFloat() ?: 0f
            return FoldLayoutState(
                windowWidthDp = windowWidthDp,
                isExpandedInnerScreen = windowWidthDp >= INNER_SCREEN_BREAKPOINT_DP,
                isVerticalHinge = foldingFeature != null,
                hingeWidthDp = if (density > 0f) widthPx / density else 0f,
                hingeBounds = foldingFeature?.bounds,
            )
        }

        fun from(
            windowWidthDp: Int,
            displayFeatures: List<DisplayFeature> = emptyList(),
            density: Float = 1f,
        ): FoldLayoutState = from(windowWidthDp.toFloat(), displayFeatures, density)

        private const val INNER_SCREEN_BREAKPOINT_DP = 600f
    }
}

@Composable
fun rememberFoldLayoutState(activity: Activity): FoldLayoutState {
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current.density
    var state by remember(configuration.screenWidthDp, density) {
        mutableStateOf(FoldLayoutState.from(configuration.screenWidthDp.toFloat(), density = density))
    }
    LaunchedEffect(activity, configuration.screenWidthDp, density) {
        WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity).collectLatest { info ->
            state = FoldLayoutState.from(
                windowWidthDp = configuration.screenWidthDp.toFloat(),
                displayFeatures = info.displayFeatures,
                density = density,
            )
        }
    }
    return state
}

object ReaderModeResolver {
    fun resolve(
        isExpandedInnerScreen: Boolean,
        isPaired: Boolean,
        preferredMode: ReaderMode? = null,
        outerBilingualMode: OuterBilingualMode = OuterBilingualMode.SINGLE_PAGE,
    ): ReaderMode {
        if (!isExpandedInnerScreen) {
            return if (isPaired && outerBilingualMode == OuterBilingualMode.BILINGUAL_INTERLEAVED) {
                ReaderMode.BILINGUAL_INTERLEAVED
            } else {
                ReaderMode.SINGLE_PAGE
            }
        }
        if (!isPaired) {
            return when (preferredMode) {
                ReaderMode.SINGLE_PAGE -> ReaderMode.SINGLE_PAGE
                else -> ReaderMode.DUAL_PAGE
            }
        }
        return when (preferredMode) {
            ReaderMode.SINGLE_PAGE -> ReaderMode.SINGLE_PAGE
            ReaderMode.DUAL_PAGE -> ReaderMode.DUAL_PAGE
            else -> ReaderMode.BILINGUAL_SIDE_BY_SIDE
        }
    }

    fun resolve(
        layout: FoldLayoutState,
        isPaired: Boolean,
        preferredMode: ReaderMode? = null,
        outerBilingualMode: OuterBilingualMode = OuterBilingualMode.SINGLE_PAGE,
    ): ReaderMode = resolve(
        isExpandedInnerScreen = layout.isExpandedInnerScreen,
        isPaired = isPaired,
        preferredMode = preferredMode,
        outerBilingualMode = outerBilingualMode,
    )

    fun hingeGutterDp(userHingeGutterDp: Int, layout: FoldLayoutState): Int =
        if (layout.isVerticalHinge) {
            maxOf(userHingeGutterDp, kotlin.math.ceil(layout.hingeWidthDp + 16f).toInt())
        } else {
            userHingeGutterDp
        }

    fun hingeGutterDp(userHingeGutterDp: Float, layout: FoldLayoutState): Float =
        if (layout.isVerticalHinge) {
            maxOf(userHingeGutterDp, layout.hingeWidthDp + 16f)
        } else {
            userHingeGutterDp
        }
}
