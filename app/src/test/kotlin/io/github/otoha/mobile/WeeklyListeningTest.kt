package io.github.otoha.mobile

import io.github.otoha.core.ContentRating
import io.github.otoha.core.FacetKind
import io.github.otoha.core.FacetValue
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkRef
import io.github.otoha.core.WorkSummary
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WeeklyListeningTest {
    private val thursday = LocalDate.of(2026, 1, 1)
    private val work = WorkSummary(
        ref = WorkRef(SourceId.ASMR_ONE, "1"),
        title = "雨声",
        circle = "雨社",
        actors = listOf("Mio"),
        rating = ContentRating.GENERAL,
    )

    @Test
    fun yearBoundaryWeekIncludesMondayThroughSundayButStopsAtToday() {
        val daily = mapOf(
            "2025-12-28" to 10_000L,
            "2025-12-29" to 1_000L,
            "2026-01-01" to 2_000L,
            "2026-01-04" to 4_000L,
            "2026-01-05" to 20_000L,
        )
        val history = PersonalData(
            dailyListeningMs = daily,
            listeningWorkIndex = ListeningWorkIndex(
                works = mapOf(work.ref.key to work),
                byDay = daily.mapValues { (_, duration) -> mapOf(work.ref.key to duration) },
            ),
        )

        val current = weeklyListening(history, date = thursday, today = thursday)
        val completed = weeklyListening(history, date = thursday, today = thursday.plusWeeks(1))

        assertEquals(LocalDate.of(2025, 12, 29), current.monday)
        assertEquals(3_000L, current.totalMs)
        assertEquals(current.totalMs, currentWeekTotal(daily, thursday))
        assertEquals(20_000L, currentWeekTotal(daily, LocalDate.of(2026, 1, 5)))
        assertEquals(3_000L, current.actors.entries.single().durationMs)
        assertEquals(7_000L, completed.totalMs)
        assertEquals(7_000L, completed.circles.entries.single().durationMs)
    }

    @Test
    fun creditsEachNameOncePerWorkAndRanksAcrossSourcesByTimeThenName() {
        val cast = work.copy(
            actors = listOf("Rin", " Mio ", "Mio", " ", "N/A"),
            facets = listOf(
                FacetValue(SourceId.ASMR_ONE, FacetKind.ACTOR, "1", "Rin"),
                FacetValue(SourceId.ASMR_ONE, FacetKind.ACTOR, "2", "Aki"),
                FacetValue(SourceId.ASMR_ONE, FacetKind.CIRCLE, "3", " 雨社 "),
                FacetValue(SourceId.ASMR_ONE, FacetKind.TAG, "4", "自然音"),
            ),
        )
        val other = WorkSummary(
            ref = WorkRef(SourceId.ASMR18, "1"),
            title = "夜雨",
            rating = ContentRating.GENERAL,
            facets = listOf(
                FacetValue(SourceId.ASMR18, FacetKind.ACTOR, "5", "Mio"),
                FacetValue(SourceId.ASMR18, FacetKind.CIRCLE, "6", "雨社"),
            ),
        )
        val day = thursday.toString()
        val history = PersonalData(
            dailyListeningMs = mapOf(day to 90_000L),
            listeningWorkIndex = ListeningWorkIndex(
                works = listOf(cast, other).associateBy { it.ref.key },
                byDay = mapOf(day to mapOf(cast.ref.key to 60_000L, other.ref.key to 30_000L)),
            ),
        )

        val week = weeklyListening(history, date = thursday, today = thursday)

        assertEquals(90_000L, week.totalMs)
        assertEquals(
            listOf(
                ListeningRank("Mio", 90_000L),
                ListeningRank("Aki", 60_000L),
                ListeningRank("Rin", 60_000L),
            ),
            week.actors.entries,
        )
        assertEquals(listOf(ListeningRank("雨社", 90_000L)), week.circles.entries)
        assertEquals(0L, week.actors.uncreditedMs)
        assertEquals(0L, week.circles.uncreditedMs)
    }

    @Test
    fun separatesHiddenTimeFromMissingCreditsAndLegacyTotals() {
        val visible = work.copy(actors = emptyList())
        val hidden = work.copy(
            ref = WorkRef(SourceId.ASMR_ONE, "2"),
            rating = ContentRating.RESTRICTED,
        )
        val day = thursday.toString()
        val history = PersonalData(
            dailyListeningMs = mapOf(day to 8_000L, "2025-12-31" to 1_000L),
            listeningWorkIndex = ListeningWorkIndex(
                works = listOf(visible, hidden).associateBy { it.ref.key },
                byDay = mapOf(day to mapOf(visible.ref.key to 3_000L, hidden.ref.key to 5_000L)),
            ),
        )

        val filtered = weeklyListening(history, date = thursday, today = thursday)
        val all = weeklyListening(history.copy(showRestricted = true), thursday, thursday)

        assertEquals(9_000L, filtered.totalMs)
        assertEquals(5_000L, filtered.hiddenMs)
        assertTrue(filtered.actors.entries.isEmpty())
        assertEquals(3_000L, filtered.circles.entries.single().durationMs)
        assertEquals(4_000L, filtered.actors.uncreditedMs)
        assertEquals(1_000L, filtered.circles.uncreditedMs)
        assertEquals(0L, all.hiddenMs)
        assertEquals(5_000L, all.actors.entries.single().durationMs)
        assertEquals(8_000L, all.circles.entries.single().durationMs)
        assertEquals(filtered.actors.uncreditedMs, all.actors.uncreditedMs)
    }

    @Test
    fun undatedListeningDoesNotCreateWeeklyEntries() {
        val history = PersonalData(listeningTimeMs = 12_000L, recent = listOf(work))
        val week = weeklyListening(history, date = thursday, today = thursday)

        assertEquals(0L, week.totalMs)
        assertTrue(week.actors.entries.isEmpty())
        assertTrue(week.circles.entries.isEmpty())
    }
}
