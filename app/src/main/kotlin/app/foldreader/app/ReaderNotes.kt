package app.foldreader.app

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.foldreader.core.ReadingLocator
import app.foldreader.engine.HighlightColor
import app.foldreader.engine.ReaderSessionSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val HighlightColor.ink: Color get() = when (this) {
    HighlightColor.AMBER -> Color(0xFFD99B24)
    HighlightColor.SLATE -> Color(0xFF588B9A)
    HighlightColor.MOSS -> Color(0xFF7C9F49)
    HighlightColor.CINNABAR -> Color(0xFFCE5946)
}

@Composable
internal fun ReaderOverlay(
    expanded: Boolean,
    drawer: Boolean,
    dismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    BackHandler(onBack = dismiss)
    Box(Modifier.fillMaxSize().imePadding()) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.20f)).clickable(
            interactionSource = null, indication = null, onClick = dismiss,
        ))
        val placement = when {
            drawer && expanded -> Alignment.CenterEnd
            expanded -> Alignment.BottomEnd
            else -> Alignment.BottomCenter
        }
        val size = when {
            drawer && expanded -> Modifier.fillMaxHeight().fillMaxWidth(0.5f)
            drawer -> Modifier.fillMaxSize()
            expanded -> Modifier.fillMaxWidth(0.5f).padding(16.dp).heightIn(max = 440.dp)
            else -> Modifier.padding(12.dp).widthIn(max = 440.dp).fillMaxWidth().heightIn(max = 440.dp)
        }
        Surface(
            Modifier.align(placement).then(size),
            color = MaterialTheme.colorScheme.background,
            shape = if (drawer) RoundedCornerShape(topStart = 12.dp, topEnd = if (expanded) 0.dp else 12.dp)
                else RoundedCornerShape(12.dp),
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outline),
        ) {
            val insets = if (drawer) WindowInsetsSides.Vertical else WindowInsetsSides.Bottom
            Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(insets)).padding(vertical = if (drawer) 8.dp else 0.dp), content = content)
        }
    }
}

