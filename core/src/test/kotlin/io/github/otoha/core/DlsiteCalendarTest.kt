package io.github.otoha.core

import java.time.YearMonth
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test

class DlsiteCalendarTest {
    private val month = YearMonth.of(2027, 1)
    private val query = DlsiteCalendarQuery(month, "home", 11)

    @Test fun readsVoiceWorksMarksOnSaleAsReleasedAndKeepsApproximateDatesSeparate() {
        val html = results(
            card("RJ01000001") +
                card("RJ123456", "2027年01月中旬 発売予定") +
                card("RJ123457", "<strong>販売中</strong>") +
                card("RJ123458", "発売予定時期：未定") +
                card("RJ123459", type = "AMT"),
        )
        val page = query.parse(html, page = 1)

        assertFalse(page.hasNext)
        assertEquals(0, page.skippedCount)
        assertEquals(listOf("RJ01000001", "RJ123456", "RJ123457"), page.announcements.map { it.workNumber })
        val exact = page.announcements.first()
        assertEquals("星の声", exact.title)
        assertEquals("月光", exact.circle)
        assertEquals(listOf("花", "空"), exact.actors)
        assertEquals("雨と風", exact.description)
        assertEquals("https://img.dlsite.jp/resize/RJ01000001.jpg", exact.coverUrl)
        assertEquals("https://www.dlsite.com/home/announce/=/product_id/RJ01000001.html", exact.url)
        assertEquals("2027-01-11", exact.releaseDate)
        assertEquals(ContentRating.GENERAL, exact.rating)
        val approximate = page.announcements[1]
        assertEquals("", approximate.releaseDate)
        assertEquals("2027-01", approximate.month)
        assertEquals(11, approximate.season)
        assertFalse(approximate.released)
        val onSale = page.announcements.last()
        assertTrue(onSale.released)
        assertEquals("", onSale.releaseDate)
        assertEquals(11, onSale.season)
    }

    @Test fun malformedCardsDoNotHideValidNeighborsOrLaterPages() {
        val rows = card("RJ123456") +
            card("RJ123457", "2027年01月32日 発売予定") +
            card("RJ123458").replace("/home/", "https://evil.test/") +
            card("RJ123459").replace("img.dlsite.jp", "evil.test") +
            card("RJ123460").replace("expected_date", "missing") +
            card("RJ123461", type = "AMT") +
            card("RJ123462", "販売中") +
            card("RJ123463", "発売予定時期：未定") +
            card("RJ123464")
        val page = query.parse(results(rows, pager(1, 2)), page = 1)
        assertEquals(listOf("RJ123456", "RJ123462", "RJ123464"), page.announcements.map { it.workNumber })
        assertTrue(page.hasNext)
        assertEquals(4, page.skippedCount)
        assertFailsWith<SourceException> { query.parse(results(rows, pager(2, 1)), page = 1) }
    }

    @Test fun rejectsBrokenTemplatesButContinuesPastPagesWithNoEligibleWorks() {
        val filtered = card("RJ123456", type = "AMT") + card("RJ123457", "販売中")
        val bad = card("RJ123458", "invalid") + card("RJ123459").replace("work_category", "missing")
        assertFailsWith<SourceException> { query.parse(results(bad), page = 1) }

        val page = query.parse(results(filtered, pager(1, 2)), page = 1)
        assertEquals(listOf("RJ123457"), page.announcements.map { it.workNumber })
        assertTrue(page.announcements.single().released)
        assertTrue(page.hasNext)
        assertEquals(0, page.skippedCount)

        val mixed = query.parse(results(filtered + card("RJ123460", "invalid"), pager(1, 2)), page = 1)
        assertEquals(listOf("RJ123457"), mixed.announcements.map { it.workNumber })
        assertTrue(mixed.hasNext)
        assertEquals(1, mixed.skippedCount)
    }

