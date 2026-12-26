package io.github.otoha.mobile

import android.content.Context
import android.os.SystemClock
import android.util.AtomicFile
import android.util.Log
import io.github.otoha.core.DlsiteAnnouncement
import io.github.otoha.core.FacetKind
import io.github.otoha.core.FacetValue
import io.github.otoha.core.PlaybackSnapshot
import io.github.otoha.core.SourceId
import io.github.otoha.core.TranslationLanguage
import io.github.otoha.core.WorkSummary
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal val appJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
private const val TAG_CLICK_INTERVAL_MS = 24 * 60 * 60 * 1_000L
private const val MAX_RECENT_TAG_CLICKS = 100
private const val MAX_SEARCH_HISTORY = 20
internal const val MAX_WORK_PROGRESS = 50
internal const val MAX_PLAYLIST_NAME_LENGTH = 40

@Serializable
enum class PlaybackRepeatMode { OFF, ONE, ALL }

@Serializable
data class SubtitleOverlayPosition(val xFraction: Float, val yFraction: Float)

@Serializable
data class WorkProgress(
    val workKey: String,
    val trackId: String,
    val trackTitle: String = "",
    val directory: List<String> = emptyList(),
    val positionMs: Long,
    val durationMs: Long = 0L,
    val speed: Float = 1f,
    val updatedAtMs: Long = 0L,
)

/** A user-curated group of works, such as a themed folder or a listen-later list. */
@Serializable
data class WorkPlaylist(
    val id: String,
    val name: String,
    val works: List<WorkSummary> = emptyList(),
)

/** A tag explicitly selected by the listener and its wall-clock timestamp. */
@Serializable
data class TagClick(val tag: FacetValue, val clickedAtMs: Long)

/** Uses the local start to assign monotonic playback time to calendar days. */
private data class ListeningStart(val elapsedMs: Long, val localTime: ZonedDateTime, val work: WorkSummary?) {
    fun addUntil(nowMs: Long, pending: PendingListening) {
        var remainingMs = nowMs - elapsedMs
        var cursor = localTime
        while (remainingMs > 0L) {
            val date = cursor.toLocalDate()
            val nextDay = date.plusDays(1).atStartOfDay(cursor.zone)
            val sliceMs = minOf(remainingMs, Duration.between(cursor, nextDay).toMillis())
            pending.add(date.toString(), work, sliceMs)
            remainingMs -= sliceMs
            cursor = nextDay
        }
    }
}

/** One reusable work summary per source ID, with listening time indexed by date and work. */
@Serializable
data class ListeningWorkIndex(
    val works: Map<String, WorkSummary> = emptyMap(),
    val byDay: Map<String, Map<String, Long>> = emptyMap(),
)

private class PendingListening {
    private val days = mutableMapOf<String, MutableMap<String?, Long>>()
    private val works = mutableMapOf<String, WorkSummary>()
    val isEmpty: Boolean get() = days.isEmpty()

    fun add(day: String, work: WorkSummary?, durationMs: Long) {
        val key = work?.ref?.key
        if (work != null) works[work.ref.key] = work.forListeningIndex()
        days.getOrPut(day) { mutableMapOf() }.merge(key, durationMs, Long::plus)
    }

    fun applyTo(data: PersonalData): PersonalData {
        if (isEmpty) return data
        var total = data.listeningTimeMs
        val dailyTotals = data.dailyListeningMs.toMutableMap()
        val indexedDays = data.listeningWorkIndex.byDay.toMutableMap()
        for ((day, durations) in days) {
            val elapsed = durations.values.sum()
            total += elapsed
            dailyTotals.merge(day, elapsed, Long::plus)
            val workTotals = indexedDays[day].orEmpty().toMutableMap()
            for ((key, duration) in durations) {
                if (key != null) workTotals.merge(key, duration, Long::plus)
            }
            if (workTotals.isNotEmpty()) indexedDays[day] = workTotals
        }
        return data.copy(
            listeningTimeMs = total,
            dailyListeningMs = dailyTotals,
            listeningWorkIndex = ListeningWorkIndex(data.listeningWorkIndex.works + works, indexedDays),
        )
    }
}

