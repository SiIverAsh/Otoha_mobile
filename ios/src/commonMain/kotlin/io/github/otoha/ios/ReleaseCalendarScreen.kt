package io.github.otoha.ios

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.number
import kotlinx.datetime.plus

private val weekdays = listOf("一", "二", "三", "四", "五", "六", "日")

@Composable
internal fun ReleaseCalendarScreen(
    state: CalendarState, session: Listening, unread: Int, catalog: Catalog, onOpen: (Work) -> Unit,
) {
    val saved = session.library.previews.filter { session.library.visible(it.work) }.associateBy { it.work.number }
    var preview by remember { mutableStateOf<Announcement?>(null) }
    val open: (Announcement) -> Unit = {
        session.markRead(it.number)
        preview = it
    }
    Column {
        Heading("日历") { Caption("DLsite  ·  ${state.store.label}", Modifier.padding(end = 6.dp)) }
        Sections(state, unread)
        when (state.section) {
            CalendarSection.SCHEDULE -> Schedule(state, session, saved, open)
            else -> key(state.section) { SavedList(state, session, saved.values.toList(), open, onOpen) }
        }
    }
    preview?.let { work ->
        PreviewSheet(work, saved[work.number], catalog, { session.togglePreview(work) }) { preview = null }
    }
}

