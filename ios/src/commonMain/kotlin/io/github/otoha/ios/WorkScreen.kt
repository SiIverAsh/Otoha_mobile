package io.github.otoha.ios

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.ui.draw.clip
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

internal data class WorkActions(
    val back: () -> Unit, val expand: () -> Unit, val open: (Work) -> Unit, val filter: (Facet) -> Unit,
)

@Composable
internal fun WorkScreen(work: Work, catalog: Catalog, session: Listening, actions: WorkActions) {
    var request by remember { mutableStateOf(0) }
    var loaded by remember { mutableStateOf<WorkDetail?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val restricted = session.library.showRestricted
    LaunchedEffect(work.key, request, restricted) {
        error = null
        try {
            loaded = catalog.detail(work, restricted)
        } catch (failure: CatalogException) {
            error = failure.message
        }
    }
    val detail = loaded
    var enriched by remember { mutableStateOf<Work?>(null) }
    val summary = enriched ?: detail?.work ?: work
    var series by remember { mutableStateOf<Facet?>(null) }
    var related by remember { mutableStateOf<List<Work>>(emptyList()) }
    var extraError by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableStateOf(0) }
    LaunchedEffect(detail, retry) {
        if (detail == null) return@LaunchedEffect
        extraError = null
        try {
            enriched = catalog.metadata(detail.work)
            if (summary.source == Source.ASMR_ONE) series = catalog.series(summary)
        } catch (failure: CatalogException) {
            extraError = failure.message
        }
        try {
            related = catalog.relatedEditions(summary)
        } catch (failure: CatalogException) {
            extraError = failure.message
        }
    }
    val editions = (detail?.editions.orEmpty() + related).filter(session.library::visible)
        .filterNot { it.key == summary.key }.distinctBy { it.key }
    var translated by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    val names = remember(detail, editions) { detail?.names(editions).orEmpty() }
    Column(Modifier.padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = actions.back) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "返回") }
            Text("作品详情", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            if (names.isNotEmpty()) TranslationButton(names, session.library.translationLanguage, catalog) {
                translated = it
            }
            if (detail != null) {
                PlaylistButton(summary, session)
                FavoriteButton(summary, session)
            }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Cover(summary, Modifier.size(116.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        ScrollingName(translated[summary.title] ?: summary.title, style = MaterialTheme.typography.titleLarge)
                        Caption(listOf(summary.source.label, summary.workNumber, summary.releaseDate)
                            .filter(String::isNotEmpty).joinToString(" · "))
                        Caption(summary.circle)
                        if (summary.voices.isNotEmpty()) Caption(summary.voices.joinToString(" / "))
                    }
                }
            }
            item {
                if (summary.illustrators.isNotEmpty()) Caption("画师 · " + summary.illustrators.joinToString("、"))
                if (summary.scenarioWriters.isNotEmpty()) Caption("脚本 · " + summary.scenarioWriters.joinToString("、"))
                if (summary.musicians.isNotEmpty()) Caption("音乐 · " + summary.musicians.joinToString("、"))
            }
            item { WorkFacets((summary.facets + listOfNotNull(series)).distinctBy { it.key }, session, actions.filter) }
            if (editions.isNotEmpty()) item {
                Caption("语言版本")
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(editions, key = { it.key }) { edition ->
                        FilterChip(
                            false, onClick = { actions.open(edition) },
                            label = { Text(translated[edition.title] ?: edition.title) },
                        )
                    }
                }
            }
            if (extraError != null) item { extraError?.let { Message(it) { retry++ } } }
            val number = canonicalNumber(summary.workNumber)
            if (number.isNotEmpty() && detail != null) item {
                val section = storefront(number, summary.restricted)
                val page = "https://www.dlsite.com/$section/work/=/product_id/$number.html"
                Introduction(number, page, catalog, detail.productHtml)
            }
            detail?.metadataWarning?.let { warning -> item { Caption(warning) } }
            when {
                error != null -> item { error?.let { Message(it) { request++ } } }
                detail == null -> item { Loading() }
                detail.tracks.isEmpty() -> item { Message("该作品暂时没有可播放的音轨") }
                else -> item { TrackSelection(detail, session, translated, actions.expand) }
            }
        }
    }
}

