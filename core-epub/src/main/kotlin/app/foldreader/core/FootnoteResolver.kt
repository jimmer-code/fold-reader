package app.foldreader.core

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.util.Locale

object FootnoteResolver {
    private val markerPattern = Regex("^(?:\\[?\\d{1,3}\\]?|[*†‡]+|注\\s*\\d{1,3})$", RegexOption.IGNORE_CASE)
    private val backlinkTextPattern = Regex("(?:↩|↑|back(?:link)?|return)", RegexOption.IGNORE_CASE)
    private val backlinkHrefPattern = Regex("(?:back|return|fnref|noteref)", RegexOption.IGNORE_CASE)

    fun isLikelyFootnoteLink(
        href: String,
        linkText: String,
        epubType: String?,
        role: String?,
        inSup: Boolean,
    ): Boolean {
        val typeTokens = epubType.orEmpty().split(Regex("\\s+")).filter(String::isNotBlank)
        if (typeTokens.any { it.substringAfterLast(':').equals("noteref", ignoreCase = true) }) return true
        if (role.orEmpty().split(Regex("\\s+")).any { it.equals("doc-noteref", ignoreCase = true) }) return true

        val reference = EpubPath.splitReference(href)
        val pathLower = reference.path.lowercase(Locale.ROOT)
        val hrefLower = href.lowercase(Locale.ROOT)
        val hasFragment = reference.fragment != null
        if (hasFragment && Regex("#(?:fn|ftn|note|footnote|endnote)[\\w-]*", RegexOption.IGNORE_CASE).containsMatchIn(hrefLower)) {
            return true
        }
        val fileStem = pathLower.substringAfterLast('/').substringBeforeLast('.', "")
        if (hasFragment && (
                fileStem.contains("footnote") ||
                    fileStem.contains("endnote") ||
                    fileStem == "note" ||
                    fileStem == "notes" ||
                    pathLower.split('/').dropLast(1).any { segment ->
                        segment == "note" || segment == "notes" ||
                            segment.contains("footnote") || segment.contains("endnote")
                    }
                )) {
            return true
        }
        val label = linkText.trim()
        return inSup && label.length <= 8 && markerPattern.matches(label)
    }

    fun resolve(
        archive: EpubArchive,
        currentChapterHref: String,
        targetHref: String,
        linkLabel: String,
    ): FootnoteContent? {
        val reference = EpubPath.splitReference(targetHref)
        val sourceHref = archive.resolveRelative(currentChapterHref, reference.path)
        val source = archive.readText(sourceHref) ?: return null
        val document = Jsoup.parse(source, sourceHref, Parser.htmlParser())
        val fragment = reference.fragment ?: return null
        val target = findById(document, fragment) ?: return null
        val root = blockRoot(target, document)
        val cleaned = root.clone()
        removeBacklinks(cleaned)
        val cleanedHtml = cleaned.outerHtml()
            .replace(Regex("(?:↩|↑)"), "")
            .replace(Regex("\\s+(?:back|return)\\b", RegexOption.IGNORE_CASE), "")
            .trim()
        val plainText = Jsoup.parse(cleanedHtml, sourceHref, Parser.htmlParser())
            .text()
            .replace(Regex("(?:↩|↑)"), "")
            .replace(Regex("\\s+(?:back|return)\\b", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (plainText.isEmpty() && cleanedHtml.isEmpty()) return null
        val label = linkLabel.trim().ifEmpty { plainText.take(80) }
        return FootnoteContent(
            label = label,
            html = cleanedHtml,
            plainText = plainText,
            sourceHref = sourceHref,
        )
    }

    private fun findById(document: org.jsoup.nodes.Document, id: String): Element? {
        document.getAllElements().firstOrNull { it.attr("id") == id }?.let { return it }
        return document.getAllElements().firstOrNull { it.attr("name") == id }
    }

    private fun blockRoot(target: Element, document: org.jsoup.nodes.Document): Element {
        val blockTags = setOf("aside", "li", "div", "p", "section", "blockquote", "figure", "td")
        if (target.localTagName() in blockTags) return target
        var current = target.parent()
        while (current != null && current !== document) {
            if (current.localTagName() in blockTags) return current
            current = current.parent()
        }
        return target
    }

    private fun removeBacklinks(root: Element) {
        root.select("a").toList().forEach { link ->
            val text = link.text().trim()
            val href = link.attr("href")
            if (backlinkTextPattern.containsMatchIn(text) || backlinkHrefPattern.containsMatchIn(href)) {
                link.remove()
            }
        }
    }
}

