package io.github.otoha.mobile

import android.content.ContextWrapper
import io.github.otoha.core.AudioTrack
import io.github.otoha.core.FacetKind
import io.github.otoha.core.FacetValue
import io.github.otoha.core.PlaybackSnapshot
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkRef
import io.github.otoha.core.WorkSummary
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class AppStoreOptimizationTest {
    @get:Rule val temporary = TemporaryFolder()
    private var nowMs = 1_000L

    private fun context() = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
        override fun getFilesDir(): File = temporary.root
    }

    @Test
    fun personalFileOmitsPlaybackPayloadAndMigratesLegacyDataBeforeStripping() {
        val work = WorkSummary(
            ref = WorkRef(SourceId.ASMR_ONE, "123456"),
            title = "Test Work",
            tags = listOf("耳かき"),
            facets = listOf(
                FacetValue(SourceId.ASMR_ONE, FacetKind.ACTOR, "1", "CV"),
                FacetValue(SourceId.ASMR_ONE, FacetKind.TAG, "2", "耳かき"),
            ),
        )
        val snapshot = PlaybackSnapshot(work, listOf(AudioTrack("t1", "Track 1", "https://media.test/1.mp3")), 0, 5_000L)
        val legacy = PersonalData(
            favorites = listOf(work),
            recent = listOf(work),
            snapshot = snapshot,
            listeningTimeMs = 12_000L,
            dailyListeningMs = mapOf("2026-12-18" to 12_000L),
        )
        val personalFile = File(temporary.root, "personal-data.json")
        personalFile.writeText(appJson.encodeToString(legacy))

        val store = AppStore(context())
        store.setRepeatMode(PlaybackRepeatMode.ALL)

        val rawPersonal = personalFile.readText()
        assertFalse(rawPersonal.contains("listeningTimeMs"))
        assertFalse(rawPersonal.contains("dailyListeningMs"))
        assertFalse(rawPersonal.contains("workProgress"))
        assertTrue(File(temporary.root, "playback-data.json").exists())

        val reloaded = AppStore(context()).data.value
        assertEquals(PlaybackRepeatMode.ALL, reloaded.repeatMode)
        assertEquals(12_000L, reloaded.listeningTimeMs)
        assertEquals(snapshot, reloaded.snapshot)
        assertEquals(listOf(work), reloaded.favorites)
    }

    @Test
    fun corruptStoreFileIsBackedUpInsteadOfSilentlyDestroyed() {
        val personalFile = File(temporary.root, "personal-data.json")
        personalFile.writeText("{not-valid-json")

        val store = AppStore(context(), currentTimeMillis = { 987_654L })
        assertTrue(store.consumeCorruptionNotice())
        assertFalse(store.consumeCorruptionNotice())
        assertTrue(File(temporary.root, "personal-data.json.corrupt-987654").exists())
        assertEquals(PersonalData(), store.data.value)
    }

    @Test
    fun asyncPersonalWriterCoalescesAndFlushesLatestState() {
        val executor = Executors.newSingleThreadExecutor()
        try {
            val store = AppStore(context(), personalWriteExecutor = executor, asyncLifecycleCheckpoints = true)
            val w1 = WorkSummary(WorkRef(SourceId.ASMR_ONE, "1"), "One")
            val w2 = WorkSummary(WorkRef(SourceId.ASMR_ONE, "2"), "Two")
            store.toggleFavorite(w1)
            store.toggleFavorite(w2)
            store.setThemeMode(ThemeMode.DARK)
            executor.shutdown()
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS))

            val reloaded = AppStore(context()).data.value
            assertEquals(listOf(w2, w1), reloaded.favorites)
            assertEquals(ThemeMode.DARK, reloaded.themeMode)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun tracksPerWorkProgressWithCapAndRespectsIncognitoAndSearchHistory() {
        val store = AppStore(context(), currentTimeMillis = { nowMs })
        val token = store.beginPlayback()
        for (i in 1..(MAX_WORK_PROGRESS + 5)) {
            nowMs = i * 1_000L
            val work = WorkSummary(WorkRef(SourceId.ASMR_ONE, "$i"), "Work $i")
            val track = AudioTrack("t$i", "Track $i", "https://media.test/$i.mp3", durationMs = 60_000L)
            store.savePlayback(PlaybackSnapshot(work, listOf(track), 0, positionMs = 15_000L, speed = 1.25f), token, isPlaying = false)
        }

        val progress = store.data.value.workProgress
        assertEquals(MAX_WORK_PROGRESS, progress.size)
        assertNull(progress["ASMR_ONE:1"])
        assertEquals(15_000L, progress.getValue("ASMR_ONE:${MAX_WORK_PROGRESS + 5}").positionMs)

        store.recordSearchQuery("  asmr ")
        store.recordSearchQuery("ASMR")
        store.recordSearchQuery("雨声")
        assertEquals(listOf("雨声", "ASMR"), store.data.value.searchHistory)

        store.setIncognito(true)
        store.recordSearchQuery("secret")
        assertEquals(listOf("雨声", "ASMR"), store.data.value.searchHistory)

        store.removeSearchQuery("ASMR")
        assertEquals(listOf("雨声"), store.data.value.searchHistory)

        store.clearHistory()
        assertTrue(store.data.value.workProgress.isEmpty())
        assertTrue(store.data.value.searchHistory.isEmpty())
    }

    @Test
    fun listeningIndexStripsTagsAndEditionsWhileBackupRoundTrips() {
        val store = AppStore(context(), elapsedRealtime = { nowMs }, currentTimeMillis = { nowMs })
        val work = WorkSummary(
            ref = WorkRef(SourceId.ASMR_ONE, "100"),
            title = "Slimmed",
            circle = "CircleA",
            actors = listOf("ActorA"),
            tags = listOf("Tag1", "Tag2"),
            facets = listOf(
                FacetValue(SourceId.ASMR_ONE, FacetKind.CIRCLE, "c1", "CircleA"),
                FacetValue(SourceId.ASMR_ONE, FacetKind.TAG, "t1", "Tag1"),
            ),
        )
        val token = store.beginPlayback()
        store.savePlayback(PlaybackSnapshot(work, listOf(AudioTrack("1", "Track", "https://media.test/1.mp3")), 0, 0L), token, isPlaying = true)
        nowMs = 5_000L
        store.savePlayback(null, null, isPlaying = false)

        val indexedWork = store.data.value.listeningWorkIndex.works.getValue(work.ref.key)
        assertTrue(indexedWork.tags.isEmpty())
        assertEquals(listOf("CircleA"), indexedWork.facets.map { it.name })

        store.setSubtitleOverlayPosition(SubtitleOverlayPosition(0.4f, 0.25f))
        val encoded = PersonalDataBackupCodec.encode(store.data.value, nowMs = 10_000L)
        val decoded = PersonalDataBackupCodec.decode(encoded)
        val targetStore = AppStore(context())
        targetStore.importPersonalData(decoded)
        assertEquals(SubtitleOverlayPosition(0.4f, 0.25f), AppStore(context()).data.value.subtitleOverlayPosition)
    }
}
