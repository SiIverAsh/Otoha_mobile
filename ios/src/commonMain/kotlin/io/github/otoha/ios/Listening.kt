package io.github.otoha.ios

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private const val MAX_RECENT = 80
private const val SAVE_INTERVAL_MS = 5_000L

/** Native audio transport. All positions are relative to the current track. */
interface AudioOutput {
    fun play(url: String, title: String, artist: String, positionMs: Long, speed: Float)
    fun pause()
    fun resume()
    fun seek(positionMs: Long)
    fun changeSpeed(speed: Float)
    fun stop()
}

@Serializable
internal data class Bookmark(val work: Work, val trackId: String, val positionMs: Long)

@Serializable
internal data class Library(
    val favorites: List<Work> = emptyList(),
    val recent: List<Bookmark> = emptyList(),
    val privateMode: Boolean = false,
    val speed: Float = 1f,
    val previews: List<SavedPreview> = emptyList(),
)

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
    private val save: (String) -> Unit,
) {
    var library by mutableStateOf(initial)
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

    fun favorite(work: Work) {
        val others = library.favorites.filterNot { it.id == work.id }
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
        if (enabled) canRecord = false
        update(library.copy(privateMode = enabled))
    }

    fun clearHistory() {
        canRecord = false
        update(library.copy(recent = emptyList()))
    }

    fun select(selection: Queue, offset: Long = 0L) {
        checkpoint()
        canRecord = !library.privateMode
        start(selection, offset)
    }

    private fun start(selection: Queue, offset: Long) {
        val track = selection.current
        ready = false
        queue = selection
        error = null
        durationMs = track.durationMs
        positionMs = offset.takeIf { it >= 0 && (durationMs == 0L || it < durationMs) } ?: 0L
        playing = true
        audio.play(track.url, track.title, selection.work.circle, positionMs, library.speed)
    }

    fun progress(position: Long, duration: Long, active: Boolean) {
        if (queue == null || error != null) return
        val firstReport = !ready
        ready = true
        val paused = playing && !active
        playing = active
        positionMs = position.coerceAtLeast(0L)
        if (duration > 0) durationMs = duration
        if (firstReport || paused || kotlin.math.abs(positionMs - lastSavedMs) >= SAVE_INTERVAL_MS) checkpoint()
    }

    fun checkpoint() {
        val item = queue ?: return
        if (!canRecord || !ready || error != null) return
        lastSavedMs = positionMs
        val mark = Bookmark(item.work, item.current.id, positionMs)
        if (mark == library.recent.firstOrNull()) return
        val history = library.recent.filterNot { it.work.id == item.work.id }
        update(library.copy(recent = listOf(mark) + history.take(MAX_RECENT - 1)))
    }

    fun fail(message: String) {
        playing = false
        error = message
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
    }

    fun skip(delta: Int) {
        val item = queue ?: return
        val target = item.index + delta
        if (target in item.tracks.indices) {
            checkpoint()
            start(item.copy(index = target), 0L)
        }
    }

    fun ended() {
        val item = queue ?: return
        if (item.index < item.tracks.lastIndex) {
            skip(1)
        } else {
            playing = false
            positionMs = 0L
            audio.seek(0L)
            checkpoint()
        }
    }

    fun stop() {
        checkpoint()
        audio.stop()
        queue = null
        playing = false
        error = null
    }
}
