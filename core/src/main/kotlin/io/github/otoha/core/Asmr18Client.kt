package io.github.otoha.core

import java.io.IOException
import java.net.URLEncoder
import java.util.logging.Level
import java.util.logging.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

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
        if (remaining.isEmpty()) return catalog
        val permits = Semaphore(4)
        val works = coroutineScope {
            catalog.works.map { work ->
                async {
                    permits.withPermit {
                        val facets = try {
                            Asmr18Parser.parseWorkFacets(work.ref.pageUrl, request(work.ref.pageUrl, source))
                        } catch (error: SourceException) {
                            if (!error.challenge && (error.status == 404 || error.status == 410)) return@withPermit null
                            throw error
                        }
                        if (remaining.all { selected -> facets.any { it.key == selected.key } }) {
                            val merged = (work.facets + facets).distinctBy { it.key }
                            work.copy(
                                circle = work.circle.ifBlank { merged.firstOrNull { it.kind == FacetKind.CIRCLE }?.name.orEmpty() },
                                actors = work.actors.ifEmpty { merged.filter { it.kind == FacetKind.ACTOR }.map { it.name } },
                                tags = work.tags.ifEmpty { merged.filter { it.kind == FacetKind.TAG }.map { it.name } },
                                facets = merged,
                            )
                        } else null
                    }
                }
            }.awaitAll().filterNotNull()
        }
        return catalog.copy(works = works)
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
        val detail = Asmr18Parser.parseWork(url, request(url, source))
        val candidates = detail.tracks.filter { it.clipStartMs == null }
        if (candidates.isEmpty()) return detail

        val work = detail.summary
        val workPage = loadDlsiteWorkPage(work.workNumber) { number ->
            http.getDlsiteTrackPage(number, work.rating)
        }
        val detailWithReleaseDate = if (workPage == null || workPage.releaseDate.isBlank()) detail else {
            detail.copy(summary = work.copy(releaseDate = workPage.releaseDate))
        }
        val untimedLists = workPage?.untimedTrackLists.orEmpty()
        var japanesePageLoaded = false
        suspend fun loadJapaneseEditionCandidates(): List<CandidateTrackList> {
            if (japanesePageLoaded) return emptyList()
            japanesePageLoaded = true
            val jpNumber = workPage?.japaneseEditionWorkNumber.orEmpty()
            if (jpNumber.isBlank()) return emptyList()
            val jpPage = loadDlsiteWorkPage(jpNumber) { number ->
                http.getDlsiteTrackPage(number, work.rating)
            } ?: return emptyList()
            return localizeCandidateTrackLists(jpPage.candidateTrackLists, untimedLists)
        }

        var asmrOneLoaded = false
        suspend fun loadAsmrOneCandidates(): List<CandidateTrackList> {
            if (asmrOneLoaded) return emptyList()
            asmrOneLoaded = true
            val asmrOne = fallbackAsmrOne() ?: return emptyList()
            return localizeCandidateTrackLists(
                asmrOne.candidateTrackListsByWorkNumber(work.workNumber),
                untimedLists,
            )
        }

        var activeCandidates = workPage?.candidateTrackLists.orEmpty()
        if (activeCandidates.isEmpty()) activeCandidates = loadJapaneseEditionCandidates()
        if (activeCandidates.isEmpty()) activeCandidates = loadAsmrOneCandidates()
        if (activeCandidates.isEmpty()) return detailWithReleaseDate

        val playlists = coroutineScope {
            candidates.map { track ->
                async { track.id to loadMediaPlaylist(track.url, work.workNumber) }
            }.awaitAll().toMap()
        }
        if (playlists.values.all { it == null }) return detailWithReleaseDate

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
        return detailWithReleaseDate.copy(tracks = detail.tracks.flatMap { splitTracks[it.id] ?: listOf(it) })
    }

    private suspend fun loadMediaPlaylist(url: String, workNumber: String): String? = try {
        val playlist = withTimeoutOrNull(PLAYLIST_TIMEOUT_MS) {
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
        const val PLAYLIST_TIMEOUT_MS = 12_000L
        val logger: Logger = Logger.getLogger(Asmr18Client::class.java.name)
    }
}
