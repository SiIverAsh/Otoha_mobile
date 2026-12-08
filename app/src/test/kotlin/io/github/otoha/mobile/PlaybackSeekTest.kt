@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package io.github.otoha.mobile

import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlaybackSeekTest {
    private val player = SeekPlayer(ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build())

    private class SeekPlayer(player: ExoPlayer) : ForwardingPlayer(player) {
        var durationMs = C.TIME_UNSET
        var canSeek = true
        var unavailableCommand: Int? = null
        var prepareCalls = 0
        var reportedPlaybackState = Player.STATE_IDLE

        override fun getDuration(): Long = durationMs
        override fun getPlaybackState(): Int = reportedPlaybackState

        override fun isCommandAvailable(command: Int): Boolean = when (command) {
            unavailableCommand -> false
            Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM -> canSeek
            else -> super.isCommandAvailable(command)
        }

        override fun prepare() {
            // Observe the idle-to-play request without opening a network source.
            prepareCalls++
        }
    }

    @Before fun setUp() {
        // Leave the player unprepared so the queue and seeks need no network.
        player.setMediaItems(
            listOf(
                MediaItem.fromUri("https://media.test/previous.mp3"),
                MediaItem.fromUri("https://media.test/current.mp3"),
                MediaItem.fromUri("https://media.test/next.mp3"),
            ),
            1,
            6_000,
        )
    }

    @After fun tearDown() {
        player.release()
    }

    @Test fun repeatedSeeksUseTheLatestPausedPosition() {
        player.durationMs = 30_000

        player.seekBy(5_000)
        player.seekBy(5_000)

        assertEquals(16_000L, player.currentPosition)

        player.seekBy(-5_000)
        player.seekBy(-5_000)

        assertEquals(6_000L, player.currentPosition)
        assertFalse(player.playWhenReady)
    }

    @Test fun seekingClampsAtBothEndsOfTheCurrentTrack() {
        player.durationMs = 10_000

        player.seekBy(5_000)

        assertEquals(10_000L, player.currentPosition)
        assertEquals(1, player.currentMediaItemIndex)

        player.seekTo(2_000)
        player.seekBy(-5_000)

        assertEquals(0L, player.currentPosition)
        assertEquals(1, player.currentMediaItemIndex)
    }

    @Test fun seekingForwardUsesTheOffsetWithAnUnknownDuration() {
        player.seekBy(5_000)

        assertEquals(11_000L, player.currentPosition)
    }

    @Test fun seekingKeepsThePositionWhenTheCommandIsUnavailable() {
        player.canSeek = false

        player.seekBy(5_000)

        assertEquals(6_000L, player.currentPosition)
    }

    @Test fun selectingASubtitleStartsThePausedTrackAtItsExactTimestamp() {
        player.playFromSubtitle(2_375L)

        assertEquals(1, player.currentMediaItemIndex)
        assertEquals(2_375L, player.currentPosition)
        assertEquals(1, player.prepareCalls)
        assertTrue(player.playWhenReady)
    }

    @Test fun selectingASubtitleDuringPlaybackSeeksWithoutPausing() {
        player.reportedPlaybackState = Player.STATE_READY
        player.play()
        player.unavailableCommand = Player.COMMAND_PLAY_PAUSE

        player.playFromSubtitle(9_125L)

        assertEquals(9_125L, player.currentPosition)
        assertEquals(0, player.prepareCalls)
        assertTrue(player.playWhenReady)
    }

    @Test fun subtitlePlaybackLeavesThePlayerUntouchedWhenARequiredCommandIsUnavailable() {
        val requiredCommands = listOf(
            Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, Player.COMMAND_PLAY_PAUSE, Player.COMMAND_PREPARE,
        )
        for (command in requiredCommands) {
            player.unavailableCommand = command
            player.playFromSubtitle(2_375L)

            assertEquals(6_000L, player.currentPosition)
            assertEquals(0, player.prepareCalls)
            assertFalse(player.playWhenReady)
        }
    }
}
