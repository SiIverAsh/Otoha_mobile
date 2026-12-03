package io.github.otoha.mobile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.StateFlow

private const val LEVEL_SEGMENTS = 18

/** Draws the current audio level, from silence (0) to full scale (1). */
@Composable
internal fun PlayerLevelMeter(audioLevel: StateFlow<Float>, modifier: Modifier = Modifier) {
    val level by audioLevel.collectAsStateWithLifecycle()
    val active = MaterialTheme.colorScheme.primary
    val inactive = active.copy(alpha = 0.16f)
    Canvas(
        modifier = modifier.size(width = 108.dp, height = 12.dp),
        contentDescription = "实时音量",
    ) {
        val litSegments = level * LEVEL_SEGMENTS
        val step = size.width / LEVEL_SEGMENTS
        val barWidth = step * 0.65f
        repeat(LEVEL_SEGMENTS) { index ->
            val fraction = index.toFloat() / (LEVEL_SEGMENTS - 1)
            val barHeight = size.height * (0.45f + 0.55f * fraction)
            drawRoundRect(
                color = if (index < litSegments) active else inactive,
                topLeft = Offset(step * index + (step - barWidth) / 2, size.height - barHeight),
                size = Size(barWidth, barHeight),
                cornerRadius = CornerRadius(barWidth / 2),
            )
        }
    }
}
