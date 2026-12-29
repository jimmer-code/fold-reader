package app.foldreader.app

import app.foldreader.core.EpubMetadata
import app.foldreader.core.EpubPackage
import app.foldreader.core.SpineItem
import app.foldreader.engine.ReaderSessionSource
import java.io.File
import java.sql.DriverManager
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.*

class ReadingTest {
    @Test
    fun migratesRoomV1WithBookBookmarkAndProgress() {
        val schema = File("schemas/app.foldreader.app.FoldReaderDatabase/1.json")
        val entities = Json.parseToJsonElement(schema.readText()).jsonObject.getValue("database")
            .jsonObject.getValue("entities").jsonArray
        DriverManager.getConnection("jdbc:sqlite::memory:").use { database ->
            database.createStatement().use { sql ->
                sql.execute("PRAGMA foreign_keys = ON")
                entities.forEach { element ->
                    val entity = element.jsonObject
                    val name = entity.getValue("tableName").jsonPrimitive.content
                    for (definition in listOf(entity) + entity.getValue("indices").jsonArray) {
                        val create = definition.jsonObject.getValue("createSql").jsonPrimitive.content
                        sql.execute(create.replace("\${TABLE_NAME}", name))
                    }
                }
                sql.execute("INSERT INTO books VALUES('a','书','作者','zh','a','a',NULL,'a',5,'[]',NULL,NULL,2,'b3',0.5,0.5,0,0)")
                sql.execute("INSERT INTO bookmarks VALUES(1,'a',2,'b3','章','文',0)")
                migrationSql.forEach { sql.execute(it) }
                val rows = sql.executeQuery("SELECT * FROM books JOIN bookmarks ON books.id = bookmarks.bookId")
                assertTrue(rows.next())
                assertEquals("b3", rows.getString("lastBlockId"))
                assertEquals("文", rows.getString("excerpt"))
                assertEquals(0.5, rows.getDouble("overallProgress"))
                assertEquals(0, rows.getInt("lastCharOffset"))
                assertEquals(0L, rows.getLong("readingMillis"))
                sql.execute("INSERT OR IGNORE INTO completed VALUES('a',2), ('a',2)")
                assertEquals(1, sql.executeQuery("SELECT COUNT(*) FROM completed").getInt(1))
                sql.execute("DELETE FROM books")
                assertEquals(0, sql.executeQuery("SELECT COUNT(*) FROM completed").getInt(1))
            }
        }
    }

    @Test
    fun markdownGroupsChaptersAndQuotesBothLanguages() {
        val entry = NoteEntity(
            bookId = "a", chapterIndex = 0, chapterTitle = "第一章", blockId = "b0", charOffset = 1,
            excerpt = "Sea\nwind", counterpart = "海风", counterpartBookId = "b", note = "感想",
        )
        assertEquals("# 书\n\n## 第一章\n\n> Sea\n> wind\n\n> 海风\n\n感想\n\n", markdownNotes("书", listOf(entry)))
        assertTrue(entry.highlight("b", "a").secondary)
        assertTrue(!entry.highlight("a", "c").linked)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun viewModelCancelsStaleSearchAndIncludesBothEditions() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        fun fixture(text: String) = File.createTempFile("search", ".epub").apply {
            ZipOutputStream(outputStream()).use {
                it.putNextEntry(ZipEntry("chapter.xhtml"))
                it.write("<p>$text</p>".toByteArray())
            }
        }
        val book = EpubPackage(EpubMetadata("书"), "", emptyMap(), listOf(SpineItem("1", "chapter.xhtml", "")), emptyList())
        val source = ReaderSessionSource(fixture("wind sea"), book, fixture("海 sea"), book)
        try {
            val model = ReaderViewModel(dispatcher)
            model.search(source, "wind")
            model.search(source, "SEA")
            advanceUntilIdle()
            assertEquals(listOf(false, true), model.search.value.items.map { it.secondary })
            assertEquals(listOf(5, 2), model.search.value.items.map { it.hit.locator.charOffset })
            model.search(source, "sea", limit = 1)
            advanceUntilIdle()
            assertTrue(model.search.value.more)
            assertEquals(1, model.search.value.items.size)
            model.search(source, "")
            assertTrue(model.search.value.items.isEmpty())
        } finally {
            Dispatchers.resetMain()
            source.primaryFile.delete()
            source.secondaryFile?.delete()
        }
    }
}
