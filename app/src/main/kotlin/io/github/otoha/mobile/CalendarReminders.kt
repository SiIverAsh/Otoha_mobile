package io.github.otoha.mobile

import android.util.Log
import io.github.otoha.core.ContentRating
import io.github.otoha.core.DlsiteAnnouncement
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

internal val releaseTimeZone: ZoneId = ZoneId.of("Asia/Tokyo")

/** A saved announcement and the status of its one-time release notice. */
@Serializable
data class CalendarBookmark(
    val announcement: DlsiteAnnouncement,
    val released: Boolean = false,
    val unread: Boolean = false,
    val checkedAtMs: Long? = null,
) {
    internal fun visible(showRestricted: Boolean): Boolean =
        showRestricted || announcement.rating == ContentRating.GENERAL
}

/** Links a result to the exact saved entry that triggered the check. */
internal data class CalendarCheck(val target: CalendarBookmark, val released: Boolean)

/** Checks only visible previews whose Japanese release window has begun. */
internal class CalendarReminderChecker(
    private val store: AppStore,
    private val load: suspend (DlsiteAnnouncement) -> Boolean,
    private val ioDispatcher: CoroutineDispatcher,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val gate = Mutex()

    /** Returns the number of failed lookups or results that could not be saved. */
    suspend fun check(force: Boolean = false): Int = withContext(ioDispatcher) {
        gate.withLock { checkPending(force) }
    }

    private suspend fun checkPending(force: Boolean): Int {
        val startedAt = now()
        val today = Instant.ofEpochMilli(startedAt).atZone(releaseTimeZone).toLocalDate()
        val checks = mutableMapOf<String, CalendarCheck>()
        var failures = 0
        for (bookmark in store.data.value.calendarBookmarks) {
            currentCoroutineContext().ensureActive()
            if (bookmark.released || !bookmark.visible(store.data.value.showRestricted)) continue
            val last = bookmark.checkedAtMs
            if (!force && last != null && startedAt - last in 0 until FOLLOW_CHECK_INTERVAL_MS) continue
            val announcement = bookmark.announcement
            if (today < announcement.earliestRelease()) continue
            try {
                checks[announcement.workNumber] = CalendarCheck(bookmark, load(announcement))
            } catch (error: IOException) {
                Log.w("CalendarReminders", "Release check failed (${error.javaClass.simpleName})")
                failures++
            }
        }
        currentCoroutineContext().ensureActive()
        if (checks.isEmpty()) return failures
        try {
            store.recordCalendarChecks(checks, startedAt)
        } catch (error: IOException) {
            Log.w("CalendarReminders", "Could not save check results (${error.javaClass.simpleName})")
            failures += checks.size
        }
        return failures
    }
}

private fun DlsiteAnnouncement.earliestRelease(): LocalDate =
    if (releaseDate.isEmpty()) YearMonth.parse(month).atDay(season) else LocalDate.parse(releaseDate)
