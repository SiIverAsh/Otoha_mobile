package io.github.otoha.mobile

import android.util.Log
import io.github.otoha.core.CatalogPage
import io.github.otoha.core.ContentRating
import io.github.otoha.core.DlsiteFollowWork
import io.github.otoha.core.FacetKind
import io.github.otoha.core.FacetValue
import io.github.otoha.core.WorkSummary
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

internal const val FOLLOW_CHECK_INTERVAL_MS = 30 * 60 * 1_000L
private const val MAX_FOLLOW_PAGES = 5
private const val FOLLOW_HISTORY_LIMIT = 512
private const val FOLLOW_CHECK_CONCURRENCY = 3

internal val FacetValue.canFollow: Boolean
    get() = (kind == FacetKind.CIRCLE || kind == FacetKind.ACTOR) && name.isNotBlank()

/** A source-specific circle or voice actor, with separate histories for both feeds. */
@Serializable
data class FollowSubscription(
    val id: String,
    val facet: FacetValue,
    val checkpoints: Map<FollowFeed, FollowCheckpoint> = emptyMap(),
)

@Serializable
enum class FollowFeed { SOURCE, DLSITE }

/** The last successful window and a bounded history to deduplicate resurfacing works. */
@Serializable
data class FollowCheckpoint(
    val checkedAtMs: Long,
    val windowKeys: List<String>,
    val seenKeys: List<String>,
    val reachedEnd: Boolean = false,
    val latestReleaseDate: String = "",
)

/** A pending notice, grouped by work and feed when several follows match it. */
@Serializable
sealed interface FollowUpdate {
    val facets: List<FacetValue>
    val key: String
    val title: String
    val rating: ContentRating
    val work: WorkSummary? get() = null
    val dlsite: DlsiteFollowWork? get() = null

    @Serializable
    data class Source(
        override val facets: List<FacetValue>,
        override val work: WorkSummary,
    ) : FollowUpdate {
        override val key: String get() = work.ref.key
        override val title: String get() = work.title
        override val rating: ContentRating get() = work.rating
    }

    @Serializable
    data class Dlsite(
        override val facets: List<FacetValue>,
        override val dlsite: DlsiteFollowWork,
    ) : FollowUpdate {
        override val key: String get() = "DLSITE:${dlsite.workNumber}"
        override val title: String get() = dlsite.title
        override val rating: ContentRating get() = dlsite.rating
    }

    /** Keeps the notice associated with the given subset of follows. */
    fun withFacets(facets: List<FacetValue>): FollowUpdate = when (this) {
        is Source -> copy(facets = facets)
        is Dlsite -> copy(facets = facets)
    }
}

internal data class FollowCheckUi(val isChecking: Boolean = false, val failedCount: Int = 0)

