package com.kana.meta.ui.screens.reader

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs
import kotlin.math.roundToInt

enum class ScrollEdge {
    NONE,
    START,
    END,
    BOTH
}

@Immutable
data class ZoomTranslationBounds(
    val minX: Float,
    val maxX: Float,
    val minY: Float,
    val maxY: Float
) {
    fun clampX(x: Float): Float {
        if (!minX.isFinite() || !maxX.isFinite()) return 0f
        if (!x.isFinite()) return if (minX >= maxX) minX else 0f.coerceIn(minX, maxX)
        return if (minX >= maxX) minX else x.coerceIn(minX, maxX)
    }

    fun clampY(y: Float): Float {
        if (!minY.isFinite() || !maxY.isFinite()) return 0f
        if (!y.isFinite()) return if (minY >= maxY) minY else 0f.coerceIn(minY, maxY)
        return if (minY >= maxY) minY else y.coerceIn(minY, maxY)
    }

    fun clamp(offset: Offset): Offset = Offset(clampX(offset.x), clampY(offset.y))

    fun edgeX(currentX: Float): ScrollEdge {
        if (!minX.isFinite() || !maxX.isFinite() || !currentX.isFinite()) return ScrollEdge.BOTH
        val minInt = minX.roundToInt()
        val maxInt = maxX.roundToInt()
        val curInt = currentX.roundToInt()
        return when {
            minInt >= maxInt -> ScrollEdge.BOTH
            curInt >= maxInt -> ScrollEdge.START
            curInt <= minInt -> ScrollEdge.END
            else -> ScrollEdge.NONE
        }
    }

    fun edgeY(currentY: Float): ScrollEdge {
        if (!minY.isFinite() || !maxY.isFinite() || !currentY.isFinite()) return ScrollEdge.BOTH
        val minInt = minY.roundToInt()
        val maxInt = maxY.roundToInt()
        val curInt = currentY.roundToInt()
        return when {
            minInt >= maxInt -> ScrollEdge.BOTH
            curInt >= maxInt -> ScrollEdge.START
            curInt <= minInt -> ScrollEdge.END
            else -> ScrollEdge.NONE
        }
    }
}

object ReaderGestureMath {
    const val TRANSFORM_FLAG_NONE: Int = 0
    const val TRANSFORM_FLAG_SCALE: Int = 1
    const val TRANSFORM_FLAG_OFFSET: Int = 2
    const val TRANSFORM_FLAG_ROLLBACK: Int = 4
    const val TRANSFORM_FLAG_FLING: Int = 8
    const val TRANSFORM_FLAG_DRAG: Int = 16
    const val TRANSFORM_FLAG_FAST_DRAG: Int = 32
    const val TRANSFORM_MASK_PAUSE_TILES: Int =
        TRANSFORM_FLAG_SCALE or TRANSFORM_FLAG_OFFSET or TRANSFORM_FLAG_ROLLBACK or TRANSFORM_FLAG_FLING or TRANSFORM_FLAG_FAST_DRAG

    fun computeDoubleTapFillScale(
        viewport: IntSize,
        contentAspectRatio: Float,
        fillWidthLayout: Boolean,
        minScale: Float = 2.0f,
        maxScale: Float = 3.6f
    ): Float {
        val vw = viewport.width.toFloat()
        val vh = viewport.height.toFloat()
        if (vw <= 1f || vh <= 1f) return 2.4f.coerceIn(minScale, maxScale)
        if (fillWidthLayout) return minScale.coerceIn(2.0f, maxScale)
        val safeRatio = if (contentAspectRatio.isFinite()) {
            contentAspectRatio.coerceIn(0.015f, 6.0f)
        } else {
            100f / 141f
        }
        val viewRatio = vw / vh
        val fitW: Float
        val fitH: Float
        if (safeRatio >= viewRatio) {
            fitW = vw
            fitH = (vw / safeRatio).coerceAtLeast(1f)
        } else {
            fitH = vh
            fitW = (vh * safeRatio).coerceAtLeast(1f)
        }
        val fillContainerScale = maxOf(vw / fitW, vh / fitH)
        return fillContainerScale.coerceIn(minScale, maxScale)
    }

