package io.github.otoha.ios

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

private const val MAX_ARCHIVE_WORKS = 400
private const val RECOMMENDATION_REFERENCE_LIMIT = 200
private val spacing = Regex("\\s+")

/** Use display names for creators and series, never archive URLs or IDs. */
internal fun normalizeFacet(value: String, tag: Boolean): String {
    val normalized = value.map { if (it in '！'..'～') it - 0xFEE0 else it }
        .joinToString("").trim().lowercase().replace(spacing, " ")
    if (!tag) return normalized
    return when (normalized) {
        "掏耳" -> "耳かき"
        "耳语", "耳語" -> "ささやき"
        else -> normalized
    }
}

private fun Facet.names(): List<String> {
    if (kind != FacetKind.TAG) return listOf(normalizeFacet(name, tag = false))
    val names = if (source == Source.ASMR_ONE) listOf(name, queryValue, japaneseTagName) else listOf(name)
    return names.filter(String::isNotBlank).map { normalizeFacet(it, tag = true) }
}

/** Reject ambiguous translations and reuse only the destination's own query. */
internal fun Facet.matchAcrossSources(options: List<Facet>): Facet? {
    val labels = names()
    return options.asSequence()
        .filter { it.source != source && it.kind == kind }
        .filter { it.names().any(labels::contains) }
        .distinctBy { it.key }
        .singleOrNull()
}

private class Listing(val page: Int = 1, val retry: CatalogPage? = null) {
    val grid = LazyGridState()
    var result by mutableStateOf<CatalogPage?>(null)
    var error by mutableStateOf<String?>(null)
}

/** Search and discovery keep independent source tabs, scroll positions and requests. */
internal class Discovery(private val showRestricted: Boolean = false) {
    val recommendations = DiscoveryRecommendations()
    private val home = mutableStateMapOf<Source, Listing>()
    private val search = mutableStateMapOf<Source, Listing>()
    private var homeSource by mutableStateOf(Source.ASMR_ONE)
    private var searchSource by mutableStateOf(Source.ASMR_ONE)
    private var homeOrder by mutableStateOf<Boolean?>(null)
    private var searchOrder by mutableStateOf<Boolean?>(null)
    private val local = mutableStateMapOf<Source, List<Facet>>()
    private var origin by mutableStateOf<Facet?>(null)
    private var originWork: Work? = null
    private var match by mutableStateOf<Facet?>(null)
    private val learned = linkedMapOf<String, Work>()

    var searching by mutableStateOf(false)
        private set
    var input by mutableStateOf("")
    var query by mutableStateOf("")
        private set
    var category by mutableStateOf("allages")
        private set

    init {
        home[homeSource] = Listing()
    }

    val source: Source get() = if (searching) searchSource else homeSource
    private val listings get() = if (searching) search else home
    private val active: Listing get() = listings.getValue(source)
    val grid: LazyGridState get() = active.grid
    val page: Int get() = active.page
    val result: CatalogPage? get() = active.result ?: active.retry
    val error: String? get() = active.error
    val loading: Boolean get() = active.result == null && error == null
    val ascending: Boolean? get() = if (searching) searchOrder else homeOrder
    val pending: Facet? get() = origin?.takeIf { it.source != homeSource && match == null }

    private fun carried(target: Source): Facet? = origin?.takeIf { it.source == target } ?: match

    val facets: List<Facet>
        get() {
            val selected = local[homeSource].orEmpty()
            val shared = carried(homeSource) ?: pending ?: return selected
            val retained = selected.filterNot { it.key == shared.key || it.kind == pending?.kind }
            return retained + shared
        }

    fun openSearch() {
        search.getOrPut(searchSource) { Listing() }
        searching = true
    }

    fun closeSearch() {
        searching = false
    }

    fun submit() {
        query = input.trim()
        search.clear()
        reload(1)
    }

    fun clearQuery() {
        input = ""
        submit()
    }

    fun searchStatus(target: Source): String? {
        if (query.isBlank()) return null
        val slot = search[target] ?: return null
        val response = slot.result
        return when {
            slot.error != null -> "加载失败"
            response == null && target != searchSource -> null
            response == null -> if (slot.page > 1) "翻页中" else "搜索中"
            response.works.isNotEmpty() -> "有结果"
            response.hiddenCount > 0 -> "本页已隐藏"
            else -> "无结果"
        }
    }

    fun switchSource(target: Source) {
        if (target == source) return
        listings.getOrPut(target) { Listing() }
        if (searching) searchSource = target else homeSource = target
    }

