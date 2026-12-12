package io.github.otoha.mobile

import io.github.otoha.core.AsmrOneParser
import io.github.otoha.core.FacetKind
import io.github.otoha.core.FacetValue
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkSummary
import java.text.Normalizer
import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt

/** The work's summary and tags confirmed by the archives that returned it. */
internal data class RecommendationCandidate(
    val work: WorkSummary,
    val archiveTags: Set<String> = emptySet(),
)

/** Uses the same tag identities for retrieval and ranking. */
internal class WorkRecommendations(
    private val knownTags: List<FacetValue> = emptyList(),
    referenceWorks: List<WorkSummary> = emptyList(),
    excludedWorks: List<WorkSummary> = emptyList(),
) {
    private companion object {
        const val FAVORITE_WEIGHT = 3.0
        const val CLICK_HALF_LIFE_MS = 14 * 24 * 60 * 60 * 1_000.0
        const val MAX_TAGS_PER_SOURCE = 3
        val whitespace = Regex("[\\p{Z}\\s]+")
        val aliases = mapOf("掏耳" to "耳かき", "耳语" to "ささやき", "耳語" to "ささやき")
    }

    private data class TaggedWork(val work: WorkSummary, val tags: Set<String>, val archiveOnly: Boolean)

    // Older saves have IDs but no Japanese labels.
    private val oneTags = knownTags.filter { it.source == SourceId.ASMR_ONE && it.kind == FacetKind.TAG }
    private val namesById = oneTags.sortedBy { it.japaneseTagName.isBlank() }
        .distinctBy { it.id }
        .associate { it.id to normalizeTag(it.japaneseTagName.ifBlank { it.queryValue }) }
    private val legacyNames by lazy {
        // Ignore translations shared by unrelated tags.
        oneTags.flatMap { tag ->
            val key = tagKey(tag)
            listOf(normalizeTag(tag.name) to key, normalizeTag(tag.queryValue) to key)
        }.groupBy({ it.first }, { it.second }).mapValues { (_, keys) -> keys.distinct().singleOrNull() }
    }
    private val excluded = excludedWorks.flatMapTo(mutableSetOf()) {
        listOfNotNull(it.ref.key, workIdentity(it), editionNumber(it))
    }
    private val referenceIdf = inverseDocumentFrequency(
        groupByOriginal(referenceWorks) { it }.map { copies -> copies.flatMapTo(mutableSetOf(), ::tagKeys) },
    )

    /** Matches labels without changing query names or URLs. */
    fun tagKey(tag: FacetValue): String = when (tag.source) {
        SourceId.ASMR_ONE -> namesById[tag.id] ?: normalizeTag(tag.japaneseTagName.ifBlank { tag.queryValue })
        SourceId.ASMR18 -> normalizeTag(tag.name)
    }

    /** Checks both the listed edition and the linked original. */
    fun isExcluded(work: WorkSummary): Boolean =
        work.ref.key in excluded || workIdentity(work) in excluded || editionNumber(work) in excluded

    /** Chooses distinctive interests within each source's limit. */
    fun queryTags(interests: Map<String, Double>): List<FacetValue> {
        val order = interests.keys.sortedByDescending { tag -> interests.getValue(tag) * referenceIdf.getValue(tag) }
        return SourceId.entries.flatMap { source ->
            val options = mutableMapOf<String, FacetValue>()
            for (tag in knownTags) {
                if (tag.source == source) options.putIfAbsent(tagKey(tag), tag)
            }
            order.mapNotNull(options::get).take(MAX_TAGS_PER_SOURCE)
        }
    }

    /** Uses legacy display tags when the saved work has no tag facets. */
    fun tagKeys(work: WorkSummary): Set<String> {
        val facets = work.facets.filter { it.kind == FacetKind.TAG }
        if (facets.isNotEmpty()) return facets.map(::tagKey).filter(String::isNotEmpty).toSet()
        return work.tags.map { raw ->
            val label = normalizeTag(raw)
            if (work.ref.source == SourceId.ASMR_ONE) legacyNames[label] ?: label else label
        }.filter(String::isNotEmpty).toSet()
    }

    /** Weighs saved favorites and explicit clicks before applying corpus IDF. */
    fun interests(
        favorites: List<WorkSummary>,
        recentTagClicks: List<TagClick>,
        nowMs: Long,
    ): Map<String, Double> = buildMap {
        for (copies in groupByOriginal(favorites) { it }) {
            for (tag in copies.flatMapTo(mutableSetOf(), ::tagKeys)) {
                put(tag, getOrDefault(tag, 0.0) + FAVORITE_WEIGHT)
            }
        }
        for (click in recentTagClicks) {
            if (click.tag.kind != FacetKind.TAG) continue
            val tag = tagKey(click.tag)
            if (tag.isEmpty()) continue
            val ageMs = (nowMs - click.clickedAtMs).coerceAtLeast(0L)
            val weight = 0.5.pow(ageMs / CLICK_HALF_LIFE_MS)
            put(tag, getOrDefault(tag, 0.0) + weight)
        }
    }

    /** Ranks unseen works by cosine similarity to the TF-IDF interest vector. */
    fun rank(
        interests: Map<String, Double>,
        candidates: List<RecommendationCandidate>,
    ): List<WorkSummary> {
        if (interests.isEmpty() || candidates.isEmpty()) return emptyList()
        val documents = groupByOriginal(candidates) { it.work }
            .filterNot { copies -> copies.any { isExcluded(it.work) } }
            .map(::combineCopies)
        val detailed = documents.filterNot { it.archiveOnly }
        // Targeted pages overrepresent the tags we searched for.
        val idf = referenceIdf.ifEmpty { inverseDocumentFrequency(detailed.map { it.tags }) }
        val profile = interests.mapValues { (tag, weight) -> weight * idf.getValue(tag) }
        val profileNorm = sqrt(profile.values.sumOf { it * it })
        val norms = detailed.map { norm(it.tags, idf) }.sorted()
        val typicalNorm = norms.getOrNull(norms.size / 2) ?: 0.0
        return documents.asSequence()
            .map { it.work to cosineSimilarity(it, profile, profileNorm, idf, typicalNorm) }
            .filter { (_, similarity) -> similarity > 0.0 }
            .sortedByDescending { (_, similarity) -> similarity }
            .map { (work, _) -> work }
            .toList()
    }

    private fun combineCopies(copies: List<RecommendationCandidate>): TaggedWork {
        val tags = mutableSetOf<String>()
        var detailed: WorkSummary? = null
        for (copy in copies) {
            val labels = tagKeys(copy.work)
            if (detailed == null && labels.isNotEmpty()) detailed = copy.work
            tags.addAll(labels)
            tags.addAll(copy.archiveTags)
        }
        return TaggedWork(detailed ?: copies.first().work, tags, archiveOnly = detailed == null)
    }

    private fun inverseDocumentFrequency(corpus: List<Set<String>>): Map<String, Double> {
        val taggedDocuments = corpus.filter { it.isNotEmpty() }
        val frequencies = mutableMapOf<String, Int>()
        for (tags in taggedDocuments) {
            for (tag in tags) frequencies[tag] = frequencies.getOrDefault(tag, 0) + 1
        }
        val numerator = taggedDocuments.size + 1.0
        val unseenWeight = ln(numerator) + 1.0
        return frequencies.mapValues { (_, frequency) -> ln(numerator / (frequency + 1)) + 1.0 }
            .withDefault { unseenWeight }
    }

    private fun norm(tags: Set<String>, idf: Map<String, Double>): Double =
        sqrt(tags.sumOf { tag -> idf.getValue(tag).let { it * it } })

    private fun cosineSimilarity(
        document: TaggedWork,
        profile: Map<String, Double>,
        profileNorm: Double,
        idf: Map<String, Double>,
        typicalNorm: Double,
    ): Double {
        val dotProduct = document.tags.sumOf { tag -> idf.getValue(tag) * profile.getOrDefault(tag, 0.0) }
        if (dotProduct <= 0.0) return 0.0
        val documentNorm = norm(document.tags, idf)
        // One archive hit gives no estimate of total tag count.
        val adjustedNorm = if (document.archiveOnly && document.tags.size == 1) {
            maxOf(documentNorm, typicalNorm)
        } else {
            documentNorm
        }
        return dotProduct / (profileNorm * adjustedNorm)
    }

    private fun normalizeTag(value: String): String {
        val normalized = Normalizer.normalize(value, Normalizer.Form.NFKC)
            .trim().lowercase(Locale.ROOT).replace(whitespace, " ")
        return aliases.getOrDefault(normalized, normalized)
    }

    private fun workIdentity(work: WorkSummary): String =
        work.canonicalWorkNumber.takeIf { it.startsWith("RJ") } ?: work.ref.key

    private fun editionNumber(work: WorkSummary): String? =
        AsmrOneParser.canonicalWorkNumber(work.workNumber).takeIf { it.startsWith("RJ") }

    // Only one source may know the original RJ for an edition.
    private fun <T> groupByOriginal(items: List<T>, workOf: (T) -> WorkSummary): Collection<List<T>> {
        val identities = mutableMapOf<String, String>()
        for (item in items) {
            val work = workOf(item)
            val identity = workIdentity(work)
            if (identity == work.ref.key) continue
            identities[work.ref.key] = identity
            val edition = editionNumber(work)
            if (edition != null && edition != identity) identities[edition] = identity
        }
        return items.groupBy { item ->
            val ref = workOf(item).ref.key
            val number = identities[ref] ?: ref
            identities[number] ?: number
        }.values
    }
}
