package com.kana.meta.ui.components

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridLayoutInfo
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import com.kana.meta.core.policy.ScrollTopCommand
import com.kana.meta.core.policy.ScrollTopDispatchMode
import com.kana.meta.core.policy.ScrollViewportTracker
import com.kana.meta.ui.theme.LocalReduceMotion
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

private val SmoothBackToTopEasing = CubicBezierEasing(0.16f, 1.0f, 0.30f, 1.0f)

private data class ScrollViewportSnapshot(
    val index: Int,
    val offset: Int,
    val totalItems: Int,
    val visibleItems: Int,
    val firstItemSizePx: Int,
    val averageItemSizePx: Int,
    val viewportSizePx: Int,
    val itemsPerRow: Int,
    val canScrollForward: Boolean,
    val beforeContentPaddingPx: Int,
    val afterContentPaddingPx: Int,
    val isScrollInProgress: Boolean
)

private fun estimateGridColumns(info: LazyGridLayoutInfo): Int {
    val visible = info.visibleItemsInfo
    if (visible.isEmpty()) return 1
    val distinctX = HashSet<Int>(6)
    for (item in visible) {
        distinctX.add(item.offset.x)
    }
    return distinctX.size.coerceAtLeast(1)
}

private fun firstGridItemSizePx(info: LazyGridLayoutInfo): Int {
    val visible = info.visibleItemsInfo
    if (visible.isEmpty()) return 0
    val firstY = visible.first().offset.y
    var maxHeight = 0
    for (item in visible) {
        if (item.offset.y == firstY && item.size.height > maxHeight) {
            maxHeight = item.size.height
        }
    }
    return (maxHeight + info.mainAxisItemSpacing.coerceAtLeast(0)).coerceAtLeast(1)
}

private fun averageGridRowSizePx(info: LazyGridLayoutInfo): Int {
    val visible = info.visibleItemsInfo
    if (visible.isEmpty()) return 0
    val spacing = info.mainAxisItemSpacing.coerceAtLeast(0)
    val rowMaxHeights = HashMap<Int, Int>(8)
    for (item in visible) {
        val y = item.offset.y
        val height = item.size.height
        val existing = rowMaxHeights[y]
        if (existing == null || height > existing) {
            rowMaxHeights[y] = height
        }
    }
    if (rowMaxHeights.isEmpty()) return 0
    var total = 0L
    for (height in rowMaxHeights.values) {
        total += (height + spacing).coerceAtLeast(1)
    }
    return (total / rowMaxHeights.size).toInt().coerceAtLeast(1)
}

private fun firstListItemSizePx(info: LazyListLayoutInfo): Int {
    val first = info.visibleItemsInfo.firstOrNull() ?: return 0
    return (first.size + info.mainAxisItemSpacing.coerceAtLeast(0)).coerceAtLeast(1)
}

private fun averageListItemSizePx(info: LazyListLayoutInfo): Int {
    val visible = info.visibleItemsInfo
    if (visible.isEmpty()) return 0
    val spacing = info.mainAxisItemSpacing.coerceAtLeast(0)
    var total = 0L
    for (item in visible) {
        total += (item.size + spacing).coerceAtLeast(1)
    }
    return (total / visible.size).toInt().coerceAtLeast(1)
}

private fun estimateGridRemainingPx(gridState: LazyGridState, fallbackRowPx: Float): Float {
    val idx = gridState.firstVisibleItemIndex
    val off = gridState.firstVisibleItemScrollOffset
    if (idx == 0) return off.toFloat().coerceAtLeast(0f)
    val info = gridState.layoutInfo
    val columns = estimateGridColumns(info)
    val avgRowPx = averageGridRowSizePx(info).let { measured ->
        if (measured > 0) measured.toFloat() else fallbackRowPx
    }
    val estimatedRowsAbove = ceil(idx.toDouble() / columns.toDouble()).toFloat().coerceAtLeast(1f)
    return (estimatedRowsAbove * avgRowPx + off.toFloat()).coerceAtLeast(0f)
}

