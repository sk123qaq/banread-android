package app.banread.app.ui.settings

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.banread.app.ui.components.BanReadIcons
import app.banread.app.ui.components.BanReadSurfaceCard
import app.banread.app.ui.components.BanReadTopBar
import app.banread.app.ui.components.CompactActionButton
import app.banread.app.ui.components.SingleLinePill
import app.banread.app.ui.components.banReadSwitchColors
import app.banread.app.ui.components.banReadCenteredContent
import app.banread.app.ui.theme.BanReadTheme
import app.banread.app.ui.theme.contrastOnColor
import app.banread.model.DiscoveredModel
import app.banread.model.ProviderKind
import app.banread.model.ProviderPresetCatalog
import app.banread.model.ThinkingLevel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ByokEditorPage(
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
    onDefaultCompanionChange: (Boolean) -> Unit,
    onDefaultVisionChange: (Boolean) -> Unit,
    onRemove: () -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    BackHandler(onBack = onDismiss)
    val palette = BanReadTheme.palette
    val currentPreset = ProviderPresetCatalog.findById(editor.selectedPresetId)
    var showPresetPicker by remember(editor.editingProviderId, editor.isEditMode) {
        mutableStateOf(!editor.isEditMode)
    }
    var confirmDeleteOpen by remember { mutableStateOf(false) }

    val badgeText = presetBadgeCode(editor.selectedPresetId, editor.kind)
    val badgeColor = presetBadgeColor(editor.selectedPresetId, editor.kind)
    val kindLabel = when (editor.kind) {
        ProviderKind.OPENAI_COMPAT -> "OpenAI 兼容"
        ProviderKind.GEMINI -> "Gemini"
        ProviderKind.ANTHROPIC -> "Anthropic"
        ProviderKind.OLLAMA -> "Ollama"
    }

    Scaffold(
        containerColor = palette.paper,
        topBar = {
            BanReadTopBar(
                title = if (editor.isEditMode) "编辑 AI 模型" else "添加 AI 模型",
                onBack = onDismiss,
                actions = {
                    if (editor.isEditMode) {
                        IconButton(
                            onClick = { confirmDeleteOpen = true },
                            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                        ) {
                            Icon(
                                imageVector = BanReadIcons.Trash,
                                contentDescription = "删除模型配置",
                                tint = palette.danger,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                },
            )
        },
        bottomBar = {
            Surface(
                color = palette.surface,
                shadowElevation = 0.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding()
                    .navigationBarsPadding()
                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
                    Row(
                        modifier = Modifier
                            .banReadCenteredContent(maxWidth = 640.dp)
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CompactActionButton(
                            label = "取消",
                            onClick = onDismiss,
                            modifier = Modifier.weight(1f),
                        )
                        CompactActionButton(
                            label = if (editor.isSaving) "保存中…" else "保存配置",
                            primary = true,
                            enabled = !editor.isSaving,
                            onClick = onSave,
                            modifier = Modifier.weight(1.6f),
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .banReadCenteredContent(maxWidth = 640.dp)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                BanReadSurfaceCard(padding = PaddingValues(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(badgeColor)
                                .clickable { showPresetPicker = !showPresetPicker },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = badgeText,
                                color = contrastOnColor(badgeColor),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            OutlinedTextField(
                                value = editor.displayName,
                                onValueChange = onDisplayNameChange,
                                label = { Text("模型显示名称") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "${currentPreset?.displayName ?: "自定义"} · $kindLabel ${if (showPresetPicker) "▲ 收起服务商预设" else "▼ 切换服务商预设与协议"}",
                                color = palette.cinnabar,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clickable { showPresetPicker = !showPresetPicker },
                            )
                        }
                    }

                    if (showPresetPicker) {
                        Spacer(Modifier.height(12.dp))
                        HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
                        Spacer(Modifier.height(10.dp))
                        Text("聚合与服务商预设", color = palette.ink3, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            ProviderPresetCatalog.presets.forEach { preset ->
                                val selected = editor.selectedPresetId == preset.id
                                SingleLinePill(
                                    text = preset.displayName,
                                    containerColor = if (selected) palette.selectedContainer else palette.surfaceSubtle,
                                    contentColor = if (selected) palette.selectedContent else palette.ink,
                                    borderColor = if (selected) palette.cinnabar else palette.line,
                                    onClick = { onApplyPreset(preset.id) },
                                    selected = selected,
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Text("接口协议", color = palette.ink3, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(
                                ProviderKind.OPENAI_COMPAT to "OpenAI 兼容",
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
                                    selected = active,
                                )
                            }
                        }
                    }
                }

                BanReadSurfaceCard(padding = PaddingValues(14.dp)) {
                    OutlinedTextField(
                        value = editor.endpoint,
                        onValueChange = onEndpointChange,
                        label = { Text("Base URL（网关或官方地址）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = editor.modelsEndpointPreview,
                        color = palette.ink3,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                    )

                    Spacer(Modifier.height(10.dp))
                    if (!editor.requiresApiKey && editor.apiKeyInput.isBlank) {
                        Surface(
                            color = palette.pineSoft,
                            shape = RoundedCornerShape(9.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "当前选择了免密钥协议（如本地 Ollama），无需填写 API Key",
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
                            label = { Text("API Key（Keystore 加密）") },
                            placeholder = {
                                Text(
                                    if (editor.isEditMode && editor.hasExistingStoredKey) {
                                        "留空则继续保留已有密钥（${editor.existingKey.display}）"
                                    } else {
                                        "sk-..."
                                    },
                                    fontSize = 12.sp,
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = BanReadIcons.Lock,
                                    contentDescription = null,
                                    tint = palette.pine,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            trailingIcon = {
                                TextButton(onClick = onToggleKeyVisibility) {
                                    Text(if (editor.apiKeyVisible) "隐藏" else "显示", fontSize = 11.5.sp)
                                }
                            },
                            singleLine = true,
                            visualTransformation = if (editor.apiKeyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = editor.modelId,
                            onValueChange = onModelIdChange,
                            label = { Text("模型 ID（支持输入过滤）") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Surface(
                            modifier = Modifier
                                .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(enabled = !editor.isFetchingModels, onClick = onFetchModels),
                            color = palette.surfaceSubtle,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(palette.borderWidth, palette.lineStrong),
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 10.dp)) {
                                if (editor.isFetchingModels) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = palette.cinnabar)
                                } else {
                                    Icon(
                                        imageVector = BanReadIcons.Refresh,
                                        contentDescription = "在线查询可用模型",
                                        tint = palette.ink,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }

                    editor.fetchErrorMessage?.let { err ->
                        Spacer(Modifier.height(6.dp))
                        Text(err, color = palette.danger, fontSize = 12.sp)
                    }
                    editor.fetchStatusMessage?.let { msg ->
                        Spacer(Modifier.height(6.dp))
                        Text(msg, color = palette.pine, fontSize = 12.sp)
                    }

                    val candidateModels: List<DiscoveredModel> = remember(editor.discoveredModels, editor.modelFilterQuery, currentPreset) {
                        if (editor.discoveredModels.isNotEmpty()) {
                            editor.filteredDiscoveredModels.take(16)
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
                                    text = if (model.supportsVision) "$shortLabel · 视觉" else shortLabel,
                                    containerColor = if (picked) palette.selectedContainer else palette.surfaceSubtle,
                                    contentColor = if (picked) palette.selectedContent else palette.ink2,
                                    borderColor = if (picked) palette.cinnabar else palette.line,
                                    onClick = { onSelectDiscoveredModel(model) },
                                    selected = picked,
                                )
                            }
                            val hiddenCount = editor.filteredDiscoveredModels.size - candidateModels.size
                            if (hiddenCount > 0) {
                                SingleLinePill(
                                    text = "+$hiddenCount 个：输入关键字筛选",
                                    containerColor = palette.surfaceSubtle,
                                    contentColor = palette.ink3,
                                    borderColor = palette.line,
                                )
                            }
                        }
                    }
                }

                BanReadSurfaceCard(padding = PaddingValues(0.dp)) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("思考等级", color = palette.ink, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                            Text(editor.thinkingLevel.labelZh, color = palette.cinnabar, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            ThinkingLevel.entries.forEach { level ->
                                val selected = editor.thinkingLevel == level
                                Box(
                                    modifier = Modifier
                                        .sizeIn(minHeight = 36.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (selected) palette.cinnabar else palette.surfaceSubtle)
                                        .clickable { onThinkingLevelChange(level) }
                                        .padding(horizontal = 12.dp, vertical = 7.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = level.labelZh,
                                        color = if (selected) palette.onAccent else palette.ink2,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                        Text(
                            text = editor.thinkingMappingHint,
                            color = palette.ink3,
                            fontSize = 11.sp,
                        )
                    }

                    HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("支持视觉识图（VLM）", color = palette.ink, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                            Text("开启后可用于解析 PDF 扫描页与图表", color = palette.ink3, fontSize = 11.5.sp)
                        }
                        Switch(
                            checked = editor.supportsVision,
                            onCheckedChange = onVisionChange,
                            colors = banReadSwitchColors(),
                        )
                    }

                    HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("设为默认文本模型", color = palette.ink, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                            Text("用于章节摘要、伴读问答与导图抽取", color = palette.ink3, fontSize = 11.5.sp)
                        }
                        Switch(
                            checked = editor.isDefaultCompanion,
                            onCheckedChange = onDefaultCompanionChange,
                            colors = banReadSwitchColors(),
                        )
                    }

                    HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("设为默认视觉模型", color = palette.ink, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                            Text("用于公式图表理解与图片批注", color = palette.ink3, fontSize = 11.5.sp)
                        }
                        Switch(
                            checked = editor.isDefaultVision,
                            onCheckedChange = onDefaultVisionChange,
                            colors = banReadSwitchColors(),
                        )
                    }
                }

                editor.validationError?.let { err ->
                    Surface(
                        color = palette.danger.copy(alpha = 0.1f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = err,
                            color = palette.danger,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        )
                    }
                }
            }
        }
    }

    if (confirmDeleteOpen) {
        AlertDialog(
            onDismissRequest = { confirmDeleteOpen = false },
            containerColor = palette.surface,
            titleContentColor = palette.ink,
            textContentColor = palette.ink2,
            title = { Text("删除模型配置") },
            text = { Text("确定删除「${editor.displayName.ifBlank { editor.modelId }}」及其加密密钥吗？删除后可在下方提示栏撤销恢复。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDeleteOpen = false
                        onRemove()
                    },
                ) {
                    Text("确认删除", color = palette.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteOpen = false }) {
                    Text("取消")
                }
            },
        )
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
