package io.github.otoha.ios

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

private const val FAVORITE_WEIGHT = 3.0
private const val VISIT_HALF_LIFE = 14.0
private const val TAGS_PER_SOURCE = 3
private const val RECOMMENDATION_LIMIT = 15

private fun Work.identity(): String = workNumber.takeIf { it.startsWith("RJ") } ?: key

private fun Facet.tagName(): String {
    val original = if (source == Source.ASMR_ONE) japaneseTagName.ifBlank { queryValue } else name
    return normalizeFacet(original, tag = true)
}

private fun Work.tagNames(): Set<String> {
    val labels = facets.filter { it.kind == FacetKind.TAG }.map { it.tagName() }
    return labels.ifEmpty { tags.map { normalizeFacet(it, tag = true) } }.filter(String::isNotBlank).toSet()
}

private data class Candidate(val work: Work, val labels: Set<String>)

private fun profile(library: Library): Map<String, Double> = buildMap {
    for (work in library.favorites.filter(library::visible).distinctBy { it.identity() }) {
        for (tag in work.tagNames()) put(tag, (get(tag) ?: 0.0) + FAVORITE_WEIGHT)
    }
    // The saved click log is ordered newest first and has no wall-clock dates.
    library.tagVisits.forEachIndexed { index, facet ->
        val tag = facet.tagName()
        put(tag, (get(tag) ?: 0.0) + 0.5.pow(index / VISIT_HALF_LIFE))
    }
}

/** Pool archive evidence by RJ number before scoring the tag vectors. */
private fun rank(interests: Map<String, Double>, candidates: List<Candidate>): List<Work> {
    val documents = candidates.groupBy { it.work.identity() }.values.map { copies ->
        Candidate(copies.first().work, copies.flatMapTo(mutableSetOf()) { it.labels })
    }
    val counts = documents.flatMap { it.labels }.groupingBy { it }.eachCount()
    fun weight(tag: String): Double = ln((documents.size + 1.0) / ((counts[tag] ?: 0) + 1.0)) + 1.0
    val vector = interests.mapValues { (tag, score) -> score * weight(tag) }
    val norm = sqrt(vector.values.sumOf { it * it })
    if (norm == 0.0) return emptyList()
    return documents.mapNotNull { candidate ->
        val dot = candidate.labels.sumOf { (vector[it] ?: 0.0) * weight(it) }
        if (dot <= 0.0) return@mapNotNull null
        val length = sqrt(candidate.labels.sumOf { weight(it).pow(2) })
        candidate.work to dot / (norm * length)
    }.sortedByDescending { it.second }.take(RECOMMENDATION_LIMIT).map { it.first }
}

/** Retain successful directory and tag requests when connectivity returns. */
internal class DiscoveryRecommendations {
    private val directories = mutableMapOf<Source, List<Facet>>()
    private val pages = mutableMapOf<BrowseRequest, CatalogPage>()
    var works by mutableStateOf<List<Work>>(emptyList())
        private set
    var incomplete by mutableStateOf(false)
        private set

    suspend fun load(catalog: Catalog, library: Library, reference: List<Work>) {
        val interests = profile(library)
        incomplete = false
        if (library.privateMode || interests.isEmpty()) {
            works = emptyList()
            return
        }
        val favorites = library.favorites.filter(library::visible)
        val excluded = (favorites + library.recent.map { it.work }).mapTo(mutableSetOf()) { it.identity() }
        val retained = works.filter { library.visible(it) && it.identity() !in excluded }
        val local = reference.filter { library.visible(it) && it.identity() !in excluded }
            .map { Candidate(it, it.tagNames()) }
        works = (retained + rank(interests, local)).distinctBy { it.identity() }.take(RECOMMENDATION_LIMIT)
        val savedTags = library.tagVisits + favorites.flatMap { it.facets }.filter { it.kind == FacetKind.TAG }
        val options = coroutineScope {
            Source.entries.map { source -> async { tags(catalog, source) } }.awaitAll().flatten()
        }
        val selected = Source.entries.flatMap { source ->
            val names = (options + savedTags).filter { it.source == source }.distinctBy { it.key }
                .associateBy { it.tagName() }
            interests.keys.sortedByDescending { interests[it] }.mapNotNull(names::get).take(TAGS_PER_SOURCE)
        }
        pages.keys.retainAll { it.facets.single() in selected && it.showRestricted == library.showRestricted }
        val candidates = coroutineScope {
            selected.map { tag ->
                async {
                    val request = BrowseRequest(
                        source = tag.source, facets = listOf(tag), showRestricted = library.showRestricted,
                    )
                    val first = page(catalog, request)
                    val unseen = first?.works.orEmpty().filterNot { it.identity() in excluded }
                    val eligible = if (unseen.isEmpty() && first?.hasMore == true) {
                        page(catalog, request.copy(page = 2))?.works.orEmpty().filterNot { it.identity() in excluded }
                    } else unseen
                    eligible.filter(library::visible).map { Candidate(it, it.tagNames() + tag.tagName()) }
                }
            }.awaitAll().flatten()
        }
        val ranked = rank(interests, local + candidates)
        works = if (incomplete) {
            (ranked + works).distinctBy { it.identity() }.take(RECOMMENDATION_LIMIT)
        } else ranked
    }

    private suspend fun tags(catalog: Catalog, source: Source): List<Facet> {
        directories[source]?.let { return it }
        return try {
            catalog.facets(source, FacetKind.TAG).also { directories[source] = it }
        } catch (failure: CatalogException) {
            incomplete = true
            emptyList()
        }
    }

    private suspend fun page(catalog: Catalog, request: BrowseRequest): CatalogPage? {
        pages[request]?.let { return it }
        return try {
            catalog.browse(request).also { pages[request] = it }
        } catch (failure: CatalogException) {
            incomplete = true
            null
        } catch (failure: IllegalArgumentException) {
            incomplete = true
            null
        }
    }
}
