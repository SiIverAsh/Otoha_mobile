package io.github.otoha.ios

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

private const val SERIES_BATCH_SIZE = 4
private val categories = listOf("allages" to "全年龄", "boys" to "男性向", "girls" to "女性向")

internal fun FacetKind.title(): String = when (this) {
    FacetKind.TAG -> "标签"
    FacetKind.ACTOR -> "声优"
    FacetKind.CIRCLE -> "社团"
    FacetKind.SERIES -> "系列"
}

@Composable
private fun FacetChip(label: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    FilterChip(
        selected = selected,
        enabled = enabled,
        onClick = onClick,
        shape = CircleShape,
        label = { Text(label, maxLines = 1) },
        border = BorderStroke(1.dp, if (selected) colors.outline else colors.outlineVariant),
        colors = FilterChipDefaults.filterChipColors(
            containerColor = colors.surfaceContainerLow,
            selectedContainerColor = colors.primaryContainer,
            labelColor = colors.onSurfaceVariant,
            selectedLabelColor = colors.onPrimaryContainer,
        ),
    )
}

@Composable
internal fun DiscoveryFilters(state: Discovery, catalog: Catalog, session: Listening) {
    var picker by remember(state.source) { mutableStateOf<FacetKind?>(null) }
    val facets = state.facets
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (source in Source.entries) {
                    FacetChip(source.label, source == state.source) { state.switchSource(source) }
                }
            }
            TextButton(onClick = { state.reload(state.page) }, enabled = !state.loading) { Text("刷新") }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (kind in FacetKind.entries) {
                FacetChip(kind.title(), facets.any { it.kind == kind }, enabled = state.pending == null || !state.loading) {
                    picker = kind
                }
            }
        }
        if (facets.isNotEmpty()) {
            AppliedFilters(state, session)
        } else if (state.source == Source.ASMR18) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((id, label) in categories) {
                    if (id == "allages" || session.library.showRestricted) {
                        FacetChip(label, state.category == id) { state.selectCategory(id) }
                    }
                }
            }
        }
    }
    picker?.let { kind ->
        FacetPicker(kind, state, catalog, session) { picker = null }
    }
}

