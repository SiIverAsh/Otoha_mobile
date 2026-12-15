package io.github.otoha.core

import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Asmr18ChapterDetailsTest {
    @Test
    fun publishedTracksSplitEachVerifiedVersionIntoItsOwnQueue() = runBlocking {
        val requests = ConcurrentLinkedQueue<String>()
        val detail = client(requests).detail(Asmr18Parser.ref(WORK_URL))
        val versions = detail.tracks.groupBy(AudioTrack::directory).values.toList()

        assertEquals(2, versions.size)
        assertNotEquals(versions[0].first().url, versions[1].first().url)
        for (version in versions) {
            assertEquals(6, version.size)
            assertEquals(
                listOf(0L, 774_000L, 1_550_000L, 2_400_000L, 3_300_000L, 4_200_000L),
                version.map(AudioTrack::clipStartMs),
            )
            assertEquals(version, detail.queueFor(version[1]))
        }
        assertEquals(setOf(WORK_URL, DLSITE_URL, BGM_URL, NO_BGM_URL), requests.toSet())
        assertEquals(4, requests.size)
    }

    @Test
    fun keepsAnUnverifiedVersionAsAnEntireStream() = runBlocking {
        val detail = client(noBgmPlaylist = "5120.000").detail(Asmr18Parser.ref(WORK_URL))

        assertEquals(6, detail.tracks.count { it.url == BGM_URL && it.clipStartMs != null })
        val unverified = detail.tracks.single { it.url == NO_BGM_URL }
        assertNull(unverified.clipStartMs)
        assertEquals(listOf(unverified), detail.queueFor(unverified))
    }

    @Test
    fun playlistFailureKeepsThatVersionPlayableAndOtherVersionSplits() = runBlocking {
        val detail = client(noBgmPlaylist = null).detail(Asmr18Parser.ref(WORK_URL))

        assertEquals(6, detail.tracks.count { it.url == BGM_URL && it.clipStartMs != null })
        assertNull(detail.tracks.single { it.url == NO_BGM_URL }.clipStartMs)
    }

    @Test
    fun stalledPlaylistPreservesCompletedChaptersAndReleaseDateWithinBudget() = runBlocking {
        val date = "<table id='work_outline'><tr><th>販売日</th><td>2024年2月29日</td></tr></table>"
        val transport = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals(DLSITE_URL, request.url.toString())
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200)
                .message("OK").body((date + TRACK_LIST).toResponseBody()).build()
        }.build()
        val source = Asmr18Client(SourceHttp(transport), request = { url, _ ->
            when (url) {
                WORK_URL -> WORK_PAGE
                BGM_URL -> playlist("5164.440")
                NO_BGM_URL -> awaitCancellation()
                else -> error("Unexpected request $url")
            }
        })

        val detail = withTimeout(6_000L) { source.detail(Asmr18Parser.ref(WORK_URL)) }

        assertEquals("2024-02-29", detail.summary.releaseDate)
        assertEquals(6, detail.tracks.count { it.url == BGM_URL && it.clipStartMs != null })
        assertNull(detail.tracks.single { it.url == NO_BGM_URL }.clipStartMs)
    }

    @Test
    fun nativeChaptersKeepTheirBoundariesAndSkipOtherRequests() = runBlocking {
        val requests = ConcurrentLinkedQueue<String>()
        val nativePage = requireNotNull(javaClass.getResource("/asmr18-work.html")).readText()
        val detail = client(requests, workPage = nativePage).detail(Asmr18Parser.ref(WORK_URL))

        assertEquals(
            listOf(0L, 1_825_000L, 3_744_000L, 5_750_000L, 9_069_000L),
            detail.tracks.map(AudioTrack::clipStartMs),
        )
        assertEquals(listOf(WORK_URL), requests.toList())
    }

    @Test
    fun missingTimedTrackListKeepsBothVersionsAndSkipsPlaylistRequests() = runBlocking {
        val requests = ConcurrentLinkedQueue<String>()
        val detail = client(requests, trackList = "<h1>Example album</h1>").detail(Asmr18Parser.ref(WORK_URL))

        assertEquals(listOf(null, null), detail.tracks.map(AudioTrack::clipStartMs))
        assertEquals(listOf(WORK_URL, DLSITE_URL), requests.toList())
    }

    @Test
    fun generalWorkLooksUpItsTimedTrackListInDlsiteHome() = runBlocking {
        val requests = ConcurrentLinkedQueue<String>()
        val workUrl = "https://asmr18.fans/allages/rj01175528/"
        val trackPage = "https://www.dlsite.com/home/work/=/product_id/RJ01175528.html"

        val detail = client(requests, workUrl = workUrl, trackPage = trackPage)
            .detail(Asmr18Parser.ref(workUrl))

        assertEquals(12, detail.tracks.count { it.clipStartMs != null })
        assertEquals(setOf(workUrl, trackPage, BGM_URL, NO_BGM_URL), requests.toSet())
    }

    @Test
    fun incompleteSourceChaptersAllowADurationVerifiedDlsiteSplit() = runBlocking {
        val incompleteChapters = """
            <div id="chapter"><a data-value="12">One jump point</a></div>
        """.trimIndent()
        val workPage = WORK_PAGE.replaceFirst("</script></div>", "</script>$incompleteChapters</div>")

        val detail = client(workPage = workPage).detail(Asmr18Parser.ref(WORK_URL))

        assertEquals(6, detail.tracks.count { it.url == BGM_URL && it.clipStartMs != null })
        assertEquals(6, detail.tracks.count { it.url == NO_BGM_URL && it.clipStartMs != null })
    }

    @Test
    fun incompleteSourceChaptersStayNavigableIfDlsiteCannotSplitTheStream() = runBlocking {
        val incompleteChapters = """
            <div id="chapter"><a data-value="12">One jump point</a></div>
        """.trimIndent()
        val workPage = WORK_PAGE.replaceFirst("</script></div>", "</script>$incompleteChapters</div>")
        val detail = client(workPage = workPage, trackList = "<h1>Example album</h1>")
            .detail(Asmr18Parser.ref(WORK_URL))

        val wholeTrack = detail.tracks.single { it.url == BGM_URL }
        assertNull(wholeTrack.clipStartMs)
        assertEquals(listOf(Chapter("One jump point", 12_000)), wholeTrack.chapters)
    }

    @Test
    fun dualEffectCandidatesAndMasterPlaylistsSplitEachMatchingStream() = runBlocking {
        val requests = ConcurrentLinkedQueue<String>()
        val variantUrl = "https://cdn3.cloudintech.net/file/RJ01175528/bgm/media.m3u8"
        val dualTrackPage = """
            <div class="c-productContent__text">
            ♦tr01_プロローグ♦ (10:00)<br>
            ♦tr02_本編♦ (BGM有/20:00) / (BGM無/18:00)
            </div>
        """.trimIndent()
        val transport = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val url = request.url.toString()
            requests += url
            val body = when (url) {
                WORK_URL -> WORK_PAGE
                DLSITE_URL -> dualTrackPage
                BGM_URL -> "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=256000\nbgm/media.m3u8"
                variantUrl -> playlist("1800.200")
                NO_BGM_URL -> playlist("1680.100")
                else -> error("Unexpected request $url")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200)
                .message("Test response").body(body.toResponseBody()).build()
        }.build()

        val detail = Asmr18Client(SourceHttp(transport)).detail(Asmr18Parser.ref(WORK_URL))
        val versions = detail.tracks.groupBy(AudioTrack::directory).values.toList()

        assertEquals(2, versions.size)
        assertEquals(listOf(600_000L, 1_200_200L), versions[0].map(AudioTrack::durationMs))
        assertEquals(listOf(600_000L, 1_080_100L), versions[1].map(AudioTrack::durationMs))
        assertEquals(setOf(WORK_URL, DLSITE_URL, BGM_URL, variantUrl, NO_BGM_URL), requests.toSet())
    }

    @Test
    fun translatedEditionFallsBackToJapaneseTimingsAndLocalizesUntimedTrackTitles() = runBlocking {
        val requests = ConcurrentLinkedQueue<String>()
        val enWorkUrl = "https://asmr18.fans/boys/rj01772599/"
        val enDlsiteUrl = "https://www.dlsite.com/maniax/work/=/product_id/RJ01772599.html"
        val jpDlsiteUrl = "https://www.dlsite.com/maniax/work/=/product_id/RJ01772586.html"
        val streamUrl = "https://cdn3.cloudintech.net/file/RJ01772599/RJ01772599.m3u8"
        val enDlsiteHtml = """
            <div class="c-workEdition__list">
                <a href="/maniax/work/=/product_id/RJ01772586.html" data-component="work-language-link" data-work-no="RJ01772586">
                    <span class="c-workEdition__itemLabel">日本語</span>
                </a>
            </div>
            <div class="c-productContent__text">
                Track00 Title call<br>
                Track01 Main story<br>
                TrackSP Bonus story
            </div>
        """.trimIndent()
        val jpDlsiteHtml = """
            <div class="c-productContent__text">
                Track00_タイトルコール(08:19)<br>
                Track01_本編(23:54)→フィニッシュ1回目[13:23]<br>
                TrackSP_特典(07:35)
            </div>
        """.trimIndent()
        val transport = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val url = request.url.toString()
            requests += url
            val body = when (url) {
                enWorkUrl -> "<h1>English Edition</h1><script>const src='$streamUrl';</script>"
                enDlsiteUrl -> enDlsiteHtml
                jpDlsiteUrl -> jpDlsiteHtml
                streamUrl -> playlist("2388.500")
                else -> error("Unexpected request $url")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200)
                .message("OK").body(body.toResponseBody()).build()
        }.build()

        val detail = Asmr18Client(SourceHttp(transport)).detail(Asmr18Parser.ref(enWorkUrl))
        assertEquals(
            listOf("Title call", "Main story", "TrackSP Bonus story"),
            detail.tracks.map(AudioTrack::title),
        )
        assertEquals(listOf(0L, 499_000L, 1_933_000L), detail.tracks.map(AudioTrack::clipStartMs))
    }

    @Test
    fun fallsBackToAsmrOneTrackTimingsWhenDlsiteHasNoDurations() = runBlocking {
        val requests = ConcurrentLinkedQueue<String>()
        val untimedDlsiteHtml = """
            <ul class="c-productContent__trackList">
                <li class="c-productContent__trackListItem">
                    <div class="c-productContent__trackItemTitle">Track 1 Opening</div>
                    <div class="c-productContent__trackItemTime"></div>
                </li>
                <li class="c-productContent__trackListItem">
                    <div class="c-productContent__trackItemTitle">Track 2 Main</div>
                    <div class="c-productContent__trackItemTime"></div>
                </li>
            </ul>
        """.trimIndent()
        val asmrOneTracksUrl = "https://api.asmr.one/api/tracks/1175528"
        val asmrOneTracksJson = """
            [
                {"type":"audio","title":"01.mp3","duration":600.2,"mediaStreamUrl":"https://media.test/1.mp3"},
                {"type":"audio","title":"02.mp3","duration":1200.3,"mediaStreamUrl":"https://media.test/2.mp3"}
            ]
        """.trimIndent()
        val transport = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val url = request.url.toString()
            requests += url
            val body = when (url) {
                WORK_URL -> "<h1>Album</h1><script>const src='$BGM_URL';</script>"
                DLSITE_URL -> untimedDlsiteHtml
                asmrOneTracksUrl -> asmrOneTracksJson
                BGM_URL -> playlist("1801.000")
                else -> error("Unexpected request $url")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200)
                .message("OK").body(body.toResponseBody()).build()
        }.build()
        val http = SourceHttp(transport)
        val asmrOne = AsmrOneClient(http, mirrors = listOf("https://api.asmr.one"))
        val detail = Asmr18Client(http, fallbackAsmrOne = { asmrOne }).detail(Asmr18Parser.ref(WORK_URL))

        assertEquals(listOf("Track 1 Opening", "Track 2 Main"), detail.tracks.map(AudioTrack::title))
        assertEquals(listOf(0L, 600_200L), detail.tracks.map(AudioTrack::clipStartMs))
    }

    private fun client(
        requests: ConcurrentLinkedQueue<String> = ConcurrentLinkedQueue(),
        noBgmPlaylist: String? = "5164.440",
        workPage: String = WORK_PAGE,
        trackList: String = TRACK_LIST,
        workUrl: String = WORK_URL,
        trackPage: String = DLSITE_URL,
    ): Asmr18Client {
        val transport = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val url = request.url.toString()
            requests += url
            val body = when (url) {
                workUrl -> workPage
                trackPage -> trackList
                BGM_URL -> playlist("5164.440")
                NO_BGM_URL -> noBgmPlaylist?.let(::playlist)
                else -> error("Unexpected request $url")
            }
            val status = if (body == null) 503 else 200
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status)
                .message("Test response").body(body.orEmpty().toResponseBody()).build()
        }.build()
        return Asmr18Client(SourceHttp(transport))
    }

    private fun playlist(duration: String): String = """
        #EXTM3U
        #EXTINF:$duration,
        segment.ts
        #EXT-X-ENDLIST
    """.trimIndent()

    private companion object {
        const val WORK_URL = "https://asmr18.fans/boys/rj01175528/"
        const val DLSITE_URL = "https://www.dlsite.com/maniax/work/=/product_id/RJ01175528.html"
        const val BGM_URL = "https://cdn3.cloudintech.net/file/RJ01175528/RJ01175528.m3u8"
        const val NO_BGM_URL = "https://cdn3.cloudintech.net/file/RJ01175528/RJ01175528+no+bgm.m3u8"
        val WORK_PAGE = """
            <h1>Example album</h1><label for="file1">RJ01175528</label><label for="file2">RJ01175528 no bgm</label>
            <div class="tab_content" id="file1_content"><script>const src='$BGM_URL';</script></div>
            <div class="tab_content" id="file2_content"><script>const src='$NO_BGM_URL';</script></div>
        """.trimIndent()
        val TRACK_LIST = """
            <div class="c-productContent__text">
            トラック1『Chapter One』(12:54)<br>
            トラック2『Chapter Two』(12:56)<br>
            トラック3『Chapter Three』(14:10)<br>
            トラック4『Chapter Four』(15:00)<br>
            トラック5『Chapter Five』(15:00)<br>
            トラック6『Chapter Six』(16:02)
            </div>
        """.trimIndent()
    }
}
