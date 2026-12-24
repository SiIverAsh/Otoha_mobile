package io.github.otoha.mobile

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterIsInstance
import kotlin.math.PI
import kotlin.math.sin

private const val FAVORITE_POP_SCALE = 1.10f
private const val FAVORITE_POP_MS = 105
private const val PRESSED_SCALE = 0.96f
private const val PRESS_DURATION_MS = 85
private const val TAP_SCALE = 0.975f
private const val TAP_DURATION_MS = 48
private const val CHIP_SELECTION_MS = 180
private const val TAG_SWAY_MS = 1_480
private const val TAG_STAGGER_MS = 75
private const val LAST_STAGGER = 5
private const val TAG_WAVE_MS = TAG_SWAY_MS + TAG_STAGGER_MS * LAST_STAGGER
private val TagLift = 4.dp
private val SelectedLift = 2.5.dp
private val PressDepth = 1.5.dp
private val ChipSelectionSpec = spring<Float>(dampingRatio = 0.62f, stiffness = 560f)
private val ChipOutline = RoundedCornerShape(50)
private val ButtonPressSpec = tween<Float>(durationMillis = PRESS_DURATION_MS)
private val QuickTapSpec = tween<Float>(durationMillis = TAP_DURATION_MS)
private val ButtonReleaseSpec = spring<Float>(
    dampingRatio = Spring.DampingRatioMediumBouncy,
    stiffness = Spring.StiffnessMediumLow,
)
private val ButtonContentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)

/** Connects a Material control's press interactions to its visual scale. */
internal class ButtonPress(val interactionSource: MutableInteractionSource, val scale: State<Float>) {
    val modifier: Modifier = Modifier.graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
    }
}

/** A soft press flattens the pill without displacing its siblings. */
internal fun Modifier.chipPress(press: ButtonPress, selection: Float = 0f): Modifier = graphicsLayer {
    val compression = 1f - press.scale.value
    scaleX = 1f - compression * 0.5f
    scaleY = 1f - compression * 2f
    translationY = PressDepth.toPx() * compression / (1f - PRESSED_SCALE) - SelectedLift.toPx() * selection
}

/** Shares one finite animation across the tags in a row. */
@Composable
internal fun rememberTagWave(): State<Float> {
    val time = remember { Animatable(0f) }
    LaunchedEffect(time) {
        time.animateTo(TAG_WAVE_MS.toFloat(), tween(TAG_WAVE_MS, easing = LinearEasing))
    }
    return time.asState()
}

/** Reads the clock during drawing so text is not laid out on each frame. */
internal fun Modifier.floatingTag(wave: State<Float>, index: Int): Modifier {
    val delay = index.coerceAtMost(LAST_STAGGER) * TAG_STAGGER_MS
    return graphicsLayer {
        val progress = ((wave.value - delay) / TAG_SWAY_MS).coerceIn(0f, 1f)
        val lift = sin(2 * PI * progress).toFloat() * (1f - progress)
        translationY = -TagLift.toPx() * lift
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

/** Pulses when the current work gains or loses a favorite. */
@Composable
internal fun Modifier.favoriteMotion(workKey: String, favorite: Boolean): Modifier {
    var previous by remember(workKey) { mutableStateOf(favorite) }
    val scale = remember(workKey) { Animatable(1f) }
    LaunchedEffect(workKey, favorite) {
        if (favorite == previous) return@LaunchedEffect
        previous = favorite
        scale.animateTo(if (favorite) FAVORITE_POP_SCALE else PRESSED_SCALE, tween(FAVORITE_POP_MS))
        scale.animateTo(1f, spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMedium))
    }
    return graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
    }
}

/** Fits the label to its content area while retaining the full text for accessibility. */
@Composable
internal fun ButtonLabel(text: String, modifier: Modifier = Modifier, maxLines: Int = 2) {
    Text(
        text = text,
        modifier = modifier.clipToBounds(),
        textAlign = TextAlign.Center,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Displays a filled action with a bounded label and press feedback. */
@Composable
internal fun OtohaButton(
    onClick: () -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val press = rememberButtonPress()
    Button(
        onClick = onClick,
        modifier = modifier.then(press.modifier),
        enabled = enabled,
        interactionSource = press.interactionSource,
        contentPadding = ButtonContentPadding,
    ) {
        ButtonLabel(label)
    }
}

/** Displays an outlined action with a bounded label and press feedback. */
@Composable
internal fun OtohaOutlinedButton(
    onClick: () -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val press = rememberButtonPress()
    val focused by press.interactionSource.collectIsFocusedAsState()
    val colors = MaterialTheme.colorScheme
    val frostedModifier = if (enabled && !focused) Modifier.frostedPillBorder() else Modifier
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.then(press.modifier).then(frostedModifier),
        enabled = enabled,
        interactionSource = press.interactionSource,
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = colors.frostedSurface.copy(alpha = 0.65f),
        ),
        border = if (enabled && focused) {
            BorderStroke(2.dp, colors.primary)
        } else if (!enabled) {
            ButtonDefaults.outlinedButtonBorder(enabled = false)
        } else {
            null
        },
        contentPadding = ButtonContentPadding,
    ) {
        ButtonLabel(label)
    }
}

