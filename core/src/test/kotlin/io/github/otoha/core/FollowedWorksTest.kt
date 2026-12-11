package io.github.otoha.core

import java.net.URI
import kotlin.test.assertFailsWith
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FollowedWorksTest {
    private val actorId = "c75838bb-1c4d-5850-8a93-b9a56593d511"
    private val anotherActorId = "2072e5eb-e1e1-5fbc-8af5-d118ef8c1d20"

    @Test fun asmrOneUsesCircleIdAndSourceAdditionOrder() = runBlocking {
        val circle = FacetValue(SourceId.ASMR_ONE, FacetKind.CIRCLE, "1005704", "Circle before rename")
        val client = oneClient { url ->
            val uri = URI(url)
            assertEquals("/api/circles/1005704/works", uri.path)
            assertEquals("order=create_date&sort=desc&page=2&pageSize=30&includeTranslationWorks=true", uri.query)
            """{
                "works": [
                    {"id": 1, "title": "Recently added", "release": "2020-01-01",
                     "circle": {"id": 1005704, "name": "Renamed circle"}},
                    {"id": 2, "title": "Similar circle name",
                     "circle": {"id": 99, "name": "Circle before rename"}},
                    {"id": 3, "title": "Previously added", "release": "2026-01-01",
                     "circle": {"id": 1005704, "name": "Renamed circle"}}
                ],
                "pagination": {"currentPage": 2, "pageSize": 30, "totalCount": 90}
            }"""
        }

        val page = client.followedWorks(circle, 2)
        assertEquals(listOf("Recently added", "Previously added"), page.works.map { it.title })
        assertEquals(2, page.page)
        assertTrue(page.hasMore)
    }

    @Test fun asmrOneUsesActorIdAndRejectsAnIdenticalNameWithAnotherId() = runBlocking {
        val actor = FacetValue(SourceId.ASMR_ONE, FacetKind.ACTOR, actorId, "Voice")
        val client = oneClient { url ->
            assertEquals("/api/vas/$actorId/works", URI(url).path)
            """{
                "works": [
                    {"id": 1, "title": "Different voice", "vas": [{"id": "$anotherActorId", "name": "Voice"}]},
                    {"id": 2, "title": "Followed voice", "vas": [{"id": "$actorId", "name": "Voice"}]}
                ],
                "pagination": {"currentPage": 1, "pageSize": 30, "totalCount": 2}
            }"""
        }

        val page = client.followedWorks(actor)
        assertEquals("Followed voice", page.works.single().title)
        assertFalse(page.hasMore)
    }

    @Test fun asmr18KeepsTheNativeArchiveOrderAndUsesOnlyTheFollowedArchive() = runBlocking {
        val archive = "https://asmr18.fans/circle/crescendo/"
        val circle = FacetValue(SourceId.ASMR18, FacetKind.CIRCLE, archive, "Crescendo", archive)
        val client = Asmr18Client(request = { url, source ->
            assertEquals(SourceId.ASMR18, source)
            assertEquals("${archive}page/2/", url)
            """
                <div id="main">
                    <div class="post-list">
                        <a href="/allages/rj01752865/"><span>Recently added</span></a>
                        <a href="/boys/rj123456/"><span>Previously added</span></a>
                    </div>
                    <a class="nextpostslink" href="${archive}page/3/">Next</a>
                    <a href="/boys/rj654321/">Recommended work</a>
                </div>
            """.trimIndent()
        })

        val page = client.followedWorks(circle, 2)
        assertEquals(listOf("Recently added", "Previously added"), page.works.map { it.title })
        assertEquals(listOf(ContentRating.GENERAL, ContentRating.R18), page.works.map { it.rating })
        assertEquals(2, page.page)
        assertTrue(page.hasMore)
    }

    @Test fun invalidStoredArchiveIdsFailTheSourceCheckWithoutMakingARequest() = runBlocking {
        val asmrOne = oneClient { error("Unexpected ASMR.one request") }
        val unsafe = FacetValue(SourceId.ASMR_ONE, FacetKind.ACTOR, "../circle/other", "Voice")
        val asmr18 = Asmr18Client(request = { _, _ -> error("Unexpected ASMR18 request") })
        val archive = "https://asmr18.fans/cv/voice/"
        val stale = FacetValue(SourceId.ASMR18, FacetKind.ACTOR, "stale-id", "Voice", archive)

        val oneError = assertFailsWith<SourceException> { asmrOne.followedWorks(unsafe) }
        val eighteenError = assertFailsWith<SourceException> { asmr18.followedWorks(stale) }
        assertTrue(oneError.message.orEmpty().contains("声优标识"))
        assertTrue(eighteenError.cause is IllegalArgumentException)
    }

    private fun oneClient(request: suspend (String) -> String) = AsmrOneClient(
        mirrors = listOf("https://api.example"),
        request = { url, _ -> request(url) },
    )
}
