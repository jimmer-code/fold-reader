package app.foldreader.engine

import app.foldreader.core.AlignedRow
import app.foldreader.core.AlignmentStrategy
import app.foldreader.core.BlockFragment
import app.foldreader.core.ReadingLocator
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * Stable JSON envelope consumed by reader.js.  Keeping both single-language
 * and bilingual fields in one envelope lets the WebView switch modes without
 * rebuilding its JavaScript bridge.
 */
@Serializable
data class ReaderChapterPayload(
    val mode: ReaderMode,
    val chapterIndex: Int,
    val title: String = "",
    val href: String = "",
    val stylesheets: List<String> = emptyList(),
    val bodyHtml: String = "",
    val blocks: List<BlockFragment> = emptyList(),
    val spineCount: Int = 0,
    val alignmentStrategy: AlignmentStrategy? = null,
    val rows: List<AlignedRow> = emptyList(),
    val leftChapterIndex: Int? = null,
    val rightChapterIndex: Int? = null,
    val leftTitle: String? = null,
    val rightTitle: String? = null,
    val leftHref: String? = null,
    val rightHref: String? = null,
    val leftStylesheets: List<String> = emptyList(),
    val rightStylesheets: List<String> = emptyList(),
)

@Serializable
data class ReaderWebConfig(
    val mode: ReaderMode,
    val typography: ReaderTypographyConfig,
    val initialLocator: ReadingLocator,
    val spineCount: Int,
    val hasSecondary: Boolean,
)

object ReaderJson {
    val format: Json = Json {
        encodeDefaults = true
        explicitNulls = true
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun encodePageState(state: ReaderPageState): String = format.encodeToString(state)

    fun decodePageState(json: String): ReaderPageState = format.decodeFromString(json)

    fun decodePageStateOrNull(json: String): ReaderPageState? = try {
        decodePageState(json)
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    fun decodeSelection(json: String): TextSelection? = runCatching {
        format.decodeFromString<TextSelection>(json)
    }.getOrNull()?.takeIf {
        it.excerpt.isNotBlank() && it.locator.chapterIndex >= 0 && it.locator.charOffset >= 0 &&
            it.locator.blockId?.matches(Regex("b[0-9]+")) == true
    }

    fun encodeLocator(locator: ReadingLocator): String = format.encodeToString(locator)

    fun decodeLocator(json: String): ReadingLocator = format.decodeFromString(json)

    fun encodeConfig(config: ReaderWebConfig): String = format.encodeToString(config)

    fun encodeMode(mode: ReaderMode): String = format.encodeToString(mode)

    fun encodeTypography(typography: ReaderTypographyConfig): String = format.encodeToString(typography)

    fun encodeChapter(payload: ReaderChapterPayload): String = format.encodeToString(payload)

    fun decodeChapter(json: String): ReaderChapterPayload = format.decodeFromString(json)
}
