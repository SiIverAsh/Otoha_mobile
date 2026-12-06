package io.github.otoha.mobile

import android.content.ContextWrapper
import io.github.otoha.core.AudioTrack
import io.github.otoha.core.PlaybackSnapshot
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkRef
import io.github.otoha.core.WorkSummary
import kotlinx.serialization.encodeToString
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AppStoreListeningTimeTest {
    @get:Rule val temporary = TemporaryFolder()
    private var nowMs = 0L
    private var wallStartMs = Instant.parse("2026-03-31T15:59:59Z").toEpochMilli()
    private var zone = ZoneId.of("Asia/Shanghai")
    private val writes = ArrayDeque<Runnable>()
    private val snapshot = PlaybackSnapshot(
        WorkSummary(WorkRef(SourceId.ASMR_ONE, "123"), "Album"),
        listOf(AudioTrack("track", "Track", "https://example.org/track.mp3")),
        index = 0,
        positionMs = 0L,
    )

    private fun openStore(): AppStore {
        val context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun getFilesDir(): File = temporary.root
        }
        return AppStore(
            context,
            elapsedRealtime = { nowMs },
            currentTimeMillis = { wallStartMs + nowMs },
            zoneId = { zone },
            checkpointExecutor = Executor { writes.addLast(it) },
        )
    }

    private fun runPendingWrites() {
        while (writes.isNotEmpty()) writes.removeFirst().run()
    }

    @Test fun `queued writes cannot restore playback after history was cleared`() {
        val store = openStore()
        val token = store.beginPlayback()
        store.savePlayback(snapshot, token, isPlaying = true, async = true)
        store.clearHistory()
        nowMs = 5_000L
        runPendingWrites()
        store.savePlayback(snapshot, token, isPlaying = false)
        val saved = openStore().data.value
        assertNull(saved.snapshot)
        assertTrue(saved.recent.isEmpty())
        assertEquals(0L, saved.listeningTimeMs)
    }

    @Test fun `playback checkpoints persist separately from the personal library`() {
        val store = openStore()
        store.toggleFavorite(snapshot.work)
        val personalFile = File(temporary.root, "personal-data.json")
        val originalPersonalData = personalFile.readText()
        val token = store.beginPlayback()

        store.savePlayback(snapshot, token, isPlaying = true)

        assertEquals(originalPersonalData, personalFile.readText())
        assertTrue(File(temporary.root, "playback-data.json").exists())
        val restored = openStore().data.value
        assertEquals(listOf(snapshot.work), restored.favorites)
        assertEquals(snapshot, restored.snapshot)
        assertEquals(listOf(snapshot.work), restored.recent)
    }

    @Test fun `legacy playback data remains readable before the first split checkpoint`() {
        val legacy = PersonalData(
            recent = listOf(snapshot.work),
            snapshot = snapshot,
            listeningTimeMs = 1_500L,
        )
        File(temporary.root, "personal-data.json").writeText(appJson.encodeToString(legacy))

        val restored = openStore().data.value

        assertEquals(snapshot, restored.snapshot)
        assertEquals(listOf(snapshot.work), restored.recent)
        assertEquals(1_500L, restored.listeningTimeMs)
    }

    @Test fun `queued playback stops accruing time at the incognito boundary`() {
        val store = openStore()
        val token = store.beginPlayback()
        store.savePlayback(snapshot, token, isPlaying = true, async = true)
        nowMs = 300L
        store.setIncognito(true)
        nowMs = 2_000L
        runPendingWrites()
        nowMs = 5_000L
        store.savePlayback(snapshot.copy(positionMs = 5_000L), token, isPlaying = false)
        val saved = openStore().data.value
        assertEquals(300L, saved.listeningTimeMs)
        assertEquals(snapshot, saved.snapshot)
    }

    @Test fun `a newer synchronous checkpoint retains its position and event time`() {
        val store = openStore()
        val token = store.beginPlayback()
        val last = snapshot.copy(positionMs = 375L)
        store.savePlayback(snapshot, token, isPlaying = true, async = true)
        nowMs = 375L
        store.savePlayback(last, token, isPlaying = false)
        nowMs = 3_000L
        runPendingWrites()
        val saved = openStore().data.value
        assertEquals(last, saved.snapshot)
        assertEquals(375L, saved.listeningTimeMs)
    }

    @Test fun `delayed asynchronous checkpoints count only time between player events`() {
        val store = openStore()
        val token = store.beginPlayback()
        store.savePlayback(snapshot, token, isPlaying = true, async = true)
        nowMs = 750L
        store.savePlayback(snapshot.copy(positionMs = 750L), token, isPlaying = false, async = true)
        nowMs = 8_000L
        runPendingWrites()
        assertEquals(750L, openStore().data.value.listeningTimeMs)
    }

    @Test fun `seeks speed changes and repeated checkpoints count only real playing time`() {
        val store = openStore()
        val token = store.beginPlayback()
        val skipped = snapshot.copy(positionMs = 90_000L, speed = 2f)
        store.savePlayback(snapshot, token, isPlaying = true)
        nowMs = 1_250L
        store.savePlayback(skipped, token, isPlaying = true)
        store.savePlayback(skipped, token, isPlaying = true)
        assertEquals(1_250L, store.data.value.listeningTimeMs)

        nowMs = 2_000L
        store.savePlayback(snapshot, token, isPlaying = false)
        nowMs = 10_000L
        store.savePlayback(snapshot, token, isPlaying = false)
        assertEquals(2_000L, store.data.value.listeningTimeMs)

        store.savePlayback(snapshot, token, isPlaying = true)
        nowMs = 10_500L
        store.savePlayback(null, null, isPlaying = false)
        assertEquals(2_500L, store.data.value.listeningTimeMs)
        assertEquals(mapOf("2026-03-31" to 1_000L, "2026-04-01" to 1_500L), openStore().data.value.dailyListeningMs)
    }

    @Test fun `reselection and URL refresh retain the last fraction of each eligible queue`() {
        val store = openStore()
        val first = store.beginPlayback()
        store.savePlayback(snapshot, first, isPlaying = true)
        nowMs = 375L
        val second = store.beginPlayback()
        nowMs = 1_000L
        store.savePlayback(snapshot, second, isPlaying = true)
        nowMs = 1_250L
        val refreshed = requireNotNull(store.continuePlayback(second))
        nowMs = 2_000L
        store.savePlayback(snapshot, refreshed, isPlaying = true)
        nowMs = 2_750L
        store.savePlayback(snapshot, refreshed, isPlaying = false)
        assertEquals(1_375L, store.data.value.listeningTimeMs)
    }

    @Test fun `entering incognito stops the clock until a new normal queue starts`() {
        val store = openStore()
        val normal = store.beginPlayback()
        store.savePlayback(snapshot, normal, isPlaying = true)
        nowMs = 900L
        store.setIncognito(true)
        nowMs = 2_000L
        store.savePlayback(snapshot, normal, isPlaying = true)
        val privateQueue = store.beginPlayback()
        store.savePlayback(snapshot, privateQueue, isPlaying = true)
        nowMs = 5_000L
        store.setIncognito(false)
        store.savePlayback(snapshot, privateQueue, isPlaying = true)
        nowMs = 8_000L
        store.savePlayback(snapshot, privateQueue, isPlaying = false)
        assertEquals(900L, store.data.value.listeningTimeMs)

        val next = store.beginPlayback()
        store.savePlayback(snapshot, next, isPlaying = true)
        nowMs = 8_300L
        store.savePlayback(snapshot, next, isPlaying = false)
        assertEquals(1_200L, store.data.value.listeningTimeMs)
        assertEquals(mapOf("2026-03-31" to 900L, "2026-04-01" to 300L), store.data.value.dailyListeningMs)
        assertEquals(mapOf(snapshot.work.ref.key to 900L), store.data.value.listeningWorkIndex.byDay["2026-03-31"])
    }

    @Test fun `clearing history removes saved and pending time and revokes the active queue`() {
        val store = openStore()
        store.toggleFavorite(snapshot.work)
        val token = store.beginPlayback()
        store.savePlayback(snapshot, token, isPlaying = true)
        nowMs = 2_000L
        store.savePlayback(snapshot, token, isPlaying = true)
        nowMs = 3_000L
        store.clearHistory()
        nowMs = 5_000L
        store.savePlayback(snapshot, token, isPlaying = false)
        val cleared = openStore().data.value
        assertEquals(0L, cleared.listeningTimeMs)
        assertTrue(cleared.dailyListeningMs.isEmpty())
        assertEquals(ListeningWorkIndex(), cleared.listeningWorkIndex)
        assertEquals(emptyList<WorkSummary>(), cleared.recent)
        assertNull(cleared.snapshot)
        assertEquals(listOf(snapshot.work), cleared.favorites)
    }

    @Test fun `old data starts at zero and a restarted store resumes from the persisted total`() {
        File(temporary.root, "personal-data.json").writeText(
            """{"version":1,"recent":[{"ref":{"source":"ASMR_ONE","id":"123"},"title":"Album"}]}""",
        )
        val original = openStore()
        assertEquals(0L, original.data.value.listeningTimeMs)
        assertEquals(listOf(snapshot.work), original.data.value.recent)
        val first = original.beginPlayback()
        original.savePlayback(snapshot, first, isPlaying = true)
        nowMs = 1_700L
        original.savePlayback(snapshot, first, isPlaying = true)

        nowMs = 100_000L
        val restarted = openStore()
        val next = restarted.beginPlayback()
        restarted.savePlayback(snapshot, next, isPlaying = true)
        nowMs = 100_300L
        restarted.savePlayback(snapshot, next, isPlaying = false)
        assertEquals(2_000L, restarted.data.value.listeningTimeMs)
    }

    @Test fun `upgrading preserves undated listening time without assigning it to the current day`() {
        File(temporary.root, "personal-data.json").writeText("""{"listeningTimeMs":12000}""")
        val store = openStore()
        assertTrue(store.data.value.dailyListeningMs.isEmpty())
        val token = store.beginPlayback()
        store.savePlayback(snapshot, token, isPlaying = true)
        nowMs = 2_500L
        store.savePlayback(snapshot, token, isPlaying = false)
        val persisted = openStore().data.value
        assertEquals(14_500L, persisted.listeningTimeMs)
        assertEquals(mapOf("2026-03-31" to 1_000L, "2026-04-01" to 1_500L), persisted.dailyListeningMs)
    }

    @Test fun `the spring daylight saving day contains only 23 elapsed hours`() {
        zone = ZoneId.of("America/New_York")
        wallStartMs = Instant.parse("2026-03-08T04:00:00Z").toEpochMilli()
        val store = openStore()
        val token = store.beginPlayback()
        store.savePlayback(snapshot, token, isPlaying = true)
        val hourMs = Duration.ofHours(1).toMillis()
        nowMs = 25 * hourMs
        store.savePlayback(snapshot, token, isPlaying = false)
        assertEquals(
            mapOf("2026-03-07" to hourMs, "2026-03-08" to 23 * hourMs, "2026-03-09" to hourMs),
            store.data.value.dailyListeningMs,
        )
    }

    @Test fun `the date index merges repeat plays and distinguishes the same id on different sources`() {
        val store = openStore()
        val first = snapshot.work
        val second = first.copy(ref = WorkRef(SourceId.ASMR18, first.ref.id), title = "Another album")
        store.savePlayback(snapshot, store.beginPlayback(), isPlaying = true)
        nowMs = 1_500L
        val secondToken = store.beginPlayback()
        store.savePlayback(snapshot.copy(work = second), secondToken, isPlaying = true)
        nowMs = 4_000L
        store.savePlayback(snapshot.copy(work = second), secondToken, isPlaying = false)
        nowMs = 4_500L
        store.savePlayback(snapshot, store.beginPlayback(), isPlaying = true)
        nowMs = 5_000L
        store.savePlayback(null, null, isPlaying = false)

        val indexed = openStore().data.value.listeningWorkIndex
        assertEquals(mapOf(first.ref.key to first, second.ref.key to second), indexed.works)
        assertEquals(mapOf(first.ref.key to 1_000L), indexed.byDay.getValue("2026-03-31"))
        assertEquals(mapOf(first.ref.key to 1_000L, second.ref.key to 2_500L), indexed.byDay.getValue("2026-04-01"))
    }

    @Test fun `legacy daily totals retain their date without inventing works`() {
        File(temporary.root, "personal-data.json").writeText(
            """{"listeningTimeMs":5000,"dailyListeningMs":{"2026-03-31":5000}}""",
        )
        val store = openStore()
        val token = store.beginPlayback()
        store.savePlayback(snapshot, token, isPlaying = true)
        nowMs = 500L
        store.savePlayback(snapshot, token, isPlaying = false)
        val saved = openStore().data.value
        assertEquals(5_500L, saved.dailyListeningMs.getValue("2026-03-31"))
        assertEquals(mapOf(snapshot.work.ref.key to 500L), saved.listeningWorkIndex.byDay.getValue("2026-03-31"))
    }

    @Test fun `a failed checkpoint saves its elapsed time exactly once when storage recovers`() {
        val store = openStore()
        val token = store.beginPlayback()
        store.savePlayback(snapshot, token, isPlaying = true)

        val blockedWrite = temporary.newFolder("playback-data.json.new")
        nowMs = 1_000L
        store.savePlayback(snapshot, token, isPlaying = false)
        assertEquals(0L, store.data.value.listeningTimeMs)

        assertTrue(blockedWrite.delete())
        nowMs = 2_000L
        store.savePlayback(snapshot, token, isPlaying = true)
        nowMs = 2_400L
        store.savePlayback(snapshot, token, isPlaying = false)
        assertEquals(1_400L, openStore().data.value.listeningTimeMs)
        assertEquals(mapOf("2026-03-31" to 1_000L, "2026-04-01" to 400L), openStore().data.value.dailyListeningMs)
        val byDay = openStore().data.value.listeningWorkIndex.byDay
        assertEquals(mapOf(snapshot.work.ref.key to 1_000L), byDay.getValue("2026-03-31"))
        assertEquals(mapOf(snapshot.work.ref.key to 400L), byDay.getValue("2026-04-01"))
    }
}
