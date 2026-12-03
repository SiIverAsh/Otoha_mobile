@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package io.github.otoha.mobile

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

internal enum class SleepOption(val minutes: Int = 0) {
    OFF,
    MINUTES_15(15),
    MINUTES_30(30),
    MINUTES_60(60),
    TRACK_END,
    WORK_END,
}

internal sealed class SleepTimer(val option: SleepOption) {
    data object Off : SleepTimer(SleepOption.OFF)
    data class Countdown(val duration: SleepOption, val deadlineMs: Long) : SleepTimer(duration)
    data class AfterTrack(val mediaId: String) : SleepTimer(SleepOption.TRACK_END)
    data class AfterWork(val workKey: String) : SleepTimer(SleepOption.WORK_END)
}

internal fun MediaItem.sleepWorkKey(): String? = mediaMetadata.extras?.getString(MediaExtras.WORK_KEY)

/** Applies the one-shot sleep timer on the player looper, including during background playback. */
internal class PlaybackSleepController(
    private val player: ExoPlayer,
    private val store: AppStore,
) : Player.Listener, AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    init {
        player.addListener(this)
        scope.launch { store.sleepTimer.collect { updateEndPolicy(it) } }
    }

    /** Checks the elapsed-realtime timer on the service's checkpoint tick. */
    fun checkCountdown(nowMs: Long) {
        val timer = store.sleepTimer.value as? SleepTimer.Countdown ?: return
        if (nowMs >= timer.deadlineMs && store.clearSleepTimer(timer)) player.pause()
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        updateEndPolicy(store.sleepTimer.value)
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (reason != Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) return
        val timer = store.sleepTimer.value as? SleepTimer.AfterTrack ?: return
        if (player.currentMediaItem?.mediaId == timer.mediaId) store.clearSleepTimer(timer)
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        // Otoha queues only the tracks of one work and its selected version.
        if (playbackState != Player.STATE_ENDED) return
        val timer = store.sleepTimer.value as? SleepTimer.AfterWork ?: return
        if (player.currentMediaItem?.sleepWorkKey() == timer.workKey && store.clearSleepTimer(timer)) {
            player.pause()
        }
    }

    private fun updateEndPolicy(timer: SleepTimer) {
        val item = player.currentMediaItem
        val matches = when (timer) {
            is SleepTimer.AfterTrack -> item?.mediaId == timer.mediaId
            is SleepTimer.AfterWork -> item?.sleepWorkKey() == timer.workKey
            is SleepTimer.Countdown, SleepTimer.Off -> true
        }
        // Media3 pauses at the boundary before it can start playing the next item.
        val pauseAtTrackEnd = matches && timer is SleepTimer.AfterTrack
        if (player.pauseAtEndOfMediaItems != pauseAtTrackEnd) {
            player.pauseAtEndOfMediaItems = pauseAtTrackEnd
        }
        if (!matches) store.clearSleepTimer(timer)
    }

    override fun close() {
        scope.cancel()
        player.removeListener(this)
    }
}
