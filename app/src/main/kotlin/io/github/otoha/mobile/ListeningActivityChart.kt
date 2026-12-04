package io.github.otoha.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import io.github.otoha.core.ContentRating
import io.github.otoha.core.WorkSummary
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth

private const val MINUTE_MS = 60_000L
private const val DAYS_PER_WEEK = 7
private val DayShape = RoundedCornerShape(4.dp)
private val WeekdayLabels = listOf("一", "二", "三", "四", "五", "六", "日")

/** Fixed thresholds let readers compare colors across months. */
internal enum class ListeningBand(val minimumMs: Long, val fill: Color, val ink: Color) {
    NONE(0L, Color(0xFF44424B), Color.White),
    SHORT(1L, Color(0xFF695986), Color.White),
    QUARTER_HOUR(15 * MINUTE_MS, Color(0xFF9785BB), Color.Black),
    HOUR(60 * MINUTE_MS, Color(0xFFBDA5E3), Color.Black),
    TWO_HOURS(120 * MINUTE_MS, Color(0xFFE4CAFF), Color.Black);

    companion object {
        fun forDuration(ms: Long): ListeningBand = entries.last { ms >= it.minimumMs }
    }
}

/** Returns complete Monday-first weeks, leaving cells outside the displayed month empty. */
internal fun listeningCalendarWeeks(month: YearMonth): List<List<LocalDate?>> {
    val offset = month.atDay(1).dayOfWeek.value - 1
    val lastDay = month.lengthOfMonth()
    val weekCount = (offset + lastDay + DAYS_PER_WEEK - 1) / DAYS_PER_WEEK
    return List(weekCount) { week ->
        List(DAYS_PER_WEEK) { weekday ->
            val day = week * DAYS_PER_WEEK + weekday - offset + 1
            if (day in 1..lastDay) month.atDay(day) else null
        }
    }
}

private fun YearMonth.label(): String = "${year}年${monthValue}月"

private fun listeningDurationLabel(ms: Long): String =
    if (ms in 1L..999L) "不足1秒" else PlayerInfo.formatDuration(ms)

