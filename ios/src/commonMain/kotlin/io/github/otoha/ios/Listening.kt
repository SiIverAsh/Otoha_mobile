package io.github.otoha.ios

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.time.TimeSource
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private const val MAX_SEARCHES = 20
internal const val MAX_PLAYLIST_NAME_LENGTH = 40
private const val MAX_TAG_VISITS = 100
private const val MAX_RECENT = 80
private const val SAVE_INTERVAL_MS = 5_000L

/** Native audio transport. All positions are relative to the current track. */
interface AudioOutput {
    fun play(
        url: String, title: String, artist: String, positionMs: Long,
        startMs: Long, durationMs: Long, speed: Float,
    )
    fun pause()
    fun resume()
    fun seek(positionMs: Long)
    fun changeSpeed(speed: Float)
    fun stop()
}

@Serializable
internal data class Bookmark(
    val work: Work,
    val trackId: String,
    val positionMs: Long,
    val speed: Float = 1f,
)

@Serializable
internal data class Playlist(val name: String, val works: List<Work> = emptyList())

@Serializable
internal data class Library(
    val favorites: List<Work> = emptyList(),
    val recent: List<Bookmark> = emptyList(),
    val privateMode: Boolean = false,
    val speed: Float = 1f,
    val previews: List<SavedPreview> = emptyList(),
    val activity: ListeningActivity = ListeningActivity(),
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val showRestricted: Boolean = false,
    val mirror: String = "",
    val translationLanguage: String = "zh-CN",
    val floatingSubtitles: Boolean = false,
    val subtitleOverlayPosition: SubtitleOverlayPosition? = null,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val follows: List<Facet> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val tagVisits: List<Facet> = emptyList(),
    val searchHistory: List<String> = emptyList(),
    val followNotices: List<FollowNotice> = emptyList(),
    val followHeads: Map<String, List<String>> = emptyMap(),
) {
    fun visible(work: Work): Boolean = showRestricted || !work.restricted
}

@Serializable
internal enum class RepeatMode(val label: String) { OFF("顺序播放"), ONE("单曲循环"), ALL("列表循环") }

internal enum class Sleep(val label: String, val minutes: Int = 0) {
    OFF("关闭"), FIFTEEN("15 分钟", 15), THIRTY("30 分钟", 30),
    HOUR("60 分钟", 60), TRACK("本曲结束"), WORK("本作品结束"),
}

internal data class Queue(val work: Work, val tracks: List<Track>, val index: Int) {
    val current: Track get() = tracks[index]
}

/** Refresh URLs on every reopening, keeping different editions separate. */
internal fun WorkDetail.queueFor(trackId: String): Queue? {
    val track = tracks.firstOrNull { it.id == trackId } ?: return null
    val siblings = tracks.filter { it.directory == track.directory }
    return Queue(work, siblings, siblings.indexOf(track))
}

