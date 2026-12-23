package app.banread.app.ui.pdf

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.banread.app.ui.components.BanReadIcons
import app.banread.app.ui.components.SingleLinePill
import app.banread.app.ui.theme.BanReadPalettes
import app.banread.app.ui.theme.BanReadTheme
import app.banread.model.ReaderTheme
import kotlin.math.max

@Composable
internal fun PdfRenderErrorCard(
    message: String,
    onRetry: () -> Unit,
    onBack: () -> Unit,
) {
    val palette = BanReadTheme.palette
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Surface(
            color = palette.surface,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(palette.borderWidth, palette.lineStrong),
            shadowElevation = 0.dp,
            modifier = Modifier.padding(28.dp),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "PDF 页面渲染失败",
                    color = palette.danger,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = message,
                    color = palette.ink2,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                )
                Button(
                    onClick = onRetry,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.cinnabar,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                ) {
                    Text("重试渲染")
                }
                TextButton(onClick = onBack) {
                    Text("返回详情", color = palette.ink2)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PdfPageJumpDialog(
    pageCount: Int,
    currentPage: Int,
    onConfirm: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = BanReadTheme.palette
    var input by remember { mutableStateOf((currentPage + 1).toString()) }
    val target = input.toIntOrNull()
    val valid = target != null && pageCount > 0 && target in 1..pageCount
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surface,
        title = {
            Text(
                text = "跳转到指定页",
                color = palette.ink,
                style = MaterialTheme.typography.titleMedium,
            )
        },
        text = {
            Column(
                modifier = Modifier.imePadding(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { value -> input = value.filter { it.isDigit() }.take(6) },
                    label = { Text("页码") },
                    singleLine = true,
                    isError = input.isNotEmpty() && !valid,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = "可输入范围：1..${max(1, pageCount)}",
                    color = palette.ink2,
                    fontSize = 11.5.sp,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { if (valid) onConfirm(target) },
                enabled = valid,
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.cinnabar,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            ) {
                Text("跳转")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = palette.ink2)
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PdfThemeSheet(
    currentTheme: ReaderTheme,
    onSelect: (ReaderTheme) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = BanReadTheme.palette
    val themes = listOf(
        ReaderTheme.PAPER_LIGHT,
        ReaderTheme.SEPIA_WARM,
        ReaderTheme.INK_WASH,
        ReaderTheme.MINERAL_LANDSCAPE,
        ReaderTheme.SLATE_NIGHT,
        ReaderTheme.INDIGO_NIGHT,
        ReaderTheme.AMOLED_BLACK,
        ReaderTheme.EINK_HIGH_CONTRAST,
    )
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = palette.paper,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "阅读主题",
                color = palette.ink,
                style = MaterialTheme.typography.titleMedium,
            )
            themes.forEach { theme ->
                val spec = BanReadPalettes.forTheme(theme)
                val selected = theme == currentTheme
                Surface(
                    color = if (selected) palette.surfaceSubtle else palette.surface,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(
                        if (selected) 1.5.dp else palette.borderWidth,
                        if (selected) palette.cinnabar else palette.line,
                    ),
                    shadowElevation = 0.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .clickable { onSelect(theme) },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .background(spec.paperReading, RoundedCornerShape(6.dp))
                                .border(1.dp, spec.lineStrong, RoundedCornerShape(6.dp)),
                        )
                        Text(
                            text = spec.labelZh,
                            color = palette.ink,
                            fontSize = 13.sp,
                            modifier = Modifier.weight(1f),
                        )
                        if (selected) {
                            Text("当前", color = palette.cinnabar, fontSize = 11.5.sp)
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ScannedCropPromptDialog(
    pageIndex: Int,
    onSubmit: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = BanReadTheme.palette
    var question by remember { mutableStateOf("请识别并解释框选区域中的核心内容与公式推导") }
    val quickPrompts = listOf(
        "识别并转写这段文字",
        "解释框选图表的证明/原理",
        "翻译为通顺中文并标注术语",
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surface,
        title = {
            Text(
                text = "第 ${pageIndex + 1} 页框选图问 (VLM)",
                color = palette.ink,
                style = MaterialTheme.typography.titleMedium,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    quickPrompts.forEach { preset ->
                        SingleLinePill(
                            text = preset,
                            containerColor = palette.surfaceSubtle,
                            contentColor = palette.ink,
                            borderColor = palette.lineStrong,
                            onClick = { question = preset },
                        )
                    }
                }
                OutlinedTextField(
                    value = question,
                    onValueChange = { question = it },
                    label = { Text("提问内容") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSubmit(question) },
                enabled = question.isNotBlank(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.cinnabar,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            ) {
                Icon(
                    imageVector = BanReadIcons.Sparkles,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text("发送图问")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("重选", color = palette.ink2)
            }
        },
    )
}
