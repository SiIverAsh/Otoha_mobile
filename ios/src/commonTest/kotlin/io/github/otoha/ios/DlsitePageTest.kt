package io.github.otoha.ios

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate

class DlsitePageTest {
    private val month = LocalDate(2028, 2, 1)
    private val query = DlsitePage(month, season = 21, page = 1)

    @Test
    fun keepsApproximateDatesOffTheDayGridAndFiltersNonGeneralWorks() {
        val cards = card("RJ01000001") + card("RJ123456", "2028年02月下旬 発売予定") +
            card("RJ123457", "販売中") + card("RJ123458", "発売予定時期：未定") +
            card("RJ123459").replace("type_SOU", "type_AMT") +
            listOf("icon_R15", "icon_R18", "icon_ADL").joinToString("") { card("RJ123460").replace("icon_GEN", it) }
        val result = query.parse(listing(cards))
        assertFalse(result.hasNext)
        assertEquals(0, result.skippedCount)
        assertEquals(listOf("RJ01000001", "RJ123456"), result.works.map { it.number })
        val work = result.works.first()
        assertEquals("雨と風", work.title)
        assertEquals(listOf("花", "空"), work.actors)
        assertEquals("https://img.dlsite.jp/resize/RJ01000001.jpg", work.coverUrl)
        assertEquals(LocalDate(2028, 2, 29), work.date)
        assertNull(result.works.last().date)
    }

    @Test
    fun skipsInvalidLinksAndDatesWithoutLosingAValidNeighborOrTheNextPage() {
        val cards = card("RJ123456").replace("/home/", "https://wrong.test/") +
            card("RJ123457").replace("img.dlsite.jp", "img.dlsite.jp.wrong.test") +
            card("RJ123458", "2028年02月30日 発売予定") + card("RJ123459", "2028年02月20日 発売予定") +
            card("RJ123460").replace("img.dlsite.jp/resize/RJ123460.jpg", "www.dlsite.com/images/web/home/no_img_main.gif")
        val result = query.parse(listing(cards, pager))
        assertTrue(result.hasNext)
        assertEquals(4, result.skippedCount)
        assertNull(result.works.single().coverUrl)
        val next = DlsitePage(month, season = 21, page = 2)
        assertEquals("https://www.dlsite.com/home/announce/list/=/year/2028/mon/2/season/21/page/2", next.url)
        assertTrue(DlsitePage(month, season = 1, page = 1).url.endsWith("/season/01"))
        assertFailsWith<CatalogException> { next.parse(listing(cards, pager)) }
    }

    @Test
    fun distinguishesEmptyPeriodsFromBlockedPagesAndBrokenResponses() {
        val empty = """<div id="main_inner"><p class="title_message_only">販売予定作品はありません</p></div>"""
        assertTrue(query.parse(empty).works.isEmpty())
        assertFailsWith<CatalogException> { query.parse("<html>Access denied</html>") }
        assertFailsWith<CatalogException> { query.parse(listing(card("RJ123456", "2028年02月中旬 発売予定"))) }
        assertFailsWith<CatalogException> { query.parse(listing(card("RJ123456")).replace("02月下旬", "03月上旬")) }
        assertFailsWith<CatalogException> { query.parse(listing(card("RJ123456"), pager.replace("\"2\"", "\"3\""))) }
    }

    private val pager = """
        <div class="global_pagination"><div class="page_no">
          <strong>1</strong><a data-value="2" href="https://wrong.test/">2</a>
        </div></div>
    """

    private fun listing(cards: String, pagination: String = ""): String = """
        <div id="ana_work_wrapper">
          <h3 class="work_update">2028年02月下旬&nbsp;発売予定作品</h3>
          $cards
          $pagination
        </div>
    """

    private fun card(number: String, date: String = "2028年02月29日 発売予定"): String = """
        <div class="n_worklist_item">
          <a class="work_thumb_inner"><img data-src="//img.dlsite.jp/resize/$number.jpg"></a>
          <div class="work_category type_SOU"></div><span class="icon_GEN"></span>
          <dl>
            <dt class="work_name">
              <span class="expected_date">$date</span>
              <a href="/home/announce/=/product_id/$number.html">雨と風</a>
            </dt>
            <dd class="maker_name"><a>月光</a><span class="author"><a>花</a><a>空</a><a>花</a></span></dd>
          </dl>
        </div>
    """
}
