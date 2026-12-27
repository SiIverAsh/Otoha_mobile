package io.github.otoha.core

import java.util.Base64
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test

class Asmr18PlaybackTest {
    private val pageUrl = "https://asmr18.fans/allages/rj01784580/"
    private val ref = Asmr18Parser.ref(pageUrl)
    private val api = "https://asmr18.fans/wp-content/themes/ASMR18/api/play.php?v=RJ01784580"
    private val base = "https://cdn3.cloudintech.net/s/test_-token/1900000000/RJ01784580/"
    private val hlsBase = "https://hls.asmr18.fans/s/fresh_-token/1900000001/RJ01784580/"
    private val html = """
        <h1>Example</h1>
        <label for="file1">RJ01784580</label>
        <div class="tab_content" id="file1_content">
          <video data-hls="MDg1NDg3MTBKUg" data-file="OHUzbS4wODU0ODcxMEpS" data-chapters="1"></video>
        </div>
        <div id="chapter"><a data-value="0">Intro</a><a data-value="351">Second</a></div>
    """.trimIndent()

    @Test fun refreshObtainsANewDirectoryWithoutChangingTheChapterQueue() = runBlocking {
        val requests = mutableListOf<String>()
        var directory = base
        val client = Asmr18Client(request = { url, source ->
            assertEquals(SourceId.ASMR18, source)
            requests += url
            when (url) {
                pageUrl -> html
                api -> """{"u":"$directory"}"""
                else -> error("Unexpected request")
            }
        })
        val first = client.detail(ref)
        directory = hlsBase
        val refreshed = client.detail(ref)

        assertEquals(listOf(pageUrl, api, pageUrl, api), requests)
        assertEquals(listOf(0L, 351_000L), first.tracks.map { it.clipStartMs })
        assertEquals(first.tracks, first.queueFor(first.tracks.last()))
        assertTrue(first.tracks.all { it.url == base + "RJ01784580.m3u8" && it.isHls })
        assertTrue(refreshed.tracks.all { it.url == directory + "RJ01784580.m3u8" })
        assertEquals(first.tracks.map { it.id }, refreshed.tracks.map { it.id })
        assertEquals(first.tracks.map { it.clipStartMs }, refreshed.tracks.map { it.clipStartMs })
        val legacy = Asmr18Parser.parseWork(pageUrl, html.replace(
            Regex("<video.*?</video>"),
            "<script>src='https://cdn3.cloudintech.net/file/RJ01784580/RJ01784580.m3u8'</script>",
        ))
        assertEquals(legacy.tracks.map { it.id }, refreshed.tracks.map { it.id })
        assertEquals(legacy.tracks.map { it.directory }, refreshed.tracks.map { it.directory })
    }

    @Test fun signedTabsShareOneRequestButKeepTheirOwnFilesAndChapters() = runBlocking {
        val page = "<h1>Multi</h1>" + listOf("RJ01784580", "RJ01784580+no+bgm").mapIndexed { i, name ->
            """
                <label for="file$i">Version $i</label><div class="tab_content" id="file${i}_content">
                  <video data-hls="MDg1NDg3MTBKUg" data-file="${field("$name.m3u8")}"></video>
                  <div id="chapter"><a data-value="0">Intro $i</a><a data-value="12">End $i</a></div>
                </div>
            """
        }.joinToString("")
        var calls = 0
        val client = Asmr18Client(request = { url, _ ->
            when (url) {
                pageUrl -> page
                api -> { calls++; """{"u":"$base"}""" }
                else -> error("Unexpected request")
            }
        })
        val detail = client.detail(ref)
        assertEquals(1, calls)
        assertEquals(listOf("Intro 0", "End 0", "Intro 1", "End 1"), detail.tracks.map { it.title })
        assertEquals(2, detail.queueFor(detail.tracks.first()).size)
        assertNotEquals(detail.tracks.first().directory, detail.tracks.last().directory)
        assertEquals(base + "RJ01784580+no+bgm.m3u8", detail.tracks.last().url)
    }

    @Test fun malformedOrUnrelatedPlayersCannotTriggerAPlaybackRequest() = runBlocking {
        for (invalid in listOf(
            html.replace("MDg1NDg3MTBKUg", field("RJ01784581")),
            html.replace("MDg1NDg3MTBKUg", "!"),
            html.replace("OHUzbS4wODU0ODcxMEpS", field("../other.m3u8")),
            html.replace("OHUzbS4wODU0ODcxMEpS", field("https://example.org/x.m3u8")),
            html.replace("OHUzbS4wODU0ODcxMEpS", field("not-a-playlist.mp3")),
        )) {
            val client = Asmr18Client(request = { url, _ -> assertEquals(pageUrl, url); invalid })
            assertFailsWith<SourceException> { client.detail(ref) }
        }
    }

    @Test fun playbackResponsesMustMatchTheTrustedCdnAndRequestedEdition() {
        val page = Asmr18Parser.parseWorkPage(pageUrl, html)
        for (bad in listOf(
            base.replace("https:", "http:"), base.replace("cdn3", "user@cdn3"),
            base.replace(".net/", ".net.evil.test/"), base.replace(".net/", ".net:9443/"),
            base.replace("RJ01784580", "RJ01784581"), base.replace("/s/", "/other/"),
            "${base}extra/", "${base}?q=", "${base}#fragment", "invalid uri",
        )) {
            val error = assertFailsWith<SourceException> { page.detail("""{"u":"$bad"}""") }
            assertFalse(error.message.orEmpty().contains("test_-token"))
        }
        for (body in listOf("not JSON", "[]", "{}", """{"u":null}""")) {
            assertFailsWith<SourceException> { page.detail(body) }
        }
    }

    @Test fun firstPartyHlsHostOnlyAcceptsSignedPlaylistsForTheRequestedWork() {
        val page = Asmr18Parser.parseWorkPage(pageUrl, html)
        val detail = page.detail("""{"u":"$hlsBase"}""")
        assertEquals(2, detail.tracks.size)
        assertTrue(detail.tracks.all { Asmr18Parser.validMediaUrl(it.url) })
        for (bad in listOf(
            hlsBase.replace("https:", "http:"), hlsBase.replace("hls.", "user@hls."),
            hlsBase.replace(".fans/", ".fans.evil.test/"), hlsBase.replace(".fans/", ".fans:9443/"),
            hlsBase.replace("hls.", "other."), hlsBase.replace("/s/", "/file/"),
        )) {
            assertFailsWith<SourceException> { page.detail("""{"u":"$bad"}""") }
            assertFalse(Asmr18Parser.validMediaUrl(bad + "index.m3u8"))
        }
        val mismatch = hlsBase.replace("RJ01784580", "RJ01784581")
        assertFailsWith<SourceException> { page.detail("""{"u":"$mismatch"}""") }
    }

    @Test fun variantLookupsSupportSignedPathsAndStillCheckTheCdn() {
        val manifest = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=500\n"
        for (directory in listOf(base, hlsBase)) {
            val master = directory + "master.m3u8"
            assertEquals(directory + "audio/main.m3u8", resolveAsmr18VariantPlaylistUrl(master, manifest + "audio/main.m3u8"))
            assertNull(resolveAsmr18VariantPlaylistUrl(master, manifest + "https://example.org/audio.m3u8"))
        }
    }

    private fun field(text: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(text.reversed().toByteArray())
}
