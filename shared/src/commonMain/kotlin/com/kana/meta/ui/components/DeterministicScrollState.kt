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
import kotlinx.coroutines.flow.distinctUntilChanged

@Composable
fun rememberDeterministicGridState(
    tracker: ScrollViewportTracker,
    command: ScrollTopCommand,
    datasetVersion: Any? = null
): LazyGridState {
    val gridState = rememberLazyGridState(
        initialFirstVisibleItemIndex = tracker.currentIndex,
        initialFirstVisibleItemScrollOffset = tracker.currentOffset
    )

    LaunchedEffect(gridState, tracker) {
        snapshotFlow {
            (gridState.firstVisibleItemIndex.toLong() shl 32) or
                (gridState.firstVisibleItemScrollOffset.toLong() and 0xFFFF_FFFFL)
        }.distinctUntilChanged().collect { packed ->
            val idx = (packed ushr 32).toInt()
            val off = (packed and 0xFFFF_FFFFL).toInt()
            tracker.updatePosition(idx, off)
        }
    }

    DisposableEffect(gridState, tracker) {
        onDispose {
            tracker.updatePosition(
                gridState.firstVisibleItemIndex,
                gridState.firstVisibleItemScrollOffset
            )
        }
    }

    LaunchedEffect(gridState, tracker, command.nonce, datasetVersion) {
        if (!tracker.isPending(command)) return@LaunchedEffect
        gridState.stopScroll(MutatePriority.UserInput)
        val total = gridState.layoutInfo.totalItemsCount
        if (command.mode == ScrollTopDispatchMode.SNAP || total == 0) {
            gridState.scrollToItem(0, 0)
            tracker.updatePosition(0, 0)
            tracker.markConsumed(command.nonce)
        } else {
            tracker.markConsumed(command.nonce)
            if (gridState.firstVisibleItemIndex > 18) {
                gridState.scrollToItem(12, 0)
            }
            gridState.animateScrollToItem(0, 0)
            tracker.updatePosition(0, 0)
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
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = tracker.currentIndex,
        initialFirstVisibleItemScrollOffset = tracker.currentOffset
    )

    LaunchedEffect(listState, tracker) {
        snapshotFlow {
            (listState.firstVisibleItemIndex.toLong() shl 32) or
                (listState.firstVisibleItemScrollOffset.toLong() and 0xFFFF_FFFFL)
        }.distinctUntilChanged().collect { packed ->
            val idx = (packed ushr 32).toInt()
            val off = (packed and 0xFFFF_FFFFL).toInt()
            tracker.updatePosition(idx, off)
        }
    }

    DisposableEffect(listState, tracker) {
        onDispose {
            tracker.updatePosition(
                listState.firstVisibleItemIndex,
                listState.firstVisibleItemScrollOffset
            )
        }
    }

    LaunchedEffect(listState, tracker, command.nonce, datasetVersion) {
        if (!tracker.isPending(command)) return@LaunchedEffect
        listState.stopScroll(MutatePriority.UserInput)
        val total = listState.layoutInfo.totalItemsCount
        if (command.mode == ScrollTopDispatchMode.SNAP || total == 0) {
            listState.scrollToItem(0, 0)
            tracker.updatePosition(0, 0)
            tracker.markConsumed(command.nonce)
        } else {
            tracker.markConsumed(command.nonce)
            if (listState.firstVisibleItemIndex > 18) {
                listState.scrollToItem(12, 0)
            }
            listState.animateScrollToItem(0, 0)
            tracker.updatePosition(0, 0)
        }
    }

    return listState
}
