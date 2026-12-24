package io.github.otoha.ios

import kotlin.time.Clock
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal const val MAX_BACKUP_BYTES = 16 * 1024 * 1024
private const val BACKUP_FORMAT = "otoha-ios-backup"
private const val BACKUP_VERSION = 1
private val backupJson = Json { encodeDefaults = true }
private val playbackSpeeds = 0.75f..2f

@Serializable
private data class Backup(
    val format: String,
    val formatVersion: Int,
    val exportedAtMs: Long,
    val library: Library,
)

/** Preserve the complete library, including settings excluded from the report. */
internal fun Library.exportBackup(): String {
    val backup = Backup(BACKUP_FORMAT, BACKUP_VERSION, Clock.System.now().toEpochMilliseconds(), this)
    val json = backupJson.encodeToString(backup)
    require(json.encodeToByteArray().size <= MAX_BACKUP_BYTES) { "备份文件超过 16 MB。" }
    return json
}

/** Validate the entire file before offering to replace any local state. */
internal fun decodeBackup(raw: String): Library {
    require(raw.encodeToByteArray().size <= MAX_BACKUP_BYTES)
    val backup = backupJson.decodeFromString<Backup>(raw.removePrefix("\uFEFF"))
    require(backup.format == BACKUP_FORMAT && backup.formatVersion == BACKUP_VERSION)
    require(backup.exportedAtMs >= 0)
    val library = backup.library
    library.validateSettings()
    library.favorites.validateWorks()
    library.recent.map { it.work }.validateWorks()
    require(library.recent.all { it.positionMs >= 0 && it.trackId.isNotBlank() && it.speed in playbackSpeeds })
    require(library.playlists.distinctBy { it.name }.size == library.playlists.size)
    for (playlist in library.playlists) {
        require(playlist.name.isNotBlank())
        playlist.works.validateWorks()
    }
    require(library.tagVisits.all { it.kind == FacetKind.TAG && it.isValid() })
    require(library.searchHistory.all { it.isNotBlank() })
    library.validateFollows()
    library.previews.validatePreviews()
    library.activity.validate()
    return library
}

internal fun Library.validateSettings() {
    require(translationLanguage in translationLanguages && speed in playbackSpeeds)
    require(normalizeMirror(mirror) == mirror)
}

private fun List<Work>.validateWorks() {
    require(distinctBy { it.key }.size == size)
    forEach { it.validate() }
}

private fun Work.validate() {
    require(title.isNotBlank())
    require(coverUrl == null || httpsUrl(coverUrl) == coverUrl)
    require(facets.all { it.source == source && it.isValid() })
    when (source) {
        Source.ASMR_ONE -> require((id.toIntOrNull() ?: 0) > 0)
        Source.ASMR18 -> {
            require(validAsmr18Id(id) && workNumber == numberForId(id))
            require(restricted || id.startsWith("allages/"))
        }
    }
}

private fun Facet.isValid(): Boolean {
    if (name.isBlank() || id.isBlank() || queryValue.isBlank()) return false
    if (source == Source.ASMR18) return validAsmr18Facet(this)
    return when (kind) {
        FacetKind.TAG, FacetKind.CIRCLE -> (id.toLongOrNull() ?: 0) > 0L
        FacetKind.ACTOR -> oneActorId.matches(id)
        FacetKind.SERIES -> {
            seriesUrl(this, page = 1, ascending = false)
            true
        }
    }
}

private fun Library.validateFollows() {
    val keys = follows.map { it.key }.toSet()
    require(keys.size == follows.size)
    require(follows.all { (it.kind == FacetKind.ACTOR || it.kind == FacetKind.CIRCLE) && it.isValid() })
    require(followNotices.distinctBy { it.key }.size == followNotices.size)
    for (notice in followNotices) {
        require(notice.creators.isNotEmpty() && notice.creators.all { it.key in keys && it.isValid() })
        if (notice.dlsite == null) {
            notice.work.validate()
        } else {
            require(notice.productUrl() != null && notice.work.coverUrl == null)
        }
    }
}

private fun List<SavedPreview>.validatePreviews() {
    require(distinctBy { it.work.number }.size == size)
    for ((work, released, unread) in this) {
        require(!unread || released)
        require(work.title.isNotBlank() && canonicalNumber(work.number).startsWith("RJ"))
        require(work.season in seasons && work.month.day == 1 && work.month.year in 1..9999)
        val date = work.date
        if (date != null) {
            require(date.year == work.month.year && date.month == work.month.month)
            require(seasons.keys.last { it <= date.day } == work.season)
        }
        val cover = work.coverUrl
        require(cover == null || cover.startsWith("https://img.dlsite.jp/") && httpsUrl(cover) == cover)
    }
}

private fun ListeningActivity.validate() {
    for ((day, durations) in byDay) {
        require(LocalDate.parse(day).year in 1..9999)
        require(durations.all { (work, time) -> work in works && time > 0L })
    }
}