private suspend fun settleGridExactTop(gridState: LazyGridState) {
    var budgetMs = 180
    for (pass in 0 until 2) {
        val idx = gridState.firstVisibleItemIndex
        val off = gridState.firstVisibleItemScrollOffset
        if (idx == 0 && off == 0) return
        if (idx == 0 && off < 6) {
            gridState.scrollToItem(0, 0)
            return
        }
        if (budgetMs <= 0) break
        val info = gridState.layoutInfo
        val viewportHeightPx = info.viewportSize.height.coerceAtLeast(1).toFloat()
        val fallbackRowPx = (viewportHeightPx * 0.28f).coerceAtLeast(120f)
        val remainingPx = estimateGridRemainingPx(gridState, fallbackRowPx)
        if (remainingPx <= 1f) break
        val passDurationMs = if (pass == 0) {
            (remainingPx / viewportHeightPx * 110f).roundToInt().coerceIn(55, minOf(110, budgetMs))
        } else {
            (remainingPx / viewportHeightPx * 90f).roundToInt().coerceIn(40, minOf(70, budgetMs))
        }
        budgetMs -= passDurationMs
        val consumed = gridState.animateScrollBy(
            value = -remainingPx,
            animationSpec = tween(
                durationMillis = passDurationMs,
                easing = SmoothBackToTopEasing
            )
        )
        if (abs(consumed) < 0.5f) break
    }
    if (gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 0) {
        gridState.scrollToItem(0, 0)
    }
}

private suspend fun animateGridToTopSmoothly(gridState: LazyGridState) {
    val info = gridState.layoutInfo
    val viewportHeightPx = info.viewportSize.height.coerceAtLeast(1).toFloat()
    val fallbackRowPx = (viewportHeightPx * 0.30f).coerceAtLeast(120f)
    val startIndex = gridState.firstVisibleItemIndex
    val remainingPx = estimateGridRemainingPx(gridState, fallbackRowPx)

    if (startIndex <= 18 || remainingPx <= viewportHeightPx * 3.5f) {
        val pagesAway = (remainingPx / viewportHeightPx).coerceIn(0f, 3.5f)
        val scaledMs = (460 + (pagesAway * 180f).roundToInt()).coerceIn(460, 1080)
        if (remainingPx > 1f) {
            gridState.animateScrollBy(
                value = -remainingPx,
                animationSpec = tween(
                    durationMillis = scaledMs,
                    easing = SmoothBackToTopEasing
                )
            )
        }
        settleGridExactTop(gridState)
    } else {
        gridState.animateScrollBy(
            value = -(viewportHeightPx * 0.45f),
            animationSpec = tween(
                durationMillis = 150,
                easing = FastOutLinearInEasing
            )
        )
        if (gridState.firstVisibleItemIndex > 12) {
            gridState.scrollToItem(12, 0)
        }
        val stagedRemainingPx = estimateGridRemainingPx(gridState, fallbackRowPx)
        if (stagedRemainingPx > 1f) {
            gridState.animateScrollBy(
                value = -stagedRemainingPx,
                animationSpec = tween(
                    durationMillis = 820,
                    easing = SmoothBackToTopEasing
                )
            )
        }
        settleGridExactTop(gridState)
    }
}

private fun estimateListRemainingPx(listState: LazyListState, fallbackItemPx: Float): Float {
    val idx = listState.firstVisibleItemIndex
    val off = listState.firstVisibleItemScrollOffset
    if (idx == 0) return off.toFloat().coerceAtLeast(0f)
    val info = listState.layoutInfo
    val avgItemPx = averageListItemSizePx(info).let { measured ->
        if (measured > 0) measured.toFloat() else fallbackItemPx
    }
    return (idx.toFloat() * avgItemPx + off.toFloat()).coerceAtLeast(0f)
}

