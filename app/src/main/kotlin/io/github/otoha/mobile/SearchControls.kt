package io.github.otoha.mobile

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.otoha.core.SourceId

/** Submits a nonblank query from either the keyboard or the inset button. */
@Composable
internal fun SearchQueryField(draft: String, onDraft: (String) -> Unit, onSearch: (String) -> Unit) {
    val focus = LocalFocusManager.current
    val colors = MaterialTheme.colorScheme
    val hint = "作品关键词"
    val submit = {
        if (draft.isNotBlank()) {
            focus.clearFocus()
            onSearch(draft)
        }
    }
    OutlinedTextField(
        value = draft,
        onValueChange = onDraft,
        modifier = Modifier.fillMaxWidth().semantics {
            if (draft.isNotEmpty()) contentDescription = hint
        },
        shape = CircleShape,
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = colors.surfaceContainer,
            unfocusedContainerColor = colors.surfaceContainerLow,
            unfocusedBorderColor = colors.outlineVariant,
        ),
        singleLine = true,
        placeholder = { Text(hint, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
        trailingIcon = {
            OtohaButton(
                onClick = submit,
                label = "搜索",
                modifier = Modifier.padding(end = 8.dp),
                enabled = draft.isNotBlank(),
            )
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { submit() }),
    )
}

/** Slides the selection between sources without moving the labels. */
@Composable
internal fun SearchSourceSelector(
    search: SearchUi,
    restricted: Boolean,
    source: SourceId,
    onSource: (SourceId) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val sources = SourceId.entries
    val position = animateFloatAsState(
        targetValue = source.ordinal.toFloat(),
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "search source",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp)
            .background(colors.surfaceContainer, CircleShape)
            .border(1.dp, colors.outlineVariant, CircleShape)
            .padding(4.dp)
            .selectableGroup()
            // Read the animation during drawing to avoid relayout.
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
        verticalAlignment = Alignment.CenterVertically,
    ) {
        sources.forEach { option ->
            SearchSourceTab(
                source = option,
                status = search.pages[option]?.searchStatus(restricted),
                selected = option == source,
                onClick = { onSource(option) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun SearchSourceTab(
    source: SourceId,
    status: String?,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val press = rememberButtonPress()
    val colors = MaterialTheme.colorScheme
    val color = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant
    Column(
        modifier = modifier
            .clip(CircleShape)
            .selectable(
                selected = selected,
                onClick = onClick,
                role = Role.Tab,
                interactionSource = press.interactionSource,
                indication = ripple(),
            )
            .then(press.modifier)
            .heightIn(min = 48.dp)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            source.displayName(), color = color, style = MaterialTheme.typography.titleSmall,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (status != null) {
            Text(
                status, color = color, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
