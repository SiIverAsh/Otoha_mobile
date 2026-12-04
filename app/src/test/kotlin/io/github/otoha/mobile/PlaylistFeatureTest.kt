package io.github.otoha.mobile

import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import io.github.otoha.core.ContentRating
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkDetail
import io.github.otoha.core.WorkRef
import io.github.otoha.core.WorkSummary
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h1000dp")
@LooperMode(LooperMode.Mode.PAUSED)
class PlaylistFeatureTest {
    @get:Rule val temporary = TemporaryFolder()

    private fun context() = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
        override fun getFilesDir(): File = temporary.root
    }

    @Test
    fun `playlists persist create rename reorder remove and survive history clear`() {
        val context = context()
        val work1 = WorkSummary(WorkRef(SourceId.ASMR_ONE, "101"), "作品一", rating = ContentRating.GENERAL)
        val work2 = WorkSummary(WorkRef(SourceId.ASMR18, "allages/rj202"), "作品二", rating = ContentRating.GENERAL)
        val store = AppStore(context)

        val created = store.createPlaylist(" 稍后听 ", initialWork = work1)
        assertEquals("稍后听", created.name)
        assertEquals(listOf(work1), created.works)

        assertThrows(IllegalArgumentException::class.java) {
            store.createPlaylist("稍后听")
        }

        store.toggleWorkInPlaylist(created.id, work2)
        assertEquals(listOf(work2, work1), store.data.value.playlists.single().works)

        store.moveWorkInPlaylist(created.id, work2.ref.key, 1)
        assertEquals(listOf(work1, work2), store.data.value.playlists.single().works)

        store.renamePlaylist(created.id, "睡前精选")
        store.clearHistory()

        val reloaded = AppStore(context).data.value.playlists.single()
        assertEquals("睡前精选", reloaded.name)
        assertEquals(listOf(work1, work2), reloaded.works)

        store.toggleWorkInPlaylist(created.id, work1)
        assertEquals(listOf(work2), store.data.value.playlists.single().works)

        store.deletePlaylist(created.id)
        assertTrue(AppStore(context).data.value.playlists.isEmpty())
    }

    @Test
    fun `old personal data without playlists field loads cleanly with empty playlists`() {
        val context = context()
        File(context.filesDir, "personal-data.json").writeText("""{"version":1,"favorites":[]}""")
        val data = AppStore(context).data.value
        assertTrue(data.playlists.isEmpty())
    }

    @Test
    fun `detail screen exposes add to playlist button and reflects playlist count`() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        var composeRoot: RootForTest? = null
        val work = WorkSummary(WorkRef(SourceId.ASMR_ONE, "300"), "测试作品", rating = ContentRating.GENERAL)
        var playlistCount by mutableStateOf(0)
        var clicked = 0

        try {
            ComposeTestFrames(controller.get()) {
                val view = LocalView.current
                SideEffect { composeRoot = view as? RootForTest }
                MaterialTheme {
                    DetailScreen(
                        detail = WorkDetail(work, emptyList()),
                        favorite = false,
                        connected = false,
                        onFavorite = {},
                        onFacet = {},
                        onPlay = {},
                        playlistCount = playlistCount,
                        onAddToPlaylist = { clicked++ },
                    )
                }
            }.use { frames ->
                frames.advance(24)
                val nodes = checkNotNull(composeRoot).semanticsOwner.getAllSemanticsNodes(
                    mergingEnabled = true,
                    skipDeactivatedNodes = true,
                )
                val addBtn = nodes.first { node ->
                    node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "+ 加入列表" } == true
                }
                assertTrue(checkNotNull(addBtn.config[SemanticsActions.OnClick].action).invoke())
                assertEquals(1, clicked)

                playlistCount = 2
                frames.advance(24)
                val updatedNodes = checkNotNull(composeRoot).semanticsOwner.getAllSemanticsNodes(
                    mergingEnabled = true,
                    skipDeactivatedNodes = true,
                )
                assertTrue(
                    updatedNodes.any { node ->
                        node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "☷ 已入 2 个列表" } == true
                    },
                )
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun `playlist detail screen supports reordering and removing works in edit mode`() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        var composeRoot: RootForTest? = null
        val work1 = WorkSummary(WorkRef(SourceId.ASMR_ONE, "101"), "作品甲", rating = ContentRating.GENERAL)
        val work2 = WorkSummary(WorkRef(SourceId.ASMR18, "allages/rj202"), "作品乙", rating = ContentRating.GENERAL)
        var playlist by mutableStateOf(WorkPlaylist(id = "p1", name = "稍后听", works = listOf(work1, work2)))

        try {
            ComposeTestFrames(controller.get()) {
                val view = LocalView.current
                SideEffect { composeRoot = view as? RootForTest }
                MaterialTheme {
                    PlaylistDetailScreen(
                        playlist = playlist,
                        visibleWorks = playlist.works,
                        hiddenCount = 0,
                        gridState = rememberLazyGridState(),
                        order = null,
                        onReleaseOrder = {},
                        onBack = {},
                        onOpenWork = {},
                        onMoveWork = { key, delta ->
                            val index = playlist.works.indexOfFirst { it.ref.key == key }
                            val updated = playlist.works.toMutableList()
                            val moved = updated.removeAt(index)
                            updated.add((index + delta).coerceIn(0, updated.size), moved)
                            playlist = playlist.copy(works = updated)
                        },
                        onRemoveWork = { key ->
                            playlist = playlist.copy(works = playlist.works.filterNot { it.ref.key == key })
                        },
                        onRenamePlaylist = { name -> playlist = playlist.copy(name = name) },
                        onDeletePlaylist = {},
                        onDisplaySettings = {},
                        existingPlaylistNames = emptyList(),
                    )
                }
            }.use { frames ->
                frames.advance(24)
                fun nodes() = checkNotNull(composeRoot).semanticsOwner.getAllSemanticsNodes(
                    mergingEnabled = true,
                    skipDeactivatedNodes = true,
                )

                val editBtn = nodes().first { node ->
                    node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "整理" } == true
                }
                assertTrue(checkNotNull(editBtn.config[SemanticsActions.OnClick].action).invoke())
                frames.advance(24)

                val moveDownButtons = nodes().filter { node ->
                    node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "下移" } == true &&
                        SemanticsProperties.Disabled !in node.config
                }
                assertEquals(1, moveDownButtons.size)
                assertTrue(checkNotNull(moveDownButtons.single().config[SemanticsActions.OnClick].action).invoke())
                frames.advance(24)
                assertEquals(listOf(work2, work1), playlist.works)

                val removeButtons = nodes().filter { node ->
                    node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "移除" } == true
                }
                assertTrue(checkNotNull(removeButtons.first().config[SemanticsActions.OnClick].action).invoke())
                frames.advance(24)
                assertEquals(listOf(work1), playlist.works)
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