private suspend fun settleListExactTop(listState: LazyListState) {
    var budgetMs = 180
    for (pass in 0 until 2) {
        val idx = listState.firstVisibleItemIndex
        val off = listState.firstVisibleItemScrollOffset
        if (idx == 0 && off == 0) return
        if (idx == 0 && off < 6) {
            listState.scrollToItem(0, 0)
            return
        }
        if (budgetMs <= 0) break
        val info = listState.layoutInfo
        val viewportHeightPx = info.viewportSize.height.coerceAtLeast(1).toFloat()
        val fallbackItemPx = (viewportHeightPx * 0.25f).coerceAtLeast(120f)
        val remainingPx = estimateListRemainingPx(listState, fallbackItemPx)
        if (remainingPx <= 1f) break
        val passDurationMs = if (pass == 0) {
            (remainingPx / viewportHeightPx * 110f).roundToInt().coerceIn(55, minOf(110, budgetMs))
        } else {
            (remainingPx / viewportHeightPx * 90f).roundToInt().coerceIn(40, minOf(70, budgetMs))
        }
        budgetMs -= passDurationMs
        val consumed = listState.animateScrollBy(
            value = -remainingPx,
            animationSpec = tween(
                durationMillis = passDurationMs,
                easing = SmoothBackToTopEasing
            )
        )
        if (abs(consumed) < 0.5f) break
    }
    if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) {
        listState.scrollToItem(0, 0)
    }
}

private suspend fun animateListToTopSmoothly(listState: LazyListState) {
    val info = listState.layoutInfo
    val viewportHeightPx = info.viewportSize.height.coerceAtLeast(1).toFloat()
    val fallbackItemPx = (viewportHeightPx * 0.25f).coerceAtLeast(120f)
    val startIndex = listState.firstVisibleItemIndex
    val remainingPx = estimateListRemainingPx(listState, fallbackItemPx)

    if (startIndex <= 18 || remainingPx <= viewportHeightPx * 3.5f) {
        val pagesAway = (remainingPx / viewportHeightPx).coerceIn(0f, 3.5f)
        val scaledMs = (460 + (pagesAway * 180f).roundToInt()).coerceIn(460, 1080)
        if (remainingPx > 1f) {
            listState.animateScrollBy(
                value = -remainingPx,
                animationSpec = tween(
                    durationMillis = scaledMs,
                    easing = SmoothBackToTopEasing
                )
            )
        }
        settleListExactTop(listState)
    } else {
        listState.animateScrollBy(
            value = -(viewportHeightPx * 0.45f),
            animationSpec = tween(
                durationMillis = 150,
                easing = FastOutLinearInEasing
            )
        )
        if (listState.firstVisibleItemIndex > 12) {
            listState.scrollToItem(12, 0)
        }
        val stagedRemainingPx = estimateListRemainingPx(listState, fallbackItemPx)
        if (stagedRemainingPx > 1f) {
            listState.animateScrollBy(
                value = -stagedRemainingPx,
                animationSpec = tween(
                    durationMillis = 820,
                    easing = SmoothBackToTopEasing
                )
            )
        }
        settleListExactTop(listState)
    }
}

