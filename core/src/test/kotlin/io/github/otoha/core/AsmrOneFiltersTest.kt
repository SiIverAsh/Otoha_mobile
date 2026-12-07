package io.github.otoha.core

import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AsmrOneFiltersTest {
    @Test fun catalogAndWorkReadTheSameDlsiteSeriesWithoutInferringItFromTitles() {
        val member = """{"id":123456,"title":"One","age_category_string":"general",
            "series":{"id":17,"source_id":"SRI0000000042","name":" Album "}}"""
        val standalone = """{"id":123457,"title":"Album Vol. 2","series":{"id":17,"name":"Album"}}"""
        val page = AsmrOneParser.catalog("""{"works":[$member,$standalone]}""", 1)
        val expected = value(FacetKind.SERIES, "SRI0000000042", "Album", "home")
        assertEquals(expected, page.works.first().series)
        assertEquals(expected, AsmrOneParser.work(member).series)
        assertNull(page.works.last().series)
    }

    @Test fun workFacetsRetainTypedUpstreamIdsAndOriginalNames() {
        val summary = AsmrOneParser.work("""{
            "id":123456,"title":"Work","circle_id":1005704,
            "circle":{"id":1005704,"source_id":"RG01005704","name":"Circle"},
            "vas":[{"id":"c75838bb-1c4d-5850-8a93-b9a56593d511","name":"Voice"},{"id":"missing","name":"N/A"}],
            "tags":[{"id":493,"name":"ABO","i18n":{"zh-cn":{"name":"ABO世界观"}}}]
        }""")
        val circle = summary.facets.single { it.kind == FacetKind.CIRCLE }
        val actor = summary.facets.single { it.kind == FacetKind.ACTOR }
        val tag = summary.facets.single { it.kind == FacetKind.TAG }
        assertEquals("1005704", circle.id)
        assertNotEquals("RG01005704", circle.id)
        assertEquals("c75838bb-1c4d-5850-8a93-b9a56593d511", actor.id)
        assertEquals("ABO世界观", tag.name)
        assertEquals("ABO", tag.queryValue)
        assertEquals(listOf("ABO世界观"), summary.tags)
        assertTrue(summary.facets.all { it.source == SourceId.ASMR_ONE })
    }

    @Test fun optionEndpointsUseArrayShapeAndKeepTagLocalizationSeparateFromQueryName() {
        // Shapes captured from the anonymous /api/tags/, /api/vas/, /api/circles/ endpoints.
        val tag = AsmrOneParser.options(FacetKind.TAG, """[
            {"id":493,"name":"ABO","count":3,"i18n":{"zh-cn":{"name":"ABO世界观"}}},
            {"id":493,"name":"ABO","count":3,"i18n":{}}
        ]""").single()
        assertEquals("493", tag.id)
        assertEquals("ABO世界观", tag.name)
        assertEquals("ABO", tag.queryValue)
        val actor = AsmrOneParser.options(FacetKind.ACTOR, """[
            {"id":"02f5c753-1b03-5187-ab08-829b20113753","name":"^_^","count":5,"i18n":{}}
        ]""").single()
        assertEquals(FacetKind.ACTOR, actor.kind)
        assertEquals("02f5c753-1b03-5187-ab08-829b20113753", actor.id)
        val circle = AsmrOneParser.options(FacetKind.CIRCLE, """[
            {"id":37739,"name":"072LABO","count":108,"i18n":{}}
        ]""").single()
        assertEquals(FacetKind.CIRCLE, circle.kind)
        assertEquals("37739", circle.id)
    }

    @Test fun malformedOptionsRemainDifferentFromAValidEmptyList() {
        assertTrue(AsmrOneParser.options(FacetKind.TAG, "[]").isEmpty())
        for (body in listOf("""{"error":"unauthorized"}""", """[{"name":"no ID"}]""", "not JSON")) {
            try { AsmrOneParser.options(FacetKind.TAG, body); fail("Expected option parsing failure") }
            catch (_: SourceException) { /* An unavailable/changed endpoint is not a successful empty list. */ }
        }
    }

    @Test fun filterDslUsesOriginalNamesInStableOrderAndPreservesPagination() = runBlocking {
        var requested = ""
        val client = client { url -> requested = url; emptyPage(2) }
        val filters = BrowseFilters(listOf(
            value(FacetKind.CIRCLE, "42470", "Circle", "Circle (version A)"),
            value(FacetKind.TAG, "588", "低语", "ささやき"),
            value(FacetKind.ACTOR, "voice-uuid", "声优", "Voice Name"),
            value(FacetKind.TAG, "493", "掏耳", "耳かき"),
        ))
        val page = client.filteredBrowse(2, "allages", filters)
        val uri = URI(requested)
        val keyword = URLDecoder.decode(uri.rawPath.substringAfter("/api/search/"), "UTF-8")
        assertEquals("\$tag:耳かき\$ \$tag:ささやき\$ \$va:Voice Name\$ \$circle:Circle (version A)\$", keyword)
        assertFalse(keyword.contains("voice-uuid"))
        assertFalse(keyword.contains("493"))
        assertTrue(uri.rawQuery.contains("page=2"))
        assertTrue(uri.rawQuery.contains("pageSize=30"))
        assertTrue(uri.rawQuery.contains("includeTranslationWorks=true"))
        assertEquals(2, page.page)
        assertFalse(page.hasMore)
    }

    @Test fun filterPathIsEncodedExactlyOnceAndCannotChangeTheRequestQuery() = runBlocking {
        var requested = ""
        val client = client { url -> requested = url; emptyPage() }
        val original = "A/B + C%24?x=#"
        client.filteredBrowse(1, filters = BrowseFilters(listOf(value(FacetKind.TAG, "1", "Display", original))))
        val uri = URI(requested)
        val encoded = uri.rawPath.substringAfter("/api/search/")
        assertTrue(encoded.startsWith("%24tag%3A"))
        assertTrue(encoded.contains("%2F"))
        assertTrue(encoded.contains("%2B"))
        assertTrue(encoded.contains("%2524"))
        assertTrue(encoded.contains("%3F"))
        assertTrue(encoded.contains("%23"))
        assertEquals("\$tag:$original\$", URLDecoder.decode(encoded, "UTF-8"))
        assertNull(uri.rawFragment)
        assertFalse(uri.rawQuery.contains("x="))
    }

    @Test fun emptyFiltersUseTheUnfilteredCatalogEndpoint() = runBlocking {
        var requested = ""
        val client = client { url -> requested = url; emptyPage() }
        client.filteredBrowse(1, filters = BrowseFilters())
        assertTrue(requested.contains("/api/works?"))
        assertFalse(requested.contains("/api/search/"))
    }

    @Test fun discoverySearchAndTagFiltersRequestTheSelectedReleaseOrderOnLaterPages() = runBlocking {
        val requests = mutableListOf<URI>()
        val client = client { url -> requests += URI(url); emptyPage(page = 2) }
        val filters = BrowseFilters(listOf(value(FacetKind.TAG, "5", "Selected")))
        val directions = listOf(null to "desc", ReleaseOrder.ASCENDING to "asc", ReleaseOrder.DESCENDING to "desc")
        for ((order, direction) in directions) {
            requests.clear()
            client.filteredBrowse(page = 2, order = order)
            client.search("selected", page = 2, order = order)
            client.filteredBrowse(page = 2, filters = filters, order = order)
            assertEquals(listOf("/api/works", "/api/search/selected", "/api/search/\$tag:Selected\$"), requests.map { it.path })
            for (request in requests) {
                val params = request.rawQuery.split('&')
                assertTrue(params.containsAll(listOf("order=release", "sort=$direction", "page=2")))
            }
        }
    }

    @Test fun seriesMembersUseWorkInfoAndIntersectOtherFacetsInAlbumOrder() = runBlocking {
        val series = value(FacetKind.SERIES, "SRI0000000042", "Album", "home")
        val tag = value(FacetKind.TAG, "5", "Selected")
        val numbers = listOf("RJ000001", "RJ000002", "RJ000003", "RJ000004", "RJ000005")
        val client = seriesClient(
            { selected, page, order ->
                assertEquals(series, selected)
                assertEquals(2, page)
                assertEquals(ReleaseOrder.ASCENDING, order)
                DlsiteSeriesPage(numbers, true)
            },
            { workNumber ->
                when (workNumber) {
                    "RJ000002" -> throw SourceException("missing", 404)
                    "RJ000004" -> throw SourceException("removed", 410)
                }
                val tagId = if (workNumber == "RJ000003") 6 else 5
                """{"id":${workNumber.drop(2).toInt()},"title":"Work","tags":[{"id":$tagId,"name":"Selected"}]}"""
            },
        )
        val page = client.filteredBrowse(page = 2, filters = BrowseFilters(listOf(tag, series)), order = ReleaseOrder.ASCENDING)
        assertEquals(listOf("RJ000001", "RJ000005"), page.works.map { it.workNumber })
        assertTrue(page.works.all { it.series == series })
        assertEquals(2, page.page)
        assertTrue(page.hasMore)
    }

    @Test fun aPublishedFinalSeriesPageCanHaveNoMatchingAudioWorks() = runBlocking {
        val series = value(FacetKind.SERIES, "SRI0000000042", "Album", "home")
        val tag = value(FacetKind.TAG, "5", "Selected")
        val client = seriesClient(
            { _, _, _ -> DlsiteSeriesPage(listOf("RJ000001", "RJ000002"), false) },
            { number ->
                if (number == "RJ000001") throw SourceException("missing", 404)
                """{"id":2,"title":"Different tag"}"""
            },
        )
        val result = client.filteredBrowse(2, filters = BrowseFilters(listOf(series, tag)))
        assertEquals(CatalogPage(emptyList(), 2, false), result)
    }

    @Test fun oneUnavailableSeriesMemberDoesNotDiscardLoadedWorks() = runBlocking {
        val series = value(FacetKind.SERIES, "SRI0000000042", "Album", "home")
        val members = DlsiteSeriesPage(listOf("RJ000001", "RJ000002"), true)
        val client = seriesClient({ _, _, _ -> members }) { number ->
            if (number == "RJ000001") throw IOException("connection lost")
            """{"id":2,"title":"Available work"}"""
        }

        val page = client.filteredBrowse(2, filters = BrowseFilters(listOf(series)))

        assertEquals(listOf("RJ000002"), page.works.map { it.workNumber })
        assertEquals(SeriesMemberRetry(members.workNumbers, listOf("RJ000001")), page.seriesRetry)
        assertTrue(page.hasMore)
        assertEquals(2, page.page)
    }

    @Test fun failedOrMismatchedMemberResponsesAreNotReportedAsAnEmptyAlbum() = runBlocking {
        val series = value(FacetKind.SERIES, "SRI0000000042", "Album", "home")
        val members = DlsiteSeriesPage(listOf("RJ000001"), false)
        val wrongWork = seriesClient({ _, _, _ -> members }) { """{"id":2,"title":"Other work"}""" }
        val unavailable = seriesClient({ _, _, _ -> members }) { throw SourceException("unavailable", 503) }
        val challenge = seriesClient({ _, _, _ -> members }) { throw SourceException("verify", 404, challenge = true) }
        for (client in listOf(wrongWork, unavailable, challenge)) {
            val page = client.filteredBrowse(1, filters = BrowseFilters(listOf(series)))
            assertTrue(page.works.isEmpty())
            assertEquals(members.workNumbers, page.seriesRetry?.failedWorkNumbers)
        }
    }

    @Test fun retryOnlyReadsUnresolvedMembersAndRestoresFilteredArchiveOrder() = runBlocking {
        val series = value(FacetKind.SERIES, "SRI0000000042", "Album", "home")
        val tag = value(FacetKind.TAG, "5", "Selected")
        val filters = BrowseFilters(listOf(series, tag))
        val numbers = listOf("RJ000001", "RJ000002", "RJ000003", "RJ000004", "RJ000005")
        var archiveRequests = 0
        val attempts = mutableMapOf<String, Int>()
        val client = seriesClient({ _, _, _ ->
            archiveRequests++
            DlsiteSeriesPage(numbers, true)
        }) { number ->
            val attempt = attempts.getOrDefault(number, 0) + 1
            attempts[number] = attempt
            if (number == "RJ000004") throw SourceException("removed", 410)
            if ((number == "RJ000002" || number == "RJ000003") && attempt == 1) {
                throw IOException("connection lost")
            }
            if (number == "RJ000002" && attempt == 2) return@seriesClient """{"id":9,"title":"Wrong work"}"""
            val tagId = if (number == "RJ000003") 6 else 5
            """{"id":${number.drop(2).toInt()},"title":"Work","tags":[{"id":$tagId,"name":"Selected"}]}"""
        }

        val first = client.filteredBrowse(2, filters = filters)
        assertEquals(listOf("RJ000001", "RJ000005"), first.works.map { it.workNumber })
        assertEquals(listOf("RJ000002", "RJ000003"), first.seriesRetry?.failedWorkNumbers)
        val second = client.retrySeriesMembers(first, filters)
        assertEquals(first.works, second.works)
        assertEquals(listOf("RJ000002"), second.seriesRetry?.failedWorkNumbers)
        val complete = client.retrySeriesMembers(second, filters)
        assertEquals(listOf("RJ000001", "RJ000002", "RJ000005"), complete.works.map { it.workNumber })
        assertNull(complete.seriesRetry)
        assertEquals(2, complete.page)
        assertTrue(complete.hasMore)
        assertEquals(complete, client.retrySeriesMembers(complete, filters))
        assertEquals(1, archiveRequests)
        assertEquals(listOf(1, 3, 2, 1, 1), numbers.map { attempts[it] })
    }

    @Test fun cancellingSeriesMemberLoadingDoesNotReturnAPartialPage() = runBlocking {
        val series = value(FacetKind.SERIES, "SRI0000000042", "Album", "home")
        val client = seriesClient({ _, _, _ -> DlsiteSeriesPage(listOf("RJ000001"), false) }) {
            throw CancellationException("source changed")
        }
        try {
            client.filteredBrowse(1, filters = BrowseFilters(listOf(series)))
            fail("Expected cancellation")
        } catch (expected: CancellationException) {
            assertEquals("source changed", expected.message)
        }
    }

    @Test fun optionsRequestsUseRequiredTrailingSlashes() = runBlocking {
        val requested = mutableListOf<String>()
        val client = client { url -> requested += URI(url).path; "[]" }
        FacetKind.entries.forEach { client.facetOptions(it) }
        assertEquals(listOf("/api/tags/", "/api/vas/", "/api/circles/"), requested)
    }

    @Test fun optionsHttpFailuresAreNotReportedAsSuccessfulEmptyLists() = runBlocking {
        val client = client { throw SourceException("unauthorized", 401) }
        try { client.facetOptions(FacetKind.TAG); fail("Expected HTTP failure") }
        catch (error: IOException) { assertEquals(401, (error.cause as SourceException).status) }
    }

    @Test fun tokenInjectionAndOverlongOrWrongSourceFiltersFailBeforeNetwork() = runBlocking {
        var requests = 0
        val client = client { requests++; emptyPage() }
        val invalid = listOf("name\$ \$va:injected", "name\n", "\rname", "name\tvalue", "name\u0000value", "name\u2028value", "a".repeat(501))
        for (name in invalid) {
            try {
                client.filteredBrowse(1, filters = BrowseFilters(listOf(value(FacetKind.TAG, "1", name))))
                fail("Expected invalid filter to be rejected")
            } catch (_: IllegalArgumentException) { /* Invalid data must not become DSL tokens. */ }
        }
        try {
            val foreign = FacetValue(SourceId.ASMR18, FacetKind.TAG, "1", "Tag", "https://asmr18.fans/genre/tag/")
            client.filteredBrowse(1, filters = BrowseFilters(listOf(foreign)))
            fail("Expected source mismatch")
        } catch (_: IllegalArgumentException) { /* Keep source capabilities separate. */ }
        assertEquals(0, requests)
    }

    private fun value(kind: FacetKind, id: String, name: String, query: String = name) =
        FacetValue(SourceId.ASMR_ONE, kind, id, name, query)

    private fun client(request: suspend (String) -> String) = AsmrOneClient(
        mirrors = listOf("https://api.example"), request = { url, _ -> request(url) },
    )

    private fun seriesClient(
        seriesPage: suspend (FacetValue, Int, ReleaseOrder) -> DlsiteSeriesPage,
        workInfo: suspend (String) -> String,
    ) = AsmrOneClient(
        mirrors = listOf("https://api.example"),
        request = { url, _ ->
            val path = URI(url).path
            assertTrue(path.startsWith("/api/workInfo/"))
            workInfo(path.substringAfterLast('/'))
        },
        requestTimeoutMs = 5_000,
        mirrorTimeoutMs = 2_000,
        requestSeriesPage = seriesPage,
    )

    private fun emptyPage(page: Int = 1) = """{"works":[],"pagination":{"currentPage":$page,"pageSize":30,"totalCount":0}}"""
}
