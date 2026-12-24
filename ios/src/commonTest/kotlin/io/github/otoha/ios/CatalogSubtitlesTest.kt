package io.github.otoha.ios

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class CatalogSubtitlesTest {
    @Test
    fun subtitlesRequireSecureUrlsAndDetectTheFormatFromTheBody() = runTest {
        val catalog = Catalog { url ->
            assertEquals("https://cdn.example/123", url)
            "\uFEFF1\r\n00:00:01,500 --> 00:00:03,000\r\n<i>Moon</i>\r\n&amp; Rain"
        }
        assertFailsWith<CatalogException> { catalog.subtitles("http://cdn.example/123") }
        assertEquals(
            listOf(Cue(1_500, "Moon\n& Rain", 3_000)),
            catalog.subtitles("https://cdn.example/123"),
        )
    }

    @Test
    fun timedTextIgnoresNotesAndInvalidIntervals() {
        val cues = parseCues(
            """
                WEBVTT

                NOTE ignore
                00:00.000 --> 00:02.000
                Hidden

                00:02.000 --> 00:03.500 align:start
                Visible

                00:04.000 --> 00:03.000
                Reversed
            """.trimIndent(),
        )
        assertEquals(listOf(Cue(2_000, "Visible", 3_500)), cues)
        assertTrue(parseCues("[00:99]Invalid").isEmpty())
    }

    @Test
    fun simultaneousLyricsRespectOffsetAndBlankClears() {
        val cues = parseCues("[00:01.5][00:05.00]Rain\n[00:01.500]雨\n[00:03.00]\n[offset:-500]")
        assertEquals(
            listOf(Cue(1_000, "Rain", 2_500), Cue(1_000, "雨", 2_500), Cue(4_500, "Rain", 9_500)),
            cues,
        )
    }

    @Test
    fun assKeepsEmbeddedCommasWithCustomColumnOrder() {
        val cues = parseCues(
            """
                [Events]
                Format: Text, Start, End
                Dialogue: {\b1}Moon, rain\N雨,0:00:01.00,0:00:03.25
            """.trimIndent(),
        )
        assertEquals(listOf(Cue(1_000, "Moon, rain\n雨", 3_250)), cues)
    }
}
