package io.github.otoha.ios

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import kotlin.time.TestTimeSource
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

private class FakeAudioOutput : AudioOutput {
    data class Start(val url: String, val positionMs: Long, val speed: Float)

    val starts = mutableListOf<Start>()
    val seeks = mutableListOf<Long>()
    var speed: Float? = null
    var paused = false
    var stopped = false
    var onPlay: (() -> Unit)? = null

    override fun play(
        url: String, title: String, artist: String, positionMs: Long,
        startMs: Long, durationMs: Long, speed: Float,
    ) {
        starts.add(Start(url, positionMs, speed))
        paused = false
        stopped = false
        onPlay?.invoke()
    }

    override fun pause() { paused = true }
    override fun resume() { paused = false }
    override fun seek(positionMs: Long) { seeks.add(positionMs) }
    override fun changeSpeed(speed: Float) { this.speed = speed }
    override fun stop() { stopped = true }
}

class ListeningTest {
    private val work = Work("7", "Rain", "Circle", null, emptyList(), emptyList())
    private val first = Track("a", "Rain", "https://cdn.example/1", listOf("SE"), 30_000L, null)
    private val second = first.copy(id = "b", title = "Night", url = "https://cdn.example/2")
    private val queue = Queue(work, listOf(first, second), 0)
    private val audio = FakeAudioOutput()
    private val saves = mutableListOf<String>()
    private val session = Listening(audio, Library()) { saves.add(it) }

    @Test
    fun sourcesStaySeparateAndHidingRestrictedContentStopsItsQueue() {
        val other = work.copy(source = Source.ASMR18, restricted = true)
        session.preferences { it.copy(showRestricted = true) }
        session.favorite(work)
        session.favorite(other)
        assertTrue(session.savePlaylist(null, "list", work))
        session.toggleInPlaylist("list", other)
        assertFalse(session.savePlaylist(null, " list "))
        assertEquals(2, session.library.playlists.single().works.size)
        session.select(queue.copy(work = other))
        session.progress(500, 30000, active = true)
        session.preferences { it.copy(showRestricted = false) }
        assertTrue(audio.stopped)
        assertNull(session.queue)
        assertEquals(listOf(work), session.library.favorites.filter(session.library::visible))
        session.select(queue)
        session.progress(1200, 30000, active = true)
        assertEquals(listOf(work.key, other.key), session.library.recent.map { it.work.key })
    }

    @Test
    fun sleepAtEndOverridesRepeatAndDoesNotAdvanceTheQueue() {
        session.preferences { it.copy(repeatMode = RepeatMode.ALL) }
        session.select(queue)
        session.setTimer(Sleep.TRACK)
        session.ended()
        assertEquals(Sleep.OFF, session.sleep)
        assertFalse(session.playing)
        assertEquals(1, audio.starts.size)
        session.select(queue.copy(index = 1))
        session.ended()
        assertEquals(0, session.queue?.index)
    }

    @Test
    fun rankingDeduplicatesCreditsAndKeepsHiddenWorksOutOfTheList() {
        val day = LocalDate(2026, 12, 21)
        val credits = work.copy(voices = listOf("Alice", "Alice", "Bob")).listeningWork()
        val activity = ListeningActivity(
            works = mapOf("A" to credits, "B" to credits.copy(restricted = true)),
            byDay = mapOf("2026-12-20" to mapOf("A" to 500L), "2026-12-21" to mapOf("A" to 100L, "B" to 300L)),
        )
        val library = Library(activity = activity)
        assertEquals(listOf("Alice" to 100L, "Bob" to 100L), library.weeklyRanking(day, actors = true))
        val all = library.copy(showRestricted = true)
        assertEquals(listOf("Circle" to 400L), all.weeklyRanking(day, actors = false))
    }

    private fun timedSession(source: TestTimeSource): Listening {
        val origin = source.markNow()
        val start = Instant.parse("2026-12-23T15:59:59Z")
        val timer = ListeningTimer(source, { start + origin.elapsedNow() }, { TimeZone.of("Asia/Shanghai") })
        return Listening(audio, Library(), timer) { saves.add(it) }
    }

