package io.github.otoha.mobile

import android.content.ComponentName
import android.view.ViewGroup
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.core.view.descendants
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w320dp-h800dp")
@LooperMode(LooperMode.Mode.PAUSED)
class PlayerCoverPreviewTest {
    @Test
    fun tappingRecordOpensDismissiblePreviewAndChangingWorkClearsIt() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val activity = controller.get()
        shadowOf(activity.application).declareComponentUnbindable(ComponentName(activity, PlaybackService::class.java))
        val player = PlayerConnection(activity, AppStore(activity))
        val album = WorkSummary(
            ref = WorkRef(SourceId.ASMR_ONE, "1"),
            title = "Album",
            coverUrl = "android.resource://${activity.packageName}/${R.drawable.ic_otoha}",
        )
        var work by mutableStateOf(album)

        try {
            ComposeTestFrames(activity) {
                MaterialTheme {
                    PlayerScreen(
                        state = PlaybackUi(work = work),
                        work = work,
                        player = player,
                        incognito = false,
                        sleepTimer = SleepTimer.Off,
                        onSleep = {},
                        retrying = false,
                        onRetry = {},
                        favorite = false,
                        onFavorite = {},
                        onOpenDetail = {},
                        onFacet = {},
                    )
                }
            }.use { frames ->
                frames.advance(24)
                fun openPreview(): ComponentDialog {
                    activity.window.nodeWithDescription("作品封面").click()
                    frames.advance(12)
                    val preview = checkNotNull(ShadowDialog.getLatestDialog() as? ComponentDialog)
                    assertTrue(preview.isShowing)
                    return preview
                }

                val record = activity.window.nodeWithDescription("作品封面")
                val recordBounds = record.boundsInRoot
                assertTrue(recordBounds.width > 0f)
                assertEquals(recordBounds.width, recordBounds.height, 1f)

                val preview = openPreview()
                val previewWindow = checkNotNull(preview.window)
                assertTrue(previewWindow.nodeWithDescription("完整作品封面").boundsInRoot.width > 0f)
                val close = previewWindow.nodes().single { node ->
                    node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "关闭" } == true
                }
                close.click()
                frames.advance(12)
                assertFalse(preview.isShowing)

                val backPreview = openPreview()
                backPreview.onBackPressedDispatcher.onBackPressed()
                frames.advance(12)
                assertFalse(backPreview.isShowing)

                val reopened = openPreview()
                work = album.copy(ref = album.ref.copy(id = "2"))
                frames.advance(12)
                assertFalse(reopened.isShowing)

                work = work.copy(coverUrl = "")
                frames.advance(12)
                val placeholder = activity.window.nodeWithDescription("暂无作品封面")
                assertEquals(recordBounds, placeholder.boundsInRoot)
                assertNull(placeholder.config.getOrNull(SemanticsActions.OnClick))
            }
        } finally {
            player.close()
            controller.pause().stop().destroy()
        }
    }

    private fun Window.nodes(): List<SemanticsNode> {
        val content = checkNotNull(findViewById<ViewGroup>(android.R.id.content))
        val root = content.descendants.filterIsInstance<RootForTest>().single()
        root.measureAndLayoutForTest()
        return root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true, skipDeactivatedNodes = true)
    }

    private fun Window.nodeWithDescription(description: String): SemanticsNode = nodes().single {
        it.config.getOrNull(SemanticsProperties.ContentDescription) == listOf(description)
    }

    private fun SemanticsNode.click() {
        assertTrue(checkNotNull(config[SemanticsActions.OnClick].action)())
    }
}
