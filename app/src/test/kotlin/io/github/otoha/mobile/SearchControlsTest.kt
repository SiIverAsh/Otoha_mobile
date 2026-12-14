package io.github.otoha.mobile

import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.core.view.descendants
import androidx.core.view.drawToBitmap
import io.github.otoha.core.SourceId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w320dp-h600dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class SearchControlsTest {
    @Test
    fun insetButtonAndKeyboardSubmitTheSameNonblankQuery() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        var draft by mutableStateOf("  ")
        val queries = mutableListOf<String>()
        try {
            ComposeTestFrames(controller.get()) {
                MaterialTheme { SearchQueryField(draft, { draft = it }, queries::add) }
            }.use { frames ->
                frames.advance(24)
                val root = controller.get().content().descendants.filterIsInstance<RootForTest>().single()
                fun field() = root.nodes().single { SemanticsActions.SetText in it.config }
                fun button() = root.nodes().single { it.config.getOrNull(SemanticsProperties.Role) == Role.Button }

                assertTrue(SemanticsProperties.Disabled in button().config)
                checkNotNull(field().config[SemanticsActions.OnImeAction].action)()
                assertTrue(queries.isEmpty())
                assertTrue(checkNotNull(field().config[SemanticsActions.SetText].action)(AnnotatedString("night")))
                frames.advance(12)
                assertEquals(listOf("作品关键词"), field().config[SemanticsProperties.ContentDescription])
                assertEquals("night", field().config[SemanticsProperties.EditableText].text)
                assertFalse(SemanticsProperties.Disabled in button().config)
                button().click()
                checkNotNull(field().config[SemanticsActions.OnImeAction].action)()
                assertEquals(listOf("night", "night"), queries)
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun switchingSourcesCanReverseMidSlideWithoutMovingTheTabs() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val colors = otohaColors(dark = false)
        var source by mutableStateOf(SourceId.ASMR_ONE)
        val search = SearchUi(
            keyword = "night",
            pages = mapOf(
                SourceId.ASMR_ONE to CatalogUi(page = 1),
                SourceId.ASMR18 to CatalogUi(request = CatalogUi.Request(1)),
            ),
        )
        try {
            ComposeTestFrames(controller.get()) {
                MaterialTheme(colorScheme = colors) {
                    SearchSourceSelector(search, restricted = false, source = source, onSource = { source = it })
                }
            }.use { frames ->
                frames.advance(24)
                val content = controller.get().content()
                val root = content.descendants.filterIsInstance<RootForTest>().single()
                fun tabs() = root.nodes().filter { it.config.getOrNull(SemanticsProperties.Role) == Role.Tab }
                val bounds = tabs().map { it.boundsInRoot }
                val y = bounds.first().center.y.toInt()
                // Sample the actual highlight independently of the tab labels.
                fun indicatorStart(): Int {
                    val bitmap = content.drawToBitmap()
                    return (0 until bitmap.width).first { bitmap.getPixel(it, y) == colors.primaryContainer.toArgb() }
                }

                val start = indicatorStart()
                tabs().last().click()
                frames.advance(7)
                val middle = indicatorStart()
                assertEquals(SourceId.ASMR18, source)
                assertTrue(tabs().last().config[SemanticsProperties.Selected])
                assertEquals(bounds, tabs().map { it.boundsInRoot })

                tabs().first().click()
                frames.advance(32)
                assertEquals(start, indicatorStart())
                tabs().last().click()
                frames.advance(32)
                val end = indicatorStart()
                assertTrue("Expected $start < $middle < $end", start < middle && middle < end)
                assertEquals(bounds, tabs().map { it.boundsInRoot })
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun ComponentActivity.content(): ViewGroup = checkNotNull(findViewById(android.R.id.content))

    private fun RootForTest.nodes(): List<SemanticsNode> =
        semanticsOwner.getAllSemanticsNodes(mergingEnabled = true, skipDeactivatedNodes = true)

    private fun SemanticsNode.click() = assertTrue(checkNotNull(config[SemanticsActions.OnClick].action)())
}
