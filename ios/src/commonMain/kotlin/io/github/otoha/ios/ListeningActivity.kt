package io.github.otoha.ios

import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.time.TimeSource
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable

@Serializable
internal data class ListeningWork(
    val title: String,
    val circle: String,
    val actors: List<String>,
    val tags: List<String>,
    val restricted: Boolean = false,
)

internal fun Work.listeningWork(): ListeningWork = ListeningWork(title, circle, voices, tags, restricted)

/** Retain credits after a work leaves the bounded recent shelf. */
@Serializable
internal data class ListeningActivity(
    val works: Map<String, ListeningWork> = emptyMap(),
    val byDay: Map<String, Map<String, Long>> = emptyMap(),
)

/** Use elapsed time for duration and local midnight for day boundaries. */
internal class ListeningTimer(
    source: TimeSource = TimeSource.Monotonic,
    private val now: () -> Instant = Clock.System::now,
    private val timeZone: () -> TimeZone = { TimeZone.currentSystemDefault() },
) {
    private data class Start(val elapsedMs: Long, val time: Instant, val zone: TimeZone)

    private val origin = source.markNow()
    private var start: Start? = null
    val running: Boolean get() = start != null

    fun reset() {
        start = null
    }

    fun checkpoint(activity: ListeningActivity, work: Work, listening: Boolean): ListeningActivity {
        val elapsedMs = origin.elapsedNow().inWholeMilliseconds
        val previous = start
        start = if (listening) Start(elapsedMs, now(), timeZone()) else null
        if (previous == null || elapsedMs == previous.elapsedMs) return activity

        val days = activity.byDay.toMutableMap()
        var cursor = previous.time
        var remainingMs = elapsedMs - previous.elapsedMs
        while (remainingMs > 0) {
            val day = cursor.toLocalDateTime(previous.zone).date
            val midnight = day.plus(1, DateTimeUnit.DAY).atStartOfDayIn(previous.zone)
            val sliceMs = minOf(remainingMs, midnight.toEpochMilliseconds() - cursor.toEpochMilliseconds())
            val totals = days[day.toString()].orEmpty()
            days[day.toString()] = totals + (work.key to (totals[work.key] ?: 0L) + sliceMs)
            remainingMs -= sliceMs
            cursor = midnight
        }
        val summary = work.listeningWork()
        val works = if (activity.works[work.key] == summary) activity.works else activity.works + (work.key to summary)
        return ListeningActivity(works, days)
    }
}
