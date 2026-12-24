package io.github.otoha.mobile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.otoha.core.FacetValue

private val UpdateThumbWidth = 68.dp
private val UpdateThumbHeight = 51.dp
private val CardCornerShape = RoundedCornerShape(18.dp)
private val ThumbCornerShape = RoundedCornerShape(10.dp)

private fun followActionLabel(facet: FacetValue, isFollowed: Boolean): String =
    if (isFollowed) "取消关注${facet.kind.title()}" else "关注${facet.kind.title()}"

private fun FollowUpdate.creatorSummary(): String {
    if (facets.isEmpty()) return "收藏的预告已发售"
    return facets.distinctBy { it.kind to it.name }.joinToString("、") { "${it.kind.title()} ${it.name}" }
}

private fun FollowUpdate.originLabel(): String = work?.ref?.source?.displayName() ?: "DLsite"

private fun FollowUpdate.releaseDateLabel(): String = work?.releaseDate ?: dlsite?.releaseDate.orEmpty()

/** Adds follow actions to the selected creator filters in the catalog. */
@Composable
internal fun FollowFacetActions(
    facets: List<FacetValue>,
    followedKeys: Set<String>,
    onFollowChanged: (FacetValue, Boolean) -> Unit,
) {
    val creators = facets.filter(FacetValue::canFollow)
    if (creators.isEmpty()) return

    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        creators.forEach { facet ->
            val isFollowed = facet.key in followedKeys
            OtohaOutlinedButton(
                onClick = { onFollowChanged(facet, !isFollowed) },
                label = followActionLabel(facet, isFollowed),
            )
        }
    }
}

/** Offers follow actions for a work's linked circle and voice actors. */
@Composable
internal fun FollowCreditsButton(
    facets: List<FacetValue>,
    followedKeys: Set<String>,
    onFollowChanged: (FacetValue, Boolean) -> Unit,
) {
    val creators = facets.filter(FacetValue::canFollow)
    if (creators.isEmpty()) return

    var expanded by remember(creators) { mutableStateOf(false) }
    Box {
        OtohaOutlinedButton(onClick = { expanded = true }, label = "社团 / 声优关注")
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            creators.forEach { facet ->
                val isFollowed = facet.key in followedKeys
                DropdownMenuItem(
                    text = { Text("${followActionLabel(facet, isFollowed)} · ${facet.name}") },
                    onClick = {
                        expanded = false
                        onFollowChanged(facet, !isFollowed)
                    },
                )
            }
        }
    }
}

/** Checks and reviews releases without acknowledging them on exit. */
@Composable
internal fun CalendarUpdatesScreen(
    follows: List<FacetValue>,
    updates: List<FollowUpdate>,
    check: FollowCheckUi,
    hasBookmarks: Boolean,
    onCheck: () -> Unit,
    onOpenUpdate: (FollowUpdate) -> Unit,
    onAcknowledgeUpdate: (FollowUpdate) -> Unit,
    onAcknowledgeAll: () -> Unit,
    onManageFollows: () -> Unit,
) {
    val canCheck = follows.isNotEmpty() || hasBookmarks
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(key = "actions") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (check.isChecking) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    }
                    OtohaOutlinedButton(
                        onClick = onCheck,
                        label = if (check.isChecking) "正在检查…" else "检查更新",
                        enabled = canCheck && !check.isChecking,
                    )
                }
                OtohaTextButton(onClick = onManageFollows, label = "管理关注")
                if (updates.isNotEmpty()) {
                    OtohaTextButton(onClick = onAcknowledgeAll, label = "全部已读")
                }
            }
        }
        if (canCheck && check.failedCount > 0) {
            val diagnostics = check.diagnostics.filter { it.facet in follows }
            if (BuildConfig.DEBUG && diagnostics.isNotEmpty()) {
                items(diagnostics) { diagnostic ->
                    val facet = diagnostic.facet
                    val creator = "${facet.kind.title()} ${facet.name}（${facet.source.displayName()}）"
                    SelectionContainer { FollowCheckStatus("$creator\n${diagnostic.details}") }
                }
            } else {
                item(key = "check-status") {
                    FollowCheckStatus("有 ${check.failedCount} 项查询失败，稍后可再次检查。")
                }
            }
        }
        if (updates.isEmpty() && !check.isChecking) {
            item(key = "empty") {
                EmptyState(
                    if (canCheck) "暂无未读的新作提醒" else "收藏预告或关注社团、声优后，新作提醒会显示在这里。",
                )
            }
        }
        items(updates, key = FollowUpdate::key) { update ->
            FollowUpdateCard(
                update = update,
                onOpen = { onOpenUpdate(update) },
                onAcknowledge = { onAcknowledgeUpdate(update) },
                modifier = Modifier.animateItem(),
            )
        }
    }
}

