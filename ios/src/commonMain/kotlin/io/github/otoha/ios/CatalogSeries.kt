package io.github.otoha.ios

import com.fleeksoft.ksoup.Ksoup
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

private val seriesIdPattern = Regex("SRI[0-9]+")
private val seriesStorefronts = setOf("home", "maniax", "books", "soft", "pro")
// DLsite otherwise omits translations from the archive.
internal val editionLanguages = listOf(
    "JPN", "ENG", "CHI_HANS", "CHI_HANT", "KO_KR", "SPA", "GER", "FRE",
    "IND", "ITA", "POR", "SWE", "THA", "VIE", "OTL", "NM",
)

internal fun storefront(number: String, restricted: Boolean): String = when (number.take(2)) {
    "BJ" -> "books"
    "VJ" -> if (restricted) "pro" else "soft"
    else -> if (restricted) "maniax" else "home"
}

internal fun seriesFacet(id: String, name: String, section: String): Facet? {
    if (!seriesIdPattern.matches(id) || name.isBlank()) return null
    return Facet(Source.ASMR_ONE, FacetKind.SERIES, name, id, section)
}

internal fun seriesUrl(series: Facet, page: Int, ascending: Boolean): String {
    require(seriesIdPattern.matches(series.id) && series.queryValue in seriesStorefronts) { "无效的 DLsite 系列" }
    val sort = if (ascending) "release" else "release_d"
    return buildString {
        append("https://www.dlsite.com/${series.queryValue}/fsr/=/title_id/${series.id}/order/$sort/ana_flg/all/")
        editionLanguages.forEachIndexed { index, language -> append("options%5B$index%5D/$language/") }
        append("from/work.series/page/$page/")
    }
}

/** The series index establishes order. Only members available on ASMR.one are playable. */
internal fun parseSeriesPage(html: String, request: BrowseRequest): CatalogPage {
    val document = Ksoup.parse(html)
    val results = document.selectFirst("#search_result_img_box")
        ?: throw CatalogException("DLsite 系列目录暂不可读，请重试")
    val cards = results.select("li[data-component=search-result-item][data-list_item_product_id]")
    if (request.page > 1 && cards.isEmpty()) throw CatalogException("DLsite 系列目录没有作品，请确认页码后重试")
    val numbers = cards.map { card ->
        canonicalNumber(card.attr("data-list_item_product_id"))
    }.filter(String::isNotEmpty).distinct()
    val hasMore = document.select(".global_pagination .page_no a[data-value]").any { link ->
        (link.attr("data-value").toIntOrNull() ?: 0) > request.page
    }
    return CatalogPage(emptyList(), hasMore, retry = MemberRetry(request, numbers))
}

internal fun Work.matches(request: BrowseRequest): Boolean {
    if (!request.facets.all { selected -> facets.any { it.key == selected.key } }) return false
    val query = request.query.trim()
    return query.isEmpty() || (listOf(title, circle, workNumber) + voices + tags).any {
        it.contains(query, ignoreCase = true)
    }
}

private val codeToLabel = mapOf(
    "JPN" to "日本語",
    "CHI_HANS" to "简体中文",
    "CHI_HANT" to "繁體中文",
    "ENG" to "English",
    "KO_KR" to "한국어",
    "SPA" to "Español",
    "FRE" to "Français",
    "GER" to "Deutsch",
    "ITA" to "Italiano",
    "POR" to "Português",
    "IND" to "Indonesia",
    "THA" to "ไทย",
    "VIE" to "Tiếng Việt",
    "SWE" to "Svenska",
    "OTL" to "其他语言",
    "NM" to "无台词",
)

internal fun languageLabel(code: String): String = codeToLabel[code] ?: code

internal fun releaseDate(raw: String): String {
    val iso = raw.substringBefore(' ').substringBefore('T')
    if (iso.length != 10) return ""
    return try {
        LocalDate.parse(iso).takeIf { it.year > 0 }?.toString().orEmpty()
    } catch (_: IllegalArgumentException) {
        ""
    }
}

/** Reuse the current product response across credits, series and editions. */
internal class CatalogProducts(private val fetch: suspend (String) -> String) {
    private val last = MutableStateFlow<Pair<String, JsonObject?>?>(null)

    suspend fun get(number: String, section: String): JsonObject? {
        val url = "https://www.dlsite.com/$section/api/=/product.json?workno=$number&locale=ja_JP"
        val cached = last.value
        if (cached?.first == url) return cached.second
        val products = parseJson(fetch(url), "DLsite") as? JsonArray ?: throw CatalogException("无法解析 DLsite 作品资料")
        val product = products.filterIsInstance<JsonObject>().firstOrNull {
            it.text("workno").equals(number, ignoreCase = true)
        }
        if (products.isNotEmpty() && product == null) throw CatalogException("DLsite 返回的作品编号与请求不符")
        last.value = url to product
        return product
    }

    suspend fun metadata(work: Work): Work {
        val number = canonicalNumber(work.workNumber).ifEmpty { return work }
        val section = storefront(number, work.restricted)
        val product = get(number, section) ?: return work
        val creators = product["creaters"] as? JsonObject
        fun names(field: String): List<String> = creators?.objects(field).orEmpty()
            .map { it.text("name") }.filter(String::isNotBlank).distinct()
        return work.copy(
            circle = work.circle.ifBlank { product.text("maker_name") },
            releaseDate = work.releaseDate.ifBlank { releaseDate(product.text("regist_date")) },
            voices = work.voices.ifEmpty { names("voice_by") },
            tags = work.tags.ifEmpty { product.objects("genres").map { it.text("name") }.filter(String::isNotBlank) },
            illustrators = work.illustrators.ifEmpty { names("illust_by") },
            scenarioWriters = work.scenarioWriters.ifEmpty { names("scenario_by") },
            musicians = work.musicians.ifEmpty { names("music_by") },
        )
    }
}

private const val MAX_EDITION_BRANCHES = 8

/** Expand translation parent records into published work numbers on the same storefront. */
internal suspend fun languageCandidates(work: Work, products: CatalogProducts): Map<String, String> {
    val number = numberForId(work.id)
    val section = storefront(number, work.restricted)
    val current = products.get(number, section) ?: return emptyMap()
    val translation = current["translation_info"] as? JsonObject
    val original = canonicalNumber(translation?.text("original_workno").orEmpty())
        .takeIf { it.startsWith("RJ") && it != number }
    val declared = current.objects("language_editions").ifEmpty {
        if (original == null) emptyList()
        else products.get(original, section)?.objects("language_editions").orEmpty()
    }
    val candidates = linkedMapOf<String, String>()
    if (original != null) candidates[original] = "日本語"
    for (item in declared.take(MAX_EDITION_BRANCHES)) {
        val type = item.text("edition_type")
        if (type.isNotEmpty() && !type.equals("language", ignoreCase = true)) continue
        val edition = canonicalNumber(item.text("workno"))
        if (!edition.startsWith("RJ") || edition == number || edition == original) continue
        val label = item.text("label").ifBlank { languageLabel(item.text("lang")) }.ifBlank { edition }
        val record = products.get(edition, section)?.get("translation_info") as? JsonObject
        if (record?.text("is_parent") != "true") {
            candidates[edition] = label
            continue
        }
        val children = record["child_worknos"] as? JsonArray ?: continue
        for (child in children.filterIsInstance<JsonPrimitive>()) {
            val key = canonicalNumber(child.contentOrNull.orEmpty())
            if (key.startsWith("RJ") && key != number) candidates[key] = label
        }
    }
    return candidates.entries.take(MAX_EDITION_BRANCHES).associate { it.toPair() }
}
