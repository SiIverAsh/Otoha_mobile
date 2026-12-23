package io.github.otoha.mobile

import android.content.ComponentName
import android.content.Intent
import android.os.Looper
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.core.view.descendants
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.media3.session.MediaSessionService
import io.github.otoha.core.SourceId
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StartupTest {
    @Test
    fun playbackServiceCanInitializeOnAndroid16() {
        val controller = Robolectric.buildService(PlaybackService::class.java).create()
        try {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun mainScreenAndBoundPlayerSurviveColdStartOnAndroid16() {
        val application = RuntimeEnvironment.getApplication() as OtohaApplication
        // Never contact a real source in a local startup regression test.
        application.store.setAsmrOneApiBaseUrl("https://127.0.0.1:1")
        val service = Robolectric.buildService(PlaybackService::class.java).create()
        val binder = service.get().onBind(Intent(MediaSessionService.SERVICE_INTERFACE))
        shadowOf(application).setComponentNameAndServiceForBindService(
            ComponentName(application, PlaybackService::class.java), binder)
        val activity = Robolectric.buildActivity(MainActivity::class.java)
        try {
            activity.setup().visible()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(6))
        } finally {
            activity.pause().stop().destroy()
            service.destroy()
        }
    }

    @Test
    @Config(qualifiers = "w412dp-h1400dp")
    @LooperMode(LooperMode.Mode.PAUSED)
    fun discoveryOmitsIntroductoryCopyAndReflectsIncognitoChanges() {
        val app = checkNotNull(RuntimeEnvironment.getApplication() as? OtohaApplication)
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        val one = MainViewModelSourceTest.TestSource(SourceId.ASMR_ONE, "123456", "https://one.test/audio.mp3")
        val eighteen = MainViewModelSourceTest.TestSource(SourceId.ASMR18, "allages/rj234567", "https://two.test/audio.m3u8")
        val sources = listOf(one, eighteen).associateBy { it.source }
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        try {
            val activity = controller.get()
            val factory = viewModelFactory {
                initializer { MainViewModel(app, sources::getValue, Dispatchers.Unconfined) }
            }
            val vm = ViewModelProvider.create(activity.viewModelStore, factory)[MainViewModel::class]
            ComposeTestFrames(activity) { MaterialTheme { OtohaApp(vm) } }.use { frames ->
                frames.advance(36)
                val content = activity.requireViewById<ViewGroup>(android.R.id.content)
                val root = content.descendants.filterIsInstance<RootForTest>().single()
                val discoveryText = root.visibleText()
                assertTrue("Otoha" in discoveryText)
                assertTrue("ASMR.one" in discoveryText)
                assertFalse("发现好声音" in discoveryText)
                assertFalse("按需浏览，选择喜欢的版本开始聆听。" in discoveryText)
                assertFalse("为安静的片刻" in discoveryText)
                assertFalse("无痕聆听中" in discoveryText)

                val navTabs = root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true, skipDeactivatedNodes = true)
                    .filter { it.config.getOrNull(SemanticsProperties.Role) == Role.Tab }
                assertTrue(navTabs.size == 5)
                assertTrue("日历" in discoveryText)
                val density = activity.resources.displayMetrics.density
                assertTrue(navTabs.all { it.boundsInRoot.height / density >= 68f })

                app.store.setIncognito(value = true)
                frames.advance(24)
                assertTrue("无痕聆听中" in root.visibleText())
                app.store.setIncognito(value = false)
                frames.advance(24)
                assertFalse("无痕聆听中" in root.visibleText())
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun RootForTest.visibleText(): Set<String> =
        semanticsOwner.getAllSemanticsNodes(mergingEnabled = false, skipDeactivatedNodes = true)
            .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }
            .map { it.text }
            .toSet()
}