@Composable
private fun Sections(state: CalendarState, unread: Int) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(20.dp)
    Row(
        Modifier.padding(horizontal = 18.dp).clip(shape).background(colors.surfaceVariant).padding(4.dp),
    ) {
        CalendarSection.entries.forEach { item ->
            val active = state.section == item
            val count = if (item == CalendarSection.NOTICES && unread > 0) " $unread" else ""
            Text(
                item.label + count,
                Modifier.weight(1f).clip(shape).background(if (active) colors.surface else Color.Transparent)
                    .selectable(active, role = Role.Tab) { state.section = item }.padding(vertical = 9.dp),
                color = if (active) colors.primary else colors.onSurfaceVariant,
                fontSize = 14.sp,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun Schedule(
    state: CalendarState,
    session: Listening,
    saved: Map<String, SavedPreview>,
    open: (Announcement) -> Unit,
) {
    val month = state.month
    val today = state.today
    val day = state.selected
    val store = if (session.library.showRestricted) state.store else CalendarStore.HOME
    val follows = session.library.follows
    val onlyFollowing = state.onlyFollowing && follows.isNotEmpty()
    var raw by remember(month, today, store) { mutableStateOf(CalendarResults()) }
    var request by remember(month, today, store) { mutableIntStateOf(0) }
    LaunchedEffect(month, today, store, request) {
        val refresh = request > 0 && raw.errors.isEmpty()
        state.catalog.load(month, today, refresh, store) { snapshot ->
            raw = snapshot
            if (!snapshot.loading) session.refreshPreviews(snapshot.works)
        }
    }
    val result = remember(raw, onlyFollowing, follows) {
        if (!onlyFollowing) raw else raw.copy(works = raw.works.filter { follows.any(it::matches) })
    }
    val works = if (day == null) result.dated else result.byDate[day].orEmpty()
    val pending = if (day == null) result.pending else emptyList()
    LazyColumn(
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            if (session.library.showRestricted || follows.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (session.library.showRestricted) {
                        items(CalendarStore.entries) { item ->
                            FilterChip(store == item, onClick = { state.store = item }, label = { Text(item.label) })
                        }
                    }
                    if (follows.isNotEmpty()) item {
                        FilterChip(onlyFollowing, onClick = { state.onlyFollowing = !onlyFollowing }, label = { Text("只看关注") })
                    }
                }
            }
            MonthGrid(state, result)
            Row(verticalAlignment = Alignment.CenterVertically) {
                val heading = if (day == null) "即将发售" else "${day.month.number}月${day.day}日"
                Text("$heading · ${works.size} 部", Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                if (day != null) TextButton(onClick = { state.select(null) }) { Text("查看整月") }
                if (result.loading) {
                    CircularProgressIndicator(Modifier.padding(14.dp).size(20.dp), strokeWidth = 2.dp)
                } else if (result.errors.isNotEmpty()) {
                    TextButton(onClick = { request++ }) { Text("重试") }
                } else {
                    IconButton(onClick = { request++ }) { Icon(Icons.Default.Refresh, "刷新预告") }
                }
            }
            result.errors.forEach { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
            if (result.skipped > 0) Caption("已跳过 ${result.skipped} 条格式异常的预告")
        }
        if (works.isEmpty() && pending.isEmpty() && result.errors.isEmpty()) {
            item {
                Message(
                    when {
                        result.loading -> "正在加载音声预告…"
                        day == null -> "这个月暂无新的音声预告"
                        else -> "这一天暂无音声预告"
                    },
                )
            }
        }
        items(works, key = { it.number }) { PreviewCard(it, saved[it.number], open) }
        if (pending.isNotEmpty()) {
            item { Text("具体日期待定 · ${pending.size} 部", fontWeight = FontWeight.Bold, fontSize = 18.sp) }
            items(pending, key = { it.number }) { PreviewCard(it, saved[it.number], open) }
        }
    }
}

@Composable
private fun MonthGrid(state: CalendarState, result: CalendarResults) {
    val month = state.month
    val next = month.plus(1, DateTimeUnit.MONTH)
    val offset = month.dayOfWeek.isoDayNumber - 1
    val days = (next.toEpochDays() - month.toEpochDays()).toInt()
    val weeks = (offset + days + weekdays.lastIndex) / weekdays.size
    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(start = 6.dp)) {
                    Text("${month.year}年${month.month.number}月", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Caption("日本时间")
                }
                TextButton(onClick = state::goToToday) { Text("今天") }
                IconButton(
                    onClick = { state.chooseMonth(month.plus(-1, DateTimeUnit.MONTH)) },
                    enabled = month > state.first,
                ) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "上个月") }
                IconButton(onClick = { state.chooseMonth(next) }, enabled = month < state.last) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "下个月")
                }
            }
            Row(Modifier.padding(vertical = 6.dp)) {
                weekdays.forEach {
                    Text(
                        it, Modifier.weight(1f), fontSize = 12.sp, textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            repeat(weeks) { week ->
                Row {
                    repeat(weekdays.size) { column ->
                        val day = week * weekdays.size + column - offset + 1
                        if (day in 1..days) {
                            val date = LocalDate(month.year, month.month, day)
                            DayCell(state, date, result.byDate[date].orEmpty().size, Modifier.weight(1f))
                        } else {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DayCell(state: CalendarState, date: LocalDate, count: Int, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val selected = date == state.selected
    val today = date == state.today
    val ink = when {
        selected -> colors.onPrimary
        date < state.today -> colors.onSurface.copy(alpha = 0.36f)
        today -> colors.primary
        else -> colors.onSurface
    }
    val fill = when {
        selected -> colors.primary
        today -> colors.primaryContainer
        else -> Color.Transparent
    }
    Column(
        modifier.heightIn(min = 46.dp).clip(RoundedCornerShape(14.dp)).background(fill)
            .selectable(selected, enabled = date >= state.today, role = Role.Button) { state.select(date) }
            .semantics { contentDescription = "${date.month.number}月${date.day}日，${count}部预告" },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            date.day.toString(), color = ink, fontSize = 15.sp, lineHeight = 19.sp,
            fontWeight = if (count > 0 || today || selected) FontWeight.Bold else FontWeight.Normal,
        )
        if (count > 0) {
            Text("${count}部", fontSize = 10.sp, lineHeight = 13.sp, color = if (selected) ink else colors.primary)
        }
    }
}

@Composable
private fun SavedList(
    state: CalendarState, session: Listening, saved: List<SavedPreview>,
    open: (Announcement) -> Unit, onOpen: (Work) -> Unit,
) {
    val library = session.library
    val links = LocalUriHandler.current
    var linkError by remember { mutableStateOf(false) }
    val notices = state.section == CalendarSection.NOTICES
    val following = if (!notices) emptyList() else library.followNotices.asReversed()
        .filter { library.visible(it.work) }.sortedByDescending { it.unread }
    val entries = if (notices) saved.filter { it.released }.sortedByDescending { it.unread } else saved
    LazyColumn(
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (notices && (saved.isNotEmpty() || library.follows.isNotEmpty() || following.isNotEmpty())) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = {
                        session.preferences { current ->
                            current.copy(
                                followNotices = current.followNotices.map {
                                    if (current.visible(it.work)) it.copy(unread = false) else it
                                },
                                previews = current.previews.map {
                                    if (current.visible(it.work)) it.copy(unread = false) else it
                                },
                            )
                        }
                    }) { Text("全部标为已读") }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { state.refreshNotices++ }, enabled = !state.checking) {
                        Text(if (state.checking) "检查中…" else "检查更新")
                    }
                }
                if (state.failures > 0) Caption("${state.failures} 项查询失败，请稍后重试。")
            }
        }
        if (linkError) item { Caption("无法打开 DLsite，请检查浏览器设置。") }
        items(following, key = { it.key }) { notice ->
            Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.fillMaxWidth().clickable {
                    session.preferences { current ->
                        current.copy(followNotices = current.followNotices.map {
                            if (it.key == notice.key) it.copy(unread = false) else it
                        })
                    }
                    if (notice.dlsite == null) {
                        onOpen(notice.work)
                    } else {
                        val url = notice.productUrl()
                        if (url == null) linkError = true else try {
                            links.openUri(url)
                        } catch (_: IllegalArgumentException) {
                            linkError = true
                        }
                    }
                }.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val origin = if (notice.dlsite == null) notice.work.source.label else "DLsite"
                    Caption((if (notice.unread) "未读 · " else "") + origin + " · " + notice.creators.joinToString { it.name })
                    Text(notice.work.title, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        if (entries.isEmpty() && following.isEmpty()) {
            item { Message(if (notices) "关注的社团或声优有新作、收藏的预告开售后，会在这里提醒你。" else "点开预告，即可收藏感兴趣的作品。") }
        }
        items(entries, key = { it.work.number }) { PreviewCard(it.work, it, open) }
    }
}

@Composable
private fun PreviewCard(work: Announcement, saved: SavedPreview?, open: (Announcement) -> Unit) {
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            Modifier.fillMaxWidth().clickable { open(work) }.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Cover(work.number, work.coverUrl, Modifier.size(84.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                val status = when {
                    saved?.unread == true -> "新作已开售"
                    saved?.released == true -> "已开售"
                    else -> work.label + if (saved != null) " · 已收藏" else ""
                }
                Text(status, color = MaterialTheme.colorScheme.primary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(work.title, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (work.circle.isNotEmpty()) Caption(work.circle)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PreviewSheet(work: Announcement, saved: SavedPreview?, catalog: Catalog, toggle: () -> Unit, dismiss: () -> Unit) {
    val links = LocalUriHandler.current
    var failed by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(start = 22.dp, end = 22.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Cover(work.number, work.coverUrl, Modifier.size(96.dp))
                Column(Modifier.weight(1f)) {
                    Caption(work.number)
                    Text(work.title, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
            }
            if (work.circle.isNotBlank()) Text(work.circle, fontWeight = FontWeight.SemiBold)
            if (work.actors.isNotEmpty()) Caption("声优 · " + work.actors.joinToString("、"))
            Caption(if (saved?.released == true) "已开售" else "预计 ${work.label}发售 · 日本时间")
            if (work.description.isNotBlank()) Text(work.description, fontSize = 15.sp, lineHeight = 22.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = toggle) {
                    if (saved != null) Icon(Icons.Default.Check, null, Modifier.size(18.dp))
                    Text(if (saved == null) "收藏预告" else "取消收藏")
                }
                TextButton(onClick = {
                    val url = if (saved?.released == true) work.url.replace("/announce/", "/work/") else work.url
                    try {
                        links.openUri(url)
                    } catch (_: IllegalArgumentException) {
                        failed = true
                    }
                }) { Text("在 DLsite 查看") }
            }
            val address = if (saved?.released == true) work.url.replace("/announce/", "/work/") else work.url
            Introduction(work.number, address, catalog)
            if (failed) Caption("无法打开 DLsite，请检查浏览器设置。")
        }
    }
}
