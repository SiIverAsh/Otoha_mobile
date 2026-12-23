package io.github.otoha.mobile

import io.github.otoha.core.WorkSummary
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

private const val BACKUP_FORMAT_VERSION = 1
internal const val MAX_BACKUP_BYTES = 16 * 1024 * 1024
private const val MAX_RECENT_WORKS = 100
private const val MAX_RECENT_TAG_CLICKS = 100
private const val MAX_SEARCH_HISTORY = 20

@Serializable
internal data class PersonalDataBackup(
    val formatVersion: Int = BACKUP_FORMAT_VERSION,
    val exportedAtMs: Long,
    val data: PersonalData,
)

internal object PersonalDataBackupCodec {
    fun encode(data: PersonalData, nowMs: Long = System.currentTimeMillis()): String =
        appJson.encodeToString(PersonalDataBackup(exportedAtMs = nowMs, data = data))

    fun decode(raw: String): PersonalData {
        require(raw.toByteArray(Charsets.UTF_8).size <= MAX_BACKUP_BYTES) { "备份文件过大" }
        val backup = try {
            appJson.decodeFromString<PersonalDataBackup>(raw)
        } catch (error: Exception) {
            throw IllegalArgumentException("备份文件格式无效", error)
        }
        require(backup.formatVersion == BACKUP_FORMAT_VERSION) {
            "不支持的备份格式版本：${backup.formatVersion}"
        }
        return sanitize(backup.data)
    }

    private fun sanitize(data: PersonalData): PersonalData {
        val normalizedMirror = MirrorSettings.normalize(data.asmrOneApiBaseUrl)
        val playlists = sanitizePlaylists(data.playlists)
        val validWorkKeys = (
            data.listeningWorkIndex.works.keys +
                data.listeningWorkIndex.byDay.values.flatMap { it.keys }
            ).toHashSet()
        val works = data.listeningWorkIndex.works.filterKeys { it in validWorkKeys }
        val byDay = data.listeningWorkIndex.byDay.mapValues { (_, dayTotals) ->
            dayTotals.filterValues { it > 0L }
        }.filterValues { it.isNotEmpty() }
        val dailyTotals = data.dailyListeningMs.filterValues { it > 0L }
        val workProgress = data.workProgress.entries
            .filter { (_, entry) -> entry.positionMs >= 0L && entry.trackId.isNotBlank() }
            .sortedByDescending { it.value.updatedAtMs }
            .take(MAX_WORK_PROGRESS)
            .associate { it.key to it.value }
        val overlayPosition = data.subtitleOverlayPosition?.let { pos ->
            SubtitleOverlayPosition(
                xFraction = pos.xFraction.coerceIn(-1f, 1f),
                yFraction = pos.yFraction.coerceIn(0f, 1f),
            )
        }
        val searchHistory = data.searchHistory
            .map(String::trim)
            .filter(String::isNotEmpty)
            .distinctBy { it.lowercase() }
            .take(MAX_SEARCH_HISTORY)
        return data.copy(
            version = 1,
            favorites = data.favorites.distinctBy { it.ref.key },
            playlists = playlists,
            recent = data.recent.distinctBy { it.ref.key }.take(MAX_RECENT_WORKS),
            asmrOneApiBaseUrl = normalizedMirror,
            listeningTimeMs = data.listeningTimeMs.coerceAtLeast(0L),
            recentTagClicks = data.recentTagClicks.take(MAX_RECENT_TAG_CLICKS),
            dailyListeningMs = dailyTotals,
            listeningWorkIndex = ListeningWorkIndex(works = works, byDay = byDay),
            follows = data.follows.filter { it.facet.canFollow }.distinctBy { it.facet.key },
            calendarBookmarks = data.calendarBookmarks
                .filter { it.announcement.isValid() && (!it.unread || it.released) }
                .distinctBy { it.announcement.workNumber },
            searchHistory = searchHistory,
            subtitleOverlayPosition = overlayPosition,
            workProgress = workProgress,
        )
    }

    private fun sanitizePlaylists(playlists: List<WorkPlaylist>): List<WorkPlaylist> {
        val seenIds = mutableSetOf<String>()
        val seenNames = mutableSetOf<String>()
        return playlists.mapNotNull { playlist ->
            val id = playlist.id.trim()
            val trimmedName = playlist.name.trim().take(MAX_PLAYLIST_NAME_LENGTH)
            if (id.isEmpty() || trimmedName.isEmpty() || !seenIds.add(id)) return@mapNotNull null
            if (!seenNames.add(trimmedName.lowercase())) return@mapNotNull null
            val uniqueWorks: List<WorkSummary> = playlist.works.distinctBy { it.ref.key }
            playlist.copy(id = id, name = trimmedName, works = uniqueWorks)
        }
    }
}
