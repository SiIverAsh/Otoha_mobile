package io.github.otoha.ios

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Document
import com.fleeksoft.ksoup.nodes.Element
import io.ktor.http.decodeURLPart
import io.ktor.http.encodeURLQueryComponent

private const val BASE_URL = "https://asmr18.fans"
private val categories = setOf("allages", "girls", "boys")
private val workPath = Regex("""(?:boys|girls|allages)/rj(?:[0-9]{8}|[0-9]{6})""")
private val archiveSlug = Regex("""(?:[A-Za-z0-9._~!$&'()*+,;=:@-]|%[0-9a-fA-F]{2})+""")

internal fun validAsmr18Id(id: String): Boolean = workPath.matches(id)

internal fun validAsmr18Facet(value: Facet): Boolean = value.source == Source.ASMR18 &&
    value.id == value.queryValue && archiveName(value.id, value.kind) != null

private fun indexUrl(kind: FacetKind): String {
    val taxonomy = when (kind) {
        FacetKind.TAG -> "genre"
        FacetKind.ACTOR -> "cv"
        FacetKind.CIRCLE -> "circle"
        FacetKind.SERIES -> "series"
    }
    return "$BASE_URL/$taxonomy/"
}

private fun archiveName(url: String, kind: FacetKind): String? {
    val prefix = indexUrl(kind)
    if (!url.startsWith(prefix) || !url.endsWith('/')) return null
    val slug = url.removePrefix(prefix).removeSuffix("/")
    if (!archiveSlug.matches(slug)) return null
    val decoded = slug.decodeURLPart()
    if (decoded.isBlank() || decoded == "." || decoded == "..") return null
    return decoded.takeUnless { name ->
        name.any { it == '/' || it == '\\' || it == '%' || it == '\uFFFD' || it.isISOControl() }
    }
}

private fun workUrl(id: String): String {
    if (!validAsmr18Id(id)) throw CatalogException("无效的 ASMR18 作品编号")
    return "$BASE_URL/$id/"
}

private fun workId(url: String): String? {
    val page = url.substringBefore('?').substringBefore('#')
    if (!page.startsWith("$BASE_URL/") || !page.endsWith('/')) return null
    val id = page.removePrefix("$BASE_URL/").removeSuffix("/").lowercase()
    return id.takeIf(::validAsmr18Id)
}

private data class Archive(
    val url: String,
    val anchors: List<Facet> = emptyList(),
    val category: String? = null,
    val search: Boolean = false,
)

private fun BrowseRequest.archive(): Archive {
    require(facets.all(::validAsmr18Facet)) { "无效的 ASMR18 筛选链接" }
    val suffix = if (page == 1) "" else "page/$page/"
    if (query.isNotBlank()) {
        val keyword = query.trim().encodeURLQueryComponent(encodeFull = true)
        return Archive("$BASE_URL/$suffix?s=$keyword", search = true)
    }
    if (facets.isEmpty()) {
        val section = category.ifBlank { "allages" }
        require(section in categories) { "未知 ASMR18 分类" }
        require(section == "allages" || showRestricted) { "此分类已由分级设置隐藏" }
        return Archive("$BASE_URL/$section/$suffix", category = section)
    }
    val tags = facets.filter { it.kind == FacetKind.TAG }
    val primary = facets.firstOrNull { it.kind == FacetKind.SERIES }
        ?: facets.firstOrNull { it.kind == FacetKind.CIRCLE }
        ?: if (tags.size < 2) facets.maxBy { it.kind.ordinal } else null
    if (primary != null) return Archive(primary.id + suffix, listOf(primary))
    val joined = tags.sortedBy { it.id }.joinToString("%2B") { tag ->
        val name = requireNotNull(archiveName(tag.id, tag.kind))
        require(name.none { it == '+' || it == ',' || it.isWhitespace() }) { "标签名称包含站点查询分隔符" }
        name.encodeURLQueryComponent(encodeFull = true)
    }
    return Archive("$BASE_URL/$suffix?tag=$joined", tags)
}

