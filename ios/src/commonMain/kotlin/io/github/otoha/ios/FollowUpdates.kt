package io.github.otoha.ios

import com.fleeksoft.ksoup.Ksoup
import io.ktor.http.encodeURLQueryComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

private const val PAGE_LIMIT = 5
private const val HISTORY_LIMIT = 512
private const val MAX_CHECKS = 3
private val productLink = Regex(
    """https://www\.dlsite\.com/(maniax|girls|bl|aix)/work/=/product_id/(RJ[0-9]{6,8})\.html""",
)

@Serializable
internal data class FollowNotice(
    val work: Work,
    val creators: List<Facet>,
    val dlsite: String? = null,
    val unread: Boolean = true,
) {
    val key: String get() = if (dlsite == null) work.key else "DLSITE:${work.workNumber}"

    fun productUrl(): String? = dlsite?.takeIf {
        productLink.matchEntire(it)?.groupValues?.get(2) == work.workNumber
    }
}

private fun dlsiteSearch(facet: Facet, store: CalendarStore): String {
    val field = if (facet.kind == FacetKind.ACTOR) "keyword_creater" else "keyword"
    val name = "\"${facet.name.trim()}\"".encodeURLQueryComponent(encodeFull = true).replace("%20", "+")
    return buildString {
        append("https://www.dlsite.com/${store.path}/fsr/=/$field/$name/")
        append("work_type/SOU/order/release_d/ana_flg/off/show_type/1/per_page/50")
        editionLanguages.forEachIndexed { index, language -> append("/options%5B$index%5D/$language") }
    }
}

internal fun followReleases(html: String, url: String, facet: Facet): List<FollowNotice> {
    val results = Ksoup.parse(html, url).selectFirst("#search_result_list.loading_display_open")
        ?: throw CatalogException("DLsite 关注搜索结果暂不可读")
    if (results.selectFirst(".work_not_found") != null) return emptyList()
    val cards = results.select("[data-component=search-result-list] [data-component=search-result-item]")
    if (cards.isEmpty()) throw CatalogException("DLsite 关注搜索的作品列表已变化")
    return cards.mapNotNull { card ->
        if (card.selectFirst(".expected_date") != null) return@mapNotNull null
        val circle = card.selectFirst(".maker_name > a[href*=/maker_id/]")?.text().orEmpty()
        val actors = card.select(".maker_name .author a").map { it.text() }
        val names = if (facet.kind == FacetKind.ACTOR) actors else listOf(circle)
        if (names.none { it.equals(facet.name, ignoreCase = true) }) return@mapNotNull null
        val link = card.selectFirst("a[data-component=search-result-title-link]")
            ?: throw CatalogException("DLsite 新作缺少链接")
        val path = link.absUrl("href").substringBefore('?').substringBefore('#')
        val number = card.attr("data-list_item_product_id").uppercase()
        if (productLink.matchEntire(path)?.groupValues?.get(2) != number || link.text().isBlank()) {
            throw CatalogException("DLsite 新作编号与链接不符")
        }
        val work = Work(
            number, link.text(), circle, null, actors, emptyList(), source = facet.source,
            restricted = card.selectFirst(".icon_GEN") == null, workNumber = number,
        )
        FollowNotice(work, listOf(facet), path)
    }.distinctBy { it.key }
}

private suspend fun sourceReleases(
    catalog: Catalog, facet: Facet, restricted: Boolean, previous: List<String>?,
): List<FollowNotice> {
    val results = mutableListOf<FollowNotice>()
    for (page in 1..PAGE_LIMIT) {
        val batch = catalog.followedWorks(facet, page, restricted)
        results += batch.works.map { FollowNotice(it, listOf(facet)) }
        if (!batch.hasMore || previous == null || batch.works.any { it.key in previous }) break
    }
    return results.distinctBy { it.key }
}

/** The first read establishes a baseline. Failed feeds keep their old cursor. */
internal fun Library.checkedFeed(key: String, items: List<FollowNotice>): Library {
    val previous = followHeads[key]
    val ids = (items.map { it.key } + previous.orEmpty()).distinct().take(HISTORY_LIMIT)
    val notices = followNotices.associateByTo(linkedMapOf()) { it.key }
    if (previous != null) {
        items.filterNot { it.key in previous }.forEach { item ->
            val old = notices[item.key]
            notices[item.key] = if (old == null) item else old.copy(
                creators = (old.creators + item.creators).distinctBy { it.key },
            )
        }
    }
    return copy(
        followHeads = followHeads + (key to ids),
        followNotices = notices.values.toList().takeLast(HISTORY_LIMIT),
    )
}

internal suspend fun checkFollows(session: Listening, catalog: Catalog): Int = coroutineScope {
    val library = session.library
    val permits = Semaphore(MAX_CHECKS)
    val stores = CalendarStore.entries.filter { library.showRestricted && it != CalendarStore.HOME }
    val checks = library.follows.flatMap { facet ->
        (listOf(null) + stores).map { store ->
            async {
                val key = "${facet.key}|${store?.path ?: "source:${library.showRestricted}"}"
                try {
                    val works = permits.withPermit {
                        if (store == null) {
                            sourceReleases(catalog, facet, library.showRestricted, library.followHeads[key])
                        } else {
                            val url = dlsiteSearch(facet, store)
                            val html = catalog.requestText(url)
                            withContext(Dispatchers.Default) { followReleases(html, url, facet) }
                        }
                    }
                    key to works
                } catch (_: CatalogException) {
                    null
                }
            }
        }
    }.awaitAll()
    val fresh = checks.filterNotNull()
    val initial = session.library
    if (library.follows == initial.follows && library.showRestricted == initial.showRestricted) {
        val next = fresh.fold(initial) { current, (key, items) -> current.checkedFeed(key, items) }
        if (next != initial) session.preferences { next }
    }
    checks.size - fresh.size
}
