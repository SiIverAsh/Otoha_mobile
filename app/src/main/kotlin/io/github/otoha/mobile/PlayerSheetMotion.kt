package io.github.otoha.mobile

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.util.lerp
import kotlin.math.roundToInt

/** Matches the record across the activity and the sheet's dialog. */
@OptIn(ExperimentalMaterial3Api::class)
internal class PlayerSheetMotion {
    private var mini by mutableStateOf(Rect.Zero)
    private var sheet by mutableStateOf<SheetState?>(null)
    private var sheetWidth by mutableFloatStateOf(0f)
    private var expandedOrigin by mutableStateOf(Offset.Unspecified)

    val miniModifier = Modifier.onGloballyPositioned { coordinates ->
        val position = coordinates.positionOnScreen()
        if (position.isSpecified) mini = Rect(position, coordinates.size.toSize())
    }

    /** Attach after fillMaxHeight so the expanded anchor is zero. */
    val sheetModifier: (SheetState) -> Modifier = { state ->
        Modifier.onGloballyPositioned { coordinates ->
            sheetWidth = coordinates.size.width.toFloat()
            sheet = state
        }
    }

    val recordModifier = Modifier.onGloballyPositioned { coordinates ->
        val state = sheet ?: return@onGloballyPositioned
        val position = coordinates.positionOnScreen()
        if (position.isSpecified) {
            // Remove the sheet's pixel-rounded placement, keeping scroll.
            expandedOrigin = position - Offset(0f, state.requireOffset().roundToInt().toFloat())
        }
    }.graphicsLayer {
        val state = sheet ?: return@graphicsLayer
        val origin = expandedOrigin
        val source = mini
        if (!origin.isSpecified || source.isEmpty || size.width == 0f) return@graphicsLayer

        // Scale from the top so the record stays below the action row.
        // The sheet supplies both the vertical travel and the easing.
        val travel = (source.top - origin.y).coerceAtLeast(source.height)
        val offset = state.requireOffset()
        val collapsed = (offset / travel).coerceIn(0f, 1f)
        val scale = lerp(1f, source.width / size.width, collapsed)
        transformOrigin = TransformOrigin(0.5f, 0f)
        scaleX = scale
        scaleY = scale
        alpha = 1f - ((offset - travel) / source.height).coerceIn(0f, 1f)

        // A tablet's centered sheet may be narrower than the activity.
        val limit = (sheetWidth / 2f - source.width).coerceAtLeast(0f)
        val delta = source.center.x - (origin.x + size.width / 2f)
        translationX = delta.coerceIn(-limit, limit) * collapsed
    }
}
