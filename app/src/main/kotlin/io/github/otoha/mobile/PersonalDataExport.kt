package io.github.otoha.mobile

import io.github.otoha.core.FacetKind
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkSummary
import java.io.OutputStream
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToStream

private val exportJson = Json {
    prettyPrint = true
    encodeDefaults = true
}

// Keep the report separate from restorable backups and their media URLs.
@Serializable
private data class PersonalDataExport(
    val format: String = "otoha-personal-data",
    val formatVersion: Int = 1,
    val exportedAtMs: Long,
    val favorites: List<String>,
    val recent: List<String>,
    val listeningTimeMs: Long,
    val dailyListeningMs: Map<String, Long>,
    val dailyWorkListeningMs: Map<String, Map<String, Long>>,
    val workProgress: Map<String, WorkProgress>,
    val playlists: List<ExportPlaylist>,
    val follows: List<ExportFollow>,
    val calendarBookmarks: List<ExportAnnouncement>,
    val works: Map<String, ExportWork>,
)

@Serializable
private data class ExportWork(
    val title: String,
    val workNumber: String,
    val circle: String,
    val actors: List<String>,
    val tags: List<String>,
    val releaseDate: String,
)

@Serializable
private data class ExportPlaylist(val name: String, val works: List<String>)

@Serializable
private data class ExportFollow(val source: SourceId, val kind: FacetKind, val name: String)

@Serializable
private data class ExportAnnouncement(
    val workNumber: String,
    val title: String,
    val circle: String,
    val actors: List<String>,
    val releaseDate: String,
    val month: String,
    val season: Int,
    val released: Boolean,
)

private fun PersonalData.exportWorks(): Map<String, ExportWork> = buildMap {
    fun include(work: WorkSummary) {
        this[work.ref.key] = ExportWork(
            work.title, work.workNumber, work.circle, work.actors, work.tags, work.releaseDate,
        )
    }

    // The listening index keeps older works but drops their tags.
    listeningWorkIndex.works.values.forEach(::include)
    snapshot?.work?.let(::include)
    playlists.forEach { it.works.forEach(::include) }
    recent.forEach(::include)
    favorites.forEach(::include)
}

private fun PersonalData.exportProgress(): Map<String, WorkProgress> {
    // Older libraries only stored the last position in the queue.
    val saved = snapshot ?: return workProgress
    val key = saved.work.ref.key
    if (key in workProgress) return workProgress
    val track = saved.tracks.getOrNull(saved.index) ?: return workProgress
    val progress = WorkProgress(
        workKey = key,
        trackId = track.id,
        trackTitle = track.title,
        directory = track.directory,
        positionMs = saved.positionMs,
        durationMs = track.durationMs,
        speed = saved.speed,
    )
    return workProgress + (key to progress)
}

/** Writes a UTF-8 report without closing the caller's stream. */
@OptIn(ExperimentalSerializationApi::class)
internal fun PersonalData.writeExport(output: OutputStream, nowMs: Long = System.currentTimeMillis()) {
    val report = PersonalDataExport(
        exportedAtMs = nowMs,
        favorites = favorites.map { it.ref.key },
        recent = recent.map { it.ref.key },
        listeningTimeMs = listeningTimeMs,
        dailyListeningMs = dailyListeningMs.toSortedMap(),
        dailyWorkListeningMs = listeningWorkIndex.byDay.toSortedMap(),
        workProgress = exportProgress(),
        playlists = playlists.map { playlist ->
            ExportPlaylist(playlist.name, playlist.works.map { it.ref.key })
        },
        follows = follows.map { subscription ->
            val facet = subscription.facet
            ExportFollow(facet.source, facet.kind, facet.name)
        },
        calendarBookmarks = calendarBookmarks.map { bookmark ->
            with(bookmark.announcement) {
                ExportAnnouncement(workNumber, title, circle, actors, releaseDate, month, season, bookmark.released)
            }
        },
        works = exportWorks(),
    )
    exportJson.encodeToStream(report, output)
}
