package io.github.otoha.mobile

import android.app.Activity
import android.provider.Settings
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowSettings

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@LooperMode(LooperMode.Mode.PAUSED)
class SubtitleOverlaySettingsTest {
    @Test
    fun systemModeRequiresPermissionAndReturningFromSettingsRechecksActualAccess() {
        ShadowSettings.setCanDrawOverlays(false)
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val activity = controller.get()
        val system = shadowOf(activity)
        val store = AppStore(activity)
        var root: RootForTest? = null
        try {
            ComposeTestFrames(activity) {
                val view = LocalView.current
                SideEffect { root = view as? RootForTest }
                SubtitleOverlayPermissionObserver(store)
                MaterialTheme { SubtitleOverlaySettings(store) }
            }.use { frames ->
                frames.advance(24)
                val content = checkNotNull(root)
                fun select(mode: SubtitleOverlayMode) {
                    content.nodes().single {
                        it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("悬浮字幕显示范围") == true
                    }.click()
                    frames.advance(24)
                    WindowInspector.getGlobalWindowViews().filterIsInstance<AbstractComposeView>()
                        .mapNotNull { it.getChildAt(0) as? RootForTest }.flatMap { it.nodes() }
                        .single { it.hasText(mode.label) }.click()
                    frames.advance(24)
                }

                assertEquals(SubtitleOverlayMode.OFF, store.data.value.subtitleOverlayMode)
                select(SubtitleOverlayMode.IN_APP)
                assertNull(system.nextStartedActivityForResult)
                assertEquals(SubtitleOverlayMode.IN_APP, AppStore(activity).data.value.subtitleOverlayMode)

                select(SubtitleOverlayMode.SYSTEM)
                val deniedRequest = system.nextStartedActivityForResult.intent
                assertEquals(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, deniedRequest.action)
                system.receiveResult(deniedRequest, Activity.RESULT_OK, null)
                frames.advance(24)
                assertEquals(SubtitleOverlayMode.IN_APP, store.data.value.subtitleOverlayMode)
                assertTrue(content.nodes().any { it.hasText("跨应用字幕需要允许 Otoha 显示在其他应用上层。") })

                select(SubtitleOverlayMode.SYSTEM)
                val grantedRequest = system.nextStartedActivityForResult.intent
                ShadowSettings.setCanDrawOverlays(true)
                system.receiveResult(grantedRequest, Activity.RESULT_CANCELED, null)
                frames.advance(24)
                assertEquals(SubtitleOverlayMode.SYSTEM, AppStore(activity).data.value.subtitleOverlayMode)

                controller.pause()
                ShadowSettings.setCanDrawOverlays(false)
                controller.resume()
                frames.advance(24)
                assertEquals(SubtitleOverlayMode.OFF, AppStore(activity).data.value.subtitleOverlayMode)
                assertNull(system.nextStartedActivityForResult)
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun RootForTest.nodes(): List<SemanticsNode> {
        measureAndLayoutForTest()
        return semanticsOwner.getAllSemanticsNodes(mergingEnabled = true, skipDeactivatedNodes = true)
    }

    private fun SemanticsNode.hasText(label: String): Boolean =
        config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true

    private fun SemanticsNode.click() = assertTrue(checkNotNull(config[SemanticsActions.OnClick].action)())
}
