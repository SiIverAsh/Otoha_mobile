package io.github.otoha.mobile

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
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
class ScrollingTitleTest {
    @Test
    fun overflowingTitleReachesTheEndAndReturnsWhileFittingTitleStaysStill() {
        val longTitle = "01 - Evening story"
        val shortTitle = "Opening"
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        var composeRoot: RootForTest? = null

        try {
            ComposeTestFrames(controller.get()) {
                val view = LocalView.current
                SideEffect { composeRoot = view as? RootForTest }
                MaterialTheme {
                    val width = Modifier.width(96.dp)
                    val style = TextStyle(fontSize = 16.sp, fontFamily = FontFamily.Monospace)
                    Column {
                        ScrollingTitle(longTitle, width, style = style)
                        ScrollingTitle(shortTitle, width, style = style)
                    }
                }
            }.use { frames ->
                frames.advance(8)
                val root = checkNotNull(composeRoot)
                val longTitleNode = root.title(longTitle)
                val initialLongX = longTitleNode.positionInRoot.x
                val finalLongX = longTitleNode.boundsInRoot.right - longTitleNode.size.width
                val initialShortX = root.title(shortTitle).positionInRoot.x
                assertTrue("Expected the long title to overflow", finalLongX < initialLongX)

                val positions = List(MOTION_SAMPLES) {
                    frames.advance(FRAMES_PER_MOTION_SAMPLE)
                    assertEquals(initialShortX, root.title(shortTitle).positionInRoot.x, 0f)
                    root.title(longTitle).positionInRoot.x
                }
                val furthestIndex = positions.indices.minBy { positions[it] }
                assertEquals(finalLongX, positions[furthestIndex], 1f)
                assertTrue(positions.take(furthestIndex).any { it > finalLongX && it < initialLongX })

                val returnPositions = positions.drop(furthestIndex + 1)
                val returnIndex = returnPositions.indexOf(initialLongX)
                assertTrue("Expected the title to return to its initial position", returnIndex >= 0)
                assertTrue(returnPositions.take(returnIndex).any { it > finalLongX && it < initialLongX })
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun RootForTest.title(text: String): SemanticsNode =
        semanticsOwner.getAllSemanticsNodes(mergingEnabled = false).single {
            it.config.getOrNull(SemanticsProperties.Text)?.singleOrNull()?.text == text
        }

    private companion object {
        const val FRAMES_PER_MOTION_SAMPLE = 8
        const val MOTION_SAMPLES = 64
    }
}
