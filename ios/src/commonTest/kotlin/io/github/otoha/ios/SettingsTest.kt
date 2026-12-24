package io.github.otoha.ios

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

private class RecoveryFiles : NativeFiles {
    var saved: String? = null
    var failure: String? = null
    override val version = "0.1.0"

    override fun preserveLibrary(json: String, completion: (String?) -> Unit) {
        if (failure == null) saved = json
        completion(failure)
    }

    override fun setAppearance(mode: String) = error("Unexpected theme change")
    override fun copyDiagnostics() = error("Unexpected copy")
    override fun save(json: String, backup: Boolean, completion: (String?) -> Unit) = error("Unexpected export")
    override fun readBackup(maxBytes: Int, completion: (String?, String?) -> Unit) = error("Unexpected picker")
}

class SettingsTest {
    private val circle = Facet(Source.ASMR_ONE, FacetKind.CIRCLE, "Circle", "3")
    private val work = Work("7", "Rain", "Circle", null, emptyList(), emptyList(), facets = listOf(circle))
    private val library = Library(
        favorites = listOf(work),
        recent = listOf(Bookmark(work, "track", 123L)),
        follows = listOf(circle),
        playlists = listOf(Playlist("今晚", listOf(work))),
        followNotices = listOf(FollowNotice(work, listOf(circle))),
        privateMode = true,
        theme = ThemeMode.DARK,
        floatingSubtitles = true,
        subtitleOverlayPosition = SubtitleOverlayPosition(-0.5f, 0.5f),
        translationLanguage = "zh-TW",
        mirror = "https://mirror.example.com",
    )

    @Test
    fun backupRestoresLibraryWhilePersonalReportOmitsSettings() {
        assertEquals(library, decodeBackup(library.exportBackup()))
        val report = library.exportPersonalData()
        val json = Json.parseToJsonElement(report).jsonObject
        assertEquals("今晚", json.getValue("playlists").jsonArray.single().jsonObject.text("name"))
        assertEquals("Circle", json.getValue("follows").jsonArray.single().jsonObject.text("name"))
        val saved = json.getValue("works").jsonObject.getValue(work.key).jsonObject
        assertEquals(work.workNumber, saved.text("workNumber"))
        assertFalse(library.mirror in report || "privateMode" in report)
        assertFailsWith<IllegalArgumentException> { decodeBackup(report) }
    }

    @Test
    fun restoreRejectsUnsupportedVersionsUnsafeUrlsAndMismatchedRecords() {
        val newer = library.exportBackup().replace("\"formatVersion\":1", "\"formatVersion\":2")
        assertFailsWith<IllegalArgumentException> { decodeBackup(newer) }
        val invalid = listOf(
            library.copy(mirror = "http://insecure.example"),
            library.copy(favorites = listOf(work.copy(coverUrl = "file:///private"))),
            library.copy(follows = listOf(circle.copy(kind = FacetKind.TAG))),
            library.copy(recent = listOf(Bookmark(work, "track", -1L))),
            library.copy(recent = listOf(Bookmark(work, "track", 1L, speed = 3f))),
            library.copy(favorites = listOf(work.copy(id = "allages/../", source = Source.ASMR18))),
        )
        invalid.forEach { assertFailsWith<IllegalArgumentException> { decodeBackup(it.exportBackup()) } }
    }

    @Test
    fun recoveryLeavesDamagedLibraryUntouchedUntilArchiveSucceeds() {
        val native = RecoveryFiles()
        var imported: Library? = null
        var persisted: Library? = null
        val files = AppFiles(native, unreadable = "{bad") { persisted = it }
        native.failure = "disk full"
        files.restore(library, { imported = it }) { assertEquals(native.failure, it) }
        assertEquals(null, imported)
        assertEquals(null, persisted)
        native.failure = null
        files.restore(library, { imported = it }) { assertEquals(library, persisted) }
        assertEquals("{bad", native.saved)
        assertEquals(library, imported)
    }

    @Test
    fun subtitleDragIsClampedAndKeepsItsAnchorWithoutRoomToMove() {
        val bounds = IntSize(300, 200)
        val start = SubtitleOverlayPosition()
        val moved = start.moved(Offset(50f, -75f), bounds, IntSize(100, 50))
        assertEquals(SubtitleOverlayPosition(0.5f, 0.5f), moved)
        assertEquals(moved, moved.moved(Offset(50f, 50f), bounds, bounds))
        val edge = moved.moved(Offset(500f, -500f), bounds, IntSize(100, 50))
        assertEquals(SubtitleOverlayPosition(1f, 0f), edge)
    }

    @Test
    fun updateUsesHighestUploadedIosVersionAndIgnoresAndroidAndDrafts() = runTest {
        val asset = """{"name":"Otoha-iOS-unsigned.ipa","size":123,"state":"uploaded"}"""
        val json = """[
            {"tag_name":"v99.0.0","draft":false,"prerelease":false,"assets":[$asset]},
            {"tag_name":"ios-v0.20.0","draft":true,"prerelease":false,"assets":[$asset]},
            {"tag_name":"ios-v0.15.0","draft":false,"prerelease":false,"assets":[]},
            {"tag_name":"ios-v0.10.0","draft":false,"prerelease":true,"assets":[$asset]},
            {"tag_name":"ios-v0.9.0","draft":false,"prerelease":false,"assets":[$asset]}
        ]"""
        val expected = IosRelease("0.10.0", prerelease = true, newer = true)
        assertEquals(expected, latestIosRelease("0.9.0") { json })
        assertEquals(expected.copy(newer = false), latestIosRelease("0.10.0") { json })
    }
}
