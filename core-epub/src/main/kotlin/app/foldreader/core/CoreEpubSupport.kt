package app.foldreader.core

import org.jsoup.nodes.Element
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale

/** Small, deliberately dependency-light helpers shared by the EPUB readers. */
internal object EpubPath {
    data class Reference(val path: String, val fragment: String?)

    fun splitReference(value: String): Reference {
        val raw = value.trim().replace('\\', '/')
        val hash = raw.indexOf('#')
        val beforeFragment = if (hash >= 0) raw.substring(0, hash) else raw
        val fragment = if (hash >= 0) decode(raw.substring(hash + 1)) else null
        val query = beforeFragment.indexOf('?')
        val path = if (query >= 0) beforeFragment.substring(0, query) else beforeFragment
        return Reference(decode(path), fragment?.takeIf { it.isNotEmpty() })
    }

    fun decode(value: String): String {
        if ('%' !in value) return value
        // URLDecoder treats '+' as a space. In an EPUB href it is a literal plus.
        val escapedPlus = value.replace("+", "%2B")
        return try {
            URLDecoder.decode(escapedPlus, StandardCharsets.UTF_8.name())
        } catch (_: IllegalArgumentException) {
            value
        }
    }

    fun normalize(value: String): String {
        return normalizeDecodedPath(splitReference(value).path)
    }

    /** Normalizes a path that has already had its query/fragment removed and URL-decoded. */
    fun normalizeDecodedPath(value: String): String {
        val path = value.replace('\\', '/')
        val stack = ArrayDeque<String>()
        for (part in path.split('/')) {
            when {
                part.isEmpty() || part == "." -> Unit
                part == ".." -> if (stack.isNotEmpty()) stack.removeLast()
                else -> stack.addLast(part)
            }
        }
        return stack.joinToString("/")
    }

    fun resolve(basePath: String, relativeHref: String): String {
        val base = normalize(basePath)
        val reference = splitReference(relativeHref)
        if (reference.path.isEmpty()) return base
        val path = reference.path.replace('\\', '/')
        return if (path.startsWith('/')) {
            normalizeDecodedPath(path)
        } else {
            val directory = base.substringBeforeLast('/', "")
            normalizeDecodedPath(if (directory.isEmpty()) path else "$directory/$path")
        }
    }

    fun basename(path: String): String = normalize(path).substringAfterLast('/')

}

internal fun Element.localTagName(): String =
    (normalName().ifBlank { tagName() }).substringAfterLast(':').lowercase(Locale.ROOT)

internal fun Element.attributeLocal(name: String): String {
    val wanted = name.lowercase(Locale.ROOT)
    for (attribute in attributes()) {
        val key = attribute.key.substringAfterLast(':').lowercase(Locale.ROOT)
        if (key == wanted || attribute.key.equals(name, ignoreCase = true)) return attribute.value
    }
    return ""
}

internal fun Element.attributeTokens(name: String): Set<String> =
    attributeLocal(name)
        .split(Regex("\\s+"))
        .mapNotNull { it.trim().takeIf(String::isNotEmpty) }
        .map { it.lowercase(Locale.ROOT) }
        .toSet()

internal fun Element.descendantsByLocalName(name: String): List<Element> =
    getAllElements().filter { it.localTagName() == name.lowercase(Locale.ROOT) }

