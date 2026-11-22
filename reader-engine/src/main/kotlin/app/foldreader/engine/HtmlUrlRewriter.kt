package app.foldreader.engine

import java.util.Locale

/**
 * Rewrites resources in an EPUB fragment to the reader's private virtual origin.
 *
 * The rewriter intentionally leaves normal anchor hrefs untouched.  A resolved
 * copy is placed in data-fr-resolved-href so the JavaScript reader can navigate
 * chapters without changing copy/paste behaviour or breaking footnote heuristics.
 */
object HtmlUrlRewriter {
    const val VIRTUAL_ORIGIN: String = "https://book.foldreader.local/"

    private val tagNamePattern = Regex("""(?is)<([A-Za-z][A-Za-z0-9:_-]*)(?:\s[^<>]*?)?>""")
    private val schemePattern = Regex("""^[A-Za-z][A-Za-z0-9+.-]*:""")

    /** Rewrites a complete XHTML/HTML fragment. */
    fun rewrite(
        html: String,
        basePath: String,
        mountPrefix: String = "/primary/",
    ): String = rewriteHtml(html, basePath, mountPrefix)

    fun rewriteHtml(
        html: String,
        basePath: String,
        mountPrefix: String = "/primary/",
    ): String {
        if (html.isEmpty()) return html
        return tagNamePattern.replace(html) { match ->
            rewriteTag(match.value, match.groupValues[1], basePath, mountPrefix)
        }
    }

    /**
     * Rewrites one URL against the directory containing [basePath].  Query and
     * fragment suffixes are retained exactly as supplied.
     */
    fun rewriteUrl(
        url: String,
        basePath: String,
        mountPrefix: String = "/primary/",
    ): String {
        val value = url.trim()
        if (value.isEmpty() || isPreservedUrl(value)) return value

        val suffixStart = value.indexOfFirst { it == '?' || it == '#' }
        val pathPart = if (suffixStart >= 0) value.substring(0, suffixStart) else value
        val suffix = if (suffixStart >= 0) value.substring(suffixStart) else ""
        if (pathPart.isEmpty()) return value

        val resolvedPath = normalizePath(
            if (pathPart.startsWith('/')) pathPart else {
                val directory = basePath.substringBeforeLast('/', missingDelimiterValue = "")
                if (directory.isEmpty()) pathPart else "$directory/$pathPart"
            },
        )
        return joinMountPrefix(mountPrefix, resolvedPath) + suffix
    }

    /** Rewrites a srcset while retaining descriptors such as 2x and 640w. */
    fun rewriteSrcset(
        srcset: String,
        basePath: String,
        mountPrefix: String = "/primary/",
    ): String {
        if (srcset.isBlank()) return srcset
        return splitSrcset(srcset).joinToString(", ") { candidate ->
            val trimmed = candidate.trim()
            if (trimmed.isEmpty()) return@joinToString trimmed
            val firstWhitespace = trimmed.indexOfFirst { it.isWhitespace() }
            val url = if (firstWhitespace < 0) trimmed else trimmed.substring(0, firstWhitespace)
            val descriptor = if (firstWhitespace < 0) "" else trimmed.substring(firstWhitespace)
            rewriteUrl(url, basePath, mountPrefix) + descriptor
        }
    }

    /** Whether the value must remain untouched because it is not an EPUB path. */
    fun isPreservedUrl(url: String): Boolean {
        val value = url.trim()
        return value.startsWith("#") ||
            schemePattern.containsMatchIn(value) ||
            value.startsWith("//")
    }

    /** Resolves an EPUB-relative path without adding a virtual-origin prefix. */
    fun resolvePath(basePath: String, relativePath: String): String {
        val value = relativePath.trim()
        if (value.isEmpty()) return normalizePath(basePath)
        val suffixStart = value.indexOfFirst { it == '?' || it == '#' }
        val pathPart = if (suffixStart >= 0) value.substring(0, suffixStart) else value
        val suffix = if (suffixStart >= 0) value.substring(suffixStart) else ""
        val joined = if (pathPart.startsWith('/')) {
            pathPart
        } else {
            val directory = basePath.substringBeforeLast('/', missingDelimiterValue = "")
            if (directory.isEmpty()) pathPart else "$directory/$pathPart"
        }
        return normalizePath(joined) + suffix
    }

