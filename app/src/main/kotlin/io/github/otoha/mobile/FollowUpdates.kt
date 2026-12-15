package io.github.otoha.mobile

import android.util.Log
import io.github.otoha.core.CatalogPage
import io.github.otoha.core.ContentRating
import io.github.otoha.core.DlsiteFollowWork
import io.github.otoha.core.DlsiteStorefront
import io.github.otoha.core.FacetKind
import io.github.otoha.core.FacetValue
import io.github.otoha.core.WorkSummary
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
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

/** Last successful check and release date for one DLsite storefront. */
@Serializable
data class DlsiteProgress(val checkedAtMs: Long, val latestReleaseDate: String)

/** Bounded work history shared across storefronts for the same follow. */
@Serializable
data class FollowCheckpoint(
    val checkedAtMs: Long,
    val windowKeys: List<String>,
    val seenKeys: List<String>,
    val reachedEnd: Boolean = false,
    val latestReleaseDate: String = "",
    val storefronts: Map<DlsiteStorefront, DlsiteProgress> = emptyMap(),
) {
    // Older versions only saved a checkpoint after all three succeeded.
    internal fun dlsiteProgress(): Map<DlsiteStorefront, DlsiteProgress> = storefronts.ifEmpty {
        DlsiteStorefront.entries.associateWith { DlsiteProgress(checkedAtMs, latestReleaseDate) }
    }
}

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

internal data class FollowDiagnostic(val facet: FacetValue, val details: String)

internal data class FollowCheckUi(
    val isChecking: Boolean = false,
    val failedCount: Int = 0,
    val diagnostics: List<FollowDiagnostic> = emptyList(),
)

