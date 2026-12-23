package io.github.otoha.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

@Serializable
enum class SourceId { ASMR_ONE, ASMR18 }

/** Chronological order by the work's original release date. */
enum class ReleaseOrder { ASCENDING, DESCENDING }

/** The age classification available for a work. */
@Serializable
enum class ContentRating {
    GENERAL,
    R15,
    R18,
    // Also used by saved works from versions that grouped R15 and R18.
    RESTRICTED,
    UNKNOWN,
}

@Serializable
enum class FacetKind { TAG, ACTOR, CIRCLE, SERIES }

@Serializable
data class FacetValue(
    val source: SourceId,
    val kind: FacetKind,
    val id: String,
    val name: String,
    // Original name, DLsite storefront for a series, or canonical ASMR18 archive URL.
    val queryValue: String = name,
    // ASMR.one's query name can differ from its Japanese label.
    val japaneseTagName: String = "",
) {
    val key: String get() = "${source.name}:${kind.name}:$id"
}

/** A single source's browse filters, with multiple tags and one value per other kind. */
data class BrowseFilters(val values: List<FacetValue> = emptyList()) {
    init {
        require(values.map { it.source }.distinct().size <= 1) { "不能混合不同音源的筛选条件" }
        require(values.distinctBy { it.key }.size == values.size) { "筛选条件不能重复" }
        val singleSelectionKinds = values.map { it.kind }.filterNot { it == FacetKind.TAG }
        require(singleSelectionKinds.distinct().size == singleSelectionKinds.size) {
            "声优、社团和系列各只能选择一个"
        }
    }
    val isEmpty: Boolean get() = values.isEmpty()

    /** Replace the selection for this facet kind with a single value. */
    fun with(value: FacetValue): BrowseFilters = BrowseFilters(values.filterNot { it.kind == value.kind } + value)

    /** Remove the selected value using its stable source, kind and ID. */
    fun without(value: FacetValue): BrowseFilters = BrowseFilters(values.filterNot { it.key == value.key })
}

@Serializable
data class WorkRef(val source: SourceId, val id: String, val pageUrl: String = "") {
    val key: String get() = "${source.name}:$id"
}

@Serializable
data class LanguageEdition(
    val ref: WorkRef,
    val lang: String = "",
    val label: String,
    val workNumber: String = "",
    val title: String = "",
    val isOriginal: Boolean = false,
)

data class WorkLanguageInfo(
    val originalWorkNumber: String = "",
    val languageEditions: List<LanguageEdition> = emptyList(),
)

@Serializable
data class WorkSummary(
    val ref: WorkRef,
    val title: String,
    val workNumber: String = "",
    val coverUrl: String = "",
    val circle: String = "",
    val actors: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val rating: ContentRating = ContentRating.UNKNOWN,
    val facets: List<FacetValue> = emptyList(),
    val releaseDate: String = "",
    val originalWorkNumber: String = "",
    val languageEditions: List<LanguageEdition> = emptyList(),
) {
    /** The series identified by the source's catalog or by DLsite. */
    val series: FacetValue? get() = facets.firstOrNull { it.kind == FacetKind.SERIES }

    /** Canonical work-group root (original DLsite work number when linked, or this edition's own work number). */
    val canonicalWorkNumber: String
        get() = AsmrOneParser.canonicalWorkNumber(originalWorkNumber)
            .ifBlank { AsmrOneParser.canonicalWorkNumber(workNumber) }
}

@Serializable
data class Chapter(val title: String, val startMs: Long)

@Serializable
data class Subtitle(val url: String, val format: String)

@Serializable
data class AudioTrack(
    val id: String,
    val title: String,
    val url: String,
    val directory: List<String> = emptyList(),
    val durationMs: Long = 0,
    val isHls: Boolean = false,
    val chapters: List<Chapter> = emptyList(),
    val subtitle: Subtitle? = null,
    // Virtual tracks use an absolute start. A zero duration lets the last clip play to the stream end.
    val clipStartMs: Long? = null,
    val sourceTrackId: String? = null,
    val sourceTrackTitle: String? = null,
)

