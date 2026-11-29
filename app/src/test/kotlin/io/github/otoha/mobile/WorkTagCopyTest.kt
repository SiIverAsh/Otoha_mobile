package io.github.otoha.mobile

import android.content.ClipboardManager
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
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
import io.github.otoha.core.WorkDetail
import io.github.otoha.core.WorkRef
import io.github.otoha.core.WorkSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
@Config(sdk = [36], qualifiers = "w412dp-h1200dp")
@LooperMode(LooperMode.Mode.PAUSED)
class WorkTagCopyTest {
    private val tag = FacetValue(SourceId.ASMR_ONE, FacetKind.TAG, "1", "雨音 · 助眠")
    private val work = WorkSummary(
        ref = WorkRef(SourceId.ASMR_ONE, "123456"),
        title = "雨夜",
        tags = listOf(tag.name),
        facets = listOf(tag),
    )

    @Test
    fun detailTagLongPressCopiesTheLabelAndTapStillFilters() {
        var selected: FacetValue? = null
        inspectTag({
            DetailScreen(WorkDetail(work, emptyList()), false, true, {}, { selected = it }, {})
        }) { node, clipboard, view ->
            longPress(node, view)
            assertEquals(tag.name, clipboard.primaryClip?.getItemAt(0)?.text?.toString())
            assertNull(selected)
            assertTrue(checkNotNull(node.config[SemanticsActions.OnClick].action)())
            assertEquals(tag, selected)
        }
    }

    @Test
    fun playerTagLongPressCopiesTheLabelAndTapStillFilters() {
        var selected: FacetValue? = null
        inspectTag({
            AudioInfoCard(work, PlaybackUi(), onFacet = { selected = it })
        }) { node, clipboard, _ ->
            assertCopied(node, clipboard)
            assertNull(selected)
            assertTrue(checkNotNull(node.config[SemanticsActions.OnClick].action)())
            assertEquals(tag, selected)
        }
    }

    @Test
    fun detailAndPlayerTagsWithoutFilterMetadataCanStillBeCopied() {
        val plainWork = work.copy(tags = listOf(tag.name, "環境音"), facets = emptyList())
        inspectTag({
            DetailScreen(WorkDetail(plainWork, emptyList()), false, true, {}, {}, {})
        }) { node, clipboard, view ->
            longPress(node, view)
            assertEquals(tag.name, clipboard.primaryClip?.getItemAt(0)?.text?.toString())
            assertNull(node.config.getOrNull(SemanticsActions.OnClick))
        }
        inspectTag({
            AudioInfoCard(plainWork, PlaybackUi())
        }) { node, clipboard, _ ->
            assertCopied(node, clipboard)
            assertNull(node.config.getOrNull(SemanticsActions.OnClick))
        }
    }

    private fun assertCopied(node: SemanticsNode, clipboard: ClipboardManager) {
        val copy = node.config.getOrNull(SemanticsActions.OnLongClick)?.action
        assertNotNull("The tag needs a long-press action", copy)
        assertTrue(checkNotNull(copy)())
        assertEquals(tag.name, clipboard.primaryClip?.getItemAt(0)?.text?.toString())
    }

    private fun longPress(node: SemanticsNode, view: View) {
        val point = node.boundsInRoot.center
        val downTime = SystemClock.uptimeMillis()
        fun sendEvent(action: Int) {
            val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, point.x, point.y, 0)
            try {
                view.dispatchTouchEvent(event)
            } finally {
                event.recycle()
            }
        }

        sendEvent(MotionEvent.ACTION_DOWN)
        val holdTimeMs = ViewConfiguration.getLongPressTimeout().toLong() + 50
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(holdTimeMs))
        sendEvent(MotionEvent.ACTION_UP)
    }

    private fun inspectTag(
        content: @Composable () -> Unit,
        inspect: (SemanticsNode, ClipboardManager, View) -> Unit,
    ) {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        var composeRoot: RootForTest? = null
        try {
            val activity = controller.get()
            val clipboard = checkNotNull(activity.getSystemService(ClipboardManager::class.java))
            clipboard.clearPrimaryClip()
            ComposeTestFrames(activity) {
                val view = LocalView.current
                SideEffect { composeRoot = view as? RootForTest }
                MaterialTheme(content = content)
            }.use { frames ->
                frames.advance(24)
                val root = checkNotNull(composeRoot)
                val node = root.semanticsOwner
                    .getAllSemanticsNodes(mergingEnabled = true, skipDeactivatedNodes = true)
                    .single {
                        it.config.getOrNull(SemanticsProperties.Text)?.singleOrNull()?.text == tag.name
                    }
                inspect(node, clipboard, checkNotNull(root as? View))
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
