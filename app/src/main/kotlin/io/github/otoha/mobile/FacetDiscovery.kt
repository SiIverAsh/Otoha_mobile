package io.github.otoha.mobile

import io.github.otoha.core.WorkSummary

internal object FacetDiscovery {
    /** A sparse list response must not erase taxonomy links learned from the same work's detail. */
    fun merge(previous: WorkSummary?, incoming: WorkSummary): WorkSummary {
        if (previous == null || previous.ref.key != incoming.ref.key || previous.facets.isEmpty()) return incoming
        if (incoming.facets.isEmpty()) return incoming.copy(facets = previous.facets)
        val series = previous.series ?: return incoming
        return if (incoming.series == null) incoming.copy(facets = incoming.facets + series) else incoming
    }
}
