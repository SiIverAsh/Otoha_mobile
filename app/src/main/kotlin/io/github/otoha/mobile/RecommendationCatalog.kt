package io.github.otoha.mobile

import android.util.Log
import io.github.otoha.core.BrowseFilters
import io.github.otoha.core.FacetValue
import io.github.otoha.core.SourceClient
import io.github.otoha.core.SourceId
import java.io.IOException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val RECOMMENDATION_PAGE_CACHE_SIZE = 24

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
    ): List<RecommendationCandidate> = coroutineScope {
        tags.map { tag -> async { candidatesFor(tag, showRestricted, recommendations) } }.awaitAll().flatten()
    }

    private suspend fun candidatesFor(
        tag: FacetValue,
        showRestricted: Boolean,
        recommendations: WorkRecommendations,
    ): List<RecommendationCandidate> {
        val first = pageFor(tag, 1) ?: return emptyList()
        val visible = CatalogVisibility.from(first.works, showRestricted).visible
        val next = when {
            !first.hasMore -> null
            visible.all(recommendations::isExcluded) -> pageFor(tag, 2)
            else -> pages.get(tag, 2)
        }
        val archiveTags = if (tag.source == SourceId.ASMR18) setOf(recommendations.tagKey(tag)) else emptySet()
        return (first.works + next?.works.orEmpty()).map { RecommendationCandidate(it, archiveTags) }
    }

    private suspend fun pageFor(tag: FacetValue, number: Int): CatalogUi? {
        pages.get(tag, number)?.let { return it }
        val requestRevision = revision(tag.source)
        return try {
            val page = sourceFor(tag.source).filteredBrowse(page = number, filters = BrowseFilters(listOf(tag)))
            currentCoroutineContext().ensureActive()
            if (requestRevision != revision(tag.source)) return null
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
