package app.foldreader.app

import android.app.Activity
import android.os.SystemClock
import android.text.Html
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FormatSize
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Toc
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.foldreader.core.FootnoteContent
import app.foldreader.core.ReadingLocator
import app.foldreader.core.TocNode
import app.foldreader.engine.FoldReaderCanvas
import app.foldreader.engine.ReaderController
import app.foldreader.engine.ReaderMode
import app.foldreader.engine.ReaderPageState
import app.foldreader.engine.ReaderTheme
import app.foldreader.engine.ReaderTypographyConfig
import java.util.Locale
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    activity: Activity,
    repository: BookRepository,
    bookId: String,
    openBilingual: Boolean,
    onBack: () -> Unit,
    onControllerReady: (ReaderController?) -> Unit = {},
) {
    val layout = rememberFoldLayoutState(activity)
    val book by repository.observeBook(bookId).collectAsStateWithLifecycle(null)
    val preferences by repository.preferences.preferences.collectAsStateWithLifecycle(ReaderPreferences())
    val bookmarks by repository.observeBookmarks(bookId).collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val model: ReaderViewModel = viewModel(key = bookId)
    val dao = repository.db.notes()
    val notes by remember(bookId, book?.pairedBookId) {
        dao.observe(bookId, book?.pairedBookId)
    }.collectAsStateWithLifecycle(emptyList())
    val highlights = remember(notes, book?.pairedBookId) {
        notes.map { it.highlight(bookId, book?.pairedBookId) }
    }
    var editing by remember { mutableStateOf<NoteEntity?>(null) }
    var pendingJump by remember { mutableStateOf<Pair<ReadingLocator, Int>?>(null) }
    var ready by remember { mutableStateOf(false) }
    val controller = remember(bookId) { ReaderController() }
    var source by remember(bookId) { mutableStateOf<app.foldreader.engine.ReaderSessionSource?>(null) }
    var loadError by remember(bookId) { mutableStateOf<String?>(null) }
    var pageState by remember(bookId) { mutableStateOf(ReaderPageState()) }
    var pageStateInitialized by remember(bookId) { mutableStateOf(false) }
    var hudVisible by rememberSaveable(bookId) { mutableStateOf(false) }
    var panelVisible by rememberSaveable(bookId) { mutableStateOf(false) }
    var typographyVisible by rememberSaveable(bookId) { mutableStateOf(false) }
    var footnote by remember { mutableStateOf<FootnoteContent?>(null) }
    var selectedModeName by rememberSaveable(bookId) { mutableStateOf<String?>(null) }

    LaunchedEffect(book?.id) {
        val currentBook = book ?: return@LaunchedEffect
        if (!pageStateInitialized) {
            pageState = ReaderPageState(
                chapterIndex = currentBook.lastChapterIndex,
                progressInChapter = currentBook.lastProgressInChapter,
                overallProgress = currentBook.overallProgress,
                anchorBlockId = currentBook.lastBlockId,
            )
            pageStateInitialized = true
        }
    }

    LaunchedEffect(book?.id, book?.filePath, book?.pairedBookId) {
        if (book == null) return@LaunchedEffect
        loadError = null
        source = runCatching { repository.sourceFor(bookId) }.getOrNull()
        when {
            source == null -> loadError = "EPUB 文件不存在或无法解析。"
            source?.primaryPackage?.spine.isNullOrEmpty() -> loadError = "这本 EPUB 没有可阅读章节。"
        }
    }

    val preferredMode = selectedModeName?.let { runCatching { ReaderMode.valueOf(it) }.getOrNull() }
        ?: if (openBilingual && book?.pairedBookId != null) ReaderMode.BILINGUAL_SIDE_BY_SIDE
        else book?.preferredReaderMode()
    val resolvedMode = if (!layout.isExpandedInnerScreen && selectedModeName == ReaderMode.BILINGUAL_INTERLEAVED.name) {
        ReaderMode.BILINGUAL_INTERLEAVED
    } else ReaderModeResolver.resolve(
        layout = layout,
        isPaired = book?.pairedBookId != null,
        preferredMode = preferredMode,
        outerBilingualMode = preferences.outerBilingualMode,
    )
    val typography = preferences.typography.copy(
        hingeGutterDp = ReaderModeResolver.hingeGutterDp(preferences.typography.hingeGutterDp, layout),
    )
    val latestPageState by rememberUpdatedState(pageState)
    LaunchedEffect(resolvedMode, pendingJump) {
        val target = pendingJump ?: return@LaunchedEffect
        if (resolvedMode == ReaderMode.BILINGUAL_INTERLEAVED || resolvedMode == ReaderMode.BILINGUAL_SIDE_BY_SIDE) {
            controller.locate(target.first, true, target.second)
            pendingJump = null
        }
    }

    DisposableEffect(controller) {
        onControllerReady(controller)
        onDispose { onControllerReady(null) }
    }
    DisposableEffect(preferences.keepScreenOn) {
        if (preferences.keepScreenOn) activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    val showSystemBars = hudVisible && !panelVisible && editing == null
    DisposableEffect(showSystemBars) {
        val insetsController = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        if (showSystemBars) insetsController.show(WindowInsetsCompat.Type.systemBars())
        else insetsController.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { insetsController.show(WindowInsetsCompat.Type.systemBars()) }
    }
    LaunchedEffect(ready, lifecycleOwner, bookId) {
        if (!ready) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var started = SystemClock.elapsedRealtime()
            try {
                while (true) {
                    delay(30_000)
                    val now = SystemClock.elapsedRealtime()
                    withContext(NonCancellable) { repository.bookDao.addTime(bookId, now - started) }
                    started = now
                }
            } finally {
                val elapsed = SystemClock.elapsedRealtime() - started
                withContext(NonCancellable) {
                    repository.bookDao.addTime(bookId, elapsed)
                    repository.saveProgress(bookId, latestPageState)
                }
            }
        }
    }
    LaunchedEffect(pageState, ready) {
        if (!ready) return@LaunchedEffect
        delay(300)
        repository.saveProgress(bookId, pageState)
        if (pageState.pageInChapter + 1 == pageState.totalPagesInChapter) {
            dao.complete(CompletedChapter(bookId, pageState.chapterIndex))
        }
    }

    BackHandler(onBack = onBack)

    if (book == null) {
        ReaderLoadError(message = "找不到这本书。", onBack = onBack)
        return
    }
    if (loadError != null || source == null) {
        ReaderLoadError(message = loadError ?: "正在打开 EPUB…", onBack = onBack)
        return
    }

    val currentBookmark = bookmarks.firstOrNull {
        it.chapterIndex == pageState.chapterIndex && it.blockId == pageState.anchorBlockId
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        FoldReaderCanvas(
            source = source!!,
            mode = resolvedMode,
            typography = typography,
            initialLocator = book!!.readingLocator(),
            controller = controller,
            onPageStateChanged = {
                pageState = it
                ready = true
            },
            highlights = highlights,
            onSelection = { selection ->
                val paired = book?.pairedBookId
                val owner = if (selection.secondary) paired else bookId
                if (owner != null) {
                    hudVisible = false
                    editing = NoteEntity(
                        bookId = owner,
                        chapterIndex = selection.locator.chapterIndex,
                        chapterTitle = selection.chapterTitle,
                        blockId = requireNotNull(selection.locator.blockId),
                        charOffset = selection.locator.charOffset,
                        excerpt = selection.excerpt,
                        counterpart = selection.counterpart,
                        counterpartBookId = if (selection.secondary) bookId else paired,
                    )
                }
            },
            onHighlightClick = { id ->
                hudVisible = false
                editing = notes.firstOrNull { it.id == id }
            },
            onToggleHud = { hudVisible = !hudVisible },
            onFootnoteClicked = { footnote = it },
            modifier = Modifier.fillMaxSize(),
        )
        if (showSystemBars) {
            ReaderTopHud(
                book = book!!,
                pageState = pageState,
                mode = resolvedMode,
                isPaired = book!!.pairedBookId != null,
                expanded = layout.isExpandedInnerScreen,
                isBookmarked = currentBookmark != null,
                onBack = onBack,
                onModeSelected = { selected ->
                    selectedModeName = selected.name
                    scope.launch {
                        if (!layout.isExpandedInnerScreen && selected == ReaderMode.BILINGUAL_INTERLEAVED) {
                            repository.preferences.setOuterBilingualMode(OuterBilingualMode.BILINGUAL_INTERLEAVED)
                        } else if (!layout.isExpandedInnerScreen && selected == ReaderMode.SINGLE_PAGE) {
                            repository.preferences.setOuterBilingualMode(OuterBilingualMode.SINGLE_PAGE)
                        }
                        repository.setPreferredMode(bookId, selected)
                    }
                },
                onSwap = {
                    scope.launch {
                        repository.preferences.updateTypography { it.copy(swapBilingualSides = !it.swapBilingualSides) }
                    }
                },
                onBookmark = {
                    scope.launch {
                        if (currentBookmark == null) {
                            repository.addBookmark(
                                BookmarkEntity(
                                    bookId = bookId,
                                    chapterIndex = pageState.chapterIndex,
                                    blockId = pageState.anchorBlockId,
                                    chapterTitle = pageState.chapterTitle,
                                    excerpt = "",
                                ),
                            )
                        } else {
                            repository.deleteBookmark(currentBookmark)
                        }
                    }
                },
                onPanel = { panelVisible = true },
            )
            ReaderBottomHud(
                pageState = pageState,
                onPreviousChapter = {
                    controller.goToChapter((pageState.chapterIndex - 1).coerceAtLeast(0))
                },
                onNextChapter = {
                    controller.goToChapter(pageState.chapterIndex + 1)
                },
                onProgress = controller::goToProgressInChapter,
                onTypography = { typographyVisible = true },
            )
        }
        footnote?.let { content ->
            FootnoteCard(content = content, onDismiss = { footnote = null })
        }
    }

    if (panelVisible) {
        ReaderOverlay(layout.isExpandedInnerScreen, drawer = true, dismiss = { panelVisible = false }) {
            TocBookmarksContent(
                source = source!!,
                book = book!!,
                notes = notes,
                model = model,
                onEdit = { editing = it },
                onLocate = { locator, secondary, length ->
                    panelVisible = false
                    hudVisible = false
                    if (secondary && resolvedMode != ReaderMode.BILINGUAL_SIDE_BY_SIDE &&
                        resolvedMode != ReaderMode.BILINGUAL_INTERLEAVED
                    ) {
                        selectedModeName = if (layout.isExpandedInnerScreen) ReaderMode.BILINGUAL_SIDE_BY_SIDE.name
                            else ReaderMode.BILINGUAL_INTERLEAVED.name
                        pendingJump = locator to length
                    } else controller.locate(locator, secondary, length)
                },
                bookmarks = bookmarks,
                activeChapter = pageState.chapterIndex,
                onDismiss = { panelVisible = false },
                onChapter = { chapter, block ->
                    controller.goToChapter(chapter, block)
                    panelVisible = false
                },
                onBookmark = { bookmark ->
                    controller.goToChapter(bookmark.chapterIndex, bookmark.blockId)
                    panelVisible = false
                },
                onDeleteBookmark = { bookmark -> scope.launch { repository.deleteBookmark(bookmark) } },
            )
        }
    }
    editing?.let { entry ->
        ReaderOverlay(layout.isExpandedInnerScreen, drawer = false, dismiss = { editing = null }) {
            NoteEditor(
                entry,
                onSave = { note ->
                    scope.launch {
                        dao.save(note)
                        editing = null
                    }
                },
                onDelete = {
                    scope.launch {
                        dao.delete(entry)
                        editing = null
                    }
                },
                onDismiss = { editing = null },
            )
        }
    }
    if (typographyVisible) {
        TypographyThemeSheet(
            preferences = preferences,
            onDismiss = { typographyVisible = false },
            onTypography = { config -> scope.launch { repository.preferences.updateTypography { config } } },
            onOuterMode = { mode -> scope.launch { repository.preferences.setOuterBilingualMode(mode) } },
            onVolumeKeys = { enabled -> scope.launch { repository.preferences.setVolumeKeyPageTurn(enabled) } },
            onKeepScreenOn = { enabled -> scope.launch { repository.preferences.setKeepScreenOn(enabled) } },
        )
    }
}

