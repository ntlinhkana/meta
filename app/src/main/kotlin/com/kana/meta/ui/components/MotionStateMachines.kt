package com.kana.meta.ui.components

import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.toSize
import kotlin.math.abs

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
