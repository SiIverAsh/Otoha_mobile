package io.github.otoha.mobile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.otoha.core.BrowseFilters
import io.github.otoha.core.FacetKind
import io.github.otoha.core.FacetValue
import io.github.otoha.core.SourceId

internal fun FacetKind.title(): String = when (this) {
    FacetKind.TAG -> "标签"
    FacetKind.ACTOR -> "声优"
    FacetKind.CIRCLE -> "社团"
    FacetKind.SERIES -> "系列"
}

/** Displays source options and keeps tag edits local until the user applies them. */
@Composable
internal fun FacetPickerScreen(
    picker: FacetPickerUi,
    selected: BrowseFilters,
    onSelect: (FacetValue) -> Unit,
    onReload: () -> Unit,
    onApplyTags: ((List<FacetValue>) -> Unit)? = null,
) {
    var query by remember(picker.source, picker.kind) { mutableStateOf("") }
    val appliedTags = remember(selected, picker.source) {
        selected.values.filter { it.source == picker.source && it.kind == FacetKind.TAG }.associateBy(FacetValue::key)
    }
    var draftTags by remember(picker.source, picker.kind, appliedTags) { mutableStateOf(appliedTags) }
    val matches = remember(picker.options, query) {
        picker.options.filter { it.name.contains(query.trim(), ignoreCase = true) }
    }
    val instructions = when {
        picker.kind == FacetKind.SERIES && picker.source == SourceId.ASMR_ONE ->
            "可按名称查找已发现的 DLsite 系列，可与声优、社团和标签组合筛选。打开时会补查本页可见作品的系列资料。"
        picker.kind == FacetKind.SERIES -> "按系列名查找合集，可与声优、社团和标签组合筛选，选择后可展开查看其中的作品。"
        onApplyTags != null -> "可多选，作品需同时匹配所选标签。"
        picker.source == SourceId.ASMR18 -> "声优、社团和系列各可选一个，可与标签组合筛选。"
        else -> "声优、社团和系列各可选一个，可与标签组合筛选。结果包含关联翻译版本。"
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("选择${picker.kind.title()}", style = MaterialTheme.typography.titleLarge)
        Text(instructions, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
        OutlinedTextField(value = query, onValueChange = { query = it }, label = { Text("检索选项名称") },
            supportingText = { Text("只检索此选项列表，不是作品全站关键词搜索") },
            singleLine = true, modifier = Modifier.fillMaxWidth())
        Text(if (picker.upstreamCount > 0) "站点选项 ${picker.upstreamCount} 个 · 已发现 ${picker.discoveredCount} 个"
            else "已发现 ${picker.discoveredCount} 个选项，来自已加载的作品与详情，可能不是完整列表。",
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
        if (picker.loading) CircularProgressIndicator()
        if (picker.error != null) {
            Text("站点选项暂不可用：${picker.error}。已发现的选项仍可选择。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            OtohaTextButton(onClick = onReload, label = "重试加载站点选项")
        }
        HorizontalDivider()
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 440.dp),
            contentPadding = PaddingValues(bottom = if (onApplyTags != null) 4.dp else 28.dp),
        ) {
            items(matches, key = { it.key }) { value ->
                val onToggle: ((Boolean) -> Unit)? = if (onApplyTags == null) null else { checked ->
                    draftTags = if (checked) draftTags + (value.key to value) else draftTags - value.key
                }
                FacetPickerOption(
                    name = value.name,
                    isSelected = if (onToggle != null) value.key in draftTags else selected.values.any { it.key == value.key },
                    onSelect = { onSelect(value) },
                    onToggle = onToggle,
                )
            }
            if (matches.isEmpty() && !picker.loading) item {
                Text(if (query.isBlank()) "暂未发现可选择的${picker.kind.title()}" else "没有匹配的选项",
                    Modifier.padding(vertical = 20.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (onApplyTags != null) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("已选 ${draftTags.size} 个标签", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                OtohaButton(
                    onClick = { onApplyTags(draftTags.values.toList()) },
                    label = "应用",
                    enabled = draftTags.keys != appliedTags.keys,
                )
            }
        }
    }
}

@Composable
private fun FacetPickerOption(
    name: String,
    isSelected: Boolean,
    onSelect: () -> Unit,
    onToggle: ((Boolean) -> Unit)?,
) {
    val press = rememberButtonPress()
    val interaction = if (onToggle == null) {
        Modifier.clickable(interactionSource = press.interactionSource, indication = ripple(), onClick = onSelect)
    } else {
        Modifier.toggleable(
            value = isSelected,
            interactionSource = press.interactionSource,
            indication = ripple(),
            role = Role.Checkbox,
            onValueChange = onToggle,
        )
    }
    Row(
        modifier = Modifier.fillMaxWidth().then(press.modifier)
            .clip(RoundedCornerShape(12.dp))
            .selectionTint(isSelected, MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.62f))
            .then(interaction)
            .padding(horizontal = 12.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            name,
            modifier = Modifier.weight(1f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyLarge,
        )
        if (onToggle != null) {
            Checkbox(checked = isSelected, onCheckedChange = null)
        } else if (isSelected) {
            Text("已选", color = MaterialTheme.colorScheme.primary)
        }
    }
}
