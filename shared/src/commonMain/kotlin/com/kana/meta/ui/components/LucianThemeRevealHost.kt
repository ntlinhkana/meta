/* Lucian UX/UI Prompt #219 · MIT License (c) 2026 Seokwoooo · lucianlabs.dev/uxui-prompt/#219 */
package com.kana.meta.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntSize
import com.kana.meta.core.model.ThemeMode
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.hypot
import kotlin.math.roundToInt

interface ThemeRevealController {
    val lastOriginInRoot: Offset
        get() = Offset.Unspecified
    val lastSnapshotCapturedBeforeCommit: Boolean
        get() = false
    val lastBitmapWidth: Int
        get() = 0
    val lastBitmapHeight: Int
        get() = 0
    val lastAnimatedFrameCount: Int
        get() = 0

    fun requestThemeChange(nextMode: ThemeMode, originInRoot: Offset = Offset.Unspecified)
}

val LocalThemeRevealController = staticCompositionLocalOf<ThemeRevealController?> { null }

private class ThemeRevealRuntimeState {
    var revealJob: Job? = null
    var revealToken: Long = 0L
    var hostPositionInRoot: Offset = Offset.Zero
    var pendingCapture: CompletableDeferred<Unit>? = null
    var pendingCaptureCanvasColor: Color = Color.Transparent
    var lastOriginInRoot: Offset = Offset.Unspecified
    var lastSnapshotCapturedBeforeCommit: Boolean = false
    var lastBitmapWidth: Int = 0
    var lastBitmapHeight: Int = 0
    var lastAnimatedFrameCount: Int = 0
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
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val latestDensity = rememberUpdatedState(density)
    val latestLayoutDirection = rememberUpdatedState(layoutDirection)
    val latestCanvasColor = rememberUpdatedState(LocalFluentColors.current.canvas)
    val latestCurrentMode = rememberUpdatedState(currentMode)
    val latestOnCommitTheme = rememberUpdatedState(onCommitTheme)
    val latestReduceMotion = rememberUpdatedState(LocalReduceMotion.current)
    val runtime = remember { ThemeRevealRuntimeState() }

    var rootSize by remember { mutableStateOf(IntSize.Zero) }
    var activeFrozenBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var captureRequestNonce by remember { mutableIntStateOf(0) }
    var overlayActive by remember { mutableStateOf(false) }
    var revealOrigin by remember { mutableStateOf(Offset.Zero) }
    val revealRadius = remember { Animatable(0f) }

