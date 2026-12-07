package io.github.otoha.core

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import org.junit.Test

class WorkMetadataParserTest {
    @Test
    fun nativeWorkTagsSupplyCreditsWithoutAPlayableStream() {
        val html = requireNotNull(javaClass.getResource("/asmr18-work.html")).readText()
        val tags = html.substringAfter("<div id=\"post-tag\">").substringBefore("</div>")
        val work = requireNotNull(parseAsmr18Metadata("<h1>理容室こころ</h1><div id=post-tag>$tags</div>", WORK_URL))

        assertEquals(listOf("ふじか"), work.illustrators)
        assertEquals(listOf("いたちゆーと"), work.scenarioWriters)
        assertEquals(listOf("中井みのる"), work.actors)
        assertEquals("Crescendo", work.circle)
        assertEquals(5, work.tags.size)
        assertEquals("", work.releaseDate)
    }

    @Test
    fun onlyRoleLinksInsideTheNativeWorksTagListSupplyNames() {
        val html = """
            <h1>Title</h1><a href="/illustrator/unrelated/">Outside</a>
            <div id="post-tag">
                <a href="/music/one/">Composer</a><a href="/music/one/">Composer</a>
                <a href="/illustrator/two/">Two</a><a href="/illustrator/one/">One</a>
                <a href="https://other.example/illustrator/foreign/">Foreign</a>
            </div>
        """.trimIndent()

        assertEquals(
            WorkMetadata(illustrators = listOf("Two", "One"), musicians = listOf("Composer")),
            parseAsmr18Metadata(html, WORK_URL),
        )
        assertNull(parseAsmr18Metadata("<h1>Work</h1><div id=post-tag></div>", WORK_URL))
        assertFailsWith<SourceException> { parseAsmr18Metadata("<h1>Access denied</h1>", WORK_URL) }
    }

    @Test
    fun nativeSeriesAloneSuppliesMetadataFromItsValidatedArchiveLink() {
        val seriesUrl = "https://asmr18.fans/series/%E9%9B%A8/"
        val html = """
            <h1>Title</h1><a href="/series/outside/">Outside</a>
            <div id="post-tag">
                <a href="https://other.example/series/foreign/">Foreign</a>
                <a href="/series/unrelated/page/2/">Not an archive</a>
                <a href="/series/%E9%9B%A8/">雨の日<span>(12)</span></a>
            </div>
        """.trimIndent()
        assertEquals(
            WorkMetadata(series = FacetValue(SourceId.ASMR18, FacetKind.SERIES, seriesUrl, "雨の日", seriesUrl)),
            parseAsmr18Metadata(html, WORK_URL),
        )
    }

    @Test
    fun nativeSeriesAndCreditsAreBothPresentInCardMetadata() {
        val seriesUrl = "https://asmr18.fans/series/night/"
        val html = """
            <h1>Title</h1><div id="post-tag">
                <a href="/series/night/">Night</a>
                <a href="/cv/actor/">Actor</a><a href="/genre/audio/">Audio</a>
            </div>
        """.trimIndent()
        assertEquals(
            WorkMetadata(
                actors = listOf("Actor"), tags = listOf("Audio"),
                series = FacetValue(SourceId.ASMR18, FacetKind.SERIES, seriesUrl, "Night", seriesUrl),
            ),
            parseAsmr18Metadata(html, WORK_URL),
        )
    }

    @Test
    fun productCreditsBelongToTheRequestedEditionAndKeepDistinctNamesInPublishedOrder() {
        val body = """
            [
                {"workno":"RJ999999","creaters":{"illust_by":[{"name":"Other edition"}]}},
                {"workno":"RJ01752865","maker_name":"Crescendo","regist_date":"2026-11-01 00:00:00",
                 "genres":[{"name":"Music"}],"series_id":"SRI123","series_name":"Night","creaters":{
                    "illust_by":[{"name":" ふじか "},{"name":"B"},{"name":"ふじか"},{"name":" "}],
                    "scenario_by":[{"name":"Writer"}],"music_by":[{"name":"Composer"}],
                    "voice_by":[{"name":"Actor"}],"created_by":[{"name":"Different role"}]}}
            ]
        """.trimIndent()
        assertEquals(
            WorkMetadata(
                illustrators = listOf("ふじか", "B"), scenarioWriters = listOf("Writer"),
                musicians = listOf("Composer"), actors = listOf("Actor"), circle = "Crescendo",
                releaseDate = "2026-11-01", tags = listOf("Music"),
                series = FacetValue(SourceId.ASMR_ONE, FacetKind.SERIES, "SRI123", "Night", "home"),
            ),
            parseDlsiteMetadata(body, NUMBER, "home"),
        )
    }

    @Test
    fun legitimateEmptyResultsAreDistinctFromAChangedSchemaOrWrongEdition() {
        assertNull(parseDlsiteMetadata("[]", NUMBER, "home"))
        assertEquals(
            WorkMetadata(circle = "Circle"),
            parseDlsiteMetadata("""[{"workno":"$NUMBER","maker_name":"Circle","creaters":[]}]""", NUMBER, "home"),
        )
        for (body in listOf("<html>Verify</html>", "{}", """[{"workno":"RJ999999"}]""",
            """[{"workno":"$NUMBER","creaters":"changed"}]""")) {
            assertFailsWith<SourceException> { parseDlsiteMetadata(body, NUMBER, "home") }
        }
    }

    private companion object {
        const val NUMBER = "RJ01752865"
        const val WORK_URL = "https://asmr18.fans/allages/rj01752865/"
    }
}
