package app.foldreader.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MimeTypeDetectorTest {
    @Test
    fun detectsCommonEpubResources() {
        assertEquals("application/xhtml+xml", MimeTypeDetector.detect("OEBPS/text/chapter.xhtml"))
        assertEquals("text/css", MimeTypeDetector.detect("styles/reader.css?rev=4"))
        assertEquals("image/jpeg", MimeTypeDetector.detect("images/cover.JPG"))
        assertEquals("font/woff2", MimeTypeDetector.detect("fonts/body.woff2"))
        assertEquals("application/javascript", detectMimeType("reader.js"))
    }

    @Test
    fun identifiesTextualResponsesForWebResourceEncoding() {
        assertTrue(MimeTypeDetector.isTextual("application/xhtml+xml"))
        assertTrue(MimeTypeDetector.isTextual("text/css"))
    }
}