@Composable
private fun ReaderLoadError(message: String, onBack: () -> Unit) {
    Box(Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Outlined.MenuBook, contentDescription = null, modifier = Modifier.size(42.dp))
            Spacer(Modifier.height(14.dp))
            Text(message, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(18.dp))
            Button(onClick = onBack) { Text("返回书架") }
        }
    }
}

@Composable
private fun ReaderTopHud(
    book: BookEntity,
    pageState: ReaderPageState,
    mode: ReaderMode,
    isPaired: Boolean,
    expanded: Boolean,
    isBookmarked: Boolean,
    onBack: () -> Unit,
    onModeSelected: (ReaderMode) -> Unit,
    onSwap: () -> Unit,
    onBookmark: () -> Unit,
    onPanel: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth().statusBarsPadding(),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
        tonalElevation = 1.dp,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) { Icon(Icons.Outlined.ArrowBack, contentDescription = "返回") }
            Column(Modifier.weight(1f)) {
                Text(book.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                Text(
                    pageState.chapterTitle.ifBlank { "阅读中" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                ModeChip("单页", mode == ReaderMode.SINGLE_PAGE) { onModeSelected(ReaderMode.SINGLE_PAGE) }
                if (expanded) {
                    ModeChip("双页", mode == ReaderMode.DUAL_PAGE) { onModeSelected(ReaderMode.DUAL_PAGE) }
                }
                if (isPaired) {
                    ModeChip(
                        if (expanded) "中英对照" else "穿插对照",
                        mode == if (expanded) ReaderMode.BILINGUAL_SIDE_BY_SIDE else ReaderMode.BILINGUAL_INTERLEAVED,
                    ) {
                        onModeSelected(if (expanded) ReaderMode.BILINGUAL_SIDE_BY_SIDE else ReaderMode.BILINGUAL_INTERLEAVED)
                    }
                    if (mode == ReaderMode.BILINGUAL_SIDE_BY_SIDE || mode == ReaderMode.BILINGUAL_INTERLEAVED) {
                        IconButton(onClick = onSwap) { Icon(Icons.Outlined.SwapHoriz, contentDescription = "左右互换") }
                    }
                }
            }
            IconButton(onClick = onBookmark) {
                Icon(
                    if (isBookmarked) Icons.Outlined.Bookmark else Icons.Outlined.BookmarkBorder,
                    contentDescription = if (isBookmarked) "取消书签" else "添加书签",
                )
            }
            IconButton(onClick = onPanel) { Icon(Icons.Outlined.Toc, contentDescription = "目录和书签") }
        }
    }
}

