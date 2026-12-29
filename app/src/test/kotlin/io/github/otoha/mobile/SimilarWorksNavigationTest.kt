package io.github.otoha.mobile

import android.content.ComponentName
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.core.view.descendants
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkRef
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h1200dp")
@LooperMode(LooperMode.Mode.PAUSED)
class SimilarWorksNavigationTest {
    @Test
    fun scrollingPastTracksLoadsSimilarWorksAndBackReturnsThroughTheOriginalDetail() {
        val app = checkNotNull(RuntimeEnvironment.getApplication() as? OtohaApplication)
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        val source = MainViewModelSourceTest.TestSource(SourceId.ASMR_ONE, "123456", "https://one.test/audio.mp3")
        val original = source.work.copy(facets = listOf(source.tag))
        val related = original.copy(
            ref = WorkRef(source.source, "234567"),
            title = "Related work",
            workNumber = "RJ234567",
        )
        val tracks = (1..32).map { source.detail.tracks.single().copy(id = "track-$it", title = "Track $it") }
        val details = mapOf(
            original.ref to source.detail.copy(summary = original, tracks = tracks),
            related.ref to source.detail.copy(summary = related),
        )
        source.pageWorks = listOf(original)
        source.taggedPages = mapOf(1 to listOf(original, related))
        source.failedFilteredPage = 1
        source.loadDetail = { details.getValue(source.detailRequests.last()) }
        val factory = viewModelFactory {
            initializer { MainViewModel(app, { source }, Dispatchers.Unconfined, fetchWorkMetadata = { null }) }
        }
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        try {
            val activity = controller.get()
            val vm = ViewModelProvider.create(activity.viewModelStore, factory)[MainViewModel::class]
            ComposeTestFrames(activity) { OtohaApp(vm) }.use { frames ->
                frames.advance(36)
                val content = activity.requireViewById<ViewGroup>(android.R.id.content)
                val root = content.descendants.filterIsInstance<RootForTest>().single()
                root.node(original.title).click()
                frames.advance(36)
                assertEquals(original.ref, vm.state.value.detail?.summary?.ref)
                assertTrue(source.filteredRequests.isEmpty())

                val list = root.nodes().single { SemanticsActions.ScrollToIndex in it.config }
                assertTrue(checkNotNull(list.config[SemanticsActions.ScrollToIndex].action)(tracks.lastIndex))
                frames.advance(36)
                root.node("相似作品加载失败")
                assertTrue(root.node(tracks.last().title).boundsInRoot.height > 0f)
                source.failedFilteredPage = null
                root.node("重试").click()
                frames.advance(36)
                assertEquals(listOf(original.ref), source.detailRequests)
                val heading = root.node("相似作品")
                assertTrue(heading.boundsInRoot.top >= root.node(tracks.last().title).boundsInRoot.bottom)
                root.node(related.title).click()
                frames.advance(36)
                assertEquals(related.ref, vm.state.value.detail?.summary?.ref)

                activity.onBackPressedDispatcher.onBackPressed()
                frames.advance(36)
                assertEquals(original.ref, vm.state.value.detail?.summary?.ref)
                assertTrue(root.node(tracks.last().title).boundsInRoot.height > 0f)
                activity.onBackPressedDispatcher.onBackPressed()
                frames.advance(36)
                assertNull(vm.state.value.detail)
                assertTrue(SemanticsActions.OnClick in root.node(original.title).config)
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun RootForTest.nodes(): List<SemanticsNode> =
        semanticsOwner.getAllSemanticsNodes(mergingEnabled = true, skipDeactivatedNodes = true)

    private fun RootForTest.node(label: String): SemanticsNode = nodes().single { node ->
        node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true
    }

    private fun SemanticsNode.click() = assertTrue(checkNotNull(config[SemanticsActions.OnClick].action)())
}
