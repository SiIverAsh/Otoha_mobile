package io.github.otoha.ios

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json

class CalendarCatalogTest {
    private val month = LocalDate(2028, 2, 1)
    private val today = LocalDate(2028, 2, 24)
    private val work = Announcement(
        "RJ123456", "雨音", "水色", emptyList(), "", null, month, 21, today,
    )

    @Test
    fun cachesAreScopedToOneStoreAndFollowUpdatesDoNotRepeat() = runTest {
        val requests = mutableListOf<CalendarStore>()
        val catalog = CalendarCatalog { query ->
            requests += query.store
            PreviewPage(listOf(work.copy(store = query.store)), hasNext = false)
        }
        for (store in listOf(CalendarStore.HOME, CalendarStore.GIRLS, CalendarStore.HOME)) {
            var result = CalendarResults()
            catalog.load(month, today, refresh = false, store = store) { result = it }
            assertEquals(store, result.works.single().store)
        }
        assertEquals(listOf(CalendarStore.HOME, CalendarStore.GIRLS), requests)
        val creator = Facet(Source.ASMR_ONE, FacetKind.CIRCLE, work.circle, "11")
        assertTrue(work.matches(creator))
        val newWork = Work("123456", work.title, work.circle, null, emptyList(), emptyList())
        val notices = listOf(FollowNotice(newWork, listOf(creator)))
        val library = Library(follows = listOf(creator)).checkedFeed("A", notices).checkedFeed("B", emptyList())
        assertTrue(library.followNotices.isEmpty())
        val updates = library.checkedFeed("B", notices).checkedFeed("B", notices)
        assertEquals(newWork.key, updates.followNotices.single().key)
    }

    @Test
    fun retriesOnlyFailedPagesAndKeepsPendingWorksOffTheGrid() = runTest {
        val requests = mutableListOf<Pair<Int, Int>>()
        val pending = work.copy(number = "RJ654321", date = null)
        val past = work.copy(number = "RJ123457", date = LocalDate(2028, 2, 22))
        val catalog = CalendarCatalog { query ->
            requests += query.season to query.page
            when (requests.size) {
                1 -> PreviewPage(listOf(work, past), hasNext = true)
                2 -> throw CatalogException("网络中断")
                else -> PreviewPage(listOf(work, pending), hasNext = false)
            }
        }

        var result = CalendarResults()
        catalog.load(month, today, refresh = false) { result = it }
        assertEquals(listOf(work), result.works)
        assertTrue(result.errors.single().contains("下旬第 2 页"))
        catalog.load(month, today, refresh = false) { result = it }
        assertEquals(listOf(21 to 1, 21 to 2, 21 to 2), requests)
        assertEquals(1, result.byDate.size)
        assertEquals(listOf(work), result.byDate[today])
        assertEquals(listOf(pending), result.pending)
        assertFalse(result.loading)
        assertTrue(result.errors.isEmpty())
    }

    @Test
    fun cacheExpiresAndRefreshPreservesTheLastGoodScheduleDuringFailure() = runTest {
        var now = Instant.fromEpochMilliseconds(0)
        var calls = 0
        val catalog = CalendarCatalog(now = { now }) {
            calls++
            if (calls == 2) throw CatalogException("网络中断")
            PreviewPage(if (calls == 1) listOf(work) else emptyList(), hasNext = false)
        }
        var result = CalendarResults()
        repeat(2) { catalog.load(month, today, refresh = false) { result = it } }
        assertEquals(1, calls)
        now += 15.minutes
        catalog.load(month, today, refresh = false) { result = it }
        assertEquals(2, calls)
        assertEquals(listOf(work), result.works)
        assertTrue(result.errors.isNotEmpty())
        catalog.load(month, today, refresh = true) { result = it }
        assertTrue(result.works.isEmpty())
    }

    @Test
    fun midnightClearsExpiredSelectionAndMovesTheTwelveMonthWindow() = runTest {
        val state = CalendarState({ error("No network") }, StandardTestDispatcher(testScheduler))
        state.updateDay(LocalDate(2028, 2, 29))
        state.goToToday()
        assertEquals(LocalDate(2028, 2, 29), state.selected)
        state.updateDay(LocalDate(2028, 3, 1))
        assertNull(state.selected)
        assertEquals(LocalDate(2028, 3, 1), state.month)
        assertEquals(LocalDate(2029, 2, 1), state.last)
        state.select(state.today)
        state.select(state.today)
        assertNull(state.selected)
        val oldLibrary = Json.decodeFromString<Library>("""{"privateMode":true}""")
        assertTrue(oldLibrary.previews.isEmpty())
        val saved = oldLibrary.copy(previews = listOf(SavedPreview(work)))
        assertEquals(saved, Json.decodeFromString<Library>(Json.encodeToString(saved)))
    }
}
