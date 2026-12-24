package io.github.otoha.ios

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest

private const val COVER_ASPECT_RATIO = 4f / 3f
private val releaseOrders = listOf(
    null to "默认排序",
    false to "发售时间 · 由新到旧",
    true to "发售时间 · 由旧到新",
)

@Composable
internal fun DiscoverScreen(
    state: Discovery,
    catalog: Catalog,
    session: Listening,
    onOpen: (Work) -> Unit,
    onDisplaySettings: (() -> Unit)? = null,
) {
    val library = session.library
    val grid = state.grid
    val recommendations = state.recommendations
    val showRecommendations = !state.searching && !library.privateMode && state.facets.isEmpty() &&
        (state.source == Source.ASMR_ONE || state.category == "allages")
    LaunchedEffect(grid, session.online) {
        if (state.grid === grid) state.load(catalog)
    }
    LaunchedEffect(
        showRecommendations, library.favorites, library.tagVisits, library.recent.map { it.work.key },
        library.showRestricted, session.online, state.result, state.loading,
    ) {
        if (showRecommendations && session.online && !state.loading) {
            recommendations.load(catalog, library, state.recentCards())
        }
    }
    Column(Modifier.fillMaxSize()) {
        if (state.searching) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = state::closeSearch) { Text("‹ 返回") }
                Text("全局搜索", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            }
            SearchControls(state, session)
            if (state.query.isEmpty()) return@Column
        } else {
            DiscoveryHeading(state, session, onOpen)
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            state = state.grid,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(20.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (!state.searching) {
                fullWidth { DiscoveryFilters(state, catalog, session) }
                if (showRecommendations && recommendations.works.isNotEmpty()) {
                    fullWidth {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("猜你喜欢", style = MaterialTheme.typography.titleMedium)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                val visible = recommendations.works.filter(library::visible).distinctBy { it.key }
                                items(visible, key = { it.key }) { work ->
                                    WorkCard(
                                        work, onOpen, Modifier.width(144.dp), showSource = true, catalog = catalog,
                                    )
                                }
                            }
                        }
                    }
                }
                fullWidth { WorkListHeading(state) }
            }
            val response = state.result
            val error = state.error
            if (error != null) fullWidth {
                Message(error) { state.reload(state.page) }
            }
            if (state.loading) fullWidth { Loading() }
            if (response != null) {
                if (response.failedCount > 0) fullWidth {
                    Column {
                        Caption("本页有 ${response.failedCount} 部作品未能完成筛选")
                        TextButton(onClick = state::retryFailed, enabled = !state.loading) { Text("重试失败作品") }
                    }
                }
                if (response.hiddenCount > 0) fullWidth {
                    Column {
                        Caption("本页显示 ${response.works.size} 件 · 按分级设置隐藏 ${response.hiddenCount} 件")
                        if (onDisplaySettings != null) {
                            TextButton(onClick = {
                                state.closeSearch()
                                onDisplaySettings()
                            }) { Text("调整分级显示设置") }
                        }
                    }
                }
                if (response.works.isEmpty() && response.failedCount == 0) fullWidth { EmptyResult(state) }
                val visible = response.works.filter(library::visible).distinctBy { it.key }
                items(visible, key = { it.key }) { work ->
                    WorkCard(work, onOpen, catalog = catalog)
                }
            }
        }
        state.result?.let { page ->
            if (!state.loading) PageControls(state.page, page.totalPages, page.hasMore, state::reload)
        }
    }
}

private fun LazyGridScope.fullWidth(content: @Composable () -> Unit) {
    item(span = { GridItemSpan(maxLineSpan) }) { content() }
}

@Composable
private fun DiscoveryHeading(state: Discovery, session: Listening, onOpen: (Work) -> Unit) {
    var linkOpen by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Otoha", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            if (session.library.privateMode) Text("无痕聆听中", style = MaterialTheme.typography.labelMedium)
        }
        TextButton(onClick = state::openSearch) { Text("全局搜索") }
        TextButton(onClick = { linkOpen = true }) { Text("打开链接") }
    }
    if (linkOpen) WorkLinkDialog(session.library, onOpen) { linkOpen = false }
}

