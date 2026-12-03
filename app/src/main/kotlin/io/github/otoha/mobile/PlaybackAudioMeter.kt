@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package io.github.otoha.mobile

import android.content.Context
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import java.nio.ByteBuffer
import kotlin.math.log10
import kotlin.math.sqrt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val WINDOWS_PER_SECOND = 20
private const val FULL_SCALE_PCM16 = 32768.0
private const val DYNAMIC_RANGE_DB = 60.0

/** Measures 50 ms of interleaved PCM at a time and exposes RMS on a −60 to 0 dBFS scale. */
internal class PlaybackAudioMeter : TeeAudioProcessor.AudioBufferSink {
    private val mutableLevel = MutableStateFlow(0f)
    val level = mutableLevel.asStateFlow()

    private var outputGain = 0f
    private var samplesPerWindow = 0
    private var sampleCount = 0
    private var sumSquares = 0L

    /** Called on the player thread when playback or output volume changes. */
    @Synchronized
    fun setOutputGain(gain: Float) {
        outputGain = gain
        if (gain == 0f) clearWindow()
    }

    @Synchronized
    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
        samplesPerWindow = (sampleRateHz / WINDOWS_PER_SECOND).coerceAtLeast(1) * channelCount
        clearWindow()
    }

    private fun clearWindow() {
        sampleCount = 0
        sumSquares = 0L
        mutableLevel.value = 0f
    }

    // Pause and mute must also discard partially measured windows.
    @Synchronized
    override fun handleBuffer(buffer: ByteBuffer) {
        if (outputGain == 0f || mutableLevel.subscriptionCount.value == 0) {
            clearWindow()
            return
        }
        // DefaultAudioSink converts to signed PCM16 before the custom processor chain.
        while (buffer.hasRemaining()) {
            val sample = buffer.short.toInt()
            sumSquares += sample * sample
            sampleCount++
            if (sampleCount == samplesPerWindow) {
                publishRms(sqrt(sumSquares.toDouble() / sampleCount) / FULL_SCALE_PCM16)
                sampleCount = 0
                sumSquares = 0L
            }
        }
    }

    private fun publishRms(rms: Double) {
        val amplitude = rms * outputGain
        mutableLevel.value = if (amplitude > 0.0) {
            (1.0 + 20.0 * log10(amplitude) / DYNAMIC_RANGE_DB).coerceIn(0.0, 1.0).toFloat()
        } else 0f
    }
}

/** Taps decoded PCM without changing the samples sent to the audio output. */
internal class MeteredRenderersFactory(context: Context, private val meter: PlaybackAudioMeter) :
    DefaultRenderersFactory(context) {
    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean,
    ): AudioSink = DefaultAudioSink.Builder(context)
        .setEnableFloatOutput(enableFloatOutput)
        .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
        .setAudioProcessors(arrayOf(TeeAudioProcessor(meter)))
        .build()
}
