package io.github.otoha.mobile

import io.github.otoha.core.ContentRating
import io.github.otoha.core.FacetKind
import io.github.otoha.core.WorkSummary
import java.time.DayOfWeek
import java.time.LocalDate

/** Actual playback time credited to one name across both sources. */
internal data class ListeningRank(val name: String, val durationMs: Long)

/** Missing credits include older days with only a daily total. */
internal data class ListeningRanking(val entries: List<ListeningRank>, val uncreditedMs: Long)

/** The week total counts each playback interval only once. */
internal data class WeeklyListening(
    val monday: LocalDate,
    val totalMs: Long,
    val hiddenMs: Long,
    val actors: ListeningRanking,
    val circles: ListeningRanking,
)

private fun weekKeys(date: LocalDate, today: LocalDate): List<String> =
    DayOfWeek.entries.map { date.with(it) }.takeWhile { it <= today }.map(LocalDate::toString)

/** Reads just the daily totals for the shortcut on the Recent page. */
internal fun currentWeekTotal(dailyListeningMs: Map<String, Long>, today: LocalDate): Long =
    weekKeys(today, today).sumOf { dailyListeningMs[it] ?: 0L }

/** Ranks the local calendar week containing [date], up to [today]. */
internal fun weeklyListening(history: PersonalData, date: LocalDate, today: LocalDate): WeeklyListening {
    val days = weekKeys(date, today)
    val totalMs = days.sumOf { history.dailyListeningMs[it] ?: 0L }
    val index = history.listeningWorkIndex
    val workTotals = mutableMapOf<String, Long>()
    for (day in days) {
        for ((key, durationMs) in index.byDay[day].orEmpty()) {
            if (durationMs > 0L) workTotals.merge(key, durationMs, Long::plus)
        }
    }

    var hiddenMs = 0L
    val actors = CreditTotals()
    val circles = CreditTotals()
    for ((key, durationMs) in workTotals) {
        val work = index.works[key] ?: continue
        if (!history.showRestricted && work.rating != ContentRating.GENERAL) {
            hiddenMs += durationMs
            continue
        }
        actors.add(work.credits(FacetKind.ACTOR, work.actors), durationMs)
        circles.add(work.credits(FacetKind.CIRCLE, listOf(work.circle)), durationMs)
    }
    val visibleMs = totalMs - hiddenMs
    return WeeklyListening(
        monday = date.with(DayOfWeek.MONDAY),
        totalMs = totalMs,
        hiddenMs = hiddenMs,
        actors = actors.ranking(visibleMs),
        circles = circles.ranking(visibleMs),
    )
}

private fun WorkSummary.credits(kind: FacetKind, labels: List<String>): Set<String> {
    val linked = facets.filter { it.kind == kind }.map { it.name }
    return (labels + linked).map(String::trim)
        .filter { it.isNotEmpty() && !it.equals("N/A", ignoreCase = true) }
        .toSet()
}

private class CreditTotals {
    private val byName = mutableMapOf<String, Long>()
    private var creditedMs = 0L

    fun add(names: Set<String>, durationMs: Long) {
        if (names.isEmpty()) return
        // Credits apply to the whole work. Shared time counts once
        // toward coverage, even when several people share a track.
        creditedMs += durationMs
        for (name in names) byName.merge(name, durationMs, Long::plus)
    }

    fun ranking(visibleMs: Long): ListeningRanking {
        val entries = byName.map { (name, durationMs) -> ListeningRank(name, durationMs) }
            .sortedWith(compareByDescending<ListeningRank> { it.durationMs }.thenBy { it.name })
        return ListeningRanking(entries, (visibleMs - creditedMs).coerceAtLeast(0L))
    }
}