/** Public metadata only. Links and pagination are scoped to the source archive. */
internal class Asmr18Catalog(
    private val fetch: suspend (String) -> String,
    private val products: CatalogProducts,
    private val one: AsmrOneCatalog,
) {
    suspend fun browse(request: BrowseRequest): CatalogPage {
        val archive = request.archive()
        val document = parsePage(fetch(archive.url), archive.url)
        val results = archive.results(document) ?: return CatalogPage(emptyList(), hasMore = false)
        val cards = archive.cards(results)
        val visible = cards.filter { request.showRestricted || !it.restricted }
        val next = document.selectFirst("link[rel=next], a.nextpostslink, a.next.page-numbers") != null
        val last = document.select(".wp-pagenavi a.last, .pagination a.last").firstOrNull()
            ?.absUrl("href")?.substringBefore('?')?.trimEnd('/')?.substringAfterLast('/')?.toIntOrNull()
        val page = CatalogPage(visible, next, last, cards.size - visible.size)
        val remaining = request.facets.filterNot { it in archive.anchors }
        if (remaining.isEmpty() || visible.isEmpty()) return page
        val pending = MemberRetry(
            request.copy(query = "", facets = remaining),
            visible.map { it.id },
            cards = visible.associateBy { it.id },
        )
        return page.copy(works = emptyList(), retry = pending)
    }

    suspend fun facets(kind: FacetKind): List<Facet> {
        val url = indexUrl(kind)
        val main = parsePage(fetch(url), url).selectFirst("#main") ?: throw CatalogException("ASMR18 筛选选项页结构已变化")
        val options = main.select("a[href]").mapNotNull { facetValue(it, kind) }.distinctBy { it.key }
        if (options.isEmpty()) throw CatalogException("ASMR18 未提供可识别的筛选选项，请稍后重试或从作品详情选择")
        return options
    }

    suspend fun detail(work: Work, showRestricted: Boolean): WorkDetail {
        if (!showRestricted && !work.id.startsWith("allages/")) throw CatalogException("此作品已由分级设置隐藏")
        val document = document(work)
        val summary = work.metadata(document)
        return inferChapters(WorkDetail(summary, asmr18Tracks(summary, document)), fetch, one)
    }

    suspend fun verify(card: Work, request: BrowseRequest): Work? {
        val document = document(card)
        if (document.selectFirst("#post-tag") == null) throw CatalogException("ASMR18 作品筛选资料缺失")
        return card.metadata(document).takeIf { it.matches(request) }
    }

    suspend fun relatedEditions(work: Work): List<Work> {
        if (!validAsmr18Id(work.id)) throw CatalogException("无效的 ASMR18 作品编号")
        val category = work.id.substringBefore('/')
        val editions = mutableListOf<Work>()
        for ((number, label) in languageCandidates(work, products)) {
            val id = "$category/${number.lowercase()}"
            val candidate = Work(id, label, "", null, emptyList(), emptyList(), Source.ASMR18, work.restricted)
            val response = try {
                document(candidate)
            } catch (error: CatalogException) {
                if (!error.challenge && (error.status == 404 || error.status == 410)) continue
                throw error
            }
            if (response.selectFirst("h1") == null || !hasAsmr18Stream(response)) continue
            editions += candidate
        }
        return editions
    }

    suspend fun series(work: Work): Facet? {
        val metadata = document(work).selectFirst("#post-tag") ?: return null
        return seriesFrom(metadata)
    }

    private suspend fun document(work: Work): Document {
        val url = workUrl(work.id)
        return parsePage(fetch(url), url)
    }
}

private fun parsePage(html: String, url: String): Document {
    val preview = html.take(8192).lowercase()
    if ("<title>just a moment" in preview || "/cdn-cgi/challenge-platform/" in preview) {
        throw CatalogException("ASMR18 返回访问验证，请稍后重试", challenge = true)
    }
    return Ksoup.parse(html, url)
}

private fun Archive.results(document: Document): Element? {
    val main = document.selectFirst("#main") ?: throw CatalogException("ASMR18 分类页结构已变化，请稍后重试")
    val body = document.body()
    if (search && body.hasClass("search-no-results")) return null
    if (search && !body.hasClass("search-results")) throw CatalogException("ASMR18 未返回搜索结果页")
    if (anchors.size >= 2 && (!body.hasClass("archive") || !body.hasClass("tag"))) {
        throw CatalogException("ASMR18 未返回标签筛选页")
    }
    val posts = main.selectFirst(".post-list")
    if ((posts ?: main).selectFirst(".no-results, .not-found") != null) return null
    val results = posts ?: if (category != null) main else throw CatalogException("ASMR18 作品目录结构已变化")
    if (results.children().any { it.tagName() == "p" && it.text() == "作品が見つかりませんでした。" }) return null
    return results
}

