package io.github.otoha.core

import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test

class Asmr18ReleaseDateTest {
    private val oldFavorite = WorkSummary(
        ref = WorkRef(SourceId.ASMR18, "allages/rj01752865"),
        title = "Work",
        rating = ContentRating.GENERAL,
    )

    @Test
    fun oldFavoriteGetsItsOwnEditionDateWithoutRequiringCredits() = runBlocking {
        val requests = ConcurrentLinkedQueue<String>()
        val http = respondWith(requests) {
            """[
                {"workno":"RJ123456","regist_date":"2024-01-30 00:00:00"},
                {"workno":"RJ01752865","regist_date":"2024-02-29 00:00:00","creaters":[],"genres":{}}
            ]"""
        }

        assertEquals("2024-02-29", http.getAsmr18ReleaseDate(oldFavorite))
        assertEquals(
            listOf("https://www.dlsite.com/home/api/=/product.json?workno=RJ01752865&locale=ja_JP"),
            requests.toList(),
        )
    }

    @Test
    fun foreignSourcesAndMismatchedOrInvalidNumbersNeverRequestDlsite() = runBlocking {
        val requests = ConcurrentLinkedQueue<String>()
        val http = respondWith(requests) { error("Unexpected product request") }

        assertNull(http.getAsmr18ReleaseDate(oldFavorite.copy(ref = WorkRef(SourceId.ASMR_ONE, "RJ01752865"))))
        assertNull(http.getAsmr18ReleaseDate(oldFavorite.copy(ref = WorkRef(SourceId.ASMR18, "allages/rj1234"))))
        assertNull(http.getAsmr18ReleaseDate(oldFavorite.copy(workNumber = "RJ123456")))
        assertEquals(emptyList(), requests.toList())
    }

    @Test
    fun missingDatesAreDifferentFromLookupFailures() = runBlocking {
        assertNull(respondWith { "[]" }.getAsmr18ReleaseDate(oldFavorite))
        assertNull(respondWith { """[{"workno":"RJ01752865","regist_date":null}]""" }
            .getAsmr18ReleaseDate(oldFavorite))
        assertNull(respondWith { """[{"workno":"RJ01752865","regist_date":"2025-02-29"}]""" }
            .getAsmr18ReleaseDate(oldFavorite))
        assertNull(respondWith(code = 404) { "Missing" }.getAsmr18ReleaseDate(oldFavorite))
        assertNull(respondWith(code = 410) { "Removed" }.getAsmr18ReleaseDate(oldFavorite))
        val wrongEdition = respondWith { """[{"workno":"RJ123456","regist_date":"2024-02-29"}]""" }
        assertFailsWith<SourceException> { wrongEdition.getAsmr18ReleaseDate(oldFavorite) }
        val unavailable = respondWith(code = 503) { "Unavailable" }
        assertEquals(503, assertFailsWith<SourceException> { unavailable.getAsmr18ReleaseDate(oldFavorite) }.status)
    }

    @Test
    fun existingDlsiteLookupProvidesTheReleaseDateWithoutTimedTracks() = runBlocking {
        val requests = ConcurrentLinkedQueue<String>()
        val transport = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val url = request.url.toString()
            requests += url
            val html = when (url) {
                WORK_URL -> """
                    <h1>Example album</h1>
                    <script>const src='$STREAM_URL';</script>
                """.trimIndent()
                PRODUCT_URL -> """
                    <link rel="canonical" href="$PRODUCT_URL">
                    <table id="work_outline">
                        <tr><th>更新日</th><td>2026年1月14日</td></tr>
                        <tr><th>販売日</th><td><a>2024年2月29日</a></td></tr>
                    </table>
                    <section class="c-productContent">
                        <div class="c-productContent__text">作品の紹介</div>
                    </section>
                """.trimIndent()
                else -> error("Unexpected request $url")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200)
                .message("Test response").body(html.toResponseBody()).build()
        }.build()
        val client = Asmr18Client(SourceHttp(transport))

        val detail = client.detail(Asmr18Parser.ref(WORK_URL))

        assertEquals("2024-02-29", detail.summary.releaseDate)
        assertEquals(listOf(IntroductionBlock.Paragraph("作品の紹介")), detail.introduction)
        assertEquals(STREAM_URL, detail.tracks.single().url)
        assertEquals(listOf(WORK_URL, PRODUCT_URL), requests.toList())
    }

    @Test
    fun productDateRequiresAnExplicitLabelAndValidCalendarDay() {
        val html = """
            <table id="work_outline">
                <tr><th>更新日</th><td>2026-01-14</td></tr>
                <tr><th>販売日</th><td>2025年2月29日</td></tr>
            </table>
            <table><tr><th>販売日</th><td>2024-02-29</td></tr></table>
        """.trimIndent()

        assertEquals("", DlsiteTrackListParser.parseWorkPage(html, "RJ01175528").releaseDate)
    }

    @Test
    fun productPageForAnotherEditionDoesNotSupplyTheReleaseDate() {
        val html = """
            <link rel="canonical" href="https://www.dlsite.com/maniax/work/=/product_id/RJ123456.html">
            <table id="work_outline"><tr><th>販売日</th><td>2024年2月29日</td></tr></table>
        """.trimIndent()

        assertEquals("", DlsiteTrackListParser.parseWorkPage(html, "RJ01175528").releaseDate)
    }

    @Test
    fun archiveAndSearchPostTimestampsDoNotBecomeReleaseDates() {
        val html = """
            <body class="search-results"><main id="main"><div class="post-list">
                <a href="$WORK_URL">
                    <div class="post-list-time">2026年11月28日4時</div>
                    <span>Example album</span>
                </a>
            </div></main></body>
        """.trimIndent()

        val archive = Asmr18Parser.parseCatalog("boys", 1, html)
        val search = Asmr18Parser.parseSearch(1, html, "https://asmr18.fans/?s=album")

        assertEquals("", archive.works.single().releaseDate)
        assertEquals("", search.works.single().releaseDate)
    }

    private fun respondWith(
        requests: ConcurrentLinkedQueue<String> = ConcurrentLinkedQueue(),
        code: Int = 200,
        body: (String) -> String,
    ): SourceHttp {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val url = request.url.toString()
            requests += url
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code)
                .message("Test response").body(body(url).toResponseBody()).build()
        }.build()
        return SourceHttp(client)
    }

    private companion object {
        const val WORK_URL = "https://asmr18.fans/boys/rj01175528/"
        const val PRODUCT_URL = "https://www.dlsite.com/maniax/work/=/product_id/RJ01175528.html"
        const val STREAM_URL = "https://cdn3.cloudintech.net/file/RJ01175528/RJ01175528.m3u8"
    }
}
