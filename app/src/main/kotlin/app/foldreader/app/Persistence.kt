package app.foldreader.app

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import app.foldreader.core.ReadingLocator
import app.foldreader.engine.ReaderMode
import app.foldreader.engine.ReaderTheme
import app.foldreader.engine.ReaderTypographyConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

/** A book copied into the app's private storage. */
@Entity(
    tableName = "books",
    indices = [Index(value = ["sha256"], unique = true)],
)
data class BookEntity(
    @PrimaryKey val id: String,
    val title: String,
    val author: String,
    val language: String,
    val fileName: String,
    val filePath: String,
    val coverPath: String? = null,
    val sha256: String,
    val spineCount: Int = 0,
    val entryNamesJson: String = "[]",
    val pairedBookId: String? = null,
    val preferredMode: String? = null,
    val lastChapterIndex: Int = 0,
    val lastBlockId: String? = null,
    val lastProgressInChapter: Float = 0f,
    val overallProgress: Float = 0f,
    val addedAt: Long = System.currentTimeMillis(),
    val lastOpenedAt: Long = 0L,
    @ColumnInfo(defaultValue = "0") val lastCharOffset: Int = 0,
    @ColumnInfo(defaultValue = "0") val readingMillis: Long = 0L,
)

@Entity(
    tableName = "bookmarks",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["bookId"])],
)
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: String,
    val chapterIndex: Int,
    val blockId: String?,
    val chapterTitle: String,
    val excerpt: String,
    val createdAt: Long = System.currentTimeMillis(),
)

@Dao
interface BookDao {
    @Query("SELECT * FROM books ORDER BY lastOpenedAt DESC, addedAt DESC")
    fun observeBooks(): Flow<List<BookEntity>>

    @Query("SELECT * FROM books ORDER BY lastOpenedAt DESC, addedAt DESC")
    fun observeAll(): Flow<List<BookEntity>>

    @Query("SELECT * FROM books ORDER BY lastOpenedAt DESC, addedAt DESC")
    suspend fun getBooks(): List<BookEntity>

    @Query("SELECT * FROM books WHERE id = :bookId LIMIT 1")
    suspend fun getBook(bookId: String): BookEntity?

    @Query("SELECT * FROM books WHERE id = :bookId LIMIT 1")
    suspend fun getById(bookId: String): BookEntity?

    @Query("SELECT * FROM books WHERE id = :bookId LIMIT 1")
    fun observeBook(bookId: String): Flow<BookEntity?>

    @Query("SELECT * FROM books WHERE sha256 = :sha256 LIMIT 1")
    suspend fun findBySha256(sha256: String): BookEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(book: BookEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(books: List<BookEntity>)

    @Update
    suspend fun update(book: BookEntity)

    @Delete
    suspend fun delete(book: BookEntity)

    @Query("DELETE FROM books WHERE id = :bookId")
    suspend fun deleteById(bookId: String)

    @Query("UPDATE books SET pairedBookId = NULL WHERE id = :bookId")
    suspend fun clearPairing(bookId: String)

    @Query("UPDATE books SET pairedBookId = :pairedBookId WHERE id = :bookId")
    suspend fun setPairing(bookId: String, pairedBookId: String?)

    @Query("UPDATE books SET preferredMode = :mode WHERE id = :id")
    suspend fun setMode(id: String, mode: String?)

    @Query("UPDATE books SET readingMillis = readingMillis + :millis WHERE id = :id")
    suspend fun addTime(id: String, millis: Long)

    @Query(
        "UPDATE books SET lastChapterIndex = :chapterIndex, lastBlockId = :blockId, lastCharOffset = :offset, " +
            "lastProgressInChapter = :progressInChapter, overallProgress = :overallProgress, " +
            "lastOpenedAt = :lastOpenedAt WHERE id = :bookId",
    )
    suspend fun updateProgress(
        bookId: String,
        chapterIndex: Int,
        blockId: String?,
        progressInChapter: Float,
        overallProgress: Float,
        lastOpenedAt: Long,
        offset: Int = 0,
    )
}

@Dao
interface BookmarkDao {
    @Query("SELECT * FROM bookmarks WHERE bookId = :bookId ORDER BY createdAt DESC")
    fun observeBookmarks(bookId: String): Flow<List<BookmarkEntity>>

    @Query("SELECT * FROM bookmarks WHERE bookId = :bookId ORDER BY createdAt DESC")
    fun observeForBook(bookId: String): Flow<List<BookmarkEntity>>

    @Query("SELECT * FROM bookmarks WHERE bookId = :bookId ORDER BY createdAt DESC")
    suspend fun getBookmarks(bookId: String): List<BookmarkEntity>

