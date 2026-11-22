package app.foldreader.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ReaderControllerTest {
    @Test
    fun invokesBoundCallbacksAndClampsProgress() {
        val controller = ReaderController()
        var next = 0
        var previous = 0
        var chapter = -1
        var block: String? = null
        var fraction = -1f
        var reloads = 0
        controller.onNextPage = { next++ }
        controller.onPrevPage = { previous++ }
        controller.onGoToChapter = { index, id ->
            chapter = index
            block = id
        }
        controller.onGoToProgressInChapter = { fraction = it }
        controller.onReload = { reloads++ }

        controller.nextPage()
        controller.prevPage()
        controller.goToChapter(3, "b8")
        controller.goToProgressInChapter(3f)
        controller.reload()

        assertEquals(1, next)
        assertEquals(1, previous)
        assertEquals(3, chapter)
        assertEquals("b8", block)
        assertEquals(1f, fraction)
        assertEquals(1, reloads)
    }

    @Test
    fun remainsSafeWhenUnbound() {
        val controller = ReaderController()
        controller.nextPage()
        controller.prevPage()
        controller.goToChapter(0)
        controller.goToProgressInChapter(-1f)
        controller.reload()
        assertNull(controller.onNextPage)
    }
}
