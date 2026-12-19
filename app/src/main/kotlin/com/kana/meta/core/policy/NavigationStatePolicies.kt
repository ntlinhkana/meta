package com.kana.meta.core.policy

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs

enum class ScrollTopDispatchMode {
    NONE,
    SNAP,
    ANIMATE
}

data class ScrollTopCommand(
    val nonce: Long = 0L,
    val mode: ScrollTopDispatchMode = ScrollTopDispatchMode.NONE
)

class ScrollViewportTracker {
    private var savedIndex: Int = 0
    private var savedOffset: Int = 0
    private var lastConsumedNonce: Long = 0L
    private var nextNonce: Long = 0L

    var isScrolledDown: Boolean by mutableStateOf(false)
        private set

    var scrollProgress: Float by mutableFloatStateOf(0f)
        private set

    var isScrollInProgress: Boolean by mutableStateOf(false)
        private set

    val currentIndex: Int
        get() = savedIndex

    val currentOffset: Int
        get() = savedOffset

    val isAtTop: Boolean
        get() = savedIndex == 0 && savedOffset == 0

    fun updatePosition(index: Int, offset: Int) {
        updatePosition(
            index = index,
            offset = offset,
            totalItems = 0,
            visibleItems = 0,
            canScrollForward = true,
            isScrollInProgress = false
        )
    }

    fun updatePosition(
        index: Int,
        offset: Int,
        totalItems: Int,
        visibleItems: Int = 0,
        firstItemSizePx: Int = 0,
        averageItemSizePx: Int = 0,
        viewportSizePx: Int = 0,
        itemsPerRow: Int = 1,
        canScrollForward: Boolean = true,
        beforeContentPaddingPx: Int = 0,
        afterContentPaddingPx: Int = 0,
        isScrollInProgress: Boolean = false
    ) {
        val safeIndex = index.coerceAtLeast(0)
        val safeOffset = offset.coerceAtLeast(0)
        savedIndex = safeIndex
        savedOffset = safeOffset

        val scrolledDown = safeIndex > 0 || safeOffset > SCROLLED_DOWN_OFFSET_THRESHOLD_PX
        if (isScrolledDown != scrolledDown) {
            isScrolledDown = scrolledDown
        }
        if (this.isScrollInProgress != isScrollInProgress) {
            this.isScrollInProgress = isScrollInProgress
        }

        val safeItemsPerRow = itemsPerRow.coerceAtLeast(1)
        val effectiveRowPx = if (averageItemSizePx > 0) averageItemSizePx else firstItemSizePx
        val computedProgress = when {
            totalItems <= 0 -> 0f
            safeIndex == 0 && safeOffset == 0 -> 0f
            !canScrollForward && (safeIndex > 0 || safeOffset > 0) -> 1f
            effectiveRowPx > 0 && viewportSizePx > 0 -> {
                val rowCount = ((totalItems + safeItemsPerRow - 1) / safeItemsPerRow).coerceAtLeast(1)
                val estimatedContentPx = beforeContentPaddingPx.coerceAtLeast(0).toFloat() +
                    rowCount.toFloat() * effectiveRowPx.toFloat() +
                    afterContentPaddingPx.coerceAtLeast(0).toFloat()
                if (estimatedContentPx > viewportSizePx.toFloat()) {
                    val maxScrollPx = (estimatedContentPx - viewportSizePx.toFloat()).coerceAtLeast(1f)
                    val leadingRowIndex = if (safeItemsPerRow > 1) {
                        (safeIndex + safeItemsPerRow - 1) / safeItemsPerRow
                    } else {
                        safeIndex
                    }
                    val scrolledPx = leadingRowIndex.toFloat() * effectiveRowPx.toFloat() + safeOffset.toFloat()
                    (scrolledPx / maxScrollPx).coerceIn(0f, 0.995f)
                } else {
                    val scrollable = (totalItems - visibleItems.coerceAtLeast(1)).coerceAtLeast(1).toFloat()
                    val divisorPx = if (firstItemSizePx > 0) firstItemSizePx else effectiveRowPx
                    val fractionalOffset = (safeOffset.toFloat() / divisorPx.coerceAtLeast(1).toFloat())
                        .coerceIn(0f, 1f)
                    val exactPos = safeIndex.toFloat() + fractionalOffset * safeItemsPerRow.toFloat()
                    (exactPos / scrollable).coerceIn(0f, 0.995f)
                }
            }
            firstItemSizePx > 0 -> {
                val fractionalOffset = (safeOffset.toFloat() / firstItemSizePx.coerceAtLeast(1).toFloat())
                    .coerceIn(0f, 1f)
                val exactPos = safeIndex.toFloat() + fractionalOffset * safeItemsPerRow.toFloat()
                val scrollable = (totalItems - visibleItems.coerceAtLeast(1)).coerceAtLeast(1).toFloat()
                (exactPos / scrollable).coerceIn(0f, 0.995f)
            }
            else -> {
                val scrollable = (totalItems - visibleItems.coerceAtLeast(1)).coerceAtLeast(1).toFloat()
                (safeIndex.toFloat() / scrollable).coerceIn(0f, 0.995f)
            }
        }
        if (computedProgress == 0f || computedProgress == 1f) {
            if (scrollProgress != computedProgress) {
                scrollProgress = computedProgress
            }
        } else if (abs(computedProgress - scrollProgress) >= SCROLL_PROGRESS_EPSILON) {
            scrollProgress = computedProgress
        }
    }

