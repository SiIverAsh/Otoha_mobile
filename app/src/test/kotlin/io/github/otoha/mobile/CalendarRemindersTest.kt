package io.github.otoha.mobile

import android.content.ContextWrapper
import io.github.otoha.core.ContentRating
import io.github.otoha.core.DlsiteAnnouncement
import java.io.File
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CalendarRemindersTest {
    @get:Rule val temporary = TemporaryFolder()

    private val exact = announcement("RJ01774129")
    private val midMonth = announcement("RJ01774130").copy(releaseDate = "")
    private val restricted = announcement("RJ01774131", ContentRating.R18)
    private var now = Instant.parse("2027-01-10T15:00:00Z").toEpochMilli()

    @Test
    fun archivedBookmarksStayReadAndExistingPreviewsNotifyOnceOnSale() = runBlocking {
        val store = openStore()
        store.setCalendarBookmarked(midMonth.onSale(), bookmarked = true)
        store.setCalendarBookmarked(exact, bookmarked = true)
        store.refreshCalendarBookmarks(listOf(exact.onSale(), midMonth.onSale()))
        assertEquals(listOf(exact.onSale()), store.unread())
        assertTrue(store.data.value.calendarBookmarks.all { it.released })
        store.acknowledgeCalendarReleases(setOf(exact.workNumber))
        store.refreshCalendarBookmarks(listOf(exact, midMonth.onSale()))
        val reopened = openStore()
        val checker = checker(reopened) { error("Confirmed releases should not be checked again") }
        assertEquals(0, checker.check(force = true))
        assertTrue(reopened.unread().isEmpty())
        assertTrue(reopened.data.value.calendarBookmarks.all { it.released })
    }

    @Test
    fun scheduledDatesStartChecksInJapanAndOnlyConfirmedReleasesBecomeUnread() = runBlocking {
        val store = openStore()
        val later = exact.copy(releaseDate = "2027-01-12")
        store.setCalendarBookmarked(later, bookmarked = true)
        store.setCalendarBookmarked(midMonth, bookmarked = true)
        store.setCalendarBookmarked(midMonth, bookmarked = true)
        assertEquals(2, store.data.value.calendarBookmarks.size)

        val requests = mutableListOf<String>()
        val reminders = checker(store) {
            requests += it.workNumber
            false
        }
        now--
        reminders.check(force = true)
        assertTrue(requests.isEmpty())
        now++
        reminders.check()
        assertEquals(listOf(midMonth.workNumber), requests)
        assertTrue(store.data.value.calendarBookmarks.none { it.unread || it.released })

        val reopened = openStore()
        val renamed = midMonth.copy(title = "Updated title")
        reopened.refreshCalendarBookmarks(listOf(renamed))
        val next = checker(reopened) {
            requests += it.workNumber
            true
        }
        next.check()
        assertEquals(1, requests.size)
        next.check(force = true)
        next.check(force = true)
        assertEquals(2, requests.size)
        assertEquals(listOf(renamed), reopened.unread())
        now += 24 * 60 * 60 * 1_000L
        next.check()
        assertEquals(listOf(renamed, later), openStore().unread())
    }

    @Test
    fun acknowledgementsRespectTheShownIdsAndRestrictedSettingAcrossRestarts() = runBlocking {
        val store = openStore()
        store.setCalendarBookmarked(exact, bookmarked = true)
        store.setCalendarBookmarked(restricted, bookmarked = true)
        val checker = checker(store) { true }
        store.refreshCalendarBookmarks(listOf(restricted.onSale()))
        checker.check()
        assertEquals(listOf(exact), store.unread())
        store.setRestricted(true)
        checker.check()
        assertEquals(listOf(restricted, exact), store.unread())

        store.setRestricted(false)
        store.acknowledgeCalendarReleases(setOf(exact.workNumber, restricted.workNumber))
        assertEquals(listOf(restricted), openStore().unread())
        store.setRestricted(true)
        store.refreshCalendarBookmarks(listOf(exact.copy(releaseDate = "2027-01-15")))
        store.setCalendarBookmarked(exact, bookmarked = true)
        checker.check(force = true)
        assertEquals(listOf(restricted), store.unread())
        store.acknowledgeCalendarReleases(setOf(exact.workNumber))
        assertEquals(listOf(restricted), store.unread())
        store.acknowledgeCalendarReleases(setOf(restricted.workNumber))
        assertTrue(openStore().unread().isEmpty())
    }

    @Test
    fun delayedOrRemovedBookmarksIgnoreInFlightResultsAndAreNotRestoredByMonthRefresh() = runBlocking {
        val store = openStore()
        store.setCalendarBookmarked(exact, bookmarked = true)
        store.setCalendarBookmarked(midMonth, bookmarked = true)
        val delayed = exact.copy(releaseDate = "2027-01-18")
        val reminders = checker(store) { item ->
            if (item == exact) store.refreshCalendarBookmarks(listOf(delayed))
            else store.setCalendarBookmarked(item, bookmarked = false)
            true
        }
        reminders.check()
        store.refreshCalendarBookmarks(listOf(midMonth))
        assertEquals(listOf(CalendarBookmark(delayed)), openStore().data.value.calendarBookmarks)
        val next = checker(store) { error("Delayed release should not be checked") }
        assertEquals(0, next.check(force = true))
    }

    @Test
    fun staleChecksCannotMarkReaddedOrNewlyHiddenBookmarksAsReleased() = runBlocking {
        val store = openStore()
        store.setRestricted(true)
        store.setCalendarBookmarked(restricted, bookmarked = true)
        store.setCalendarBookmarked(exact, bookmarked = true)
        val reminders = checker(store) { announcement ->
            if (announcement == exact) {
                store.setCalendarBookmarked(exact, bookmarked = false)
                store.setCalendarBookmarked(exact, bookmarked = true)
            } else {
                store.setRestricted(false)
            }
            true
        }
        reminders.check()
        assertEquals(
            listOf(CalendarBookmark(exact), CalendarBookmark(restricted)),
            openStore().data.value.calendarBookmarks,
        )
    }

    @Test
    fun failuresRetryIndependentlyWhileUnreleasedWorksWaitForTheNextInterval() = runBlocking {
        val store = openStore()
        store.setCalendarBookmarked(midMonth, bookmarked = true)
        store.setCalendarBookmarked(exact, bookmarked = true)
        val requests = mutableListOf<String>()
        val checker = checker(store) {
            requests += it.workNumber
            if (requests.size == 1) throw IOException("offline")
            it == exact
        }
        assertEquals(1, checker.check())
        assertEquals(0, checker.check())
        assertEquals(listOf(exact.workNumber, midMonth.workNumber, exact.workNumber), requests)
        assertEquals(listOf(exact), store.unread())
        now += FOLLOW_CHECK_INTERVAL_MS
        checker.check()
        assertEquals(4, requests.size)
        assertEquals(midMonth.workNumber, requests.last())
    }

    @Test
    fun backupsIgnoreInvalidUrlsAndDuplicateEntriesAndLegacyBackupsHaveNoBookmarks() {
        val legacy = """{"formatVersion":1,"exportedAtMs":1,"data":{}}"""
        assertTrue(PersonalDataBackupCodec.decode(legacy).calendarBookmarks.isEmpty())
        val valid = CalendarBookmark(exact, released = true, unread = true)
        val badUrl = CalendarBookmark(midMonth.copy(url = "https://example.org/"))
        val badDate = CalendarBookmark(restricted.copy(releaseDate = "2027-02-31"))
        val unconfirmed = CalendarBookmark(midMonth, unread = true)
        val bookmarks = listOf(valid, badUrl, badDate, unconfirmed, valid.copy(unread = false))
        val backup = PersonalDataBackupCodec.encode(PersonalData(calendarBookmarks = bookmarks))
        val restored = PersonalDataBackupCodec.decode(backup)
        assertEquals(listOf(valid), restored.calendarBookmarks)
        val store = openStore()
        store.importPersonalData(restored)
        assertEquals(listOf(exact), openStore().unread())
        store.setCalendarBookmarked(exact, bookmarked = false)
        assertTrue(openStore().data.value.calendarBookmarks.isEmpty())
    }

    private fun AppStore.unread(): List<DlsiteAnnouncement> =
        data.value.calendarBookmarks.filter { it.unread }.map { it.announcement }

    private fun checker(store: AppStore, load: suspend (DlsiteAnnouncement) -> Boolean) =
        CalendarReminderChecker(store, load, Dispatchers.Unconfined, now = { now })

    private fun openStore(): AppStore = AppStore(object : ContextWrapper(RuntimeEnvironment.getApplication()) {
        override fun getFilesDir(): File = temporary.root
    })

    private fun announcement(
        number: String,
        rating: ContentRating = ContentRating.GENERAL,
    ): DlsiteAnnouncement {
        val section = if (rating == ContentRating.GENERAL) "home" else "maniax"
        return DlsiteAnnouncement(
            workNumber = number,
            title = "Voice",
            url = "https://www.dlsite.com/$section/announce/=/product_id/$number.html",
            circle = "Circle",
            actors = listOf("Voice actor"),
            description = "Preview",
            coverUrl = "https://img.dlsite.jp/modpub/images2/work/doujin/RJ01775000/${number}_img_main.jpg",
            releaseDate = "2027-01-11",
            rating = rating,
            month = "2027-01",
            season = 11,
        )
    }
}
