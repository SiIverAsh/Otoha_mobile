package io.github.otoha.mobile

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkRef
import io.github.otoha.core.WorkSummary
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
class RecommendationStripTest {
    @Test
    fun cardsShowTheirSourcesAndOpenTheOriginalWork() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val works = listOf(
            WorkSummary(WorkRef(SourceId.ASMR_ONE, "123456"), "Work One"),
            WorkSummary(WorkRef(SourceId.ASMR18, "allages/rj123457"), "Work Two"),
        )
        val opened = mutableListOf<WorkSummary>()
        var composeRoot: RootForTest? = null

        try {
            ComposeTestFrames(controller.get()) {
                val view = LocalView.current
                SideEffect { composeRoot = view as? RootForTest }
                MaterialTheme { RecommendationStrip(works) { opened.add(it) } }
            }.use { frames ->
                frames.advance(24)
                val nodes = checkNotNull(composeRoot).semanticsOwner.getAllSemanticsNodes(
                    mergingEnabled = true,
                    skipDeactivatedNodes = true,
                )
                for (label in listOf("ASMR.one", "ASMR18")) {
                    val card = nodes.single { node ->
                        node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true
                    }
                    assertTrue(checkNotNull(card.config[SemanticsActions.OnClick].action).invoke())
                }
                assertEquals(works, opened)
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
