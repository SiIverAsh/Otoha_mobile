package io.github.otoha.mobile

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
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
