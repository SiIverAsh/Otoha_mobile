package io.github.otoha.mobile

import io.github.otoha.core.BrowseFilters
import io.github.otoha.core.ContentRating
import io.github.otoha.core.FacetKind
import io.github.otoha.core.FacetValue
import io.github.otoha.core.ReleaseOrder
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkRef
import io.github.otoha.core.WorkSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogSelectionTest {
    private fun facet(kind: FacetKind, id: String, source: SourceId = SourceId.ASMR_ONE) =
        FacetValue(source, kind, id, "选项$id", "query-$id")

    @Test fun `saved lists preserve ties and put undated works last in both release orders`() {
        fun work(id: String, date: String = "") = WorkSummary(WorkRef(SourceId.ASMR_ONE, id), id, releaseDate = date)
        val oldest = work("old", "2025-09-30")
        val newer = work("new", "2026-01-01")
        val sameDay = work("same", newer.releaseDate)
        val missing = work("missing")
        val alsoMissing = work("also-missing")
        val works = listOf(missing, newer, oldest, alsoMissing, sameDay)

        assertEquals(works, works.sortedByReleaseDate(null))
        assertEquals(listOf(oldest, newer, sameDay, missing, alsoMissing), works.sortedByReleaseDate(ReleaseOrder.ASCENDING))
        assertEquals(listOf(newer, sameDay, oldest, missing, alsoMissing), works.sortedByReleaseDate(ReleaseOrder.DESCENDING))
    }

    @Test fun `local pages include every work once and disappear when empty`() {
        val works = (1..5).map { WorkSummary(WorkRef(SourceId.ASMR_ONE, "$it"), "作品$it") }
        val pages = (1..3).map { works.localPage(it, pageSize = 2) }
        assertEquals(listOf(2, 2, 1), pages.map { it.works.size })
        assertEquals(works, pages.flatMap { it.works })
        assertTrue(pages.first().canJumpTo(3))
        assertFalse(pages.first().canJumpTo(4))
        assertFalse(pages.last().hasMore)

        val shortened = works.take(4).localPage(requestedPage = 3, pageSize = 2)
        assertEquals(2, shortened.page)
        assertEquals(works.subList(2, 4), shortened.works)
        assertFalse(shortened.hasMore)
        val empty = emptyList<WorkSummary>().localPage(requestedPage = 2, pageSize = 2)
        assertTrue(empty.works.isEmpty())
        assertFalse(empty.canJumpTo(1))
    }

    @Test fun `ASMRone replaces one category while retaining the other two AND conditions`() {
        val tag = facet(FacetKind.TAG, "t1")
        val actor = facet(FacetKind.ACTOR, "a1")
        val circle = facet(FacetKind.CIRCLE, "c1")
        val replacement = facet(FacetKind.TAG, "t2")
        val selection = CatalogSelection().withFacet(tag).withFacet(actor).withFacet(circle).withFacet(replacement)
        assertEquals(setOf(replacement, actor, circle), selection.filters.values.toSet())
        assertFalse(selection.filters.values.contains(tag))
    }

    @Test fun `ASMRone series and tag filters can be applied in either order`() {
        val firstTag = facet(FacetKind.TAG, "t1")
        val secondTag = facet(FacetKind.TAG, "t2")
        val actor = facet(FacetKind.ACTOR, "a")
        val circle = facet(FacetKind.CIRCLE, "c")
        val series = facet(FacetKind.SERIES, "s")
        val selection = CatalogSelection().withFacet(actor).withFacet(circle)
        val album = selection.withFacet(series)
        val tagged = album.withTags(listOf(firstTag, secondTag))

        assertEquals(setOf(firstTag, secondTag, actor, circle, series), tagged.filters.values.toSet())
        assertEquals(album, tagged.withTags(emptyList()))
        assertEquals(tagged.key, selection.withTags(listOf(secondTag, firstTag)).withFacet(series).key)
    }

    @Test fun `ASMR18 combines taxonomy selections and replaces only the selected kind`() {
        val tag = facet(FacetKind.TAG, "t", SourceId.ASMR18)
        val secondTag = facet(FacetKind.TAG, "t2", SourceId.ASMR18)
        val actor = facet(FacetKind.ACTOR, "a", SourceId.ASMR18)
        val circle = facet(FacetKind.CIRCLE, "c", SourceId.ASMR18)
        val series = facet(FacetKind.SERIES, "s", SourceId.ASMR18)
        val replacement = facet(FacetKind.ACTOR, "a2", SourceId.ASMR18)
        val selection = CatalogSelection(SourceId.ASMR18).withFacet(actor).withFacet(circle).withFacet(series)
        val tagged = selection.withTags(listOf(tag, secondTag))

        assertEquals(setOf(actor, circle, series, tag, secondTag), tagged.filters.values.toSet())
        assertEquals(setOf(replacement, circle, series, tag, secondTag), tagged.withFacet(replacement).filters.values.toSet())
        assertEquals(selection, tagged.withTags(emptyList()))
        assertEquals(tagged.key, CatalogSelection(SourceId.ASMR18).withTags(listOf(secondTag, tag))
            .withFacet(series).withFacet(circle).withFacet(actor).key)
    }

    @Test fun `a facet cannot change the catalog source`() {
        val one = CatalogSelection().withFacet(facet(FacetKind.TAG, "t"))
        val eighteen = facet(FacetKind.CIRCLE, "c", SourceId.ASMR18)
        assertThrows(IllegalArgumentException::class.java) { one.withFacet(eighteen) }
    }

    @Test fun `remove and clear retain source scope without retaining removed conditions`() {
        val tag = facet(FacetKind.TAG, "t")
        val actor = facet(FacetKind.ACTOR, "a")
        val secondTag = facet(FacetKind.TAG, "t2")
        val original = CatalogSelection().withFacet(actor).withTags(listOf(tag, secondTag))
        val removed = original.without(tag)
        assertEquals(listOf(actor, secondTag), removed.filters.values)
        assertTrue(removed.cleared().filters.isEmpty)
        assertEquals(original.source, removed.cleared().source)
        assertEquals(3, original.filters.values.size)
    }

    @Test fun `browse filters reject duplicate tags and multiple voice actors`() {
        val tag = facet(FacetKind.TAG, "t")
        val actor = facet(FacetKind.ACTOR, "a")
        assertThrows(IllegalArgumentException::class.java) { BrowseFilters(listOf(tag, tag.copy(name = "Other"))) }
        assertThrows(IllegalArgumentException::class.java) { BrowseFilters(listOf(actor, facet(FacetKind.ACTOR, "a2"))) }
    }

    @Test fun `catalog keys distinguish source category and upstream query but ignore selection order`() {
        val tag = facet(FacetKind.TAG, "t")
        val actor = facet(FacetKind.ACTOR, "a")
        val first = CatalogSelection(filters = BrowseFilters(listOf(tag, actor)))
        val reordered = CatalogSelection(filters = BrowseFilters(listOf(actor, tag)))
        assertEquals(first.key, reordered.key)
        assertNotEquals(first.key, first.copy(category = "boys").key)
        assertNotEquals(first.key, CatalogSelection(SourceId.ASMR18).key)
        val changedQuery = first.copy(filters = BrowseFilters(listOf(tag.copy(queryValue = "changed"), actor)))
        assertNotEquals(first.key, changedQuery.key)
    }

    @Test fun `late A response is rejected after changing to B and back to A`() {
        val gate = CatalogRequestGate()
        val a = CatalogSelection().key
        val b = CatalogSelection().withFacet(facet(FacetKind.TAG, "b")).key
        val oldA = gate.begin(a, 0)
        gate.invalidate()
        gate.begin(b, 0)
        gate.invalidate()
        val newA = gate.begin(a, 0)
        assertFalse(gate.accepts(oldA, a, 0))
        assertTrue(gate.accepts(newA, a, 0))
        assertFalse(gate.accepts(newA, b, 0))
        assertFalse(gate.accepts(newA, a, 1))
    }

    @Test fun `safe display only shows all ages and counts every hidden rating`() {
        val ratings = listOf(
            ContentRating.GENERAL, ContentRating.R15, ContentRating.R18,
            ContentRating.RESTRICTED, ContentRating.UNKNOWN,
        )
        val works = ratings.mapIndexed { index, rating ->
            WorkSummary(WorkRef(SourceId.ASMR_ONE, "$index"), "作品$index", rating = rating)
        }
        val safe = CatalogVisibility.from(works, showRestricted = false)
        assertEquals(5, safe.loadedCount)
        assertEquals(4, safe.hiddenCount)
        assertEquals(listOf(ContentRating.GENERAL), safe.visible.map { it.rating })
        val all = CatalogVisibility.from(works, showRestricted = true)
        assertEquals(works, all.visible)
        assertEquals(0, all.hiddenCount)
    }

    @Test fun `page navigation respects boundaries and allows the failed request to be retried`() {
        val initial = CatalogUi()
        assertTrue(initial.canLoad(1))
        assertFalse(initial.canLoad(2))
        val first = CatalogUi(page = 1, hasMore = true)
        assertFalse(first.canLoad(0))
        assertTrue(first.canLoad(2))
        assertFalse(first.copy(request = CatalogUi.Request(2)).canLoad(2))
        assertTrue(first.copy(request = CatalogUi.Request(2, "timeout")).canLoad(2))
        val last = CatalogUi(page = 2)
        assertTrue(last.canLoad(1))
        assertFalse(last.canLoad(3))
    }

    @Test fun `custom navigation allows distant pages when the current page is idle`() {
        val current = CatalogUi(page = 3, hasMore = true)
        assertTrue(current.canJumpTo(1))
        assertTrue(current.canJumpTo(20))
        assertFalse(current.canJumpTo(0))
        assertFalse(current.canJumpTo(3))
        assertFalse(CatalogUi().canJumpTo(2))
        assertFalse(current.copy(request = CatalogUi.Request(20)).canJumpTo(2))

        val last = current.copy(hasMore = false)
        assertTrue(last.canJumpTo(1))
        assertFalse(last.canJumpTo(4))
    }

    @Test fun `search source reports loading failed empty and filtered pages distinctly`() {
        val hiddenWork = WorkSummary(WorkRef(SourceId.ASMR_ONE, "1"), "作品", rating = ContentRating.R15)
        val firstPage = CatalogUi(page = 1)
        assertEquals(null, CatalogUi().searchStatus(false))
        assertEquals("搜索中", CatalogUi(request = CatalogUi.Request(1)).searchStatus(false))
        assertEquals("无结果", firstPage.searchStatus(false))
        assertEquals("本页已隐藏", firstPage.copy(works = listOf(hiddenWork)).searchStatus(false))
        assertEquals("有结果", firstPage.copy(works = listOf(hiddenWork)).searchStatus(true))
        assertEquals("有结果", firstPage.copy(works = listOf(hiddenWork.copy(rating = ContentRating.GENERAL))).searchStatus(false))
        assertEquals("翻页中", firstPage.copy(request = CatalogUi.Request(2)).searchStatus(false))
        assertEquals("加载失败", firstPage.copy(request = CatalogUi.Request(2, "timeout")).searchStatus(false))
    }
}
