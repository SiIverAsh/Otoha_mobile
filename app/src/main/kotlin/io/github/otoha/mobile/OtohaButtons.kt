package io.github.otoha.mobile

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.widget.Toast
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties

private const val PRESSED_SCALE = 0.96f
private const val PRESS_DURATION_MS = 100
private const val COPY_NAME_ACTION_LABEL = "复制名称"
private val ButtonPressSpec = tween<Float>(durationMillis = PRESS_DURATION_MS)
private val ButtonReleaseSpec = spring<Float>(
    dampingRatio = Spring.DampingRatioNoBouncy,
    stiffness = Spring.StiffnessMedium,
)
private val ButtonContentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
private val CopyMenuGap = 4.dp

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
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale = animateFloatAsState(
        targetValue = if (isPressed) PRESSED_SCALE else 1f,
        animationSpec = if (isPressed) ButtonPressSpec else ButtonReleaseSpec,
        label = "button press",
    )
    return remember(interactionSource, scale) { ButtonPress(interactionSource, scale) }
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
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.then(press.modifier),
        enabled = enabled,
        interactionSource = press.interactionSource,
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

/** Displays a selectable filter with a single-line label. */
@Composable
internal fun OtohaFilterChip(selected: Boolean, onClick: () -> Unit, label: String, modifier: Modifier = Modifier) {
    val press = rememberButtonPress()
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { ButtonLabel(label, maxLines = 1) },
        modifier = modifier.then(press.modifier),
        interactionSource = press.interactionSource,
    )
}

/** Opens a work label's filter on tap and offers or performs copying on long press. */
@Composable
internal fun WorkFacetChip(
    label: String,
    modifier: Modifier = Modifier,
    useCopyMenu: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val copyName: () -> Unit = remember(context, label) {
        val clipboard = checkNotNull(context.getSystemService(ClipboardManager::class.java))
        return@remember {
            clipboard.setPrimaryClip(ClipData.newPlainText("作品信息", label))
            // Android 13 and later already show system clipboard feedback.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                Toast.makeText(context, "已复制名称", Toast.LENGTH_SHORT).show()
            }
        }
    }
    var isCopyMenuOpen by remember(label) { mutableStateOf(false) }
    val onLongPress = if (useCopyMenu) remember(label) { { isCopyMenuOpen = true } } else copyName
    val longPressLabel = if (useCopyMenu) "显示复制菜单" else COPY_NAME_ACTION_LABEL
    val press = rememberButtonPress()
    val gestures = if (onClick == null) {
        val haptics = LocalHapticFeedback.current
        Modifier
            .pointerInput(onLongPress, haptics) {
                detectTapGestures(onLongPress = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongPress()
                })
            }
            .semantics(mergeDescendants = true) {
                onLongClick(label = longPressLabel) {
                    onLongPress()
                    true
                }
            }
    } else {
        Modifier.combinedClickable(
            interactionSource = press.interactionSource,
            indication = ripple(),
            role = Role.Button,
            onClick = onClick,
            onLongClickLabel = longPressLabel,
            onLongClick = onLongPress,
        )
    }
    Box(modifier, propagateMinConstraints = true) {
        Surface(
            modifier = press.modifier.minimumInteractiveComponentSize(),
            shape = AssistChipDefaults.shape,
            color = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = AssistChipDefaults.assistChipBorder(enabled = true),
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
        if (isCopyMenuOpen) {
            val gapPx = with(LocalDensity.current) { CopyMenuGap.roundToPx() }
            Popup(
                popupPositionProvider = remember(gapPx) { CopyMenuPositionProvider(gapPx) },
                onDismissRequest = { isCopyMenuOpen = false },
                properties = PopupProperties(focusable = true),
            ) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shadowElevation = 6.dp,
                ) {
                    OtohaTextButton(
                        onClick = {
                            copyName()
                            isCopyMenuOpen = false
                        },
                        label = "复制",
                    )
                }
            }
        }
    }
}

private class CopyMenuPositionProvider(private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val x = anchorBounds.left + (anchorBounds.width - popupContentSize.width) / 2
        val above = anchorBounds.top - popupContentSize.height - gap
        val y = if (above >= 0) above else anchorBounds.bottom + gap
        val maxX = (windowSize.width - popupContentSize.width).coerceAtLeast(0)
        val maxY = (windowSize.height - popupContentSize.height).coerceAtLeast(0)
        return IntOffset(x.coerceIn(0, maxX), y.coerceIn(0, maxY))
    }
}
