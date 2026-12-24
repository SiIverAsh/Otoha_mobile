package io.github.otoha.ios

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest

private const val RAIN_PAGE = """{"works":[{"id":7,"title":"Rain","age_category_string":"general"}]}"""

class DiscoveryTest {
    @Test
    fun clearingSearchRestoresTheFilteredPageAndInactiveSourceOrder() = runTest {
        val state = Discovery(showRestricted = true)
        state.order(true)
        state.switchSource(Source.ASMR18)
        state.selectCategory("girls")
        state.reload(3)
        state.load(Catalog { url ->
            assertEquals("https://asmr18.fans/girls/page/3/", url)
            """<div id="main"><a href="/girls/rj123456/">Rain</a></div>"""
        })
        assertEquals("Rain", state.result?.works?.single()?.title)
        val home = state.grid
        state.openSearch()
        state.input = "Rain"
        state.submit()
        state.order(false)
        state.load(Catalog { RAIN_PAGE })
        val firstResults = state.grid
        state.switchSource(Source.ASMR18)
        state.load(Catalog { url ->
            assertEquals("https://asmr18.fans/?s=Rain", url)
            """<body class="search-no-results"><div id="main"></div></body>"""
        })
        assertEquals("无结果", state.searchStatus(Source.ASMR18))
        state.switchSource(Source.ASMR_ONE)
        assertSame(firstResults, state.grid)
        state.clearQuery()
        state.load(Catalog { error("Clearing the query must not start another request") })
        assertNull(state.result)
        assertNull(state.searchStatus(Source.ASMR18))
        state.closeSearch()
        assertSame(home, state.grid)
        assertEquals(3, state.page)
        assertEquals("girls", state.category)
        state.switchSource(Source.ASMR_ONE)
        assertEquals(true, state.ascending)
    }

    @Test
    fun detailTransfersOnlyLatestFacetWhileSourceFiltersAndSearchStaySeparate() = runTest {
        val state = Discovery()
        val actor = Facet(Source.ASMR_ONE, FacetKind.ACTOR, "Speaker", "alice")
        val tag = Facet(Source.ASMR_ONE, FacetKind.TAG, "掏耳", "2")
        val other = tag.copy(name = "雨", id = "3")
        state.fromDetail(actor)
        state.apply(FacetKind.TAG, listOf(tag, other))
        assertEquals(setOf(actor, tag, other), state.facets.toSet())
        state.fromDetail(tag)
        state.switchSource(Source.ASMR18)
        state.load(Catalog { url ->
            when (url) {
                "https://asmr18.fans/genre/" -> """<div id="main"><a href="/genre/ear/">耳かき</a></div>"""
                "https://asmr18.fans/genre/ear/" -> """<div id="main"><div class="no-results"></div></div>"""
                else -> error("Unexpected request: $url")
            }
        })
        assertNull(state.error)
        assertEquals("https://asmr18.fans/genre/ear/", state.facets.single().id)
        state.openSearch()
        state.input = " Rain "
        state.submit()
        state.load(Catalog { RAIN_PAGE })
        assertEquals("有结果", state.searchStatus(Source.ASMR_ONE))
        state.closeSearch()
        assertEquals(Source.ASMR18, state.source)
        state.switchSource(Source.ASMR_ONE)
        assertEquals(setOf(actor, tag), state.facets.toSet())
        state.fromFollow(actor)
        assertEquals(listOf(actor), state.facets)
        state.switchSource(Source.ASMR18)
        assertTrue(state.facets.isEmpty())
    }

