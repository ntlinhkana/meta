package com.kana.meta.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LocalSessionLocked
import kotlinx.coroutines.launch

private val SheetEnterEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
private val SheetExitEasing = CubicBezierEasing(0.32f, 0f, 0.67f, 0f)
private const val SHEET_ENTER_DURATION_MS = 320
private const val SHEET_EXIT_DURATION_MS = 230
private const val SHEET_SCRIM_MAX_ALPHA = 0.44f
private const val SHEET_DISMISS_DISTANCE_FRACTION = 0.28f
private const val SHEET_DISMISS_VELOCITY_DP_PER_SEC = 750f

@Stable
class SheetPortalEntry(
    val id: String,
    initialModifier: Modifier,
    initialShape: Shape,
    initialContainerColor: Color,
    initialContentColor: Color,
    initialDragHandle: (@Composable () -> Unit)?,
    initialOnDismissRequest: () -> Unit,
    initialContent: @Composable ColumnScope.() -> Unit
) {
    val fsm = AnchoredMenuLifecycleState<Unit>()
    var modifier by mutableStateOf(initialModifier)
    var shape by mutableStateOf(initialShape)
    var containerColor by mutableStateOf(initialContainerColor)
    var contentColor by mutableStateOf(initialContentColor)
    var dragHandle by mutableStateOf(initialDragHandle)
    var onDismissRequest by mutableStateOf(initialOnDismissRequest)
    var content by mutableStateOf(initialContent)
    var callerStillAttached by mutableStateOf(true)
    var dismissNotified by mutableStateOf(false)
}

@Stable
class FluentBottomSheetHostState {
    private val _entries = mutableStateListOf<SheetPortalEntry>()
    val entries: List<SheetPortalEntry> get() = _entries

    fun upsertAndOpen(
        id: String,
        modifier: Modifier,
        shape: Shape,
        containerColor: Color,
        contentColor: Color,
        dragHandle: (@Composable () -> Unit)?,
        onDismissRequest: () -> Unit,
        content: @Composable ColumnScope.() -> Unit
    ) {
        val existing = _entries.firstOrNull { it.id == id }
        if (existing != null) {
            existing.modifier = modifier
            existing.shape = shape
            existing.containerColor = containerColor
            existing.contentColor = contentColor
            existing.dragHandle = dragHandle
            existing.onDismissRequest = onDismissRequest
            existing.content = content
            existing.callerStillAttached = true
            existing.dismissNotified = false
            if (!existing.fsm.isInteractive) {
                existing.fsm.open(Unit)
            }
            return
        }
        val created = SheetPortalEntry(
            id = id,
            initialModifier = modifier,
            initialShape = shape,
            initialContainerColor = containerColor,
            initialContentColor = contentColor,
            initialDragHandle = dragHandle,
            initialOnDismissRequest = onDismissRequest,
            initialContent = content
        )
        created.fsm.open(Unit)
        _entries.add(created)
    }

    fun requestCallerExit(id: String) {
        val entry = _entries.firstOrNull { it.id == id } ?: return
        entry.callerStillAttached = false
        entry.dismissNotified = true
        if (entry.fsm.phase == AnchoredMenuPhase.MEASURING || entry.fsm.phase == AnchoredMenuPhase.CLOSED) {
            entry.fsm.snapClosed()
            _entries.remove(entry)
        } else {
            entry.fsm.requestClose()
        }
    }

    fun requestUserDismiss(id: String) {
        val entry = _entries.firstOrNull { it.id == id } ?: return
        if (entry.fsm.phase == AnchoredMenuPhase.EXITING || entry.fsm.phase == AnchoredMenuPhase.CLOSED) {
            return
        }
        if (entry.fsm.phase == AnchoredMenuPhase.MEASURING) {
            entry.fsm.snapClosed()
            val notify = !entry.dismissNotified && entry.callerStillAttached
            entry.dismissNotified = true
            _entries.remove(entry)
            if (notify) {
                entry.onDismissRequest()
            }
            return
        }
        entry.fsm.requestClose()
    }

    fun completeExit(id: String, expectedGen: Long) {
        val entry = _entries.firstOrNull { it.id == id } ?: return
        if (!entry.fsm.markClosed(expectedGen)) return
        val shouldNotify = !entry.dismissNotified && entry.callerStillAttached
        entry.dismissNotified = true
        _entries.remove(entry)
        if (shouldNotify) {
            entry.onDismissRequest()
        }
    }

    fun snapDismissAll() {
        val snapshot = _entries.toList()
        _entries.clear()
        for (entry in snapshot) {
            entry.fsm.snapClosed()
            if (!entry.dismissNotified && entry.callerStillAttached) {
                entry.dismissNotified = true
                entry.onDismissRequest()
            }
        }
    }
}

