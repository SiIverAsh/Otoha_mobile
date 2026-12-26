package io.github.otoha.core

import java.io.IOException
import java.net.URLEncoder
import java.util.logging.Level
import java.util.logging.Logger
import kotlin.time.Duration
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val FILTER_MEMBER_CONCURRENCY = 4

/** Public-page adapter; adapted from SiIverAsh/Otoha internal/asmr18 (GPL-3.0). */
class Asmr18Client(
    private val http: SourceHttp = SourceHttp(),
    private val request: suspend (String, SourceId) -> String = http::get,
    private val fallbackAsmrOne: () -> AsmrOneClient? = { null },
) : SourceClient {
    override val source = SourceId.ASMR18

    override suspend fun browse(page: Int, category: String, order: ReleaseOrder?): CatalogPage {
        require(order == null) { UNSUPPORTED_RELEASE_ORDER }
        require(page >= 1) { "页码必须大于 0" }
        require(category in Asmr18Parser.categories) { "未知 ASMR18 分类" }
        val url = "${Asmr18Parser.baseUrl}/$category/" + if (page == 1) "" else "page/$page/"
        return Asmr18Parser.parseCatalog(category, page, request(url, source))
    }

    override suspend fun filteredBrowse(
        page: Int, category: String, filters: BrowseFilters, order: ReleaseOrder?,
    ): CatalogPage {
        if (filters.isEmpty) return browse(page, category, order)
        require(order == null) { UNSUPPORTED_RELEASE_ORDER }
        filters.values.forEach { Asmr18Parser.facetArchiveUrl(it) }
        val tags = filters.values.filter { it.kind == FacetKind.TAG }
        val series = filters.values.firstOrNull { it.kind == FacetKind.SERIES }
        val circle = filters.values.firstOrNull { it.kind == FacetKind.CIRCLE }
        val anchor = series ?: circle ?: if (tags.size < 2) {
            filters.values.maxBy { it.kind.ordinal }
        } else null
        val anchorFacets = if (anchor != null) listOf(anchor) else tags
        val catalog = if (anchor != null) {
            val url = Asmr18Parser.facetArchiveUrl(anchor, page)
            Asmr18Parser.parseFacetCatalog(anchor, page, request(url, source))
        } else {
            val url = Asmr18Parser.tagIntersectionUrl(tags, page)
            Asmr18Parser.parseTagIntersection(page, request(url, source), url)
        }
        val remaining = filters.values.filterNot { it in anchorFacets }
        if (remaining.isEmpty() || catalog.works.isEmpty()) return catalog
        val pending = FilterMemberRetry(catalog.works.map { it.ref.key }, catalog.works, remaining)
        return retryFilterMembers(catalog.copy(works = emptyList(), filterRetry = pending))
    }

    override suspend fun retryFilterMembers(previous: CatalogPage): CatalogPage {
        val pending = previous.filterRetry ?: return previous
        val permits = Semaphore(FILTER_MEMBER_CONCURRENCY)
        val results = coroutineScope {
            pending.failedWorks.map { work ->
                async { permits.withPermit { work to filterMember(work, pending.remaining) } }
            }.awaitAll()
        }
        val matches = previous.works.associateByTo(mutableMapOf()) { it.ref.key }
        val failed = mutableListOf<WorkSummary>()
        var invalidPage: SourceException? = null
        for ((work, result) in results) {
            val error = result.exceptionOrNull()
            if (error != null) {
                failed += work
                if (error is SourceException && error.status == null) invalidPage = error
                continue
            }
            val verified = result.getOrNull() ?: continue
            matches[work.ref.key] = verified
        }
        // Keep the parser diagnostic when no verified match can be shown.
        if (matches.isEmpty() && invalidPage != null) throw invalidPage
        return previous.copy(
            works = pending.workKeys.mapNotNull(matches::get),
            filterRetry = if (failed.isEmpty()) null else pending.copy(failedWorks = failed),
        )
    }

    private suspend fun filterMember(work: WorkSummary, remaining: List<FacetValue>): Result<WorkSummary?> {
        val url = Asmr18Parser.pageUrl(work.ref.pageUrl)
        val facets = try {
            Asmr18Parser.parseWorkFacets(url, request(url, source))
        } catch (error: IOException) {
            if (error is SourceException) {
                if (error.challenge) throw error
                if (error.status == 404 || error.status == 410) return Result.success(null)
                if (error.status == 401 || error.status == 403) throw error
            }
            return Result.failure(error)
        }
        if (!remaining.all { selected -> facets.any { it.key == selected.key } }) return Result.success(null)
        val merged = (work.facets + facets).distinctBy { it.key }
        val verified = work.copy(
            circle = work.circle.ifBlank { merged.firstOrNull { it.kind == FacetKind.CIRCLE }?.name.orEmpty() },
            actors = work.actors.ifEmpty { merged.filter { it.kind == FacetKind.ACTOR }.map { it.name } },
            tags = work.tags.ifEmpty { merged.filter { it.kind == FacetKind.TAG }.map { it.name } },
            facets = merged,
        )
        return Result.success(verified)
    }

    override suspend fun followedWorks(facet: FacetValue, page: Int): CatalogPage {
        require(facet.kind == FacetKind.CIRCLE || facet.kind == FacetKind.ACTOR) { "只能关注社团或声优" }
        val url = try {
            Asmr18Parser.facetArchiveUrl(facet, page)
        } catch (error: IllegalArgumentException) {
            throw SourceException("ASMR18 关注目录链接或页码无效").apply { initCause(error) }
        }
        return Asmr18Parser.parseFollowedWorks(page, request(url, source), url)
    }

    override suspend fun search(keyword: String, page: Int, order: ReleaseOrder?): CatalogPage {
        require(order == null) { UNSUPPORTED_RELEASE_ORDER }
        require(page >= 1) { "页码必须大于 0" }
        val query = keyword.trim()
        require(query.isNotEmpty()) { "请输入有效的搜索关键词" }
        val path = if (page == 1) "/" else "/page/$page/"
        val url = "${Asmr18Parser.baseUrl}$path?s=${URLEncoder.encode(query, "UTF-8")}"
        return Asmr18Parser.parseSearch(page, request(url, source), url)
    }

    override suspend fun facetOptions(kind: FacetKind): List<FacetValue> {
        val url = Asmr18Parser.facetIndexUrl(kind)
        return Asmr18Parser.parseFacetOptions(kind, request(url, source))
    }

    override suspend fun lookupLanguageEditions(work: WorkSummary): WorkLanguageInfo? {
        require(work.ref.source == source) { "作品音源不匹配" }
        if (work.languageEditions.size >= 2) {
            return WorkLanguageInfo(work.originalWorkNumber, work.languageEditions)
        }
        return http.getAsmr18LanguageEditions(work) { url -> request(url, source) }
    }

    override suspend fun detail(ref: WorkRef): WorkDetail {
        require(ref.source == source) { "作品音源不匹配" }
        val url = Asmr18Parser.pageUrl(ref.pageUrl.ifBlank { "${Asmr18Parser.baseUrl}/${ref.id}/" })
        val html = request(url, source)
        val detail = try {
            Asmr18Parser.parseWork(url, html)
        } catch (error: SourceException) {
            // Newer works carry no statically parseable source on the main
            // page; the standalone embed player still does.
            val embed = if (error.noPlayableSource) Asmr18Parser.embedUrl(html) else null
            if (embed == null) {
                if (!error.noPlayableSource) throw error
                throw SourceException(
                    "${error.message}（未找到 post id，${Asmr18Parser.diagnoseNoSource(html, null)}）",
                    noPlayableSource = true)
            }
            val embedHtml = request(embed, source)
            try {
                Asmr18Parser.parseWork(url, html, embedHtml)
            } catch (fallbackError: SourceException) {
                if (!fallbackError.noPlayableSource) throw fallbackError
                throw SourceException(
                    "${fallbackError.message}（${Asmr18Parser.diagnoseNoSource(html, embedHtml)}）",
                    noPlayableSource = true)
            }
        }
        val candidates = detail.tracks.filter { it.clipStartMs == null }
        if (candidates.isEmpty()) return detail

        // Time each request against one deadline so a slow version
        // cannot discard the date or other versions' verified chapters.
        val started = TimeSource.Monotonic.markNow()
        fun remainingTime(): Duration = TRACK_LOOKUP_TIMEOUT - started.elapsedNow()

        val work = detail.summary
        val workPage = loadDlsiteWorkPage(work.workNumber, remainingTime()) { number ->
            http.getDlsiteTrackPage(number, work.rating)
        }
        val publishedDetail = if (workPage == null) detail else {
            detail.copy(
                summary = work.copy(releaseDate = workPage.releaseDate.ifBlank { work.releaseDate }),
                introduction = workPage.introduction,
            )
        }
        val untimedLists = workPage?.untimedTrackLists.orEmpty()
        var japanesePageLoaded = false
        suspend fun loadJapaneseEditionCandidates(): List<CandidateTrackList> {
            if (japanesePageLoaded) return emptyList()
            japanesePageLoaded = true
            val jpNumber = workPage?.japaneseEditionWorkNumber.orEmpty()
            if (jpNumber.isBlank()) return emptyList()
            val jpPage = loadDlsiteWorkPage(jpNumber, remainingTime()) { number ->
                http.getDlsiteTrackPage(number, work.rating)
            } ?: return emptyList()
            return localizeCandidateTrackLists(jpPage.candidateTrackLists, untimedLists)
        }

        var asmrOneLoaded = false
        suspend fun loadAsmrOneCandidates(): List<CandidateTrackList> {
            if (asmrOneLoaded || remainingTime() <= Duration.ZERO) return emptyList()
            asmrOneLoaded = true
            val asmrOne = fallbackAsmrOne() ?: return emptyList()
            return localizeCandidateTrackLists(
                asmrOne.candidateTrackListsByWorkNumber(work.workNumber, remainingTime()),
                untimedLists,
            )
        }

        var activeCandidates = workPage?.candidateTrackLists.orEmpty()
        if (activeCandidates.isEmpty()) activeCandidates = loadJapaneseEditionCandidates()
        if (activeCandidates.isEmpty()) activeCandidates = loadAsmrOneCandidates()
        if (activeCandidates.isEmpty()) return publishedDetail

        val playlists = coroutineScope {
            candidates.map { track ->
                async { track.id to loadMediaPlaylist(track.url, work.workNumber, remainingTime()) }
            }.awaitAll().toMap()
        }
        if (playlists.values.all { it == null }) return publishedDetail

        val splitTracks = mutableMapOf<String, List<AudioTrack>>()
        suspend fun trySplitRemaining(candidatePool: List<CandidateTrackList>) {
            if (candidatePool.isEmpty()) return
            for (track in candidates) {
                if (splitTracks[track.id]?.any { it.clipStartMs != null } == true) continue
                val playlist = playlists[track.id] ?: continue
                val result = withContext(Dispatchers.Default) {
                    splitAsmr18FromCandidateTrackLists(track, candidatePool, playlist)
                }
                splitTracks[track.id] = result
            }
        }

        trySplitRemaining(activeCandidates)
        if (candidates.any { playlists[it.id] != null && splitTracks[it.id]?.all { c -> c.clipStartMs == null } != false }) {
            trySplitRemaining(loadJapaneseEditionCandidates())
        }
        if (candidates.any { playlists[it.id] != null && splitTracks[it.id]?.all { c -> c.clipStartMs == null } != false }) {
            trySplitRemaining(loadAsmrOneCandidates())
        }
        return publishedDetail.copy(tracks = detail.tracks.flatMap { splitTracks[it.id] ?: listOf(it) })
    }

    private suspend fun loadMediaPlaylist(url: String, workNumber: String, timeout: Duration): String? = try {
        val playlist = withTimeoutOrNull(timeout) {
            val initial = request(url, source)
            val variantUrl = resolveAsmr18VariantPlaylistUrl(url, initial)
            if (variantUrl != null) request(variantUrl, source) else initial
        }
        if (playlist == null) {
            logger.log(Level.WARNING, "ASMR18 playlist timing request timed out for {0}", workNumber)
        }
        playlist
    } catch (error: IOException) {
        logger.log(Level.WARNING, "ASMR18 playlist timing could not be loaded for {0}: {1}",
            arrayOf(workNumber, error.javaClass.simpleName))
        null
    }

    private companion object {
        const val UNSUPPORTED_RELEASE_ORDER = "ASMR18 在线列表仅支持站点默认排序"
        val logger: Logger = Logger.getLogger(Asmr18Client::class.java.name)
    }
}
