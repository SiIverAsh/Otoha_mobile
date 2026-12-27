package io.github.otoha.core

import java.net.URI
import java.net.URLEncoder
import java.util.Base64
import java.util.Locale
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

/** Static HTML/packer parsing ported from SiIverAsh/Otoha internal/asmr18 (GPL-3.0).
 * No JavaScript is evaluated. Supported CDN hosts are deliberately explicit.
 */
object Asmr18Parser {
    const val baseUrl = "https://asmr18.fans"
    private const val MAX_CHAPTER_START_MS = Long.MAX_VALUE / 1_000
    val categories = setOf("allages", "boys", "girls")
    private val workPath = Regex("^/(boys|girls|allages)/(rj(?:[0-9]{8}|[0-9]{6}))/$")
    private val numberedCdnHost = Regex("^cdn[0-9]+\\.cloudintech\\.net$")
    private val signedDirectory = Regex("^/s/[A-Za-z0-9_-]+/[0-9]+/(RJ(?:[0-9]{8}|[0-9]{6}))/")
    private val playlistFile = Regex("""[A-Za-z0-9_+().~-]+\.m3u8""")
    private val packed = Regex("\\}\\('(.*?)',(\\d+),(\\d+),'(.*?)'\\.split\\('\\|'\\),0,\\{\\}\\)\\)", RegexOption.DOT_MATCHES_ALL)
    private val word = Regex("\\b[0-9a-zA-Z]+\\b")
    private val mediaUrl = Regex("https?://[^\\s'\"\\\\<>]+\\.m3u8(?:\\?[^\\s'\"\\\\<>]*)?")

    fun pageUrl(raw: String): String {
        val uri = try { URI(raw.trim()) } catch (_: Exception) {
            throw IllegalArgumentException("请输入有效的 ASMR18 作品链接")
        }
        val path = uri.rawPath.orEmpty().lowercase(Locale.ROOT)
        require(uri.scheme == "https" && uri.host == "asmr18.fans" &&
            uri.rawUserInfo == null && uri.port == -1 && workPath.matches(path)) {
            "请输入 https://asmr18.fans/{allages,boys,girls}/rj…/ 作品链接"
        }
        return "$baseUrl$path"
    }

    fun ref(raw: String): WorkRef {
        val url = pageUrl(raw)
        return WorkRef(SourceId.ASMR18, URI(url).path.trim('/'), url)
    }

    private fun trustedCdn(uri: URI): Boolean =
        uri.scheme == "https" && uri.rawUserInfo == null && uri.port == -1 &&
            (numberedCdnHost.matches(uri.host.orEmpty()) ||
                (uri.host == "hls.asmr18.fans" && uri.rawPath.startsWith("/s/")))

    fun validMediaUrl(raw: String): Boolean = try {
        val uri = URI(raw)
        trustedCdn(uri) && uri.path.endsWith(".m3u8") &&
            (uri.rawPath.startsWith("/file/") || signedDirectory.containsMatchIn(uri.rawPath)) &&
            uri.path.split('/').none { it == ".." || it == "." }
    } catch (_: Exception) { false }

    private fun taxonomy(kind: FacetKind): String = when (kind) {
        FacetKind.TAG -> "genre"
        FacetKind.ACTOR -> "cv"
        FacetKind.CIRCLE -> "circle"
        FacetKind.SERIES -> "series"
    }

    fun facetIndexUrl(kind: FacetKind): String = "$baseUrl/${taxonomy(kind)}/"

