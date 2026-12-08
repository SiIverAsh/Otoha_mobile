package io.github.otoha.mobile

import android.content.ComponentName
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import androidx.core.view.allViews
import io.github.otoha.core.AudioTrack
import io.github.otoha.core.SourceId
import io.github.otoha.core.Subtitle
import io.github.otoha.core.SubtitleCue
import io.github.otoha.core.WorkRef
import io.github.otoha.core.WorkSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w320dp-h1100dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class PlayerSeekLayoutTest {
    private val work = WorkSummary(WorkRef(SourceId.ASMR_ONE, "123456"), "Album")
    private val track = AudioTrack("track", "Opening", "https://media.test/track.mp3")

    @Test
    fun transientSeekBufferingKeepsTheTimelineAndControlsInPlace() {
        val state = mutableStateOf(
            PlaybackUi(connected = true, work = work, tracks = listOf(track), durationMs = 30_000, canSeek = true),
        )

        inspectPlayer(state) { frames, nodes ->
            val initialPositions = nodes().timelinePositions()
            assertFalse(nodes().hasBufferIndicator())

            state.value = state.value.copy(buffering = true, positionMs = 5_000)
            frames.advance(4)

            assertTrue(nodes().hasBufferIndicator())
            assertEquals(initialPositions, nodes().timelinePositions())

            state.value = state.value.copy(buffering = false)
            frames.advance(4)

            assertFalse(nodes().hasBufferIndicator())
            assertEquals(initialPositions, nodes().timelinePositions())
        }
    }

    @Test
    fun seekingToAMultilineSubtitleKeepsTheTimelineAndControlsInPlace() {
        val subtitledTrack = track.copy(subtitle = Subtitle("https://media.test/track.vtt", "vtt"))
        val state = mutableStateOf(
            PlaybackUi(
                connected = true,
                work = work,
                tracks = listOf(subtitledTrack),
                durationMs = 30_000,
                canSeek = true,
            ),
        )
        val cue = "First line\nSecond line\nThird line\nFourth line"

        inspectPlayer(state) { frames, nodes ->
            val initialPositions = nodes().timelinePositions()

            state.value = state.value.copy(positionMs = 5_000, subtitleText = cue)
            frames.advance(4)

            assertTrue(nodes().any {
                it.config.getOrNull(SemanticsProperties.Text)?.singleOrNull()?.text == cue
            })
            assertEquals(initialPositions, nodes().timelinePositions())
        }
    }

    @Test
    fun timelineBodyDragsStayOpenWhileHandleDragsAndOutsideTapsDismiss() {
        val trackWithSubtitles = track.copy(subtitle = Subtitle("https://media.test/track.vtt", "vtt"))
        val cues = List(60) { index ->
            SubtitleCue(index * 1_000L, (index + 1) * 1_000L, "Subtitle $index")
        }
        val state = mutableStateOf(
            PlaybackUi(
                connected = true,
                work = work,
                tracks = listOf(trackWithSubtitles),
                positionMs = 0,
                durationMs = cues.last().endMs,
                canSeek = true,
                canPlayFromSubtitle = true,
                subtitleText = cues.first().text,
                subtitleCues = cues,
            ),
        )

        inspectPlayer(state) { frames, nodes ->
            fun openSheet(): View {
                val card = nodes().single { it.config.getOrNull(SemanticsActions.OnClick)?.label == "查看字幕时间轴" }
                assertTrue(checkNotNull(card.config[SemanticsActions.OnClick].action)())
                frames.advance(64)
                return sheetView()
            }
            val view = openSheet()
            val sheet = checkNotNull(view as? RootForTest)
            val first = sheet.nodes().single { it.hasText(cues.first().text) && SemanticsActions.OnClick in it.config }
            val list = sheet.nodes().single { SemanticsProperties.VerticalScrollAxisRange in it.config }
            assertEquals(0f, list.config[SemanticsProperties.VerticalScrollAxisRange].value(), 0f)
            val end = Offset(view.width / 2f, view.height * 0.95f)
            val titleTop = sheet.nodes().single { it.hasText("字幕时间轴") }.positionInRoot.y
            fun checkBodyDrag(start: Offset) {
                touch(view, frames, start, end) {
                    val title = sheet.nodes().single { it.hasText("字幕时间轴") }
                    assertEquals("Dragging the body moved the sheet", titleTop, title.positionInRoot.y, 1f)
                }
                assertTrue(sheetView() === view)
            }
            val blankBodyPoint = list.boundsInRoot.center
            checkBodyDrag(first.boundsInRoot.center)
            touch(view, frames, blankBodyPoint, Offset(blankBodyPoint.x, list.boundsInRoot.top))
            assertTrue(list.config[SemanticsProperties.VerticalScrollAxisRange].value() > 0f)
            assertTrue(sheetView() === view)
            state.value = state.value.copy(subtitleCues = emptyList())
            frames.advance(8)
            checkBodyDrag(blankBodyPoint)
            touch(view, frames, blankBodyPoint, blankBodyPoint)
            assertTrue(sheetView() === view)

            val handle = sheet.nodes().single { SemanticsActions.Dismiss in it.config }
            touch(view, frames, handle.boundsInRoot.center, handle.boundsInRoot.center)
            assertTrue(sheetView() === view)
            touch(view, frames, handle.boundsInRoot.center, end)
            assertFalse(windowNodes().any { it.hasText("字幕时间轴") })
            assertTrue(nodes().any { it.hasText(cues.first().text) })

            val reopened = openSheet()
            val reopenedSheet = checkNotNull(reopened as? RootForTest)
            val top = reopenedSheet.nodes().single { SemanticsActions.Dismiss in it.config }.boundsInRoot.top
            assertTrue("The scrim must be exposed above the handle", top > 0)
            val outside = Offset(reopened.width / 2f, top / 2)
            touch(reopened, frames, outside, outside)
            assertFalse(windowNodes().any { it.hasText("字幕时间轴") })
        }
    }

    @Test
    fun sourceBadgeUpdatesWhenPlaybackSwitchesSources() {
        val state = mutableStateOf(PlaybackUi(work = work, tracks = listOf(track)))

        inspectPlayer(state) { frames, nodes ->
            nodes().assertVisibleSource("音源 · ASMR.one")

            val asmr18Work = work.copy(ref = WorkRef(SourceId.ASMR18, "allages/rj123456"))
            state.value = state.value.copy(work = asmr18Work)
            frames.advance(4)

            nodes().assertVisibleSource("音源 · ASMR18")
        }
    }

    private fun inspectPlayer(
        state: MutableState<PlaybackUi>,
        inspect: (ComposeTestFrames, () -> List<SemanticsNode>) -> Unit,
    ) {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val activity = controller.get()
        shadowOf(activity.application).declareComponentUnbindable(
            ComponentName(activity, PlaybackService::class.java),
        )
        val player = PlayerConnection(activity, AppStore(activity))
        var composeRoot: RootForTest? = null

        try {
            ComposeTestFrames(activity) {
                val view = LocalView.current
                SideEffect { composeRoot = view as? RootForTest }
                MaterialTheme {
                    val playback = state.value
                    PlayerScreen(
                        state = playback,
                        work = checkNotNull(playback.work),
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
                        modifier = Modifier.padding(horizontal = 24.dp),
                    )
                }
            }.use { frames ->
                frames.advance(24)
                inspect(frames) {
                    checkNotNull(composeRoot).semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)
                }
            }
        } finally {
            player.close()
            controller.pause().stop().destroy()
        }
    }

    private fun List<SemanticsNode>.assertVisibleSource(label: String) {
        val source = single { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.any { it.text.startsWith("音源 · ") } == true
        }
        assertEquals(label, source.config[SemanticsProperties.Text].single().text)
        assertTrue(source.boundsInRoot.width > 0f)
        assertTrue(source.boundsInRoot.height > 0f)
    }

    private fun List<SemanticsNode>.timelinePositions(): List<Offset> =
        listOf("播放进度", "倒退 5 秒", "快进 5 秒").map { description ->
            single { it.config.getOrNull(SemanticsProperties.ContentDescription) == listOf(description) }
                .positionInRoot
        }

    private fun sheetView(): View = WindowInspector.getGlobalWindowViews().asSequence().flatMap { it.allViews }
        .single { it is RootForTest && it.nodes().any { node -> node.hasText("字幕时间轴") } }

    private fun windowNodes(): List<SemanticsNode> = WindowInspector.getGlobalWindowViews().asSequence()
        .flatMap { it.allViews }.filterIsInstance<RootForTest>().flatMap { it.nodes() }.toList()

    private fun RootForTest.nodes(): List<SemanticsNode> {
        measureAndLayoutForTest()
        return semanticsOwner.getAllSemanticsNodes(mergingEnabled = true, skipDeactivatedNodes = true)
    }

    private fun touch(view: View, frames: ComposeTestFrames, start: Offset, end: Offset, beforeRelease: () -> Unit = {}) {
        val downTime = SystemClock.uptimeMillis()
        fun send(action: Int, point: Offset) {
            val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, point.x, point.y, 0)
            try {
                view.dispatchTouchEvent(event)
            } finally {
                event.recycle()
            }
            frames.advance(1)
        }
        send(MotionEvent.ACTION_DOWN, start)
        if (start != end) {
            for (step in 1..8) send(MotionEvent.ACTION_MOVE, start + (end - start) * (step / 8f))
        }
        beforeRelease()
        send(MotionEvent.ACTION_UP, end)
        frames.advance(64)
    }

    private fun SemanticsNode.hasText(text: String): Boolean =
        config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true

    private fun List<SemanticsNode>.hasBufferIndicator(): Boolean = any {
        it.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo) == ProgressBarRangeInfo.Indeterminate
    }
}
