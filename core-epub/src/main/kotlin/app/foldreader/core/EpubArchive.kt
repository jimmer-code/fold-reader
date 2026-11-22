package app.foldreader.core

import java.io.Closeable
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * A lazy, thread-safe view over an EPUB ZIP archive.
 *
 * The archive is indexed in memory, but file contents are only read when requested. This keeps
 * importing a book with thousands of images cheap and avoids creating an extracted copy on disk.
 */
class EpubArchive(val file: File) : Closeable {
    private val lock = Any()
    private var zipFile: ZipFile? = null
    private var closed = false
    private var entryIndex: LinkedHashMap<String, ZipEntry>? = null
    private var foldedEntryIndex: HashMap<String, ZipEntry>? = null
    private var cachedEntryPaths: Set<String>? = null

    private fun ensureIndexLocked(): LinkedHashMap<String, ZipEntry> {
        check(!closed) { "EPUB archive has been closed" }
        entryIndex?.let { return it }
        val zip = zipFile ?: ZipFile(file).also { zipFile = it }
        val exact = LinkedHashMap<String, ZipEntry>()
        val folded = HashMap<String, ZipEntry>()
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            val entry = entries.nextElement()
            val normalized = EpubPath.normalizeDecodedPath(EpubPath.decode(entry.name))
            if (normalized.isEmpty()) continue
            exact.putIfAbsent(normalized, entry)
            folded.putIfAbsent(normalized.lowercase(Locale.ROOT), entry)
        }
        entryIndex = exact
        foldedEntryIndex = folded
        cachedEntryPaths = exact.keys.toSet()
        return exact
    }

    private fun findEntryLocked(path: String): ZipEntry? {
        val exact = ensureIndexLocked()
        val normalized = EpubPath.normalize(path)
        return exact[normalized]
            ?: foldedEntryIndex?.get(normalized.lowercase(Locale.ROOT))
    }

    fun listEntries(): Set<String> = synchronized(lock) {
        ensureIndexLocked()
        cachedEntryPaths!!
    }

    fun readBytes(normalizedPath: String): ByteArray? = synchronized(lock) {
        val zip = zipFile ?: run {
            ensureIndexLocked()
            zipFile!!
        }
        val entry = findEntryLocked(normalizedPath) ?: return@synchronized null
        if (entry.isDirectory) return@synchronized ByteArray(0)
        zip.getInputStream(entry).use { it.readBytes() }
    }

    fun readText(normalizedPath: String): String? =
        readBytes(normalizedPath)?.toString(StandardCharsets.UTF_8)

    fun resolveRelative(basePath: String, relativeHref: String): String =
        EpubPath.resolve(basePath, relativeHref)

    fun extractCover(pkg: EpubPackage): ByteArray? = synchronized(lock) {
        val candidates = LinkedHashSet<String>()
        pkg.metadata.coverHref?.takeIf { it.isNotBlank() }?.let {
            val normalized = EpubPath.normalize(it)
            val opfDirectory = EpubPath.normalize(pkg.opfPath).substringBeforeLast('/', "")
            if (opfDirectory.isNotEmpty() && normalized.startsWith("$opfDirectory/")) {
                candidates += normalized
            }
            candidates += resolveRelative(pkg.opfPath, it)
            candidates += normalized
        }

        pkg.manifest.values
            .filter { it.properties.any { property -> property.equals("cover-image", ignoreCase = true) } }
            .forEach { candidates += it.href }

        // EpubPackage normally already has this href from the EPUB 2 metadata <meta name="cover">
        // element. Looking for a manifest id named cover keeps this method useful for packages
        // assembled by callers as well.
        val coverId = pkg.manifest.keys.firstOrNull { it.equals("cover", ignoreCase = true) }
        if (coverId != null) candidates += pkg.manifest.getValue(coverId).href

        pkg.manifest.values
            .filter { item ->
                val type = item.mediaType.lowercase(Locale.ROOT)
                val id = item.id.lowercase(Locale.ROOT)
                val href = item.href.lowercase(Locale.ROOT)
                type.startsWith("image/") &&
                    (id.contains("cover") || href.contains("cover"))
            }
            .forEach { candidates += it.href }

        for (candidate in candidates) {
            readBytes(candidate)?.let { return@synchronized it }
        }
        null
    }

    override fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            entryIndex = null
            foldedEntryIndex = null
            cachedEntryPaths = null
            zipFile?.close()
            zipFile = null
        }
    }
}

