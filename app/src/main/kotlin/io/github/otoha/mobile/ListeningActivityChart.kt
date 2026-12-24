package io.github.otoha.mobile

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.otoha.core.ContentRating
import io.github.otoha.core.SourceId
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
    NONE(0L, Color(0xFF202020), Color(0xFFE8E8E8), Color.White),
    SHORT(1L, Color(0xFF3D3D3D), Color(0xFFC8C8C8), Color.White),
    QUARTER_HOUR(15 * MINUTE_MS, Color(0xFF666666), Color(0xFF999999), Color.Black),
    HOUR(60 * MINUTE_MS, Color(0xFF969696), Color(0xFF5C5C5C), Color.Black),
    TWO_HOURS(120 * MINUTE_MS, Color(0xFFD4D4D4), Color(0xFF242424), Color.Black);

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
 * Builds Monday-first week columns for the listening heatmap.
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

internal fun listeningDurationLabel(ms: Long): String =
    if (ms in 1L..999L) "不足1秒" else PlayerInfo.formatDuration(ms)

internal fun ListeningBand.summaryLabel(): String = when (this) {
    ListeningBand.NONE -> "暂无收听"
    ListeningBand.SHORT -> "轻度聆听"
    ListeningBand.QUARTER_HOUR -> "安静片刻"
    ListeningBand.HOUR -> "沉浸聆听"
    ListeningBand.TWO_HOURS -> "深度聆听"
}

private fun DayOfWeek.chineseLabel(): String = when (this) {
    DayOfWeek.MONDAY -> "星期一"
    DayOfWeek.TUESDAY -> "星期二"
    DayOfWeek.WEDNESDAY -> "星期三"
    DayOfWeek.THURSDAY -> "星期四"
    DayOfWeek.FRIDAY -> "星期五"
    DayOfWeek.SATURDAY -> "星期六"
    DayOfWeek.SUNDAY -> "星期日"
}

/**
 * Compact listening activity button and expandable heatmap.
 * Collapsed by default so the Recent page stays clean; tapping a day cell navigates to [ListeningDayScreen]
 * when [onOpenDay] is provided, or manages an internal subpage when used standalone.
 */
@Composable
internal fun ListeningActivityChart(
    history: PersonalData,
    today: LocalDate,
    onOpenWork: (WorkSummary) -> Unit,
    onOpenDay: ((LocalDate) -> Unit)? = null,
    onDisplaySettings: () -> Unit = {},
    initiallyExpanded: Boolean = false,
    onOpenWeek: (() -> Unit)? = null,
) {
    val dailyListeningMs = history.dailyListeningMs
    val darkTheme = history.themeMode.usesDarkColors(isSystemInDarkTheme())
    var expanded by rememberSaveable { mutableStateOf(initiallyExpanded) }
    var selectedYear by rememberSaveable { mutableStateOf<Int?>(null) }
    var chosenDay by rememberSaveable { mutableStateOf<String?>(null) }
    var yearPickerOpen by rememberSaveable { mutableStateOf(false) }
    var standaloneDay by rememberSaveable { mutableStateOf<String?>(null) }

    val activeStandaloneDate = standaloneDay?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        ?.takeIf { it <= today }
    if (onOpenDay == null && activeStandaloneDate != null) {
        ListeningDayScreen(
            date = activeStandaloneDate,
            today = today,
            history = history,
            onSelectDate = { next ->
                chosenDay = next.toString()
                standaloneDay = next.toString()
            },
            onBack = { standaloneDay = null },
            onOpenWork = { work ->
                standaloneDay = null
                onOpenWork(work)
            },
            onDisplaySettings = {
                standaloneDay = null
                onDisplaySettings()
            },
        )
        return
    }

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
    val openSelectedDay: (LocalDate) -> Unit = { clicked ->
        chosenDay = clicked.toString()
        if (onOpenDay != null) onOpenDay(clicked)
        else standaloneDay = clicked.toString()
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = MaterialTheme.colorScheme.panelBorder,
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(buttonPress.modifier)
                    .clickable(
                        interactionSource = buttonPress.interactionSource,
                        indication = ripple(),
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
                        "点「活动图」查看每日收听记录"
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
                    border = MaterialTheme.colorScheme.panelBorder,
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
                        onSelectDay = openSelectedDay,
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
                            "$dayLabel · 收听 $duration ›",
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(role = Role.Button, onClick = { openSelectedDay(date) })
                                .padding(vertical = 4.dp)
                                .semantics { liveRegion = LiveRegionMode.Polite },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        HeatmapLegend(darkTheme)
                    }
                }
            }
            if (onOpenWeek != null) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                val weekMs = remember(dailyListeningMs, today) { currentWeekTotal(dailyListeningMs, today) }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button, onClick = onOpenWeek)
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "本周收听 · ${listeningDurationLabel(weekMs)}",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        "声优与社团周榜 ›",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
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
}

