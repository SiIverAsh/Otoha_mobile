package io.github.otoha.mobile

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.roundToInt

private val TitleLineBreaks = Regex("\\R+")
private val TitleScrollSpeed = 40.dp
private const val TITLE_SCROLL_PAUSE_MS = 1_000L

/** Displays a track title whose full text is available from its long-press menu. */
@Composable
internal fun CopyableTrackTitle(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
) {
    CopyMenuAnchor(text = text, modifier = modifier) { openCopyMenu ->
        ScrollingTitle(text, Modifier.copyMenuOnLongPress(openCopyMenu), style, color)
    }
}

/** Displays a title on one line and scrolls between its ends when it overflows. */
@Composable
internal fun ScrollingTitle(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight? = null,
) {
    val singleLine = remember(text) { text.replace(TitleLineBreaks, " ") }
    val offset = remember(singleLine) { Animatable(0f) }
    var overflow by remember { mutableIntStateOf(0) }
    val pixelsPerSecond = with(LocalDensity.current) { TitleScrollSpeed.toPx() }

    LaunchedEffect(offset, pixelsPerSecond, overflow) {
        if (overflow == 0) {
            if (offset.value != 0f) offset.snapTo(0f)
            return@LaunchedEffect
        }
        val motionScale = coroutineContext[MotionDurationScale]
        if (motionScale?.scaleFactor == 0f) {
            if (offset.value != 0f) offset.snapTo(0f)
            return@LaunchedEffect
        }

        offset.snapTo(0f)
        val durationMillis = (overflow * 1_000f / pixelsPerSecond).roundToInt().coerceAtLeast(1)
        val animation = tween<Float>(durationMillis, easing = LinearEasing)
        while (isActive) {
            delay(TITLE_SCROLL_PAUSE_MS)
            offset.animateTo(overflow.toFloat(), animation)
            delay(TITLE_SCROLL_PAUSE_MS)
            offset.animateTo(0f, animation)
        }
    }

    Text(
        text = singleLine,
        modifier = modifier.clipToBounds()
            .layout { measurable, constraints ->
                val title = measurable.measure(constraints.copy(minWidth = 0, maxWidth = Constraints.Infinity))
                val viewportWidth = constraints.constrainWidth(title.width)
                val hiddenWidth = (title.width - viewportWidth).coerceAtLeast(0)
                overflow = hiddenWidth
                layout(viewportWidth, title.height) {
                    title.placeRelative(0, 0)
                }
            }
            .graphicsLayer {
                translationX = if (overflow > 0) -offset.value.coerceAtMost(overflow.toFloat()) else 0f
            },
        style = style,
        color = color,
        fontWeight = fontWeight,
        maxLines = 1,
        softWrap = false,
    )
}
