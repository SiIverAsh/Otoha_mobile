package io.github.otoha.mobile

import androidx.compose.animation.animateContentSize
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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import kotlinx.coroutines.launch

private val UpdatesSheetMaxHeight = 420.dp
private val UpdateThumbWidth = 68.dp
private val UpdateThumbHeight = 51.dp
private val CardCornerShape = RoundedCornerShape(18.dp)
private val ThumbCornerShape = RoundedCornerShape(10.dp)

private fun followActionLabel(facet: FacetValue, isFollowed: Boolean): String =
    if (isFollowed) "取消关注${facet.kind.title()}" else "关注${facet.kind.title()}"

private fun FollowUpdate.creatorSummary(): String =
    facets.distinctBy { it.kind to it.name }.joinToString("、") { "${it.kind.title()} ${it.name}" }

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

/** Non-blocking top banner announcing unread releases without interrupting browsing. */
@Composable
internal fun FollowUpdatesBanner(
    updates: List<FollowUpdate>,
    onReview: () -> Unit,
    onSnooze: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val latest = updates.firstOrNull() ?: return
    val press = rememberButtonPress()
    val preview = if (updates.size == 1) {
        "${latest.creatorSummary()} · ${latest.title}"
    } else {
        "《${latest.title}》等 ${updates.size} 部作品待查看"
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .then(press.modifier)
            .clip(CardCornerShape)
            .clickable(
                interactionSource = press.interactionSource,
                indication = ripple(),
                role = Role.Button,
                onClickLabel = "查看关注更新",
                onClick = onReview,
            ),
        shape = CardCornerShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize()
                .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "关注有 ${updates.size} 部新作品",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = preview,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.82f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            OtohaTextButton(onClick = onReview, label = "查看")
            OtohaTextButton(onClick = onSnooze, label = "稍后")
        }
    }
}

/** Lists unread releases and followed creators, keeping unread items accessible until acknowledged. */
@Composable
internal fun FollowedCreatorsScreen(
    follows: List<FacetValue>,
    updates: List<FollowUpdate>,
    check: FollowCheckUi,
    onCheck: () -> Unit,
    onOpenUpdate: (FollowUpdate) -> Unit,
    onAcknowledgeUpdate: (FollowUpdate) -> Unit,
    onAcknowledgeAll: () -> Unit,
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
        if (updates.isNotEmpty()) {
            item(key = "updates-heading") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "新作品动态 · ${updates.size}",
                        modifier = Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    OtohaTextButton(onClick = onAcknowledgeAll, label = "全部已读")
                }
            }
            items(updates, key = { "update:${it.key}" }) { update ->
                FollowUpdateCard(
                    update = update,
                    onOpen = { onOpenUpdate(update) },
                    onAcknowledge = { onAcknowledgeUpdate(update) },
                    modifier = Modifier.animateItem(),
                )
            }
        }
        item(key = "heading") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val headingText = if (follows.isEmpty()) "关注的社团与声优" else "关注的社团与声优 · ${follows.size}"
                Text(
                    text = headingText,
                    modifier = Modifier.weight(1f).semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                if (check.isChecking) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                }
                OtohaTextButton(
                    onClick = onCheck,
                    label = if (check.isChecking) "正在检查…" else "检查更新",
                    enabled = follows.isNotEmpty() && !check.isChecking,
                )
            }
        }
        if (follows.isNotEmpty() && check.failedCount > 0) {
            if (BuildConfig.DEBUG && check.diagnostics.isNotEmpty()) {
                items(check.diagnostics.filter { it.facet in follows }) { diagnostic ->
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

/** Bottom sheet for reviewing new releases; swiping down keeps unread items for later. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FollowUpdatesSheet(
    updates: List<FollowUpdate>,
    onSnooze: () -> Unit,
    onOpen: (FollowUpdate) -> Unit,
    onAcknowledge: (FollowUpdate) -> Unit,
    onAcknowledgeAll: () -> Unit,
    onNavigateToFollows: (() -> Unit)? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var isClosing by remember { mutableStateOf(false) }

    LaunchedEffect(updates.isEmpty()) {
        if (updates.isEmpty() && !isClosing) onSnooze()
    }

    fun closeThen(afterClose: () -> Unit) {
        if (isClosing) return
        isClosing = true
        scope.launch {
            try {
                sheetState.hide()
            } finally {
                isClosing = false
                afterClose()
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onSnooze,
        sheetState = sheetState,
    ) {
        FollowUpdatesSheetContent(
            updates = updates,
            onOpen = { update ->
                if (update is FollowUpdate.Source) {
                    closeThen { onOpen(update) }
                } else {
                    onOpen(update)
                }
            },
            onAcknowledge = onAcknowledge,
            onAcknowledgeAll = { closeThen(onAcknowledgeAll) },
            onSnooze = { closeThen(onSnooze) },
            onNavigateToFollows = onNavigateToFollows?.let { navigate -> { closeThen(navigate) } },
        )
    }
}

@Composable
internal fun FollowUpdatesSheetContent(
    updates: List<FollowUpdate>,
    onOpen: (FollowUpdate) -> Unit,
    onAcknowledge: (FollowUpdate) -> Unit,
    onAcknowledgeAll: () -> Unit,
    onSnooze: () -> Unit,
    onNavigateToFollows: (() -> Unit)? = null,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "关注有更新 · ${updates.size}",
                    modifier = Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "下滑收起后仍保留在「收藏 → 关注」中",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }
            OtohaTextButton(onClick = onAcknowledgeAll, label = "全部已读")
        }
        HorizontalDivider()
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = UpdatesSheetMaxHeight),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(updates, key = FollowUpdate::key) { update ->
                FollowUpdateCard(
                    update = update,
                    onOpen = { onOpen(update) },
                    onAcknowledge = { onAcknowledge(update) },
                    modifier = Modifier.animateItem(),
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onNavigateToFollows != null) {
                OtohaTextButton(onClick = onNavigateToFollows, label = "前往关注页")
            }
            OtohaTextButton(onClick = onSnooze, label = "稍后查看")
        }
    }
}

@Composable
internal fun FollowUpdateCard(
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
