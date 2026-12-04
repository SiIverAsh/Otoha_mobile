package io.github.otoha.mobile

import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.SideEffect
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
@Config(sdk = [36], qualifiers = "w360dp-h800dp")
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
    fun calendarButtonStartsCollapsedThenExpandsGitHubHeatmapAndOpensDayDetails() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val today = LocalDate.of(2026, 3, 4)
        val daily = mapOf(
            "2026-01-31" to 3_005_000L,
            "2026-03-01" to 1_000L,
            "2026-03-02" to 1_500_000L,
            "2026-03-03" to 7_200_000L,
            "2026-03-04" to 3_600_000L,
        )
        val rain = WorkSummary(WorkRef(SourceId.ASMR_ONE, "1"), "雨声", rating = ContentRating.GENERAL)
        val night = WorkSummary(WorkRef(SourceId.ASMR18, "1"), "夜曲", rating = ContentRating.GENERAL)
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

                // Tap the GitHub-style calendar button to expand the contribution graph.
                toggle.click()
                frames.advance(36)
                assertEquals("已展开", chart.nodes().single { it.describes("收听活动日历") }
                    .config.getOrNull(SemanticsProperties.StateDescription))

                val days = chart.nodes()
                assertTrue(days.any { it.hasText("今天 · 收听 1:00:00") })
                val future = days.single { it.describes("2026年3月5日，未来日期") }
                assertTrue(SemanticsProperties.Disabled in future.config)

                days.single { it.describes("2026年3月4日，今天，收听 1:00:00") }.click()
                frames.advance(24)
                assertTrue(windowNodes().any { it.hasText("当天只记录了总时长") })
                windowNodes().single { it.hasText("关闭") }.click()
                frames.advance(24)

                // Open 2026-01-31 directly from the 20-week heatmap and inspect per-work breakdown.
                chart.nodes().single { it.describes("2026年1月31日，收听 50:05") }.click()
                frames.advance(24)
                val details = windowNodes().toList()
                val longer = details.single { it.hasText(night.title) }
                val shorter = details.single { it.hasText(rain.title) }
                assertTrue(longer.boundsInRoot.top < shorter.boundsInRoot.top)
                assertTrue(longer.hasText("ASMR18 · 10:00"))
                assertTrue(details.none { it.hasText(hidden.title) })
                longer.click()
                frames.advance(24)
                assertEquals(listOf(night), opened)
                assertTrue(chart.nodes().any { it.hasText("1月31日 · 收听 50:05") })
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun rangePickerSwitchesHeatmapToAPreviousYear() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val today = LocalDate.of(2026, 1, 3)
        val history = PersonalData(dailyListeningMs = mapOf("2025-12-08" to 120_000L))
        try {
            ComposeTestFrames(controller.get()) {
                MaterialTheme {
                    ListeningActivityChart(history, today, onOpenWork = {}, initiallyExpanded = true)
                }
            }.use { frames ->
                frames.advance(24)
                windowNodes().single { it.hasText("近 20 周 ▾") }.click()
                frames.advance(24)
                val choices = windowNodes().filter { it.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton }.toList()
                assertTrue(choices.any { it.describes("最近 20 周") })
                assertTrue(choices.any { it.describes("2026年") })
                choices.single { it.describes("2025年") }.click()
                frames.advance(24)

                val day = windowNodes().single { it.describes("2025年12月8日，收听 2:00") }
                day.click()
                frames.advance(24)
                assertTrue(windowNodes().any { it.hasText("2025年12月8日") })
                assertTrue(windowNodes().any { it.hasText("收听时长 · 2:00") })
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

    private fun SemanticsNode.describes(label: String): Boolean =
        config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true

    private fun SemanticsNode.click() = assertTrue(checkNotNull(config[SemanticsActions.OnClick].action)())
}
