package app.banread.app.ui.settings

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.banread.app.ui.components.BanReadIcons
import app.banread.app.ui.components.BanReadSurfaceCard
import app.banread.app.ui.components.CompactActionButton
import app.banread.app.ui.components.SingleLinePill
import app.banread.app.ui.theme.BanReadTheme
import app.banread.model.ProviderSummary

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun SwipeToDeleteProviderCard(
    summary: ProviderSummary,
    connectionStatus: String?,
    isTesting: Boolean,
    onSetDefaultCompanion: () -> Unit,
    onSetDefaultVision: () -> Unit,
    onEdit: () -> Unit,
    onTest: () -> Unit,
    onDelete: () -> Unit,
) {
    val palette = BanReadTheme.palette
    val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            if (value == SwipeToDismissBoxValue.EndToStart) {
                onDelete()
                true
            } else {
                false
            }
        },
    )

    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = false,
        enableDismissFromEndToStart = true,
        backgroundContent = {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.dangerSoft)
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "松手删除",
                        color = palette.danger,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.5.sp,
                    )
                    Icon(
                        imageVector = BanReadIcons.Trash,
                        contentDescription = "左滑删除",
                        tint = palette.danger,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        },
    ) {
        val (presetBadge, cleanTitle) = ByokSettingsViewModel.formatProviderCardTitle(summary)
        val metaParts = buildList {
            if (presetBadge != null) add(presetBadge)
            if (summary.capabilities.supportsVision) add("支持识图")
            add("思考:${summary.thinkingLevel.labelZh}")
        }.joinToString(" · ")

        BanReadSurfaceCard(highlighted = summary.isDefaultCompanion) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clickable(onClick = onEdit)
                        .padding(end = 6.dp),
                ) {
                    Text(
                        text = cleanTitle,
                        color = palette.ink,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = metaParts,
                        color = palette.ink3,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CompactActionButton(label = "编辑", onClick = onEdit)
                    CompactActionButton(
                        label = if (isTesting) "测试中" else "测速",
                        enabled = !isTesting,
                        onClick = onTest,
                    )
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.sizeIn(minWidth = 40.dp, minHeight = 40.dp),
                    ) {
                        Icon(
                            imageVector = BanReadIcons.Trash,
                            contentDescription = "删除 ${cleanTitle}",
                            tint = palette.danger,
                            modifier = Modifier.size(17.dp),
                        )
                    }
                }
            }

            if (!connectionStatus.isNullOrBlank()) {
                Spacer(Modifier.height(5.dp))
                Text(
                    text = connectionStatus,
                    color = if (connectionStatus.startsWith("连接失败")) palette.danger else palette.pine,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                )
            }

            Spacer(Modifier.height(10.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SingleLinePill(
                    text = if (summary.isDefaultCompanion) "● 默认伴读" else "○ 默认伴读",
                    containerColor = if (summary.isDefaultCompanion) palette.selectedContainer else palette.surfaceSubtle,
                    contentColor = if (summary.isDefaultCompanion) palette.selectedContent else palette.ink2,
                    borderColor = if (summary.isDefaultCompanion) palette.cinnabar else palette.line,
                    onClick = onSetDefaultCompanion,
                )
                if (summary.capabilities.supportsVision) {
                    SingleLinePill(
                        text = if (summary.isDefaultVision) "● 默认识图" else "○ 默认识图",
                        containerColor = if (summary.isDefaultVision) palette.pineSoft else palette.surfaceSubtle,
                        contentColor = if (summary.isDefaultVision) palette.pine else palette.ink2,
                        borderColor = if (summary.isDefaultVision) palette.pine else palette.line,
                        onClick = onSetDefaultVision,
                    )
                }
            }
        }
    }
}
