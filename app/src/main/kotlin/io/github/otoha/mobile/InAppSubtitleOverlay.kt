package io.github.otoha.mobile

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.BiasAbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Collects subtitle changes only while the app's floating caption is visible. */
@Composable
internal fun InAppSubtitleOverlay(visible: Boolean) {
    val text = if (visible) {
        val subtitles = LocalContext.current.otohaApplication.subtitles.state
        val lines = remember(subtitles) { subtitles.map { it.overlayText }.distinctUntilChanged() }
        lines.collectAsStateWithLifecycle(initialValue = "").value
    } else ""
    DraggableSubtitle(text)
}

/** Places a movable caption within the available page, preserving its relative position. */
@Composable
internal fun DraggableSubtitle(text: String) {
    var horizontalBias by rememberSaveable { mutableFloatStateOf(0f) }
    var verticalBias by rememberSaveable { mutableFloatStateOf(1f) }
    if (text.isBlank()) return

    var available by remember { mutableStateOf(IntSize.Zero) }
    var caption by remember { mutableStateOf(IntSize.Zero) }
    Box(
        Modifier.fillMaxSize().padding(8.dp).onSizeChanged { available = it },
        contentAlignment = BiasAbsoluteAlignment(horizontalBias, verticalBias),
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 400.dp).onSizeChanged { caption = it }.pointerInput(Unit) {
                detectDragGestures { change, drag ->
                    change.consume()
                    val travelX = available.width - caption.width
                    val travelY = available.height - caption.height
                    // Alignment bias spans two units across the free space on each axis.
                    if (travelX > 0) horizontalBias = (horizontalBias + 2 * drag.x / travelX).coerceIn(-1f, 1f)
                    if (travelY > 0) verticalBias = (verticalBias + 2 * drag.y / travelY).coerceIn(-1f, 1f)
                }
            },
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        ) {
            Text(
                text,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
            )
        }
    }
}