    private companion object {
        const val SCROLLED_DOWN_OFFSET_THRESHOLD_PX: Int = 240
        const val SCROLL_PROGRESS_EPSILON: Float = 1e-4f
    }

    fun nextCommand(mode: ScrollTopDispatchMode): ScrollTopCommand {
        if (mode == ScrollTopDispatchMode.NONE) {
            return ScrollTopCommand(nonce = lastConsumedNonce, mode = ScrollTopDispatchMode.NONE)
        }
        nextNonce += 1L
        return ScrollTopCommand(nonce = nextNonce, mode = mode)
    }

    fun isPending(command: ScrollTopCommand): Boolean {
        return command.nonce > 0L &&
            command.mode != ScrollTopDispatchMode.NONE &&
            command.nonce > lastConsumedNonce
    }

    fun markConsumed(nonce: Long) {
        if (nonce > lastConsumedNonce) {
            lastConsumedNonce = nonce
        }
    }

    fun currentConsumedNonce(): Long = lastConsumedNonce
}

class OneShotScrollNonceTracker {
    private var lastConsumedNonce: Long = 0L

    fun consumeIfPending(nonce: Long): Boolean {
        if (nonce <= 0L || nonce <= lastConsumedNonce) {
            return false
        }
        lastConsumedNonce = nonce
        return true
    }

    fun currentConsumedNonce(): Long = lastConsumedNonce
}

class SafeBackPopGuard {
    private val poppedIds = LinkedHashSet<String>()

    fun canPop(
        entryId: String,
        currentTopEntryId: String?,
        hasPreviousEntry: Boolean,
        isLifecycleAtLeastStarted: Boolean
    ): Boolean {
        if (!hasPreviousEntry) return false
        if (entryId.isBlank() || currentTopEntryId != entryId) return false
        if (!isLifecycleAtLeastStarted) return false
        if (!poppedIds.add(entryId)) return false
        if (poppedIds.size > 64) {
            val first = poppedIds.firstOrNull()
            if (first != null) poppedIds.remove(first)
        }
        return true
    }
}

object PaginatedFeedKeyPolicy {
    fun itemKey(
        infiniteScroll: Boolean,
        loadedPage: Int,
        sortPref: String,
        languageOrdinal: Int,
        queryHash: Int,
        galleryId: Int
    ): String {
        return if (infiniteScroll) {
            "inf_$galleryId"
        } else {
            "p${loadedPage}_${sortPref}_${languageOrdinal}_${queryHash}_$galleryId"
        }
    }

    fun <T> deduplicatePreservingOrder(
        existing: List<T>,
        incoming: List<T>,
        append: Boolean,
        idOf: (T) -> Int
    ): List<T> {
        val capacity = if (append) existing.size + incoming.size else incoming.size
        val out = ArrayList<T>(capacity.coerceAtLeast(4))
        val seen = HashSet<Int>((capacity * 2).coerceAtLeast(8))
        if (append) {
            for (item in existing) {
                val id = idOf(item)
                if (id <= 0 || seen.add(id)) {
                    out.add(item)
                }
            }
        }
        for (item in incoming) {
            val id = idOf(item)
            if (id <= 0 || seen.add(id)) {
                out.add(item)
            }
        }
        return out
    }
}