    /** Keeps the original percent encoding; names are never converted into guessed slugs. */
    fun taxonomyUrl(raw: String, kind: FacetKind): String {
        val uri = try { URI(raw.trim()) } catch (_: Exception) {
            throw IllegalArgumentException("无效 ASMR18 筛选链接")
        }
        require(uri.scheme == "https" && uri.host == "asmr18.fans" && uri.rawUserInfo == null &&
            uri.port == -1 && uri.rawQuery == null && uri.rawFragment == null) { "无效 ASMR18 筛选链接" }
        val parts = uri.rawPath.orEmpty().split('/')
        require(parts.size == 4 && parts[0].isEmpty() && parts[1] == taxonomy(kind) && parts[3].isEmpty()) {
            "ASMR18 筛选链接分类不匹配"
        }
        val slug = parts[2]
        require(slug.isNotEmpty() && Regex("[A-Za-z0-9._~!$&'()*+,;=:@%\\-]+").matches(slug)) {
            "无效 ASMR18 筛选标识"
        }
        val decoded = uri.path.split('/').getOrNull(2).orEmpty()
        // Reject encoded delimiters, dot segments, control bytes and double escapes.
        require(decoded.isNotBlank() && decoded !in setOf(".", "..") &&
            decoded.none { it == '/' || it == '\\' || it == '%' || it.code < 32 || it.code == 127 } &&
            !slug.contains(Regex("%(?:2[fF]|5[cC])"))) { "无效 ASMR18 筛选路径" }
        return "$baseUrl/${taxonomy(kind)}/$slug/"
    }

    fun facetArchiveUrl(facet: FacetValue, page: Int = 1): String {
        require(page >= 1) { "页码必须大于 0" }
        require(facet.source == SourceId.ASMR18) { "筛选条件不属于 ASMR18" }
        val url = taxonomyUrl(facet.queryValue, facet.kind)
        require(facet.id == url) { "ASMR18 筛选标识与链接不一致" }
        return url + if (page == 1) "" else "page/$page/"
    }

    /** Builds the native AND query using validated archive slugs. */
    internal fun tagIntersectionUrl(tags: List<FacetValue>, page: Int): String {
        require(page >= 1) { "页码必须大于 0" }
        require(tags.size >= 2 && tags.all { it.kind == FacetKind.TAG }) { "ASMR18 仅支持组合多个标签" }
        val joined = tags.sortedBy { it.id }.joinToString("%2B") { tag ->
            val slug = URI(facetArchiveUrl(tag)).path.removePrefix("/genre/").removeSuffix("/")
            require(slug.none { it == '+' || it == ',' || it.isWhitespace() }) { "标签名称包含站点查询分隔符" }
            URLEncoder.encode(slug, "UTF-8")
        }
        val path = if (page == 1) "/" else "/page/$page/"
        return "$baseUrl$path?tag=$joined"
    }

    fun parseFacetOptions(kind: FacetKind, html: String): List<FacetValue> {
        rejectChallenge(html)
        val document = Jsoup.parse(html, facetIndexUrl(kind))
        val main = document.selectFirst("#main") ?: throw SourceException("ASMR18 筛选选项页结构已变化")
        val facets = linkedMapOf<String, FacetValue>()
        for (anchor in main.select("a[href]")) {
            val facet = facetValue(anchor, kind) ?: continue
            facets[facet.key] = facet
        }
        if (facets.isEmpty()) throw SourceException("ASMR18 未提供可识别的筛选选项，请稍后重试或从作品详情选择")
        return facets.values.toList()
    }

    private fun facetValue(anchor: Element, kind: FacetKind): FacetValue? {
        val url = runCatching { taxonomyUrl(anchor.absUrl("href"), kind) }.getOrNull() ?: return null
        val label = anchor.clone().apply {
            select("span").filter { Regex("\\(?[0-9,]+\\)?").matches(it.text().trim()) }.forEach { it.remove() }
        }.text().trim().replace(Regex("\\s*\\([0-9,]+\\)\\s*$"), "").trim()
        if (label.isBlank()) return null
        return FacetValue(SourceId.ASMR18, kind, url, label, url)
    }

    /** Reads the first valid series archive linked inside a work's metadata or catalog card. */
    internal fun seriesFrom(container: Element): FacetValue? =
        container.select("a[href*=/series/]").firstNotNullOfOrNull { facetValue(it, FacetKind.SERIES) }

