package app.banread.app.ui.companion

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import app.banread.app.reader.VizHostController
import app.banread.app.ui.components.CompactActionButton
import app.banread.app.ui.theme.BanReadTheme
import app.banread.model.AuditedArtifact
import app.banread.model.ReaderTheme
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal suspend fun exportActiveArtifact(
    context: Context,
    vizHostController: VizHostController,
    artifact: AuditedArtifact?,
    theme: ReaderTheme,
): Boolean {
    if (artifact == null) return false
    val dir = File(context.cacheDir, "share_exports").apply { mkdirs() }
    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
    val file: File
    val mimeType: String
    when (artifact) {
        is AuditedArtifact.StructuredDiagram, is AuditedArtifact.FallbackList -> {
            val bytes = withContext(Dispatchers.IO) {
                runCatching { vizHostController.captureDiagramPng(theme) }.getOrNull()
            } ?: return false
            file = File(dir, "companion_$stamp.png")
            withContext(Dispatchers.IO) { file.writeBytes(bytes) }
            mimeType = "image/png"
        }
        is AuditedArtifact.ExtensionDossier,
        is AuditedArtifact.MarkdownReadCard,
        is AuditedArtifact.CompanionGuide,
        -> {
            file = File(dir, "companion_$stamp.md")
            val markdown = CompanionArtifactFormatter.formatArtifactAsMarkdown(artifact)
            withContext(Dispatchers.IO) { file.writeText(markdown) }
            mimeType = "text/markdown"
        }
    }
    val uri = runCatching {
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }.getOrNull() ?: return false
    val shareIntent = Intent(Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri(file.name, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val chooser = Intent.createChooser(shareIntent, "导出伴读产物")
    chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return runCatching { context.startActivity(chooser) }.isSuccess
}

internal fun copyToClipboard(context: Context, text: String) {
    val manager = context.getSystemService(ClipboardManager::class.java) ?: return
    manager.setPrimaryClip(ClipData.newPlainText("伴读回答", text))
}

@Composable
fun FullscreenVizDialog(
    title: String,
    vizHostController: VizHostController,
    onDismiss: () -> Unit,
) {
    val palette = BanReadTheme.palette
    DisposableEffect(vizHostController) {
        vizHostController.setFullscreenMode(true)
        onDispose {
            vizHostController.setFullscreenMode(false)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = palette.paper,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.surface)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = title,
                        color = palette.ink,
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    CompactActionButton(label = "退出全屏", onClick = onDismiss)
                }
                HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
                AndroidView(
                    modifier = Modifier
                        .fillMaxSize()
                        .weight(1f),
                    factory = { ctx ->
                        FrameLayout(ctx).apply {
                            val wv = vizHostController.acquireWebView(ctx)
                            addView(
                                wv,
                                ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                ),
                            )
                        }
                    },
                    onRelease = { container ->
                        if (container.childCount > 0) {
                            vizHostController.detachWebView()
                        }
                    },
                )
            }
        }
    }
}
