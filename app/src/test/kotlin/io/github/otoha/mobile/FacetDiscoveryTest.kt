package io.github.otoha.mobile

import io.github.otoha.core.ContentRating
import io.github.otoha.core.FacetKind
import io.github.otoha.core.FacetValue
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkRef
import io.github.otoha.core.WorkSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class FacetDiscoveryTest {
    private val tag = FacetValue(SourceId.ASMR18, FacetKind.TAG, "tag-1", "已知标签", "https://asmr18.fans/tag/tag-1/")
    private val detail = WorkSummary(WorkRef(SourceId.ASMR18, "allages/rj123456"), "详情标题",
        coverUrl = "https://example.org/old.jpg", rating = ContentRating.GENERAL, facets = listOf(tag))

    @Test fun `matching localized tags in either direction preserves the destination query`() {
        val one = FacetValue(SourceId.ASMR_ONE, FacetKind.TAG, "496", "双声道立体声", "环绕音", "バイノーラル")
        val url = "https://asmr18.fans/genre/binaural/"
        for (label in listOf(one.name, one.queryValue, one.japaneseTagName)) {
            val archive = FacetValue(SourceId.ASMR18, FacetKind.TAG, url, label, url)
            assertSame(archive, FacetDiscovery.match(one, listOf(archive, archive.copy())))
            assertSame(one, FacetDiscovery.match(archive, listOf(one)))
        }
    }

    @Test fun `creator names ignore width case and repeated spaces but keep facet kinds distinct`() {
        val actor = FacetValue(SourceId.ASMR_ONE, FacetKind.ACTOR, "abc", " ＡＳＭＲ　 Voice ")
        val circle = actor.copy(kind = FacetKind.CIRCLE, id = "28")
        val cvUrl = "https://asmr18.fans/cv/voice/"
        val circleUrl = "https://asmr18.fans/circle/voice/"
        val voice = FacetValue(SourceId.ASMR18, FacetKind.ACTOR, cvUrl, "asmr voice", cvUrl)
        val group = FacetValue(SourceId.ASMR18, FacetKind.CIRCLE, circleUrl, "asmr voice", circleUrl)

        assertSame(voice, FacetDiscovery.match(actor, listOf(actor, group, voice)))
        assertSame(circle, FacetDiscovery.match(group, listOf(actor, circle)))
        assertNull(FacetDiscovery.match(actor, listOf(group)))
    }

    @Test fun `tag aliases apply only to tags and never match an archive URL`() {
        val one = FacetValue(SourceId.ASMR_ONE, FacetKind.TAG, "123", "掏耳")
        val archive = tag.copy(name = "耳かき")
        val actor = archive.copy(kind = FacetKind.ACTOR)
        val unrelated = one.copy(name = archive.queryValue, queryValue = "雨")

        assertSame(archive, FacetDiscovery.match(one, listOf(archive)))
        assertNull(FacetDiscovery.match(one.copy(kind = FacetKind.ACTOR), listOf(actor)))
        assertNull(FacetDiscovery.match(archive, listOf(unrelated)))
    }

    @Test fun `a series requires one distinct name match and cannot match a storefront`() {
        val url = "https://asmr18.fans/series/night/"
        val archive = FacetValue(SourceId.ASMR18, FacetKind.SERIES, url, "夜航", url)
        val one = FacetValue(SourceId.ASMR_ONE, FacetKind.SERIES, "SRI001", archive.name, "home")
        assertSame(one, FacetDiscovery.match(archive, listOf(one)))
        assertNull(FacetDiscovery.match(archive, listOf(one, one.copy(id = "SRI002"))))
        assertNull(FacetDiscovery.match(archive.copy(name = "home"), listOf(one)))
        assertNull(FacetDiscovery.match(archive, emptyList()))
    }

    @Test fun `sparse catalog refresh retains detail facets while updating all other summary fields`() {
        val incoming = detail.copy(title = "新目录标题", coverUrl = "https://example.org/new.jpg",
            rating = ContentRating.UNKNOWN, facets = emptyList())
        val merged = FacetDiscovery.merge(detail, incoming)
        assertEquals(listOf(tag), merged.facets)
        assertEquals(incoming.title, merged.title)
        assertEquals(incoming.coverUrl, merged.coverUrl)
        assertEquals(ContentRating.UNKNOWN, merged.rating)
        assertEquals(incoming, merged.copy(facets = emptyList()))
    }

    @Test fun `new nonempty facets replace obsolete discovered taxonomy links`() {
        val replacement = tag.copy(id = "tag-2", queryValue = "https://asmr18.fans/tag/tag-2/")
        val incoming = detail.copy(facets = listOf(replacement))
        assertSame(incoming, FacetDiscovery.merge(detail, incoming))
        assertEquals(listOf(replacement), FacetDiscovery.merge(detail, incoming).facets)
    }

    @Test fun `discovered facets never cross work or source identity boundaries`() {
        val anotherWork = detail.copy(ref = detail.ref.copy(id = "allages/rj654321"), facets = emptyList())
        val anotherSource = detail.copy(ref = detail.ref.copy(source = SourceId.ASMR_ONE), facets = emptyList())
        assertTrue(FacetDiscovery.merge(detail, anotherWork).facets.isEmpty())
        assertTrue(FacetDiscovery.merge(detail, anotherSource).facets.isEmpty())
    }

    @Test fun `unseen sparse work does not acquire invented facets`() {
        val incoming = detail.copy(facets = emptyList())
        assertSame(incoming, FacetDiscovery.merge(null, incoming))
        assertTrue(FacetDiscovery.merge(null, incoming).facets.isEmpty())
    }

    @Test fun `a catalog row with fresh tags retains a known series for the same work`() {
        val series = tag.copy(kind = FacetKind.SERIES, id = "series", name = "夜航")
        val known = detail.copy(facets = listOf(tag, series))
        val newTag = tag.copy(id = "new")
        val sparse = detail.copy(facets = listOf(newTag))
        assertEquals(listOf(newTag, series), FacetDiscovery.merge(known, sparse).facets)
        val corrected = sparse.copy(facets = listOf(series.copy(id = "corrected")))
        assertSame(corrected, FacetDiscovery.merge(known, corrected))
        assertSame(sparse, FacetDiscovery.merge(known.copy(ref = known.ref.copy(id = "other")), sparse))
    }
}