private fun Archive.cards(results: Element): List<Work> {
    val works = linkedMapOf<String, Work>()
    for (anchor in results.select("a[href]")) {
        val id = workId(anchor.absUrl("href")) ?: continue
        val section = id.substringBefore('/')
        if (category != null && category != section) continue
        val number = id.substringAfter('/').uppercase()
        val card = anchor.closest("article, .post, .item, .entry, li") ?: anchor.parent() ?: anchor
        val image = anchor.selectFirst("img") ?: card.selectFirst("img")
        val previous = works[id]
        val title = anchor.children().firstOrNull { it.tagName() == "span" }?.text().orEmpty().trim()
            .ifBlank { anchor.clone().apply { select(".post-list-time").remove() }.text().trim() }
            .ifBlank { image?.attr("alt").orEmpty().trim() }
            .ifBlank { anchor.attr("title").trim() }
            .ifBlank { card.selectFirst("h2, h3, .entry-title")?.text().orEmpty().trim() }
            .ifBlank { previous?.title ?: number }
        val cover = image?.let { element ->
            listOf("data-src", "data-lazy-src", "src").firstNotNullOfOrNull { httpsUrl(element.absUrl(it)) }
        }
        val series = if (card === results) null else seriesFrom(card)
        works[id] = Work(
            id = id,
            title = title,
            circle = "",
            coverUrl = cover ?: previous?.coverUrl,
            voices = emptyList(),
            tags = emptyList(),
            source = Source.ASMR18,
            restricted = section != "allages",
            facets = (anchors + listOfNotNull(series) + previous?.facets.orEmpty()).distinctBy { it.key },
            workNumber = number,
        )
    }
    if (works.isEmpty()) throw CatalogException("ASMR18 没有可识别作品，页面结构可能已变化")
    return works.values.toList()
}

private val facetCount = Regex("""\(?[0-9,]+\)?""")
private val trailingCount = Regex("""\s*\([0-9,]+\)\s*$""")

private fun facetValue(anchor: Element, kind: FacetKind): Facet? {
    val url = anchor.absUrl("href")
    if (archiveName(url, kind) == null) return null
    val label = anchor.clone().apply {
        select("span").filter { facetCount.matches(it.text().trim()) }.forEach { it.remove() }
    }.text().replace(trailingCount, "").trim()
    if (label.isBlank()) return null
    return Facet(Source.ASMR18, kind, label, url, url)
}

private fun seriesFrom(container: Element): Facet? =
    container.select("a[href*=/series/]").firstNotNullOfOrNull { facetValue(it, FacetKind.SERIES) }

private fun Work.metadata(document: Document): Work {
    val name = document.selectFirst("h1")?.text().orEmpty().trim()
    if (name.isBlank()) throw CatalogException("ASMR18 作品缺少标题，页面结构可能已变化")
    val anchors = document.select("#post-tag a[href]")
    fun credits(section: String): List<String> = anchors.filter { it.absUrl("href").startsWith("$BASE_URL/$section/") }
        .map { it.text().trim() }.filter(String::isNotEmpty).distinct()
    val links = anchors.mapNotNull { anchor ->
        FacetKind.entries.firstNotNullOfOrNull { kind -> facetValue(anchor, kind) }
    }
    val cover = document.selectFirst("video[poster]")?.absUrl("poster")?.let(::httpsUrl)
        ?: document.selectFirst("meta[property=og:image]")?.absUrl("content")?.let(::httpsUrl)
    val merged = (links + facets).distinctBy { it.key }
    return copy(
        title = name,
        circle = merged.firstOrNull { it.kind == FacetKind.CIRCLE }?.name.orEmpty(),
        coverUrl = cover ?: coverUrl,
        voices = merged.filter { it.kind == FacetKind.ACTOR }.map { it.name },
        tags = merged.filter { it.kind == FacetKind.TAG }.map { it.name },
        restricted = !id.startsWith("allages/"),
        facets = merged,
        workNumber = numberForId(id),
        illustrators = credits("illustrator"),
        scenarioWriters = credits("scenario"),
        musicians = credits("music"),
    )
}
