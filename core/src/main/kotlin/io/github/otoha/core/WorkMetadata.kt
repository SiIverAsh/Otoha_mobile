package io.github.otoha.core

/** Credits and catalog information published for one specific edition of a work. */
data class WorkMetadata(
    val illustrators: List<String> = emptyList(),
    val scenarioWriters: List<String> = emptyList(),
    val musicians: List<String> = emptyList(),
    val actors: List<String> = emptyList(),
    val circle: String = "",
    val releaseDate: String = "",
    val tags: List<String> = emptyList(),
    val series: FacetValue? = null,
)
