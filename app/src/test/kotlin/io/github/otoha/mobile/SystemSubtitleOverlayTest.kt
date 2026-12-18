package io.github.otoha.mobile

import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inspector.WindowInspector
import android.widget.ImageButton
import android.widget.TextView
import androidx.core.view.descendants
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SystemSubtitleOverlayTest {
    @Test fun aSingleTouchableCaptionWindowUpdatesAndCloses() {
        ShadowSettings.setCanDrawOverlays(true)
        var closedByUser = false
        SystemSubtitleOverlay(RuntimeEnvironment.getApplication()) { closedByUser = true }.use { overlay ->
            overlay.show("こんにちは\n你好")
            val window = windows().single()
            val text = window.descendants.filterIsInstance<TextView>().single()
            assertEquals("こんにちは\n你好", text.text)
            val params = requireNotNull(window.layoutParams as? WindowManager.LayoutParams)
            assertEquals(WindowManager.LayoutParams.WRAP_CONTENT, params.width)
            assertTrue(params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE != 0)
            overlay.show("下一句")
            assertEquals("下一句", text.text)
            overlay.show("")
            assertTrue(windows().isEmpty())
            overlay.show("回来")
            val closeButton = windows().single().descendants.filterIsInstance<ImageButton>().single()
            closeButton.performClick()
            assertTrue(closedByUser)
            assertTrue(windows().isEmpty())
        }
    }

    @Test fun revokingPermissionRemovesTheWindowAndDisablesTheMode() {
        ShadowSettings.setCanDrawOverlays(true)
        var disabled = false
        SystemSubtitleOverlay(RuntimeEnvironment.getApplication()) { disabled = true }.use { overlay ->
            overlay.show("当前字幕")
            ShadowSettings.setCanDrawOverlays(false)
            overlay.show("下一句")
            assertTrue(windows().isEmpty())
            assertTrue(disabled)
        }
    }

    @Test fun draggingMovesTheWindowAndClosingTheOwnerRemovesIt() {
        ShadowSettings.setCanDrawOverlays(true)
        var savedPosition: SubtitleOverlayPosition? = null
        SystemSubtitleOverlay(
            RuntimeEnvironment.getApplication(),
            onDisable = {},
            onPositionChanged = { savedPosition = it },
        ).use { overlay ->
            overlay.show("拖动字幕")
            val window = windows().single()
            val label = window.descendants.filterIsInstance<TextView>().single()
            val params = requireNotNull(window.layoutParams as? WindowManager.LayoutParams)
            val originalY = params.y
            val time = SystemClock.uptimeMillis()
            fun touch(action: Int, y: Float) {
                val event = MotionEvent.obtain(time, time, action, 24f, y, 0)
                try {
                    label.dispatchTouchEvent(event)
                } finally {
                    event.recycle()
                }
            }
            touch(MotionEvent.ACTION_DOWN, 48f)
            touch(MotionEvent.ACTION_MOVE, 24f)
            touch(MotionEvent.ACTION_UP, 24f)
            assertEquals(originalY + 24, params.y)
        }
        assertTrue(windows().isEmpty())
        val saved = requireNotNull(savedPosition)
        SystemSubtitleOverlay(
            RuntimeEnvironment.getApplication(),
            onDisable = {},
            initialPosition = saved,
        ).use { restored ->
            restored.show("恢复位置")
            val params = requireNotNull(windows().single().layoutParams as? WindowManager.LayoutParams)
            assertTrue(params.y > 0)
        }
    }

    private fun windows(): List<ViewGroup> = WindowInspector.getGlobalWindowViews()
        .filterIsInstance<ViewGroup>()
        .filter { (it.layoutParams as? WindowManager.LayoutParams)?.type == WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY }
}
