package io.github.otoha.mobile

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.otoha.core.FacetValue
import io.github.otoha.core.WorkSummary

private const val ALBUM_COLUMNS = 2

/** Keeps standalone works in the grid and groups series at their first visible member. */
internal fun LazyGridScope.workAlbumItems(
    works: List<WorkSummary>,
    onOpen: (WorkSummary) -> Unit,
    countScope: String = "本页",
    selectedSeries: FacetValue? = null,
    onBrowseSeries: ((FacetValue) -> Unit)? = null,
) {
    val groups = works.groupBy { work -> work.series?.let { "series:${it.key}" } ?: work.ref.key }
    groups.forEach { (groupKey, members) ->
        val first = members.first()
        val series = first.series
        if (series == null) {
            item(key = groupKey, contentType = "work") { WorkCard(first) { onOpen(first) } }
        } else {
            val isSelected = selectedSeries?.key == series.key
            item(key = "$groupKey:$isSelected", span = { GridItemSpan(maxLineSpan) }, contentType = "series") {
                SeriesAlbum(
                    series = series,
                    cover = members.firstOrNull { it.coverUrl.isNotBlank() } ?: first,
                    countLabel = "$countScope ${members.size} 部",
                    initiallyExpanded = isSelected,
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        members.chunked(ALBUM_COLUMNS).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                row.forEach { work ->
                                    key(work.ref.key) {
                                        WorkCard(work, Modifier.weight(1f)) { onOpen(work) }
                                    }
                                }
                                if (row.size < ALBUM_COLUMNS) Spacer(Modifier.weight(1f))
                            }
                        }
                        if (!isSelected && onBrowseSeries != null) {
                            OtohaTextButton(
                                onClick = { onBrowseSeries(series) },
                                label = "按此系列筛选",
                                modifier = Modifier.align(Alignment.End),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SeriesAlbum(
    series: FacetValue,
    cover: WorkSummary,
    countLabel: String,
    initiallyExpanded: Boolean,
    content: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var expanded by rememberSaveable { mutableStateOf(initiallyExpanded) }
    val chevronAngle by animateFloatAsState(if (expanded) 180f else 0f, label = "series chevron")
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = colors.surfaceContainer,
        border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.20f)),
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.horizontalGradient(listOf(colors.primary.copy(alpha = 0.11f), colors.surfaceContainer)),
                    )
                    .clickable(
                        role = Role.Button,
                        onClickLabel = if (expanded) "收起作品" else "展开作品",
                        onClick = { expanded = !expanded },
                    )
                    .semantics { stateDescription = if (expanded) "已展开" else "已折叠" }
                    .padding(horizontal = 14.dp, vertical = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AlbumSleeve(cover)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("DLsite 系列", style = MaterialTheme.typography.labelSmall, color = colors.primary)
                    ScrollingTitle(
                        series.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "$countLabel · ${series.source.displayName()}",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
                Box(
                    Modifier.size(28.dp).background(colors.primary.copy(alpha = 0.10f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_player_expand),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp).rotate(chevronAngle),
                        tint = colors.primary,
                    )
                }
            }
            AnimatedVisibility(visible = expanded) { content() }
        }
    }
}

@Composable
private fun AlbumSleeve(work: WorkSummary) {
    Box(Modifier.size(width = 85.dp, height = 66.dp)) {
        Spacer(Modifier.align(Alignment.CenterEnd).size(62.dp).vinylSurface())
        Cover(work, Modifier.size(66.dp).shadow(2.dp, RoundedCornerShape(12.dp)))
    }
}
