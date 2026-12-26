package io.github.otoha.mobile

import io.github.otoha.core.ContentRating
import io.github.otoha.core.DlsiteAnnouncement
import io.github.otoha.core.DlsiteCalendarPage
import io.github.otoha.core.DlsiteFollowWork
import io.github.otoha.core.FacetKind
import io.github.otoha.core.FacetValue
import io.github.otoha.core.SourceException
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkRef
import io.github.otoha.core.WorkSummary
import java.io.IOException
import java.net.SocketTimeoutException
import java.time.Duration
import java.time.YearMonth
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CalendarCatalogTest {
    private val month = YearMonth.of(2028, 2)
    private val query = CalendarQuery(month, "home", month.atDay(20))
    private val circle = FacetValue(SourceId.ASMR_ONE, FacetKind.CIRCLE, "1", "Moon")
    private val actor = FacetValue(SourceId.ASMR18, FacetKind.ACTOR, "2", "Hana")

    @Test
    fun windowsLoadUpcomingPeriodsBeforeHistoryAndIncludePastMonths() {
        fun seasons(day: Int) = query.copy(today = month.atDay(day)).windows.map { it.season }

        assertEquals(listOf(1, 11, 21), seasons(10))
        assertEquals(listOf(11, 21, 1), seasons(11))
        assertEquals(listOf(11, 21, 1), seasons(20))
        assertEquals(listOf(21, 1, 11), seasons(21))
        assertEquals(listOf(21, 1, 11), seasons(29))
        assertEquals(listOf(1, 11, 21), query.copy(month = month.minusMonths(1)).windows.map { it.season })
        assertEquals(listOf(1, 11, 21), query.copy(month = month.plusMonths(1)).windows.map { it.season })
    }

    @Test
    fun partialFailureKeepsStreamedPagesAndResumesAtTheFailedPage() = runBlocking {
        val yesterday = announcement("RJ000001", season = 11, day = 19)
        val today = announcement("RJ000002", season = 11, day = 20)
        val pending = announcement("RJ000003", season = 21)
        val confirmed = pending.copy(releaseDate = month.atDay(28).toString())
        val requests = mutableListOf<Pair<Int, Int>>()
        val completed = mutableListOf<List<DlsiteAnnouncement>>()
        val catalog = CalendarCatalog(
            read = { window, page ->
                requests += window.season to page
                when {
                    window.season == 1 -> DlsiteCalendarPage(emptyList(), hasNext = false)
                    window.season == 11 -> DlsiteCalendarPage(listOf(yesterday, today), hasNext = false)
                    page == 1 -> DlsiteCalendarPage(listOf(pending), hasNext = true, skippedCount = 1)
                    requests.size == 3 -> throw SourceException("Unexpected page")
                    else -> DlsiteCalendarPage(listOf(confirmed), hasNext = false)
                }
            },
            introduction = { emptyList() },
            onLoaded = { completed += it },
        )
        val results = mutableListOf<CalendarResults>()
        catalog.load(query, refresh = false) { results += it }
        assertEquals(CalendarResults(listOf(yesterday, today)), results.first())
        assertEquals(listOf(yesterday, today, pending), results.last().works)
        assertFalse(results.last().loading)
        assertEquals(listOf(CalendarPageFailure(21, 2, "页面格式异常")), results.last().failures)
        assertEquals(1, results.last().skippedCount)
        assertEquals(listOf(listOf(yesterday, today), emptyList()), completed)

        catalog.load(query, refresh = false) { results += it }
        assertEquals(listOf(11 to 1, 21 to 1, 21 to 2, 1 to 1, 21 to 2), requests)
        assertEquals(listOf(listOf(yesterday, today), emptyList(), listOf(confirmed)), completed)
        assertEquals(
            CalendarResults(listOf(yesterday, today, confirmed), loading = false, skippedCount = 1),
            results.last(),
        )
    }

    @Test
    fun transientErrorsRetryOnlyTheAffectedPageWithBoundedBackoff() = runBlocking {
        val requests = mutableListOf<Pair<Int, Int>>()
        val waits = mutableListOf<Long>()
        val pending = announcement("RJ000001", season = 21)
        val catalog = CalendarCatalog(
            read = { window, page ->
                requests += window.season to page
                when {
                    window.season == 1 -> DlsiteCalendarPage(emptyList(), hasNext = false)
                    window.season == 21 -> DlsiteCalendarPage(listOf(pending), hasNext = false)
                    page == 1 -> DlsiteCalendarPage(emptyList(), hasNext = true)
                    requests.count { it.first == 11 } == 2 ->
                        throw SourceException("Busy", status = 429, retryAfter = "4")
                    else -> throw SocketTimeoutException("private host")
                }
            },
            wait = { waits += it },
            introduction = { emptyList() },
            onLoaded = {},
        )
        val results = mutableListOf<CalendarResults>()
        catalog.load(query, refresh = false) { results += it }
        assertEquals(listOf(11 to 1, 11 to 2, 11 to 2, 11 to 2, 21 to 1, 1 to 1), requests)
        assertEquals(listOf(4_000L, 2_000L), waits)
        assertEquals(listOf(CalendarPageFailure(11, 2, "请求超时")), results.last().failures)
        assertEquals(listOf(pending), results.last().works)
    }

    @Test
    fun failedRefreshKeepsPreviouslyLoadedWorksUntilTheNewWindowCompletes() = runBlocking {
        val current = query.copy(today = month.atDay(21))
        val previous = announcement("RJ000001", season = 21, day = 24)
        val replacement = announcement("RJ000002", season = 21, day = 25)
        val requests = mutableListOf<Pair<Int, Int>>()
        var scripted = 0
        val catalog = CalendarCatalog(
            read = { window, page ->
                requests += window.season to page
                if (window.season != 21) {
                    DlsiteCalendarPage(emptyList(), hasNext = false)
                } else {
                    scripted++
                    when (scripted) {
                        1 -> DlsiteCalendarPage(listOf(previous), hasNext = false)
                        2 -> throw IOException("Unavailable")
                        3 -> DlsiteCalendarPage(listOf(replacement), hasNext = true)
                        4 -> throw SourceException("Verification", status = 503, challenge = true)
                        else -> DlsiteCalendarPage(emptyList(), hasNext = false)
                    }
                }
            },
            wait = { error("Unexpected retry") },
            introduction = { emptyList() },
            onLoaded = {},
        )
        catalog.load(current, refresh = false) {}
        val results = mutableListOf<CalendarResults>()
        catalog.load(current, refresh = true) { results += it }
        assertTrue(results.last().failed)
        assertEquals(listOf(previous), results.last().works)
        catalog.load(current, refresh = false) { results += it }
        assertEquals(listOf(previous, replacement), results.last().works)
        assertEquals(listOf(CalendarPageFailure(21, 2, "访问验证（HTTP 503）")), results.last().failures)
        catalog.load(current, refresh = false) { results += it }
        assertEquals(
            listOf(21 to 1, 1 to 1, 11 to 1, 21 to 1, 1 to 1, 11 to 1, 21 to 1, 21 to 2, 21 to 2),
            requests,
        )
        assertEquals(CalendarResults(listOf(replacement), loading = false), results.last())
    }

    @Test
    fun cachedPagesKeepPastDaysAndRespectRefreshExpiryAndStorefront() = runBlocking {
        var now = 0L
        val current = query.copy(today = month.atDay(21))
        val dated = announcement("RJ000001", season = 21, day = 21)
        val pending = announcement("RJ000002", season = 21)
        val requests = mutableListOf<CalendarWindow>()
        val catalog = CalendarCatalog(
            read = { window, _ ->
                requests += window
                DlsiteCalendarPage(listOf(dated, pending), hasNext = false)
            },
            introduction = { emptyList() },
            onLoaded = {},
            now = { now },
        )
        val results = mutableListOf<CalendarResults>()
        catalog.load(current, refresh = false) { results += it }
        assertEquals(listOf(dated, pending), results.last().works)
        assertEquals(3, requests.size)
        now = Duration.ofMinutes(14).toMillis()
        catalog.load(current.copy(today = month.atDay(22)), refresh = false) { results += it }
        assertEquals(listOf(dated, pending), results.last().works)
        assertEquals(3, requests.size)

        now = Duration.ofMinutes(15).toMillis()
        catalog.load(current, refresh = false) {}
        assertEquals(6, requests.size)
        catalog.load(current, refresh = true) {}
        assertEquals(9, requests.size)
        catalog.load(current.copy(storefront = "girls"), refresh = false) {}
        assertEquals(List(9) { "home" } + List(3) { "girls" }, requests.map { it.storefront })
    }

    @Test
    fun cancellationKeepsTheLastSuccessfulPageWithoutMarkingThePeriodFailed() = runBlocking {
        val current = query.copy(today = month.atEndOfMonth())
        val pending = announcement("RJ000001", season = 21)
        val results = mutableListOf<CalendarResults>()
        val requests = mutableListOf<Pair<Int, Int>>()
        var completed = 0
        val catalog = CalendarCatalog(
            read = { window, page ->
                requests += window.season to page
                if (requests.size == 2) awaitCancellation()
                if (page == 1) DlsiteCalendarPage(listOf(pending), hasNext = true)
                else DlsiteCalendarPage(emptyList(), hasNext = false)
            },
            introduction = { emptyList() },
            onLoaded = { completed++ },
        )
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            catalog.load(current, refresh = false) { results += it }
        }
        job.cancelAndJoin()
        assertEquals(CalendarResults(listOf(pending)), results.single())
        assertEquals(0, completed)
        catalog.load(current, refresh = false) { results += it }
        assertEquals(listOf(21 to 1, 21 to 2, 21 to 2, 1 to 1, 1 to 2, 11 to 1, 11 to 2), requests)
        assertEquals(3, completed)
        assertEquals(CalendarResults(listOf(pending), loading = false), results.last())
    }

    @Test
    fun scheduleSeparatesApproximateDatesAndMatchesFollowedNamesByRole() {
        val first = announcement("RJ000001", season = 1, day = 4).copy(circle = " moon ")
        val second = announcement("RJ000002", season = 1, day = 4).copy(actors = listOf("Other", "HANA"))
        val wrongRole = announcement("RJ000003", season = 11, day = 14).copy(circle = "Hana")
        val early = announcement("RJ000004", season = 1).copy(circle = "Moon")
        val late = announcement("RJ000005", season = 21).copy(actors = listOf("Hana"))
        val restricted = announcement("RJ000006", season = 21, day = 29).copy(
            circle = "Moon",
            rating = ContentRating.R15,
        )
        val works = listOf(restricted, late, wrongRole, first, second, early)
        val follows = listOf(FollowSubscription("a", circle), FollowSubscription("b", actor))
        val followed = CalendarSchedule(works, false, follows, onlyFollowing = true, today = month.atDay(1))
        assertEquals(listOf(first, second), followed.dated)
        assertEquals(mapOf(month.atDay(4) to listOf(first, second)), followed.byDate)
        assertEquals(listOf(early, late), followed.pending)
        val all = CalendarSchedule(works, true, emptyList(), onlyFollowing = false, today = month.atDay(1))
        assertEquals(listOf(first, second, wrongRole, restricted), all.dated)
        assertFalse(month.atDay(21) in all.byDate)
    }

    @Test
    fun scheduleGroupsReleasedWorksByPeriodAndKeepsUpcomingSeparate() {
        val onSale = announcement("RJ000001", season = 1).copy(released = true)
        val pastDated = announcement("RJ000002", season = 11, day = 14)
        val todayWork = announcement("RJ000003", season = 11, day = 20)
        val upcoming = announcement("RJ000004", season = 21, day = 25)
        val approximate = announcement("RJ000005", season = 21)
        val overdueApproximate = announcement("RJ000006", season = 1)
        val works = listOf(upcoming, approximate, pastDated, onSale, todayWork, overdueApproximate)
        val schedule = CalendarSchedule(works, true, emptyList(), onlyFollowing = false, today = month.atDay(20))

        assertEquals(listOf(todayWork, upcoming), schedule.dated)
        assertEquals(listOf(overdueApproximate, pastDated, approximate), schedule.pending)
        assertEquals(mapOf(1 to listOf(onSale)), schedule.releasedBySeason)
    }

    @Test
    fun unreadCalendarCombinesVisibleNoticesAndPrefersCreatorDetailsForDuplicateSales() {
        val matched = announcement("RJ000001", season = 11)
        val saved = announcement("RJ000002", season = 21)
        val restricted = announcement("RJ000003", season = 21).copy(rating = ContentRating.R18)
        val read = announcement("RJ000004", season = 1)
        val followed = FollowUpdate.Dlsite(
            listOf(actor),
            DlsiteFollowWork(matched.workNumber, matched.title, "2028-02-17", matched.productUrl, matched.rating),
        )
        val source = FollowUpdate.Source(
            listOf(circle),
            WorkSummary(WorkRef(SourceId.ASMR_ONE, "5"), "New", rating = ContentRating.GENERAL),
        )
        val personal = PersonalData(
            followUpdates = listOf(source, followed),
            calendarBookmarks = listOf(
                CalendarBookmark(matched, released = true, unread = true),
                CalendarBookmark(saved, released = true, unread = true),
                CalendarBookmark(restricted, released = true, unread = true),
                CalendarBookmark(read, released = true, unread = false),
            ),
        )
        val savedNotice = FollowUpdate.Dlsite(
            emptyList(),
            DlsiteFollowWork(
                saved.workNumber,
                saved.title,
                "",
                "https://www.dlsite.com/home/work/=/product_id/RJ000002.html",
                saved.rating,
            ),
        )
        assertEquals(listOf(source, followed, savedNotice), personal.calendarUpdates())
        val all = personal.copy(showRestricted = true).calendarUpdates()
        assertEquals(4, all.size)
        assertEquals(restricted.workNumber, all.last().dlsite?.workNumber)
    }

    private fun announcement(number: String, season: Int, day: Int? = null) = DlsiteAnnouncement(
        workNumber = number,
        title = "Title $number",
        url = "https://www.dlsite.com/home/announce/=/product_id/$number.html",
        circle = "Other",
        actors = emptyList(),
        description = "",
        coverUrl = "",
        releaseDate = day?.let { month.atDay(it).toString() }.orEmpty(),
        rating = ContentRating.GENERAL,
        month = month.toString(),
        season = season,
    )
}
