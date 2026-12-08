package io.github.otoha.mobile

import android.content.ComponentName
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LongState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
class PlayerTextLayoutTest {
    private val cues = List(60) { index ->
        val secondStartMs = index * 1_000L
        SubtitleCue(secondStartMs + 125, secondStartMs + 750, "Subtitle $index")
    }

    @Test
    fun longTrackAndWorkTitlesKeepAllTextOnOneLine() {
        val title = "静かな午後のひと休み、窓辺で雨音を聞きながら\n一緒に耳かきとマッサージ\nおやすみまでの特別な時間"
        val track = "Track 01 — A quiet evening by the window with a soft voice, rain sounds, and a bedtime story"

        inspectPlayer(title, track) { nodes ->
            for (text in listOf(title.replace('\n', ' '), track)) {
                val layout = nodes.single { it.text() == text }.textLayout()
                assertEquals("Expected one line for $text", 1, layout.lineCount)
                assertFalse("Expected no ellipsis for $text", layout.isLineEllipsized(0))
                assertEquals("Expected the layout to contain all of $text", text.length, layout.getLineEnd(0))
            }
        }
    }

    @Test
    fun identicalTrackAndWorkTitleAppearsOnlyOnce() {
        val title = "雨夜安眠"

        inspectPlayer(title, title) { nodes ->
            assertEquals(1, nodes.count { it.text() == title })
        }
    }

    @Test
    fun subtitlesUseReadableSpacingAndPreserveEveryLine() {
        val cue = "おやすみ\n晚安\nGood night"

        inspectPlayer("雨夜安眠", "Opening", subtitleText = cue) { nodes ->
            val layout = nodes.single { it.text() == cue }.textLayout()
            assertEquals(3, layout.lineCount)
            assertEquals(28.sp, layout.layoutInput.style.lineHeight)
            assertFalse(layout.hasVisualOverflow)
        }
    }

    @Test
    fun subtitleTimelineFollowsPlaybackAndBackwardSeeksAcrossOffscreenCues() {
        val position = mutableLongStateOf(cues[17].startMs)

        inspectTimeline(position) { frames, _, nodes ->
            for (index in listOf(17, 46, 3)) {
                position.longValue = cues[index].startMs
                frames.advance(90)
                val subtitle = nodes().single { it.text() == cues[index].text }
                assertTrue("Subtitle $index must be visible", subtitle.boundsInRoot.height > 0f)
                assertFalse(generateSequence(subtitle) { it.parent }.any { SemanticsActions.OnClick in it.config })
                val isSelected = generateSequence(subtitle) { it.parent }.any {
                    it.config.getOrNull(SemanticsProperties.Selected) == true
                }
                assertTrue("Subtitle $index must be selected", isSelected)
            }

            val labels = nodes().mapNotNull { it.text() }
            assertTrue(labels.any { "00:03.125" in it })
            assertTrue(labels.any { "00:03.750" in it })
            position.longValue = cues[3].endMs
            frames.advance(4)
            assertFalse(nodes().any { it.config.getOrNull(SemanticsProperties.Selected) == true })
        }
    }

    @Test
    fun tappingABrowsedSubtitlePlaysFromItsExactStartAndRestoresFollowing() {
        val position = mutableLongStateOf(cues.first().startMs)
        val requestedStarts = mutableListOf<Long>()
        inspectTimeline(position, onPlayCue = { startMs ->
            requestedStarts += startMs
            position.longValue = startMs
        }) { frames, view, nodes ->
            val list = nodes().single { SemanticsProperties.VerticalScrollAxisRange in it.config }
            swipeUp(view, list.boundsInRoot, frames)
            frames.advance(90)
            assertTrue(nodes().any { it.text() == "回到当前字幕" })
            assertTrue(requestedStarts.isEmpty())

            val visibleNodes = nodes().filter { it.boundsInRoot.height > 0f }
            val target = cues.first { cue ->
                cue.startMs != position.longValue && visibleNodes.any { it.text() == cue.text }
            }
            val label = visibleNodes.single { it.text() == target.text }
            val row = generateSequence(label) { it.parent }.first { SemanticsActions.OnClick in it.config }
            assertTrue(checkNotNull(row.config[SemanticsActions.OnClick].action)())
            frames.advance(90)
            assertEquals(listOf(target.startMs), requestedStarts)
            assertFalse(nodes().any { it.text() == "回到当前字幕" })

            position.longValue = cues.last().startMs
            frames.advance(90)
            val lastCue = nodes().single { it.text() == cues.last().text }
            assertTrue(lastCue.boundsInRoot.height > 0f)
            assertTrue(generateSequence(lastCue) { it.parent }.any {
                it.config.getOrNull(SemanticsProperties.Selected) == true
            })
        }
    }

