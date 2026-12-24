package io.github.otoha.mobile

import io.github.otoha.core.AudioTrack
import io.github.otoha.core.ContentRating
import io.github.otoha.core.DlsiteAnnouncement
import io.github.otoha.core.FacetKind
import io.github.otoha.core.FacetValue
import io.github.otoha.core.PlaybackSnapshot
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkRef
import io.github.otoha.core.WorkSummary
import java.io.ByteArrayOutputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonalDataExportTest {
    private val work = WorkSummary(
        ref = WorkRef(SourceId.ASMR_ONE, "7", "https://private.test/page"),
        title = "雨音「夜」",
        coverUrl = "https://private.test/cover",
        tags = listOf("雨"),
    )
    private val key = work.ref.key
    private val track = AudioTrack("id", "夜", "https://private.test/audio?token=secret")

    private fun report(personal: PersonalData): JsonObject {
        val stream = ByteArrayOutputStream()
        personal.writeExport(stream, nowMs = 123L)
        val raw = stream.toString(Charsets.UTF_8.name())
        assertFalse(raw.contains("private.test"))
        assertFalse(raw.contains("secret"))
        assertThrows(IllegalArgumentException::class.java) { PersonalDataBackupCodec.decode(raw) }
        return Json.parseToJsonElement(raw).jsonObject
    }

    @Test
    fun exportsOrderedCollectionsProgressAndOlderActivityWithoutUrlsOrSettings() {
        val older = work.copy(ref = WorkRef(SourceId.ASMR18, "7"), title = "Old")
        val otherKey = older.ref.key
        val day = "2026-12-23"
        val progress = WorkProgress(key, track.id, positionMs = 987L, updatedAtMs = 321L)
        val actor = FacetValue(SourceId.ASMR_ONE, FacetKind.ACTOR, "1", "CV", "secret")
        val preview = DlsiteAnnouncement(
            "RJ123456", "Preview", "https://private.test", "Circle", listOf("CV"), "secret",
            "https://private.test/cover", "", ContentRating.GENERAL, "2027-01", 11,
        )
        val personal = PersonalData(
            favorites = listOf(work),
            recent = listOf(work),
            snapshot = PlaybackSnapshot(work, listOf(track), 0, 987L),
            playlists = listOf(WorkPlaylist("list", "夜晚", listOf(older, work))),
            follows = listOf(FollowSubscription("actor", actor)),
            calendarBookmarks = listOf(CalendarBookmark(preview)),
            workProgress = mapOf(key to progress),
            listeningTimeMs = 6_000L,
            dailyListeningMs = mapOf(day to 5_000L, "2026-12-20" to 1_000L),
            listeningWorkIndex = ListeningWorkIndex(
                works = mapOf(otherKey to older, key to work.copy(tags = emptyList())),
                byDay = mapOf(day to mapOf(otherKey to 5_000L)),
            ),
            asmrOneApiBaseUrl = "https://private.test",
            searchHistory = listOf("secret"),
        )

        val json = report(personal)
        assertEquals("otoha-personal-data", json.getValue("format").jsonPrimitive.content)
        assertEquals(123L, json.getValue("exportedAtMs").jsonPrimitive.long)
        assertEquals(key, json.getValue("favorites").jsonArray.single().jsonPrimitive.content)
        assertEquals(key, json.getValue("recent").jsonArray.single().jsonPrimitive.content)
        assertEquals(6_000L, json.getValue("listeningTimeMs").jsonPrimitive.long)
        assertEquals(2, json.getValue("dailyListeningMs").jsonObject.size)
        val daily = json.getValue("dailyWorkListeningMs").jsonObject.getValue(day).jsonObject
        assertEquals(5_000L, daily.getValue(otherKey).jsonPrimitive.long)
        val works = json.getValue("works").jsonObject
        assertEquals("Old", works.getValue(otherKey).jsonObject.getValue("title").jsonPrimitive.content)
        assertEquals("雨", works.getValue(key).jsonObject.getValue("tags").jsonArray.single().jsonPrimitive.content)
        val saved = json.getValue("workProgress").jsonObject.getValue(key).jsonObject
        assertEquals(321L, saved.getValue("updatedAtMs").jsonPrimitive.long)
        val playlist = json.getValue("playlists").jsonArray.single().jsonObject
        assertEquals(listOf(otherKey, key), playlist.getValue("works").jsonArray.map { it.jsonPrimitive.content })
        val follow = json.getValue("follows").jsonArray.single().jsonObject
        assertEquals("CV", follow.getValue("name").jsonPrimitive.content)
        val announcement = json.getValue("calendarBookmarks").jsonArray.single().jsonObject
        assertEquals("RJ123456", announcement.getValue("workNumber").jsonPrimitive.content)
    }

    @Test
    fun exportsTheLastPositionFromALegacyQueueWithoutMedia() {
        val json = report(PersonalData(snapshot = PlaybackSnapshot(work, listOf(track), 0, 42L)))
        val progress = json.getValue("workProgress").jsonObject.getValue(key).jsonObject
        assertEquals(42L, progress.getValue("positionMs").jsonPrimitive.long)
        assertEquals("夜", progress.getValue("trackTitle").jsonPrimitive.content)
        assertFalse("snapshot" in json)
    }

    @Test
    fun emptyLibraryStillProducesAReportWithNoActivity() {
        val json = report(PersonalData())
        assertTrue(json.getValue("works").jsonObject.isEmpty())
        assertTrue(json.getValue("favorites").jsonArray.isEmpty())
        assertTrue(json.getValue("dailyListeningMs").jsonObject.isEmpty())
        assertEquals(0L, json.getValue("listeningTimeMs").jsonPrimitive.long)
    }
}
