package io.github.otoha.mobile

import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.otoha.core.AudioTrack
import io.github.otoha.core.CatalogPage
import io.github.otoha.core.ContentRating
import io.github.otoha.core.LanguageEdition
import io.github.otoha.core.ReleaseOrder
import io.github.otoha.core.SourceClient
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkDetail
import io.github.otoha.core.WorkLanguageInfo
import io.github.otoha.core.WorkRef
import io.github.otoha.core.WorkSummary
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h1200dp")
class WorkLanguageSwitchingTest {
    private val modelStore = ViewModelStore()

    @After
    fun tearDown() {
        modelStore.clear()
    }

    @Test
    fun selectEditionSwitchesInPlaceKeepingCurrentDetailVisibleAndRecoveringOnFailure() = runBlocking {
        val jpRef = WorkRef(SourceId.ASMR_ONE, "1671143")
        val chsRef = WorkRef(SourceId.ASMR_ONE, "1683351")
        val chtRef = WorkRef(SourceId.ASMR_ONE, "1683353")
        val editions = listOf(
            LanguageEdition(jpRef, "JPN", "日本語", "RJ01671143", isOriginal = true),
            LanguageEdition(chsRef, "CHI_HANS", "简体中文", "RJ01683351", isOriginal = false),
            LanguageEdition(chtRef, "CHI_HANT", "繁體中文", "RJ01683353", isOriginal = false),
        )
        val jpSummary = WorkSummary(
            jpRef, "日本語タイトル", "RJ01671143", rating = ContentRating.GENERAL,
            originalWorkNumber = "RJ01671143", languageEditions = editions,
        )
        val chsSummary = WorkSummary(
            chsRef, "【简体中文版】标题", "RJ01683351", rating = ContentRating.GENERAL,
            originalWorkNumber = "RJ01671143", languageEditions = editions.take(2),
        )
        val chsDeferred = CompletableDeferred<WorkDetail>()
        var failCht = true

        val oneSource = object : SourceClient {
            override val source = SourceId.ASMR_ONE
            override suspend fun browse(page: Int, category: String, order: ReleaseOrder?) =
                CatalogPage(listOf(jpSummary), page, false)
            override suspend fun search(keyword: String, page: Int, order: ReleaseOrder?) =
                CatalogPage(emptyList(), page, false)
            override suspend fun detail(ref: WorkRef): WorkDetail = when (ref.id) {
                "1671143" -> WorkDetail(jpSummary, listOf(AudioTrack("jp-1", "JP Track", "https://one.test/jp.mp3")))
                "1683351" -> chsDeferred.await()
                "1683353" -> if (failCht) throw IOException("network error")
                else WorkDetail(jpSummary.copy(ref = chtRef, title = "繁中標題"), emptyList())
                else -> error("Unexpected ref $ref")
            }
        }
        val eighteenSource = object : SourceClient {
            override val source = SourceId.ASMR18
            override suspend fun browse(page: Int, category: String, order: ReleaseOrder?) =
                CatalogPage(emptyList(), page, false)
            override suspend fun search(keyword: String, page: Int, order: ReleaseOrder?) =
                CatalogPage(emptyList(), page, false)
            override suspend fun detail(ref: WorkRef): WorkDetail = error("Unexpected ASMR18 detail")
        }

        val vm = createViewModel(mapOf(SourceId.ASMR_ONE to oneSource, SourceId.ASMR18 to eighteenSource))
        vm.open(jpSummary)
        assertEquals("1671143", vm.state.value.detail?.summary?.ref?.id)
        assertNull(vm.state.value.switchingEditionRef)

        vm.selectEdition(editions[1])
        // Previous detail remains visible while the target edition is loading in place.
        assertEquals("1671143", vm.state.value.detail?.summary?.ref?.id)
        assertFalse(vm.state.value.detailLoading)
        assertEquals(chsRef, vm.state.value.switchingEditionRef)

        chsDeferred.complete(WorkDetail(chsSummary, listOf(AudioTrack("chs-1", "简中音轨", "https://one.test/chs.mp3"))))
        assertEquals("1683351", vm.state.value.detail?.summary?.ref?.id)
        assertNull(vm.state.value.switchingEditionRef)
        assertEquals(listOf("简中音轨"), vm.state.value.detail?.tracks?.map { it.title })
        // Retains all three known editions even when the target response omitted one sibling.
        assertEquals(3, vm.state.value.detail?.summary?.languageEditions?.size)

        // Failed edition switch keeps the current work open instead of dropping back to a blank screen.
        vm.selectEdition(editions[2])
        assertEquals("1683351", vm.state.value.detail?.summary?.ref?.id)
        assertNull(vm.state.value.switchingEditionRef)
        assertEquals("network error", vm.state.value.message)
    }

