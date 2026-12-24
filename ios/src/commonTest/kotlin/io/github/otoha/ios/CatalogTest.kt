package io.github.otoha.ios

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest

private const val WORK = """{"id":7,"title":"Rain","age_category_string":"general"}"""

class CatalogTest {
    @Test
    fun searchEncodesOneSegmentAndFiltersUnsafeEditionsAfterPagination() = runTest {
        val catalog = Catalog { url ->
            val path = url.substringBefore('?').substringAfter("/api/search/")
            assertEquals("%E9%9B%A8%20A%2FB%20%2B%3F%25%23%20%24AGE%3AGENERAL%24", path.uppercase())
            assertTrue("&page=2&" in url)
            """
                {
                    "works":[
                        {
                            "id":7, "title":"Rain", "age_category_string":"all_ages",
                            "mainCoverUrl":"//cdn.example/cover", "circle":{"name":"Circle"},
                            "vas":[{"name":"Alice"},{"name":"Alice"},{"name":"N/A"}],
                            "tags":[{"name":"雨音","i18n":{"zh-cn":{"name":"雨声"}}}]
                        },
                        {"id":8,"title":"Unknown","nsfw":false},
                        {"id":9,"title":"Conflicting","age_category_string":"general","nsfw":true},
                        {"id":10,"title":"Restricted","age_category_string":"r15"}
                    ],
                    "pagination":{"currentPage":2,"pageSize":4,"totalCount":9}
                }
            """.trimIndent()
        }
        val page = catalog.browse(" 雨 A/B +?%# ", page = 2)
        assertTrue(page.hasMore)
        assertEquals(
            Work("7", "Rain", "Circle", "https://cdn.example/cover", listOf("Alice"), listOf("雨声")),
            page.works.single(),
        )
    }

    @Test
    fun discoveryAlwaysRequestsGeneralAndCountsFilteredPages() = runTest {
        val catalog = Catalog { url ->
            assertTrue("/API/SEARCH/%24AGE%3AGENERAL%24?" in url.uppercase())
            """{"works":[{"id":8,"title":"Unknown"}],"pagination":{"pageSize":1,"totalCount":2}}"""
        }
        assertEquals(CatalogPage(emptyList(), hasMore = true), catalog.browse())
        assertFalse(catalog.browse(page = 2).hasMore)
    }

    @Test
    fun invalidIdsAndChangedRatingsNeverTriggerTrackRequests() = runTest {
        val requests = mutableListOf<String>()
        val catalog = Catalog { url ->
            requests += url
            WORK.replace("general", "adult")
        }
        assertFailsWith<CatalogException> { catalog.detail("../other") }
        assertFailsWith<CatalogException> { catalog.detail("7") }
        assertEquals(listOf("https://api.asmr.one/api/workInfo/7"), requests)
        assertFailsWith<CatalogException> { Catalog { WORK }.detail("8") }
    }

    @Test
    fun invalidResponsesDoNotMasqueradeAsEmptyPagesOrSwallowCancellation() = runTest {
        assertFailsWith<CatalogException> { Catalog { "<html>" }.browse() }
        assertFailsWith<CatalogException> { Catalog { "{}" }.browse() }
        assertFailsWith<CatalogException> { Catalog { WORK }.detail("7") }
        assertFailsWith<CancellationException> { Catalog { throw CancellationException() }.browse() }
    }

    @Test
    fun siblingFoldersCannotShareIdsOrQueuesEvenWhenTheirNamesCollide() = runTest {
        val names = listOf("SE", "SE", "SE (2)", "", "未命名", "SE")
        val folders = names.mapIndexed { index, title ->
            """
                {"type":"folder","title":"$title","children":[
                    {"type":"audio","title":"Rain","hash":"same","mediaStreamUrl":"https://cdn.example/$index"}
                ]}
            """.trimIndent()
        }
        val catalog = Catalog { url ->
            if (url.endsWith("/workInfo/7")) WORK else folders.joinToString(prefix = "[", postfix = "]")
        }
        val detail = catalog.detail("7")
        assertEquals(names.size, detail.tracks.distinctBy { it.id }.size)
        assertEquals(names.size, detail.tracks.distinctBy { it.directory }.size)
        assertEquals(listOf("SE"), detail.tracks.first().directory)
        assertEquals(listOf("SE (2)"), detail.tracks[2].directory)
        for (track in detail.tracks) {
            assertEquals(listOf(track), detail.queueFor(track.id)?.tracks)
        }
    }

    @Test
    fun refreshPreservesIdsAcrossCdnChangesAndKeepsSubtitlesInTheirFolder() = runTest {
        var host = "a.example"
        val catalog = Catalog { url ->
            when {
                url.endsWith("/api/workInfo/7") -> WORK
                url.endsWith("/api/tracks/7") -> """
                    [
                        {"type":"folder","title":"A","children":[
                            {"type":"audio","title":"Rain.wav","mediaStreamUrl":"https://$host/a","hash":"same"},
                            {"type":"text","title":"Rain.wav.lrc","mediaDownloadUrl":"https://$host/sub"},
                            {"type":"audio","title":"Rain.wav","mediaStreamUrl":"https://$host/b","hash":"same"}
                        ]},
                        {"type":"folder","title":"B","children":[
                            {"type":"audio","title":"Rain.wav","mediaStreamUrl":"http://$host/c","hash":"same",
                             "duration":2.5,"streamLowQualityUrl":"https://$host/low"},
                            {"type":"audio","title":"Bad","mediaStreamUrl":"https://u:p@$host/invalid"}
                        ]}
                    ]
                """.trimIndent()
                else -> error("Unexpected catalog request")
            }
        }
        val tracks = catalog.detail("7").tracks
        assertEquals(3, tracks.size)
        assertEquals(3, tracks.distinctBy { it.id }.size)
        assertEquals(listOf("A"), tracks.first().directory)
        assertEquals("https://a.example/sub", tracks.first().subtitleUrl)
        assertNull(tracks.last().subtitleUrl)
        assertEquals(2_500L, tracks.last().durationMs)
        assertEquals("https://a.example/low", tracks.last().url)
        host = "b.example"
        val refreshed = catalog.detail("7").tracks
        assertEquals(tracks.map { it.id }, refreshed.map { it.id })
        assertNotEquals(tracks.first().url, refreshed.first().url)
    }
}
