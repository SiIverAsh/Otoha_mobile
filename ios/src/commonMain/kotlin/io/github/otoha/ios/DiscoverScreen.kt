package io.github.otoha.ios

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage

internal class Discovery {
    var input by mutableStateOf("")
    var query by mutableStateOf("")
        private set
    var page by mutableStateOf(1)
        private set
    var result by mutableStateOf<CatalogPage?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var grid by mutableStateOf(LazyGridState())
        private set

    fun reload(number: Int) {
        result = null
        error = null
        page = number
        grid = LazyGridState()
    }

    fun submit() {
        query = input.trim()
        reload(1)
    }

    suspend fun load(catalog: Catalog) {
        if (result != null) return
        // Reload replaces the grid before Compose cancels the old job.
        val request = grid
        error = null
        try {
            val response = catalog.browse(query, page)
            if (request === grid) result = response
        } catch (failure: CatalogException) {
            if (request === grid) error = failure.message
        }
    }
}

@Composable
internal fun DiscoverScreen(state: Discovery, catalog: Catalog, session: Listening, onOpen: (Work) -> Unit) {
    LaunchedEffect(state.grid) { state.load(catalog) }
    Column {
        Heading("发现") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Caption("ASMR.one  ·  全年龄")
                IconButton(onClick = { state.reload(state.page) }) { Icon(Icons.Default.Refresh, "刷新") }
            }
        }
        SearchBox(state)
        val page = state.result
        val error = state.error
        when {
            error != null -> Message(error) { state.reload(state.page) }
            page == null -> Loading()
            else -> LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                state = state.grid,
                modifier = Modifier.padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (state.query.isBlank()) "最新作品" else "搜索结果",
                            Modifier.weight(1f),
                            fontWeight = FontWeight.Bold,
                            fontSize = 21.sp,
                        )
                        Caption("第 ${state.page} 页")
                    }
                }
                if (page.works.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) { Message("本页没有符合条件的全年龄作品") }
                }
                items(page.works, key = { it.id }) { work ->
                    Column(Modifier.clip(RoundedCornerShape(14.dp)).clickable { onOpen(work) }) {
                        Box {
                            Cover(work, Modifier.fillMaxWidth().aspectRatio(1.22f))
                            Box(
                                Modifier.align(Alignment.TopEnd).padding(6.dp).size(36.dp)
                                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.9f), CircleShape),
                            ) {
                                FavoriteButton(work, session)
                            }
                        }
                        Text(
                            work.title, Modifier.padding(top = 9.dp), fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp, lineHeight = 21.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                        Caption(work.circle, Modifier.padding(top = 3.dp))
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        TextButton(onClick = { state.reload(state.page - 1) }, enabled = state.page > 1) {
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, null)
                            Text("上一页")
                        }
                        TextButton(onClick = { state.reload(state.page + 1) }, enabled = page.hasMore) {
                            Text("下一页")
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchBox(state: Discovery) {
    val focus = LocalFocusManager.current
    val submit = { focus.clearFocus(); state.submit() }
    OutlinedTextField(
        value = state.input,
        onValueChange = { state.input = it },
        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
        shape = RoundedCornerShape(20.dp),
        placeholder = { Text("搜索作品、声优或社团") },
        singleLine = true,
        leadingIcon = { IconButton(onClick = submit) { Icon(Icons.Default.Search, "搜索") } },
        trailingIcon = {
            if (state.input.isNotEmpty() || state.query.isNotEmpty()) {
                IconButton(onClick = { state.input = ""; submit() }) { Icon(Icons.Default.Clear, "清除搜索") }
            }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { submit() }),
    )
}

@Composable
internal fun Loading() {
    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(30.dp))
    }
}

private val palettes = listOf(
    listOf(Color(0xFF162C4F), Color(0xFF92699E), Color(0xFFF5AC89)),
    listOf(Color(0xFF2D4978), Color(0xFF99BCD6), Color(0xFFFFDDB6)),
    listOf(Color(0xFF084D51), Color(0xFF7FB3A1), Color(0xFFF6E2A6)),
    listOf(Color(0xFF9C4E55), Color(0xFFF1A477), Color(0xFFFFE0A2)),
)

@Composable
internal fun Cover(work: Work, modifier: Modifier) = Cover(work.id, work.coverUrl, modifier)

@Composable
internal fun Cover(id: String, coverUrl: String?, modifier: Modifier) {
    val palette = palettes[id.hashCode().mod(palettes.size)]
    Box(modifier.clip(RoundedCornerShape(14.dp)).background(Brush.verticalGradient(palette))) {
        // Keep missing covers distinct even when names are translated.
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val flipped = id.hashCode() % 2 == 0
            drawCircle(Color(0xFFFFF1CC), h * 0.14f, Offset(w * if (flipped) 0.34f else 0.68f, h * 0.38f))
            repeat(4) { layer ->
                val level = h * (0.48f + layer * 0.11f)
                val rise = if ((layer % 2 == 0) == flipped) h * 0.24f else -h * 0.24f
                val hills = Path().apply {
                    moveTo(0f, level)
                    cubicTo(0.4f * w, level - rise, 0.65f * w, level + rise, w, level - rise * 0.4f)
                    lineTo(w, h)
                    lineTo(0f, h)
                    close()
                }
                drawPath(hills, palette.first().copy(alpha = 0.32f + layer * 0.16f))
            }
        }
        if (coverUrl != null) {
            AsyncImage(
                model = coverUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
