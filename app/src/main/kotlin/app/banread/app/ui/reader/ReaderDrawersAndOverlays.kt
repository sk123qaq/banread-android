package app.banread.app.ui.reader

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.banread.app.ui.components.SingleLinePill
import app.banread.app.ui.theme.BanReadTheme
import app.banread.model.AnnotationTokens
import app.banread.model.BookSearchHit
import app.banread.model.ChapterOrdinal
import app.banread.model.HighlightStyle
import app.banread.model.NoteLogEntry

@Composable
fun ReaderTocDrawer(
    state: ReflowReaderUiState,
    onClose: () -> Unit,
    onSelectTab: (ReaderTocTab) -> Unit,
    onJumpToChapter: (ChapterOrdinal) -> Unit,
    onJumpToAnnotation: (NoteLogEntry) -> Unit,
    onEditAnnotation: (NoteLogEntry) -> Unit,
    onDeleteAnnotation: (String) -> Unit,
    onExportMarkdown: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = BanReadTheme.palette
    BackHandler(enabled = true) { onClose() }
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .fillMaxHeight(0.72f)
            .navigationBarsPadding()
            .padding(horizontal = 6.dp),
        color = palette.surface,
        shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 8.dp, bottomEnd = 8.dp),
        border = BorderStroke(palette.borderWidth, palette.lineStrong),
        shadowElevation = if (palette.isEink) 0.dp else 10.dp,
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "目录与批注",
                    color = palette.ink,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                )
                IconButton(onClick = onClose, modifier = Modifier.size(28.dp)) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "关闭目录",
                        tint = palette.ink2,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ReaderTocTab.entries.forEach { tab ->
                    val active = state.tocTab == tab
                    SingleLinePill(
                        text = when (tab) {
                            ReaderTocTab.TOC -> "目录"
                            ReaderTocTab.ANNOTATIONS -> "批注 ${state.annotations.size}"
                            ReaderTocTab.BOOKMARKS -> "书签 ${state.bookmarks.size}"
                        },
                        containerColor = if (active) palette.cinnabar else palette.surfaceSubtle,
                        contentColor = if (active) Color.White else palette.ink,
                        borderColor = if (active) palette.cinnabar else palette.lineStrong,
                        onClick = { onSelectTab(tab) },
                    )
                }
                Spacer(Modifier.weight(1f))
                if (state.tocTab == ReaderTocTab.ANNOTATIONS) {
                    SingleLinePill(
                        text = "导出 Markdown",
                        containerColor = palette.surface,
                        contentColor = palette.cinnabar,
                        borderColor = palette.cinnabar,
                        onClick = onExportMarkdown,
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
            Spacer(Modifier.height(4.dp))
            when (state.tocTab) {
                ReaderTocTab.TOC -> TocChapterList(
                    state = state,
                    onJumpToChapter = onJumpToChapter,
                )
                ReaderTocTab.ANNOTATIONS -> AnnotationList(
                    entries = state.annotations,
                    emptyHint = "还没有批注，选中正文即可添加高亮或笔记。",
                    onJump = onJumpToAnnotation,
                    onEdit = onEditAnnotation,
                    onDelete = onDeleteAnnotation,
                )
                ReaderTocTab.BOOKMARKS -> AnnotationList(
                    entries = state.bookmarks,
                    emptyHint = "还没有书签，点顶栏书签图标即可标记当前页。",
                    onJump = onJumpToAnnotation,
                    onEdit = null,
                    onDelete = onDeleteAnnotation,
                )
            }
        }
    }
}

