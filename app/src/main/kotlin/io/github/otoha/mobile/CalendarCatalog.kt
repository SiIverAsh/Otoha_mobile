package io.github.otoha.mobile

import android.util.Log
import io.github.otoha.core.ContentRating
import io.github.otoha.core.DlsiteAnnouncement
import io.github.otoha.core.DlsiteFollowWork
import io.github.otoha.core.FacetKind
import io.github.otoha.core.IntroductionBlock
import java.io.IOException
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val MAX_CACHED_WINDOWS = 9
private const val CALENDAR_CACHE_MS = 15 * 60 * 1_000L
private val seasonStarts = listOf(1, 11, 21)

internal data class CalendarWindow(val month: YearMonth, val storefront: String, val season: Int)

internal data class CalendarQuery(val month: YearMonth, val storefront: String, val today: LocalDate) {
    // DLsite groups previews by ten-day periods, including the full last week.
    val windows: List<CalendarWindow> = seasonStarts.mapIndexedNotNull { index, start ->
        val end = seasonStarts.getOrNull(index + 1)?.minus(1) ?: month.lengthOfMonth()
        if (month.atDay(end) < today) null else CalendarWindow(month, storefront, start)
    }
}

internal data class CalendarResults(
    val works: List<DlsiteAnnouncement> = emptyList(),
    val loading: Boolean = true,
    val failed: Boolean = false,
)

/** Streams the selected month's pages, caching only complete periods. */
internal class CalendarCatalog(
    private val read: suspend (CalendarWindow, (List<DlsiteAnnouncement>) -> Unit) -> List<DlsiteAnnouncement>,
    val introduction: suspend (DlsiteAnnouncement) -> List<IntroductionBlock>,
    private val onLoaded: suspend (List<DlsiteAnnouncement>) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private data class Cached(val at: Long, val works: List<DlsiteAnnouncement>)

    private val cache = LinkedHashMap<CalendarWindow, Cached>(MAX_CACHED_WINDOWS, 0.75f, true)

    /** A retry skips completed periods. Refresh bypasses their cache. */
    suspend fun load(query: CalendarQuery, refresh: Boolean, publish: (CalendarResults) -> Unit) {
        val works = linkedMapOf<String, DlsiteAnnouncement>()
        var failed = false
        fun append(page: List<DlsiteAnnouncement>) {
            for (work in page) {
                if (work.releaseDate.isEmpty() || work.releaseDate >= query.today.toString()) {
                    works[work.workNumber] = work
                }
            }
            publish(CalendarResults(works.values.toList(), failed = failed))
        }

        if (refresh) query.windows.forEach(cache::remove)
        for (window in query.windows) {
            currentCoroutineContext().ensureActive()
            val cached = cache[window]
            if (cached != null && now() - cached.at in 0 until CALENDAR_CACHE_MS) {
                append(cached.works)
                continue
            }
            try {
                val complete = read(window, ::append)
                currentCoroutineContext().ensureActive()
                onLoaded(complete)
                cache[window] = Cached(now(), complete)
                if (cache.size > MAX_CACHED_WINDOWS) cache.remove(cache.keys.first())
            } catch (error: IOException) {
                currentCoroutineContext().ensureActive()
                Log.w("Calendar", "Could not load $window (${error.followFailureReason()})")
                failed = true
            }
        }
        publish(CalendarResults(works.values.toList(), loading = false, failed = failed))
    }
}

/** Groups each visible voice work once, keeping approximate dates off the day grid. */
internal class CalendarSchedule(
    works: List<DlsiteAnnouncement>,
    showRestricted: Boolean,
    follows: List<FollowSubscription>,
    onlyFollowing: Boolean,
) {
    private val names = follows.groupBy({ it.facet.kind }, { it.facet.name.trim().lowercase() })
        .mapValues { it.value.toSet() }

    private fun isFollowed(work: DlsiteAnnouncement): Boolean =
        work.circle.trim().lowercase() in names[FacetKind.CIRCLE].orEmpty() ||
            work.actors.any { it.trim().lowercase() in names[FacetKind.ACTOR].orEmpty() }

    private val visible = works.filter {
        (showRestricted || it.rating == ContentRating.GENERAL) && (!onlyFollowing || isFollowed(it))
    }
    val dated = visible.filter { it.releaseDate.isNotEmpty() }.sortedBy { it.releaseDate }
    val byDate = dated.groupBy { LocalDate.parse(it.releaseDate) }
    val pending = visible.filter { it.releaseDate.isEmpty() }.sortedBy { it.season }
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