    @Test
    fun draggingSubtitleTimelinePausesFollowingUntilCurrentSubtitleIsRequested() {
        val position = mutableLongStateOf(cues[4].startMs)

        inspectTimeline(position) { frames, view, nodes ->
            val list = nodes().single { it.config.contains(SemanticsProperties.VerticalScrollAxisRange) }
            swipeUp(view, list.boundsInRoot, frames)
            frames.advance(90)
            fun visibleCues() = nodes().filter { it.boundsInRoot.height > 0f }
                .mapNotNull { it.text() }.filter { it.startsWith("Subtitle ") }

            val scrollRange = list.config[SemanticsProperties.VerticalScrollAxisRange]
            val browsingPosition = scrollRange.value()
            assertTrue(visibleCues().isNotEmpty())
            assertFalse(cues[4].text in visibleCues())

            position.longValue = cues[1].startMs
            frames.advance(90)
            assertEquals(browsingPosition, scrollRange.value(), 0f)
            assertFalse(cues[1].text in visibleCues())

            val label = nodes().single { it.text() == "回到当前字幕" }
            val button = generateSequence(label) { it.parent }.first { it.config.contains(SemanticsActions.OnClick) }
            assertTrue(checkNotNull(button.config[SemanticsActions.OnClick].action)())
            frames.advance(90)
            assertTrue(cues[1].text in visibleCues())
            assertFalse(nodes().any { it.text() == "回到当前字幕" })

            position.longValue = cues[35].startMs
            frames.advance(90)
            assertTrue(cues[35].text in visibleCues())
        }
    }

    private fun swipeUp(view: View, bounds: Rect, frames: ComposeTestFrames) {
        val downTime = SystemClock.uptimeMillis()
        fun send(action: Int, fraction: Float) {
            val y = bounds.top + bounds.height * fraction
            val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, bounds.center.x, y, 0)
            try {
                view.dispatchTouchEvent(event)
            } finally {
                event.recycle()
            }
            frames.advance(2)
        }
        send(MotionEvent.ACTION_DOWN, 0.9f)
        for (step in 8 downTo 1) send(MotionEvent.ACTION_MOVE, step / 10f)
        send(MotionEvent.ACTION_UP, 0.1f)
    }

    private fun inspectTimeline(
        position: LongState,
        onPlayCue: ((Long) -> Unit)? = null,
        inspect: (ComposeTestFrames, View, () -> List<SemanticsNode>) -> Unit,
    ) {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        var composeView: View? = null

        try {
            ComposeTestFrames(controller.get()) {
                val view = LocalView.current
                SideEffect { composeView = view }
                MaterialTheme {
                    SubtitleTimeline(cues, position.longValue, Modifier.height(240.dp), onPlayCue = onPlayCue)
                }
            }.use { frames ->
                frames.advance(24)
                val view = checkNotNull(composeView)
                val root = checkNotNull(view as? RootForTest)
                inspect(frames, view) {
                    root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false, skipDeactivatedNodes = true)
                }
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun inspectPlayer(
        title: String,
        trackTitle: String,
        subtitleText: String? = null,
        inspect: (List<SemanticsNode>) -> Unit,
    ) {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val activity = controller.get()
        shadowOf(activity.application).declareComponentUnbindable(ComponentName(activity, PlaybackService::class.java))
        val player = PlayerConnection(activity, AppStore(activity))
        val work = WorkSummary(WorkRef(SourceId.ASMR_ONE, "123456"), title)
        val track = AudioTrack(
            id = "track",
            title = trackTitle,
            url = "https://example.test/track.mp3",
            subtitle = subtitleText?.let { Subtitle("https://example.test/track.vtt", "vtt") },
        )
        val state = PlaybackUi(work = work, tracks = listOf(track), subtitleText = subtitleText.orEmpty())
        var composeRoot: RootForTest? = null

        try {
            ComposeTestFrames(activity) {
                val view = LocalView.current
                SideEffect { composeRoot = view as? RootForTest }
                val density = Density(LocalDensity.current.density, fontScale = 2f)
                CompositionLocalProvider(LocalDensity provides density) {
                    MaterialTheme {
                        PlayerScreen(
                            state = state,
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
                            modifier = Modifier.padding(horizontal = 24.dp),
                        )
                    }
                }
            }.use { frames ->
                frames.advance(24)
                inspect(checkNotNull(composeRoot).semanticsOwner.getAllSemanticsNodes(mergingEnabled = false))
            }
        } finally {
            player.close()
            controller.pause().stop().destroy()
        }
    }

    private fun SemanticsNode.text(): String? = config.getOrNull(SemanticsProperties.Text)?.singleOrNull()?.text

    private fun SemanticsNode.textLayout(): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        val getLayout = checkNotNull(config[SemanticsActions.GetTextLayoutResult].action)
        assertTrue(getLayout(layouts))
        return layouts.single()
    }
}
