package io.github.otoha.core

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicReference
import java.util.logging.Level
import java.util.logging.Logger
import kotlin.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Direct, on-demand public API access; mirror behavior follows Otoha (GPL-3.0). */
class AsmrOneClient internal constructor(
    private val mirrors: List<String>,
    private val request: suspend (String, SourceId) -> String,
    private val requestTimeoutMs: Long,
    private val mirrorTimeoutMs: Long,
    private val requestTrackPage: suspend (String) -> String = SourceHttp()::getDlsiteTrackPage,
    private val seriesHttp: SourceHttp = SourceHttp(),
    private val requestSeriesPage: suspend (FacetValue, Int, ReleaseOrder) -> DlsiteSeriesPage = seriesHttp::getDlsiteSeriesPage,
) : SourceClient {
    constructor(
        http: SourceHttp = SourceHttp(),
        mirrors: List<String> = DEFAULT_MIRRORS,
        request: suspend (String, SourceId) -> String = http::get,
    ) : this(
        mirrors, request, requestTimeoutMs = 20_000, mirrorTimeoutMs = 5_000,
        requestTrackPage = http::getDlsiteTrackPage,
        seriesHttp = http,
    )

    override val source = SourceId.ASMR_ONE
    private val lastSuccessfulMirror = AtomicReference<String?>()

    init { require(mirrors.isNotEmpty()) { "至少需要一个 ASMR.one 镜像" } }

    override suspend fun browse(page: Int, category: String, order: ReleaseOrder?): CatalogPage {
        require(page > 0) { "页码必须大于 0" }
        // General-only filtering is also enforced locally by the app: the API parameter is not trusted as an age guarantee.
        val path = "/api/works?${catalogQuery(page, order)}"
        return withinRequestTimeout { acrossMirrors(path) { AsmrOneParser.catalog(it, page, CATALOG_PAGE_SIZE) } }
    }

    override suspend fun filteredBrowse(
        page: Int, category: String, filters: BrowseFilters, order: ReleaseOrder?,
    ): CatalogPage {
        if (filters.isEmpty) return browse(page, category, order)
        val series = filters.values.firstOrNull { it.kind == FacetKind.SERIES }
            ?: return search(filterKeyword(filters), page, order)
        require(page > 0 && series.source == source) { "无效的 ASMR.one 系列筛选" }
        val selection = requestSeriesPage(series, page, order ?: ReleaseOrder.DESCENDING)
        val pending = SeriesMemberRetry(selection.workNumbers, selection.workNumbers)
        return retrySeriesMembers(CatalogPage(emptyList(), page, selection.hasMore, pending), filters)
    }

    override suspend fun followedWorks(facet: FacetValue, page: Int): CatalogPage {
        require(facet.source == source) { "关注对象不属于 ASMR.one" }
        require(page > 0) { "页码必须大于 0" }
        val archive = when (facet.kind) {
            FacetKind.CIRCLE -> {
                val id = facet.id.toLongOrNull()?.takeIf { it > 0 }
                    ?: throw SourceException("无效的 ASMR.one 社团标识")
                "circles/$id"
            }
            FacetKind.ACTOR -> {
                if (!archiveIdSegment.matches(facet.id)) throw SourceException("无效的 ASMR.one 声优标识")
                "vas/${facet.id}"
            }
            FacetKind.TAG, FacetKind.SERIES -> throw IllegalArgumentException("只能关注社团或声优")
        }
        // Creation time tracks additions to ASMR.one, including older releases uploaded today.
        val path = "/api/$archive/works?order=create_date&sort=desc&page=$page" +
            "&pageSize=$CATALOG_PAGE_SIZE&includeTranslationWorks=true"
        val catalog = withinRequestTimeout {
            acrossMirrors(path) { AsmrOneParser.catalog(it, page, CATALOG_PAGE_SIZE) }
        }
        return catalog.copy(works = catalog.works.filter { work -> work.facets.any { it.key == facet.key } })
    }

    override suspend fun retrySeriesMembers(previous: CatalogPage, filters: BrowseFilters): CatalogPage {
        val pending = previous.seriesRetry ?: return previous
        val series = filters.values.single { it.kind == FacetKind.SERIES }
        val otherFacetKeys = filters.values.filterNot { it.kind == FacetKind.SERIES }.map { it.key }
        val permits = Semaphore(SERIES_MEMBER_CONCURRENCY)
        val results = coroutineScope {
            pending.failedWorkNumbers.map { number ->
                async { permits.withPermit { number to seriesMember(number, series) } }
            }.awaitAll()
        }
        val works = previous.works.associateByTo(mutableMapOf()) { it.workNumber }
        val failed = mutableListOf<String>()
        for ((number, result) in results) {
            if (result.isFailure) {
                failed += number
                continue
            }
            val work = result.getOrNull() ?: continue
            if (otherFacetKeys.all { key -> work.facets.any { it.key == key } }) works[number] = work
        }
        return previous.copy(
            works = pending.workNumbers.mapNotNull(works::get),
            seriesRetry = if (failed.isEmpty()) null else pending.copy(failedWorkNumbers = failed),
        )
    }

    private suspend fun seriesMember(workNumber: String, series: FacetValue): Result<WorkSummary?> = try {
        val work = withinRequestTimeout {
            acrossMirrors("/api/workInfo/$workNumber") { AsmrOneParser.work(it) }
        }
        if (work.workNumber != workNumber) throw SourceException("ASMR.one 系列成员编号与请求的 $workNumber 不符")
        Result.success(work.copy(facets = work.facets.filterNot { it.kind == FacetKind.SERIES } + series))
    } catch (error: IOException) {
        if (error is SourceException && !error.challenge && (error.status == 404 || error.status == 410)) {
            Result.success(null)
        } else {
            Result.failure(error)
        }
    }

    override suspend fun search(keyword: String, page: Int, order: ReleaseOrder?): CatalogPage {
        require(page > 0) { "页码必须大于 0" }
        val query = keyword.trim()
        require(query.isNotEmpty() && query != "." && query != "..") { "请输入有效的搜索关键词" }
        // Encode once as a single path segment. The charset-name overload is available on Android 26.
        val encoded = URLEncoder.encode(query, "UTF-8").replace("+", "%20")
        val path = "/api/search/$encoded?${catalogQuery(page, order)}&includeTranslationWorks=true"
        return withinRequestTimeout { acrossMirrors(path) { AsmrOneParser.catalog(it, page, CATALOG_PAGE_SIZE) } }
    }

    override suspend fun lookupSeries(work: WorkSummary): FacetValue? {
        require(work.ref.source == source) { "作品不属于 ASMR.one" }
        return work.series ?: seriesHttp.getDlsiteSeries(work)
    }

    override suspend fun facetOptions(kind: FacetKind): List<FacetValue> {
        val endpoint = when (kind) {
            FacetKind.TAG -> "tags"
            FacetKind.ACTOR -> "vas"
            FacetKind.CIRCLE -> "circles"
            FacetKind.SERIES -> return emptyList()
        }
        // The trailing slash is required by the public ASMR.one deployment.
        return withinRequestTimeout { acrossMirrors("/api/$endpoint/") { AsmrOneParser.options(kind, it) } }
    }

    override suspend fun detail(ref: WorkRef): WorkDetail {
        require(ref.source == source) { "作品不属于 ASMR.one" }
        val id = ref.id.trim().let { AsmrOneParser.canonicalWorkNumber(it).ifBlank { it } }
        require(id.toIntOrNull()?.let { it > 0 } == true || AsmrOneParser.canonicalWorkNumber(id).isNotBlank()) { "无效作品编号" }
        val detail = withinRequestTimeout {
            val summary = acrossMirrors("/api/workInfo/$id") { AsmrOneParser.work(it, id) }
            val numericId = summary.ref.id.toIntOrNull()?.takeIf { it > 0 }
                ?: summary.workNumber.drop(2).toIntOrNull()?.takeIf { it > 0 }
                ?: throw SourceException("ASMR.one 作品缺少曲目查询标识")
            val tracks = acrossMirrors("/api/tracks/$numericId") { AsmrOneParser.tracks(it, summary.ref) }
            WorkDetail(summary, tracks)
        }
        return fillAsmrOneTrackTitles(detail, requestTrackPage)
    }

    /** Looks up optional timings within ASMR18's remaining wait. */
    internal suspend fun candidateTrackListsByWorkNumber(
        workNumber: String,
        timeout: Duration = TRACK_LOOKUP_TIMEOUT,
    ): List<CandidateTrackList> {
        val canonical = AsmrOneParser.canonicalWorkNumber(workNumber)
        if (!canonical.startsWith("RJ")) return emptyList()
        val numericId = canonical.drop(2).toIntOrNull()?.takeIf { it > 0 } ?: return emptyList()
        return try {
            val tracks = withTimeoutOrNull(timeout) {
                acrossMirrors("/api/tracks/$numericId", perMirrorTimeoutMs = FALLBACK_MIRROR_TIMEOUT_MS) {
                    AsmrOneParser.tracks(it, WorkRef(source, numericId.toString()))
                }
            }
            if (tracks == null) {
                logger.log(Level.WARNING, "ASMR.one timing lookup timed out for {0}", canonical)
                return emptyList()
            }
            withContext(Dispatchers.Default) { candidateTrackListsFromAsmrOneTracks(tracks) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: IOException) {
            logger.log(Level.WARNING, "ASMR.one timing lookup failed for {0}: {1}",
                arrayOf(canonical, error.javaClass.simpleName))
            emptyList()
        } catch (error: RuntimeException) {
            logger.log(Level.WARNING, "ASMR.one timings could not be parsed for {0}: {1}",
                arrayOf(canonical, error.javaClass.simpleName))
            emptyList()
        }
    }

    private suspend fun <T : Any> withinRequestTimeout(block: suspend () -> T): T {
        val outcome = withTimeoutOrNull(requestTimeoutMs) {
            try {
                Result.success(block())
            } catch (error: IOException) {
                // Keep the original network cause across the timeout coroutine boundary.
                Result.failure(error)
            }
        } ?: throw SourceException("ASMR.one 请求超时，请重试").apply { initCause(SocketTimeoutException()) }
        return outcome.getOrThrow()
    }

    private suspend fun <T> acrossMirrors(
        path: String,
        perMirrorTimeoutMs: Long = mirrorTimeoutMs,
        parse: (String) -> T,
    ): T {
        val preferred = lastSuccessfulMirror.get()
        val ordered = if (preferred == null) mirrors else listOf(preferred) + mirrors.filterNot { it == preferred }
        var lastError: IOException? = null
        for (mirror in ordered) {
            try {
                val url = mirror.trimEnd('/') + path
                val body = if (ordered.size == 1) request(url, source) else
                    withTimeoutOrNull(perMirrorTimeoutMs) { request(url, source) }
                        ?: throw SocketTimeoutException("ASMR.one 镜像响应超时")
                val result = withContext(Dispatchers.Default) { parse(body) }
                currentCoroutineContext().ensureActive()
                lastSuccessfulMirror.set(mirror)
                return result
            } catch (e: CancellationException) {
                throw e
            } catch (e: SourceException) {
                if (e.status in setOf(400, 404, 410)) throw e
                lastError = e
            } catch (e: IOException) {
                lastError = e
            }
        }
        throw IOException("ASMR.one 所有镜像暂时不可用：${lastError?.message}", lastError)
    }

    companion object {
        private fun catalogQuery(page: Int, order: ReleaseOrder?): String {
            val direction = when (order) {
                ReleaseOrder.ASCENDING -> "asc"
                ReleaseOrder.DESCENDING, null -> "desc"
            }
            return "order=release&sort=$direction&page=$page&pageSize=$CATALOG_PAGE_SIZE"
        }

        /** Page size shared by ASMR.one, favorites and recent works. */
        const val CATALOG_PAGE_SIZE = 30
        private val archiveIdSegment = Regex("[A-Za-z0-9_-]+")
        private const val SERIES_MEMBER_CONCURRENCY = 4
        private val logger: Logger = Logger.getLogger(AsmrOneClient::class.java.name)
        // Leave time for another mirror and the playlist length check.
        private const val FALLBACK_MIRROR_TIMEOUT_MS = 1_500L
        val DEFAULT_MIRRORS = listOf("https://api.asmr-200.com", "https://api.asmr.one", "https://api.asmr-100.com", "https://api.asmr-300.com")

        internal fun filterKeyword(filters: BrowseFilters): String {
            require(filters.values.all { it.source == SourceId.ASMR_ONE }) { "筛选条件不属于 ASMR.one" }
            val keyword = filters.values.sortedWith(compareBy<FacetValue> { it.kind }.thenBy { it.id })
                .joinToString(" ") { value ->
                    val original = value.queryValue.trim()
                    require(value.id.isNotBlank() && original.isNotEmpty()) { "筛选条件缺少名称或标识" }
                    require(value.queryValue.none { it == '$' || it.isISOControl() || it == '\u2028' || it == '\u2029' }) {
                        "筛选名称包含不支持的字符，请选择其他项"
                    }
                    val token = when (value.kind) {
                        FacetKind.TAG -> "tag"
                        FacetKind.ACTOR -> "va"
                        FacetKind.CIRCLE -> "circle"
                        FacetKind.SERIES -> throw IllegalArgumentException("系列需要按 DLsite 合集查询")
                    }
                    buildString { append('$'); append(token); append(':'); append(original); append('$') }
                }
            require(keyword.length <= 500) { "筛选条件过长，请选择名称较短的选项" }
            return keyword
        }
    }
}
