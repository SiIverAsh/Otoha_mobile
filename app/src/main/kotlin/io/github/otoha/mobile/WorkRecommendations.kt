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

/** Scores works against a local interest vector built from their tag metadata. */
internal object WorkRecommendations {
    private const val FAVORITE_WEIGHT = 3.0
    private const val CLICK_HALF_LIFE_MS = 14 * 24 * 60 * 60 * 1_000.0
    private val whitespace = Regex("[\\p{Z}\\s]+")
    private val aliases = mapOf("掏耳" to "耳かき", "耳语" to "ささやき", "耳語" to "ささやき")

    private data class TaggedWork(val work: WorkSummary, val tags: Set<String>)

    /** Uses the original ASMR.one name or the ASMR18 archive label. */
    fun tagKey(tag: FacetValue): String =
        normalizeTag(if (tag.source == SourceId.ASMR_ONE) tag.queryValue else tag.name)

    /** Uses legacy display tags when the saved work has no tag facets. */
    fun tagKeys(work: WorkSummary): Set<String> {
        val facets = work.facets.filter { it.kind == FacetKind.TAG }
        val tags = if (facets.isEmpty()) work.tags.map(::normalizeTag) else facets.map(::tagKey)
        return tags.filter(String::isNotEmpty).toSet()
    }

    /** Weighs saved favorites and explicit clicks before applying corpus IDF. */
    fun interests(
        favorites: List<WorkSummary>,
        recentTagClicks: List<TagClick>,
        nowMs: Long,
    ): Map<String, Double> = buildMap {
        for (copies in favorites.groupBy(::workIdentity).values) {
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
        excludedWorks: List<WorkSummary>,
        referenceWorks: List<WorkSummary> = emptyList(),
    ): List<WorkSummary> {
        if (interests.isEmpty() || candidates.isEmpty()) return emptyList()
        val documents = candidates.groupBy { it.work.ref.key }.values.map { matches ->
            val tags = matches.flatMapTo(mutableSetOf()) { tagKeys(it.work) + it.archiveTags }
            TaggedWork(matches.first().work, tags)
        }
        val idf = inverseDocumentFrequency(documents, referenceWorks)
        val profile = interests.mapValues { (tag, weight) -> weight * idf.getValue(tag) }
        val profileNorm = sqrt(profile.values.sumOf { it * it })
        val excluded = excludedWorks.flatMapTo(mutableSetOf()) { listOf(it.ref.key, workIdentity(it)) }
        return documents.asSequence()
            .filterNot { it.work.ref.key in excluded || workIdentity(it.work) in excluded }
            .map { it.work to cosineSimilarity(it.tags, profile, profileNorm, idf) }
            .filter { (_, similarity) -> similarity > 0.0 }
            .sortedByDescending { (_, similarity) -> similarity }
            .map { (work, _) -> work }
            .distinctBy(::workIdentity)
            .toList()
    }

    private fun inverseDocumentFrequency(
        candidates: List<TaggedWork>,
        referenceWorks: List<WorkSummary>,
    ): Map<String, Double> {
        val corpus = mutableMapOf<String, MutableSet<String>>()
        for (candidate in candidates) {
            corpus.getOrPut(workIdentity(candidate.work)) { mutableSetOf() }.addAll(candidate.tags)
        }
        for (work in referenceWorks) {
            corpus.getOrPut(workIdentity(work)) { mutableSetOf() }.addAll(tagKeys(work))
        }
        // Sparse results contribute only observed archive links or previously read tags.
        val taggedDocuments = corpus.values.filter { it.isNotEmpty() }
        val frequencies = mutableMapOf<String, Int>()
        for (tags in taggedDocuments) {
            for (tag in tags) frequencies[tag] = frequencies.getOrDefault(tag, 0) + 1
        }
        val numerator = taggedDocuments.size + 1.0
        val unseenWeight = ln(numerator) + 1.0
        return frequencies.mapValues { (_, frequency) -> ln(numerator / (frequency + 1)) + 1.0 }
            .withDefault { unseenWeight }
    }

    private fun cosineSimilarity(
        document: Set<String>,
        profile: Map<String, Double>,
        profileNorm: Double,
        idf: Map<String, Double>,
    ): Double {
        var dotProduct = 0.0
        var documentNormSquared = 0.0
        for (tag in document) {
            val weight = idf.getValue(tag)
            dotProduct += weight * profile.getOrDefault(tag, 0.0)
            documentNormSquared += weight * weight
        }
        return if (dotProduct > 0.0) dotProduct / (profileNorm * sqrt(documentNormSquared)) else 0.0
    }

    private fun normalizeTag(value: String): String {
        val normalized = Normalizer.normalize(value, Normalizer.Form.NFKC)
            .trim().lowercase(Locale.ROOT).replace(whitespace, " ")
        return aliases.getOrDefault(normalized, normalized)
    }

    private fun workIdentity(work: WorkSummary): String =
        AsmrOneParser.canonicalWorkNumber(work.workNumber).takeIf { it.startsWith("RJ") } ?: work.ref.key
}
