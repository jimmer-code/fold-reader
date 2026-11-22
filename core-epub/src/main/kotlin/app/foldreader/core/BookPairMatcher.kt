package app.foldreader.core

import java.util.Locale
import kotlin.math.max
import kotlin.math.min

object BookPairMatcher {
    fun suggestPairs(books: List<BookSummaryForMatching>): List<BookPairCandidate> {
        if (books.size < 2) return emptyList()
        val candidates = mutableListOf<ScoredCandidate>()
        for (leftIndex in books.indices) {
            for (rightIndex in leftIndex + 1 until books.size) {
                val left = books[leftIndex]
                val right = books[rightIndex]
                if (!languagesComplement(left.language, right.language)) continue
                val metrics = score(left, right)
                if (!metrics.eligible) continue
                val (primary, secondary) = orient(left, right)
                candidates += ScoredCandidate(
                    leftIndex = leftIndex,
                    rightIndex = rightIndex,
                    primaryId = primary.id,
                    secondaryId = secondary.id,
                    score = metrics.score,
                    reason = metrics.reason,
                )
            }
        }

        val used = mutableSetOf<Int>()
        return candidates
            .sortedWith(compareByDescending<ScoredCandidate> { it.score }
                .thenBy { it.leftIndex }
                .thenBy { it.rightIndex })
            .filter { candidate ->
                if (candidate.leftIndex in used || candidate.rightIndex in used) return@filter false
                used += candidate.leftIndex
                used += candidate.rightIndex
                true
            }
            .map { candidate ->
                BookPairCandidate(
                    primaryId = candidate.primaryId,
                    secondaryId = candidate.secondaryId,
                    score = candidate.score,
                    reason = candidate.reason,
                )
            }
    }

    private data class ScoredCandidate(
        val leftIndex: Int,
        val rightIndex: Int,
        val primaryId: String,
        val secondaryId: String,
        val score: Double,
        val reason: String,
    )

    private data class Metrics(val score: Double, val eligible: Boolean, val reason: String)

    private fun score(left: BookSummaryForMatching, right: BookSummaryForMatching): Metrics {
        val titleSimilarity = similarity(normalizeTitle(left.title), normalizeTitle(right.title))
        val authorSimilarity = similarity(normalizeSimple(left.author), normalizeSimple(right.author))
        val filenameSimilarity = similarity(
            normalizeSimple(left.fileName.substringBeforeLast('.')),
            normalizeSimple(right.fileName.substringBeforeLast('.')),
        )
        val overlap = entryOverlap(left.entryNames, right.entryNames)
        val sameSpine = left.spineCount > 0 && left.spineCount == right.spineCount
        val spineTitleMatch = sameSpine && titleSimilarity >= 0.78

        var value = titleSimilarity * 0.50 + authorSimilarity * 0.14 + filenameSimilarity * 0.10
        value += overlap * 0.20
        if (sameSpine) value += 0.06
        if (isChinese(left.language) != isChinese(right.language)) value += 0.02
        if (overlap >= 0.80) value = max(value, 0.94)
        if (spineTitleMatch) value = max(value, 0.90)
        value = value.coerceIn(0.0, 1.0)

        val eligible = overlap >= 0.80 || spineTitleMatch || titleSimilarity >= 0.52 ||
            (titleSimilarity >= 0.40 && (authorSimilarity >= 0.65 || filenameSimilarity >= 0.65))
        val reason = when {
            overlap >= 0.80 -> "文件结构重合度高，语言互补"
            spineTitleMatch -> "书名一致且章节数相同，语言互补"
            titleSimilarity >= 0.78 && authorSimilarity >= 0.70 -> "书名和作者相似，语言互补"
            titleSimilarity >= 0.65 -> "书名相似，语言互补"
            else -> "书名、文件名和章节信息匹配"
        }
        return Metrics(value, eligible, reason)
    }

