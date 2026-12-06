package io.github.otoha.mobile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.otoha.core.WorkSummary

/** Shares the on-demand lookup across every grid and recommendation strip. */
internal val LocalWorkMetadataLoader = staticCompositionLocalOf<suspend (WorkSummary) -> WorkMetadataResult> {
    error("A work metadata loader must be provided by the app")
}

internal val LocalWorkMetadataClosed = staticCompositionLocalOf<(WorkSummary) -> Unit> { {} }

/** Shows known catalog fields immediately and loads the pressed edition's credits on demand. */
@Composable
internal fun WorkMetadataBubble(work: WorkSummary, releaseDate: String, onDismiss: () -> Unit) {
    val loadMetadata = LocalWorkMetadataLoader.current
    val onClosed = LocalWorkMetadataClosed.current
    DisposableEffect(work.ref) { onDispose { onClosed(work) } }
    var attempt by remember { mutableIntStateOf(0) }
    var result by remember(work.ref, attempt) { mutableStateOf<WorkMetadataResult?>(null) }
    LaunchedEffect(work.ref, attempt, loadMetadata) { result = loadMetadata(work) }
    val metadata = (result as? WorkMetadataResult.Loaded)?.metadata
    val actors = (work.actors + metadata?.actors.orEmpty()).distinct()
    val tags = work.tags.ifEmpty { metadata?.tags.orEmpty() }
    DropdownMenu(
        expanded = true,
        onDismissRequest = onDismiss,
        modifier = Modifier.width(288.dp).heightIn(max = 400.dp).semantics { paneTitle = "作品资料" },
        shape = MaterialTheme.shapes.large,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(work.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            Text(
                listOf(work.ref.source.displayName(), work.workNumber).filter(String::isNotBlank).joinToString(" · "),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            HorizontalDivider()
            when (val response = result) {
                null -> MetadataField("画师", "正在读取署名…")
                is WorkMetadataResult.Loaded -> {
                    val credits = response.metadata
                    MetadataField("画师", credits.illustrators.joinToString(" / ").ifBlank { "未标注" })
                    MetadataField("剧本", credits.scenarioWriters.joinToString(" / "))
                    MetadataField("音乐", credits.musicians.joinToString(" / "))
                }
                WorkMetadataResult.Unavailable -> MetadataField("画师", "暂无商品资料")
                WorkMetadataResult.Failed -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("作品署名读取失败", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    OtohaTextButton(onClick = { attempt++ }, label = "重试")
                }
            }
            MetadataField("社团", metadata?.circle.orEmpty().ifBlank { work.circle })
            MetadataField("系列", (work.series ?: metadata?.series)?.name.orEmpty())
            MetadataField("声优", actors.joinToString(" / "))
            MetadataField("发售日", metadata?.releaseDate.orEmpty().ifBlank { releaseDate })
            if (work.languageEditions.size >= 2) {
                MetadataField("语言版本", work.languageEditions.joinToString(" / ") { it.label })
            }
            MetadataField("内容分级", PlayerInfo.ratingLabel(work.rating).orEmpty())
            MetadataField("标签", tags.joinToString(" · "))
            OtohaTextButton(onClick = onDismiss, label = "关闭", modifier = Modifier.align(Alignment.End))
        }
    }
}

@Composable
private fun MetadataField(label: String, value: String) {
    if (value.isBlank()) return
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(
            label,
            Modifier.width(64.dp),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}
