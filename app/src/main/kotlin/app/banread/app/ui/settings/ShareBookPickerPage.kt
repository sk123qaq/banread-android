package app.banread.app.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.banread.app.ui.components.BanReadCenteredLazyColumn
import app.banread.app.ui.components.BanReadSurfaceCard
import app.banread.app.ui.components.CompactActionButton
import app.banread.app.ui.components.SingleLinePill
import app.banread.app.ui.components.banReadCenteredContent
import app.banread.app.ui.theme.BanReadTheme
import app.banread.app.ui.theme.contrastOnColor
import app.banread.app.ui.theme.parseHexColorOrFallback
import app.banread.model.WorkId
import app.banread.model.WorkSummary

@Composable
internal fun ShareBookPickerPage(
    works: List<WorkSummary>,
    sendState: ShareSendDialogState,
    contentPadding: PaddingValues,
    onToggleAll: () -> Unit,
    onSetAllMode: (BookShareMode) -> Unit,
    onToggleBook: (WorkId) -> Unit,
    onSetBookMode: (WorkId, BookShareMode) -> Unit,
    onConfirm: () -> Unit,
) {
    val palette = BanReadTheme.palette
    val summary = remember(works, sendState.bookSelections, sendState.bookManifests, sendState.selectedWorkId) {
        summarizeSelection(works, sendState)
    }
    val allSelected = works.isNotEmpty() && summary.selectedBooks.size == works.size
    val allNote = summary.selectedBooks.isNotEmpty() && summary.fullBookCount == 0
    val allFull = summary.selectedBooks.isNotEmpty() && summary.noteOnlyCount == 0

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding)
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.surface)
                .padding(horizontal = 12.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SingleLinePill(
                text = if (allSelected) "取消全选" else "全选所有",
                containerColor = if (allSelected) palette.ink else palette.surfaceSubtle,
                contentColor = if (allSelected) palette.surface else palette.ink,
                borderColor = if (allSelected) palette.ink else palette.lineStrong,
                onClick = onToggleAll,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SingleLinePill(
                    text = "全部仅资料",
                    containerColor = if (allNote) palette.pineSoft else palette.surfaceSubtle,
                    contentColor = if (allNote) palette.pine else palette.ink2,
                    borderColor = if (allNote) palette.pine else palette.lineStrong,
                    onClick = { onSetAllMode(BookShareMode.NOTE_ONLY) },
                )
                SingleLinePill(
                    text = "全部整书+资料",
                    containerColor = if (allFull) palette.selectedContainer else palette.surfaceSubtle,
                    contentColor = if (allFull) palette.selectedContent else palette.ink2,
                    borderColor = if (allFull) palette.cinnabar else palette.lineStrong,
                    onClick = { onSetAllMode(BookShareMode.FULL_BOOK) },
                )
            }
        }
        HorizontalDivider(thickness = palette.borderWidth, color = palette.line)

        if (works.isEmpty()) {
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Text("书架暂无可分享书籍", color = palette.ink3, fontSize = 13.sp)
            }
        } else {
            BanReadCenteredLazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(works, key = { it.workId.raw }) { book ->
                    val sel = sendState.bookSelections[book.workId]
                        ?: BookShareSelection(selected = book.workId == sendState.selectedWorkId)
                    val manifest = sendState.bookManifests[book.workId]
                    val sizeLabel = manifest?.let {
                        formatShareSizeText(
                            it.companionSizeBytes +
                                if (sel.mode == BookShareMode.FULL_BOOK) it.bookSizeBytes else 0L,
                        )
                    }

                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = palette.surface,
                        shape = RoundedCornerShape(13.dp),
                        border = BorderStroke(
                            palette.borderWidth,
                            if (sel.selected) palette.lineStrong else palette.line,
                        ),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 11.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { onToggleBook(book.workId) },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(9.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (sel.selected) palette.cinnabar else Color.Transparent)
                                        .border(
                                            1.5.dp,
                                            if (sel.selected) palette.cinnabar else palette.lineStrong,
                                            RoundedCornerShape(6.dp),
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (sel.selected) {
                                        Icon(Icons.Filled.Check, contentDescription = null, tint = palette.onAccent, modifier = Modifier.size(13.dp))
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .size(width = 28.dp, height = 38.dp)
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(parseHexColorOrFallback(book.clothColor)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = book.title.take(1).ifBlank { "书" },
                                        color = contrastOnColor(parseHexColorOrFallback(book.clothColor)),
                                        fontFamily = FontFamily.Serif,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = book.title,
                                        color = if (sel.selected) palette.ink else palette.ink3,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (sizeLabel != null) {
                                        Text(
                                            text = sizeLabel,
                                            color = palette.ink3,
                                            fontSize = 11.sp,
                                        )
                                    }
                                }
                            }

                            Surface(
                                color = palette.surfaceSubtle,
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Row(modifier = Modifier.padding(2.dp)) {
                                    val isNote = sel.selected && sel.mode == BookShareMode.NOTE_ONLY
                                    val isFull = sel.selected && sel.mode == BookShareMode.FULL_BOOK
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(if (isNote) palette.surface else Color.Transparent)
                                            .clickable { onSetBookMode(book.workId, BookShareMode.NOTE_ONLY) }
                                            .padding(horizontal = 7.dp, vertical = 4.dp),
                                    ) {
                                        Text(
                                            text = "仅资料",
                                            color = if (isNote) palette.pine else palette.ink3,
                                            fontSize = 11.5.sp,
                                            fontWeight = if (isNote) FontWeight.Bold else FontWeight.Medium,
                                            maxLines = 1,
                                            softWrap = false,
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(if (isFull) palette.cinnabar else Color.Transparent)
                                            .clickable { onSetBookMode(book.workId, BookShareMode.FULL_BOOK) }
                                            .padding(horizontal = 7.dp, vertical = 4.dp),
                                    ) {
                                        Text(
                                            text = "整书+资料",
                                            color = if (isFull) palette.onAccent else palette.ink3,
                                            fontSize = 11.5.sp,
                                            fontWeight = if (isFull) FontWeight.Bold else FontWeight.Medium,
                                            maxLines = 1,
                                            softWrap = false,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        Surface(
            color = palette.surface,
            shadowElevation = 0.dp,
        ) {
            Column(
                modifier = Modifier.navigationBarsPadding().imePadding(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
                Row(
                    modifier = Modifier
                        .banReadCenteredContent()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = buildString {
                                append("已选 ${summary.selectedBooks.size} 本")
                                summary.sizeText?.let { append(" · $it") }
                            },
                            color = palette.ink,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                        )
                        Text(
                            text = "${summary.noteOnlyCount} 本仅资料 · ${summary.fullBookCount} 本整书",
                            color = palette.ink3,
                            fontSize = 11.sp,
                        )
                    }
                    CompactActionButton(
                        label = "确定",
                        primary = true,
                        enabled = summary.selectedBooks.isNotEmpty(),
                        onClick = onConfirm,
                    )
                }
            }
        }
    }
}

@Composable
internal fun BookSummarySelectorCard(
    summary: MultiBookSummary,
    onClick: () -> Unit,
) {
    val palette = BanReadTheme.palette
    val count = summary.selectedBooks.size
    val headline = when {
        count == 0 -> "未选择书籍"
        count == 1 -> "《${summary.selectedBooks.first().title}》"
        else -> "已选 $count 本书"
    }
    BanReadSurfaceCard(
        padding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy((-6).dp)) {
                    summary.selectedBooks.take(3).forEach { b ->
                        Box(
                            modifier = Modifier
                                .size(width = 24.dp, height = 32.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(parseHexColorOrFallback(b.clothColor))
                                .border(1.dp, palette.surface, RoundedCornerShape(4.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = b.title.take(1).ifBlank { "书" },
                                color = contrastOnColor(parseHexColorOrFallback(b.clothColor)),
                                fontFamily = FontFamily.Serif,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.5.sp,
                            )
                        }
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = headline,
                        color = palette.ink,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = buildString {
                            append("${summary.noteOnlyCount} 仅资料 · ${summary.fullBookCount} 整书")
                            summary.sizeText?.let { append(" · $it") }
                        },
                        color = palette.ink3,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = "选书",
                color = palette.cinnabar,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}
