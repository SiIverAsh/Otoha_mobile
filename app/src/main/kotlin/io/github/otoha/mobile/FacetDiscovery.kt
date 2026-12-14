package io.github.otoha.mobile

import io.github.otoha.core.FacetKind
import io.github.otoha.core.FacetValue
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkSummary
import java.text.Normalizer
import java.util.Locale

private val whitespace = Regex("[\\p{Z}\\s]+")
private val tagAliases = mapOf("掏耳" to "耳かき", "耳语" to "ささやき", "耳語" to "ささやき")

private fun normalizeName(value: String): String =
    Normalizer.normalize(value, Normalizer.Form.NFKC).trim().lowercase(Locale.ROOT).replace(whitespace, " ")

/** Shares tag aliases between filters and recommendations. */
internal fun normalizeTag(value: String): String {
    val normalized = normalizeName(value)
    return tagAliases.getOrDefault(normalized, normalized)
}

internal object FacetDiscovery {
    /** Returns the unique match with its destination ID and query. */
    fun match(origin: FacetValue, candidates: List<FacetValue>): FacetValue? {
        val names = origin.matchNames().filter(String::isNotEmpty)
        return candidates.asSequence()
            .filter { it.source != origin.source && it.kind == origin.kind }
            .filter { it.matchNames().any(names::contains) }
            .distinctBy { it.key }
            .singleOrNull()
    }

    // Archive URLs and DLsite storefronts are not alternate names.
    private fun FacetValue.matchNames(): List<String> {
        if (kind != FacetKind.TAG) return listOf(normalizeName(name))
        if (source == SourceId.ASMR18) return listOf(normalizeTag(name))
        return listOf(name, queryValue, japaneseTagName).map(::normalizeTag)
    }

    /** A sparse list response must not erase taxonomy links learned from the same work's detail. */
    fun merge(previous: WorkSummary?, incoming: WorkSummary): WorkSummary {
        if (previous == null || previous.ref.key != incoming.ref.key || previous.facets.isEmpty()) return incoming
        if (incoming.facets.isEmpty()) return incoming.copy(facets = previous.facets)
        val series = previous.series ?: return incoming
        return if (incoming.series == null) incoming.copy(facets = incoming.facets + series) else incoming
    }
}
