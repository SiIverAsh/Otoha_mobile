package io.github.otoha.mobile

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.withSaveLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.otoha.core.DlsiteAnnouncement
import java.time.Duration
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZonedDateTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

private enum class CalendarSection(val label: String) {
    SCHEDULE("发售预告"),
    SAVED("预告收藏"),
    UPDATES("新作提醒"),
}

private enum class CalendarStore(val path: String, val label: String) {
    HOME("home", "全年龄"),
    MANIAX("maniax", "男性向"),
    GIRLS("girls", "女性向"),
    BL("bl", "BL"),
}

private val weekdays = listOf("一", "二", "三", "四", "五", "六", "日")
private const val LAST_MONTH_OFFSET = 11L
private val DayCorner = 14.dp
private val DayCountLineHeight = 14.sp
private const val DAY_REVEAL_MS = 150
private val DaySlide = spring<Offset>(
    dampingRatio = Spring.DampingRatioNoBouncy,
    stiffness = Spring.StiffnessMediumLow,
    // Positions are in cells, so a pixel-sized threshold would snap too early.
    visibilityThreshold = Offset(0.001f, 0.001f),
)

/** Keeps saved announcements and notices usable without loading the calendar. */
@Composable
internal fun ReleaseCalendarScreen(
    catalog: CalendarCatalog,
    personal: PersonalData,
    unreadCount: Int,
    onBookmark: (DlsiteAnnouncement, Boolean) -> Unit,
    onMessage: (String) -> Unit,
    updates: @Composable () -> Unit,
) {
    var section by rememberSaveable { mutableStateOf(CalendarSection.SCHEDULE) }
    val states = rememberSaveableStateHolder()
    val saved = remember(personal.calendarBookmarks, personal.showRestricted) {
        personal.calendarBookmarks.filter { it.visible(personal.showRestricted) }
            .associateBy { it.announcement.workNumber }
    }
    var preview by remember(personal.showRestricted) { mutableStateOf<DlsiteAnnouncement?>(null) }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CalendarSection.entries.forEach { item ->
                val count = if (item == CalendarSection.UPDATES && unreadCount > 0) " · $unreadCount" else ""
                OtohaFilterChip(
                    selected = section == item,
                    onClick = { section = item },
                    label = item.label + count,
                )
            }
        }
        states.SaveableStateProvider(section.name) {
            when (section) {
                CalendarSection.UPDATES -> updates()
                CalendarSection.SAVED -> SavedPreviews(saved.values.toList()) { preview = it }
                CalendarSection.SCHEDULE -> CalendarMonth(
                    catalog = catalog,
                    personal = personal,
                    saved = saved,
                    onOpen = { preview = it },
                )
            }
        }
    }
    preview?.let { work ->
        AnnouncementSheet(
            work = work,
            bookmark = saved[work.workNumber],
            catalog = catalog,
            onBookmark = onBookmark,
            onMessage = onMessage,
            onDismiss = { preview = null },
        )
    }
}

@Composable
private fun rememberReleaseDay(): LocalDate {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val today by produceState(LocalDate.now(releaseTimeZone), lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (isActive) {
                val now = ZonedDateTime.now(releaseTimeZone)
                value = now.toLocalDate()
                delay(Duration.between(now, value.plusDays(1).atStartOfDay(releaseTimeZone)).toMillis().coerceAtLeast(1))
            }
        }
    }
    return today
}

