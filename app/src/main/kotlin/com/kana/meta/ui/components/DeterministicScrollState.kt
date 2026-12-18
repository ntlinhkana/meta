package com.kana.meta.ui.components

import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.lazy.LazyListState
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

private data class ScrollViewportSnapshot(
    val index: Int,
    val offset: Int,
    val totalItems: Int,
    val visibleItems: Int
)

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
                visibleItems = info.visibleItemsInfo.size
            )
        }.distinctUntilChanged().collect { snap ->
            tracker.updatePosition(
                index = snap.index,
                offset = snap.offset,
                totalItems = snap.totalItems,
                visibleItems = snap.visibleItems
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
                visibleItems = info.visibleItemsInfo.size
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
            tracker.updatePosition(0, 0, updated.totalItemsCount, updated.visibleItemsInfo.size)
            tracker.markConsumed(command.nonce)
        } else {
            tracker.markConsumed(command.nonce)
            if (gridState.firstVisibleItemIndex > 18) {
                gridState.scrollToItem(12, 0)
            }
            gridState.animateScrollToItem(0, 0)
            val updated = gridState.layoutInfo
            tracker.updatePosition(0, 0, updated.totalItemsCount, updated.visibleItemsInfo.size)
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
                visibleItems = info.visibleItemsInfo.size
            )
        }.distinctUntilChanged().collect { snap ->
            tracker.updatePosition(
                index = snap.index,
                offset = snap.offset,
                totalItems = snap.totalItems,
                visibleItems = snap.visibleItems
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
                visibleItems = info.visibleItemsInfo.size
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
            tracker.updatePosition(0, 0, updated.totalItemsCount, updated.visibleItemsInfo.size)
            tracker.markConsumed(command.nonce)
        } else {
            tracker.markConsumed(command.nonce)
            if (listState.firstVisibleItemIndex > 18) {
                listState.scrollToItem(12, 0)
            }
            listState.animateScrollToItem(0, 0)
            val updated = listState.layoutInfo
            tracker.updatePosition(0, 0, updated.totalItemsCount, updated.visibleItemsInfo.size)
        }
    }

    return listState
}
