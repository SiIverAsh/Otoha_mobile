@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package io.github.otoha.mobile

import android.util.Base64
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlaybackAudioMeterDeviceTest {
    @Test
    fun localWavDrivesTheMeterThroughToneSilenceToneAndPause() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val meter = PlaybackAudioMeter()
        val item = MediaItem.Builder().setUri(wavUri()).setMimeType(MimeTypes.AUDIO_WAV).build()
        val player = withContext(Dispatchers.Main) {
            ExoPlayer.Builder(context, MeteredRenderersFactory(context, meter)).build().apply {
                addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        meter.setOutputGain(if (isPlaying) 1f else 0f)
                    }
                })
                setMediaItem(item)
            }
        }
        val sound = Channel<Boolean>(Channel.UNLIMITED)
        val observer = launch(start = CoroutineStart.UNDISPATCHED) {
            meter.level.map { it > 0.2f }.distinctUntilChanged().collect(sound::send)
        }
        try {
            withContext(Dispatchers.Main) {
                player.prepare()
                player.play()
            }
            withTimeout(15_000) {
                assertFalse(sound.receive())
                assertTrue("first tone", sound.receive())
                assertFalse("silent section", sound.receive())
                assertTrue("second tone", sound.receive())
                withContext(Dispatchers.Main) {
                    assertTrue(player.isPlaying)
                    player.pause()
                }
                assertFalse("paused", sound.receive())
                assertEquals(0f, meter.level.value, 0f)
            }
        } finally {
            observer.cancel()
            withContext(Dispatchers.Main) { player.release() }
        }
    }

    /** A quiet 250 Hz tone with one second of silence in the middle. */
    private fun wavUri(): String {
        val sampleRate = 16_000
        val frames = sampleRate * 6
        val pcmBytes = frames * Short.SIZE_BYTES
        val wav = ByteBuffer.allocate(44 + pcmBytes).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + pcmBytes)
            put("WAVEfmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(sampleRate)
            putInt(sampleRate * Short.SIZE_BYTES)
            putShort(Short.SIZE_BYTES.toShort())
            putShort(Short.SIZE_BITS.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(pcmBytes)
            repeat(frames) { frame ->
                val silence = frame / sampleRate == 2
                val sample = if (silence) 0 else (1500 * sin(2 * PI * 250 * frame / sampleRate)).toInt()
                putShort(sample.toShort())
            }
        }
        return "data:audio/wav;base64," + Base64.encodeToString(wav.array(), Base64.NO_WRAP)
    }
}