@Composable
private fun CalendarMonth(
    catalog: CalendarCatalog,
    personal: PersonalData,
    saved: Map<String, CalendarBookmark>,
    onOpen: (DlsiteAnnouncement) -> Unit,
) {
    val today = rememberReleaseDay()
    val current = YearMonth.from(today)
    val last = current.plusMonths(LAST_MONTH_OFFSET)
    var chosenMonth by rememberSaveable { mutableStateOf<YearMonth?>(null) }
    val month = chosenMonth?.coerceAtMost(last) ?: current
    var store by rememberSaveable { mutableStateOf(CalendarStore.HOME) }
    val storefront = if (personal.showRestricted) store else CalendarStore.HOME
    var following by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    var selectedPeriod by rememberSaveable(month, storefront) { mutableStateOf<Int?>(null) }
    val period = selectedPeriod
    val day = selected?.takeIf { YearMonth.from(it) == month && it >= today }
    val query = CalendarQuery(month, storefront.path, today)
    var results by remember(query) { mutableStateOf(CalendarResults()) }
    var request by remember(query) { mutableIntStateOf(0) }
    LaunchedEffect(query, request) {
        val refresh = request > 0 && !results.failed
        results = results.copy(loading = true, failures = emptyList())
        catalog.load(query, refresh) { results = it }
    }
    val schedule = remember(results.works, personal.showRestricted, personal.follows, following, today, saved) {
        val announcements = results.works.map { work ->
            if (saved[work.workNumber]?.released == true) work.onSale() else work
        }
        CalendarSchedule(announcements, personal.showRestricted, personal.follows, following, today)
    }
    val wholeMonth = day == null && period == null
    val works = when {
        day != null -> schedule.byDate[day].orEmpty()
        period != null -> schedule.releasedBySeason[period].orEmpty()
        else -> schedule.dated
    }
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "month") {
            MonthGrid(
                query = query,
                selected = day,
                schedule = schedule,
                onMonth = {
                    chosenMonth = it.takeUnless { target -> target == current }
                    selected = null
                },
                onSelect = {
                    selectedPeriod = null
                    selected = if (day == it) null else it
                },
                onToday = {
                    selectedPeriod = null
                    chosenMonth = null
                    selected = today
                },
            )
        }
        item(key = "options") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (personal.showRestricted) {
                    StorefrontPicker(storefront) { store = it }
                } else {
                    Text("DLsite · 全年龄", style = MaterialTheme.typography.labelLarge)
                }
                Spacer(Modifier.weight(1f))
                OtohaFilterChip(following, onClick = { following = !following }, label = "只看关注")
                if (results.loading) {
                    CircularProgressIndicator(Modifier.padding(horizontal = 18.dp).size(18.dp), strokeWidth = 2.dp)
                } else {
                    OtohaTextButton(onClick = { request++ }, label = if (results.failed) "重试" else "刷新")
                }
            }
            if (schedule.releasedBySeason.isNotEmpty() || period != null) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("发售记录", style = MaterialTheme.typography.labelLarge)
                    seasonStarts.forEach { start ->
                        val count = schedule.releasedBySeason[start].orEmpty().size
                        if (count > 0 || period == start) {
                            OtohaFilterChip(
                                selected = period == start,
                                onClick = {
                                    selected = null
                                    selectedPeriod = if (period == start) null else start
                                },
                                label = "${calendarSeasonLabel(start)} · $count",
                            )
                        }
                    }
                }
            }
            results.failures.forEach { failure ->
                val label = calendarSeasonLabel(failure.season)
                Text(
                    "${label}第 ${failure.page} 页加载失败 · ${failure.reason}",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (results.skippedCount > 0) {
                Text(
                    "已跳过 ${results.skippedCount} 条格式异常的预告",
                    color = MaterialTheme.colorScheme.secondary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        if (month >= current || !wholeMonth) item(key = "day-heading") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val label = when {
                    day != null -> "${day.monthValue}月${day.dayOfMonth}日"
                    period != null -> "${calendarSeasonLabel(period)} · 已发售"
                    else -> "即将发售"
                }
                CalendarHeading("$label · ${works.size} 部", Modifier.weight(1f))
                if (!wholeMonth) {
                    OtohaTextButton(onClick = {
                        selected = null
                        selectedPeriod = null
                    }, label = "查看整月")
                } else {
                    Text("预计日期 · 日本时间", style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary)
                }
            }
        }
        if (
            works.isEmpty() &&
            (!wholeMonth || (schedule.pending.isEmpty() && schedule.releasedBySeason.isEmpty())) &&
            !results.failed
        ) {
            item(key = "empty") {
                EmptyState(
                    when {
                        results.loading -> "正在加载音声预告…"
                        following && personal.follows.isEmpty() -> "关注社团或声优后，就能在这里查看他们的预告。"
                        following -> "所选时间暂无关注的社团或声优预告"
                        day != null -> "这一天暂无音声预告"
                        period != null -> "这一旬暂无已发售作品"
                        else -> "这个月暂无音声预告"
                    },
                )
            }
        }
        items(works, key = { it.workNumber }) { work ->
            AnnouncementCard(work, saved = work.workNumber in saved, onOpen = { onOpen(work) })
        }
        if (wholeMonth && schedule.pending.isNotEmpty()) {
            item(key = "pending") { CalendarHeading("具体日期待定 · ${schedule.pending.size} 部") }
            items(schedule.pending, key = { it.workNumber }) { work ->
                AnnouncementCard(work, saved = work.workNumber in saved, onOpen = { onOpen(work) })
            }
        }
        if (wholeMonth) {
            // Released works only know their period, so they group by period
            // instead of landing on a specific day.
            schedule.releasedBySeason.forEach { (season, releasedWorks) ->
                item(key = "released-$season") {
                    CalendarHeading(
                        "${month.monthValue}月${calendarSeasonLabel(season)} · 已发售 · ${releasedWorks.size} 部",
                    )
                }
                items(releasedWorks, key = { it.workNumber }) { work ->
                    AnnouncementCard(work, saved = work.workNumber in saved, onOpen = { onOpen(work) })
                }
            }
        }
    }
}

