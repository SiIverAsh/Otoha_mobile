package io.github.otoha.mobile

import android.util.Log
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.SubcomposeAsyncImage
import io.github.otoha.core.IntroductionBlock
import java.io.IOException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Display state scoped to a single language edition. */
internal sealed interface IntroductionState {
    data object Loading : IntroductionState
    data object Unavailable : IntroductionState
    data object Failed : IntroductionState
    data class Loaded(val blocks: List<IntroductionBlock>) : IntroductionState
}

/** A failed description request must leave the playable tracks available. */
internal suspend fun <T> loadWorkIntroduction(
    work: T,
    fetch: suspend (T) -> List<IntroductionBlock>,
): IntroductionState = try {
    val blocks = fetch(work)
    if (blocks.isEmpty()) IntroductionState.Unavailable else IntroductionState.Loaded(blocks)
} catch (error: IOException) {
    currentCoroutineContext().ensureActive()
    Log.w("WorkIntroduction", "DLsite introduction unavailable (${error.javaClass.simpleName})")
    IntroductionState.Failed
}

/** Scrolls the original DLsite sections with the track list. */
internal fun LazyListScope.workIntroduction(
    workNumber: String,
    expanded: Boolean,
    state: IntroductionState,
    onToggle: () -> Unit,
    onRetry: () -> Unit,
) {
    val key = "introduction:$workNumber"
    item(key = key) { IntroductionHeader(expanded = expanded, onToggle = onToggle) }
    if (!expanded) return

    when (state) {
        IntroductionState.Loading -> item(key = "$key:loading") {
            IntroductionNotice("正在加载作品介绍…")
        }
        IntroductionState.Unavailable -> item(key = "$key:unavailable") {
            IntroductionNotice("DLsite 暂无作品介绍")
        }
        IntroductionState.Failed -> item(key = "$key:failed") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "作品介绍加载失败",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                OtohaTextButton(onClick = onRetry, label = "重试")
            }
        }
        is IntroductionState.Loaded -> itemsIndexed(
            items = state.blocks,
            key = { index, _ -> "$key:$index" },
            contentType = { _, block -> block::class },
        ) { _, block ->
            when (block) {
                is IntroductionBlock.Heading -> Text(
                    block.text,
                    modifier = Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                is IntroductionBlock.Paragraph -> Text(block.text, style = MaterialTheme.typography.bodyLarge)
                is IntroductionBlock.Image -> IntroductionImage(block)
            }
        }
    }
}

@Composable
private fun IntroductionHeader(expanded: Boolean, onToggle: () -> Unit) {
    val press = rememberButtonPress()
    val angle by animateFloatAsState(if (expanded) 180f else 0f, label = "Introduction chevron")
    Surface(
        onClick = onToggle,
        interactionSource = press.interactionSource,
        modifier = press.modifier.semantics {
            role = Role.Button
            stateDescription = if (expanded) "已展开" else "已折叠"
        },
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.frostedSurface,
        border = MaterialTheme.colorScheme.panelBorder,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("作品介绍", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Text(
                "DLsite 原文",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.secondary,
            )
            Icon(
                painterResource(R.drawable.ic_player_expand),
                contentDescription = null,
                modifier = Modifier.size(18.dp).rotate(angle),
            )
        }
    }
}

@Composable
private fun IntroductionNotice(message: String) {
    Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun IntroductionImage(image: IntroductionBlock.Image) {
    var url by remember(image) { mutableStateOf(image.url) }
    SubcomposeAsyncImage(
        model = url,
        onError = { image.fallbackUrl?.let { url = it } },
        contentDescription = image.alt.ifBlank { "作品介绍配图" },
        modifier = Modifier.fillMaxWidth(),
        contentScale = ContentScale.FillWidth,
        loading = { IntroductionImageLoading() },
        error = {
            if (image.fallbackUrl != null && it.result.request.data == image.url) {
                IntroductionImageLoading()
            } else {
                IntroductionNotice(if (image.alt.isBlank()) "配图加载失败" else "配图加载失败 · ${image.alt}")
            }
        },
    )
}

@Composable
private fun IntroductionImageLoading() {
    // Keep the row measurable while loading or switching to the original.
    Box(Modifier.fillMaxWidth().heightIn(min = 120.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
    }
}
