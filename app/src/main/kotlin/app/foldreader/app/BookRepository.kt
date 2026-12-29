package app.foldreader.app

import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import androidx.room.withTransaction
import app.foldreader.core.BookPairCandidate
import app.foldreader.core.BookPairMatcher
import app.foldreader.core.BookSummaryForMatching
import app.foldreader.core.EpubArchive
import app.foldreader.core.EpubBookParser
import app.foldreader.engine.ReaderMode
import app.foldreader.engine.ReaderPageState
import app.foldreader.engine.ReaderSessionSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

data class ImportProgress(
    val current: Int,
    val total: Int,
    val imported: Int,
    val skipped: Int,
    val failed: Int,
    val lastFileName: String = "",
    val errorMessage: String? = null,
)

data class ImportedBook(
    val book: BookEntity,
    val skipped: Boolean,
)

/** Deterministic record-level pairing rules used by the Room-backed repository and JVM tests. */
object BookPairingRules {
    fun pair(records: List<BookEntity>, primaryId: String, secondaryId: String): List<BookEntity> {
        if (primaryId == secondaryId) return records
        val primary = records.firstOrNull { it.id == primaryId } ?: return records
        val secondary = records.firstOrNull { it.id == secondaryId } ?: return records
        val oldPartners = setOfNotNull(primary.pairedBookId, secondary.pairedBookId)
        return records.map { book ->
            when {
                book.id == primary.id -> book.copy(pairedBookId = secondary.id)
                book.id == secondary.id -> book.copy(pairedBookId = primary.id)
                book.id in oldPartners -> book.copy(pairedBookId = null)
                else -> book
            }
        }
    }

    fun unpair(records: List<BookEntity>, bookId: String): List<BookEntity> {
        val partnerId = records.firstOrNull { it.id == bookId }?.pairedBookId
        return records.map { book ->
            if (book.id == bookId || book.id == partnerId) book.copy(pairedBookId = null) else book
        }
    }
}

/** Copies SAF files into private storage before parsing, so persisted books never depend on URI grants. */
class EpubImporter(
    private val context: Context,
    private val repository: BookRepository? = null,
) {
    private val json = Json { encodeDefaults = true }

    suspend fun importUri(uri: Uri): ImportedBook = withContext(Dispatchers.IO) {
        val booksDirectory = File(context.filesDir, "books").apply { mkdirs() }
        val coversDirectory = File(context.filesDir, "covers").apply { mkdirs() }
        val displayName = displayName(uri).ifBlank { "book.epub" }
        if (!displayName.lowercase().endsWith(".epub")) {
            throw IOException("不是 EPUB 文件: $displayName")
        }
        val temporary = File.createTempFile("import-", ".epub", booksDirectory)
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IOException("无法读取文件: $displayName")
            input.use { source ->
                BufferedInputStream(source).use { buffered ->
                    FileOutputStream(temporary).use { target ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            val count = buffered.read(buffer)
                            if (count < 0) break
                            if (count == 0) continue
                            digest.update(buffer, 0, count)
                            target.write(buffer, 0, count)
                        }
                    }
                }
            }
            val sha256 = digest.digest().toHexString()
            val destination = File(booksDirectory, "$sha256.epub")
            val skipped = destination.exists()
            if (!skipped && !temporary.renameTo(destination)) {
                temporary.copyTo(destination, overwrite = false)
                temporary.delete()
            } else {
                temporary.delete()
            }

            val packageData = EpubBookParser.parse(destination)
            val entries = EpubArchive(destination).use { archive ->
                val names = archive.listEntries().toList().sorted()
                val existingCover = File(coversDirectory, "$sha256.img")
                var coverPath: String? = if (existingCover.exists()) existingCover.absolutePath else null
                if (coverPath == null) {
                    archive.extractCover(packageData)?.let { bytes ->
                        existingCover.writeBytes(bytes)
                        coverPath = existingCover.absolutePath
                    }
                }
                Triple(names, coverPath, packageData)
            }
            val title = packageData.metadata.title.ifBlank { displayName.removeSuffix(".epub") }
            val author = packageData.metadata.authors.joinToString(", ")
            val book = BookEntity(
                id = sha256,
                title = title,
                author = author,
                language = packageData.metadata.language,
                fileName = displayName,
                filePath = destination.absolutePath,
                coverPath = entries.second,
                sha256 = sha256,
                spineCount = packageData.spine.size,
                entryNamesJson = json.encodeToString(entries.first),
            )
            val imported = ImportedBook(book = book, skipped = skipped)
            repository?.persistImportedBook(imported)
            imported
        } finally {
            temporary.delete()
        }
    }

    suspend fun import(uri: Uri): ImportedBook = importUri(uri)

    suspend fun importUris(
        uris: List<Uri>,
        onProgress: suspend (ImportProgress) -> Unit = {},
    ): List<ImportedBook> = withContext(Dispatchers.IO) {
        val results = mutableListOf<ImportedBook>()
        var imported = 0
        var skipped = 0
        var failed = 0
        uris.forEachIndexed { index, uri ->
            val name = displayName(uri)
            try {
                val result = importUri(uri)
                results += result
                if (result.skipped) skipped++ else imported++
                onProgress(
                    ImportProgress(index + 1, uris.size, imported, skipped, failed, name),
                )
            } catch (error: Throwable) {
                failed++
                onProgress(
                    ImportProgress(
                        current = index + 1,
                        total = uris.size,
                        imported = imported,
                        skipped = skipped,
                        failed = failed,
                        lastFileName = name,
                        errorMessage = error.message,
                    ),
                )
            }
        }
        results
    }

    suspend fun importFiles(
        uris: List<Uri>,
        onProgress: suspend (ImportProgress) -> Unit = {},
    ): List<ImportedBook> = importUris(uris, onProgress)

    suspend fun scanFolder(treeUri: Uri): List<Uri> = withContext(Dispatchers.IO) {
        val root = DocumentFile.fromTreeUri(context, treeUri) ?: return@withContext emptyList()
        buildList { collectEpubUris(root, this) }
    }

    private fun collectEpubUris(directory: DocumentFile, result: MutableList<Uri>) {
        directory.listFiles().forEach { child ->
            if (child.isDirectory) {
                collectEpubUris(child, result)
            } else if (child.isFile && child.name?.lowercase()?.endsWith(".epub") == true) {
                result += child.uri
            }
        }
    }

    private fun displayName(uri: Uri): String {
        val resolver = context.contentResolver
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor: Cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        return name ?: uri.lastPathSegment.orEmpty().substringAfterLast('/')
    }

    private fun ByteArray.toHexString(): String = joinToString("") { byte -> "%02x".format(byte) }
}