    val controller = remember(scope, snapshotLayer, revealRadius) {
        object : ThemeRevealController {
            override val lastOriginInRoot: Offset
                get() = runtime.lastOriginInRoot
            override val lastSnapshotCapturedBeforeCommit: Boolean
                get() = runtime.lastSnapshotCapturedBeforeCommit
            override val lastBitmapWidth: Int
                get() = runtime.lastBitmapWidth
            override val lastBitmapHeight: Int
                get() = runtime.lastBitmapHeight
            override val lastAnimatedFrameCount: Int
                get() = runtime.lastAnimatedFrameCount

            override fun requestThemeChange(nextMode: ThemeMode, originInRoot: Offset) {
                if (nextMode == latestCurrentMode.value) return
                val myToken = ++runtime.revealToken
                runtime.revealJob?.cancel()
                runtime.revealJob = null
                runtime.pendingCapture?.cancel()
                runtime.pendingCapture = null

                if (
                    latestReduceMotion.value ||
                    originInRoot == Offset.Unspecified ||
                    !originInRoot.x.isFinite() ||
                    !originInRoot.y.isFinite() ||
                    rootSize.width <= 0 ||
                    rootSize.height <= 0
                ) {
                    overlayActive = false
                    activeFrozenBitmap = null
                    runtime.lastOriginInRoot = originInRoot
                    runtime.lastSnapshotCapturedBeforeCommit = false
                    runtime.lastBitmapWidth = 0
                    runtime.lastBitmapHeight = 0
                    runtime.lastAnimatedFrameCount = 0
                    latestOnCommitTheme.value(nextMode)
                    return
                }

                runtime.revealJob = scope.launch {
                    try {
                        overlayActive = false
                        activeFrozenBitmap = null
                        val width = rootSize.width.toFloat()
                        val height = rootSize.height.toFloat()
                        val localOrigin = originInRoot - runtime.hostPositionInRoot
                        val cx = localOrigin.x.coerceIn(0f, width)
                        val cy = localOrigin.y.coerceIn(0f, height)
                        val maxRadius = hypot(
                            maxOf(cx, width - cx),
                            maxOf(cy, height - cy)
                        ) + 4f

                        val captureDone = CompletableDeferred<Unit>()
                        runtime.pendingCapture = captureDone
                        runtime.pendingCaptureCanvasColor = latestCanvasColor.value
                        captureRequestNonce = if (captureRequestNonce == Int.MAX_VALUE) 1 else captureRequestNonce + 1

                        val captured = withTimeoutOrNull(180L) {
                            captureDone.await()
                            true
                        } == true
                        if (runtime.pendingCapture === captureDone) {
                            runtime.pendingCapture = null
                        }

                        val frozenBitmap = if (captured && !snapshotLayer.isReleased) {
                            try {
                                snapshotLayer.toImageBitmap()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Throwable) {
                                null
                            }
                        } else {
                            null
                        }
                        if (!snapshotLayer.isReleased) {
                            runCatching {
                                snapshotLayer.record(
                                    density = latestDensity.value,
                                    layoutDirection = latestLayoutDirection.value,
                                    size = IntSize(1, 1)
                                ) {}
                            }
                        }

                        if (frozenBitmap == null || frozenBitmap.width <= 0 || frozenBitmap.height <= 0) {
                            overlayActive = false
                            activeFrozenBitmap = null
                            runtime.lastOriginInRoot = originInRoot
                            runtime.lastSnapshotCapturedBeforeCommit = false
                            runtime.lastBitmapWidth = 0
                            runtime.lastBitmapHeight = 0
                            runtime.lastAnimatedFrameCount = 0
                            latestOnCommitTheme.value(nextMode)
                            return@launch
                        }

                        runtime.lastOriginInRoot = originInRoot
                        runtime.lastSnapshotCapturedBeforeCommit = true
                        runtime.lastBitmapWidth = frozenBitmap.width
                        runtime.lastBitmapHeight = frozenBitmap.height
                        runtime.lastAnimatedFrameCount = 0

                        revealOrigin = Offset(cx, cy)
                        activeFrozenBitmap = frozenBitmap
                        revealRadius.snapTo(0f)
                        overlayActive = true
                        latestOnCommitTheme.value(nextMode)

                        var commitFrames = 0
                        do {
                            withFrameNanos { }
                            commitFrames++
                        } while (latestCurrentMode.value != nextMode && commitFrames < 5)
                        withFrameNanos { }

                        revealRadius.animateTo(
                            targetValue = maxRadius,
                            animationSpec = tween(
                                durationMillis = 700,
                                easing = LucianMotionTokens.CircularRevealEase
                            )
                        ) {
                            runtime.lastAnimatedFrameCount += 1
                        }
                    } finally {
                        if (!snapshotLayer.isReleased) {
                            runCatching {
                                snapshotLayer.record(
                                    density = latestDensity.value,
                                    layoutDirection = latestLayoutDirection.value,
                                    size = IntSize(1, 1)
                                ) {}
                            }
                        }
                        if (runtime.revealToken == myToken) {
                            overlayActive = false
                            activeFrozenBitmap = null
                            runtime.pendingCapture = null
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
                .onSizeChanged { newSize ->
                    if (rootSize != IntSize.Zero && newSize != rootSize && (overlayActive || runtime.revealJob != null)) {
                        runtime.revealJob?.cancel()
                        runtime.revealJob = null
                        runtime.pendingCapture?.cancel()
                        runtime.pendingCapture = null
                        overlayActive = false
                        activeFrozenBitmap = null
                        if (!snapshotLayer.isReleased) {
                            runCatching {
                                snapshotLayer.record(
                                    density = latestDensity.value,
                                    layoutDirection = latestLayoutDirection.value,
                                    size = IntSize(1, 1)
                                ) {}
                            }
                        }
                    }
                    rootSize = newSize
                }
                .onGloballyPositioned { coords ->
                    if (coords.isAttached) {
                        runtime.hostPositionInRoot = coords.positionInRoot()
                    }
                }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithContent {
                        val nonce = captureRequestNonce
                        val pending = if (nonce != 0) runtime.pendingCapture else null
                        if (
                            pending != null &&
                            !pending.isCompleted &&
                            !snapshotLayer.isReleased &&
                            size.width >= 1f &&
                            size.height >= 1f
                        ) {
                            val recorded = runCatching {
                                snapshotLayer.record(
                                    size = IntSize(
                                        width = size.width.roundToInt().coerceAtLeast(1),
                                        height = size.height.roundToInt().coerceAtLeast(1)
                                    )
                                ) {
                                    drawRect(runtime.pendingCaptureCanvasColor)
                                    this@drawWithContent.drawContent()
                                }
                            }.isSuccess
                            if (recorded) {
                                drawLayer(snapshotLayer)
                            } else {
                                this@drawWithContent.drawContent()
                            }
                            if (runtime.pendingCapture === pending) {
                                runtime.pendingCapture = null
                            }
                            pending.complete(Unit)
                        } else {
                            this@drawWithContent.drawContent()
                        }
                    }
            ) {
                content()
            }
            if (overlayActive && activeFrozenBitmap != null) {
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            compositingStrategy = CompositingStrategy.Offscreen
                        }
                ) {
                    val bmp = activeFrozenBitmap ?: return@Canvas
                    drawImage(
                        image = bmp,
                        dstSize = IntSize(
                            width = size.width.roundToInt().coerceAtLeast(1),
                            height = size.height.roundToInt().coerceAtLeast(1)
                        )
                    )
                    val r = revealRadius.value.coerceAtLeast(0f)
                    if (r > 0.5f) {
                        drawCircle(
                            color = Color.Transparent,
                            radius = r,
                            center = revealOrigin,
                            blendMode = BlendMode.Clear
                        )
                    }
                }
            }
        }
    }
}
