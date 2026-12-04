package io.github.otoha.mobile

import io.github.otoha.core.AudioTrack
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkDetail
import io.github.otoha.core.WorkRef
import io.github.otoha.core.WorkSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class WorkDetailCoverTest {
    private val ref = WorkRef(SourceId.ASMR_ONE, "123456")
    private val selected = WorkSummary(ref, "列表标题", coverUrl = "https://example.org/list.jpg")
    private val detail = WorkDetail(
        summary = WorkSummary(ref.copy(pageUrl = "https://asmr.one/work/123456"), "详情标题"),
        tracks = listOf(AudioTrack("track", "音轨", "https://example.org/audio.mp3")),
    )

    @Test
    fun missingDetailCoverUsesSelectedWorkCover() {
        val result = detail.withKnownCardMetadata(selected)

        assertEquals(detail.copy(summary = detail.summary.copy(coverUrl = selected.coverUrl)), result)
    }

    @Test
    fun freshDetailCoverTakesPriority() {
        val fresh = detail.copy(summary = detail.summary.copy(coverUrl = "https://example.org/detail.jpg"))

        assertSame(fresh, fresh.withKnownCardMetadata(selected))
    }

    @Test
    fun differentWorkOrSourceDoesNotSupplyCover() {
        val differentWork = selected.copy(ref = ref.copy(id = "654321"))
        val differentSource = selected.copy(ref = ref.copy(source = SourceId.ASMR18))

        assertSame(detail, detail.withKnownCardMetadata(differentWork))
        assertSame(detail, detail.withKnownCardMetadata(differentSource))
    }

    @Test
    fun absentOrBlankCoverKeepsDetailUnchanged() {
        assertSame(detail, detail.withKnownCardMetadata(null))
        assertSame(detail, detail.withKnownCardMetadata(selected.copy(coverUrl = " ")))
    }

    @Test
    fun keepsKnownReleaseDateOnlyWhenMatchingDetailHasNoDate() {
        val known = selected.copy(releaseDate = "2024-07-21")
        val fresh = detail.copy(summary = detail.summary.copy(releaseDate = "2024-08-01"))
        val differentSource = known.copy(ref = ref.copy(source = SourceId.ASMR18))

        assertEquals("2024-07-21", detail.withKnownCardMetadata(known).summary.releaseDate)
        assertEquals("2024-08-01", fresh.withKnownCardMetadata(known).summary.releaseDate)
        assertSame(detail, detail.withKnownCardMetadata(differentSource))
    }
}
