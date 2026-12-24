package io.github.otoha.ios

import io.ktor.http.encodeURLQueryComponent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

private const val PAGE_SIZE = 30
private const val MIRROR_TIMEOUT_MS = 5_000L
private const val GENERAL_FILTER = "\$age:general\$"
private val webHost = Regex("""(?:[a-zA-Z0-9-]+\.)+[a-zA-Z]{2,63}(?::443)?""")
private val numberPattern = Regex("[RBV]J(?:[0-9]{6}|[0-9]{8})")
internal val oneActorId = Regex("[A-Za-z0-9_-]+")
private val mirrorPattern = Regex(
    """https://([a-z0-9](?:[a-z0-9-]*[a-z0-9])?(?:\.[a-z0-9](?:[a-z0-9-]*[a-z0-9])?)*)(?::([0-9]{1,5}))?((?:/[^?#\\\s]*)?)""",
    RegexOption.IGNORE_CASE,
)

internal fun normalizeMirror(raw: String): String {
    val value = raw.trim()
    if (value.isEmpty()) return ""
    val match = requireNotNull(mirrorPattern.matchEntire(value)) { "请输入有效的 HTTPS API 地址" }
    val (host, port, path) = match.destructured
    require(port.isEmpty() || port.toInt() in 1..65535) { "API 地址的端口无效" }
    require(path.none(Char::isISOControl)) { "API 地址包含无效字符" }
    val suffix = if (port.isEmpty()) "" else ":$port"
    return "https://${host.lowercase()}$suffix${path.trimEnd('/')}"
}

internal fun canonicalNumber(value: String): String = value.uppercase().takeIf(numberPattern::matches).orEmpty()

internal fun numberForId(id: String): String {
    val number = id.toIntOrNull()?.takeIf { it > 0 } ?: return canonicalNumber(id.substringAfterLast('/'))
    return "RJ" + number.toString().padStart(if (number < 1_000_000) 6 else 8, '0')
}

