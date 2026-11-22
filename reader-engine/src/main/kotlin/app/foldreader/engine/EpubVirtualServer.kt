package app.foldreader.engine

import android.content.Context
import android.net.Uri
import android.util.LruCache
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import app.foldreader.core.AlignedRow
import app.foldreader.core.BlockAnnotator
import app.foldreader.core.BlockFragment
import app.foldreader.core.BilingualAligner
import app.foldreader.core.EpubArchive
import app.foldreader.core.EpubPackage
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Offline WebView resource server. The EPUB zip files stay indexed and are
 * read on demand through a private HTTPS origin.
 */
class EpubVirtualServer(
    private val context: Context,
    val primaryArchive: EpubArchive,
    val primaryPackage: EpubPackage,
    val secondaryArchive: EpubArchive? = null,
    val secondaryPackage: EpubPackage? = null,
    cacheCapacityBytes: Int = DEFAULT_CACHE_BYTES,
) : WebViewClient(), Closeable {

    constructor(
        context: Context,
        primaryFile: File,
        primaryPackage: EpubPackage,
        secondaryFile: File? = null,
        secondaryPackage: EpubPackage? = null,
        cacheCapacityBytes: Int = DEFAULT_CACHE_BYTES,
    ) : this(
        context = context,
        primaryArchive = EpubArchive(primaryFile),
        primaryPackage = primaryPackage,
        secondaryArchive = secondaryFile?.let(::EpubArchive),
        secondaryPackage = secondaryPackage,
        cacheCapacityBytes = cacheCapacityBytes,
    )

    private val closed = AtomicBoolean(false)
    private val chapterExecutor = Executors.newSingleThreadExecutor(object : ThreadFactory {
        override fun newThread(runnable: Runnable): Thread =
            Thread(runnable, "foldreader-chapter").apply { isDaemon = true }
    })
    private val byteCache = object : LruCache<String, ByteArray>(cacheCapacityBytes.coerceAtLeast(1)) {
        override fun sizeOf(key: String, value: ByteArray): Int = value.size
    }
    private val knownEntries = Collections.synchronizedMap(mutableMapOf<String, Set<String>>())
    internal var onPageFinishedListener: ((WebView, String) -> Unit)? = null

    override fun onPageFinished(view: WebView, url: String) {
        onPageFinishedListener?.invoke(view, url)
    }

    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest): WebResourceResponse =
        respond(request.url)

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun shouldInterceptRequest(view: WebView?, url: String?): WebResourceResponse =
        url?.let { respond(Uri.parse(it)) } ?: blockedResponse("Malformed request")

    private fun respond(uri: Uri): WebResourceResponse {
        if (closed.get()) return blockedResponse("Reader is closed")
        if (uri.scheme != "https" || uri.host != HOST) {
            return blockedResponse("External network access is disabled")
        }

        val path = uri.path ?: "/"
        return when {
            path == "/" -> assetResponse("reader/reader.html")
            path.startsWith("/assets/") ->
                assetResponse("reader/${decodePath(path.removePrefix("/assets/"))}")
            path.startsWith("/shell/") -> assetResponse("reader/reader.html")
            path.startsWith("/primary/") ->
                archiveResponse("primary", decodePath(path.removePrefix("/primary/")))
            path.startsWith("/secondary/") ->
                archiveResponse("secondary", decodePath(path.removePrefix("/secondary/")))
            path == "/api/chapter" || path == "/api/chapter-data" -> chapterResponse(uri)
            else -> notFoundResponse("Unknown reader route")
        }
    }

    private fun assetResponse(assetPath: String): WebResourceResponse {
        if (!isSafeEntryPath(assetPath)) return notFoundResponse("Invalid asset path")
        return try {
            val bytes = context.assets.open(assetPath).use { it.readBytes() }
            response(bytes, MimeTypeDetector.detect(assetPath))
        } catch (_: IOException) {
            notFoundResponse("Asset not found")
        }
    }

    private fun archiveResponse(mount: String, entryPath: String): WebResourceResponse {
        if (!isSafeEntryPath(entryPath)) return notFoundResponse("Invalid EPUB path")
        val archive = when (mount) {
            "primary" -> primaryArchive
            "secondary" -> secondaryArchive
            else -> null
        } ?: return notFoundResponse("Secondary EPUB is not paired")
        val cacheKey = "$mount/$entryPath"
        val bytes = synchronized(byteCache) {
            byteCache.get(cacheKey) ?: archive.readBytes(entryPath)?.also { byteCache.put(cacheKey, it) }
        } ?: return notFoundResponse("EPUB entry not found")
        return response(bytes, MimeTypeDetector.detect(entryPath))
    }

    private fun chapterResponse(uri: Uri): WebResourceResponse {
        val mode = uri.getQueryParameter("mode")
            ?.let { value -> runCatching { ReaderMode.valueOf(value.uppercase()) }.getOrNull() }
            ?: ReaderMode.SINGLE_PAGE
        val index = uri.getQueryParameter("index")?.toIntOrNull() ?: 0
        val swap = uri.getQueryParameter("swap")?.toBooleanStrictOrNull() ?: false

        return try {
            val future: Future<ReaderChapterPayload> = chapterExecutor.submit<ReaderChapterPayload> {
                prepareChapter(mode, index, swap)
            }
            val payload = future.get(CHAPTER_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            response(
                ReaderJson.encodeChapter(payload).toByteArray(StandardCharsets.UTF_8),
                "application/json",
            )
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            errorResponse(503, "Chapter request interrupted")
        } catch (_: Exception) {
            errorResponse(500, "Unable to prepare chapter")
        }
    }

    private fun prepareChapter(mode: ReaderMode, requestedIndex: Int, swap: Boolean): ReaderChapterPayload =
        when (mode) {
            ReaderMode.SINGLE_PAGE,
            ReaderMode.DUAL_PAGE,
            -> prepareSingle(mode, requestedIndex)

            ReaderMode.BILINGUAL_SIDE_BY_SIDE,
            ReaderMode.BILINGUAL_INTERLEAVED,
            -> prepareBilingual(mode, requestedIndex, swap)
        }

    private fun prepareSingle(mode: ReaderMode, requestedIndex: Int): ReaderChapterPayload {
        val index = requestedIndex.coerceIn(0, (primaryPackage.spine.size - 1).coerceAtLeast(0))
        val annotated = BlockAnnotator.annotateChapter(primaryArchive, primaryPackage, index)
        val mount = mountUrl("primary")
        return ReaderChapterPayload(
            mode = mode,
            chapterIndex = index,
            title = annotated.title,
            href = annotated.href,
            stylesheets = annotated.stylesheets.map { resolveStyleUrl(primaryArchive, annotated.href, it, mount) },
            bodyHtml = HtmlUrlRewriter.rewriteHtml(annotated.bodyHtml, annotated.href, mount),
            blocks = annotated.blocks.rewrite(annotated.href, mount),
            spineCount = primaryPackage.spine.size,
        )
    }

    private fun prepareBilingual(mode: ReaderMode, requestedIndex: Int, swap: Boolean): ReaderChapterPayload {
        val secondary = secondaryArchive
        val secondaryPkg = secondaryPackage
        if (secondary == null || secondaryPkg == null || secondaryPkg.spine.isEmpty()) {
            val fallback = prepareSingle(mode, requestedIndex)
            return fallback.copy(leftStylesheets = fallback.stylesheets)
        }

        val leftArchive: EpubArchive
        val leftPackage: EpubPackage
        val rightArchive: EpubArchive
        val rightPackage: EpubPackage
        val leftMount: String
        val rightMount: String
        if (swap) {
            leftArchive = secondary
            leftPackage = secondaryPkg
            rightArchive = primaryArchive
            rightPackage = primaryPackage
            leftMount = mountUrl("secondary")
            rightMount = mountUrl("primary")
        } else {
            leftArchive = primaryArchive
            leftPackage = primaryPackage
            rightArchive = secondary
            rightPackage = secondaryPkg
            leftMount = mountUrl("primary")
            rightMount = mountUrl("secondary")
        }

        val leftIndex = requestedIndex.coerceIn(0, (leftPackage.spine.size - 1).coerceAtLeast(0))
        val alignment = BilingualAligner.alignChapter(
            leftArchive = leftArchive,
            leftPkg = leftPackage,
            rightArchive = rightArchive,
            rightPkg = rightPackage,
            leftChapterIndex = leftIndex,
        )
        val leftHref = alignment.leftHref.ifBlank {
            leftPackage.spine.getOrNull(alignment.leftChapterIndex)?.href.orEmpty()
        }
        val rightHref = alignment.rightHref.ifBlank {
            rightPackage.spine.getOrNull(alignment.rightChapterIndex)?.href.orEmpty()
        }
        return ReaderChapterPayload(
            mode = mode,
            chapterIndex = leftIndex,
            title = alignment.leftTitle,
            href = leftHref,
            stylesheets = alignment.leftStylesheets.map {
                resolveStyleUrl(leftArchive, leftHref, it, leftMount)
            },
            spineCount = maxOf(leftPackage.spine.size, rightPackage.spine.size),
            alignmentStrategy = alignment.strategy,
            rows = alignment.rows.rewrite(leftHref, leftMount, rightHref, rightMount),
            leftChapterIndex = alignment.leftChapterIndex,
            rightChapterIndex = alignment.rightChapterIndex,
            leftTitle = alignment.leftTitle,
            rightTitle = alignment.rightTitle,
            leftHref = alignment.leftHref,
            rightHref = alignment.rightHref,
            leftStylesheets = alignment.leftStylesheets.map {
                resolveStyleUrl(leftArchive, leftHref, it, leftMount)
            },
            rightStylesheets = alignment.rightStylesheets.map {
                resolveStyleUrl(rightArchive, rightHref, it, rightMount)
            },
        )
    }

    private fun resolveStyleUrl(
        archive: EpubArchive,
        basePath: String,
        rawHref: String,
        mount: String,
    ): String {
        val suffixStart = rawHref.indexOfFirst { it == '?' || it == '#' }
        val rawPath = if (suffixStart >= 0) rawHref.substring(0, suffixStart) else rawHref
        val suffix = if (suffixStart >= 0) rawHref.substring(suffixStart) else ""
        val archiveResolved = archive.resolveRelative(basePath, rawPath).trimStart('/')
        val candidates = listOf(
            archiveResolved,
            HtmlUrlRewriter.resolvePath(basePath, rawPath),
            rawPath.trimStart('/'),
        ).map { it.trimStart('/') }.distinct()
        val entries = knownEntriesFor(archive)
        val selected = candidates.firstOrNull { entries.isEmpty() || entries.contains(it) } ?: candidates.first()
        return mount.trimEnd('/') + "/" + selected + suffix
    }

    private fun knownEntriesFor(archive: EpubArchive): Set<String> =
        knownEntries.getOrPut(archive.file.absolutePath) { archive.listEntries() }

    private fun mountUrl(mount: String): String = "$VIRTUAL_ORIGIN$mount/"

    private fun response(bytes: ByteArray, mimeType: String): WebResourceResponse {
        val encoding = if (MimeTypeDetector.isTextual(mimeType)) "UTF-8" else null
        return WebResourceResponse(mimeType, encoding, ByteArrayInputStream(bytes))
    }

    private fun notFoundResponse(message: String): WebResourceResponse = errorResponse(404, message)

    private fun blockedResponse(message: String): WebResourceResponse = errorResponse(403, message)

    private fun errorResponse(statusCode: Int, message: String): WebResourceResponse =
        WebResourceResponse(
            "text/plain",
            "UTF-8",
            statusCode,
            when (statusCode) {
                403 -> "Forbidden"
                404 -> "Not Found"
                503 -> "Service Unavailable"
                else -> "Internal Server Error"
            },
            mapOf("Cache-Control" to "no-store"),
            ByteArrayInputStream(message.toByteArray(StandardCharsets.UTF_8)),
        )

    private fun decodePath(path: String): String = Uri.decode(path).trimStart('/')

    private fun isSafeEntryPath(path: String): Boolean =
        path.isNotEmpty() &&
            path.replace('\\', '/').split('/').none { it == ".." || it.isEmpty() && path != "/" }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        chapterExecutor.shutdownNow()
        synchronized(byteCache) { byteCache.evictAll() }
        val archives = linkedSetOf<EpubArchive>().apply {
            add(primaryArchive)
            secondaryArchive?.let(::add)
        }
        archives.forEach { runCatching { it.close() } }
    }

    companion object {
        const val HOST: String = "book.foldreader.local"
        const val VIRTUAL_ORIGIN: String = "https://book.foldreader.local/"
        const val BASE_URL: String = VIRTUAL_ORIGIN
        const val ASSET_PREFIX: String = "/assets/"
        const val PRIMARY_PREFIX: String = "/primary/"
        const val SECONDARY_PREFIX: String = "/secondary/"
        const val DEFAULT_CACHE_BYTES: Int = 16 * 1024 * 1024
        private const val CHAPTER_TIMEOUT_SECONDS: Long = 20
        val SHELL_URL: String = "${VIRTUAL_ORIGIN}assets/reader.html"
    }
}

private fun List<BlockFragment>.rewrite(basePath: String, mount: String): List<BlockFragment> = map {
    it.copy(outerHtml = HtmlUrlRewriter.rewriteHtml(it.outerHtml, basePath, mount))
}

private fun List<AlignedRow>.rewrite(
    leftBasePath: String,
    leftMount: String,
    rightBasePath: String,
    rightMount: String,
): List<AlignedRow> = map { row ->
    row.copy(
        leftBlocks = row.leftBlocks.rewrite(leftBasePath, leftMount),
        rightBlocks = row.rightBlocks.rewrite(rightBasePath, rightMount),
    )
}
