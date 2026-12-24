package io.github.otoha.ios

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.time.Clock
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.plus
import kotlinx.datetime.todayIn

private const val CHART_WEEKS = 16
private const val DAYS_PER_WEEK = 7

internal fun LocalDate.monday(): LocalDate = plus(1 - dayOfWeek.isoDayNumber, DateTimeUnit.DAY)

internal fun Library.weeklyRanking(day: LocalDate, actors: Boolean): List<Pair<String, Long>> {
    val monday = day.monday()
    val totals = mutableMapOf<String, Long>()
    repeat(DAYS_PER_WEEK) { index ->
        val date = monday.plus(index, DateTimeUnit.DAY)
        for ((key, duration) in activity.byDay[date.toString()].orEmpty()) {
            val work = activity.works[key] ?: continue
            if (work.restricted && !showRestricted) continue
            val names = if (actors) work.actors else listOf(work.circle)
            for (name in names.map(String::trim).filter(String::isNotEmpty).distinct()) {
                totals[name] = totals.getOrElse(name) { 0L } + duration
            }
        }
    }
    return totals.toList().sortedWith(compareByDescending<Pair<String, Long>> { it.second }.thenBy { it.first })
}

@Composable
internal fun ActivityScreen(library: Library, open: (Work) -> Unit) {
    val today = Clock.System.todayIn(TimeZone.currentSystemDefault())
    val activity = library.activity
    val totals = remember(activity) { activity.byDay.mapValues { it.value.values.sum() } }
    var day by remember { mutableStateOf(today) }
    var actors by remember { mutableStateOf(true) }
    val monday = day.monday()
    val week = (0 until DAYS_PER_WEEK).map { monday.plus(it, DateTimeUnit.DAY) }
    val ranking = remember(activity, library.showRestricted, monday, actors) { library.weeklyRanking(day, actors) }
    val daily = activity.byDay[day.toString()].orEmpty().entries.sortedByDescending { it.value }
    val works = remember(library.recent, library.favorites, library.playlists) {
        (library.favorites + library.playlists.flatMap { it.works } + library.recent.map { it.work }).associateBy { it.key }
    }
    LazyColumn(contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text("累计收听  ${clock(totals.values.sum())}", style = MaterialTheme.typography.titleLarge)
            Caption("${totals.size} 天有收听活动 · 点击方格查看当天明细")
            ActivityGrid(totals, day, today) { day = it }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { day = day.plus(-1, DateTimeUnit.DAY) }) { Text("前一天") }
                TextButton(onClick = { day = today }, modifier = Modifier.weight(1f)) { Text(day.toString()) }
                TextButton(onClick = { day = day.plus(1, DateTimeUnit.DAY) }, enabled = day < today) { Text("后一天") }
            }
            Text("每日明细 · ${clock(totals[day.toString()] ?: 0L)}", style = MaterialTheme.typography.titleMedium)
        }
        items(daily) { entry ->
            val work = activity.works[entry.key]
            val playable = works[entry.key]?.takeIf(library::visible)
            val hidden = work == null || work.restricted && !library.showRestricted
            Row(
                Modifier.fillMaxWidth().clickable(enabled = playable != null && !hidden) { playable?.let(open) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Caption(if (hidden) "已隐藏的作品" else work.title, Modifier.weight(1f))
                Text(clock(entry.value))
            }
        }
        item {
            Text("声优与社团周榜", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { day = day.plus(-1, DateTimeUnit.WEEK) }) { Text("上周") }
                Caption("$monday 起 · ${clock(week.sumOf { totals[it.toString()] ?: 0L })}", Modifier.weight(1f))
                TextButton(onClick = { day = monday.plus(1, DateTimeUnit.WEEK) }, enabled = week.last() < today) { Text("下周") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(actors, onClick = { actors = true }, label = { Text("声优") })
                FilterChip(!actors, onClick = { actors = false }, label = { Text("社团") })
            }
            if (ranking.isEmpty()) Caption("本周暂无可显示的收听记录")
        }
        items(ranking.size) { index ->
            val (name, duration) = ranking[index]
            Row {
                Text("${index + 1}   $name", Modifier.weight(1f))
                Text(clock(duration))
            }
        }
    }
}

@Composable
private fun ActivityGrid(totals: Map<String, Long>, day: LocalDate, today: LocalDate, select: (LocalDate) -> Unit) {
    val lastWeek = today.monday()
    val firstWeek = lastWeek.plus(1 - CHART_WEEKS, DateTimeUnit.WEEK)
    val end = if (day < firstWeek) day.monday() else lastWeek
    val maximum = totals.values.maxOrNull()?.coerceAtLeast(1L) ?: 1L
    val colors = MaterialTheme.colorScheme
    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        repeat(CHART_WEEKS) { week ->
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val start = end.plus(week + 1 - CHART_WEEKS, DateTimeUnit.WEEK)
                repeat(DAYS_PER_WEEK) { index ->
                    val date = start.plus(index, DateTimeUnit.DAY)
                    val duration = totals[date.toString()] ?: 0L
                    val color = when {
                        day == date -> colors.primary
                        duration == 0L -> colors.surfaceVariant
                        else -> colors.primary.copy(alpha = 0.2f + 0.6f * duration / maximum)
                    }
                    if (date <= today) Spacer(
                        Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(4.dp)).background(color)
                            .semantics { contentDescription = "$date · ${clock(duration)}" }
                            .clickable { select(date) },
                    )
                }
            }
        }
    }
}