@Composable
private fun StorefrontPicker(store: CalendarStore, onSelect: (CalendarStore) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OtohaTextButton(onClick = { expanded = true }, label = "DLsite · ${store.label} ▾")
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            CalendarStore.entries.forEach { item ->
                DropdownMenuItem(text = { Text(item.label) }, onClick = {
                    expanded = false
                    onSelect(item)
                })
            }
        }
    }
}

@Composable
private fun CalendarHeading(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier.semantics { heading() },
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun MonthGrid(
    query: CalendarQuery,
    selected: LocalDate?,
    schedule: CalendarSchedule,
    onMonth: (YearMonth) -> Unit,
    onSelect: (LocalDate) -> Unit,
    onToday: () -> Unit,
) {
    val month = query.month
    val current = YearMonth.from(query.today)
    val offset = month.atDay(1).dayOfWeek.value - 1
    val weeks = (offset + month.lengthOfMonth() + weekdays.lastIndex) / weekdays.size
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.frostedSurface,
        border = MaterialTheme.colorScheme.panelBorder,
    ) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                CalendarHeading("${month.year}年${month.monthValue}月", Modifier.weight(1f).padding(start = 8.dp))
                OtohaTextButton(onClick = onToday, label = "今天")
                OtohaIconButton(onClick = { onMonth(month.minusMonths(1)) }, enabled = month > YearMonth.of(1, 1)) {
                    Icon(painterResource(R.drawable.ic_player_expand), "上个月", Modifier.rotate(90f))
                }
                OtohaIconButton(
                    onClick = { onMonth(month.plusMonths(1)) },
                    enabled = month < current.plusMonths(LAST_MONTH_OFFSET),
                ) {
                    Icon(painterResource(R.drawable.ic_player_expand), "下个月", Modifier.rotate(-90f))
                }
            }
            // Historical announcements only have a period. Use the period controls below the header.
            if (month < current) return@Column
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                weekdays.forEach {
                    Text(it, Modifier.weight(1f), textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
                }
            }
            val highlight = key(month) { Modifier.dayHighlight(query, selected, offset, weeks) }
            Column(highlight) {
                repeat(weeks) { week ->
                    Row(Modifier.fillMaxWidth()) {
                        repeat(weekdays.size) { column ->
                            val day = week * weekdays.size + column - offset + 1
                            if (month.isValidDay(day)) {
                                val date = month.atDay(day)
                                CalendarCell(
                                    date = date,
                                    today = query.today,
                                    selected = selected == date,
                                    count = schedule.byDate[date].orEmpty().size,
                                    modifier = Modifier.weight(1f),
                                    onClick = { onSelect(date) },
                                )
                            } else Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

/** Tracks the selected day in grid coordinates so resizing never moves the target. */
@Composable
private fun Modifier.dayHighlight(
    query: CalendarQuery,
    selected: LocalDate?,
    offset: Int,
    weeks: Int,
): Modifier {
    fun slot(date: LocalDate): Offset {
        val index = offset + date.dayOfMonth - 1
        return Offset((index % weekdays.size).toFloat(), (index / weekdays.size).toFloat())
    }

    val today = query.today.takeIf { YearMonth.from(it) == query.month }?.let(::slot)
    val target = selected?.let(::slot)
    val position = remember { Animatable(target ?: today ?: Offset.Zero, Offset.VectorConverter) }
    val reveal by animateFloatAsState(
        targetValue = if (selected == null) 0f else 1f,
        animationSpec = tween(DAY_REVEAL_MS),
        label = "Calendar day reveal",
    )
    if (target != null) {
        LaunchedEffect(target) {
            if (reveal == 0f) position.snapTo(today ?: target)
            position.animateTo(target, DaySlide)
        }
    }
    val colors = MaterialTheme.colorScheme
    return drawWithCache {
        val cell = Size(size.width / weekdays.size, size.height / weeks)
        val radius = CornerRadius(DayCorner.toPx())
        val mask = Path()
        val ink = Paint().apply { colorFilter = ColorFilter.tint(colors.onPrimary) }
        fun origin(slot: Offset): Offset {
            val column = if (layoutDirection == LayoutDirection.Rtl) weekdays.lastIndex - slot.x else slot.x
            return Offset(column * cell.width, slot.y * cell.height)
        }
        onDrawWithContent {
            if (today != null) drawRoundRect(colors.primaryContainer, origin(today), cell, radius)
            drawContent()
            if (reveal <= 0f) return@onDrawWithContent
            val bounds = Rect(origin(position.value) + cell.center * (1f - reveal), cell * reveal)
            mask.reset()
            mask.addRoundRect(RoundRect(bounds, radius))
            // Invert only the part of a label covered by the moving highlight.
            clipPath(mask) {
                drawRect(colors.primary, bounds.topLeft, bounds.size)
                drawContext.canvas.withSaveLayer(bounds, ink) { this@onDrawWithContent.drawContent() }
            }
        }
    }
}

@Composable
private fun CalendarCell(
    date: LocalDate,
    today: LocalDate,
    selected: Boolean,
    count: Int,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val ink = if (date < today) colors.onSurface.copy(alpha = 0.35f) else colors.onSurface
    // Reserve equal space above and below the number, even on days without previews.
    val countSpace = with(LocalDensity.current) { DayCountLineHeight.toDp() }
    Box(
        modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(DayCorner))
            .selectable(selected, enabled = date >= today, role = Role.Button, onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = "${date.monthValue}月${date.dayOfMonth}日，${count}部预告"
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            date.dayOfMonth.toString(),
            modifier = Modifier.padding(vertical = countSpace),
            color = ink,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (count > 0 || date == today) FontWeight.Bold else FontWeight.Normal,
        )
        if (count > 0) {
            Text(
                "${count}部",
                modifier = Modifier.align(Alignment.BottomCenter),
                color = colors.secondary,
                style = MaterialTheme.typography.labelSmall,
                lineHeight = DayCountLineHeight,
                maxLines = 1,
            )
        }
    }
}
