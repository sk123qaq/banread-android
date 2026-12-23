package app.banread.app.ui.settings

import android.graphics.Typeface
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.banread.app.ui.components.BanReadCenteredLazyColumn
import app.banread.app.ui.components.BanReadIcons
import app.banread.app.ui.components.BanReadSurfaceCard
import app.banread.app.ui.components.CompactActionButton
import app.banread.app.ui.components.IconAdd
import app.banread.app.ui.components.SingleLinePill
import app.banread.app.ui.components.SmallIconPillButton
import app.banread.app.ui.theme.BanReadTheme
import app.banread.model.ByteSizeFormatter
import app.banread.reader.RegisteredFont
import java.io.File

internal data class SystemFontOption(
    val fontFamily: String,
    val title: String,
    val subtitle: String,
)

internal val SYSTEM_FONT_OPTIONS: List<SystemFontOption> = listOf(
    SystemFontOption("", "系统默认", "跟随系统与阅读主题渲染"),
    SystemFontOption("Noto Serif CJK SC", "系统宋体", "适合文学、历史与长篇精读"),
    SystemFontOption("Noto Sans CJK SC", "系统黑体", "适合教材、文档与快速浏览"),
)

@Composable
internal fun FontsManagementPage(
    defaultFontFamily: String,
    customFonts: List<RegisteredFont>,
    feedback: FontFeedbackBanner?,
    contentPadding: PaddingValues,
    onSelectFont: (fontFamily: String, displayName: String) -> Unit,
    onImportFont: () -> Unit,
    onDeleteFont: (String) -> Unit,
    onDismissFeedback: () -> Unit,
) {
    val palette = BanReadTheme.palette
    var pendingDeleteFont by remember { mutableStateOf<RegisteredFont?>(null) }

    val selectedCustom = remember(defaultFontFamily, customFonts) {
        customFonts.firstOrNull {
            it.displayName == defaultFontFamily ||
                it.fontId == defaultFontFamily ||
                it.filePath == defaultFontFamily
        }
    }
    val previewFontFamily: FontFamily = remember(defaultFontFamily, selectedCustom?.filePath) {
        val customPath = selectedCustom?.filePath.orEmpty()
        if (customPath.isNotBlank() && File(customPath).isFile) {
            runCatching { FontFamily(Typeface.createFromFile(customPath)) }.getOrDefault(FontFamily.Serif)
        } else {
            when (defaultFontFamily) {
                "Noto Serif CJK SC" -> FontFamily.Serif
                "Noto Sans CJK SC" -> FontFamily.SansSerif
                else -> FontFamily.Default
            }
        }
    }
    val activeLabel = SYSTEM_FONT_OPTIONS.firstOrNull { it.fontFamily == defaultFontFamily }?.title
        ?: selectedCustom?.displayName
        ?: "系统默认"

    BanReadCenteredLazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding)
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "font_preview") {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = palette.paperReading,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(palette.borderWidth, palette.line),
                shadowElevation = palette.cardElevation,
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "实时排版字样预览",
                            color = palette.ink3,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        SingleLinePill(
                            text = activeLabel,
                            containerColor = palette.cinnabarSoft,
                            contentColor = palette.cinnabar,
                            borderColor = palette.cinnabar,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "春江潮水连海平，海上明月共潮生。文字承载思绪，慢读自有回甘。",
                        color = palette.ink,
                        fontFamily = previewFontFamily,
                        fontSize = 16.sp,
                        lineHeight = 25.sp,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Good typography preserves calm attention across long chapters and bilingual notes.",
                        color = palette.ink2,
                        fontFamily = previewFontFamily,
                        fontSize = 13.5.sp,
                        lineHeight = 20.sp,
                    )
                }
            }
        }

        if (feedback != null) {
            item(key = "font_feedback") {
                val (fg, bg) = when (feedback.tone) {
                    FeedbackTone.SUCCESS -> palette.pine to palette.pineSoft
                    FeedbackTone.WARNING -> palette.amber to palette.amberSoft
                    FeedbackTone.ERROR -> palette.danger to palette.danger.copy(alpha = 0.08f)
                }
                Surface(
                    color = bg,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(palette.borderWidth, fg),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = feedback.message,
                            color = fg,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                        )
                        IconButton(
                            onClick = onDismissFeedback,
                            modifier = Modifier.sizeIn(minWidth = 36.dp, minHeight = 36.dp),
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = "关闭提示", tint = fg, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }

        item(key = "system_fonts_header") {
            Text(
                text = "系统内置字族",
                color = palette.ink3,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        item(key = "system_fonts_card") {
            BanReadSurfaceCard(padding = PaddingValues(0.dp)) {
                SYSTEM_FONT_OPTIONS.forEachIndexed { idx, opt ->
                    if (idx > 0) {
                        HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
                    }
                    val selected = defaultFontFamily == opt.fontFamily
                    val optFontFamily = when (opt.fontFamily) {
                        "Noto Serif CJK SC" -> FontFamily.Serif
                        "Noto Sans CJK SC" -> FontFamily.SansSerif
                        else -> FontFamily.Default
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectFont(opt.fontFamily, opt.title) }
                            .padding(horizontal = 14.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = opt.title,
                            color = palette.ink,
                            fontFamily = optFontFamily,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f).padding(end = 10.dp),
                        )
                        if (selected) {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = "已选中",
                                tint = palette.cinnabar,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }

        item(key = "custom_fonts_header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "已导入自定义字体（${customFonts.size}）",
                    color = palette.ink3,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                SmallIconPillButton(
                    label = "导入 .ttf/.otf/.ttc",
                    icon = IconAdd,
                    onClick = onImportFont,
                )
            }
        }

        if (customFonts.isEmpty()) {
            item(key = "custom_fonts_empty") {
                BanReadSurfaceCard(padding = PaddingValues(16.dp)) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("尚未导入自定义字体", color = palette.ink, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(".ttf", ".otf", ".ttc").forEach { ext ->
                                SingleLinePill(text = ext)
                            }
                        }
                        CompactActionButton(
                            label = "+ 选择字体文件",
                            primary = true,
                            onClick = onImportFont,
                        )
                    }
                }
            }
        } else {
            items(customFonts, key = { it.fontId }) { font ->
                val isSelected = defaultFontFamily == font.displayName ||
                    defaultFontFamily == font.fontId ||
                    defaultFontFamily == font.filePath
                BanReadSurfaceCard(highlighted = isSelected, padding = PaddingValues(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clickable { onSelectFont(font.displayName, font.displayName) }
                                .padding(end = 8.dp),
                        ) {
                            Text(
                                text = font.displayName,
                                color = palette.ink,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val meta = buildList {
                                if (font.fileSizeBytes > 0L) add(ByteSizeFormatter.formatCompact(font.fileSizeBytes))
                                if (font.sha256.isNotBlank()) add("SHA-256 ${font.sha256.take(8)}")
                            }.joinToString(" · ")
                            if (meta.isNotEmpty()) {
                                Text(meta, color = palette.ink3, fontSize = 11.5.sp)
                            }
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SingleLinePill(
                                text = if (isSelected) "使用中" else "选用",
                                containerColor = if (isSelected) palette.selectedContainer else palette.surfaceSubtle,
                                contentColor = if (isSelected) palette.selectedContent else palette.ink2,
                                borderColor = if (isSelected) palette.cinnabar else palette.line,
                                onClick = { onSelectFont(font.displayName, font.displayName) },
                            )
                            IconButton(
                                onClick = { pendingDeleteFont = font },
                                modifier = Modifier.sizeIn(minWidth = 44.dp, minHeight = 44.dp),
                            ) {
                                Icon(
                                    imageVector = BanReadIcons.Trash,
                                    contentDescription = "删除字体 ${font.displayName}",
                                    tint = palette.danger,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    pendingDeleteFont?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteFont = null },
            containerColor = palette.surface,
            titleContentColor = palette.ink,
            textContentColor = palette.ink2,
            title = { Text("删除自定义字体") },
            text = {
                Text("确定移除字体「${target.displayName}」？若当前正文正在使用该字体，将自动安全回退为「系统默认」。")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeleteFont = null
                        onDeleteFont(target.fontId)
                    },
                ) {
                    Text("确认删除", color = palette.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteFont = null }) {
                    Text("取消")
                }
            },
        )
    }
}