    @Test
    fun activitySplitsLocalMidnightAndExcludesBufferingSeeksAndPauses() {
        val source = TestTimeSource()
        val timed = timedSession(source)
        timed.select(queue)
        timed.progress(0L, first.durationMs, active = true)
        source += 2_500.milliseconds
        timed.progress(22_000L, first.durationMs, active = true, audible = false)
        source += 10_000.milliseconds
        timed.progress(22_000L, first.durationMs, active = true)
        source += 500.milliseconds
        timed.progress(23_000L, first.durationMs, active = false)
        source += 5_000.milliseconds
        timed.checkpoint()
        val saved = Json.decodeFromString<Library>(saves.last())
        assertEquals(mapOf(work.key to 1_000L), saved.activity.byDay["2026-12-23"])
        assertEquals(mapOf(work.key to 2_000L), saved.activity.byDay["2026-12-24"])
        val json = Json.parseToJsonElement(saved.exportPersonalData()).jsonObject
        assertEquals(3_000L, json.getValue("listeningTimeMs").jsonPrimitive.long)
        val daily = json.getValue("dailyListeningMs").jsonObject
        assertEquals(2_000L, daily.getValue("2026-12-24").jsonPrimitive.long)
        val byWork = json.getValue("dailyWorkListeningMs").jsonObject
        assertEquals(1_000L, byWork.getValue("2026-12-23").jsonObject.getValue(work.key).jsonPrimitive.long)
    }

    @Test
    fun exportingDuringPlaybackAndSwitchingWorksDoesNotDoubleCountOrExposePrivateActivity() {
        val source = TestTimeSource()
        val timed = timedSession(source)
        timed.favorite(work)
        timed.select(queue)
        timed.progress(0L, first.durationMs, active = true)
        source += 400.milliseconds
        timed.checkpoint()
        source += 100.milliseconds
        val other = work.copy(id = "8")
        timed.select(queue.copy(work = other))
        timed.progress(0L, first.durationMs, active = true)
        source += 300.milliseconds
        timed.privacy(enabled = true)
        timed.privacy(enabled = false)
        source += 2_000.milliseconds
        timed.progress(12_000L, first.durationMs, active = true)
        timed.checkpoint()
        assertEquals(mapOf(work.key to 500L, other.key to 300L), timed.library.activity.byDay.values.single())

        timed.select(queue)
        timed.progress(0L, first.durationMs, active = true)
        timed.clearHistory()
        source += 3_000.milliseconds
        timed.stop()
        val cleared = Json.decodeFromString<Library>(saves.last())
        assertEquals(listOf(work), cleared.favorites)
        assertTrue(cleared.recent.isEmpty())
        assertEquals(ListeningActivity(), cleared.activity)
    }

    @Test
    fun exportsOldBookmarksAndPreviewsWithoutPrivateSettingsOrLinks() {
        val old = Json.decodeFromString<Library>("""{"privateMode":true,"speed":1.5}""")
        val starred = work.copy(coverUrl = "https://private.test/?token=secret")
        val announcement = Announcement(
            "RJ123456", "Preview", "Circle", emptyList(), "secret", starred.coverUrl,
            LocalDate(2027, 1, 1), 11, null,
        )
        val library = old.copy(
            favorites = listOf(starred),
            recent = listOf(Bookmark(starred, first.id, 123L)),
            previews = listOf(SavedPreview(announcement)),
        )
        val raw = library.exportPersonalData(nowMs = 42L)
        assertFalse("secret" in raw || "privateMode" in raw || "speed" in raw)
        val report = Json.parseToJsonElement(raw).jsonObject
        assertEquals("otoha-personal-data", report.text("format"))
        assertEquals(42L, report.getValue("exportedAtMs").jsonPrimitive.long)
        assertEquals("ASMR_ONE:7", report.getValue("favorites").jsonArray.single().jsonPrimitive.content)
        assertEquals(work.key, report.getValue("recent").jsonArray.single().jsonPrimitive.content)
        assertEquals("Rain", report.getValue("works").jsonObject.getValue(work.key).jsonObject.text("title"))
        val progress = report.getValue("workProgress").jsonObject.getValue(work.key).jsonObject
        assertEquals(123L, progress.getValue("positionMs").jsonPrimitive.long)
        assertEquals(0L, report.getValue("listeningTimeMs").jsonPrimitive.long)
        assertTrue(report.getValue("dailyWorkListeningMs").jsonObject.isEmpty())
        val preview = report.getValue("calendarBookmarks").jsonArray.single().jsonObject
        assertEquals("RJ123456", preview.text("workNumber"))
        assertEquals("2027-01", preview.text("month"))
    }

