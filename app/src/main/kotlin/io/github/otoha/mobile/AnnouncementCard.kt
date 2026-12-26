package io.github.otoha.mobile

import android.content.ActivityNotFoundException
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import io.github.otoha.core.DlsiteAnnouncement
import java.time.LocalDate
import java.time.YearMonth

/** Names the DLsite release period that starts on the given day of the month. */
internal fun calendarSeasonLabel(season: Int): String = when (season) {
    1 -> "上旬"
    11 -> "中旬"
    else -> "下旬"
}

private fun DlsiteAnnouncement.dateLabel(): String {
    val period = YearMonth.parse(month)
    val day = if (releaseDate.isNotEmpty()) {
        "${LocalDate.parse(releaseDate).dayOfMonth}日"
    } else calendarSeasonLabel(season)
    return "${period.monthValue}月$day"
}

/** Includes past releases so that viewing a reminder doesn't remove a saved work. */
@Composable
internal fun SavedPreviews(bookmarks: List<CalendarBookmark>, onOpen: (DlsiteAnnouncement) -> Unit) {
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text(
                "收藏预告后，Otoha 会在打开时检查发售状态，确认开售后在「新作提醒」中通知你。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.secondary,
            )
        }
        if (bookmarks.isEmpty()) item { EmptyState("暂无收藏，点开日历中的作品即可收藏预告。") }
        items(bookmarks, key = { it.announcement.workNumber }) { bookmark ->
            AnnouncementCard(
                work = bookmark.announcement,
                saved = true,
                released = bookmark.released || bookmark.announcement.released,
                onOpen = { onOpen(bookmark.announcement) },
            )
        }
    }
}

@Composable
internal fun AnnouncementCard(
    work: DlsiteAnnouncement,
    saved: Boolean,
    released: Boolean = work.released,
    onOpen: () -> Unit,
) {
    val press = rememberButtonPress()
    Surface(
        modifier = press.modifier.fillMaxWidth().frostedCardBorder(18.dp),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.frostedSurface,
        onClick = onOpen,
        interactionSource = press.interactionSource,
    ) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AnnouncementCover(work, Modifier.width(104.dp), ContentScale.Crop)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                val date = if (released) "已发售" else "${work.dateLabel()} 预计发售"
                Text(
                    if (saved && !released) "$date · 已收藏" else date,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.secondary,
                )
                Text(
                    work.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val credits = listOf(work.circle, work.actors.joinToString("、")).filter(String::isNotEmpty)
                if (credits.isNotEmpty()) {
                    Text(
                        credits.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun AnnouncementCover(work: DlsiteAnnouncement, modifier: Modifier, scale: ContentScale) {
    Surface(
        modifier = modifier.aspectRatio(4f / 3f),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(work.workNumber, style = MaterialTheme.typography.labelSmall)
            if (work.coverUrl.isNotEmpty()) {
                AsyncImage(
                    work.coverUrl,
                    contentDescription = "预告封面",
                    contentScale = scale,
                    modifier = Modifier.matchParentSize(),
                )
            }
        }
    }
}

/** Opens a preview without treating an unreleased edition as a playable work. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AnnouncementSheet(
    work: DlsiteAnnouncement,
    bookmark: CalendarBookmark?,
    catalog: CalendarCatalog,
    onBookmark: (DlsiteAnnouncement, Boolean) -> Unit,
    onMessage: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val uri = LocalUriHandler.current
    val released = bookmark?.released == true || work.released
    var expanded by remember(work) { mutableStateOf(false) }
    var introduction by remember(work) { mutableStateOf<IntroductionState>(IntroductionState.Loading) }
    var request by remember(work) { mutableIntStateOf(0) }
    LaunchedEffect(work, released, request) {
        if (request > 0) {
            introduction = IntroductionState.Loading
            introduction = loadWorkIntroduction(if (released) work.onSale() else work, catalog.introduction)
        }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        LazyColumn(
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { AnnouncementCover(work, Modifier.fillMaxWidth(), ContentScale.Fit) }
            item {
                Text(work.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val status = if (released) "已发售" else "预计 ${work.month.take(4)}年${work.dateLabel()} 发售"
                    Text("$status · ${work.workNumber}", style = MaterialTheme.typography.labelLarge)
                    if (work.circle.isNotEmpty()) Text("社团  ${work.circle}", style = MaterialTheme.typography.bodyMedium)
                    if (work.actors.isNotEmpty()) {
                        Text("声优  ${work.actors.joinToString("、")}", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OtohaButton(
                        onClick = {
                            val save = bookmark == null
                            onBookmark(work, save)
                            if (released) onDismiss()
                        },
                        label = if (bookmark == null) "收藏预告" else "取消收藏",
                        modifier = Modifier.weight(1f),
                    )
                    OtohaOutlinedButton(
                        onClick = {
                            try {
                                uri.openUri(if (released) work.productUrl else work.url)
                            } catch (_: ActivityNotFoundException) {
                                onMessage("未找到可打开 DLsite 链接的应用")
                            } catch (_: IllegalArgumentException) {
                                onMessage("DLsite 作品链接无效")
                            }
                        },
                        label = "在 DLsite 查看",
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            if (work.description.isNotEmpty()) item {
                Text(work.description, style = MaterialTheme.typography.bodyLarge)
            }
            workIntroduction(
                workNumber = work.workNumber,
                expanded = expanded,
                state = introduction,
                onToggle = {
                    expanded = !expanded
                    if (expanded && request == 0) request++
                },
                onRetry = { request++ },
            )
        }
    }
}