    @Query(
        "SELECT * FROM bookmarks WHERE bookId = :bookId AND chapterIndex = :chapterIndex " +
            "AND ((blockId IS NULL AND :blockId IS NULL) OR blockId = :blockId) LIMIT 1",
    )
    suspend fun find(bookId: String, chapterIndex: Int, blockId: String?): BookmarkEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(bookmark: BookmarkEntity): Long

    @Delete
    suspend fun delete(bookmark: BookmarkEntity)

    @Query("DELETE FROM bookmarks WHERE id = :bookmarkId")
    suspend fun deleteById(bookmarkId: Long)

    @Query("DELETE FROM bookmarks WHERE bookId = :bookId")
    suspend fun deleteForBook(bookId: String)
}

@Database(
    entities = [BookEntity::class, BookmarkEntity::class, NoteEntity::class, CompletedChapter::class],
    version = 2,
    exportSchema = true,
)
abstract class FoldReaderDatabase : RoomDatabase() {
    abstract fun bookDao(): BookDao

    abstract fun notes(): NotesDao

    abstract fun bookmarkDao(): BookmarkDao

    companion object {
        fun create(context: Context): FoldReaderDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                FoldReaderDatabase::class.java,
                "foldreader.db",
            ).addMigrations(object : Migration(1, 2) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    migrationSql.forEach { db.execSQL(it) }
                }
            }).build()
    }
}

enum class OuterBilingualMode {
    SINGLE_PAGE,
    BILINGUAL_INTERLEAVED,
}

enum class BookSortOrder {
    RECENT,
    TITLE,
    ADDED,
}

data class ReaderPreferences(
    val typography: ReaderTypographyConfig = ReaderTypographyConfig(),
    val outerBilingualMode: OuterBilingualMode = OuterBilingualMode.SINGLE_PAGE,
    val volumeKeyPageTurn: Boolean = true,
    val keepScreenOn: Boolean = false,
    val sortOrder: BookSortOrder = BookSortOrder.RECENT,
    val dismissedPairKeys: Set<String> = emptySet(),
)

typealias SortOrder = BookSortOrder
typealias ReaderPreferencesState = ReaderPreferences

private val Context.foldReaderPreferencesDataStore: DataStore<Preferences> by
    preferencesDataStore(name = "reader_preferences")

/** Preferences are deliberately represented as individual keys for forward-compatible migration. */
class ReaderPreferencesStore(private val context: Context) {
    private object Keys {
        val theme = stringPreferencesKey("theme")
        val fontSizeSp = floatPreferencesKey("font_size_sp")
        val lineHeight = floatPreferencesKey("line_height")
        val marginHorizontalDp = intPreferencesKey("margin_horizontal_dp")
        val marginVerticalDp = intPreferencesKey("margin_vertical_dp")
        val hingeGutterDp = intPreferencesKey("hinge_gutter_dp")
        val swapBilingualSides = booleanPreferencesKey("swap_bilingual_sides")
        val animatePageTurn = booleanPreferencesKey("animate_page_turn")
        val outerBilingualMode = stringPreferencesKey("outer_bilingual_mode")
        val volumeKeyPageTurn = booleanPreferencesKey("volume_key_page_turn")
        val keepScreenOn = booleanPreferencesKey("keep_screen_on")
        val sortOrder = stringPreferencesKey("sort_order")
        val dismissedPairKeys = stringPreferencesKey("dismissed_pair_keys")
    }

    val preferences: Flow<ReaderPreferences> = context.foldReaderPreferencesDataStore.data
        .catch { emit(androidx.datastore.preferences.core.emptyPreferences()) }
        .map { values -> values.toReaderPreferences() }

    val data: Flow<ReaderPreferences> get() = preferences
    val flow: Flow<ReaderPreferences> get() = preferences

    suspend fun updateTypography(transform: (ReaderTypographyConfig) -> ReaderTypographyConfig) {
        context.foldReaderPreferencesDataStore.edit { values ->
            val current = values.toReaderPreferences().typography
            val config = transform(current)
            values[Keys.theme] = config.theme.name
            values[Keys.fontSizeSp] = config.fontSizeSp
            values[Keys.lineHeight] = config.lineHeight
            values[Keys.marginHorizontalDp] = config.marginHorizontalDp
            values[Keys.marginVerticalDp] = config.marginVerticalDp
            values[Keys.hingeGutterDp] = config.hingeGutterDp
            values[Keys.swapBilingualSides] = config.swapBilingualSides
            values[Keys.animatePageTurn] = config.animatePageTurn
        }
    }

    suspend fun setTypography(config: ReaderTypographyConfig) {
        updateTypography { config }
    }

