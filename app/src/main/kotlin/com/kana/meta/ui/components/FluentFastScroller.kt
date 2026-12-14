package com.kana.meta.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kana.meta.ui.theme.LocalFluentColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun FluentListFastScroller(
    listState: LazyListState,
    itemCount: Int,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 16.dp,
    bubbleLabelForIndex: ((Int) -> String)? = null
) {
    if (itemCount < 12) return
    val scope = rememberCoroutineScope()
    val scrollProgressState = remember(listState, itemCount) {
        derivedStateOf {
            val info = listState.layoutInfo
            val visible = info.visibleItemsInfo.size
            val denom = (itemCount - visible).coerceAtLeast(1)
            (listState.firstVisibleItemIndex.toFloat() / denom.toFloat()).coerceIn(0f, 1f)
        }
    }
    val scrolling by remember(listState) {
        derivedStateOf { listState.isScrollInProgress }
    }
    FluentFastScrollerCore(
        progressProvider = { scrollProgressState.value },
        isScrolling = scrolling,
        currentIndexProvider = { listState.firstVisibleItemIndex },
        itemCount = itemCount,
        bottomPadding = bottomPadding,
        bubbleLabelForIndex = bubbleLabelForIndex,
        onScrubToIndex = { target ->
            scope.launch {
                listState.scrollToItem(target.coerceIn(0, (itemCount - 1).coerceAtLeast(0)))
            }
        },
        modifier = modifier
    )
}

@Composable
fun FluentGridFastScroller(
    gridState: LazyGridState,
    itemCount: Int,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 16.dp,
    bubbleLabelForIndex: ((Int) -> String)? = null
) {
    if (itemCount < 10) return
    val scope = rememberCoroutineScope()
    val scrollProgressState = remember(gridState, itemCount) {
        derivedStateOf {
            val info = gridState.layoutInfo
            val visible = info.visibleItemsInfo.size
            val denom = (itemCount - visible).coerceAtLeast(1)
            (gridState.firstVisibleItemIndex.toFloat() / denom.toFloat()).coerceIn(0f, 1f)
        }
    }
    val scrolling by remember(gridState) {
        derivedStateOf { gridState.isScrollInProgress }
    }
    FluentFastScrollerCore(
        progressProvider = { scrollProgressState.value },
        isScrolling = scrolling,
        currentIndexProvider = { gridState.firstVisibleItemIndex },
        itemCount = itemCount,
        bottomPadding = bottomPadding,
        bubbleLabelForIndex = bubbleLabelForIndex,
        onScrubToIndex = { target ->
            scope.launch {
                gridState.scrollToItem(target.coerceIn(0, (itemCount - 1).coerceAtLeast(0)))
            }
        },
        modifier = modifier
    )
}

@Composable
private fun FluentFastScrollerCore(
    progressProvider: () -> Float,
    isScrolling: Boolean,
    currentIndexProvider: () -> Int,
    itemCount: Int,
    bottomPadding: Dp,
    bubbleLabelForIndex: ((Int) -> String)?,
    onScrubToIndex: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val density = LocalDensity.current
    val currentOnScrubToIndex by rememberUpdatedState(onScrubToIndex)
    val trackHeightPxState = remember { mutableIntStateOf(0) }
    var isDragging by remember { mutableStateOf(false) }
    val dragFractionState = remember { mutableFloatStateOf(0f) }
    var dragBubbleIndex by remember { mutableIntStateOf(0) }
    var visible by remember { mutableStateOf(false) }

    LaunchedEffect(isScrolling, isDragging) {
        if (isScrolling || isDragging) {
            visible = true
        } else {
            delay(1100L)
            visible = false
        }
    }

    val thumbHeightDp = 44.dp
    val thumbHeightPx = with(density) { thumbHeightDp.toPx() }

    val trackAlphaState = animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(durationMillis = if (visible) 120 else 260),
        label = "fastScrollAlpha"
    )

    Box(
        modifier = modifier
            .fillMaxHeight()
            .padding(top = 8.dp, bottom = bottomPadding, end = 2.dp)
            .graphicsLayer { alpha = trackAlphaState.value },
        contentAlignment = Alignment.TopEnd
    ) {
        AnimatedVisibility(
            visible = isDragging && bubbleLabelForIndex != null,
            enter = fadeIn(tween(100)),
            exit = fadeOut(tween(120)),
            modifier = Modifier
                .padding(end = 36.dp)
                .graphicsLayer {
                    val travel = (trackHeightPxState.intValue - thumbHeightPx).coerceAtLeast(1f)
                    val frac = if (isDragging) dragFractionState.floatValue else progressProvider()
                    translationY = frac.coerceIn(0f, 1f) * travel
                }
        ) {
            val idx = if (isDragging) dragBubbleIndex else currentIndexProvider()
            val label = bubbleLabelForIndex?.invoke(idx).orEmpty()
            if (label.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = fluent.accent,
                    border = BorderStroke(1.dp, fluent.borderStrong),
                    shadowElevation = 6.dp
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = fluent.onAccent,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxHeight()
                .width(28.dp)
                .onSizeChanged { size ->
                    if (size.height != trackHeightPxState.intValue) trackHeightPxState.intValue = size.height
                }
                .pointerInput(itemCount) {
                    if (itemCount <= 1) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val trackH = trackHeightPxState.intValue
                        if (trackH <= 0) return@awaitEachGesture
                        val travel = (trackH - thumbHeightPx).coerceAtLeast(1f)
                        isDragging = true
                        var lastTargetIndex = -1
                        fun updateFromY(y: Float) {
                            val frac = ((y - thumbHeightPx / 2f) / travel).coerceIn(0f, 1f)
                            dragFractionState.floatValue = frac
                            val targetIndex = (frac * (itemCount - 1)).roundToInt().coerceIn(0, itemCount - 1)
                            if (targetIndex != lastTargetIndex) {
                                lastTargetIndex = targetIndex
                                dragBubbleIndex = targetIndex
                                currentOnScrubToIndex(targetIndex)
                            }
                        }
                        updateFromY(down.position.y)
                        down.consume()
                        do {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull() ?: break
                            if (change.pressed) {
                                updateFromY(change.position.y)
                                change.consume()
                            }
                        } while (event.changes.any { it.pressed })
                        isDragging = false
                    }
                },
            contentAlignment = Alignment.TopEnd
        ) {
            Box(
                modifier = Modifier
                    .padding(end = 3.dp)
                    .graphicsLayer {
                        val travel = (trackHeightPxState.intValue - thumbHeightPx).coerceAtLeast(1f)
                        val frac = if (isDragging) dragFractionState.floatValue else progressProvider()
                        translationY = frac.coerceIn(0f, 1f) * travel
                    }
                    .size(width = if (isDragging) 8.dp else 6.dp, height = thumbHeightDp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(if (isDragging) fluent.accent else fluent.textTertiary.copy(alpha = 0.65f))
            )
        }
    }
}
