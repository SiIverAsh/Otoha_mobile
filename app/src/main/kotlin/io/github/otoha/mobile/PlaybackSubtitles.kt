package io.github.otoha.mobile

import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import io.github.otoha.core.AudioTrack
import io.github.otoha.core.SourceId
import io.github.otoha.core.Subtitle
import io.github.otoha.core.SubtitleCue
import java.io.IOException
import kotlin.math.ceil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException

/** The transcript and the current line, published by the active playback service. */
internal data class PlaybackSubtitleFrame(
    val mediaId: String? = null,
    val subtitle: Subtitle? = null,
    val cues: List<SubtitleCue> = emptyList(),
    val text: String = "",
    val overlayText: String = "",
    val loading: Boolean = false,
    val error: String? = null,
)

/** Shares one subtitle download and one playback clock across the player and floating windows. */
internal class PlaybackSubtitles(
    private val load: suspend (Subtitle, SourceId) -> List<SubtitleCue>,
) {
    private val current = MutableStateFlow(PlaybackSubtitleFrame())
    val state = current.asStateFlow()

    /** Creates the session owned and closed by the playback service. */
    fun attach(player: Player): Session = Session(player)

    /** Keeps one subtitle request active for the selected track. */
    inner class Session internal constructor(private val player: Player) : Player.Listener, AutoCloseable {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private val online = MutableStateFlow(true)
        private var lastItem: MediaItem? = null
        private var retrySource: SourceId? = null
        private var download: Job? = null
        private var boundary: Job? = null

        init {
            player.addListener(this)
            sync()
        }

        override fun onEvents(player: Player, events: Player.Events) = sync()

        /** Retry only a transfer that failed before this network change. */
        fun onNetworkChanged(available: Boolean) {
            val source = retrySource
            online.value = available
            if (!available || source == null) return
            val subtitle = current.value.subtitle ?: return
            retrySource = null
            current.value = current.value.copy(loading = true, error = null)
            startDownload(subtitle, source)
        }

        private fun sync() {
            val item = player.currentMediaItem
            if (lastItem !== item) {
                lastItem = item
                selectTrack(item)
            }
            updateLine()
        }

        private fun selectTrack(item: MediaItem?) {
            val extras = item?.mediaMetadata?.extras
            val subtitle = extras?.getString(MediaExtras.TRACK)?.let { json ->
                try {
                    appJson.decodeFromString<AudioTrack>(json).subtitle
                } catch (_: SerializationException) {
                    Log.w("PlaybackSubtitles", "Could not read the track's subtitle metadata")
                    null
                }
            }
            val previous = current.value
            if (previous.mediaId == item?.mediaId && previous.subtitle == subtitle) return
            download?.cancel()
            retrySource = null
            val source = SourceId.entries.firstOrNull { it.name == extras?.getString(MediaExtras.SOURCE) }
            val canLoad = subtitle != null && source != null
            current.value = PlaybackSubtitleFrame(mediaId = item?.mediaId, subtitle = subtitle, loading = canLoad)
            if (subtitle == null || source == null) return
            startDownload(subtitle, source)
        }

        private fun startDownload(subtitle: Subtitle, source: SourceId) {
            download = scope.launch {
                val cues = try {
                    retryIdempotentRead {
                        online.first { it }
                        load(subtitle, source)
                    }.filter { it.text.isNotBlank() }
                } catch (error: IOException) {
                    ensureActive()
                    if (error.canRetryOnReconnect()) retrySource = source
                    current.value = current.value.copy(loading = false, error = "字幕暂不可用")
                    return@launch
                } catch (_: IllegalArgumentException) {
                    ensureActive()
                    current.value = current.value.copy(loading = false, error = "字幕格式或地址无效")
                    return@launch
                }
                ensureActive()
                current.value = current.value.copy(cues = cues, loading = false,
                    error = if (cues.isEmpty()) SubtitleDisplay.EMPTY_TIMELINE else null)
                updateLine()
            }
        }

        private fun updateLine() {
            boundary?.cancel()
            val frame = current.value
            if (frame.cues.isEmpty()) return
            val position = player.currentPosition
            val text = SubtitleDisplay.textFor(frame.cues, position)
            val playing = player.isPlaying
            current.value = frame.copy(text = text, overlayText = if (playing) text else "")
            if (!playing) return
            val next = nextSubtitleBoundary(frame.cues, position) ?: return
            val waitMs = ceil((next - position) / player.playbackParameters.speed.toDouble()).toLong()
            boundary = scope.launch {
                delay(waitMs.coerceAtLeast(1))
                updateLine()
            }
        }

        override fun close() {
            player.removeListener(this)
            scope.cancel()
            current.value = PlaybackSubtitleFrame()
        }
    }
}

/** Returns the next start or end in a start-sorted transcript, including overlapping cues. */
private fun nextSubtitleBoundary(cues: List<SubtitleCue>, positionMs: Long): Long? {
    var nextEnd: Long? = null
    for (cue in cues) {
        if (cue.startMs > positionMs) return minOf(cue.startMs, nextEnd ?: cue.startMs)
        if (cue.endMs > positionMs && (nextEnd == null || cue.endMs < nextEnd)) nextEnd = cue.endMs
    }
    return nextEnd
}
