package io.github.otoha.mobile

import io.github.otoha.core.SourceId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkLinkParserTest {
    @Test
    fun parsesAsmr18UrlsAndRespectsCategoryRestriction() {
        val general = WorkLinkParser.parse("https://asmr18.fans/allages/rj123456")
        assertTrue(general is ParsedWorkLink.Asmr18)
        general as ParsedWorkLink.Asmr18
        assertEquals(SourceId.ASMR18, general.ref.source)
        assertEquals("allages/rj123456", general.ref.id)
        assertEquals("https://asmr18.fans/allages/rj123456/", general.ref.pageUrl)
        assertFalse(general.isRestrictedCategory)

        val restricted = WorkLinkParser.parse("https://asmr18.fans/boys/RJ01234567/") as ParsedWorkLink.Asmr18
        assertTrue(restricted.isRestrictedCategory)
    }

    @Test
    fun parsesBareRjNumbersDlsiteAndAsmrOneMirrorUrls() {
        val rj = WorkLinkParser.parse("rj00123456") as ParsedWorkLink.AsmrOne
        assertEquals("123456", rj.ref.id)

        val asmrOne = WorkLinkParser.parse("https://asmr.one/work/RJ654321") as ParsedWorkLink.AsmrOne
        assertEquals("654321", asmrOne.ref.id)

        val customMirror = WorkLinkParser.parse(
            "https://custom.mirror.example/work/rj01234567/",
            configuredAsmrOneMirror = "https://api.custom.mirror.example",
        ) as ParsedWorkLink.AsmrOne
        assertEquals("1234567", customMirror.ref.id)

        val dlsite = WorkLinkParser.parse("https://www.dlsite.com/home/work/=/product_id/RJ987654.html") as ParsedWorkLink.AsmrOne
        assertEquals("987654", dlsite.ref.id)
    }

    @Test
    fun rejectsMalformedOrUnsupportedInputs() {
        assertTrue(WorkLinkParser.parse("") is ParsedWorkLink.Invalid)
        assertTrue(WorkLinkParser.parse("RJ000000") is ParsedWorkLink.Invalid)
        assertTrue(WorkLinkParser.parse("http://asmr.one/work/RJ123456") is ParsedWorkLink.Invalid)
        assertTrue(WorkLinkParser.parse("https://example.org/work/RJ123456") is ParsedWorkLink.Invalid)
    }
}
