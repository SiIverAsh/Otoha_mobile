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
import io.github.otoha.core.BrowseFilters
import io.github.otoha.core.FacetKind
import io.github.otoha.core.FacetValue
import io.github.otoha.core.FilterMemberRetry
import io.github.otoha.core.ReleaseOrder
import io.github.otoha.core.SeriesMemberRetry
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkRef
import io.github.otoha.core.WorkSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    @Config(qualifiers = "w360dp-h1400dp")
    fun discoveryKeepsTheSelectedAlbumAndItsMemberOrderWhenSortingByReleaseDate() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val older = first.copy(releaseDate = "2024-01-01")
        val newer = second.copy(releaseDate = "2025-01-01")
        var catalog by mutableStateOf(MainUi(
            filters = BrowseFilters(listOf(series)),
            catalog = CatalogUi(works = listOf(older, newer), page = 1),
            asmrOneReleaseOrder = ReleaseOrder.ASCENDING,
        ))
        var root: RootForTest? = null
        try {
            ComposeTestFrames(controller.get()) {
                val view = LocalView.current
                SideEffect { root = view as? RootForTest }
                MaterialTheme {
                    CatalogScreen(
                        state = catalog, gridState = rememberLazyGridState(), restricted = true,
                        onSource = {}, onCategory = {}, onOpen = {}, onPage = {}, onPickFacet = {},
                        onRemoveFacet = {}, onClearFacets = {}, onDisplaySettings = {}, onRetryMissingWorks = {},
                        recommendations = emptyList(), onReleaseOrder = {},
                    )
                }
            }.use { frames ->
                frames.advance(24)
                val grid = checkNotNull(root)
                fun assertAlbumOrder(left: WorkSummary, right: WorkSummary) {
                    assertTrue(grid.node(series.name).hasText("本页 2 部 · ASMR.one"))
                    assertTrue(grid.node(left.title).boundsInRoot.left < grid.node(right.title).boundsInRoot.left)
                }
                assertAlbumOrder(older, newer)
                catalog = catalog.copy(
                    catalog = catalog.catalog.copy(works = listOf(newer, older)),
                    asmrOneReleaseOrder = ReleaseOrder.DESCENDING,
                )
                frames.advance(24)
                assertAlbumOrder(newer, older)
                catalog = catalog.copy(filters = BrowseFilters())
                frames.advance(24)
                assertFalse(grid.nodes().any { it.hasText(series.name) })
                assertTrue(grid.node(newer.title).boundsInRoot.left < grid.node(older.title).boundsInRoot.left)
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h1400dp")
    fun missingWorksCanBeRetriedWithoutHidingLoadedMembersOrReloadingThePage() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val loaded = first.copy(workNumber = "RJ000001")
        val missing = "RJ000002"
        var catalog by mutableStateOf(CatalogUi(
            page = 1, seriesRetry = SeriesMemberRetry(listOf(missing), listOf(missing)),
        ))
        var retries = 0
        val pageRequests = mutableListOf<Int>()
        var root: RootForTest? = null
        try {
            ComposeTestFrames(controller.get()) {
                val view = LocalView.current
                SideEffect { root = view as? RootForTest }
                MaterialTheme {
                    CatalogScreen(
                        state = MainUi(filters = BrowseFilters(listOf(series)), catalog = catalog),
                        gridState = rememberLazyGridState(), restricted = true,
                        onSource = {}, onCategory = {}, onOpen = {}, onPage = { pageRequests += it },
                        onPickFacet = {}, onRemoveFacet = {}, onClearFacets = {}, onDisplaySettings = {},
                        recommendations = emptyList(), onReleaseOrder = {}, onRetryMissingWorks = { retries++ },
                    )
                }
            }.use { frames ->
                frames.advance(24)
                val grid = checkNotNull(root)
                val failureMessage = "本页有 1 部系列作品加载失败"
                val retryLabel = "重试失败作品"
                assertTrue(grid.nodes().any { it.hasText(failureMessage) })
                assertFalse(grid.nodes().any { it.hasText("本页没有符合当前条件的作品") })
                grid.node(retryLabel).click()
                assertEquals(1, retries)
                assertTrue(pageRequests.isEmpty())

                catalog = catalog.copy(
                    works = listOf(loaded),
                    seriesRetry = SeriesMemberRetry(listOf(loaded.workNumber, missing), listOf(missing)),
                )
                frames.advance(24)
                assertTrue(grid.nodes().any { it.hasText(loaded.title) })
                assertTrue(grid.nodes().any { it.hasText(failureMessage) })
                grid.node(retryLabel).click()
                assertEquals(2, retries)
                assertTrue(pageRequests.isEmpty())

                catalog = catalog.copy(seriesRetry = null)
                frames.advance(24)
                assertFalse(grid.nodes().any { it.hasText(failureMessage) || it.hasText(retryLabel) })

                val failed = single.copy(ref = WorkRef(SourceId.ASMR18, "allages/rj123456"))
                val tag = FacetValue(SourceId.ASMR18, FacetKind.TAG, "asmr", "ASMR")
                catalog = CatalogUi(
                    page = 1,
                    filterRetry = FilterMemberRetry(listOf(failed.ref.key), listOf(failed), listOf(tag)),
                )
                frames.advance(24)
                assertTrue(grid.nodes().any { it.hasText("本页有 1 部作品未能完成筛选") })
                assertFalse(grid.nodes().any { it.hasText("本页没有符合当前条件的作品") })
                grid.node(retryLabel).click()
                assertEquals(3, retries)
                assertTrue(pageRequests.isEmpty())
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun selectedAlbumSpansBothColumnsAndKeepsItsExpansionWhenReturningFromDetail() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        var root: RootForTest? = null
        var opened: WorkSummary? = null
        var browsing by mutableStateOf(true)
        try {
            ComposeTestFrames(controller.get()) {
                val view = LocalView.current
                SideEffect { root = view as? RootForTest }
                MaterialTheme {
                    val listState = rememberSaveableStateHolder()
                    if (browsing) listState.SaveableStateProvider("catalog") {
                        WorkGrid(rememberLazyGridState()) {
                            workGridItems(
                                works = listOf(first, single, second),
                                onOpen = { opened = it; browsing = false },
                                selectedSeries = series,
                            )
                        }
                    }
                }
            }.use { frames ->
                frames.advance(24)
                val grid = checkNotNull(root)
                val header = grid.node(series.name)
                assertTrue(header.hasText("本页 2 部 · ASMR.one"))
                assertEquals("已展开", header.config[SemanticsProperties.StateDescription])
                assertTrue(header.boundsInRoot.width > grid.node(single.title).boundsInRoot.width)
                header.click()
                frames.advance(36)
                assertFalse(grid.nodes().any { it.hasText(first.title) })
                grid.node(single.title).click()
                assertEquals(single, opened)
                frames.advance(2)
                browsing = true
                frames.advance(24)
                assertEquals("已折叠", grid.node(series.name).config[SemanticsProperties.StateDescription])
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
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun worksKeepTheirOrderAndOpenIndividuallyUnlessTheirSeriesIsSelected() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val otherSeries = series.copy(source = SourceId.ASMR18)
        val otherWork = WorkSummary(WorkRef(otherSeries.source, "1"), "別の雨", facets = listOf(otherSeries))
        val opened = mutableListOf<WorkSummary>()
        var selected by mutableStateOf<FacetValue?>(null)
        var root: RootForTest? = null
        try {
            ComposeTestFrames(controller.get()) {
                val view = LocalView.current
                SideEffect { root = view as? RootForTest }
                MaterialTheme {
                    WorkGrid(rememberLazyGridState()) {
                        workGridItems(
                            works = listOf(first, otherWork, second),
                            onOpen = { opened += it },
                            selectedSeries = selected,
                        )
                    }
                }
            }.use { frames ->
                frames.advance(24)
                val grid = checkNotNull(root)
                assertFalse(grid.nodes().any { it.hasText(series.name) })
                assertTrue(grid.node(first.title).boundsInRoot.left < grid.node(otherWork.title).boundsInRoot.left)
                assertTrue(grid.node(otherWork.title).boundsInRoot.top < grid.node(second.title).boundsInRoot.top)
                grid.node(first.title).click()
                assertEquals(listOf(first), opened)
                selected = series
                frames.advance(36)
                assertTrue(grid.node(series.name).hasText("本页 2 部 · ASMR.one"))
                grid.node(series.name).click()
                frames.advance(36)
                assertFalse(grid.nodes().any { it.hasText(first.title) || it.hasText(second.title) })
                grid.node(otherWork.title).click()
                assertEquals(listOf(first, otherWork), opened)

                selected = otherSeries
                frames.advance(36)
                val otherAlbum = grid.node(otherSeries.name)
                assertTrue(otherAlbum.hasText("本页 1 部 · ASMR18"))
                assertEquals("已展开", otherAlbum.config[SemanticsProperties.StateDescription])

                selected = null
                frames.advance(36)
                assertFalse(grid.nodes().any { it.hasText(series.name) })
                grid.node(second.title).click()
                assertEquals(listOf(first, otherWork, second), opened)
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