    private fun postFacets(postTag: Element): List<FacetValue> =
        postTag.select("a[href]").flatMap { anchor ->
            FacetKind.entries.mapNotNull { kind -> facetValue(anchor, kind) }
        }.distinctBy { it.key }

    internal fun parseWorkFacets(raw: String, html: String): List<FacetValue> {
        val url = pageUrl(raw)
        rejectChallenge(html)
        val document = Jsoup.parse(html, url)
        if (document.selectFirst("h1")?.text().isNullOrBlank()) {
            throw SourceException("ASMR18 作品缺少标题，页面结构可能已变化")
        }
        val postTag = document.selectFirst("#post-tag")
            ?: throw SourceException("ASMR18 作品筛选资料缺失，页面结构可能已变化")
        return postFacets(postTag)
    }

    fun parseCatalog(category: String, page: Int, html: String): CatalogPage {
        require(category in categories && page >= 1)
        return parseCatalog(category, page, html, "$baseUrl/$category/")
    }

    fun parseFacetCatalog(facet: FacetValue, page: Int, html: String): CatalogPage {
        val url = facetArchiveUrl(facet, page)
        if (facet.kind == FacetKind.TAG) return parseCatalog(null, page, html, url, CatalogKind.TAG_ARCHIVE)
        if (facet.kind != FacetKind.SERIES) return parseCatalog(null, page, html, url)
        val archive = parseCatalog(null, page, html, url, CatalogKind.FACET_ARCHIVE)
        return archive.copy(works = archive.works.map { it.copy(facets = listOf(facet)) })
    }

    /** Reads the archive's post list in source order, excluding unrelated sidebar work links. */
    internal fun parseFollowedWorks(page: Int, html: String, documentUrl: String): CatalogPage =
        parseCatalog(null, page, html, documentUrl, CatalogKind.FACET_ARCHIVE)

    internal fun parseSearch(page: Int, html: String, documentUrl: String): CatalogPage =
        parseCatalog(null, page, html, documentUrl, CatalogKind.SEARCH)

    /** Parses the site-provided tag intersection, including its own pagination and empty state. */
    internal fun parseTagIntersection(page: Int, html: String, documentUrl: String): CatalogPage =
        parseCatalog(null, page, html, documentUrl, CatalogKind.TAG_INTERSECTION)

    private enum class CatalogKind { ARCHIVE, FACET_ARCHIVE, SEARCH, TAG_ARCHIVE, TAG_INTERSECTION }

