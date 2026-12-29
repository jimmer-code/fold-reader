package app.foldreader.app

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Sort
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.foldreader.core.BookPairCandidate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun BookshelfScreen(
    repository: BookRepository,
    layout: FoldLayoutState,
    onOpenBook: (BookEntity, Boolean) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val books by repository.observeBooks().collectAsStateWithLifecycle(emptyList())
    val preferences by repository.preferences.preferences.collectAsStateWithLifecycle(ReaderPreferences())
    var searchVisible by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var sortMenuVisible by remember { mutableStateOf(false) }
    var importMenuVisible by remember { mutableStateOf(false) }
    var actionsBook by remember { mutableStateOf<BookEntity?>(null) }
    var deleteBook by remember { mutableStateOf<BookEntity?>(null) }
    var pairingBook by remember { mutableStateOf<BookEntity?>(null) }
    var progress by remember { mutableStateOf<ImportProgress?>(null) }
    var suggestion by remember { mutableStateOf<BookPairCandidate?>(null) }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                repository.importUris(uris) { progress = it }
                progress?.let { finished ->
                    delay(1_200)
                    if (progress === finished) progress = null
                }
            }
        }
    }
    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                repository.scanAndImportFolder(uri) { progress = it }
                progress?.let { finished ->
                    delay(1_200)
                    if (progress === finished) progress = null
                }
            }
        }
    }
    val pairFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        val book = pairingBook
        if (uri != null && book != null) {
            scope.launch {
                repository.importAndPairWith(book.id, uri)
                pairingBook = null
            }
        }
    }

    LaunchedEffect(books, preferences.dismissedPairKeys) {
        suggestion = repository.suggestPairs().firstOrNull()
    }

    val visibleBooks = books
        .filter { book ->
            searchQuery.isBlank() || book.title.contains(searchQuery, ignoreCase = true) ||
                book.author.contains(searchQuery, ignoreCase = true)
        }
        .let { filtered ->
            when (preferences.sortOrder) {
                BookSortOrder.RECENT -> filtered.sortedWith(
                    compareByDescending<BookEntity> { it.lastOpenedAt }.thenByDescending { it.addedAt },
                )
                BookSortOrder.TITLE -> filtered.sortedBy { it.title.lowercase() }
                BookSortOrder.ADDED -> filtered.sortedByDescending { it.addedAt }
            }
        }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    if (searchVisible) {
                        androidx.compose.material3.OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            placeholder = { Text("搜索书名或作者") },
                            trailingIcon = {
                                IconButton(onClick = { searchQuery = ""; searchVisible = false }) {
                                    Icon(Icons.Outlined.Close, contentDescription = "关闭搜索")
                                }
                            },
                        )
                    } else {
                        Column {
                            Text("对页", fontWeight = FontWeight.SemiBold)
                            Text(
                                text = "离线书库",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                actions = {
                    if (!searchVisible) {
                        IconButton(onClick = { searchVisible = true }) {
                            Icon(Icons.Outlined.Search, contentDescription = "搜索")
                        }
                    }
                    Box {
                        IconButton(onClick = { sortMenuVisible = true }) {
                            Icon(Icons.Outlined.Sort, contentDescription = "排序")
                        }
                        DropdownMenu(
                            expanded = sortMenuVisible,
                            onDismissRequest = { sortMenuVisible = false },
                        ) {
                            BookSortOrder.entries.forEach { order ->
                                DropdownMenuItem(
                                    text = { Text(order.displayName()) },
                                    onClick = {
                                        scope.launch { repository.preferences.setSortOrder(order) }
                                        sortMenuVisible = false
                                    },
                                )
                            }
                        }
                    }
                    Box {
                        IconButton(onClick = { importMenuVisible = true }) {
                            Icon(Icons.Outlined.Add, contentDescription = "导入")
                        }
                        DropdownMenu(
                            expanded = importMenuVisible,
                            onDismissRequest = { importMenuVisible = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("选择 EPUB 文件") },
                                onClick = {
                                    importMenuVisible = false
                                    filePicker.launch(arrayOf("application/epub+zip", "application/epub", "*/*"))
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("扫描文件夹") },
                                onClick = {
                                    importMenuVisible = false
                                    folderPicker.launch(null)
                                },
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            progress?.let { status ->
                ImportProgressBanner(status)
            }
            suggestion?.let { candidate ->
                PairSuggestionBanner(
                    candidate = candidate,
                    books = books,
                    onPair = {
                        scope.launch {
                            repository.pairBooks(candidate.primaryId, candidate.secondaryId)
                            suggestion = null
                        }
                    },
                    onDismiss = {
                        scope.launch {
                            repository.dismissPairSuggestion(candidate)
                            suggestion = null
                        }
                    },
                )
            }
            if (visibleBooks.isEmpty()) {
                EmptyBookshelf(
                    onImportFiles = {
                        filePicker.launch(arrayOf("application/epub+zip", "application/epub", "*/*"))
                    },
                    onScanFolder = { folderPicker.launch(null) },
                )
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(if (layout.isExpandedInnerScreen) 4 else 2),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    val recent = books.maxByOrNull { it.lastOpenedAt }
                    if (!searchVisible && recent != null && recent.lastOpenedAt > 0) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            val completed by remember(recent.id) {
                                repository.db.notes().completed(recent.id)
                            }.collectAsStateWithLifecycle(0)
                            RecentBook(recent, completed) {
                                onOpenBook(recent, false)
                            }
                        }
                    }
                    items(visibleBooks, key = { it.id }) { book ->
                        BookCard(
                            book = book,
                            pairedTitle = books.firstOrNull { it.id == book.pairedBookId }?.title,
                            onClick = { onOpenBook(book, book.pairedBookId != null) },
                            onLongClick = { actionsBook = book },
                            onMore = { actionsBook = book },
                        )
                    }
                }
            }
        }
    }

    actionsBook?.let { book ->
        ModalBottomSheet(
            onDismissRequest = { actionsBook = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            BookActionsSheet(
                book = book,
                books = books,
                onOpenBilingual = {
                    actionsBook = null
                    onOpenBook(book, true)
                },
                onOpenSingle = {
                    actionsBook = null
                    onOpenBook(book, false)
                },
                onPairExisting = {
                    pairingBook = book
                    actionsBook = null
                },
                onImportPair = {
                    pairingBook = book
                    actionsBook = null
                    pairFilePicker.launch(arrayOf("application/epub+zip", "application/epub", "*/*"))
                },
                onUnpair = {
                    scope.launch { repository.unpairBook(book.id) }
                    actionsBook = null
                },
                onDelete = {
                    deleteBook = book
                    actionsBook = null
                },
            )
        }
    }

    pairingBook?.let { book ->
        val available = books.filter { it.id != book.id && it.pairedBookId == null }
        ModalBottomSheet(onDismissRequest = { pairingBook = null }) {
            Column(Modifier.fillMaxWidth().padding(24.dp)) {
                Text("选择对照书", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(8.dp))
                if (available.isEmpty()) {
                    Text("书库里暂时没有可配对的 EPUB。")
                    Spacer(Modifier.height(12.dp))
                } else {
                    available.forEach { candidate ->
                        TextButton(
                            onClick = {
                                scope.launch {
                                    repository.pairBooks(book.id, candidate.id)
                                    pairingBook = null
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(candidate.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(candidate.author, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
                OutlinedButton(
                    onClick = {
                        pairFilePicker.launch(arrayOf("application/epub+zip", "application/epub", "*/*"))
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("导入新的对照 EPUB") }
                Spacer(Modifier.height(18.dp))
            }
        }
    }

    deleteBook?.let { book ->
        AlertDialog(
            onDismissRequest = { deleteBook = null },
            title = { Text("删除这本书？") },
            text = { Text("将从书库和应用私有存储中删除《${book.title}》。") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch { repository.deleteBook(book.id) }
                    deleteBook = null
                }) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { deleteBook = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun ImportProgressBanner(progress: ImportProgress) {
    val fraction = if (progress.total == 0) 0f else progress.current.toFloat() / progress.total
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape = RoundedCornerShape(8.dp),
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("正在导入 ${progress.current}/${progress.total}")
                Text("${progress.imported} 已导入 | ${progress.skipped} 已跳过 | ${progress.failed} 失败")
            }
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
            if (!progress.errorMessage.isNullOrBlank()) {
                Text(
                    text = "${progress.lastFileName}: ${progress.errorMessage}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun PairSuggestionBanner(
    candidate: BookPairCandidate,
    books: List<BookEntity>,
    onPair: () -> Unit,
    onDismiss: () -> Unit,
) {
    val first = books.firstOrNull { it.id == candidate.primaryId }
    val second = books.firstOrNull { it.id == candidate.secondaryId }
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)),
        shape = RoundedCornerShape(8.dp),
    ) {
        Column(Modifier.padding(14.dp)) {
            Text("发现可配对书籍", style = MaterialTheme.typography.titleSmall)
            Text(
                text = "${first?.title.orEmpty()}  |  ${second?.title.orEmpty()}",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onPair) { Text("一键配对") }
                TextButton(onClick = onDismiss) { Text("忽略") }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookCard(
    book: BookEntity,
    pairedTitle: String?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onMore: () -> Unit,
) {
    val cover = rememberCover(book.coverPath)
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        shape = RoundedCornerShape(6.dp),
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column {
            Box(
                modifier = Modifier.fillMaxWidth().height(190.dp).clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp)),
                contentAlignment = Alignment.Center,
            ) {
                if (cover != null) {
                    Image(
                        bitmap = cover,
                        contentDescription = "${book.title} 封面",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    FallbackCover(book)
                }
                IconButton(
                    onClick = onMore,
                    modifier = Modifier.align(Alignment.TopEnd),
                ) { Icon(Icons.Outlined.MoreHoriz, contentDescription = "书籍操作") }
            }
            Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                if (cover != null) {
                    Text(
                        book.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (cover != null && book.author.isNotBlank()) {
                    Text(
                        book.author,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(Modifier.heightIn(min = 18.dp)) {
                    if (book.pairedBookId != null) Text(
                        "双语   ${pairedTitle.orEmpty().ifBlank { "另一本书" }}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    else if (cover == null) Text(
                        book.author, style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { book.overallProgress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                    trackColor = MaterialTheme.colorScheme.outline,
                    drawStopIndicator = {},
                )
                Text(
                    text = "${(book.overallProgress.coerceIn(0f, 1f) * 100).toInt()}%",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.End).padding(top = 3.dp),
                )
            }
        }
    }
}

@Composable
private fun FallbackCover(book: BookEntity) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize().padding(18.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                book.language.ifBlank { "EPUB" }.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(12.dp))
            Text(book.title, style = MaterialTheme.typography.titleMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
            if (book.pairedBookId != null && book.author.isNotBlank()) {
                Text(book.author, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun rememberCover(path: String?): ImageBitmap? {
    val image by produceState<ImageBitmap?>(initialValue = null, key1 = path) {
        value = withContext(Dispatchers.IO) {
            path?.let { coverPath ->
                CoverBitmapCache.get(coverPath) ?: BitmapFactory.decodeFile(coverPath)?.asImageBitmap()?.also {
                    CoverBitmapCache.put(coverPath, it)
                }
            }
        }
    }
    return image
}

private object CoverBitmapCache {
    private val cache = object : LruCache<String, ImageBitmap>(24) {}

    @Synchronized
    fun get(path: String): ImageBitmap? = cache.get(path)

    @Synchronized
    fun put(path: String, bitmap: ImageBitmap) {
        cache.put(path, bitmap)
    }
}

@Composable
private fun EmptyBookshelf(onImportFiles: () -> Unit, onScanFolder: () -> Unit) {
    Box(Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("书架还是空的", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(10.dp))
            Text(
                "导入 EPUB 到本地离线阅读，也可以把原文和译本配成双语对照。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(20.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = onImportFiles) { Text("选择 EPUB") }
                OutlinedButton(onClick = onScanFolder) { Text("扫描文件夹") }
            }
        }
    }
}

@Composable
private fun BookActionsSheet(
    book: BookEntity,
    books: List<BookEntity>,
    onOpenBilingual: () -> Unit,
    onOpenSingle: () -> Unit,
    onPairExisting: () -> Unit,
    onImportPair: () -> Unit,
    onUnpair: () -> Unit,
    onDelete: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 14.dp)) {
        Text(book.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (book.author.isNotBlank()) Text(book.author, style = MaterialTheme.typography.labelSmall)
        Spacer(Modifier.height(12.dp))
        if (book.pairedBookId != null) {
            TextButton(onClick = onOpenBilingual, modifier = Modifier.fillMaxWidth()) { Text("双语对照阅读") }
        }
        TextButton(onClick = onOpenSingle, modifier = Modifier.fillMaxWidth()) { Text("单语阅读") }
        if (book.pairedBookId == null) {
            TextButton(onClick = onPairExisting, modifier = Modifier.fillMaxWidth()) { Text("从书库配对双语书") }
            TextButton(onClick = onImportPair, modifier = Modifier.fillMaxWidth()) { Text("导入对照 EPUB") }
        } else {
            TextButton(onClick = onUnpair, modifier = Modifier.fillMaxWidth()) { Text("解除配对") }
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        TextButton(onClick = onDelete, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Outlined.DeleteOutline, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("删除")
        }
        Spacer(Modifier.height(16.dp))
    }
}

private fun BookSortOrder.displayName(): String = when (this) {
    BookSortOrder.RECENT -> "最近阅读"
    BookSortOrder.TITLE -> "书名"
    BookSortOrder.ADDED -> "添加时间"
}

@Composable
private fun RecentBook(book: BookEntity, completed: Int, onOpen: () -> Unit) {
    val minutes = book.readingMillis / 60_000
    val duration = when {
        minutes >= 60 -> "${minutes / 60} 小时 ${minutes % 60} 分钟"
        minutes > 0 -> "$minutes 分钟"
        else -> "${book.readingMillis / 1000} 秒"
    }
    Surface(
        onClick = onOpen,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outline),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("继续阅读", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                Text("${(book.overallProgress * 100).toInt()}%", fontFamily = FontFamily.Monospace)
            }
            Text(
                book.title, Modifier.padding(vertical = 5.dp), style = MaterialTheme.typography.titleLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                "第 ${book.lastChapterIndex + 1} 章    已读 $duration    完成 $completed 章",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            LinearProgressIndicator(
                progress = { book.overallProgress.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(2.dp),
                trackColor = MaterialTheme.colorScheme.outline,
                drawStopIndicator = {},
            )
        }
    }
}
