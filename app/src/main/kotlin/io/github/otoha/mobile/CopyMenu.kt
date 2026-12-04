package io.github.otoha.mobile

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties

internal const val OPEN_COPY_MENU_LABEL = "显示复制菜单"
private const val MENU_ENTER_DURATION_MS = 160
private const val MENU_EXIT_DURATION_MS = 110
private const val MENU_INITIAL_SCALE = 0.92f
private const val MENU_EXIT_SCALE = 0.96f
private val CopyMenuGap = 4.dp
private val CopyMenuEnter = fadeIn(tween(MENU_ENTER_DURATION_MS)) +
    scaleIn(tween(MENU_ENTER_DURATION_MS), initialScale = MENU_INITIAL_SCALE)
private val CopyMenuExit = fadeOut(tween(MENU_EXIT_DURATION_MS)) +
    scaleOut(tween(MENU_EXIT_DURATION_MS), targetScale = MENU_EXIT_SCALE)

/** Anchors the copy button to content and copies the complete text on selection. */
@Composable
internal fun CopyMenuAnchor(
    text: String,
    modifier: Modifier = Modifier,
    content: @Composable (openCopyMenu: () -> Unit) -> Unit,
) {
    val visibility = remember(text) { MutableTransitionState(false) }
    val openCopyMenu = remember(visibility) { { visibility.targetState = true } }
    Box(modifier, propagateMinConstraints = true) {
        content(openCopyMenu)
        if (visibility.currentState || !visibility.isIdle) {
            val context = LocalContext.current
            val gapPx = with(LocalDensity.current) { CopyMenuGap.roundToPx() }
            Popup(
                popupPositionProvider = remember(gapPx) { CopyMenuPositionProvider(gapPx) },
                onDismissRequest = { visibility.targetState = false },
                properties = PopupProperties(focusable = true),
            ) {
                AnimatedVisibility(visibility, enter = CopyMenuEnter, exit = CopyMenuExit) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shadowElevation = 6.dp,
                    ) {
                        OtohaTextButton(
                            onClick = {
                                if (!visibility.targetState) return@OtohaTextButton
                                visibility.targetState = false
                                val clipboard = checkNotNull(context.getSystemService(ClipboardManager::class.java))
                                clipboard.setPrimaryClip(ClipData.newPlainText("作品信息", text))
                                // Android 13 and later show system clipboard feedback.
                                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                                    Toast.makeText(context, "已复制名称", Toast.LENGTH_SHORT).show()
                                }
                            },
                            label = "复制",
                        )
                    }
                }
            }
        }
    }
}

/** Adds a hold action while allowing taps to reach surrounding controls. */
@Composable
internal fun Modifier.copyMenuOnLongPress(openCopyMenu: () -> Unit): Modifier {
    val currentOpenCopyMenu by rememberUpdatedState(openCopyMenu)
    val haptics = LocalHapticFeedback.current
    return pointerInput(haptics) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            val completedBeforeHold = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                waitForUpOrCancellation()
                true
            }
            if (completedBeforeHold == null) {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                currentOpenCopyMenu()
                // Consume the release so a title hold does not start playback.
                do {
                    val event = awaitPointerEvent()
                    event.changes.forEach { it.consume() }
                } while (event.changes.any { it.pressed })
            }
        }
    }.semantics(mergeDescendants = true) {
        onLongClick(label = OPEN_COPY_MENU_LABEL) {
            currentOpenCopyMenu()
            true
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
