package io.github.otoha.mobile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.time.DayOfWeek
import java.time.LocalDate

/** Follows the current week until the listener selects a past week. */
@Composable
internal fun WeeklyListeningScreen(
    history: PersonalData,
    today: LocalDate,
    onBack: () -> Unit,
    onDisplaySettings: () -> Unit,
) {
    var selectedMonday by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    var showActors by rememberSaveable { mutableStateOf(true) }
    val currentMonday = today.with(DayOfWeek.MONDAY)
    val monday = selectedMonday?.takeIf { it < currentMonday } ?: currentMonday
    val isCurrentWeek = monday == currentMonday
    val week = remember(
        history.dailyListeningMs, history.listeningWorkIndex, history.showRestricted, monday, today,
    ) {
        weeklyListening(history, monday, today)
    }
    val ranking = if (showActors) week.actors else week.circles
    val credit = if (showActors) "声优" else "社团"
    val listState = key(monday, showActors) { rememberLazyListState() }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OtohaTextButton(onClick = onBack, label = "‹ 最近收听")
                Spacer(Modifier.weight(1f))
                OtohaTextButton(onClick = { selectedMonday = monday.minusWeeks(1) }, label = "‹ 上一周")
                OtohaTextButton(
                    onClick = { selectedMonday = monday.plusWeeks(1).takeIf { it < currentMonday } },
                    label = "下一周 ›",
                    enabled = !isCurrentWeek,
                )
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "收听周榜",
                    modifier = Modifier.weight(1f).semantics { heading() },
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                if (!isCurrentWeek) {
                    OtohaTextButton(onClick = { selectedMonday = null }, label = "回到本周")
                }
            }
        }
        item {
            WeekSummary(week, isCurrentWeek = isCurrentWeek, onDisplaySettings = onDisplaySettings)
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OtohaFilterChip(selected = showActors, onClick = { showActors = true }, label = "声优")
                    OtohaFilterChip(selected = !showActors, onClick = { showActors = false }, label = "社团")
                }
                if (ranking.entries.isNotEmpty()) {
                    Text(
                        "同名合并统计。共同署名时，各自计入作品的完整收听时长。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (ranking.uncreditedMs > 0L) {
                    Text(
                        "${listeningDurationLabel(ranking.uncreditedMs)} 缺少作品明细或${credit}署名，未计入榜单。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (ranking.entries.isEmpty()) {
            item {
                Text(
                    if (week.totalMs == 0L) "该周没有收听记录" else "该周没有可显示的${credit}记录",
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
        itemsIndexed(ranking.entries, key = { _, entry -> entry.name }) { index, entry ->
            RankingRow(index + 1, entry, week.totalMs)
        }
    }
}

@Composable
private fun WeekSummary(week: WeeklyListening, isCurrentWeek: Boolean, onDisplaySettings: () -> Unit) {
    val start = week.monday
    val end = start.with(DayOfWeek.SUNDAY)
    val range = buildString {
        append("${start.year}年${start.monthValue}月${start.dayOfMonth}日 – ")
        if (start.year != end.year) append("${end.year}年")
        append("${end.monthValue}月${end.dayOfMonth}日")
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = MaterialTheme.colorScheme.panelBorder,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                range,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.secondary,
            )
            val label = if (isCurrentWeek) "本周已听" else "整周收听"
            Text(
                "$label · ${listeningDurationLabel(week.totalMs)}",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
            if (week.hiddenMs > 0L) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "其中 ${listeningDurationLabel(week.hiddenMs)} 已按分级隐藏",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OtohaTextButton(onClick = onDisplaySettings, label = "分级设置")
                }
            }
        }
    }
}

@Composable
private fun RankingRow(position: Int, entry: ListeningRank, totalMs: Long) {
    Row(
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.secondaryContainer,
        ) {
            Text(
                position.toString(),
                modifier = Modifier.widthIn(min = 36.dp).padding(6.dp),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.labelLarge,
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(entry.name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                Text(
                    listeningDurationLabel(entry.durationMs),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            LinearProgressIndicator(
                progress = { entry.durationMs.toFloat() / totalMs.coerceAtLeast(entry.durationMs) },
                modifier = Modifier.fillMaxWidth().height(6.dp).clearAndSetSemantics {},
            )
        }
    }
}
