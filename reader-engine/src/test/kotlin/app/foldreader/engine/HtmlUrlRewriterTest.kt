package app.foldreader.engine

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class HtmlUrlRewriterTest {
    @Test
    fun rewritesMediaStylesheetsAndSvgReferencesAgainstChapterDirectory() {
        val html = """
            <link rel="stylesheet" href="../css/book.css">
            <img src="../images/cover.png" srcset="../images/cover.png 1x, images/cover@2x.png 2x">
            <svg><use xlink:href="../icons/sprite.svg#mark"/></svg>
            <video poster="media/poster.jpg"></video>
        """.trimIndent()

        val rewritten = HtmlUrlRewriter.rewriteHtml(
            html = html,
            basePath = "OEBPS/text/chapter-1.xhtml",
            mountPrefix = "/primary/",
        )

        assertContains(rewritten, "href=\"/primary/OEBPS/css/book.css\"")
        assertContains(rewritten, "src=\"/primary/OEBPS/images/cover.png\"")
        assertContains(rewritten, "srcset=\"/primary/OEBPS/images/cover.png 1x, /primary/OEBPS/text/images/cover@2x.png 2x\"")
        assertContains(rewritten, "xlink:href=\"/primary/OEBPS/icons/sprite.svg#mark\"")
        assertContains(rewritten, "poster=\"/primary/OEBPS/text/media/poster.jpg\"")
    }

    @Test
    fun keepsAnchorHrefButAddsResolvedNavigationValue() {
        val rewritten = HtmlUrlRewriter.rewriteHtml(
            """<p><a href="../notes.xhtml#fn-2">2</a> <a href="#same">same</a></p>""",
            "OEBPS/text/chapter.xhtml",
        )

        assertContains(rewritten, """href="../notes.xhtml#fn-2" data-fr-resolved-href="/primary/OEBPS/notes.xhtml#fn-2"""")
        assertContains(rewritten, """href="#same" data-fr-resolved-href="#same"""")
    }

    @Test
    fun preservesNonEpubUrlsAndFragments() {
        val html = """
            <img src="data:image/png;base64,AA==">
            <img src="https://example.com/image.png">
            <a href="mailto:reader@example.com">mail</a>
            <a href="#footnote">note</a>
        """.trimIndent()

        val rewritten = HtmlUrlRewriter.rewriteHtml(html, "chapter.xhtml")

        assertContains(rewritten, "src=\"data:image/png;base64,AA==\"")
        assertContains(rewritten, "src=\"https://example.com/image.png\"")
        assertContains(rewritten, "href=\"mailto:reader@example.com\"")
        assertContains(rewritten, "href=\"#footnote\"")
        assertFalse(rewritten.contains("/primary/mailto:"))
    }

    @Test
    fun preservesDataCandidatesInsideSrcset() {
        val rewritten = HtmlUrlRewriter.rewriteHtml(
            """<img srcset="data:image/png;base64,AA== 1x, ../img/cover.png 2x">""",
            "OEBPS/text/chapter.xhtml",
        )

        assertContains(rewritten, "data:image/png;base64,AA== 1x")
        assertContains(rewritten, "/primary/OEBPS/img/cover.png 2x")
    }

    @Test
    fun resolvesDotSegmentsAndRetainsQueryAndFragment() {
        assertEquals(
            "/secondary/OEBPS/images/figure 1.png?download=1#crop",
            HtmlUrlRewriter.rewriteUrl(
                "../images/figure 1.png?download=1#crop",
                "OEBPS/text/chapter.xhtml",
                "/secondary/",
            ),
        )
    }
}
