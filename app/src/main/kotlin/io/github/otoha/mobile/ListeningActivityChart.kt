package io.github.otoha.mobile

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.otoha.core.ContentRating
import io.github.otoha.core.WorkSummary
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters

private const val MINUTE_MS = 60_000L
private const val DAYS_PER_WEEK = 7
internal const val DEFAULT_HEATMAP_WEEKS = 20
private const val PANEL_DURATION_MS = 240
private val CellShape = RoundedCornerShape(3.dp)
private val CellSize = 14.dp
private val CellHitSize = 18.dp
private val CellGap = 3.dp
private val MiniCellShape = RoundedCornerShape(2.dp)
private val MiniCellSize = 5.dp
private val MiniCellGap = 1.5.dp
private val ExpandSizeSpec = tween<IntSize>(PANEL_DURATION_MS, easing = FastOutSlowInEasing)
private val ExpandFloatSpec = tween<Float>(PANEL_DURATION_MS, easing = FastOutSlowInEasing)
private val WeekdayRows = listOf("一", "", "三", "", "五", "", "日")

/** Fixed thresholds let readers compare contribution-style colors across weeks and years. */
internal enum class ListeningBand(
    val minimumMs: Long,
    val fill: Color,
    val lightFill: Color,
    val ink: Color,
) {
    NONE(0L, Color(0xFF2D2B36), Color(0xFFEBE8F4), Color.White),
    SHORT(1L, Color(0xFF5D4C80), Color(0xFFD5C6F5), Color.White),
    QUARTER_HOUR(15 * MINUTE_MS, Color(0xFF8871B5), Color(0xFFB39AE8), Color.Black),
    HOUR(60 * MINUTE_MS, Color(0xFFB398E3), Color(0xFF8E6FD4), Color.Black),
    TWO_HOURS(120 * MINUTE_MS, Color(0xFFE2C8FF), Color(0xFF6948B8), Color.Black);

    fun cellColor(darkTheme: Boolean): Color = if (darkTheme) fill else lightFill

    companion object {
        fun forDuration(ms: Long): ListeningBand = entries.last { ms >= it.minimumMs }
    }
}

/** Returns complete Monday-first weeks for one month, leaving cells outside the month empty. */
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

/**
 * Builds Monday-first week columns like GitHub's contribution graph.
 * When [year] is null, shows the trailing [recentWeeks] ending on the week containing [today].
 * When [year] is specified, shows every week overlapping that calendar year (up to [today] for the current year).
 */
internal fun listeningContributionWeeks(
    today: LocalDate,
    year: Int? = null,
    recentWeeks: Int = DEFAULT_HEATMAP_WEEKS,
): List<List<LocalDate?>> {
    if (year == null) {
        val currentMonday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val firstMonday = currentMonday.minusWeeks((recentWeeks - 1).coerceAtLeast(0).toLong())
        return List(recentWeeks.coerceAtLeast(1)) { weekIndex ->
            val weekStart = firstMonday.plusWeeks(weekIndex.toLong())
            List(DAYS_PER_WEEK) { dayOffset -> weekStart.plusDays(dayOffset.toLong()) }
        }
    }
    val startOfYear = LocalDate.of(year, 1, 1)
    val endOfRange = if (year == today.year) today else LocalDate.of(year, 12, 31)
    val firstMonday = startOfYear.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val lastMonday = endOfRange.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val weekCount = ((lastMonday.toEpochDay() - firstMonday.toEpochDay()) / DAYS_PER_WEEK).toInt() + 1
    return List(weekCount.coerceAtLeast(1)) { weekIndex ->
        val weekStart = firstMonday.plusWeeks(weekIndex.toLong())
        List(DAYS_PER_WEEK) { dayOffset ->
            val candidate = weekStart.plusDays(dayOffset.toLong())
            candidate.takeIf { it.year == year }
        }
    }
}

