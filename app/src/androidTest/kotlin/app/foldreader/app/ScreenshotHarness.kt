package app.foldreader.app

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.foldreader.engine.HighlightColor
import app.foldreader.engine.ReaderMode
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/** Seed a dedicated test emulator with synthetic EPUBs, then capture the production app. */
@RunWith(AndroidJUnit4::class)
class ScreenshotHarness {
    private val chinese = listOf(
        "天光刚刚漫过山脊，海面还是一片深蓝。我们沿着旧盐场的石阶往下走，听见第一声潮水拍在岸上。",
        "清晨的海风带着松针的气息。潮水退去以后，礁石之间留下一座座微小的湖。",
        "在这些浅浅的水里，光有了形状。它顺着细沙的纹路移动，把一枚贝壳照得近乎透明。",
        "我把手里的地图折起来，放回背包。远处的灯塔已经熄了，白色的塔身在雾里时隐时现。",
        "老船匠说，辨认方向最好的办法，是记住潮水从什么地方来，又在什么时候转身。",
        "我们在堤岸上坐了很久。风吹开云层，海鸟贴着水面飞过，翅尖划出两行短促的波纹。",
        "到了午后，潮水重新漫过石阶。来时踏过的那条小路，已经藏进一片缓慢起伏的银色里。",
        "沿岸的村落渐渐醒来，窗子一扇接一扇打开。有人在屋檐下修补昨夜收回的渔网。",
        "回程的渡船绕过岬角。隔着船舷，我看见一条清晰的水线，像铅笔轻轻落在纸上。",
    )
    private val english = listOf(
        "Daylight had just cleared the ridge. The sea was still deep blue when we heard the first tide break against the old salt steps.",
        "The morning breeze carried the scent of pine. As the tide drew back, small lakes appeared among the rocks.",
        "In these shallows light took shape. It traced the ripples of the sand and made a shell almost transparent.",
        "I folded the map and put it away. The lighthouse had gone dark, its white tower fading in and out of the mist.",
        "The boatbuilder said to remember where the tide came from, and at what hour it turned.",
        "We sat on the wall for a long time. Birds skimmed the water, leaving short lines in their wake.",
        "By afternoon the tide covered the steps again. Our path was hidden under a slow swell of silver.",
        "The village woke up one window at a time. Someone was mending a fishing net under the eaves.",
        "Our ferry rounded the headland. A waterline appeared, as fine as a pencil stroke.",
    )

    @Test
    fun seedReadingSession() = runBlocking {
        if (InstrumentationRegistry.getArguments().getString("screenshots") != "true") return@runBlocking
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repository = BookRepository(context)
        suspend fun import(title: String, author: String, en: Boolean = false): BookEntity {
            val file = File(context.cacheDir, "$title.epub")
            val headings = if (en) listOf("The Island", "At Low Tide", "Return", "Field Notes")
                else listOf("岛屿", "潮落时分", "归航", "观测记录")
            val paragraphs = if (en) english else chinese
            ZipOutputStream(file.outputStream()).use { zip ->
                fun entry(name: String, text: String) {
                    zip.putNextEntry(ZipEntry(name).apply { time = 0 })
                    zip.write(text.toByteArray())
                    zip.closeEntry()
                }
                entry("mimetype", "application/epub+zip")
                entry("META-INF/container.xml", """<container><rootfiles><rootfile full-path="book.opf"/></rootfiles></container>""")
                val items = headings.indices.joinToString("") { """<item id="c$it" href="$it.xhtml" media-type="application/xhtml+xml"/>""" }
                val spine = headings.indices.joinToString("") { """<itemref idref="c$it"/>""" }
                entry("book.opf", """<package xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <metadata><dc:title>$title</dc:title><dc:creator>$author</dc:creator>
                    <dc:language>${if (en) "en" else "zh"}</dc:language></metadata>
                    <manifest>$items<item id="fig" href="formula.svg" media-type="image/svg+xml"/></manifest><spine>$spine</spine></package>""")
                entry("formula.svg", """<svg xmlns="http://www.w3.org/2000/svg" width="1600" height="200" viewBox="0 0 1600 200">
                    <rect x="4" y="4" width="1592" height="192" fill="none" stroke="gray" stroke-width="6"/>
                    <text x="480" y="150" font-size="130">y = A sin(t)</text></svg>""")
                headings.forEachIndexed { index, heading ->
                    val body = when (index) {
                        1 -> paragraphs.joinToString("") { "<p>$it</p>" }
                        3 -> "<img src='formula.svg'/><table><tr>" +
                            (1..20).joinToString("") { "<td>tide_$it</td>" } +
                            "</tr></table><pre>" + (1..80).joinToString("\n") { "sample[$it] = " + "x".repeat(60) } + "</pre>"
                        else -> "<p>${paragraphs[index]}</p>"
                    }
                    entry("$index.xhtml", "<html><head><title>$heading</title></head><body><h2>$heading</h2>$body</body></html>")
                }
            }
            return repository.importUri(Uri.fromFile(file)).book
        }
        val original = import("潮汐手记", "陆晴")
        val paired = import("Tidal Notes", "Lu Qing", true)
        import("山间来信", "顾远")
        import("北方植物志", "林溪")
        repository.pairBooks(original.id, paired.id)
        repository.setPreferredMode(original.id, ReaderMode.DUAL_PAGE)
        repository.saveLocator(original.id, app.foldreader.core.ReadingLocator(1, "b0"), 0.25f)
        val dao = repository.db.notes()
        if (dao.observe(original.id, paired.id).first().isEmpty()) {
            dao.complete(CompletedChapter(original.id, 0))
            repository.bookDao.addTime(original.id, 1620000)
            dao.save(NoteEntity(
                bookId = original.id, chapterIndex = 1, chapterTitle = "潮落时分", blockId = "b2", charOffset = 0,
                excerpt = chinese[1].substringBefore("。") + "。", counterpart = english[1], counterpartBookId = paired.id,
                note = "用气味写清晨，比直接写天色更有画面。", color = HighlightColor.AMBER,
            ))
            dao.save(NoteEntity(
                bookId = original.id, chapterIndex = 1, chapterTitle = "潮落时分", blockId = "b5", charOffset = 0,
                excerpt = chinese[4], note = "留意这里的时间和方向。", color = HighlightColor.MOSS,
            ))
            dao.save(NoteEntity(
                bookId = paired.id, chapterIndex = 1, chapterTitle = "At Low Tide", blockId = "b3", charOffset = 0,
                excerpt = english[2].substringBefore(".") + ".", counterpart = chinese[2], counterpartBookId = original.id,
                color = HighlightColor.SLATE,
            ))
            assertEquals(3, dao.observe(original.id, paired.id).first().size)
        }
        repository.db.close()
    }
}
