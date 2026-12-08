package io.github.otoha.mobile

import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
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
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkMetadata
import io.github.otoha.core.WorkRef
import io.github.otoha.core.WorkSummary
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h720dp")
@LooperMode(LooperMode.Mode.PAUSED)
class WorkMetadataBubbleTest {
    @Test
    fun asmr18CardShowsKnownOrLoadedActorsBesideTheirOwnWorkNumber() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val first = WorkSummary(WorkRef(SourceId.ASMR18, "allages/rj123456"), "雨音", "RJ123456")
        val second = WorkSummary(WorkRef(SourceId.ASMR18, "allages/rj234567"), "波音", "RJ234567")
        val credits = CompletableDeferred<WorkMetadataResult>()
        val requests = mutableListOf<WorkRef>()
        val load: suspend (WorkSummary) -> WorkMetadataResult = { requested ->
            requests += requested.ref
            if (requested.ref == first.ref) credits.await() else WorkMetadataResult.Unavailable
        }
        var work by mutableStateOf(first)
        var composeRoot: RootForTest? = null
        try {
            ComposeTestFrames(controller.get()) {
                val view = LocalView.current
                SideEffect { composeRoot = view as? RootForTest }
                CompositionLocalProvider(LocalWorkMetadataLoader provides load) {
                    MaterialTheme { WorkCard(work) {} }
                }
            }.use { frames ->
                frames.advance(24)
                val root = checkNotNull(composeRoot)
                assertTrue(root.nodes().any { it.hasText("RJ123456") })
                assertEquals(listOf(first.ref), requests)

                credits.complete(WorkMetadataResult.Loaded(WorkMetadata(actors = listOf("Mio", "Rin"))))
                frames.advance(24)
                assertTrue(root.nodes().any { it.hasText("RJ123456 · Mio / Rin") })

                work = second
                frames.advance(24)
                assertTrue(root.nodes().any { it.hasText("RJ234567") })
                assertFalse(root.nodes().any { it.hasText("RJ123456 · Mio / Rin") })
                assertEquals(listOf(first.ref, second.ref), requests)

                work = first.copy(actors = listOf("Nagi"))
                frames.advance(24)
                assertTrue(root.nodes().any { it.hasText("RJ123456 · Nagi") })
                assertEquals(listOf(first.ref, second.ref), requests)
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun longPressShowsWorkMetadataAndShortPressStillOpensDetails() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val work = WorkSummary(
            WorkRef(SourceId.ASMR_ONE, "123456"), "雨音", circle = "灯工房", tags = listOf("环境音"),
        )
        val credits = CompletableDeferred<WorkMetadataResult>()
        val requests = mutableListOf<WorkSummary>()
        val load: suspend (WorkSummary) -> WorkMetadataResult = { pressedWork ->
            requests.add(pressedWork)
            credits.await()
        }
        var opens = 0
        var composeRoot: RootForTest? = null
        try {
            ComposeTestFrames(controller.get()) {
                val view = LocalView.current
                SideEffect { composeRoot = view as? RootForTest }
                CompositionLocalProvider(LocalWorkMetadataLoader provides load) {
                    MaterialTheme { WorkCard(work) { opens++ } }
                }
            }.use { frames ->
                frames.advance(24)
                assertTrue(requests.isEmpty())
                val root = checkNotNull(composeRoot)
                val card = root.nodes().single { it.hasText(work.title) }
                assertEquals("查看作品资料", card.config[SemanticsActions.OnLongClick].label)
                val view = checkNotNull(root as? View)
                touch(card, view, ViewConfiguration.getLongPressTimeout().toLong() + 50)
                frames.advance(24)
                assertEquals(listOf(work), requests)
                assertTrue(popupHas(work.circle))
                assertTrue(popupHas("正在读取署名…"))
                assertEquals(0, opens)
                val metadata = WorkMetadata(
                    illustrators = listOf("Mio", "Nagi"),
                    scenarioWriters = listOf("Rin"),
                    tags = listOf("環境音"),
                )
                credits.complete(WorkMetadataResult.Loaded(metadata))
                frames.advance(24)
                assertTrue(popupHas("画师"))
                assertTrue(popupHas("Mio / Nagi"))
                assertTrue(popupHas("Rin"))
                assertTrue(popupHas("环境音"))
                assertFalse(popupHas("環境音"))
                clickPopup("关闭")
                frames.advance(24)
                assertTrue(popupNodes().isEmpty())
                touch(card, view, 0)
                frames.advance(24)
                assertEquals(1, opens)
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun failedLookupCanRetryAndChangingWorkDismissesTheOldBubble() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val firstWork = WorkSummary(WorkRef(SourceId.ASMR_ONE, "123456"), "雨音")
        val releaseDate = "2024-12-10"
        val loadDate: suspend (WorkSummary) -> String? = { releaseDate }
        var work by mutableStateOf(firstWork)
        var requests = 0
        val load: suspend (WorkSummary) -> WorkMetadataResult = {
            requests++
            when {
                it != firstWork -> WorkMetadataResult.Unavailable
                requests == 1 -> WorkMetadataResult.Failed
                else -> WorkMetadataResult.Loaded(WorkMetadata())
            }
        }
        var composeRoot: RootForTest? = null
        try {
            ComposeTestFrames(controller.get()) {
                val view = LocalView.current
                SideEffect { composeRoot = view as? RootForTest }
                CompositionLocalProvider(LocalWorkMetadataLoader provides load, LocalWorkReleaseDateLoader provides loadDate) {
                    MaterialTheme { WorkCard(work) {} }
                }
            }.use { frames ->
                frames.advance(24)
                fun longClick() {
                    val card = checkNotNull(composeRoot).nodes().single { it.hasText(work.title) }
                    assertTrue(checkNotNull(card.config[SemanticsActions.OnLongClick].action)())
                    frames.advance(24)
                }
                longClick()
                assertTrue(popupHas("作品署名读取失败"))
                clickPopup("重试")
                frames.advance(24)
                assertEquals(2, requests)
                assertTrue(popupHas("未标注"))

                work = WorkSummary(WorkRef(SourceId.ASMR18, "allages/rj234567"), "波音")
                frames.advance(24)
                assertTrue(popupNodes().isEmpty())
                assertEquals(3, requests)
                longClick()
                assertTrue(popupHas("暂无商品资料"))
                assertEquals(3, requests)
                assertTrue(popupHas(releaseDate))
                assertFalse(popupHas("未标注"))
                assertFalse(popupHas("重试"))
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun touch(node: SemanticsNode, view: View, holdMs: Long) {
        val center = node.boundsInRoot.center
        val downTime = SystemClock.uptimeMillis()
        fun send(action: Int) {
            val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, center.x, center.y, 0)
            try {
                view.dispatchTouchEvent(event)
            } finally {
                event.recycle()
            }
        }
        send(MotionEvent.ACTION_DOWN)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(holdMs))
        send(MotionEvent.ACTION_UP)
    }

    private fun popupHas(text: String): Boolean = popupNodes().any { it.hasText(text) }

    private fun clickPopup(label: String) {
        val node = popupNodes().single { it.hasText(label) }
        assertTrue(checkNotNull(node.config[SemanticsActions.OnClick].action)())
    }

    private fun popupNodes(): List<SemanticsNode> = WindowInspector.getGlobalWindowViews()
        .filterIsInstance<AbstractComposeView>()
        .mapNotNull { it.getChildAt(0) as? RootForTest }
        .flatMap { root ->
            root.measureAndLayoutForTest()
            root.nodes()
        }

    private fun RootForTest.nodes(): List<SemanticsNode> =
        semanticsOwner.getAllSemanticsNodes(mergingEnabled = true, skipDeactivatedNodes = true)

    private fun SemanticsNode.hasText(value: String): Boolean =
        config.getOrNull(SemanticsProperties.Text)?.any { it.text == value } == true
}
