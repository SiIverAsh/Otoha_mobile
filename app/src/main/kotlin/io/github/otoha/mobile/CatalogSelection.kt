package io.github.otoha.mobile

import io.github.otoha.core.BrowseFilters
import io.github.otoha.core.ContentRating
import io.github.otoha.core.FacetKind
import io.github.otoha.core.FacetValue
import io.github.otoha.core.ReleaseOrder
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkSummary

internal data class CatalogKey(
    val source: SourceId, val category: String, val facets: List<FacetValue>, val releaseOrder: ReleaseOrder?,
)

internal class CatalogPageCache<Scope>(private val capacity: Int) {
    private data class Key<Scope>(val scope: Scope, val page: Int)
    private val pages = LinkedHashMap<Key<Scope>, CatalogUi>(capacity, 0.75f, true)

    fun get(scope: Scope, page: Int): CatalogUi? = pages[Key(scope, page)]

    fun latest(scope: Scope): CatalogUi? {
        val key = pages.keys.lastOrNull { it.scope == scope } ?: return null
        return pages[key]
    }

    fun put(scope: Scope, page: CatalogUi) {
        pages[Key(scope, page.page)] = page
        if (pages.size > capacity) pages.remove(pages.keys.first())
    }

    fun invalidate(matches: (Scope) -> Boolean) {
        pages.keys.removeAll { matches(it.scope) }
    }

    fun clear() = pages.clear()
}

internal class CatalogRequestGate {
    data class Token(val generation: Long, val key: CatalogKey, val sourceRevision: Int)
    private var generation = 0L
    fun begin(key: CatalogKey, sourceRevision: Int): Token = Token(++generation, key, sourceRevision)
    fun invalidate() { generation++ }
    fun accepts(token: Token, key: CatalogKey, sourceRevision: Int): Boolean =
        token.generation == generation && token.key == key && token.sourceRevision == sourceRevision
}

internal data class CatalogSelection(
    val source: SourceId = SourceId.ASMR_ONE,
    val category: String = "allages",
    val filters: BrowseFilters = BrowseFilters(),
    val releaseOrder: ReleaseOrder? = null,
    val pendingFacet: FacetValue? = null,
) {
    // Keep the local choice until the other source confirms a match.
    val localFacets: List<FacetValue>
        get() = if (pendingFacet == null) filters.values else filters.values.filterNot { it.kind == pendingFacet.kind }
    val visibleFacets: List<FacetValue> get() = pendingFacet?.let { localFacets + it } ?: filters.values
    val key: CatalogKey get() = CatalogKey(source, category, visibleFacets.sortedBy { it.key }, releaseOrder)

    fun withFacet(value: FacetValue): CatalogSelection {
        require(value.source == source) { "筛选条件不属于当前音源" }
        return copy(filters = filters.with(value), pendingFacet = pendingFacet?.takeUnless { it.kind == value.kind })
    }

    /** Apply the whole tag selection in one catalog change. */
    fun withTags(tags: List<FacetValue>): CatalogSelection {
        require(tags.all { it.kind == FacetKind.TAG && it.source == source }) { "标签不属于当前音源" }
        val retained = filters.values.filterNot { it.kind == FacetKind.TAG }
        return copy(
            filters = BrowseFilters(retained + tags),
            pendingFacet = pendingFacet?.takeUnless { it.kind == FacetKind.TAG },
        )
    }

    fun without(value: FacetValue): CatalogSelection =
        copy(filters = filters.without(value), pendingFacet = pendingFacet?.takeUnless { it.key == value.key })

    fun cleared(): CatalogSelection = copy(filters = BrowseFilters(), pendingFacet = null)
}

/** Sorts saved ISO dates, preserving the original order for ties and missing dates. */
internal fun List<WorkSummary>.sortedByReleaseDate(order: ReleaseOrder?): List<WorkSummary> {
    val byDate = when (order) {
        null -> return this
        ReleaseOrder.ASCENDING -> compareBy<WorkSummary> { it.releaseDate }
        ReleaseOrder.DESCENDING -> compareByDescending<WorkSummary> { it.releaseDate }
    }
    return sortedWith(compareBy<WorkSummary> { it.releaseDate.isEmpty() }.then(byDate))
}

/** Slices the visible, sorted list and clamps a page lost to removals. */
internal fun List<WorkSummary>.localPage(requestedPage: Int, pageSize: Int): CatalogUi {
    if (isEmpty()) return CatalogUi()
    val totalPages = lastIndex / pageSize + 1
    val page = requestedPage.coerceIn(1, totalPages)
    val start = (page - 1) * pageSize
    return CatalogUi(
        works = subList(start, if (page == totalPages) size else start + pageSize),
        page = page,
        hasMore = page < totalPages,
        totalPages = totalPages,
    )
}

internal data class CatalogVisibility(val visible: List<WorkSummary>, val loadedCount: Int, val hiddenCount: Int) {
    companion object {
        fun from(works: List<WorkSummary>, showRestricted: Boolean): CatalogVisibility {
            val visible = works.filter { showRestricted || it.rating == ContentRating.GENERAL }
            return CatalogVisibility(visible, works.size, works.size - visible.size)
        }
    }
}
