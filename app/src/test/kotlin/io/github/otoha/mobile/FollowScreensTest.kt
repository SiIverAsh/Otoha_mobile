package io.github.otoha.mobile

import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.core.view.allViews
import io.github.otoha.core.ContentRating
import io.github.otoha.core.DlsiteFollowWork
import io.github.otoha.core.FacetKind
import io.github.otoha.core.FacetValue
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkRef
import io.github.otoha.core.WorkSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h1000dp")
@LooperMode(LooperMode.Mode.PAUSED)
class FollowScreensTest {
    private val actor = FacetValue(SourceId.ASMR_ONE, FacetKind.ACTOR, "actor-1", "春野夕")
    private val circle = FacetValue(SourceId.ASMR_ONE, FacetKind.CIRCLE, "circle-1", "月灯工房")
    private val tag = FacetValue(SourceId.ASMR_ONE, FacetKind.TAG, "tag-1", "雨音")

    private val sourceUpdate = FollowUpdate.Source(
        facets = listOf(circle, actor),
        work = WorkSummary(
            ref = WorkRef(SourceId.ASMR_ONE, "1024"),
            title = "雨夜",
            rating = ContentRating.GENERAL,
            releaseDate = "2026-12-11",
        ),
    )
    private val dlsiteUpdate = FollowUpdate.Dlsite(
        facets = listOf(actor),
        dlsite = DlsiteFollowWork(
            workNumber = "RJ01234567",
            title = "夜雨",
            releaseDate = "2026-12-12",
            url = "https://www.dlsite.com/maniax/work/=/product_id/RJ01234567.html",
            rating = ContentRating.R18,
        ),
    )

    @Test
    fun catalogFollowActionsToggleOnlyCreatorFacets() {
        var followedKeys by mutableStateOf(setOf(circle.key))
        inspect({
            FollowFacetActions(listOf(actor, circle, tag), followedKeys) { facet, followed ->
                followedKeys = if (followed) followedKeys + facet.key else followedKeys - facet.key
            }
        }) { frames ->
            assertTrue(nodes().none { it.hasText("关注标签") })
            click("关注声优")
            frames.advance(24)
            assertEquals(setOf(actor.key, circle.key), followedKeys)
            assertTrue(nodes().any { it.hasText("取消关注声优") })

            click("取消关注社团")
            frames.advance(24)
            assertEquals(setOf(actor.key), followedKeys)
            assertTrue(nodes().any { it.hasText("关注社团") })
        }
    }

    @Test
    fun followedCreatorsScreenKeepsUnreadInboxAndSupportsPerItemAndBulkRead() {
        var follows by mutableStateOf(listOf(actor))
        var updates by mutableStateOf(listOf(sourceUpdate, dlsiteUpdate))
        var browsed: FacetValue? = null
        var checks = 0
        val details = "DLsite girls · HTTP 403 · 尝试 1 次"
        val status = FollowCheckUi(failedCount = 1, diagnostics = listOf(FollowDiagnostic(actor, details)))
        inspect({
            FollowedCreatorsScreen(
                follows = follows,
                updates = updates,
                check = status,
                onCheck = { checks++ },
                onOpenUpdate = { opened -> updates = updates.filterNot { it.key == opened.key } },
                onAcknowledgeUpdate = { read -> updates = updates.filterNot { it.key == read.key } },
                onAcknowledgeAll = { updates = emptyList() },
                onOpenFacet = { browsed = it },
                onUnfollow = { follows = follows.filterNot { followed -> followed.key == it.key } },
                header = {
                    LibrarySectionHeader(
                        selected = LibrarySection.FOLLOWS,
                        playlistCount = 0,
                        onSelect = {},
                        followUpdateCount = updates.size,
                    )
                },
            )
        }) { frames ->
            assertTrue(nodes().any { it.hasText("关注 · 2") })
            assertTrue(nodes().any { it.hasText("新作品动态 · 2") })

            clickFirst("已读")
            frames.advance(24)
            assertEquals(listOf(dlsiteUpdate), updates)
            assertTrue(nodes().any { it.hasText("关注 · 1") })

            click("全部已读")
            frames.advance(24)
            assertTrue(updates.isEmpty())
            assertTrue(nodes().any { it.hasText("关注") })
            val expected = if (BuildConfig.DEBUG) {
                "声优 春野夕（ASMR.one）\n$details"
            } else {
                "有 1 项查询失败，稍后可再次检查。"
            }
            assertTrue(nodes().any { it.hasText(expected) })

            click("检查更新")
            assertEquals(1, checks)
            click("浏览作品")
            assertEquals(actor, browsed)
            click("取消关注")
            frames.advance(24)
            assertTrue(follows.isEmpty())
            assertTrue(SemanticsProperties.Disabled in nodes().single { it.hasText("检查更新") }.config)
        }
    }

