package io.github.otoha.core

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test

class DlsiteSeriesTest {
    @Test fun publishedSeriesRequiresBothAnIdentifierAndADisplayName() {
        val body = """[{"workno":"RJ123456","series_id":"SRI0123","series_name":" 雨音 "}]"""
        val series = requireNotNull(parseDlsiteSeries(body, "RJ123456", "home"))
        assertEquals(FacetValue(SourceId.ASMR_ONE, FacetKind.SERIES, "SRI0123", "雨音", "home"), series)
        assertEquals("www.dlsite.com", dlsiteSeriesUrl(series, 2, ReleaseOrder.DESCENDING).host)
        assertNull(dlsiteSeriesFacet("../SRI0123", "雨音", "home"))
        assertNull(dlsiteSeriesFacet("SRI0123", " ", "home"))
        assertFailsWith<IllegalArgumentException> { dlsiteSeriesUrl(series.copy(queryValue = "../"), 1, ReleaseOrder.ASCENDING) }
    }

    @Test fun lookupRequestsOnlyAnUnresolvedEditionsPublishedSeries() = runBlocking {
        val urls = mutableListOf<String>()
        val http = SourceHttp(OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            urls += request.url.toString()
            val body = """[{"workno":"RJ123456","series_id":"SRI1234","series_name":"Album"}]"""
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200)
                .message("OK").body(body.toResponseBody()).build()
        }.build())
        val client = AsmrOneClient(http)
        val work = WorkSummary(WorkRef(SourceId.ASMR_ONE, "123456"), "Work", "RJ123456", rating = ContentRating.GENERAL)
        val series = FacetValue(SourceId.ASMR_ONE, FacetKind.SERIES, "SRI1234", "Album", "home")
        assertEquals(series, client.lookupSeries(work.copy(facets = listOf(series))))
        assertNull(client.lookupSeries(work.copy(workNumber = "")))
        assertEquals(emptyList<String>(), urls)
        assertEquals(series, client.lookupSeries(work))
        assertEquals(listOf("https://www.dlsite.com/home/api/=/product.json?workno=RJ123456&locale=ja_JP"), urls)
    }

    @Test fun missingAndMismatchedEditionsHaveDistinctResults() {
        assertNull(parseDlsiteSeries("[]", "RJ123456", "maniax"))
        assertNull(parseDlsiteSeries("""[{"workno":"RJ123456"}]""", "RJ123456", "maniax"))
        assertFailsWith<SourceException> { parseDlsiteSeries("{}", "RJ123456", "maniax") }
        assertFailsWith<SourceException> {
            parseDlsiteSeries("""[{"workno":"RJ999999"}]""", "RJ123456", "maniax")
        }
    }

    @Test fun seriesUrlsApplyReleaseOrderBeforePagination() {
        val series = FacetValue(SourceId.ASMR_ONE, FacetKind.SERIES, "SRI0123", "雨音", "home")
        for ((order, expected) in listOf(ReleaseOrder.ASCENDING to "release", ReleaseOrder.DESCENDING to "release_d")) {
            val segments = dlsiteSeriesUrl(series, 3, order).pathSegments
            assertEquals(expected, segments[segments.indexOf("order") + 1])
            assertEquals("3", segments[segments.indexOf("page") + 1])
        }
    }

    @Test fun archiveIgnoresRecommendationsAndRecognizesTheNextPage() {
        val html = """
            <li data-list_item_product_id="RJ999999">Suggested work</li>
            <ul id="search_result_img_box">
              <li data-component="search-result-item" data-list_item_product_id="RJ123456"></li>
              <li data-component="search-result-item" data-list_item_product_id="RJ123456"></li>
              <li data-component="search-result-item" data-list_item_product_id="RJ11223344"></li>
            </ul>
            <table class="global_pagination"><tr><td class="page_no">
              <a href="/home/fsr/=/page/2/" data-value="2">次へ</a>
            </td></tr></table>
        """.trimIndent()
        val numbers = listOf("RJ123456", "RJ11223344")
        assertEquals(DlsiteSeriesPage(numbers, true), parseDlsiteSeriesPage(html, 1))
        assertEquals(DlsiteSeriesPage(numbers, false), parseDlsiteSeriesPage(html, 2))
        assertFailsWith<SourceException> { parseDlsiteSeriesPage("<html>Unavailable</html>", 1) }
    }

    @Test fun emptyArchiveIsValidOnlyOnItsFirstPage() {
        val empty = """<ul id="search_result_img_box"></ul>"""
        assertEquals(DlsiteSeriesPage(emptyList(), false), parseDlsiteSeriesPage(empty, 1))
        assertFailsWith<SourceException> { parseDlsiteSeriesPage(empty, 999) }
    }
}