/** Lists followed creators for browsing and managing subscriptions. */
@Composable
internal fun FollowedCreatorsScreen(
    follows: List<FacetValue>,
    onOpenFacet: (FacetValue) -> Unit,
    onUnfollow: (FacetValue) -> Unit,
    header: @Composable () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(key = "section-header") { header() }
        item(key = "heading") {
            Text(
                text = if (follows.isEmpty()) "关注的社团与声优" else "关注的社团与声优 · ${follows.size}",
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
        }
        if (follows.isEmpty()) {
            item(key = "empty") { EmptyState("可在作品详情或社团、声优筛选页添加关注。") }
        }
        items(follows, key = FacetValue::key) { facet ->
            FollowedCreatorCard(
                facet = facet,
                onOpen = { onOpenFacet(facet) },
                onUnfollow = { onUnfollow(facet) },
                modifier = Modifier.animateItem(),
            )
        }
    }
}

@Composable
private fun FollowCheckStatus(message: String) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Text(
            text = message,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun FollowedCreatorCard(
    facet: FacetValue,
    onOpen: () -> Unit,
    onUnfollow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val press = rememberButtonPress()
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .then(press.modifier)
            .clip(CardCornerShape)
            .clickable(
                interactionSource = press.interactionSource,
                indication = ripple(),
                role = Role.Button,
                onClickLabel = "浏览${facet.name}的作品",
                onClick = onOpen,
            ),
        shape = CardCornerShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = MaterialTheme.colorScheme.panelBorder,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = facet.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${facet.kind.title()} · ${facet.source.displayName()}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OtohaTextButton(onClick = onOpen, label = "浏览作品")
            OtohaTextButton(onClick = onUnfollow, label = "取消关注")
        }
    }
}

@Composable
private fun FollowUpdateCard(
    update: FollowUpdate,
    onOpen: () -> Unit,
    onAcknowledge: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val press = rememberButtonPress()
    val metadata = listOf(update.originLabel(), update.releaseDateLabel())
        .filter(String::isNotBlank)
        .joinToString(" · ")
    val actionLabel = if (update.dlsite != null) "在 DLsite 查看" else "查看作品"

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .then(press.modifier)
            .clip(CardCornerShape)
            .clickable(
                interactionSource = press.interactionSource,
                indication = ripple(),
                role = Role.Button,
                onClickLabel = actionLabel,
                onClick = onOpen,
            ),
        shape = CardCornerShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = MaterialTheme.colorScheme.panelBorder,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp, top = 12.dp, bottom = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                FollowUpdateThumbnail(update)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = metadata,
                            modifier = Modifier.weight(1f, fill = false),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        WorkRatingBadge(update.rating)
                    }
                    Text(
                        text = update.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = update.creatorSummary(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OtohaTextButton(onClick = onAcknowledge, label = "已读")
                OtohaTextButton(onClick = onOpen, label = actionLabel)
            }
        }
    }
}

@Composable
private fun FollowUpdateThumbnail(update: FollowUpdate) {
    val work = update.work
    if (work != null && work.coverUrl.isNotBlank()) {
        Cover(
            work = work,
            modifier = Modifier.width(UpdateThumbWidth).height(UpdateThumbHeight).clip(ThumbCornerShape),
        )
        return
    }
    val code = update.dlsite?.workNumber ?: work?.workNumber.orEmpty()
    Surface(
        modifier = Modifier.width(UpdateThumbWidth).height(UpdateThumbHeight),
        shape = ThumbCornerShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 4.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = update.originLabel(),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (code.isNotBlank()) {
                Text(
                    text = code,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
