package io.github.otoha.mobile

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class OtohaNavigationBarTest {
    @Test
    fun clickingExploreTabSpinsCompassAndReturnsToRestWithoutLayoutShift() {
        val angles = tabMotion(0)
        assertTrue("Compass should rotate during animation", angles.any { it in 10f..350f })
        assertEquals(0f, angles.last(), 0.001f)
    }

    @Test
    fun calendarPageTiltsAndReturnsToRest() {
        val angles = tabMotion(CALENDAR_TAB)
        assertTrue(angles.any { it < -10f })
        assertEquals(0f, angles.last(), 0.001f)
    }

    private fun tabMotion(index: Int): List<Float> {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        var trigger by mutableIntStateOf(0)
        val angles = mutableListOf<Float>()
        try {
            ComposeTestFrames(controller.get()) {
                MaterialTheme {
                    AnimatedNavIcon(
                        index = index,
                        selected = true,
                        trigger = trigger,
                        modifier = Modifier.size(26.dp),
                        onDebugProgress = { angles += it },
                    )
                }
            }.use { frames ->
                frames.advance(4)
                trigger++
                frames.advance(90)
                return angles
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun tappingAllBottomTabsTriggersSelectionWithoutChangingTabDimensions() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        var selected by mutableIntStateOf(0)
        var unread by mutableIntStateOf(3)
        var root: RootForTest? = null
        try {
            ComposeTestFrames(controller.get()) {
                val view = LocalView.current
                SideEffect { root = view as? RootForTest }
                MaterialTheme {
                    OtohaNavigationBar(
                        selectedTab = selected,
                        calendarUpdateCount = unread,
                        onSelect = { selected = it },
                    )
                }
            }.use { frames ->
                frames.advance(12)
                fun tabs() = checkNotNull(root).semanticsOwner
                    .getAllSemanticsNodes(mergingEnabled = true, skipDeactivatedNodes = true)
                    .filter { it.config.getOrNull(SemanticsProperties.Role) == Role.Tab }

                fun hasBadge(text: String) = checkNotNull(root).semanticsOwner
                    .getAllSemanticsNodes(mergingEnabled = false, skipDeactivatedNodes = true)
                    .any { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true }

                val initialSizes = tabs().map { it.size }
                assertEquals(5, initialSizes.size)
                assertEquals(
                    listOf("发现", "收藏", "日历", "最近", "设置"),
                    tabs().map { it.config[SemanticsProperties.Text].single().text },
                )
                assertEquals("3 条未读新作提醒", tabs()[2].config[SemanticsProperties.StateDescription])
                assertTrue(hasBadge("3"))
                unread = 100
                frames.advance(12)
                assertTrue(hasBadge("99+"))
                unread = 0
                frames.advance(12)
                assertFalse(hasBadge("99+"))
                assertFalse(SemanticsProperties.StateDescription in tabs()[2].config)

                for ((position, id) in listOf(0, 1, 4, 2, 3).withIndex()) {
                    assertTrue(checkNotNull(tabs()[position].config[SemanticsActions.OnClick].action)())
                    frames.advance(24)
                    assertEquals(id, selected)
                    assertTrue(tabs()[position].config[SemanticsProperties.Selected])
                    assertEquals(initialSizes, tabs().map { it.size })
                }
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
