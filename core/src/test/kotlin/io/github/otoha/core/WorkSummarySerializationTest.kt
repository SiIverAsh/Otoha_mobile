package io.github.otoha.core

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class WorkSummarySerializationTest {
    @Test fun decodesSavedWorkWithLegacyRestrictedRating() {
        val work = Json.decodeFromString<WorkSummary>(
            """{"ref":{"source":"ASMR_ONE","id":"123456"},"title":"Saved work","rating":"RESTRICTED"}""",
        )

        assertEquals(WorkRef(SourceId.ASMR_ONE, "123456"), work.ref)
        assertEquals(ContentRating.RESTRICTED, work.rating)
    }
}
