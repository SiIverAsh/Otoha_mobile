package io.github.otoha.ios

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.runtime.State
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterIsInstance
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.center
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toOffset
import kotlinx.coroutines.launch
import kotlin.math.abs

private const val INDICATOR_DAMPING = 0.82f
private const val MAX_BADGE_COUNT = 99
private const val NAV_ICON_VIEWPORT = 24f

internal const val CALENDAR_TAB = 4

// Keep saved tab IDs independent of their position in the bar.
private val BottomNavLabels = listOf(0 to "发现", 1 to "收藏", CALENDAR_TAB to "日历", 2 to "最近", 3 to "设置")

/** Keeps the tabs in place while one indicator moves between icons. */
@Composable
internal fun OtohaNavigationBar(
    selectedTab: Int?,
    calendarUpdateCount: Int = 0,
    onSelect: (Int) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var bar by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val centers = remember { mutableStateMapOf<Int, Offset>() }
    val target = selectedTab?.let { centers[it] }
    NavigationBar(
        windowInsets = WindowInsets(0, 0, 0, 0),
        modifier = Modifier.heightIn(min = 84.dp)
            .onPlaced { bar = it }
            .background(colors.surfaceContainer.copy(alpha = 0.94f))
            .then(if (target != null) Modifier.tabIndicator(target) else Modifier),
        containerColor = Color.Transparent,
        tonalElevation = 0.dp,
    ) {
        BottomNavLabels.forEach { (index, label) ->
            val isSelected = selectedTab == index
            val hasUpdates = index == CALENDAR_TAB && calendarUpdateCount > 0
            var trigger by remember { mutableIntStateOf(0) }
            val press = rememberButtonPress()
            NavigationBarItem(
                selected = isSelected,
                onClick = {
                    trigger++
                    onSelect(index)
                },
                modifier = press.modifier.padding(vertical = 2.dp).semantics {
                    if (hasUpdates) stateDescription = "$calendarUpdateCount 条未读新作提醒"
                },
                interactionSource = press.interactionSource,
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = colors.onSecondaryContainer,
                    selectedTextColor = colors.primary,
                    indicatorColor = Color.Transparent,
                    unselectedIconColor = colors.onSurfaceVariant,
                    unselectedTextColor = colors.onSurfaceVariant,
                ),
                icon = {
                    val iconModifier = Modifier.size(26.dp).onPlaced { icon ->
                        val parent = bar ?: return@onPlaced
                        centers[index] = parent.localPositionOf(icon, icon.size.center.toOffset())
                    }
                    BadgedBox(badge = {
                        if (hasUpdates) {
                            val count = if (calendarUpdateCount > MAX_BADGE_COUNT) {
                                "${MAX_BADGE_COUNT}+"
                            } else {
                                calendarUpdateCount.toString()
                            }
                            Badge { Text(count) }
                        }
                    }) {
                        AnimatedNavIcon(
                            index = index,
                            selected = isSelected,
                            trigger = trigger,
                            modifier = iconModifier,
                        )
                    }
                },
                label = {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }
    }
}

@Composable
internal fun AnimatedNavIcon(
    index: Int,
    selected: Boolean,
    trigger: Int,
    modifier: Modifier = Modifier,
    onDebugProgress: ((Float) -> Unit)? = null,
) {
    when (index) {
        0 -> AnimatedExploreIcon(selected, trigger, modifier, onDebugProgress)
        1 -> AnimatedFavoriteIcon(selected, trigger, modifier, onDebugProgress)
        CALENDAR_TAB -> AnimatedCalendarIcon(selected, trigger, modifier, onDebugProgress)
        2 -> AnimatedRecentIcon(selected, trigger, modifier, onDebugProgress)
        else -> AnimatedSettingsIcon(selected, trigger, modifier, onDebugProgress)
    }
}

@Composable
private fun AnimatedExploreIcon(
    selected: Boolean,
    trigger: Int,
    modifier: Modifier,
    onDebugProgress: ((Float) -> Unit)?,
) {
    val rotation = remember { Animatable(0f) }
    LaunchedEffect(trigger) {
        if (trigger == 0) return@LaunchedEffect
        if (coroutineContext[MotionDurationScale]?.scaleFactor == 0f) return@LaunchedEffect
        rotation.snapTo(0f)
        rotation.animateTo(
            360f,
            spring(dampingRatio = 0.56f, stiffness = 240f),
        ) {
            onDebugProgress?.invoke(value)
        }
        rotation.snapTo(0f)
        onDebugProgress?.invoke(0f)
    }
    val tint = LocalContentColor.current
    val needlePath = remember {
        Path().apply {
            moveTo(18f, 6f)
            lineTo(14.19f, 14.19f)
            lineTo(6f, 18f)
            lineTo(9.81f, 9.81f)
            close()
        }
    }
    val outlineNeedlePath = remember {
        Path().apply {
            moveTo(17.5f, 6.5f)
            lineTo(14.01f, 14.01f)
            lineTo(6.5f, 17.5f)
            lineTo(9.99f, 9.99f)
            close()
        }
    }
    Canvas(
        modifier = modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen },
    ) {
        val factor = size.minDimension / NAV_ICON_VIEWPORT
        scale(factor, pivot = Offset.Zero) {
            if (selected) {
                drawCircle(color = tint, radius = 10f, center = Offset(12f, 12f))
                rotate(rotation.value, pivot = Offset(12f, 12f)) {
                    drawPath(needlePath, color = Color.Black, blendMode = BlendMode.Clear)
                }
                drawCircle(color = tint, radius = 1.15f, center = Offset(12f, 12f))
            } else {
                drawCircle(color = tint, radius = 9f, center = Offset(12f, 12f), style = Stroke(width = 2f))
                rotate(rotation.value, pivot = Offset(12f, 12f)) {
                    drawPath(outlineNeedlePath, color = tint)
                    drawCircle(color = Color.Black, radius = 1.15f, center = Offset(12f, 12f), blendMode = BlendMode.Clear)
                }
            }
        }
    }
}

