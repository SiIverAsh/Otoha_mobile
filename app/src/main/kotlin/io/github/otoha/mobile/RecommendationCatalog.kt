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

private const val MAX_RECOMMENDATION_TAGS_PER_SOURCE = 3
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
        tagsByInterest: List<String>,
        knownTags: List<FacetValue>,
        showRestricted: Boolean,
        loadTagOptions: suspend (SourceId) -> List<FacetValue>,
    ): List<RecommendationCandidate> = coroutineScope {
        SourceId.entries.map { source ->
            async {
                val optionsByTag = (loadTagOptions(source) + knownTags.filter { it.source == source })
                    .distinctBy(WorkRecommendations::tagKey)
                    .associateBy(WorkRecommendations::tagKey)
                tagsByInterest.mapNotNull(optionsByTag::get).take(MAX_RECOMMENDATION_TAGS_PER_SOURCE)
                    .map { tag -> async { candidatesFor(tag, showRestricted) } }.awaitAll().flatten()
            }
        }.awaitAll().flatten()
    }

    private suspend fun candidatesFor(tag: FacetValue, showRestricted: Boolean): List<RecommendationCandidate> {
        val first = pageFor(tag, 1) ?: return emptyList()
        val canShowFirstPage = CatalogVisibility.from(first.works, showRestricted).visible.isNotEmpty()
        // A tag archive can start with restricted works even when later pages have general works.
        val next = when {
            !first.hasMore -> null
            !canShowFirstPage -> pageFor(tag, 2)
            else -> pages.get(tag, 2)
        }
        val archiveTags = if (tag.source == SourceId.ASMR18) setOf(WorkRecommendations.tagKey(tag)) else emptySet()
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
