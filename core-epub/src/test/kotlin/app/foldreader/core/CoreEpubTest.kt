package app.foldreader.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class CoreEpubTest {
    @Test
    fun searchStreamsDomOffsetsAcrossInlineMarkupAndChapters() {
        val file = epub3(
            chapter1 = "<h1>First</h1><p>  😀 &amp; <em>折</em>页 Fold FOLD</p>",
            chapter2 = "<p>折页</p>",
        )
        EpubArchive(file).use { archive ->
            val book = EpubBookParser.parse(archive)
            val hits = EpubSearch.search(archive, book, "折页").toList()
            assertEquals(listOf(0, 1), hits.map { it.locator.chapterIndex })
            assertEquals("b1", hits.first().locator.blockId)
            assertEquals(7, hits.first().locator.charOffset)
            assertTrue(hits.first().progress < hits.last().progress)
            assertEquals(listOf(10, 15), EpubSearch.search(archive, book, "fold").map { it.locator.charOffset }.toList())
            assertTrue(EpubSearch.search(archive, book, " ").none())
            val first = EpubSearch.search(archive, book, "折页").first()
            assertEquals("折页", first.excerpt.substring(first.matchStart, first.matchStart + first.matchLength))
        }
        file.delete()
    }

    @Test
    fun archiveNormalizesPathsAndReadsLargeZipLazily() {
        val entries = linkedMapOf(
            "META-INF/container.xml" to "<container/>",
            "OEBPS/Chapter.xhtml" to "hello",
            "OEBPS/Images/my+cover.jpg" to "cover-bytes",
        )
        repeat(3_600) { entries["OEBPS/Images/formula-$it.png"] = "x" }
        val file = syntheticZip(entries)
        EpubArchive(file).use { archive ->
            assertEquals(3_603, archive.listEntries().size)
            assertEquals("hello", archive.readText("./OEBPS/dir/../Chapter.xhtml"))
            assertEquals("hello", archive.readText("oebps/CHAPTER.XHTML"))
            assertEquals("cover-bytes", archive.readText("OEBPS/Images/my%2Bcover.jpg"))
            assertEquals("OEBPS/Chapter.xhtml", archive.resolveRelative("OEBPS/other.xhtml", "../OEBPS/Chapter.xhtml"))
            assertEquals("OEBPS/Chapter.xhtml", archive.resolveRelative("OEBPS/Chapter.xhtml", "#part"))
        }
        file.delete()
    }

    @Test
    fun parsesEpub3MetadataManifestSpineAndNestedNav() {
        val file = epub3(
            chapter1 = "<h1 id='one'>One</h1><p id='p1'>Hello <a href='notes.xhtml#fn1'>1</a></p>",
            chapter2 = "<h2>Two</h2><figure><img src='images/cover.jpg' alt='cover'/></figure>",
        )
        EpubArchive(file).use { archive ->
            val pkg = EpubBookParser.parse(archive)
            assertEquals("Demo", pkg.metadata.title)
            assertEquals(listOf("Jane Doe"), pkg.metadata.authors)
            assertEquals("en", pkg.metadata.language)
            assertEquals("urn:demo", pkg.metadata.identifier)
            assertEquals("OEBPS/images/cover.jpg", pkg.metadata.coverHref)
            assertEquals("OEBPS/ch1.xhtml", pkg.spine[0].href)
            assertEquals("OEBPS/ch2.xhtml", pkg.spine[1].href)
            assertEquals(1, pkg.toc.size)
            assertEquals(0, pkg.toc[0].spineIndex)
            assertEquals("Section", pkg.toc[0].title)
            assertEquals(1, pkg.toc[0].children.single().spineIndex)
            assertArrayEquals("cover-image".toByteArray(), archive.extractCover(pkg))
        }
        file.delete()
    }

    @Test
    fun parsesEpub2NcxAndFallsBackToSpine() {
        val file = epub2()
        EpubArchive(file).use { archive ->
            val pkg = EpubBookParser.parse(archive)
            assertEquals("Legacy", pkg.metadata.title)
            assertEquals("OEBPS/images/cover.jpg", pkg.metadata.coverHref)
            assertEquals(1, pkg.toc.size)
            assertEquals("Chapter One", pkg.toc[0].title)
            assertEquals(1, pkg.toc[0].children.single().spineIndex)
            assertArrayEquals("jpeg-cover".toByteArray(), archive.extractCover(pkg))
        }
        file.delete()
    }

    @Test
    fun annotatesStructuralBlocksAndStylesheets() {
        val file = syntheticZip(
            mapOf(
                "OEBPS/ch.xhtml" to """
                    <html><head><title>Chapter title</title><link rel="stylesheet" href="css/book.css"/></head>
                    <body><h1 id="heading">Heading</h1><p>Hello <sup><a href="#fn1">1</a></sup></p>
                    <div><span>Leaf text</span></div><img src="x.png" alt="diagram"/></body></html>
                """.trimIndent(),
                "OEBPS/css/book.css" to "body{}",
            ),
        )
        val pkg = simplePackage("OEBPS/ch.xhtml")
        EpubArchive(file).use { archive ->
            val chapter = BlockAnnotator.annotateChapter(archive, pkg, 0)
            assertEquals("Chapter title", chapter.title)
            assertEquals(listOf("OEBPS/css/book.css"), chapter.stylesheets)
            assertEquals(listOf("h1", "p", "div", "img"), chapter.blocks.map { it.tagName })
            assertEquals(listOf("b0", "b1", "b2", "b3"), chapter.blocks.map { it.blockId })
            assertTrue(chapter.bodyHtml.contains("data-fr-block=\"b0\""))
            assertEquals("heading", chapter.blocks[0].originalId)
            assertEquals("diagram", chapter.blocks[3].plainText)
        }
        file.delete()
    }

    @Test
    fun structuralAlignmentIsOneToOneAndFallbackKeepsEveryBlock() {
        val left = syntheticZip(mapOf("OEBPS/ch.xhtml" to "<body><p id='a'>One</p><p id='b'>Two</p></body>"))
        val right = syntheticZip(mapOf("OEBPS/ch.xhtml" to "<body><p id='a'>一</p><p id='b'>二</p></body>"))
        val leftPkg = simplePackage("OEBPS/ch.xhtml")
        val rightPkg = simplePackage("OEBPS/ch.xhtml")
        EpubArchive(left).use { la -> EpubArchive(right).use { ra ->
            val exact = BilingualAligner.alignChapter(la, leftPkg, ra, rightPkg, 0)
            assertEquals(AlignmentStrategy.STRUCTURAL_EXACT, exact.strategy)
            assertEquals(2, exact.rows.size)
            assertTrue(exact.rows.all { it.leftBlocks.size == 1 && it.rightBlocks.size == 1 })
        } }

        val fallbackLeft = syntheticZip(mapOf("a.xhtml" to "<body><p>English paragraph one</p><p>English paragraph two</p></body>"))
        val fallbackRight = syntheticZip(mapOf("b.xhtml" to "<body><p>中文第一段</p><p>中文第二段拆分上</p><p>中文第二段拆分下</p></body>"))
        val fallbackLeftPkg = simplePackage("a.xhtml")
        val fallbackRightPkg = simplePackage("b.xhtml")
        EpubArchive(fallbackLeft).use { la -> EpubArchive(fallbackRight).use { ra ->
            val alignment = BilingualAligner.alignChapter(la, fallbackLeftPkg, ra, fallbackRightPkg, 0)
            assertEquals(AlignmentStrategy.FALLBACK_DP, alignment.strategy)
            assertEquals(2, alignment.rows.sumOf { it.leftBlocks.size })
            assertEquals(3, alignment.rows.sumOf { it.rightBlocks.size })
            assertTrue(alignment.rows.any { it.leftBlocks.size == 1 && it.rightBlocks.size == 2 })
        } }
        listOf(left, right, fallbackLeft, fallbackRight).forEach(File::delete)
    }

    @Test
    fun structuralAlignmentPreservesIdsAcrossMinorInsertion() {
        val left = syntheticZip(mapOf("same.xhtml" to "<body><p id='a'>A</p><p id='b'>B</p></body>"))
        val right = syntheticZip(mapOf("same.xhtml" to "<body><p id='a'>A</p><p id='extra'>X</p><p id='b'>B</p></body>"))
        val leftPkg = simplePackage("same.xhtml")
        val rightPkg = simplePackage("same.xhtml")
        EpubArchive(left).use { la -> EpubArchive(right).use { ra ->
            val alignment = BilingualAligner.alignChapter(la, leftPkg, ra, rightPkg, 0)
            assertEquals(AlignmentStrategy.STRUCTURAL_EXACT, alignment.strategy)
            assertEquals(2, alignment.rows.sumOf { it.leftBlocks.size })
            assertEquals(3, alignment.rows.sumOf { it.rightBlocks.size })
            assertEquals(listOf("a", null, "b"), alignment.rows.map { it.leftBlocks.singleOrNull()?.originalId })
            assertEquals(listOf("a", "extra", "b"), alignment.rows.map { it.rightBlocks.singleOrNull()?.originalId })
        } }
        listOf(left, right).forEach(File::delete)
    }

    @Test
    fun fallbackSupportsTwoToOneAndExplicitInsertions() {
        val left = syntheticZip(mapOf("left.xhtml" to "<body><p id='a'>first half</p><p id='b'>second half</p><p id='c'>tail</p></body>"))
        val right = syntheticZip(mapOf("right.xhtml" to "<body><p id='a'>first half and second half</p><p id='c'>tail</p><p id='extra'>extra note</p></body>"))
        val leftPkg = simplePackage("left.xhtml")
        val rightPkg = simplePackage("right.xhtml")
        EpubArchive(left).use { la -> EpubArchive(right).use { ra ->
            val alignment = BilingualAligner.alignChapter(la, leftPkg, ra, rightPkg, 0)
            assertEquals(3, alignment.rows.sumOf { it.leftBlocks.size })
            assertEquals(3, alignment.rows.sumOf { it.rightBlocks.size })
            assertTrue(alignment.rows.any { it.leftBlocks.size == 2 && it.rightBlocks.size == 1 })
            assertTrue(alignment.rows.any { it.leftBlocks.isEmpty() || it.rightBlocks.isEmpty() })
        } }
        listOf(left, right).forEach(File::delete)
    }

    @Test
    fun resolvesSameFileAndCrossFileFootnotesAndRecognizesMarkers() {
        val file = syntheticZip(
            mapOf(
                "OEBPS/ch.xhtml" to "<body><p>Text<sup><a href='#fn1'>[1]</a></sup></p><aside id='fn1'>Note one <a href='#x'>↩</a></aside><p id='inline'><a id='anchor'>x</a></p></body>",
                "OEBPS/notes.xhtml" to "<body><ol><li id='fn2'>Note two <a href='ch.xhtml#x'>↩</a></li></ol></body>",
            ),
        )
        EpubArchive(file).use { archive ->
            assertTrue(FootnoteResolver.isLikelyFootnoteLink("#fn1", "[1]", null, null, true))
            assertTrue(FootnoteResolver.isLikelyFootnoteLink("notes.xhtml#fn2", "2", null, null, false))
            assertTrue(FootnoteResolver.isLikelyFootnoteLink("#x", "x", "noteref", null, false))
            val same = FootnoteResolver.resolve(archive, "OEBPS/ch.xhtml", "#fn1", "[1]")
            assertNotNull(same)
            assertEquals("[1]", same!!.label)
            val cross = FootnoteResolver.resolve(archive, "OEBPS/ch.xhtml", "notes.xhtml#fn2", "2")
            assertNotNull(cross)
            assertFalse(cross!!.plainText.contains("↩"))
            assertEquals("OEBPS/notes.xhtml", cross.sourceHref)
        }
        file.delete()
    }

    @Test
    fun suggestsHighestConfidenceNonOverlappingPairs() {
        val books = listOf(
            BookSummaryForMatching("en", "The Great Book (English Original)", "A. Author", "en", "great.epub", 12, (1..10).map { "OEBPS/$it.xhtml" }.toSet()),
            BookSummaryForMatching("zh", "伟大的书（中文版）", "A. Author", "zh-CN", "great-zh.epub", 12, (1..10).map { "OEBPS/$it.xhtml" }.toSet()),
            BookSummaryForMatching("other-en", "Unrelated", "Someone", "en", "other.epub", 4),
        )
        val pairs = BookPairMatcher.suggestPairs(books)
        assertEquals(1, pairs.size)
        assertEquals("en", pairs.single().primaryId)
        assertEquals("zh", pairs.single().secondaryId)
        assertTrue(pairs.single().score >= 0.9)
        assertTrue(pairs.single().reason.contains("语言互补"))
    }

    private fun simplePackage(href: String): EpubPackage = EpubPackage(
        metadata = EpubMetadata("Test"),
        opfPath = "content.opf",
        manifest = mapOf("chapter" to ManifestItem("chapter", href, "application/xhtml+xml")),
        spine = listOf(SpineItem("chapter", href, "application/xhtml+xml", index = 0)),
        toc = emptyList(),
    )

    private fun epub3(chapter1: String, chapter2: String): File = syntheticZip(
        mapOf(
            "META-INF/container.xml" to """
                <container xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/package.opf"/></rootfiles></container>
            """.trimIndent(),
            "OEBPS/package.opf" to """
                <package xmlns="http://www.idpf.org/2007/opf" unique-identifier="id"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Demo</dc:title><dc:creator>Jane Doe</dc:creator><dc:language>en</dc:language><dc:identifier id="id">urn:demo</dc:identifier></metadata><manifest><item id="c1" href="ch1.xhtml" media-type="application/xhtml+xml"/><item id="c2" href="ch2.xhtml" media-type="application/xhtml+xml"/><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/><item id="cover" href="images/cover.jpg" media-type="image/jpeg" properties="cover-image"/></manifest><spine><itemref idref="c1"/><itemref idref="c2"/></spine></package>
            """.trimIndent(),
            "OEBPS/nav.xhtml" to """
                <html xmlns:epub="http://www.idpf.org/2007/ops"><body><nav epub:type="toc"><ol><li><a href="ch1.xhtml#one">Section</a><ol><li><a href="ch2.xhtml">Nested</a></li></ol></li></ol></nav></body></html>
            """.trimIndent(),
            "OEBPS/ch1.xhtml" to "<html><body>$chapter1</body></html>",
            "OEBPS/ch2.xhtml" to "<html><body>$chapter2</body></html>",
            "OEBPS/images/cover.jpg" to "cover-image",
        ),
    )

    private fun epub2(): File = syntheticZip(
        mapOf(
            "META-INF/container.xml" to "<container><rootfiles><rootfile full-path='OEBPS/content.opf'/></rootfiles></container>",
            "OEBPS/content.opf" to """
                <package unique-identifier="id"><metadata xmlns:dc="x"><dc:title>Legacy</dc:title><dc:creator>Author</dc:creator><dc:language>en</dc:language><dc:identifier id="id">legacy-id</dc:identifier><meta name="cover" content="cover-image"/></metadata><manifest><item id="c1" href="c1.xhtml" media-type="application/xhtml+xml"/><item id="c2" href="c2.xhtml" media-type="application/xhtml+xml"/><item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/><item id="cover-image" href="images/cover.jpg" media-type="image/jpeg"/></manifest><spine toc="ncx"><itemref idref="c1"/><itemref idref="c2"/></spine></package>
            """.trimIndent(),
            "OEBPS/toc.ncx" to """
                <ncx><navMap><navPoint id="n1"><navLabel><text>Chapter One</text></navLabel><content src="c1.xhtml"/><navPoint id="n2"><navLabel><text>Chapter Two</text></navLabel><content src="c2.xhtml#part"/></navPoint></navPoint></navMap></ncx>
            """.trimIndent(),
            "OEBPS/c1.xhtml" to "<body><p>One</p></body>",
            "OEBPS/c2.xhtml" to "<body><p>Two</p></body>",
            "OEBPS/images/cover.jpg" to "jpeg-cover",
        ),
    )

    private fun syntheticZip(entries: Map<String, String>): File {
        val file = Files.createTempFile("foldreader-core-", ".epub").toFile()
        ZipOutputStream(file.outputStream()).use { zip ->
            entries.forEach { (name, value) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(value.toByteArray())
                zip.closeEntry()
            }
        }
        return file
    }
}