@Composable
private fun TranslationButton(
    names: List<String>, language: String, catalog: Catalog, display: (Map<String, String>) -> Unit,
) {
    var confirm by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    var show by remember { mutableStateOf(false) }
    var translations by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect
        try {
            translations = translateNames(names, language, catalog::requestText)
            show = true
            display(translations)
        } catch (failure: CatalogException) {
            error = failure.message
        } finally {
            running = false
        }
    }
    TextButton(onClick = {
        when {
            running -> running = false
            translations.isEmpty() -> confirm = true
            else -> {
                show = !show
                display(if (show) translations else emptyMap())
            }
        }
    }) { Text(if (running) "取消" else if (show) "原文" else "翻译") }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("翻译为${translationLanguages.getValue(language)}？") },
        text = { Text("将通过非官方网页接口向 Google 发送作品名、目录、版本、章节和音轨名。无痕模式下也会发送，不上传音频或播放地址。") },
        confirmButton = { TextButton(onClick = { confirm = false; running = true }) { Text("翻译") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } },
    )
    error?.let { message ->
        AlertDialog(
            onDismissRequest = { error = null }, text = { Text(message) },
            confirmButton = { TextButton(onClick = { error = null }) { Text("知道了") } },
        )
    }
}

@Composable
private fun WorkFacets(facets: List<Facet>, session: Listening, filter: (Facet) -> Unit) {
    val colors = MaterialTheme.colorScheme
    for (kind in listOf(FacetKind.CIRCLE, FacetKind.ACTOR, FacetKind.SERIES, FacetKind.TAG)) {
        val group = facets.filter { it.kind == kind }
        if (group.isEmpty()) continue
        Caption(kind.title(), Modifier.padding(top = 8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            group.forEach { facet ->
                Row(
                    Modifier.clip(CircleShape).background(colors.secondaryContainer),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CopyTarget(facet.name, { filter(facet) }) {
                        Text(facet.name, Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            style = MaterialTheme.typography.labelLarge)
                    }
                    if (kind == FacetKind.CIRCLE || kind == FacetKind.ACTOR) {
                        TextButton(onClick = { session.follow(facet) }) {
                            Text(if (session.library.follows.any { it.key == facet.key }) "已关注" else "关注")
                        }
                    }
                }
            }
        }
    }
}

/** Pause at each edge so the ending stays readable before returning. */
@Composable
internal fun ScrollingName(
    name: String, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.titleSmall,
) {
    key(name) {
        val scroll = rememberScrollState()
        val end = scroll.maxValue
        LaunchedEffect(end) {
            if (end == Int.MAX_VALUE || end <= 0) return@LaunchedEffect
            val spec = tween<Float>((end * 12).coerceIn(1500, 30000), easing = LinearEasing)
            while (true) {
                delay(1500)
                scroll.animateScrollTo(end, spec)
                delay(1200)
                scroll.animateScrollTo(0, spec)
            }
        }
        Text(name, modifier.horizontalScroll(scroll, enabled = false), maxLines = 1, style = style)
    }
}

@Composable
private fun TrackSelection(detail: WorkDetail, session: Listening, translated: Map<String, String>, expand: () -> Unit) {
    val versions = remember(detail) { detail.tracks.groupBy { it.directory } }
    val saved = session.library.recent.firstOrNull { it.work.key == detail.work.key }
    val resume = remember(saved?.trackId, detail) { saved?.let { detail.queueFor(it.trackId) } }
    var folder by remember(detail) { mutableStateOf(resume?.current?.directory ?: versions.keys.first()) }
    val tracks = versions.getValue(folder)
    val resumeHere = resume?.current?.directory == folder
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (versions.size > 1) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(versions.keys.toList()) { path ->
                    FilterChip(
                        selected = folder == path,
                        onClick = { folder = path },
                        label = { Text(path.joinToString(" / ") { translated[it] ?: it }.ifEmpty { "主目录" }) },
                    )
                }
            }
        }
        Button(
            onClick = {
                if (saved != null && resume != null && resumeHere) {
                    session.resume(resume, saved)
                } else {
                    session.select(Queue(detail.work, tracks, 0))
                }
                expand()
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(Icons.Default.PlayArrow, null)
            Text(if (saved != null && resumeHere) "接着听 · ${clock(saved.positionMs)}" else "从头播放")
        }
        if (saved != null && resume == null) Caption("上次的音轨已变化，请重新选择")
        Text("音轨 · ${tracks.size}", style = MaterialTheme.typography.titleMedium)
        tracks.forEachIndexed { index, track ->
            key(track.id) {
                val active = session.queue?.work?.key == detail.work.key && session.queue?.current?.id == track.id
                TrackRow(track, index, active, translated[track.title] ?: track.title) {
                    session.select(Queue(detail.work, tracks, index))
                    expand()
                }
            }
        }
    }
}

@Composable
internal fun TrackRow(track: Track, index: Int, active: Boolean, name: String = track.title, select: () -> Unit) {
    CopyTarget(name, select, Modifier.fillMaxWidth().clip(CircleShape)) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (active) Icon(Icons.Default.PlayArrow, "当前播放") else Caption((index + 1).toString().padStart(2, '0'))
            ScrollingName(name, Modifier.weight(1f))
            if (track.subtitleUrl != null) Caption("字幕")
            if (track.durationMs > 0) Caption(clock(track.durationMs))
        }
    }
}
