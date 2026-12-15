package io.github.otoha.core

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test

class DlsiteFollowWorksTest {
    private val circle = FacetValue(SourceId.ASMR18, FacetKind.CIRCLE, "circle/雨音", "雨音")
    private val actor = FacetValue(SourceId.ASMR_ONE, FacetKind.ACTOR, "actor", "雨音")

    @Test fun usesTheSearchFieldForTheFollowedCreditAndOrdersByRelease() {
        val namedCircle = circle.copy(name = "雨音 / 音声")
        val urls = DlsiteStorefront.entries.map { dlsiteFollowUrl(namedCircle, it) }
        assertEquals(listOf("maniax", "girls", "bl"), urls.map { it.pathSegments.first() })
        assertEquals(
            listOf("maniax", "fsr", "=", "keyword", "%22%E9%9B%A8%E9%9F%B3+%2F+%E9%9F%B3%E5%A3%B0%22", "work_type", "SOU", "order", "release_d"),
            urls.first().encodedPathSegments.take(9),
        )
        assertFalse(urls.first().toString().contains("%20"))
        val actorUrl = dlsiteFollowUrl(actor, DlsiteStorefront.MANIAX)
        assertEquals(listOf("keyword_creater", "\"雨音\""), actorUrl.pathSegments.subList(3, 5))
    }

    @Test fun independentlyChecksTheMakerAndCastAndSkipsAnnouncements() {
        val html = results(
            row("RJ123456", maker = "雨音", voice = "別の声優", badge = "GEN") +
                row("RJ123457", maker = "別の社団", voice = "雨音", badge = "R15") +
                row("RJ123459", maker = "雨音アーカイブ", voice = "雨音アーカイブ") +
                row("RJ123458", maker = "雨音", voice = "雨音", expected = true),
        )
        val url = dlsiteFollowUrl(circle, DlsiteStorefront.MANIAX)
        val circleWorks = parseDlsiteFollowWorks(html, url, circle)
        val actorWorks = parseDlsiteFollowWorks(html, url, actor)

        assertEquals(listOf("RJ123456" to ContentRating.GENERAL), circleWorks.map { it.workNumber to it.rating })
        assertEquals(listOf("RJ123457" to ContentRating.R15), actorWorks.map { it.workNumber to it.rating })
        assertEquals("2026-12-01", circleWorks.single().releaseDate)
    }

    @Test fun maniaxSearchKeepsWorksLinkedToTheAixStorefront() {
        val url = dlsiteFollowUrl(actor, DlsiteStorefront.MANIAX)
        val html = results(row("RJ123456") + row("RJ01234567", storefront = "aix"))

        val works = parseDlsiteFollowWorks(html, url, actor)

        assertEquals(listOf("RJ123456", "RJ01234567"), works.map { it.workNumber })
        assertEquals("https://www.dlsite.com/aix/work/=/product_id/RJ01234567.html", works.last().url)
        assertEquals(ContentRating.R18, works.last().rating)
    }

    @Test fun aixLinksStillRequireTheExpectedHostAndProductNumber() {
        val url = dlsiteFollowUrl(actor, DlsiteStorefront.MANIAX)
        val card = row("RJ123456", storefront = "aix")
        val invalidLinks = listOf(
            "https://example.org/aix/work/=/product_id/RJ123456.html",
            "/aix/work/=/product_id/RJ123457.html",
            "/unknown/work/=/product_id/RJ123456.html",
        )
        for (link in invalidLinks) {
            val html = results(card.replace("/aix/work/=/product_id/RJ123456.html", link))
            assertFailsWith<SourceException> { parseDlsiteFollowWorks(html, url, actor) }
        }
    }

    @Test fun distinguishesARecognizedEmptySearchFromAnUnreadableResponse() {
        val url = dlsiteFollowUrl(circle, DlsiteStorefront.MANIAX)
        val noMatches = """<div id="search_result_list" class="loading_display_open"><div class="work_not_found"></div></div>"""
        assertEquals(emptyList(), parseDlsiteFollowWorks(noMatches, url, circle))
        assertFailsWith<SourceException> { parseDlsiteFollowWorks("<div>Unavailable</div>", url, circle) }
    }

