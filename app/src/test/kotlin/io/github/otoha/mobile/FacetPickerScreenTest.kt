package io.github.otoha.mobile

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import io.github.otoha.core.BrowseFilters
import io.github.otoha.core.FacetKind
import io.github.otoha.core.FacetValue
import io.github.otoha.core.SourceId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h720dp")
@LooperMode(LooperMode.Mode.PAUSED)
class FacetPickerScreenTest {
    @Test
    fun tagChoicesStayPendingUntilAppliedTogether() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val rain = FacetValue(SourceId.ASMR_ONE, FacetKind.TAG, "1", "雨声")
        val whisper = FacetValue(SourceId.ASMR_ONE, FacetKind.TAG, "2", "耳语")
        val actor = FacetValue(SourceId.ASMR_ONE, FacetKind.ACTOR, "voice", "声优")
        var picker by mutableStateOf(FacetPickerUi(SourceId.ASMR_ONE, FacetKind.TAG, options = listOf(rain, whisper)))
        val drafts = mutableListOf<List<FacetValue>>()
        val singleSelections = mutableListOf<FacetValue>()
        var composeRoot: RootForTest? = null

        try {
            ComposeTestFrames(controller.get()) {
                val view = LocalView.current
                SideEffect { composeRoot = view as? RootForTest }
                MaterialTheme {
                    FacetPickerScreen(
                        picker = picker,
                        selected = BrowseFilters(listOf(rain, actor)),
                        onSelect = { singleSelections.add(it) },
                        onReload = {},
                        onApplyTags = { drafts.add(it) },
                    )
                }
            }.use { frames ->
                frames.advance(24)
                val root = checkNotNull(composeRoot)
                assertEquals(ToggleableState.On, root.nodeWithText(rain.name).config[SemanticsProperties.ToggleableState])
                assertEquals(ToggleableState.Off, root.nodeWithText(whisper.name).config[SemanticsProperties.ToggleableState])
                assertTrue(SemanticsProperties.Disabled in root.nodeWithText("应用").config)

                root.nodeWithText(whisper.name).click()
                frames.advance(12)
                picker = picker.copy(options = listOf(whisper, rain))
                frames.advance(12)
                assertEquals(ToggleableState.On, root.nodeWithText(whisper.name).config[SemanticsProperties.ToggleableState])
                assertTrue(drafts.isEmpty())
                assertTrue(singleSelections.isEmpty())

                root.nodeWithText("应用").click()
                assertEquals(listOf(listOf(rain, whisper)), drafts)
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun RootForTest.nodeWithText(text: String): SemanticsNode =
        semanticsOwner.getAllSemanticsNodes(mergingEnabled = true, skipDeactivatedNodes = true).single { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true
        }

    private fun SemanticsNode.click() {
        assertTrue(checkNotNull(config[SemanticsActions.OnClick].action)())
    }
}
