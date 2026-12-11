package io.github.otoha.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.jsoup.Jsoup

internal data class DlsiteSeriesPage(val workNumbers: List<String>, val hasMore: Boolean)

private val seriesIdPattern = Regex("SRI[0-9]+")
private val seriesStorefronts = setOf("home", "maniax", "books", "soft", "pro")
// DLsite otherwise restricts the archive to Japanese and language-independent editions.
internal val dlsiteEditionLanguages = listOf(
    "JPN", "ENG", "CHI_HANS", "CHI_HANT", "KO_KR", "SPA", "GER", "FRE",
    "IND", "ITA", "POR", "SWE", "THA", "VIE", "OTL", "NM",
)

private val productJson = Json { ignoreUnknownKeys = true }

@Serializable
private data class DlsiteProductSeries(
    val workno: String,
    @SerialName("series_id") val seriesId: String? = null,
    @SerialName("series_name") val seriesName: String? = null,
)

/** Reads the edition's own series from the public DLsite product response. */
internal fun parseDlsiteSeries(body: String, workNumber: String, storefront: String): FacetValue? {
    val products = try {
        productJson.decodeFromString<List<DlsiteProductSeries>>(body)
    } catch (error: SerializationException) {
        throw SourceException("无法解析 DLsite 系列资料，请稍后重试").apply { initCause(error) }
    }
    if (products.isEmpty()) return null
    val product = products.firstOrNull { it.workno.equals(workNumber, ignoreCase = true) }
        ?: throw SourceException("DLsite 返回的作品编号与 $workNumber 不一致")
    return dlsiteSeriesFacet(product.seriesId, product.seriesName, storefront)
}

/** Matches the series lookup and archive to the edition's storefront. */
fun dlsiteStorefront(workNumber: String, rating: ContentRating): String = when (workNumber.take(2)) {
    "BJ" -> "books"
    "VJ" -> if (rating == ContentRating.GENERAL) "soft" else "pro"
    else -> if (rating == ContentRating.GENERAL) "home" else "maniax"
}

/** The product's stable DLsite ID distinguishes unrelated collections with the same title. */
internal fun dlsiteSeriesFacet(id: String?, name: String?, storefront: String): FacetValue? {
    val seriesId = id?.trim() ?: return null
    val title = name?.trim().orEmpty()
    if (!seriesIdPattern.matches(seriesId) || title.isEmpty()) return null
    return FacetValue(SourceId.ASMR_ONE, FacetKind.SERIES, seriesId, title, queryValue = storefront)
}

internal fun dlsiteSeriesUrl(series: FacetValue, page: Int, order: ReleaseOrder): HttpUrl {
    require(page > 0 && series.source == SourceId.ASMR_ONE && series.kind == FacetKind.SERIES)
    require(seriesIdPattern.matches(series.id) && series.queryValue in seriesStorefronts) { "无效的 DLsite 系列" }
    val sort = when (order) {
        ReleaseOrder.ASCENDING -> "release"
        ReleaseOrder.DESCENDING -> "release_d"
    }
    val url = "https://www.dlsite.com".toHttpUrl().newBuilder()
        .addPathSegments("${series.queryValue}/fsr/=/title_id/${series.id}/order/$sort/ana_flg/all")
    dlsiteEditionLanguages.forEachIndexed { index, language ->
        url.addEncodedPathSegment("options%5B$index%5D").addPathSegment(language)
    }
    return url.addPathSegments("from/work.series/page/$page/").build()
}

/** Reads only the series result list so sidebar recommendations cannot become album members. */
internal fun parseDlsiteSeriesPage(html: String, page: Int): DlsiteSeriesPage {
    val document = Jsoup.parse(html)
    val results = document.selectFirst("#search_result_img_box")
        ?: throw SourceException("DLsite 系列目录暂不可读，请重试")
    val cards = results.select("li[data-component=search-result-item][data-list_item_product_id]")
    if (page > 1 && cards.isEmpty()) {
        throw SourceException("DLsite 系列目录第 $page 页没有作品，请确认页码后重试")
    }
    val numbers = cards.map { card ->
        AsmrOneParser.canonicalWorkNumber(card.attr("data-list_item_product_id"))
    }.filter(String::isNotEmpty).distinct()
    val hasMore = document.select(".global_pagination .page_no a[data-value]").any { link ->
        val number = link.attr("data-value").toIntOrNull()
        number != null && number > page
    }
    return DlsiteSeriesPage(numbers, hasMore)
}
