package io.github.otoha.core

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class WorkSummarySerializationTest {
    @Test fun decodesSavedWorkWithLegacyRestrictedRating() {
        val work = Json.decodeFromString<WorkSummary>(
            """{"ref":{"source":"ASMR_ONE","id":"123456"},"title":"Saved work","rating":"RESTRICTED"}""",
        )

        assertEquals(WorkRef(SourceId.ASMR_ONE, "123456"), work.ref)
        assertEquals(ContentRating.RESTRICTED, work.rating)
        assertNull(work.series)
        assertEquals("", work.releaseDate)
    }

    @Test fun savedWorkRetainsItsReleaseDate() {
        val work = WorkSummary(WorkRef(SourceId.ASMR_ONE, "123456"), "Saved work", releaseDate = "2024-02-29")
        assertEquals(work.releaseDate, Json.decodeFromString<WorkSummary>(Json.encodeToString(work)).releaseDate)
    }

    @Test fun savedWorkRetainsItsSeriesAndFiltersAllowOnlyOneSeries() {
        val series = FacetValue(SourceId.ASMR_ONE, FacetKind.SERIES, "SRI001", "雨音")
        val work = WorkSummary(WorkRef(series.source, "123456"), "雨音 2", facets = listOf(series))
        assertEquals(series, Json.decodeFromString<WorkSummary>(Json.encodeToString(work)).series)
        assertThrows(IllegalArgumentException::class.java) { BrowseFilters(listOf(series, series.copy(id = "SRI002"))) }
    }
}