internal fun availableListeningYears(dailyListeningMs: Map<String, Long>, today: LocalDate): List<Int> {
    val recordedYears = dailyListeningMs.keys.mapNotNull { key ->
        key.take(4).toIntOrNull()?.takeIf { it in 1970..today.year }
    }
    return (recordedYears + today.year).distinct().sortedDescending()
}

private fun listeningDurationLabel(ms: Long): String =
    if (ms in 1L..999L) "不足1秒" else PlayerInfo.formatDuration(ms)

/**
 * Compact GitHub-style listening activity button and expandable contribution heatmap.
 * Collapsed by default so the Recent page stays clean; tapping the GitHub-grid calendar button reveals the graph.
 */
@Composable
internal fun ListeningActivityChart(
    history: PersonalData,
    today: LocalDate,
    onOpenWork: (WorkSummary) -> Unit,
    initiallyExpanded: Boolean = false,
) {
    val dailyListeningMs = history.dailyListeningMs
    val darkTheme = history.themeMode.usesDarkColors(isSystemInDarkTheme())
    var expanded by rememberSaveable { mutableStateOf(initiallyExpanded) }
    var selectedYear by rememberSaveable { mutableStateOf<Int?>(null) }
    var chosenDay by rememberSaveable { mutableStateOf<String?>(null) }
    var yearPickerOpen by rememberSaveable { mutableStateOf(false) }
    var dayOpen by rememberSaveable { mutableStateOf(false) }

    val clampedYear = selectedYear?.takeIf { it <= today.year }
    val weeks = remember(today, clampedYear) {
        listeningContributionWeeks(today = today, year = clampedYear)
    }
    val date = remember(chosenDay, today, clampedYear) {
        val parsed = chosenDay?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            ?.takeIf { it <= today && (clampedYear == null || it.year == clampedYear) }
        parsed ?: if (clampedYear == null || clampedYear == today.year) {
            today
        } else {
            LocalDate.of(clampedYear, 12, 31)
        }
    }

    val activeDaysCount = remember(weeks, dailyListeningMs, today) {
        weeks.flatten().count { day -> day != null && day <= today && (dailyListeningMs[day.toString()] ?: 0L) > 0L }
    }
    val rangeLabel = if (clampedYear == null) "近 $DEFAULT_HEATMAP_WEEKS 周" else "${clampedYear}年"
    val buttonPress = rememberButtonPress()
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = ExpandFloatSpec,
        label = "activity chevron",
    )

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(buttonPress.modifier)
                    .clickable(
                        interactionSource = buttonPress.interactionSource,
                        indication = androidx.compose.material3.ripple(),
                        role = Role.Button,
                        onClickLabel = if (expanded) "收起收听活动图" else "展开收听活动图",
                        onClick = { expanded = !expanded },
                    )
                    .semantics {
                        contentDescription = "收听活动日历"
                        stateDescription = if (expanded) "已展开" else "已折叠"
                    }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        "累计收听 · ${PlayerInfo.formatDuration(history.listeningTimeMs)}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    val todayMs = dailyListeningMs[today.toString()] ?: 0L
                    val subtitle = if (todayMs > 0L) {
                        "今天收听 ${listeningDurationLabel(todayMs)} · 点右侧活动图查看每日记录"
                    } else {
                        "点右侧日历格展开 GitHub 风格收听热力图"
                    }
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.background.copy(alpha = 0.65f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        MiniContributionBadge(dailyListeningMs, today, darkTheme)
                        Text(
                            "活动图",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Icon(
                            painterResource(R.drawable.ic_player_expand),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(15.dp).graphicsLayer { rotationZ = chevronRotation },
                        )
                    }
                }
            }

            val contentSemantics = if (expanded) Modifier else Modifier.clearAndSetSemantics { hideFromAccessibility() }
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(ExpandSizeSpec, expandFrom = Alignment.Top) + fadeIn(ExpandFloatSpec),
                exit = shrinkVertically(ExpandSizeSpec, shrinkTowards = Alignment.Top) + fadeOut(ExpandFloatSpec),
            ) {
                Column(
                    modifier = contentSemantics
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "$rangeLabel · 活跃 $activeDaysCount 天",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OtohaTextButton(
                            onClick = { yearPickerOpen = true },
                            label = "$rangeLabel ▾",
                        )
                    }

                    ContributionHeatmapGrid(
                        weeks = weeks,
                        dailyListeningMs = dailyListeningMs,
                        today = today,
                        selectedDay = date,
                        darkTheme = darkTheme,
                        scrollKey = clampedYear ?: -1,
                        onSelectDay = { clicked ->
                            chosenDay = clicked.toString()
                            dayOpen = true
                        },
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        val dayLabel = when (date) {
                            today -> "今天"
                            else -> if (date.year == today.year) {
                                "${date.monthValue}月${date.dayOfMonth}日"
                            } else {
                                "${date.year}年${date.monthValue}月${date.dayOfMonth}日"
                            }
                        }
                        val duration = listeningDurationLabel(dailyListeningMs[date.toString()] ?: 0L)
                        Text(
                            "$dayLabel · 收听 $duration",
                            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        HeatmapLegend(darkTheme)
                    }
                }
            }
        }
    }

    if (yearPickerOpen) {
        ListeningRangePicker(
            years = remember(dailyListeningMs, today) { availableListeningYears(dailyListeningMs, today) },
            selectedYear = clampedYear,
            onDismiss = { yearPickerOpen = false },
            onSelectYear = { pickedYear ->
                selectedYear = pickedYear
                chosenDay = null
                yearPickerOpen = false
            },
        )
    }
    if (dayOpen) {
        ListeningDayDetails(date, history, onDismiss = { dayOpen = false }) { work ->
            dayOpen = false
            onOpenWork(work)
        }
    }
}