@Composable
private fun ModeChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, fontSize = 11.sp) },
    )
}

@Composable
private fun BoxScope.ReaderBottomHud(
    pageState: ReaderPageState,
    onPreviousChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onProgress: (Float) -> Unit,
    onTypography: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth().align(Alignment.BottomCenter).navigationBarsPadding(),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
        tonalElevation = 1.dp,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onPreviousChapter) { Text("上一章") }
                Slider(
                    value = pageState.progressInChapter.coerceIn(0f, 1f),
                    onValueChange = onProgress,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onNextChapter) { Text("下一章") }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                val page = pageState.pageInChapter + 1
                val total = pageState.totalPagesInChapter.coerceAtLeast(1)
                Text(
                    text = if (pageState.spreadStep > 1) "$page-${(page + 1).coerceAtMost(total)} / $total" else "$page / $total",
                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "${(pageState.overallProgress.coerceIn(0f, 1f) * 100).toInt()}%",
                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onTypography) { Icon(Icons.Outlined.FormatSize, contentDescription = "排版与主题") }
            }
        }
    }
}

@Composable
private fun TocBookmarksContent(
    book: BookEntity,
    notes: List<NoteEntity>,
    model: ReaderViewModel,
    onEdit: (NoteEntity) -> Unit,
    onLocate: (ReadingLocator, Boolean, Int) -> Unit,
    source: app.foldreader.engine.ReaderSessionSource,
    bookmarks: List<BookmarkEntity>,
    activeChapter: Int,
    onDismiss: () -> Unit,
    onChapter: (Int, String?) -> Unit,
    onBookmark: (BookmarkEntity) -> Unit,
    onDeleteBookmark: (BookmarkEntity) -> Unit,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("阅读索引", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, contentDescription = "关闭") }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
            listOf("目录", "书签", "笔记与划线", "全书搜索").forEachIndexed { index, label ->
                Column(
                    Modifier.weight(if (index < 2) 0.75f else 1.3f).clickable { tab = index },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        label, Modifier.padding(vertical = 13.dp), style = MaterialTheme.typography.labelLarge,
                        color = if (tab == index) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Box(Modifier.fillMaxWidth().height(if (tab == index) 1.5.dp else 0.5.dp).background(
                        if (tab == index) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
                    ))
                }
            }
        }
        if (tab == 2) {
            NotesList(book, notes, onEdit, onLocate)
        } else if (tab == 3) {
            SearchList(source, model, onLocate)
        } else if (tab == 0) {
            LazyColumn(Modifier.fillMaxWidth().height(420.dp).padding(horizontal = 14.dp, vertical = 8.dp)) {
                items(source.primaryPackage.toc) { node ->
                    TocNodeRow(node, depth = 0, activeChapter = activeChapter, onChapter = onChapter)
                }
                if (source.primaryPackage.toc.isEmpty()) {
                    item { Text("这本书没有目录。", Modifier.padding(16.dp)) }
                }
            }
        } else {
            if (bookmarks.isEmpty()) {
                Text("还没有书签。", Modifier.padding(18.dp))
            } else {
                LazyColumn(Modifier.fillMaxWidth().height(420.dp)) {
                    items(bookmarks, key = { it.id }) { bookmark ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onBookmark(bookmark) }.padding(horizontal = 18.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(bookmark.chapterTitle.ifBlank { "第 ${bookmark.chapterIndex + 1} 章" })
                                if (bookmark.excerpt.isNotBlank()) Text(
                                    bookmark.excerpt,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            TextButton(onClick = { onDeleteBookmark(bookmark) }) { Text("删除") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TocNodeRow(
    node: TocNode,
    depth: Int,
    activeChapter: Int,
    onChapter: (Int, String?) -> Unit,
) {
    val chapter = node.spineIndex ?: 0
    Column {
        Row(
            Modifier.fillMaxWidth().clickable { onChapter(chapter, node.fragment) }.padding(start = (depth * 14).dp, top = 8.dp, bottom = 8.dp),
        ) {
            Text(
                node.title,
                color = if (chapter == activeChapter) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                fontWeight = if (chapter == activeChapter) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        node.children.forEach { child -> TocNodeRow(child, depth + 1, activeChapter, onChapter) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TypographyThemeSheet(
    preferences: ReaderPreferences,
    onDismiss: () -> Unit,
    onTypography: (ReaderTypographyConfig) -> Unit,
    onOuterMode: (OuterBilingualMode) -> Unit,
    onVolumeKeys: (Boolean) -> Unit,
    onKeepScreenOn: (Boolean) -> Unit,
) {
    var config by remember(preferences.typography) { mutableStateOf(preferences.typography) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("排版与主题", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, contentDescription = "关闭") }
            }
            Text("主题", style = MaterialTheme.typography.labelLarge)
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ReaderTheme.entries.forEach { theme ->
                    FilterChip(
                        selected = config.theme == theme,
                        onClick = { config = config.copy(theme = theme); onTypography(config) },
                        label = { Text(theme.displayName) },
                        leadingIcon = {
                            Box(Modifier.size(12.dp).background(parseColor(theme.backgroundHex), RoundedCornerShape(50)))
                        },
                    )
                }
            }
            SettingSlider(
                label = "字号",
                value = config.fontSizeSp,
                range = 13f..28f,
                suffix = "sp",
                onValueChange = { config = config.copy(fontSizeSp = it); onTypography(config) },
            )
            SettingSlider(
                label = "行距",
                value = config.lineHeight,
                range = 1.3f..2.2f,
                suffix = String.format(Locale.US, "%.1f", config.lineHeight),
                onValueChange = { config = config.copy(lineHeight = it); onTypography(config) },
            )
            SettingSlider(
                label = "水平边距",
                value = config.marginHorizontalDp.toFloat(),
                range = 12f..48f,
                suffix = "dp",
                onValueChange = { config = config.copy(marginHorizontalDp = it.toInt()); onTypography(config) },
            )
            SettingSlider(
                label = "中缝留白",
                value = config.hingeGutterDp.toFloat(),
                range = 16f..72f,
                suffix = "dp",
                onValueChange = { config = config.copy(hingeGutterDp = it.toInt()); onTypography(config) },
            )
            ToggleRow("左右互换", config.swapBilingualSides) {
                config = config.copy(swapBilingualSides = it)
                onTypography(config)
            }
            ToggleRow("翻页动效", config.animatePageTurn) {
                config = config.copy(animatePageTurn = it)
                onTypography(config)
            }
            Text("外屏双语", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
                FilterChip(
                    selected = preferences.outerBilingualMode == OuterBilingualMode.SINGLE_PAGE,
                    onClick = { onOuterMode(OuterBilingualMode.SINGLE_PAGE) },
                    label = { Text("单语") },
                )
                FilterChip(
                    selected = preferences.outerBilingualMode == OuterBilingualMode.BILINGUAL_INTERLEAVED,
                    onClick = { onOuterMode(OuterBilingualMode.BILINGUAL_INTERLEAVED) },
                    label = { Text("逐段穿插") },
                )
            }
            ToggleRow("音量键翻页", preferences.volumeKeyPageTurn, onVolumeKeys)
            ToggleRow("屏幕常亮", preferences.keepScreenOn, onKeepScreenOn)
            Spacer(Modifier.height(22.dp))
        }
    }
}

@Composable
private fun SettingSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    suffix: String,
    onValueChange: (Float) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label)
            Text(
                text = if (suffix == "sp" || suffix == "dp") "${value.toInt()}$suffix" else suffix,
                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
            )
        }
        Slider(value = value, onValueChange = onValueChange, valueRange = range)
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onCheckedChange(!checked) }.padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f))
        Checkbox(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun FootnoteCard(content: FootnoteContent, onDismiss: () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.24f))
            .clickable(onClick = onDismiss),
    ) {
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 86.dp)
                .clickable(onClick = {}),
            shape = RoundedCornerShape(10.dp),
            tonalElevation = 7.dp,
        ) {
            Column(Modifier.padding(18.dp).verticalScroll(rememberScrollState())) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(content.label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, contentDescription = "关闭脚注") }
                }
                Text(
                    text = Html.fromHtml(content.html, Html.FROM_HTML_MODE_LEGACY).toString().ifBlank { content.plainText },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

private fun parseColor(hex: String): Color = Color(android.graphics.Color.parseColor(hex))
