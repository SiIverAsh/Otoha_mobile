package io.github.otoha.ios

import androidx.compose.foundation.clickable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun WorkScreen(work: Work, catalog: Catalog, session: Listening, back: () -> Unit, expand: () -> Unit) {
    var request by remember(work.id) { mutableStateOf(0) }
    var loaded by remember(work.id) { mutableStateOf<WorkDetail?>(null) }
    var error by remember(work.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(work.id, request) {
        error = null
        try {
            loaded = catalog.detail(work.id)
        } catch (failure: CatalogException) {
            error = failure.message
        }
    }
    val detail = loaded
    val summary = detail?.work ?: work
    Column(Modifier.padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "返回") }
            Text("作品详情", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            FavoriteButton(summary, session)
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Cover(summary, Modifier.size(116.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(summary.title, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Caption(summary.circle)
                        if (summary.voices.isNotEmpty()) Caption(summary.voices.joinToString(" / "))
                    }
                }
                if (summary.tags.isNotEmpty()) {
                    Caption(summary.tags.joinToString("  ·  "), Modifier.padding(top = 12.dp))
                }
            }
            when {
                error != null -> item { error?.let { Message(it) { request++ } } }
                detail == null -> item { Loading() }
                detail.tracks.isEmpty() -> item { Message("该作品暂时没有可播放的音轨") }
                else -> item { TrackSelection(detail, session, expand) }
            }
        }
    }
}

@Composable
private fun TrackSelection(detail: WorkDetail, session: Listening, expand: () -> Unit) {
    val versions = remember(detail) { detail.tracks.groupBy { it.directory } }
    val saved = session.library.recent.firstOrNull { it.work.id == detail.work.id }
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
                        label = { Text(path.joinToString(" / ").ifEmpty { "主目录" }) },
                    )
                }
            }
        }
        Button(
            onClick = {
                if (saved != null && resume != null && resumeHere) {
                    session.select(resume, saved.positionMs)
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
        Text("音轨 · ${tracks.size}", fontWeight = FontWeight.Bold, fontSize = 19.sp)
        tracks.forEachIndexed { index, track ->
            key(track.id) {
                TrackRow(track, index, session.queue?.current?.id == track.id) {
                    session.select(Queue(detail.work, tracks, index))
                    expand()
                }
            }
        }
    }
}

@Composable
internal fun TrackRow(track: Track, index: Int, active: Boolean, select: () -> Unit) {
    val tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground
    Row(
        Modifier.fillMaxWidth().clickable(onClick = select).padding(vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Caption((index + 1).toString().padStart(2, '0'))
        Text(track.title, Modifier.weight(1f), color = tint, maxLines = 3, overflow = TextOverflow.Ellipsis)
        if (track.subtitleUrl != null) Caption("字幕")
        if (track.durationMs > 0) Caption(clock(track.durationMs))
    }
}
