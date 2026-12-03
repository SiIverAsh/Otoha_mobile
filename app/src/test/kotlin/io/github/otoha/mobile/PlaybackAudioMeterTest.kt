package io.github.otoha.mobile

import androidx.media3.common.C
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackAudioMeterTest {
    @Test
    fun oppositeStereoChannelsContributeEnergyAndSilenceClearsTheLevel() = withMeter { meter ->
        meter.flush(100, 2, C.ENCODING_PCM_16BIT)
        meter.handleBuffer(pcm(-16384, 16384))
        assertEquals(0f, meter.level.value, 0f)

        meter.handleBuffer(pcm(-16384, 16384, -16384, 16384, -16384, 16384, -16384, 16384))
        assertEquals(0.900f, meter.level.value, 0.001f)

        meter.handleBuffer(pcm(0, 0, 0, 0, 0, 0, 0, 0, 0, 0))
        assertEquals(0f, meter.level.value, 0f)
    }

    @Test
    fun muteAndFormatChangesClearPreviousMeasurements() = withMeter { meter ->
        meter.flush(20, 1, C.ENCODING_PCM_16BIT)
        meter.handleBuffer(pcm(-32768))
        assertEquals(1f, meter.level.value, 0f)

        meter.setOutputGain(0f)
        meter.handleBuffer(pcm(-32768))
        assertEquals(0f, meter.level.value, 0f)

        meter.setOutputGain(0.1f)
        meter.handleBuffer(pcm(-32768))
        assertEquals(2f / 3f, meter.level.value, 0.001f)
        meter.flush(40, 2, C.ENCODING_PCM_16BIT)
        assertEquals(0f, meter.level.value, 0f)
        meter.handleBuffer(pcm(-32768, 32767))
        meter.setOutputGain(0f)
        meter.setOutputGain(1f)
        meter.handleBuffer(pcm(0, 0))
        assertEquals(0f, meter.level.value, 0f)
    }

    private fun withMeter(check: (PlaybackAudioMeter) -> Unit) = runBlocking {
        val meter = PlaybackAudioMeter()
        val collector = launch(start = CoroutineStart.UNDISPATCHED) { meter.level.collect() }
        try {
            meter.setOutputGain(1f)
            check(meter)
        } finally {
            collector.cancel()
        }
    }

    private fun pcm(vararg samples: Int): ByteBuffer =
        ByteBuffer.allocate(samples.size * Short.SIZE_BYTES).order(ByteOrder.nativeOrder()).apply {
            samples.forEach { putShort(it.toShort()) }
            flip()
        }
}
