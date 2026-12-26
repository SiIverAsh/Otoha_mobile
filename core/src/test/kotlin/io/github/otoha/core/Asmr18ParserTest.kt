package io.github.otoha.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class Asmr18ParserTest {
    @Test fun singleStreamWithContinuousChapterCuesBecomesOnePlaybackQueue() {
        val pageUrl = "https://asmr18.fans/allages/rj123456/"
        val html = singleStreamPage(
            """
            <a data-value="0">Intro<span>00:00</span></a>
            <a data-value="0">Intro<span>00:00</span></a>
            <a data-value="10.25">Second<span>00:10</span></a>
            <a data-value="25">Last<span>00:25</span></a>
            """.trimIndent(),
        )
        val work = Asmr18Parser.parseWork(pageUrl, html)
        val refreshed = Asmr18Parser.parseWork(pageUrl, html.replace("cdn3.", "cdn8.").replace("Intro", "New Intro"))

        assertEquals(listOf("Intro", "Second", "Last"), work.tracks.map { it.title })
        assertEquals(listOf(0L, 10_250L, 25_000L), work.tracks.map { it.clipStartMs })
        assertEquals(listOf(10_250L, 14_750L, 0L), work.tracks.map { it.durationMs })
        assertEquals(setOf("file1_content-1"), work.tracks.map { it.sourceTrackId }.toSet())
        assertTrue(work.tracks.all { it.chapters.isEmpty() })
        assertEquals(work.tracks, work.queueFor(work.tracks[1]))
        assertEquals(work.tracks.map { it.id }, refreshed.tracks.map { it.id })
        assertNotEquals(work.tracks.map { it.url }, refreshed.tracks.map { it.url })
    }

    @Test fun ambiguousChapterCuesKeepTheOriginalStream() {
        val unsafeCues = listOf(
            """<a data-value="0">Only chapter</a>""",
            """<a data-value="1">Intro</a><a data-value="10">Second</a>""",
            """<a data-value="0">Intro</a><a data-value="10"><span>00:10</span></a>""",
            """<a data-value="0">Intro</a><a data-value="10">Conflicting</a><a data-value="10">Second</a>""",
            """<a data-value="0">Intro</a><a data-value="20">Later</a><a data-value="10">Earlier</a>""",
            """<a data-value="0">Intro</a><a data-value="10">Next</a><a data-value="0">Intro</a>""",
            """<a data-value="0">Intro</a><a data-value="9223372036855">Outside supported range</a>""",
        )
        for (cues in unsafeCues) {
            val work = Asmr18Parser.parseWork(
                "https://asmr18.fans/allages/rj123456/",
                singleStreamPage(cues),
            )
            val track = work.tracks.single()
            assertEquals("file1_content-1", track.id)
            assertNull(track.clipStartMs)
        }
    }

    @Test fun parsesRealPackedPlayerWithoutExecutingJavaScript() {
        val html = javaClass.getResource("/asmr18-work.html")!!.readText()
        val work = Asmr18Parser.parseWork("https://asmr18.fans/allages/rj01752865/", html)
        assertEquals("理容室こころ", work.summary.title)
        assertEquals("RJ01752865", work.summary.workNumber)
        assertEquals("Crescendo", work.summary.circle)
        assertEquals(listOf("中井みのる"), work.summary.actors)
        assertEquals(ContentRating.GENERAL, work.summary.rating)
        assertEquals(5, work.summary.tags.size)
        assertEquals(5, work.tracks.size)
        val url = "https://cdn3.cloudintech.net/file/RJ01752865/RJ01752865.m3u8"
        assertTrue(work.tracks.all { it.isHls && it.url == url && it.subtitle == null })
        assertEquals("02もこもこシャンプー", work.tracks[1].title)
        assertEquals(listOf(0L, 1_825_000L, 3_744_000L, 5_750_000L, 9_069_000L), work.tracks.map { it.clipStartMs })
        assertEquals(listOf(1_825_000L, 1_919_000L, 2_006_000L, 3_319_000L, 0L), work.tracks.map { it.durationMs })
    }

    @Test fun tabsSplitCompleteCuesAndKeepIncompleteCuesForNavigation() {
        val html = """
            <h1>Multi</h1><label for="file1">SEあり</label><label for="file2">SEなし</label>
            <div class="tab_content" id="file1_content">
            <script>const src='https://cdn3.cloudintech.net/file/RJ123456/1.m3u8';</script>
            <div id="chapter"><a data-value="0">One<span>00:00</span></a>
            <a data-value="10">Another<span>00:10</span></a></div></div>
            <div class="tab_content" id="file2_content">
            <script>const src='https://cdn3.cloudintech.net/file/RJ123456/2.m3u8';</script>
            <div id="chapter"><a data-value="10.25">Two<span>00:10</span></a>
            <a data-value="NaN">Bad</a><a data-value="-10">Bad</a><a data-value="Infinity">Bad</a></div></div>
        """.trimIndent()
        val work = Asmr18Parser.parseWork("https://asmr18.fans/boys/rj123456/", html)
        assertEquals(ContentRating.R18, work.summary.rating)
        assertEquals(listOf("One", "Another", "SEなし"), work.tracks.map { it.title })
        assertEquals(listOf(0L, 10_000L, null), work.tracks.map { it.clipStartMs })
        assertEquals(listOf("SEあり", "SEあり", null), work.tracks.map { it.sourceTrackTitle })
        assertEquals(listOf(Chapter("Two", 10_250)), work.tracks.last().chapters)
        assertEquals(work.tracks.take(2), work.queueFor(work.tracks.first()))
        assertEquals(listOf(work.tracks.last()), work.queueFor(work.tracks.last()))
        val refreshed = Asmr18Parser.parseWork("https://asmr18.fans/boys/rj123456/", html.replace("cdn3.", "cdn8."))
        assertEquals(work.tracks.map { it.id }, refreshed.tracks.map { it.id })
        assertNotEquals(work.tracks.map { it.url }, refreshed.tracks.map { it.url })
    }

    @Test fun alternateUrlsInOneTabSplitIntoSeparateQueuesUsingScopedCues() {
        val html = """
            <h1>Multi</h1><label for="file1">SEあり</label>
            <div class="tab_content" id="file1_content">
            <script>const src='https://cdn3.cloudintech.net/file/RJ123456/1.m3u8';</script>
            <script>const src='https://cdn3.cloudintech.net/file/RJ123456/2.m3u8';</script>
            <div id="chapter"><a data-value="0">One</a><a data-value="10">Another</a></div></div>
        """.trimIndent()
        val work = Asmr18Parser.parseWork("https://asmr18.fans/allages/rj123456/", html)

        assertEquals(listOf(0L, 10_000L, 0L, 10_000L), work.tracks.map { it.clipStartMs })
        assertEquals(work.tracks.take(2), work.queueFor(work.tracks.first()))
        assertEquals(work.tracks.takeLast(2), work.queueFor(work.tracks.last()))
        assertNotEquals(work.tracks.first().sourceTrackId, work.tracks.last().sourceTrackId)
    }

    @Test fun unscopedCuesAreNotAssignedWhenSeveralUrlsShareThePage() {
        val html = """
            <h1>Multi</h1><label for="file1">SEあり</label>
            <div class="tab_content" id="file1_content">
            <script>const src='https://cdn3.cloudintech.net/file/RJ123456/1.m3u8';</script>
            <script>const src='https://cdn3.cloudintech.net/file/RJ123456/2.m3u8';</script>
            </div><div id="chapter"><a data-value="0">One</a><a data-value="10">Another</a></div>
        """.trimIndent()
        val work = Asmr18Parser.parseWork("https://asmr18.fans/allages/rj123456/", html)

        assertEquals(2, work.tracks.size)
        assertTrue(work.tracks.all { it.clipStartMs == null && it.chapters.isEmpty() })
    }

    @Test fun descriptionStartsApplyOnlyToTheVersionWithThatDescription() {
        val html = """
            <h1>Multi</h1><label for="file1">SEあり</label><label for="file2">SEなし</label>
            <div class="tab_content" id="file1_content">
            <script>const src='https://cdn3.cloudintech.net/file/RJ123456/1.m3u8';</script>
            <div id="post-info"><p>00:00 One<br>00:10 Another</p></div></div>
            <div class="tab_content" id="file2_content">
            <script>const src='https://cdn3.cloudintech.net/file/RJ123456/2.m3u8';</script></div>
            <div class="entry-content"><p>00:00 Unscoped<br>00:30 Unscoped follow-up</p></div>
        """.trimIndent()
        val work = Asmr18Parser.parseWork("https://asmr18.fans/allages/rj123456/", html)

        assertEquals(listOf("One", "Another", "SEなし"), work.tracks.map { it.title })
        assertEquals(listOf(0L, 10_000L, null), work.tracks.map { it.clipStartMs })
        assertTrue(work.tracks.last().chapters.isEmpty())
    }

    @Test fun canonicalizesOnlySupportedWorkPages() {
        assertEquals("https://asmr18.fans/allages/rj01752865/",
            Asmr18Parser.pageUrl("https://asmr18.fans/ALLAGES/RJ01752865/?x=1#player"))
        assertEquals("allages/rj01752865", Asmr18Parser.ref("https://asmr18.fans/allages/rj01752865/").id)
        for (url in listOf("http://asmr18.fans/allages/rj123456/", "https://other.test/allages/rj123456/",
            "https://asmr18.fans/allages/rj1234567/", "https://asmr18.fans/allages/rj123456/extra/",
            "https://asmr18.fans:443/allages/rj123456/", "https://user@asmr18.fans/allages/rj123456/",
            "https://asmr18.fans/allages/%72j123456/")) {
            expectFailure<IllegalArgumentException> { Asmr18Parser.pageUrl(url) }
        }
    }

    @Test fun rejectsUnsupportedMediaAndMissingPlayers() {
        for (url in listOf("http://cdn3.cloudintech.net/file/a.m3u8", "https://localhost/file/a.m3u8",
            "https://cdn3.cloudintech.net.evil.test/file/a.m3u8", "https://cdn3.cloudintech.net:8443/file/a.m3u8",
            "https://user@cdn3.cloudintech.net/file/a.m3u8", "https://cdn3.cloudintech.net/other/a.m3u8")) {
            assertFalse(url, Asmr18Parser.validMediaUrl(url))
        }
        expectFailure<SourceException> {
            Asmr18Parser.parseWork("https://asmr18.fans/allages/rj123456/", "<h1>Missing</h1><script>https://evil.test/a.m3u8</script>")
        }
    }

    @Test fun embedPlayerSuppliesSourceWhenMainPageHasNone() {
        // Newer works: lazy main-page player, one tab, chapter cues, no source.
        val html = """
            <body class="single postid-33666"><h1>New Work</h1>
            <div class="tab_content" id="file1_content"><video></video>
            <div id="chapter"><a data-value="0">Intro<span>00:00:00</span></a>
            <a data-value="216">Second<span>00:03:36</span></a></div></div></body>
        """.trimIndent()
        assertEquals("https://asmr18.fans/embed/33666/", Asmr18Parser.embedUrl(html))
        val missing = expectFailure<SourceException> {
            Asmr18Parser.parseWork("https://asmr18.fans/boys/rj01726963/", html)
        }
        assertTrue(missing.noPlayableSource)

        val embed = "<script>const src='https://cdn5.cloudintech.net/file/RJ01726963/full.m3u8';</script>"
        val work = Asmr18Parser.parseWork("https://asmr18.fans/boys/rj01726963/", html, embed)
        assertEquals(listOf("Intro", "Second"), work.tracks.map { it.title })
        assertEquals(listOf(0L, 216_000L), work.tracks.map { it.clipStartMs })
        assertTrue(work.tracks.all {
            it.isHls && it.url == "https://cdn5.cloudintech.net/file/RJ01726963/full.m3u8"
        })
        assertEquals(setOf("embed-1"), work.tracks.map { it.sourceTrackId }.toSet())
    }

    @Test fun embedFallbackKeepsWhitelistAndEmbedUrlNeedsPostId() {
        val html = "<h1>New Work</h1><link rel='shortlink' href='https://asmr18.fans/?p=34164'>"
        assertEquals("https://asmr18.fans/embed/34164/", Asmr18Parser.embedUrl(html))
        assertEquals("https://asmr18.fans/embed/19862/",
            Asmr18Parser.embedUrl("<iframe src='https://asmr18.fans/embed/19862/'></iframe>"))
        assertNull(Asmr18Parser.embedUrl("<h1>No ids here</h1>"))
        // The body class names this work even if another embed is referenced.
        assertEquals("https://asmr18.fans/embed/33666/", Asmr18Parser.embedUrl(
            "<body class='postid-33666'><iframe src='https://asmr18.fans/embed/19862/'></iframe>"))
        expectFailure<SourceException> {
            Asmr18Parser.parseWork("https://asmr18.fans/boys/rj01709957/", html,
                "<script>const src='https://evil.test/file/a.m3u8';</script>")
        }
    }

    @Test fun detailFetchesEmbedOnlyWhenMainPageHasNoSource() = runBlocking {
        val requests = mutableListOf<String>()
        val client = Asmr18Client(request = { url, _ ->
            requests += url
            when (url) {
                "https://asmr18.fans/boys/rj01726963/" -> """
                    <body class="postid-33666"><h1>New Work</h1>
                    <div class="tab_content" id="file1_content"><video></video>
                    <div id="chapter"><a data-value="0">Intro</a>
                    <a data-value="216">Second</a></div></div></body>
                """.trimIndent()
                "https://asmr18.fans/embed/33666/" ->
                    "<script>const src='https://cdn5.cloudintech.net/file/RJ01726963/full.m3u8';</script>"
                else -> error("Unexpected URL $url")
            }
        })
        val detail = client.detail(Asmr18Parser.ref("https://asmr18.fans/boys/rj01726963/"))
        assertEquals(
            listOf("https://asmr18.fans/boys/rj01726963/", "https://asmr18.fans/embed/33666/"),
            requests)
        assertEquals(listOf("Intro", "Second"), detail.tracks.map { it.title })
    }

    @Test fun noSourceErrorCarriesHostLevelDiagnostics() = runBlocking {
        val client = Asmr18Client(request = { url, _ ->
            when (url) {
                "https://asmr18.fans/boys/rj01726963/" ->
                    "<body class='postid-33666'><h1>New Work</h1><video></video></body>"
                "https://asmr18.fans/embed/33666/" ->
                    "<script>const src='https://cdn9.example.net/media/full.m3u8?token=secret';</script>"
                else -> error("Unexpected URL $url")
            }
        })
        val error = expectFailure<SourceException> {
            runBlocking { client.detail(Asmr18Parser.ref("https://asmr18.fans/boys/rj01726963/")) }
        }
        assertTrue(error.message.orEmpty().contains("cdn9.example.net/*.m3u8"))
        assertFalse(error.message.orEmpty().contains("secret"))
        assertFalse(error.message.orEmpty().contains("/media/"))
    }

    @Test fun catalogDeduplicatesCardsAndDoesNotFollowRelatedCategories() {
        val html = """
            <link rel="next" href="https://asmr18.fans/allages/page/2/">
            <aside><a href="/allages/rj999999/">Sidebar</a></aside><main id="main">
            <article><a href="/allages/rj123456/"><img data-src="https://example.test/cover.jpg" alt="First"></a>
            <h2><a href="/allages/rj123456/">First title</a></h2></article>
            <article><h2><a href="/allages/rj01752865/">Second title</a></h2></article>
            <a href="/boys/rj123456/">Other category</a></main>
        """.trimIndent()
        val page = Asmr18Parser.parseCatalog("allages", 1, html)
        assertEquals(2, page.works.size)
        assertEquals("First title", page.works.first().title)
        assertEquals("https://example.test/cover.jpg", page.works.first().coverUrl)
        assertTrue(page.works.all { it.rating == ContentRating.GENERAL })
        assertTrue(page.hasMore)
        assertEquals(SourceId.ASMR18, page.works.first().ref.source)
        val adultWork = Asmr18Parser.parseCatalog("boys", 1, html).works.single()
        assertEquals(ContentRating.R18, adultWork.rating)
    }

    @Test fun distinguishesChallengeChangedMarkupAndExplicitEmptyCatalog() {
        val challenge = expectFailure<SourceException> {
            Asmr18Parser.parseCatalog("allages", 1, "<title>Just a moment...</title>")
        }
        assertTrue(challenge.challenge)
        expectFailure<SourceException> { Asmr18Parser.parseCatalog("allages", 1, "<main>Changed</main>") }
        expectFailure<SourceException> { Asmr18Parser.parseCatalog("allages", 1, "<main id='main'>Login</main>") }
        val empty = Asmr18Parser.parseCatalog("allages", 1, "<main id='main'><section class='no-results'>None</section></main>")
        assertTrue(empty.works.isEmpty())
        assertFalse(empty.hasMore)
    }

    private fun singleStreamPage(cues: String): String = """
        <h1>Album</h1><div class="tab_content" id="file1_content">
        <script>const src='https://cdn3.cloudintech.net/file/RJ123456/full.m3u8';</script>
        </div><div id="chapter">$cues</div>
    """.trimIndent()

    private inline fun <reified T : Throwable> expectFailure(block: () -> Unit): T {
        try { block() } catch (error: Throwable) {
            if (error is T) return error
            throw AssertionError("Expected ${T::class.java.name}, got $error", error)
        }
        throw AssertionError("Expected ${T::class.java.name}")
    }
}
