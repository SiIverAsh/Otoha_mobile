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
import androidx.compose.foundation.lazy.grid.items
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

/** Only the discovery catalog's active series filter can request an album. */
internal fun LazyGridScope.workGridItems(
    works: List<WorkSummary>,
    onOpen: (WorkSummary) -> Unit,
    selectedSeries: FacetValue?,
) {
    if (selectedSeries == null) {
        individualWorkItems(works, onOpen)
        return
    }
    val (members, otherWorks) = works.partition { it.series?.key == selectedSeries.key }
    if (members.isNotEmpty()) {
        item(key = "series:${selectedSeries.key}", span = { GridItemSpan(maxLineSpan) }, contentType = "series") {
            SeriesAlbum(selectedSeries, members, onOpen)
        }
    }
    individualWorkItems(otherWorks, onOpen)
}

/** Displays one card per work in the supplied order, including works with known series. */
internal fun LazyGridScope.individualWorkItems(works: List<WorkSummary>, onOpen: (WorkSummary) -> Unit) {
    items(works, key = { it.ref.key }, contentType = { "work" }) { work ->
        WorkCard(work) { onOpen(work) }
    }
}

@Composable
private fun SeriesAlbum(
    series: FacetValue,
    members: List<WorkSummary>,
    onOpen: (WorkSummary) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var expanded by rememberSaveable { mutableStateOf(true) }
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
                AlbumSleeve(members.firstOrNull { it.coverUrl.isNotBlank() } ?: members.first())
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("DLsite 系列", style = MaterialTheme.typography.labelSmall, color = colors.primary)
                    ScrollingTitle(
                        series.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "本页 ${members.size} 部 · ${series.source.displayName()}",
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
            AnimatedVisibility(visible = expanded) { AlbumMembers(members, onOpen) }
        }
    }
}

@Composable
private fun AlbumMembers(members: List<WorkSummary>, onOpen: (WorkSummary) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        members.chunked(ALBUM_COLUMNS).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { work ->
                    key(work.ref.key) { WorkCard(work, Modifier.weight(1f)) { onOpen(work) } }
                }
                if (row.size < ALBUM_COLUMNS) Spacer(Modifier.weight(1f))
            }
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