    private fun parseCatalog(
        category: String?, page: Int, html: String, documentUrl: String, kind: CatalogKind = CatalogKind.ARCHIVE,
    ): CatalogPage {
        rejectChallenge(html)
        val document = Jsoup.parse(html, documentUrl)
        val main = document.selectFirst("#main") ?: throw SourceException("ASMR18 分类页结构已变化，请稍后重试")
        val results = when (kind) {
            CatalogKind.ARCHIVE -> main
            CatalogKind.FACET_ARCHIVE -> main.selectFirst(".post-list")
                ?: throw SourceException("ASMR18 作品目录结构已变化")
            CatalogKind.TAG_ARCHIVE -> {
                // Sidebar links do not confirm membership of this tag.
                val posts = main.selectFirst(".post-list")
                if ((posts ?: main).selectFirst(".no-results, .not-found") != null) {
                    return CatalogPage(emptyList(), page, false)
                }
                posts ?: throw SourceException("ASMR18 标签页结构已变化")
            }
            CatalogKind.SEARCH -> {
                if (document.body().hasClass("search-no-results")) return CatalogPage(emptyList(), page, false)
                if (!document.body().hasClass("search-results"))
                    throw SourceException("ASMR18 未返回搜索结果页，请稍后重试")
                main.selectFirst(".post-list") ?: throw SourceException("ASMR18 搜索结果页结构已变化，请稍后重试")
            }
            CatalogKind.TAG_INTERSECTION -> {
                if (!document.body().`is`(".archive.tag"))
                    throw SourceException("ASMR18 未返回标签筛选页，请稍后重试")
                main.selectFirst(".post-list") ?: throw SourceException("ASMR18 标签筛选页结构已变化")
            }
        }
        if (results.children().any { it.tagName() == "p" && it.text() == "作品が見つかりませんでした。" }) {
            return CatalogPage(emptyList(), page, false)
        }
        val works = linkedMapOf<String, WorkSummary>()
        for (anchor in results.select("a[href]")) {
            val url = runCatching { pageUrl(anchor.absUrl("href")) }.getOrNull() ?: continue
            val workRef = ref(url)
            val workCategory = workRef.id.substringBefore('/')
            if (category != null && workCategory != category) continue
            val number = workRef.id.substringAfter('/').uppercase(Locale.ROOT)
            val workCard = anchor.closest("article, .post, .item, .entry, li")
            val card = workCard ?: anchor.parent() ?: anchor
            val image = anchor.selectFirst("img") ?: card.selectFirst("img")
            val title = anchor.children().firstOrNull { it.tagName() == "span" }?.text().orEmpty().trim()
                .ifBlank { anchor.clone().apply { select(".post-list-time").remove() }.text().trim() }
                .ifBlank { image?.attr("alt").orEmpty().trim() }
                .ifBlank { anchor.attr("title").trim() }
                .ifBlank { card.selectFirst("h2, h3, .entry-title")?.text().orEmpty().trim() }
                .ifBlank { number }
            val cover = image?.let { imageUrl(it) }.orEmpty()
            val previous = works[workRef.key]
            val series = workCard?.let(::seriesFrom) ?: previous?.series
            works[workRef.key] = WorkSummary(
                ref = workRef,
                title = if (title == number && previous != null) previous.title else title,
                workNumber = number,
                coverUrl = cover.ifBlank { previous?.coverUrl.orEmpty() },
                rating = rating(workCategory),
                facets = listOfNotNull(series),
            )
        }
        if (works.isEmpty() && (kind != CatalogKind.ARCHIVE || main.select(".no-results, .not-found").isEmpty())) {
            val pageName = if (kind == CatalogKind.ARCHIVE) "分类页" else "筛选结果页"
            throw SourceException("ASMR18 ${pageName}没有可识别作品，页面结构可能已变化")
        }
        val next = document.select("link[rel=next], a.nextpostslink, a.next.page-numbers").isNotEmpty()
        return CatalogPage(works.values.toList(), page, next)
    }

    /** A published stream is either a legacy CDN URL or a file relative to the server's signed directory. */
    internal data class Stream(
        val id: String,
        val title: String,
        val chapters: List<Chapter>,
        val location: String,
        val needsBase: Boolean,
    )

    internal class WorkPage(val summary: WorkSummary, private val streams: List<Stream>) {
        // Never take the API origin or the work number from an arbitrary script.
        val playbackApi: String? = if (streams.any { it.needsBase }) {
            "$baseUrl/wp-content/themes/ASMR18/api/play.php?v=${summary.workNumber}"
        } else null

        fun detail(response: String? = null): WorkDetail {
            val base = if (playbackApi != null) signedBase(response.orEmpty(), summary.workNumber) else ""
            val tracks = streams.flatMap { stream ->
                val track = AudioTrack(
                    id = stream.id,
                    title = stream.title,
                    url = if (stream.needsBase) base + stream.location else stream.location,
                    directory = listOf(stream.id),
                    isHls = true,
                    chapters = stream.chapters,
                )
                splitChapters(track) ?: listOf(
                    track.copy(chapters = track.chapters.distinctBy { it.startMs }.sortedBy { it.startMs }),
                )
            }
            return WorkDetail(summary, tracks)
        }
    }

