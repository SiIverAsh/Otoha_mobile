package io.github.otoha.core

import org.junit.Assert.assertEquals
import org.junit.Test

class Asmr18DescriptionChaptersTest {
    @Test fun splitsTheOnlyPlaybackVersionAtTheStartsInTheWorkDescription() {
        val details = parse(
            """
            <div class="entry-content">
              <h2>トラックリスト</h2>
              <p>00:00 Intro<br>【12:34】Main<br>Ending（１：０２：０３）</p>
            </div>
            """.trimIndent(),
        )

        assertEquals(listOf("Intro", "Main", "Ending"), details.tracks.map { it.title })
        assertEquals(listOf(0L, 754_000L, 3_723_000L), details.tracks.map { it.clipStartMs })
        assertEquals(listOf(754_000L, 2_969_000L, 0L), details.tracks.map { it.durationMs })
    }

    @Test fun readsSeparateTimestampAndTitleCellsInTheWorkDescription() {
        val details = parse(
            """
            <div class="entry-content">
              <table><tr><th>開始時間</th><th>タイトル</th></tr>
              <tr><td>00:00</td><td>Intro</td></tr><tr><td>03:30</td><td>Main</td></tr></table>
            </div>
            """.trimIndent(),
        )

        assertEquals(listOf("Intro", "Main"), details.tracks.map { it.title })
        assertEquals(listOf(0L, 210_000L), details.tracks.map { it.clipStartMs })
    }

    @Test fun rejectsDurationListsAndConflictingStarts() {
        val invalid = listOf(
            "Intro (12:34)<br>Main (12:50)",
            "00:00 Intro<br>12:50 Main<br>12:34 Ending",
            "00:00 Intro<br>12:34 Main<br>12:34 Ending",
        )
        for (lines in invalid) {
            val track = parse("""<div class="entry-content"><p>$lines</p></div>""").tracks.single()
            assertEquals(null, track.clipStartMs)
        }
    }

    @Test fun doesNotReadTimestampedCommentsAsWorkChapters() {
        val details = parse("""<section id="comments"><p>00:00 Intro<br>12:34 Main</p></section>""")

        assertEquals(listOf(null), details.tracks.map { it.clipStartMs })
    }

    private fun parse(description: String): WorkDetail =
        Asmr18Parser.parseWork(
            "https://asmr18.fans/allages/rj123456/",
            """
            <h1>Album</h1>
            <div class="tab_content" id="file1_content">
              <script>const src='https://cdn3.cloudintech.net/file/RJ123456/full.m3u8';</script>
            </div>
            $description
            """.trimIndent(),
        )
}