    fun computeBounds(
        viewport: IntSize,
        contentAspectRatio: Float,
        fillWidthLayout: Boolean,
        scale: Float
    ): ZoomTranslationBounds {
        val vw = viewport.width.toFloat()
        val vh = viewport.height.toFloat()
        if (vw <= 1f || vh <= 1f || !scale.isFinite() || !contentAspectRatio.isFinite()) {
            return ZoomTranslationBounds(0f, 0f, 0f, 0f)
        }
        val safeScale = scale.coerceAtLeast(1f)
        val safeRatio = contentAspectRatio.coerceIn(0.015f, 6.0f)

        val fitW: Float
        val fitH: Float
        val fitLeft: Float
        val fitTop: Float

        if (fillWidthLayout) {
            fitW = vw
            fitH = vh
            fitLeft = 0f
            fitTop = 0f
        } else {
            val viewRatio = vw / vh
            if (safeRatio >= viewRatio) {
                fitW = vw
                fitH = (vw / safeRatio).coerceAtLeast(1f)
                fitLeft = 0f
                fitTop = (vh - fitH) * 0.5f
            } else {
                fitH = vh
                fitW = (vh * safeRatio).coerceAtLeast(1f)
                fitLeft = (vw - fitW) * 0.5f
                fitTop = 0f
            }
        }

        val scaledW = fitW * safeScale
        val scaledH = fitH * safeScale

        val minX: Float
        val maxX: Float
        if (scaledW <= vw + 0.5f) {
            val centered = (vw - scaledW) * 0.5f - safeScale * fitLeft
            minX = centered
            maxX = centered
        } else {
            minX = vw - safeScale * (fitLeft + fitW)
            maxX = -safeScale * fitLeft
        }

        val minY: Float
        val maxY: Float
        if (scaledH <= vh + 0.5f) {
            val centered = (vh - scaledH) * 0.5f - safeScale * fitTop
            minY = centered
            maxY = centered
        } else {
            minY = vh - safeScale * (fitTop + fitH)
            maxY = -safeScale * fitTop
        }

        return ZoomTranslationBounds(
            minX = minX,
            maxX = maxX,
            minY = minY,
            maxY = maxY
        )
    }

    fun computeFocalOffset(
        focalPoint: Offset,
        previousOffset: Offset,
        previousScale: Float,
        nextScale: Float,
        panDelta: Offset = Offset.Zero
    ): Offset {
        val safePrevX = if (previousOffset.x.isFinite()) previousOffset.x else 0f
        val safePrevY = if (previousOffset.y.isFinite()) previousOffset.y else 0f
        val safePanX = if (panDelta.x.isFinite()) panDelta.x else 0f
        val safePanY = if (panDelta.y.isFinite()) panDelta.y else 0f
        if (!focalPoint.x.isFinite() || !focalPoint.y.isFinite() ||
            !previousScale.isFinite() || !nextScale.isFinite()
        ) {
            return Offset(safePrevX + safePanX, safePrevY + safePanY)
        }
        val ratio = nextScale / previousScale.coerceAtLeast(0.01f)
        val nx = (focalPoint.x + safePanX) - (focalPoint.x - safePrevX) * ratio
        val ny = (focalPoint.y + safePanY) - (focalPoint.y - safePrevY) * ratio
        return Offset(
            if (nx.isFinite()) nx else safePrevX,
            if (ny.isFinite()) ny else safePrevY
        )
    }

    fun canEdgeConsumeDelta(edge: ScrollEdge, delta: Float): Boolean {
        if (!delta.isFinite() || abs(delta) < 0.05f) return true
        return when (edge) {
            ScrollEdge.BOTH -> false
            ScrollEdge.START -> delta < 0f
            ScrollEdge.END -> delta > 0f
            ScrollEdge.NONE -> true
        }
    }

    fun shouldReleaseSingleFingerPanToParent(
        dx: Float,
        dy: Float,
        edgeX: ScrollEdge,
        edgeY: ScrollEdge,
        parentScrollsVertically: Boolean
    ): Boolean {
        return if (parentScrollsVertically) {
            abs(dy) > abs(dx) * 1.12f && !canEdgeConsumeDelta(edgeY, dy)
        } else {
            abs(dx) > abs(dy) * 1.12f && !canEdgeConsumeDelta(edgeX, dx)
        }
    }
}
