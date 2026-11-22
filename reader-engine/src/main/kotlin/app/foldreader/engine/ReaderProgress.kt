package app.foldreader.engine

import kotlin.math.max

/** Deterministic progress calculations shared by the WebView bridge and tests. */
object ReaderProgress {
    fun clampChapterProgress(progressInChapter: Float): Float =
        progressInChapter.coerceIn(0f, 1f).takeUnless { it.isNaN() } ?: 0f

    fun overallProgress(
        chapterIndex: Int,
        progressInChapter: Float,
        spineCount: Int,
    ): Float {
        if (spineCount <= 0) return 0f
        if (spineCount == 1) return clampChapterProgress(progressInChapter)
        val chapter = chapterIndex.coerceIn(0, spineCount - 1)
        val fraction = clampChapterProgress(progressInChapter)
        return ((chapter + fraction) / spineCount.toFloat()).coerceIn(0f, 1f)
    }

    fun pageProgress(pageInChapter: Int, totalPagesInChapter: Int): Float {
        val total = max(1, totalPagesInChapter)
        if (total == 1) return 0f
        return (pageInChapter.coerceIn(0, total - 1).toFloat() / (total - 1)).coerceIn(0f, 1f)
    }

    fun lastPage(totalPagesInChapter: Int): Int = max(0, totalPagesInChapter - 1)

    fun percent(progress: Float): Int = (clampChapterProgress(progress) * 100f).toInt().coerceIn(0, 100)
}