    private fun signedBase(response: String, number: String): String {
        val base = try {
            val json = Json.parseToJsonElement(response) as? JsonObject
            (json?.get("u") as? JsonPrimitive)?.content?.let { URI(it) }
        } catch (_: SerializationException) {
            null
        } catch (_: java.net.URISyntaxException) {
            null
        }
        if (base == null || !trustedCdn(base) || base.rawQuery != null || base.rawFragment != null ||
            signedDirectory.matchEntire(base.rawPath)?.groupValues?.get(1) != number
        ) throw SourceException("ASMR18 未返回有效的播放地址，请重试")
        return base.toString()
    }

    // The player stores reversed ASCII strings as unpadded URL-safe Base64.
    private fun playerField(value: String): String? {
        if (value.length !in 1..1024) return null
        return try {
            Base64.getUrlDecoder().decode(value).toString(Charsets.US_ASCII).reversed()
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun parseWork(raw: String, html: String): WorkDetail = parseWorkPage(raw, html).detail()

    internal fun parseWorkPage(raw: String, html: String): WorkPage {
        val workRef = ref(raw)
        rejectChallenge(html)
        val document = Jsoup.parse(html, workRef.pageUrl)
        val title = document.selectFirst("h1")?.text().orEmpty().trim()
        if (title.isBlank()) throw SourceException("ASMR18 作品缺少标题，页面结构可能已变化")
        val category = workRef.id.substringBefore('/')
        val number = workRef.id.substringAfter('/').uppercase(Locale.ROOT)
        val actors = mutableListOf<String>()
        val tags = mutableListOf<String>()
        val facets = document.selectFirst("#post-tag")?.let(::postFacets).orEmpty()
        var circle = ""
        for (anchor in document.select("#post-tag a[href]")) {
            val name = anchor.text().trim().takeIf { it.isNotEmpty() } ?: continue
            val path = runCatching { URI(anchor.absUrl("href")).path.trim('/').substringBefore('/') }.getOrNull()
            when (path) {
                "cv" -> actors += name
                "genre" -> tags += name
                "circle" -> circle = name
            }
        }
        val cover = document.selectFirst("video[poster]")?.absUrl("poster").orEmpty()
            .ifBlank { document.selectFirst("meta[property=og:image]")?.absUrl("content").orEmpty() }
        val summary = WorkSummary(workRef, title, number, cover, circle,
            actors.distinct(), tags.distinct(), rating(category), facets)
        val selectedTabs = document.select(".tab_content")
        val tabs: List<Element> = if (selectedTabs.isEmpty()) listOf(document) else selectedTabs.toList()
        val chapterAnchors = document.select("#chapter a[data-value]").groupBy { it.closest(".tab_content") }
        val seen = mutableSetOf<String>()
        val streams = mutableListOf<Stream>()
        tabs.forEachIndexed { index, tab ->
            val files = tab.select("video[data-hls][data-file]").mapNotNull { video ->
                if (playerField(video.attr("data-hls")) != number) return@mapNotNull null
                playerField(video.attr("data-file"))?.takeIf(playlistFile::matches)
            }
            val locations = files.ifEmpty {
                mediaUrl.findAll(unpack(tab.html())).map { it.value }.filter(::validMediaUrl).toList()
            }.filter { seen.add(it) }
            if (locations.isEmpty()) return@forEachIndexed
            val chapters = if (tab === document) emptyList() else {
                parseChapterAnchors(chapterAnchors[tab].orEmpty())
                    .ifEmpty { parseAsmr18DescriptionChapters(tab) }
            }
            val slot = tab.id().ifBlank { "file${index + 1}" }
            val labelFor = slot.removeSuffix("_content")
            val label = document.select("label[for]").firstOrNull { it.attr("for") == labelFor }
                ?.text().orEmpty().trim().takeUnless { it == number || it.isBlank() } ?: title
            locations.forEachIndexed { urlIndex, location ->
                streams += Stream(
                    id = "$slot-${urlIndex + 1}",
                    title = if (locations.size > 1) "$label (${urlIndex + 1})" else label,
                    chapters = chapters,
                    location = location,
                    needsBase = files.isNotEmpty(),
                )
            }
        }
        if (streams.isEmpty()) throw SourceException("ASMR18 未找到受支持的 HLS 播放源，页面或 CDN 可能已变化")
        // Page-level cues cannot be assigned to a particular version on multi-stream pages.
        val single = streams.singleOrNull()
        if (single != null && single.chapters.isEmpty()) {
            val chapters = parseChapterAnchors(chapterAnchors[null].orEmpty())
                .ifEmpty { parseAsmr18DescriptionChapters(document) }
            streams[0] = single.copy(chapters = chapters)
        }
        return WorkPage(summary, streams)
    }

    // Follow Otoha's ASMR18SegmentsFromChapters: source cues must cover the
    // entire stream in order. The player can determine the final end.
    private fun splitChapters(track: AudioTrack): List<AudioTrack>? {
        val cues = track.chapters.filterIndexed { index, chapter ->
            track.chapters.getOrNull(index - 1) != chapter
        }
        if (cues.size < 2 || cues.first().startMs != 0L || cues.any { it.title.isBlank() }) return null
        if (cues.zipWithNext().any { (chapter, next) -> chapter.startMs >= next.startMs }) return null
        return cues.mapIndexed { index, chapter ->
            val endMs = cues.getOrNull(index + 1)?.startMs
            track.copy(
                id = "${track.id}:chapter:${chapter.startMs}",
                title = chapter.title,
                durationMs = endMs?.minus(chapter.startMs) ?: 0,
                chapters = emptyList(),
                clipStartMs = chapter.startMs,
                sourceTrackId = track.id,
                sourceTrackTitle = track.title,
            )
        }
    }

    private fun parseChapterAnchors(anchors: List<Element>): List<Chapter> = anchors
        .mapNotNull { anchor ->
            val seconds = anchor.attr("data-value").toDoubleOrNull()
            if (seconds == null || !seconds.isFinite() || seconds < 0) return@mapNotNull null
            // Media3 converts the millisecond offset to microseconds.
            val startMs = (seconds * 1_000).toLong()
            if (startMs > MAX_CHAPTER_START_MS) return@mapNotNull null
            val title = anchor.clone().apply { select("span").remove() }.text().trim()
            Chapter(title, startMs)
        }

    private fun rating(category: String): ContentRating =
        if (category == "allages") ContentRating.GENERAL else ContentRating.R18

    private fun imageUrl(image: Element): String = sequenceOf("data-src", "data-lazy-src", "src")
        .map { image.absUrl(it) }.firstOrNull { it.startsWith("https://") }.orEmpty()

    private fun rejectChallenge(html: String) {
        val preview = html.take(8192).lowercase(Locale.ROOT)
        if ("<title>just a moment" in preview || "/cdn-cgi/challenge-platform/" in preview) {
            throw SourceException("ASMR18 返回访问验证，请稍后重试", challenge = true)
        }
    }

    /** Decodes the specific Dean Edwards string-table wrapper, never executing it. */
    private fun unpack(script: String): String = packed.replace(script) { match ->
        val base = match.groupValues[2].toIntOrNull() ?: return@replace ""
        if (base !in 2..62) return@replace ""
        val words = match.groupValues[4].split('|')
        // Bound attacker-controlled table sizes and work; input itself is size-limited by SourceHttp.
        if (words.size > 100_000) return@replace ""
        val lookup = words.mapIndexedNotNull { index, value ->
            if (value.isBlank()) null else encode(index, base) to value
        }.toMap()
        word.replace(match.groupValues[1]) { lookup[it.value] ?: it.value }
    }

    private fun encode(value: Int, base: Int): String {
        val alphabet = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"
        return if (value < base) alphabet[value].toString() else encode(value / base, base) + alphabet[value % base]
    }
}
