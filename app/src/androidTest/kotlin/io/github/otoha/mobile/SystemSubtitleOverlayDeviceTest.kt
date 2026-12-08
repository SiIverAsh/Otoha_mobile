@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package io.github.otoha.mobile

import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inspector.WindowInspector
import android.widget.ImageButton
import android.widget.TextView
import androidx.core.view.descendants
import androidx.media3.common.MimeTypes
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import io.github.otoha.core.AudioTrack
import io.github.otoha.core.SourceId
import io.github.otoha.core.Subtitle
import io.github.otoha.core.SubtitleCue
import io.github.otoha.core.WorkRef
import io.github.otoha.core.WorkSummary
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class SystemSubtitleOverlayDeviceTest {
    @Test fun servicePlaybackAdvancesTheWindowAfterLeavingTheActivity() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assumeTrue("Grant overlay access on the test device", Settings.canDrawOverlays(context))
        val launchIntent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(launchIntent)
        val fixture = File.createTempFile("subtitle-overlay-", ".wav", context.cacheDir)
        try {
            fixture.writeBytes(testWavBytes())
            val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
            val connection = withContext(Dispatchers.Main) { MediaController.Builder(context, token).buildAsync() }
            try {
                val player = connection.get(15, TimeUnit.SECONDS)
                val work = WorkSummary(WorkRef(SourceId.ASMR_ONE, "test"), "Local WAV")
                val track = AudioTrack(
                    "overlay-test", "Local WAV", Uri.fromFile(fixture).toString(),
                    subtitle = Subtitle("fixture:captions", "vtt"),
                )
                val item = playbackMediaItems(work, listOf(track), null).single().buildUpon()
                    .setMimeType(MimeTypes.AUDIO_WAV).build()
                // The session plays the file. Inject cues so no subtitle host is needed.
                val subtitles = PlaybackSubtitles { _, _ ->
                    listOf(
                        SubtitleCue(0, 2200, "First"), SubtitleCue(0, 2200, "第一句"),
                        SubtitleCue(2200, 6000, "第二句"),
                    )
                }
                withContext(Dispatchers.Main) {
                    var dismissed = false
                    SystemSubtitleOverlay(context) { dismissed = true }.use { overlay ->
                        subtitles.attach(player).use {
                            val render = launch {
                                subtitles.state.map { it.overlayText }.distinctUntilChanged().collect(overlay::show)
                            }
                            try {
                                player.setMediaItem(item)
                                player.prepare()
                                player.play()
                                awaitCaption("First\n第一句")
                                assertTrue(activity.moveTaskToBack(true))
                                val window = awaitCaption("第二句")
                                assertFalse(activity.hasWindowFocus())
                                assertTrue(player.isPlaying)
                                assertTrue(window.descendants.filterIsInstance<ImageButton>().single().performClick())
                                assertTrue(dismissed)
                                assertTrue(captionWindows().isEmpty())
                            } finally {
                                render.cancel()
                                player.stop()
                                player.clearMediaItems()
                            }
                        }
                    }
                }
            } finally {
                withContext(Dispatchers.Main) { MediaController.releaseFuture(connection) }
            }
        } finally {
            instrumentation.runOnMainSync { activity.finishAndRemoveTask() }
            fixture.delete()
        }
    }

    private suspend fun awaitCaption(text: String): ViewGroup = withTimeout(15_000) {
        var window: ViewGroup? = null
        while (window == null) {
            window = captionWindows().singleOrNull { root ->
                root.isShown && root.descendants.filterIsInstance<TextView>().any { it.text.toString() == text }
            }
            if (window == null) delay(30)
        }
        window
    }

    private fun captionWindows(): List<ViewGroup> = WindowInspector.getGlobalWindowViews()
        .filterIsInstance<ViewGroup>()
        .filter { (it.layoutParams as? WindowManager.LayoutParams)?.type == WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY }
}