@Serializable
data class PersonalData(
    val version: Int = 1,
    val favorites: List<WorkSummary> = emptyList(),
    val playlists: List<WorkPlaylist> = emptyList(),
    val recent: List<WorkSummary> = emptyList(),
    val snapshot: PlaybackSnapshot? = null,
    val showRestricted: Boolean = false,
    val asmrOneApiBaseUrl: String = "",
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val listeningTimeMs: Long = 0L,
    val recentTagClicks: List<TagClick> = emptyList(),
    val dailyListeningMs: Map<String, Long> = emptyMap(),
    val listeningWorkIndex: ListeningWorkIndex = ListeningWorkIndex(),
    val subtitleOverlayMode: SubtitleOverlayMode = SubtitleOverlayMode.OFF,
    val follows: List<FollowSubscription> = emptyList(),
    val followUpdates: List<FollowUpdate> = emptyList(),
    val repeatMode: PlaybackRepeatMode = PlaybackRepeatMode.OFF,
    val searchHistory: List<String> = emptyList(),
    val subtitleOverlayPosition: SubtitleOverlayPosition? = null,
    val workProgress: Map<String, WorkProgress> = emptyMap(),
    val translationLanguage: TranslationLanguage = TranslationLanguage.SIMPLIFIED_CHINESE,
    val calendarBookmarks: List<CalendarBookmark> = emptyList(),
)

@Serializable
private data class PersonalLibraryData(
    val version: Int = 1,
    val favorites: List<WorkSummary> = emptyList(),
    val playlists: List<WorkPlaylist> = emptyList(),
    val showRestricted: Boolean = false,
    val asmrOneApiBaseUrl: String = "",
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val recentTagClicks: List<TagClick> = emptyList(),
    val subtitleOverlayMode: SubtitleOverlayMode = SubtitleOverlayMode.OFF,
    val follows: List<FollowSubscription> = emptyList(),
    val followUpdates: List<FollowUpdate> = emptyList(),
    val repeatMode: PlaybackRepeatMode = PlaybackRepeatMode.OFF,
    val searchHistory: List<String> = emptyList(),
    val subtitleOverlayPosition: SubtitleOverlayPosition? = null,
    val translationLanguage: TranslationLanguage,
    val calendarBookmarks: List<CalendarBookmark> = emptyList(),
)

private fun PersonalData.toLibraryData(): PersonalLibraryData = PersonalLibraryData(
    version = version,
    favorites = favorites,
    playlists = playlists,
    showRestricted = showRestricted,
    asmrOneApiBaseUrl = asmrOneApiBaseUrl,
    themeMode = themeMode,
    recentTagClicks = recentTagClicks,
    subtitleOverlayMode = subtitleOverlayMode,
    follows = follows,
    followUpdates = followUpdates,
    repeatMode = repeatMode,
    searchHistory = searchHistory,
    subtitleOverlayPosition = subtitleOverlayPosition,
    translationLanguage = translationLanguage,
    calendarBookmarks = calendarBookmarks,
)

private fun PersonalData.hasPlaybackData(): Boolean =
    snapshot != null ||
        recent.isNotEmpty() ||
        listeningTimeMs > 0L ||
        dailyListeningMs.isNotEmpty() ||
        listeningWorkIndex.works.isNotEmpty() ||
        listeningWorkIndex.byDay.isNotEmpty() ||
        workProgress.isNotEmpty()

@Serializable
private data class PlaybackData(
    val snapshot: PlaybackSnapshot? = null,
    val recent: List<WorkSummary> = emptyList(),
    val listeningTimeMs: Long = 0L,
    val dailyListeningMs: Map<String, Long> = emptyMap(),
    val listeningWorkIndex: ListeningWorkIndex = ListeningWorkIndex(),
    val workProgress: Map<String, WorkProgress> = emptyMap(),
)

