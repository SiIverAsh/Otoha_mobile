package io.github.otoha.core

import java.time.YearMonth
import java.time.format.DateTimeParseException
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

private val calendarStorefronts = setOf("home", "maniax", "girls", "bl")
private val seasonNames = mapOf(1 to "上旬", 11 to "中旬", 21 to "下旬")
private val expectedDate = Regex("""([0-9]{4})年([0-9]{1,2})月([0-9]{1,2}日|[上中下]旬)\s*発売予定""")
private val announcementNumber = Regex("""RJ(?:[0-9]{6}|[0-9]{8})""")
private const val MAX_CALENDAR_PAGES = 100

/**
 * A voice work announced for [month] (yyyy-MM) on DLsite.
 * [season] is the first day of the published period (1, 11 or 21).
 * [releaseDate] is yyyy-MM-dd or empty for an approximate date.
 * DLsite replaces the scheduled date with a sale label for [released] works.
 */
@Serializable
data class DlsiteAnnouncement(
    val workNumber: String,
    val title: String,
    val url: String,
    val circle: String,
    val actors: List<String>,
    val description: String,
    val coverUrl: String,
    val releaseDate: String,
    val rating: ContentRating,
    val month: String,
    val season: Int,
    val released: Boolean = false,
) {
    val productUrl: String get() = url.replace("/announce/", "/work/")
    val detailUrl: String get() = if (released) productUrl else url

    /** Apply a confirmed sale without presenting a scheduled date as the actual release day. */
    fun onSale(): DlsiteAnnouncement = if (released) this else copy(releaseDate = "", released = true)

    /** Checks an imported edition's dates and external links. */
    fun isValid(): Boolean {
        if (!announcementNumber.matches(workNumber) || title.isBlank() || season !in seasonNames) return false
        if (calendarStorefronts.none { url == announcementUrl(it, workNumber) }) return false
        if (coverUrl.isNotEmpty() && !isCalendarCover(coverUrl)) return false
        val period = try {
            YearMonth.parse(month)
        } catch (_: DateTimeParseException) {
            return false
        }
        if (period.year !in 1..9999) return false
        if (released && releaseDate.isNotEmpty()) return false
        if (releaseDate.isEmpty()) return true
        val day = releaseDate.takeLast(2).toIntOrNull() ?: return false
        if (!period.isValidDay(day) || period.atDay(day).toString() != releaseDate) return false
        return season == seasonNames.keys.last { it <= day }
    }
}

private fun announcementUrl(storefront: String, number: String): String =
    "https://www.dlsite.com/$storefront/announce/=/product_id/$number.html"

private fun isCalendarCover(value: String): Boolean {
    val url = value.toHttpUrlOrNull() ?: return false
    if (!url.isHttps || url.host != "img.dlsite.jp" || url.port != 443) return false
    return url.username.isEmpty() && url.password.isEmpty()
}

/** One validated result page. [skippedCount] counts only malformed cards. */
data class DlsiteCalendarPage(
    val announcements: List<DlsiteAnnouncement>,
    val hasNext: Boolean,
    val skippedCount: Int = 0,
)