@Suppress("UNUSED_PARAMETER")
@Composable
fun rememberDeterministicGridState(
    tracker: ScrollViewportTracker,
    command: ScrollTopCommand,
    datasetVersion: Any? = null
): LazyGridState {
    val latestReduceMotion by rememberUpdatedState(LocalReduceMotion.current)
    val latestCommand by rememberUpdatedState(command)
    val gridState = rememberLazyGridState(
        initialFirstVisibleItemIndex = tracker.currentIndex,
        initialFirstVisibleItemScrollOffset = tracker.currentOffset
    )

    LaunchedEffect(gridState, tracker) {
        snapshotFlow {
            val info = gridState.layoutInfo
            ScrollViewportSnapshot(
                index = gridState.firstVisibleItemIndex,
                offset = gridState.firstVisibleItemScrollOffset,
                totalItems = info.totalItemsCount,
                visibleItems = info.visibleItemsInfo.size,
                firstItemSizePx = firstGridItemSizePx(info),
                averageItemSizePx = averageGridRowSizePx(info),
                viewportSizePx = info.viewportSize.height,
                itemsPerRow = estimateGridColumns(info),
                canScrollForward = gridState.canScrollForward,
                beforeContentPaddingPx = info.beforeContentPadding,
                afterContentPaddingPx = info.afterContentPadding,
                isScrollInProgress = gridState.isScrollInProgress
            )
        }.distinctUntilChanged().collect { snap ->
            tracker.updatePosition(
                index = snap.index,
                offset = snap.offset,
                totalItems = snap.totalItems,
                visibleItems = snap.visibleItems,
                firstItemSizePx = snap.firstItemSizePx,
                averageItemSizePx = snap.averageItemSizePx,
                viewportSizePx = snap.viewportSizePx,
                itemsPerRow = snap.itemsPerRow,
                canScrollForward = snap.canScrollForward,
                beforeContentPaddingPx = snap.beforeContentPaddingPx,
                afterContentPaddingPx = snap.afterContentPaddingPx,
                isScrollInProgress = snap.isScrollInProgress
            )
        }
    }

    DisposableEffect(gridState, tracker) {
        onDispose {
            val info = gridState.layoutInfo
            tracker.updatePosition(
                index = gridState.firstVisibleItemIndex,
                offset = gridState.firstVisibleItemScrollOffset,
                totalItems = info.totalItemsCount,
                visibleItems = info.visibleItemsInfo.size,
                firstItemSizePx = firstGridItemSizePx(info),
                averageItemSizePx = averageGridRowSizePx(info),
                viewportSizePx = info.viewportSize.height,
                itemsPerRow = estimateGridColumns(info),
                canScrollForward = gridState.canScrollForward,
                beforeContentPaddingPx = info.beforeContentPadding,
                afterContentPaddingPx = info.afterContentPadding,
                isScrollInProgress = false
            )
        }
    }

    LaunchedEffect(command.nonce, gridState, tracker) {
        val currentCommand = latestCommand
        if (!tracker.isPending(currentCommand)) return@LaunchedEffect
        gridState.stopScroll(MutatePriority.UserInput)
        val info = gridState.layoutInfo
        val total = info.totalItemsCount
        val alreadyAtTop = gridState.firstVisibleItemIndex == 0 && gridState.firstVisibleItemScrollOffset == 0
        if (currentCommand.mode == ScrollTopDispatchMode.SNAP || latestReduceMotion || total == 0 || alreadyAtTop) {
            gridState.scrollToItem(0, 0)
            val updated = gridState.layoutInfo
            tracker.updatePosition(
                index = 0,
                offset = 0,
                totalItems = updated.totalItemsCount,
                visibleItems = updated.visibleItemsInfo.size,
                firstItemSizePx = firstGridItemSizePx(updated),
                averageItemSizePx = averageGridRowSizePx(updated),
                viewportSizePx = updated.viewportSize.height,
                itemsPerRow = estimateGridColumns(updated),
                canScrollForward = gridState.canScrollForward,
                beforeContentPaddingPx = updated.beforeContentPadding,
                afterContentPaddingPx = updated.afterContentPadding,
                isScrollInProgress = false
            )
            tracker.markConsumed(currentCommand.nonce)
        } else {
            tracker.markConsumed(currentCommand.nonce)
            animateGridToTopSmoothly(gridState)
            val updated = gridState.layoutInfo
            tracker.updatePosition(
                index = gridState.firstVisibleItemIndex,
                offset = gridState.firstVisibleItemScrollOffset,
                totalItems = updated.totalItemsCount,
                visibleItems = updated.visibleItemsInfo.size,
                firstItemSizePx = firstGridItemSizePx(updated),
                averageItemSizePx = averageGridRowSizePx(updated),
                viewportSizePx = updated.viewportSize.height,
                itemsPerRow = estimateGridColumns(updated),
                canScrollForward = gridState.canScrollForward,
                beforeContentPaddingPx = updated.beforeContentPadding,
                afterContentPaddingPx = updated.afterContentPadding,
                isScrollInProgress = false
            )
        }
    }

    return gridState
}