@Composable
private fun AnimatedFavoriteIcon(
    selected: Boolean,
    trigger: Int,
    modifier: Modifier,
    onDebugProgress: ((Float) -> Unit)?,
) {
    val scale = remember { Animatable(1f) }
    val tilt = remember { Animatable(0f) }
    LaunchedEffect(trigger) {
        if (trigger == 0) return@LaunchedEffect
        if (coroutineContext[MotionDurationScale]?.scaleFactor == 0f) return@LaunchedEffect
        val tiltJob = launch {
            tilt.animateTo(-8f, tween(105))
            tilt.animateTo(0f, spring(dampingRatio = 0.55f, stiffness = 360f))
        }
        scale.animateTo(1.24f, tween(105)) { onDebugProgress?.invoke(value) }
        scale.animateTo(0.94f, tween(90)) { onDebugProgress?.invoke(value) }
        scale.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 420f)) { onDebugProgress?.invoke(value) }
        tiltJob.join()
        onDebugProgress?.invoke(1f)
    }
    Icon(
        imageVector = if (selected) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
        contentDescription = null,
        modifier = modifier.graphicsLayer {
            scaleX = scale.value
            scaleY = scale.value
            rotationZ = tilt.value
        },
    )
}

@Composable
private fun AnimatedCalendarIcon(
    selected: Boolean,
    trigger: Int,
    modifier: Modifier,
    onDebugProgress: ((Float) -> Unit)?,
) {
    val angle = remember { Animatable(0f) }
    LaunchedEffect(trigger) {
        if (trigger == 0 || coroutineContext[MotionDurationScale]?.scaleFactor == 0f) return@LaunchedEffect
        angle.animateTo(-42f, tween(110)) { onDebugProgress?.invoke(value) }
        angle.animateTo(0f, spring(dampingRatio = 0.6f, stiffness = 320f)) { onDebugProgress?.invoke(value) }
    }
    val tint = LocalContentColor.current
    Canvas(
        modifier = modifier.graphicsLayer {
            compositingStrategy = CompositingStrategy.Offscreen
            transformOrigin = TransformOrigin(0.5f, 4f / NAV_ICON_VIEWPORT)
            rotationX = angle.value
        },
    ) {
        scale(size.minDimension / NAV_ICON_VIEWPORT, pivot = Offset.Zero) {
            drawRoundRect(
                color = tint,
                topLeft = Offset(3f, 5f),
                size = Size(18f, 16f),
                cornerRadius = CornerRadius(2f),
                style = Stroke(width = 2f),
            )
            if (selected) {
                drawRoundRect(tint, topLeft = Offset(3f, 5f), size = Size(18f, 16f), cornerRadius = CornerRadius(2f))
            }
            for (x in listOf(7f, 17f)) {
                drawLine(tint, Offset(x, 2.5f), Offset(x, 6f), strokeWidth = 2f, cap = StrokeCap.Round)
            }
            val ink = if (selected) BlendMode.Clear else BlendMode.SrcOver
            drawLine(tint, Offset(4f, 9f), Offset(20f, 9f), strokeWidth = 2f, blendMode = ink)
            for (column in 0..2) {
                val x = 7f + column * 5f
                drawCircle(tint, radius = 1.25f, center = Offset(x, 13f), blendMode = ink)
                drawCircle(tint, radius = 1.25f, center = Offset(x, 17f), blendMode = ink)
            }
        }
    }
}

