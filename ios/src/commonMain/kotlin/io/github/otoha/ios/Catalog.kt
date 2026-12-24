package io.github.otoha.ios

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Serializable
internal enum class Source(val label: String) { ASMR_ONE("ASMR.one"), ASMR18("ASMR18") }

@Serializable
internal enum class FacetKind { TAG, ACTOR, CIRCLE, SERIES }

@Serializable
internal data class Facet(
    val source: Source,
    val kind: FacetKind,
    val name: String,
    val id: String,
    val queryValue: String = if (source == Source.ASMR18) id else name,
    val japaneseTagName: String = "",
) {
    val key: String get() = "${source.name}:${kind.name}:$id"
}

/** Persist work metadata only. Refresh playback URLs on open. */
@Serializable
internal data class Work(
    val id: String,
    val title: String,
    val circle: String,
    val coverUrl: String?,
    val voices: List<String>,
    val tags: List<String>,
    val source: Source = Source.ASMR_ONE,
    val restricted: Boolean = false,
    val releaseDate: String = "",
    val facets: List<Facet> = emptyList(),
    val workNumber: String = numberForId(id),
    val illustrators: List<String> = emptyList(),
    val scenarioWriters: List<String> = emptyList(),
    val musicians: List<String> = emptyList(),
) {
    val key: String get() = "${source.name}:$id"
}

internal data class BrowseRequest(
    val source: Source = Source.ASMR_ONE,
    val query: String = "",
    val page: Int = 1,
    val facets: List<Facet> = emptyList(),
    val showRestricted: Boolean = false,
    val ascending: Boolean? = null,
    val category: String = "",
)

internal data class CatalogPage(
    val works: List<Work>,
    val hasMore: Boolean,
    val totalPages: Int? = null,
    val hiddenCount: Int = 0,
    val retry: MemberRetry? = null,
) {
    val failedCount: Int get() = retry?.failed?.size ?: 0
}

/** Keep the source order when only a subset of the page needs retrying. */
internal data class MemberRetry(
    val request: BrowseRequest,
    val order: List<String>,
    val failed: List<String> = order,
    val cards: Map<String, Work> = emptyMap(),
)

internal data class WorkDetail(
    val work: Work,
    val tracks: List<Track>,
    val editions: List<Work> = emptyList(),
    val productHtml: String? = null,
    val metadataWarning: String? = null,
)

internal data class Chapter(val title: String, val startMs: Long)

internal data class Track(
    val id: String,
    val title: String,
    val url: String,
    val directory: List<String>,
    val durationMs: Long,
    val subtitleUrl: String?,
    val startMs: Long = 0L,
    val isHls: Boolean = false,
    val chapters: List<Chapter> = emptyList(),
)

internal class CatalogException(
    message: String,
    cause: Throwable? = null,
    val status: Int? = null,
    val challenge: Boolean = false,
) : Exception(message, cause)