    @Test
    fun queueKeepsFolderOrderAndOnlyAdvancesWithinTheSelectedEdition() {
        val alternate = first.copy(id = "alt", directory = listOf("No SE"))
        val detail = WorkDetail(work, listOf(first, alternate, second))
        assertNull(detail.queueFor("missing"))
        assertEquals(queue.copy(index = 1), detail.queueFor(second.id))
        session.select(assertNotNull(detail.queueFor(first.id)))
        session.skip(-1)
        session.ended()
        session.skip(1)
        session.progress(0L, second.durationMs, active = true)
        assertEquals(listOf(first.url, second.url), audio.starts.map { it.url })
        assertEquals(second.id, session.library.recent.single().trackId)
        session.progress(28_000L, 30_000L, active = true)
        session.ended()
        assertFalse(session.playing)
        assertEquals(listOf(0L), audio.seeks)
        assertEquals(Bookmark(work, second.id, 0L), session.library.recent.single())
    }

    @Test
    fun reopeningResolvesStableIdAgainstFreshUrlsWithoutPersistingPlaybackTokens() {
        fun detail(token: String): WorkDetail {
            val tree = Json.parseToJsonElement(
                """
                [
                    {"type":"audio","title":"Rain.mp3","hash":"fixed",
                     "mediaStreamUrl":"https://cdn.example/rain?token=$token"},
                    {"type":"text","title":"Rain.srt","mediaDownloadUrl":"https://cdn.example/sub?token=$token"}
                ]
                """.trimIndent(),
            ).jsonArray
            return WorkDetail(work, parseTracks(work.id, tree))
        }
        val original = detail("old")
        session.favorite(work)
        session.select(assertNotNull(original.queueFor(original.tracks.single().id)))
        session.progress(8_000L, 0L, active = true)
        session.stop()
        assertTrue(audio.stopped)
        assertNull(session.queue)
        assertTrue(saves.none { "cdn.example" in it || "token=" in it })

        val library = Json.decodeFromString<Library>(saves.last())
        val mark = library.recent.single()
        val reopened = Listening(audio, library) { saves.add(it) }
        reopened.select(assertNotNull(detail("new").queueFor(mark.trackId)), mark.positionMs)
        assertEquals(FakeAudioOutput.Start("https://cdn.example/rain?token=new", 8_000L, 1f), audio.starts.last())
        reopened.favorite(work.copy(title = "Renamed"))
        assertTrue(reopened.library.favorites.isEmpty())
    }

    @Test
    fun progressCheckpointsAtFiveSecondsOnPauseAndOnStopWithoutDuplicateWrites() {
        session.select(queue)
        session.progress(0L, first.durationMs, active = true)
        session.progress(4_999L, 0L, active = true)
        assertEquals(1, saves.size)
        session.progress(5_000L, 0L, active = true)
        assertEquals(5_000L, session.library.recent.single().positionMs)
        session.toggle()
        assertTrue(audio.paused)
        session.progress(5_700L, 0L, active = false)
        assertEquals(5_700L, session.library.recent.single().positionMs)
        session.checkpoint()
        assertEquals(3, saves.size)
        session.toggle()
        assertFalse(audio.paused)
        session.progress(6_000L, 0L, active = true)
        session.stop()
        session.progress(20_000L, 30_000L, active = true)
        assertFalse(session.playing)
        assertEquals(6_000L, Json.decodeFromString<Library>(saves.last()).recent.single().positionMs)
    }