@Composable
private fun AnimatedRecentIcon(
    selected: Boolean,
    trigger: Int,
    modifier: Modifier,
    onDebugProgress: ((Float) -> Unit)?,
) {
    val minuteRotation = remember { Animatable(0f) }
    val hourRotation = remember { Animatable(0f) }
    LaunchedEffect(trigger) {
        if (trigger == 0) return@LaunchedEffect
        if (coroutineContext[MotionDurationScale]?.scaleFactor == 0f) return@LaunchedEffect
        minuteRotation.snapTo(0f)
        val hourJob = launch {
            hourRotation.animateTo(32f, tween(160))
            hourRotation.animateTo(0f, spring(dampingRatio = 0.6f, stiffness = 300f))
        }
        minuteRotation.animateTo(360f, spring(dampingRatio = 0.62f, stiffness = 260f)) {
            onDebugProgress?.invoke(value)
        }
        minuteRotation.snapTo(0f)
        hourJob.join()
        onDebugProgress?.invoke(0f)
    }
    val tint = LocalContentColor.current
    Canvas(
        modifier = modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen },
    ) {
        val factor = size.minDimension / NAV_ICON_VIEWPORT
        scale(factor, pivot = Offset.Zero) {
            if (selected) {
                drawCircle(color = tint, radius = 10f, center = Offset(12f, 12f))
                rotate(hourRotation.value, pivot = Offset(12f, 12f)) {
                    drawLine(
                        color = Color.Black,
                        start = Offset(12f, 12.6f),
                        end = Offset(12f, 7f),
                        strokeWidth = 2f,
                        cap = StrokeCap.Butt,
                        blendMode = BlendMode.Clear,
                    )
                }
                rotate(minuteRotation.value, pivot = Offset(12f, 12f)) {
                    drawLine(
                        color = Color.Black,
                        start = Offset(11.4f, 11.4f),
                        end = Offset(16f, 16f),
                        strokeWidth = 2f,
                        cap = StrokeCap.Butt,
                        blendMode = BlendMode.Clear,
                    )
                }
            } else {
                drawCircle(color = tint, radius = 9f, center = Offset(12f, 12f), style = Stroke(width = 2f))
                rotate(hourRotation.value, pivot = Offset(12f, 12f)) {
                    drawLine(
                        color = tint,
                        start = Offset(11.75f, 12.5f),
                        end = Offset(11.75f, 7f),
                        strokeWidth = 1.6f,
                        cap = StrokeCap.Butt,
                    )
                }
                rotate(minuteRotation.value, pivot = Offset(12f, 12f)) {
                    drawLine(
                        color = tint,
                        start = Offset(11.5f, 12.1f),
                        end = Offset(16.6f, 15.2f),
                        strokeWidth = 1.6f,
                        cap = StrokeCap.Butt,
                    )
                }
            }
        }
    }
}

@Composable
private fun AnimatedSettingsIcon(
    selected: Boolean,
    trigger: Int,
    modifier: Modifier,
    onDebugProgress: ((Float) -> Unit)?,
) {
    val slide = remember { Animatable(0f) }
    LaunchedEffect(trigger) {
        if (trigger == 0) return@LaunchedEffect
        if (coroutineContext[MotionDurationScale]?.scaleFactor == 0f) return@LaunchedEffect
        slide.animateTo(1f, tween(140)) { onDebugProgress?.invoke(value) }
        slide.animateTo(0f, spring(dampingRatio = 0.52f, stiffness = 320f)) { onDebugProgress?.invoke(value) }
        onDebugProgress?.invoke(0f)
    }
    val tint = LocalContentColor.current
    Canvas(modifier = modifier) {
        val factor = size.minDimension / NAV_ICON_VIEWPORT
        scale(factor, pivot = Offset.Zero) {
            val offset = slide.value
            val topX = 16f - 3.6f * offset
            val midX = 8f + 3.8f * offset
            val botX = 12f - 2.8f * offset
            if (selected) {
                for (y in listOf(6f, 12f, 18f)) {
                    drawLine(tint, start = Offset(3f, y), end = Offset(21f, y), strokeWidth = 2f)
                }
                drawCircle(tint, radius = 2.5f, center = Offset(topX, 6f))
                drawCircle(tint, radius = 2.5f, center = Offset(midX, 12f))
                drawCircle(tint, radius = 2.5f, center = Offset(botX, 18f))
            } else {
                drawLine(tint, start = Offset(3f, 6f), end = Offset((topX - 3f).coerceAtLeast(3f), 6f), strokeWidth = 2f)
                drawLine(tint, start = Offset(topX - 1f, 6f), end = Offset(21f, 6f), strokeWidth = 2f)
                drawLine(tint, start = Offset(topX, 3f), end = Offset(topX, 9f), strokeWidth = 2f)

                drawLine(tint, start = Offset(3f, 12f), end = Offset((midX - 1f).coerceAtLeast(3f), 12f), strokeWidth = 2f)
                drawLine(tint, start = Offset((midX + 3f).coerceAtMost(21f), 12f), end = Offset(21f, 12f), strokeWidth = 2f)
                drawLine(tint, start = Offset(midX, 9f), end = Offset(midX, 15f), strokeWidth = 2f)

                drawLine(tint, start = Offset(3f, 18f), end = Offset((botX - 3f).coerceAtLeast(3f), 18f), strokeWidth = 2f)
                drawLine(tint, start = Offset(botX - 1f, 18f), end = Offset(21f, 18f), strokeWidth = 2f)
                drawLine(tint, start = Offset(botX, 15f), end = Offset(botX, 21f), strokeWidth = 2f)
            }
        }
    }
}

