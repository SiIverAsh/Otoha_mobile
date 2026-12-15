package io.github.otoha.core

import java.net.SocketTimeoutException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class Asmr18FacetTest {
    private val actorUrl = "https://asmr18.fans/cv/%e4%b8%ad%e4%ba%95%e3%81%bf%e3%81%ae%e3%82%8b/"
    private val actor = FacetValue(SourceId.ASMR18, FacetKind.ACTOR, actorUrl, "中井みのる", actorUrl)
    private val archive = """
        <div id="main"><div class="post-list">
        <a href="/allages/rj01752865/"><div class="post-list-image"><img src="https://example.test/cover.jpg" alt="General work">
        <div class="post-list-time">2026年11月13日4時</div></div><span>General work</span></a>
        <a href="/boys/rj123456/"><div class="post-list-image"><img alt="Restricted work"></div><span>Restricted work</span></a>
        <a href="/girls/rj654321/"><span>Another restricted work</span></a>
        </div><a class="nextpostslink" rel="next" href="${actorUrl}page/3/">›</a></div>
    """.trimIndent()

    @Test fun taxonomyUrlsPreserveUpstreamEncodedSlugsAndKind() {
        assertEquals(actorUrl, Asmr18Parser.taxonomyUrl(actorUrl, FacetKind.ACTOR))
        assertEquals("${actorUrl}page/2/", Asmr18Parser.facetArchiveUrl(actor, 2))
        assertEquals("https://asmr18.fans/genre/", Asmr18Parser.facetIndexUrl(FacetKind.TAG))
        assertEquals("https://asmr18.fans/cv/", Asmr18Parser.facetIndexUrl(FacetKind.ACTOR))
        assertEquals("https://asmr18.fans/circle/", Asmr18Parser.facetIndexUrl(FacetKind.CIRCLE))
    }

    @Test fun rejectsUntrustedTaxonomyOriginsPathsAndEncodedTraversal() {
        for (url in listOf(
            "http://asmr18.fans/cv/name/", "https://evil.test/cv/name/", "https://user@asmr18.fans/cv/name/",
            "https://asmr18.fans:443/cv/name/", "https://asmr18.fans/cv/name/?page=2", "https://asmr18.fans/cv/name/#fragment",
            "https://asmr18.fans/cv/../", "https://asmr18.fans/cv/%2e%2e/", "https://asmr18.fans/cv/name%2Fextra/",
            "https://asmr18.fans/cv/name%5cextra/", "https://asmr18.fans/cv/%252f/", "https://asmr18.fans/cv/%00/",
            "https://asmr18.fans/cv/name/extra/", "https://asmr18.fans/circle/name/", "https://asmr18.fans/cv/",
        )) expectFailure<IllegalArgumentException> { Asmr18Parser.taxonomyUrl(url, FacetKind.ACTOR) }
        expectFailure<IllegalArgumentException> { Asmr18Parser.facetArchiveUrl(actor.copy(source = SourceId.ASMR_ONE)) }
        expectFailure<IllegalArgumentException> { Asmr18Parser.facetArchiveUrl(actor.copy(id = "guessed-from-name")) }
    }

    @Test fun directoryOptionsUseRealLinksAndRemoveOnlyCounts() {
        val html = """
            <aside><a href="/cv/sidebar/">Sidebar</a></aside><div id="main"><div class="tag-list">
            <a href="$actorUrl">中井みのる<span>(123)</span></a>
            <a href="/cv/nested-name/"><span class="name">Named actor</span><span>(1,234)</span></a>
            <a href="/cv/nested-name/">Named actor(1,234)</a>
            <a href="/circle/crescendo/">Wrong kind</a><a href="https://evil.test/cv/no/">External</a>
            <a>No real URL</a><a href="/cv/%2e%2e/">Traversal</a>
            </div></div>
        """.trimIndent()
        val options = Asmr18Parser.parseFacetOptions(FacetKind.ACTOR, html)
        assertEquals(listOf("中井みのる", "Named actor"), options.map { it.name })
        assertEquals(listOf(actorUrl, "https://asmr18.fans/cv/nested-name/"), options.map { it.id })
        assertTrue(options.all { it.source == SourceId.ASMR18 && it.kind == FacetKind.ACTOR && it.id == it.queryValue })
    }

    @Test fun noDirectoryLinksIsAParseFailureRatherThanAnInventedFilter() {
        expectFailure<SourceException> { Asmr18Parser.parseFacetOptions(FacetKind.TAG, "<main>No list</main>") }
        expectFailure<SourceException> { Asmr18Parser.parseFacetOptions(FacetKind.TAG, "<div id='main'>ASMR, Comfort</div>") }
        expectFailure<SourceException> { Asmr18Parser.parseFacetOptions(FacetKind.TAG, "<title>Just a moment...</title>") }
    }

    @Test fun tagArchiveExcludesUnrelatedLinksOutsideTheResults() {
        val html = """
            <div id="main">
                <div class="post-list"><a href="/allages/rj123456/">Match</a></div>
                <aside><a href="/allages/rj999999/">Unrelated</a></aside>
            </div>
        """.trimIndent()

        val page = Asmr18Parser.parseFacetCatalog(tag("asmr"), 1, html)

        assertEquals(listOf("RJ123456"), page.works.map { it.workNumber })
    }

    @Test fun tagArchiveStillAcceptsAnExplicitEmptyPageWithoutAList() {
        val html = """<main id="main"><div class="no-results">None</div></main>"""
        assertEquals(CatalogPage(emptyList(), 1, false), Asmr18Parser.parseFacetCatalog(tag("rain"), 1, html))
    }

    @Test fun taxonomyArchiveRetainsPerWorkRatingAndRemotePagination() {
        val page = Asmr18Parser.parseFacetCatalog(actor, 2, archive)
        assertEquals(2, page.page)
        assertEquals(3, page.works.size)
        assertEquals(listOf(ContentRating.GENERAL, ContentRating.R18, ContentRating.R18), page.works.map { it.rating })
        assertEquals("General work", page.works.first().title)
        assertTrue(page.hasMore)
        // An archive membership does not supply the other tags/actors/circle of its cards.
        assertTrue(page.works.all { it.facets.isEmpty() && it.tags.isEmpty() && it.actors.isEmpty() && it.circle.isEmpty() })
    }

    @Test fun releaseDateOrderIsRejectedBeforeRequestingAnyOnlineList() = runBlocking {
        val client = Asmr18Client(request = { _, _ -> error("An unsupported order must not issue a request") })
        val filters = BrowseFilters(listOf(actor))
        for (order in ReleaseOrder.entries) {
            expectSuspendFailure<IllegalArgumentException> { client.browse(order = order) }
            expectSuspendFailure<IllegalArgumentException> { client.filteredBrowse(filters = filters, order = order) }
            expectSuspendFailure<IllegalArgumentException> { client.search("test", order = order) }
        }
    }

    @Test fun seriesDirectoryLeadsToPagedAlbumsWithOnlyArchiveMembers() = runBlocking {
        val seriesUrl = "https://asmr18.fans/series/ear-days/"
        val requests = mutableListOf<String>()
        val client = Asmr18Client(request = { url, _ ->
            requests += url
            when (url) {
                "https://asmr18.fans/series/" -> """
                    <div id="main"><a href="$seriesUrl">耳の日々<span>(23)</span></a></div>
                """.trimIndent()
                "${seriesUrl}page/2/" -> """
                    <div id="main">
                      <div class="post-list">
                        <a href="/allages/rj01752865/"><span>First work</span></a>
                        <a href="/boys/rj123456/"><span>Another work</span></a>
                      </div>
                      <a class="nextpostslink" href="${seriesUrl}page/3/">Next</a>
                      <a href="/boys/rj654321/">Unrelated work</a>
                    </div>
                """.trimIndent()
                else -> error("Unexpected URL $url")
            }
        })
        val series = client.facetOptions(FacetKind.SERIES).single()
        assertEquals("耳の日々", series.name)
        val page = client.filteredBrowse(2, "allages", BrowseFilters(listOf(series)))
        assertEquals(listOf("First work", "Another work"), page.works.map { it.title })
        assertEquals(listOf(series, series), page.works.map { it.series })
        assertEquals(listOf(ContentRating.GENERAL, ContentRating.R18), page.works.map { it.rating })
        assertEquals(2, page.page)
        assertTrue(page.hasMore)
        assertEquals(listOf("https://asmr18.fans/series/", "${seriesUrl}page/2/"), requests)
    }

    @Test fun onlyAnExplicitSeriesLinkOnTheWorkSuppliesItsAlbum() {
        val seriesLink = "<a href='/series/ear-days/' rel='tag'>耳の日々</a>"
        val body = """
            <div id="main"><div class="post-list">
                <article><a href="/allages/rj01752865/">Episode</a>$seriesLink</article>
                <a href="/allages/rj123456/">耳の日々 2</a>
            </div>$seriesLink</div>
        """.trimIndent()
        val works = Asmr18Parser.parseCatalog("allages", 1, body).works
        assertEquals(listOf("耳の日々", null), works.map { it.series?.name })

        val detail = Asmr18Parser.parseWork("https://asmr18.fans/allages/rj01752865/", """
            <h1>Episode</h1><div id="post-tag">$seriesLink</div>
            <script>const src='https://cdn3.cloudintech.net/file/example/example.m3u8';</script>
        """.trimIndent())
        assertEquals(works.first().series, detail.summary.series)
    }

    @Test fun emptySeriesArchiveDoesNotIncludeSidebarWorks() {
        val url = "https://asmr18.fans/series/empty/"
        val series = FacetValue(SourceId.ASMR18, FacetKind.SERIES, url, "Empty", url)
        val html = """
            <div id="main">
                <div class="post-list"><p>作品が見つかりませんでした。</p></div>
                <a href="/allages/rj123456/">Another work</a>
            </div>
        """.trimIndent()
        assertEquals(CatalogPage(emptyList(), 1, false), Asmr18Parser.parseFacetCatalog(series, 1, html))
    }

    @Test fun workDetailsExposeOnlyActualTaxonomyLinks() {
        val work = Asmr18Parser.parseWork("https://asmr18.fans/allages/rj01752865/",
            javaClass.getResource("/asmr18-work.html")!!.readText())
        assertEquals(7, work.summary.facets.size)
        assertEquals(setOf(FacetKind.TAG, FacetKind.ACTOR, FacetKind.CIRCLE), work.summary.facets.map { it.kind }.toSet())
        assertEquals(actorUrl, work.summary.facets.single { it.kind == FacetKind.ACTOR }.id)
        assertEquals("https://asmr18.fans/circle/crescendo/", work.summary.facets.single { it.kind == FacetKind.CIRCLE }.queryValue)
        assertEquals(5, work.summary.facets.count { it.kind == FacetKind.TAG })
    }

    @Test fun clientUsesOneRemoteArchiveAndNeverFiltersItByBrowseCategory() = runBlocking {
        val requests = mutableListOf<String>()
        val client = Asmr18Client(request = { url, source ->
            assertEquals(SourceId.ASMR18, source)
            requests += url
            archive
        })
        val page = client.filteredBrowse(2, "allages", BrowseFilters(listOf(actor)))
        assertEquals(listOf("${actorUrl}page/2/"), requests)
        assertEquals(3, page.works.size)
        val invalid = FacetValue(SourceId.ASMR18, FacetKind.TAG, "invalid", "ASMR", "https://asmr18.fans/genre/asmr/")
        expectSuspendFailure<IllegalArgumentException> {
            client.filteredBrowse(1, "allages", BrowseFilters(listOf(actor, invalid)))
        }
        assertEquals(1, requests.size)
    }

    @Test fun combinedSeriesActorCircleAndTagsIntersectEachArchivePage() = runBlocking {
        val seriesUrl = "https://asmr18.fans/series/ear-days/"
        val circleUrl = "https://asmr18.fans/circle/crescendo/"
        val series = FacetValue(SourceId.ASMR18, FacetKind.SERIES, seriesUrl, "Series", seriesUrl)
        val circle = FacetValue(SourceId.ASMR18, FacetKind.CIRCLE, circleUrl, "Circle", circleUrl)
        val selectedTag = tag("asmr")
        val requests = mutableListOf<String>()
        val client = Asmr18Client(request = { url, _ ->
            requests += url
            when (url) {
                "${seriesUrl}page/2/" -> """
                    <div id="main"><div class="post-list">
                    <a href="/allages/rj01752865/"><span>Match</span></a>
                    <a href="/boys/rj123456/"><span>Other</span></a>
                    </div><a class="nextpostslink" href="${seriesUrl}page/3/">Next</a></div>
                """.trimIndent()
                "https://asmr18.fans/allages/rj01752865/" -> """
                    <h1>Match</h1><div id="post-tag"><a href="$actorUrl">Actor</a>
                    <a href="$circleUrl">Circle</a><a href="${selectedTag.queryValue}">Tag</a></div>
                """.trimIndent()
                "https://asmr18.fans/boys/rj123456/" -> """
                    <h1>Other</h1><div id="post-tag"><a href="$actorUrl">Actor</a></div>
                """.trimIndent()
                else -> error("Unexpected URL $url")
            }
        })
        val result = client.filteredBrowse(2, filters = BrowseFilters(listOf(actor, selectedTag, circle, series)))
        assertEquals(listOf("Match"), result.works.map { it.title })
        assertEquals(series, result.works.single().series)
        assertEquals(2, result.page)
        assertTrue(result.hasMore)
        assertEquals(setOf("${seriesUrl}page/2/", "https://asmr18.fans/allages/rj01752865/",
            "https://asmr18.fans/boys/rj123456/"), requests.toSet())
    }

    @Test fun combinedFilterKeepsMatchesWhenOneDetailTimesOut() = runBlocking {
        val selectedTag = tag("asmr")
        val filters = BrowseFilters(listOf(actor, selectedTag))
        val requests = mutableListOf<String>()
        val firstUrl = "https://asmr18.fans/allages/rj01752865/"
        val client = Asmr18Client(request = { url, _ ->
            requests += url
            when {
                url == "${actorUrl}page/2/" -> archive
                url == firstUrl && requests.count { it == firstUrl } == 1 -> throw SocketTimeoutException()
                url.endsWith("/rj654321/") -> "<h1>Other</h1><div id='post-tag'></div>"
                else -> "<h1>Match</h1><div id='post-tag'><a href='${selectedTag.queryValue}'>ASMR</a></div>"
            }
        })
        val partial = client.filteredBrowse(2, filters = filters)
        assertEquals(listOf("RJ123456"), partial.works.map { it.workNumber })
        assertEquals(listOf(firstUrl), partial.filterRetry?.failedWorks?.map { it.ref.pageUrl })
        assertEquals(2, partial.page)
        assertTrue(partial.hasMore)

        val initialRequests = requests.size
        val complete = client.retryFilterMembers(partial)
        assertEquals(listOf("RJ01752865", "RJ123456"), complete.works.map { it.workNumber })
        assertNull(complete.filterRetry)
        assertEquals(2, complete.page)
        assertTrue(complete.hasMore)
        assertEquals(complete, client.retryFilterMembers(complete))
        assertEquals(listOf(firstUrl), requests.drop(initialRequests))
    }

    @Test fun combinedFilterRetainsAllRateLimitedWorksButPropagatesChallenges() = runBlocking {
        val filters = BrowseFilters(listOf(actor, tag("asmr")))
        var failure = SourceException("Rate limited", 429)
        val client = Asmr18Client(request = { url, _ ->
            if (url == "${actorUrl}page/2/") archive else throw failure
        })
        val partial = client.filteredBrowse(2, filters = filters)
        assertTrue(partial.works.isEmpty())
        assertEquals(3, partial.filterRetry?.failedWorks?.size)
        failure = SourceException("Verification required", 403, challenge = true)
        expectSuspendFailure<SourceException> { client.retryFilterMembers(partial) }
        Unit
    }

    @Test fun combinedFilterKeepsEmptyFinalPageAndReportsMissingMetadata() = runBlocking {
        val circleUrl = "https://asmr18.fans/circle/crescendo/"
        val circle = FacetValue(SourceId.ASMR18, FacetKind.CIRCLE, circleUrl, "Circle", circleUrl)
        val singleTag = tag("asmr")
        var metadata = "<h1>Work</h1><div id='post-tag'></div>"
        val requestedArchives = mutableListOf<String>()
        val client = Asmr18Client(request = { url, _ ->
            if (url.startsWith(circleUrl)) {
                requestedArchives += url
                """
                    <div id="main"><div class="post-list">
                    <a href="/allages/rj01752865/"><span>Work</span></a>
                    <a href="/allages/rj999999/"><span>Removed</span></a></div></div>
                """.trimIndent()
            } else if (url.endsWith("/rj999999/")) {
                throw SourceException("missing", 404)
            } else metadata
        })
        val filters = BrowseFilters(listOf(singleTag, actor, circle))
        assertEquals(CatalogPage(emptyList(), 2, false), client.filteredBrowse(2, filters = filters))
        assertEquals(CatalogPage(emptyList(), 2, false),
            client.filteredBrowse(2, filters = BrowseFilters(listOf(circle, actor, singleTag))))
        assertEquals(listOf("${circleUrl}page/2/", "${circleUrl}page/2/"), requestedArchives)
        metadata = "<h1>Work</h1>"
        expectSuspendFailure<SourceException> { client.filteredBrowse(2, filters = filters) }
        Unit
    }

    @Test fun combinedActorAndTagsUseNativeTagIntersectionBeforeCheckingActor() = runBlocking {
        val requests = mutableListOf<String>()
        val client = Asmr18Client(request = { url, _ ->
            requests += url
            if (url.contains("?tag=")) """
                <body class="archive tag"><div id="main"><div class="post-list">
                <a href="/allages/rj01752865/"><span>Match</span></a></div></div></body>
            """.trimIndent() else "<h1>Match</h1><div id='post-tag'><a href='$actorUrl'>Actor</a></div>"
        })
        val filters = BrowseFilters(listOf(actor, tag("asmr"), tag("comfort")))
        val result = client.filteredBrowse(filters = filters)
        assertEquals(listOf("Match"), result.works.map { it.title })
        assertEquals("https://asmr18.fans/?tag=asmr%2Bcomfort", requests.first())
        assertEquals(2, requests.size)
    }

    @Test fun multipleTagsUseTheNativeIntersectionAndItsPagination() = runBlocking {
        val expected = "https://asmr18.fans/page/2/?tag=%E3%81%95%E3%81%95%E3%82%84%E3%81%8D%2Basmr"
        val requests = mutableListOf<String>()
        val client = Asmr18Client(request = { url, source ->
            assertEquals(SourceId.ASMR18, source)
            requests += url
            """<body class="archive paged tag">$archive</body>"""
        })
        val asmr = tag("asmr")
        val whisper = tag("%e3%81%95%e3%81%95%e3%82%84%e3%81%8d")
        val page = client.filteredBrowse(2, "allages", BrowseFilters(listOf(asmr, whisper)))
        assertEquals(listOf(expected), requests)
        assertEquals(expected, Asmr18Parser.tagIntersectionUrl(listOf(whisper, asmr), 2))
        assertEquals(3, page.works.size)
        assertEquals(2, page.page)
        assertTrue(page.hasMore)
    }

    @Test fun intersectionCanBeEmptyAndDoesNotReadUnrelatedLinks() = runBlocking {
        val html = """
            <body class="archive tag"><div id="main">
            <div class="post-list"><p>作品が見つかりませんでした。</p></div>
            <a href="/allages/rj01752865/">Unrelated work</a></div></body>
        """.trimIndent()
        val client = Asmr18Client(request = { _, _ -> html })
        assertEquals(CatalogPage(emptyList(), 1, false),
            client.filteredBrowse(1, "allages", BrowseFilters(listOf(tag("asmr"), tag("comfort")))))
    }

    @Test fun combinedQueryRejectsOperatorsInIndividualSlugs() {
        for (slug in listOf("name%2Bother", "name%2Cother", "name%20other")) {
            expectFailure<IllegalArgumentException> { Asmr18Parser.tagIntersectionUrl(listOf(tag("asmr"), tag(slug)), 1) }
        }
    }

    @Test fun emptyFiltersKeepCategoryBrowseAndOptionsFetchTaxonomyIndex() = runBlocking {
        val requests = mutableListOf<String>()
        val client = Asmr18Client(request = { url, _ ->
            requests += url
            if (url.endsWith("/circle/")) "<div id='main'><a href='/circle/crescendo/'>Crescendo<span>(24)</span></a></div>"
            else archive
        })
        val page = client.filteredBrowse(1, "allages", BrowseFilters())
        assertEquals(1, page.works.size)
        assertEquals("Crescendo", client.facetOptions(FacetKind.CIRCLE).single().name)
        assertEquals(listOf("https://asmr18.fans/allages/", "https://asmr18.fans/circle/"), requests)
    }

    private inline fun <reified T : Throwable> expectFailure(block: () -> Unit): T {
        try { block() } catch (error: Throwable) {
            if (error is T) return error
            throw AssertionError("Expected ${T::class.java.name}, got $error", error)
        }
        throw AssertionError("Expected ${T::class.java.name}")
    }

    private suspend inline fun <reified T : Throwable> expectSuspendFailure(block: () -> Unit): T = expectFailure<T>(block)

    private fun tag(slug: String): FacetValue {
        val url = "https://asmr18.fans/genre/$slug/"
        return FacetValue(SourceId.ASMR18, FacetKind.TAG, url, slug, url)
    }
}