@Suppress("UNUSED_PARAMETER")
@Composable
fun rememberDeterministicListState(
    tracker: ScrollViewportTracker,
    command: ScrollTopCommand,
    datasetVersion: Any? = null
): LazyListState {
    val latestReduceMotion by rememberUpdatedState(LocalReduceMotion.current)
    val latestCommand by rememberUpdatedState(command)
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = tracker.currentIndex,
        initialFirstVisibleItemScrollOffset = tracker.currentOffset
    )

    LaunchedEffect(listState, tracker) {
        snapshotFlow {
            val info = listState.layoutInfo
            ScrollViewportSnapshot(
                index = listState.firstVisibleItemIndex,
                offset = listState.firstVisibleItemScrollOffset,
                totalItems = info.totalItemsCount,
                visibleItems = info.visibleItemsInfo.size,
                firstItemSizePx = firstListItemSizePx(info),
                averageItemSizePx = averageListItemSizePx(info),
                viewportSizePx = info.viewportSize.height,
                itemsPerRow = 1,
                canScrollForward = listState.canScrollForward,
                beforeContentPaddingPx = info.beforeContentPadding,
                afterContentPaddingPx = info.afterContentPadding,
                isScrollInProgress = listState.isScrollInProgress
            )
        }.distinctUntilChanged().collect { snap ->
            tracker.updatePosition(
                index = snap.index,
                offset = snap.offset,
                totalItems = snap.totalItems,
                visibleItems = snap.visibleItems,
                firstItemSizePx = snap.firstItemSizePx,
                averageItemSizePx = snap.averageItemSizePx,
                viewportSizePx = snap.viewportSizePx,
                itemsPerRow = 1,
                canScrollForward = snap.canScrollForward,
                beforeContentPaddingPx = snap.beforeContentPaddingPx,
                afterContentPaddingPx = snap.afterContentPaddingPx,
                isScrollInProgress = snap.isScrollInProgress
            )
        }
    }

    DisposableEffect(listState, tracker) {
        onDispose {
            val info = listState.layoutInfo
            tracker.updatePosition(
                index = listState.firstVisibleItemIndex,
                offset = listState.firstVisibleItemScrollOffset,
                totalItems = info.totalItemsCount,
                visibleItems = info.visibleItemsInfo.size,
                firstItemSizePx = firstListItemSizePx(info),
                averageItemSizePx = averageListItemSizePx(info),
                viewportSizePx = info.viewportSize.height,
                itemsPerRow = 1,
                canScrollForward = listState.canScrollForward,
                beforeContentPaddingPx = info.beforeContentPadding,
                afterContentPaddingPx = info.afterContentPadding,
                isScrollInProgress = false
            )
        }
    }

    LaunchedEffect(command.nonce, listState, tracker) {
        val currentCommand = latestCommand
        if (!tracker.isPending(currentCommand)) return@LaunchedEffect
        listState.stopScroll(MutatePriority.UserInput)
        val info = listState.layoutInfo
        val total = info.totalItemsCount
        val alreadyAtTop = listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
        if (currentCommand.mode == ScrollTopDispatchMode.SNAP || latestReduceMotion || total == 0 || alreadyAtTop) {
            listState.scrollToItem(0, 0)
            val updated = listState.layoutInfo
            tracker.updatePosition(
                index = 0,
                offset = 0,
                totalItems = updated.totalItemsCount,
                visibleItems = updated.visibleItemsInfo.size,
                firstItemSizePx = firstListItemSizePx(updated),
                averageItemSizePx = averageListItemSizePx(updated),
                viewportSizePx = updated.viewportSize.height,
                itemsPerRow = 1,
                canScrollForward = listState.canScrollForward,
                beforeContentPaddingPx = updated.beforeContentPadding,
                afterContentPaddingPx = updated.afterContentPadding,
                isScrollInProgress = false
            )
            tracker.markConsumed(currentCommand.nonce)
        } else {
            tracker.markConsumed(currentCommand.nonce)
            animateListToTopSmoothly(listState)
            val updated = listState.layoutInfo
            tracker.updatePosition(
                index = listState.firstVisibleItemIndex,
                offset = listState.firstVisibleItemScrollOffset,
                totalItems = updated.totalItemsCount,
                visibleItems = updated.visibleItemsInfo.size,
                firstItemSizePx = firstListItemSizePx(updated),
                averageItemSizePx = averageListItemSizePx(updated),
                viewportSizePx = updated.viewportSize.height,
                itemsPerRow = 1,
                canScrollForward = listState.canScrollForward,
                beforeContentPaddingPx = updated.beforeContentPadding,
                afterContentPaddingPx = updated.afterContentPadding,
                isScrollInProgress = false
            )
        }
    }

    return listState
}
