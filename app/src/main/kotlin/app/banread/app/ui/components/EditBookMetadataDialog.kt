package app.banread.app.ui.components

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import app.banread.app.ui.theme.BanReadTheme
import app.banread.app.ui.theme.parseHexColorOrFallback
import app.banread.model.CoverDisplayMode
import app.banread.model.WorkSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

val BookClothPaletteColors = listOf("#2C4056", "#7A2E22", "#2F6A52", "#5B3D5C", "#87500E")

internal fun resolveClothPreviewInks(bg: Color): Pair<Color, Color> {
    val darkInk = Color(0xFF0B0E14)
    val bgLum = bg.luminance()
    fun contrast(fg: Color): Float {
        val fgLum = fg.luminance()
        val lighter = maxOf(fgLum, bgLum)
        val darker = minOf(fgLum, bgLum)
        return (lighter + 0.05f) / (darker + 0.05f)
    }
    val primaryInk = if (contrast(darkInk) >= contrast(Color.White)) darkInk else Color.White
    val secondaryInk = primaryInk.copy(alpha = 0.92f)
    return primaryInk to secondaryInk
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EditBookMetadataDialog(
    work: WorkSummary,
    isSaving: Boolean = false,
    onDismiss: () -> Unit,
    onSave: (
        title: String,
        author: String,
        clothColor: String?,
        coverSourceUri: String?,
        clearCover: Boolean,
    ) -> Unit,
) {
    val palette = BanReadTheme.palette
    val context = LocalContext.current
    var title by rememberSaveable(work.workId) { mutableStateOf(work.title) }
    var author by rememberSaveable(work.workId) { mutableStateOf(work.author) }
    var clothColor by rememberSaveable(work.workId) { mutableStateOf(work.clothColor) }
    var pickedCoverUri by rememberSaveable(work.workId) { mutableStateOf<String?>(null) }
    var useClothSpine by rememberSaveable(work.workId) { mutableStateOf(work.coverRel == null) }
    var validationError by rememberSaveable(work.workId) { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            pickedCoverUri = uri.toString()
            useClothSpine = false
        }
    }

    var previewBitmap by remember(work.workId) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    LaunchedEffect(pickedCoverUri, useClothSpine) {
        previewBitmap = if (useClothSpine || pickedCoverUri == null) {
            null
        } else {
            withContext(Dispatchers.IO) {
                try {
                    val bytes = context.contentResolver.openInputStream(Uri.parse(pickedCoverUri))?.use { stream ->
                        readBoundedCoverBytes(stream, MAX_PREVIEW_COVER_BYTES)
                    } ?: return@withContext null
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    var sample = 1
                    while (bounds.outWidth / sample > 512 || bounds.outHeight / sample > 512) {
                        sample *= 2
                    }
                    val options = BitmapFactory.Options().apply { inSampleSize = sample }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    null
                }
            }
        }
    }

    val previewBg = if (useClothSpine || previewBitmap == null) {
        if (clothColor.isNotBlank()) parseHexColorOrFallback(clothColor) else palette.paperDeep
    } else {
        palette.paperDeep
    }

    Dialog(onDismissRequest = { if (!isSaving) onDismiss() }) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = palette.paper,
            tonalElevation = 0.dp,
        ) {
            Column(
                modifier = Modifier
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
            ) {
                Text(
                    text = "编辑书籍信息",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.ink,
                )
                Spacer(Modifier.height(14.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Box(
                        modifier = Modifier
                            .width(92.dp)
                            .aspectRatio(2f / 3f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(previewBg)
                            .border(1.dp, palette.line, RoundedCornerShape(8.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (previewBitmap != null) {
                            Image(
                                bitmap = previewBitmap!!,
                                contentDescription = "封面预览",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else if (work.coverRel != null && !work.coverFilePath.isNullOrBlank() && !useClothSpine) {
                            BookCoverPreviewFromFile(
                                filePath = work.coverFilePath!!,
                                contentDescription = "封面预览",
                                contentScale = ContentScale.Crop,
                                coverDisplayMode = work.coverDisplayMode,
                            )
                        } else {
                            Column(
                                modifier = Modifier.padding(8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                val (primaryInk, secondaryInk) = resolveClothPreviewInks(previewBg)
                                Text(
                                    text = title.ifBlank { "未命名" },
                                    fontSize = 11.sp,
                                    color = primaryInk,
                                    maxLines = 3,
                                )
                                Text(
                                    text = author.ifBlank { " " },
                                    fontSize = 11.sp,
                                    color = secondaryInk,
                                    maxLines = 2,
                                )
                            }
                        }
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        OutlinedTextField(
                            value = title,
                            onValueChange = {
                                title = it
                                validationError = null
                            },
                            label = { Text("书名") },
                            singleLine = true,
                            enabled = !isSaving,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = author,
                            onValueChange = { author = it },
                            label = { Text("作者") },
                            singleLine = true,
                            enabled = !isSaving,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))
                Text(
                    text = "封面展示",
                    fontSize = 12.sp,
                    color = palette.ink2,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CompactActionButton(
                        label = if (pickedCoverUri != null) "重新选图" else "选择封面图片",
                        enabled = !isSaving,
                        onClick = { picker.launch(arrayOf("image/*")) },
                    )
                    CompactActionButton(
                        label = "使用布面书脊",
                        primary = useClothSpine,
                        enabled = !isSaving,
                        onClick = {
                            pickedCoverUri = null
                            useClothSpine = true
                        },
                    )
                }

                Spacer(Modifier.height(12.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    BookClothPaletteColors.forEach { hex ->
                        val isChosen = normalizeHex(clothColor) == normalizeHex(hex)
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(parseHexColorOrFallback(hex))
                                .border(
                                    width = if (isChosen) 2.dp else 1.dp,
                                    color = if (isChosen) palette.cinnabar else palette.line,
                                    shape = CircleShape,
                                )
                                .clickable(enabled = !isSaving) {
                                    clothColor = hex
                                    useClothSpine = true
                                    pickedCoverUri = null
                                }
                                .semantics {
                                    contentDescription = "布面底色 $hex" +
                                        if (isChosen) "，已选中" else ""
                                    role = Role.RadioButton
                                    selected = isChosen
                                },
                        )
                    }
                }

                if (validationError != null) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = validationError!!,
                        fontSize = 12.sp,
                        color = palette.danger,
                    )
                }

                Spacer(Modifier.height(18.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    CompactActionButton(label = "取消", enabled = !isSaving, onClick = onDismiss)
                    Spacer(Modifier.width(10.dp))
                    CompactActionButton(
                        label = if (isSaving) "保存中…" else "保存修改",
                        primary = true,
                        enabled = !isSaving,
                        onClick = {
                            val trimmedTitle = title.trim()
                            if (trimmedTitle.isEmpty()) {
                                validationError = "书名不能为空"
                                return@CompactActionButton
                            }
                            onSave(
                                trimmedTitle,
                                author.trim(),
                                clothColor,
                                pickedCoverUri,
                                useClothSpine && pickedCoverUri == null,
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun BookCoverPreviewFromFile(
    filePath: String,
    contentDescription: String,
    contentScale: ContentScale,
    coverDisplayMode: CoverDisplayMode,
) {
    var loadedBitmap by remember(filePath) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    LaunchedEffect(filePath) {
        loadedBitmap = withContext(Dispatchers.IO) {
            try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(filePath, bounds)
                var sample = 1
                val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
                while (maxSide / sample > 512) {
                    sample *= 2
                }
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                BitmapFactory.decodeFile(filePath, opts)?.asImageBitmap()
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                null
            }
        }
    }
    val image = loadedBitmap
    if (image != null) {
        Image(
            bitmap = image,
            contentDescription = contentDescription,
            contentScale = contentScale,
            modifier = Modifier.fillMaxSize(),
        )
    } else {
        val palette = BanReadTheme.palette
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(if (coverDisplayMode == CoverDisplayMode.CLOTH_FALLBACK) palette.paperDeep else palette.paperReading),
        )
    }
}

private const val MAX_PREVIEW_COVER_BYTES: Long = 10L * 1024L * 1024L

private fun readBoundedCoverBytes(stream: java.io.InputStream, maxBytes: Long): ByteArray? {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(16 * 1024)
    var total = 0L
    while (true) {
        val read = stream.read(buf)
        if (read < 0) break
        total += read.toLong()
        if (total > maxBytes) return null
        out.write(buf, 0, read)
    }
    return out.toByteArray()
}

private fun normalizeHex(value: String?): String = value?.trim()?.uppercase().orEmpty()
