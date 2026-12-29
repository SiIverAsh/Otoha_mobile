package io.github.otoha.mobile

import android.content.ComponentName
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Looper
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.core.view.descendants
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.otoha.core.AsmrOneParser
import io.github.otoha.core.AudioTrack
import io.github.otoha.core.BrowseFilters
import io.github.otoha.core.CatalogPage
import io.github.otoha.core.ContentRating
import io.github.otoha.core.FacetKind
import io.github.otoha.core.FacetValue
import io.github.otoha.core.LanguageEdition
import io.github.otoha.core.PlaybackSnapshot
import io.github.otoha.core.ReleaseOrder
import io.github.otoha.core.SeriesMemberRetry
import io.github.otoha.core.SourceClient
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkDetail
import io.github.otoha.core.WorkMetadata
import io.github.otoha.core.WorkRef
import io.github.otoha.core.WorkSummary
import java.io.IOException
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MainViewModelSourceTest {
    private val one = TestSource(SourceId.ASMR_ONE, "123456", "https://one.test/audio.mp3")
    private val eighteen = TestSource(SourceId.ASMR18, "allages/rj123456", "https://eighteen.test/audio.m3u8")
    private val modelStore = ViewModelStore()
    private var fetchMetadata: suspend (WorkSummary) -> WorkMetadata? = { error("Unexpected card lookup") }
    private var fetchReleaseDate: suspend (WorkSummary) -> String? = { error("Unexpected release date lookup") }
    private val viewModel by lazy {
        val application = checkNotNull(RuntimeEnvironment.getApplication() as? OtohaApplication)
        val sources = listOf(one, eighteen).associateBy { it.source }
        val factory = viewModelFactory {
            initializer {
                MainViewModel(application, sources::getValue, Dispatchers.Unconfined, fetchMetadata,
                    fetchWorkReleaseDate = fetchReleaseDate)
            }
        }
        ViewModelProvider.create(modelStore, factory)[MainViewModel::class]
    }

    @Test
    fun releaseDateLookupIsOnDemandAndReusesOneRequestForTwoCards() = runBlocking {
        val requested = mutableListOf<WorkRef>()
        val date = CompletableDeferred<String>()
        fetchReleaseDate = { work ->
            requested += work.ref
            date.await()
        }
        viewModel.selectSource(SourceId.ASMR18)
        assertTrue(requested.isEmpty())
        assertNull(viewModel.loadWorkReleaseDate(one.work))
        assertEquals("2025-12-01", viewModel.loadWorkReleaseDate(eighteen.work.copy(releaseDate = "2025-12-01")))
        assertTrue(requested.isEmpty())

        val first = async(start = CoroutineStart.UNDISPATCHED) { viewModel.loadWorkReleaseDate(eighteen.work) }
        val second = async(start = CoroutineStart.UNDISPATCHED) { viewModel.loadWorkReleaseDate(eighteen.work) }
        assertEquals(listOf(eighteen.work.ref), requested)
        date.complete("2025-12-02")

        assertEquals("2025-12-02", first.await())
        assertEquals("2025-12-02", second.await())
        assertEquals(listOf(eighteen.work.ref), requested)
        assertTrue(eighteen.detailRequests.isEmpty())
    }

    @Test
    fun releaseDateRetriesTransportFailuresAndCachesAPublishedRecordWithoutADate() = runBlocking {
        var attempts = 0
        fetchReleaseDate = {
            if (++attempts == 1) throw IOException("offline")
            null
        }

        repeat(3) { assertNull(viewModel.loadWorkReleaseDate(eighteen.work)) }

        assertEquals(2, attempts)
    }

    @Test
    fun releaseDateFromDetailCanBeUsedWhenReturningToTheCard() = runBlocking {
        eighteen.loadDetail = { eighteen.detail.copy(summary = eighteen.work.copy(releaseDate = "2025-12-03")) }

        viewModel.open(eighteen.work)

        assertEquals("2025-12-03", viewModel.loadWorkReleaseDate(eighteen.work))
    }

    @Test
    fun publishedDateUpdatesSavedAndOpenWorksWithoutChangingLibraryOrder() = runBlocking {
        val published = "2024-02-29"
        fetchReleaseDate = { published }
        val store = viewModel.store
        val member = eighteen.work.copy(facets = listOf(eighteen.tag))
        val other = one.work.copy(releaseDate = "2025-01-01")
        store.toggleFavorite(member)
        store.toggleFavorite(other)
        val snapshot = PlaybackSnapshot(member, eighteen.detail.tracks, 0, 0L)
        val token = store.beginPlayback()
        store.savePlayback(snapshot, token, isPlaying = false)
        viewModel.open(member)

        assertEquals(published, viewModel.loadWorkReleaseDate(member))
        val saved = store.data.value
        assertEquals(listOf(other, member.copy(releaseDate = published)), saved.favorites)
        assertEquals(member.ref, saved.favorites.sortedByReleaseDate(ReleaseOrder.ASCENDING).first().ref)
        assertEquals(published, saved.recent.single().releaseDate)
        assertEquals(published, saved.snapshot?.work?.releaseDate)
        assertEquals(published, viewModel.state.value.detail?.summary?.releaseDate)
        store.savePlayback(snapshot, token, isPlaying = false)
        assertEquals(published, store.data.value.recent.single().releaseDate)
    }

    @After
    fun clearViewModel() {
        modelStore.clear()
    }

    @Test
    fun asmr18PickerResultCannotChangeTheAsmrOneCatalogAfterSwitching() {
        viewModel.selectSource(SourceId.ASMR18)
        viewModel.openFacetPicker(SourceId.ASMR18, FacetKind.TAG)
        val selected = requireNotNull(viewModel.state.value.facetPicker).options.single()
        viewModel.selectSource(SourceId.ASMR_ONE)

        viewModel.selectFacet(selected)

        assertEquals(SourceId.ASMR_ONE, viewModel.state.value.source)
        assertEquals(listOf(one.work), viewModel.state.value.catalog.works)
        assertEquals(emptyList<BrowseFilters>(), eighteen.filteredRequests)
    }

    @Test
    fun switchingSourcesRestoresEachSourcesFiltersAndCachedPage() {
        val circle = one.tag.copy(kind = FacetKind.CIRCLE, name = "Circle")
        val actor = one.tag.copy(kind = FacetKind.ACTOR, name = "Actor")
        val tags = listOf(one.tag, one.tag.copy(id = "2", name = "Second tag"))
        val oneFilters = BrowseFilters(listOf(circle, actor) + tags)

        viewModel.openFacetPicker(one.source, FacetKind.CIRCLE)
        viewModel.selectFacet(circle)
        viewModel.openFacetPicker(one.source, FacetKind.ACTOR)
        viewModel.selectFacet(actor)
        viewModel.openFacetPicker(one.source, FacetKind.TAG)
        viewModel.selectTags(one.source, tags)
        viewModel.loadCatalogPage(CatalogSelection(filters = oneFilters).key, 2)
        assertEquals(2, viewModel.state.value.catalog.page)

        viewModel.selectSource(eighteen.source)
        assertTrue(viewModel.state.value.filters.isEmpty)
        val series = eighteen.tag.copy(kind = FacetKind.SERIES, name = "Series")
        viewModel.openFacetPicker(eighteen.source, FacetKind.SERIES)
        viewModel.selectFacet(series)
        viewModel.openFacetPicker(eighteen.source, FacetKind.TAG)
        viewModel.selectTags(eighteen.source, listOf(eighteen.tag))
        val eighteenFilters = BrowseFilters(listOf(series, eighteen.tag))
        val oneRequests = one.pagesRequested.toList()
        val eighteenRequests = eighteen.pagesRequested.toList()

        viewModel.selectSource(one.source)
        assertEquals(oneFilters, viewModel.state.value.filters)
        assertEquals(2, viewModel.state.value.catalog.page)
        assertEquals(oneRequests, one.pagesRequested)

        viewModel.selectSource(eighteen.source)
        assertEquals(eighteenFilters, viewModel.state.value.filters)
        assertEquals(1, viewModel.state.value.catalog.page)
        assertEquals(eighteenRequests, eighteen.pagesRequested)
    }

    @Test
    fun clearingAndRemovingFiltersOnlyChangesTheActiveSource() {
        val secondTag = one.tag.copy(id = "2", name = "Second tag")
        val oneTags = listOf(one.tag, secondTag)
        viewModel.openFacetPicker(one.source, FacetKind.TAG)
        viewModel.selectTags(one.source, oneTags)

        viewModel.selectSource(eighteen.source)
        viewModel.openFacetPicker(eighteen.source, FacetKind.TAG)
        viewModel.selectTags(eighteen.source, listOf(eighteen.tag))
        viewModel.removeFacet(one.tag)
        assertEquals(listOf(eighteen.tag), viewModel.state.value.filters.values)
        viewModel.clearFacets()

        viewModel.selectSource(one.source)
        assertEquals(oneTags, viewModel.state.value.filters.values)
        viewModel.removeFacet(one.tag)
        viewModel.selectSource(eighteen.source)
        assertTrue(viewModel.state.value.filters.isEmpty)
        viewModel.selectSource(one.source)
        assertEquals(listOf(secondTag), viewModel.state.value.filters.values)
    }

    @Test
    fun tagSelectionAppliesOnceAndRemainsInEffectAcrossPagesUntilRemoved() {
        val secondTag = one.tag.copy(id = "2", name = "Second tag")
        val tags = listOf(one.tag, secondTag)
        one.tagOptions = tags
        viewModel.openFacetPicker(one.source, FacetKind.TAG)
        viewModel.selectTags(one.source, tags)
        val combined = BrowseFilters(tags)
        assertEquals(listOf(combined), one.filteredRequests)
        assertEquals(tags.reversed(), viewModel.store.data.value.recentTagClicks.map { it.tag })

        viewModel.loadCatalogPage(CatalogSelection(filters = combined).key, 2)
        assertEquals(listOf(combined, combined), one.filteredRequests)
        assertEquals(2, viewModel.state.value.catalog.page)

        viewModel.removeFacet(one.tag)
        val remaining = BrowseFilters(listOf(secondTag))
        assertEquals(remaining, viewModel.state.value.filters)
        assertEquals(listOf(combined, combined, remaining), one.filteredRequests)
        assertEquals(1, viewModel.state.value.catalog.page)

        viewModel.openFacetPicker(one.source, FacetKind.TAG)
        viewModel.selectTags(one.source, emptyList())
        assertTrue(viewModel.state.value.filters.isEmpty)
        // Clearing the filters reopens the unfiltered first page from memory.
        assertEquals(listOf(1, 1, 2, 1), one.pagesRequested)
    }

    @Test
    fun asmr18PickerCombinesCircleActorSeriesAndTagsAcrossPages() {
        val circle = FacetValue(eighteen.source, FacetKind.CIRCLE, "https://asmr18.fans/circle/crescendo/", "Crescendo")
        val actor = FacetValue(eighteen.source, FacetKind.ACTOR, "https://asmr18.fans/cv/actor/", "Actor")
        val series = FacetValue(eighteen.source, FacetKind.SERIES, "https://asmr18.fans/series/album/", "Album")
        val selectedTag = FacetValue(eighteen.source, FacetKind.TAG, "https://asmr18.fans/genre/asmr/", "ASMR")
        eighteen.tagOptions = listOf(selectedTag)
        eighteen.taggedPages = mapOf(1 to listOf(eighteen.work.copy(facets = listOf(series))), 2 to emptyList())

        viewModel.selectSource(eighteen.source)
        eighteen.tagOptions = listOf(circle)
        viewModel.openFacetPicker(eighteen.source, FacetKind.CIRCLE)
        viewModel.selectFacet(circle)
        eighteen.tagOptions = listOf(actor)
        viewModel.openFacetPicker(eighteen.source, FacetKind.ACTOR)
        viewModel.selectFacet(actor)
        eighteen.tagOptions = listOf(series)
        viewModel.openFacetPicker(eighteen.source, FacetKind.SERIES)
        viewModel.selectFacet(series)
        eighteen.tagOptions = listOf(selectedTag)
        viewModel.openFacetPicker(eighteen.source, FacetKind.TAG)
        viewModel.selectTags(eighteen.source, listOf(selectedTag))

        val expected = BrowseFilters(listOf(circle, actor, series, selectedTag))
        assertEquals(expected, viewModel.state.value.filters)
        assertEquals(expected, eighteen.filteredRequests.last())

        viewModel.loadCatalogPage(CatalogSelection(eighteen.source, filters = expected).key, 2)
        assertEquals(CatalogUi(page = 2), viewModel.state.value.catalog)
    }

    @Test
    fun oldTagPickerCannotClearTheNewSourcesSelection() {
        viewModel.openFacetPicker(one.source, FacetKind.TAG)
        viewModel.selectSource(eighteen.source)
        viewModel.selectDetailFacet(eighteen.work, eighteen.tag)
        viewModel.openFacetPicker(eighteen.source, FacetKind.TAG)

        viewModel.selectTags(one.source, emptyList())

        assertEquals(BrowseFilters(listOf(eighteen.tag)), viewModel.state.value.filters)
        assertEquals(eighteen.source, viewModel.state.value.facetPicker?.source)
    }

    @Test
    fun seriesPickerLooksUpOnlyVisibleCardsAndRemembersConfirmedResults() {
        val series = FacetValue(one.source, FacetKind.SERIES, "SRI001", "夜航", "home")
        val standalone = one.work.copy(ref = one.work.ref.copy(id = "standalone"))
        val hidden = one.work.copy(ref = one.work.ref.copy(id = "hidden"), rating = ContentRating.R18)
        one.pageWorks = listOf(one.work, standalone, hidden)
        val requests = mutableListOf<WorkRef>()
        one.seriesFor = { work ->
            requests += work.ref
            series.takeIf { work.ref == one.work.ref }
        }

        viewModel.openFacetPicker(one.source, FacetKind.SERIES)
        assertEquals(listOf(series), viewModel.state.value.facetPicker?.options)
        assertEquals(series, viewModel.state.value.catalog.works.first().series)
        viewModel.closeFacetPicker()
        viewModel.openFacetPicker(one.source, FacetKind.SERIES)
        assertEquals(listOf(one.work.ref, standalone.ref), requests)
    }

    @Test
    fun seriesPickerWaitsForTheFirstCatalogPage() {
        val page = CompletableDeferred<CatalogPage>()
        one.loadPage = { page.await() }
        val series = FacetValue(one.source, FacetKind.SERIES, "SRI001", "夜航", "home")
        one.seriesFor = { series }

        viewModel.openFacetPicker(one.source, FacetKind.SERIES)
        page.complete(CatalogPage(listOf(one.work), 1, hasMore = false))

        assertEquals(1, viewModel.state.value.catalog.page)
        assertEquals(listOf(series), viewModel.state.value.facetPicker?.options)
        assertEquals(series, viewModel.state.value.catalog.works.single().series)
    }

    @Test
    fun seriesPickerDuringPaginationLooksUpOnlyTheNewPage() {
        val nextPage = CompletableDeferred<CatalogPage>()
        val secondWork = one.work.copy(ref = one.work.ref.copy(id = "234567"))
        val requests = mutableListOf<WorkRef>()
        one.seriesFor = { work ->
            requests += work.ref
            null
        }
        assertEquals(1, viewModel.state.value.catalog.page)
        one.loadPage = { nextPage.await() }
        viewModel.loadCatalogPage(CatalogSelection(one.source).key, 2)

        viewModel.openFacetPicker(one.source, FacetKind.SERIES)
        nextPage.complete(CatalogPage(listOf(secondWork), 2, hasMore = false))

        assertEquals(2, viewModel.state.value.catalog.page)
        assertEquals(listOf(secondWork.ref), requests)
        assertFalse(requireNotNull(viewModel.state.value.facetPicker).loading)
    }

    @Test
    fun seriesPickerIncludesTheCurrentPageAfterOtherWorksEvictItFromTheCache() {
        val series = FacetValue(one.source, FacetKind.SERIES, "SRI001", "夜航", "home")
        val member = one.work.copy(facets = listOf(series))
        one.pageWorks = listOf(member)
        assertEquals(listOf(member), viewModel.state.value.catalog.works)

        one.pageWorks = List(601) { index ->
            one.work.copy(ref = one.work.ref.copy(id = "search-$index"))
        }
        viewModel.search("other works")
        viewModel.openFacetPicker(one.source, FacetKind.SERIES)

        assertEquals(listOf(series), viewModel.state.value.facetPicker?.options)
    }

    @Test
    fun seriesLookupFailuresCanBeRetriedAndCancelledResultsCannotChangeOtherPickers() {
        val series = FacetValue(one.source, FacetKind.SERIES, "SRI001", "夜航", "home")
        one.seriesFor = { throw IOException("offline") }
        viewModel.openFacetPicker(one.source, FacetKind.SERIES)
        assertTrue(!viewModel.state.value.facetPicker?.error.isNullOrBlank())

        var pending: Continuation<FacetValue?>? = null
        one.seriesFor = { suspendCoroutine { pending = it } }
        viewModel.openFacetPicker(one.source, FacetKind.SERIES, reload = true)
        viewModel.selectSource(eighteen.source)
        viewModel.openFacetPicker(eighteen.source, FacetKind.TAG)
        requireNotNull(pending).resume(series)
        assertEquals(FacetKind.TAG, viewModel.state.value.facetPicker?.kind)
        assertNull(viewModel.withKnownSeries(one.work).series)
    }

    @Test
    fun finalSeriesPageCanHaveNoMembersAvailableOnTheAudioSource() {
        val series = FacetValue(one.source, FacetKind.SERIES, "SRI001", "夜航", "home")
        one.taggedPages = mapOf(1 to listOf(one.work.copy(facets = listOf(series))), 2 to emptyList())
        viewModel.browseFacet(series)
        viewModel.loadCatalogPage(CatalogSelection(one.source).withFacet(series).key, 2)
        assertEquals(CatalogUi(page = 2), viewModel.state.value.catalog)
    }

    @Test
    fun seriesFromAnArchiveSurvivesSparseDetailAndCatalogAndSearchPageCaches() {
        val series = eighteen.tag.copy(kind = FacetKind.SERIES, id = "series", name = "夜航")
        val member = eighteen.work.copy(facets = listOf(series))
        eighteen.taggedPages = mapOf(1 to listOf(member))
        viewModel.selectSource(eighteen.source)
        viewModel.search("Work")
        viewModel.selectSearchSource(eighteen.source)
        viewModel.browseFacet(series)
        assertEquals(BrowseFilters(listOf(series)), viewModel.state.value.filters)
        assertEquals(listOf(member), viewModel.state.value.catalog.works)
        viewModel.open(member)
        assertEquals(series, viewModel.state.value.detail?.summary?.series)

        viewModel.closeDetail()
        viewModel.clearFacets()
        assertEquals(series, viewModel.state.value.catalog.works.single().series)
        assertEquals(series, viewModel.state.value.search.pages.getValue(eighteen.source).works.single().series)
        assertNull(viewModel.state.value.search.pages.getValue(one.source).works.single().series)
    }

    @Test
    fun newlyPublishedDetailSeriesReplacesTheCachedSeries() = runBlocking {
        val oldSeries = eighteen.tag.copy(kind = FacetKind.SERIES, id = "old", name = "旧系列")
        val newSeries = oldSeries.copy(id = "new", name = "新系列")
        val oldCard = eighteen.work.copy(facets = listOf(oldSeries))
        eighteen.pageWorks = listOf(oldCard)
        eighteen.loadDetail = { eighteen.detail.copy(summary = eighteen.work.copy(facets = listOf(newSeries))) }
        fetchMetadata = { WorkMetadata(series = oldSeries) }
        viewModel.selectSource(eighteen.source)
        viewModel.loadWorkMetadata(oldCard)
        assertEquals(oldSeries, viewModel.state.value.catalog.works.single().series)

        viewModel.open(oldCard)

        assertEquals(newSeries, viewModel.state.value.detail?.summary?.series)
        viewModel.applyCachedSeries(oldCard)
        assertEquals(newSeries, viewModel.state.value.catalog.works.single().series)
        assertEquals(newSeries, viewModel.withKnownSeries(oldCard).series)
    }

    @Test
    fun workTagsFollowTheirWorkAcrossBothSourceTabs() {
        viewModel.selectSource(SourceId.ASMR18)
        viewModel.selectDetailFacet(one.work, one.tag)
        assertEquals(SourceId.ASMR_ONE, viewModel.state.value.source)
        assertEquals(listOf(one.work), viewModel.state.value.catalog.works)

        viewModel.selectDetailFacet(eighteen.work, eighteen.tag)
        assertEquals(SourceId.ASMR18, viewModel.state.value.source)
        assertEquals(listOf(eighteen.work), viewModel.state.value.catalog.works)
        assertEquals(listOf(BrowseFilters(listOf(one.tag))), one.filteredRequests)
        assertEquals(listOf(BrowseFilters(listOf(eighteen.tag))), eighteen.filteredRequests)
        assertEquals(listOf(eighteen.tag, one.tag), viewModel.store.data.value.recentTagClicks.map { it.tag })
    }

    @Test
    fun browsingAWorksFacetRestoresTheOtherFiltersForItsSource() {
        val actor = eighteen.tag.copy(kind = FacetKind.ACTOR, name = "Actor")
        viewModel.selectSource(eighteen.source)
        viewModel.openFacetPicker(eighteen.source, FacetKind.ACTOR)
        viewModel.selectFacet(actor)
        viewModel.selectSource(one.source)
        viewModel.openFacetPicker(one.source, FacetKind.TAG)
        viewModel.selectTags(one.source, listOf(one.tag))

        viewModel.selectDetailFacet(eighteen.work, eighteen.tag)

        val combined = BrowseFilters(listOf(actor, eighteen.tag))
        assertEquals(eighteen.source, viewModel.state.value.source)
        assertEquals(combined, viewModel.state.value.filters)
        assertEquals(combined, eighteen.filteredRequests.last())
        viewModel.selectSource(one.source)
        assertEquals(listOf(one.tag), viewModel.state.value.filters.values)
    }

    @Test
    @Config(qualifiers = "w412dp-h1200dp")
    @LooperMode(LooperMode.Mode.PAUSED)
    fun coverMovesFromGridBeforeTracksArriveAndReturnsToTheSameCard() {
        val app = checkNotNull(RuntimeEnvironment.getApplication() as? OtohaApplication)
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        val response = CompletableDeferred<WorkDetail>()
        one.loadDetail = { response.await() }
        fetchMetadata = { null }
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        try {
            val activity = controller.get()
            ComposeTestFrames(activity) { OtohaApp(viewModel) }.use { frames ->
                frames.advance(36)
                val content = activity.requireViewById<ViewGroup>(android.R.id.content)
                val root = content.descendants.filterIsInstance<RootForTest>().single()
                fun nodes() = root.semanticsOwner.getAllSemanticsNodes(
                    mergingEnabled = true,
                    skipDeactivatedNodes = true,
                )
                fun card() = nodes().single {
                    it.config.getOrNull(SemanticsActions.OnClick)?.label == "打开作品详情"
                }
                fun covers() = nodes().filter {
                    it.config.getOrNull(SemanticsProperties.ContentDescription) == listOf("暂无作品封面")
                }
                fun cover() = covers().single().boundsInRoot

                val original = card().boundsInRoot
                assertTrue(checkNotNull(card().config[SemanticsActions.OnClick].action)())
                frames.advance(6)
                val moving = cover()
                frames.advance(24)
                val loaded = cover()
                assertTrue(viewModel.state.value.detailLoading)
                assertTrue(
                    "Expected $moving between $original and $loaded",
                    moving.top > loaded.top && moving.top < original.top,
                )

                response.complete(one.detail)
                frames.advance(24)
                assertEquals(loaded, cover())
                activity.onBackPressedDispatcher.onBackPressed()
                frames.advance(32)
                assertEquals(original, card().boundsInRoot)
                assertNull(viewModel.state.value.detail)

                // A different player item may open while the card is loading.
                val pending = CompletableDeferred<WorkDetail>()
                one.loadDetail = { pending.await() }
                eighteen.loadDetail = { pending.await() }
                assertTrue(checkNotNull(card().config[SemanticsActions.OnClick].action)())
                frames.advance(24)
                assertEquals(loaded, cover())
                viewModel.open(eighteen.work)
                frames.advance(24)
                assertTrue(covers().isEmpty())
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    @Config(qualifiers = "w412dp-h1200dp")
    @LooperMode(LooperMode.Mode.PAUSED)
    fun detailActorChipStaysOnDiscoveryWhileSwitchingSources() {
        val app = checkNotNull(RuntimeEnvironment.getApplication() as? OtohaApplication)
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        val actor = one.tag.copy(kind = FacetKind.ACTOR, name = "Alice")
        val archiveUrl = "https://asmr18.fans/cv/alice/"
        val archive = FacetValue(eighteen.source, FacetKind.ACTOR, archiveUrl, actor.name, archiveUrl)
        one.loadDetail = { one.detail.copy(summary = one.work.copy(facets = listOf(actor))) }
        eighteen.tagOptions = listOf(archive)
        fetchMetadata = { null }
        fetchReleaseDate = { null }
        viewModel.open(one.work)
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        try {
            val activity = controller.get()
            ComposeTestFrames(activity) { OtohaApp(viewModel) }.use { frames ->
                frames.advance(24)
                val content = activity.requireViewById<ViewGroup>(android.R.id.content)
                val root = content.descendants.filterIsInstance<RootForTest>().single()
                fun node(label: String) = root.semanticsOwner.getAllSemanticsNodes(
                    mergingEnabled = true, skipDeactivatedNodes = true,
                ).single { it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == label } == true }
                fun click(label: String) {
                    assertTrue(checkNotNull(node(label).config[SemanticsActions.OnClick].action)())
                    frames.advance(24)
                }

                click(actor.name)
                node("声优：Alice")
                click("ASMR18")
                node("声优：Alice")
                assertEquals(listOf(archive), eighteen.filteredRequests.single().values)
                click("ASMR.one")
                click("声优：Alice")
                assertTrue(viewModel.state.value.filters.isEmpty)
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun detailTagUsesTheOtherSitesArchiveAndRestoresEachPageOnReturn() {
        val tag = one.tag.copy(name = "掏耳", queryValue = "Ear cleaning", japaneseTagName = "耳かき")
        val url = "https://asmr18.fans/genre/ear-cleaning/"
        val archive = FacetValue(eighteen.source, FacetKind.TAG, url, "耳かき", url)
        eighteen.tagOptions = listOf(archive)
        val actor = eighteen.tag.copy(kind = FacetKind.ACTOR, name = "Actor")
        viewModel.selectSource(eighteen.source)
        viewModel.openFacetPicker(eighteen.source, FacetKind.ACTOR)
        viewModel.selectFacet(actor)
        viewModel.selectDetailFacet(one.work, tag)
        viewModel.loadCatalogPage(viewModel.state.value.catalogSelection.key, 2)

        viewModel.selectSource(eighteen.source)

        val combined = BrowseFilters(listOf(actor, archive))
        assertEquals(combined, viewModel.state.value.filters)
        assertEquals(combined, eighteen.filteredRequests.last())
        viewModel.loadCatalogPage(viewModel.state.value.catalogSelection.key, 2)
        assertEquals(combined, eighteen.filteredRequests.last())
        val requests = eighteen.pagesRequested.toList()
        viewModel.selectSource(one.source)
        assertEquals(2, viewModel.state.value.catalog.page)
        assertEquals(listOf(tag), viewModel.state.value.filters.values)
        viewModel.selectSource(eighteen.source)
        assertEquals(2, viewModel.state.value.catalog.page)
        assertEquals(requests, eighteen.pagesRequested)
        assertEquals(listOf(tag), viewModel.store.data.value.recentTagClicks.map { it.tag })
    }

    @Test
    fun removingTheCarriedActorStopsCrossSourceFiltering() {
        val actor = eighteen.tag.copy(kind = FacetKind.ACTOR, id = "archive", name = "Alice")
        val other = one.tag.copy(kind = FacetKind.ACTOR, id = "va-id", name = "Alice")
        one.tagOptions = listOf(other)
        viewModel.selectDetailFacet(eighteen.work, actor)
        viewModel.selectSource(one.source)
        assertEquals(listOf(other), viewModel.state.value.filters.values)
        viewModel.removeFacet(other)
        viewModel.selectSource(eighteen.source)
        assertTrue(viewModel.state.value.filters.isEmpty)
    }

    @Test
    fun anotherDetailFacetKeepsThePreviousKindLocalAndOnlyCarriesTheLatestClick() {
        val actor = one.tag.copy(kind = FacetKind.ACTOR, name = "Alice")
        val circle = one.tag.copy(kind = FacetKind.CIRCLE, name = "Night")
        val archive = circle.copy(source = eighteen.source, id = "archive")
        eighteen.tagOptions = listOf(archive)
        viewModel.selectDetailFacet(one.work, actor)
        viewModel.selectDetailFacet(one.work, circle)
        assertEquals(listOf(actor, circle), viewModel.state.value.filters.values)
        viewModel.selectSource(eighteen.source)
        assertEquals(listOf(archive), viewModel.state.value.filters.values)
        viewModel.selectSource(one.source)
        assertEquals(listOf(actor, circle), viewModel.state.value.filters.values)
    }

    @Test
    fun unmatchedFacetDoesNotEraseTheManualSelectionOnTheOtherSource() {
        val localActor = eighteen.tag.copy(kind = FacetKind.ACTOR)
        viewModel.selectSource(eighteen.source)
        viewModel.openFacetPicker(eighteen.source, FacetKind.ACTOR)
        viewModel.selectFacet(localActor)
        val actor = one.tag.copy(kind = FacetKind.ACTOR, name = "Missing")
        viewModel.selectDetailFacet(one.work, actor)
        viewModel.selectSource(eighteen.source)
        assertEquals(listOf(actor), viewModel.state.value.catalogSelection.visibleFacets)
        viewModel.selectSource(one.source)
        viewModel.removeFacet(actor)
        viewModel.selectSource(eighteen.source)
        assertEquals(listOf(localActor), viewModel.state.value.filters.values)
    }

    @Test
    fun unmatchedDetailFacetRemainsVisibleAndRefreshCanFindANewArchive() {
        val circle = one.tag.copy(kind = FacetKind.CIRCLE, name = "Night studio")
        val url = "https://asmr18.fans/circle/night/"
        val archive = FacetValue(eighteen.source, FacetKind.CIRCLE, url, circle.name, url)
        viewModel.selectDetailFacet(one.work, circle)
        viewModel.selectSource(eighteen.source)

        val unmatched = viewModel.state.value
        assertEquals(eighteen.source, unmatched.source)
        assertEquals(listOf(circle), unmatched.catalogSelection.visibleFacets)
        assertTrue(unmatched.filters.isEmpty)
        assertTrue(unmatched.catalog.works.isEmpty())
        assertTrue(eighteen.pagesRequested.isEmpty())

        eighteen.tagOptions = listOf(archive)
        viewModel.loadCatalogPage(unmatched.catalogSelection.key, 1)
        assertNull(viewModel.state.value.pendingFacet)
        assertEquals(listOf(archive), eighteen.filteredRequests.single().values)
    }

    @Test
    fun cancelledLookupCannotReplaceTheOriginalCatalogOrPoisonTheNextLookup() {
        var pending: Continuation<List<FacetValue>>? = null
        eighteen.loadOptions = { suspendCoroutine { pending = it } }
        viewModel.selectDetailFacet(one.work, one.tag)
        val original = viewModel.state.value.catalog
        viewModel.selectSource(eighteen.source)
        assertTrue(viewModel.state.value.catalog.loading)
        assertEquals(listOf(one.tag), viewModel.state.value.catalogSelection.visibleFacets)

        viewModel.selectSource(one.source)
        checkNotNull(pending).resume(listOf(eighteen.tag.copy(id = "stale")))

        assertEquals(original, viewModel.state.value.catalog)
        assertEquals(one.source, viewModel.state.value.source)
        assertTrue(eighteen.pagesRequested.isEmpty())
        eighteen.loadOptions = { listOf(eighteen.tag) }
        viewModel.selectSource(eighteen.source)
        assertEquals(listOf(eighteen.tag), eighteen.filteredRequests.single().values)
    }

    @Test
    fun failedLookupCanBeRetriedAndClearingWhilePendingEndsTheDetailFilter() {
        eighteen.loadOptions = { throw IOException("offline") }
        viewModel.selectDetailFacet(one.work, one.tag)
        viewModel.selectSource(eighteen.source)
        val failed = viewModel.state.value
        assertEquals("offline", failed.catalog.request?.error)
        assertEquals(one.tag, failed.pendingFacet)
        assertTrue(eighteen.pagesRequested.isEmpty())

        var pending: Continuation<List<FacetValue>>? = null
        eighteen.loadOptions = { suspendCoroutine { pending = it } }
        viewModel.loadCatalogPage(failed.catalogSelection.key, 1)
        assertTrue(viewModel.state.value.catalog.loading)
        viewModel.clearFacets()
        checkNotNull(pending).resume(listOf(eighteen.tag))
        assertTrue(viewModel.state.value.catalogSelection.visibleFacets.isEmpty())
        assertTrue(eighteen.filteredRequests.isEmpty())
        viewModel.selectSource(one.source)
        assertTrue(viewModel.state.value.filters.isEmpty)
    }

    @Test
    fun seriesUsesTheSameEditionToResolveTheDlsiteIdOnAsmrOne() {
        val archive = eighteen.tag.copy(kind = FacetKind.SERIES, name = "夜航")
        val series = FacetValue(one.source, FacetKind.SERIES, "SRI123", archive.name, "home")
        one.seriesFor = { edition ->
            assertEquals(one.source, edition.ref.source)
            assertEquals(eighteen.work.workNumber, edition.workNumber)
            assertNull(edition.series)
            series
        }
        viewModel.selectDetailFacet(eighteen.work.copy(facets = listOf(archive)), archive)
        viewModel.selectSource(one.source)

        assertEquals(listOf(series), one.filteredRequests.single().values)
        assertEquals(series, viewModel.state.value.filters.values.single())
    }

    @Test
    fun playerAndFollowEntriesDoNotCarryTheirFiltersAcrossSources() {
        viewModel.selectPlayerFacet(one.work, one.tag)
        viewModel.selectSource(eighteen.source)
        assertTrue(viewModel.state.value.filters.isEmpty)
        val actor = eighteen.tag.copy(kind = FacetKind.ACTOR)
        viewModel.browseFollow(actor)
        viewModel.selectSource(one.source)
        assertEquals(listOf(one.tag), viewModel.state.value.filters.values)
        viewModel.selectSource(eighteen.source)
        assertEquals(listOf(actor), viewModel.state.value.filters.values)
    }

    @Test
    fun thePreviousCatalogsNextPageCannotLoadOnTheNewSource() {
        val oneKey = CatalogSelection(SourceId.ASMR_ONE).key
        val eighteenKey = CatalogSelection(SourceId.ASMR18).key
        viewModel.selectSource(SourceId.ASMR18)

        viewModel.loadCatalogPage(oneKey, 2)
        assertEquals(listOf(1), eighteen.pagesRequested)
        assertEquals(1, viewModel.state.value.catalog.page)

        viewModel.loadCatalogPage(eighteenKey, 2)
        assertEquals(listOf(1, 2), eighteen.pagesRequested)
        assertEquals(2, viewModel.state.value.catalog.page)
    }

    @Test
    fun catalogCanJumpForwardAndBackToAnAlreadyCachedPage() {
        val key = CatalogSelection(SourceId.ASMR_ONE).key
        val first = viewModel.state.value.catalog

        viewModel.loadCatalogPage(key, 7)
        assertEquals(7, viewModel.state.value.catalog.page)

        viewModel.loadCatalogPage(key, 1)
        assertEquals(first, viewModel.state.value.catalog)
        assertEquals(listOf(1, 7), one.pagesRequested)
    }

    @Test
    fun changingReleaseOrderResetsThePageAndKeepsTheCurrentFilter() {
        val original = CatalogSelection().withFacet(one.tag)
        val ascending = original.copy(releaseOrder = ReleaseOrder.ASCENDING)
        viewModel.browseFacet(one.tag)
        viewModel.loadCatalogPage(original.key, 2)
        viewModel.selectReleaseOrder(ReleaseOrder.ASCENDING)
        viewModel.loadCatalogPage(original.key, 2)
        assertEquals(1, viewModel.state.value.catalog.page)

        viewModel.loadCatalogPage(ascending.key, 2)
        assertEquals(2, viewModel.state.value.catalog.page)
        assertEquals(original.filters, viewModel.state.value.filters)
        assertEquals(listOf(null, null, ReleaseOrder.ASCENDING, ReleaseOrder.ASCENDING), one.filteredOrders)

        viewModel.selectSource(eighteen.source)
        viewModel.selectReleaseOrder(ReleaseOrder.DESCENDING)
        assertNull(viewModel.state.value.releaseOrder)
        viewModel.selectSource(one.source)
        assertEquals(ReleaseOrder.ASCENDING, viewModel.state.value.releaseOrder)
        viewModel.selectReleaseOrder(null)
        assertNull(viewModel.state.value.releaseOrder)
    }

    @Test
    fun reopeningAFilterReusesItsFirstPageUntilExplicitRefresh() {
        val key = CatalogSelection().withFacet(one.tag).key
        viewModel.browseFacet(one.tag)
        viewModel.loadCatalogPage(key, 2)
        viewModel.clearFacets()
        viewModel.browseFacet(one.tag)
        assertEquals(1, viewModel.state.value.catalog.page)
        assertEquals(listOf(1, 1, 2), one.pagesRequested)
        viewModel.loadCatalogPage(key, 1)
        viewModel.loadCatalogPage(key, 2)
        assertEquals(listOf(1, 1, 2, 1, 2), one.pagesRequested)
    }

    @Test
    fun searchOnlyLoadsTheSelectedSourceAndReusesRecentQueriesByPage() {
        viewModel.search("Work")
        assertTrue(eighteen.searchOrders.isEmpty())
        viewModel.loadSearchPage(one.source, 2)
        viewModel.search("Other")
        viewModel.search(" Work ")
        viewModel.loadSearchPage(one.source, 2)
        assertEquals(listOf(1, 1, 2, 1), one.pagesRequested)
        viewModel.selectSearchSource(eighteen.source)
        assertEquals(listOf(1), eighteen.pagesRequested)
        viewModel.selectSearchSource(one.source)
        assertEquals(2, viewModel.state.value.search.pages.getValue(one.source).page)
        assertEquals(listOf(1, 1, 2, 1), one.pagesRequested)
    }

    @Test
    fun reorderingSearchRestartsOnlyAsmrOneAndDiscardsItsOldPages() {
        viewModel.search("Work")
        viewModel.loadSearchPage(one.source, 2)
        viewModel.selectSearchSource(eighteen.source)
        viewModel.loadSearchPage(eighteen.source, 2)
        viewModel.selectSearchSource(one.source)
        viewModel.selectSearchReleaseOrder(ReleaseOrder.DESCENDING)
        assertEquals(1, viewModel.state.value.search.pages.getValue(one.source).page)
        assertEquals(2, viewModel.state.value.search.pages.getValue(eighteen.source).page)
        viewModel.loadSearchPage(one.source, 2)
        viewModel.selectSearchReleaseOrder(ReleaseOrder.ASCENDING)
        viewModel.search("New query")
        viewModel.selectSearchSource(eighteen.source)

        assertEquals(listOf(null, null, ReleaseOrder.DESCENDING, ReleaseOrder.DESCENDING,
            ReleaseOrder.ASCENDING, ReleaseOrder.ASCENDING), one.searchOrders)
        assertEquals(listOf(null, null, null), eighteen.searchOrders)
        assertNull(viewModel.state.value.releaseOrder)
    }

    @Test
    fun anOlderSearchPageCannotReplaceTheNewReleaseOrder() {
        viewModel.search("Work")
        var pending: Continuation<CatalogPage>? = null
        one.loadPage = { page ->
            if (page == 2) suspendCoroutine { pending = it } else CatalogPage(listOf(one.work), page, true)
        }
        viewModel.loadSearchPage(one.source, 2)
        viewModel.selectSearchReleaseOrder(ReleaseOrder.ASCENDING)
        checkNotNull(pending).resume(CatalogPage(listOf(one.work), 2, false))
        assertEquals(1, viewModel.state.value.search.pages.getValue(one.source).page)
        assertEquals(ReleaseOrder.ASCENDING, viewModel.state.value.search.releaseOrder)
    }

    @Test
    fun anEmptyTerminalSearchJumpKeepsTheCurrentPageAndCanBeRetried() {
        val target = 20
        var targetWorks = emptyList<WorkSummary>()
        one.loadPage = { page ->
            val works = if (page == target) targetWorks else listOf(one.work)
            CatalogPage(works, page, hasMore = page == 1)
        }
        viewModel.search("Work")
        val before = viewModel.state.value.search.pages.getValue(SourceId.ASMR_ONE)

        viewModel.loadSearchPage(SourceId.ASMR_ONE, target)

        val failed = viewModel.state.value.search.pages.getValue(SourceId.ASMR_ONE)
        assertEquals(before, failed.copy(request = null))
        val request = checkNotNull(failed.request)
        assertEquals(target, request.page)
        assertTrue(!request.error.isNullOrBlank())

        targetWorks = listOf(one.work)
        viewModel.loadSearchPage(SourceId.ASMR_ONE, target)
        val retried = viewModel.state.value.search.pages.getValue(SourceId.ASMR_ONE)
        assertEquals(CatalogUi(targetWorks, target), retried)
        assertEquals(listOf(1, 1, target, target), one.pagesRequested)
    }

    @Test
    fun detailLoadsAudioFromTheWorksSourceEvenWhenTheOtherTabIsSelected() {
        viewModel.selectSource(SourceId.ASMR18)
        viewModel.open(one.work)
        assertEquals(one.detail, viewModel.state.value.detail)

        viewModel.selectSource(SourceId.ASMR_ONE)
        viewModel.open(eighteen.work)
        assertEquals(eighteen.detail, viewModel.state.value.detail)
        assertEquals(listOf(one.work.ref), one.detailRequests)
        assertEquals(listOf(eighteen.work.ref), eighteen.detailRequests)
    }

    @Test
    fun cancelledDetailResponseCannotReplaceTheOtherSourcesAudio() {
        var pending: Continuation<WorkDetail>? = null
        one.loadDetail = { suspendCoroutine { pending = it } }

        viewModel.open(one.work)
        viewModel.selectSource(SourceId.ASMR18)
        viewModel.open(eighteen.work)
        requireNotNull(pending).resume(one.detail)

        assertEquals(eighteen.detail, viewModel.state.value.detail)
    }

    @Test
    fun asmr18PlaybackLookupFailureClearsLoadingAndAllowsReopeningTheSameWork() {
        val pending = CompletableDeferred<WorkDetail>()
        eighteen.loadDetail = { pending.await() }
        viewModel.selectSource(eighteen.source)
        viewModel.open(eighteen.work)
        assertTrue(viewModel.state.value.detailLoading)
        pending.completeExceptionally(IOException("Playback unavailable"))
        assertFalse(viewModel.state.value.detailLoading)
        assertNull(viewModel.state.value.detail)
        assertEquals("Playback unavailable", viewModel.state.value.message)

        eighteen.loadDetail = { eighteen.detail }
        viewModel.open(eighteen.work)
        assertEquals(eighteen.detail, viewModel.state.value.detail)
        assertFalse(viewModel.state.value.detailLoading)
        assertEquals(listOf(eighteen.work.ref, eighteen.work.ref), eighteen.detailRequests)
    }

    @Test
    fun sparseDetailShowsTracksBeforeItsSeriesArrivesAndReusesTheSeriesOnReopen() {
        val series = FacetValue(one.source, FacetKind.SERIES, "SRI001", "夜航", "home")
        var pending: Continuation<FacetValue?>? = null
        val lookups = mutableListOf<WorkRef>()
        one.seriesFor = { work ->
            lookups += work.ref
            suspendCoroutine { pending = it }
        }

        viewModel.open(one.work)
        assertEquals(one.detail, viewModel.state.value.detail)
        assertFalse(viewModel.state.value.detailLoading)
        requireNotNull(pending).resume(series)
        val member = one.work.copy(facets = listOf(series))
        assertEquals(one.detail.copy(summary = member), viewModel.state.value.detail)
        assertEquals(member, viewModel.state.value.catalog.works.single())

        viewModel.closeDetail()
        viewModel.open(one.work)
        assertEquals(series, viewModel.state.value.detail?.summary?.series)
        assertEquals(listOf(one.work.ref), lookups)
    }

    @Test
    fun detailUsesSeriesFromNewerCardMetadataWithoutRepeatingTheLookup() = runBlocking {
        val series = FacetValue(one.source, FacetKind.SERIES, "SRI001", "夜航", "home")
        fetchMetadata = { WorkMetadata(series = series) }
        val lookups = mutableListOf<WorkRef>()
        one.seriesFor = { work ->
            lookups += work.ref
            null
        }
        viewModel.open(one.work)
        viewModel.closeDetail()

        viewModel.loadWorkMetadata(one.work)
        viewModel.open(one.work)

        assertEquals(series, viewModel.state.value.detail?.summary?.series)
        assertEquals(listOf(one.work.ref), lookups)
    }

    @Test
    fun lateSeriesLookupCannotChangeAnotherWorksDetail() {
        val series = FacetValue(one.source, FacetKind.SERIES, "SRI001", "夜航", "home")
        var pending: Continuation<FacetValue?>? = null
        one.seriesFor = { suspendCoroutine { pending = it } }

        viewModel.open(one.work)
        viewModel.open(eighteen.work)
        requireNotNull(pending).resume(series)

        assertEquals(eighteen.detail, viewModel.state.value.detail)
    }

    @Test
    fun seriesFailureLeavesDetailPlayableAndRetriesUntilAbsenceIsConfirmed() {
        var attempts = 0
        one.seriesFor = {
            if (++attempts == 1) throw IOException("offline")
            null
        }

        repeat(3) {
            viewModel.open(one.work)
            assertEquals(one.detail, viewModel.state.value.detail)
            assertFalse(viewModel.state.value.detailLoading)
            viewModel.closeDetail()
        }
        assertEquals(2, attempts)
    }

    @Test
    fun metadataIsLoadedOnlyOnDemandAndCachedSeparatelyForEachSource() = runBlocking {
        val requested = mutableListOf<WorkRef>()
        fetchMetadata = { work ->
            requested += work.ref
            WorkMetadata(illustrators = listOf(work.ref.source.name))
        }
        viewModel.selectSource(SourceId.ASMR18)
        assertTrue(requested.isEmpty())

        for (work in listOf(one.work, eighteen.work, one.work)) {
            val expected = WorkMetadata(illustrators = listOf(work.ref.source.name))
            assertEquals(WorkMetadataResult.Loaded(expected), viewModel.loadWorkMetadata(work))
        }
        assertEquals(listOf(one.work.ref, eighteen.work.ref), requested)
        assertTrue(one.detailRequests.isEmpty() && eighteen.detailRequests.isEmpty())
        assertNull(viewModel.state.value.detail)
        assertTrue(viewModel.store.data.value.recent.isEmpty())
    }

    @Test
    fun learningASeriesKeepsThePressedCardInPlaceUntilTheBubbleCloses() = runBlocking {
        val series = FacetValue(one.source, FacetKind.SERIES, "SRI001", "夜航")
        fetchMetadata = { WorkMetadata(series = series) }

        viewModel.loadWorkMetadata(one.work)
        assertNull(viewModel.state.value.catalog.works.single().series)

        viewModel.applyCachedSeries(one.work)
        assertEquals(series, viewModel.state.value.catalog.works.single().series)
    }

    @Test
    fun missingMetadataAndNetworkErrorsAreDifferentAndALaterRequestCanSucceed() = runBlocking {
        var attempts = 0
        val credits = WorkMetadata(illustrators = listOf("Mio"))
        fetchMetadata = {
            when (++attempts) {
                1 -> null
                2 -> throw IOException("offline")
                else -> credits
            }
        }

        assertEquals(WorkMetadataResult.Unavailable, viewModel.loadWorkMetadata(one.work))
        assertEquals(WorkMetadataResult.Failed, viewModel.loadWorkMetadata(one.work))
        assertEquals(WorkMetadataResult.Loaded(credits), viewModel.loadWorkMetadata(one.work))
    }

    @Test
    fun dismissingACardCanCancelTheMetadataRequest() {
        fetchMetadata = { throw CancellationException("Card dismissed") }
        assertThrows(CancellationException::class.java) {
            runBlocking { viewModel.loadWorkMetadata(one.work) }
        }
    }

    @Test
    fun similarWorksRankByThisWorksTagsAndLimitAfterFilteringAndDeduplication() = runBlocking {
        val rain = one.tag.copy(id = "rain", name = "雨", queryValue = "雨")
        val seed = one.work.copy(facets = listOf(one.tag, rain))
        val matches = (1..12).map { index ->
            val id = (200000 + index).toString()
            seed.copy(ref = WorkRef(one.source, id), workNumber = "RJ$id", title = id)
        }
        val weak = matches.last().copy(facets = listOf(one.tag))
        val hidden = matches[10].copy(rating = ContentRating.UNKNOWN)
        val copy = matches.first().copy(ref = WorkRef(one.source, "duplicate"))
        one.taggedPages = mapOf(1 to listOf(seed, weak, hidden, copy) + matches.take(10))
        viewModel.store.recordTagClick(one.tag.copy(id = "music", name = "音楽", queryValue = "音楽"))

        val result = viewModel.loadSimilarWorks(seed)

        assertFalse(result.incomplete)
        assertEquals(listOf(copy) + matches.subList(1, 10), result.works)
        assertEquals(setOf(one.tag, rain), one.filteredRequests.map { it.values.single() }.toSet())
        assertTrue(eighteen.filteredRequests.isEmpty())
        assertTrue(one.detailRequests.isEmpty())
        assertTrue(viewModel.state.value.recommendations.isEmpty())
    }

    @Test
    fun similarWorksUseArchiveTagsAndExcludeSiblingsBeforeRequestingAnotherPage() = runBlocking {
        val sibling = eighteen.work.copy(ref = WorkRef(eighteen.source, "allages/rj234567"), workNumber = "RJ234567")
        val edition = LanguageEdition(sibling.ref, label = "简体中文", workNumber = sibling.workNumber)
        val seed = eighteen.work.copy(facets = listOf(eighteen.tag), languageEditions = listOf(edition))
        val match = eighteen.work.copy(ref = WorkRef(eighteen.source, "allages/rj345678"), workNumber = "RJ345678")
        eighteen.taggedPages = mapOf(1 to listOf(eighteen.work, sibling), 2 to listOf(match))

        assertEquals(listOf(match), viewModel.loadSimilarWorks(seed).works)
        assertEquals(listOf(match), viewModel.loadSimilarWorks(seed).works)
        assertEquals(listOf(1, 2), eighteen.pagesRequested)
        assertTrue(eighteen.detailRequests.isEmpty())
    }

    @Test
    fun similarWorksSkipIncognitoAndMissingTagsAndKeepLocalMatchesWhileOffline() = runBlocking {
        val seed = one.work.copy(facets = listOf(one.tag))
        val local = seed.copy(ref = WorkRef(one.source, "234567"), workNumber = "RJ234567")
        one.pageWorks = listOf(local)
        one.failedFilteredPage = 1
        assertTrue(viewModel.loadSimilarWorks(one.work).works.isEmpty())
        viewModel.store.setIncognito(true)
        assertTrue(viewModel.loadSimilarWorks(seed).works.isEmpty())
        assertTrue(one.filteredRequests.isEmpty())

        viewModel.store.setIncognito(false)
        assertEquals(SimilarWorks(listOf(local), incomplete = true), viewModel.loadSimilarWorks(seed))
        one.failedFilteredPage = null
        one.taggedPages = mapOf(1 to listOf(seed))
        assertEquals(SimilarWorks(listOf(local)), viewModel.loadSimilarWorks(seed))
    }

    @Test
    fun openingASimilarWorkRestoresTheParentOnFailureOrBackDuringLoading() {
        val application = RuntimeEnvironment.getApplication()
        shadowOf(application).declareComponentUnbindable(ComponentName(application, PlaybackService::class.java))
        viewModel.open(one.work)
        val other = one.work.copy(ref = WorkRef(one.source, "234567"), workNumber = "RJ234567")
        one.loadDetail = { throw IOException("offline") }
        viewModel.openSimilarWork(other)
        assertEquals(one.detail, viewModel.state.value.detail)
        assertEquals("offline", viewModel.state.value.message)
        assertFalse(viewModel.backToPreviousDetail())

        val pending = CompletableDeferred<WorkDetail>()
        one.loadDetail = { pending.await() }
        viewModel.openSimilarWork(other)
        assertTrue(viewModel.state.value.detailLoading)
        assertTrue(viewModel.backToPreviousDetail())
        pending.complete(one.detail.copy(summary = other))
        assertEquals(one.detail, viewModel.state.value.detail)
        assertFalse(viewModel.backToPreviousDetail())
        assertEquals(listOf(one.work.ref, other.ref, other.ref), one.detailRequests)
    }

    @Test
    fun returningFromASimilarWorkResumesTheInterruptedSeriesLookup() {
        val series = FacetValue(one.source, FacetKind.SERIES, "SRI001", "夜航", "home")
        val pending = CompletableDeferred<FacetValue>()
        one.seriesFor = { pending.await() }
        val other = eighteen.work.copy(ref = WorkRef(eighteen.source, "allages/rj234567"), workNumber = "RJ234567")
        eighteen.loadDetail = { eighteen.detail.copy(summary = other) }

        viewModel.open(one.work)
        viewModel.openSimilarWork(other)
        assertEquals(other, viewModel.state.value.detail?.summary)
        assertTrue(viewModel.backToPreviousDetail())
        pending.complete(series)

        assertEquals(series, viewModel.state.value.detail?.summary?.series)
        assertEquals(listOf(one.work.ref), one.detailRequests)
    }

    @Test
    fun recommendationsResolveOldFavoritesByIdAndSkipAnAlreadySavedArchivePage() {
        val application = RuntimeEnvironment.getApplication()
        shadowOf(application).declareComponentUnbindable(ComponentName(application, PlaybackService::class.java))
        val oldTag = one.tag.copy(id = "496", name = "旧名称", queryValue = "环绕音")
        val currentTag = AsmrOneParser.options(
            FacetKind.TAG,
            """[{"id":496,"name":"环绕音","i18n":{"ja-jp":{"name":"バイノーラル/ダミヘ"}}}]""",
        ).single()
        val url = "https://asmr18.fans/genre/binaural/"
        val archive = eighteen.tag.copy(id = url, name = "バイノーラル/ダミヘ", queryValue = url)
        one.tagOptions = listOf(currentTag)
        one.taggedPages = mapOf(1 to emptyList())
        eighteen.tagOptions = listOf(archive)
        val unseen = eighteen.work.copy(
            ref = WorkRef(SourceId.ASMR18, "allages/rj234567"), workNumber = "RJ234567",
        )
        eighteen.taggedPages = mapOf(1 to listOf(eighteen.work), 2 to listOf(unseen))
        viewModel.store.toggleFavorite(one.work.copy(facets = listOf(oldTag)))
        viewModel.setRecommendationsVisible(visible = true)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(listOf(currentTag), one.filteredRequests.single().values)
        assertEquals(listOf(1, 2), eighteen.pagesRequested)
        assertEquals(listOf(unseen), viewModel.state.value.recommendations)
        assertTrue(eighteen.detailRequests.isEmpty())
    }

    @Test
    fun recommendationsUseLocalTagFrequencyBeforeChoosingThreeQueries() {
        val application = RuntimeEnvironment.getApplication()
        shadowOf(application).declareComponentUnbindable(ComponentName(application, PlaybackService::class.java))
        val interests = listOf("ASMR", "音楽", "環境音", "雨").map { one.tag.copy(id = it, name = it, queryValue = it) }
        one.tagOptions = interests
        one.pageWorks = List(16) { index ->
            val id = (123456 + index).toString()
            one.work.copy(ref = one.work.ref.copy(id = id), workNumber = "RJ$id", facets = interests.take(3))
        }
        one.taggedPages = mapOf(1 to emptyList())
        val saved = one.work.copy(ref = one.work.ref.copy(id = "234567"), workNumber = "RJ234567", facets = interests)
        viewModel.store.toggleFavorite(saved)
        viewModel.setRecommendationsVisible(visible = true)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(3, one.filteredRequests.size)
        assertEquals(interests.last(), one.filteredRequests.first().values.single())
        assertEquals(one.pageWorks.take(15), viewModel.state.value.recommendations)
    }

    @Test
    fun recommendationsUseBothSourcesAndRespectTheVisibilitySettings() {
        val application = RuntimeEnvironment.getApplication()
        shadowOf(application).declareComponentUnbindable(ComponentName(application, PlaybackService::class.java))
        val asmrOneTag = one.tag.copy(name = "掏耳", queryValue = "耳かき")
        val asmr18Tag = eighteen.tag.copy(
            id = "https://asmr18.fans/genre/ear-cleaning/",
            name = "耳かき",
            queryValue = "https://asmr18.fans/genre/ear-cleaning/",
        )
        one.tagOptions = listOf(asmrOneTag)
        eighteen.tagOptions = listOf(asmr18Tag)
        val asmrOneWork = one.work.copy(facets = listOf(asmrOneTag))
        val asmr18Work = eighteen.work.copy(
            ref = WorkRef(SourceId.ASMR18, "allages/rj234567"),
            workNumber = "RJ234567",
        )
        val restricted = asmr18Work.copy(
            ref = WorkRef(SourceId.ASMR18, "boys/rj345678"), workNumber = "RJ345678", rating = ContentRating.R18,
        )
        one.taggedPages = mapOf(1 to listOf(asmrOneWork))
        eighteen.taggedPages = mapOf(1 to listOf(restricted), 2 to listOf(asmr18Work))

        viewModel.setRecommendationsVisible(visible = true)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(emptyList<BrowseFilters>(), one.filteredRequests)
        assertEquals(emptyList<BrowseFilters>(), eighteen.filteredRequests)

        viewModel.store.toggleFavorite(
            asmrOneWork.copy(ref = WorkRef(SourceId.ASMR_ONE, "456789"), workNumber = "RJ456789"),
        )
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(setOf(asmrOneWork.ref, asmr18Work.ref), viewModel.state.value.recommendations.map { it.ref }.toSet())
        assertEquals(listOf(BrowseFilters(listOf(asmrOneTag))), one.filteredRequests)
        assertEquals(List(2) { BrowseFilters(listOf(asmr18Tag)) }, eighteen.filteredRequests)
        assertEquals(listOf(1, 2), eighteen.pagesRequested)

        viewModel.setRestricted(enabled = true)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(3, viewModel.state.value.recommendations.size)
        assertEquals(2, eighteen.filteredRequests.size)

        viewModel.store.setIncognito(value = true)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(emptyList<WorkSummary>(), viewModel.state.value.recommendations)
    }

    @Test
    fun reconnectingOnlyReloadsMissingRecommendationPages() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        val connectivity = shadowOf(app.getSystemService(ConnectivityManager::class.java))
        connectivity.setActiveNetworkInfo(null)
        val saved = one.work.copy(
            ref = WorkRef(one.source, "345678"), workNumber = "RJ345678", facets = listOf(one.tag),
        )
        val first = one.work.copy(facets = listOf(one.tag))
        val recovered = eighteen.work.copy(ref = WorkRef(eighteen.source, "allages/rj234567"), workNumber = "RJ234567")
        one.taggedPages = mapOf(1 to listOf(first))
        eighteen.taggedPages = mapOf(1 to listOf(recovered))
        eighteen.failedFilteredPage = 1
        viewModel.store.toggleFavorite(saved)
        val existing = connectivity.networkCallbacks.toSet()
        viewModel.setRecommendationsVisible(true)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf(first), viewModel.state.value.recommendations)

        eighteen.failedFilteredPage = null
        val wifi = ShadowNetwork.newInstance(41)
        val online = ShadowNetworkCapabilities.newInstance().also {
            shadowOf(it).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            shadowOf(it).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }
        for (listener in connectivity.networkCallbacks - existing) {
            listener.onAvailable(wifi)
            listener.onCapabilitiesChanged(wifi, online)
        }
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(setOf(first, recovered), viewModel.state.value.recommendations.toSet())
        assertEquals(1, one.filteredRequests.size)
        assertEquals(listOf(1, 1), eighteen.pagesRequested)
        viewModel.setRecommendationsVisible(false)
        assertEquals(existing, connectivity.networkCallbacks.toSet())
    }

    @Test
    fun partialSeriesPageRetainsItsRetryWhenPagingAndOnlyRetriesMissingWorks() {
        val series = FacetValue(one.source, FacetKind.SERIES, "SRI001", "夜航", "home")
        val filters = BrowseFilters(listOf(series))
        val key = CatalogSelection(one.source).withFacet(series).key
        val first = one.work.copy(facets = listOf(series))
        val second = first.copy(ref = first.ref.copy(id = "234567"), workNumber = "RJ234567")
        val pending = SeriesMemberRetry(listOf(first.workNumber, second.workNumber), listOf(second.workNumber))
        val partial = CatalogPage(listOf(first), 1, hasMore = true, seriesRetry = pending)
        val retried = CompletableDeferred<CatalogPage>()
        var attempts = 0
        one.partialPages = mapOf(1 to partial)
        one.retryMembers = { previous, selection ->
            assertEquals(partial, previous)
            assertEquals(filters, selection)
            attempts++
            retried.await()
        }

        viewModel.browseFacet(series)
        viewModel.loadCatalogPage(key, 2)
        viewModel.retryMissingWorks(key, 1)
        assertEquals(0, attempts)
        viewModel.loadCatalogPage(key, 1)
        assertEquals(pending, viewModel.state.value.catalog.seriesRetry)
        viewModel.retryMissingWorks(key, 1)
        viewModel.retryMissingWorks(key, 1)
        assertEquals(listOf(first), viewModel.state.value.catalog.works)
        assertEquals(1, attempts)
        retried.complete(CatalogPage(listOf(first, second), 1, hasMore = true))

        assertNull(viewModel.state.value.catalog.seriesRetry)
        assertEquals(listOf(first, second), viewModel.state.value.catalog.works)
        viewModel.loadCatalogPage(key, 2)
        assertEquals(listOf(filters, filters), one.filteredRequests)
    }

    internal class TestSource(override val source: SourceId, id: String, audioUrl: String) : SourceClient {
        val work = WorkSummary(WorkRef(source, id), "Work", workNumber = "RJ123456", rating = ContentRating.GENERAL)
        val detail = WorkDetail(work, listOf(AudioTrack("audio", "Track", audioUrl)))
        val tag = FacetValue(source, FacetKind.TAG, "1", "Tag")
        var tagOptions = listOf(tag)
        var loadOptions: suspend (FacetKind) -> List<FacetValue> = { kind -> tagOptions.map { it.copy(kind = kind) } }
        var taggedPages = mapOf(1 to listOf(work), 2 to listOf(work))
        var failedFilteredPage: Int? = null
        var partialPages = emptyMap<Int, CatalogPage>()
        var retryMembers: suspend (CatalogPage, BrowseFilters) -> CatalogPage =
            { _, _ -> error("Unexpected series member retry") }
        val pagesRequested = mutableListOf<Int>()
        val filteredRequests = mutableListOf<BrowseFilters>()
        val filteredOrders = mutableListOf<ReleaseOrder?>()
        val searchOrders = mutableListOf<ReleaseOrder?>()
        val detailRequests = mutableListOf<WorkRef>()
        var loadDetail: suspend () -> WorkDetail = { detail }
        var pageWorks = listOf(work)
        var loadPage: suspend (Int) -> CatalogPage = { page -> CatalogPage(pageWorks, page, hasMore = page == 1) }
        var seriesFor: suspend (WorkSummary) -> FacetValue? = { it.series }

        override suspend fun lookupSeries(work: WorkSummary): FacetValue? = seriesFor(work)

        override suspend fun browse(page: Int, category: String, order: ReleaseOrder?): CatalogPage {
            pagesRequested += page
            return loadPage(page)
        }

        override suspend fun filteredBrowse(
            page: Int, category: String, filters: BrowseFilters, order: ReleaseOrder?,
        ): CatalogPage {
            if (filters.isEmpty) return browse(page, category, order)
            filteredRequests += filters
            filteredOrders += order
            pagesRequested += page
            if (page == failedFilteredPage) throw IOException("offline")
            partialPages[page]?.let { return it }
            return CatalogPage(taggedPages.getValue(page), page, hasMore = page + 1 in taggedPages)
        }

        override suspend fun retrySeriesMembers(previous: CatalogPage, filters: BrowseFilters): CatalogPage =
            retryMembers(previous, filters)

        override suspend fun search(keyword: String, page: Int, order: ReleaseOrder?): CatalogPage {
            searchOrders += order
            return browse(page, order = order)
        }

        override suspend fun facetOptions(kind: FacetKind): List<FacetValue> = loadOptions(kind)

        override suspend fun detail(ref: WorkRef): WorkDetail {
            detailRequests += ref
            return loadDetail()
        }
    }
}