    private fun rewriteTag(
        tag: String,
        tagName: String,
        basePath: String,
        mountPrefix: String,
    ): String {
        val lowerTag = tagName.lowercase(Locale.ROOT)
        val stylesheetLink = lowerTag == "link" &&
            Regex("""(?is)\brel\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""")
                .find(tag)
                ?.let { match ->
                    match.groupValues.drop(1).firstOrNull { it.isNotEmpty() }
                }
                ?.split(Regex("\\s+"))
                ?.any { it.equals("stylesheet", ignoreCase = true) } == true
        val mediaTag = lowerTag in setOf("img", "image", "video", "audio", "source", "track", "object", "use")
        var hasResolvedAttribute = false
        var anchorResolved: String? = null

        val output = StringBuilder(tag.length + 48)
        var index = 0
        var tagEnd = tag.length
        output.append(tag[0])
        index = 1
        while (index < tag.length) {
            if (tag[index] == '>') {
                if (anchorResolved != null && !hasResolvedAttribute) {
                    output.append(" data-fr-resolved-href=\"")
                    output.append(escapeAttribute(anchorResolved))
                    output.append('"')
                }
                output.append(tag.substring(index))
                tagEnd = index
                break
            }
            if (tag[index] == '/' && index + 1 < tag.length && tag[index + 1] == '>') {
                if (anchorResolved != null && !hasResolvedAttribute) {
                    output.append(" data-fr-resolved-href=\"")
                    output.append(escapeAttribute(anchorResolved))
                    output.append('"')
                }
                output.append(tag.substring(index))
                tagEnd = index
                break
            }

            val attributeStart = index
            while (index < tag.length && tag[index].isWhitespace()) index++
            if (index > attributeStart) output.append(tag.substring(attributeStart, index))
            if (index >= tag.length || tag[index] == '>' || (tag[index] == '/' && index + 1 < tag.length && tag[index + 1] == '>')) {
                output.append(tag.substring(index))
                tagEnd = index
                break
            }

            val nameStart = index
            while (index < tag.length && isAttributeNameChar(tag[index])) index++
            if (index == nameStart) {
                output.append(tag[index])
                index++
                continue
            }
            val attributeName = tag.substring(nameStart, index)
            val lowerName = attributeName.lowercase(Locale.ROOT)
            output.append(attributeName)

            val beforeEquals = index
            while (index < tag.length && tag[index].isWhitespace()) index++
            if (index == tag.length || tag[index] != '=') {
                output.append(tag.substring(beforeEquals, index))
                continue
            }
            output.append(tag.substring(beforeEquals, index + 1))
            index++
            while (index < tag.length && tag[index].isWhitespace()) {
                output.append(tag[index])
                index++
            }
            if (index >= tag.length) break

            val quote = if (tag[index] == '\"' || tag[index] == '\'') tag[index] else null
            if (quote != null) {
                output.append(quote)
                index++
            }
            val valueStart = index
            if (quote != null) {
                while (index < tag.length && tag[index] != quote) index++
            } else {
                while (index < tag.length && !tag[index].isWhitespace() && tag[index] != '>') index++
            }
            val originalValue = tag.substring(valueStart, index)
            val rewrittenValue = when {
                lowerName == "srcset" -> rewriteSrcset(originalValue, basePath, mountPrefix)
                lowerName == "src" || lowerName == "poster" || lowerName == "xlink:href" ->
                    rewriteUrl(originalValue, basePath, mountPrefix)
                lowerName == "href" && lowerTag == "a" -> {
                    anchorResolved = rewriteUrl(originalValue, basePath, mountPrefix)
                    originalValue
                }
                lowerName == "href" && (stylesheetLink || mediaTag) ->
                    rewriteUrl(originalValue, basePath, mountPrefix)
                else -> originalValue
            }
            if (lowerName == "data-fr-resolved-href") hasResolvedAttribute = true
            output.append(
                if (rewrittenValue == originalValue) originalValue
                else escapeAttribute(rewrittenValue, quote),
            )
            if (quote != null && index < tag.length) {
                output.append(quote)
                index++
            }
        }
        if (tagEnd == tag.length) return output.toString()
        return output.toString()
    }

    private fun escapeAttribute(value: String, quote: Char? = null): String {
        // URLs commonly contain apostrophes, so only escape the delimiter in use.
        return value.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .let { escaped ->
                when (quote) {
                    '\'' -> escaped.replace("'", "&#39;")
                    '\"' -> escaped.replace("\"", "&quot;")
                    else -> escaped
                }
            }
    }

    private fun isAttributeNameChar(char: Char): Boolean =
        char.isLetterOrDigit() || char == ':' || char == '_' || char == '-' || char == '.'

    private fun joinMountPrefix(prefix: String, path: String): String {
        val normalizedPrefix = if (prefix.endsWith('/')) prefix else "$prefix/"
        return normalizedPrefix + path.trimStart('/')
    }

    private fun normalizePath(path: String): String {
        val result = ArrayDeque<String>()
        path.replace('\\', '/').split('/').forEach { segment ->
            when {
                segment.isEmpty() || segment == "." -> Unit
                segment == ".." -> if (result.isNotEmpty()) result.removeLast()
                else -> result.addLast(segment)
            }
        }
        return result.joinToString("/")
    }

    private fun splitSrcset(value: String): List<String> {
        val result = mutableListOf<String>()
        var start = 0
        var index = 0
        while (index < value.length) {
            if (value[index] == ',') {
                val candidate = value.substring(start, index)
                val isDataUrl = candidate.trimStart().startsWith("data:", ignoreCase = true)
                val next = value.getOrNull(index + 1)
                // A comma followed by whitespace is the srcset candidate
                // separator even when the previous URL is a data URL.
                if (!isDataUrl || next?.isWhitespace() == true) {
                    result += candidate
                    start = index + 1
                }
            }
            index++
        }
        result += value.substring(start)
        return result
    }
}
