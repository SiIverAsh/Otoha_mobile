package io.github.otoha.ios

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val speeds = listOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

internal fun clock(milliseconds: Long): String {
    val seconds = milliseconds / 1_000
    val minutes = seconds / 60
    val suffix = (seconds % 60).toString().padStart(2, '0')
    return if (minutes < 60) "$minutes:$suffix" else {
        "${minutes / 60}:${(minutes % 60).toString().padStart(2, '0')}:$suffix"
    }
}

@Composable
internal fun MiniPlayer(session: Listening, expand: () -> Unit) {
    val queue = session.queue ?: return
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(21.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClickLabel = "展开播放器", onClick = expand).padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(queue.work, Modifier.size(46.dp))
        Column(Modifier.weight(1f)) {
            Text(queue.current.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
            Caption(session.error ?: "${clock(session.positionMs)} · ${queue.work.circle}")
        }
        Toggle(session)
        IconButton(onClick = session::stop) { Icon(Icons.Default.Close, "停止播放") }
    }
}

@Composable
private fun Toggle(session: Listening, large: Boolean = false) {
    FilledIconButton(
        onClick = session::toggle,
        modifier = Modifier.size(if (large) 64.dp else 44.dp),
        shape = CircleShape,
    ) {
        if (session.playing) {
            Text("Ⅱ", Modifier.semantics { contentDescription = "暂停" }, fontWeight = FontWeight.Bold, fontSize = 22.sp)
        } else {
            Icon(Icons.Default.PlayArrow, if (session.error == null) "播放" else "重试", Modifier.size(32.dp))
        }
    }
}

@Composable
internal fun PlayerScreen(catalog: Catalog, session: Listening, collapse: () -> Unit) {
    val queue = session.queue ?: return
    var showLyrics by remember { mutableStateOf(false) }
    val lyrics = showLyrics && queue.current.subtitleUrl != null
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(horizontal = 22.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = collapse) { Icon(Icons.Default.KeyboardArrowDown, "收起播放器") }
            Text("正在播放", Modifier.weight(1f), textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold)
            FavoriteButton(queue.work, session)
        }
        LazyColumn(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            item {
                Cover(queue.work, Modifier.padding(vertical = 16.dp).fillMaxWidth(0.88f).aspectRatio(1.2f))
                Text(
                    queue.current.title, fontSize = 21.sp, fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                Caption(queue.work.title, Modifier.padding(vertical = 6.dp))
                if (session.error != null) {
                    session.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
                Progress(session)
                Controls(session, queue)
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = { showLyrics = false }) {
                        Text("队列 ${queue.index + 1} / ${queue.tracks.size}")
                    }
                    TextButton(
                        onClick = { showLyrics = true },
                        enabled = queue.current.subtitleUrl != null,
                    ) { Text("字幕") }
                    val speed = session.library.speed
                    TextButton(onClick = { session.speed(speeds[(speeds.indexOf(speed) + 1) % speeds.size]) }) {
                        Text("${speed}×")
                    }
                }
            }
            if (lyrics) {
                item { queue.current.subtitleUrl?.let { Subtitles(it, catalog, session) } }
            } else {
                itemsIndexed(queue.tracks, key = { _, track -> track.id }) { index, track ->
                    TrackRow(track, index, index == queue.index) { session.select(queue.copy(index = index)) }
                }
            }
        }
    }
}

@Composable
private fun Controls(session: Listening, queue: Queue) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = { session.skip(-1) }, enabled = queue.index > 0) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "上一首", Modifier.size(32.dp))
        }
        TextButton(onClick = { session.seek(session.positionMs - 5_000L) }) { Text("−5s") }
        Toggle(session, large = true)
        TextButton(onClick = { session.seek(session.positionMs + 5_000L) }) { Text("+5s") }
        IconButton(onClick = { session.skip(1) }, enabled = queue.index < queue.tracks.lastIndex) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "下一首", Modifier.size(32.dp))
        }
    }
}

@Composable
private fun Progress(session: Listening) {
    val duration = session.durationMs
    var drag by remember(session.queue?.current?.id) { mutableStateOf<Float?>(null) }
    val progress = if (duration > 0L) (session.positionMs.toFloat() / duration).coerceIn(0f, 1f) else 0f
    Slider(
        value = drag ?: progress,
        onValueChange = { drag = it },
        enabled = duration > 0L && session.error == null,
        onValueChangeFinished = {
            drag?.let { session.seek((it * duration).toLong()) }
            drag = null
        },
        modifier = Modifier.semantics { contentDescription = "播放进度" },
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Caption(clock(drag?.let { (it * duration).toLong() } ?: session.positionMs))
        Caption(if (duration > 0L) clock(duration) else "–:––")
    }
}

@Composable
private fun Subtitles(url: String, catalog: Catalog, session: Listening) {
    var retry by remember(url) { mutableStateOf(0) }
    var cues by remember(url) { mutableStateOf<List<Cue>?>(null) }
    var error by remember(url) { mutableStateOf<String?>(null) }
    LaunchedEffect(url, retry) {
        error = null
        try {
            cues = catalog.subtitles(url)
        } catch (failure: CatalogException) {
            error = failure.message
        }
    }
    val lines = cues
    when {
        error != null -> error?.let { Message(it) { retry++ } }
        lines == null -> Loading()
        lines.isEmpty() -> Message("未找到可显示的字幕")
        else -> Column {
            lines.forEach { cue ->
                val current = session.positionMs in cue.startMs until cue.endMs
                Text(
                    cue.text,
                    modifier = Modifier.fillMaxWidth().clickable { session.seek(cue.startMs) }.padding(vertical = 10.dp),
                    color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (current) FontWeight.Bold else FontWeight.Normal,
                )
            }
        }
    }
}
