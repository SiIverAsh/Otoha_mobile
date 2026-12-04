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