    @Test
    fun asmr18DiscoversLanguageEditionsOnceAndReusesCacheAcrossSiblingSwitches() = runBlocking {
        val jpRef = WorkRef(SourceId.ASMR18, "allages/rj01671143", "https://asmr18.fans/allages/rj01671143/")
        val chsRef = WorkRef(SourceId.ASMR18, "allages/rj01683351", "https://asmr18.fans/allages/rj01683351/")
        val jpSummary = WorkSummary(jpRef, "原版", "RJ01671143", rating = ContentRating.GENERAL)
        val chsSummary = WorkSummary(chsRef, "简中版", "RJ01683351", rating = ContentRating.GENERAL)
        val editions = listOf(
            LanguageEdition(jpRef, "JPN", "日本語", "RJ01671143", isOriginal = true),
            LanguageEdition(chsRef, "CHI_HANS", "简体中文", "RJ01683351", isOriginal = false),
        )
        var lookupCalls = 0

        val eighteenSource = object : SourceClient {
            override val source = SourceId.ASMR18
            override suspend fun browse(page: Int, category: String, order: ReleaseOrder?) =
                CatalogPage(listOf(jpSummary, chsSummary), page, false)
            override suspend fun search(keyword: String, page: Int, order: ReleaseOrder?) =
                CatalogPage(emptyList(), page, false)
            override suspend fun detail(ref: WorkRef): WorkDetail = when (ref) {
                jpRef -> WorkDetail(jpSummary, emptyList())
                chsRef -> WorkDetail(chsSummary, emptyList())
                else -> error("Unexpected $ref")
            }
            override suspend fun lookupLanguageEditions(work: WorkSummary): WorkLanguageInfo {
                lookupCalls++
                return WorkLanguageInfo("RJ01671143", editions)
            }
        }
        val oneSource = object : SourceClient {
            override val source = SourceId.ASMR_ONE
            override suspend fun browse(page: Int, category: String, order: ReleaseOrder?) =
                CatalogPage(emptyList(), page, false)
            override suspend fun search(keyword: String, page: Int, order: ReleaseOrder?) =
                CatalogPage(emptyList(), page, false)
            override suspend fun detail(ref: WorkRef): WorkDetail = error("Unexpected")
        }

        val vm = createViewModel(mapOf(SourceId.ASMR_ONE to oneSource, SourceId.ASMR18 to eighteenSource))
        vm.selectSource(SourceId.ASMR18)
        vm.open(jpSummary)

        assertEquals(1, lookupCalls)
        assertEquals(editions, vm.state.value.detail?.summary?.languageEditions)

        vm.selectEdition(editions[1])
        assertEquals("allages/rj01683351", vm.state.value.detail?.summary?.ref?.id)
        assertEquals(editions.map { it.ref }, vm.state.value.detail?.summary?.languageEditions?.map { it.ref })
        assertEquals("简中版", vm.state.value.detail?.summary?.languageEditions?.last()?.title)
        assertEquals(1, lookupCalls)
    }

