package io.github.otoha.mobile

import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import io.github.otoha.core.FacetKind
import io.github.otoha.core.FacetValue
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkRef
import io.github.otoha.core.WorkSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h900dp")
@LooperMode(LooperMode.Mode.PAUSED)
class WorkSeriesAlbumTest {
    private val series = FacetValue(SourceId.ASMR_ONE, FacetKind.SERIES, "S01", "雨の日")
    private val first = WorkSummary(WorkRef(series.source, "1"), "雨音", facets = listOf(series))
    private val second = first.copy(ref = WorkRef(series.source, "2"), title = "雨上がり")
    private val single = WorkSummary(WorkRef(series.source, "3"), "朝の散歩")

    @Test
    fun albumSpansBothColumnsAndOpensTheChosenMemberOrItsSeries() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        var root: RootForTest? = null
        var opened: WorkSummary? = null
        var browsing by mutableStateOf(true)
        var filter: FacetValue? = null
        try {
            ComposeTestFrames(controller.get()) {
                val view = LocalView.current
                SideEffect { root = view as? RootForTest }
                MaterialTheme {
                    val listState = rememberSaveableStateHolder()
                    if (browsing) listState.SaveableStateProvider("catalog") {
                        WorkGrid(rememberLazyGridState()) {
                            workAlbumItems(
                                works = listOf(first, single, second),
                                onOpen = { opened = it; browsing = false },
                                onBrowseSeries = { filter = it },
                            )
                        }
                    }
                }
            }.use { frames ->
                frames.advance(24)
                val grid = checkNotNull(root)
                val header = grid.node(series.name)
                assertTrue(header.hasText("本页 2 部 · ASMR.one"))
                assertEquals("已折叠", header.config[SemanticsProperties.StateDescription])
                assertTrue(header.boundsInRoot.width > grid.node(single.title).boundsInRoot.width)
                assertFalse(grid.nodes().any { it.hasText(first.title) })
                grid.node(single.title).click()
                assertEquals(single, opened)
                frames.advance(2)
                browsing = true
                frames.advance(24)
                grid.node(series.name).click()
                frames.advance(36)
                assertEquals("已展开", grid.node(series.name).config[SemanticsProperties.StateDescription])
                assertTrue(grid.node(first.title).boundsInRoot.left < grid.node(second.title).boundsInRoot.left)
                grid.node(second.title).click()
                assertEquals(second, opened)
                frames.advance(2)
                browsing = true
                frames.advance(24)
                assertEquals("已展开", grid.node(series.name).config[SemanticsProperties.StateDescription])
                assertNull(filter)
                grid.node("按此系列筛选").click()
                assertEquals(series, filter)
                grid.node(series.name).click()
                frames.advance(36)
                assertFalse(grid.nodes().any { it.hasText(second.title) || it.hasText("按此系列筛选") })
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun onlyTheSelectedSourceAndSeriesOpensByDefaultEvenWithOneVisibleMember() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val otherSeries = series.copy(source = SourceId.ASMR18)
        val otherWork = WorkSummary(WorkRef(otherSeries.source, "1"), "別の雨", facets = listOf(otherSeries))
        var selected by mutableStateOf<FacetValue?>(null)
        var root: RootForTest? = null
        try {
            ComposeTestFrames(controller.get()) {
                val view = LocalView.current
                SideEffect { root = view as? RootForTest }
                MaterialTheme {
                    WorkGrid(rememberLazyGridState()) {
                        workAlbumItems(
                            works = listOf(first, otherWork),
                            onOpen = {},
                            countScope = "当前列表",
                            selectedSeries = selected,
                            onBrowseSeries = { selected = it },
                        )
                    }
                }
            }.use { frames ->
                frames.advance(24)
                val grid = checkNotNull(root)
                assertEquals(2, grid.nodes().count { it.hasText(series.name) })
                assertFalse(grid.nodes().any { it.hasText(first.title) || it.hasText(otherWork.title) })
                selected = series
                frames.advance(36)
                assertTrue(grid.nodes().any { it.hasText(first.title) })
                assertFalse(grid.nodes().any { it.hasText(otherWork.title) || it.hasText("按此系列筛选") })
                assertEquals("已折叠", grid.node("当前列表 1 部 · ASMR18").config[SemanticsProperties.StateDescription])
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun RootForTest.nodes(): List<SemanticsNode> =
        semanticsOwner.getAllSemanticsNodes(mergingEnabled = true, skipDeactivatedNodes = true)

    private fun RootForTest.node(text: String): SemanticsNode = nodes().single { it.hasText(text) }

    private fun SemanticsNode.hasText(text: String): Boolean =
        config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true

    private fun SemanticsNode.click() = assertTrue(checkNotNull(config[SemanticsActions.OnClick].action)())
}
