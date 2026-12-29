package app.foldreader.app

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import app.foldreader.core.ReadingLocator
import app.foldreader.engine.HighlightColor
import app.foldreader.engine.ReaderHighlight
import kotlinx.coroutines.flow.Flow

@Entity(
    tableName = "notes",
    foreignKeys = [ForeignKey(entity = BookEntity::class, parentColumns = ["id"], childColumns = ["bookId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("bookId")],
)
data class NoteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: String,
    val chapterIndex: Int,
    val chapterTitle: String,
    val blockId: String,
    val charOffset: Int,
    val excerpt: String,
    val counterpart: String = "",
    val counterpartBookId: String? = null,
    val color: HighlightColor = HighlightColor.AMBER,
    val note: String = "",
) {
    fun locator() = ReadingLocator(chapterIndex, blockId, charOffset)

    fun highlight(primary: String, paired: String?) = ReaderHighlight(
        id, locator(), bookId != primary, excerpt.length, color,
        counterpart.isNotBlank() && counterpartBookId == (if (bookId == primary) paired else primary),
    )
}

@Entity(
    tableName = "completed",
    primaryKeys = ["bookId", "chapterIndex"],
    foreignKeys = [ForeignKey(entity = BookEntity::class, parentColumns = ["id"], childColumns = ["bookId"], onDelete = ForeignKey.CASCADE)],
)
data class CompletedChapter(val bookId: String, val chapterIndex: Int)

@Dao
interface NotesDao {
    @Query("""SELECT * FROM notes WHERE bookId = :id OR bookId = :paired
        ORDER BY chapterIndex, CAST(substr(blockId, 2) AS INTEGER), charOffset, id""")
    fun observe(id: String, paired: String?): Flow<List<NoteEntity>>

    @Upsert
    suspend fun save(note: NoteEntity)

    @Delete
    suspend fun delete(note: NoteEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun complete(chapter: CompletedChapter)

    @Query("SELECT COUNT(*) FROM completed WHERE bookId = :id")
    fun completed(id: String): Flow<Int>
}

internal val migrationSql = listOf(
    "ALTER TABLE books ADD COLUMN lastCharOffset INTEGER NOT NULL DEFAULT 0",
    "ALTER TABLE books ADD COLUMN readingMillis INTEGER NOT NULL DEFAULT 0",
    """CREATE TABLE notes (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, bookId TEXT NOT NULL,
        chapterIndex INTEGER NOT NULL, chapterTitle TEXT NOT NULL, blockId TEXT NOT NULL,
        charOffset INTEGER NOT NULL, excerpt TEXT NOT NULL, counterpart TEXT NOT NULL,
        counterpartBookId TEXT, color TEXT NOT NULL, note TEXT NOT NULL,
        FOREIGN KEY(bookId) REFERENCES books(id) ON DELETE CASCADE)""",
    "CREATE INDEX index_notes_bookId ON notes(bookId)",
    """CREATE TABLE completed (bookId TEXT NOT NULL, chapterIndex INTEGER NOT NULL,
        PRIMARY KEY(bookId, chapterIndex), FOREIGN KEY(bookId) REFERENCES books(id) ON DELETE CASCADE)""",
)

internal fun markdownNotes(title: String, notes: List<NoteEntity>): String = buildString {
    fun String.heading() = lineSequence().joinToString(" ").trim()
    fun quote(text: String) {
        text.lineSequence().forEach { appendLine("> $it") }
        appendLine()
    }
    appendLine("# ${title.heading()}")
    appendLine()
    notes.groupBy { it.chapterIndex to it.chapterTitle }.forEach { (chapter, entries) ->
        appendLine("## ${chapter.second.heading().ifBlank { "第 ${chapter.first + 1} 章" }}")
        appendLine()
        for (entry in entries) {
            quote(entry.excerpt)
            if (entry.counterpart.isNotBlank()) quote(entry.counterpart)
            if (entry.note.isNotBlank()) {
                appendLine(entry.note.trim())
                appendLine()
            }
        }
    }
}