val LocalModalSheetHost = staticCompositionLocalOf<FluentBottomSheetHostState?> { null }

@Composable
fun FluentBottomSheetHostProvider(
    content: @Composable () -> Unit
) {
    val hostState = remember { FluentBottomSheetHostState() }
    CompositionLocalProvider(LocalModalSheetHost provides hostState) {
        content()
    }
}

@Composable
fun FluentBottomSheetPortalOverlay(
    modifier: Modifier = Modifier
) {
    val host = LocalModalSheetHost.current ?: return
    val isSessionLocked = LocalSessionLocked.current

    LaunchedEffect(isSessionLocked) {
        if (isSessionLocked && host.entries.isNotEmpty()) {
            host.snapDismissAll()
        }
    }

    if (isSessionLocked || host.entries.isEmpty()) return

    Box(
        modifier = modifier
            .fillMaxSize()
            .zIndex(40f)
    ) {
        val activeEntries = host.entries
        activeEntries.forEachIndexed { index, entry ->
            key(entry.id) {
                val isTopMost = index == activeEntries.lastIndex
                FluentPortalSheetItem(
                    entry = entry,
                    host = host,
                    isTopMost = isTopMost,
                    stackIndex = index
                )
            }
        }
    }
}

@Composable
private fun FluentPortalSheetItem(
    entry: SheetPortalEntry,
    host: FluentBottomSheetHostState,
    isTopMost: Boolean,
    stackIndex: Int
) {
    val reduceMotion = LocalReduceMotion.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val enterProgress = remember(entry.id) { Animatable(0f) }
    val dragOffsetPx = remember(entry.id) { Animatable(0f) }
    var measuredSheetHeightPx by remember(entry.id) { mutableFloatStateOf(0f) }
    var isDraggingSheet by remember(entry.id) { mutableStateOf(false) }

    val dismissVelocityPx = with(density) { SHEET_DISMISS_VELOCITY_DP_PER_SEC.dp.toPx() }
    val scrimInteraction = remember(entry.id) { MutableInteractionSource() }

    BackHandler(enabled = isTopMost && entry.fsm.isInteractive) {
        host.requestUserDismiss(entry.id)
    }

    LaunchedEffect(entry.fsm.phase, entry.fsm.generation, reduceMotion) {
        val phase = entry.fsm.phase
        val gen = entry.fsm.generation
        when (phase) {
            AnchoredMenuPhase.ENTERING -> {
                dragOffsetPx.snapTo(0f)
                if (reduceMotion) {
                    enterProgress.snapTo(1f)
                } else {
                    enterProgress.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(
                            durationMillis = SHEET_ENTER_DURATION_MS,
                            easing = SheetEnterEasing
                        )
                    )
                }
                entry.fsm.markEntered(gen)
            }
            AnchoredMenuPhase.EXITING -> {
                if (reduceMotion) {
                    enterProgress.snapTo(0f)
                } else {
                    val h = measuredSheetHeightPx.coerceAtLeast(1f)
                    val curDrag = dragOffsetPx.value.coerceAtLeast(0f)
                    val remainingFrac = (1f - curDrag / h).coerceIn(0f, 1f)
                    if (curDrag > 0f && enterProgress.value > 0f) {
                        enterProgress.snapTo((enterProgress.value * remainingFrac).coerceIn(0f, 1f))
                        dragOffsetPx.snapTo(0f)
                    }
                    val exitMs = (SHEET_EXIT_DURATION_MS * enterProgress.value.coerceIn(0.25f, 1f))
                        .toInt()
                        .coerceIn(85, SHEET_EXIT_DURATION_MS)
                    enterProgress.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(
                            durationMillis = exitMs,
                            easing = SheetExitEasing
                        )
                    )
                }
                host.completeExit(entry.id, gen)
            }
            AnchoredMenuPhase.CLOSED -> {
                enterProgress.snapTo(0f)
                dragOffsetPx.snapTo(0f)
            }
            AnchoredMenuPhase.MEASURING, AnchoredMenuPhase.OPEN -> Unit
        }
    }

    fun settleAfterDrag(velocityY: Float) {
        isDraggingSheet = false
        val h = measuredSheetHeightPx.coerceAtLeast(1f)
        val curDrag = dragOffsetPx.value
        val shouldDismiss = velocityY >= dismissVelocityPx || curDrag >= h * SHEET_DISMISS_DISTANCE_FRACTION
        if (shouldDismiss && entry.fsm.isInteractive) {
            host.requestUserDismiss(entry.id)
        } else if (curDrag > 0.5f) {
            scope.launch {
                if (reduceMotion) {
                    dragOffsetPx.snapTo(0f)
                } else {
                    dragOffsetPx.animateTo(
                        targetValue = 0f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow
                        )
                    )
                }
            }
        }
    }

    val sheetNestedScroll = remember(entry.id, dismissVelocityPx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (!entry.fsm.isInteractive) return Offset.Zero
                val dy = available.y
                if (dy < 0f && dragOffsetPx.value > 0f) {
                    val next = (dragOffsetPx.value + dy).coerceAtLeast(0f)
                    val consumedY = next - dragOffsetPx.value
                    scope.launch { dragOffsetPx.snapTo(next) }
                    return Offset(0f, consumedY)
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                if (!entry.fsm.isInteractive || source != NestedScrollSource.UserInput) {
                    return Offset.Zero
                }
                val dy = available.y
                if (dy > 0f) {
                    isDraggingSheet = true
                    val next = (dragOffsetPx.value + dy).coerceAtLeast(0f)
                    scope.launch { dragOffsetPx.snapTo(next) }
                    return Offset(0f, dy)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (dragOffsetPx.value > 0f) {
                    settleAfterDrag(available.y)
                    return available
                }
                return Velocity.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (dragOffsetPx.value > 0f || isDraggingSheet) {
                    settleAfterDrag(available.y)
                }
                return Velocity.Zero
            }
        }
    }

    val handleDraggableState = rememberDraggableState { delta ->
        if (!entry.fsm.isInteractive) return@rememberDraggableState
        isDraggingSheet = true
        val next = (dragOffsetPx.value + delta).coerceAtLeast(0f)
        scope.launch { dragOffsetPx.snapTo(next) }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(stackIndex.toFloat())
            .semantics { isTraversalGroup = true }
    ) {
        val maxSheetHeight = (maxHeight * 0.92f).coerceAtLeast(220.dp)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val isMeasuring = entry.fsm.phase == AnchoredMenuPhase.MEASURING
                    val baseProgress = if (isMeasuring) 0f else enterProgress.value.coerceIn(0f, 1f)
                    val h = measuredSheetHeightPx.coerceAtLeast(1f)
                    val dragFrac = (1f - (dragOffsetPx.value / h).coerceIn(0f, 1f))
                    alpha = clampUnitAlpha(baseProgress * dragFrac)
                }
                .background(Color.Black.copy(alpha = SHEET_SCRIM_MAX_ALPHA))
                .clickable(
                    interactionSource = scrimInteraction,
                    indication = null,
                    enabled = entry.fsm.isInteractive,
                    onClick = { host.requestUserDismiss(entry.id) }
                )
        )

        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .statusBarsPadding()
                .imePadding()
                .fillMaxWidth()
                .heightIn(max = maxSheetHeight)
                .then(entry.modifier)
                .onSizeChanged { measured ->
                    if (measured.height > 0) {
                        measuredSheetHeightPx = measured.height.toFloat()
                        if (entry.fsm.phase == AnchoredMenuPhase.MEASURING && measured.width > 0) {
                            entry.fsm.onMeasured(
                                geometry = FrozenAnchorGeometry(
                                    anchorRectInRoot = Rect.Zero,
                                    contentSizePx = IntSize(measured.width, measured.height),
                                    resolvedOriginPx = Offset.Zero,
                                    transformOrigin = TransformOrigin(0.5f, 1f)
                                )
                            )
                        }
                    }
                }
                .graphicsLayer {
                    val isMeasuring = entry.fsm.phase == AnchoredMenuPhase.MEASURING
                    if (isMeasuring || measuredSheetHeightPx <= 0f) {
                        alpha = 0f
                        translationY = 0f
                    } else {
                        val p = enterProgress.value.coerceIn(0f, 1f)
                        alpha = 1f
                        translationY = ((1f - p) * measuredSheetHeightPx) + dragOffsetPx.value.coerceAtLeast(0f)
                    }
                }
                .nestedScroll(sheetNestedScroll),
            shape = entry.shape,
            color = entry.containerColor,
            contentColor = entry.contentColor,
            shadowElevation = 16.dp
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                val handle = entry.dragHandle
                if (handle != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .draggable(
                                state = handleDraggableState,
                                orientation = Orientation.Vertical,
                                enabled = entry.fsm.isInteractive,
                                onDragStopped = { velocity -> settleAfterDrag(velocity) }
                            )
                    ) {
                        handle()
                    }
                }
                entry.content(this)
            }
        }
    }
}
