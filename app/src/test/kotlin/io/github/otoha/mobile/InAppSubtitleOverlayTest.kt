package io.github.otoha.mobile

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w320dp-h600dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class InAppSubtitleOverlayTest {
    @Test
    fun bilingualCaptionDragsToEdgeKeepsPositionAcrossGapsAndPassesOutsideTapsToPage() {
        val lines = "おやすみ\n晚安"
        val currentText = mutableStateOf(lines)
        var pageTaps = 0
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        var composeView: View? = null
        try {
            ComposeTestFrames(controller.get()) {
                val view = LocalView.current
                SideEffect { composeView = view }
                MaterialTheme {
                    Box {
                        Box(Modifier.fillMaxSize().clickable { pageTaps++ })
                        DraggableSubtitle(currentText.value)
                    }
                }
            }.use { frames ->
                frames.advance(12)
                val view = checkNotNull(composeView)
                val root = checkNotNull(view as? RootForTest)
                fun captionBounds() = root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)
                    .singleOrNull { it.config.getOrNull(SemanticsProperties.Text)?.singleOrNull()?.text == lines }
                    ?.boundsInRoot

                val initial = checkNotNull(captionBounds())
                val downTime = SystemClock.uptimeMillis()
                fun touch(action: Int, point: Offset) {
                    val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, point.x, point.y, 0)
                    try {
                        view.dispatchTouchEvent(event)
                    } finally {
                        event.recycle()
                    }
                    frames.advance(4)
                }
                touch(MotionEvent.ACTION_DOWN, initial.center)
                touch(MotionEvent.ACTION_MOVE, initial.center * 0.8f)
                touch(MotionEvent.ACTION_MOVE, Offset.Zero)
                touch(MotionEvent.ACTION_UP, Offset.Zero)
                val moved = checkNotNull(captionBounds())
                assertTrue(moved.left in 0f..<initial.left && moved.top in 0f..<initial.top)
                assertEquals(initial.size, moved.size)
                assertEquals(0, pageTaps)

                currentText.value = ""
                frames.advance(4)
                assertNull(captionBounds())
                currentText.value = lines
                frames.advance(4)
                assertEquals(moved, captionBounds())
                touch(MotionEvent.ACTION_DOWN, initial.center)
                touch(MotionEvent.ACTION_UP, initial.center)
                assertEquals(1, pageTaps)
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
