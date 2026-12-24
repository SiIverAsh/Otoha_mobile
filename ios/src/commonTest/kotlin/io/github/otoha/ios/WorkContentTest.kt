package io.github.otoha.ios

import com.fleeksoft.ksoup.Ksoup
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class WorkContentTest {
    @Test
    fun translationSendsOnlyNamesAndRejectsMisalignedLines() = runTest {
        val work = Work("7", "作品名", "社团", null, emptyList(), emptyList())
        val track = Track("a", "音声", "https://example.org/private", listOf("音声"), 0L, null)
        val names = WorkDetail(work, listOf(track)).names(emptyList())
        val result = translateNames(names, "en") { address ->
            assertTrue("tl=en" in address && "private" !in address)
            """[[["Title\n","作品名"],["Audio","音声"]]]"""
        }
        assertEquals(mapOf("作品名" to "Title", "音声" to "Audio"), result)
        assertFailsWith<CatalogException> { translateNames(names, "en") { """[[["Title"]]]""" } }
    }

    @Test
    fun introductionChecksTheEditionAndOnlyAllowsDlsiteArtwork() {
        val document = Ksoup.parse(
            """
            <link rel="canonical" href="https://www.dlsite.com/home/work/=/product_id/RJ123456.html">
            <div class="work_parts_container"><h3>紹介</h3><p>本文</p>
              <img src="//img.dlsite.jp/cover.jpg"><img src="https://example.org/not-allowed">
            </div>
            """.trimIndent(),
        )
        val blocks = parseDlsiteIntroduction(document, "RJ123456")
        assertEquals("https://img.dlsite.jp/cover.jpg", blocks.filterIsInstance<IntroductionBlock.Image>().single().url)
        assertTrue(blocks.contains(IntroductionBlock.Paragraph("本文")))
        assertTrue(parseDlsiteIntroduction(document, "RJ654321").isEmpty())
    }
}
