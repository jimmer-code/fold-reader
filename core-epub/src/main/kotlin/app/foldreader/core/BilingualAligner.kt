package app.foldreader.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import java.util.Locale

object BilingualAligner {
    fun alignChapter(
        leftArchive: EpubArchive,
        leftPkg: EpubPackage,
        rightArchive: EpubArchive,
        rightPkg: EpubPackage,
        leftChapterIndex: Int,
        rightChapterIndex: Int? = null,
    ): ChapterAlignment {
        val leftIndex = leftChapterIndex.coerceIn(0, (leftPkg.spine.size - 1).coerceAtLeast(0))
        val rightIndex = rightChapterIndex ?: mapChapterIndex(leftPkg, rightPkg, leftIndex)
        val leftChapter = BlockAnnotator.annotateChapter(leftArchive, leftPkg, leftIndex)
        val rightChapter = BlockAnnotator.annotateChapter(rightArchive, rightPkg, rightIndex)
        val strategy = detectStrategy(leftPkg, rightPkg)
        val rows = if (strategy == AlignmentStrategy.STRUCTURAL_EXACT &&
            canUseDirectStructuralRows(leftChapter.blocks, rightChapter.blocks)
        ) {
            directRows(leftChapter.blocks, rightChapter.blocks)
        } else {
            alignBlocks(leftChapter.blocks, rightChapter.blocks, strategy == AlignmentStrategy.STRUCTURAL_EXACT)
        }
        return ChapterAlignment(
            leftChapterIndex = leftChapter.spineIndex,
            rightChapterIndex = rightChapter.spineIndex,
            strategy = strategy,
            leftTitle = leftChapter.title,
            rightTitle = rightChapter.title,
            leftHref = leftChapter.href,
            rightHref = rightChapter.href,
            leftStylesheets = leftChapter.stylesheets,
            rightStylesheets = rightChapter.stylesheets,
            rows = rows,
        )
    }

    fun detectStrategy(
        leftPkg: EpubPackage,
        rightPkg: EpubPackage,
    ): AlignmentStrategy {
        if (leftPkg.spine.isEmpty() || rightPkg.spine.isEmpty()) return AlignmentStrategy.FALLBACK_DP
        if (abs(leftPkg.spine.size - rightPkg.spine.size) > 2) return AlignmentStrategy.FALLBACK_DP
        val leftHrefs = leftPkg.spine.map { EpubPath.normalize(it.href) }
        val rightHrefs = rightPkg.spine.map { EpubPath.normalize(it.href) }
        val available = rightHrefs.groupingBy { it }.eachCount().toMutableMap()
        val matched = leftHrefs.count { href ->
            val count = available[href] ?: 0
            if (count > 0) {
                available[href] = count - 1
                true
            } else {
                false
            }
        }
        // A translation may add a short front-matter chapter. Measure the common href coverage
        // against the smaller spine so those extra items do not hide an otherwise exact layout.
        val denominator = min(leftHrefs.size, rightHrefs.size)
        return if (denominator > 0 && matched.toDouble() / denominator >= 0.80) {
            AlignmentStrategy.STRUCTURAL_EXACT
        } else {
            AlignmentStrategy.FALLBACK_DP
        }
    }

    fun mapChapterIndex(
        leftPkg: EpubPackage,
        rightPkg: EpubPackage,
        leftChapterIndex: Int,
    ): Int {
        if (rightPkg.spine.isEmpty()) return 0
        val safeLeft = leftChapterIndex.coerceIn(0, (leftPkg.spine.size - 1).coerceAtLeast(0))
        val strategy = detectStrategy(leftPkg, rightPkg)
        if (strategy == AlignmentStrategy.STRUCTURAL_EXACT && safeLeft < leftPkg.spine.size) {
            val href = EpubPath.normalize(leftPkg.spine[safeLeft].href)
            rightPkg.spine.indexOfFirst { EpubPath.normalize(it.href) == href }
                .takeIf { it >= 0 }
                ?.let { return it }
            return safeLeft.coerceIn(0, rightPkg.spine.lastIndex)
        }

        val leftTitle = chapterTitle(leftPkg, safeLeft)
        val leftHref = leftPkg.spine.getOrNull(safeLeft)?.href.orEmpty()
        val leftPosition = if (leftPkg.spine.size <= 1) 0.0 else safeLeft.toDouble() / (leftPkg.spine.size - 1)
        return rightPkg.spine.indices.maxWithOrNull(
            compareBy<Int> {
                chapterTitleSimilarity(leftTitle, chapterTitle(rightPkg, it))
            }.thenBy {
                val rightPosition = if (rightPkg.spine.size <= 1) 0.0 else it.toDouble() / (rightPkg.spine.size - 1)
                -abs(leftPosition - rightPosition)
            }.thenBy {
                basenameSimilarity(leftHref, rightPkg.spine[it].href)
            }.thenByDescending { -abs(it - safeLeft) },
        ) ?: safeLeft.coerceIn(0, rightPkg.spine.lastIndex)
    }