internal class Listening(
    private val audio: AudioOutput,
    initial: Library,
    private val timer: ListeningTimer = ListeningTimer(),
    private val save: (String) -> Unit,
) {
    var library by mutableStateOf(initial)
        private set
    var online by mutableStateOf(true)
    var revision by mutableStateOf(0)
        private set
    var queue by mutableStateOf<Queue?>(null)
        private set
    var positionMs by mutableStateOf(0L)
        private set
    var durationMs by mutableStateOf(0L)
        private set
    var playing by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    // Once revoked, only a new user selection may start recording again.
    private var canRecord = false
    private var ready = false
    private var lastSavedMs = 0L

    private fun update(next: Library) {
        library = next
        save(Json.encodeToString(next))
    }

    var sleep by mutableStateOf(Sleep.OFF)
        private set
    private var sleepStart = TimeSource.Monotonic.markNow()

    fun setTimer(mode: Sleep) {
        sleepStart = TimeSource.Monotonic.markNow()
        sleep = mode
    }

    fun remainingSeconds(): Long = (sleep.minutes * 60L - sleepStart.elapsedNow().inWholeSeconds).coerceAtLeast(0L)

    fun checkSleep() {
        if (sleep.minutes == 0 || remainingSeconds() > 0) return
        setTimer(Sleep.OFF)
        if (playing) audio.pause()
    }

    fun preferences(transform: (Library) -> Library) {
        val next = transform(library)
        if (queue?.work?.let(next::visible) == false) {
            stop()
            update(next.copy(recent = library.recent, activity = library.activity))
        } else {
            update(next)
        }
    }

    fun restore(library: Library) {
        stop()
        timer.reset()
        revision++
        update(library)
    }

    fun search(keyword: String) {
        val term = keyword.trim()
        if (term.isEmpty() || library.privateMode) return
        val terms = listOf(term) + (library.searchHistory - term)
        update(library.copy(searchHistory = terms.take(MAX_SEARCHES)))
    }

    fun removeSearch(keyword: String) = update(library.copy(searchHistory = library.searchHistory - keyword))

    fun clearSearches() = update(library.copy(searchHistory = emptyList()))

    fun visit(facet: Facet) {
        if (facet.kind != FacetKind.TAG || library.privateMode) return
        update(library.copy(tagVisits = (listOf(facet) + library.tagVisits).take(MAX_TAG_VISITS)))
    }

    fun follow(facet: Facet) {
        val remaining = library.follows.filterNot { it.key == facet.key }
        if (remaining.size == library.follows.size) {
            update(library.copy(follows = listOf(facet) + remaining))
            return
        }
        val notices = library.followNotices.mapNotNull { notice ->
            val creators = notice.creators.filterNot { it.key == facet.key }
            if (creators.isEmpty()) null else notice.copy(creators = creators)
        }
        update(library.copy(
            follows = remaining,
            followNotices = notices,
            followHeads = library.followHeads.filterKeys { !it.startsWith("${facet.key}|") },
        ))
    }

    fun savePlaylist(previous: String?, name: String, work: Work? = null): Boolean {
        val title = name.trim()
        if (title.length !in 1..MAX_PLAYLIST_NAME_LENGTH || library.playlists.any { it.name == title && title != previous }) return false
        val next = if (previous == null) {
            listOf(Playlist(title, listOfNotNull(work))) + library.playlists
        } else {
            library.playlists.map { if (it.name == previous) it.copy(name = title) else it }
        }
        update(library.copy(playlists = next))
        return true
    }

    fun deletePlaylist(name: String) {
        update(library.copy(playlists = library.playlists.filterNot { it.name == name }))
    }

    fun toggleInPlaylist(name: String, work: Work) {
        val next = library.playlists.map { playlist ->
            if (playlist.name != name) return@map playlist
            val others = playlist.works.filterNot { it.key == work.key }
            val works = if (others.size == playlist.works.size) listOf(work) + others else others
            playlist.copy(works = works)
        }
        update(library.copy(playlists = next))
    }

    fun favorite(work: Work) {
        val others = library.favorites.filterNot { it.key == work.key }
        val next = if (others.size == library.favorites.size) listOf(work) + others else others
        update(library.copy(favorites = next))
    }

    fun togglePreview(work: Announcement) {
        val current = library.previews
        val others = current.filterNot { it.work.number == work.number }
        val next = if (current.size == others.size) listOf(SavedPreview(work)) + others else others
        update(library.copy(previews = next))
    }

    fun refreshPreviews(works: List<Announcement>) {
        if (library.previews.isEmpty()) return
        val latest = works.associateBy(Announcement::number)
        val next = library.previews.map { saved ->
            val work = latest[saved.work.number]
            if (work != null && !saved.released && work != saved.work) saved.copy(work = work) else saved
        }
        if (next != library.previews) update(library.copy(previews = next))
    }

    fun released(target: SavedPreview) {
        // A late lookup cannot mark a removed or rescheduled preview.
        val next = library.previews.map {
            if (it === target) it.copy(released = true, unread = true) else it
        }
        if (next != library.previews) update(library.copy(previews = next))
    }

    fun markRead(number: String) {
        val next = library.previews.map {
            if (it.work.number == number && it.unread) it.copy(unread = false) else it
        }
        if (next != library.previews) update(library.copy(previews = next))
    }

    fun privacy(enabled: Boolean) {
        if (enabled) {
            saveProgress(listening = false)
            canRecord = false
        }
        update(library.copy(privateMode = enabled))
    }

    fun clearHistory() {
        canRecord = false
        timer.reset()
        update(library.copy(recent = emptyList(), activity = ListeningActivity(), tagVisits = emptyList(), searchHistory = emptyList()))
    }

    fun resume(selection: Queue, mark: Bookmark) {
        if (!library.visible(selection.work)) return
        saveProgress(listening = false)
        val rate = mark.speed
        if (rate != library.speed) update(library.copy(speed = rate))
        canRecord = !library.privateMode
        start(selection, mark.positionMs)
    }

    fun select(selection: Queue, offset: Long = 0L) {
        if (!library.visible(selection.work)) return
        saveProgress(listening = false)
        canRecord = !library.privateMode
        start(selection, offset)
    }

    private fun start(selection: Queue, offset: Long) {
        val track = selection.current
        if (sleep == Sleep.WORK && queue?.work?.key != selection.work.key ||
            sleep == Sleep.TRACK && queue?.current?.id != track.id
        ) setTimer(Sleep.OFF)
        ready = false
        queue = selection
        error = null
        durationMs = track.durationMs
        positionMs = offset.takeIf { it >= 0 && (durationMs == 0L || it < durationMs) } ?: 0L
        playing = true
        audio.play(
            track.url, track.title, selection.work.circle, positionMs,
            track.startMs, if (track.isHls) track.durationMs else 0L, library.speed,
        )
    }

    fun progress(position: Long, duration: Long, active: Boolean, audible: Boolean = active) {
        if (queue == null || error != null) return
        val firstReport = !ready
        ready = true
        val paused = playing && !active
        playing = active
        positionMs = position.coerceAtLeast(0L)
        if (duration > 0) durationMs = duration
        val intervalReached = kotlin.math.abs(positionMs - lastSavedMs) >= SAVE_INTERVAL_MS
        if (firstReport || paused || timer.running != audible || intervalReached) {
            saveProgress(listening = audible)
        }
        checkSleep()
    }

    fun checkpoint() = saveProgress(listening = timer.running)

    private fun saveProgress(listening: Boolean) {
        val item = queue ?: return
        if (!canRecord || !ready || error != null) return
        val activity = timer.checkpoint(library.activity, item.work, listening = listening)
        lastSavedMs = positionMs
        val mark = Bookmark(item.work, item.current.id, positionMs, library.speed)
        if (mark == library.recent.firstOrNull() && activity === library.activity) return
        val history = library.recent.filterNot { it.work.key == item.work.key }
        update(library.copy(recent = listOf(mark) + history.take(MAX_RECENT - 1), activity = activity))
    }

    fun fail(message: String) {
        saveProgress(listening = false)
        playing = false
        error = message
    }

    var refreshing by mutableStateOf(false)
        private set

    /** Reopen an expired stream without authorizing a new history entry. */
    suspend fun retry(catalog: Catalog) {
        val item = queue ?: return
        if (refreshing || error == null) return
        refreshing = true
        try {
            val detail = catalog.detail(item.work, library.showRestricted)
            if (queue !== item) return
            val refreshed = detail.queueFor(item.current.id)
            if (refreshed == null) error = "音轨已变化，请重新打开作品" else start(refreshed, positionMs)
        } catch (failure: CatalogException) {
            if (queue === item) error = failure.message
        } finally {
            refreshing = false
        }
    }

    fun toggle() {
        val item = queue ?: return
        when {
            error != null -> start(item, positionMs)
            playing -> audio.pause()
            else -> audio.resume()
        }
    }

    fun seek(position: Long) {
        if (durationMs > 0 && error == null) audio.seek(position.coerceIn(0L, durationMs))
    }

    fun speed(value: Float) {
        audio.changeSpeed(value)
        update(library.copy(speed = value))
        saveProgress(listening = timer.running)
    }

    fun skip(delta: Int) {
        val item = queue ?: return
        val target = item.index + delta
        if (target in item.tracks.indices) {
            saveProgress(listening = false)
            start(item.copy(index = target), 0L)
        }
    }

    fun ended() {
        val item = queue ?: return
        val endTimer = sleep == Sleep.TRACK || sleep == Sleep.WORK
        if (!endTimer && library.repeatMode == RepeatMode.ONE) {
            skip(0)
        } else if (sleep != Sleep.TRACK && item.index < item.tracks.lastIndex) {
            skip(1)
        } else if (!endTimer && library.repeatMode == RepeatMode.ALL) {
            skip(-item.index)
        } else {
            if (sleep == Sleep.TRACK || sleep == Sleep.WORK) setTimer(Sleep.OFF)
            playing = false
            positionMs = 0L
            saveProgress(listening = false)
            audio.seek(0L)
        }
    }

    fun stop() {
        saveProgress(listening = false)
        setTimer(Sleep.OFF)
        audio.stop()
        queue = null
        playing = false
        error = null
    }
}