    @Test fun lazyCardsUseTheCoverInDataSrc() {
        val html = results(card("RJ123456").replace("<img src=", "<img data-src="))
        val preview = query.parse(html, page = 1).announcements.single()
        assertEquals("https://img.dlsite.jp/resize/RJ123456.jpg", preview.coverUrl)
    }

    @Test fun officialMissingImagePlaceholderDoesNotDiscardTheWholePage() {
        val placeholder = card("RJ123456").replace(
            """src="//img.dlsite.jp/resize/RJ123456.jpg"""",
            """data-src="//www.dlsite.com/images/web/home/no_img_main.gif"""",
        )
        val works = query.parse(results(placeholder + card("RJ123457")), page = 1).announcements
        assertEquals(listOf("", "https://img.dlsite.jp/resize/RJ123457.jpg"), works.map { it.coverUrl })
    }

    @Test fun readsRatingBadgesBeforeUsingTheAdultStorefrontRating() {
        for (section in listOf("maniax", "girls", "bl")) {
            val query = DlsiteCalendarQuery(month, section, 11)
            val rows = card("RJ123456", badge = "icon_GEN") +
                card("RJ123457", badge = "icon_R15") + card("RJ123458")
            val page = query.parse(results(rows.replace("/home/", "/$section/")), page = 1)
            assertEquals(
                listOf(ContentRating.GENERAL, ContentRating.R15, ContentRating.R18),
                page.announcements.map { it.rating },
            )
        }
    }

    @Test fun buildsPaddedPeriodPathsAndRejectsOtherStorefronts() {
        val first = DlsiteCalendarQuery(month, "home", 1)
        val last = DlsiteCalendarQuery(month, "bl", 21)
        assertEquals("/home/announce/list/=/year/2027/mon/1/season/01", first.url(1).encodedPath)
        assertEquals("/bl/announce/list/=/year/2027/mon/1/season/21/page/2", last.url(2).encodedPath)
        assertFailsWith<IllegalArgumentException> { DlsiteCalendarQuery(month, "../home", 1) }
        assertFailsWith<IllegalArgumentException> { DlsiteCalendarQuery(month, "home", 31) }
        assertFailsWith<IllegalArgumentException> { first.url(0) }
        assertFailsWith<IllegalArgumentException> { first.url(101) }
    }

    @Test fun distinguishesAnEmptyPeriodFromABlockedPageAndInvalidDates() {
        val empty = """<div id="main_inner"><p class="title_message_only">販売予定作品はありません</p></div>"""
        assertTrue(query.parse(empty, page = 1).announcements.isEmpty())
        assertFailsWith<SourceException> { query.parse("<html>Access denied</html>", page = 1) }
        assertFailsWith<SourceException> { query.parse(empty, page = 2) }
        val wrongMonth = results(card("RJ123456")).replace("2027年01月中旬", "2027年02月中旬")
        assertFailsWith<SourceException> { query.parse(wrongMonth, page = 1) }
        for (label in listOf("2027年01月上旬", "2027年02月13日", "2027年01月32日", "2027年01月10日")) {
            assertFailsWith<SourceException> { query.parse(results(card("RJ123456", "$label 発売予定")), page = 1) }
        }
    }

    @Test fun rejectsUntrustedStoreAndImageLinksOrMismatchedBackupDates() {
        val html = results(card("RJ123456"))
        val announcement = query.parse(html, page = 1).announcements.single()
        assertFalse(announcement.copy(workNumber = "RJ654321").isValid())
        assertFalse(announcement.copy(releaseDate = "2027-01-21").isValid())
        assertFalse(announcement.copy(released = true).isValid())
        assertTrue(announcement.copy(released = true, releaseDate = "").isValid())
        assertFalse(announcement.copy(month = "2027-13", releaseDate = "").isValid())
        assertFalse(announcement.copy(url = "https://www.dlsite.com.evil.test").isValid())
        assertFalse(announcement.copy(coverUrl = "http://img.dlsite.jp/cover.jpg").isValid())
        assertFalse(announcement.copy(coverUrl = "https://img.dlsite.jp:8080/cover.jpg").isValid())
        assertFailsWith<SourceException> { query.parse(html.replace("/home/", "https://evil.test/"), 1) }
        assertFailsWith<SourceException> { query.parse(html.replace("img.dlsite.jp", "evil.test"), 1) }
    }

