package io.github.otoha.ios

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.LazyRow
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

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
internal fun MiniPlayer(session: Listening, toggle: () -> Unit, expand: () -> Unit) {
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
            ScrollingName(queue.current.title)
            Caption(session.error ?: "${clock(session.positionMs)} · ${queue.work.circle}")
        }
        Toggle(session, toggle)
        IconButton(onClick = session::stop) { Icon(Icons.Default.Close, "停止播放") }
    }
}

@Composable
private fun Toggle(session: Listening, toggle: () -> Unit, large: Boolean = false) {
    FilledIconButton(
        onClick = toggle,
        enabled = !session.refreshing,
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
internal fun PlayerScreen(captions: Captions, session: Listening, toggle: () -> Unit, collapse: () -> Unit) {
    val queue = session.queue ?: return
    var panel by remember { mutableStateOf(PlayerPanel.QUEUE) }
    val current = queue.current
    val lyrics = panel == PlayerPanel.SUBTITLES && current.subtitleUrl != null
    val chapters = panel == PlayerPanel.CHAPTERS && current.chapters.isNotEmpty()
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(horizontal = 22.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = collapse) { Icon(Icons.Default.KeyboardArrowDown, "收起播放器") }
            Text("正在播放", Modifier.weight(1f), textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold)
            PlaylistButton(queue.work, session)
            FavoriteButton(queue.work, session)
        }
        LazyColumn(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            item {
                Cover(queue.work, Modifier.padding(vertical = 16.dp).fillMaxWidth(0.88f).aspectRatio(1.2f))
                CopyTarget(queue.current.title, collapse) {
                    ScrollingName(queue.current.title, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold))
                }
                ScrollingName(queue.work.title, Modifier.padding(vertical = 6.dp))
                if (session.error != null) {
                    session.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
                Progress(session)
                Controls(session, queue, toggle)
                if (current.subtitleUrl != null) {
                    val line = captions.currentText(session.positionMs)
                    Text(
                        line.ifBlank { "查看字幕时间轴" },
                        Modifier.fillMaxWidth().clickable { panel = PlayerPanel.SUBTITLES }.padding(vertical = 10.dp),
                        textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium,
                    )
                }
                PlaybackOptions(session)
                LazyRow(verticalAlignment = Alignment.CenterVertically) {
                    item { TextButton(onClick = { panel = PlayerPanel.QUEUE }) {
                        Text("队列 ${queue.index + 1} / ${queue.tracks.size}")
                    } }
                    if (current.chapters.isNotEmpty()) item {
                        TextButton(onClick = { panel = PlayerPanel.CHAPTERS }) { Text("章节") }
                    }
                    if (current.subtitleUrl != null) item {
                        TextButton(onClick = { panel = PlayerPanel.SUBTITLES }) { Text("字幕") }
                        TextButton(onClick = {
                            session.preferences { it.copy(floatingSubtitles = !it.floatingSubtitles) }
                        }) { Text(if (session.library.floatingSubtitles) "关闭悬浮" else "应用内悬浮") }
                    }
                }
            }
            if (lyrics) {
                val lines = captions.cues
                val message = captions.error
                when {
                    message != null -> item { Message(message) { captions.retry++ } }
                    lines == null -> item { Loading() }
                    lines.isEmpty() -> item { Message("未找到可显示的字幕") }
                    else -> itemsIndexed(lines) { _, cue ->
                        val active = session.positionMs in cue.startMs until cue.endMs
                        Text(
                            cue.text,
                            modifier = Modifier.fillMaxWidth().clickable { session.seek(cue.startMs) }.padding(vertical = 10.dp),
                            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                        )
                    }
                }
            } else if (chapters) {
                itemsIndexed(current.chapters) { _, chapter ->
                    CopyTarget(chapter.title, { session.seek(chapter.startMs) }, Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Caption(clock(chapter.startMs))
                            ScrollingName(chapter.title, Modifier.weight(1f))
                        }
                    }
                }
            } else {
                itemsIndexed(queue.tracks, key = { _, track -> track.id }) { index, track ->
                    TrackRow(track, index, index == queue.index) { session.select(queue.copy(index = index)) }
                }
            }
        }
    }
}

@Composable
private fun Controls(session: Listening, queue: Queue, toggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = { session.skip(-1) }, enabled = queue.index > 0) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "上一首", Modifier.size(32.dp))
        }
        TextButton(onClick = { session.seek(session.positionMs - 5_000L) }) { Text("−5s") }
        Toggle(session, toggle, large = true)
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

private enum class PlayerPanel { QUEUE, SUBTITLES, CHAPTERS }

internal class Captions {
    var cues by mutableStateOf<List<Cue>?>(null)
    var error by mutableStateOf<String?>(null)
    var retry by mutableStateOf(0)

    fun currentText(position: Long): String = cues.orEmpty().asSequence()
        .takeWhile { it.startMs <= position }.filter { position < it.endMs }.joinToString("\n") { it.text }
}

@Composable
internal fun rememberCaptions(session: Listening, catalog: Catalog): Captions {
    val url = session.queue?.current?.subtitleUrl
    val captions = remember(url) { Captions() }
    LaunchedEffect(url, captions.retry, session.online) {
        if (url == null || captions.cues != null) return@LaunchedEffect
        if (!session.online) {
            captions.error = "网络不可用，恢复连接后会重试字幕"
            return@LaunchedEffect
        }
        captions.error = null
        try {
            captions.cues = catalog.subtitles(url)
        } catch (failure: CatalogException) {
            captions.error = failure.message
        }
    }
    return captions
}

@Composable
private fun PlaybackOptions(session: Listening) {
    var menu by remember { mutableStateOf(false) }
    var left by remember(session.sleep) { mutableStateOf(session.remainingSeconds()) }
    LaunchedEffect(session.sleep) {
        while (session.sleep.minutes > 0) {
            left = session.remainingSeconds()
            delay(1000)
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        val repeat = session.library.repeatMode
        TextButton(onClick = {
            session.preferences { it.copy(repeatMode = RepeatMode.entries[(repeat.ordinal + 1) % RepeatMode.entries.size]) }
        }) { Text(repeat.label) }
        Box {
            TextButton(onClick = { menu = true }) {
                Text(when {
                    session.sleep == Sleep.OFF -> "睡眠定时"
                    session.sleep.minutes > 0 -> clock(left * 1000)
                    else -> session.sleep.label
                })
            }
            DropdownMenu(menu, onDismissRequest = { menu = false }) {
                Sleep.entries.forEach { mode ->
                    DropdownMenuItem(
                        text = { Text(mode.label) },
                        onClick = { session.setTimer(mode); menu = false },
                    )
                }
            }
        }
        val speed = session.library.speed
        TextButton(onClick = { session.speed(speeds[(speeds.indexOf(speed) + 1) % speeds.size]) }) {
            Text("${speed}×")
        }
    }
}
