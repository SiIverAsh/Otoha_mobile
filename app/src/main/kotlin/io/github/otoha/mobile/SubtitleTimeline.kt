package io.github.otoha.mobile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.AnchoredDraggableDefaults
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.otoha.core.SubtitleCue
import io.github.otoha.core.SubtitleParser
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.StateFlow

/** Opens the transcript above the player while audio continues to play. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SubtitleTimelineSheet(
    state: PlaybackUi,
    onPlayCue: ((Long) -> Unit)?,
    onDismiss: () -> Unit,
    positionMsFlow: StateFlow<Long>? = null,
) {
    val sheet = remember { AnchoredDraggableState(SheetValue.Expanded) }
    LaunchedEffect(sheet.settledValue) {
        if (sheet.settledValue == SheetValue.Hidden) onDismiss()
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            // The dialog dims the player. Only the exposed area around the surface handles this tap.
            Spacer(
                Modifier.matchParentSize().clickable(
                    interactionSource = null,
                    indication = null,
                    onClickLabel = "收起字幕时间轴",
                    onClick = onDismiss,
                ),
            )
            Surface(
                modifier = Modifier.widthIn(max = BottomSheetDefaults.SheetMaxWidth).fillMaxWidth()
                    .onSizeChanged { size ->
                        sheet.updateAnchors(DraggableAnchors {
                            SheetValue.Expanded at 0f
                            SheetValue.Hidden at size.height.toFloat()
                        })
                    }
                    .offset { IntOffset(0, sheet.requireOffset().roundToInt()) },
                shape = BottomSheetDefaults.ExpandedShape,
                color = BottomSheetDefaults.ContainerColor,
            ) {
                Column(Modifier.navigationBarsPadding()) {
                    TimelineDragHandle(sheet, onDismiss, Modifier.align(Alignment.CenterHorizontally))
                    TimelineSheetContent(state, onPlayCue, positionMsFlow)
                }
            }
        }
    }
}

@Composable
private fun TimelineSheetContent(
    state: PlaybackUi,
    onPlayCue: ((Long) -> Unit)?,
    positionMsFlow: StateFlow<Long>?,
) {
    Column(Modifier.fillMaxWidth().fillMaxHeight(0.8f)) {
        Text(
            "字幕时间轴",
            modifier = Modifier.padding(horizontal = 24.dp).semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
        )
        SubtitleOverlaySettings(LocalContext.current.otohaApplication.store, Modifier.padding(horizontal = 24.dp))
        if (state.subtitleCues.isEmpty()) {
            Text(
                SubtitleDisplay.content(SubtitleDisplay.EMPTY_TIMELINE, state.subtitleLoading, state.subtitleError),
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                color = if (state.subtitleError != null) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            SubtitleTimeline(
                state.subtitleCues,
                state.positionMs,
                onPlayCue = onPlayCue,
                positionMsFlow = positionMsFlow,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimelineDragHandle(
    sheet: AnchoredDraggableState<SheetValue>,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dismissDistance = with(LocalDensity.current) { 56.dp.toPx() }
    Box(
        modifier.size(width = 72.dp, height = 48.dp)
            .anchoredDraggable(
                state = sheet,
                orientation = Orientation.Vertical,
                flingBehavior = AnchoredDraggableDefaults.flingBehavior(sheet, positionalThreshold = { dismissDistance }),
            )
            .clearAndSetSemantics {
                contentDescription = "字幕时间轴拖动手柄"
                dismiss {
                    onDismiss()
                    true
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        BottomSheetDefaults.DragHandle()
    }
}

/** Shows timed cues and follows playback until the listener scrolls the list. */
@Composable
internal fun SubtitleTimeline(
    cues: List<SubtitleCue>,
    positionMs: Long,
    modifier: Modifier = Modifier,
    onPlayCue: ((Long) -> Unit)? = null,
    positionMsFlow: StateFlow<Long>? = null,
) {
    val activePositionMs = if (positionMsFlow != null) {
        positionMsFlow.collectAsStateWithLifecycle().value
    } else {
        positionMs
    }
    val focusIndex = SubtitleParser.focusIndex(cues, activePositionMs)
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = focusIndex ?: 0)
    var following by remember { mutableStateOf(true) }

    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect {
            if (it is DragInteraction.Start) following = false
        }
    }
    LaunchedEffect(following, focusIndex) {
        if (following && focusIndex != null) {
            if (listState.layoutInfo.visibleItemsInfo.any { it.index == focusIndex }) {
                listState.animateScrollToItem(focusIndex)
            } else {
                listState.scrollToItem(focusIndex)
            }
        }
    }
    Column(modifier) {
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(cues) { cue ->
                val active = cue.isActiveAt(activePositionMs)
                val colors = MaterialTheme.colorScheme
                val playAction = if (onPlayCue == null) Modifier else {
                    Modifier.clickable(onClickLabel = "从这条字幕开始播放", role = Role.Button) {
                        onPlayCue(cue.startMs)
                        following = true
                    }
                }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = if (active) colors.primaryContainer else colors.surface,
                ) {
                    Column(
                        playAction.fillMaxWidth().semantics(mergeDescendants = true) { selected = active }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        val range = remember(cue.startMs, cue.endMs) {
                            "${subtitleTime(cue.startMs)} – ${subtitleTime(cue.endMs)}"
                        }
                        Text(
                            range,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant,
                        )
                        Text(
                            cue.text,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }
        }
        if (!following) {
            OtohaTextButton(
                onClick = { following = true },
                label = "回到当前字幕",
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }
    }
}

private fun subtitleTime(ms: Long): String {
    val seconds = ms / 1000
    val minutePart = String.format(Locale.ROOT, "%02d:%02d.%03d", seconds / 60 % 60, seconds % 60, ms % 1000)
    return if (seconds >= 3600) "${seconds / 3600}:$minutePart" else minutePart
}
