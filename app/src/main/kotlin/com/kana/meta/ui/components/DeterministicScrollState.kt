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
import androidx.compose.runtime.snapshotFlow
import com.kana.meta.core.policy.ScrollTopCommand
import com.kana.meta.core.policy.ScrollTopDispatchMode
import com.kana.meta.core.policy.ScrollViewportTracker
import com.kana.meta.ui.theme.LocalReduceMotion
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.roundToInt

private val SmoothBackToTopEasing = CubicBezierEasing(0.22f, 1.0f, 0.36f, 1.0f)

private data class ScrollViewportSnapshot(
    val index: Int,
    val offset: Int,
    val totalItems: Int,
    val visibleItems: Int,
    val firstItemSizePx: Int,
    val averageItemSizePx: Int,
    val viewportSizePx: Int,
    val itemsPerRow: Int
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

private fun estimateFirstGridRowCount(info: LazyGridLayoutInfo): Int {
    val visible = info.visibleItemsInfo
    if (visible.isEmpty()) return 1
    val firstY = visible.first().offset.y
    var count = 0
    for (item in visible) {
        if (item.offset.y == firstY) {
            count += 1
        }
    }
    return count.coerceAtLeast(1)
}

private fun firstGridItemSizePx(info: LazyGridLayoutInfo): Int {
    val first = info.visibleItemsInfo.firstOrNull() ?: return 0
    return (first.size.height + info.mainAxisItemSpacing.coerceAtLeast(0)).coerceAtLeast(1)
}

private fun averageGridRowSizePx(info: LazyGridLayoutInfo): Int {
    val visible = info.visibleItemsInfo
    if (visible.isEmpty()) return 0
    val spacing = info.mainAxisItemSpacing.coerceAtLeast(0)
    var total = 0L
    for (item in visible) {
        total += (item.size.height + spacing).coerceAtLeast(1)
    }
    return (total / visible.size).toInt().coerceAtLeast(1)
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

private suspend fun settleGridExactTop(gridState: LazyGridState) {
    val idx = gridState.firstVisibleItemIndex
    val off = gridState.firstVisibleItemScrollOffset
    if (idx == 0 && off == 0) return
    if (idx == 0 && off < 12) {
        gridState.scrollToItem(0, 0)
    } else if (idx == 0) {
        gridState.animateScrollBy(
            value = -off.toFloat(),
            animationSpec = tween(durationMillis = 220, easing = SmoothBackToTopEasing)
        )
        if (gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 0) {
            gridState.scrollToItem(0, 0)
        }
    } else {
        gridState.animateScrollToItem(0, 0)
    }
}

private suspend fun animateGridToTopSmoothly(gridState: LazyGridState) {
    val info = gridState.layoutInfo
    val viewportHeightPx = info.viewportSize.height.coerceAtLeast(1).toFloat()
    val columns = estimateGridColumns(info)
    val avgRowPx = averageGridRowSizePx(info).let { measured ->
        if (measured > 0) measured.toFloat() else (viewportHeightPx * 0.30f).coerceAtLeast(120f)
    }
    val startIndex = gridState.firstVisibleItemIndex
    val startOffset = gridState.firstVisibleItemScrollOffset
    val estimatedRowsAbove = startIndex.toFloat() / columns.toFloat()
    val remainingPx = (estimatedRowsAbove * avgRowPx + startOffset.toFloat()).coerceAtLeast(0f)

    if (startIndex <= 18 || remainingPx <= viewportHeightPx * 3.5f) {
        val pagesAway = (remainingPx / viewportHeightPx).coerceIn(0f, 3.5f)
        val scaledMs = (650 + (pagesAway * 125f).roundToInt()).coerceIn(650, 1100)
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
        val postInfo = gridState.layoutInfo
        val postCols = estimateGridColumns(postInfo)
        val postAvgRowPx = averageGridRowSizePx(postInfo).let { measured ->
            if (measured > 0) measured.toFloat() else avgRowPx
        }
        val stagedRowsAbove = gridState.firstVisibleItemIndex.toFloat() / postCols.toFloat()
        val stagedRemainingPx = (
            stagedRowsAbove * postAvgRowPx + gridState.firstVisibleItemScrollOffset.toFloat()
            ).coerceAtLeast(0f)
        if (stagedRemainingPx > 1f) {
            gridState.animateScrollBy(
                value = -stagedRemainingPx,
                animationSpec = tween(
                    durationMillis = 850,
                    easing = SmoothBackToTopEasing
                )
            )
        }
        settleGridExactTop(gridState)
    }
}

private suspend fun settleListExactTop(listState: LazyListState) {
    val idx = listState.firstVisibleItemIndex
    val off = listState.firstVisibleItemScrollOffset
    if (idx == 0 && off == 0) return
    if (idx == 0 && off < 12) {
        listState.scrollToItem(0, 0)
    } else if (idx == 0) {
        listState.animateScrollBy(
            value = -off.toFloat(),
            animationSpec = tween(durationMillis = 220, easing = SmoothBackToTopEasing)
        )
        if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) {
            listState.scrollToItem(0, 0)
        }
    } else {
        listState.animateScrollToItem(0, 0)
    }
}

private suspend fun animateListToTopSmoothly(listState: LazyListState) {
    val info = listState.layoutInfo
    val viewportHeightPx = info.viewportSize.height.coerceAtLeast(1).toFloat()
    val avgItemPx = averageListItemSizePx(info).let { measured ->
        if (measured > 0) measured.toFloat() else (viewportHeightPx * 0.25f).coerceAtLeast(120f)
    }
    val startIndex = listState.firstVisibleItemIndex
    val startOffset = listState.firstVisibleItemScrollOffset
    val remainingPx = (startIndex.toFloat() * avgItemPx + startOffset.toFloat()).coerceAtLeast(0f)

    if (startIndex <= 18 || remainingPx <= viewportHeightPx * 3.5f) {
        val pagesAway = (remainingPx / viewportHeightPx).coerceIn(0f, 3.5f)
        val scaledMs = (650 + (pagesAway * 125f).roundToInt()).coerceIn(650, 1100)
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
        val postInfo = listState.layoutInfo
        val postAvgPx = averageListItemSizePx(postInfo).let { measured ->
            if (measured > 0) measured.toFloat() else avgItemPx
        }
        val stagedRemainingPx = (
            listState.firstVisibleItemIndex.toFloat() * postAvgPx +
                listState.firstVisibleItemScrollOffset.toFloat()
            ).coerceAtLeast(0f)
        if (stagedRemainingPx > 1f) {
            listState.animateScrollBy(
                value = -stagedRemainingPx,
                animationSpec = tween(
                    durationMillis = 850,
                    easing = SmoothBackToTopEasing
                )
            )
        }
        settleListExactTop(listState)
    }
}

@Composable
fun rememberDeterministicGridState(
    tracker: ScrollViewportTracker,
    command: ScrollTopCommand,
    datasetVersion: Any? = null
): LazyGridState {
    val reduceMotion = LocalReduceMotion.current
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
                itemsPerRow = estimateFirstGridRowCount(info)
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
                itemsPerRow = snap.itemsPerRow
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
                itemsPerRow = estimateFirstGridRowCount(info)
            )
        }
    }

    LaunchedEffect(gridState, tracker, command.nonce, datasetVersion, reduceMotion) {
        if (!tracker.isPending(command)) return@LaunchedEffect
        gridState.stopScroll(MutatePriority.UserInput)
        val info = gridState.layoutInfo
        val total = info.totalItemsCount
        val alreadyAtTop = gridState.firstVisibleItemIndex == 0 && gridState.firstVisibleItemScrollOffset == 0
        if (command.mode == ScrollTopDispatchMode.SNAP || reduceMotion || total == 0 || alreadyAtTop) {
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
                itemsPerRow = estimateFirstGridRowCount(updated)
            )
            tracker.markConsumed(command.nonce)
        } else {
            tracker.markConsumed(command.nonce)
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
                itemsPerRow = estimateFirstGridRowCount(updated)
            )
        }
    }

    return gridState
}

@Composable
fun rememberDeterministicListState(
    tracker: ScrollViewportTracker,
    command: ScrollTopCommand,
    datasetVersion: Any? = null
): LazyListState {
    val reduceMotion = LocalReduceMotion.current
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
                itemsPerRow = 1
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
                itemsPerRow = 1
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
                itemsPerRow = 1
            )
        }
    }

    LaunchedEffect(listState, tracker, command.nonce, datasetVersion, reduceMotion) {
        if (!tracker.isPending(command)) return@LaunchedEffect
        listState.stopScroll(MutatePriority.UserInput)
        val info = listState.layoutInfo
        val total = info.totalItemsCount
        val alreadyAtTop = listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
        if (command.mode == ScrollTopDispatchMode.SNAP || reduceMotion || total == 0 || alreadyAtTop) {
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
                itemsPerRow = 1
            )
            tracker.markConsumed(command.nonce)
        } else {
            tracker.markConsumed(command.nonce)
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
                itemsPerRow = 1
            )
        }
    }

    return listState
}