/** Shows the last twelve days in the calendar button's 4×3 grid. */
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

internal fun findAdjacentActiveListeningDay(
    dailyListeningMs: Map<String, Long>,
    from: LocalDate,
    today: LocalDate,
    forward: Boolean,
): LocalDate? {
    val activeDates = dailyListeningMs.entries.asSequence()
        .filter { (_, ms) -> ms > 0L }
        .mapNotNull { (key, _) -> runCatching { LocalDate.parse(key) }.getOrNull() }
        .filter { it <= today }
    return if (forward) {
        activeDates.filter { it > from }.minOrNull()
    } else {
        activeDates.filter { it < from }.maxOrNull()
    }
}

/**
 * Dedicated subpage for inspecting one calendar day's listening summary, per-work breakdown, and day-to-day navigation.
 */
@Composable
internal fun ListeningDayScreen(
    date: LocalDate,
    today: LocalDate,
    history: PersonalData,
    onSelectDate: (LocalDate) -> Unit,
    onBack: () -> Unit,
    onOpenWork: (WorkSummary) -> Unit,
    onDisplaySettings: () -> Unit = {},
    withKnownSeries: (WorkSummary) -> WorkSummary = { it },
) {
    val darkTheme = history.themeMode.usesDarkColors(isSystemInDarkTheme())
    val key = date.toString()
    val totalMs = history.dailyListeningMs[key] ?: 0L
    val index = history.listeningWorkIndex
    val durations = index.byDay[key].orEmpty()
    val allEntries = remember(durations, index.works, withKnownSeries) {
        durations.entries
            .mapNotNull { (workKey, duration) ->
                index.works[workKey]?.let { withKnownSeries(it) to duration }
            }
            .sortedByDescending { (_, duration) -> duration }
    }
    val visibleWorks = remember(allEntries, history.showRestricted) {
        allEntries.filter { (work, _) -> history.showRestricted || work.rating == ContentRating.GENERAL }
    }
    val hiddenCount = allEntries.size - visibleWorks.size
    val trackedSumMs = remember(durations) { durations.values.sum() }
    val untrackedMs = (totalMs - trackedSumMs).coerceAtLeast(0L)
    val band = ListeningBand.forDuration(totalMs)
    val previousActiveDay = remember(history.dailyListeningMs, date, today) {
        findAdjacentActiveListeningDay(history.dailyListeningMs, date, today, forward = false)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(key = "day-nav-bar") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OtohaTextButton(onClick = onBack, label = "‹ 最近收听")
                Spacer(Modifier.weight(1f))
                OtohaTextButton(
                    onClick = { onSelectDate(date.minusDays(1)) },
                    label = "‹ 前一天",
                )
                OtohaTextButton(
                    onClick = { onSelectDate(date.plusDays(1)) },
                    label = "后一天 ›",
                    enabled = date < today,
                )
            }
        }

        item(key = "day-heading") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "${date.year}年${date.monthValue}月${date.dayOfMonth}日",
                    modifier = Modifier.semantics { heading() },
                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold),
                )
                val daySubtitle = buildString {
                    append(date.dayOfWeek.chineseLabel())
                    when (date) {
                        today -> append(" · 今天")
                        today.minusDays(1) -> append(" · 昨天")
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        daySubtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                    if (date != today) {
                        OtohaTextButton(onClick = { onSelectDate(today) }, label = "回到今天")
                    }
                }
            }
        }

        item(key = "day-summary-card") {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = MaterialTheme.colorScheme.panelBorder,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    val badgeFill = band.cellColor(darkTheme)
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .background(badgeFill, RoundedCornerShape(14.dp))
                            .border(
                                1.dp,
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                RoundedCornerShape(14.dp),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            date.dayOfMonth.toString(),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (badgeFill.luminance() > 0.35f) {
                                Color(0xFF1C1C1A)
                            } else {
                                Color.White
                            },
                        )
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "收听时长 · ${listeningDurationLabel(totalMs)}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        val detailMeta = buildString {
                            append(band.summaryLabel())
                            if (visibleWorks.isNotEmpty()) append(" · 收听 ${visibleWorks.size} 部作品")
                            if (hiddenCount > 0) append(" · 按分级隐藏 $hiddenCount 部")
                        }
                        Text(
                            detailMeta,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                }
            }
        }

        when {
            totalMs == 0L -> {
                item(key = "empty-day") {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = MaterialTheme.colorScheme.panelBorder,
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                "当天没有收听记录",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                "可以通过右上角「前一天 / 后一天」切换日期，或直接跳到最近一次有收听记录的日期。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                            if (previousActiveDay != null) {
                                OtohaOutlinedButton(
                                    onClick = { onSelectDate(previousActiveDay) },
                                    label = "跳到上一个有记录日（${previousActiveDay.monthValue}月${previousActiveDay.dayOfMonth}日）",
                                )
                            }
                        }
                    }
                }
            }

            durations.isEmpty() -> {
                item(key = "legacy-total-only") {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = MaterialTheme.colorScheme.panelBorder,
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                "当天只记录了总时长",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                "当日累计聆听 ${listeningDurationLabel(totalMs)}，未保存单部作品的时长拆分。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                        }
                    }
                }
            }

            else -> {
                item(key = "works-section-header") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            "当日收听作品",
                            modifier = Modifier.semantics { heading() },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (hiddenCount > 0 && visibleWorks.isNotEmpty()) {
                            OtohaTextButton(onClick = onDisplaySettings, label = "分级设置")
                        }
                    }
                }

                if (visibleWorks.isEmpty() && hiddenCount > 0) {
                    item(key = "all-hidden") {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = MaterialTheme.colorScheme.panelBorder,
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(20.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    "当前分级设置下没有可显示的作品",
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Text(
                                    "当天的 $hiddenCount 部作品已被分级设置隐藏。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.secondary,
                                )
                                OtohaOutlinedButton(onClick = onDisplaySettings, label = "调整分级显示设置")
                            }
                        }
                    }
                } else {
                    items(visibleWorks, key = { (work, _) -> work.ref.key }) { (work, duration) ->
                        ListeningDayWorkCard(
                            work = work,
                            durationMs = duration,
                            totalMs = totalMs.coerceAtLeast(duration),
                            onClick = { onOpenWork(work) },
                        )
                    }
                }

                if (untrackedMs > 0L) {
                    item(key = "untracked-note") {
                        Text(
                            "另有 ${listeningDurationLabel(untrackedMs)} 部分时长没有作品明细",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ListeningDayWorkCard(
    work: WorkSummary,
    durationMs: Long,
    totalMs: Long,
    onClick: () -> Unit,
) {
    val press = rememberButtonPress()
    val shape = RoundedCornerShape(18.dp)
    val share = if (totalMs > 0L) (durationMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f) else 0f
    val sharePercent = (share * 100f).toInt().coerceIn(if (durationMs > 0L) 1 else 0, 100)
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .then(press.modifier)
            .clip(shape)
            .clickable(
                interactionSource = press.interactionSource,
                indication = ripple(),
                role = Role.Button,
                onClickLabel = "打开作品详情",
                onClick = onClick,
            ),
        shape = shape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = MaterialTheme.colorScheme.panelBorder,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Cover(work, Modifier.width(84.dp).aspectRatio(4f / 3f))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    ScrollingTitle(
                        work.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (work.ref.source == SourceId.ASMR18) {
                        Asmr18CardCredits(work, showSource = true)
                    } else {
                        val meta = listOf(work.ref.source.displayName(), work.workNumber, work.circle)
                            .filter(String::isNotBlank)
                            .joinToString(" · ")
                        Text(
                            meta,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (work.actors.isNotEmpty()) {
                            Text(
                                work.actors.joinToString(" / "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "${work.ref.source.displayName()} · ${listeningDurationLabel(durationMs)}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        "占当日 $sharePercent%",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                LinearProgressIndicator(
                    progress = { share },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .clearAndSetSemantics {},
                )
            }
        }
    }
}
