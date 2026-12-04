package app.banread.app.ui.settings

import android.graphics.Rect
import android.view.View
import android.view.ViewTreeObserver
import androidx.compose.foundation.layout.widthIn
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import app.banread.app.ui.theme.contrastOnColor
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.window.DialogProperties
import app.banread.app.ui.components.BanReadSurfaceCard
import app.banread.app.ui.components.CompactActionButton
import app.banread.app.ui.components.SingleLinePill
import app.banread.app.ui.theme.BanReadTheme
import app.banread.model.DiscoveredModel
import app.banread.model.ProviderKind
import app.banread.model.ProviderPresetCatalog
import app.banread.model.ThinkingLevel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ByokEditorDialog(
    editor: ByokEditorState,
    onApplyPreset: (String) -> Unit,
    onKindChange: (ProviderKind) -> Unit,
    onEndpointChange: (String) -> Unit,
    onApiKeyChange: (String) -> Unit,
    onToggleKeyVisibility: () -> Unit,
    onModelIdChange: (String) -> Unit,
    onFetchModels: () -> Unit,
    onSelectDiscoveredModel: (DiscoveredModel) -> Unit,
    onThinkingLevelChange: (ThinkingLevel) -> Unit,
    onDisplayNameChange: (String) -> Unit,
    onVisionChange: (Boolean) -> Unit,
    onRemove: () -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = BanReadTheme.palette
    val dialogView = LocalView.current
    val density = LocalDensity.current
    var imeBottomDp by remember { mutableStateOf(0.dp) }

    fun updateImeInset(view: View) {
        val rootInsets = ViewCompat.getRootWindowInsets(view)
        val imeBottomPx = rootInsets?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0
        val navBottomPx = rootInsets?.getInsets(WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
        val rect = Rect()
        view.getWindowVisibleDisplayFrame(rect)
        // 对话框窗口与状态栏存在偏移，按可见区域反推窗口底部被键盘覆盖的高度。
        val bottomInsetPx = if (imeBottomPx > navBottomPx) {
            (view.rootView.height - rect.bottom + rect.top).coerceIn(0, view.rootView.height)
        } else {
            0
        }
        imeBottomDp = with(density) { bottomInsetPx.toDp() }
    }

    DisposableEffect(dialogView) {
        val layoutListener = ViewTreeObserver.OnGlobalLayoutListener { updateImeInset(dialogView) }
        dialogView.viewTreeObserver.addOnGlobalLayoutListener(layoutListener)
        dialogView.post { updateImeInset(dialogView) }
        onDispose { dialogView.viewTreeObserver.removeOnGlobalLayoutListener(layoutListener) }
    }
    val currentPreset = ProviderPresetCatalog.findById(editor.selectedPresetId)
    var showPresetPicker by remember { mutableStateOf(false) }

    val badgeText = presetBadgeCode(editor.selectedPresetId, editor.kind)
    val badgeColor = presetBadgeColor(editor.selectedPresetId, editor.kind)
    val kindLabel = when (editor.kind) {
        ProviderKind.OPENAI_COMPAT -> "OpenAI 兼容"
        ProviderKind.GEMINI -> "Gemini"
        ProviderKind.ANTHROPIC -> "Anthropic"
        ProviderKind.OLLAMA -> "Ollama"
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = true,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = if (imeBottomDp > 0.dp) imeBottomDp else 0.dp)
                .padding(horizontal = 16.dp, vertical = 20.dp),
            contentAlignment = Alignment.Center,
        ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .then(if (imeBottomDp > 0.dp) Modifier.fillMaxHeight() else Modifier),
            color = palette.paper,
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(palette.borderWidth, palette.line),
            shadowElevation = 8.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (imeBottomDp > 0.dp) Modifier.fillMaxHeight() else Modifier),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.surface)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        IconButton(onClick = onDismiss, modifier = Modifier.sizeIn(minWidth = 44.dp, minHeight = 44.dp)) {
                            Icon(Icons.Filled.Close, contentDescription = "关闭", tint = palette.ink2, modifier = Modifier.size(18.dp))
                        }
                        Text(
                            text = if (editor.isEditMode) "AI 模型" else "添加模型",
                            color = palette.ink,
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    if (editor.isEditMode) {
                        IconButton(onClick = onRemove, modifier = Modifier.sizeIn(minWidth = 44.dp, minHeight = 44.dp)) {
                            Icon(Icons.Filled.Delete, contentDescription = "移除", tint = palette.danger, modifier = Modifier.size(18.dp))
                        }
                    }
                }
                HorizontalDivider(thickness = palette.borderWidth, color = palette.line)

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (imeBottomDp > 0.dp) Modifier.weight(1f)
                            else Modifier.weight(1f, fill = false).heightIn(max = 540.dp),
                        )
                        .verticalScroll(rememberScrollState())
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    BanReadSurfaceCard(padding = PaddingValues(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(badgeColor)
                                    .clickable { showPresetPicker = !showPresetPicker },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = badgeText,
                                    color = contrastOnColor(badgeColor),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                OutlinedTextField(
                                    value = editor.displayName,
                                    onValueChange = onDisplayNameChange,
                                    placeholder = { Text("模型显示名称", fontSize = 13.sp) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "${currentPreset?.displayName ?: "自定义"} · $kindLabel ${if (showPresetPicker) "（收起）" else "（展开）"}",
                                    color = palette.cinnabar,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.clickable { showPresetPicker = !showPresetPicker },
                                )
                            }
                        }

                        if (showPresetPicker) {
                            Spacer(Modifier.height(10.dp))
                            HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
                            Spacer(Modifier.height(10.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                ProviderPresetCatalog.presets.forEach { preset ->
                                    val selected = editor.selectedPresetId == preset.id
                                    SingleLinePill(
                                        text = preset.displayName,
                                        containerColor = if (selected) palette.cinnabarSoft else palette.surfaceSubtle,
                                        contentColor = if (selected) palette.cinnabar else palette.ink,
                                        borderColor = if (selected) palette.cinnabar else palette.line,
                                        onClick = {
                                            onApplyPreset(preset.id)
                                            showPresetPicker = false
                                        },
                                        selected = selected,
                                    )
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                listOf(
                                    ProviderKind.OPENAI_COMPAT to "OpenAI",
                                    ProviderKind.GEMINI to "Gemini",
                                    ProviderKind.ANTHROPIC to "Anthropic",
                                    ProviderKind.OLLAMA to "Ollama",
                                ).forEach { (kind, label) ->
                                    val active = editor.kind == kind
                                    SingleLinePill(
                                        text = label,
                                        containerColor = if (active) palette.ink else palette.surfaceSubtle,
                                        contentColor = if (active) palette.surface else palette.ink2,
                                        borderColor = if (active) palette.ink else palette.line,
                                        onClick = { onKindChange(kind) },
                                    )
                                }
                            }
                        }
                    }

                    BanReadSurfaceCard(padding = PaddingValues(12.dp)) {
                        if (!editor.requiresApiKey && editor.apiKeyInput.isBlank) {
                            Surface(
                                color = palette.pineSoft,
                                shape = RoundedCornerShape(9.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = "本地模型免密钥",
                                    color = palette.pine,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                )
                            }
                        } else {
                            OutlinedTextField(
                                value = editor.apiKeyInput.raw,
                                onValueChange = onApiKeyChange,
                                placeholder = {
                                    Text(
                                        if (editor.isEditMode && editor.hasExistingStoredKey) "留空保留原密钥" else "sk-...",
                                        fontSize = 12.sp,
                                    )
                                },
                                leadingIcon = {
                                    Icon(Icons.Filled.Lock, contentDescription = null, tint = palette.pine, modifier = Modifier.size(15.dp))
                                },
                                trailingIcon = {
                                    TextButton(onClick = onToggleKeyVisibility) {
                                        Text(if (editor.apiKeyVisible) "隐藏" else "显示", fontSize = 11.sp)
                                    }
                                },
                                singleLine = true,
                                visualTransformation = if (editor.apiKeyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }

                        Spacer(Modifier.height(8.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = editor.modelId,
                                onValueChange = onModelIdChange,
                                placeholder = { Text("模型 ID", fontSize = 12.sp) },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            Surface(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable(enabled = !editor.isFetchingModels, onClick = onFetchModels),
                                color = palette.surfaceSubtle,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(palette.borderWidth, palette.lineStrong),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    if (editor.isFetchingModels) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = palette.cinnabar)
                                    } else {
                                        Icon(Icons.Filled.Refresh, contentDescription = "拉取模型", tint = palette.ink, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }

                        editor.fetchErrorMessage?.let { err ->
                            Spacer(Modifier.height(4.dp))
                            Text(err, color = palette.danger, fontSize = 11.sp)
                        }
                        editor.fetchStatusMessage?.let { msg ->
                            Spacer(Modifier.height(4.dp))
                            Text(msg, color = palette.pine, fontSize = 11.sp)
                        }

                        val candidateModels: List<DiscoveredModel> = remember(editor.discoveredModels, editor.modelFilterQuery, currentPreset) {
                            if (editor.discoveredModels.isNotEmpty()) {
                                editor.filteredDiscoveredModels.take(12)
                            } else {
                                currentPreset?.suggestedModels.orEmpty().map { hint ->
                                    DiscoveredModel(
                                        id = hint.modelId,
                                        displayName = hint.displayName,
                                        supportsVision = hint.supportsVision,
                                    )
                                }
                            }
                        }
                        if (candidateModels.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                candidateModels.forEach { model ->
                                    val picked = editor.modelId == model.id
                                    val shortLabel = model.id.substringAfterLast('/')
                                    SingleLinePill(
                                        text = if (model.supportsVision) "$shortLabel 👁" else shortLabel,
                                        containerColor = if (picked) palette.cinnabarSoft else palette.surfaceSubtle,
                                        contentColor = if (picked) palette.cinnabar else palette.ink2,
                                        borderColor = if (picked) palette.cinnabar else palette.line,
                                        onClick = { onSelectDiscoveredModel(model) },
                                    )
                                }
                                val hiddenCount = editor.filteredDiscoveredModels.size - candidateModels.size
                                if (hiddenCount > 0) {
                                    SingleLinePill(
                                        text = "+$hiddenCount 个：在上方 ID 框输入关键字筛选",
                                        containerColor = palette.surfaceSubtle,
                                        contentColor = palette.ink3,
                                        borderColor = palette.line,
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = editor.endpoint,
                            onValueChange = onEndpointChange,
                            label = { Text("URL") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    BanReadSurfaceCard(padding = PaddingValues(0.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("思考", color = palette.ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                ThinkingLevel.entries.forEach { level ->
                                    val selected = editor.thinkingLevel == level
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(7.dp))
                                            .background(if (selected) palette.cinnabar else palette.surfaceSubtle)
                                            .clickable { onThinkingLevelChange(level) }
                                            .padding(horizontal = 8.dp, vertical = 5.dp),
                                    ) {
                                        Text(
                                            text = level.labelZh,
                                            color = if (selected) palette.onAccent else palette.ink2,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }
                        }
                        HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("👁 识图能力", color = palette.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Switch(
                                checked = editor.supportsVision,
                                onCheckedChange = onVisionChange,
                            )
                        }
                    }

                    editor.validationError?.let { err ->
                        Text(err, color = palette.danger, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }

                HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.surface)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CompactActionButton(
                        label = "取消",
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                    )
                    CompactActionButton(
                        label = if (editor.isSaving) "保存中…" else "保存",
                        primary = true,
                        enabled = !editor.isSaving,
                        onClick = onSave,
                        modifier = Modifier.weight(1.6f),
                    )
                }
            }
        }
        }
    }
}

private fun presetBadgeCode(presetId: String, kind: ProviderKind): String = when (presetId) {
    "opencode" -> "OC"
    "openrouter" -> "OR"
    "siliconflow" -> "SF"
    "deepseek" -> "DS"
    "openai" -> "OA"
    "gemini" -> "GM"
    "anthropic" -> "CL"
    "ollama" -> "OL"
    else -> when (kind) {
        ProviderKind.GEMINI -> "GM"
        ProviderKind.ANTHROPIC -> "CL"
        ProviderKind.OLLAMA -> "OL"
        ProviderKind.OPENAI_COMPAT -> "AI"
    }
}

private fun presetBadgeColor(presetId: String, kind: ProviderKind): Color = when (presetId) {
    "opencode" -> Color(0xFF2C4056)
    "openrouter" -> Color(0xFF5B4B8A)
    "siliconflow" -> Color(0xFF3B6E8C)
    "deepseek" -> Color(0xFF2E5AAC)
    "openai" -> Color(0xFF2F6A52)
    "gemini" -> Color(0xFFA8442F)
    "anthropic" -> Color(0xFF87500E)
    "ollama" -> Color(0xFF4E4A42)
    else -> when (kind) {
        ProviderKind.GEMINI -> Color(0xFFA8442F)
        ProviderKind.ANTHROPIC -> Color(0xFF87500E)
        ProviderKind.OLLAMA -> Color(0xFF4E4A42)
        ProviderKind.OPENAI_COMPAT -> Color(0xFF2C4056)
    }
}
