package io.github.otoha.ios

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest

private const val RAIN_PAGE = """{"works":[{"id":7,"title":"Rain","age_category_string":"general"}]}"""

class DiscoveryTest {
    @Test
    fun returningToDiscoveryAfterFailureReplacesErrorWithResults() = runTest {
        val state = Discovery()
        state.load(Catalog { throw CatalogException("offline") })
        assertEquals("offline", state.error)
        state.load(Catalog { RAIN_PAGE })
        assertEquals("Rain", state.result?.works?.single()?.title)
        assertNull(state.error)
    }

    @Test
    fun pageChangeRejectsPreviousResultBeforeNextEffectStarts() = runTest {
        val state = Discovery()
        val first = CompletableDeferred<String>()
        val loading = launch(start = CoroutineStart.UNDISPATCHED) {
            state.load(Catalog { first.await() })
        }
        state.reload(2)
        first.complete("""{"works":[]}""")
        loading.join()
        state.load(Catalog { RAIN_PAGE })
        assertEquals("Rain", state.result?.works?.singleOrNull()?.title)
    }

    @Test
    fun delayedFailureCannotCoverResultsFromRepeatedSearch() = runTest {
        val state = Discovery()
        val first = CompletableDeferred<String>()
        val loading = launch(start = CoroutineStart.UNDISPATCHED) {
            state.load(Catalog { first.await() })
        }
        state.submit()
        state.load(Catalog { RAIN_PAGE })
        first.completeExceptionally(CatalogException("stale"))
        loading.join()
        assertNull(state.error)
        assertEquals("Rain", state.result?.works?.single()?.title)
    }
}