/** Displays one month of local listening history, including inactive days. */
@Composable
internal fun ListeningActivityChart(
    history: PersonalData,
    today: LocalDate,
    onOpenWork: (WorkSummary) -> Unit,
) {
    val dailyListeningMs = history.dailyListeningMs
    val currentMonth = YearMonth.from(today)
    var chosenDay by rememberSaveable { mutableStateOf<String?>(null) }
    val date = chosenDay?.let(LocalDate::parse)?.takeIf { it <= today } ?: today
    val month = YearMonth.from(date)
    var pickerOpen by rememberSaveable { mutableStateOf(false) }
    var dayOpen by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.widthIn(max = 304.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("每日收听", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            OtohaTextButton(onClick = { pickerOpen = true }, label = "${month.label()} ▾")
        }
        Row(Modifier.fillMaxWidth()) {
            WeekdayLabels.forEach { weekday ->
                Text(
                    weekday, Modifier.weight(1f), textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        remember(month) { listeningCalendarWeeks(month) }.forEach { week ->
            Row(Modifier.fillMaxWidth()) {
                week.forEach { day ->
                    if (day == null) Spacer(Modifier.weight(1f))
                    else ListeningDay(
                        day, dailyListeningMs[day.toString()] ?: 0L, today, date,
                        Modifier.weight(1f), onClick = {
                            chosenDay = day.toString()
                            dayOpen = true
                        },
                    )
                }
            }
        }
        val dayLabel = if (date == today) "今天" else "${date.monthValue}月${date.dayOfMonth}日"
        val duration = listeningDurationLabel(dailyListeningMs[date.toString()] ?: 0L)
        Text(
            "$dayLabel · 收听 $duration",
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    if (pickerOpen) {
        ListeningMonthPicker(currentMonth, month, onDismiss = { pickerOpen = false }) {
            chosenDay = if (it == currentMonth) null else it.atDay(1).toString()
            pickerOpen = false
        }
    }
    if (dayOpen) {
        ListeningDayDetails(date, history, onDismiss = { dayOpen = false }) { work ->
            dayOpen = false
            onOpenWork(work)
        }
    }
}

@Composable
private fun ListeningDayDetails(
    date: LocalDate,
    history: PersonalData,
    onDismiss: () -> Unit,
    onOpenWork: (WorkSummary) -> Unit,
) {
    val key = date.toString()
    val total = history.dailyListeningMs[key] ?: 0L
    val index = history.listeningWorkIndex
    val durations = index.byDay[key].orEmpty()
    val visibleWorks = durations.entries
        .map { (workKey, duration) -> index.works.getValue(workKey) to duration }
        .filter { (work, _) -> history.showRestricted || work.rating == ContentRating.GENERAL }
        .sortedByDescending { (_, duration) -> duration }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${date.year}年${date.monthValue}月${date.dayOfMonth}日") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("收听时长 · ${listeningDurationLabel(total)}", style = MaterialTheme.typography.titleSmall)
                when {
                    total == 0L -> Text("当天没有收听记录")
                    durations.isEmpty() -> Text("当天只记录了总时长")
                    else -> {
                        if (visibleWorks.isEmpty()) Text("当前分级设置下没有可显示的作品")
                        if (total > durations.values.sum()) Text("部分时长没有作品明细")
                        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                            items(visibleWorks, key = { (work, _) -> work.ref.key }) { (work, duration) ->
                                Column(
                                    Modifier.fillMaxWidth().clickable(role = Role.Button) { onOpenWork(work) }
                                        .padding(vertical = 8.dp),
                                ) {
                                    Text(work.title, style = MaterialTheme.typography.bodyLarge)
                                    Text(
                                        "${work.ref.source.displayName()} · ${listeningDurationLabel(duration)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { OtohaTextButton(onClick = onDismiss, label = "关闭") },
    )
}

@Composable
private fun ListeningDay(
    day: LocalDate,
    durationMs: Long,
    today: LocalDate,
    selectedDay: LocalDate,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val future = day > today
    val selected = day == selectedDay
    val band = ListeningBand.forDuration(durationMs)
    val description = buildString {
        append("${day.year}年${day.monthValue}月${day.dayOfMonth}日")
        if (day == today) append("，今天")
        append(if (future) "，未来日期" else "，收听 ${listeningDurationLabel(durationMs)}")
    }
    val outline = if (selected) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, DayShape) else Modifier
    Box(
        modifier.clip(DayShape)
            .selectable(selected = selected, enabled = !future, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
            .heightIn(min = 36.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.sizeIn(minWidth = 26.dp, minHeight = 26.dp)
                .background(if (future) Color.Transparent else band.fill, DayShape).then(outline),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                day.dayOfMonth.toString(),
                Modifier.clearAndSetSemantics {},
                style = MaterialTheme.typography.labelMedium,
                color = if (future) MaterialTheme.colorScheme.onSurfaceVariant else band.ink,
                textDecoration = if (day == today) TextDecoration.Underline else null,
            )
        }
    }
}

@Composable
private fun ListeningMonthPicker(
    currentMonth: YearMonth,
    selectedMonth: YearMonth,
    onDismiss: () -> Unit,
    onSelect: (YearMonth) -> Unit,
) {
    var year by rememberSaveable(selectedMonth.year, currentMonth.year) { mutableIntStateOf(selectedMonth.year) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择月份") },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    OtohaTextButton(onClick = { year-- }, label = "上一年", enabled = year > 1)
                    Text("${year}年", Modifier.weight(1f), textAlign = TextAlign.Center)
                    OtohaTextButton(onClick = { year++ }, label = "下一年", enabled = year < currentMonth.year)
                }
                Month.values().asList().chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth()) {
                        row.forEach { choice ->
                            val month = YearMonth.of(year, choice)
                            val selected = month == selectedMonth
                            val enabled = month <= currentMonth
                            val colors = MaterialTheme.colorScheme
                            val color = when {
                                !enabled -> colors.onSurface.copy(alpha = 0.38f)
                                selected -> colors.onPrimaryContainer
                                else -> colors.onSurface
                            }
                            Text(
                                "${choice.value}月",
                                Modifier.weight(1f).clip(DayShape)
                                    .background(if (selected) colors.primaryContainer else Color.Transparent)
                                    .selectable(selected = selected, enabled = enabled, role = Role.RadioButton,
                                        onClick = { onSelect(month) })
                                    .semantics { contentDescription = month.label() }
                                    .padding(vertical = 12.dp),
                                textAlign = TextAlign.Center, color = color,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { OtohaTextButton(onClick = onDismiss, label = "关闭") },
    )
}
