package io.github.otoha.ios

import kotlin.time.Clock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private val exportJson = Json {
    prettyPrint = true
    encodeDefaults = true
}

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
    val workProgress: Map<String, ExportProgress>,
    val playlists: List<ExportPlaylist>,
    val follows: List<ExportFollow>,
    val calendarBookmarks: List<ExportAnnouncement>,
    val works: Map<String, ExportWork>,
)

@Serializable
private data class ExportProgress(val workKey: String, val trackId: String, val positionMs: Long)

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
private data class ExportFollow(val source: Source, val kind: FacetKind, val name: String)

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

/** Only include portable metadata, never cover or playback URLs. */
internal fun Library.exportPersonalData(nowMs: Long = Clock.System.now().toEpochMilliseconds()): String {
    val daily = activity.byDay.mapValues { (_, totals) -> totals.values.sum() }
    val works = buildMap {
        fun include(work: Work) {
            put(work.key, ExportWork(work.title, work.workNumber, work.circle, work.voices, work.tags, work.releaseDate))
        }

        for ((key, work) in activity.works) {
            val number = numberForId(key.substringAfter(':'))
            put(key, ExportWork(work.title, number, work.circle, work.actors, work.tags, releaseDate = ""))
        }
        playlists.forEach { it.works.forEach(::include) }
        recent.forEach { include(it.work) }
        favorites.forEach(::include)
    }
    val report = PersonalDataExport(
        exportedAtMs = nowMs,
        favorites = favorites.map { it.key },
        recent = recent.map { it.work.key },
        listeningTimeMs = daily.values.sum(),
        dailyListeningMs = daily,
        dailyWorkListeningMs = activity.byDay,
        workProgress = recent.associate { it.work.key to ExportProgress(it.work.key, it.trackId, it.positionMs) },
        playlists = playlists.map { list -> ExportPlaylist(list.name, list.works.map { it.key }) },
        follows = follows.map { ExportFollow(it.source, it.kind, it.name) },
        calendarBookmarks = previews.map { preview ->
            val work = preview.work
            ExportAnnouncement(
                work.number, work.title, work.circle, work.actors, work.date?.toString().orEmpty(),
                work.month.toString().substringBeforeLast('-'), work.season, preview.released,
            )
        },
        works = works,
    )
    return exportJson.encodeToString(report)
}
