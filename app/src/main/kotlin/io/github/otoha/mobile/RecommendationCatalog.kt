package io.github.otoha.mobile

import android.util.Log
import io.github.otoha.core.BrowseFilters
import io.github.otoha.core.FacetValue
import io.github.otoha.core.SourceClient
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkSummary
import java.io.IOException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

// Two sources, three tags each, at most two pages per tag.
private const val RECOMMENDATION_PAGE_CACHE_SIZE = 12

internal data class RecommendationBatch(
    val candidates: List<RecommendationCandidate>,
    val incomplete: Boolean,
)

/** Ranked matches for one detail page, including any partial results. */
internal data class SimilarWorks(
    val works: List<WorkSummary> = emptyList(),
    val incomplete: Boolean = false,
)

/** Gets a bounded set of tagged works without downloading individual details. */
internal class RecommendationCatalog(
    private val sourceFor: (SourceId) -> SourceClient,
    private val revision: (SourceId) -> Int,
) {
    private val pages = CatalogPageCache<FacetValue>(capacity = RECOMMENDATION_PAGE_CACHE_SIZE)

    fun invalidate(source: SourceId) {
        pages.invalidate { it.source == source }
    }

    suspend fun load(
        recommendations: WorkRecommendations,
        tags: List<FacetValue>,
        showRestricted: Boolean,
    ): RecommendationBatch = coroutineScope {
        val batches = tags.map { tag -> async { candidatesFor(tag, showRestricted, recommendations) } }.awaitAll()
        RecommendationBatch(batches.flatMap { it.candidates }, incomplete = batches.any { it.incomplete })
    }

    private suspend fun candidatesFor(
        tag: FacetValue,
        showRestricted: Boolean,
        recommendations: WorkRecommendations,
    ): RecommendationBatch {
        val first = pageFor(tag, 1) ?: return RecommendationBatch(emptyList(), incomplete = true)
        val visible = CatalogVisibility.from(first.works, showRestricted).visible
        val needsNext = first.hasMore && visible.all(recommendations::isExcluded)
        val next = when {
            !first.hasMore -> null
            needsNext -> pageFor(tag, 2)
            else -> pages.get(tag, 2)
        }
        val archiveTags = if (tag.source == SourceId.ASMR18) setOf(recommendations.tagKey(tag)) else emptySet()
        val candidates = (first.works + next?.works.orEmpty()).map { RecommendationCandidate(it, archiveTags) }
        return RecommendationBatch(candidates, incomplete = needsNext && next == null)
    }

    private suspend fun pageFor(tag: FacetValue, number: Int): CatalogUi? {
        pages.get(tag, number)?.let { return it }
        val requestRevision = revision(tag.source)
        return try {
            val page = sourceFor(tag.source).filteredBrowse(page = number, filters = BrowseFilters(listOf(tag)))
            currentCoroutineContext().ensureActive()
            if (requestRevision != revision(tag.source)) return null
            if (page.page != number) throw IOException("推荐页码与请求不符")
            val works = page.works.filter { it.ref.source == tag.source }
            val result = CatalogUi(works = works, page = number, hasMore = page.hasMore)
            pages.put(tag, result)
            result
        } catch (error: IOException) {
            Log.w("RecommendationCatalog", "Could not get works from ${tag.source} (${error.javaClass.simpleName})")
            null
        } catch (error: IllegalArgumentException) {
            Log.w("RecommendationCatalog", "Could not query a saved tag from ${tag.source}")
            null
        }
    }
}
