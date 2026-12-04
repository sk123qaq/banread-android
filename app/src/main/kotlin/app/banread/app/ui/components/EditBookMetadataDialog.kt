package app.banread.app.ui.components

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.asImageBitmap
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
import app.banread.model.CoverDisplayMode
import app.banread.model.WorkSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

val BookClothPaletteColors = listOf("#2C4056", "#7A2E22", "#2F6A52", "#5B3D5C", "#87500E")

@OptIn(ExperimentalMaterial3Api::class)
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
    var title by remember(work.workId) { mutableStateOf(work.title) }
    var author by remember(work.workId) { mutableStateOf(work.author) }
    var clothColor by remember(work.workId) { mutableStateOf(work.clothColor) }
    var pickedCoverUri by remember(work.workId) { mutableStateOf<String?>(null) }
    var useClothSpine by remember(work.workId) { mutableStateOf(work.coverRel == null) }
    var validationError by remember(work.workId) { mutableStateOf<String?>(null) }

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
                runCatching {
                    context.contentResolver.openInputStream(Uri.parse(pickedCoverUri))
                        ?.use { BitmapFactory.decodeStream(it) }
                }.getOrNull()?.asImageBitmap()
            }
        }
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
                            .background(clothColor?.let(::parseHexColorOrFallback) ?: palette.paperDeep)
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
                                Text(
                                    text = title.ifBlank { "未命名" },
                                    fontSize = 11.sp,
                                    color = palette.onAccent,
                                    maxLines = 3,
                                )
                                Text(
                                    text = author.ifBlank { " " },
                                    fontSize = 9.sp,
                                    color = palette.onAccent.copy(alpha = 0.75f),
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
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = author,
                            onValueChange = { author = it },
                            label = { Text("作者") },
                            singleLine = true,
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
                        onClick = { picker.launch(arrayOf("image/*")) },
                    )
                    CompactActionButton(
                        label = "使用布面书脊",
                        primary = useClothSpine,
                        onClick = {
                            pickedCoverUri = null
                            useClothSpine = true
                        },
                    )
                }

                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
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
                                .clickable {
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
                    CompactActionButton(label = "取消", onClick = onDismiss)
                    Spacer(Modifier.width(10.dp))
                    CompactActionButton(
                        label = if (isSaving) "保存中…" else "保存修改",
                        primary = true,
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
            runCatching {
                BitmapFactory.decodeFile(filePath)?.asImageBitmap()
            }.getOrNull()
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

fun parseHexColorOrFallback(value: String?): Color {
    val raw = value?.trim().orEmpty()
    if (!raw.matches(Regex("^#[0-9A-Fa-f]{6}$"))) return Color(0xFF2C4056)
    val rgb = raw.substring(1).toLong(16)
    return Color(0xFF000000 or rgb)
}

private fun normalizeHex(value: String?): String = value?.trim()?.uppercase().orEmpty()