@Composable
internal fun NoteEditor(
    entry: NoteEntity,
    onSave: (NoteEntity) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    var color by remember(entry) { mutableStateOf(entry.color) }
    var text by remember(entry) { mutableStateOf(entry.note) }
    var deleting by remember { mutableStateOf(false) }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("划线与批注", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, "关闭批注") }
        }
        Text(
            entry.excerpt, Modifier.background(color.ink.copy(alpha = 0.23f)),
            maxLines = 3, overflow = TextOverflow.Ellipsis,
        )
        if (entry.counterpart.isNotBlank()) {
            Text(
                entry.counterpart, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis,
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            for (choice in HighlightColor.entries) {
                Row(
                    Modifier.clickable { color = choice }.heightIn(min = 48.dp).padding(horizontal = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val ring = if (choice == color) MaterialTheme.colorScheme.onSurface else Color.Transparent
                    Box(Modifier.size(23.dp).border(1.dp, ring, CircleShape).padding(4.dp).background(choice.ink, CircleShape))
                    Text(choice.label, Modifier.padding(start = 3.dp), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        OutlinedTextField(
            value = text, onValueChange = { text = it }, modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("写下想法") }, maxLines = 4,
        )
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (entry.id != 0L) {
                TextButton(onClick = { if (deleting) onDelete() else deleting = true }) {
                    Text(if (deleting) "确认删除" else "删除划线", color = MaterialTheme.colorScheme.error)
                }
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onDismiss) { Text("取消") }
            Button(onClick = { onSave(entry.copy(note = text.trim(), color = color)) }) { Text("保存") }
        }
    }
}

@Composable
internal fun NotesList(
    book: BookEntity,
    notes: List<NoteEntity>,
    onEdit: (NoteEntity) -> Unit,
    onLocate: (ReadingLocator, Boolean, Int) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val message = withContext(Dispatchers.IO) {
                runCatching {
                    checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use {
                        it.write(markdownNotes(book.title, notes))
                    }
                }.fold({ "笔记已导出" }, { "导出失败，请重新选择位置" })
            }
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }
    Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            query, { query = it }, Modifier.weight(1f), singleLine = true,
            placeholder = { Text("筛选章节、摘录或批注") },
        )
        IconButton(onClick = { export.launch("${book.title} 阅读笔记.md") }, enabled = notes.isNotEmpty()) {
            Icon(Icons.Outlined.FileDownload, "导出 Markdown")
        }
    }
    val filtered = remember(notes, query) {
        notes.filter { entry ->
            listOf(entry.chapterTitle, entry.excerpt, entry.counterpart, entry.note).any { it.contains(query.trim(), true) }
        }
    }
    if (filtered.isEmpty()) {
        Text(if (notes.isEmpty()) "长按正文选中文字，再点「划线」。" else "没有匹配的笔记", Modifier.padding(18.dp))
    }
    LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 12.dp)) {
        items(filtered, key = { it.id }) { entry ->
            Column(Modifier.fillMaxWidth().clickable {
                onLocate(entry.locator(), entry.bookId != book.id, entry.excerpt.length)
            }.padding(horizontal = 18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(9.dp).background(entry.color.ink, CircleShape))
                    Text(
                        entry.chapterTitle, Modifier.weight(1f).padding(start = 8.dp),
                        style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    IconButton(onClick = { onEdit(entry) }) { Icon(Icons.Outlined.Edit, "编辑批注", Modifier.size(18.dp)) }
                }
                Text(entry.excerpt, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (entry.counterpart.isNotBlank()) {
                    Text(
                        entry.counterpart, Modifier.padding(top = 4.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (entry.note.isNotBlank()) {
                    Text(entry.note, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.height(16.dp))
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outline)
            }
        }
    }
}

@Composable
internal fun SearchList(
    source: ReaderSessionSource,
    model: ReaderViewModel,
    onLocate: (ReadingLocator, Boolean, Int) -> Unit,
) {
    val state by model.search.collectAsStateWithLifecycle()
    val paired = source.secondaryPackage != null
    OutlinedTextField(
        state.query, { model.search(source, it) },
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).semantics { contentDescription = "全书关键词" },
        singleLine = true, placeholder = { Text(if (paired) "搜索本书和对照书" else "搜索全书") },
        trailingIcon = {
            if (state.query.isNotEmpty()) {
                IconButton(onClick = { model.search(source, "") }) { Icon(Icons.Outlined.Close, "清除搜索") }
            }
        },
    )
    if (state.query.isBlank()) return
    val status = when {
        state.failed -> "读取章节失败，请重新搜索"
        state.searching -> "正在搜索…"
        state.items.isEmpty() -> "没有找到匹配的文字"
        state.more -> "已显示前 ${state.items.size} 处"
        else -> "共 ${state.items.size} 处"
    }
    Text(status, Modifier.padding(horizontal = 18.dp), style = MaterialTheme.typography.labelMedium)
    LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 12.dp)) {
        items(state.items) { result ->
            val hit = result.hit
            val prefix = if (!paired) "" else if (result.secondary) "对照书  " else "本书  "
            Column(Modifier.fillMaxWidth().clickable {
                onLocate(hit.locator, result.secondary, hit.matchLength)
            }.padding(horizontal = 18.dp)) {
                Row(Modifier.padding(top = 16.dp, bottom = 5.dp)) {
                    Text(
                        prefix + hit.chapterTitle, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text("${(hit.progress * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
                }
                Text(buildAnnotatedString {
                    append(hit.excerpt)
                    addStyle(
                        SpanStyle(background = HighlightColor.AMBER.ink.copy(alpha = 0.33f), fontWeight = FontWeight.Medium),
                        hit.matchStart, hit.matchStart + hit.matchLength,
                    )
                }, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(14.dp))
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outline)
            }
        }
        if (state.more) {
            item {
                TextButton(onClick = { model.search(source, state.query, state.items.size + 200) }) { Text("显示更多结果") }
            }
        }
    }
}
