package io.github.otoha.core

import java.net.URLEncoder
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

/** A DLsite section checked independently for new releases. */
@Serializable
enum class DlsiteStorefront(val path: String) {
    MANIAX("maniax"),
    GIRLS("girls"),
    BL("bl"),
}

/** A released voice or ASMR work found in the official DLsite catalog. */
@Serializable
data class DlsiteFollowWork(
    val workNumber: String,
    val title: String,
    val releaseDate: String,
    val url: String,
    val rating: ContentRating = ContentRating.UNKNOWN,
)

private const val MAX_FIVE_DIGIT_MAKER_ID = 99_999L
private const val MIN_EIGHT_DIGIT_MAKER_ID = 1_000_000L
private const val MAX_EIGHT_DIGIT_MAKER_ID = 99_999_999L
// Maniax can link to AIX products without a separate AIX search.
private const val AIX_STOREFRONT = "aix"
private val productStorefronts = DlsiteStorefront.entries.map { it.path } + AIX_STOREFRONT
private val adultFollowStorefronts = setOf("maniax", "girls", "bl", AIX_STOREFRONT)
private val japaneseDate = Regex("""販売日:\s*([0-9]{4})年([0-9]{1,2})月([0-9]{1,2})日""")

internal fun dlsiteMakerId(facet: FacetValue): String? {
    if (facet.source != SourceId.ASMR_ONE || facet.kind != FacetKind.CIRCLE) return null
    val id = facet.id.trim().toLongOrNull()?.takeIf { it > 0 } ?: return null
    return when {
        id <= MAX_FIVE_DIGIT_MAKER_ID -> "RG" + id.toString().padStart(5, '0')
        id in MIN_EIGHT_DIGIT_MAKER_ID..MAX_EIGHT_DIGIT_MAKER_ID -> "RG" + id.toString().padStart(8, '0')
        else -> null
    }
}

internal fun dlsiteCircleProfileUrl(makerId: String, storefront: DlsiteStorefront): HttpUrl {
    val url = "https://www.dlsite.com".toHttpUrl().newBuilder()
        .addPathSegment(storefront.path)
        .addPathSegments("circle/profile/=/order/release_d/work_type/SOU/ana_flg/off/show_type/1/per_page/50")
    dlsiteEditionLanguages.forEachIndexed { index, language ->
        url.addEncodedPathSegment("options%5B$index%5D").addPathSegment(language)
    }
    return url.addPathSegments("maker_id/$makerId.html").build()
}

internal fun dlsiteFollowUrl(facet: FacetValue, storefront: DlsiteStorefront): HttpUrl {
    val searchField = when (facet.kind) {
        FacetKind.ACTOR -> "keyword_creater"
        FacetKind.CIRCLE -> "keyword"
        FacetKind.TAG, FacetKind.SERIES -> error("DLsite 关注仅支持社团和声优")
    }
    val name = facet.name.trim()
    require(name.isNotEmpty()) { "DLsite 关注名称不能为空" }
    // DLsite rejects %20 in fsr keyword path segments with HTTP 403; use + for spaces.
    val encodedKeyword = URLEncoder.encode("\"$name\"", "UTF-8")
    val url = "https://www.dlsite.com".toHttpUrl().newBuilder()
        .addPathSegment(storefront.path)
        .addPathSegments("fsr/=/$searchField")
        .addEncodedPathSegment(encodedKeyword)
        .addPathSegments("work_type/SOU/order/release_d/ana_flg/off/show_type/1/per_page/50")
    dlsiteEditionLanguages.forEachIndexed { index, language ->
        url.addEncodedPathSegment("options%5B$index%5D").addPathSegment(language)
    }
    return url.build()
}

/**
 * Reads works from a DLsite circle profile page when the profile's maker name matches [facet].
 * Returns null if the maker ID resolves to a different circle name so the caller can fall back to keyword search.
 */
