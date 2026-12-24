package io.github.otoha.ios

import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.datetime.LocalDate
import kotlinx.datetime.number
import kotlinx.serialization.Serializable

private const val CACHE_LIMIT = 9
private val cacheLifetime = 15.minutes
internal val seasons = mapOf(1 to "上旬", 11 to "中旬", 21 to "下旬")

@Serializable
internal enum class CalendarStore(val path: String, val label: String) {
    HOME("home", "全年龄"),
    MANIAX("maniax", "男性向"),
    GIRLS("girls", "女性向"),
    BL("bl", "BL"),
}

internal fun Library.visible(work: Announcement): Boolean =
    showRestricted || (work.store == CalendarStore.HOME && !work.restricted)

internal fun Announcement.matches(follow: Facet): Boolean = when (follow.kind) {
    FacetKind.ACTOR -> actors.any { it.equals(follow.name, ignoreCase = true) }
    FacetKind.CIRCLE -> circle.equals(follow.name, ignoreCase = true)
    FacetKind.SERIES, FacetKind.TAG -> false
}

/** DLsite gives some works a ten-day period without a specific release date. */
@Serializable
internal data class Announcement(
    val number: String,
    val title: String,
    val circle: String,
    val actors: List<String>,
    val description: String,
    val coverUrl: String?,
    val month: LocalDate,
    val season: Int,
    val date: LocalDate?,
    val store: CalendarStore = CalendarStore.HOME,
    val restricted: Boolean = false,
) {
    val url: String get() = "https://www.dlsite.com/${store.path}/announce/=/product_id/$number.html"
    val label: String
        get() {
            val day = date?.let { "${it.day}日" } ?: seasons.getValue(season)
            return "${month.year}年${month.month.number}月$day"
        }
}

internal data class CalendarResults(
    val works: List<Announcement> = emptyList(),
    val errors: List<String> = emptyList(),
    val skipped: Int = 0,
    val loading: Boolean = true,
) {
    val dated = works.filter { it.date != null }.sortedBy { it.date }
    val pending = works.filter { it.date == null }.sortedBy { it.season }
    val byDate = dated.groupBy { it.date }
}

/** Cache each period separately so a retry starts at the first unread page. */
internal class CalendarCatalog(
    private val now: () -> Instant = Clock.System::now,
    private val read: suspend (DlsitePage) -> PreviewPage,
) {
    private class Window(val started: Instant, var previous: List<Announcement>) {
        val works = mutableListOf<Announcement>()
        var next: Int? = 1
        var skipped = 0
    }

    private val cache = linkedMapOf<Triple<LocalDate, Int, CalendarStore>, Window>()

    private fun window(month: LocalDate, season: Int, store: CalendarStore, refresh: Boolean): Window {
        val key = Triple(month, season, store)
        val last = cache.remove(key)
        val started = now()
        val entry = if (last != null && !refresh && started - last.started < cacheLifetime) {
            last
        } else {
            val old = last?.let { (it.works + it.previous).distinctBy(Announcement::number) }.orEmpty()
            Window(started, old)
        }
        cache[key] = entry
        if (cache.size > CACHE_LIMIT) cache.remove(cache.keys.first())
        return entry
    }

    suspend fun load(
        month: LocalDate,
        today: LocalDate,
        refresh: Boolean,
        store: CalendarStore = CalendarStore.HOME,
        publish: (CalendarResults) -> Unit,
    ) {
        val firstSeason = if (month > today) 1 else seasons.keys.last { it <= today.day }
        val windows = seasons.keys.filter { it >= firstSeason }
            .associateWith { window(month, it, store, refresh) }
        val errors = mutableListOf<String>()
        fun publishSnapshot(loading: Boolean) {
            // New pages take precedence over stale entries, even after a date change.
            val works = (windows.values.flatMap { it.works } + windows.values.flatMap { it.previous })
                .distinctBy(Announcement::number).filter { it.date == null || it.date >= today }
            publish(CalendarResults(works, errors.toList(), windows.values.sumOf { it.skipped }, loading))
        }

        publishSnapshot(loading = true)
        for ((season, entry) in windows) {
            while (true) {
                val page = entry.next ?: break
                val result = try {
                    read(DlsitePage(month, season, page, store))
                } catch (failure: CatalogException) {
                    currentCoroutineContext().ensureActive()
                    errors += "${seasons.getValue(season)}第 $page 页 · ${failure.message}"
                    break
                }
                currentCoroutineContext().ensureActive()
                entry.works.addAll(result.works)
                entry.skipped += result.skippedCount
                entry.next = if (result.hasNext) page + 1 else null
                if (entry.next == null) entry.previous = emptyList()
                publishSnapshot(loading = true)
            }
        }
        publishSnapshot(loading = false)
    }
}
