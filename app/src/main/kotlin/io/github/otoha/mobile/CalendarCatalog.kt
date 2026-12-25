package io.github.otoha.mobile

import android.util.Log
import io.github.otoha.core.ContentRating
import io.github.otoha.core.DlsiteAnnouncement
import io.github.otoha.core.DlsiteCalendarPage
import io.github.otoha.core.DlsiteFollowWork
import io.github.otoha.core.FacetKind
import io.github.otoha.core.IntroductionBlock
import io.github.otoha.core.SourceException
import java.io.IOException
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

private const val MAX_CACHED_WINDOWS = 9
private const val CALENDAR_CACHE_MS = 15 * 60 * 1_000L
private val seasonStarts = listOf(1, 11, 21)

internal data class CalendarWindow(val month: YearMonth, val storefront: String, val season: Int)

internal data class CalendarQuery(val month: YearMonth, val storefront: String, val today: LocalDate) {
    // DLsite groups previews by ten-day periods, including the full last week.
    // Past periods of the current month are kept so released works stay
    // visible; whole past months are not browsable.
    val windows: List<CalendarWindow> = if (month < YearMonth.from(today)) {
        emptyList()
    } else {
        seasonStarts.map { CalendarWindow(month, storefront, it) }
    }
}

internal data class CalendarPageFailure(val season: Int, val page: Int, val reason: String)

internal data class CalendarResults(
    val works: List<DlsiteAnnouncement> = emptyList(),
    val loading: Boolean = true,
    val failures: List<CalendarPageFailure> = emptyList(),
    val skippedCount: Int = 0,
) {
    val failed: Boolean get() = failures.isNotEmpty()
}

/** Streams previews and resumes each period at its first unread page. */
internal class CalendarCatalog(
    private val read: suspend (CalendarWindow, Int) -> DlsiteCalendarPage,
    val introduction: suspend (DlsiteAnnouncement) -> List<IntroductionBlock>,
    private val onLoaded: suspend (List<DlsiteAnnouncement>) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
    private val wait: suspend (Long) -> Unit = ::delay,
) {
    private class CachedWindow(val at: Long, var previous: Map<String, DlsiteAnnouncement>) {
        val works = linkedMapOf<String, DlsiteAnnouncement>()
        var nextPage: Int? = 1
        var skippedCount = 0

        // Works may move between pages. Retire the old list only at the end.
        val visible: Map<String, DlsiteAnnouncement>
            get() = if (previous.isEmpty()) works else previous + works
    }

    private val cache = LinkedHashMap<CalendarWindow, CachedWindow>(MAX_CACHED_WINDOWS, 0.75f, true)

    /** Refresh starts at page one while keeping the last results visible. */
    suspend fun load(query: CalendarQuery, refresh: Boolean, publish: (CalendarResults) -> Unit) {
        val windows = prepareWindows(query, refresh)
        val failures = mutableListOf<CalendarPageFailure>()
        fun emit(loading: Boolean) {
            val works = linkedMapOf<String, DlsiteAnnouncement>()
            for (entry in windows.values) works.putAll(entry.visible)
            publish(
                CalendarResults(
                    works.values.toList(),
                    loading,
                    failures.toList(),
                    windows.values.sumOf { it.skippedCount },
                ),
            )
        }

        if (windows.values.any { it.works.isNotEmpty() || it.previous.isNotEmpty() }) emit(loading = true)
        for ((window, entry) in windows) {
            val failure = loadWindow(window, entry) { emit(loading = true) }
            if (failure != null) {
                failures += failure
                emit(loading = true)
            }
        }
        emit(loading = false)
    }

    private fun prepareWindows(query: CalendarQuery, refresh: Boolean): Map<CalendarWindow, CachedWindow> {
        val started = now()
        val windows = query.windows.associateWith { window ->
            val cached = cache[window]
            if (!refresh && cached != null && started - cached.at in 0 until CALENDAR_CACHE_MS) {
                cached
            } else {
                CachedWindow(started, cached?.visible.orEmpty())
            }
        }
        cache.putAll(windows)
        while (cache.size > MAX_CACHED_WINDOWS) cache.remove(cache.keys.first())
        return windows
    }

    private suspend fun loadWindow(
        window: CalendarWindow,
        entry: CachedWindow,
        onPage: () -> Unit,
    ): CalendarPageFailure? {
        while (true) {
            val page = entry.nextPage ?: return null
            val result = try {
                retryIdempotentRead(wait) {
                    currentCoroutineContext().ensureActive()
                    read(window, page)
                }
            } catch (error: IOException) {
                currentCoroutineContext().ensureActive()
                val reason = error.networkFailureReason()
                    ?: if (error is SourceException) "页面格式异常" else "读取失败"
                Log.w("Calendar", "Could not load $window page $page ($reason)")
                return CalendarPageFailure(window.season, page, reason)
            }
            currentCoroutineContext().ensureActive()
            if (result.skippedCount > 0) {
                Log.w("Calendar", "Skipped ${result.skippedCount} malformed previews in $window page $page")
            }
            for (work in result.announcements) entry.works[work.workNumber] = work
            if (!result.hasNext) {
                onLoaded(entry.works.values.toList())
                entry.previous = emptyMap()
            }
            entry.skippedCount += result.skippedCount
            entry.nextPage = if (result.hasNext) page + 1 else null
            onPage()
        }
    }
}

