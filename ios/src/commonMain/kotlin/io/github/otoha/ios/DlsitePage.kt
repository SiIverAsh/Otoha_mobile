package io.github.otoha.ios

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Element
import kotlinx.datetime.LocalDate
import kotlinx.datetime.number

private const val MAX_PAGES = 100
private val expectedDate = Regex("""([0-9]{4})年([0-9]{1,2})月([0-9]{1,2}日|[上中下]旬)\s*発売予定""")
private val workNumber = Regex("""RJ(?:[0-9]{6}|[0-9]{8})""")

internal data class PreviewPage(
    val works: List<Announcement>,
    val hasNext: Boolean,
    val skippedCount: Int = 0,
)

/** One page in a ten-day DLsite period, scoped to the chosen storefront. */
internal class DlsitePage(
    val month: LocalDate, val season: Int, val page: Int, val store: CalendarStore = CalendarStore.HOME,
) {
    private val base = "https://www.dlsite.com/${store.path}/announce"
    init {
        require(month.day == 1 && month.year in 1..9999 && season in seasons) { "无效的 DLsite 预告月份或旬" }
        require(page in 1..MAX_PAGES) { "无效的 DLsite 预告页码" }
    }

    private val period = seasons.getValue(season)
    private val heading = "${month.year}年${month.month.number.toString().padStart(2, '0')}月$period"

    val url: String = buildString {
        append("$base/list/=/year/${month.year}/mon/${month.month.number}/season/")
        append(season.toString().padStart(2, '0'))
        if (page > 1) append("/page/$page")
    }

    fun parse(html: String): PreviewPage {
        val document = Ksoup.parse(html, url)
        if (page == 1 && document.selectFirst("#main_inner .title_message_only")?.text() == "販売予定作品はありません") {
            return PreviewPage(emptyList(), hasNext = false)
        }
        val wrapper = document.getElementById("ana_work_wrapper") ?: throw CatalogException("无法读取 DLsite 发售预告")
        if (!wrapper.selectFirst(".work_update")?.text().orEmpty().startsWith(heading)) {
            throw CatalogException("DLsite 返回了其他月份或旬的预告")
        }
        val cards = wrapper.select(".n_worklist_item")
        if (cards.isEmpty()) throw CatalogException("DLsite 预告列表结构已变化")
        val hasNext = hasNextPage(wrapper)
        var skipped = 0
        val works = cards.mapNotNull { card ->
            try {
                parseCard(card)
            } catch (error: CatalogException) {
                skipped++
                if (skipped == cards.size) throw error
                null
            }
        }
        return PreviewPage(works, hasNext, skipped)
    }

    private fun hasNextPage(wrapper: Element): Boolean {
        val pager = wrapper.selectFirst(".global_pagination .page_no")
        if (page == 1 && (pager == null || (pager.childrenSize() == 0 && !pager.hasText()))) return false
        if (pager == null || pager.selectFirst("strong")?.text()?.toIntOrNull() != page) {
            throw CatalogException("DLsite 预告页码与请求不一致")
        }
        // Only trust the page numbers. The next URL is always built locally.
        val links = pager.select("a[data-value]").mapNotNull { it.attr("data-value").toIntOrNull() }
        if (links.isEmpty()) throw CatalogException("无法读取 DLsite 预告分页")
        if (links.none { it > page }) return false
        if (page >= MAX_PAGES || page + 1 !in links) throw CatalogException("DLsite 预告分页异常")
        return true
    }

    private fun parseCard(card: Element): Announcement? {
        val category = card.selectFirst(".work_category") ?: throw CatalogException("DLsite 预告缺少作品类型")
        if (!category.hasClass("type_SOU")) return null
        val restricted = card.selectFirst(".icon_R15, .icon_ADL, .icon_R18") != null
        if (store == CalendarStore.HOME && restricted) return null
        val expected = card.selectFirst(".expected_date")?.text() ?: throw CatalogException("DLsite 预告缺少预计发售日")
        if (expected == "販売中" || expected.endsWith("未定")) return null
        val link = card.selectFirst(".work_name > a[href]") ?: throw CatalogException("DLsite 预告缺少作品链接")
        val address = link.absUrl("href")
        val number = address.substringAfterLast('/').removeSuffix(".html")
        if (!workNumber.matches(number) || address != "$base/=/product_id/$number.html") {
            throw CatalogException("DLsite 预告链接与分区不符")
        }
        val title = link.text().ifBlank { throw CatalogException("DLsite 预告缺少标题") }
        return Announcement(
            number = number,
            title = title,
            circle = card.selectFirst(".maker_name > a")?.text().orEmpty(),
            actors = card.select(".maker_name .author a").map { it.text() }.filter(String::isNotBlank).distinct(),
            description = card.selectFirst(".work_text")?.text().orEmpty(),
            coverUrl = card.selectFirst(".work_thumb_inner > img")?.previewCover(),
            month = month,
            season = season,
            date = parseDate(expected),
            store = store,
            restricted = restricted || store != CalendarStore.HOME,
        )
    }

    private fun parseDate(label: String): LocalDate? {
        val match = expectedDate.matchEntire(label) ?: throw CatalogException("无法识别 DLsite 预计发售日")
        val (year, number, day) = match.destructured
        if (year.toInt() != month.year || number.toInt() != month.month.number) {
            throw CatalogException("DLsite 预计发售月份与请求不一致")
        }
        if (day == period) return null
        val exact = day.removeSuffix("日").toIntOrNull()
        if (exact == null || seasons.keys.lastOrNull { it <= exact } != season) {
            throw CatalogException("DLsite 预计发售旬与请求不一致")
        }
        return try {
            LocalDate(month.year, month.month, exact)
        } catch (error: IllegalArgumentException) {
            throw CatalogException("DLsite 预计发售日期无效", error)
        }
    }
}

private fun Element.previewCover(): String? {
    val image = absUrl(if (hasAttr("data-src")) "data-src" else "src")
    if (image.startsWith("https://www.dlsite.com/images/web/") && image.endsWith("/no_img_main.gif")) return null
    if (!image.startsWith("https://img.dlsite.jp/")) throw CatalogException("DLsite 预告封面地址无效")
    return image
}