/** ASMR.one public API, adapted from Otoha Mobile (GPL-3.0). */
internal class AsmrOneCatalog(
    private val fetch: suspend (String) -> String,
    private val products: CatalogProducts,
) {
    private val preferred = MutableStateFlow(Catalog.DEFAULT_MIRRORS.first())
    private val selected = MutableStateFlow("")
    var mirror: String
        get() = selected.value
        set(value) { selected.value = value }

    suspend fun browse(request: BrowseRequest): CatalogPage {
        val series = request.facets.firstOrNull { it.kind == FacetKind.SERIES }
        if (series != null) {
            val url = seriesUrl(series, request.page, request.ascending == true)
            return parseSeriesPage(fetch(url), request)
        }
        val query = request.query.trim()
        require(query != "." && query != "..") { "请输入有效的搜索关键词" }
        val keyword = listOf(query, filterKeyword(request.facets), if (request.showRestricted) "" else GENERAL_FILTER)
            .filter(String::isNotBlank).joinToString(" ")
        val path = if (keyword.isBlank()) "works" else "search/${keyword.encodeURLQueryComponent(encodeFull = true)}"
        val direction = if (request.ascending == true) "asc" else "desc"
        val parameters = "order=release&sort=$direction&page=${request.page}&pageSize=$PAGE_SIZE&includeTranslationWorks=true"
        return catalog("$path?$parameters", request.page, request.showRestricted)
    }

    suspend fun followedWorks(facet: Facet, page: Int, showRestricted: Boolean): CatalogPage {
        val endpoint = when (facet.kind) {
            FacetKind.ACTOR -> {
                require(oneActorId.matches(facet.id)) { "无效的 ASMR.one 声优标识" }
                "vas"
            }
            FacetKind.CIRCLE -> {
                require((facet.id.toLongOrNull() ?: 0L) > 0) { "无效的 ASMR.one 社团标识" }
                "circles"
            }
            else -> throw IllegalArgumentException("只能关注社团或声优")
        }
        val path = "$endpoint/${facet.id}/works?order=create_date&sort=desc&page=$page" +
            "&pageSize=$PAGE_SIZE&includeTranslationWorks=true"
        val result = catalog(path, page, showRestricted)
        return result.copy(works = result.works.filter { work -> work.facets.any { it.key == facet.key } })
    }

    private suspend fun catalog(path: String, page: Int, showRestricted: Boolean): CatalogPage {
        val root = api(path) as? JsonObject ?: throw CatalogException("ASMR.one 目录格式异常")
        val items = root["works"] as? JsonArray ?: throw CatalogException("ASMR.one 目录缺少作品列表")
        val pagination = root["pagination"] as? JsonObject
        val current = pagination?.number("currentPage")?.takeIf { it > 0 } ?: page
        val size = pagination?.number("pageSize")?.takeIf { it > 0 } ?: PAGE_SIZE
        val total = pagination?.number("totalCount")?.takeIf { it >= 0 }
        val pages = total?.let { ((it.toLong() + size - 1) / size).toInt().coerceAtLeast(1) }
        val hasMore = if (pages == null) items.size >= size else current < pages
        val works = items.mapNotNull { (it as? JsonObject)?.toWork() }.distinctBy { it.id }
        val visible = works.filter { showRestricted || !it.restricted }
        return CatalogPage(visible, hasMore, pages, works.size - visible.size)
    }

    suspend fun facets(kind: FacetKind): List<Facet> {
        val path = when (kind) {
            FacetKind.TAG -> "tags/"
            FacetKind.ACTOR -> "vas/"
            FacetKind.CIRCLE -> "circles/"
            FacetKind.SERIES -> return emptyList()
        }
        val items = api(path) as? JsonArray ?: throw CatalogException("ASMR.one 筛选选项响应不是列表")
        val values = items.mapNotNull { (it as? JsonObject)?.toFacet(kind) }.distinctBy { it.key }
        if (items.isNotEmpty() && values.isEmpty()) throw CatalogException("ASMR.one 筛选选项结构发生变化")
        return values
    }

    suspend fun detail(id: String, showRestricted: Boolean): WorkDetail {
        if (id.toIntOrNull()?.takeIf { it > 0 }?.toString() != id) {
            throw CatalogException("无效的 ASMR.one 作品编号")
        }
        val item = api("workInfo/$id") as? JsonObject ?: throw CatalogException("作品详情格式异常")
        val work = item.toWork() ?: throw CatalogException("作品信息不完整")
        if (work.id != id) throw CatalogException("作品编号不匹配，请重新选择作品")
        if (work.restricted && !showRestricted) throw CatalogException("此作品未明确标注为全年龄")
        val tree = api("tracks/$id") as? JsonArray ?: throw CatalogException("作品音轨格式异常")
        val detail = WorkDetail(work, parseTracks(id, tree), item.editions(work, showRestricted))
        return fillAsmrOneTrackTitles(detail, fetch)
    }

    /** Read durations and titles only. Playback stays on ASMR18. */
    suspend fun trackTimings(number: String): List<CandidateTrackList> {
        val id = number.drop(2).toIntOrNull()?.takeIf { it > 0 } ?: return emptyList()
        val tree = api("tracks/$id") as? JsonArray ?: throw CatalogException("ASMR.one 曲目资料格式异常")
        return candidateTrackListsFromAsmrOneTracks(parseTracks(id.toString(), tree))
    }

    suspend fun series(work: Work): Facet? {
        val number = canonicalNumber(work.workNumber).ifEmpty { return null }
        val section = storefront(number, work.restricted)
        val product = products.get(number, section) ?: return null
        return seriesFacet(product.text("series_id"), product.text("series_name"), section)
    }

    suspend fun seriesMember(number: String, request: BrowseRequest): Work? {
        val item = api("workInfo/$number") as? JsonObject ?: throw CatalogException("系列作品格式异常")
        val work = item.toWork() ?: throw CatalogException("系列作品缺少资料")
        if (work.workNumber != number) throw CatalogException("系列作品编号与请求不符")
        val series = request.facets.first { it.kind == FacetKind.SERIES }
        val facets = work.facets.filterNot { it.kind == FacetKind.SERIES } + series
        return work.copy(facets = facets).takeIf { it.matches(request) }
    }

    private suspend fun api(path: String): JsonElement {
        val manual = mirror
        if (manual.isNotEmpty()) return parseJson(fetch("$manual/api/$path"), "ASMR.one")
        val first = preferred.value
        val mirrors = listOf(first) + Catalog.DEFAULT_MIRRORS.filterNot { it == first }
        var lastError: CatalogException? = null
        for (host in mirrors) {
            try {
                val body = withTimeoutOrNull(MIRROR_TIMEOUT_MS) { fetch("$host/api/$path") }
                    ?: throw CatalogException("ASMR.one 镜像响应超时")
                val result = parseJson(body, "ASMR.one")
                preferred.value = host
                return result
            } catch (error: CatalogException) {
                if (error.challenge || error.status in setOf(400, 401, 403, 404, 410, 429)) throw error
                lastError = error
            }
        }
        throw CatalogException("ASMR.one 所有镜像暂时不可用，${lastError?.message.orEmpty()}", lastError)
    }
}

internal fun parseJson(body: String, source: String): JsonElement = try {
    Json.parseToJsonElement(body)
} catch (error: SerializationException) {
    throw CatalogException("$source 返回了无效数据，请稍后重试", error)
}

private fun filterKeyword(facets: List<Facet>): String {
    val filters = facets.sortedWith(compareBy<Facet> { it.kind }.thenBy { it.id }).joinToString(" ") { value ->
        val original = value.queryValue.trim()
        require(value.id.isNotBlank() && original.isNotEmpty()) { "筛选条件缺少名称或标识" }
        require(original.none { it == '$' || it.isISOControl() || it == '\u2028' || it == '\u2029' }) {
            "筛选名称包含不支持的字符，请选择其他项"
        }
        val token = when (value.kind) {
            FacetKind.TAG -> "tag"
            FacetKind.ACTOR -> "va"
            FacetKind.CIRCLE -> "circle"
            FacetKind.SERIES -> throw IllegalArgumentException("系列需要按 DLsite 合集查询")
        }
        "\$$token:$original\$"
    }
    require(filters.length <= 500) { "筛选条件过长，请选择名称较短的选项" }
    return filters
}

