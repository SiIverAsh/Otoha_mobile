package io.github.otoha.mobile

import io.github.otoha.core.ContentRating
import io.github.otoha.core.DlsiteAnnouncement
import io.github.otoha.core.DlsiteFollowWork
import io.github.otoha.core.FacetKind
import io.github.otoha.core.FacetValue
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkRef
import io.github.otoha.core.WorkSummary
import java.io.IOException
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
    fun windowsIncludeTheLastDayOfEachPeriodAndSkipPastMonths() {
        fun seasons(day: Int) = query.copy(today = month.atDay(day)).windows.map { it.season }

        assertEquals(listOf(1, 11, 21), seasons(10))
        assertEquals(listOf(11, 21), seasons(11))
        assertEquals(listOf(11, 21), seasons(20))
        assertEquals(listOf(21), seasons(21))
        assertEquals(listOf(21), seasons(29))
        assertTrue(query.copy(month = month.minusMonths(1)).windows.isEmpty())
        assertEquals(listOf(1, 11, 21), query.copy(month = month.plusMonths(1)).windows.map { it.season })
    }

    @Test
    fun partialFailureKeepsStreamedPagesAndRetriesOnlyTheIncompletePeriod() = runBlocking {
        val yesterday = announcement("RJ000001", season = 11, day = 19)
        val today = announcement("RJ000002", season = 11, day = 20)
        val pending = announcement("RJ000003", season = 21)
        val confirmed = pending.copy(releaseDate = month.atDay(28).toString())
        val requests = mutableListOf<Int>()
        val completed = mutableListOf<List<DlsiteAnnouncement>>()
        val catalog = CalendarCatalog(
            read = { window, publish ->
                requests += window.season
                if (window.season == 11) {
                    listOf(yesterday, today).also(publish)
                } else {
                    publish(listOf(pending))
                    if (requests.count { it == 21 } == 1) throw IOException("Page two unavailable")
                    listOf(confirmed).also(publish)
                }
            },
            introduction = { emptyList() },
            onLoaded = { completed += it },
        )
        val results = mutableListOf<CalendarResults>()
        catalog.load(query, refresh = false) { results += it }
        assertEquals(CalendarResults(listOf(today)), results.first())
        assertEquals(CalendarResults(listOf(today, pending), loading = false, failed = true), results.last())
        assertEquals(listOf(listOf(yesterday, today)), completed)

        catalog.load(query, refresh = false) { results += it }
        assertEquals(listOf(11, 21, 21), requests)
        assertEquals(listOf(listOf(yesterday, today), listOf(confirmed)), completed)
        assertEquals(CalendarResults(listOf(today, confirmed), loading = false), results.last())
    }

    @Test
    fun cachedPagesFilterPastDaysAndRespectRefreshExpiryAndStorefront() = runBlocking {
        var now = 0L
        val current = query.copy(today = month.atDay(21))
        val dated = announcement("RJ000001", season = 21, day = 21)
        val pending = announcement("RJ000002", season = 21)
        val requests = mutableListOf<CalendarWindow>()
        val catalog = CalendarCatalog(
            read = { window, publish ->
                requests += window
                listOf(dated, pending).also(publish)
            },
            introduction = { emptyList() },
            onLoaded = {},
            now = { now },
        )
        val results = mutableListOf<CalendarResults>()
        catalog.load(current, refresh = false) { results += it }
        assertEquals(listOf(dated, pending), results.last().works)
        now = Duration.ofMinutes(14).toMillis()
        catalog.load(current.copy(today = month.atDay(22)), refresh = false) { results += it }
        assertEquals(listOf(pending), results.last().works)
        assertEquals(1, requests.size)

        now = Duration.ofMinutes(15).toMillis()
        catalog.load(current, refresh = false) {}
        assertEquals(2, requests.size)
        catalog.load(current, refresh = true) {}
        assertEquals(3, requests.size)
        catalog.load(current.copy(storefront = "girls"), refresh = false) {}
        assertEquals(listOf("home", "home", "home", "girls"), requests.map { it.storefront })
    }

    @Test
    fun cancellingAnIncompletePeriodDoesNotCacheOrMarkItFailed() = runBlocking {
        val current = query.copy(today = month.atEndOfMonth())
        val pending = announcement("RJ000001", season = 21)
        val results = mutableListOf<CalendarResults>()
        var attempts = 0
        var completed = 0
        val catalog = CalendarCatalog(
            read = { _, publish ->
                attempts++
                publish(listOf(pending))
                if (attempts == 1) awaitCancellation()
                listOf(pending)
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
        assertEquals(2, attempts)
        assertEquals(1, completed)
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
        val followed = CalendarSchedule(works, showRestricted = false, follows = follows, onlyFollowing = true)
        assertEquals(listOf(first, second), followed.dated)
        assertEquals(mapOf(month.atDay(4) to listOf(first, second)), followed.byDate)
        assertEquals(listOf(early, late), followed.pending)
        val all = CalendarSchedule(works, showRestricted = true, follows = emptyList(), onlyFollowing = false)
        assertEquals(listOf(first, second, wrongRole, restricted), all.dated)
        assertFalse(month.atDay(21) in all.byDate)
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
