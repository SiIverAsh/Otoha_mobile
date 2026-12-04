package io.github.otoha.mobile

import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import io.github.otoha.core.FacetKind
import io.github.otoha.core.FacetValue
import io.github.otoha.core.ReleaseOrder
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkRef
import io.github.otoha.core.WorkSummary
import org.junit.Assert.assertEquals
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
class WorkReleaseOrderTest {
    @Test
    fun menuSortsInterleavedSeriesWorksAndRestoresTheirOriginalOrder() {
        val series = FacetValue(SourceId.ASMR_ONE, FacetKind.SERIES, "S01", "春雨")
        val newest = WorkSummary(
            WorkRef(series.source, "3"), "三月", releaseDate = "2025-03-01", facets = listOf(series),
        )
        val middle = WorkSummary(WorkRef(series.source, "2"), "二月", releaseDate = "2025-02-01")
        val oldest = newest.copy(ref = WorkRef(series.source, "1"), title = "一月", releaseDate = "2025-01-01")
        val works = listOf(middle, newest, oldest)
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val grid = LazyGridState()
        var order by mutableStateOf<ReleaseOrder?>(null)
        var root: RootForTest? = null
        try {
            ComposeTestFrames(controller.get()) {
                val view = LocalView.current
                SideEffect { root = view as? RootForTest }
                MaterialTheme {
                    LocalWorks("收藏", works, "空", grid, {}, order, { order = it })
                }
            }.use { frames ->
                frames.advance(24)
                val content = checkNotNull(root)
                fun select(label: String) {
                    val menu = content.nodes().single {
                        it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("作品排序") == true
                    }
                    menu.click()
                    frames.advance(24)
                    val options = WindowInspector.getGlobalWindowViews().filterIsInstance<AbstractComposeView>()
                        .mapNotNull { it.getChildAt(0) as? RootForTest }.flatMap { it.nodes() }
                    options.single {
                        it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == label } == true
                    }.click()
                    frames.advance(24)
                }

                val originalKeys = works.map { it.ref.key }
                assertEquals(originalKeys, grid.workKeys())
                select("发售时间 · 由旧到新")
                assertEquals(ReleaseOrder.ASCENDING, order)
                assertEquals(listOf(oldest, middle, newest).map { it.ref.key }, grid.workKeys())
                select("发售时间 · 由新到旧")
                assertEquals(ReleaseOrder.DESCENDING, order)
                assertEquals(listOf(newest, middle, oldest).map { it.ref.key }, grid.workKeys())
                select("默认排序")
                assertNull(order)
                assertEquals(originalKeys, grid.workKeys())
                assertTrue(content.nodes().none {
                    it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == series.name } == true
                })
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun LazyGridState.workKeys(): List<String> = layoutInfo.visibleItemsInfo.drop(1).map { it.key.toString() }

    private fun RootForTest.nodes(): List<SemanticsNode> {
        measureAndLayoutForTest()
        return semanticsOwner.getAllSemanticsNodes(mergingEnabled = true, skipDeactivatedNodes = true)
    }

    private fun SemanticsNode.click() = assertTrue(checkNotNull(config[SemanticsActions.OnClick].action)())
}