private fun JsonObject.isRestricted(): Boolean {
    val age = text("age_category_string").lowercase()
    if (age != "general" && age != "all_ages") return true
    val nsfw = this["nsfw"]
    return nsfw != null && nsfw != JsonNull && text("nsfw").lowercase() != "false"
}

private fun JsonObject.toWork(): Work? {
    val number = canonicalNumber(text("source_id"))
    val id = (number("id") ?: number.drop(2).toIntOrNull())?.takeIf { it > 0 }?.toString() ?: return null
    val workNumber = number.ifBlank { numberForId(id) }
    val title = text("title").ifEmpty { return null }
    val circle = this["circle"] as? JsonObject
    val restricted = isRestricted()
    val facets = buildList {
        val series = this@toWork["series"] as? JsonObject
        if (series != null) {
            val section = storefront(workNumber, restricted)
            seriesFacet(series.text("source_id"), series.text("name"), section)?.let(::add)
        }
        circle?.toFacet(FacetKind.CIRCLE)?.let(::add)
        for (actor in objects("vas")) actor.toFacet(FacetKind.ACTOR)?.let(::add)
        for (tag in objects("tags")) tag.toFacet(FacetKind.TAG)?.let(::add)
    }
    return Work(
        id = id,
        title = title,
        circle = circle?.text("name").orEmpty().ifEmpty { text("name") },
        coverUrl = mediaUrl("mainCoverUrl", "samCoverUrl", "thumbnailCoverUrl"),
        voices = labels("vas"),
        tags = labels("tags"),
        restricted = restricted,
        releaseDate = releaseDate(text("release")),
        facets = facets.distinctBy { it.key },
        workNumber = workNumber,
    )
}

private fun JsonObject.editions(work: Work, showRestricted: Boolean): List<Work> {
    val labels = objects("language_editions").associate { it.text("workno") to it.text("label") }
    return objects("other_language_editions_in_db").mapNotNull { item ->
        val number = canonicalNumber(item.text("source_id"))
        val id = (item.number("id") ?: number.drop(2).toIntOrNull())?.takeIf { it > 0 }?.toString()
        if (id == null || id == work.id) return@mapNotNull null
        val restricted = if ("age_category_string" in item || "nsfw" in item) item.isRestricted() else work.restricted
        if (restricted && !showRestricted) return@mapNotNull null
        val title = labels[number].orEmpty().ifBlank { languageLabel(item.text("lang")) }.ifBlank { item.text("title") }
        Work(
            id, title.ifBlank { numberForId(id) }, work.circle, null, emptyList(), emptyList(),
            restricted = restricted, workNumber = number.ifEmpty { numberForId(id) },
        )
    }.distinctBy { it.id }
}

private fun JsonObject.toFacet(kind: FacetKind): Facet? {
    val id = text("id")
    val original = text("name")
    if (id.isEmpty() || original.isBlank() || original.equals("N/A", ignoreCase = true)) return null
    if (kind == FacetKind.ACTOR && !oneActorId.matches(id)) return null
    if (kind != FacetKind.ACTOR && (id.toLongOrNull() ?: 0L) <= 0) return null
    if (kind != FacetKind.TAG) return Facet(Source.ASMR_ONE, kind, original, id)
    val localized = this["i18n"] as? JsonObject
    val name = (localized?.get("zh-cn") as? JsonObject)?.text("name").orEmpty().ifBlank { original }
    val japanese = (localized?.get("ja-jp") as? JsonObject)?.text("name").orEmpty()
    return Facet(Source.ASMR_ONE, kind, name, id, original, japanese)
}

internal fun JsonObject.objects(key: String): List<JsonObject> = (this[key] as? JsonArray).orEmpty()
    .filterIsInstance<JsonObject>()

private fun JsonObject.labels(key: String): List<String> =
    (this[key] as? JsonArray).orEmpty().mapNotNull { node ->
        val item = node as? JsonObject ?: return@mapNotNull null
        val localized = (item["i18n"] as? JsonObject)?.get("zh-cn") as? JsonObject
        val name = localized?.text("name").orEmpty().ifEmpty { item.text("name") }
        name.takeUnless { it.isBlank() || it.equals("N/A", ignoreCase = true) }
    }.distinct()

private fun JsonObject.number(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

internal fun JsonObject.text(key: String): String =
    (this[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

internal fun JsonObject.mediaUrl(vararg keys: String): String? =
    keys.firstNotNullOfOrNull { key -> httpsUrl(text(key)) }

internal fun httpsUrl(raw: String): String? {
    val url = if (raw.startsWith("//")) "https:$raw" else raw
    if (!url.startsWith("https://", ignoreCase = true)) return null
    if (url.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return null
    val authority = url.substringAfter("://").substringBefore('/')
    return url.takeIf { webHost.matches(authority) }
}