/** Keeps failed sources and storefronts at their last successful check. */
internal class FollowUpdateChecker(
    private val store: AppStore,
    private val loadSource: suspend (FacetValue, Int) -> CatalogPage,
    private val loadDlsite: suspend (FacetValue, DlsiteStorefront) -> List<DlsiteFollowWork>,
    private val ioDispatcher: CoroutineDispatcher,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val requestGate = Semaphore(FOLLOW_CHECK_CONCURRENCY)
    private val mutableState = MutableStateFlow(FollowCheckUi())
    val state = mutableState.asStateFlow()

    suspend fun check(force: Boolean) {
        val personal = store.data.value
        val startedAt = now()
        fun isDue(checkedAtMs: Long?): Boolean =
            force || checkedAtMs == null || startedAt - checkedAtMs !in 0 until FOLLOW_CHECK_INTERVAL_MS

        val targets = personal.follows.flatMap { subscription ->
            val source = subscription.checkpoints[FollowFeed.SOURCE]
            val progress = subscription.checkpoints[FollowFeed.DLSITE]?.dlsiteProgress().orEmpty()
            val due = DlsiteStorefront.entries.filter { isDue(progress[it]?.checkedAtMs) }
            buildList {
                if (isDue(source?.checkedAtMs)) add(Target(subscription, FollowFeed.SOURCE))
                if (due.isNotEmpty()) add(Target(subscription, FollowFeed.DLSITE, due))
            }
        }
        if (targets.isEmpty()) return

        mutableState.value = FollowCheckUi(isChecking = true)
        try {
            val successes = coroutineScope {
                targets.map { target ->
                    async { checkTarget(target, personal.asmrOneApiBaseUrl, startedAt) }
                }.awaitAll()
            }
            mutableState.value = FollowCheckUi(
                failedCount = successes.count { !it },
                diagnostics = targets.mapNotNull { it.diagnostic() },
            )
        } finally {
            mutableState.value = mutableState.value.copy(isChecking = false)
        }
    }

    private suspend fun checkTarget(target: Target, mirror: String, startedAt: Long): Boolean {
        val window = when (target.feed) {
            FollowFeed.SOURCE -> sourceWindow(target)
            FollowFeed.DLSITE -> dlsiteWindow(target, startedAt)
        } ?: return false
        val (checkpoint, updates) = window.compare(target.previous, startedAt)
        try {
            withContext(ioDispatcher) {
                store.recordFollowCheck(target.subscription, target.feed, mirror, checkpoint, updates)
            }
            return window.isComplete
        } catch (error: IOException) {
            val origin = when (target.feed) {
                FollowFeed.SOURCE -> target.subscription.facet.source.displayName()
                FollowFeed.DLSITE -> "DLsite"
            }
            target.reportFailure("$origin 本地保存失败", error)
            return false
        }
    }

    // A slow retry must not occupy a slot while other reads are ready.
    private suspend fun <T> Target.readWithRetry(operation: String, load: suspend () -> T): T? {
        var attempts = 0
        return try {
            retryFollowRequest {
                requestGate.withPermit {
                    attempts++
                    load()
                }
            }
        } catch (error: IOException) {
            reportFailure(operation, error, attempts)
            null
        }
    }

    private suspend fun sourceWindow(target: Target): Window? {
        val facet = target.subscription.facet
        val previous = target.previous
        val previousKeys = previous?.windowKeys.orEmpty().toHashSet()
        val updates = mutableListOf<FollowUpdate.Source>()
        var reachedEnd = false
        for (pageNumber in 1..MAX_FOLLOW_PAGES) {
            val page = target.readWithRetry("${facet.source.displayName()} 第 $pageNumber 页") {
                loadSource(facet, pageNumber)
            } ?: return null
            val entries = page.works.map { FollowUpdate.Source(listOf(facet), it) }
            updates += entries
            reachedEnd = !page.hasMore
            if (reachedEnd || (previousKeys.isEmpty() && entries.isNotEmpty())) break
            if (entries.any { it.key in previousKeys }) break
        }
        val distinct = updates.distinctBy { it.key }
        val anchor = distinct.indexOfLast { it.key in previousKeys }
        // Older rows can shift onto the page when a work disappears.
        val candidates = when {
            previous == null -> emptyList()
            previous.reachedEnd || anchor < 0 -> distinct
            else -> distinct.take(anchor)
        }
        return Window(distinct, candidates, reachedEnd = reachedEnd)
    }

    private suspend fun dlsiteWindow(target: Target, startedAt: Long): Window? {
        val facet = target.subscription.facet
        val results = coroutineScope {
            target.storefronts.map { storefront ->
                async {
                    val works = target.readWithRetry("DLsite ${storefront.path}") { loadDlsite(facet, storefront) }
                    works?.let { storefront to it }
                }
            }.awaitAll().filterNotNull()
        }
        target.successfulStorefronts = results.size
        if (results.isEmpty()) return null

        val progress = target.previous?.dlsiteProgress().orEmpty().toMutableMap()
        val entries = mutableListOf<FollowUpdate.Dlsite>()
        val candidateKeys = mutableSetOf<String>()
        for ((storefront, works) in results) {
            val previousDate = progress[storefront]?.latestReleaseDate
            val latest = works.maxOfOrNull { it.releaseDate }.orEmpty()
            progress[storefront] = DlsiteProgress(startedAt, maxOf(latest, previousDate.orEmpty()))
            for (work in works) {
                val item = FollowUpdate.Dlsite(listOf(facet), work)
                entries += item
                if (previousDate != null && work.releaseDate >= previousDate) candidateKeys += item.key
            }
        }
        val distinct = entries.sortedByDescending { it.dlsite.releaseDate }.distinctBy { it.key }
        return Window(
            entries = distinct,
            candidates = distinct.filter { it.key in candidateKeys },
            storefronts = progress,
            isComplete = results.size == target.storefronts.size,
        )
    }

    private class Target(
        val subscription: FollowSubscription,
        val feed: FollowFeed,
        val storefronts: List<DlsiteStorefront> = emptyList(),
    ) {
        val previous: FollowCheckpoint? get() = subscription.checkpoints[feed]
        var successfulStorefronts: Int = 0

        // Storefronts finish concurrently. Keep only sanitized diagnostics.
        private val failures = if (BuildConfig.DEBUG) ConcurrentLinkedQueue<String>() else null

        fun reportFailure(operation: String, error: IOException, attempts: Int? = null) {
            if (failures == null) {
                Log.w("FollowUpdates", "Follow check failed for $operation (${error.javaClass.simpleName})")
                return
            }
            val count = attempts?.let { " · 尝试 $it 次" }.orEmpty()
            val detail = "$operation · ${error.followFailureReason()}$count"
            Log.w("FollowUpdates", detail)
            failures.add(detail)
        }

        fun diagnostic(): FollowDiagnostic? {
            if (failures.isNullOrEmpty()) return null
            val details = buildList {
                if (feed == FollowFeed.DLSITE) {
                    add("DLsite 本轮有 $successfulStorefronts/${storefronts.size} 个分区查询成功")
                }
                addAll(failures.sorted())
            }
            return FollowDiagnostic(subscription.facet, details.joinToString("\n"))
        }
    }

    private data class Window(
        val entries: List<FollowUpdate>,
        val candidates: List<FollowUpdate>,
        val reachedEnd: Boolean = false,
        val storefronts: Map<DlsiteStorefront, DlsiteProgress> = emptyMap(),
        val isComplete: Boolean = true,
    ) {
        fun compare(
            previous: FollowCheckpoint?,
            checkedAtMs: Long,
        ): Pair<FollowCheckpoint, List<FollowUpdate>> {
            val keys = entries.map(FollowUpdate::key)
            val checkpoint = FollowCheckpoint(
                checkedAtMs = checkedAtMs,
                windowKeys = keys,
                seenKeys = (keys + previous?.seenKeys.orEmpty()).distinct().take(FOLLOW_HISTORY_LIMIT),
                reachedEnd = reachedEnd,
                latestReleaseDate = storefronts.values.maxOfOrNull { it.latestReleaseDate }.orEmpty(),
                storefronts = storefronts,
            )
            val seen = previous?.seenKeys.orEmpty().toHashSet()
            return checkpoint to candidates.filterNot { it.key in seen }
        }
    }
}
