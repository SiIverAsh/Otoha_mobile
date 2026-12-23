package io.github.otoha.mobile

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import io.github.otoha.core.ContentRating
import io.github.otoha.core.IntroductionBlock
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkDetail
import io.github.otoha.core.WorkRef
import io.github.otoha.core.WorkSummary
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h1200dp")
@LooperMode(LooperMode.Mode.PAUSED)
class WorkDetailDlsiteTest {
    @Test
    fun asmrOneWorkOpensItsDlsiteProductPage() {
        val work = WorkSummary(WorkRef(SourceId.ASMR_ONE, "362053"), "Work", "rj362053")

        assertDlsiteButton(work, "https://www.dlsite.com/maniax/work/=/product_id/RJ362053.html")
    }

    @Test
    fun allAgesAsmr18WorkOpensItsDlsiteHomeProductPage() {
        val work = WorkSummary(
            WorkRef(SourceId.ASMR18, "allages/rj01752865"),
            "Work",
            "RJ01752865",
            rating = ContentRating.GENERAL,
        )

        assertDlsiteButton(work, "https://www.dlsite.com/home/work/=/product_id/RJ01752865.html")
    }

    @Test
    fun invalidWorkNumberDoesNotBecomeAnExternalProductLink() {
        val work = WorkSummary(WorkRef(SourceId.ASMR_ONE, "362053"), "Work", "../RJ362053")

        assertDlsiteButton(work, null)
    }

    @Test
    fun introductionLoadsOnExpansionAndStaysWithTheSelectedEdition() {
        val work = WorkSummary(WorkRef(SourceId.ASMR_ONE, "362053"), "Work", "RJ362053")
        var detail by mutableStateOf(WorkDetail(work, emptyList()))
        var requests = 0
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        var root: RootForTest? = null
        fun node(text: String): SemanticsNode? = checkNotNull(root).semanticsOwner
            .getAllSemanticsNodes(mergingEnabled = true, skipDeactivatedNodes = true)
            .firstOrNull { it.config.getOrNull(SemanticsProperties.Text)?.any { label -> label.text == text } == true }

        try {
            ComposeTestFrames(controller.get()) {
                val view = LocalView.current
                SideEffect { root = view as? RootForTest }
                MaterialTheme {
                    DetailScreen(
                        detail = detail,
                        favorite = false,
                        connected = false,
                        onFavorite = {},
                        onFacet = {},
                        onPlay = {},
                        fetchIntroduction = {
                            requests++
                            if (requests == 1) throw IOException("offline")
                            listOf(IntroductionBlock.Paragraph("原文一"))
                        },
                    )
                }
            }.use { frames ->
                fun click(text: String) {
                    val action = checkNotNull(node(text)) { text }.config[SemanticsActions.OnClick].action
                    assertTrue(checkNotNull(action).invoke())
                    frames.advance(12)
                }

                frames.advance(24)
                assertEquals(0, requests)
                click("作品介绍")
                assertEquals(1, requests)
                click("重试")
                checkNotNull(node("原文一"))
                click("作品介绍")
                click("作品介绍")
                assertEquals(2, requests)

                val edition = work.copy(ref = WorkRef(SourceId.ASMR_ONE, "362054"), workNumber = "RJ362054")
                detail = WorkDetail(edition, emptyList(), listOf(IntroductionBlock.Paragraph("原文二")))
                frames.advance(12)
                assertNull(node("原文一"))
                assertNull(node("原文二"))
                click("作品介绍")
                checkNotNull(node("原文二"))
                assertEquals(2, requests)
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun assertDlsiteButton(work: WorkSummary, expectedUri: String?) {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        var composeRoot: RootForTest? = null
        val openedUris = mutableListOf<String>()
        val uriHandler = object : UriHandler {
            override fun openUri(uri: String) {
                openedUris += uri
            }
        }

        try {
            ComposeTestFrames(controller.get()) {
                val view = LocalView.current
                SideEffect { composeRoot = view as? RootForTest }
                CompositionLocalProvider(LocalUriHandler provides uriHandler) {
                    MaterialTheme {
                        DetailScreen(
                            detail = WorkDetail(work, emptyList()),
                            favorite = false,
                            connected = false,
                            onFavorite = {},
                            onFacet = {},
                            onPlay = {},
                        )
                    }
                }
            }.use { frames ->
                frames.advance(24)
                val nodes = checkNotNull(composeRoot).semanticsOwner.getAllSemanticsNodes(
                    mergingEnabled = true,
                    skipDeactivatedNodes = true,
                )
                val button = nodes.firstOrNull { node ->
                    node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "在 DLsite 查看" } == true
                }
                if (expectedUri == null) {
                    assertNull(button)
                    assertNull(nodes.firstOrNull { node ->
                        node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "作品介绍" } == true
                    })
                } else {
                    val action = checkNotNull(button) { "DLsite button is missing" }
                        .config[SemanticsActions.OnClick].action
                    assertTrue(checkNotNull(action).invoke())
                    assertEquals(listOf(expectedUri), openedUris)
                }
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