internal fun parseDlsiteCircleProfileWorks(
    html: String,
    url: HttpUrl,
    facet: FacetValue,
): List<DlsiteFollowWork>? {
    val document = Jsoup.parse(html, url.toString())
    val profileName = document.selectFirst(".prof_maker_name")?.text()?.trim().orEmpty()
    if (profileName.isEmpty()) throw SourceException("DLsite 社团主页结构已变化，请稍后重试")
    if (!profileName.equals(facet.name.trim(), ignoreCase = true)) return null

    val results = document.selectFirst("#search_result_list") ?: return emptyList()
    if (results.selectFirst(".work_not_found") != null) return emptyList()
    val cards = results.select("[data-component=search-result-list] [data-component=search-result-item]")
    if (cards.isEmpty()) throw SourceException("DLsite 社团主页的作品列表已变化，请稍后重试")
    return cards.mapNotNull { card -> parseDlsiteFollowCard(card, url, facet, checkCredit = false) }
        .distinctBy { it.workNumber }
}

/** Checks the credited maker or cast on each result, excluding title and other creator matches. */
internal fun parseDlsiteFollowWorks(html: String, url: HttpUrl, facet: FacetValue): List<DlsiteFollowWork> {
    val results = Jsoup.parse(html, url.toString()).selectFirst("#search_result_list.loading_display_open")
        ?: throw SourceException("DLsite 关注搜索结果暂不可读，请稍后重试")
    if (results.selectFirst(".work_not_found") != null) return emptyList()
    val cards = results.select("[data-component=search-result-list] [data-component=search-result-item]")
    if (cards.isEmpty()) throw SourceException("DLsite 关注搜索的作品列表已变化，请稍后重试")

    return cards.mapNotNull { card -> parseDlsiteFollowCard(card, url, facet, checkCredit = true) }
        .distinctBy { it.workNumber }
}

private fun parseDlsiteFollowCard(
    card: Element,
    url: HttpUrl,
    facet: FacetValue,
    checkCredit: Boolean,
): DlsiteFollowWork? {
    if (card.selectFirst(".expected_date") != null) return null
    if (checkCredit) {
        val creditSelector = when (facet.kind) {
            FacetKind.ACTOR -> ".maker_name .author a"
            FacetKind.CIRCLE -> ".maker_name > a[href*=/maker_id/]"
            FacetKind.TAG, FacetKind.SERIES -> error("DLsite 关注仅支持社团和声优")
        }
        val name = facet.name.trim()
        if (card.select(creditSelector).none { it.text().equals(name, ignoreCase = true) }) return null
    }

    val workNumber = AsmrOneParser.canonicalWorkNumber(card.attr("data-list_item_product_id"))
    val link = card.selectFirst("a[data-component=search-result-title-link]")
    val title = link?.text().orEmpty()
    val productUrl = link?.absUrl("href")?.toHttpUrlOrNull()
    val productPath = productUrl?.pathSegments.orEmpty()
    val salesDate = card.selectFirst(".sales_date")?.text()?.let(japaneseDate::matchEntire)
    val releaseDate = salesDate?.destructured?.let { (year, month, day) ->
        parseReleaseDate("$year-${month.padStart(2, '0')}-${day.padStart(2, '0')}")
    }.orEmpty()
    val storefront = productPath.firstOrNull()
    if (workNumber.isEmpty() || title.isEmpty() || releaseDate.isEmpty() ||
        productUrl == null || !productUrl.isHttps || productUrl.host != url.host ||
        productUrl.port != 443 || storefront !in productStorefronts ||
        productPath.drop(1) != listOf("work", "=", "product_id", "$workNumber.html")
    ) {
        throw SourceException("DLsite 关注搜索的作品资料已变化，请稍后重试")
    }
    // Adult storefronts omit the R18 icon and only badge general / R15 releases.
    val rating = when {
        card.selectFirst(".icon_GEN") != null -> ContentRating.GENERAL
        card.selectFirst(".icon_R15") != null -> ContentRating.R15
        card.selectFirst(".icon_ADL, .icon_R18") != null || storefront in adultFollowStorefronts -> ContentRating.R18
        else -> ContentRating.UNKNOWN
    }
    val cleanUrl = productUrl.newBuilder().query(null).fragment(null).build().toString()
    return DlsiteFollowWork(workNumber, title, releaseDate, cleanUrl, rating)
}
