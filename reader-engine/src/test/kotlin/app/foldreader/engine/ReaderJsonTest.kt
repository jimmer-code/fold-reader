package app.foldreader.engine

import app.foldreader.core.AlignedRow
import app.foldreader.core.AlignmentStrategy
import app.foldreader.core.BlockFragment
import app.foldreader.core.ReadingLocator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReaderJsonTest {
    @Test
    fun bridgePreservesSecondarySelectionAndRejectsInvalidOffsets() {
        val selection = TextSelection(ReadingLocator(1, "b2", 11), true, "潮汐", "海岸", "shore")
        val payload = ReaderJson.format.encodeToString(selection)
        assertEquals(selection, ReaderJson.decodeSelection(payload))
        assertEquals(null, ReaderJson.decodeSelection(payload.replace("11", "-1")))
        assertEquals(null, ReaderJson.decodeSelection("garbage"))
        val mark = ReaderHighlight(7, selection.locator, true, 2, HighlightColor.MOSS, true)
        assertEquals(mark, ReaderJson.format.decodeFromString<ReaderHighlight>(ReaderJson.format.encodeToString(mark)))
        val controller = ReaderController()
        var target: ReadingLocator? = null
        controller.onLocate = { locator, secondary, length ->
            assertTrue(secondary)
            assertEquals(2, length)
            target = locator
        }
        controller.locate(mark.locator, mark.secondary, mark.length)
        assertEquals(selection.locator, target)
    }

    @Test
    fun roundTripsPageStateWithNullableAlignment() {
        val state = ReaderPageState(
            chapterIndex = 2,
            chapterTitle = "Chapter 3",
            pageInChapter = 4,
            totalPagesInChapter = 12,
            spreadStep = 2,
            progressInChapter = 0.36f,
            overallProgress = 0.28f,
            anchorBlockId = "b19",
            alignmentStrategy = AlignmentStrategy.STRUCTURAL_EXACT,
        )

        val encoded = ReaderJson.encodePageState(state)
        val decoded = ReaderJson.decodePageState(encoded)

        assertEquals(state, decoded)
        assertTrue(encoded.contains("\"anchorBlockId\":\"b19\""))
    }

    @Test
    fun serializesBilingualChapterRowsAndLocator() {
        val block = BlockFragment("b0", "p", "<p data-fr-block=\"b0\">Hello</p>", "Hello")
        val payload = ReaderChapterPayload(
            mode = ReaderMode.BILINGUAL_SIDE_BY_SIDE,
            chapterIndex = 1,
            leftTitle = "English",
            rightTitle = "中文",
            leftHref = "text/en.xhtml",
            rightHref = "text/zh.xhtml",
            alignmentStrategy = AlignmentStrategy.FALLBACK_DP,
            rows = listOf(AlignedRow("r0", listOf(block), emptyList())),
        )

        val decoded = ReaderJson.decodeChapter(ReaderJson.encodeChapter(payload))

        assertEquals(payload, decoded)
        val locator = ReadingLocator(1, "b0", 12, 0.4f)
        assertEquals(locator, ReaderJson.decodeLocator(ReaderJson.encodeLocator(locator)))
    }
}