    @Test fun readsOnlyTheRequestedStorefrontAndOrdersUniqueWorksByRelease() = runBlocking {
        val requested = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("www.dlsite.com", request.url.host)
            assertEquals("locale=ja-jp; adultchecked=1", request.header("Cookie"))
            val storefront = request.url.pathSegments.first()
            requested += storefront
            val rows = row("RJ123456", storefront = storefront) +
                row("RJ123460", day = 4, storefront = storefront) +
                row("RJ123456", storefront = storefront)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200)
                .message("OK").body(results(rows).toResponseBody()).build()
        }.build()
        val works = SourceHttp(client).getDlsiteFollowWorks(circle, DlsiteStorefront.BL)
        assertEquals(listOf("bl"), requested)
        assertEquals(listOf("RJ123460", "RJ123456"), works.map { it.workNumber })
        assertEquals("https://www.dlsite.com/bl/work/=/product_id/RJ123460.html", works.first().url)
        assertEquals(ContentRating.R18, works.first().rating)
    }

    @Test fun resolvesAsmrOneCircleViaVerifiedProfileAndFallsBackWhenUnmatched() = runBlocking {
        val alma = FacetValue(SourceId.ASMR_ONE, FacetKind.CIRCLE, "63018", "Alma")
        val renamed = FacetValue(SourceId.ASMR_ONE, FacetKind.CIRCLE, "1003987", "Do")
        assertEquals("RG63018", dlsiteMakerId(alma))
        assertEquals("RG01003987", dlsiteMakerId(renamed))

        val verifiedClient = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val segments = request.url.pathSegments
            assertEquals("circle", segments[1])
            assertEquals("RG63018.html", segments.last())
            val body = profile("Alma", row("RJ01448507", maker = "Alma", day = 6))
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200)
                .message("OK").body(body.toResponseBody()).build()
        }.build()
        val profileWorks = SourceHttp(verifiedClient).getDlsiteFollowWorks(alma, DlsiteStorefront.MANIAX)
        assertEquals(listOf("RJ01448507"), profileWorks.map { it.workNumber })

        val requests = mutableListOf<List<String>>()
        val fallbackClient = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val segments = request.url.pathSegments
            requests += segments.take(2)
            val body = if (segments[1] == "circle") {
                """<div class="prof_maker_name">Different Circle</div>"""
            } else {
                results(row("RJ01167735", maker = "Do", day = 5, storefront = "girls"))
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200)
                .message("OK").body(body.toResponseBody()).build()
        }.build()
        val fallbackWorks = SourceHttp(fallbackClient).getDlsiteFollowWorks(renamed, DlsiteStorefront.GIRLS)
        assertEquals(listOf(listOf("girls", "circle"), listOf("girls", "fsr")), requests)
        assertEquals(listOf("RJ01167735"), fallbackWorks.map { it.workNumber })
    }

    private fun results(rows: String): String = """
        <div id="search_result_list" class="loading_display_open">
          <table data-component="search-result-list">$rows</table>
        </div>
    """.trimIndent()

    private fun profile(makerName: String, rows: String): String = """
        <div class="prof_maker_name">$makerName</div>
        <div id="search_result_list" class="_search_result_list">
          <table data-component="search-result-list">$rows</table>
        </div>
    """.trimIndent()

    private fun row(
        workNumber: String,
        maker: String = "雨音",
        voice: String = "雨音",
        badge: String = "",
        expected: Boolean = false,
        day: Int = 1,
        storefront: String = "maniax",
    ): String = """
        <tr data-component="search-result-item" data-list_item_product_id="$workNumber">
          <td>
            ${if (expected) """<span class="expected_date">発売予定</span>""" else ""}
            <a data-component="search-result-title-link" href="/$storefront/work/=/product_id/$workNumber.html">雨音 新作</a>
            <dl>
              <dd class="maker_name">
                <a href="/$storefront/circle/profile/=/maker_id/RG00001.html">$maker</a>
                <span class="author"><a href="/$storefront/fsr/=/keyword_creater/actor">$voice</a></span>
              </dd>
            </dl>
            <span class="icon_$badge"></span>
            <ul><li class="sales_date">販売日:&nbsp;2026年12月${day}日</li></ul>
          </td>
        </tr>
    """.trimIndent()
}
