package io.github.otoha.ios

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class DualCatalogTest {
    @Test
    fun localizedTagsUseOriginalNamesOnTheSelectedMirrorAndKeepPageCounts() = runTest {
        val catalog = Catalog { url ->
            assertTrue(url.startsWith("https://example.com/custom/api/"))
            if (url.endsWith("/tags/")) {
                """[{"id":9,"name":"rain","i18n":{"zh-cn":{"name":"雨声"},"ja-jp":{"name":"雨音"}}}]"""
            } else {
                assertTrue("search/%24tag%3arain%24%20%24va%3aa%24?" in url.lowercase())
                assertTrue("sort=asc" in url)
                """{"works":[{"id":1,"title":"Rain","age_category_string":"r15"}],
                    "pagination":{"totalCount":31,"pageSize":30}}"""
            }
        }
        catalog.mirror = " https://EXAMPLE.com/custom/ "
        val tag = catalog.facets(Source.ASMR_ONE, FacetKind.TAG).single()
        assertEquals("雨声", tag.name)
        assertEquals("雨音", tag.japaneseTagName)
        val actor = Facet(Source.ASMR_ONE, FacetKind.ACTOR, "A", "actor-a")
        val request = BrowseRequest(facets = listOf(actor, tag), showRestricted = true, ascending = true)
        val page = catalog.browse(request)
        assertEquals(2, page.totalPages)
        assertTrue(page.works.single().restricted)
        assertFailsWith<IllegalArgumentException> { catalog.mirror = "https://user:pw@example.com/" }
    }

    @Test
    fun nativeTagIntersectionHidesRestrictedCardsAndRetriesOnlyUnverifiedMembers() = runTest {
        val source = Source.ASMR18
        val root = "https://asmr18.fans/"
        fun tag(name: String): Facet {
            val url = "${root}genre/$name/"
            return Facet(source, FacetKind.TAG, name, url, url)
        }
        val actor = Facet(source, FacetKind.ACTOR, "A", "${root}cv/a/", "${root}cv/a/")
        var attempts = 0
        val catalog = Catalog { url ->
            when (url) {
                "${root}page/2/?tag=a%2Bb" -> """
                    <body class="archive tag"><div id="main"><div class="post-list">
                    <a href="/allages/rj123456/">Rain</a><a href="/boys/rj123457/">Hidden</a>
                    </div></div><a class="next page-numbers"></a></body>
                """
                "${root}allages/rj123456/" -> {
                    if (attempts++ == 0) throw CatalogException("offline")
                    """<h1>Rain</h1><div id="post-tag"><a href="/cv/a/">A</a></div>"""
                }
                else -> error("Unexpected request $url")
            }
        }
        val page = catalog.browse(BrowseRequest(source, page = 2, facets = listOf(tag("b"), tag("a"), actor)))
        assertTrue(page.hasMore)
        assertEquals(1, page.hiddenCount)
        assertEquals(1, page.failedCount)
        val verified = catalog.retryFailed(page)
        assertEquals(0, verified.failedCount)
        assertEquals(listOf("A"), verified.works.single().voices)
        assertFalse(validAsmr18Facet(tag("%2f")))
        assertFalse(validAsmr18Facet(tag("%252f")))
    }

    @Test
    fun verifiedNumberedTracksReuseOneProductPageAndOneCreditsResponse() = runTest {
        var products = 0
        val catalog = Catalog { url ->
            when {
                url.endsWith("/workInfo/7") -> """{"id":7,"title":"Rain","age_category_string":"general"}"""
                url.endsWith("/tracks/7") -> """
                    [{"type":"audio","title":"01.wav","duration":12,"mediaStreamUrl":"https://cdn.example/a"},
                     {"type":"audio","title":"02.wav","duration":25,"mediaStreamUrl":"https://cdn.example/b"}]
                """
                url.endsWith("/home/work/=/product_id/RJ000007.html") -> """
                    <ul class="c-productContent__trackList">
                    <li class="c-productContent__trackListItem">
                        <span class="c-productContent__trackItemTitle">First</span>
                        <span class="c-productContent__trackItemTime">00:12</span>
                    </li><li class="c-productContent__trackListItem">
                        <span class="c-productContent__trackItemTitle">Second</span>
                        <span class="c-productContent__trackItemTime">００：２５</span>
                    </li></ul>
                """
                "/home/api/=/product.json?" in url -> {
                    products++
                    """[{"workno":"RJ000007","creaters":{"illust_by":[{"name":"Pen"}]},
                        "regist_date":"2026-03-06 12:00:00","series_id":"SRI7","series_name":"Nature"}]"""
                }
                else -> error("Unexpected request $url")
            }
        }
        val detail = catalog.detail("7")
        assertEquals(listOf("First", "Second"), detail.tracks.map { it.title })
        assertTrue("First" in detail.productHtml.orEmpty())
        val work = catalog.metadata(detail.work)
        assertEquals("2026-03-06", work.releaseDate)
        assertEquals(listOf("Pen"), work.illustrators)
        assertEquals("SRI7", catalog.series(work)?.id)
        assertEquals(1, products)
    }

    @Test
    fun unchapteredVersionsRequireACompleteManifestMatchingPublishedDurations() = runTest {
        val work = Work("allages/rj123456", "Rain", "", null, emptyList(), emptyList(), Source.ASMR18)
        val base = "https://cdn1.cloudintech.net/file/"
        val catalog = Catalog { url ->
            when (url) {
                "https://asmr18.fans/allages/rj123456/" ->
                    """<h1>Rain</h1><script>var url='${base}master.m3u8'</script>"""
                "https://www.dlsite.com/home/work/=/product_id/RJ123456.html" ->
                    """<div class="c-productContent__text">1 Opening (2:00)<br>2 Ending (5:40)</div>"""
                "${base}master.m3u8" -> "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=256000\nplaylist.m3u8"
                "${base}playlist.m3u8" -> "#EXTM3U\n#EXTINF:460.5,\npart.ts\n#EXT-X-ENDLIST"
                else -> error("Unexpected request $url")
            }
        }
        val result = catalog.detail(work, showRestricted = false)
        assertEquals(listOf("Opening", "Ending"), result.tracks.map { it.title })
        assertEquals(120_000L, result.tracks.last().startMs)
        assertEquals(340_500L, result.tracks.last().durationMs)
        assertTrue(result.tracks.all { it.url == "${base}master.m3u8" })
    }

    @Test
    fun chaptersStayInTheirVersionAndRejectOffsiteMedia() = runTest {
        val work = Work("allages/rj123456", "Rain", "", null, emptyList(), emptyList(), Source.ASMR18)
        val catalog = Catalog { url ->
            if (url.endsWith("/home/work/=/product_id/RJ123456.html")) return@Catalog "<html/>"
            if (url.endsWith("/api/tracks/123456")) return@Catalog "[]"
            assertEquals("https://asmr18.fans/allages/rj123456/", url)
            """
                <h1>Rain</h1><label for="se">SE</label><label for="dry">Dry</label>
                <div id="se_content" class="tab_content">
                <script>var a='https://cdn1.cloudintech.net/file/se.m3u8'</script>
                <div id="chapter"><a data-value="0"><span>0:00</span>First</a>
                <a data-value="12.5">Last</a></div></div>
                <div id="dry_content" class="tab_content">
                <script>var b='https://cdn2.cloudintech.net/file/dry.m3u8'
                var c='https://other.example/file/dry.m3u8'</script></div>
            """
        }
        val tracks = catalog.detail(work, showRestricted = false).tracks
        assertEquals(listOf("First", "Last", "Dry"), tracks.map { it.title })
        assertEquals(12_500L, tracks.first().durationMs)
        assertEquals(12_500L, tracks[1].startMs)
        assertEquals(2, tracks.distinctBy { it.directory }.size)
        assertTrue(tracks.all { it.isHls })
        assertFailsWith<CatalogException> { catalog.detail(work.copy(id = "boys/rj123456"), showRestricted = false) }
    }
}
