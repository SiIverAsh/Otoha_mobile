package io.github.otoha.mobile

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import io.github.otoha.core.AsmrOneParser
import io.github.otoha.core.WorkSummary

/** Provides the shared credits lookup to work cards and their menus. */
internal val LocalWorkMetadataLoader = staticCompositionLocalOf<(suspend (WorkSummary) -> WorkMetadataResult)?> { null }

internal val LocalWorkMetadataClosed = staticCompositionLocalOf<(WorkSummary) -> Unit> { {} }

/** Loads one edition's credits while its card or menu needs them. */
@Composable
internal fun rememberWorkMetadata(work: WorkSummary, needed: Boolean, attempt: Int = 0): WorkMetadataResult? {
    if (!needed) return null
    val loadMetadata = LocalWorkMetadataLoader.current ?: return WorkMetadataResult.Unavailable
    var result by remember(work.ref, loadMetadata, attempt) { mutableStateOf<WorkMetadataResult?>(null) }
    LaunchedEffect(work.ref, loadMetadata, attempt) { result = loadMetadata(work) }
    return result
}

/** Keeps the cast next to the edition number, including on narrow recommendation cards. */
@Composable
internal fun Asmr18CardCredits(
    work: WorkSummary,
    showSource: Boolean,
    metadata: WorkMetadataResult? = rememberWorkMetadata(work, needed = work.actors.isEmpty()),
) {
    val actors = work.actors.ifEmpty { (metadata as? WorkMetadataResult.Loaded)?.metadata?.actors.orEmpty() }
    val number = work.workNumber.ifBlank { AsmrOneParser.canonicalWorkNumber(work.ref.id.substringAfterLast('/')) }
    val credit = listOf(number, actors.joinToString(" / ")).filter(String::isNotBlank).joinToString(" · ")
    if (credit.isNotEmpty()) {
        ScrollingTitle(credit, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
    }
    val origin = listOfNotNull(work.ref.source.takeIf { showSource }?.displayName(), work.circle.takeIf(String::isNotBlank))
        .joinToString(" · ")
    if (origin.isNotEmpty()) {
        Text(
            origin,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.secondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Shows catalog fields and the result of the card's metadata lookup. */
@Composable
internal fun WorkMetadataBubble(
    work: WorkSummary,
    releaseDate: String,
    result: WorkMetadataResult?,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val onClosed = LocalWorkMetadataClosed.current
    DisposableEffect(work.ref) { onDispose { onClosed(work) } }
    val metadata = (result as? WorkMetadataResult.Loaded)?.metadata
    val actors = (work.actors + metadata?.actors.orEmpty()).distinct()
    val tags = work.tags.ifEmpty { metadata?.tags.orEmpty() }
    val colors = MaterialTheme.colorScheme
    DropdownMenu(
        expanded = true,
        onDismissRequest = onDismiss,
        offset = DpOffset(0.dp, 6.dp),
        modifier = Modifier.width(316.dp).heightIn(max = 468.dp).semantics { paneTitle = "作品资料" },
        shape = RoundedCornerShape(26.dp),
        containerColor = colors.surface,
        shadowElevation = 6.dp,
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.5f)),
    ) {
        MetadataHeader(work)
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 14.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            MetadataField("社团", metadata?.circle.orEmpty().ifBlank { work.circle })
            MetadataField("系列", (work.series ?: metadata?.series)?.name.orEmpty())
            MetadataField("声优", actors.joinToString(" / "))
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
                    Text(
                        "作品署名读取失败",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.error,
                    )
                    OtohaTextButton(onClick = onRetry, label = "重试")
                }
            }
            MetadataField("发售日", metadata?.releaseDate.orEmpty().ifBlank { releaseDate })
            if (work.languageEditions.size >= 2) {
                MetadataField("语言版本", work.languageEditions.joinToString(" / ") { it.label })
            }
            MetadataField("内容分级", PlayerInfo.ratingLabel(work.rating).orEmpty())
            if (tags.isNotEmpty()) {
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
                MetadataTags(tags)
            }
        }
        OtohaTextButton(
            onClick = onDismiss,
            label = "关闭",
            modifier = Modifier.align(Alignment.End).padding(end = 8.dp),
        )
    }
}

@Composable
private fun MetadataHeader(work: WorkSummary) {
    val colors = MaterialTheme.colorScheme
    val wash = Brush.linearGradient(
        listOf(colors.primaryContainer.copy(alpha = 0.72f), colors.tertiaryContainer.copy(alpha = 0.28f)),
    )
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)
            .background(wash, RoundedCornerShape(19.dp))
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Cover(work, Modifier.width(72.dp).aspectRatio(4f / 3f))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                listOf(work.ref.source.displayName(), work.workNumber).filter(String::isNotBlank).joinToString(" · "),
                style = MaterialTheme.typography.labelMedium,
                color = colors.primary,
            )
            Text(
                work.title,
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun MetadataTags(tags: List<String>) {
    val wave = rememberTagWave()
    val colors = MaterialTheme.colorScheme
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        tags.forEachIndexed { index, tag ->
            Text(
                tag,
                modifier = Modifier.floatingTag(wave, index)
                    .background(colors.primaryContainer.copy(alpha = 0.58f), RoundedCornerShape(50))
                    .padding(horizontal = 11.dp, vertical = 5.dp),
                color = colors.onPrimaryContainer,
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

@Composable
private fun MetadataField(label: String, value: String) {
    if (value.isBlank()) return
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(
            label,
            Modifier.width(68.dp).alignByBaseline(),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(value, modifier = Modifier.weight(1f).alignByBaseline(), style = MaterialTheme.typography.bodyMedium)
    }
}
