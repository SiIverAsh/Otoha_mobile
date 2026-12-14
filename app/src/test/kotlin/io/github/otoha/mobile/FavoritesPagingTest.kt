package io.github.otoha.mobile

import android.content.ComponentName
import android.view.ViewGroup
import android.view.Window
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.core.view.descendants
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.otoha.core.ContentRating
import io.github.otoha.core.PlaybackSnapshot
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkRef
import java.time.LocalDate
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
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h1000dp")
@LooperMode(LooperMode.Mode.PAUSED)
class FavoritesPagingTest {
    private val app = checkNotNull(RuntimeEnvironment.getApplication() as? OtohaApplication)
    private val source = MainViewModelSourceTest.TestSource(SourceId.ASMR_ONE, "123456", "https://one.test/audio.mp3")

    @Test
    fun pagesVisibleFavoritesAndReturnsToTheLastValidPageAfterRemoval() {
        val works = (1..61).map { id ->
            source.work.copy(
                ref = WorkRef(source.source, id.toString()),
                title = "作品$id",
                releaseDate = LocalDate.ofYearDay(2025, id).toString(),
            )
        }
        works.asReversed().forEach(app.store::toggleFavorite)
        app.store.toggleFavorite(source.work.copy(rating = ContentRating.UNKNOWN))

        withLibrary { window, frames ->
            window.node("收藏").click()
            frames.advance(24)
            window.node("作品1")
            assertTrue(SemanticsProperties.Disabled in window.node("上一页").config)
            window.node("第 1 页").click()
            frames.advance(24)
            val dialog = checkNotNull(ShadowDialog.getLatestDialog()?.window)
            dialog.enterPage("4")
            frames.advance(12)
            assertTrue(SemanticsProperties.Disabled in dialog.node("跳转").config)
            dialog.enterPage("3")
            frames.advance(12)
            dialog.node("跳转").click()
            frames.advance(24)
            window.node("作品61")
            assertTrue(SemanticsProperties.Disabled in window.node("下一页").config)

            window.node("播放列表").click()
            frames.advance(24)
            window.node("收藏作品").click()
            frames.advance(24)
            window.node("第 3 页")
            app.store.toggleFavorite(works.last())
            frames.advance(24)
            window.node("第 2 页")
            window.node("作品31")
            assertTrue(SemanticsProperties.Disabled in window.node("下一页").config)
            window.node("上一页").click()
            frames.advance(24)
            window.node("作品1")
            assertFalse(SemanticsProperties.Disabled in window.node("下一页").config)
            window.node("下一页").click()
            frames.advance(24)
            window.node("作品31")

            window.node("默认排序").click()
            frames.advance(24)
            val menu = WindowInspector.getGlobalWindowViews().filterIsInstance<AbstractComposeView>()
                .mapNotNull { it.getChildAt(0) as? RootForTest }.single()
            menu.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true, skipDeactivatedNodes = true)
                .single { it.hasText("发售时间 · 由新到旧") }.click()
            frames.advance(24)
            window.node("第 1 页")
            window.node("作品60")
        }
    }

    @Test
    fun recentAndFavoritesKeepSeparatePagesUntilHistoryIsCleared() {
        val token = app.store.beginPlayback()
        for (id in 31 downTo 1) {
            val work = source.work.copy(ref = WorkRef(source.source, "$id"), title = "记录$id")
            val snapshot = PlaybackSnapshot(work, source.detail.tracks, index = 0, positionMs = 0L)
            app.store.savePlayback(snapshot, token, isPlaying = false)
        }
        app.store.toggleFavorite(source.work)

        withLibrary { window, frames ->
            window.node("最近").click()
            frames.advance(24)
            window.node("接着听")
            window.node("声优与社团周榜 ›")
            window.node("第 1 页")
            window.node("下一页").click()
            frames.advance(24)
            window.node("记录31")
            assertTrue(window.nodes().none { it.hasText("记录30") })
            assertTrue(SemanticsProperties.Disabled in window.node("下一页").config)

            window.node("收藏").click()
            frames.advance(24)
            window.node("第 1 页")
            window.node("最近").click()
            frames.advance(24)
            window.node("第 2 页")
            window.node("记录31")

            app.store.clearHistory()
            frames.advance(24)
            window.node("开始播放后会在这里留下记录")
            assertTrue(window.nodes().none { it.hasText("下一页") })
        }
    }

    private fun withLibrary(test: (Window, ComposeTestFrames) -> Unit) {
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        app.store.setIncognito(value = true)
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        try {
            val activity = controller.get()
            val factory = viewModelFactory {
                initializer {
                    MainViewModel(app, { source }, Dispatchers.Unconfined,
                        fetchWorkMetadata = { null }, fetchWorkReleaseDate = { null })
                }
            }
            val vm = ViewModelProvider.create(activity.viewModelStore, factory)[MainViewModel::class]
            ComposeTestFrames(activity) { MaterialTheme { OtohaApp(vm) } }.use { frames ->
                frames.advance(24)
                test(activity.window, frames)
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun Window.nodes(): List<SemanticsNode> {
        val content = checkNotNull(findViewById<ViewGroup>(android.R.id.content))
        val root = content.descendants.filterIsInstance<RootForTest>().single()
        root.measureAndLayoutForTest()
        return root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true, skipDeactivatedNodes = true)
    }

    private fun Window.node(text: String): SemanticsNode = nodes().single { it.hasText(text) }

    private fun SemanticsNode.hasText(text: String): Boolean =
        config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true

    private fun Window.enterPage(value: String) {
        val field = nodes().single { SemanticsActions.SetText in it.config }
        assertTrue(checkNotNull(field.config[SemanticsActions.SetText].action)(AnnotatedString(value)))
    }

    private fun SemanticsNode.click() = assertTrue(checkNotNull(config[SemanticsActions.OnClick].action)())
}
