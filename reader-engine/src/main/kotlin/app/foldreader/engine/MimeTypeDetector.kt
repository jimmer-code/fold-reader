package app.foldreader.engine

import java.net.URLConnection
import java.util.Locale

/** MIME detection for EPUB resources served through the virtual WebView origin. */
object MimeTypeDetector {
    private val knownTypes = mapOf(
        "xhtml" to "application/xhtml+xml",
        "html" to "text/html",
        "htm" to "text/html",
        "css" to "text/css",
        "js" to "application/javascript",
        "mjs" to "application/javascript",
        "json" to "application/json",
        "xml" to "application/xml",
        "opf" to "application/oebps-package+xml",
        "ncx" to "application/x-dtbncx+xml",
        "smil" to "application/smil+xml",
        "svg" to "image/svg+xml",
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "png" to "image/png",
        "gif" to "image/gif",
        "webp" to "image/webp",
        "avif" to "image/avif",
        "bmp" to "image/bmp",
        "ico" to "image/x-icon",
        "woff" to "font/woff",
        "woff2" to "font/woff2",
        "ttf" to "font/ttf",
        "otf" to "font/otf",
        "eot" to "application/vnd.ms-fontobject",
        "mp3" to "audio/mpeg",
        "m4a" to "audio/mp4",
        "ogg" to "audio/ogg",
        "oga" to "audio/ogg",
        "wav" to "audio/wav",
        "mp4" to "video/mp4",
        "m4v" to "video/mp4",
        "webm" to "video/webm",
        "ogv" to "video/ogg",
        "pdf" to "application/pdf",
        "txt" to "text/plain",
        "bin" to "application/octet-stream",
    )

    fun detect(path: String): String {
        val cleanPath = path.substringBefore('?').substringBefore('#')
        val extension = cleanPath.substringAfterLast('.', missingDelimiterValue = "")
            .lowercase(Locale.ROOT)
        return knownTypes[extension]
            ?: URLConnection.guessContentTypeFromName(cleanPath)
            ?: "application/octet-stream"
    }

    fun mimeTypeFor(path: String): String = detect(path)

    fun isTextual(mimeType: String): Boolean = mimeType.lowercase(Locale.ROOT).let {
        it.startsWith("text/") ||
            it == "application/xhtml+xml" ||
            it == "application/xml" ||
            it == "application/javascript" ||
            it == "application/json" ||
            it.endsWith("+xml") ||
            it.endsWith("+json")
    }
}

fun detectMimeType(path: String): String = MimeTypeDetector.detect(path)
