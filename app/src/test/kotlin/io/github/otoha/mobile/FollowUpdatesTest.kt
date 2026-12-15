package io.github.otoha.mobile

import android.content.ContextWrapper
import io.github.otoha.core.CatalogPage
import io.github.otoha.core.ContentRating
import io.github.otoha.core.DlsiteFollowWork
import io.github.otoha.core.DlsiteStorefront
import io.github.otoha.core.FacetKind
import io.github.otoha.core.FacetValue
import io.github.otoha.core.SourceException
import io.github.otoha.core.SourceId
import io.github.otoha.core.WorkRef
import io.github.otoha.core.WorkSummary
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FollowUpdatesTest {
    @get:Rule val temporary = TemporaryFolder()

    private val circle = FacetValue(SourceId.ASMR_ONE, FacetKind.CIRCLE, "1", "Circle")
    private val actor = FacetValue(SourceId.ASMR_ONE, FacetKind.ACTOR, "2", "Actor")

    @Test fun `a temporary timeout retries only the failed archive page`() = runBlocking {
        val store = openStore()
        store.setFollowed(circle, true)
        val pages = mutableListOf<Int>()
        val checker = FollowUpdateChecker(
            store = store,
            loadSource = { _, page ->
                pages += page
                if (page == 2 && pages.size == 2) throw SocketTimeoutException()
                CatalogPage(if (page == 1) emptyList() else listOf(sourceWork("old")), page, hasMore = page == 1)
            },
            loadDlsite = { _, _ -> emptyList() },
            ioDispatcher = Dispatchers.Unconfined,
        )
        checker.check(force = true)
        assertEquals(listOf(1, 2, 2), pages)
        assertEquals(0, checker.state.value.failedCount)
    }

    @Test fun `successful feed advances while the other retries and baselines independently`() = runBlocking {
        File(temporary.root, "personal-data.json").writeText("""{"showRestricted":true}""")
        val store = openStore()
        assertTrue(store.data.value.follows.isEmpty())
        store.setFollowed(circle, true)
        var sourceWorks = listOf(sourceWork("old"))
        var dlsiteWorks: List<DlsiteFollowWork>? = null
        val checker = FollowUpdateChecker(
            store = store,
            loadSource = { _, page -> CatalogPage(sourceWorks, page, hasMore = false) },
            loadDlsite = { _, _ -> dlsiteWorks ?: throw IOException("offline") },
            ioDispatcher = Dispatchers.Unconfined,
        )

        checker.check(force = false)
        assertEquals(1, checker.state.value.failedCount)
        assertEquals(setOf(FollowFeed.SOURCE), store.data.value.follows.single().checkpoints.keys)
        assertTrue(store.data.value.followUpdates.isEmpty())

        sourceWorks = listOf(sourceWork("new")) + sourceWorks
        dlsiteWorks = listOf(dlsiteWork("RJ12345678", "2026-12-10"))
        checker.check(force = true)
        assertEquals(0, checker.state.value.failedCount)
        assertEquals("new", store.data.value.followUpdates.single().work?.title)

        val restored = openStore()
        assertTrue(restored.data.value.showRestricted)
        assertEquals(store.data.value.follows, restored.data.value.follows)
        assertEquals(store.data.value.followUpdates, restored.data.value.followUpdates)
        restored.acknowledgeFollowUpdates(restored.data.value.followUpdates)
        assertTrue(openStore().data.value.followUpdates.isEmpty())

        val reopenedChecker = FollowUpdateChecker(
            store = restored,
            loadSource = { _, page -> CatalogPage(sourceWorks, page, hasMore = false) },
            loadDlsite = { _, _ ->
                listOf(
                    dlsiteWork("RJ98765432", "2026-12-10"),
                    dlsiteWork("RJ55555555", "2026-12-09"),
                ) + checkNotNull(dlsiteWorks)
            },
            ioDispatcher = Dispatchers.Unconfined,
        )
        reopenedChecker.check(force = false)
        assertTrue(restored.data.value.followUpdates.isEmpty())
        reopenedChecker.check(force = true)
        assertEquals("RJ98765432", restored.data.value.followUpdates.single().dlsite?.workNumber)
    }

    @Test fun `source checks catch new works across pages without alerting for rows shifted from older pages`() = runBlocking {
        val store = openStore()
        store.setFollowed(circle, true)
        var archive = listOf("known-a", "known-b", "older")
        val pages = mutableListOf<Int>()
        val checker = FollowUpdateChecker(
            store = store,
            loadSource = { _, page ->
                pages += page
                val works = archive.drop((page - 1) * 2).take(2).map(::sourceWork)
                CatalogPage(works, page, hasMore = archive.size > page * 2)
            },
            loadDlsite = { _, _ -> emptyList() },
            ioDispatcher = Dispatchers.Unconfined,
        )
        checker.check(force = true)
        assertEquals(listOf(1), pages)

        pages.clear()
        archive = listOf("new-a", "new-b", "known-a", "older")
        checker.check(force = true)

        assertEquals(listOf(1, 2), pages)
        assertEquals(listOf("new-a", "new-b"), store.data.value.followUpdates.map { it.title })
    }

    @Test fun `a failed storefront keeps its legacy progress and catches up without duplicate alerts`() = runBlocking {
        File(temporary.root, "personal-data.json").writeText(
            """
            {"follows":[{
              "id":"old","facet":{"source":"ASMR_ONE","kind":"CIRCLE","id":"1","name":"Circle"},
              "checkpoints":{"DLSITE":{
                "checkedAtMs":0,"windowKeys":["DLSITE:RJ100000"],"seenKeys":["DLSITE:RJ100000"],
                "latestReleaseDate":"2026-12-01"
              }}
            }]}
            """.trimIndent(),
        )
        val shared = dlsiteWork("RJ100001", "2026-12-08")
        val store = openStore()
        val checker = FollowUpdateChecker(
            store = store,
            loadSource = { _, page -> CatalogPage(emptyList(), page, hasMore = false) },
            loadDlsite = { _, storefront ->
                when (storefront) {
                    DlsiteStorefront.MANIAX -> listOf(shared, dlsiteWork("RJ100000", "2026-12-01"))
                    DlsiteStorefront.GIRLS -> throw SourceException("private response", 403)
                    DlsiteStorefront.BL -> listOf(dlsiteWork("RJ100002", "2026-12-09"), shared)
                }
            },
            ioDispatcher = Dispatchers.Unconfined,
            now = { FOLLOW_CHECK_INTERVAL_MS },
        )
        checker.check(force = false)
        assertEquals(1, checker.state.value.failedCount)
        val warning = ShadowLog.getLogsForTag("FollowUpdates").last().msg
        assertTrue(!warning.contains(circle.name) && !warning.contains("private response"))
        if (BuildConfig.DEBUG) {
            val diagnostic = checker.state.value.diagnostics.single()
            assertEquals(circle, diagnostic.facet)
            assertEquals("DLsite girls · HTTP 403 · 尝试 1 次", warning)
            assertEquals("DLsite 本轮有 2/3 个分区查询成功\n$warning", diagnostic.details)
        } else {
            assertTrue(checker.state.value.diagnostics.isEmpty())
        }
        val updates = store.data.value.followUpdates
        assertEquals(listOf("RJ100002", "RJ100001"), updates.map { it.title })
        store.acknowledgeFollowUpdates(updates)

        val restored = openStore()
        val requested = mutableListOf<DlsiteStorefront>()
        val retry = FollowUpdateChecker(
            store = restored,
            loadSource = { _, _ -> error("Archive already checked") },
            loadDlsite = { _, storefront ->
                requested += storefront
                listOf(shared, dlsiteWork("RJ100003", "2026-12-03"))
            },
            ioDispatcher = Dispatchers.Unconfined,
            now = { FOLLOW_CHECK_INTERVAL_MS + 1 },
        )
        retry.check(force = false)
        assertEquals(listOf(DlsiteStorefront.GIRLS), requested)
        assertEquals("RJ100003", restored.data.value.followUpdates.single().title)
        assertEquals(0, retry.state.value.failedCount)
    }

    @Test fun `acknowledging a displayed notice retains matches added while it was open`() {
        val store = openStore()
        store.setFollowed(circle, true)
        store.setFollowed(actor, true)
        val work = sourceWork("latest")
        recordNewWork(store, circle, work)
        val shown = store.data.value.followUpdates
        recordNewWork(store, actor, work)
        assertEquals(setOf(circle, actor), store.data.value.followUpdates.single().facets.toSet())

        store.acknowledgeFollowUpdates(shown)
        assertEquals(listOf(actor), store.data.value.followUpdates.single().facets)
        store.setFollowed(actor, false)
        assertTrue(store.data.value.followUpdates.isEmpty())
    }

    @Test fun `a response started before unfollowing cannot update a new subscription`() {
        val store = openStore()
        store.setFollowed(circle, true)
        val previous = store.data.value.follows.single()
        store.setFollowed(circle, false)
        store.setFollowed(circle, true)

        store.recordFollowCheck(
            previous, FollowFeed.SOURCE, "", FollowCheckpoint(1L, emptyList(), emptyList()),
            listOf(FollowUpdate.Source(listOf(circle), sourceWork("stale"))),
        )

        val current = store.data.value.follows.single()
        assertNotEquals(previous.id, current.id)
        assertTrue(current.checkpoints.isEmpty())
        assertTrue(store.data.value.followUpdates.isEmpty())
    }

    private fun openStore(): AppStore = AppStore(object : ContextWrapper(RuntimeEnvironment.getApplication()) {
        override fun getFilesDir(): File = temporary.root
    })

    private fun recordNewWork(store: AppStore, facet: FacetValue, work: WorkSummary) {
        val target = store.data.value.follows.single { it.facet == facet }
        val keys = listOf(work.ref.key)
        store.recordFollowCheck(
            target, FollowFeed.SOURCE, "", FollowCheckpoint(1L, keys, keys), listOf(FollowUpdate.Source(listOf(facet), work)),
        )
    }

    private fun sourceWork(id: String): WorkSummary = WorkSummary(
        WorkRef(SourceId.ASMR_ONE, id), id, rating = ContentRating.GENERAL,
    )

    private fun dlsiteWork(number: String, date: String): DlsiteFollowWork = DlsiteFollowWork(
        workNumber = number,
        title = number,
        releaseDate = date,
        url = "https://www.dlsite.com/home/work/=/product_id/$number.html",
        rating = ContentRating.GENERAL,
    )
}
