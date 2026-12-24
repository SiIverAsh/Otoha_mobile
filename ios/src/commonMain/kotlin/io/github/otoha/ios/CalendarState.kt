package io.github.otoha.ios

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.todayIn

private const val LAST_MONTH_OFFSET = 11
private val japan = TimeZone.of("Asia/Tokyo")
private val checkInterval = 30.minutes

internal enum class CalendarSection(val label: String) {
    SCHEDULE("发售预告"),
    SAVED("预告收藏"),
    NOTICES("新作提醒"),
}

/** Keep the selected month, tab and cache when switching bottom tabs. */
internal class CalendarState(
    private val fetch: suspend (String) -> String,
    parserDispatcher: CoroutineDispatcher,
) {
    val catalog = CalendarCatalog { page ->
        val html = fetch(page.url)
        withContext(parserDispatcher) { page.parse(html) }
    }
    var today by mutableStateOf(Clock.System.todayIn(japan))
        private set
    val first: LocalDate get() = LocalDate(today.year, today.month, 1)
    val last: LocalDate get() = first.plus(LAST_MONTH_OFFSET, DateTimeUnit.MONTH)
    var month by mutableStateOf(first)
        private set
    var selected by mutableStateOf<LocalDate?>(null)
        private set
    var store by mutableStateOf(CalendarStore.HOME)
    var onlyFollowing by mutableStateOf(false)
    var section by mutableStateOf(CalendarSection.SCHEDULE)
    var refreshNotices by mutableIntStateOf(0)
    var checking by mutableStateOf(false)
        private set
    var failures by mutableIntStateOf(0)
        private set

    fun chooseMonth(value: LocalDate) {
        month = value.coerceIn(first, last)
        selected = null
    }

    fun select(day: LocalDate?) {
        selected = if (day == selected) null else day
    }

    fun goToToday() {
        month = first
        selected = today
    }

    fun updateDay(day: LocalDate) {
        today = day
        if (month !in first..last) chooseMonth(month)
        if (selected?.let { it < day } == true) selected = null
    }

    suspend fun checkSaved(session: Listening, source: Catalog) {
        checking = true
        try {
            failures = checkReleases(session.library.previews.filter { session.library.visible(it.work) }, today, fetch, session::released)
            failures += checkFollows(session, source)
        } finally {
            checking = false
        }
    }
}

/** Only poll in the foreground. Japanese midnight also advances the grid. */
@Composable
internal fun MonitorReleases(state: CalendarState, session: Listening, source: Catalog) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, state) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (isActive) {
                val today = Clock.System.todayIn(japan)
                state.updateDay(today)
                val midnight = today.plus(1, DateTimeUnit.DAY).atStartOfDayIn(japan)
                delay((midnight - Clock.System.now()).coerceAtLeast(1.seconds))
            }
        }
    }
    val library = session.library
    val saved = library.previews.map { it.work }.filter(library::visible)
    LaunchedEffect(library.showRestricted) {
        if (!library.showRestricted) state.store = CalendarStore.HOME
    }
    LaunchedEffect(
        lifecycle, state.today, saved, state.refreshNotices, library.follows,
        library.showRestricted, library.mirror, session.online, session.revision,
    ) {
        if (!session.online) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (isActive) {
                state.checkSaved(session, source)
                if (saved.isEmpty() && library.follows.isEmpty()) break
                delay(checkInterval)
            }
        }
    }
}