    private fun chapterTitle(pkg: EpubPackage, index: Int): String {
        val spineHref = pkg.spine.getOrNull(index)?.href.orEmpty()
        val matching = pkg.toc.asSequence().flatMap { flatten(it).asSequence() }
            .firstOrNull {
                it.spineIndex == index ||
                    (spineHref.isNotEmpty() && EpubPath.normalize(it.href) == EpubPath.normalize(spineHref))
            }
        return matching?.title?.takeIf(String::isNotBlank)
            ?: spineHref.let(EpubPath::basename).substringBeforeLast('.')
            .orEmpty()
    }

    private fun flatten(node: TocNode): List<TocNode> = listOf(node) + node.children.flatMap(::flatten)

    private fun chapterTitleSimilarity(left: String, right: String): Double {
        val a = normalizeTitle(left)
        val b = normalizeTitle(right)
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a == b) return 1.0
        if (a.contains(b) || b.contains(a)) return min(a.length, b.length).toDouble() / max(a.length, b.length)
        val common = a.toSet().intersect(b.toSet()).size.toDouble()
        return common / max(a.toSet().size, b.toSet().size).coerceAtLeast(1)
    }

    private fun basenameSimilarity(left: String, right: String): Double {
        val a = normalizeTitle(EpubPath.basename(left))
        val b = normalizeTitle(EpubPath.basename(right))
        return if (a.isNotEmpty() && a == b) 1.0 else 0.0
    }

    private fun normalizeTitle(value: String): String =
        value.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}\\u3400-\\u9fff]"), "")

    private fun canUseDirectStructuralRows(left: List<BlockFragment>, right: List<BlockFragment>): Boolean {
        return left.size == right.size
    }

    private fun directRows(left: List<BlockFragment>, right: List<BlockFragment>): List<AlignedRow> =
        left.indices.map { index ->
            AlignedRow(
                rowId = "r$index",
                leftBlocks = listOf(left[index]),
                rightBlocks = listOf(right[index]),
            )
        }

    private data class Step(
        val previousI: Int,
        val previousJ: Int,
        val leftCount: Int,
        val rightCount: Int,
        val priority: Int,
    )

    /** Dynamic programming over 1:1, 1:2, 2:1 and explicit insertion/deletion steps. */
    private fun alignBlocks(
        left: List<BlockFragment>,
        right: List<BlockFragment>,
        structural: Boolean,
    ): List<AlignedRow> {
        val n = left.size
        val m = right.size
        val scores = Array(n + 1) { DoubleArray(m + 1) { Double.NEGATIVE_INFINITY } }
        val steps = Array(n + 1) { arrayOfNulls<Step>(m + 1) }
        scores[0][0] = 0.0

        fun consider(i: Int, j: Int, nextI: Int, nextJ: Int, leftCount: Int, rightCount: Int, priority: Int, value: Double) {
            val existing = scores[nextI][nextJ]
            val oldStep = steps[nextI][nextJ]
            if (value > existing + 1e-9 ||
                (abs(value - existing) <= 1e-9 && (oldStep == null || priority < oldStep.priority))
            ) {
                scores[nextI][nextJ] = value
                steps[nextI][nextJ] = Step(i, j, leftCount, rightCount, priority)
            }
        }

        for (i in 0..n) {
            for (j in 0..m) {
                val current = scores[i][j]
                if (!current.isFinite()) continue
                if (i < n && j < m) {
                    consider(i, j, i + 1, j + 1, 1, 1, 0, current + groupScore(left.subList(i, i + 1), right.subList(j, j + 1), structural))
                }
                if (i < n && j + 1 < m) {
                    consider(i, j, i + 1, j + 2, 1, 2, 1, current + groupScore(left.subList(i, i + 1), right.subList(j, j + 2), structural) + 0.50)
                }
                if (i + 1 < n && j < m) {
                    consider(i, j, i + 2, j + 1, 2, 1, 2, current + groupScore(left.subList(i, i + 2), right.subList(j, j + 1), structural) + 0.50)
                }
                if (i < n) {
                    consider(i, j, i + 1, j, 1, 0, 3, current + insertionScore(left[i]))
                }
                if (j < m) {
                    consider(i, j, i, j + 1, 0, 1, 4, current + insertionScore(right[j]))
                }
            }
        }

        val path = mutableListOf<Step>()
        var i = n
        var j = m
        while (i > 0 || j > 0) {
            val step = steps[i][j]
            if (step == null) {
                // This is only a defensive fallback for an unexpected numeric corner case. It
                // still preserves every block in order.
                if (i > 0) {
                    path += Step(i - 1, j, 1, 0, 3)
                    i--
                } else {
                    path += Step(i, j - 1, 0, 1, 4)
                    j--
                }
            } else {
                path += step
                i = step.previousI
                j = step.previousJ
            }
        }
        path.reverse()

        val rows = mutableListOf<AlignedRow>()
        var leftOffset = 0
        var rightOffset = 0
        for (step in path) {
            val leftGroup = if (step.leftCount == 0) emptyList() else left.subList(leftOffset, leftOffset + step.leftCount)
            val rightGroup = if (step.rightCount == 0) emptyList() else right.subList(rightOffset, rightOffset + step.rightCount)
            rows += AlignedRow("r${rows.size}", leftGroup, rightGroup)
            leftOffset += step.leftCount
            rightOffset += step.rightCount
        }
        return rows
    }

    private fun insertionScore(block: BlockFragment): Double =
        -2.2 - weightedLength(block.plainText) / 700.0

    private fun groupScore(
        left: List<BlockFragment>,
        right: List<BlockFragment>,
        structural: Boolean,
    ): Double {
        val leftLength = left.sumOf { weightedLength(it.plainText) }
        val rightLength = right.sumOf { weightedLength(it.plainText) }
        val lengthDifference = abs(leftLength - rightLength) / max(1.0, max(leftLength, rightLength))
        var score = 2.65 - lengthDifference * 2.25
        val leftClasses = tagClass(left)
        val rightClasses = tagClass(right)
        if (leftClasses.intersect(rightClasses).isNotEmpty()) {
            score += 0.95
        } else {
            score -= 1.0
        }
        val leftIds = left.mapNotNull { it.originalId }.toSet()
        val rightIds = right.mapNotNull { it.originalId }.toSet()
        val matchingIds = leftIds.intersect(rightIds)
        if (matchingIds.isNotEmpty()) score += if (structural) 5.0 else 2.3
        if (left.size == 1 && right.size == 1 && leftIds.size == 1 && rightIds.size == 1 && matchingIds.isEmpty()) {
            score -= 4.0
        }
        if (left.size == 1 && right.size == 2 && matchingIds.isNotEmpty() && rightIds.size > matchingIds.size) {
            score -= 2.5
        }
        if (left.size == 1 && right.size == 1 && left.first().tagName == right.first().tagName) score += 0.25
        return score
    }

    private fun tagClass(blocks: List<BlockFragment>): Set<String> = blocks.mapTo(mutableSetOf()) { block ->
        when {
            block.tagName.lowercase(Locale.ROOT) in setOf("h1", "h2", "h3", "h4", "h5", "h6") -> "heading"
            block.tagName.equals("blockquote", ignoreCase = true) -> "blockquote"
            block.tagName.equals("figure", ignoreCase = true) || block.tagName.equals("img", ignoreCase = true) || block.tagName.equals("svg", ignoreCase = true) -> "figure"
            block.tagName.equals("table", ignoreCase = true) -> "table"
            block.tagName.equals("pre", ignoreCase = true) -> "pre"
            else -> "paragraph"
        }
    }

    private fun weightedLength(text: String): Double {
        var cjk = 0
        var other = 0
        text.codePoints().forEach { codePoint ->
            if (isCjk(codePoint)) cjk++ else other++
        }
        return (cjk * 2.8 + other).coerceAtLeast(if (text.isEmpty()) 0.0 else 1.0)
    }

    private fun isCjk(codePoint: Int): Boolean =
        codePoint in 0x2E80..0x2FFF ||
            codePoint in 0x3000..0x303F ||
            codePoint in 0x3040..0x30FF ||
            codePoint in 0x3400..0x4DBF ||
            codePoint in 0x4E00..0x9FFF ||
            codePoint in 0xF900..0xFAFF
}
