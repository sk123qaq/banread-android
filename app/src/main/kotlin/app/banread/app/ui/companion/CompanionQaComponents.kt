package app.banread.app.ui.companion

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.banread.app.ui.components.BanReadSurfaceCard
import app.banread.app.ui.components.ClickableBlockMarkdownText
import app.banread.app.ui.components.SingleLinePill
import app.banread.app.ui.theme.BanReadTheme
import app.banread.model.BlockId
import app.banread.model.CompanionQaThreadSummary

@Composable
internal fun QaThreadSelector(
    threads: List<CompanionQaThreadSummary>,
    activeThreadId: String?,
    onSelectThread: (String) -> Unit,
    onDeleteThread: (String) -> Unit,
    onNewThread: () -> Unit,
) {
    val palette = BanReadTheme.palette
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box {
            SingleLinePill(
                text = "历史对话 (${threads.size}) ▾",
                containerColor = palette.surface,
                contentColor = palette.ink2,
                borderColor = palette.lineStrong,
                onClick = { menuOpen = true },
            )
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
            ) {
                if (threads.isEmpty()) {
                    DropdownMenuItem(
                        text = { Text("本章暂无历史对话", fontSize = 12.sp) },
                        onClick = { menuOpen = false },
                    )
                }
                threads.forEach { thread ->
                    val active = thread.threadId == activeThreadId
                    DropdownMenuItem(
                        text = {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = thread.previewTitle.ifBlank { "未命名对话" },
                                        fontSize = 12.sp,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "${thread.turnCount} 轮",
                                        fontSize = 11.5.sp,
                                        color = palette.ink3,
                                    )
                                }
                                Text(
                                    text = "删除",
                                    fontSize = 11.sp,
                                    color = palette.danger,
                                    modifier = Modifier
                                        .clickable { onDeleteThread(thread.threadId) }
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                )
                            }
                        },
                        onClick = {
                            menuOpen = false
                            onSelectThread(thread.threadId)
                        },
                    )
                }
            }
        }
        SingleLinePill(
            text = "+ 新开对话",
            containerColor = palette.surfaceSubtle,
            contentColor = palette.indigo,
            borderColor = palette.lineStrong,
            onClick = onNewThread,
        )
        Spacer(Modifier.weight(1f))
        Text(
            text = "按章隔离",
            color = palette.ink3,
            fontSize = 11.5.sp,
        )
    }
}

@Composable
internal fun QaTurnCard(
    message: CompanionQaMessage,
    onJumpToBlock: (BlockId) -> Unit,
    onCopy: () -> Unit,
    onSaveNote: () -> Unit,
) {
    val palette = BanReadTheme.palette
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (message.question.isNotBlank()) {
            Surface(
                color = palette.cinnabarSoft,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, palette.cinnabar.copy(alpha = 0.35f)),
                modifier = Modifier.align(Alignment.End),
            ) {
                Text(
                    text = message.question,
                    color = palette.ink,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                )
            }
        }

        if (message.thinkingText.isNotBlank()) {
            ThinkingCollapsibleCard(thinkingText = message.thinkingText)
        }

        BanReadSurfaceCard {
            when {
                message.errorText != null -> {
                    Text(text = message.errorText, color = palette.danger, fontSize = 12.5.sp)
                }
                message.isStreaming && message.answerMarkdown.isBlank() -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = palette.cinnabar,
                        )
                        Text("正在思考回答…", color = palette.ink3, fontSize = 12.sp)
                    }
                }
                else -> {
                    ClickableBlockMarkdownText(
                        markdown = message.answerMarkdown,
                        onBlockJump = onJumpToBlock,
                    )
                    if (!message.isStreaming && message.answerMarkdown.isNotBlank()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            SingleLinePill(
                                text = "复制",
                                containerColor = palette.surfaceSubtle,
                                contentColor = palette.ink2,
                                borderColor = palette.line,
                                onClick = onCopy,
                            )
                            SingleLinePill(
                                text = "存为笔记",
                                containerColor = palette.surfaceSubtle,
                                contentColor = palette.ink2,
                                borderColor = palette.line,
                                onClick = onSaveNote,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun CompanionQaInputBar(
    state: CompanionUiState,
    activeToolLabel: String?,
    onSubmit: (String) -> Unit,
    onStop: () -> Unit,
    onClearContext: () -> Unit,
) {
    val palette = BanReadTheme.palette
    var inputText by remember { mutableStateOf("") }
    val isStreaming = state.qaMessages.any { it.isStreaming }
    val attachedLabel = state.attachedContextLabel
        ?.takeIf { !state.attachedContextDismissed && it.isNotBlank() }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = palette.surface,
        shadowElevation = 0.dp,
    ) {
        Column(modifier = Modifier.navigationBarsPadding()) {
            HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
            if (attachedLabel != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.surfaceSubtle)
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Surface(
                        color = palette.paper,
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, palette.line),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 32.dp)
                            .clickable(onClick = onClearContext),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "附带：$attachedLabel",
                                color = palette.indigo,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "×",
                                color = palette.ink3,
                                fontSize = 11.sp,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 20.dp, minHeight = 20.dp)
                                    .wrapContentSize(Alignment.Center),
                            )
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = "按章隔离",
                        color = palette.ink3,
                        fontSize = 11.5.sp,
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 44.dp),
                    color = palette.paper,
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, palette.line),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 44.dp)
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (inputText.isEmpty()) {
                            Text(
                                text = CompanionArtifactFormatter.dynamicQaPlaceholder(
                                    state.scopeChoice,
                                    activeToolLabel,
                                ),
                                color = palette.ink3,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        BasicTextField(
                            value = inputText,
                            onValueChange = { inputText = it },
                            singleLine = true,
                            textStyle = TextStyle(color = palette.ink, fontSize = 12.5.sp),
                            cursorBrush = SolidColor(palette.cinnabar),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("companion_qa_input"),
                        )
                    }
                }
                val canSend = inputText.isNotBlank()
                if (isStreaming) {
                    Surface(
                        modifier = Modifier
                            .height(44.dp)
                            .clickable(onClick = onStop),
                        color = palette.danger,
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 14.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "停止",
                                color = palette.onDanger,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                } else {
                    Surface(
                        modifier = Modifier
                            .size(44.dp)
                            .testTag("companion_qa_send")
                            .clickable(enabled = canSend) {
                                val q = inputText.trim()
                                if (q.isNotEmpty()) {
                                    inputText = ""
                                    onSubmit(q)
                                }
                            },
                        color = if (canSend) palette.ink else palette.surfaceSubtle,
                        shape = CircleShape,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = "↑",
                                color = if (canSend) palette.surface else palette.ink3,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
        }
    }
}