    suspend fun setOuterBilingualMode(mode: OuterBilingualMode) {
        context.foldReaderPreferencesDataStore.edit { it[Keys.outerBilingualMode] = mode.name }
    }

    suspend fun setVolumeKeyPageTurn(enabled: Boolean) {
        context.foldReaderPreferencesDataStore.edit { it[Keys.volumeKeyPageTurn] = enabled }
    }

    suspend fun setKeepScreenOn(enabled: Boolean) {
        context.foldReaderPreferencesDataStore.edit { it[Keys.keepScreenOn] = enabled }
    }

    suspend fun setSortOrder(order: BookSortOrder) {
        context.foldReaderPreferencesDataStore.edit { it[Keys.sortOrder] = order.name }
    }

    suspend fun dismissPair(primaryId: String, secondaryId: String) {
        context.foldReaderPreferencesDataStore.edit { values ->
            val keys = values.toReaderPreferences().dismissedPairKeys.toMutableSet()
            keys += pairKey(primaryId, secondaryId)
            values[Keys.dismissedPairKeys] = keys.sorted().joinToString("\n")
        }
    }

    suspend fun setDismissedPairKeys(keys: Set<String>) {
        context.foldReaderPreferencesDataStore.edit {
            it[Keys.dismissedPairKeys] = keys.sorted().joinToString("\n")
        }
    }

    internal fun defaultPreferences(): ReaderPreferences = ReaderPreferences()

    private fun Preferences.toReaderPreferences(): ReaderPreferences {
        val defaults = ReaderPreferences()
        val defaultTypography = defaults.typography
        val theme = get(Keys.theme)?.let { value ->
            runCatching { ReaderTheme.valueOf(value) }.getOrNull()
        } ?: defaultTypography.theme
        val typography = ReaderTypographyConfig(
            fontSizeSp = get(Keys.fontSizeSp) ?: defaultTypography.fontSizeSp,
            lineHeight = get(Keys.lineHeight) ?: defaultTypography.lineHeight,
            marginHorizontalDp = get(Keys.marginHorizontalDp) ?: defaultTypography.marginHorizontalDp,
            marginVerticalDp = get(Keys.marginVerticalDp) ?: defaultTypography.marginVerticalDp,
            hingeGutterDp = get(Keys.hingeGutterDp) ?: defaultTypography.hingeGutterDp,
            swapBilingualSides = get(Keys.swapBilingualSides) ?: defaultTypography.swapBilingualSides,
            animatePageTurn = get(Keys.animatePageTurn) ?: defaultTypography.animatePageTurn,
            theme = theme,
        )
        val outerMode = get(Keys.outerBilingualMode)?.let { value ->
            runCatching { OuterBilingualMode.valueOf(value) }.getOrNull()
        } ?: defaults.outerBilingualMode
        val sortOrder = get(Keys.sortOrder)?.let { value ->
            runCatching { BookSortOrder.valueOf(value) }.getOrNull()
        } ?: defaults.sortOrder
        val dismissed = get(Keys.dismissedPairKeys)
            ?.split('\n')
            ?.filter(String::isNotBlank)
            ?.toSet()
            .orEmpty()
        return ReaderPreferences(
            typography = typography,
            outerBilingualMode = outerMode,
            volumeKeyPageTurn = get(Keys.volumeKeyPageTurn) ?: defaults.volumeKeyPageTurn,
            keepScreenOn = get(Keys.keepScreenOn) ?: defaults.keepScreenOn,
            sortOrder = sortOrder,
            dismissedPairKeys = dismissed,
        )
    }

}

fun pairKey(firstId: String, secondId: String): String =
    listOf(firstId, secondId).sorted().joinToString("|")

fun BookEntity.preferredReaderMode(): ReaderMode? = preferredMode?.let {
    runCatching { ReaderMode.valueOf(it) }.getOrNull()
}

fun BookEntity.readingLocator(): ReadingLocator = ReadingLocator(
    chapterIndex = lastChapterIndex,
    blockId = lastBlockId,
    charOffset = lastCharOffset,
    progressInChapter = lastProgressInChapter,
)

object BookProgressPersistence {
    fun toLocator(book: BookEntity): ReadingLocator = book.readingLocator()

    fun apply(
        book: BookEntity,
        locator: ReadingLocator,
        overallProgress: Float = book.overallProgress,
        lastOpenedAt: Long = book.lastOpenedAt,
    ): BookEntity = book.copy(
        lastChapterIndex = locator.chapterIndex,
        lastBlockId = locator.blockId,
        lastCharOffset = locator.charOffset,
        lastProgressInChapter = locator.progressInChapter.coerceIn(0f, 1f),
        overallProgress = overallProgress.coerceIn(0f, 1f),
        lastOpenedAt = lastOpenedAt,
    )
}
