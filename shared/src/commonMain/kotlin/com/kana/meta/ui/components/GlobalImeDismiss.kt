package com.kana.meta.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import com.kana.meta.platform.PlatformIme
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.withLock

class FocusedTextFieldBoundsRegistry {
    private val lock = PlatformLock()
    private val focusedBounds = LinkedHashMap<Any, Rect>()

    fun update(token: Any, focused: Boolean, boundsInRoot: Rect?) {
        lock.withLock {
            if (focused && boundsInRoot != null && !boundsInRoot.isEmpty) {
                focusedBounds[token] = boundsInRoot
            } else if (!focused) {
                focusedBounds.remove(token)
            }
        }
    }

    fun hasFocusedField(): Boolean = lock.withLock {
        focusedBounds.isNotEmpty()
    }

    fun containsPoint(pointInRoot: Offset, tolerancePx: Float = 0f): Boolean = lock.withLock {
        for (rect in focusedBounds.values) {
            if (pointInRoot.x >= rect.left - tolerancePx &&
                pointInRoot.x <= rect.right + tolerancePx &&
                pointInRoot.y >= rect.top - tolerancePx &&
                pointInRoot.y <= rect.bottom + tolerancePx
            ) {
                return@withLock true
            }
        }
        false
    }

    fun clear() = lock.withLock {
        focusedBounds.clear()
    }
}

val LocalFocusedTextFieldRegistry = staticCompositionLocalOf<FocusedTextFieldBoundsRegistry?> { null }

fun Modifier.registerFocusedTextFieldBounds(): Modifier = composed {
    val registry = LocalFocusedTextFieldRegistry.current ?: return@composed this
    val token = remember { Any() }
    var lastBounds by remember { mutableStateOf<Rect?>(null) }
    var isFocused by remember { mutableStateOf(false) }

    DisposableEffect(registry, token) {
        onDispose {
            registry.update(token, focused = false, boundsInRoot = null)
        }
    }

    this
        .onGloballyPositioned { coords ->
            if (!coords.isAttached) return@onGloballyPositioned
            val rect = coords.boundsInRoot()
            lastBounds = rect
            if (isFocused) {
                registry.update(token, focused = true, boundsInRoot = rect)
            }
        }
        .onFocusChanged { state ->
            isFocused = state.isFocused
            registry.update(token, focused = state.isFocused, boundsInRoot = lastBounds)
        }
}

fun Modifier.globalTapOutsideToDismissIme(): Modifier = composed {
    val registry = LocalFocusedTextFieldRegistry.current ?: return@composed this
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val tolerancePx = with(LocalDensity.current) { 8.dp.toPx() }

    this.pointerInput(registry, tolerancePx) {
        val touchSlop = viewConfiguration.touchSlop
        awaitPointerEventScope {
            while (true) {
                val downEvent = awaitPointerEvent(PointerEventPass.Initial)
                val down = downEvent.changes.firstOrNull { it.pressed } ?: continue
                if (!registry.hasFocusedField()) continue
                val startPos = down.position
                val startedInsideFocusedField = registry.containsPoint(startPos, tolerancePx)
                if (startedInsideFocusedField) continue

                var movedPastSlop = false
                var dismissedOnDrag = false
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!movedPastSlop && (change.position - startPos).getDistance() > touchSlop) {
                        movedPastSlop = true
                        if (!dismissedOnDrag && registry.hasFocusedField()) {
                            dismissedOnDrag = true
                            focusManager.clearFocus(force = true)
                            keyboardController?.hide()
                            PlatformIme.dismissKeyboard()
                        }
                    }
                    if (!change.pressed) {
                        if (!movedPastSlop && registry.hasFocusedField() && !registry.containsPoint(change.position, tolerancePx)) {
                            focusManager.clearFocus(force = true)
                            keyboardController?.hide()
                            PlatformIme.dismissKeyboard()
                        }
                        break
                    }
                }
            }
        }
    }
}

@Composable
fun GlobalImeDismissHost(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val registry = remember { FocusedTextFieldBoundsRegistry() }
    CompositionLocalProvider(LocalFocusedTextFieldRegistry provides registry) {
        Box(
            modifier = modifier.globalTapOutsideToDismissIme(),
            content = content
        )
    }
}
