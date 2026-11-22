package app.foldreader.core

import kotlinx.serialization.Serializable

@Serializable
data class EpubMetadata(
    val title: String,
    val authors: List<String> = emptyList(),
    val language: String = "",
    val identifier: String = "",
    val description: String = "",
    val coverHref: String? = null,
)

@Serializable
data class ManifestItem(
    val id: String,
    val href: String,
    val mediaType: String,
    val properties: Set<String> = emptySet(),
)

@Serializable
data class SpineItem(
    val idRef: String,
    val href: String,
    val mediaType: String,
    val linear: Boolean = true,
    val index: Int = 0,
)

@Serializable
data class TocNode(
    val title: String,
    val href: String,
    val fragment: String? = null,
    val spineIndex: Int? = null,
    val children: List<TocNode> = emptyList(),
)

@Serializable
data class EpubPackage(
    val metadata: EpubMetadata,
    val opfPath: String,
    val manifest: Map<String, ManifestItem>,
    val spine: List<SpineItem>,
    val toc: List<TocNode>,
)

@Serializable
data class BlockFragment(
    val blockId: String,
    val tagName: String,
    val outerHtml: String,
    val plainText: String,
    val originalId: String? = null,
)

@Serializable
data class AnnotatedChapter(
    val spineIndex: Int,
    val href: String,
    val title: String,
    val bodyHtml: String,
    val stylesheets: List<String> = emptyList(),
    val blocks: List<BlockFragment> = emptyList(),
)

@Serializable
enum class AlignmentStrategy {
    STRUCTURAL_EXACT,
    FALLBACK_DP,
}

@Serializable
data class AlignedRow(
    val rowId: String,
    val leftBlocks: List<BlockFragment>,
    val rightBlocks: List<BlockFragment>,
)

@Serializable
data class ChapterAlignment(
    val leftChapterIndex: Int,
    val rightChapterIndex: Int,
    val strategy: AlignmentStrategy,
    val leftTitle: String,
    val rightTitle: String,
    val leftHref: String,
    val rightHref: String,
    val leftStylesheets: List<String> = emptyList(),
    val rightStylesheets: List<String> = emptyList(),
    val rows: List<AlignedRow> = emptyList(),
)

@Serializable
data class FootnoteContent(
    val label: String,
    val html: String,
    val plainText: String,
    val sourceHref: String,
)

@Serializable
data class ReadingLocator(
    val chapterIndex: Int = 0,
    val blockId: String? = null,
    val charOffset: Int = 0,
    val progressInChapter: Float = 0f,
)

data class BookSummaryForMatching(
    val id: String,
    val title: String,
    val author: String,
    val language: String,
    val fileName: String,
    val spineCount: Int,
    val entryNames: Set<String> = emptySet(),
)

@Serializable
data class BookPairCandidate(
    val primaryId: String,
    val secondaryId: String,
    val score: Double,
    val reason: String,
)
