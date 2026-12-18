@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package io.github.otoha.mobile

import android.os.Looper
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import io.github.otoha.core.AudioTrack
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkRef
import io.github.otoha.core.WorkSummary
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlaybackSleepControllerTest {
    private val work = WorkSummary(WorkRef(SourceId.ASMR_ONE, "123"), "Album")
    private val tracks = listOf(
        AudioTrack("first", "First", "https://media.test/first.mp3"),
        AudioTrack("second", "Second", "https://media.test/second.mp3"),
    )
    private val main = shadowOf(Looper.getMainLooper())
    private lateinit var player: ExoPlayer
    private lateinit var store: AppStore
    private lateinit var controller: PlaybackSleepController

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        player = ExoPlayer.Builder(context).build()
        store = AppStore(context)
        // Keep the real playlist and play intent without preparing network audio.
        player.setMediaItems(playbackMediaItems(work, tracks, "queue"))
        player.play()
        controller = PlaybackSleepController(player, store)
        main.idle()
    }

    @After
    fun tearDown() {
        controller.close()
        player.release()
    }

    @Test
    fun trackTimerConsumesOnlyTheNativeEndPauseAndKeepsTheQueue() {
        val timer = SleepTimer.AfterTrack(checkNotNull(player.currentMediaItem).mediaId)
        select(timer)
        assertTrue(player.pauseAtEndOfMediaItems)

        player.pause()
        main.idle()
        assertEquals(timer, store.sleepTimer.value)
        assertTrue(player.pauseAtEndOfMediaItems)

        controller.onPlayWhenReadyChanged(false, Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM)
        main.idle()

        assertEquals(SleepTimer.Off, store.sleepTimer.value)
        assertFalse(player.pauseAtEndOfMediaItems)
        assertFalse(player.playWhenReady)
        assertEquals(0, player.currentMediaItemIndex)
        assertEquals(tracks.size, player.mediaItemCount)
    }

    @Test
    fun switchingTracksCancelsThePreviousTracksTimer() {
        select(SleepTimer.AfterTrack(checkNotNull(player.currentMediaItem).mediaId))

        player.seekToNextMediaItem()
        main.idle()

        assertEquals(1, player.currentMediaItemIndex)
        assertEquals(SleepTimer.Off, store.sleepTimer.value)
        assertFalse(player.pauseAtEndOfMediaItems)
        assertTrue(player.playWhenReady)
    }

    @Test
    fun refreshingTheSameTrackKeepsItsTimer() {
        val timer = SleepTimer.AfterTrack(checkNotNull(player.currentMediaItem).mediaId)
        select(timer)
        val refreshed = tracks.map { track -> track.copy(url = "${track.url}?refreshed=1") }

        player.setMediaItems(playbackMediaItems(work, refreshed, "new-token"), 0, 2_000)
        main.idle()

        assertEquals(timer, store.sleepTimer.value)
        assertTrue(player.pauseAtEndOfMediaItems)
        assertTrue(player.playWhenReady)
    }

    @Test
    fun workTimerStaysArmedAcrossTracksAndClearsAtQueueEnd() {
        val timer = SleepTimer.AfterWork(work.ref.key)
        select(timer)
        assertFalse(player.pauseAtEndOfMediaItems)

        player.seekToNextMediaItem()
        main.idle()
        assertEquals(timer, store.sleepTimer.value)
        assertTrue(player.playWhenReady)

        controller.onPlaybackStateChanged(Player.STATE_ENDED)
        main.idle()

        assertEquals(SleepTimer.Off, store.sleepTimer.value)
        assertFalse(player.playWhenReady)
        assertEquals(1, player.currentMediaItemIndex)
        assertEquals(tracks.size, player.mediaItemCount)
    }

    @Test
    fun switchingWorksCancelsThePreviousWorksTimer() {
        select(SleepTimer.AfterWork(work.ref.key))
        val otherWork = work.copy(ref = WorkRef(SourceId.ASMR18, work.ref.id))

        player.setMediaItems(playbackMediaItems(otherWork, tracks, "other-queue"))
        main.idle()

        assertEquals(SleepTimer.Off, store.sleepTimer.value)
        assertFalse(player.pauseAtEndOfMediaItems)
        assertTrue(player.playWhenReady)
    }

    @Test
    fun countdownReplacesTheTrackTimerAndPausesOnlyAtItsDeadline() {
        select(SleepTimer.AfterTrack(checkNotNull(player.currentMediaItem).mediaId))
        val timer = SleepTimer.Countdown(SleepOption.MINUTES_15, deadlineMs = 60_000)
        select(timer)
        assertFalse(player.pauseAtEndOfMediaItems)

        controller.checkCountdown(nowMs = timer.deadlineMs - 1)
        assertEquals(timer, store.sleepTimer.value)
        assertTrue(player.playWhenReady)

        controller.checkCountdown(nowMs = timer.deadlineMs)
        main.idle()

        assertEquals(SleepTimer.Off, store.sleepTimer.value)
        assertFalse(player.playWhenReady)
    }

    @Test
    fun turningOffTheTimerDisarmsTheTrackEndPause() {
        select(SleepTimer.AfterTrack(checkNotNull(player.currentMediaItem).mediaId))
        select(SleepTimer.Off)

        assertFalse(player.pauseAtEndOfMediaItems)
        assertTrue(player.playWhenReady)
    }

    @Test
    fun repeatModeUpdatesExoPlayerAndYieldsToEndTimers() {
        store.setRepeatMode(PlaybackRepeatMode.ALL)
        main.idle()
        assertEquals(Player.REPEAT_MODE_ALL, player.repeatMode)

        select(SleepTimer.AfterWork(work.ref.key))
        assertEquals(Player.REPEAT_MODE_OFF, player.repeatMode)

        select(SleepTimer.Off)
        assertEquals(Player.REPEAT_MODE_ALL, player.repeatMode)

        store.setRepeatMode(PlaybackRepeatMode.ONE)
        main.idle()
        assertEquals(Player.REPEAT_MODE_ONE, player.repeatMode)
    }

    private fun select(timer: SleepTimer) {
        store.setSleepTimer(timer)
        main.idle()
    }
}