    private fun orient(left: BookSummaryForMatching, right: BookSummaryForMatching): Pair<BookSummaryForMatching, BookSummaryForMatching> =
        when {
            isChinese(left.language) && !isChinese(right.language) -> right to left
            !isChinese(left.language) && isChinese(right.language) -> left to right
            else -> left to right
        }

    private fun languagesComplement(left: String, right: String): Boolean {
        val leftChinese = isChinese(left)
        val rightChinese = isChinese(right)
        if (leftChinese && rightChinese) return false
        // Two explicitly non-Chinese books are not a translation pair. An unknown language is
        // allowed to pair with Chinese because EPUBs often omit dc:language in translated files.
        val leftKnownNonChinese = left.isNotBlank() && !leftChinese
        val rightKnownNonChinese = right.isNotBlank() && !rightChinese
        return (leftChinese && !rightChinese) || (rightChinese && !leftChinese) ||
            (leftChinese && right.isBlank()) || (rightChinese && left.isBlank()) ||
            (!leftKnownNonChinese && !rightKnownNonChinese && (leftChinese || rightChinese))
    }

    private fun isChinese(language: String): Boolean {
        val value = language.trim().lowercase(Locale.ROOT)
        return value.startsWith("zh") || value == "chi" || value == "zho" ||
            value.contains("中文") || value.contains("chinese")
    }

    private fun normalizeTitle(value: String): String {
        var text = value.trim().lowercase(Locale.ROOT)
        repeat(3) {
            text = text.replace(
                Regex("\\s*[（(][^（）()]*?(?:中文版|英文原版|中文|英文|译本|译文|简体|繁體|translated|translation|original|edition|version)[^（）()]*[）)]\\s*$"),
                "",
            ).trim()
        }
        text = text.replace(Regex("\\s*[—–-]\\s*[^—–-]+$"), "").trim()
        return normalizeSimple(text)
    }

    private fun normalizeSimple(value: String): String =
        value.lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}\\u3400-\\u9fff]"), "")

    private fun similarity(left: String, right: String): Double {
        if (left.isEmpty() || right.isEmpty()) return 0.0
        if (left == right) return 1.0
        if (left.contains(right) || right.contains(left)) {
            return min(left.length, right.length).toDouble() / max(left.length, right.length).toDouble()
        }
        val leftGrams = ngrams(left)
        val rightGrams = ngrams(right)
        val union = (leftGrams + rightGrams).size
        val jaccard = if (union == 0) 0.0 else leftGrams.intersect(rightGrams).size.toDouble() / union
        val edit = 1.0 - levenshtein(left, right).toDouble() / max(left.length, right.length)
        return (jaccard * 0.65 + edit * 0.35).coerceIn(0.0, 1.0)
    }

    private fun ngrams(value: String): Set<String> {
        if (value.length < 2) return setOf(value)
        return (0 until value.length - 1).mapTo(mutableSetOf()) { value.substring(it, it + 2) }
    }

    private fun levenshtein(left: String, right: String): Int {
        var previous = IntArray(right.length + 1) { it }
        for (i in left.indices) {
            val current = IntArray(right.length + 1)
            current[0] = i + 1
            for (j in right.indices) {
                current[j + 1] = minOf(
                    current[j] + 1,
                    previous[j + 1] + 1,
                    previous[j] + if (left[i] == right[j]) 0 else 1,
                )
            }
            previous = current
        }
        return previous[right.length]
    }

    private fun entryOverlap(left: Set<String>, right: Set<String>): Double {
        if (left.isEmpty() || right.isEmpty()) return 0.0
        val normalizedLeft = left.map { EpubPath.normalize(it).lowercase(Locale.ROOT) }.toSet()
        val normalizedRight = right.map { EpubPath.normalize(it).lowercase(Locale.ROOT) }.toSet()
        return normalizedLeft.intersect(normalizedRight).size.toDouble() /
            min(normalizedLeft.size, normalizedRight.size).toDouble()
    }
}