    @Test
    fun seeksRespectDurationAndSpeedCarriesToTheNextTrack() {
        val untimed = first.copy(durationMs = 0L)
        session.select(queue.copy(tracks = listOf(untimed, second)), offset = 3_000L)
        session.seek(9_000L)
        assertTrue(audio.seeks.isEmpty())
        session.progress(3_000L, 20_000L, active = true)
        session.seek(-1L)
        session.seek(8_000L)
        session.seek(21_000L)
        assertEquals(listOf(0L, 8_000L, 20_000L), audio.seeks)
        session.speed(1.5f)
        assertEquals(1.5f, audio.speed)
        session.skip(1)
        assertEquals(FakeAudioOutput.Start(second.url, 0L, 1.5f), audio.starts.last())
        assertEquals(1.5f, Json.decodeFromString<Library>(saves.last()).speed)
        session.select(queue, offset = first.durationMs)
        assertEquals(0L, audio.starts.last().positionMs)
    }

    @Test
    fun failedAsynchronousLoadPreservesPreviousBookmarkEvenWhenBackgrounded() {
        session.select(queue)
        session.progress(12_000L, 30_000L, active = true)
        val previous = Bookmark(work, first.id, 12_000L)
        assertEquals(previous, session.library.recent.single())
        session.skip(1)
        session.checkpoint()
        session.fail("Stream expired")
        assertEquals(previous, session.library.recent.single())
        session.toggle()
        session.progress(240L, 20_000L, active = true)
        assertEquals(Bookmark(work, second.id, 240L), session.library.recent.single())
    }

    @Test
    fun failedStartNeverCreatesHistoryAndRetryKeepsTheLastValidPosition() {
        audio.onPlay = { session.fail("Unavailable") }
        session.select(queue, offset = 2_000L)
        assertFalse(session.playing)
        assertEquals("Unavailable", session.error)
        session.progress(9_000L, 30_000L, active = true)
        session.seek(6_000L)
        session.checkpoint()
        assertTrue(saves.isEmpty())
        assertTrue(audio.seeks.isEmpty())
        audio.onPlay = null
        session.toggle()
        assertNull(session.error)
        assertTrue(session.playing)
        assertEquals(2_000L, audio.starts.last().positionMs)
        session.progress(2_000L, first.durationMs, active = true)
        assertEquals(2_000L, session.library.recent.single().positionMs)
    }

    @Test
    fun leavingPrivateModeDoesNotRestoreRecordingOnRetryOrAutomaticAdvance() {
        session.select(queue, offset = 3_000L)
        session.progress(3_000L, first.durationMs, active = true)
        val previous = session.library.recent
        session.privacy(enabled = true)
        session.progress(12_000L, 30_000L, active = true)
        session.privacy(enabled = false)
        val count = saves.size
        session.fail("Offline")
        session.toggle()
        session.ended()
        session.progress(18_000L, 30_000L, active = false)
        session.stop()
        assertEquals(count, saves.size)
        assertEquals(previous, session.library.recent)
        session.select(queue.copy(index = 1))
        assertEquals(previous, session.library.recent)
        session.progress(0L, second.durationMs, active = true)
        assertEquals(second.id, session.library.recent.single().trackId)
    }

    @Test
    fun clearingHistoryRevokesTheCurrentQueueAndPrivateSelectionsStayUnrecorded() {
        session.favorite(work)
        session.select(queue)
        session.clearHistory()
        session.progress(8_000L, 30_000L, active = true)
        session.skip(1)
        session.checkpoint()
        assertTrue(session.library.recent.isEmpty())
        session.privacy(enabled = true)
        session.select(queue)
        session.privacy(enabled = false)
        session.progress(9_000L, 30_000L, active = true)
        session.stop()
        val saved = Json.decodeFromString<Library>(saves.last())
        assertTrue(saved.recent.isEmpty())
        assertEquals(listOf(work), saved.favorites)
    }
}