/** Displays a text action with a bounded label and press feedback. */
@Composable
internal fun OtohaTextButton(
    onClick: () -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val press = rememberButtonPress()
    TextButton(
        onClick = onClick,
        modifier = modifier.then(press.modifier),
        enabled = enabled,
        interactionSource = press.interactionSource,
    ) {
        ButtonLabel(label)
    }
}

/** Displays an icon action with press feedback. */
@Composable
internal fun OtohaIconButton(
    onClick: () -> Unit,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val press = rememberButtonPress()
    IconButton(
        onClick = onClick,
        modifier = press.modifier,
        enabled = enabled,
        interactionSource = press.interactionSource,
        content = content,
    )
}

/** Fades the selection behind a row without relaying out its contents. */
@Composable
internal fun Modifier.selectionTint(selected: Boolean, tint: Color): Modifier {
    val opacity = animateFloatAsState(
        targetValue = if (selected) tint.alpha else 0f,
        animationSpec = tween(CHIP_SELECTION_MS),
        label = "Row selection",
    )
    return drawBehind {
        if (opacity.value > 0f) drawRect(tint.copy(alpha = opacity.value))
    }
}

/** Keeps a chip's animation alive when its parent list changes. */
@Composable
internal fun rememberChipSelection(selected: Boolean): State<Float> = animateFloatAsState(
    targetValue = if (selected) 1f else 0f,
    animationSpec = ChipSelectionSpec,
    label = "Filter selection",
)

/** Displays a selectable filter with a single-line label. */
@Composable
internal fun OtohaFilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    OtohaFilterChip(
        selected = selected,
        selection = rememberChipSelection(selected).value,
        onClick = onClick,
        label = label,
        modifier = modifier,
        enabled = enabled,
    )
}

/** Draws a filter using a selection animation owned by the caller. */
@Composable
internal fun OtohaFilterChip(
    selected: Boolean,
    selection: Float,
    onClick: () -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val press = rememberButtonPress()
    val colors = MaterialTheme.colorScheme
    val focused by press.interactionSource.collectIsFocusedAsState()
    // The spring can overshoot, but color channels must stay in range.
    val amount = selection.coerceIn(0f, 1f)
    val fill = lerp(colors.frostedSurface, colors.primaryContainer, amount)
    val outline = if (focused) colors.primary else lerp(colors.outlineVariant, colors.outline, amount)
    val strokeWidth = if (focused && enabled) 2.dp else 1.dp
    val ink = lerp(colors.onSurfaceVariant, colors.onPrimaryContainer, amount)
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { ButtonLabel(label, maxLines = 1) },
        modifier = modifier.chipPress(press, selection),
        enabled = enabled,
        interactionSource = press.interactionSource,
        shape = ChipOutline,
        border = FilterChipDefaults.filterChipBorder(
            enabled = enabled,
            selected = selected,
            borderColor = outline,
            selectedBorderColor = outline,
            borderWidth = strokeWidth,
            selectedBorderWidth = strokeWidth,
        ),
        colors = FilterChipDefaults.filterChipColors(
            containerColor = fill,
            selectedContainerColor = fill,
            labelColor = ink,
            selectedLabelColor = ink,
        ),
    )
}

/** Opens a work label's filter on tap and its copy menu on long press. */
@Composable
internal fun WorkFacetChip(
    label: String,
    modifier: Modifier = Modifier,
    copyText: String = label,
    onClick: (() -> Unit)? = null,
) {
    CopyMenuAnchor(text = copyText, modifier = modifier) { openCopyMenu ->
        val feedback: Modifier
        val gestures: Modifier
        if (onClick == null) {
            feedback = Modifier
            gestures = Modifier.copyMenuOnLongPress(openCopyMenu)
        } else {
            val press = rememberButtonPress()
            feedback = Modifier.chipPress(press)
            gestures = Modifier.combinedClickable(
                interactionSource = press.interactionSource,
                indication = ripple(),
                role = Role.Button,
                onClick = onClick,
                onLongClickLabel = OPEN_COPY_MENU_LABEL,
                onLongClick = openCopyMenu,
            )
        }
        Surface(
            modifier = feedback.minimumInteractiveComponentSize().frostedPillBorder(),
            shape = ChipOutline,
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.46f),
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            Box(
                modifier = gestures
                    .heightIn(min = AssistChipDefaults.Height)
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                ProvideTextStyle(MaterialTheme.typography.labelLarge) {
                    ButtonLabel(label, maxLines = 1)
                }
            }
        }
    }
}
