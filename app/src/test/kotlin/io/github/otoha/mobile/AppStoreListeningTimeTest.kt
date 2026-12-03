package io.github.otoha.mobile

import android.content.ContextWrapper
import io.github.otoha.core.AudioTrack
import io.github.otoha.core.PlaybackSnapshot
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkRef
import io.github.otoha.core.WorkSummary
import java.io.File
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
        return AppStore(context, elapsedRealtime = { nowMs })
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

    @Test fun `a failed checkpoint saves its elapsed time exactly once when storage recovers`() {
        val store = openStore()
        val token = store.beginPlayback()
        store.savePlayback(snapshot, token, isPlaying = true)

        val blockedWrite = temporary.newFolder("personal-data.json.new")
        nowMs = 1_000L
        store.savePlayback(snapshot, token, isPlaying = false)
        assertEquals(0L, store.data.value.listeningTimeMs)

        assertTrue(blockedWrite.delete())
        nowMs = 2_000L
        store.savePlayback(snapshot, token, isPlaying = true)
        nowMs = 2_400L
        store.savePlayback(snapshot, token, isPlaying = false)
        assertEquals(1_400L, openStore().data.value.listeningTimeMs)
    }
}
