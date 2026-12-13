package app.banread.app.ui.settings

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.banread.app.ui.components.BanReadSurfaceCard
import app.banread.app.ui.components.CompactActionButton
import app.banread.app.ui.components.SingleLinePill
import app.banread.app.ui.components.banReadCenteredContent
import app.banread.app.ui.theme.BanReadTheme
import app.banread.app.ui.theme.contrastOnColor
import app.banread.app.ui.theme.parseHexColorOrFallback
import app.banread.model.WorkId

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DesktopPullOutboxPage(
    panel: DesktopSyncPanelState,
    localWorkIds: Set<WorkId>,
    contentPadding: PaddingValues,
    onRefreshOutbox: () -> Unit,
    onPullOutboxAll: () -> Unit,
) {
    val palette = BanReadTheme.palette
    val catalogById = remember(panel.catalogBooks) { panel.catalogBooks.associateBy { it.uid } }
    val newBooks = panel.outboxTickets.filter { it.uid !in localWorkIds }
    val cacheUpdates = panel.outboxTickets.filter { it.uid in localWorkIds }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding)
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
            .imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .banReadCenteredContent()
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SingleLinePill(
                    text = "整书+伴读 · ${newBooks.size}",
                    containerColor = palette.cinnabarSoft,
                    contentColor = palette.cinnabar,
                    borderColor = palette.cinnabar,
                )
                SingleLinePill(
                    text = "仅伴读更新 · ${cacheUpdates.size}",
                    containerColor = palette.pineSoft,
                    contentColor = palette.pine,
                    borderColor = palette.pine,
                )
            }

            panel.pullingStatusText?.let { status ->
                BanReadSurfaceCard(highlighted = panel.isPullingBundles) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (panel.isPullingBundles) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = palette.cinnabar)
                        }
                        Text(status, color = palette.ink, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }

            if (panel.outboxTickets.isEmpty()) {
                BanReadSurfaceCard(padding = PaddingValues(20.dp)) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("待接收队列为空", color = palette.ink2, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                        CompactActionButton(label = "刷新队列", onClick = onRefreshOutbox)
                    }
                }
            } else {
                if (newBooks.isNotEmpty()) {
                    BanReadSurfaceCard {
                        Text("整书与伴读资料", color = palette.ink3, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(8.dp))
                        newBooks.forEachIndexed { i, ticket ->
                            if (i > 0) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(vertical = 6.dp),
                                    thickness = palette.borderWidth,
                                    color = palette.line,
                                )
                            }
                            val meta = catalogById[ticket.uid]
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(width = 24.dp, height = 32.dp)
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(parseHexColorOrFallback(meta?.clothColor)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = (meta?.title ?: ticket.uid.raw).take(1),
                                            color = contrastOnColor(parseHexColorOrFallback(meta?.clothColor)),
                                            fontFamily = FontFamily.Serif,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 11.sp,
                                        )
                                    }
                                    Text(
                                        text = meta?.title ?: ticket.uid.raw,
                                        color = palette.ink,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (ticket.includeCache) {
                                    Text("含伴读", color = palette.pine, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }

                if (cacheUpdates.isNotEmpty()) {
                    BanReadSurfaceCard {
                        Text("仅合并伴读缓存", color = palette.pine, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(8.dp))
                        cacheUpdates.forEachIndexed { i, ticket ->
                            if (i > 0) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(vertical = 6.dp),
                                    thickness = palette.borderWidth,
                                    color = palette.line,
                                )
                            }
                            val meta = catalogById[ticket.uid]
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = meta?.title ?: ticket.uid.raw,
                                    color = palette.ink,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text("增量合并", color = palette.pine, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }

        Surface(color = palette.surface, shadowElevation = 0.dp) {
            Column(
                modifier = Modifier.navigationBarsPadding().imePadding(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                HorizontalDivider(thickness = palette.borderWidth, color = palette.line)
                Box(modifier = Modifier.banReadCenteredContent().padding(horizontal = 14.dp, vertical = 10.dp)) {
                    CompactActionButton(
                        label = if (panel.isPullingBundles) "入架中…" else "一键入架 (${panel.outboxTickets.size})",
                        primary = true,
                        enabled = panel.outboxTickets.isNotEmpty() && !panel.isPullingBundles,
                        onClick = onPullOutboxAll,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}
