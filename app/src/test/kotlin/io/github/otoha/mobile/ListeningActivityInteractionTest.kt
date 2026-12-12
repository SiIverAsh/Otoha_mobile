package io.github.otoha.mobile

import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import androidx.core.view.allViews
import io.github.otoha.core.ContentRating
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkRef
import io.github.otoha.core.WorkSummary
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h1000dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class ListeningActivityInteractionTest {
    @Test
    fun crossingEachDurationThresholdMakesDarkCellsBrighterAndLightCellsDeeper() {
        val starts = listOf(0L, 1L, 900_000L, 3_600_000L, 7_200_000L)
        val bands = starts.map(ListeningBand::forDuration)
        assertEquals(ListeningBand.entries, bands)
        for ((previous, next) in bands.zipWithNext()) {
            assertEquals(previous, ListeningBand.forDuration(next.minimumMs - 1L))
            assertTrue(next.cellColor(darkTheme = true).luminance() > previous.cellColor(darkTheme = true).luminance())
            assertTrue(next.cellColor(darkTheme = false).luminance() < previous.cellColor(darkTheme = false).luminance())
        }
    }

    @Test
    fun contributionWeeksAlignToMondayAndRespectYearBoundaries() {
        val today = LocalDate.of(2026, 3, 4) // Wednesday
        val trailing = listeningContributionWeeks(today = today, recentWeeks = 20)
        assertEquals(20, trailing.size)
        assertTrue(trailing.all { it.size == 7 })
        assertEquals(LocalDate.of(2026, 3, 2), trailing.last().first())
        assertEquals(LocalDate.of(2026, 3, 8), trailing.last().last())

        val year2025 = listeningContributionWeeks(today = today, year = 2025)
        val nonNullDays = year2025.flatten().filterNotNull()
        assertEquals(LocalDate.of(2025, 1, 1), nonNullDays.first())
        assertEquals(LocalDate.of(2025, 12, 31), nonNullDays.last())
        assertEquals(365, nonNullDays.size)
    }

    @Test
    fun weeklyShortcutOpensRankingsAndFollowsMondayUntilBrowsingPastWeeks() {
        val sunday = LocalDate.of(2026, 1, 4)
        var today by mutableStateOf(sunday)
        val work = WorkSummary(
            ref = WorkRef(SourceId.ASMR_ONE, "1"),
            title = "雨声",
            circle = "雨社",
            actors = listOf("小雨"),
            rating = ContentRating.GENERAL,
        )
        val hidden = work.copy(
            ref = WorkRef(SourceId.ASMR_ONE, "2"),
            actors = listOf("隐藏声优"),
            rating = ContentRating.UNKNOWN,
        )
        val history = PersonalData(
            dailyListeningMs = mapOf(sunday.toString() to 180_000L),
            listeningWorkIndex = ListeningWorkIndex(
                works = listOf(work, hidden).associateBy { it.ref.key },
                byDay = mapOf(sunday.toString() to mapOf(work.ref.key to 120_000L, hidden.ref.key to 60_000L)),
            ),
        )
        var showWeekly by mutableStateOf(false)
        var root: RootForTest? = null
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        try {
            ComposeTestFrames(controller.get()) {
                val view = LocalView.current
                SideEffect { root = view as? RootForTest }
                MaterialTheme {
                    if (showWeekly) {
                        WeeklyListeningScreen(history, today, onBack = { showWeekly = false }, onDisplaySettings = {})
                    } else {
                        ListeningActivityChart(history, today, onOpenWork = {}, onOpenWeek = { showWeekly = true })
                    }
                }
            }.use { frames ->
                frames.advance(24)
                val chart = checkNotNull(root)
                val shortcut = chart.nodes().single { it.hasText("声优与社团周榜 ›") }
                assertTrue(shortcut.hasText("本周收听 · 3:00"))
                shortcut.click()
                frames.advance(24)

                val actors = chart.nodes()
                assertTrue(actors.any { it.hasText("2025年12月29日 – 2026年1月4日") })
                assertTrue(actors.any { it.hasText("小雨") && it.hasText("2:00") })
                assertTrue(actors.none { it.hasText("隐藏声优") })
                assertTrue(actors.any { it.containsText("1:00 已按分级隐藏") })
                assertTrue(SemanticsProperties.Disabled in actors.single { it.hasText("下一周 ›") }.config)
                actors.single { it.hasText("社团") }.click()
                frames.advance(24)
                assertTrue(chart.nodes().any { it.hasText("雨社") && it.hasText("2:00") })
                assertTrue(chart.nodes().none { it.hasText("小雨") })

                today = sunday.plusDays(1)
                frames.advance(24)
                assertTrue(chart.nodes().any { it.hasText("该周没有收听记录") })
                chart.nodes().single { it.hasText("‹ 上一周") }.click()
                frames.advance(24)
                assertTrue(chart.nodes().any { it.hasText("雨社") })
                today = today.plusWeeks(1)
                frames.advance(24)
                assertTrue(chart.nodes().any { it.hasText("整周收听 · 3:00") })
                chart.nodes().single { it.hasText("下一周 ›") }.click()
                frames.advance(24)
                assertTrue(chart.nodes().any { it.hasText("2026年1月5日 – 1月11日") })
                chart.nodes().single { it.hasText("回到本周") }.click()
                frames.advance(24)
                assertTrue(chart.nodes().any { it.hasText("本周已听 · 0:00") })
                chart.nodes().single { it.hasText("‹ 最近收听") }.click()
                frames.advance(24)
                assertTrue(chart.nodes().any { it.hasText("本周收听 · 0:00") })
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun openWeeklyRankingRespondsToNewPlaybackAndClearingHistory() {
        val today = LocalDate.of(2026, 3, 4)
        val day = today.toString()
        val work = WorkSummary(
            ref = WorkRef(SourceId.ASMR_ONE, "1"),
            title = "雨声",
            actors = listOf("小雨"),
            rating = ContentRating.GENERAL,
        )
        var history by mutableStateOf(PersonalData(dailyListeningMs = mapOf(day to 60_000L)))
        var root: RootForTest? = null
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        try {
            ComposeTestFrames(controller.get()) {
                val view = LocalView.current
                SideEffect { root = view as? RootForTest }
                MaterialTheme {
                    WeeklyListeningScreen(history, today, onBack = {}, onDisplaySettings = {})
                }
            }.use { frames ->
                frames.advance(24)
                val screen = checkNotNull(root)
                assertTrue(screen.nodes().any { it.containsText("1:00 缺少作品明细或声优署名") })
                history = history.copy(
                    dailyListeningMs = mapOf(day to 90_000L),
                    listeningWorkIndex = ListeningWorkIndex(
                        works = mapOf(work.ref.key to work),
                        byDay = mapOf(day to mapOf(work.ref.key to 30_000L)),
                    ),
                )
                frames.advance(24)
                assertTrue(screen.nodes().any { it.hasText("本周已听 · 1:30") })
                assertTrue(screen.nodes().any { it.hasText("小雨") && it.hasText("0:30") })

                history = PersonalData()
                frames.advance(24)
                assertTrue(screen.nodes().none { it.hasText("小雨") })
                assertTrue(screen.nodes().any { it.hasText("该周没有收听记录") })
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun calendarButtonExpandsHeatmapAndNavigatesThroughDedicatedDayScreen() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val today = LocalDate.of(2026, 3, 4)
        val daily = mapOf(
            "2026-01-31" to 3_005_000L,
            "2026-03-01" to 1_000L,
            "2026-03-02" to 1_500_000L,
            "2026-03-03" to 7_200_000L,
            "2026-03-04" to 3_600_000L,
        )
        val rain = WorkSummary(WorkRef(SourceId.ASMR_ONE, "1"), "雨声", circle = "雨社", rating = ContentRating.GENERAL)
        val night = WorkSummary(WorkRef(SourceId.ASMR18, "1"), "夜曲", circle = "星社", rating = ContentRating.GENERAL)
        val hidden = rain.copy(ref = WorkRef(SourceId.ASMR_ONE, "2"), title = "隐藏作品", rating = ContentRating.R18)
        val index = ListeningWorkIndex(
            works = listOf(rain, night, hidden).associateBy { it.ref.key },
            byDay = mapOf("2026-01-31" to mapOf(rain.ref.key to 60_000L, night.ref.key to 600_000L, hidden.ref.key to 2_345_000L)),
        )
        val history = PersonalData(
            listeningTimeMs = 15_306_000L,
            dailyListeningMs = daily,
            listeningWorkIndex = index,
        )
        val opened = mutableListOf<WorkSummary>()
        var root: RootForTest? = null
        try {
            ComposeTestFrames(controller.get()) {
                val view = LocalView.current
                SideEffect { root = view as? RootForTest }
                MaterialTheme(colorScheme = otohaColors(dark = false)) {
                    Surface(Modifier.padding(horizontal = 20.dp)) {
                        ListeningActivityChart(history, today, onOpenWork = { opened.add(it) })
                    }
                }
            }.use { frames ->
                frames.advance(24)
                val chart = checkNotNull(root)

                // Starts collapsed to keep the Recent page clean.
                val toggle = chart.nodes().single { it.describes("收听活动日历") }
                assertEquals("已折叠", toggle.config.getOrNull(SemanticsProperties.StateDescription))
                assertFalse(chart.nodes().any { it.describes("2026年3月4日，今天") })

                toggle.click()
                frames.advance(36)
                assertEquals("已展开", chart.nodes().single { it.describes("收听活动日历") }
                    .config.getOrNull(SemanticsProperties.StateDescription))

                val days = chart.nodes()
                assertTrue(days.any { it.containsText("今天 · 收听 1:00:00") })
                val future = days.single { it.describes("2026年3月5日，未来日期") }
                assertTrue(SemanticsProperties.Disabled in future.config)

                // Clicking today opens the dedicated ListeningDayScreen instead of an AlertDialog.
                days.single { it.describes("2026年3月4日，今天，收听 1:00:00") }.click()
                frames.advance(24)
                assertTrue(chart.nodes().any { it.hasText("2026年3月4日") })
                assertTrue(chart.nodes().any { it.hasText("当天只记录了总时长") })
                assertTrue(SemanticsProperties.Disabled in chart.nodes().single { it.hasText("后一天 ›") }.config)

                // Step to previous day inside ListeningDayScreen, then back to the heatmap.
                chart.nodes().single { it.hasText("‹ 前一天") }.click()
                frames.advance(24)
                assertTrue(chart.nodes().any { it.hasText("2026年3月3日") })
                assertTrue(chart.nodes().any { it.hasText("收听时长 · 2:00:00") })
                chart.nodes().single { it.hasText("‹ 最近收听") }.click()
                frames.advance(24)

                // Open 2026-01-31 from the heatmap to inspect rich work cards with cover, share %, and hidden count.
                chart.nodes().single { it.describes("2026年1月31日，收听 50:05") }.click()
                frames.advance(24)
                val dayScreenNodes = chart.nodes()
                val longer = dayScreenNodes.single { it.containsText(night.title) }
                val shorter = dayScreenNodes.single { it.containsText(rain.title) }
                assertTrue(longer.boundsInRoot.top < shorter.boundsInRoot.top)
                assertTrue(longer.containsText("ASMR18 · 10:00"))
                assertTrue(longer.containsText("占当日 19%"))
                assertTrue(dayScreenNodes.none { it.containsText(hidden.title) })
                assertTrue(dayScreenNodes.any { it.containsText("按分级隐藏 1 部") })

                longer.click()
                frames.advance(24)
                assertEquals(listOf(night), opened)
                assertTrue(chart.nodes().any { it.containsText("1月31日 · 收听 50:05") })
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun emptyDayOffersShortcutToPreviousActiveDayAndRangePickerSwitchesYear() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val today = LocalDate.of(2026, 1, 3)
        val history = PersonalData(dailyListeningMs = mapOf("2025-12-08" to 120_000L))
        var root: RootForTest? = null
        try {
            ComposeTestFrames(controller.get()) {
                val view = LocalView.current
                SideEffect { root = view as? RootForTest }
                MaterialTheme {
                    ListeningActivityChart(history, today, onOpenWork = {}, initiallyExpanded = true)
                }
            }.use { frames ->
                frames.advance(24)
                val chart = checkNotNull(root)

                assertTrue(chart.nodes().any { it.hasText("点「活动图」查看每日收听记录") })

                // Open empty today, then jump directly to the previous active day (2025-12-08).
                chart.nodes().single { it.describes("2026年1月3日，今天，收听 0:00") }.click()
                frames.advance(24)
                assertTrue(chart.nodes().any { it.hasText("当天没有收听记录") })
                chart.nodes().single { it.containsText("跳到上一个有记录日（12月8日）") }.click()
                frames.advance(24)
                assertTrue(chart.nodes().any { it.hasText("2025年12月8日") })
                assertTrue(chart.nodes().any { it.hasText("收听时长 · 2:00") })

                chart.nodes().single { it.hasText("回到今天") }.click()
                frames.advance(24)
                assertTrue(chart.nodes().any { it.hasText("2026年1月3日") })
                chart.nodes().single { it.hasText("‹ 最近收听") }.click()
                frames.advance(24)

                // Range picker switches heatmap to 2025.
                windowNodes().single { it.hasText("近 20 周 ▾") }.click()
                frames.advance(24)
                val choices = windowNodes().filter { it.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton }.toList()
                assertTrue(choices.any { it.describes("最近 20 周") })
                assertTrue(choices.any { it.describes("2026年") })
                choices.single { it.describes("2025年") }.click()
                frames.advance(24)

                chart.nodes().single { it.describes("2025年12月8日，收听 2:00") }.click()
                frames.advance(24)
                assertTrue(chart.nodes().any { it.hasText("2025年12月8日") })
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun RootForTest.nodes(): List<SemanticsNode> =
        semanticsOwner.getAllSemanticsNodes(mergingEnabled = true, skipDeactivatedNodes = true)

    private fun windowNodes(): Sequence<SemanticsNode> = WindowInspector.getGlobalWindowViews().asSequence()
        .flatMap { it.allViews }.filterIsInstance<RootForTest>().flatMap { it.nodes() }

    private fun SemanticsNode.hasText(label: String): Boolean =
        config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true

    private fun SemanticsNode.containsText(label: String): Boolean =
        config.getOrNull(SemanticsProperties.Text)?.any { it.text.contains(label) } == true

    private fun SemanticsNode.describes(label: String): Boolean =
        config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true

    private fun SemanticsNode.click() = assertTrue(checkNotNull(config[SemanticsActions.OnClick].action)())
}