@Composable
private fun EmptyResult(state: Discovery) {
    val other = Source.entries.first { it != state.source }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Caption(when {
            state.searching -> "此音源未找到相关作品"
            state.facets.isNotEmpty() -> "本页没有符合当前条件的作品"
            else -> "音源暂未返回作品"
        })
        TextButton(onClick = { state.switchSource(other) }) { Text("切换到 ${other.label}") }
    }
}

@Composable
internal fun WorkListHeading(state: Discovery) {
    var expanded by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (state.searching) "“${state.query}”的搜索结果" else "作品列表",
            Modifier.weight(1f).semantics { heading() },
            style = if (state.searching) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (state.source == Source.ASMR_ONE) {
            Box {
                TextButton(onClick = { expanded = true }) {
                    Text(releaseOrders.first { it.first == state.ascending }.second)
                    Icon(Icons.Default.ArrowDropDown, "作品排序")
                }
                DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                    for ((value, label) in releaseOrders) {
                        DropdownMenuItem(
                            text = { Text(label) },
                            onClick = {
                                expanded = false
                                state.order(value)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun PageControls(page: Int, totalPages: Int?, hasMore: Boolean, onPage: (Int) -> Unit) {
    var jump by remember(page) { mutableStateOf(false) }
    HorizontalDivider()
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = { onPage(page - 1) }, enabled = page > 1) { Text("上一页") }
        TextButton(
            onClick = { jump = true },
            modifier = Modifier.semantics { stateDescription = "点击输入页码" },
        ) { Text("第 $page 页") }
        TextButton(onClick = { onPage(page + 1) }, enabled = hasMore && page < Int.MAX_VALUE) { Text("下一页") }
    }
    if (jump) {
        var input by remember { mutableStateOf("") }
        val target = input.trim().toIntOrNull()
        val last = if (hasMore) totalPages else page
        val error = when {
            input.isBlank() -> null
            target == null || target < 1 -> "请输入大于 0 的整数"
            target == page -> "当前已在第 $page 页"
            last != null && target > last -> "最后一页是第 $last 页"
            else -> null
        }
        val submit = {
            if (target != null && error == null) {
                jump = false
                onPage(target)
            }
        }
        AlertDialog(
            onDismissRequest = { jump = false },
            title = { Text("跳转到指定页") },
            text = {
                OutlinedTextField(
                    value = input, onValueChange = { input = it }, label = { Text("页码") },
                    isError = error != null, supportingText = { if (error != null) Text(error) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { submit() }), singleLine = true,
                )
            },
            confirmButton = { TextButton(onClick = submit, enabled = target != null && error == null) { Text("跳转") } },
            dismissButton = { TextButton(onClick = { jump = false }) { Text("取消") } },
        )
    }
}

@Composable
internal fun WorkCard(
    work: Work,
    onOpen: (Work) -> Unit,
    modifier: Modifier = Modifier,
    showSource: Boolean = false,
    catalog: Catalog? = null,
) {
    val shape = RoundedCornerShape(18.dp)
    val colors = MaterialTheme.colorScheme
    var metadata by remember(work.key) { mutableStateOf(false) }
    var details by remember(work) { mutableStateOf<Work?>(null) }
    var failure by remember(work) { mutableStateOf<String?>(null) }
    var attempt by remember(work) { mutableIntStateOf(0) }
    val needsCast = work.source == Source.ASMR18 && work.voices.isEmpty()
    LaunchedEffect(work, catalog, metadata || needsCast, attempt) {
        if (catalog == null || details != null || (!metadata && !needsCast)) return@LaunchedEffect
        failure = null
        try {
            details = catalog.metadata(work)
        } catch (error: CatalogException) {
            failure = error.message
        }
    }
    val card = details ?: work
    Card(
        modifier = modifier.fillMaxWidth().clip(shape).combinedClickable(
            onClickLabel = "打开作品详情", onClick = { onOpen(work) },
            onLongClickLabel = "查看作品资料", onLongClick = { metadata = true },
        ),
        shape = shape,
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainer),
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.3f)),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(COVER_ASPECT_RATIO)) {
            Cover(work, Modifier.fillMaxSize())
            if (card.releaseDate.isNotBlank()) {
                Text(
                    card.releaseDate,
                    Modifier.align(Alignment.TopEnd).padding(6.dp).background(colors.inverseSurface, CircleShape)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    style = MaterialTheme.typography.labelSmall, color = colors.inverseOnSurface,
                )
            }
        }
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ProvideTextStyle(MaterialTheme.typography.titleSmall) {
                ScrollingName(work.title)
            }
            if (work.restricted) {
                Text(
                    "限制级", Modifier.background(colors.secondaryContainer, CircleShape)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    style = MaterialTheme.typography.labelSmall, color = colors.onSecondaryContainer,
                )
            }
            val provider = work.source.label.takeIf { showSource }.orEmpty()
            val credits = listOf(provider, card.workNumber, card.circle).filter(String::isNotBlank).joinToString(" · ")
            if (credits.isNotEmpty()) {
                Text(credits, style = MaterialTheme.typography.labelSmall, color = colors.secondary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (card.voices.isNotEmpty()) {
                Text(card.voices.joinToString(" / "), style = MaterialTheme.typography.bodySmall,
                    color = colors.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    if (metadata) {
        AlertDialog(
            onDismissRequest = { metadata = false },
            title = { Text("作品资料") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(card.title, style = MaterialTheme.typography.titleMedium)
                    Caption(listOf(card.source.label, card.workNumber, card.releaseDate).filter(String::isNotBlank)
                        .joinToString(" · "))
                    if (card.circle.isNotBlank()) Text("社团　${card.circle}")
                    val credits = listOf(
                        "声优" to card.voices, "脚本" to card.scenarioWriters,
                        "插画" to card.illustrators, "音乐" to card.musicians, "标签" to card.tags,
                    )
                    for ((title, names) in credits) {
                        if (names.isNotEmpty()) Text("$title　${names.joinToString(" / ")}")
                    }
                    if (catalog != null && details == null && failure == null) Loading()
                    failure?.let { Message(it) { attempt++ } }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    metadata = false
                    onOpen(work)
                }) { Text("打开作品详情") }
            },
            dismissButton = { TextButton(onClick = { metadata = false }) { Text("关闭") } },
        )
    }
}

/** A long press only opens the menu. Copying needs a second, explicit tap. */
@Composable
internal fun CopyTarget(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    var expanded by remember(text) { mutableStateOf(false) }
    // Compose 1.10.3 exposes plain-text ClipEntry constructors only on each platform.
    val clipboard = LocalClipboardManager.current
    Box(modifier.combinedClickable(
        onClick = onClick,
        onLongClickLabel = "显示复制按钮",
        onLongClick = { expanded = true },
    )) {
        content()
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(text = { Text("复制") }, onClick = {
                clipboard.setText(AnnotatedString(text))
                expanded = false
            })
        }
    }
}

@Composable
internal fun Loading() {
    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(30.dp))
    }
}

@Composable
internal fun Cover(work: Work, modifier: Modifier) {
    val origin = when (work.source) {
        Source.ASMR_ONE -> "https://asmr.one"
        Source.ASMR18 -> "https://asmr18.fans"
    }
    Artwork(work.key, work.coverUrl, origin, modifier)
}

@Composable
internal fun Cover(id: String, coverUrl: String?, modifier: Modifier) =
    Artwork(id, coverUrl, "https://www.dlsite.com", modifier)

@Composable
private fun Artwork(id: String, coverUrl: String?, origin: String, modifier: Modifier) {
    Box(
        modifier.clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Text("♪", Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.headlineLarge,
            color = MaterialTheme.colorScheme.primary)
        if (!coverUrl.isNullOrBlank()) {
            val context = LocalPlatformContext.current
            val request = remember(context, id, coverUrl, origin) {
                val headers = NetworkHeaders.Builder()
                    .set("User-Agent", "Mozilla/5.0 (compatible; OtohaMobile/0.1)")
                    .set("Origin", origin)
                    .set("Referer", "$origin/")
                    .build()
                ImageRequest.Builder(context).data(coverUrl).httpHeaders(headers).build()
            }
            AsyncImage(
                model = request, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