/** Miniature 4x3 GitHub-style matrix inside the calendar toggle button, reflecting recent days. */
@Composable
private fun MiniContributionBadge(
    dailyListeningMs: Map<String, Long>,
    today: LocalDate,
    darkTheme: Boolean,
) {
    val startDay = remember(today) { today.minusDays(11) }
    Row(
        modifier = Modifier.clearAndSetSemantics {},
        horizontalArrangement = Arrangement.spacedBy(MiniCellGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(4) { col ->
            Column(verticalArrangement = Arrangement.spacedBy(MiniCellGap)) {
                repeat(3) { row ->
                    val day = startDay.plusDays((col * 3 + row).toLong())
                    val band = ListeningBand.forDuration(dailyListeningMs[day.toString()] ?: 0L)
                    Box(
                        Modifier
                            .size(MiniCellSize)
                            .background(band.cellColor(darkTheme), MiniCellShape),
                    )
                }
            }
        }
    }
}

@Composable
private fun HeatmapLegend(darkTheme: Boolean) {
    Row(
        modifier = Modifier.clearAndSetSemantics {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text("少", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ListeningBand.entries.forEach { band ->
            Box(
                Modifier
                    .size(10.dp)
                    .background(band.cellColor(darkTheme), RoundedCornerShape(2.dp)),
            )
        }
        Text("多", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ContributionHeatmapGrid(
    weeks: List<List<LocalDate?>>,
    dailyListeningMs: Map<String, Long>,
    today: LocalDate,
    selectedDay: LocalDate,
    darkTheme: Boolean,
    scrollKey: Int,
    onSelectDay: (LocalDate) -> Unit,
) {
    val scrollState = rememberScrollState()
    LaunchedEffect(scrollKey, weeks.size) {
        scrollState.scrollTo(scrollState.maxValue)
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Bottom,
    ) {
        Column(
            modifier = Modifier.padding(end = 6.dp).clearAndSetSemantics {},
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            Spacer(Modifier.height(16.dp))
            WeekdayRows.forEach { label ->
                Box(
                    modifier = Modifier.height(CellHitSize),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    if (label.isNotEmpty()) {
                        Text(
                            label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        Row(
            modifier = Modifier.weight(1f).horizontalScroll(scrollState),
            horizontalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            weeks.forEachIndexed { weekIndex, week ->
                val monthHeader = remember(weekIndex, weeks) { monthHeaderForWeek(weeks, weekIndex) }
                Column(horizontalAlignment = Alignment.Start) {
                    Box(
                        modifier = Modifier.height(16.dp).clearAndSetSemantics {},
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (monthHeader != null) {
                            Text(
                                monthHeader,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                softWrap = false,
                                maxLines = 1,
                            )
                        }
                    }
                    week.forEach { day ->
                        if (day == null) {
                            Spacer(Modifier.size(CellHitSize))
                        } else {
                            ContributionCell(
                                day = day,
                                durationMs = dailyListeningMs[day.toString()] ?: 0L,
                                today = today,
                                selected = day == selectedDay,
                                darkTheme = darkTheme,
                                onClick = { onSelectDay(day) },
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun monthHeaderForWeek(weeks: List<List<LocalDate?>>, weekIndex: Int): String? {
    val firstInWeek = weeks[weekIndex].firstOrNull { it != null } ?: return null
    if (weekIndex == 0) return "${firstInWeek.monthValue}月"
    val previousFirst = weeks[weekIndex - 1].firstOrNull { it != null }
    val monthStart = weeks[weekIndex].firstOrNull { it?.dayOfMonth == 1 }
    return when {
        monthStart != null -> "${monthStart.monthValue}月"
        previousFirst != null && previousFirst.monthValue != firstInWeek.monthValue -> "${firstInWeek.monthValue}月"
        else -> null
    }
}

@Composable
private fun ContributionCell(
    day: LocalDate,
    durationMs: Long,
    today: LocalDate,
    selected: Boolean,
    darkTheme: Boolean,
    onClick: () -> Unit,
) {
    val future = day > today
    val band = ListeningBand.forDuration(durationMs)
    val description = buildString {
        append("${day.year}年${day.monthValue}月${day.dayOfMonth}日")
        if (day == today) append("，今天")
        append(if (future) "，未来日期" else "，收听 ${listeningDurationLabel(durationMs)}")
    }
    val borderModifier = when {
        selected -> Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, CellShape)
        day == today -> Modifier.border(1.dp, MaterialTheme.colorScheme.outline, CellShape)
        else -> Modifier
    }
    val cellFill = if (future) {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.18f)
    } else {
        band.cellColor(darkTheme)
    }
    Box(
        modifier = Modifier
            .size(CellHitSize)
            .clip(CellShape)
            .selectable(
                selected = selected,
                enabled = !future,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(CellSize)
                .background(cellFill, CellShape)
                .then(borderModifier),
        )
    }
}

@Composable
private fun ListeningRangePicker(
    years: List<Int>,
    selectedYear: Int?,
    onDismiss: () -> Unit,
    onSelectYear: (Int?) -> Unit,
) {
    val options = listOf<Int?>(null) + years
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择活动时间范围") },
        text = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(options, key = { it ?: -1 }) { yearOption ->
                    val isSelected = yearOption == selectedYear
                    val label = if (yearOption == null) "最近 $DEFAULT_HEATMAP_WEEKS 周" else "${yearOption}年"
                    val colors = MaterialTheme.colorScheme
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (isSelected) colors.primaryContainer else Color.Transparent)
                            .selectable(
                                selected = isSelected,
                                role = Role.RadioButton,
                                onClick = { onSelectYear(yearOption) },
                            )
                            .semantics { contentDescription = label }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            label,
                            modifier = Modifier.weight(1f),
                            color = if (isSelected) colors.onPrimaryContainer else colors.onSurface,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        if (isSelected) {
                            Text("✓", color = colors.onPrimaryContainer)
                        }
                    }
                }
            }
        },
        confirmButton = { OtohaTextButton(onClick = onDismiss, label = "关闭") },
    )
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
