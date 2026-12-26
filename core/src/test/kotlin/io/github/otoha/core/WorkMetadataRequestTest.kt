package io.github.otoha.core

import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test

class WorkMetadataRequestTest {
    private val preview = DlsiteAnnouncement(
        workNumber = "RJ123456",
        title = "Preview",
        url = "https://www.dlsite.com/girls/announce/=/product_id/RJ123456.html",
        circle = "Circle",
        actors = emptyList(),
        description = "",
        coverUrl = "",
        releaseDate = "2026-12-24",
        rating = ContentRating.R18,
        month = "2026-12",
        season = 21,
    )

    @Test
    fun onlyAnActiveSaleOfTheRequestedEditionTriggersARelease() = runBlocking {
        val requests = ConcurrentLinkedQueue<String>()
        fun sale(active: Int, reserve: Boolean): String =
            """[{"workno":"RJ123456","on_sale":$active,"is_reserve_work":$reserve}]"""

        assertEquals(true, respondWith(requests, sale(1, false)).isDlsiteReleased(preview))
        assertEquals("https://www.dlsite.com/girls/api/=/product.json?workno=RJ123456&locale=ja_JP", requests.single())
        assertEquals(false, respondWith(requests, "[]").isDlsiteReleased(preview))
        assertEquals(false, respondWith(requests, sale(1, true)).isDlsiteReleased(preview))
        assertEquals(false, respondWith(requests, sale(0, false)).isDlsiteReleased(preview))
        assertEquals(false, respondWith(requests, "missing", code = 404).isDlsiteReleased(preview))
        assertFailsWith<SourceException> { respondWith(requests, "invalid").isDlsiteReleased(preview) }
        val mismatch = sale(1, false).replace("RJ123456", "RJ654321")
        assertFailsWith<SourceException> { respondWith(requests, mismatch).isDlsiteReleased(preview) }
        Unit
    }

    @Test
    fun releasedPreviewUsesTheProductPageForItsOriginalText() = runBlocking {
        val requests = ConcurrentLinkedQueue<String>()
        val productUrl = "https://www.dlsite.com/girls/work/=/product_id/RJ123456.html"
        val http = respondWith(requests, """
            <link rel="canonical" href="$productUrl">
            <section class="c-productContent"><p>発売中</p></section>
        """.trimIndent())
        assertEquals(listOf<IntroductionBlock>(IntroductionBlock.Paragraph("発売中")),
            http.getAnnouncementIntroduction(preview.onSale()))
        assertEquals(productUrl, requests.single())
    }

    @Test
    fun previewLoadsTheOriginalAnnouncementAndRejectsAnotherEdition() = runBlocking {
        val requests = ConcurrentLinkedQueue<String>()
        val page = """
            <link rel="canonical" href="${preview.url}">
            <section class="c-productContent"><p>発売予告</p><img src="//img.dlsite.jp/voice.jpg"></section>
        """.trimIndent()
        val http = respondWith(requests, page)
        assertEquals(
            listOf(IntroductionBlock.Paragraph("発売予告"), IntroductionBlock.Image("https://img.dlsite.jp/voice.jpg")),
            http.getAnnouncementIntroduction(preview),
        )
        assertEquals(preview.url, requests.single())
        val mismatch = respondWith(requests, page.replace("RJ123456", "RJ654321"))
        assertEquals(emptyList(), mismatch.getAnnouncementIntroduction(preview))
    }

    @Test
    fun introductionRequestsTheSelectedEditionAndKeepsItsIllustration() = runBlocking {
        val requests = ConcurrentLinkedQueue<String>()
        val url = "https://www.dlsite.com/home/work/=/product_id/RJ01752865.html"
        val work = WorkSummary(
            ref = WorkRef(SourceId.ASMR18, "allages/rj01752865"),
            title = "Work",
            workNumber = "rj01752865",
            originalWorkNumber = "RJ123456",
            rating = ContentRating.GENERAL,
        )
        val http = respondWith(
            requests,
            """
                <link rel="canonical" href="$url">
                <section class="c-productContent">
                    <h3>物語</h3>
                    <div class="c-productContent__text">朝<br>夜</div>
                    <img src="//img.dlsite.jp/cover.jpg">
                </section>
            """.trimIndent(),
        )

        assertEquals(
            listOf(
                IntroductionBlock.Heading("物語"),
                IntroductionBlock.Paragraph("朝\n夜"),
                IntroductionBlock.Image("https://img.dlsite.jp/cover.jpg"),
            ),
            http.getWorkIntroduction(work),
        )
        assertEquals(listOf(url), requests.toList())
    }