    @Test fun aSinglePageCanHaveAnEmptyPaginationCell() {
        val pager = """<table class="global_pagination"><tr><td class="page_no"> </td></tr></table>"""
        val html = results(card("RJ123456"), pager)
        val page = query.parse(html, page = 1)
        assertFalse(page.hasNext)
        assertEquals("RJ123456", page.announcements.single().workNumber)
        assertFailsWith<SourceException> { query.parse(html, page = 2) }
    }

    @Test fun fetchesOnlyTheRequestedPageAndReportsWhetherAnotherPageExists() = runBlocking {
        val paths = mutableListOf<String>()
        val first = results(card("RJ123456") + card("RJ123458", "invalid"), pager(1, 2))
        val second = results(card("RJ123456") + card("RJ123457"), pager(2, 1))
        val http = client(paths, first, second)

        val firstPage = http.getDlsiteCalendarPage(month, "home", 11, 1)
        assertEquals(listOf(query.url(1).encodedPath), paths)
        assertEquals("RJ123456", firstPage.announcements.single().workNumber)
        assertEquals(1, firstPage.skippedCount)
        assertTrue(firstPage.hasNext)

        val secondPage = http.getDlsiteCalendarPage(month, "home", 11, 2)
        assertEquals(listOf("RJ123456", "RJ123457"), secondPage.announcements.map { it.workNumber })
        assertFalse(secondPage.hasNext)
        assertEquals(listOf(query.url(1).encodedPath, query.url(2).encodedPath), paths)
    }

    @Test fun rejectsARepeatedPageWhenResumingWithoutFetchingEarlierPages() = runBlocking {
        val paths = mutableListOf<String>()
        val first = results(card("RJ123456"), pager(1, 2))
        val http = client(paths, first)

        assertFailsWith<SourceException> { http.getDlsiteCalendarPage(month, "home", 11, 2) }
        assertEquals(listOf(query.url(2).encodedPath), paths)
    }

    private fun client(paths: MutableList<String>, vararg pages: String): SourceHttp {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            paths += request.url.encodedPath
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200)
                .message("OK").body(pages[paths.lastIndex].toResponseBody()).build()
        }.build()
        return SourceHttp(client)
    }

    private fun results(rows: String, pagination: String = ""): String = """
        <div id="ana_work_wrapper">
          <h3 class="work_update">2027年01月中旬&nbsp;発売予定作品</h3>
          <div class="n_worklist">$rows</div>
          $pagination
        </div>
    """

    private fun pager(current: Int, other: Int): String = """
        <table class="global_pagination"><tr><td class="page_no">
          <strong>$current</strong><a data-value="$other" href="https://other.test/">$other</a>
        </td></tr></table>
    """

    private fun card(
        number: String,
        expected: String = "2027年01月11日 発売予定",
        type: String = "SOU",
        badge: String = "",
    ): String = """
        <div class="n_worklist_item">
          <a class="work_thumb_inner"><img src="//img.dlsite.jp/resize/$number.jpg"></a>
          <div class="work_category type_$type"></div>
          <dl>
            <dt class="work_name">
              <span class="expected_date">$expected</span>
              <a href="/home/announce/=/product_id/$number.html">星の声</a>
            </dt>
            <dd class="maker_name">
              <a>月光</a><span class="author"><a>花</a><a>空</a><a>花</a></span>
            </dd>
            <dd class="work_text">雨と風</dd>
            <dd class="work_genre"><span class="$badge"></span></dd>
          </dl>
        </div>
    """
}
