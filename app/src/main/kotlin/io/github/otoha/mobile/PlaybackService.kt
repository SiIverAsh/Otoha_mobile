@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package io.github.otoha.mobile

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import io.github.otoha.core.ContentRating
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkDetail
import io.github.otoha.core.WorkRef
import io.github.otoha.core.requestHeaders
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import okhttp3.OkHttpClient

private const val WORK_EXTRA = "otoha.work"
private const val TRACK_EXTRA = "otoha.track"
private const val SOURCE_EXTRA = "otoha.source"
private const val RECORDING_TOKEN_EXTRA = "otoha.recording-token"
private const val BACK_BUFFER_DURATION_MS = 180_000

/** Every source owns a data-source factory, including HLS playlists, segments and keys. */
private class SourceMediaFactory(service: PlaybackService) : MediaSource.Factory {
    private val http = (service.applicationContext as? OtohaApplication)?.httpClient?.newBuilder()
        ?.connectTimeout(20, TimeUnit.SECONDS)
        ?.readTimeout(30, TimeUnit.SECONDS)
        ?.callTimeout(0, TimeUnit.MILLISECONDS)
        ?.build()
        ?: OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS).build()
    private val delegates = SourceId.entries.associateWith { source ->
        DefaultMediaSourceFactory(DefaultDataSource.Factory(service,
            OkHttpDataSource.Factory(http).setDefaultRequestProperties(source.requestHeaders())))
    }
    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        val source = runCatching { SourceId.valueOf(mediaItem.mediaMetadata.extras?.getString(SOURCE_EXTRA).orEmpty()) }
            .getOrDefault(SourceId.ASMR_ONE)
        return delegates.getValue(source).createMediaSource(mediaItem)
    }
    override fun getSupportedTypes(): IntArray = intArrayOf(C.CONTENT_TYPE_OTHER, C.CONTENT_TYPE_HLS)
    override fun setDrmSessionManagerProvider(provider: DrmSessionManagerProvider): MediaSource.Factory {
        delegates.values.forEach { it.setDrmSessionManagerProvider(provider) }; return this
    }
    override fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy): MediaSource.Factory {
        delegates.values.forEach { it.setLoadErrorHandlingPolicy(policy) }; return this
    }
}