@Composable
private fun AppliedFilters(state: Discovery, session: Listening) {
    Column {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(state.facets, key = { it.key }) { value ->
                InputChip(
                    selected = true,
                    onClick = { state.remove(value) },
                    modifier = Modifier.widthIn(max = 240.dp),
                    shape = CircleShape,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    label = {
                        Text("${value.kind.title()}：${value.name}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    trailingIcon = { Text("×") },
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = state::clearFilters) { Text("清空筛选") }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (target in state.facets) {
                if (target.source != state.source || target.kind !in listOf(FacetKind.ACTOR, FacetKind.CIRCLE)) continue
                val followed = session.library.follows.any { it.key == target.key }
                OutlinedButton(onClick = { session.follow(target) }) {
                    Text((if (followed) "取消关注" else "关注") + target.kind.title())
                }
            }
        }
    }
}

private class FacetOptions(initial: List<Facet>) {
    var entries by mutableStateOf(initial)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var loading by mutableStateOf(true)
        private set
    var upstream by mutableIntStateOf(0)
        private set
    private val checked = mutableSetOf<String>()

    suspend fun load(catalog: Catalog, source: Source, kind: FacetKind, visible: List<Work>) {
        loading = true
        error = null
        try {
            if (kind == FacetKind.SERIES && source == Source.ASMR_ONE) {
                loadSeries(catalog, visible)
            } else {
                val remote = catalog.facets(source, kind)
                upstream = remote.size
                entries = (remote + entries).distinctBy { it.key }
            }
        } catch (failure: CatalogException) {
            error = failure.message
        } finally {
            loading = false
        }
    }

    // ASMR.one does not have a complete series directory. Look up visible cards in batches.
    private suspend fun loadSeries(catalog: Catalog, works: List<Work>) = coroutineScope {
        for (batch in works.filterNot { it.key in checked }.chunked(SERIES_BATCH_SIZE)) {
            val results = batch.map { work ->
                async {
                    try {
                        val series = catalog.series(work)
                        checked.add(work.key)
                        series
                    } catch (failure: CatalogException) {
                        error = failure.message
                        null
                    }
                }
            }.awaitAll()
            entries = (entries + results.filterNotNull()).distinctBy { it.key }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FacetPicker(
    kind: FacetKind,
    state: Discovery,
    catalog: Catalog,
    session: Listening,
    dismiss: () -> Unit,
) {
    val source = state.source
    val tags = kind == FacetKind.TAG
    val selected = state.facets.filter { it.source == source && it.kind == kind }.associateBy { it.key }
    val works = state.result?.works.orEmpty().filter(session.library::visible)
    val options = remember(source, kind, catalog.mirror) {
        val local = session.library.favorites.filter(session.library::visible).flatMap { it.facets } +
            session.library.follows + selected.values + state.discovered(source, kind)
        FacetOptions(local.filter { it.source == source && it.kind == kind }.distinctBy { it.key })
    }
    var query by remember { mutableStateOf("") }
    var draft by remember(selected) { mutableStateOf(selected) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(options, works, attempt) { options.load(catalog, source, kind, works) }
    val matches = remember(options.entries, query) {
        val term = query.trim()
        options.entries.filter { value ->
            value.name.contains(term, ignoreCase = true) ||
                (source == Source.ASMR_ONE && tags && (value.japaneseTagName.contains(term, ignoreCase = true) ||
                    value.queryValue.contains(term, ignoreCase = true)))
        }
    }
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("选择${kind.title()}", style = MaterialTheme.typography.titleLarge)
            Caption(when {
                tags -> "可多选，作品需同时匹配所选标签。"
                source == Source.ASMR_ONE && kind == FacetKind.SERIES -> "按名称查找已发现的 DLsite 系列。打开时会补查本页可见作品的系列资料。"
                else -> "声优、社团和系列各可选一个，可与标签组合筛选。"
            })
            OutlinedTextField(
                value = query, onValueChange = { query = it }, label = { Text("检索选项名称") },
                supportingText = { Text("只检索此选项列表，不是作品全站关键词搜索") },
                singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            Caption(if (options.upstream > 0) "站点选项 ${options.upstream} 个 · 共 ${options.entries.size} 个"
                else "已发现 ${options.entries.size} 个选项，来自已加载的作品与详情，可能不是完整列表。")
            if (options.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            options.error?.let { message ->
                Caption("站点选项暂不可用：$message。已发现的选项仍可选择。")
                TextButton(onClick = { attempt++ }, enabled = !options.loading) { Text("重试加载站点选项") }
            }
            HorizontalDivider()
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 440.dp)) {
                items(matches, key = { it.key }) { value ->
                    PickerRow(value.name, value.key in draft, multiple = tags) {
                        if (tags) {
                            draft = if (value.key in draft) draft - value.key else draft + (value.key to value)
                        } else {
                            state.apply(kind, listOf(value))
                            dismiss()
                        }
                    }
                }
                if (matches.isEmpty() && !options.loading) item {
                    Caption(if (query.isBlank()) "暂未发现可选择的${kind.title()}" else "没有匹配的选项")
                }
            }
            Row(Modifier.fillMaxWidth().padding(bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = dismiss) { Text("取消") }
                if (tags) {
                    Text("已选 ${draft.size} 个标签", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Button(
                        enabled = draft.keys != selected.keys,
                        onClick = {
                            draft.values.filterNot { it.key in selected }.forEach(session::visit)
                            state.apply(kind, draft.values.toList())
                            dismiss()
                        },
                    ) { Text("应用") }
                }
            }
        }
    }
}

@Composable
private fun PickerRow(name: String, selected: Boolean, multiple: Boolean, select: () -> Unit) {
    val background = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface
    val action = if (multiple) Modifier.toggleable(selected, role = Role.Checkbox) { select() }
        else Modifier.clickable(onClick = select)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(background).then(action)
            .padding(horizontal = 12.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (multiple) Checkbox(checked = selected, onCheckedChange = null)
        else if (selected) Text("已选", color = MaterialTheme.colorScheme.primary)
    }
}
