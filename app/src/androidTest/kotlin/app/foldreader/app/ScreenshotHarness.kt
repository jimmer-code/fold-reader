package app.foldreader.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.foldreader.engine.ReaderTheme
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * Small on-device screenshot harness. Run with
 * `-e screenshots true -e suffix outer` or `-e screenshots true -e suffix inner`.
 */
@RunWith(AndroidJUnit4::class)
class ScreenshotHarness {
    @Test
    fun renderKeyScreensWhenRequested() {
        val arguments = InstrumentationRegistry.getArguments()
        if (arguments.getString("screenshots") != "true") return
        val suffix = arguments.getString("suffix")?.ifBlank { "outer" } ?: "outer"
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        try {
            scenario.onActivity { activity -> activity.setContent { HarnessBookshelf(inner = suffix == "inner") } }
            waitForCompose()
            capture(scenario, File(context.filesDir, "foldreader-$suffix-bookshelf.png"))

            scenario.onActivity { activity -> activity.setContent { HarnessReader(inner = suffix == "inner") } }
            waitForCompose()
            capture(scenario, File(context.filesDir, "foldreader-$suffix-reader.png"))

            scenario.onActivity { activity -> activity.setContent { HarnessFootnote() } }
            waitForCompose()
            capture(scenario, File(context.filesDir, "foldreader-$suffix-footnote.png"))
        } finally {
            scenario.close()
        }
    }

    private fun waitForCompose() {
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
    }

    private fun capture(scenario: ActivityScenario<MainActivity>, destination: File) {
        scenario.onActivity { activity ->
            val view = activity.window.decorView
            if (view.width == 0 || view.height == 0) return@onActivity
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            destination.parentFile?.mkdirs()
            FileOutputStream(destination).use { stream -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream) }
            bitmap.recycle()
        }
    }
}

@Composable
private fun HarnessBookshelf(inner: Boolean) {
    MaterialTheme {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(18.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("对页", style = MaterialTheme.typography.headlineSmall)
                        Text("离线书库", style = MaterialTheme.typography.labelSmall)
                    }
                    TextButton(onClick = {}) { Text("搜索") }
                    TextButton(onClick = {}) { Text("+") }
                }
                Spacer(Modifier.height(12.dp))
                Text("发现可配对书籍", style = MaterialTheme.typography.titleSmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("The Little Prince  |  小王子", Modifier.weight(1f), maxLines = 1)
                    Button(onClick = {}) { Text("一键配对") }
                }
                Spacer(Modifier.height(14.dp))
                LazyVerticalGrid(
                    columns = GridCells.Fixed(if (inner) 4 else 2),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(listOf("The Little Prince", "小王子", "Notes on Folded Pages", "散文集")) { title ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp)) {
                                Box(Modifier.fillMaxWidth().height(120.dp).background(MaterialTheme.colorScheme.surfaceVariant))
                                Spacer(Modifier.height(8.dp))
                                Text(title, maxLines = 2)
                                Text("双语", fontSize = 10.sp, color = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.height(8.dp))
                                LinearProgressIndicator(progress = { 0.24f }, modifier = Modifier.fillMaxWidth())
                                Text("24%", fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HarnessReader(inner: Boolean) {
    MaterialTheme {
        Surface(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize().padding(28.dp)) {
                    Text("The Little Prince", style = MaterialTheme.typography.labelLarge)
                    Text("Chapter 2", style = MaterialTheme.typography.labelSmall)
                    Spacer(Modifier.height(30.dp))
                    Text("The grown-ups were certainly, and very certainly, extremely odd.", style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(18.dp))
                    Text("大人们确实非常奇怪。", style = MaterialTheme.typography.bodyLarge)
                }
                Surface(
                    Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(12.dp),
                    tonalElevation = 2.dp,
                ) {
                    Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("‹", fontSize = 26.sp)
                        Text("The Little Prince | Chapter 2", Modifier.weight(1f))
                        FilterChip(selected = true, onClick = {}, label = { Text(if (inner) "中英对照" else "穿插对照") })
                        Text("☆", Modifier.padding(horizontal = 10.dp), fontSize = 20.sp)
                    }
                }
                Surface(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), tonalElevation = 2.dp) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("上一章")
                            Slider(value = 0.42f, onValueChange = {}, modifier = Modifier.weight(1f))
                            Text("下一章")
                        }
                        Text("12-13 / 48    24%", fontSize = 12.sp)
                    }
                }
                Surface(
                    Modifier.align(Alignment.CenterEnd).width(330.dp).padding(end = 16.dp),
                    shape = RoundedCornerShape(10.dp),
                    tonalElevation = 8.dp,
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text("排版与主题", style = MaterialTheme.typography.titleLarge)
                        Text("纸白    暖米    墨灰    纯夜", Modifier.padding(vertical = 12.dp))
                        Text("字号 18sp")
                        Slider(value = 0.33f, onValueChange = {})
                        Text("中缝留白 36dp")
                        Text("左右互换        □")
                        Text("屏幕常亮        □")
                    }
                }
            }
        }
    }
}

@Composable
private fun HarnessFootnote() {
    MaterialTheme {
        Surface(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize()) {
                Text(
                    "正文中的脚注标记¹\n\n点击脚注后保留当前阅读位置。",
                    Modifier.padding(28.dp),
                    style = MaterialTheme.typography.bodyLarge,
                )
                Surface(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(18.dp),
                    shape = RoundedCornerShape(10.dp),
                    tonalElevation = 8.dp,
                ) {
                    Column(Modifier.padding(18.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("1  Footnote", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            Text("关闭")
                        }
                        Spacer(Modifier.height(8.dp))
                        Text("A clean, scrollable footnote card stays above the reading chrome and leaves the locator intact.")
                    }
                }
            }
        }
    }
}