/** A small versioned, atomically replaced private store. Media bytes are never persisted. */
class AppStore(
    context: Context,
    private val elapsedRealtime: () -> Long = SystemClock::elapsedRealtime,
    private val currentTimeMillis: () -> Long = System::currentTimeMillis,
    private val zoneId: () -> ZoneId = ZoneId::systemDefault,
    private val checkpointExecutor: Executor = checkpointWriter,
    private val personalWriteExecutor: Executor? = null,
    private val asyncLifecycleCheckpoints: Boolean = false,
) {
    private data class Checkpoint(
        val snapshot: PlaybackSnapshot?,
        val isPlaying: Boolean,
        val elapsedMs: Long,
        val localTime: ZonedDateTime,
    )

    private val file = AtomicFile(File(context.filesDir, "personal-data.json"))
    private val playbackFile = AtomicFile(File(context.filesDir, "playback-data.json"))
    private val personalIoLock = Any()
    private var personalWriteGeneration = 0L
    private var writtenPersonalGeneration = 0L
    private var pendingPersonalWrite: Pair<Long, PersonalData>? = null
    private var personalWriteScheduled = false
    private var corruptionDetected = false
    val recoveredFromCorruption: Boolean get() = corruptionDetected

    fun consumeCorruptionNotice(): Boolean {
        val detected = corruptionDetected
        corruptionDetected = false
        return detected
    }
    private val mutableData = MutableStateFlow(read())
    val data = mutableData.asStateFlow()
    private val mutableIncognito = MutableStateFlow(false)
    val incognito = mutableIncognito.asStateFlow()
    private val mutableSleepTimer = MutableStateFlow<SleepTimer>(SleepTimer.Off)
    internal val sleepTimer = mutableSleepTimer.asStateFlow()
    private val recording = RecordingPolicy()
    private val pendingCheckpoints = ArrayDeque<Checkpoint>()
    private var listeningStart: ListeningStart? = null
    private var pendingListening = PendingListening()

    private fun read(): PersonalData {
        val personal = readStoredFile(file, PersonalData()) { raw ->
            appJson.decodeFromString<PersonalData>(raw)
        }
        val playback = readStoredFile(playbackFile, null) { raw ->
            appJson.decodeFromString<PlaybackData>(raw)
        } ?: return personal
        return personal.copy(
            snapshot = playback.snapshot,
            recent = playback.recent,
            listeningTimeMs = playback.listeningTimeMs,
            dailyListeningMs = playback.dailyListeningMs,
            listeningWorkIndex = playback.listeningWorkIndex,
            workProgress = playback.workProgress,
        )
    }

    private fun <T> readStoredFile(target: AtomicFile, fallback: T, decode: (String) -> T): T {
        val backup = File(target.baseFile.path + ".bak")
        if (!target.baseFile.exists() && !backup.exists()) return fallback
        return try {
            target.openRead().bufferedReader().use { decode(it.readText()) }
        } catch (error: Exception) {
            corruptionDetected = true
            Log.e("AppStore", "Could not read ${target.baseFile.name}; backing up corrupt file", error)
            backupCorruptFile(target.baseFile)
            backupCorruptFile(backup)
            fallback
        }
    }

    private fun backupCorruptFile(source: File) {
        if (!source.exists()) return
        val parent = source.parentFile ?: return
        val backup = File(parent, "${source.name}.corrupt-${currentTimeMillis()}")
        runCatching {
            Files.move(source.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }.onFailure { moveError ->
            Log.w("AppStore", "Could not move corrupt ${source.name} to ${backup.name}", moveError)
        }
    }

    @Synchronized
    private fun update(sync: Boolean = false, transform: (PersonalData) -> PersonalData) {
        val previous = mutableData.value
        val updated = transform(previous)
        if (updated == previous) return
        val generation = ++personalWriteGeneration
        if (sync || personalWriteExecutor == null) {
            synchronized(personalIoLock) {
                writeFile(updated)
                writtenPersonalGeneration = maxOf(writtenPersonalGeneration, generation)
            }
            pendingPersonalWrite = null
            mutableData.value = updated
        } else {
            mutableData.value = updated
            pendingPersonalWrite = generation to updated
            if (!personalWriteScheduled) {
                personalWriteScheduled = true
                personalWriteExecutor.execute(::flushPersonalWrites)
            }
        }
    }

    private fun flushPersonalWrites() {
        while (true) {
            val next = synchronized(this) {
                val pending = pendingPersonalWrite
                if (pending == null) {
                    personalWriteScheduled = false
                    return
                }
                pendingPersonalWrite = null
                pending
            }
            val (generation, snapshot) = next
            try {
                synchronized(personalIoLock) {
                    if (generation > writtenPersonalGeneration) {
                        writeFile(snapshot)
                        writtenPersonalGeneration = generation
                    }
                }
            } catch (error: IOException) {
                Log.e("AppStore", "Could not save personal library data", error)
            }
        }
    }

    private fun writeFile(updated: PersonalData) {
        if (!playbackFile.baseFile.exists() && updated.hasPlaybackData()) {
            writePlaybackFile(updated)
        }
        writeAtomicFile(file, appJson.encodeToString(updated.toLibraryData()))
    }

    private fun writePlaybackFile(updated: PersonalData) {
        val playback = PlaybackData(
            snapshot = updated.snapshot,
            recent = updated.recent,
            listeningTimeMs = updated.listeningTimeMs,
            dailyListeningMs = updated.dailyListeningMs,
            listeningWorkIndex = updated.listeningWorkIndex,
            workProgress = updated.workProgress,
        )
        writeAtomicFile(playbackFile, appJson.encodeToString(playback))
    }

    private fun writeAtomicFile(target: AtomicFile, content: String) {
        val base = target.baseFile
        val lock = fileWriteLocks.computeIfAbsent(base.absolutePath) { Any() }
        synchronized(lock) {
            base.parentFile?.mkdirs()
            val staging = File(base.parentFile, "${base.name}.new")
            var opened = false
            try {
                FileOutputStream(staging).use { stream ->
                    opened = true
                    stream.write(content.toByteArray(Charsets.UTF_8))
                    stream.fd.sync()
                }
                // Report a failed replacement to the caller instead of acknowledging a stale write.
                Files.move(staging.toPath(), base.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (error: IOException) {
                if (opened && !staging.delete() && staging.exists()) {
                    Log.w("AppStore", "Could not remove an incomplete ${base.name} write")
                }
                throw error
            }
        }
    }

    fun toggleFavorite(work: WorkSummary) = update { data ->
        data.copy(favorites = if (data.favorites.any { it.ref.key == work.ref.key })
            data.favorites.filterNot { it.ref.key == work.ref.key } else listOf(work) + data.favorites)
    }

    /** Removing a bookmark also dismisses its pending release notice. */
    internal fun setCalendarBookmarked(announcement: DlsiteAnnouncement, bookmarked: Boolean) =
        update(sync = true) { data ->
            val bookmarks = data.calendarBookmarks
            val current = bookmarks.firstOrNull { it.announcement.workNumber == announcement.workNumber }
            when {
                bookmarked && current == null -> data.copy(
                    calendarBookmarks = listOf(CalendarBookmark(announcement, released = announcement.released)) + bookmarks,
                )
                !bookmarked && current != null -> data.copy(calendarBookmarks = bookmarks - current)
                else -> data
            }
        }

    /** A missing calendar entry alone cannot prove a release or cancellation. */
    internal fun refreshCalendarBookmarks(announcements: List<DlsiteAnnouncement>) {
        if (announcements.isEmpty() || data.value.calendarBookmarks.isEmpty()) return
        val latest = announcements.associateBy { it.workNumber }
        update(sync = true) { data ->
            val bookmarks = data.calendarBookmarks.map { bookmark ->
                val previous = bookmark.announcement
                val next = latest[previous.workNumber] ?: return@map bookmark
                if (bookmark.released || next == previous || !bookmark.visible(data.showRestricted)) return@map bookmark
                if (next.released) {
                    return@map bookmark.copy(announcement = next, released = true, unread = true)
                }
                val rescheduled = next.month != previous.month || next.season != previous.season ||
                    next.releaseDate != previous.releaseDate
                bookmark.copy(announcement = next, checkedAtMs = if (rescheduled) null else bookmark.checkedAtMs)
            }
            data.copy(calendarBookmarks = bookmarks)
        }
    }

    /** Commit one check batch without reviving removed or rescheduled works. */
    internal fun recordCalendarChecks(checks: Map<String, CalendarCheck>, checkedAtMs: Long) =
        update(sync = true) { data ->
            val bookmarks = data.calendarBookmarks.map { bookmark ->
                val check = checks[bookmark.announcement.workNumber] ?: return@map bookmark
                // Removing and re-adding an identical work starts a new reminder.
                if (bookmark !== check.target || !bookmark.visible(data.showRestricted)) return@map bookmark
                bookmark.copy(released = check.released, unread = check.released, checkedAtMs = checkedAtMs)
            }
            data.copy(calendarBookmarks = bookmarks)
        }

    /** Only dismiss releases included in the currently visible selection. */
    internal fun acknowledgeCalendarReleases(workNumbers: Set<String>) = update(sync = true) { data ->
        val bookmarks = data.calendarBookmarks.map { bookmark ->
            if (!bookmark.unread || !bookmark.visible(data.showRestricted)) return@map bookmark
            if (bookmark.announcement.workNumber in workNumbers) bookmark.copy(unread = false) else bookmark
        }
        data.copy(calendarBookmarks = bookmarks)
    }

    /** Changes the follow by stable source facet ID and clears its pending notices when removed. */
    internal fun setFollowed(facet: FacetValue, followed: Boolean) = update(sync = true) { data ->
        require(facet.canFollow) { "只能关注有名称的社团和声优" }
        val existing = data.follows.firstOrNull { it.facet.key == facet.key }
        when {
            followed && existing == null -> data.copy(
                follows = listOf(FollowSubscription(UUID.randomUUID().toString(), facet)) + data.follows,
            )
            !followed && existing != null -> data.copy(
                follows = data.follows.filterNot { it.id == existing.id },
                followUpdates = data.followUpdates.mapNotNull { update ->
                    val remaining = update.facets.filterNot { it.key == facet.key }
                    if (remaining.isEmpty()) null else update.withFacets(remaining)
                },
            )
            else -> data
        }
    }

    /** Atomically commits progress and notices if the follow and its checkpoint are still current. */
    internal fun recordFollowCheck(
        target: FollowSubscription,
        feed: FollowFeed,
        mirror: String,
        checkpoint: FollowCheckpoint,
        updates: List<FollowUpdate>,
    ) = update(sync = true) { data ->
        val current = data.follows.firstOrNull { it.id == target.id } ?: return@update data
        if (current.checkpoints[feed] != target.checkpoints[feed]) return@update data
        if (feed == FollowFeed.SOURCE && current.facet.source == SourceId.ASMR_ONE && mirror != data.asmrOneApiBaseUrl) {
            return@update data
        }

        val next = current.copy(checkpoints = current.checkpoints + (feed to checkpoint))
        val pending = if (updates.isEmpty()) data.followUpdates else {
            (updates + data.followUpdates).groupBy(FollowUpdate::key).values.map { matches ->
                val facets = matches.flatMap(FollowUpdate::facets).distinctBy(FacetValue::key)
                matches.first().withFacets(facets)
            }
        }
        data.copy(follows = data.follows.map { if (it.id == next.id) next else it }, followUpdates = pending)
    }

    /** Acknowledges only the works and follows shown in a particular alert. */
    internal fun acknowledgeFollowUpdates(shown: List<FollowUpdate>) = update(sync = true) { data ->
        val shownByKey = shown.associate { item -> item.key to item.facets.mapTo(hashSetOf(), FacetValue::key) }
        val pending = data.followUpdates.mapNotNull { item ->
            val acknowledged = shownByKey[item.key] ?: return@mapNotNull item
            val remaining = item.facets.filterNot { it.key in acknowledged }
            if (remaining.isEmpty()) null else item.withFacets(remaining)
        }
        data.copy(followUpdates = pending)
    }

    /** Creates a named playlist, optionally adding the first work immediately. */
    @Synchronized
    fun createPlaylist(rawName: String, initialWork: WorkSummary? = null): WorkPlaylist {
        val name = normalizePlaylistName(rawName)
        var created: WorkPlaylist? = null
        update { data ->
            require(data.playlists.none { it.name.equals(name, ignoreCase = true) }) { "已存在同名播放列表" }
            val playlist = WorkPlaylist(
                id = UUID.randomUUID().toString(),
                name = name,
                works = listOfNotNull(initialWork),
            )
            created = playlist
            data.copy(playlists = listOf(playlist) + data.playlists)
        }
        return checkNotNull(created)
    }

    @Synchronized
    fun renamePlaylist(playlistId: String, rawName: String) {
        val name = normalizePlaylistName(rawName)
        update { data ->
            require(data.playlists.none { it.id != playlistId && it.name.equals(name, ignoreCase = true) }) {
                "已存在同名播放列表"
            }
            data.copy(
                playlists = data.playlists.map { playlist ->
                    if (playlist.id == playlistId) playlist.copy(name = name) else playlist
                },
            )
        }
    }

    fun deletePlaylist(playlistId: String) = update { data ->
        data.copy(playlists = data.playlists.filterNot { it.id == playlistId })
    }

    fun toggleWorkInPlaylist(playlistId: String, work: WorkSummary) = update { data ->
        data.copy(
            playlists = data.playlists.map { playlist ->
                if (playlist.id != playlistId) playlist
                else {
                    val exists = playlist.works.any { it.ref.key == work.ref.key }
                    val updatedWorks = if (exists) {
                        playlist.works.filterNot { it.ref.key == work.ref.key }
                    } else {
                        listOf(work) + playlist.works
                    }
                    playlist.copy(works = updatedWorks)
                }
            },
        )
    }

    fun removeWorkFromPlaylist(playlistId: String, workKey: String) = update { data ->
        data.copy(
            playlists = data.playlists.map { playlist ->
                if (playlist.id == playlistId) {
                    playlist.copy(works = playlist.works.filterNot { it.ref.key == workKey })
                } else playlist
            },
        )
    }

    fun moveWorkInPlaylist(playlistId: String, workKey: String, delta: Int) = update { data ->
        if (delta == 0) return@update data
        data.copy(
            playlists = data.playlists.map { playlist ->
                if (playlist.id != playlistId) return@map playlist
                val from = playlist.works.indexOfFirst { it.ref.key == workKey }
                if (from < 0) return@map playlist
                val to = (from + delta).coerceIn(0, playlist.works.lastIndex)
                if (from == to) return@map playlist
                val reordered = playlist.works.toMutableList()
                val moved = reordered.removeAt(from)
                reordered.add(to, moved)
                playlist.copy(works = reordered)
            },
        )
    }

    /** Fills missing dates on existing library entries without changing their order. */
    internal fun rememberReleaseDate(work: WorkSummary) {
        var playbackChanged = false
        var snapshotToWrite: PersonalData? = null
        synchronized(this) {
            val previous = mutableData.value
            fun dated(saved: WorkSummary): WorkSummary =
                if (saved.ref.key == work.ref.key && saved.releaseDate.isEmpty()) saved.copy(releaseDate = work.releaseDate)
                else saved
            val next = previous.copy(
                favorites = previous.favorites.map(::dated),
                playlists = previous.playlists.map { playlist -> playlist.copy(works = playlist.works.map(::dated)) },
                recent = previous.recent.map(::dated),
                snapshot = previous.snapshot?.let { it.copy(work = dated(it.work)) },
                listeningWorkIndex = previous.listeningWorkIndex.copy(
                    works = previous.listeningWorkIndex.works.mapValues { (_, saved) -> dated(saved) },
                ),
            )
            if (next == previous) return
            val personalChanged = next.favorites != previous.favorites || next.playlists != previous.playlists
            playbackChanged = next.recent != previous.recent ||
                next.snapshot != previous.snapshot ||
                next.listeningWorkIndex != previous.listeningWorkIndex
            mutableData.value = next
            if (personalChanged) {
                val generation = ++personalWriteGeneration
                if (personalWriteExecutor == null) {
                    synchronized(personalIoLock) {
                        writeFile(next)
                        writtenPersonalGeneration = maxOf(writtenPersonalGeneration, generation)
                    }
                } else {
                    pendingPersonalWrite = generation to next
                    if (!personalWriteScheduled) {
                        personalWriteScheduled = true
                        personalWriteExecutor.execute(::flushPersonalWrites)
                    }
                }
            }
            if (playbackChanged) snapshotToWrite = next
        }
        val playbackData = snapshotToWrite
        if (playbackChanged && playbackData != null) {
            if (asyncLifecycleCheckpoints) {
                checkpointExecutor.execute {
                    synchronized(this) {
                        try {
                            writePlaybackFile(mutableData.value)
                        } catch (error: IOException) {
                            Log.w("AppStore", "Could not save release date playback data", error)
                        }
                    }
                }
            } else {
                synchronized(this) {
                    writePlaybackFile(playbackData)
                }
            }
        }
    }

    /** Keeps at most one recommendation signal per source tag within 24 hours. */
    fun recordTagClick(tag: FacetValue) = recordTagClicks(listOf(tag))

    /** Records tags applied together in one write. */
    @Synchronized
    internal fun recordTagClicks(tags: List<FacetValue>) {
        if (tags.isEmpty() || mutableIncognito.value) return
        val nowMs = currentTimeMillis()
        val recentKeys = mutableData.value.recentTagClicks
            .filter { nowMs - it.clickedAtMs in 0L until TAG_CLICK_INTERVAL_MS }
            .mapTo(mutableSetOf()) { it.tag.key }
        val newClicks = tags.filter { it.kind == FacetKind.TAG && recentKeys.add(it.key) }
            .map { TagClick(it, nowMs) }
        if (newClicks.isEmpty()) return

        try {
            update { data ->
                val clicks = (newClicks.asReversed() + data.recentTagClicks).take(MAX_RECENT_TAG_CLICKS)
                data.copy(recentTagClicks = clicks)
            }
        } catch (error: IOException) {
            Log.w("AppStore", "Could not save a tag click", error)
        }
    }

    fun setRestricted(value: Boolean) = update { it.copy(showRestricted = value) }
    fun setThemeMode(value: ThemeMode) = update { it.copy(themeMode = value) }

    /** Saves the target language for future name translations. */
    internal fun setTranslationLanguage(language: TranslationLanguage) {
        update { it.copy(translationLanguage = language) }
    }

    /** Persists the display scope and publishes it to the playback service. */
    internal fun setSubtitleOverlayMode(mode: SubtitleOverlayMode) {
        update { it.copy(subtitleOverlayMode = mode) }
    }

    internal fun setSubtitleOverlayPosition(position: SubtitleOverlayPosition) {
        val clamped = SubtitleOverlayPosition(
            xFraction = position.xFraction.coerceIn(-1f, 1f),
            yFraction = position.yFraction.coerceIn(0f, 1f),
        )
        update { it.copy(subtitleOverlayPosition = clamped) }
    }

    internal fun setRepeatMode(mode: PlaybackRepeatMode) {
        update { it.copy(repeatMode = mode) }
    }

    internal fun recordSearchQuery(raw: String) {
        val query = raw.trim()
        if (query.isEmpty() || mutableIncognito.value) return
        update { data ->
            val next = (listOf(query) + data.searchHistory.filterNot { it.equals(query, ignoreCase = true) })
                .take(MAX_SEARCH_HISTORY)
            data.copy(searchHistory = next)
        }
    }

    internal fun removeSearchQuery(query: String) {
        update { data ->
            data.copy(searchHistory = data.searchHistory.filterNot { it == query })
        }
    }

    internal fun clearSearchHistory() {
        update { it.copy(searchHistory = emptyList()) }
    }

    fun setAsmrOneApiBaseUrl(raw: String) {
        val normalized = MirrorSettings.normalize(raw)
        update(sync = true) { it.copy(asmrOneApiBaseUrl = normalized) }
    }
    @Synchronized
    fun setIncognito(value: Boolean) {
        recording.setIncognito(value)
        mutableIncognito.value = value
        if (value) finishListening()
    }
    @Synchronized
    fun beginPlayback(): String {
        finishListening()
        return recording.beginPlayback()
    }
    @Synchronized
    fun continuePlayback(previousToken: String?): String? =
        recording.replacePlayback(previousToken)?.also { finishListening() }
    internal fun setSleepTimer(timer: SleepTimer) {
        mutableSleepTimer.value = timer
    }

    internal fun clearSleepTimer(timer: SleepTimer): Boolean =
        mutableSleepTimer.compareAndSet(timer, SleepTimer.Off)

    /** Records elapsed playback time and the resume position in the same checkpoint. */
    @Synchronized
    fun savePlayback(snapshot: PlaybackSnapshot?, queueToken: String?, isPlaying: Boolean, async: Boolean = false) {
        val canRecord = recording.canRecord(queueToken)
        enqueueCheckpoint(snapshot.takeIf { canRecord }, isPlaying = isPlaying && canRecord, async = async)
    }

    private fun finishListening() =
        enqueueCheckpoint(snapshot = null, isPlaying = false, async = asyncLifecycleCheckpoints)

    private fun enqueueCheckpoint(snapshot: PlaybackSnapshot?, isPlaying: Boolean, async: Boolean) {
        // Disk latency must not move the start or end of a listening interval.
        val localTime = Instant.ofEpochMilli(currentTimeMillis()).atZone(zoneId())
        pendingCheckpoints.addLast(Checkpoint(snapshot, isPlaying, elapsedRealtime(), localTime))
        if (!async) {
            flushCheckpoints()
        } else if (pendingCheckpoints.size == 1) {
            checkpointExecutor.execute(::flushCheckpoints)
        }
    }

    @Synchronized
    private fun flushCheckpoints() {
        while (pendingCheckpoints.isNotEmpty()) {
            val (snapshot, isPlaying, elapsedMs, localTime) = pendingCheckpoints.removeFirst()
            writeCheckpoint(snapshot, isPlaying = isPlaying, nowMs = elapsedMs, localTime = localTime)
        }
    }

    private fun writeCheckpoint(
        snapshot: PlaybackSnapshot?,
        isPlaying: Boolean,
        nowMs: Long,
        localTime: ZonedDateTime,
    ) {
        listeningStart?.addUntil(nowMs, pendingListening)
        listeningStart = if (isPlaying) {
            ListeningStart(nowMs, localTime, snapshot?.work)
        } else null
        if (pendingListening.isEmpty && snapshot == null) return

        try {
            val data = mutableData.value
            val timed = pendingListening.applyTo(data)
            val updated = if (snapshot == null) timed
            else {
                val work = snapshot.work
                val knownDate = if (work.releaseDate.isEmpty()) {
                    data.recent.firstOrNull { it.ref.key == work.ref.key }?.releaseDate.orEmpty()
                } else work.releaseDate
                val saved = if (work.releaseDate == knownDate) snapshot else snapshot.copy(work = work.copy(releaseDate = knownDate))
                val track = saved.tracks.getOrNull(saved.index)
                val updatedProgress = if (track != null && (saved.positionMs > 0L || work.ref.key in timed.workProgress)) {
                    val entry = WorkProgress(
                        workKey = work.ref.key,
                        trackId = track.id,
                        trackTitle = track.title,
                        directory = track.directory,
                        positionMs = saved.positionMs,
                        durationMs = track.durationMs,
                        speed = saved.speed,
                        updatedAtMs = currentTimeMillis(),
                    )
                    val merged = timed.workProgress + (entry.workKey to entry)
                    if (merged.size <= MAX_WORK_PROGRESS) merged else {
                        merged.entries.sortedByDescending { it.value.updatedAtMs }
                            .take(MAX_WORK_PROGRESS)
                            .associate { it.key to it.value }
                    }
                } else {
                    timed.workProgress
                }
                timed.copy(
                    snapshot = saved,
                    recent = (listOf(saved.work) + data.recent.filterNot { it.ref.key == work.ref.key }).take(100),
                    workProgress = updatedProgress,
                )
            }
            if (updated != data) {
                writePlaybackFile(updated)
                mutableData.value = updated
            }
            pendingListening = PendingListening()
        } catch (error: IOException) {
            Log.e("AppStore", "Could not save the playback checkpoint", error)
        }
    }

    @Synchronized
    fun clearHistory() {
        recording.revoke()
        pendingCheckpoints.clear()
        listeningStart = null
        pendingListening = PendingListening()
        val cleared = mutableData.value.copy(
            snapshot = null,
            recent = emptyList(),
            listeningTimeMs = 0L,
            dailyListeningMs = emptyMap(),
            listeningWorkIndex = ListeningWorkIndex(),
            recentTagClicks = emptyList(),
            workProgress = emptyMap(),
            searchHistory = emptyList(),
        )
        writePlaybackFile(cleared)
        update(sync = true) {
            cleared
        }
    }

    @Synchronized
    internal fun importPersonalData(imported: PersonalData) {
        recording.revoke()
        pendingCheckpoints.clear()
        listeningStart = null
        pendingListening = PendingListening()
        val generation = ++personalWriteGeneration
        synchronized(personalIoLock) {
            writePlaybackFile(imported)
            writeAtomicFile(file, appJson.encodeToString(imported.toLibraryData()))
            writtenPersonalGeneration = maxOf(writtenPersonalGeneration, generation)
        }
        pendingPersonalWrite = null
        mutableData.value = imported
    }

    internal companion object {
        private val fileWriteLocks = ConcurrentHashMap<String, Any>()
        val checkpointWriter = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "otoha-checkpoint-io").apply { isDaemon = true }
        }
        val personalWriter = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "otoha-personal-io").apply { isDaemon = true }
        }
    }
}

private fun WorkSummary.forListeningIndex(): WorkSummary {
    val creditFacets = facets.filter { it.kind == FacetKind.ACTOR || it.kind == FacetKind.CIRCLE }
    if (tags.isEmpty() && languageEditions.isEmpty() && creditFacets.size == facets.size) return this
    return copy(
        tags = emptyList(),
        languageEditions = emptyList(),
        facets = creditFacets,
    )
}

internal fun normalizePlaylistName(rawName: String): String {
    val trimmed = rawName.trim()
    require(trimmed.isNotEmpty()) { "请输入播放列表名称" }
    require(trimmed.length <= MAX_PLAYLIST_NAME_LENGTH) { "名称最多 $MAX_PLAYLIST_NAME_LENGTH 个字符" }
    return trimmed
}