class BookRepository(
    private val context: Context,
    private val database: FoldReaderDatabase = FoldReaderDatabase.create(context),
    val preferences: ReaderPreferencesStore = ReaderPreferencesStore(context),
) {
    constructor(database: FoldReaderDatabase, context: Context) : this(context, database)

    private val importer = EpubImporter(context)
    private val json = Json { ignoreUnknownKeys = true }
    private val books: BookDao = database.bookDao()
    private val bookmarks: BookmarkDao = database.bookmarkDao()

    val bookDao: BookDao get() = books
    val bookmarkDao: BookmarkDao get() = bookmarks
    val db: FoldReaderDatabase get() = database

    internal suspend fun persistImportedBook(result: ImportedBook) {
        if (books.findBySha256(result.book.sha256) == null) books.insert(result.book)
    }

    fun observeBooks(): Flow<List<BookEntity>> = books.observeBooks()

    suspend fun getBooks(): List<BookEntity> = books.getBooks()

    suspend fun getBook(bookId: String): BookEntity? = books.getBook(bookId)

    fun observeBook(bookId: String): Flow<BookEntity?> = books.observeBook(bookId)

    fun observeBookmarks(bookId: String): Flow<List<BookmarkEntity>> = bookmarks.observeBookmarks(bookId)

    suspend fun importUri(uri: Uri): ImportedBook {
        val result = importer.importUri(uri)
        val existing = books.findBySha256(result.book.sha256)
        if (existing == null) persistImportedBook(result)
        return if (existing == null) result else ImportedBook(existing, skipped = true)
    }

    suspend fun importBook(uri: Uri): ImportedBook = importUri(uri)

    suspend fun importUris(
        uris: List<Uri>,
        onProgress: suspend (ImportProgress) -> Unit = {},
    ): List<ImportedBook> {
        val imported = importer.importUris(uris, onProgress)
        imported.forEach { result ->
            if (books.findBySha256(result.book.sha256) == null) books.insert(result.book)
        }
        return imported.map { result ->
            books.findBySha256(result.book.sha256)?.let { ImportedBook(it, result.skipped) } ?: result
        }
    }

    suspend fun scanAndImportFolder(
        treeUri: Uri,
        onProgress: suspend (ImportProgress) -> Unit = {},
    ): List<ImportedBook> = importUris(importer.scanFolder(treeUri), onProgress)

    suspend fun pairBooks(primaryId: String, secondaryId: String) {
        require(primaryId != secondaryId) { "一本书不能与自己配对" }
        database.withTransaction {
            val current = books.getBooks()
            val normalized = BookPairingRules.pair(current, primaryId, secondaryId)
            normalized.filterIndexed { index, book -> book != current[index] }
                .forEach { books.update(it) }
        }
    }

    suspend fun pair(primaryId: String, secondaryId: String) = pairBooks(primaryId, secondaryId)

    suspend fun unpairBook(bookId: String) {
        database.withTransaction {
            val current = books.getBooks()
            val normalized = BookPairingRules.unpair(current, bookId)
            normalized.filterIndexed { index, book -> book != current[index] }
                .forEach { books.update(it) }
        }
    }

    suspend fun unpair(bookId: String) = unpairBook(bookId)

    suspend fun importAndPairWith(existingBookId: String, uri: Uri): ImportedBook {
        val imported = importUri(uri)
        pairBooks(existingBookId, imported.book.id)
        return imported
    }

    suspend fun suggestPairs(): List<BookPairCandidate> {
        val preferences = preferences.preferences.first()
        val available = books.getBooks().filter { it.pairedBookId == null }
        return BookPairMatcher.suggestPairs(available.map { it.toMatchingSummary() })
            .filterNot { preferences.dismissedPairKeys.contains(pairKey(it.primaryId, it.secondaryId)) }
    }

    suspend fun dismissPairSuggestion(candidate: BookPairCandidate) {
        preferences.dismissPair(candidate.primaryId, candidate.secondaryId)
    }

    suspend fun deleteBook(bookId: String) {
        val book = database.withTransaction {
            val current = books.getBook(bookId) ?: return@withTransaction null
            current.pairedBookId?.let { books.clearPairing(it) }
            books.deleteById(bookId)
            current
        } ?: return
        deletePrivateFile(book.filePath)
        book.coverPath?.let(::deletePrivateFile)
    }

    suspend fun deleteBook(book: BookEntity) = deleteBook(book.id)

    suspend fun delete(bookId: String) = deleteBook(bookId)

    suspend fun saveProgress(bookId: String, state: ReaderPageState) {
        books.updateProgress(
            bookId = bookId,
            chapterIndex = state.chapterIndex,
            blockId = state.anchorBlockId,
            offset = state.charOffset,
            progressInChapter = state.progressInChapter.coerceIn(0f, 1f),
            overallProgress = state.overallProgress.coerceIn(0f, 1f),
            lastOpenedAt = System.currentTimeMillis(),
        )
    }

    suspend fun saveLocator(bookId: String, locator: app.foldreader.core.ReadingLocator, overallProgress: Float) {
        books.updateProgress(
            bookId = bookId,
            chapterIndex = locator.chapterIndex,
            blockId = locator.blockId,
            offset = locator.charOffset,
            progressInChapter = locator.progressInChapter.coerceIn(0f, 1f),
            overallProgress = overallProgress.coerceIn(0f, 1f),
            lastOpenedAt = System.currentTimeMillis(),
        )
    }

    suspend fun setPreferredMode(bookId: String, mode: ReaderMode?) {
        books.setMode(bookId, mode?.name)
    }

    suspend fun findBookmark(bookId: String, chapterIndex: Int, blockId: String?): BookmarkEntity? =
        bookmarks.find(bookId, chapterIndex, blockId)

    suspend fun addBookmark(bookmark: BookmarkEntity): Long = bookmarks.insert(bookmark)

    suspend fun deleteBookmark(bookmark: BookmarkEntity) = bookmarks.delete(bookmark)

    suspend fun sourceFor(bookId: String): ReaderSessionSource? = withContext(Dispatchers.IO) {
        val primary = books.getBook(bookId) ?: return@withContext null
        val primaryFile = resolveBookFile(primary)
        if (!primaryFile.isFile) return@withContext null
        val primaryPackage = EpubBookParser.parse(primaryFile)
        val secondary = primary.pairedBookId?.let { books.getBook(it) }
        val secondaryFile = secondary?.let(::resolveBookFile)?.takeIf(File::isFile)
        val secondaryPackage = secondaryFile?.let { file -> EpubBookParser.parse(file) }
        ReaderSessionSource(primaryFile, primaryPackage, secondaryFile, secondaryPackage)
    }

    fun resolveBookFile(book: BookEntity): File =
        File(book.filePath).takeIf(File::isFile) ?: File(context.filesDir, "books/${book.sha256}.epub")

    private fun deletePrivateFile(path: String) {
        val file = File(path)
        if (file.absolutePath.startsWith(context.filesDir.absolutePath)) file.delete()
    }

    private fun BookEntity.toMatchingSummary(): BookSummaryForMatching = BookSummaryForMatching(
        id = id,
        title = title,
        author = author,
        language = language,
        fileName = fileName,
        spineCount = spineCount,
        entryNames = runCatching { json.decodeFromString<List<String>>(entryNamesJson).toSet() }.getOrDefault(emptySet()),
    )
}
