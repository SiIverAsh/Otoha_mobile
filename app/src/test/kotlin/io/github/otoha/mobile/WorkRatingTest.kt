package io.github.otoha.mobile

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import io.github.otoha.core.ContentRating
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkDetail
import io.github.otoha.core.WorkRef
import io.github.otoha.core.WorkSummary
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w320dp-h600dp")
@LooperMode(LooperMode.Mode.PAUSED)
class WorkRatingTest {
    @Test
    fun browseCardShowsTheWorksRating() = assertWorkRatings { work ->
        WorkCard(work, onClick = {})
    }

    @Test
    fun detailHeaderShowsTheWorksRating() = assertWorkRatings { work ->
        DetailScreen(
            detail = WorkDetail(work, emptyList()),
            favorite = false,
            connected = false,
            onFavorite = {},
            onFacet = {},
            onPlay = {},
        )
    }

    private fun assertWorkRatings(content: @Composable (WorkSummary) -> Unit) {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val ratings = mapOf(
            ContentRating.GENERAL to "全年龄",
            ContentRating.R15 to "R15",
            ContentRating.R18 to "R18",
            ContentRating.RESTRICTED to "受限",
            ContentRating.UNKNOWN to null,
        )
        val labels = ratings.values.filterNotNull().toSet()
        val work = WorkSummary(WorkRef(SourceId.ASMR_ONE, "1"), "Test work")
        var rating by mutableStateOf(ContentRating.UNKNOWN)
        var composeRoot: RootForTest? = null

        try {
            ComposeTestFrames(controller.get()) {
                val view = LocalView.current
                SideEffect { composeRoot = view as? RootForTest }
                MaterialTheme { content(work.copy(rating = rating)) }
            }.use { frames ->
                ratings.forEach { (workRating, label) ->
                    rating = workRating
                    frames.advance(24)
                    val visibleLabels = checkNotNull(composeRoot).semanticsOwner.getAllSemanticsNodes(
                        mergingEnabled = false,
                        skipDeactivatedNodes = true,
                    ).flatMap { node ->
                        node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
                    }.filter { it in labels }
                    assertEquals(workRating.name, listOfNotNull(label), visibleLabels)
                }
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