/** An ordered part of the current edition's original DLsite introduction. */
sealed interface IntroductionBlock {
    /** Section title as published by the creator. */
    data class Heading(val text: String) : IntroductionBlock

    /** Plain text with the original line breaks. */
    data class Paragraph(val text: String) : IntroductionBlock

    /** Inline illustration with the original img URL as a fallback for WebP. */
    data class Image(val url: String, val alt: String = "", val fallbackUrl: String? = null) : IntroductionBlock
}

@Serializable
data class WorkDetail(
    val summary: WorkSummary,
    val tracks: List<AudioTrack>,
    // Reuse a page already read for tracks without persisting its copy.
    @Transient val introduction: List<IntroductionBlock> = emptyList(),
) {
    // Each immediate directory is an explicit version/queue boundary.
    fun queueFor(track: AudioTrack): List<AudioTrack> = tracks.filter { it.directory == track.directory }
}

/** The archive order and unresolved work numbers needed to finish a partial series page. */
data class SeriesMemberRetry(val workNumbers: List<String>, val failedWorkNumbers: List<String>)

/** Unverified archive rows and the filters requiring a detail lookup. */
data class FilterMemberRetry(
    val workKeys: List<String>,
    val failedWorks: List<WorkSummary>,
    val remaining: List<FacetValue>,
)

data class CatalogPage(
    val works: List<WorkSummary>,
    val page: Int,
    val hasMore: Boolean,
    val seriesRetry: SeriesMemberRetry? = null,
    val filterRetry: FilterMemberRetry? = null,
)

interface SourceClient {
    val source: SourceId
    /** A null order keeps the source's native catalog order. */
    suspend fun browse(page: Int = 1, category: String = "allages", order: ReleaseOrder? = null): CatalogPage
    suspend fun search(keyword: String, page: Int = 1, order: ReleaseOrder? = null): CatalogPage
    suspend fun detail(ref: WorkRef): WorkDetail
    suspend fun filteredBrowse(
        page: Int = 1, category: String = "allages", filters: BrowseFilters = BrowseFilters(), order: ReleaseOrder? = null,
    ): CatalogPage {
        require(filters.isEmpty) { "此音源尚未接入远端筛选" }
        return browse(page, category, order)
    }

    /** Lists a followed circle or actor's works by newest addition to this source. */
    suspend fun followedWorks(facet: FacetValue, page: Int = 1): CatalogPage =
        throw SourceException("此音源不支持关注更新")

    /** Rechecks unresolved members using the same filters that produced the page. */
    suspend fun retrySeriesMembers(previous: CatalogPage, filters: BrowseFilters): CatalogPage {
        require(previous.seriesRetry == null) { "此音源不支持重试系列成员" }
        return previous
    }

    /** Rechecks only the works left unverified by a combined filter. */
    suspend fun retryFilterMembers(previous: CatalogPage): CatalogPage {
        require(previous.filterRetry == null) { "此音源不支持重试组合筛选" }
        return previous
    }

    /** Resolves the series when a catalog row lacks its official identifier. */
    suspend fun lookupSeries(work: WorkSummary): FacetValue? = work.series

    /** Resolves linked language editions when a catalog or detail page lacks upstream edition metadata. */
    suspend fun lookupLanguageEditions(work: WorkSummary): WorkLanguageInfo? =
        if (work.originalWorkNumber.isNotEmpty() || work.languageEditions.isNotEmpty()) {
            WorkLanguageInfo(work.originalWorkNumber, work.languageEditions)
        } else null

    suspend fun facetOptions(kind: FacetKind): List<FacetValue> = emptyList()
}

@Serializable
data class PlaybackSnapshot(
    val work: WorkSummary,
    val tracks: List<AudioTrack>,
    val index: Int,
    val positionMs: Long,
    val speed: Float = 1f,
)
