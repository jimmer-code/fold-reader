package app.foldreader.app

import app.foldreader.core.ReadingLocator
import app.foldreader.engine.ReaderMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ReaderModeResolverTest {
    @Test
    fun singleBookUsesDualPageOnExpandedScreen() {
        assertEquals(
            ReaderMode.DUAL_PAGE,
            ReaderModeResolver.resolve(isExpandedInnerScreen = true, isPaired = false),
        )
        assertEquals(
            ReaderMode.SINGLE_PAGE,
            ReaderModeResolver.resolve(isExpandedInnerScreen = false, isPaired = false),
        )
        assertEquals(
            ReaderMode.SINGLE_PAGE,
            ReaderModeResolver.resolve(
                isExpandedInnerScreen = true,
                isPaired = false,
                preferredMode = ReaderMode.SINGLE_PAGE,
            ),
        )
    }

    @Test
    fun pairedBookUsesInnerSideBySideAndOuterPreference() {
        assertEquals(
            ReaderMode.BILINGUAL_SIDE_BY_SIDE,
            ReaderModeResolver.resolve(isExpandedInnerScreen = true, isPaired = true),
        )
        assertEquals(
            ReaderMode.BILINGUAL_INTERLEAVED,
            ReaderModeResolver.resolve(
                isExpandedInnerScreen = false,
                isPaired = true,
                outerBilingualMode = OuterBilingualMode.BILINGUAL_INTERLEAVED,
            ),
        )
        assertEquals(
            ReaderMode.SINGLE_PAGE,
            ReaderModeResolver.resolve(
                isExpandedInnerScreen = false,
                isPaired = true,
                outerBilingualMode = OuterBilingualMode.SINGLE_PAGE,
            ),
        )
        assertEquals(
            ReaderMode.DUAL_PAGE,
            ReaderModeResolver.resolve(
                isExpandedInnerScreen = true,
                isPaired = true,
                preferredMode = ReaderMode.DUAL_PAGE,
            ),
        )
    }

    @Test
    fun hingeGutterUsesDetectedHingePlusSafetyMargin() {
        val layout = FoldLayoutState(
            windowWidthDp = 736f,
            isExpandedInnerScreen = true,
            isVerticalHinge = true,
            hingeWidthDp = 22f,
        )
        assertEquals(38, ReaderModeResolver.hingeGutterDp(16, layout))
        assertEquals(48, ReaderModeResolver.hingeGutterDp(48, layout))
    }
}

class BookRepositoryPairingTest {
    private fun book(id: String, partner: String? = null) = BookEntity(
        id = id,
        title = id,
        author = "",
        language = "en",
        fileName = "$id.epub",
        filePath = "/tmp/$id.epub",
        sha256 = id,
        pairedBookId = partner,
    )

    @Test
    fun pairClearsPreviousPartnersOnBothSides() {
        val records = listOf(book("a", "old-a"), book("b", "old-b"), book("old-a", "a"), book("old-b", "b"))
        val paired = BookPairingRules.pair(records, "a", "b")
        assertEquals("b", paired.first { it.id == "a" }.pairedBookId)
        assertEquals("a", paired.first { it.id == "b" }.pairedBookId)
        assertNull(paired.first { it.id == "old-a" }.pairedBookId)
        assertNull(paired.first { it.id == "old-b" }.pairedBookId)
    }

    @Test
    fun unpairClearsBothSides() {
        val records = listOf(book("a", "b"), book("b", "a"))
        val unpaired = BookPairingRules.unpair(records, "a")
        assertNull(unpaired.first { it.id == "a" }.pairedBookId)
        assertNull(unpaired.first { it.id == "b" }.pairedBookId)
    }
}

class ProgressLocatorPersistenceTest {
    @Test
    fun bookProgressRoundTripsToReadingLocator() {
        val book = BookEntity(
            id = "book",
            title = "Book",
            author = "Author",
            language = "en",
            fileName = "book.epub",
            filePath = "/tmp/book.epub",
            sha256 = "hash",
            lastChapterIndex = 4,
            lastBlockId = "b17",
            lastProgressInChapter = 0.63f,
        )
        assertEquals(
            ReadingLocator(chapterIndex = 4, blockId = "b17", progressInChapter = 0.63f),
            book.readingLocator(),
        )
    }
}