/** Source-specific browsing, validation and partial retry for public metadata. */
internal class Catalog(
    private val dispatcher: CoroutineDispatcher,
    private val fetch: suspend (url: String) -> String,
) {
    constructor(fetch: suspend (url: String) -> String) : this(Dispatchers.Default, fetch)

    companion object {
        val DEFAULT_MIRRORS = listOf(
            "https://api.asmr.one",
            "https://api.asmr-200.com",
            "https://api.asmr-100.com",
            "https://api.asmr-300.com",
        )
        private const val MEMBER_CONCURRENCY = 4
    }

    private val products = CatalogProducts(fetch)
    private val one = AsmrOneCatalog(fetch, products)
    private val eighteen = Asmr18Catalog(fetch, products, one)
    var mirror: String
        get() = one.mirror
        set(value) { one.mirror = normalizeMirror(value) }

    suspend fun requestText(url: String): String = fetch(url)

    suspend fun browse(query: String = "", page: Int = 1): CatalogPage {
        val result = browse(BrowseRequest(query = query, page = page))
        return CatalogPage(result.works, result.hasMore)
    }

    suspend fun browse(request: BrowseRequest): CatalogPage = withContext(dispatcher) {
        require(request.page > 0) { "页码必须大于 0" }
        require(request.facets.all { it.source == request.source }) { "筛选条件不属于当前音源" }
        val page = when (request.source) {
            Source.ASMR_ONE -> one.browse(request)
            Source.ASMR18 -> eighteen.browse(request)
        }
        resolveMembers(page)
    }

    suspend fun retryFailed(page: CatalogPage): CatalogPage = withContext(dispatcher) { resolveMembers(page) }

    suspend fun facets(source: Source, kind: FacetKind): List<Facet> = withContext(dispatcher) {
        when (source) {
            Source.ASMR_ONE -> one.facets(kind)
            Source.ASMR18 -> eighteen.facets(kind)
        }
    }

    suspend fun metadata(work: Work): Work = withContext(dispatcher) { products.metadata(work) }

    suspend fun relatedEditions(work: Work): List<Work> = withContext(dispatcher) {
        if (work.source == Source.ASMR18) eighteen.relatedEditions(work) else emptyList()
    }

    suspend fun series(work: Work): Facet? = withContext(dispatcher) {
        work.facets.firstOrNull { it.kind == FacetKind.SERIES } ?: when (work.source) {
            Source.ASMR_ONE -> one.series(work)
            Source.ASMR18 -> eighteen.series(work)
        }
    }

    suspend fun followedWorks(
        facet: Facet,
        page: Int = 1,
        showRestricted: Boolean = false,
    ): CatalogPage = withContext(dispatcher) {
        require(page > 0) { "页码必须大于 0" }
        require(facet.kind == FacetKind.CIRCLE || facet.kind == FacetKind.ACTOR) { "只能关注社团或声优" }
        when (facet.source) {
            Source.ASMR_ONE -> one.followedWorks(facet, page, showRestricted)
            Source.ASMR18 -> eighteen.browse(
                BrowseRequest(facet.source, page = page, facets = listOf(facet), showRestricted = showRestricted),
            )
        }
    }

    suspend fun detail(id: String): WorkDetail = withContext(dispatcher) { one.detail(id, showRestricted = false) }

    suspend fun detail(work: Work, showRestricted: Boolean): WorkDetail = withContext(dispatcher) {
        if (work.restricted && !showRestricted) throw CatalogException("此作品已由分级设置隐藏")
        when (work.source) {
            Source.ASMR_ONE -> one.detail(work.id, showRestricted)
            Source.ASMR18 -> eighteen.detail(work, showRestricted)
        }
    }

    suspend fun subtitles(url: String): List<Cue> {
        val address = httpsUrl(url) ?: throw CatalogException("字幕地址无效")
        return parseCues(fetch(address))
    }

    private suspend fun resolveMembers(page: CatalogPage): CatalogPage {
        val pending = page.retry ?: return page
        val permits = Semaphore(MEMBER_CONCURRENCY)
        val results = coroutineScope {
            pending.failed.map { id -> async { permits.withPermit { lookupMember(pending, id) } } }.awaitAll()
        }
        val matches = page.works.associateByTo(mutableMapOf()) {
            if (it.source == Source.ASMR_ONE) it.workNumber else it.id
        }
        var hidden = page.hiddenCount
        val failed = mutableListOf<String>()
        for ((index, result) in results.withIndex()) {
            val id = pending.failed[index]
            if (result.isFailure) {
                failed += id
                continue
            }
            val work = result.getOrNull() ?: continue
            if (work.restricted && !pending.request.showRestricted) hidden++ else matches[id] = work
        }
        return page.copy(
            works = pending.order.mapNotNull(matches::get),
            hiddenCount = hidden,
            retry = if (failed.isEmpty()) null else pending.copy(failed = failed),
        )
    }

    private suspend fun lookupMember(pending: MemberRetry, id: String): Result<Work?> = try {
        val member = when (pending.request.source) {
            Source.ASMR_ONE -> one.seriesMember(id, pending.request)
            Source.ASMR18 -> eighteen.verify(pending.cards.getValue(id), pending.request)
        }
        Result.success(member)
    } catch (error: CatalogException) {
        when {
            error.challenge || error.status == 401 || error.status == 403 -> throw error
            error.status == 404 || error.status == 410 -> Result.success(null)
            else -> Result.failure(error)
        }
    }
}
