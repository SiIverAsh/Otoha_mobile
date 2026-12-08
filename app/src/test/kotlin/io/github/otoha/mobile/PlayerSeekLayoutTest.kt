package io.github.otoha.mobile

import android.content.ComponentName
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
    fun tappingLiveSubtitlesOpensTheTimelineAndClosingItReturnsToThePlayer() {
        val trackWithSubtitles = track.copy(subtitle = Subtitle("https://media.test/track.vtt", "vtt"))
        val cues = listOf(SubtitleCue(1_000, 2_000, "Opening line"), SubtitleCue(4_000, 5_000, "Later line"))
        val state = mutableStateOf(
            PlaybackUi(
                connected = true,
                work = work,
                tracks = listOf(trackWithSubtitles),
                positionMs = 1_500,
                durationMs = 10_000,
                canSeek = true,
                canPlayFromSubtitle = true,
                subtitleText = cues.first().text,
                subtitleCues = cues,
            ),
        )

        inspectPlayer(state) { frames, nodes ->
            val card = nodes().single { it.config.getOrNull(SemanticsActions.OnClick)?.label == "查看字幕时间轴" }
            assertTrue(checkNotNull(card.config[SemanticsActions.OnClick].action)())
            frames.advance(32)

            val visibleNodes = windowNodes()
            assertTrue(visibleNodes.any { it.hasText("字幕时间轴") })
            assertTrue(visibleNodes.any { it.hasText("Later line") && SemanticsActions.OnClick in it.config })
            val close = visibleNodes.single { it.hasText("关闭") && SemanticsActions.OnClick in it.config }
            assertTrue(checkNotNull(close.config[SemanticsActions.OnClick].action)())
            frames.advance(32)

            assertFalse(windowNodes().any { it.hasText("Later line") })
            assertTrue(nodes().any { it.hasText("Opening line") })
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

    private fun windowNodes(): List<SemanticsNode> = WindowInspector.getGlobalWindowViews().asSequence()
        .flatMap { it.allViews }
        .filterIsInstance<RootForTest>()
        .flatMap { root ->
            root.measureAndLayoutForTest()
            root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true, skipDeactivatedNodes = true)
        }.toList()

    private fun SemanticsNode.hasText(text: String): Boolean =
        config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true

    private fun List<SemanticsNode>.hasBufferIndicator(): Boolean = any {
        it.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo) == ProgressBarRangeInfo.Indeterminate
    }
}