/** Generates page URLs locally for one storefront and period. */
internal class DlsiteCalendarQuery(
    private val month: YearMonth,
    private val storefront: String,
    private val season: Int,
) {
    init {
        require(storefront in calendarStorefronts) { "不支持的 DLsite 日历分区" }
        require(month.year in 1..9999 && season in seasonNames) { "无效的 DLsite 预告月份或旬" }
    }

    private val seasonName = seasonNames.getValue(season)
    private val monthLabel = "${month.year}年${month.monthValue.toString().padStart(2, '0')}月"

    fun url(page: Int): HttpUrl {
        require(page in 1..MAX_CALENDAR_PAGES) { "无效的 DLsite 预告页码" }
        val period = season.toString().padStart(2, '0')
        val base = "https://www.dlsite.com/$storefront/announce/list/="
        val path = "$base/year/${month.year}/mon/${month.monthValue}/season/$period"
        return (if (page == 1) path else "$path/page/$page").toHttpUrl()
    }

    fun parse(html: String, page: Int): DlsiteCalendarPage {
        val document = Jsoup.parse(html, url(page).toString())
        if (page == 1 && document.selectFirst("#main_inner .title_message_only")?.text() == "販売予定作品はありません") {
            return DlsiteCalendarPage(emptyList(), hasNext = false)
        }
        val wrapper = document.getElementById("ana_work_wrapper") ?: throw SourceException("无法读取 DLsite 发售预告")
        val heading = wrapper.selectFirst(".work_update")?.text().orEmpty()
        if (!heading.startsWith("$monthLabel$seasonName")) throw SourceException("DLsite 返回了其他月份或旬的预告")
        val cards = wrapper.select(".n_worklist_item")
        if (cards.isEmpty()) throw SourceException("DLsite 预告列表结构已变化")
        val hasNext = hasNextPage(wrapper, page)
        val works = mutableListOf<DlsiteAnnouncement>()
        var skippedCount = 0
        var firstError: SourceException? = null
        for (card in cards) {
            try {
                val work = parseCard(card) ?: continue
                works += work
            } catch (error: SourceException) {
                skippedCount++
                if (firstError == null) firstError = error
            }
        }
        // A page can consist of non-audio works and one malformed preview.
        // Only reject the entire list if no card could be parsed.
        if (skippedCount == cards.size && firstError != null) throw firstError
        return DlsiteCalendarPage(works, hasNext, skippedCount)
    }

    private fun hasNextPage(wrapper: Element, page: Int): Boolean {
        val pager = wrapper.selectFirst(".global_pagination .page_no")
        // A single page can still include an empty pagination table.
        if (page == 1 && (pager == null || (pager.childrenSize() == 0 && !pager.hasText()))) return false
        val current = pager?.selectFirst("strong")?.text()?.toIntOrNull()
        if (pager == null || current != page) throw SourceException("DLsite 预告页码与请求不一致")
        val links = pager.select("a[data-value]").mapNotNull { it.attr("data-value").toIntOrNull() }
        if (links.isEmpty()) throw SourceException("无法读取 DLsite 预告分页")
        if (links.none { it > page }) return false
        if (page >= MAX_CALENDAR_PAGES || page + 1 !in links) throw SourceException("DLsite 预告分页异常")
        return true
    }

    private fun parseCard(card: Element): DlsiteAnnouncement? {
        val category = card.selectFirst(".work_category") ?: throw SourceException("DLsite 预告缺少作品类型")
        if (!category.hasClass("type_SOU")) return null
        val expected = card.selectFirst(".expected_date")?.text() ?: throw SourceException("DLsite 预告缺少预计发售日")
        // DLsite keeps on-sale and postponed works in the original period.
        val onSale = expected == "販売中"
        if (expected.endsWith("未定")) return null
        val date = if (onSale) "" else parseDate(expected)
        val link = card.selectFirst(".work_name > a[href]") ?: throw SourceException("DLsite 预告缺少作品链接")
        val url = link.absUrl("href")
        val number = url.substringAfterLast('/').removeSuffix(".html")
        if (url != announcementUrl(storefront, number)) throw SourceException("DLsite 预告链接与分区不符")
        val actors = card.select(".maker_name .author a").map { it.text() }.filter(String::isNotBlank).distinct()
        val cover = card.selectFirst(".work_thumb_inner > img")
        val imageAttribute = if (cover?.hasAttr("data-src") == true) "data-src" else "src"
        val coverUrl = cover?.absUrl(imageAttribute)?.takeUnless {
            it.startsWith("https://www.dlsite.com/images/web/") && it.endsWith("/no_img_main.gif")
        }
        val announcement = DlsiteAnnouncement(
            workNumber = number,
            title = link.text(),
            url = url,
            circle = card.selectFirst(".maker_name > a")?.text().orEmpty(),
            actors = actors,
            description = card.selectFirst(".work_text")?.text().orEmpty(),
            coverUrl = coverUrl.orEmpty(),
            releaseDate = date,
            rating = when {
                card.selectFirst(".icon_R15") != null -> ContentRating.R15
                card.selectFirst(".icon_ADL, .icon_R18") != null -> ContentRating.R18
                storefront == "home" || card.selectFirst(".icon_GEN") != null -> ContentRating.GENERAL
                else -> ContentRating.R18
            },
            month = month.toString(),
            season = season,
            released = onSale,
        )
        if (!announcement.isValid()) throw SourceException("DLsite 预告作品资料无效")
        return announcement
    }

    private fun parseDate(label: String): String {
        val match = expectedDate.matchEntire(label) ?: throw SourceException("无法识别 DLsite 预计发售日")
        val (year, monthNumber, day) = match.destructured
        if (year.toInt() != month.year || monthNumber.toInt() != month.monthValue) {
            throw SourceException("DLsite 预计发售月份与请求不一致")
        }
        if (day == seasonName) return ""
        val dayNumber = day.removeSuffix("日").toIntOrNull() ?: throw SourceException("DLsite 预计发售旬与请求不一致")
        if (!month.isValidDay(dayNumber)) throw SourceException("DLsite 预计发售日期无效")
        return month.atDay(dayNumber).toString()
    }
}
