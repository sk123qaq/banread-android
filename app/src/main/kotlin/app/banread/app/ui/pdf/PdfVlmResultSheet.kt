package app.banread.app.ui.pdf

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.banread.app.ui.components.ClickableBlockMarkdownText
import app.banread.app.ui.theme.BanReadTheme
import app.banread.model.AppFailure

private fun vlmTranscriptText(turns: List<PdfVlmMessage>, fallback: String): String {
    val completed = turns.filter { it.answer.isNotBlank() || it.thinking.isNotBlank() }
    if (completed.size <= 1) {
        return completed.firstOrNull()?.answer?.ifBlank { fallback } ?: fallback
    }
    return completed.joinToString(separator = "\n\n") { turn ->
        val answer = turn.answer.ifBlank { turn.thinking }
        "问：${turn.question}\n答：$answer"
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun PdfVlmResultSheet(
    state: PdfReaderUiState,
    viewModel: PdfReaderViewModel,
    onOpenSettingsForVision: () -> Unit,
) {
    val palette = BanReadTheme.palette
    val clipboard = LocalClipboardManager.current
    ModalBottomSheet(
        onDismissRequest = viewModel::dismissVlmResultSheet,
        containerColor = palette.paper,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "VLM 框选图问 · 第 ${state.viewportState.pageIndex + 1} 页",
                    color = palette.ink,
                    style = MaterialTheme.typography.titleMedium,
                )
                IconButton(onClick = viewModel::dismissVlmResultSheet, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = "关闭", tint = palette.ink2)
                }
            }

            state.vlmTurns.forEach { turn ->
                Surface(
                    color = palette.cinnabarSoft,
                    shape = RoundedCornerShape(10.dp),
                    shadowElevation = 0.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 32.dp),
                ) {
                    Text(
                        text = "问：${turn.question}",
                        color = palette.ink,
                        fontSize = 12.5.sp,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                    )
                }
                Surface(
                    color = palette.surface,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(palette.borderWidth, palette.line),
                    shadowElevation = 0.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    ClickableBlockMarkdownText(
                        markdown = turn.answer,
                        onBlockJump = {},
                        modifier = Modifier.padding(10.dp),
                    )
                }
            }

            if (state.isVlmStreaming) {
                Surface(
                    color = palette.cinnabarSoft,
                    shape = RoundedCornerShape(10.dp),
                    shadowElevation = 0.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 32.dp),
                ) {
                    Text(
                        text = "问：${state.activeVlmQuestion}",
                        color = palette.ink,
                        fontSize = 12.5.sp,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = palette.cinnabar,
                    )
                    Text("正在调用视觉模型解析框选区域…", color = palette.ink2, fontSize = 12.5.sp)
                }
                if (state.vlmThinkingText.isNotBlank()) {
                    Surface(
                        color = palette.surface,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(palette.borderWidth, palette.line),
                        shadowElevation = 0.dp,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(
                                text = "思考过程",
                                color = palette.ink3,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = state.vlmThinkingText,
                                color = palette.ink2,
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                            )
                        }
                    }
                }
                if (state.vlmAnswerMarkdown.isNotBlank()) {
                    Surface(
                        color = palette.surface,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(palette.borderWidth, palette.line),
                        shadowElevation = 0.dp,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        ClickableBlockMarkdownText(
                            markdown = state.vlmAnswerMarkdown,
                            onBlockJump = {},
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                }
            }

            val vlmErr = state.vlmFailure
            if (vlmErr != null) {
                Surface(
                    color = palette.dangerSoft,
                    shape = RoundedCornerShape(10.dp),
                    shadowElevation = 0.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        val isVisionMissing = vlmErr is AppFailure.ProviderAuthOrQuota &&
                            (vlmErr.message.contains("vision", ignoreCase = true) ||
                                vlmErr.message.contains("No active LLM provider", ignoreCase = true))
                        Text(
                            text = if (isVisionMissing) "尚未配置支持视觉 (Vision) 的默认模型" else "图问请求失败",
                            color = palette.danger,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.5.sp,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = if (isVisionMissing) {
                                "请在「设置中心」添加或将支持 Vision 的模型设为默认伴读模型后重试。"
                            } else {
                                userFacingVlmError(vlmErr)
                            },
                            color = palette.ink2,
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                        )
                        if (isVisionMissing) {
                            Spacer(Modifier.height(8.dp))
                            Button(
                                onClick = {
                                    viewModel.dismissVlmResultSheet()
                                    onOpenSettingsForVision()
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.cinnabar,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                ),
                            ) {
                                Text("前往设置配置 Vision 模型")
                            }
                        }
                    }
                }
            }

            if (!state.isVlmStreaming && state.vlmTurns.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Button(
                        onClick = {
                            clipboard.setText(
                                AnnotatedString(vlmTranscriptText(state.vlmTurns, state.vlmAnswerMarkdown)),
                            )
                            viewModel.notifyCopiedVlmAnswer()
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.surfaceSubtle,
                            contentColor = palette.ink,
                        ),
                    ) {
                        Text("复制")
                    }
                    Button(
                        onClick = viewModel::saveVlmAnswerAsBookNote,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.cinnabar,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    ) {
                        Text("存为本书笔记")
                    }
                }
            }

            HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = state.vlmFollowUpInput,
                    onValueChange = viewModel::updateVlmFollowUpInput,
                    label = { Text("基于该框选截图继续追问…") },
                    minLines = 1,
                    maxLines = 4,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = { viewModel.submitVlmFollowUp() },
                    enabled = state.vlmFollowUpInput.isNotBlank() && !state.isVlmStreaming,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        Icons.Filled.Send,
                        contentDescription = "发送追问",
                        tint = if (state.vlmFollowUpInput.isNotBlank() && !state.isVlmStreaming) {
                            palette.cinnabar
                        } else {
                            palette.ink3
                        },
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

private fun userFacingVlmError(error: AppFailure): String = when (error) {
    is AppFailure.ProviderAuthOrQuota -> "视觉模型鉴权失败或配额不足，请检查设置后重试。"
    is AppFailure.NetworkOrSyncConflict -> "网络异常，暂时无法完成图问。"
    is AppFailure.CapacityPreflightBlocked -> "当前模型上下文容量不足，请缩小框选区域后重试。"
    is AppFailure.DesktopConnectionRequired -> "该能力需要在桌面端运行。"
    is AppFailure.ScannedPdfNeedsOcr -> "该 PDF 为扫描版，暂无文字层。"
    is AppFailure.UnsupportedDrmOrFormat -> "文件格式不支持或已损坏。"
}
