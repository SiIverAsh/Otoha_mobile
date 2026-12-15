package io.github.otoha.mobile

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.center
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toOffset
import kotlin.math.abs

private const val INDICATOR_DAMPING = 0.82f
private const val MAX_BADGE_COUNT = 99

private data class BottomNavTab(
    val label: String,
    @param:DrawableRes val iconRes: Int,
    @param:DrawableRes val selectedIconRes: Int,
)

private val BottomNavTabs = listOf(
    BottomNavTab("发现", R.drawable.ic_nav_explore, R.drawable.ic_nav_explore_filled),
    BottomNavTab("收藏", R.drawable.ic_nav_favorite, R.drawable.ic_nav_favorite_filled),
    BottomNavTab("最近", R.drawable.ic_nav_recent, R.drawable.ic_nav_recent_filled),
    BottomNavTab("设置", R.drawable.ic_nav_settings, R.drawable.ic_nav_settings_filled),
)

/** Keeps the tabs in place while one indicator moves between icons. */
@Composable
internal fun OtohaNavigationBar(selectedTab: Int?, followUpdateCount: Int, onSelect: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    var bar by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val centers = remember { mutableStateMapOf<Int, Offset>() }
    val target = selectedTab?.let { centers[it] }
    NavigationBar(
        modifier = Modifier.heightIn(min = 84.dp)
            .onPlaced { bar = it }
            .background(colors.frostedSurface)
            .then(if (target != null) Modifier.tabIndicator(target) else Modifier),
        containerColor = Color.Transparent,
        tonalElevation = 0.dp,
    ) {
        BottomNavTabs.forEachIndexed { index, item ->
            val isSelected = selectedTab == index
            val press = rememberButtonPress()
            NavigationBarItem(
                selected = isSelected,
                onClick = { onSelect(index) },
                modifier = press.modifier.padding(vertical = 2.dp),
                interactionSource = press.interactionSource,
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = colors.onSecondaryContainer,
                    selectedTextColor = colors.primary,
                    indicatorColor = Color.Transparent,
                    unselectedIconColor = colors.onSurfaceVariant,
                    unselectedTextColor = colors.onSurfaceVariant,
                ),
                icon = {
                    val navIcon: @Composable () -> Unit = {
                        Icon(
                            painter = painterResource(if (isSelected) item.selectedIconRes else item.iconRes),
                            contentDescription = null,
                            // Material handles spacing, system insets and RTL.
                            modifier = Modifier.size(26.dp).onPlaced { icon ->
                                val parent = bar ?: return@onPlaced
                                centers[index] = parent.localPositionOf(icon, icon.size.center.toOffset())
                            },
                        )
                    }
                    if (index == 1 && followUpdateCount > 0) {
                        val count = if (followUpdateCount > MAX_BADGE_COUNT) {
                            "${MAX_BADGE_COUNT}+"
                        } else {
                            followUpdateCount.toString()
                        }
                        BadgedBox(badge = { Badge { Text(count) } }) {
                            navIcon()
                        }
                    } else {
                        navIcon()
                    }
                },
                label = {
                    Text(
                        text = item.label,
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
        val pill = Size(minOf(64.dp.toPx(), size.width / BottomNavTabs.size), 34.dp.toPx())
        val radius = CornerRadius(pill.height / 2f)
        val gloss = Brush.verticalGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.24f).compositeOver(colors.secondaryContainer),
                colors.secondaryContainer,
                colors.primary.copy(alpha = 0.12f).compositeOver(colors.secondaryContainer),
            ),
            endY = pill.height,
        )
        val rim = Stroke(width = 1.dp.toPx())
        val highlight = Color.White.copy(alpha = 0.28f)
        val maxStretch = pill.width / 2f
        onDrawBehind {
            val stretch = (trailingX - leading.x).coerceIn(-maxStretch, maxStretch)
            val bounds = Size(pill.width + abs(stretch), pill.height)
            val left = leading.x - pill.width / 2f + minOf(stretch, 0f)
            translate(left, leading.y - pill.height / 2f) {
                drawRoundRect(gloss, size = bounds, cornerRadius = radius)
                drawRoundRect(highlight, size = bounds, cornerRadius = radius, style = rim)
            }
        }
    }
}
