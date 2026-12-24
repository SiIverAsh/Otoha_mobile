package io.github.otoha.ios

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate

class ReleaseNoticeTest {
    private val today = LocalDate(2027, 1, 11)
    private val work = Announcement(
        number = "RJ123456",
        title = "Rain",
        circle = "Circle",
        actors = emptyList(),
        description = "",
        coverUrl = null,
        month = LocalDate(2027, 1, 1),
        season = 11,
        date = null,
    )

    @Test
    fun startsOnFirstDayOfPeriodButSkipsFutureDatesAndPreviouslyNotifiedWorks() = runTest {
        val due = SavedPreview(work)
        val later = work.copy(number = "RJ123457", date = LocalDate(2027, 1, 12))
        val nextPeriod = work.copy(number = "RJ123458", season = 21)
        val read = SavedPreview(work.copy(number = "RJ123459"), released = true)
        val saved = listOf(due, SavedPreview(later), SavedPreview(nextPeriod), read)
        val notices = mutableListOf<SavedPreview>()
        val failures = checkReleases(saved, today, { url ->
            assertEquals("https://www.dlsite.com/home/api/=/product.json?workno=RJ123456&locale=ja_JP", url)
            """[{"workno":"RJ123456","on_sale":1,"is_reserve_work":false,"title":"Rain"}]"""
        }) { notices += it }
        assertEquals(0, failures)
        assertSame(due, notices.single())
    }

    @Test
    fun continuesAfterFailuresAndExcludesReservationsAndMissingOrUnreleasedEditions() = runTest {
        val saved = (1..7).map { SavedPreview(work.copy(number = "RJ10000$it", date = today)) }
        val notices = mutableListOf<SavedPreview>()
        val failures = checkReleases(saved, today, { url ->
            when (val number = url.substringAfter("workno=").substringBefore('&')) {
                "RJ100001" -> throw CatalogException("offline")
                "RJ100002" -> "<html>"
                "RJ100003" -> """[{"workno":"RJ999999","on_sale":1,"is_reserve_work":false}]"""
                "RJ100004" -> "[]"
                "RJ100005" -> """[{"workno":"$number","on_sale":1,"is_reserve_work":true}]"""
                "RJ100006" -> """[{"workno":"$number","on_sale":0,"is_reserve_work":false}]"""
                else -> """[{"workno":"$number","on_sale":1,"is_reserve_work":false}]"""
            }
        }) { notices += it }
        assertEquals(3, failures)
        assertEquals(listOf(saved.last()), notices)
    }

    @Test
    fun cancellationStopsTheCheckWithoutNotifying() = runTest {
        assertFailsWith<CancellationException> {
            checkReleases(listOf(SavedPreview(work)), today, { throw CancellationException() }) {
                error("Cancelled lookup must not notify")
            }
        }
    }
}
