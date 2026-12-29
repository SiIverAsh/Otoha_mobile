package io.github.otoha.mobile

import android.app.Application
import android.util.Log
import android.util.LruCache
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import coil.imageLoader
import io.github.otoha.core.AudioTrack
import io.github.otoha.core.BrowseFilters
import io.github.otoha.core.CatalogPage
import io.github.otoha.core.ContentRating
import io.github.otoha.core.DlsiteAnnouncement
import io.github.otoha.core.FacetKind
import io.github.otoha.core.FacetValue
import io.github.otoha.core.FilterMemberRetry
import io.github.otoha.core.LanguageEdition
import io.github.otoha.core.PlaybackSnapshot
import io.github.otoha.core.ReleaseOrder
import io.github.otoha.core.SeriesMemberRetry
import io.github.otoha.core.SourceClient
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkDetail
import io.github.otoha.core.WorkLanguageEditions
import io.github.otoha.core.WorkLanguageInfo
import io.github.otoha.core.WorkMetadata
import io.github.otoha.core.WorkRef
import io.github.otoha.core.WorkSummary
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val RECOMMENDATION_LIMIT = 15
private const val SIMILAR_WORKS_LIMIT = 10
private const val DETAIL_HISTORY_LIMIT = 10
private const val RECOMMENDATION_REFERENCE_LIMIT = 200
private const val MAX_KNOWN_WORKS = 600
private const val SERIES_LOOKUP_CONCURRENCY = 3
private const val CATALOG_PAGE_CACHE_SIZE = 6
private const val SEARCH_PAGE_CACHE_SIZE = 6
private const val FACET_LIST_CACHE_SIZE = 4

private const val METADATA_CACHE_SIZE = 64
private const val RELEASE_DATE_CACHE_SIZE = 256
private const val RELEASE_DATE_TIMEOUT_MS = 6_000L
private data class CachedReleaseDate(val value: String?)

/** A detail facet and its match on the other source. */
private data class DetailFilter(val work: WorkSummary, val origin: FacetValue, val match: FacetValue? = null) {
    fun forSource(source: SourceId): FacetValue? = if (origin.source == source) origin else match
}

/** The outcome of a card lookup, independent of playback and detail navigation. */
internal sealed interface WorkMetadataResult {
    data class Loaded(val metadata: WorkMetadata) : WorkMetadataResult
    data object Unavailable : WorkMetadataResult
    data object Failed : WorkMetadataResult
}

data class CatalogUi(
    val works: List<WorkSummary> = emptyList(),
    val page: Int = 0,
    val hasMore: Boolean = false,
    val request: Request? = null,
    val seriesRetry: SeriesMemberRetry? = null,
    val totalPages: Int? = null,
    val filterRetry: FilterMemberRetry? = null,
) {
    data class Request(val page: Int, val error: String? = null)

    val loading: Boolean get() = request != null && request.error == null
    internal val hasMissingWorks: Boolean get() = seriesRetry != null || filterRetry != null
    internal val lastPage: Int? get() = if (hasMore) totalPages else page

    internal fun canLoad(target: Int): Boolean = !loading && target > 0 &&
        (target == page || target == page - 1 || target == request?.page ||
            (target == page + 1 && (page == 0 || hasMore)))

    /** Allows a direct jump from a loaded page while no request is in flight. */
    internal fun canJumpTo(target: Int): Boolean {
        if (loading || page <= 0 || target <= 0) return false
        val limit = lastPage
        return target != page && (limit == null || target <= limit)
    }

    internal fun searchStatus(showRestricted: Boolean): String? = when {
        request?.error != null -> "加载失败"
        loading -> if (page == 0) "搜索中" else "翻页中"
        page == 0 -> null
        works.isEmpty() -> "无结果"
        works.any { showRestricted || it.rating == ContentRating.GENERAL } -> "有结果"
        else -> "本页已隐藏"
    }
}

data class SearchUi(
    val keyword: String = "",
    val pages: Map<SourceId, CatalogUi> = emptyMap(),
    val releaseOrder: ReleaseOrder? = null,
    val source: SourceId = SourceId.ASMR_ONE,
)

private data class SearchKey(val source: SourceId, val keyword: String, val order: ReleaseOrder?)

data class MainUi(
    val source: SourceId = SourceId.ASMR_ONE,
    val category: String = "allages",
    val filters: BrowseFilters = BrowseFilters(),
    val facetPicker: FacetPickerUi? = null,
    val catalog: CatalogUi = CatalogUi(),
    val search: SearchUi = SearchUi(),
    val detail: WorkDetail? = null,
    val loadingDetailRef: WorkRef? = null,
    val switchingEditionRef: WorkRef? = null,
    val message: String? = null,
    val restoring: Boolean = false,
    val clearingCoverCache: Boolean = false,
    val recommendations: List<WorkSummary> = emptyList(),
    val asmrOneReleaseOrder: ReleaseOrder? = null,
    val pendingFacet: FacetValue? = null,
) {
    val detailLoading: Boolean get() = loadingDetailRef != null
    val releaseOrder: ReleaseOrder? get() = if (source == SourceId.ASMR_ONE) asmrOneReleaseOrder else null
    internal val catalogSelection: CatalogSelection
        get() = CatalogSelection(source, category, filters, releaseOrder, pendingFacet)
}

data class FacetPickerUi(
    val source: SourceId,
    val kind: FacetKind,
    val options: List<FacetValue> = emptyList(),
    val discoveredCount: Int = 0,
    val upstreamCount: Int = 0,
    val loading: Boolean = false,
    val error: String? = null,
)

