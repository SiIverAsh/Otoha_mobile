package io.github.otoha.mobile

import android.graphics.BlurMaskFilter
import android.graphics.Paint as AndroidPaint
import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.otoha.core.WorkSummary

private const val BLUR_SAMPLE = 0.25f
private val SampleBlurRadius = 8.dp
private val FrostedBorderBlurRadius = 4.dp
private val FrostedBorderBlurStroke = 3.dp
private val FrostedBorderSheenStroke = 0.75.dp
private val FrostedPillBlurRadius = 3.5.dp
private val FrostedPillBlurStroke = 2.5.dp

/** Matte card surface with gentle translucency over blurred artwork. */
internal val ColorScheme.frostedSurface: Color
    get() = surfaceContainer.copy(alpha = 0.94f)

/** Keeps panel edges softer than the controls they enclose. */
internal val ColorScheme.panelBorder: BorderStroke
    get() = BorderStroke(1.dp, outlineVariant.copy(alpha = 0.64f))

/**
 * Clips to [cornerRadius] and draws a soft blurred frosted-glass rim instead
 * of a hard opaque border.
 */
@Composable
internal fun Modifier.frostedCardBorder(cornerRadius: Dp): Modifier = frostedGlassRim(
    shape = RoundedCornerShape(cornerRadius),
    blurRadius = FrostedBorderBlurRadius,
    blurStroke = FrostedBorderBlurStroke,
    resolveRadiusPx = { cornerRadius.toPx() },
)

/**
 * Clips to a pill shape and draws a soft blurred frosted-glass rim for chips
 * and outlined action buttons.
 */
@Composable
internal fun Modifier.frostedPillBorder(): Modifier = frostedGlassRim(
    shape = RoundedCornerShape(50),
    blurRadius = FrostedPillBlurRadius,
    blurStroke = FrostedPillBlurStroke,
    resolveRadiusPx = { size.height / 2f },
)

@Composable
private fun Modifier.frostedGlassRim(
    shape: RoundedCornerShape,
    blurRadius: Dp,
    blurStroke: Dp,
    resolveRadiusPx: androidx.compose.ui.draw.CacheDrawScope.() -> Float,
): Modifier {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val blurColor = if (isDark) {
        Color.White.copy(alpha = 0.14f)
    } else {
        Color.Black.copy(alpha = 0.07f)
    }
    val sheenColors = if (isDark) {
        listOf(
            Color.White.copy(alpha = 0.15f),
            Color.White.copy(alpha = 0.05f),
            Color.White.copy(alpha = 0.02f),
        )
    } else {
        listOf(
            Color.Black.copy(alpha = 0.07f),
            Color.Black.copy(alpha = 0.03f),
            Color.Black.copy(alpha = 0.06f),
        )
    }
    return clip(shape).drawWithCache {
        val radiusPx = resolveRadiusPx()
        val corner = CornerRadius(radiusPx)
        val sheenStroke = Stroke(width = FrostedBorderSheenStroke.toPx())
        val sheenBrush = Brush.verticalGradient(sheenColors, startY = 0f, endY = size.height)
        val blurPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            style = AndroidPaint.Style.STROKE
            strokeWidth = blurStroke.toPx()
            color = blurColor.toArgb()
            maskFilter = BlurMaskFilter(
                blurRadius.toPx().coerceAtLeast(1f),
                BlurMaskFilter.Blur.NORMAL,
            )
        }
        onDrawWithContent {
            drawContent()
            drawIntoCanvas { canvas ->
                canvas.nativeCanvas.drawRoundRect(
                    0f,
                    0f,
                    size.width,
                    size.height,
                    radiusPx,
                    radiusPx,
                    blurPaint,
                )
            }
            drawRoundRect(
                brush = sheenBrush,
                cornerRadius = corner,
                style = sheenStroke,
            )
        }
    }
}

/** A clean matte background without synthetic gradient blooms. */
@Composable
internal fun Modifier.otohaBackdrop(): Modifier {
    val backgroundColor = MaterialTheme.colorScheme.background
    return drawBehind { drawRect(backgroundColor) }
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
    Box(
        modifier = modifier.clipToBounds().drawWithCache {
            val veil = Brush.verticalGradient(
                listOf(tint.copy(alpha = 0.94f), tint.copy(alpha = 0.78f), tint.copy(alpha = 0.94f)),
            )
            onDrawWithContent {
                drawRect(tint)
                if (artwork != null) {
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
