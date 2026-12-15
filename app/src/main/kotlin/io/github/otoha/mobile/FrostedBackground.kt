package io.github.otoha.mobile

import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import io.github.otoha.core.WorkSummary

private const val BLUR_SAMPLE = 0.25f
private val SampleBlurRadius = 8.dp

/** Translucent panels let the background tint show through. */
internal val ColorScheme.frostedSurface: Color
    get() = surfaceContainer.copy(alpha = 0.80f)

/** A static wash behind the app, independent of scroll position. */
@Composable
internal fun Modifier.otohaBackdrop(): Modifier {
    val colors = MaterialTheme.colorScheme
    return drawWithCache {
        val base = Brush.linearGradient(
            listOf(
                colors.primary.copy(alpha = 0.16f).compositeOver(colors.background),
                colors.background,
                colors.tertiary.copy(alpha = 0.12f).compositeOver(colors.background),
            ),
        )
        val light = Brush.radialGradient(
            colors = listOf(colors.primary.copy(alpha = 0.09f), Color.Transparent),
            center = Offset(size.width, size.height * 0.28f),
            radius = size.minDimension.coerceAtLeast(1f),
        )
        onDrawBehind {
            drawRect(base)
            drawRect(light)
        }
    }
}

/** Shares the record's loaded artwork without a second image request. */
@Composable
internal fun FrostedPlayerColumn(
    work: WorkSummary,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.surface,
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    content: @Composable ColumnScope.(((Painter) -> Unit)?) -> Unit,
) {
    var artwork by remember(work.ref.key, work.coverUrl) { mutableStateOf<Painter?>(null) }
    // Older Android releases cannot blur. Never show a sharp duplicate.
    val onLoaded: ((Painter) -> Unit)? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        { artwork = it }
    } else null

    Box(Modifier.fillMaxWidth()) {
        PlayerBackdrop(artwork, tint, Modifier.matchParentSize())
        Column(modifier = modifier, verticalArrangement = verticalArrangement) { content(onLoaded) }
    }
}

@Composable
private fun PlayerBackdrop(artwork: Painter?, tint: Color, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = modifier.clipToBounds().drawWithCache {
            val veil = Brush.verticalGradient(
                listOf(tint.copy(alpha = 0.94f), tint.copy(alpha = 0.73f), tint.copy(alpha = 0.94f)),
            )
            val wash = Brush.linearGradient(
                listOf(colors.primary.copy(alpha = 0.14f), tint, colors.tertiary.copy(alpha = 0.10f)),
            )
            onDrawWithContent {
                drawRect(tint)
                if (artwork == null) {
                    drawRect(wash)
                } else {
                    drawContent()
                    drawRect(veil)
                }
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        if (artwork != null) {
            // Blur 1/16 of the pixels, then enlarge behind the sharp UI.
            Image(
                painter = artwork,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(BLUR_SAMPLE)
                    .graphicsLayer {
                        scaleX = 1f / BLUR_SAMPLE
                        scaleY = scaleX
                    }
                    .blur(SampleBlurRadius),
            )
        }
    }
}