class MainViewModel internal constructor(
    private val app: OtohaApplication,
    private val sourceFor: (SourceId) -> SourceClient,
    private val computationDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val fetchWorkMetadata: suspend (WorkSummary) -> WorkMetadata? = app::fetchWorkMetadata,
    deferPlayerConnect: Boolean = false,
    private val fetchWorkReleaseDate: suspend (WorkSummary) -> String? = { null },
) : AndroidViewModel(app) {
    constructor(application: Application) : this(
        application as OtohaApplication,
        application::source,
        deferPlayerConnect = true,
        fetchWorkReleaseDate = application::fetchWorkReleaseDate,
    )

    val store = app.store
    val player = PlayerConnection(app, store, deferInitialConnect = deferPlayerConnect)
    private val mutableState = MutableStateFlow(MainUi())
    val state = mutableState.asStateFlow()
    private val catalogs = CatalogPageCache<CatalogKey>(capacity = CATALOG_PAGE_CACHE_SIZE)
    private val catalogFiltersBySource = mutableMapOf<SourceId, BrowseFilters>()
    private var detailFilter: DetailFilter? = null
    private val searchPages = CatalogPageCache<SearchKey>(capacity = SEARCH_PAGE_CACHE_SIZE)
    private val knownWorks = object : LinkedHashMap<String, WorkSummary>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, WorkSummary>?): Boolean =
            size > MAX_KNOWN_WORKS
    }
    private val worksWithoutSeries = LruCache<String, Unit>(METADATA_CACHE_SIZE)
    private val worksWithoutLanguageEditions = LruCache<String, Unit>(METADATA_CACHE_SIZE)
    private val metadataCache = LruCache<String, WorkMetadata>(METADATA_CACHE_SIZE)
    private val languageInfoCache = LruCache<String, WorkLanguageInfo>(METADATA_CACHE_SIZE)
    private val releaseDates = LruCache<String, CachedReleaseDate>(RELEASE_DATE_CACHE_SIZE)
    private val releaseDateLookup = Mutex()
    private val facetCache = LruCache<Pair<SourceId, FacetKind>, List<FacetValue>>(FACET_LIST_CACHE_SIZE)
    private val recommendationsVisible = MutableStateFlow(false)
    private val recommendationCatalog = RecommendationCatalog(sourceFor, ::revision)
    private val followChecker = FollowUpdateChecker(
        store = store,
        loadSource = { facet, page -> sourceFor(facet.source).followedWorks(facet, page) },
        loadDlsite = { facet, storefront -> app.http.getDlsiteFollowWorks(facet, storefront) },
        ioDispatcher = Dispatchers.IO,
    )
    internal val calendar = CalendarCatalog(
        read = { window, page ->
            app.http.getDlsiteCalendarPage(window.month, window.storefront, window.season, page)
        },
        introduction = { app.http.getAnnouncementIntroduction(it) },
        onLoaded = { announcements ->
            if (store.data.value.calendarBookmarks.isNotEmpty()) {
                try {
                    withContext(Dispatchers.IO) { store.refreshCalendarBookmarks(announcements) }
                } catch (error: IOException) {
                    Log.w("Calendar", "Failed to save changed dates (${error.javaClass.simpleName})")
                    message("无法更新已收藏的发售日期")
                }
            }
        },
    )
    private val reminders = CalendarReminderChecker(store, { app.http.isDlsiteReleased(it) }, Dispatchers.IO)
    private val reminderCheck = MutableStateFlow(FollowCheckUi())
    internal val followCheck = combine(followChecker.state, reminderCheck) { follow, reminder ->
        follow.copy(
            isChecking = follow.isChecking || reminder.isChecking,
            failedCount = follow.failedCount + reminder.failedCount,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), FollowCheckUi())
    private var followCheckJob: Job? = null
    private var checkNewFollows = false
    private var facetJob: Job? = null
    private var facetGeneration = 0
    private val browseRequests = CatalogRequestGate()
    private var browseJob: Job? = null
    private var searchJob: Job? = null
    private var detailJob: Job? = null
    private var detailRef: WorkRef? = null
    private val detailHistory = ArrayDeque<WorkDetail>()
    private var restoreJob: Job? = null
    private var restoreSource: SourceId? = null
    private var asmrOneRevision = 0
    private var restoreGeneration = 0

    private fun revision(source: SourceId): Int = if (source == SourceId.ASMR_ONE) asmrOneRevision else 0

    init {
        loadCatalogPage(1)
        viewModelScope.launch {
            if (deferPlayerConnect) kotlinx.coroutines.yield()
            val saved = store.data.value
            rememberWorks(saved.favorites + saved.playlists.flatMap { it.works } + saved.recent)
        }
        viewModelScope.launch {
            combine(recommendationsVisible, store.incognito, store.data) { visible, incognito, data ->
                if (visible && !incognito) RecommendationPreferences.from(data) else null
            }.distinctUntilChanged().collectLatest { preferences ->
                if (preferences == null) {
                    mutableState.value = state.value.copy(recommendations = emptyList())
                } else {
                    if (deferPlayerConnect) kotlinx.coroutines.yield()
                    refreshRecommendations(preferences)
                }
            }
        }
    }

    /** Loads personalized results only while the unfiltered discovery screen is visible. */
    internal fun setRecommendationsVisible(visible: Boolean) {
        recommendationsVisible.value = visible
    }

    /** Queries the current work's tags without using personal interests. */
    internal suspend fun loadSimilarWorks(work: WorkSummary): SimilarWorks {
        if (store.incognito.value || !visible(work)) return SimilarWorks()
        val showRestricted = store.data.value.showRestricted
        val references = recommendationReferences()
        val (ranking, weights, queries) = withContext(computationDispatcher) {
            val tags = (listOf(work) + references).flatMap { it.facets }.filter {
                it.source == work.ref.source && it.kind == FacetKind.TAG && it.queryValue.isNotBlank()
            }
            val ranking = WorkRecommendations(tags, references, excludedWorks = listOf(work))
            val weights = ranking.tagKeys(work).associateWith { 1.0 }
            Triple(ranking, weights, ranking.queryTags(weights))
        }
        if (weights.isEmpty()) return SimilarWorks()
        val remote = recommendationCatalog.load(ranking, queries, showRestricted = showRestricted)
        return withContext(computationDispatcher) {
            val visible = remote.candidates.filter { showRestricted || it.work.rating == ContentRating.GENERAL }
            val candidates = references.map { RecommendationCandidate(it) } + visible
            SimilarWorks(ranking.rank(weights, candidates).take(SIMILAR_WORKS_LIMIT), incomplete = remote.incomplete)
        }
    }

    private fun recommendationReferences(): List<WorkSummary> =
        knownWorks.values.toList().takeLast(RECOMMENDATION_REFERENCE_LIMIT).filter(::visible)

    private suspend fun refreshRecommendations(preferences: RecommendationPreferences) {
        val favorites = CatalogVisibility.from(preferences.favorites, preferences.showRestricted).visible
        if (favorites.isEmpty() && preferences.tagClicks.isEmpty()) {
            mutableState.value = state.value.copy(recommendations = emptyList())
            return
        }
        // Observe before fetching so a reconnection during a failed read is not lost.
        val networkVersion = MutableStateFlow(0L)
        val monitor = PlaybackNetworkMonitor(app) { online -> if (online) networkVersion.value++ }
        monitor.start(onNetworkReplaced = { networkVersion.value++ })
        try {
            while (canPublishRecommendations(preferences)) {
                val version = networkVersion.value
                if (!loadRecommendations(preferences, favorites)) return
                networkVersion.first { it != version }
            }
        } finally {
            monitor.close()
        }
    }

    /** Returns true when a tag list or candidate page is still missing. */
    private suspend fun loadRecommendations(
        preferences: RecommendationPreferences,
        favorites: List<WorkSummary>,
    ): Boolean {
        val nowMs = System.currentTimeMillis()
        val referenceWorks = recommendationReferences()
        val localCandidates = referenceWorks.map { RecommendationCandidate(it) }
        val excluded = preferences.favorites + preferences.recent
        val localTags = ((favorites + referenceWorks).flatMap { it.facets } + preferences.tagClicks.map { it.tag })
            .filter { it.kind == FacetKind.TAG && it.queryValue.isNotBlank() }
        val previous = state.value.recommendations.filter(::visible)
        val localResults = withContext(computationDispatcher) {
            val local = WorkRecommendations(localTags, referenceWorks, excluded)
            val interests = local.interests(favorites, preferences.tagClicks, nowMs)
            if (interests.isEmpty()) return@withContext null
            val retained = previous.filterNot(local::isExcluded)
            (retained + local.rank(interests, localCandidates)).distinctBy { it.ref.key }.take(RECOMMENDATION_LIMIT)
        }
        if (!canPublishRecommendations(preferences)) return false
        mutableState.value = state.value.copy(recommendations = localResults.orEmpty())
        if (localResults == null) return false

        // Resolve saved tag IDs before choosing either query set.
        val tagLists = coroutineScope {
            SourceId.entries.map { source -> async { recommendationTagOptions(source) } }.awaitAll()
        }
        val (recommendations, interests, queries) = withContext(computationDispatcher) {
            val options = tagLists.filterNotNull().flatten() + localTags
            val ranking = WorkRecommendations(options, referenceWorks, excluded)
            val weights = ranking.interests(favorites, preferences.tagClicks, nowMs)
            Triple(ranking, weights, ranking.queryTags(weights))
        }
        val remote = recommendationCatalog.load(
            recommendations,
            queries,
            showRestricted = preferences.showRestricted,
        )
        val incomplete = remote.incomplete || tagLists.any { it == null }
        val results = withContext(computationDispatcher) {
            val visible = remote.candidates.filter { preferences.showRestricted || it.work.rating == ContentRating.GENERAL }
            val ranked = recommendations.rank(interests, localCandidates + visible)
            val combined = if (incomplete) (ranked + localResults).distinctBy { it.ref.key } else ranked
            combined.take(RECOMMENDATION_LIMIT)
        }
        if (!canPublishRecommendations(preferences)) return false
        mutableState.value = state.value.copy(recommendations = results)
        return incomplete
    }

    private fun canPublishRecommendations(preferences: RecommendationPreferences): Boolean =
        recommendationsVisible.value && !store.incognito.value && preferences == RecommendationPreferences.from(store.data.value)

    private suspend fun recommendationTagOptions(source: SourceId): List<FacetValue>? {
        val key = source to FacetKind.TAG
        facetCache[key]?.let { return it }
        val requestRevision = revision(source)
        return try {
            val options = fetchFacetOptions(source, FacetKind.TAG)
            currentCoroutineContext().ensureActive()
            if (requestRevision != revision(source)) return null
            facetCache.put(key, options)
            options
        } catch (error: IOException) {
            Log.w("MainViewModel", "Could not get tags from $source (${error.javaClass.simpleName})")
            null
        }
    }

    private fun selection(): CatalogSelection = state.value.catalogSelection

    private fun catalogFor(source: SourceId): CatalogSelection {
        val local = catalogFiltersBySource[source] ?: BrowseFilters()
        val carried = detailFilter?.forSource(source)
        return CatalogSelection(
            source = source,
            filters = if (carried == null) local else BrowseFilters(local.values + carried),
            releaseOrder = if (source == SourceId.ASMR_ONE) state.value.asmrOneReleaseOrder else null,
        )
    }

    fun selectSource(source: SourceId) {
        if (source == state.value.source) return
        val pending = detailFilter?.takeIf { it.forSource(source) == null }?.origin
        switchCatalog(catalogFor(source).copy(pendingFacet = pending))
    }

    /** Restarts discovery at the first page in the selected order, keeping all filters. */
    internal fun selectReleaseOrder(order: ReleaseOrder?) {
        if (state.value.source != SourceId.ASMR_ONE || state.value.releaseOrder == order) return
        switchCatalog(selection().copy(releaseOrder = order), resetPage = true)
    }
    fun selectCategory(category: String) {
        if (state.value.source != SourceId.ASMR18) return
        if (category !in listOf("allages", "boys", "girls")) return
        if (category != "allages" && !store.data.value.showRestricted) return
        if (category == state.value.category) return
        switchCatalog(selection().copy(category = category))
    }
    private fun switchCatalog(next: CatalogSelection, resetPage: Boolean = false) {
        browseJob?.cancel()
        browseRequests.invalidate()
        closeFacetPicker()
        val key = next.key
        val cached = if (resetPage) catalogs.get(key, 1) else catalogs.latest(key)
        // Keep the shared choice out of both sources' local filters.
        val carried = detailFilter?.forSource(next.source)?.takeIf { it in next.filters.values }
        if (next.pendingFacet == null && carried == null) detailFilter = null
        catalogFiltersBySource[next.source] = carried?.let(next.filters::without) ?: next.filters
        mutableState.value = state.value.copy(source = next.source, category = next.category, filters = next.filters,
            pendingFacet = next.pendingFacet,
            asmrOneReleaseOrder = if (next.source == SourceId.ASMR_ONE) next.releaseOrder else state.value.asmrOneReleaseOrder,
            catalog = cached?.withKnownSeries() ?: CatalogUi(), message = null)
        if (state.value.catalog.page == 0) loadCatalogPage(1)
    }
    fun selectFacet(value: FacetValue) {
        val picker = state.value.facetPicker ?: return
        if (value.source != picker.source || value.kind != picker.kind) return
        store.recordTagClick(value)
        closeDetail()
        switchCatalog(selection().withFacet(value), resetPage = true)
    }

    /** Apply a tag selection only while its source's tag picker is active. */
    internal fun selectTags(source: SourceId, tags: List<FacetValue>) {
        val picker = state.value.facetPicker ?: return
        if (picker.source != source || picker.kind != FacetKind.TAG) return
        val current = selection()
        val next = current.withTags(tags)
        if (next.key == current.key) {
            closeFacetPicker()
            return
        }
        val previousKeys = current.filters.values.mapTo(mutableSetOf()) { it.key }
        store.recordTagClicks(tags.filterNot { it.key in previousKeys })
        closeDetail()
        switchCatalog(next, resetPage = true)
    }
    /** Carries the clicked detail facet across source changes. */
    internal fun selectDetailFacet(work: WorkSummary, value: FacetValue) {
        if (value.source != work.ref.source) return
        store.recordTagClick(value)
        browseFacet(value, detailWork = work)
    }

    /** Player tags keep the usual source-local browsing behavior. */
    internal fun selectPlayerFacet(work: WorkSummary, value: FacetValue) {
        if (value.source != work.ref.source) return
        store.recordTagClick(value)
        browseFacet(value)
    }

    /** Applies a work's facet within the filters for its own source. */
    internal fun browseFacet(value: FacetValue, detailWork: WorkSummary? = null) {
        val next = catalogFor(value.source).withFacet(value)
        detailFilter = detailWork?.let { DetailFilter(it, value) }
        closeDetail()
        switchCatalog(next, resetPage = true)
    }

    /** Opens a followed archive independently of existing filters. */
    internal fun browseFollow(facet: FacetValue) {
        detailFilter = null
        closeDetail()
        switchCatalog(catalogFor(facet.source).cleared().withFacet(facet), resetPage = true)
    }

    /** Persists the selection and initializes both feeds for a new follow. */
    internal fun setFollowed(facet: FacetValue, followed: Boolean) {
        try {
            store.setFollowed(facet, followed)
            if (followed) {
                if (followCheckJob?.isActive == true) checkNewFollows = true
                else checkFollowUpdates()
            }
        } catch (error: IOException) {
            Log.w("FollowUpdates", "Could not save follow (${error.javaClass.simpleName})")
            message("无法保存关注，请重试")
        }
    }

    /** Runs foreground checks once at a time, with an immediate manual refresh. */
    internal fun checkFollowUpdates(force: Boolean = false) {
        if (!reminderCheck.value.isChecking) {
            viewModelScope.launch {
                reminderCheck.value = FollowCheckUi(isChecking = true)
                reminderCheck.value = FollowCheckUi(failedCount = reminders.check(force))
            }
        }
        if (followCheckJob?.isActive == true || store.data.value.follows.isEmpty()) return
        followCheckJob = viewModelScope.launch {
            followChecker.check(force)
            while (checkNewFollows) {
                checkNewFollows = false
                followChecker.check(force = false)
            }
        }
    }

    /** Dismisses the displayed notifications without clearing alerts added in the meantime. */
    internal fun acknowledgeFollowUpdates(updates: List<FollowUpdate>) {
        try {
            val numbers = updates.mapNotNull { it.dlsite?.workNumber }.toSet()
            if (numbers.isNotEmpty()) store.acknowledgeCalendarReleases(numbers)
            if (updates.any { it.facets.isNotEmpty() }) store.acknowledgeFollowUpdates(updates)
        } catch (error: IOException) {
            Log.w("FollowUpdates", "Could not mark updates as read (${error.javaClass.simpleName})")
            message("无法保存已读状态，请重试")
        }
    }

    /** Saves the preview separately from playable favorites. */
    internal fun setCalendarBookmarked(announcement: DlsiteAnnouncement, bookmarked: Boolean) {
        try {
            store.setCalendarBookmarked(announcement, bookmarked)
        } catch (error: IOException) {
            Log.w("Calendar", "Failed to save bookmark (${error.javaClass.simpleName})")
            message("无法保存预告收藏，请重试")
        }
    }

    fun removeFacet(value: FacetValue) {
        val current = selection()
        val next = current.without(value)
        if (next != current) switchCatalog(next, resetPage = true)
    }
    fun clearFacets() = switchCatalog(selection().cleared(), resetPage = true)

    /** Drop pagination and retry actions from a catalog that is no longer shown. */
    internal fun loadCatalogPage(renderedKey: CatalogKey, page: Int) {
        if (renderedKey == selection().key) loadCatalogPage(page)
    }

    /** Retries only unresolved works on the page still on screen. */
    internal fun retryMissingWorks(renderedKey: CatalogKey, page: Int) {
        val current = state.value.catalog
        if (!current.hasMissingWorks || renderedKey != selection().key || page != current.page) return
        loadCatalogPage(page, CatalogPage(current.works, page, current.hasMore, current.seriesRetry, current.filterRetry))
    }

    private fun loadCatalogPage(page: Int, partialPage: CatalogPage? = null) {
        val old = state.value.catalog
        if (!old.canLoad(page) && !old.canJumpTo(page)) return
        val requestedSelection = selection()
        val key = requestedSelection.key
        val refresh = page == old.page
        if (!refresh) catalogs.get(key, page)?.let { cached ->
            mutableState.value = state.value.copy(catalog = cached.withKnownSeries())
            return
        }
        val source = requestedSelection.source
        val requestToken = browseRequests.begin(key, revision(source))
        mutableState.value = state.value.copy(catalog = old.copy(request = CatalogUi.Request(page)))
        if (requestedSelection.pendingFacet != null) {
            // A cached match may start the page request immediately.
            val lookup = viewModelScope.launch(start = CoroutineStart.LAZY) {
                resolveDetailFilter(requestedSelection, requestToken, reload = refresh || old.request?.error != null)
            }
            browseJob = lookup
            lookup.start()
            return
        }
        val client = sourceFor(source)
        browseJob = viewModelScope.launch {
            val locallyFiltered = (source == SourceId.ASMR_ONE &&
                requestedSelection.filters.values.any { it.kind == FacetKind.SERIES }) ||
                (source == SourceId.ASMR18 && requestedSelection.filters.values.size > 1 &&
                    requestedSelection.filters.values.any { it.kind != FacetKind.TAG })
            val result = fetchPage(old, page, allowEmptyLastPage = locallyFiltered) {
                when {
                    partialPage == null -> client.filteredBrowse(
                        page, requestedSelection.category, requestedSelection.filters, requestedSelection.releaseOrder,
                    )
                    partialPage.filterRetry != null -> client.retryFilterMembers(partialPage)
                    else -> client.retrySeriesMembers(partialPage, requestedSelection.filters)
                }
            }
            if (!browseRequests.accepts(requestToken, selection().key, revision(source))) return@launch
            if (result.request == null) {
                if (refresh && partialPage == null) catalogs.invalidate { it == key }
                catalogs.put(key, result)
                rememberWorks(result.works)
            }
            mutableState.value = state.value.copy(catalog = result.withKnownSeries())
        }
    }

    private suspend fun resolveDetailFilter(
        target: CatalogSelection,
        token: CatalogRequestGate.Token,
        reload: Boolean,
    ) {
        val detail = checkNotNull(detailFilter)
        val source = target.source
        val match = try {
            matchDetailFacet(source, detail, reload = reload)
        } catch (error: IOException) {
            currentCoroutineContext().ensureActive()
            val request = CatalogUi.Request(1, error.message ?: "无法读取音源筛选选项，请重试")
            mutableState.value = state.value.copy(catalog = CatalogUi(request = request))
            return
        }
        if (!browseRequests.accepts(token, selection().key, revision(source))) return
        if (match == null) {
            mutableState.value = state.value.copy(catalog = CatalogUi(page = 1))
            return
        }
        detailFilter = detail.copy(match = match)
        browseJob = null
        switchCatalog(target.withFacet(match))
    }

    private suspend fun matchDetailFacet(source: SourceId, detail: DetailFilter, reload: Boolean): FacetValue? {
        val kind = detail.origin.kind
        val known = discovered(source, kind) + state.value.filters.values.filter { it.kind == kind }
        if (source == SourceId.ASMR_ONE && kind == FacetKind.SERIES) {
            // ASMR.one uses DLsite's series ID for this edition.
            val work = detail.work
            val ref = WorkRef(source, work.workNumber)
            val edition = WorkSummary(ref, work.title, work.workNumber, rating = work.rating)
            val series = sourceFor(source).lookupSeries(edition)
            return FacetDiscovery.match(detail.origin, listOfNotNull(series) + known)
        }
        val key = source to kind
        val cached = facetCache[key]?.takeUnless { reload }
        val options = cached ?: withContext(computationDispatcher) { fetchFacetOptions(source, kind) }
        val match = withContext(computationDispatcher) { FacetDiscovery.match(detail.origin, options + known) }
        currentCoroutineContext().ensureActive()
        facetCache.put(key, options)
        return match
    }

    fun search(raw: String) {
        val keyword = raw.trim()
        if (keyword.isEmpty()) return
        val search = state.value.search
        if (search.keyword == keyword) {
            if (search.pages[search.source]?.loading == true) return
            // Explicitly submitting the current query requests fresh results.
            searchPages.invalidate { it.keyword == keyword }
        }
        searchJob?.cancel()
        store.recordSearchQuery(keyword)
        mutableState.value = state.value.copy(search = search.copy(keyword = keyword, pages = emptyMap()))
        loadSearchPage(search.source, 1)
    }

    /** A search tab requests its first page only when selected. */
    internal fun selectSearchSource(source: SourceId) {
        val search = state.value.search
        if (source == search.source) return
        searchJob?.cancel()
        val pages = search.pages.toMutableMap()
        val leaving = pages[search.source]
        if (leaving != null && leaving.loading) {
            if (leaving.page == 0) pages.remove(search.source)
            else pages[search.source] = leaving.copy(request = null)
        }
        mutableState.value = state.value.copy(search = search.copy(source = source, pages = pages))
        if (source !in pages) loadSearchPage(source, 1)
    }

    /** Restarts only the ASMR.one search when its release order changes. */
    internal fun selectSearchReleaseOrder(order: ReleaseOrder?) {
        val search = state.value.search
        val source = SourceId.ASMR_ONE
        if (search.source != source || search.releaseOrder == order) return
        searchJob?.cancel()
        mutableState.value = state.value.copy(search = search.copy(releaseOrder = order, pages = search.pages - source))
        if (search.keyword.isNotEmpty()) loadSearchPage(source, 1)
    }

    fun loadSearchPage(source: SourceId, page: Int) {
        val search = state.value.search
        val old = search.pages[source] ?: CatalogUi()
        if (search.keyword.isEmpty() || source != search.source) return
        if (!old.canLoad(page) && !old.canJumpTo(page)) return
        val order = search.releaseOrder.takeIf { source == SourceId.ASMR_ONE }
        val key = SearchKey(source, search.keyword, order)
        searchPages.get(key, page)?.let { cached ->
            updateSearchPage(source, cached)
            return
        }
        val client = sourceFor(source)
        updateSearchPage(source, old.copy(request = CatalogUi.Request(page)))
        searchJob = viewModelScope.launch {
            val result = fetchPage(old, page) { client.search(search.keyword, page, order) }
            // The previous query or mirror can be cancelled while the network response is arriving.
            currentCoroutineContext().ensureActive()
            if (result.request == null) {
                searchPages.put(key, result)
                rememberWorks(result.works)
            }
            updateSearchPage(source, result)
        }
    }

    private fun updateSearchPage(source: SourceId, page: CatalogUi) {
        val current = state.value
        mutableState.value = current.copy(
            search = current.search.copy(pages = current.search.pages + (source to page.withKnownSeries())),
        )
    }

    private suspend fun fetchPage(
        old: CatalogUi, page: Int, allowEmptyLastPage: Boolean = false, fetch: suspend () -> CatalogPage,
    ): CatalogUi =
        try {
            val result = fetch()
            check(result.page == page) { "音源返回的页码有误，请重试" }
            check(allowEmptyLastPage || page == 1 || result.hasMore || result.works.isNotEmpty()) {
                "该页没有作品，请确认页码后重试"
            }
            CatalogUi(
                result.works.distinctBy { it.ref.key }, page, result.hasMore,
                seriesRetry = result.seriesRetry, filterRetry = result.filterRetry,
            )
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            old.copy(request = CatalogUi.Request(page, error.message ?: "加载失败，请重试"))
        }
    private fun rememberWorks(works: List<WorkSummary>) {
        val learnedSeries = works.any { it.series != null && it.series != knownWorks[it.ref.key]?.series }
        val learnedEditions = works.any { incoming ->
            val previous = knownWorks[incoming.ref.key]
            (incoming.originalWorkNumber.isNotEmpty() && incoming.originalWorkNumber != previous?.originalWorkNumber) ||
                (incoming.languageEditions.isNotEmpty() && incoming.languageEditions != previous?.languageEditions)
        }
        works.forEach { incoming ->
            if (incoming.originalWorkNumber.isNotEmpty() || incoming.languageEditions.isNotEmpty()) {
                val info = WorkLanguageInfo(incoming.originalWorkNumber, incoming.languageEditions)
                languageInfoCache.put(incoming.ref.key, info)
                if (incoming.languageEditions.size >= 2) {
                    incoming.languageEditions.forEach { edition -> languageInfoCache.put(edition.ref.key, info) }
                }
            }
            val previous = knownWorks[incoming.ref.key]
            val merged = FacetDiscovery.merge(previous, incoming)
            val date = merged.releaseDate.ifEmpty { previous?.releaseDate.orEmpty() }
            val cachedLang = languageInfoCache.get(incoming.ref.key)
            val origNo = merged.originalWorkNumber
                .ifEmpty { cachedLang?.originalWorkNumber.orEmpty() }
                .ifEmpty { previous?.originalWorkNumber.orEmpty() }
            val editions = merged.languageEditions
                .ifEmpty { cachedLang?.languageEditions.orEmpty() }
                .ifEmpty { previous?.languageEditions.orEmpty() }
            knownWorks[incoming.ref.key] = if (
                date == merged.releaseDate &&
                origNo == merged.originalWorkNumber &&
                editions == merged.languageEditions
            ) {
                merged
            } else {
                merged.copy(
                    releaseDate = date,
                    originalWorkNumber = origNo,
                    languageEditions = editions,
                )
            }
        }
        if (learnedSeries || learnedEditions) {
            val current = state.value
            mutableState.value = current.copy(
                catalog = current.catalog.withKnownSeries(),
                search = current.search.copy(pages = current.search.pages.mapValues { it.value.withKnownSeries() }),
                detail = current.detail?.let { it.copy(summary = withKnownSeries(it.summary)) },
            )
        }
        state.value.facetPicker?.let { picker ->
            mutableState.value = state.value.copy(facetPicker = pickerState(picker.source, picker.kind,
                picker.loading, picker.error))
        }
    }

    private fun CatalogUi.withKnownSeries(): CatalogUi = copy(works = works.map(::withKnownSeries))

    /** Restores known series, release dates, and language editions to sparse list and saved cards. */
    internal fun withKnownSeries(work: WorkSummary, preferredSeries: FacetValue? = null): WorkSummary {
        val key = work.ref.key
        val known = knownWorks[key]
        val cachedLang = languageInfoCache.get(key)
        val releaseDate = work.releaseDate.ifEmpty { releaseDates.get(key)?.value ?: known?.releaseDate.orEmpty() }
        val series = preferredSeries ?: known?.series ?: work.series
        val facets = if (series == null || work.series == series) work.facets
            else work.facets.filterNot { it.kind == FacetKind.SERIES } + series
        val originalWorkNumber = work.originalWorkNumber
            .ifEmpty { cachedLang?.originalWorkNumber.orEmpty() }
            .ifEmpty { known?.originalWorkNumber.orEmpty() }
        val languageEditions = work.languageEditions
            .ifEmpty { cachedLang?.languageEditions.orEmpty() }
            .ifEmpty { known?.languageEditions.orEmpty() }
        if (facets === work.facets &&
            releaseDate == work.releaseDate &&
            originalWorkNumber == work.originalWorkNumber &&
            languageEditions == work.languageEditions
        ) return work
        return work.copy(
            facets = facets,
            releaseDate = releaseDate,
            originalWorkNumber = originalWorkNumber,
            languageEditions = languageEditions,
        )
    }

    private fun discovered(source: SourceId, kind: FacetKind): List<FacetValue> {
        val uncachedPageWorks = state.value.catalog.works.asSequence().filterNot { it.ref.key in knownWorks }
        return (knownWorks.values.asSequence() + uncachedPageWorks)
            .filter { it.ref.source == source && visible(it) }
            .flatMap { it.facets }
            .filter { it.source == source && it.kind == kind && it.queryValue.isNotBlank() }
            .distinctBy { it.key }
            .toList()
    }

    private fun pickerState(source: SourceId, kind: FacetKind, loading: Boolean, error: String? = null): FacetPickerUi {
        val found = discovered(source, kind)
        val remote = facetCache[source to kind].orEmpty()
        val selected = state.value.filters.values.filter { it.source == source && it.kind == kind }
        return FacetPickerUi(source, kind, (remote + found + selected).distinctBy { it.key }
            .sortedBy { it.name.lowercase() }, found.size, remote.size, loading, error)
    }

    private suspend fun fetchFacetOptions(source: SourceId, kind: FacetKind): List<FacetValue> =
        sourceFor(source).facetOptions(kind).filter {
            it.source == source && it.kind == kind && it.queryValue.isNotBlank()
        }

    internal fun openFacetPicker(source: SourceId, kind: FacetKind, reload: Boolean = false) {
        if (state.value.source != source) return
        if (reload && state.value.facetPicker?.kind != kind) return
        facetJob?.cancel()
        val generation = ++facetGeneration
        val requestRevision = revision(source)
        if (source == SourceId.ASMR_ONE && kind == FacetKind.SERIES) {
            mutableState.value = state.value.copy(facetPicker = pickerState(source, kind, loading = true))
            facetJob = viewModelScope.launch {
                val error = discoverPageSeries(sourceFor(source), reload)
                if (generation == facetGeneration && requestRevision == revision(source)) {
                    mutableState.value = state.value.copy(facetPicker = pickerState(source, kind, false, error))
                }
            }
            return
        }
        val cached = facetCache[source to kind] != null
        mutableState.value = state.value.copy(facetPicker = pickerState(source, kind, !cached || reload))
        if (cached && !reload) return
        facetJob = viewModelScope.launch {
            try {
                val options = fetchFacetOptions(source, kind)
                if (generation != facetGeneration || revision(source) != requestRevision || state.value.source != source) return@launch
                facetCache.put(source to kind, options)
                mutableState.value = state.value.copy(facetPicker = pickerState(source, kind, false))
            } catch (cancel: CancellationException) { throw cancel
            } catch (error: Exception) {
                if (generation == facetGeneration && revision(source) == requestRevision && state.value.source == source)
                    mutableState.value = state.value.copy(facetPicker = pickerState(source, kind, false,
                        error.message ?: "暂时无法加载站点选项"))
            }
        }
    }

    /** DLsite publishes the series on each product page for this source. */
    private suspend fun discoverPageSeries(client: SourceClient, reload: Boolean): String? {
        // During pagination the catalog still holds the previous page's cards.
        val catalog = state.first { !it.catalog.loading }.catalog
        val targets = catalog.works.filter(::visible)
        if (targets.isEmpty()) return null
        val permits = Semaphore(SERIES_LOOKUP_CONCURRENCY)
        val outcomes = coroutineScope {
            targets.map { work ->
                async { permits.withPermit { discoverSeries(client, work, reload) } }
            }.awaitAll()
        }
        return if (outcomes.any { !it }) "部分 DLsite 作品资料读取失败" else null
    }

    /** Records a series or a confirmed absence. A failed request can be retried. */
    private suspend fun discoverSeries(client: SourceClient, work: WorkSummary, reload: Boolean = false): Boolean {
        val key = work.ref.key
        if (withKnownSeries(work).series != null) return true
        val cached = if (reload) null else metadataCache.get(key)
        if (cached == null && !reload && worksWithoutSeries[key] != null) return true
        currentCoroutineContext().ensureActive()
        val series = try {
            if (cached != null) cached.series else client.lookupSeries(work)
        } catch (error: IOException) {
            Log.w("MainViewModel", "Series lookup failed (${error.javaClass.simpleName})")
            return false
        }
        currentCoroutineContext().ensureActive()
        if (series == null) {
            worksWithoutSeries.put(key, Unit)
        } else {
            val known = knownWorks[key] ?: work
            rememberWorks(listOf(known.copy(facets = known.facets.filterNot { it.kind == FacetKind.SERIES } + series)))
        }
        return true
    }

    fun closeFacetPicker() {
        facetGeneration++
        facetJob?.cancel()
        mutableState.value = state.value.copy(facetPicker = null)
    }
    /** Loads card credits and keeps successful lookups for this session. */
    internal suspend fun loadWorkMetadata(work: WorkSummary): WorkMetadataResult {
        metadataCache.get(work.ref.key)?.let { return WorkMetadataResult.Loaded(it) }
        return try {
            val metadata = fetchWorkMetadata(work) ?: return WorkMetadataResult.Unavailable
            currentCoroutineContext().ensureActive()
            metadataCache.put(work.ref.key, metadata)
            WorkMetadataResult.Loaded(metadata)
        } catch (error: IOException) {
            Log.w("MainViewModel", "Could not load work metadata (${error.javaClass.simpleName})")
            WorkMetadataResult.Failed
        }
    }

    /** Looks up a visible ASMR18 card once per session, unless its request fails. */
    internal suspend fun loadWorkReleaseDate(work: WorkSummary): String? {
        if (work.releaseDate.isNotEmpty()) return work.releaseDate
        if (work.ref.source != SourceId.ASMR18) return null
        val key = work.ref.key
        knownWorks[key]?.releaseDate?.takeIf(String::isNotEmpty)?.let { return it }
        releaseDates.get(key)?.let { return it.value }
        return releaseDateLookup.withLock {
            releaseDates.get(key)?.let { return@withLock it.value }
            val loaded = try {
                withTimeoutOrNull(RELEASE_DATE_TIMEOUT_MS) { CachedReleaseDate(fetchWorkReleaseDate(work)) }
            } catch (error: IOException) {
                Log.w("MainViewModel", "DLsite release date lookup failed (${error.javaClass.simpleName})")
                return@withLock null
            }
            currentCoroutineContext().ensureActive()
            // The detail response can supply the date while the product request is in flight.
            releaseDates.get(key)?.let { return@withLock it.value }
            if (loaded == null) {
                Log.w("MainViewModel", "DLsite release date lookup timed out")
                return@withLock null
            }
            releaseDates.put(key, loaded)
            loaded.value?.let { date ->
                val dated = work.copy(releaseDate = date)
                persistReleaseDate(dated)
                val current = state.value
                mutableState.value = current.copy(
                    catalog = current.catalog.withKnownSeries(),
                    search = current.search.copy(pages = current.search.pages.mapValues { it.value.withKnownSeries() }),
                    detail = current.detail?.let { it.copy(summary = withKnownSeries(it.summary)) },
                )
            }
            loaded.value
        }
    }

    private fun persistReleaseDate(work: WorkSummary) {
        try {
            store.rememberReleaseDate(work)
        } catch (error: IOException) {
            Log.w("MainViewModel", "Could not save the published release date", error)
        }
    }

    /** Remember the series learned from the card's metadata after its popup closes. */
    internal fun applyCachedSeries(work: WorkSummary) {
        val series = metadataCache.get(work.ref.key)?.series ?: return
        val known = knownWorks[work.ref.key] ?: work
        if (known.series == series) return
        val facets = known.facets.filterNot { it.kind == FacetKind.SERIES } + series
        rememberWorks(listOf(known.copy(facets = facets)))
    }

    fun open(work: WorkSummary) {
        if (!visible(work)) { message("请先在设置中启用分级内容显示"); return }
        open(work.ref, knownWork = work)
    }

    /** Keeps the parent detail available even if the next request fails. */
    internal fun openSimilarWork(work: WorkSummary) {
        val current = state.value.detail ?: return
        if (store.incognito.value || !visible(work) || current.summary.ref.key == work.ref.key) return
        if (detailHistory.size == DETAIL_HISTORY_LIMIT) detailHistory.removeFirst()
        detailHistory.addLast(current)
        loadDetail(work.ref, knownWork = work)
    }

    /** Returns to the previous work without fetching its tracks again. */
    internal fun backToPreviousDetail(): Boolean {
        if (detailHistory.isEmpty()) return false
        detailJob?.cancel()
        detailJob = viewModelScope.launch { restorePreviousDetail() }
        return true
    }

    private suspend fun restorePreviousDetail(error: String? = null) {
        val previous = detailHistory.removeLastOrNull()?.let { it.copy(summary = withKnownSeries(it.summary)) }
        detailRef = previous?.summary?.ref
        mutableState.value = state.value.copy(
            detail = previous,
            loadingDetailRef = null,
            switchingEditionRef = null,
            message = error,
        )
        // A quick tap may have interrupted the parent's metadata lookup.
        if (previous != null) discoverDetailMetadata(sourceFor(previous.summary.ref.source), previous.summary)
    }

    private suspend fun discoverDetailMetadata(client: SourceClient, work: WorkSummary) {
        if (work.ref.source == SourceId.ASMR_ONE) discoverSeries(client, work)
        if (work.languageEditions.isEmpty()) discoverLanguageEditions(client, work)
    }

    /** Switches to another language edition of the currently opened work in place. */
    fun selectEdition(edition: LanguageEdition) {
        val currentDetail = state.value.detail ?: return
        if (edition.ref.source != currentDetail.summary.ref.source) return
        if (edition.ref.key == currentDetail.summary.ref.key) return
        if (state.value.switchingEditionRef?.key == edition.ref.key) return
        loadDetail(
            ref = edition.ref,
            knownWork = knownWorks[edition.ref.key],
            previousEdition = currentDetail.summary,
        )
    }

    private fun open(ref: WorkRef, knownWork: WorkSummary? = null) {
        if (detailRef?.key == ref.key &&
            (state.value.detailLoading || (state.value.detail != null && state.value.switchingEditionRef == null))
        ) return
        detailHistory.clear()
        loadDetail(ref, knownWork = knownWork, previousEdition = null)
    }

    private fun loadDetail(
        ref: WorkRef,
        knownWork: WorkSummary? = null,
        previousEdition: WorkSummary? = null,
    ) {
        player.ensureConnected()
        detailJob?.cancel()
        detailRef = ref
        val requestRevision = revision(ref.source)
        val client = sourceFor(ref.source)
        mutableState.value = if (previousEdition == null) {
            state.value.copy(detail = null, loadingDetailRef = ref, switchingEditionRef = null)
        } else {
            state.value.copy(loadingDetailRef = null, switchingEditionRef = ref)
        }
        detailJob = viewModelScope.launch {
            try {
                val received = client.detail(ref)
                currentCoroutineContext().ensureActive()
                if (revision(ref.source) != requestRevision) return@launch
                check(received.summary.ref.source == ref.source) { "作品音源不匹配" }
                val withCardMetadata = received.withKnownCardMetadata(withKnownSeries(knownWork ?: received.summary))
                val summary = withCardMetadata.summary
                val selected = knownWork?.takeIf { it.ref.key == summary.ref.key }
                val publishedSeries = summary.series
                // Closing a metadata bubble reapplies its cached series to the card.
                if (publishedSeries != null) {
                    val cached = metadataCache.get(summary.ref.key)
                    if (cached != null && cached.series != publishedSeries) {
                        metadataCache.put(summary.ref.key, cached.copy(series = publishedSeries))
                    }
                }
                val series = publishedSeries ?: knownWorks[summary.ref.key]?.series ?: selected?.series
                val mergedSummary = WorkLanguageEditions.mergeSummary(
                    withKnownSeries(summary, preferredSeries = series),
                    previousEdition ?: selected,
                )
                val result = withCardMetadata.copy(summary = mergedSummary)
                if (result.summary.ref.source == SourceId.ASMR18 && result.summary.releaseDate.isNotEmpty()) {
                    releaseDates.put(result.summary.ref.key, CachedReleaseDate(result.summary.releaseDate))
                    persistReleaseDate(result.summary)
                }
                rememberWorks(listOf(result.summary))
                if (!visible(result.summary)) {
                    if (previousEdition != null) {
                        detailRef = previousEdition.ref
                        mutableState.value = state.value.copy(switchingEditionRef = null)
                        message("此语言版本的分级信息不在当前显示范围内")
                    } else {
                        restorePreviousDetail("此作品的分级信息不在当前显示范围内")
                    }
                    return@launch
                }
                mutableState.value = state.value.copy(
                    detail = result,
                    loadingDetailRef = null,
                    switchingEditionRef = null,
                )
                discoverDetailMetadata(client, result.summary)
            } catch (cancel: CancellationException) { throw cancel
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                if (revision(ref.source) == requestRevision) {
                    if (previousEdition != null) {
                        detailRef = previousEdition.ref
                        mutableState.value = state.value.copy(
                            switchingEditionRef = null,
                            message = error.message ?: "语言版本加载失败，请重试",
                        )
                    } else {
                        val reason = error.message ?: "作品加载失败，请重试"
                        if (state.value.detailLoading) restorePreviousDetail(reason) else message(reason)
                    }
                }
            }
        }
    }

    private suspend fun discoverLanguageEditions(client: SourceClient, work: WorkSummary) {
        val key = work.ref.key
        if (withKnownSeries(work).languageEditions.size >= 2) return
        languageInfoCache.get(key)?.let { cached ->
            if (cached.originalWorkNumber.isNotEmpty() || cached.languageEditions.isNotEmpty()) {
                rememberWorks(
                    listOf(
                        work.copy(
                            originalWorkNumber = cached.originalWorkNumber.ifEmpty { work.originalWorkNumber },
                            languageEditions = cached.languageEditions.ifEmpty { work.languageEditions },
                        ),
                    ),
                )
                return
            }
        }
        if (worksWithoutLanguageEditions[key] != null) return
        currentCoroutineContext().ensureActive()
        val info = try {
            client.lookupLanguageEditions(work)
        } catch (error: IOException) {
            Log.w("MainViewModel", "Language edition lookup failed (${error.javaClass.simpleName})")
            return
        }
        currentCoroutineContext().ensureActive()
        if (info == null || (info.originalWorkNumber.isEmpty() && info.languageEditions.isEmpty())) {
            worksWithoutLanguageEditions.put(key, Unit)
        } else {
            val known = knownWorks[key] ?: work
            rememberWorks(
                listOf(
                    known.copy(
                        originalWorkNumber = info.originalWorkNumber.ifEmpty { known.originalWorkNumber },
                        languageEditions = info.languageEditions.ifEmpty { known.languageEditions },
                    ),
                ),
            )
        }
    }

    fun openLink(raw: String) {
        when (val parsed = WorkLinkParser.parse(raw, store.data.value.asmrOneApiBaseUrl)) {
            is ParsedWorkLink.Asmr18 -> {
                if (parsed.isRestrictedCategory && !store.data.value.showRestricted) {
                    message("请先在设置中启用分级内容显示")
                    return
                }
                open(parsed.ref)
            }
            is ParsedWorkLink.AsmrOne -> open(parsed.ref)
            is ParsedWorkLink.Invalid -> message(parsed.message)
        }
    }
    fun closeDetail() {
        detailJob?.cancel()
        detailRef = null
        detailHistory.clear()
        mutableState.value = state.value.copy(detail = null, loadingDetailRef = null, switchingEditionRef = null)
    }
    fun play(detail: WorkDetail, track: AudioTrack, positionMs: Long = 0L, speed: Float = 1f) {
        if (visible(detail.summary)) {
            restoreGeneration++
            restoreJob?.cancel()
            restoreSource = null
            mutableState.value = state.value.copy(restoring = false)
            player.play(detail, track, positionMs, speed)
        }
    }
    fun setRestricted(enabled: Boolean) {
        store.setRestricted(enabled)
        if (!enabled) {
            detailHistory.removeAll { !visible(it.summary) }
            if (state.value.detail?.summary?.let { !visible(it) } == true) closeDetail()
            if (player.state.value.work?.let { !visible(it) } == true) player.clear()
            if (state.value.category != "allages") switchCatalog(CatalogSelection(state.value.source, "allages", state.value.filters))
        }
    }
    fun restore(snapshot: PlaybackSnapshot) = restore(snapshot, null)

    private fun restore(snapshot: PlaybackSnapshot, retry: ManualPlaybackRetry?) {
        if (!visible(snapshot.work) || state.value.restoring) return
        player.ensureConnected()
        mutableState.value = state.value.copy(restoring = true)
        val requestRevision = revision(snapshot.work.ref.source)
        val client = sourceFor(snapshot.work.ref.source)
        val generation = ++restoreGeneration
        restoreSource = snapshot.work.ref.source
        restoreJob = viewModelScope.launch {
            try {
                val refreshed = client.detail(snapshot.work.ref)
                if (revision(snapshot.work.ref.source) != requestRevision) return@launch
                val current = if (retry == null) snapshot else player.currentRetrySnapshot(retry) ?: return@launch
                if (!visible(refreshed.summary)) error("此作品不在当前分级显示范围内")
                val playback = refreshedPlayback(current, refreshed)
                player.play(playback.work, playback.tracks, playback.index, playback.positionMs, playback.speed,
                    continuationToken = retry?.token, isContinuation = retry != null)
            } catch (cancel: CancellationException) { throw cancel
            } catch (error: Exception) {
                if (revision(snapshot.work.ref.source) == requestRevision &&
                    (retry == null || player.currentRetrySnapshot(retry) != null)) {
                    message(error.message ?: "恢复播放失败，请打开作品重试")
                }
            } finally {
                if (generation == restoreGeneration) {
                    restoreSource = null
                    mutableState.value = state.value.copy(restoring = false)
                }
            }
        }
    }
    fun retryPlayback() {
        val retry = player.captureRetry() ?: return
        restore(retry.snapshot, retry)
    }
    fun setAsmrOneMirror(raw: String) {
        try {
            val normalized = MirrorSettings.normalize(raw)
            if (normalized == store.data.value.asmrOneApiBaseUrl) return
            store.setAsmrOneApiBaseUrl(normalized)
            asmrOneRevision++
            catalogs.invalidate { it.source == SourceId.ASMR_ONE }
            recommendationCatalog.invalidate(SourceId.ASMR_ONE)
            detailHistory.removeAll { it.summary.ref.source == SourceId.ASMR_ONE }
            searchPages.invalidate { it.source == SourceId.ASMR_ONE }
            FacetKind.entries.forEach { facetCache.remove(SourceId.ASMR_ONE to it) }
            if (state.value.facetPicker?.source == SourceId.ASMR_ONE) closeFacetPicker()
            if (detailRef?.source == SourceId.ASMR_ONE) closeDetail()
            if (restoreSource == SourceId.ASMR_ONE) {
                restoreGeneration++
                restoreJob?.cancel()
                restoreSource = null
                mutableState.value = state.value.copy(restoring = false)
            }
            if (state.value.source == SourceId.ASMR_ONE) {
                browseRequests.invalidate()
                browseJob?.cancel()
                mutableState.value = state.value.copy(catalog = CatalogUi())
                loadCatalogPage(1)
            }
            val search = state.value.search
            if (SourceId.ASMR_ONE in search.pages) {
                if (search.source == SourceId.ASMR_ONE) searchJob?.cancel()
                mutableState.value = state.value.copy(search = search.copy(pages = search.pages - SourceId.ASMR_ONE))
            }
            message("ASMR.one 镜像设置已应用")
        } catch (error: Exception) { message(error.message ?: "无法保存镜像设置") }
    }
    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    fun clearCoverCache() {
        if (state.value.clearingCoverCache) return
        mutableState.value = state.value.copy(clearingCoverCache = true)
        viewModelScope.launch {
            try {
                val loader = app.imageLoader
                loader.memoryCache?.clear()
                withContext(Dispatchers.IO) { loader.diskCache?.clear() }
                message("封面缓存已清理")
            } catch (cancel: CancellationException) { throw cancel
            } catch (error: Exception) { message("清理失败：${error.message ?: "请稍后重试"}")
            } finally { mutableState.value = state.value.copy(clearingCoverCache = false) }
        }
    }
    fun visible(work: WorkSummary): Boolean = store.data.value.showRestricted || work.rating == ContentRating.GENERAL
    fun message(text: String?) { mutableState.value = state.value.copy(message = text) }
    override fun onCleared() { player.close(); super.onCleared() }
}

private data class RecommendationPreferences(
    val favorites: List<WorkSummary>,
    val recent: List<WorkSummary>,
    val tagClicks: List<TagClick>,
    val showRestricted: Boolean,
    val mirror: String,
) {
    companion object {
        fun from(data: PersonalData): RecommendationPreferences = RecommendationPreferences(
            data.favorites,
            data.recent,
            data.recentTagClicks,
            data.showRestricted,
            data.asmrOneApiBaseUrl,
        )
    }
}

/** Preserves the selected work's cover and release date when a detail response omits them. */
internal fun WorkDetail.withKnownCardMetadata(knownWork: WorkSummary?): WorkDetail {
    if (knownWork == null || knownWork.ref.key != summary.ref.key) return this
    val coverUrl = summary.coverUrl.ifBlank { knownWork.coverUrl.takeIf(String::isNotBlank) ?: summary.coverUrl }
    val releaseDate = summary.releaseDate.ifEmpty { knownWork.releaseDate }
    if (coverUrl == summary.coverUrl && releaseDate == summary.releaseDate) return this
    return copy(summary = summary.copy(coverUrl = coverUrl, releaseDate = releaseDate))
}
