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

        override fun getDuration(): Long = durationMs

        override fun isCommandAvailable(command: Int): Boolean =
            if (command == Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM) canSeek else super.isCommandAvailable(command)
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
}