    @Test
    fun bannerAndSheetSnoozeWithoutClearingUpdatesAndDispatchWorkActions() {
        var updates by mutableStateOf(listOf(sourceUpdate, dlsiteUpdate))
        var bannerSnoozed by mutableStateOf(false)
        var sheetOpen by mutableStateOf(false)
        var navigatedToFollows = false
        val opened = mutableListOf<FollowUpdate>()

        inspect({
            if (!bannerSnoozed && !sheetOpen) {
                FollowUpdatesBanner(
                    updates = updates,
                    onReview = { sheetOpen = true },
                    onSnooze = { bannerSnoozed = true },
                )
            }
            if (sheetOpen) {
                FollowUpdatesSheetContent(
                    updates = updates,
                    onOpen = { opened += it },
                    onAcknowledge = { item -> updates = updates.filterNot { it.key == item.key } },
                    onAcknowledgeAll = {
                        updates = emptyList()
                        sheetOpen = false
                    },
                    onSnooze = {
                        sheetOpen = false
                        bannerSnoozed = true
                    },
                    onNavigateToFollows = {
                        navigatedToFollows = true
                        sheetOpen = false
                    },
                )
            }
        }) { frames ->
            assertTrue(nodes().any { it.hasText("关注有 2 部新作品") })
            click("稍后")
            frames.advance(24)
            assertTrue(bannerSnoozed)
            assertEquals(2, updates.size)

            bannerSnoozed = false
            frames.advance(24)
            click("查看")
            frames.advance(24)
            assertTrue(nodes().any { it.hasText("关注有更新 · 2") })
            assertTrue(nodes().any { it.hasText("ASMR.one · 2026-12-11") })
            assertTrue(nodes().any { it.hasText("DLsite · 2026-12-12") })
            assertTrue(nodes().any { it.hasText("社团 月灯工房、声优 春野夕") })

            click("查看作品")
            click("在 DLsite 查看")
            assertEquals(listOf(sourceUpdate, dlsiteUpdate), opened)

            click("稍后查看")
            frames.advance(24)
            assertFalse(sheetOpen)
            assertEquals(2, updates.size)

            sheetOpen = true
            frames.advance(24)
            click("前往关注页")
            frames.advance(24)
            assertTrue(navigatedToFollows)
            assertEquals(2, updates.size)

            sheetOpen = true
            frames.advance(24)
            click("全部已读")
            frames.advance(24)
            assertTrue(updates.isEmpty())
        }
    }

    private fun inspect(content: @Composable () -> Unit, inspect: (ComposeTestFrames) -> Unit) {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        try {
            ComposeTestFrames(controller.get()) { MaterialTheme(content = content) }.use { frames ->
                frames.advance(24)
                inspect(frames)
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun nodes(): List<SemanticsNode> = WindowInspector.getGlobalWindowViews().asSequence()
        .flatMap { it.allViews }
        .filterIsInstance<RootForTest>()
        .flatMap { root ->
            root.measureAndLayoutForTest()
            root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true, skipDeactivatedNodes = true)
        }
        .toList()

    private fun SemanticsNode.hasText(label: String): Boolean =
        config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true

    private fun click(label: String) {
        val action = nodes().single { it.hasText(label) }.config[SemanticsActions.OnClick].action
        assertTrue(checkNotNull(action)())
    }

    private fun clickFirst(label: String) {
        val action = nodes().first { it.hasText(label) }.config[SemanticsActions.OnClick].action
        assertTrue(checkNotNull(action)())
    }
}