    @Test
    fun ambiguousCrossSourceMatchNeverRequestsAnUnfilteredPage() = runTest {
        val state = Discovery()
        val local = Facet(Source.ASMR18, FacetKind.ACTOR, "Other", "https://asmr18.fans/cv/other/")
        state.fromFollow(local)
        state.fromDetail(Facet(Source.ASMR_ONE, FacetKind.ACTOR, "Speaker", "123"))
        state.switchSource(Source.ASMR18)
        state.load(Catalog { url ->
            assertEquals("https://asmr18.fans/cv/", url)
            """<div id="main"><a href="/cv/a/">Speaker</a><a href="/cv/b/">SPEAKER</a></div>"""
        })
        assertNotNull(state.error)
        assertNull(state.result)
        state.remove(assertNotNull(state.pending))
        assertEquals(listOf(local), state.facets)
    }

    @Test
    fun workLinksRequireKnownHostsAndKeepRestrictedCategoriesHidden() {
        val restricted = assertNotNull(workFromLink("https://asmr18.fans/boys/RJ01234567/"))
        assertEquals(Source.ASMR18, restricted.source)
        assertFalse(Library().visible(restricted))
        assertEquals("123456", workFromLink("https://www.dlsite.com/home/work/=/product_id/RJ123456.html")?.id)
        assertEquals("1234567", workFromLink("RJ01234567")?.id)
        assertNull(workFromLink("https://asmr.one@unknown.invalid/work/RJ123456"))
        assertNull(workFromLink("https://asmr.one/work/../RJ123456"))
    }

    @Test
    fun returningToDiscoveryAfterFailureReplacesErrorWithResults() = runTest {
        val state = Discovery()
        // Pin one endpoint to exercise the original error, not a multi-mirror aggregate.
        val offline = Catalog { throw CatalogException("offline") }
        offline.mirror = "https://example.com"
        state.load(offline)
        assertEquals("offline", state.error)
        state.load(Catalog { RAIN_PAGE })
        assertEquals("Rain", state.result?.works?.single()?.title)
        assertNull(state.error)
    }

    @Test
    fun recommendationsResumeOnlyFailedSourcesAndStayPrivate() = runTest {
        val visits = listOf(Facet(Source.ASMR_ONE, FacetKind.TAG, "Rain", "1"))
        val library = Library(tagVisits = visits)
        val recommendations = DiscoveryRecommendations()
        var pages = 0
        var lookups = 0
        val catalog = Catalog { url ->
            when {
                url.endsWith("/tags/") -> """[{"id":1,"name":"Rain"}]"""
                url.endsWith("/genre/") -> {
                    if (lookups++ == 0) throw CatalogException("offline")
                    """<div id="main"><a href="/genre/snow/">Snow</a></div>"""
                }
                else -> {
                    pages++
                    RAIN_PAGE
                }
            }
        }
        recommendations.load(catalog, library, emptyList())
        assertTrue(recommendations.incomplete)
        assertEquals("Rain", recommendations.works.single().title)
        recommendations.load(catalog, library, emptyList())
        assertFalse(recommendations.incomplete)
        assertEquals(2, lookups)
        recommendations.load(catalog, library.copy(privateMode = true), emptyList())
        assertTrue(recommendations.works.isEmpty())
        assertEquals(1, pages)
    }

    @Test
    fun pageChangeRejectsPreviousResultBeforeNextEffectStarts() = runTest {
        val state = Discovery()
        val first = CompletableDeferred<String>()
        val loading = launch(start = CoroutineStart.UNDISPATCHED) {
            state.load(Catalog { first.await() })
        }
        state.reload(2)
        first.complete("""{"works":[]}""")
        loading.join()
        state.load(Catalog { RAIN_PAGE })
        assertEquals("Rain", state.result?.works?.singleOrNull()?.title)
    }

    @Test
    fun delayedFailureCannotCoverResultsFromRepeatedSearch() = runTest {
        val state = Discovery()
        val first = CompletableDeferred<String>()
        val loading = launch(start = CoroutineStart.UNDISPATCHED) {
            state.load(Catalog { first.await() })
        }
        state.submit()
        state.load(Catalog { RAIN_PAGE })
        first.completeExceptionally(CatalogException("stale"))
        loading.join()
        assertNull(state.error)
        assertEquals("Rain", state.result?.works?.single()?.title)
    }
}