/**
 * Groups each visible voice work once, keeping approximate dates off the day
 * grid and released works in their own period sections.
 */
internal class CalendarSchedule(
    works: List<DlsiteAnnouncement>,
    showRestricted: Boolean,
    follows: List<FollowSubscription>,
    onlyFollowing: Boolean,
    private val today: LocalDate,
) {
    private val names = follows.groupBy({ it.facet.kind }, { it.facet.name.trim().lowercase() })
        .mapValues { it.value.toSet() }

    private fun isFollowed(work: DlsiteAnnouncement): Boolean =
        work.circle.trim().lowercase() in names[FacetKind.CIRCLE].orEmpty() ||
            work.actors.any { it.trim().lowercase() in names[FacetKind.ACTOR].orEmpty() }

    private val visible = works.filter {
        (showRestricted || it.rating == ContentRating.GENERAL) && (!onlyFollowing || isFollowed(it))
    }

    // A dated work whose day has passed counts as released even before
    // DLsite flips its label to on sale.
    private fun isReleased(work: DlsiteAnnouncement): Boolean =
        work.released || (work.releaseDate.isNotEmpty() && LocalDate.parse(work.releaseDate) < today)

    val dated = visible.filter { !isReleased(it) && it.releaseDate.isNotEmpty() }.sortedBy { it.releaseDate }
    val byDate = dated.groupBy { LocalDate.parse(it.releaseDate) }
    val pending = visible.filter { !isReleased(it) && it.releaseDate.isEmpty() }.sortedBy { it.season }

    /** Released works grouped by period start (1, 11 or 21), in period order. */
    val releasedBySeason: Map<Int, List<DlsiteAnnouncement>> = visible.filter(::isReleased)
        .groupBy { it.season }
        .toSortedMap()
        .mapValues { (_, released) ->
            released.sortedWith(compareBy({ it.releaseDate.isEmpty() }, { it.releaseDate }, { it.title }))
        }
}

internal val DlsiteAnnouncement.productUrl: String
    get() = url.replace("/announce/", "/work/")

/** Combines creator notices and saved previews without double-counting the same DLsite sale. */
internal fun PersonalData.calendarUpdates(): List<FollowUpdate> {
    val updates = followUpdates.filter { showRestricted || it.rating == ContentRating.GENERAL }
    val releases = calendarBookmarks.filter { it.unread && it.visible(showRestricted) }.map { bookmark ->
        val work = bookmark.announcement
        FollowUpdate.Dlsite(
            emptyList(),
            DlsiteFollowWork(work.workNumber, work.title, "", work.productUrl, work.rating),
        )
    }
    return (updates + releases).distinctBy(FollowUpdate::key)
}