    @Test
    fun introductionSeparatesMissingWorksFromRetryableFailures() = runBlocking {
        val requests = ConcurrentLinkedQueue<String>()
        val work = WorkSummary(WorkRef(SourceId.ASMR_ONE, "123456"), "Work", "RJ123456")
        val missing = respondWith(requests, "Missing", code = 404)
        assertEquals(emptyList(), missing.getWorkIntroduction(work.copy(workNumber = "../RJ123456")))
        assertEquals(emptyList(), requests.toList())
        assertEquals(emptyList(), missing.getWorkIntroduction(work))
        assertEquals(listOf("https://www.dlsite.com/maniax/work/=/product_id/RJ123456.html"), requests.toList())

        val unavailable = respondWith(requests, "Unavailable", code = 503)
        assertEquals(503, assertFailsWith<SourceException> { unavailable.getWorkIntroduction(work) }.status)
    }

    @Test
    fun sourceWorkUsesOneNativePageRequestWhenAnOldFavoriteHasNoWorkNumber() = runBlocking {
        val requests = ConcurrentLinkedQueue<String>()
        val html = "<h1>Work</h1><div id=post-tag><a href='/illustrator/name/'>Artist</a></div>"
        val http = respondWith(requests, html)
        val work = WorkSummary(WorkRef(SourceId.ASMR18, "allages/rj01752865"), "Work")

        assertEquals(listOf("Artist"), http.getWorkMetadata(work)?.illustrators)
        assertEquals(listOf("https://asmr18.fans/allages/rj01752865/"), requests.toList())
    }

    @Test
    fun asmrOneWorksUseTheEditionNumberAndCorrespondingStorefront() = runBlocking {
        for ((number, rating, section) in listOf(
            Triple("RJ123456", ContentRating.GENERAL, "home"),
            Triple("RJ123456", ContentRating.R18, "maniax"),
            Triple("VJ123456", ContentRating.GENERAL, "soft"),
            Triple("VJ123456", ContentRating.RESTRICTED, "pro"),
            Triple("BJ123456", ContentRating.UNKNOWN, "books"),
        )) {
            val requests = ConcurrentLinkedQueue<String>()
            val http = respondWith(requests, """[{"workno":"$number","creaters":{"illust_by":[{"name":"Artist"}]}}]""")
            val work = WorkSummary(WorkRef(SourceId.ASMR_ONE, "111111"), "Work", number, rating = rating)

            assertEquals(listOf("Artist"), http.getWorkMetadata(work)?.illustrators)
            assertEquals(
                listOf("https://www.dlsite.com/$section/api/=/product.json?workno=$number&locale=ja_JP"),
                requests.toList(),
            )
        }
    }

    @Test
    fun malformedIdentifiersNeverFetchAndOnlyMissingProductsAreTreatedAsAbsent() = runBlocking {
        val requests = ConcurrentLinkedQueue<String>()
        val missing = respondWith(requests, "missing", code = 404)
        val oldWork = WorkSummary(WorkRef(SourceId.ASMR_ONE, "RJ01752865"), "Work")
        assertNull(missing.getWorkMetadata(oldWork.copy(ref = WorkRef(SourceId.ASMR_ONE, "123456"))))
        assertNull(missing.getWorkMetadata(oldWork.copy(ref = WorkRef(SourceId.ASMR18, "not-a-work"))))
        assertEquals(emptyList(), requests.toList())
        assertNull(missing.getWorkMetadata(oldWork))
        assertEquals(1, requests.size)
        val unavailable = respondWith(requests, "unavailable", code = 503)
        assertEquals(503, assertFailsWith<SourceException> { unavailable.getWorkMetadata(oldWork) }.status)
        val denied = respondWith(requests, "<title>Just a moment...</title>", code = 404)
        assertEquals(true, assertFailsWith<SourceException> { denied.getWorkMetadata(oldWork) }.challenge)
    }

    private fun respondWith(requests: ConcurrentLinkedQueue<String>, body: String, code: Int = 200): SourceHttp {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request.url.toString()
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code)
                .message("Test response").body(body.toResponseBody()).build()
        }.build()
        return SourceHttp(client)
    }
}
