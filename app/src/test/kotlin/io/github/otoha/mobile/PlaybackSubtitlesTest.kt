@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package io.github.otoha.mobile

import android.os.Looper
import androidx.media3.common.ForwardingPlayer
import androidx.media3.exoplayer.ExoPlayer
import io.github.otoha.core.AudioTrack
import io.github.otoha.core.SourceException
import io.github.otoha.core.SourceId
import io.github.otoha.core.Subtitle
import io.github.otoha.core.SubtitleCue
import io.github.otoha.core.WorkRef
import io.github.otoha.core.WorkSummary
import java.net.SocketTimeoutException
import java.time.Duration
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlaybackSubtitlesTest {
    private val main = shadowOf(Looper.getMainLooper())
    private val work = WorkSummary(WorkRef(SourceId.ASMR_ONE, "123"), "Album")
    private val track = AudioTrack("one", "One", "https://media.test/a.mp3",
        subtitle = Subtitle("https://media.test/a.vtt", "vtt"))
    private val second = track.copy(id = "two", subtitle = Subtitle("https://media.test/b.vtt", "vtt"))
    private val engine = ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build()
    private val player = object : ForwardingPlayer(engine) {
        var positionMs = 0L
        override fun getCurrentPosition(): Long = positionMs
        override fun isPlaying(): Boolean = playWhenReady
    }

    @After fun releasePlayer() = player.release()

    @Test fun overlayFollowsCueBoundariesAndPlaybackWithoutAnActivity() {
        val subtitles = PlaybackSubtitles { _, _ ->
            listOf(SubtitleCue(100, 500, "Voice"), SubtitleCue(200, 400, "翻译"))
        }
        player.setMediaItems(playbackMediaItems(work, listOf(track), null))
        player.play()
        player.positionMs = 100
        subtitles.attach(player).use {
            main.idle()
            assertEquals("Voice", subtitles.state.value.overlayText)
            player.positionMs = 200
            main.idleFor(Duration.ofMillis(100))
            assertEquals("Voice\n翻译", subtitles.state.value.overlayText)
            player.positionMs = 500
            main.idleFor(Duration.ofMillis(200))
            assertEquals("", subtitles.state.value.overlayText)
            player.positionMs = 220
            player.seekTo(220)
            main.idle()
            assertEquals("Voice\n翻译", subtitles.state.value.overlayText)
            player.pause()
            main.idle()
            assertEquals("", subtitles.state.value.overlayText)
            assertEquals("Voice\n翻译", subtitles.state.value.text)
        }
        assertEquals(PlaybackSubtitleFrame(), subtitles.state.value)
    }

    @Test fun transientSubtitleFailureRetriesWithoutChangingTracks() {
        var attempts = 0
        val cues = listOf(SubtitleCue(0, 10_000, "Restored"))
        val subtitles = PlaybackSubtitles { _, _ ->
            attempts++
            if (attempts == 1) throw SocketTimeoutException()
            cues
        }
        player.setMediaItems(playbackMediaItems(work, listOf(track), null))
        subtitles.attach(player).use {
            main.idle()
            assertEquals(1, attempts)
            main.idleFor(Duration.ofSeconds(1))
            assertEquals(2, attempts)
            assertEquals(cues, subtitles.state.value.cues)
        }
    }

    @Test fun reconnectRestoresAnExhaustedSubtitleButNeverRepeatsSuccessfulOrPermanentReads() {
        var attempts = 0
        val cues = listOf(SubtitleCue(0, 10_000, "Restored"))
        val subtitles = PlaybackSubtitles { subtitle, _ ->
            attempts++
            if (subtitle == second.subtitle) throw SourceException("Missing", 404)
            if (attempts <= 3) throw SocketTimeoutException()
            cues
        }
        player.setMediaItems(playbackMediaItems(work, listOf(track, second), null))
        subtitles.attach(player).use { session ->
            main.idleFor(Duration.ofSeconds(5))
            assertEquals(3, attempts)
            assertEquals("字幕暂不可用", subtitles.state.value.error)
            session.onNetworkChanged(available = false)
            session.onNetworkChanged(available = true)
            main.idle()
            assertEquals(cues, subtitles.state.value.cues)
            session.onNetworkChanged(available = true)
            assertEquals(4, attempts)

            session.onNetworkChanged(available = false)
            player.seekToNextMediaItem()
            main.idleFor(Duration.ofSeconds(5))
            assertEquals(4, attempts)
            session.onNetworkChanged(available = true)
            main.idleFor(Duration.ofSeconds(5))
            session.onNetworkChanged(available = true)
            main.idle()
            assertEquals(5, attempts)
            assertEquals("字幕暂不可用", subtitles.state.value.error)
        }
    }

    @Test fun replacingTrackWhileLoadingDiscardsTheOldTranscript() {
        val firstDownload = CompletableDeferred<List<SubtitleCue>>()
        var downloads = 0
        val nextCues = listOf(SubtitleCue(0, 10_000, "Next"))
        val subtitles = PlaybackSubtitles { subtitle, _ ->
            downloads++
            if (subtitle == track.subtitle) firstDownload.await() else nextCues
        }
        player.setMediaItems(playbackMediaItems(work, listOf(track, second), null))
        subtitles.attach(player).use {
            main.idle()
            assertTrue(subtitles.state.value.loading)
            player.seekToNextMediaItem()
            main.idle()
            firstDownload.complete(listOf(SubtitleCue(0, 10_000, "Old")))
            main.idle()
            assertEquals(nextCues, subtitles.state.value.cues)
            player.seekTo(1_000)
            main.idle()
            assertEquals(2, downloads)
            player.clearMediaItems()
            main.idle()
            assertEquals(PlaybackSubtitleFrame(), subtitles.state.value)
        }
    }
}
