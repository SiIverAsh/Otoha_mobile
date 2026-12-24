package io.github.otoha.ios

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.serialization.Serializable

/** Relative coordinates preserve the caption anchor across rotation and line changes. */
@Serializable
internal data class SubtitleOverlayPosition(val xFraction: Float = 0f, val yFraction: Float = 1f) {
    init {
        require(xFraction in -1f..1f && yFraction in 0f..1f)
    }

    fun moved(drag: Offset, available: IntSize, caption: IntSize): SubtitleOverlayPosition {
        val width = available.width - caption.width
        val height = available.height - caption.height
        // Horizontal bias spans two units. Vertical position is measured from the top.
        return SubtitleOverlayPosition(
            if (width > 0) (xFraction + 2f * drag.x / width).coerceIn(-1f, 1f) else xFraction,
            if (height > 0) (yFraction + drag.y / height).coerceIn(0f, 1f) else yFraction,
        )
    }
}

/** Keep controls outside the caption interactive and save only completed drags. */
@Composable
internal fun FloatingSubtitles(session: Listening, text: String) {
    if (!session.library.floatingSubtitles || text.isBlank()) return
    val saved = session.library.subtitleOverlayPosition ?: SubtitleOverlayPosition()
    var position by remember(saved) { mutableStateOf(saved) }
    var available by remember { mutableStateOf(IntSize.Zero) }
    var caption by remember { mutableStateOf(IntSize.Zero) }
    Box(
        Modifier.fillMaxSize().padding(8.dp).onSizeChanged { available = it },
        contentAlignment = BiasAbsoluteAlignment(position.xFraction, 2f * position.yFraction - 1f),
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 400.dp).onSizeChanged { caption = it }
                .pointerInput(session, saved) {
                    detectDragGestures(
                        onDragCancel = { position = saved },
                        onDragEnd = {
                            if (position != saved) session.preferences { it.copy(subtitleOverlayPosition = position) }
                        },
                    ) { change, drag ->
                        change.consume()
                        position = position.moved(drag, available, caption)
                    }
                },
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text,
                    modifier = Modifier.weight(1f, fill = false).padding(start = 12.dp, top = 8.dp, bottom = 8.dp),
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
                IconButton(onClick = { session.preferences { it.copy(floatingSubtitles = false) } }) {
                    Icon(Icons.Default.Close, "关闭悬浮字幕")
                }
            }
        }
    }
}
