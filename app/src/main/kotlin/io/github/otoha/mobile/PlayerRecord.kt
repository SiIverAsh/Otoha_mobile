package io.github.otoha.mobile

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.SubcomposeAsyncImage
import io.github.otoha.core.WorkSummary

private const val RECORD_REVOLUTION_MS = 24_000
private const val RECORD_DEGREES = 360f
private const val LABEL_FRACTION = 0.66f
private const val GROOVE_COUNT = 14
private val RecordSize = 224.dp
private val MiniRecordSize = 40.dp
private val Vinyl = Color(0xFF17151D)
private val VinylSheen = Color(0xFF4E4956)
private val Groove = Color.White.copy(alpha = 0.12f)

/** Draws the pressed vinyl surface used by the player and series sleeves. */
internal fun Modifier.vinylSurface(): Modifier = drawWithCache {
    val sheen = Brush.sweepGradient(listOf(Vinyl, VinylSheen, Vinyl, VinylSheen, Vinyl))
    val radius = size.minDimension / 2
    val grooveSpacing = radius * (1f - LABEL_FRACTION) / GROOVE_COUNT
    val stroke = Stroke(width = 0.65.dp.toPx())
    onDrawBehind {
        drawCircle(sheen)
        for (index in 1..GROOVE_COUNT) {
            drawCircle(Groove, radius - index * grooveSpacing, style = stroke)
        }
    }
}

/** Marks the sheet's origin without adding a tap target. */
@Composable
internal fun MiniPlayerRecord(work: WorkSummary, motion: PlayerSheetMotion, onArtwork: ((Painter) -> Unit)? = null) {
    Box(
        modifier = Modifier.size(MiniRecordSize).then(motion.miniModifier).vinylSurface(),
        contentAlignment = Alignment.Center,
    ) {
        Cover(work, Modifier.fillMaxSize(LABEL_FRACTION).clip(CircleShape), onArtwork = onArtwork)
    }
}

/** Shows the rotating record label and opens the full artwork. */
@Composable
internal fun PlayerRecord(
    work: WorkSummary,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    onArtwork: ((Painter) -> Unit)? = null,
) {
    var previewOpen by rememberSaveable(work.ref.key, work.coverUrl) { mutableStateOf(false) }
    val rotation = remember(work.ref.key) { Animatable(0f) }
    LaunchedEffect(rotation, isPlaying, previewOpen) {
        if (isPlaying && !previewOpen) {
            val start = rotation.value % RECORD_DEGREES
            rotation.snapTo(start)
            rotation.animateTo(
                start + RECORD_DEGREES,
                infiniteRepeatable(tween(RECORD_REVOLUTION_MS, easing = LinearEasing)),
            )
        }
    }
    val hasCover = work.coverUrl.isNotBlank()
    val previewAction = if (hasCover) {
        Modifier.clickable(role = Role.Button, onClickLabel = "预览封面") { previewOpen = true }
    } else {
        Modifier.semantics { role = Role.Image }
    }
    Box(
        modifier = modifier
            .width(RecordSize)
            .aspectRatio(1f)
            .shadow(5.dp, CircleShape)
            .vinylSurface()
            .then(previewAction)
            .semantics { contentDescription = if (hasCover) "作品封面" else "暂无作品封面" },
        contentAlignment = Alignment.Center,
    ) {
        Cover(
            work = work,
            modifier = Modifier.fillMaxSize(LABEL_FRACTION)
                .graphicsLayer { rotationZ = rotation.value }
                .clip(CircleShape),
            onArtwork = onArtwork,
        )
    }
    if (previewOpen && hasCover) {
        CoverPreview(work = work, onDismiss = { previewOpen = false })
    }
}

@Composable
private fun CoverPreview(work: WorkSummary, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color.Black)) {
            Surface(
                modifier = Modifier.align(Alignment.End).padding(8.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                OtohaTextButton(onClick = onDismiss, label = "关闭")
            }
            SubcomposeAsyncImage(
                model = rememberCoverRequest(work, exactSize = true),
                contentDescription = null,
                modifier = Modifier.fillMaxWidth().weight(1f).semantics { contentDescription = "完整作品封面" },
                contentScale = ContentScale.Fit,
                loading = {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = Color.White)
                    }
                },
                error = {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("封面加载失败", color = Color.White)
                    }
                },
            )
        }
    }
}