    @Test
    @LooperMode(LooperMode.Mode.PAUSED)
    fun detailRendersSingleLineLanguageChipsAndCatalogMergesDuplicateLanguageCards() {
        val jpRef = WorkRef(SourceId.ASMR_ONE, "1671143")
        val chsRef = WorkRef(SourceId.ASMR_ONE, "1683351")
        val editions = listOf(
            LanguageEdition(jpRef, "JPN", "日本語", "RJ01671143", isOriginal = true),
            LanguageEdition(chsRef, "CHI_HANS", "简体中文", "RJ01683351", isOriginal = false),
        )
        val jpWork = WorkSummary(
            jpRef, "日本語原版", "RJ01671143", rating = ContentRating.GENERAL,
            originalWorkNumber = "RJ01671143", languageEditions = editions,
        )
        val chsWork = WorkSummary(
            chsRef, "简体中文译版", "RJ01683351", rating = ContentRating.GENERAL,
            originalWorkNumber = "RJ01671143", languageEditions = editions,
        )

        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        var root: RootForTest? = null
        val selectedEditions = mutableListOf<LanguageEdition>()
        try {
            ComposeTestFrames(controller.get()) {
                val view = LocalView.current
                SideEffect { root = view as? RootForTest }
                CompositionLocalProvider(
                    LocalWorkMetadataLoader provides { WorkMetadataResult.Unavailable },
                    LocalWorkReleaseDateLoader provides { null },
                ) {
                    MaterialTheme {
                        DetailScreen(
                            detail = WorkDetail(jpWork, emptyList()),
                            favorite = false,
                            connected = false,
                            onFavorite = {},
                            onFacet = {},
                            onPlay = {},
                            onSelectEdition = { selectedEditions += it },
                        )
                    }
                }
            }.use { frames ->
                frames.advance(24)
                val nodes = checkNotNull(root).semanticsOwner.getAllSemanticsNodes(
                    mergingEnabled = true,
                    skipDeactivatedNodes = true,
                )
                val jpChip = nodes.single { it.hasText("日本語") }
                val chsChip = nodes.single { it.hasText("简体中文") }
                assertTrue(jpChip.config[SemanticsProperties.Selected])
                assertFalse(chsChip.config[SemanticsProperties.Selected])
                assertTrue(checkNotNull(chsChip.config[SemanticsActions.OnClick].action).invoke())
                assertEquals(listOf(editions[1]), selectedEditions)
            }

            ComposeTestFrames(controller.get()) {
                val view = LocalView.current
                SideEffect { root = view as? RootForTest }
                CompositionLocalProvider(
                    LocalWorkMetadataLoader provides { WorkMetadataResult.Unavailable },
                    LocalWorkReleaseDateLoader provides { null },
                ) {
                    MaterialTheme {
                        CatalogScreen(
                            state = MainUi(catalog = CatalogUi(works = listOf(chsWork, jpWork), page = 1)),
                            gridState = rememberLazyGridState(),
                            restricted = true,
                            onSource = {},
                            onCategory = {},
                            onOpen = {},
                            onPage = {},
                            onRetrySeriesMembers = {},
                            onPickFacet = {},
                            onRemoveFacet = {},
                            onClearFacets = {},
                            onDisplaySettings = {},
                            recommendations = emptyList(),
                            onReleaseOrder = {},
                        )
                    }
                }
            }.use { frames ->
                frames.advance(24)
                val nodes = checkNotNull(root).semanticsOwner.getAllSemanticsNodes(
                    mergingEnabled = true,
                    skipDeactivatedNodes = true,
                )
                assertTrue(nodes.any { it.hasText("日本語原版") })
                assertTrue(nodes.any { it.hasText("2 语言") })
                assertFalse(nodes.any { it.hasText("简体中文译版") })
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun createViewModel(sources: Map<SourceId, SourceClient>): MainViewModel {
        val application = checkNotNull(RuntimeEnvironment.getApplication() as? OtohaApplication)
        val factory = viewModelFactory {
            initializer {
                MainViewModel(application, sources::getValue, Dispatchers.Unconfined)
            }
        }
        return ViewModelProvider.create(modelStore, factory)[MainViewModel::class]
    }

    private fun SemanticsNode.hasText(text: String): Boolean =
        config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true
}
