package io.github.otoha.mobile

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import io.github.otoha.core.ContentRating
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
                val nodes = checkNotNull(composeRoot).nodes()
                for (label in listOf("ASMR.one", "ASMR18")) {
                    val card = nodes.single { it.hasText(label) }
                    assertTrue(checkNotNull(card.config[SemanticsActions.OnClick].action).invoke())
                }
                assertEquals(works, opened)
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun cardsKeepTheSameHeightAndScrollingDoesNotShiftTheContentBelow() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val ratedWork = WorkSummary(
            ref = WorkRef(SourceId.ASMR_ONE, "123456"),
            title = "Rated work",
            actors = listOf("Mio"),
            rating = ContentRating.GENERAL,
        )
        val works = listOf(ratedWork) + (1..14).map { index ->
            WorkSummary(WorkRef(SourceId.ASMR_ONE, (123456 + index).toString()), "Sparse work $index")
        }
        val marker = "Content below the recommendations"
        var composeRoot: RootForTest? = null

        try {
            ComposeTestFrames(controller.get()) {
                val view = LocalView.current
                SideEffect { composeRoot = view as? RootForTest }
                MaterialTheme {
                    Column {
                        RecommendationStrip(works) {}
                        Text(marker)
                    }
                }
            }.use { frames ->
                frames.advance(24)
                val root = checkNotNull(composeRoot)
                val before = root.nodes()
                val ratedCard = before.single { it.hasText(ratedWork.title) }
                val sparseCard = before.single { it.hasText(works[1].title) }
                assertTrue(ratedCard.boundsInRoot.height > 0f)
                assertEquals(ratedCard.boundsInRoot.height, sparseCard.boundsInRoot.height, 1f)
                val cardContent = root.semanticsOwner.getAllSemanticsNodes(
                    mergingEnabled = false,
                    skipDeactivatedNodes = true,
                )
                val actor = cardContent.single { it.hasText("Mio") }
                val source = cardContent.first { it.hasText("ASMR.one") }
                assertTrue(actor.boundsInRoot.height > 0f)
                assertEquals(actor.size.height.toFloat(), actor.boundsInRoot.height, 1f)
                assertTrue(actor.boundsInRoot.top > source.boundsInRoot.bottom)
                val markerTop = before.single { it.hasText(marker) }.boundsInRoot.top

                val row = before.single { SemanticsActions.ScrollToIndex in it.config }
                val scrollToIndex = checkNotNull(row.config[SemanticsActions.ScrollToIndex].action)
                assertTrue(scrollToIndex(works.lastIndex))
                frames.advance(24)

                val after = root.nodes()
                assertTrue(after.single { it.hasText(works.last().title) }.boundsInRoot.width > 0f)
                assertEquals(markerTop, after.single { it.hasText(marker) }.boundsInRoot.top, 1f)
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun RootForTest.nodes(): List<SemanticsNode> =
        semanticsOwner.getAllSemanticsNodes(mergingEnabled = true, skipDeactivatedNodes = true)

    private fun SemanticsNode.hasText(expected: String): Boolean =
        config.getOrNull(SemanticsProperties.Text)?.any { it.text == expected } == true
}
