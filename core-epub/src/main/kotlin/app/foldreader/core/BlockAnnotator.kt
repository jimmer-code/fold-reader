package app.foldreader.core

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser
import java.util.Locale

object BlockAnnotator {
    private val structuralTags = setOf(
        "h1", "h2", "h3", "h4", "h5", "h6",
        "p", "blockquote", "pre", "figure", "table", "li",
    )
    private val nestedBlockTags = structuralTags + setOf(
        "div", "section", "article", "aside", "main", "header", "footer",
        "nav", "ul", "ol", "dl", "dt", "dd", "address", "form", "hr",
    )
    private val mediaTags = setOf("img", "svg", "math", "video", "audio", "canvas", "object", "iframe")

    fun annotateChapter(
        archive: EpubArchive,
        pkg: EpubPackage,
        spineIndex: Int,
    ): AnnotatedChapter = parseChapter(archive, pkg, spineIndex, includeHtml = true)

    internal fun parseChapter(
        archive: EpubArchive,
        pkg: EpubPackage,
        spineIndex: Int,
        includeHtml: Boolean,
    ): AnnotatedChapter {
        if (pkg.spine.isEmpty()) {
            return AnnotatedChapter(
                spineIndex = 0,
                href = "",
                title = pkg.metadata.title,
                bodyHtml = "",
            )
        }
        val actualIndex = spineIndex.coerceIn(0, pkg.spine.lastIndex)
        val spineItem = pkg.spine[actualIndex]
        val source = archive.readText(spineItem.href).orEmpty()
        val document = Jsoup.parse(source, spineItem.href, Parser.htmlParser())
        document.outputSettings().prettyPrint(false)
        val title = document.getElementsByTag("title").firstOrNull()?.text()?.trim()
            ?.takeIf(String::isNotEmpty)
            ?: document.selectFirst("h1, h2")?.text()?.trim().orEmpty()
            .ifEmpty { EpubPath.basename(spineItem.href).substringBeforeLast('.') }
        val stylesheets = if (!includeHtml) emptyList() else document.getAllElements()
            .filter { it.localTagName() == "link" }
            .filter { it.attributeTokens("rel").contains("stylesheet") }
            .mapNotNull { link ->
                link.attributeLocal("href")
                    .takeIf(String::isNotBlank)
                    ?.let { archive.resolveRelative(spineItem.href, it) }
            }
            .distinct()

        val body = document.body()
        val blocks = mutableListOf<BlockFragment>()
        if (body.children().isEmpty() && body.hasText()) body.html("<p>${body.html()}</p>")
        collectBlocks(body, blocks, includeHtml)

        return AnnotatedChapter(
            spineIndex = actualIndex,
            href = spineItem.href,
            title = title,
            bodyHtml = if (includeHtml) body.html() else "",
            stylesheets = stylesheets,
            blocks = blocks,
        )
    }

    private fun collectBlocks(parent: Element, output: MutableList<BlockFragment>, includeHtml: Boolean) {
        val children = parent.children().toList()
        for (child in children) {
            val tag = child.localTagName()
            when {
                tag in structuralTags -> addBlock(child, output, includeHtml)
                tag in mediaTags -> addBlock(child, output, includeHtml)
                tag == "script" || tag == "style" || tag == "noscript" -> Unit
                tag == "div" && isLeafDiv(child) -> addBlock(child, output, includeHtml)
                else -> collectBlocks(child, output, includeHtml)
            }
        }
    }

    private fun isLeafDiv(element: Element): Boolean {
        if (element.children().any { it.localTagName() in nestedBlockTags }) return false
        val hasDirectText = element.text().trim().isNotEmpty()
        val hasInlineMedia = element.children().any { it.localTagName() in mediaTags }
        return hasDirectText || hasInlineMedia
    }

    private fun addBlock(element: Element, output: MutableList<BlockFragment>, includeHtml: Boolean) {
        val blockId = "b${output.size}"
        val originalId = element.attr("id").takeIf(String::isNotBlank)
        element.attr("data-fr-block", blockId)
        // Match DOM Range offsets exactly, including leading whitespace and split inline runs.
        if (!includeHtml) {
            val text = buildString {
                element.forEachNode { if (it is TextNode) append(it.wholeText) }
            }
            output += BlockFragment(blockId, element.tagName(), "", text)
            return
        }
        var plainText = if (element.localTagName() == "pre" || element.localTagName() == "code") {
            element.wholeText().trim()
        } else {
            element.text().trim()
        }
        if (plainText.isEmpty()) {
            plainText = element.select("img").joinToString(" ") { it.attr("alt").trim() }.trim()
        }
        output += BlockFragment(
            blockId = blockId,
            tagName = element.localTagName().lowercase(Locale.ROOT),
            outerHtml = element.outerHtml(),
            plainText = plainText,
            originalId = originalId,
        )
    }
}