@Composable
private fun Modifier.tabIndicator(target: Offset): Modifier {
    // The trailing edge catches up after the leading edge changes tabs.
    val leading by animateOffsetAsState(
        targetValue = target,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium),
        label = "navigation indicator",
    )
    val trailingX by animateFloatAsState(
        targetValue = target.x,
        animationSpec = spring(dampingRatio = INDICATOR_DAMPING, stiffness = Spring.StiffnessMediumLow),
        label = "navigation trailing edge",
    )
    val colors = MaterialTheme.colorScheme
    return drawWithCache {
        val pill = Size(minOf(64.dp.toPx(), size.width / BottomNavLabels.size), 34.dp.toPx())
        val radius = CornerRadius(pill.height / 2f)
        val fill = colors.secondaryContainer
        val rim = Stroke(width = 1.dp.toPx())
        val border = colors.outline
        val maxStretch = pill.width / 2f
        onDrawBehind {
            val stretch = (trailingX - leading.x).coerceIn(-maxStretch, maxStretch)
            val bounds = Size(pill.width + abs(stretch), pill.height)
            val left = leading.x - pill.width / 2f + minOf(stretch, 0f)
            translate(left, leading.y - pill.height / 2f) {
                drawRoundRect(fill, size = bounds, cornerRadius = radius)
                drawRoundRect(border, size = bounds, cornerRadius = radius, style = rim)
            }
        }
    }
}

private const val PRESSED_SCALE = 0.96f
private const val PRESS_DURATION_MS = 85
private const val TAP_SCALE = 0.975f
private const val TAP_DURATION_MS = 48
private val ButtonPressSpec = tween<Float>(durationMillis = PRESS_DURATION_MS)
private val QuickTapSpec = tween<Float>(durationMillis = TAP_DURATION_MS)
private val ButtonReleaseSpec = spring<Float>(
    dampingRatio = Spring.DampingRatioMediumBouncy,
    stiffness = Spring.StiffnessMediumLow,
)

/** Connects a Material control's press interactions to its visual scale. */
internal class ButtonPress(val interactionSource: MutableInteractionSource, val scale: State<Float>) {
    val modifier: Modifier = Modifier.graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
    }
}
/** Scales the rendered control without changing its measured size. */
@Composable
internal fun rememberButtonPress(): ButtonPress {
    val interactionSource = remember { MutableInteractionSource() }
    val scale = remember { Animatable(1f) }
    LaunchedEffect(interactionSource) {
        interactionSource.interactions.filterIsInstance<PressInteraction>().collectLatest { interaction ->
            when (interaction) {
                is PressInteraction.Press -> scale.animateTo(PRESSED_SCALE, ButtonPressSpec)
                is PressInteraction.Release -> {
                    // A scrollable parent can deliver down and up together.
                    if (scale.value > TAP_SCALE) scale.animateTo(TAP_SCALE, QuickTapSpec)
                    scale.animateTo(1f, ButtonReleaseSpec)
                }
                is PressInteraction.Cancel -> scale.animateTo(1f, ButtonPressSpec)
            }
        }
    }
    return remember(interactionSource, scale) { ButtonPress(interactionSource, scale.asState()) }
}
