package app.foldreader.engine

import kotlin.test.Test
import kotlin.test.assertEquals

class ReaderProgressTest {
    @Test
    fun overallProgressWeightsChapterAndInChapterFraction() {
        assertEquals(0f, ReaderProgress.overallProgress(0, 0f, 4))
        assertEquals(0f, ReaderProgress.overallProgress(0, 0.8f, 0))
        assertEquals(0.375f, ReaderProgress.overallProgress(1, 0.5f, 4))
        assertEquals(0.875f, ReaderProgress.overallProgress(3, 0.5f, 4))
        assertEquals(1f, ReaderProgress.overallProgress(99, 2f, 4))
    }

    @Test
    fun singleChapterAndPageMathAreStableAtBoundaries() {
        assertEquals(0.5f, ReaderProgress.overallProgress(0, 0.5f, 1))
        assertEquals(0f, ReaderProgress.pageProgress(-1, 8))
        assertEquals(1f, ReaderProgress.pageProgress(99, 8))
        assertEquals(0, ReaderProgress.lastPage(0))
        assertEquals(7, ReaderProgress.lastPage(8))
    }
}
