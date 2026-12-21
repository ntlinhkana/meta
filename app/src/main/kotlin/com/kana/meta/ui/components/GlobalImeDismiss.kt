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

class FocusedTextFieldBoundsRegistry {
    private val focusedBounds = LinkedHashMap<Any, Rect>()

    fun update(token: Any, focused: Boolean, boundsInRoot: Rect?) {
        synchronized(focusedBounds) {
            if (focused && boundsInRoot != null && !boundsInRoot.isEmpty) {
                focusedBounds[token] = boundsInRoot
            } else if (!focused) {
                focusedBounds.remove(token)
            }
        }
    }

    fun hasFocusedField(): Boolean = synchronized(focusedBounds) {
        focusedBounds.isNotEmpty()
    }

    fun containsPoint(pointInRoot: Offset, tolerancePx: Float = 0f): Boolean = synchronized(focusedBounds) {
        for (rect in focusedBounds.values) {
            if (pointInRoot.x >= rect.left - tolerancePx &&
                pointInRoot.x <= rect.right + tolerancePx &&
                pointInRoot.y >= rect.top - tolerancePx &&
                pointInRoot.y <= rect.bottom + tolerancePx
            ) {
                return@synchronized true
            }
        }
        false
    }

    fun clear() = synchronized(focusedBounds) {
        focusedBounds.clear()
    }
}

val LocalFocusedTextFieldRegistry = staticCompositionLocalOf<FocusedTextFieldBoundsRegistry?> { null }

private class RegisteredFieldBoundsState {
    var lastBounds: Rect? = null
    var isFocused: Boolean = false
}

fun Modifier.registerFocusedTextFieldBounds(): Modifier = composed {
    val registry = LocalFocusedTextFieldRegistry.current ?: return@composed this
    val token = remember { Any() }
    val state = remember { RegisteredFieldBoundsState() }

    DisposableEffect(registry, token) {
        onDispose {
            registry.update(token, focused = false, boundsInRoot = null)
        }
    }

    this
        .onGloballyPositioned { coords ->
            if (!coords.isAttached) return@onGloballyPositioned
            val rect = coords.boundsInRoot()
            state.lastBounds = rect
            if (state.isFocused) {
                registry.update(token, focused = true, boundsInRoot = rect)
            }
        }
        .onFocusChanged { focusState ->
            state.isFocused = focusState.isFocused
            registry.update(token, focused = focusState.isFocused, boundsInRoot = state.lastBounds)
        }
}

fun Modifier.globalTapOutsideToDismissIme(): Modifier = composed {
    val registry = LocalFocusedTextFieldRegistry.current ?: return@composed this
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val tolerancePx = with(LocalDensity.current) { 8.dp.toPx() }
    val hostCoordsHolder = remember { arrayOfNulls<androidx.compose.ui.layout.LayoutCoordinates>(1) }

    this
        .onGloballyPositioned { coords ->
            hostCoordsHolder[0] = coords
        }
        .pointerInput(registry, tolerancePx) {
            val touchSlop = viewConfiguration.touchSlop
            fun toRootPoint(localPos: Offset): Offset {
                val coords = hostCoordsHolder[0]
                return if (coords != null && coords.isAttached) coords.localToRoot(localPos) else localPos
            }
            awaitPointerEventScope {
                while (true) {
                    val downEvent = awaitPointerEvent(PointerEventPass.Initial)
                    val down = downEvent.changes.firstOrNull { it.pressed } ?: continue
                    if (!registry.hasFocusedField()) continue
                    val startPos = down.position
                    val startedInsideFocusedField = registry.containsPoint(toRootPoint(startPos), tolerancePx)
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
                            }
                        }
                        if (!change.pressed) {
                            if (!movedPastSlop &&
                                registry.hasFocusedField() &&
                                !registry.containsPoint(toRootPoint(change.position), tolerancePx)
                            ) {
                                focusManager.clearFocus(force = true)
                                keyboardController?.hide()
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