    fun order(value: Boolean?) {
        if (value == ascending || source != Source.ASMR_ONE) return
        if (searching) searchOrder = value else homeOrder = value
        reload(1)
    }

    fun selectCategory(value: String) {
        if (value == category || source != Source.ASMR18) return
        if (value != "allages" && !showRestricted) return
        category = value
        reload(1)
    }

    /** Preserve every other filter in this source when choosing a new detail link. */
    fun fromDetail(facet: Facet, work: Work? = null) {
        searching = false
        homeSource = facet.source
        val previous = local[homeSource].orEmpty() + listOfNotNull(carried(homeSource))
        local[homeSource] = previous.filterNot { it.kind == facet.kind }.distinctBy { it.key }
        origin = facet
        originWork = work
        match = null
        home.clear()
        reload(1)
    }

    /** A followed creator opens alone, with no inherited filters. */
    fun fromFollow(facet: Facet) {
        searching = false
        homeSource = facet.source
        clearTransfer()
        replaceFacets(listOf(facet))
    }

    private fun clearTransfer() {
        origin = null
        match = null
        originWork = null
        home.clear()
    }

    private fun replaceFacets(next: List<Facet>) {
        val shared = carried(homeSource) ?: pending
        if (shared != null && shared !in next) {
            clearTransfer()
        }
        val masked = local[homeSource].orEmpty().filter { it.kind == pending?.kind }
        local[homeSource] = next.filter { it.source == homeSource && it != shared } + masked
        reload(1)
    }

    fun apply(kind: FacetKind, values: List<Facet>) {
        require(values.all { it.source == source && it.kind == kind })
        require(kind == FacetKind.TAG || values.size <= 1)
        replaceFacets(facets.filterNot { it.kind == kind } + values.distinctBy { it.key })
    }

    fun remove(facet: Facet) {
        if (facet == pending) {
            replaceFacets(local[homeSource].orEmpty())
        } else {
            replaceFacets(facets - facet)
        }
    }

    fun clearFilters() = replaceFacets(emptyList())

    fun reload(number: Int) {
        listings[source] = Listing(number)
    }

    fun retryFailed() {
        listings[source] = Listing(page, result)
    }

    fun discovered(target: Source, kind: FacetKind): List<Facet> =
        (learned.values.asSequence().flatMap { it.facets } + local[target].orEmpty())
            .filter { it.source == target && it.kind == kind }
            .distinctBy { it.key }
            .toList()

    fun recentCards(): List<Work> = learned.values.toList().takeLast(RECOMMENDATION_REFERENCE_LIMIT)

    suspend fun load(catalog: Catalog) {
        val slot = active
        if (slot.result != null || (searching && query.isEmpty())) return
        slot.error = null
        try {
            val unresolved = pending?.takeUnless { searching }
            if (unresolved != null) {
                val work = originWork
                val options = if (unresolved.kind == FacetKind.SERIES && source == Source.ASMR_ONE && work != null) {
                    listOfNotNull(catalog.series(work.copy(source = source, facets = emptyList())))
                } else {
                    catalog.facets(source, unresolved.kind)
                }
                if (slot !== active) return
                val candidate = unresolved.matchAcrossSources(options + discovered(source, unresolved.kind))
                if (candidate == null) {
                    slot.error = "在${source.label}未找到唯一匹配的${unresolved.kind.title()}「${unresolved.name}」"
                    return
                }
                match = candidate
                local[source] = local[source].orEmpty().filterNot { it.kind == candidate.kind }
            }
            val filters = if (searching) emptyList() else facets
            val request = BrowseRequest(
                source = source, query = if (searching) query else "", page = page, facets = filters,
                showRestricted = showRestricted, ascending = ascending.takeIf { source == Source.ASMR_ONE },
                category = if (!searching && source == Source.ASMR18 && filters.isEmpty()) category else "allages",
            )
            val response = if (slot.retry != null) catalog.retryFailed(slot.retry) else catalog.browse(request)
            // A result may arrive after a selection change but before Compose cancels this job.
            if (slot !== active) return
            slot.result = response
            for (work in response.works) {
                if (work.facets.isNotEmpty() || work.key !in learned) learned[work.key] = work
                if (learned.size > MAX_ARCHIVE_WORKS) learned.remove(learned.keys.first())
            }
        } catch (failure: CatalogException) {
            if (slot === active) slot.error = failure.message
        } catch (failure: IllegalArgumentException) {
            if (slot === active) slot.error = failure.message ?: "筛选条件或关键词无效"
        }
    }
}
