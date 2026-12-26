package com.kana.meta.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.toSize
import kotlin.math.abs

enum class AnchoredMenuPhase {
    CLOSED,
    MEASURING,
    ENTERING,
    OPEN,
    EXITING
}

@Immutable
data class FrozenAnchorGeometry(
    val anchorRectInRoot: Rect,
    val contentSizePx: IntSize,
    val resolvedOriginPx: Offset,
    val transformOrigin: TransformOrigin
)

@Stable
class AnchoredMenuLifecycleState<T> {
    var phase: AnchoredMenuPhase by mutableStateOf(AnchoredMenuPhase.CLOSED)
        private set

    var rendered: T? by mutableStateOf(null)
        private set

    var frozenGeometry: FrozenAnchorGeometry? by mutableStateOf(null)
        private set

    var generation: Long by mutableLongStateOf(0L)
        private set

    val isMounted: Boolean
        get() = phase != AnchoredMenuPhase.CLOSED && rendered != null

    val isVisible: Boolean
        get() = phase == AnchoredMenuPhase.ENTERING ||
            phase == AnchoredMenuPhase.OPEN ||
            phase == AnchoredMenuPhase.EXITING

    val isInteractive: Boolean
        get() = phase == AnchoredMenuPhase.OPEN || phase == AnchoredMenuPhase.ENTERING

    fun open(value: T): Long {
        if ((phase == AnchoredMenuPhase.EXITING || phase == AnchoredMenuPhase.ENTERING || phase == AnchoredMenuPhase.OPEN) &&
            frozenGeometry != null
        ) {
            val nextGen = generation + 1L
            generation = nextGen
            rendered = value
            if (phase != AnchoredMenuPhase.OPEN) {
                phase = AnchoredMenuPhase.ENTERING
            }
            return nextGen
        }
        val nextGen = generation + 1L
        generation = nextGen
        rendered = value
        frozenGeometry = null
        phase = AnchoredMenuPhase.MEASURING
        return nextGen
    }

    fun onMeasured(geometry: FrozenAnchorGeometry, expectedGen: Long = generation): Boolean {
        if (generation != expectedGen || phase != AnchoredMenuPhase.MEASURING) {
            return false
        }
        if (geometry.contentSizePx.width <= 0 || geometry.contentSizePx.height <= 0) {
            return false
        }
        frozenGeometry = geometry
        phase = AnchoredMenuPhase.ENTERING
        return true
    }

    fun requestClose(): Long {
        if (phase == AnchoredMenuPhase.CLOSED || rendered == null) {
            phase = AnchoredMenuPhase.CLOSED
            rendered = null
            frozenGeometry = null
            return generation
        }
        if (phase == AnchoredMenuPhase.MEASURING) {
            return snapClosed()
        }
        if (phase == AnchoredMenuPhase.EXITING) {
            return generation
        }
        val nextGen = generation + 1L
        generation = nextGen
        phase = AnchoredMenuPhase.EXITING
        return nextGen
    }

    fun markEntered(expectedGen: Long): Boolean {
        if (generation != expectedGen || phase != AnchoredMenuPhase.ENTERING) {
            return false
        }
        phase = AnchoredMenuPhase.OPEN
        return true
    }

    fun markClosed(expectedGen: Long): Boolean {
        if (generation != expectedGen || phase != AnchoredMenuPhase.EXITING) {
            return false
        }
        phase = AnchoredMenuPhase.CLOSED
        rendered = null
        frozenGeometry = null
        return true
    }

    fun snapClosed(): Long {
        val nextGen = generation + 1L
        generation = nextGen
        phase = AnchoredMenuPhase.CLOSED
        rendered = null
        frozenGeometry = null
        return nextGen
    }
}

@Composable
fun <T> rememberAnchoredMenuLifecycleState(): AnchoredMenuLifecycleState<T> {
    return remember { AnchoredMenuLifecycleState() }
}

fun computeClampedAnchoredGeometry(
    anchorRectInRoot: Rect,
    rootOriginInRoot: Offset,
    containerWidthPx: Float,
    containerHeightPx: Float,
    contentSizePx: IntSize,
    gapPx: Float,
    marginPx: Float,
    alignEndToAnchor: Boolean,
    isRtl: Boolean
): FrozenAnchorGeometry {
    val safeWidth = containerWidthPx.coerceAtLeast(1f)
    val safeHeight = containerHeightPx.coerceAtLeast(1f)
    val menuW = contentSizePx.width.toFloat().coerceAtLeast(1f)
    val menuH = contentSizePx.height.toFloat().coerceAtLeast(1f)
    val hasValidAnchor = anchorRectInRoot.width > 0f && anchorRectInRoot.height > 0f

    val maxX = (safeWidth - menuW - marginPx).coerceAtLeast(marginPx)
    val rawX = if (hasValidAnchor) {
        val localLeft = anchorRectInRoot.left - rootOriginInRoot.x
        val localRight = anchorRectInRoot.right - rootOriginInRoot.x
        when {
            alignEndToAnchor && !isRtl -> localRight - menuW
            alignEndToAnchor && isRtl -> localLeft
            !alignEndToAnchor && isRtl -> localRight - menuW
            else -> localLeft
        }
    } else {
        if (alignEndToAnchor xor isRtl) maxX else marginPx
    }
    val clampedX = rawX.coerceIn(marginPx, maxX)

    val belowTop = if (hasValidAnchor) {
        (anchorRectInRoot.bottom - rootOriginInRoot.y) + gapPx
    } else {
        marginPx
    }
    val aboveTop = if (hasValidAnchor) {
        (anchorRectInRoot.top - rootOriginInRoot.y) - gapPx - menuH
    } else {
        marginPx
    }
    val fitsBelow = belowTop + menuH <= safeHeight - marginPx
    val openAbove = !fitsBelow && aboveTop >= marginPx
    val maxY = (safeHeight - menuH - marginPx).coerceAtLeast(marginPx)
    val clampedY = (if (openAbove) aboveTop else belowTop).coerceIn(marginPx, maxY)

    val pivotX = if (hasValidAnchor) {
        val anchorCenterLocalX = (anchorRectInRoot.center.x - rootOriginInRoot.x)
        ((anchorCenterLocalX - clampedX) / menuW).coerceIn(0.08f, 0.92f)
    } else {
        if (alignEndToAnchor xor isRtl) 0.90f else 0.10f
    }
    val pivotY = if (openAbove) 1f else 0f

    return FrozenAnchorGeometry(
        anchorRectInRoot = anchorRectInRoot,
        contentSizePx = contentSizePx,
        resolvedOriginPx = Offset(clampedX, clampedY),
        transformOrigin = TransformOrigin(pivotX, pivotY)
    )
}

