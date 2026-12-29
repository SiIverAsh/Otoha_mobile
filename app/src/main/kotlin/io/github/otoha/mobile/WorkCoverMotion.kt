@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package io.github.otoha.mobile

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import io.github.otoha.core.WorkSummary

private const val COVER_DURATION_MS = 300
private const val LIST_FADE_MS = 180
private val CoverBounds = BoundsTransform { _, _ ->
    tween(durationMillis = COVER_DURATION_MS, easing = FastOutSlowInEasing)
}

/** Separates covers that can coexist during a page transition. */
internal enum class WorkCardOrigin { GRID, RECOMMENDATION, SIMILAR }

private data class CoverKey(val workKey: String, val origin: WorkCardOrigin)
private data class SelectedCover(val work: WorkSummary, val key: CoverKey)

private class CoverMotion(
    val layout: SharedTransitionScope,
    val visibility: AnimatedVisibilityScope,
    val selected: CoverKey? = null,
)

private val LocalCoverMotion = compositionLocalOf<CoverMotion?> { null }
internal val LocalSelectCover = compositionLocalOf<((WorkSummary, WorkCardOrigin) -> Unit)?> { null }

/** Matches the card to both loading and loaded detail headers. */
@Composable
internal fun Modifier.workCoverMotion(work: WorkSummary, origin: WorkCardOrigin? = null): Modifier {
    val motion = LocalCoverMotion.current ?: return this
    val key = if (origin != null) {
        CoverKey(work.ref.key, origin)
    } else {
        motion.selected?.takeIf { it.workKey == work.ref.key } ?: return this
    }
    return with(motion.layout) {
        this@workCoverMotion.sharedBounds(
            sharedContentState = rememberSharedContentState(key),
            animatedVisibilityScope = motion.visibility,
            boundsTransform = CoverBounds,
            enter = fadeIn(tween(COVER_DURATION_MS)),
            exit = fadeOut(tween(COVER_DURATION_MS)),
        )
    }
}

/** Keeps both pages mounted for the cover transition. */
@Composable
internal fun WorkPageTransition(
    inDetail: Boolean,
    dismissing: Boolean,
    onDismissed: () -> Unit,
    list: @Composable () -> Unit,
    detail: @Composable (WorkSummary?) -> Unit,
) {
    var selected by remember { mutableStateOf<SelectedCover?>(null) }
    LaunchedEffect(inDetail, dismissing) {
        if (!inDetail && !dismissing) selected = null
    }
    SharedTransitionLayout(Modifier.fillMaxSize()) {
        val layout = this
        AnimatedVisibility(
            visible = !inDetail,
            enter = fadeIn(tween(LIST_FADE_MS)),
            exit = fadeOut(tween(LIST_FADE_MS)),
        ) {
            val motion = remember { CoverMotion(layout, this) }
            CompositionLocalProvider(
                LocalCoverMotion provides motion,
                LocalSelectCover provides { work, origin ->
                    selected = SelectedCover(work, CoverKey(work.ref.key, origin))
                },
            ) {
                Box(if (inDetail) Modifier.blockExitingPage() else Modifier) { list() }
            }
        }
        WorkDetailTransition(inDetail, dismissing, onDismissed) {
            val key = selected?.key
            val motion = remember(key) { CoverMotion(layout, this, key) }
            CompositionLocalProvider(LocalCoverMotion provides motion) {
                detail(selected?.work)
            }
        }
    }
}
