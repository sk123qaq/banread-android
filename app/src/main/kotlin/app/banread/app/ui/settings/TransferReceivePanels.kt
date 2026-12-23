package app.banread.app.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.banread.app.ui.components.CompactActionButton
import app.banread.app.ui.components.banReadSwitchColors
import app.banread.app.ui.theme.BanReadTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun ManualReceiveOverlay(
    state: ShareReceiveDialogState,
    onUpdateInput: (String?, String?) -> Unit,
    onPickFile: () -> Unit,
    onParse: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = BanReadTheme.palette
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = palette.paper,
        shape = RoundedCornerShape(topStart = palette.shapeLg, topEnd = palette.shapeLg),
        border = if (palette.isEink) BorderStroke(1.dp, palette.lineStrong) else null,
        shadowElevation = palette.sheetElevation,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("粘贴链接或选择离线包", color = palette.ink, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.sizeIn(minWidth = 44.dp, minHeight = 44.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "关闭",
                        tint = palette.ink3,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            OutlinedTextField(
                value = state.linkOrUriInput,
                onValueChange = { onUpdateInput(it, null) },
                label = { Text("分享链接") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.lanCodeInput,
                onValueChange = { onUpdateInput(null, it) },
                label = { Text("6 位配对码（局域网可选）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CompactActionButton(label = "选离线包", onClick = onPickFile, modifier = Modifier.weight(1f))
                CompactActionButton(
                    label = if (state.isParsing) "解析中…" else "解析连接",
                    primary = true,
                    enabled = !state.isParsing,
                    onClick = onParse,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
internal fun ScanImportConfirmCard(
    preview: app.banread.sync.SharePreview,
    importProgress: Boolean,
    isImporting: Boolean,
    onToggleImportProgress: (Boolean) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = BanReadTheme.palette
    val m = preview.manifest
    val bookSizeText = formatShareSizeText(m.bookSizeBytes)
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = palette.surface,
        shape = RoundedCornerShape(palette.shapeLg),
        border = BorderStroke(1.dp, palette.pine),
        shadowElevation = palette.sheetElevation,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "《${m.title}》",
                    color = palette.ink,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.5.sp,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.sizeIn(minWidth = 44.dp, minHeight = 44.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "关闭",
                        tint = palette.ink3,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            Text(
                text = if (preview.matchedLocalWorkId != null) {
                    "✓ 本地已有同书，自动跳过原书${bookSizeText?.let { "（$it）" }.orEmpty()}，仅合并资料"
                } else {
                    "＋ 本地无此书，将导入新书${bookSizeText?.let { "（$it）" }.orEmpty()}与伴读资料"
                },
                color = palette.pine,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "导图 ${m.mapCount} · 批注 ${m.noteCount} · 问答 ${m.qaCount}",
                color = palette.ink3,
                fontSize = 11.5.sp,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = "同步导入阅读进度",
                        color = palette.ink,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = if (m.includeProgress) "来源包含阅读位置，仅当来源较新或本机未读时合并更新" else "发送方未携带阅读进度（开启后若含进度将一并导入）",
                        color = palette.ink3,
                        fontSize = 11.sp,
                    )
                }
                Switch(
                    checked = importProgress,
                    onCheckedChange = onToggleImportProgress,
                    colors = banReadSwitchColors(),
                )
            }
            CompactActionButton(
                label = if (isImporting) "导入中…" else "确认导入",
                primary = true,
                enabled = !isImporting,
                onClick = onConfirm,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

internal fun copyShareText(context: Context, text: String, onNotify: (String) -> Unit) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    cm?.setPrimaryClip(ClipData.newPlainText("banread_share", text))
    onNotify("已复制分享链接")
}

internal fun shareTextViaSystem(context: Context, text: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(Intent.createChooser(intent, "分享伴读链接"))
}

internal suspend fun decodeQrFromAlbumUri(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
    runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val opts = BitmapFactory.Options().apply { inSampleSize = albumQrSampleSize(bounds) }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, opts)?.let { bmp ->
                try {
                    QrCodeGenerator.decodeFromBitmap(bmp)
                } finally {
                    bmp.recycle()
                }
            }
        }
    }.getOrNull()
}

/** 相册原图可能非常大：按最长边 ≤ 1024px 降采样解码，避免主线程卡顿与 OOM。 */
private fun albumQrSampleSize(opts: BitmapFactory.Options, maxDim: Int = 1024): Int {
    val largest = maxOf(opts.outWidth, opts.outHeight)
    if (largest <= maxDim) return 1
    var sample = 1
    while (largest / (sample * 2) >= maxDim) sample *= 2
    return sample
}
