package io.github.otoha.core

import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test

class Asmr18ReleaseDateTest {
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
                    <table id="work_outline">
                        <tr><th>更新日</th><td>2026年1月14日</td></tr>
                        <tr><th>販売日</th><td><a>2024年2月29日</a></td></tr>
                    </table>
                """.trimIndent()
                else -> error("Unexpected request $url")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200)
                .message("Test response").body(html.toResponseBody()).build()
        }.build()
        val client = Asmr18Client(SourceHttp(transport))

        val detail = client.detail(Asmr18Parser.ref(WORK_URL))

        assertEquals("2024-02-29", detail.summary.releaseDate)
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

        assertEquals("", DlsiteTrackListParser.parseWorkPage(html).releaseDate)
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

    private companion object {
        const val WORK_URL = "https://asmr18.fans/boys/rj01175528/"
        const val PRODUCT_URL = "https://www.dlsite.com/maniax/work/=/product_id/RJ01175528.html"
        const val STREAM_URL = "https://cdn3.cloudintech.net/file/RJ01175528/RJ01175528.m3u8"
    }
}
