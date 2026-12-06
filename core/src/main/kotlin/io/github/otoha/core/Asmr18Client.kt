package io.github.otoha.core

import java.io.IOException
import java.net.URLEncoder
import java.util.logging.Level
import java.util.logging.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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
        if (filters.values.size > 1) {
            val url = Asmr18Parser.tagIntersectionUrl(filters.values, page)
            return Asmr18Parser.parseTagIntersection(page, request(url, source), url)
        }
        val facet = filters.values.single()
        val url = Asmr18Parser.facetArchiveUrl(facet, page)
        // Taxonomy archives can mix age categories. Preserve every work's source category;
        // the app's rating policy filters display independently of archive pagination.
        return Asmr18Parser.parseFacetCatalog(facet, page, request(url, source))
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