enum class OverlayPhase {
    CLOSED,
    ENTERING,
    OPEN,
    EXITING
}

@Stable
class OverlayLifecycleState<T> {
    var phase: OverlayPhase by mutableStateOf(OverlayPhase.CLOSED)
        private set

    var rendered: T? by mutableStateOf(null)
        private set

    var generation: Long by mutableLongStateOf(0L)
        private set

    val isMounted: Boolean
        get() = phase != OverlayPhase.CLOSED && rendered != null

    val isInteractive: Boolean
        get() = phase == OverlayPhase.OPEN || phase == OverlayPhase.ENTERING

    fun open(value: T): Long {
        val nextGen = generation + 1L
        generation = nextGen
        rendered = value
        phase = OverlayPhase.ENTERING
        return nextGen
    }

    fun requestClose(): Long {
        if (phase == OverlayPhase.CLOSED || rendered == null) {
            phase = OverlayPhase.CLOSED
            rendered = null
            return generation
        }
        if (phase == OverlayPhase.EXITING) {
            return generation
        }
        val nextGen = generation + 1L
        generation = nextGen
        phase = OverlayPhase.EXITING
        return nextGen
    }

    fun markEntered(expectedGen: Long): Boolean {
        if (generation != expectedGen || phase != OverlayPhase.ENTERING) {
            return false
        }
        phase = OverlayPhase.OPEN
        return true
    }

    fun markClosed(expectedGen: Long): Boolean {
        if (generation != expectedGen || phase != OverlayPhase.EXITING) {
            return false
        }
        phase = OverlayPhase.CLOSED
        rendered = null
        return true
    }

    fun snapClosed(): Long {
        val nextGen = generation + 1L
        generation = nextGen
        phase = OverlayPhase.CLOSED
        rendered = null
        return nextGen
    }
}

@Composable
fun <T> rememberOverlayLifecycleState(): OverlayLifecycleState<T> {
    return remember { OverlayLifecycleState() }
}

enum class ShellAnchorKey {
    NAV_FAVORITE_ICON,
    NAV_DOWNLOADED_ICON,
    SEARCH_FAB,
    RANDOM_FAB,
    HOME_THEME_BTN,
    HOME_LANG_BTN
}

@Stable
class AnchorBoundsRegistry {
    private val lock = Any()
    private val boundsMap = HashMap<ShellAnchorKey, Rect>(8)

    fun update(key: ShellAnchorKey, boundsInRoot: Rect) {
        if (!boundsInRoot.left.isFinite() ||
            !boundsInRoot.top.isFinite() ||
            !boundsInRoot.right.isFinite() ||
            !boundsInRoot.bottom.isFinite() ||
            boundsInRoot.width <= 0f ||
            boundsInRoot.height <= 0f
        ) {
            return
        }
        synchronized(lock) {
            val prev = boundsMap[key]
            if (prev == null ||
                abs(prev.left - boundsInRoot.left) > EPSILON_PX ||
                abs(prev.top - boundsInRoot.top) > EPSILON_PX ||
                abs(prev.right - boundsInRoot.right) > EPSILON_PX ||
                abs(prev.bottom - boundsInRoot.bottom) > EPSILON_PX
            ) {
                boundsMap[key] = boundsInRoot
            }
        }
    }

    fun boundsOrNull(key: ShellAnchorKey): Rect? {
        return synchronized(lock) { boundsMap[key] }
    }

    fun centerOrNull(key: ShellAnchorKey): Offset? {
        return synchronized(lock) { boundsMap[key]?.center }
    }

    fun clear(key: ShellAnchorKey) {
        synchronized(lock) { boundsMap.remove(key) }
    }

    private companion object {
        const val EPSILON_PX: Float = 0.5f
    }
}

val LocalAnchorBoundsRegistry = staticCompositionLocalOf<AnchorBoundsRegistry?> { null }

fun Modifier.registerShellAnchor(
    key: ShellAnchorKey,
    registry: AnchorBoundsRegistry?
): Modifier {
    if (registry == null) return this
    return this.onGloballyPositioned { coords ->
        if (coords.isAttached) {
            val origin = coords.positionInRoot()
            val sz = coords.size.toSize()
            if (sz.width > 0f && sz.height > 0f) {
                registry.update(key, Rect(origin, sz))
            }
        }
    }
}

fun Modifier.subPixelTranslate(
    xPx: () -> Float,
    yPx: () -> Float
): Modifier = this.graphicsLayer {
    translationX = xPx()
    translationY = yPx()
}

fun clampUnitAlpha(raw: Float): Float = raw.coerceIn(0f, 1f)

fun lerpUnitClamped(start: Float, stop: Float, fraction: Float): Float {
    val t = fraction.coerceIn(0f, 1f)
    return start + (stop - start) * t
}
