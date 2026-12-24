package io.github.otoha.ios

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** A search has its own selection, independent of the filtered home grid. */
@Composable
internal fun SearchControls(state: Discovery, session: Listening) {
    val focus = LocalFocusManager.current
    val colors = MaterialTheme.colorScheme
    val submit = {
        if (state.input.isNotBlank()) {
            focus.clearFocus()
            state.submit()
            session.search(state.query)
        }
    }
    Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp)) {
        OutlinedTextField(
            value = state.input, onValueChange = { state.input = it },
            modifier = Modifier.fillMaxWidth(), shape = CircleShape,
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = colors.surfaceContainer,
                unfocusedContainerColor = colors.surfaceContainerLow,
                unfocusedBorderColor = colors.outlineVariant,
            ),
            singleLine = true,
            placeholder = { Text("作品关键词", maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingIcon = { Icon(Icons.Default.Search, null) },
            trailingIcon = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (state.query.isNotEmpty() || state.input.isNotEmpty()) {
                        IconButton(onClick = state::clearQuery) { Icon(Icons.Default.Clear, "清除搜索") }
                    }
                    Button(onClick = submit, modifier = Modifier.padding(end = 8.dp), enabled = state.input.isNotBlank()) {
                        Text("搜索")
                    }
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { submit() }),
        )
        SearchSourceSelector(state)
        if (state.query.isNotEmpty()) {
            WorkListHeading(state)
        } else if (session.library.privateMode || session.library.searchHistory.isEmpty()) {
            Message("输入关键词搜索作品")
        } else {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("最近搜索", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    TextButton(onClick = session::clearSearches) { Text("清空") }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    session.library.searchHistory.forEach { term ->
                        InputChip(
                            selected = false,
                            onClick = {
                                state.input = term
                                submit()
                            },
                            shape = CircleShape,
                            label = { Text(term, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            trailingIcon = {
                                Text(
                                    "×",
                                    Modifier.clickable(onClickLabel = "删除“$term”") {
                                        session.removeSearch(term)
                                    }.padding(horizontal = 4.dp),
                                )
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchSourceSelector(state: Discovery) {
    val colors = MaterialTheme.colorScheme
    val sources = Source.entries
    val position = animateFloatAsState(
        targetValue = state.source.ordinal.toFloat(),
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "search source",
    )
    Row(
        Modifier.fillMaxWidth().padding(top = 12.dp)
            .background(colors.surfaceContainer, CircleShape)
            .border(1.dp, colors.outlineVariant, CircleShape)
            .padding(4.dp).selectableGroup()
            .drawBehind {
                val width = size.width / sources.size
                val index = when (layoutDirection) {
                    LayoutDirection.Ltr -> position.value
                    LayoutDirection.Rtl -> sources.lastIndex - position.value
                }
                val origin = Offset(width * index, 0f)
                val bounds = Size(width, size.height)
                val radius = CornerRadius(size.height / 2f)
                drawRoundRect(colors.primaryContainer, origin, bounds, radius)
                drawRoundRect(colors.outline, origin, bounds, radius, style = Stroke(1.dp.toPx()))
            },
    ) {
        for (target in sources) {
            val selected = target == state.source
            val tint = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant
            Column(
                Modifier.weight(1f).clip(CircleShape)
                    .selectable(selected, role = Role.Tab) { state.switchSource(target) }
                    .heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(target.label, style = MaterialTheme.typography.titleSmall, color = tint, maxLines = 1)
                state.searchStatus(target)?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = tint) }
            }
        }
    }
}