class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private lateinit var recovery: PlaybackRecoveryController
    private lateinit var network: PlaybackNetworkMonitor
    private lateinit var sleepController: PlaybackSleepController
    private lateinit var subtitleBinding: PlaybackSubtitles.Session
    private val subtitleScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val checkpointSnapshot = PlaybackSnapshotCache()
    private val handler = Handler(Looper.getMainLooper())
    private var checkpointScheduled = false
    private val store get() = otohaApplication.store
    private val audioMeter get() = otohaApplication.audioMeter
    private val checkpoint = object : Runnable {
        override fun run() {
            checkpointScheduled = false
            sleepController.checkCountdown(SystemClock.elapsedRealtime())
            val player = session?.player
            if (player?.isPlaying == true) saveCheckpoint(player, async = true)
            updateCheckpointTicker()
        }
    }

    override fun onCreate() {
        super.onCreate()
        val loadControl = DefaultLoadControl.Builder()
            .setBackBuffer(BACK_BUFFER_DURATION_MS, true)
            .build()
        val player = ExoPlayer.Builder(this, MeteredRenderersFactory(this, audioMeter))
            .setMediaSourceFactory(SourceMediaFactory(this))
            .setLoadControl(loadControl)
            .setDeviceVolumeControlEnabled(true)
            .build()
        player.apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(), true)
            setHandleAudioBecomingNoisy(true)
            setWakeMode(C.WAKE_MODE_NETWORK)
            addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) {
                    if (events.containsAny(Player.EVENT_TIMELINE_CHANGED)) checkpointSnapshot.invalidate()
                    if (session == null) return
                    val audible = player.isPlaying && !player.isDeviceMuted && player.deviceVolume > 0
                    audioMeter.setOutputGain(if (audible) player.volume else 0f)
                    val checkpointChanged = events.containsAny(
                        Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION,
                        Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_PLAYBACK_PARAMETERS_CHANGED,
                    )
                    if (checkpointChanged) saveCheckpoint(player, async = true)
                    if (events.containsAny(Player.EVENT_IS_PLAYING_CHANGED)) updateCheckpointTicker()
                }
            })
        }
        val activity = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        session = MediaSession.Builder(this, player).setSessionActivity(activity)
            .setCallback(object : MediaSession.Callback {
                override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
                    return if (controller.packageName == packageName || controller.isTrusted)
                        super.onConnect(session, controller) else MediaSession.ConnectionResult.reject()
                }
                override fun onPlayerInteractionFinished(session: MediaSession, controllerInfo: MediaSession.ControllerInfo,
                    playerCommands: Player.Commands) {
                    // ExoPlayer can retain playWhenReady and the network error after an explicit stop.
                    if (playerCommands.contains(Player.COMMAND_STOP) && player.playbackState == Player.STATE_IDLE) player.pause()
                }
            }).build()
        sleepController = PlaybackSleepController(player, store)
        val subtitles = otohaApplication.subtitles
        subtitleBinding = subtitles.attach(player)
        subtitleScope.launch {
            store.data.map { it.subtitleOverlayMode }.distinctUntilChanged().collectLatest { mode ->
                if (mode == SubtitleOverlayMode.SYSTEM) {
                    SystemSubtitleOverlay(
                        context = this@PlaybackService,
                        onDisable = { store.setSubtitleOverlayMode(SubtitleOverlayMode.OFF) },
                        initialPosition = store.data.value.subtitleOverlayPosition,
                        onPositionChanged = store::setSubtitleOverlayPosition,
                    ).use { overlay ->
                        subtitles.state.map { it.overlayText }.distinctUntilChanged().collect(overlay::show)
                    }
                }
            }
        }
        recovery = PlaybackRecoveryController(player,
            refreshDetail = ::refreshDetail,
            isVisible = { work -> store.data.value.showRestricted || work.rating == ContentRating.GENERAL },
            onStatus = { status -> session?.setSessionExtras(Bundle().apply { putString(MediaExtras.RECOVERY, status.name) }) })
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) = recovery.evaluate()
        })
        network = PlaybackNetworkMonitor(this, ::onNetworkChanged)
        network.start { onNetworkChanged(online = true) }
        subtitleScope.launch {
            store.sleepTimer.collect { updateCheckpointTicker() }
        }
        updateCheckpointTicker()
    }

    private fun updateCheckpointTicker() {
        val player = session?.player
        val needsTicker = player != null && (player.isPlaying || store.sleepTimer.value is SleepTimer.Countdown)
        if (needsTicker && !checkpointScheduled) {
            checkpointScheduled = true
            handler.postDelayed(checkpoint, 5_000)
        } else if (!needsTicker && checkpointScheduled) {
            checkpointScheduled = false
            handler.removeCallbacks(checkpoint)
        }
    }

    private fun onNetworkChanged(online: Boolean) {
        recovery.onNetworkChanged(online)
        subtitleBinding.onNetworkChanged(online)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    private suspend fun refreshDetail(ref: WorkRef): WorkDetail {
        val mirror = store.data.value.asmrOneApiBaseUrl
        val detail = otohaApplication.source(ref.source).detail(ref)
        check(ref.source != SourceId.ASMR_ONE || store.data.value.asmrOneApiBaseUrl == mirror) { "音源镜像已切换" }
        return detail
    }

    private fun saveCheckpoint(player: Player, isPlaying: Boolean = player.isPlaying, async: Boolean = false) {
        val snapshot = try {
            checkpointSnapshot.current(
                readQueue = { player.playbackSnapshot() },
                index = player.currentMediaItemIndex,
                positionMs = player.currentPosition,
                speed = player.playbackParameters.speed,
            )
        } catch (_: SerializationException) {
            Log.w("PlaybackService", "Could not decode the queue for the playback checkpoint")
            null
        }
        val token = player.currentMediaItem?.mediaMetadata?.extras?.getString(RECORDING_TOKEN_EXTRA)
        store.savePlayback(snapshot, token, isPlaying = isPlaying, async = async)
    }

    override fun onDestroy() {
        subtitleScope.cancel()
        subtitleBinding.close()
        audioMeter.setOutputGain(0f)
        network.close()
        recovery.close()
        sleepController.close()
        checkpointScheduled = false
        handler.removeCallbacks(checkpoint)
        store.setSleepTimer(SleepTimer.Off)
        session?.run {
            saveCheckpoint(player, isPlaying = false)
            session = null
            player.release()
            release()
        }
        super.onDestroy()
    }
}

internal object MediaExtras {
    const val RECOVERY = "otoha.recovery"
    const val WORK = WORK_EXTRA
    const val WORK_KEY = "otoha.work-key"
    const val TRACK = TRACK_EXTRA
    const val SOURCE = SOURCE_EXTRA
    const val RECORDING_TOKEN = RECORDING_TOKEN_EXTRA
}