/** Queries independent feeds so a failed request leaves only that feed's checkpoint unchanged. */
internal class FollowUpdateChecker(
    private val store: AppStore,
    private val loadSource: suspend (FacetValue, Int) -> CatalogPage,
    private val loadDlsite: suspend (FacetValue) -> List<DlsiteFollowWork>,
    private val ioDispatcher: CoroutineDispatcher,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val mutableState = MutableStateFlow(FollowCheckUi())
    val state = mutableState.asStateFlow()

    suspend fun check(force: Boolean) {
        val personal = store.data.value
        val startedAt = now()
        val targets = personal.follows.flatMap { subscription ->
            FollowFeed.entries.mapNotNull { feed ->
                val previous = subscription.checkpoints[feed]
                val elapsed = previous?.let { startedAt - it.checkedAtMs }
                if (force || elapsed == null || elapsed !in 0 until FOLLOW_CHECK_INTERVAL_MS) {
                    Target(subscription, feed, previous)
                } else null
            }
        }
        if (targets.isEmpty()) return

        mutableState.value = FollowCheckUi(isChecking = true)
        val gate = Semaphore(FOLLOW_CHECK_CONCURRENCY)
        try {
            val successes = coroutineScope {
                targets.map { target ->
                    async { gate.withPermit { checkTarget(target, personal.asmrOneApiBaseUrl, startedAt) } }
                }.awaitAll()
            }
            mutableState.value = FollowCheckUi(failedCount = successes.count { !it })
        } finally {
            mutableState.value = mutableState.value.copy(isChecking = false)
        }
    }

    private suspend fun checkTarget(target: Target, mirror: String, startedAt: Long): Boolean = try {
        val window = when (target.feed) {
            FollowFeed.SOURCE -> sourceWindow(target)
            FollowFeed.DLSITE -> dlsiteWindow(target.subscription.facet)
        }
        val (checkpoint, updates) = window.compare(target.previous, target.feed, startedAt)
        withContext(ioDispatcher) {
            store.recordFollowCheck(target.subscription, target.feed, mirror, checkpoint, updates)
        }
        true
    } catch (error: IOException) {
        Log.w("FollowUpdates", "Follow check failed for ${target.feed} (${error.javaClass.simpleName})")
        false
    }

    private suspend fun sourceWindow(target: Target): Window {
        val facet = target.subscription.facet
        val previous = target.previous?.windowKeys.orEmpty().toHashSet()
        val updates = mutableListOf<FollowUpdate.Source>()
        for (pageNumber in 1..MAX_FOLLOW_PAGES) {
            val page = loadSource(facet, pageNumber)
            val entries = page.works.map { FollowUpdate.Source(listOf(facet), it) }
            updates += entries
            if (!page.hasMore) return Window(updates, reachedEnd = true)
            if (previous.isEmpty() && entries.isNotEmpty()) break
            if (entries.any { it.key in previous }) break
        }
        return Window(updates)
    }

    private suspend fun dlsiteWindow(facet: FacetValue): Window {
        val works = loadDlsite(facet)
        return Window(
            works.map { FollowUpdate.Dlsite(listOf(facet), it) },
            latestReleaseDate = works.maxOfOrNull { it.releaseDate }.orEmpty(),
        )
    }

    private data class Target(
        val subscription: FollowSubscription,
        val feed: FollowFeed,
        val previous: FollowCheckpoint?,
    )

    private data class Window(
        val entries: List<FollowUpdate>,
        val reachedEnd: Boolean = false,
        val latestReleaseDate: String = "",
    ) {
        fun compare(
            previous: FollowCheckpoint?,
            feed: FollowFeed,
            checkedAtMs: Long,
        ): Pair<FollowCheckpoint, List<FollowUpdate>> {
            val distinct = entries.distinctBy(FollowUpdate::key)
            val keys = distinct.map(FollowUpdate::key)
            val checkpoint = FollowCheckpoint(
                checkedAtMs = checkedAtMs,
                windowKeys = keys,
                seenKeys = (keys + previous?.seenKeys.orEmpty()).distinct().take(FOLLOW_HISTORY_LIMIT),
                reachedEnd = reachedEnd,
                latestReleaseDate = maxOf(latestReleaseDate, previous?.latestReleaseDate.orEmpty()),
            )
            if (previous == null) return checkpoint to emptyList()

            val seen = previous.seenKeys.toHashSet()
            val candidates = when (feed) {
                FollowFeed.SOURCE -> sourceCandidates(distinct, previous)
                FollowFeed.DLSITE -> distinct.filter { item ->
                    val date = checkNotNull(item.dlsite).releaseDate
                    date >= previous.latestReleaseDate
                }
            }
            return checkpoint to candidates.filterNot { it.key in seen }
        }

        private fun sourceCandidates(items: List<FollowUpdate>, previous: FollowCheckpoint): List<FollowUpdate> {
            if (previous.reachedEnd) return items
            val previousWindow = previous.windowKeys.toHashSet()
            val anchor = items.indexOfLast { it.key in previousWindow }
            // Rows below the old window can shift onto this page when a work disappears.
            return if (anchor < 0) items else items.take(anchor)
        }
    }
}
