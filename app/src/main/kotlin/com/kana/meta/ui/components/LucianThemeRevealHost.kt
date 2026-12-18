/* Lucian UX/UI Prompt #219 · MIT License (c) 2026 Seokwoooo · https://lucianlabs.dev/uxui-prompt/#219 */
package com.kana.meta.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.IntSize
import com.kana.meta.core.model.ThemeMode
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.hypot

interface ThemeRevealController {
    fun requestThemeChange(nextMode: ThemeMode, originInRoot: Offset = Offset.Unspecified)
}

val LocalThemeRevealController = staticCompositionLocalOf<ThemeRevealController?> { null }

private class ThemeRevealRuntimeState {
    var revealJob: Job? = null
    var revealToken: Long = 0L
    var snapshotCaptured: Boolean = false
    var hostPositionInRoot: Offset = Offset.Zero
}

@Composable
fun LucianThemeRevealHost(
    currentMode: ThemeMode,
    onCommitTheme: (ThemeMode) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val snapshotLayer = rememberGraphicsLayer()
    val scope = rememberCoroutineScope()
    val canvasColor = LocalFluentColors.current.canvas
    val latestCurrentMode = rememberUpdatedState(currentMode)
    val latestOnCommitTheme = rememberUpdatedState(onCommitTheme)
    val latestReduceMotion = rememberUpdatedState(LocalReduceMotion.current)
    val runtime = remember { ThemeRevealRuntimeState() }

    var rootSize by remember { mutableStateOf(IntSize.Zero) }
    var capturingSnapshot by remember { mutableStateOf(false) }
    var overlayActive by remember { mutableStateOf(false) }
    var revealOrigin by remember { mutableStateOf(Offset.Zero) }
    val revealRadius = remember { Animatable(0f) }
    val reusablePath = remember { Path() }

    val controller = remember(scope, snapshotLayer, revealRadius) {
        object : ThemeRevealController {
            override fun requestThemeChange(nextMode: ThemeMode, originInRoot: Offset) {
                if (nextMode == latestCurrentMode.value) return
                val myToken = ++runtime.revealToken
                runtime.revealJob?.cancel()
                runtime.revealJob = null
                runtime.snapshotCaptured = false
                capturingSnapshot = false
                overlayActive = false

                if (
                    latestReduceMotion.value ||
                    originInRoot == Offset.Unspecified ||
                    !originInRoot.x.isFinite() ||
                    !originInRoot.y.isFinite() ||
                    rootSize.width <= 0 ||
                    rootSize.height <= 0
                ) {
                    latestOnCommitTheme.value(nextMode)
                    return
                }

                runtime.revealJob = scope.launch {
                    try {
                        val width = rootSize.width.toFloat()
                        val height = rootSize.height.toFloat()
                        val localOrigin = originInRoot - runtime.hostPositionInRoot
                        val cx = localOrigin.x.coerceIn(0f, width)
                        val cy = localOrigin.y.coerceIn(0f, height)
                        val maxRadius = hypot(
                            maxOf(cx, width - cx),
                            maxOf(cy, height - cy)
                        ) + 4f

                        revealOrigin = Offset(cx, cy)
                        runtime.snapshotCaptured = false
                        capturingSnapshot = true

                        var captureWaitFrames = 0
                        while (!runtime.snapshotCaptured && captureWaitFrames < 4) {
                            withFrameNanos { }
                            captureWaitFrames++
                        }

                        if (!runtime.snapshotCaptured) {
                            capturingSnapshot = false
                            latestOnCommitTheme.value(nextMode)
                            return@launch
                        }

                        capturingSnapshot = false
                        revealRadius.snapTo(0f)
                        overlayActive = true
                        latestOnCommitTheme.value(nextMode)

                        var commitWaitFrames = 0
                        do {
                            withFrameNanos { }
                            commitWaitFrames++
                        } while (latestCurrentMode.value != nextMode && commitWaitFrames < 4)

                        revealRadius.animateTo(
                            targetValue = maxRadius,
                            animationSpec = tween(
                                durationMillis = 700,
                                easing = LucianMotionTokens.CircularRevealEase
                            )
                        )
                    } finally {
                        if (runtime.revealToken == myToken) {
                            capturingSnapshot = false
                            overlayActive = false
                            runtime.revealJob = null
                        }
                    }
                }
            }
        }
    }

    CompositionLocalProvider(LocalThemeRevealController provides controller) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .onSizeChanged { rootSize = it }
                .onGloballyPositioned { coords ->
                    if (coords.isAttached) {
                        runtime.hostPositionInRoot = coords.positionInRoot()
                    }
                }
                .drawWithContent {
                    if (capturingSnapshot) {
                        if (size.width >= 1f && size.height >= 1f) {
                            snapshotLayer.record {
                                drawRect(canvasColor)
                                this@drawWithContent.drawContent()
                            }
                            runtime.snapshotCaptured = true
                        }
                        this@drawWithContent.drawContent()
                    } else if (overlayActive) {
                        this@drawWithContent.drawContent()
                        val r = revealRadius.value.coerceAtLeast(0f)
                        if (r <= 0.5f) {
                            drawLayer(snapshotLayer)
                        } else {
                            reusablePath.reset()
                            reusablePath.addOval(
                                Rect(
                                    left = revealOrigin.x - r,
                                    top = revealOrigin.y - r,
                                    right = revealOrigin.x + r,
                                    bottom = revealOrigin.y + r
                                )
                            )
                            clipPath(path = reusablePath, clipOp = ClipOp.Difference) {
                                drawLayer(snapshotLayer)
                            }
                        }
                    } else {
                        this@drawWithContent.drawContent()
                    }
                }
        ) {
            content()
        }
    }
}