@Composable
private fun TocChapterList(
    state: ReflowReaderUiState,
    onJumpToChapter: (ChapterOrdinal) -> Unit,
) {
    val palette = BanReadTheme.palette
    val outline = state.outline
    var showFrontBack by remember { mutableStateOf(false) }
    val currentOrdinal = state.sessionState.currentCursor?.ordinal
    val listState = rememberLazyListState()
    val bodyChapters = outline?.bodyChapters.orEmpty()
    val notesChapters = outline?.notesChapters.orEmpty()
    val frontBack = outline?.frontBackChapters.orEmpty()
    val currentIndex = bodyChapters.indexOfFirst { it.ordinal == currentOrdinal }
    LaunchedEffect(currentOrdinal, bodyChapters.size) {
        if (currentIndex > 0) listState.scrollToItem(currentIndex)
    }
    LazyColumn(state = listState, modifier = Modifier.fillMaxWidth()) {
        if (frontBack.isNotEmpty()) {
            item(key = "front-back-header") {
                Text(
                    text = (if (showFrontBack) "▾ 扉页与附录" else "▸ 扉页与附录") + "（${frontBack.size}）",
                    color = palette.ink3,
                    fontSize = 11.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showFrontBack = !showFrontBack }
                        .padding(vertical = 8.dp),
                )
            }
            if (showFrontBack) {
                items(frontBack, key = { "fb-${it.ordinal.value}" }) { chapter ->
                    TocRow(
                        title = chapter.title,
                        active = chapter.ordinal == currentOrdinal,
                        onClick = { onJumpToChapter(chapter.ordinal) },
                    )
                }
            }
        }
        items(bodyChapters, key = { "body-${it.ordinal.value}" }) { chapter ->
            TocRow(
                title = chapter.title,
                active = chapter.ordinal == currentOrdinal,
                onClick = { onJumpToChapter(chapter.ordinal) },
            )
        }
        if (notesChapters.isNotEmpty()) {
            item(key = "notes-header") {
                Text(
                    text = "注释与附录",
                    color = palette.ink3,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
            items(notesChapters, key = { "note-${it.ordinal.value}" }) { chapter ->
                TocRow(
                    title = chapter.title,
                    active = chapter.ordinal == currentOrdinal,
                    onClick = { onJumpToChapter(chapter.ordinal) },
                )
            }
        }
    }
}

@Composable
private fun TocRow(title: String, active: Boolean, onClick: () -> Unit) {
    val palette = BanReadTheme.palette
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(14.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(if (active) palette.cinnabar else Color.Transparent),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = title,
            color = if (active) palette.cinnabar else palette.ink,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun AnnotationList(
    entries: List<NoteLogEntry>,
    emptyHint: String,
    onJump: (NoteLogEntry) -> Unit,
    onEdit: ((NoteLogEntry) -> Unit)?,
    onDelete: (String) -> Unit,
) {
    val palette = BanReadTheme.palette
    if (entries.isEmpty()) {
        Text(
            text = emptyHint,
            color = palette.ink3,
            fontSize = 12.sp,
            modifier = Modifier.padding(vertical = 20.dp),
        )
        return
    }
    LazyColumn(modifier = Modifier.fillMaxWidth()) {
        items(entries, key = { it.noteId }) { entry ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onJump(entry) }
                    .padding(vertical = 8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(swatchColor(AnnotationTokens.parseColorKey(entry.colorToken))),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = chapterLabel(entry),
                        color = palette.ink3,
                        fontSize = 10.sp,
                    )
                    Spacer(Modifier.weight(1f))
                    if (onEdit != null) {
                        Text(
                            text = "编辑",
                            color = palette.cinnabar,
                            fontSize = 11.sp,
                            modifier = Modifier
                                .clickable { onEdit(entry) }
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    Text(
                        text = "删除",
                        color = palette.ink3,
                        fontSize = 11.sp,
                        modifier = Modifier
                            .clickable { onDelete(entry.noteId) }
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                Text(
                    text = snippetOf(entry),
                    color = palette.ink,
                    fontSize = 12.5.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (entry.comment.isNotBlank()) {
                    Text(
                        text = "笔记：${entry.comment}",
                        color = palette.ink2,
                        fontSize = 11.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = palette.line)
        }
    }
}

@Composable
fun ReaderSearchOverlay(
    query: String,
    results: List<BookSearchHit>,
    isSearching: Boolean,
    onQueryChange: (String) -> Unit,
    onSearch: (String) -> Unit,
    onJumpToHit: (BookSearchHit) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = BanReadTheme.palette
    BackHandler(enabled = true) { onClose() }
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .fillMaxHeight(0.62f)
            .navigationBarsPadding()
            .padding(horizontal = 6.dp),
        color = palette.surface,
        shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 8.dp, bottomEnd = 8.dp),
        border = BorderStroke(palette.borderWidth, palette.lineStrong),
        shadowElevation = if (palette.isEink) 0.dp else 10.dp,
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    placeholder = { Text("书内搜索", fontSize = 13.sp, color = palette.ink3) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onClose, modifier = Modifier.size(30.dp)) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "关闭搜索",
                        tint = palette.ink2,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = when {
                        query.isBlank() -> "输入关键词，全书中检索"
                        isSearching -> "正在检索…"
                        else -> "命中 ${results.size} 处"
                    },
                    color = palette.ink3,
                    fontSize = 10.5.sp,
                )
                if (query.isNotBlank() && !isSearching) {
                    Text(
                        text = "重新搜索",
                        color = palette.cinnabar,
                        fontSize = 10.5.sp,
                        modifier = Modifier.clickable { onSearch(query) },
                    )
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = palette.line)
            LazyColumn(modifier = Modifier.fillMaxWidth()) {
                items(results) { hit ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onJumpToHit(hit) }
                            .padding(vertical = 8.dp),
                    ) {
                        Text(
                            text = hit.chapterTitle.ifBlank { "第 ${hit.ordinal.value} 章" },
                            color = palette.ink3,
                            fontSize = 10.sp,
                        )
                        Text(
                            text = highlightedSnippet(hit),
                            color = palette.ink,
                            fontSize = 12.5.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    HorizontalDivider(thickness = 0.5.dp, color = palette.line)
                }
            }
        }
    }
}

@Composable
fun AnnotationEditBar(
    entry: NoteLogEntry,
    onSelectStyle: (HighlightStyle) -> Unit,
    onSelectColor: (String) -> Unit,
    onEditNote: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = BanReadTheme.palette
    val activeStyle = AnnotationTokens.parseStyle(entry.colorToken)
    val activeColor = AnnotationTokens.parseColorKey(entry.colorToken)
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = palette.surface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(palette.borderWidth, palette.lineStrong),
        shadowElevation = if (palette.isEink) 0.dp else 6.dp,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    HighlightStyle.entries.forEach { style ->
                        val label = when (style) {
                            HighlightStyle.BACKGROUND -> "荧光块"
                            HighlightStyle.SOLID -> "下划线"
                            HighlightStyle.WAVY -> "波浪线"
                        }
                        SingleLinePill(
                            text = label,
                            containerColor = if (style == activeStyle) palette.cinnabar else palette.surfaceSubtle,
                            contentColor = if (style == activeStyle) Color.White else palette.ink,
                            borderColor = if (style == activeStyle) palette.cinnabar else palette.lineStrong,
                            onClick = { onSelectStyle(style) },
                        )
                    }
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(24.dp)) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "关闭批注工具栏",
                        tint = palette.ink3,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    highlightColorKeys.forEach { key ->
                        val selected = key == activeColor
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(swatchColor(key))
                                .border(
                                    width = if (selected) 2.dp else 1.dp,
                                    color = if (selected) palette.cinnabar else palette.ink3,
                                    shape = CircleShape,
                                )
                                .clickable { onSelectColor(key) },
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SingleLinePill(text = "编辑笔记", onClick = onEditNote)
                    SingleLinePill(
                        text = "删除高亮",
                        containerColor = palette.surfaceSubtle,
                        contentColor = palette.cinnabar,
                        borderColor = palette.cinnabar,
                        onClick = onDelete,
                    )
                }
            }
            if (entry.comment.isNotBlank()) {
                Text(
                    text = "笔记：${entry.comment}",
                    color = palette.ink2,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

internal val highlightColorKeys = listOf("YELLOW", "GREEN", "BLUE", "PINK", "PURPLE")

internal fun swatchColor(colorKey: String): Color = when (colorKey) {
    "GREEN" -> Color(0xFF86EFAC)
    "BLUE" -> Color(0xFF93C5FD)
    "PINK" -> Color(0xFFF9A8D4)
    "PURPLE" -> Color(0xFFD8B4FE)
    else -> Color(0xFFFDE047)
}

@Composable
private fun highlightedSnippet(hit: BookSearchHit) = buildAnnotatedString {
    val palette = BanReadTheme.palette
    val start = hit.matchStart.coerceIn(0, hit.snippet.length)
    val end = hit.matchEnd.coerceIn(start, hit.snippet.length)
    append(hit.snippet.substring(0, start))
    withStyle(SpanStyle(background = palette.cinnabarSoft, fontWeight = FontWeight.Bold)) {
        append(hit.snippet.substring(start, end))
    }
    append(hit.snippet.substring(end))
}

private fun chapterLabel(entry: NoteLogEntry): String = "第 ${entry.anchor.ordinal.value} 章"

private fun snippetOf(entry: NoteLogEntry): String = when (val anchor = entry.anchor) {
    is app.banread.model.ReadingAnchor.BlockOffset -> anchor.snippet
    is app.banread.model.ReadingAnchor.ReflowCfi -> anchor.textQuote.exact
    is app.banread.model.ReadingAnchor.PdfPage -> "第 ${anchor.pageIndex + 1} 页"
}
