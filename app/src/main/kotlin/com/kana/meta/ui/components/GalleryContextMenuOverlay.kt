package com.kana.meta.ui.components

import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.kana.meta.R
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.model.TagType
import com.kana.meta.core.policy.GalleryCodeJumpPolicy
import com.kana.meta.core.policy.LibraryDisplayMode
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.archive.GalleryExportFormat
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LocalSessionLocked
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlinx.coroutines.delay
import java.util.UUID
import kotlin.math.roundToInt

@Stable
class ContentBackdropState internal constructor(
    val graphicsLayer: GraphicsLayer
) {
    internal var stageOriginInRoot by mutableStateOf(Offset.Zero)
    internal var stageSize by mutableStateOf(IntSize.Zero)
    internal var lastReportedBoundsInRoot: Rect = Rect.Zero
    var isOverlayMounted by mutableStateOf(false)
        internal set
    internal var blurProgressProvider by mutableStateOf<(() -> Float)?>(null)
    internal var peekingTarget by mutableStateOf<GalleryContextMenuTarget?>(null)

    fun isPeekingCard(galleryId: Int, localPath: String? = null): Boolean {
        return peekingTarget?.matchesCard(galleryId, localPath) == true
    }
}

@Composable
fun rememberContentBackdropState(): ContentBackdropState {
    val layer = rememberGraphicsLayer()
    return remember(layer) { ContentBackdropState(layer) }
}

@Stable
class ShellOverlayBridge(
    val searchFabBackdropState: ContentBackdropState,
    val onDismissSearchFabMenu: () -> Unit
) {
    var searchFabMenuActive by mutableStateOf(false)
    var cardPeekActive by mutableStateOf(false)
    private var _activeTabContentBoundsInRoot by mutableStateOf(Rect.Zero)
    var activeTabContentBoundsInRoot: Rect
        get() = _activeTabContentBoundsInRoot
        set(value) {
            if (_activeTabContentBoundsInRoot != value) {
                _activeTabContentBoundsInRoot = value
            }
        }
    var dismissActiveCardPeek: (() -> Unit)? = null
}

val LocalShellOverlayBridge = staticCompositionLocalOf<ShellOverlayBridge?> { null }

private class BackdropRecordNode(
    var backdropState: ContentBackdropState,
    var canvasColor: Color
) : Modifier.Node(), DrawModifierNode {
    private var lastRecordedSize: IntSize = IntSize.Zero
    private var needsRecord: Boolean = true

    override fun onAttach() {
        needsRecord = true
        lastRecordedSize = IntSize.Zero
    }

    fun updateParams(nextState: ContentBackdropState, nextColor: Color) {
        if (backdropState !== nextState || canvasColor != nextColor) {
            backdropState = nextState
            canvasColor = nextColor
            needsRecord = true
            invalidateDraw()
        }
    }

    override fun ContentDrawScope.draw() {
        val drawScope = this
        val currentSize = IntSize(size.width.roundToInt(), size.height.roundToInt())
        if (currentSize.width <= 0 || currentSize.height <= 0) {
            drawContent()
            return
        }
        if (needsRecord || lastRecordedSize != currentSize) {
            backdropState.graphicsLayer.record(size = currentSize) {
                drawRect(canvasColor)
                drawScope.drawContent()
            }
            lastRecordedSize = currentSize
            needsRecord = false
        }
        drawLayer(backdropState.graphicsLayer)
    }
}

private data class BackdropRecordElement(
    val backdropState: ContentBackdropState,
    val canvasColor: Color
) : ModifierNodeElement<BackdropRecordNode>() {
    override fun create(): BackdropRecordNode = BackdropRecordNode(backdropState, canvasColor)

    override fun update(node: BackdropRecordNode) {
        node.updateParams(backdropState, canvasColor)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "backdropRecord"
        properties["canvasColor"] = canvasColor
    }
}

fun Modifier.recordAndSoftenContentBackdrop(
    backdropState: ContentBackdropState,
    active: Boolean,
    blurRadius: Dp,
    canvasColor: Color,
    onBoundsInRootChanged: ((Rect) -> Unit)? = null
): Modifier {
    val positioned = this.onGloballyPositioned { coords ->
        if (coords.isAttached) {
            val origin = coords.positionInRoot()
            val sz = coords.size
            if (backdropState.stageOriginInRoot != origin) {
                backdropState.stageOriginInRoot = origin
            }
            if (backdropState.stageSize != sz) {
                backdropState.stageSize = sz
            }
            if (onBoundsInRootChanged != null) {
                val right = origin.x + sz.width.toFloat()
                val bottom = origin.y + sz.height.toFloat()
                val prevBounds = backdropState.lastReportedBoundsInRoot
                if (prevBounds.left != origin.x ||
                    prevBounds.top != origin.y ||
                    prevBounds.right != right ||
                    prevBounds.bottom != bottom
                ) {
                    val nextBounds = Rect(
                        left = origin.x,
                        top = origin.y,
                        right = right,
                        bottom = bottom
                    )
                    backdropState.lastReportedBoundsInRoot = nextBounds
                    onBoundsInRootChanged.invoke(nextBounds)
                }
            }
        }
    }
    val showSoftened = active || backdropState.isOverlayMounted
    if (!showSoftened) return positioned
    val recorded = positioned
        .clipToBounds()
        .then(BackdropRecordElement(backdropState, canvasColor))
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
        return recorded
    }
    return recorded.graphicsLayer {
        val rawProgress = backdropState.blurProgressProvider?.invoke()
            ?: if (active) 1f else 0f
        val clamped = clampUnitAlpha(rawProgress)
        val radiusPx = blurRadius.toPx() * clamped
        renderEffect = if (radiusPx >= 0.5f) {
            BlurEffect(radiusPx, radiusPx, TileMode.Clamp)
        } else {
            null
        }
        clip = true
    }
}

fun Modifier.chromeTapToDismissIfActive(
    active: Boolean,
    onDismiss: () -> Unit
): Modifier {
    if (!active) return this
    return this.pointerInput(onDismiss) {
        awaitEachGesture {
            val down = awaitFirstDown(
                requireUnconsumed = false,
                pass = PointerEventPass.Initial
            )
            down.consume()
            var released = false
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                event.changes.forEach { it.consume() }
                if (event.changes.none { it.pressed }) {
                    released = true
                    break
                }
            }
            if (released) {
                onDismiss()
            }
        }
    }
}

@Composable
fun FluentAcrylicBackdropSurface(
    shape: Shape,
    backdropState: ContentBackdropState,
    modifier: Modifier = Modifier,
    elevation: Dp = 14.dp,
    accentTinted: Boolean = false,
    clipContent: Boolean = true,
    content: @Composable BoxScope.() -> Unit
) {
    val fluent = LocalFluentColors.current
    val density = LocalDensity.current
    val isLightTheme = fluent.canvas.luminance() > 0.5f
    val coordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
    var surfaceOriginInRoot by remember { mutableStateOf(Offset.Zero) }
    val haloPx = with(density) { 28.dp.roundToPx() }

    val specularBrush = remember(isLightTheme, accentTinted, fluent.accent, fluent.textPrimary) {
        when {
            accentTinted -> Brush.verticalGradient(
                colors = listOf(
                    fluent.accent.copy(alpha = 0.45f),
                    fluent.accent.copy(alpha = 0.14f)
                )
            )
            isLightTheme -> Brush.verticalGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.72f),
                    fluent.textPrimary.copy(alpha = 0.10f)
                )
            )
            else -> Brush.verticalGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.16f),
                    Color.White.copy(alpha = 0.04f)
                )
            )
        }
    }

    val useRealBackdrop = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val baseTint = when {
        useRealBackdrop && accentTinted -> fluent.surfaceElevated.copy(alpha = if (isLightTheme) 0.62f else 0.48f)
        useRealBackdrop -> fluent.surfaceElevated.copy(alpha = if (isLightTheme) 0.70f else 0.56f)
        accentTinted -> fluent.accentContainer.copy(alpha = 0.90f)
        else -> fluent.surfaceElevated.copy(alpha = 0.88f)
    }

    Box(
        modifier = modifier
            .onGloballyPositioned { coords ->
                coordsRef[0] = coords
                if (coords.isAttached) {
                    surfaceOriginInRoot = coords.positionInRoot()
                }
            }
            .shadow(elevation, shape, clip = false)
            .then(
                if (clipContent) {
                    Modifier
                        .clip(shape)
                        .border(BorderStroke(0.5.dp, specularBrush), shape)
                } else {
                    Modifier
                }
            )
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .clip(shape)
                .then(
                    if (!clipContent) {
                        Modifier.border(BorderStroke(0.5.dp, specularBrush), shape)
                    } else {
                        Modifier
                    }
                )
        ) {
            if (useRealBackdrop) {
                Canvas(
                    modifier = Modifier
                        .matchParentSize()
                        .layout { measurable, constraints ->
                            val w = (constraints.maxWidth + haloPx * 2).coerceAtLeast(1)
                            val h = (constraints.maxHeight + haloPx * 2).coerceAtLeast(1)
                            val placeable = measurable.measure(Constraints.fixed(w, h))
                            layout(constraints.maxWidth, constraints.maxHeight) {
                                placeable.place(-haloPx, -haloPx)
                            }
                        }
                        .blur(24.dp, BlurredEdgeTreatment.Unbounded)
                ) {
                    val liveOrigin = coordsRef[0]?.takeIf { it.isAttached }?.positionInRoot() ?: surfaceOriginInRoot
                    val localOffset = liveOrigin - backdropState.stageOriginInRoot
                    drawRect(color = fluent.canvas)
                    translate(
                        left = -localOffset.x + haloPx.toFloat(),
                        top = -localOffset.y + haloPx.toFloat()
                    ) {
                        drawLayer(backdropState.graphicsLayer)
                    }
                }
            }
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(baseTint)
            )
            if (useRealBackdrop && accentTinted) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(fluent.accentContainer.copy(alpha = if (isLightTheme) 0.50f else 0.42f))
                )
            }
        }
        content()
    }
}

@Immutable
data class GalleryContextMenuTarget(
    val gallery: GallerySummary,
    val anchorBoundsInRoot: Rect,
    val localPath: String? = null,
    val isDownloaded: Boolean = false,
    val localCoverPath: String? = null,
    val isFavorite: Boolean = false,
    val resumePage: Int = 0,
    val canSelectMultiple: Boolean = false,
    val onSelectMultiple: (() -> Unit)? = null,
    val displayMode: LibraryDisplayMode = LibraryDisplayMode.COMFORTABLE,
    val showTitles: Boolean = true,
    val subtitleMeta: String? = null,
    val relationBadge: String? = null,
    val isAvoided: Boolean = false,
    val avoidedRevealed: Boolean = false,
    val localItemForExport: LocalGalleryItem? = null,
    val onChangeStatus: (() -> Unit)? = null,
    val destructiveLabel: String? = null,
    @param:DrawableRes val destructiveIconRes: Int = R.drawable.ic_delete,
    val onDestructiveAction: (() -> Unit)? = null,
    val destructiveArcKind: FlyingArcTargetKind? = null,
    val onDestructiveActionWithCoverRect: ((Rect) -> Unit)? = null,
    val onConfirmUnfavorite: ((GallerySummary, Rect) -> Unit)? = null,
    val isArcMasked: Boolean? = null
) {
    fun matchesCard(galleryId: Int, cardLocalPath: String? = null): Boolean {
        if (!cardLocalPath.isNullOrBlank() && !localPath.isNullOrBlank()) {
            return cardLocalPath == localPath
        }
        return galleryId > 0 && gallery.id == galleryId
    }
}

fun readSafeClipboardGalleryCode(context: Context): Int? {
    return try {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val raw = cm?.primaryClip
            ?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)
            ?.coerceToText(context)
            ?.toString()
        GalleryCodeJumpPolicy.extractClipboardGalleryCode(raw)
    } catch (_: SecurityException) {
        null
    } catch (_: Throwable) {
        null
    }
}

private data class ActiveContextExportState(
    val item: LocalGalleryItem,
    val format: GalleryExportFormat,
    val workIds: List<UUID>
)

private val ContextMenuExitEasing = CubicBezierEasing(0.32f, 0.00f, 0.20f, 1.00f)
private const val CONTEXT_MENU_EXIT_DURATION_MS: Int = 240
private const val CONTEXT_MENU_EXIT_MENU_FADE_RATIO: Float = 0.71f

private class ContextMenuLayoutGeometry {
    var startCardLeftPx: Float = 0f
    var targetCardLeftPx: Float = 0f
    var startCardTopPx: Float = 0f
    var targetCardTopPx: Float = 0f
    var uniformFitScale: Float = 1f
    var cardPivotX: Float = 0.5f
    var menuLeftPx: Float = 0f
    var startMenuTopPx: Float = 0f
    var targetMenuTopPx: Float = 0f
    var menuPivotX: Float = 0.5f
    var menuSlideDirX: Float = 0f
    var menuSlideDirY: Float = 0f
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GalleryContextMenuOverlay(
    target: GalleryContextMenuTarget?,
    backdropState: ContentBackdropState,
    container: MetaContainer,
    onDismiss: () -> Unit,
    onReadNow: (galleryId: Int, page: Int, localPath: String?) -> Unit,
    onOpenDetail: (GallerySummary) -> Unit,
    onFindSimilar: ((galleryId: Int, title: String) -> Unit)? = null,
    onSearchArtist: ((artistQuery: String, artistName: String) -> Unit)? = null,
    onFavoriteChanged: ((galleryId: Int, isFavorite: Boolean) -> Unit)? = null,
    bottomSafeInset: Dp = 0.dp
) {
    val fluent = LocalFluentColors.current
    val flyingArcController = LocalFlyingArcController.current
    val isSessionLocked by container.isSessionLocked.collectAsState()
    var exportPickerItem by remember { mutableStateOf<LocalGalleryItem?>(null) }
    var activeExportModal by remember { mutableStateOf<ActiveContextExportState?>(null) }

    LaunchedEffect(isSessionLocked) {
        if (isSessionLocked) {
            exportPickerItem = null
            activeExportModal = null
        }
    }

    if (exportPickerItem != null) {
        val activeExport = exportPickerItem!!
        FluentModalBottomSheet(
            onDismissRequest = { exportPickerItem = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = fluent.surfaceElevated,
            contentColor = fluent.textPrimary,
            dragHandle = { FluentSheetDragHandle() },
            shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "Export Gallery",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.textPrimary,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                )
                GalleryExportFormat.entries.forEach { fmt ->
                    ContextMenuActionRow(
                        iconRes = R.drawable.ic_archive,
                        label = fmt.displayLabel,
                        onClick = {
                            exportPickerItem = null
                            val workId = container.downloadRepository.enqueueExport(activeExport, fmt)
                            if (workId != null) {
                                activeExportModal = ActiveContextExportState(
                                    item = activeExport,
                                    format = fmt,
                                    workIds = listOf(workId)
                                )
                            } else {
                                container.statusFeedback.show("Could not queue ${fmt.code.uppercase()} export")
                            }
                        }
                    )
                }
            }
        }
    }

    val currentExportModal = activeExportModal
    if (currentExportModal != null) {
        LucianFileExportModal(
            exportWorkIds = currentExportModal.workIds,
            formatLabel = currentExportModal.format.code.uppercase(),
            titleSummary = currentExportModal.item.title,
            onDismiss = { activeExportModal = null },
            onRetry = {
                val retryId = container.downloadRepository.enqueueExport(
                    currentExportModal.item,
                    currentExportModal.format
                )
                if (retryId != null) {
                    activeExportModal = currentExportModal.copy(workIds = listOf(retryId))
                } else {
                    activeExportModal = null
                    container.statusFeedback.show("Could not queue ${currentExportModal.format.code.uppercase()} export")
                }
            }
        )
    }

    val fsm = rememberOverlayLifecycleState<GalleryContextMenuTarget>()
    val enterProgress = remember { Animatable(0f) }
    val reduceMotion = LocalReduceMotion.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val containerSize = LocalWindowInfo.current.containerSize

    LaunchedEffect(target) {
        if (target != null) {
            val prev = fsm.rendered
            val sameCard = prev != null &&
                prev.gallery.id == target.gallery.id &&
                prev.localPath == target.localPath
            if (!sameCard) {
                enterProgress.snapTo(0f)
            }
            if (!sameCard || fsm.phase == OverlayPhase.EXITING || fsm.phase == OverlayPhase.CLOSED) {
                fsm.open(target)
            }
        } else if (fsm.isMounted) {
            fsm.requestClose()
        }
    }

    LaunchedEffect(fsm.phase, fsm.generation, reduceMotion) {
        val gen = fsm.generation
        when (fsm.phase) {
            OverlayPhase.ENTERING -> {
                if (reduceMotion) {
                    enterProgress.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(durationMillis = 1)
                    )
                } else {
                    enterProgress.animateTo(
                        targetValue = 1f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioLowBouncy,
                            stiffness = Spring.StiffnessMediumLow
                        )
                    )
                }
                fsm.markEntered(gen)
            }
            OverlayPhase.EXITING -> {
                if (reduceMotion) {
                    enterProgress.snapTo(0f)
                } else {
                    enterProgress.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(
                            durationMillis = CONTEXT_MENU_EXIT_DURATION_MS,
                            easing = ContextMenuExitEasing
                        )
                    )
                }
                fsm.markClosed(gen)
            }
            OverlayPhase.OPEN -> {
                if (enterProgress.value < 0.999f) {
                    enterProgress.snapTo(1f)
                }
            }
            OverlayPhase.CLOSED -> {
                if (enterProgress.value != 0f) {
                    enterProgress.snapTo(0f)
                }
            }
        }
    }

    val blurProgressLambda = remember(enterProgress) {
        { clampUnitAlpha(enterProgress.value) }
    }
    SideEffect {
        if (fsm.isMounted) {
            backdropState.isOverlayMounted = true
            backdropState.peekingTarget = fsm.rendered
            backdropState.blurProgressProvider = blurProgressLambda
        } else {
            backdropState.isOverlayMounted = false
            backdropState.peekingTarget = null
            if (backdropState.blurProgressProvider === blurProgressLambda) {
                backdropState.blurProgressProvider = null
            }
        }
    }
    DisposableEffect(backdropState) {
        onDispose {
            backdropState.isOverlayMounted = false
            backdropState.peekingTarget = null
            if (backdropState.blurProgressProvider === blurProgressLambda) {
                backdropState.blurProgressProvider = null
            }
        }
    }

    LaunchedEffect(isSessionLocked) {
        if (isSessionLocked && fsm.isMounted) {
            fsm.snapClosed()
            enterProgress.snapTo(0f)
            onDismiss()
        }
    }

    val activeTarget = fsm.rendered
    if (!fsm.isMounted || activeTarget == null) return
    val isExiting = fsm.phase == OverlayPhase.EXITING

    BackHandler(enabled = fsm.isInteractive) {
        onDismiss()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        fsm.snapClosed()
        onDismiss()
    }
    val initialConfigKey = remember(activeTarget.gallery.id, activeTarget.localPath, fsm.generation) {
        configuration.orientation to containerSize.width
    }
    val currentConfigKey = configuration.orientation to containerSize.width
    LaunchedEffect(currentConfigKey) {
        if (currentConfigKey != initialConfigKey) {
            fsm.snapClosed()
            onDismiss()
        }
    }

    var interactionsArmed by remember(activeTarget.gallery.id, activeTarget.localPath) { mutableStateOf(false) }
    LaunchedEffect(activeTarget.gallery.id, activeTarget.localPath) {
        delay(170L)
        interactionsArmed = true
    }

    var localFavoritedState by remember(activeTarget.gallery.id, activeTarget.localPath) {
        mutableStateOf(activeTarget.isFavorite)
    }
    var favToggleInFlight by remember(activeTarget.gallery.id, activeTarget.localPath) {
        mutableStateOf(false)
    }
    LaunchedEffect(activeTarget.gallery.id, activeTarget.localPath, activeTarget.isFavorite) {
        if (!favToggleInFlight) {
            localFavoritedState = activeTarget.isFavorite
        }
    }
    LaunchedEffect(favToggleInFlight, localFavoritedState, reduceMotion) {
        if (favToggleInFlight && localFavoritedState && !reduceMotion) {
            val expectedGen = fsm.generation
            delay(420L)
            if (fsm.generation == expectedGen && fsm.isInteractive) {
                onDismiss()
            }
        }
    }

    fun canAct(): Boolean = interactionsArmed && fsm.isInteractive && !favToggleInFlight

    val resolvedLocalPath = remember(activeTarget, container) {
        activeTarget.localPath?.takeIf { it.isNotBlank() }
            ?: (if (activeTarget.gallery.id > 0) container.localLibraryIndex.getRecord(activeTarget.gallery.id)?.directory?.absolutePath else null)
            ?: activeTarget.gallery.localFolderPath
    }
    val resolvedExportItem = remember(activeTarget, container, resolvedLocalPath) {
        activeTarget.localItemForExport
            ?: (if (activeTarget.gallery.id > 0) container.localLibraryIndex.getRecord(activeTarget.gallery.id)?.localGalleryItem else null)
            ?: resolvedLocalPath?.let { path ->
                container.localLibraryIndex.items.value.firstOrNull { it.folderPath == path }
            }
    }
    val primaryCreatorTag = remember(activeTarget.gallery.tags) {
        val cand = activeTarget.gallery.tags.forType(TagType.ARTIST).firstOrNull()
            ?: activeTarget.gallery.tags.forType(TagType.GROUP).firstOrNull()
        cand?.takeIf { it.name.isNotBlank() && !it.name.equals("Jane Doe", ignoreCase = true) }
    }
    val hasDestructiveRow = !activeTarget.destructiveLabel.isNullOrBlank() &&
        (activeTarget.onDestructiveAction != null || activeTarget.onDestructiveActionWithCoverRect != null)
    val liftedCoverRectRef = remember(activeTarget.gallery.id, activeTarget.localPath) { arrayOf(Rect.Zero) }
    val isMaskedForArc = activeTarget.isArcMasked ?: (activeTarget.isAvoided && !activeTarget.avoidedRevealed)
    val effectiveArcCoverModel = activeTarget.localCoverPath?.takeIf { it.isNotBlank() } ?: activeTarget.gallery.thumbnailUrl
    fun resolveLiftedCoverRectInRoot(): Rect {
        val measured = liftedCoverRectRef[0]
        return if (measured.width > 1f && measured.height > 1f) {
            measured
        } else {
            activeTarget.anchorBoundsInRoot
        }
    }

    val horizontalMarginPx = with(density) { 12.dp.toPx() }
    val safeTopPx = with(density) { 8.dp.toPx() }
    val sideGapPx = with(density) { 10.dp.toPx() }
    val verticalGapPx = with(density) { 8.dp.toPx() }
    val gapCapsuleToGroupPx = with(density) { 6.dp.toPx() }
    val minSideMenuPx = with(density) { 160.dp.toPx() }
    val idealSideMenuPx = with(density) { 200.dp.toPx() }
    val maxSideMenuPx = with(density) { 224.dp.toPx() }
    val edgeSnapSlopPx = with(density) { 14.dp.toPx() }
    val menuSlidePx = with(density) { 10.dp.toPx() }
    val cardShadowMaxPx = with(density) { 16.dp.toPx() }
    val layoutGeom = remember(activeTarget.gallery.id, activeTarget.localPath) { ContextMenuLayoutGeometry() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .drawBehind {
                drawRect(Color.Black.copy(alpha = 0.35f * clampUnitAlpha(enterProgress.value)))
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { if (interactionsArmed && fsm.isInteractive) onDismiss() }
            )
    ) {
        SubcomposeLayout(modifier = Modifier.fillMaxSize()) { constraints ->
            val rootWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
            val rootHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
            val safeBottomPx = (rootHeightPx - (bottomSafeInset + 10.dp).toPx())
                .coerceAtLeast(safeTopPx + 160.dp.toPx())
            val safeHeightPx = (safeBottomPx - safeTopPx)
                .coerceAtLeast(160.dp.toPx())

            val localBounds = activeTarget.anchorBoundsInRoot.translate(
                -backdropState.stageOriginInRoot.x,
                -backdropState.stageOriginInRoot.y
            )
            val hasValidBounds = localBounds.width > 20f && localBounds.height > 20f

            val rawCardW = if (hasValidBounds) {
                localBounds.width.coerceIn(
                    96.dp.toPx(),
                    (rootWidthPx - 2f * horizontalMarginPx).coerceAtLeast(120f)
                )
            } else {
                168.dp.toPx()
            }
            val rawCardH = if (hasValidBounds) {
                localBounds.height.coerceAtLeast(64.dp.toPx())
            } else {
                235.dp.toPx()
            }

            val cardPlaceable = if (hasValidBounds) {
                subcompose("lifted_card") {
                    Box(
                        modifier = Modifier
                            .width(rawCardW.toDp())
                            .graphicsLayer {
                                val rawP = enterProgress.value
                                val clamped = clampUnitAlpha(rawP)
                                val popBoost = if (reduceMotion) {
                                    1f
                                } else {
                                    1f + 0.02f * rawP.coerceIn(0f, 1.03f)
                                }
                                val currentCardScale = (1f + (layoutGeom.uniformFitScale - 1f) * clamped) * popBoost
                                translationX = layoutGeom.startCardLeftPx +
                                    (layoutGeom.targetCardLeftPx - layoutGeom.startCardLeftPx) * clamped
                                translationY = layoutGeom.startCardTopPx +
                                    (layoutGeom.targetCardTopPx - layoutGeom.startCardTopPx) * clamped
                                scaleX = currentCardScale
                                scaleY = currentCardScale
                                shadowElevation = (cardShadowMaxPx * clamped).coerceAtLeast(0f)
                                shape = RoundedCornerShape(14.dp)
                                clip = false
                                transformOrigin = TransformOrigin(layoutGeom.cardPivotX, 0f)
                            }
                    ) {
                        FluentGalleryCard(
                            gallery = activeTarget.gallery,
                            onClick = {
                                if (!canAct()) return@FluentGalleryCard
                                onDismiss()
                                onOpenDetail(activeTarget.gallery)
                            },
                            coverModifier = Modifier.onGloballyPositioned { coords ->
                                if (coords.isAttached) {
                                    liftedCoverRectRef[0] = coords.boundsInRoot()
                                }
                            },
                            enableSharedCover = false,
                            showTitles = activeTarget.showTitles,
                            isAvoided = activeTarget.isAvoided,
                            avoidedRevealed = activeTarget.avoidedRevealed,
                            isDownloaded = activeTarget.isDownloaded,
                            localCoverPath = activeTarget.localCoverPath,
                            resumePage = activeTarget.resumePage,
                            displayMode = activeTarget.displayMode,
                            subtitleMeta = activeTarget.subtitleMeta,
                            relationBadge = activeTarget.relationBadge,
                            isPeekClone = true
                        )
                    }
                }.firstOrNull()?.measure(
                    Constraints(
                        minWidth = 0,
                        maxWidth = rawCardW.roundToInt().coerceAtLeast(1),
                        minHeight = 0,
                        maxHeight = constraints.maxHeight
                    )
                )
            } else {
                null
            }

            val actualCardH = cardPlaceable?.height?.toFloat()?.takeIf { it > 0f } ?: rawCardH

            val startCardLeftPx = if (hasValidBounds) {
                localBounds.left.coerceIn(
                    horizontalMarginPx,
                    (rootWidthPx - rawCardW - horizontalMarginPx).coerceAtLeast(horizontalMarginPx)
                )
            } else {
                (rootWidthPx - rawCardW) * 0.5f
            }

            val isExplicitSingleOrDetailed = activeTarget.displayMode == LibraryDisplayMode.DETAILED_LIST ||
                (hasValidBounds && rawCardW > rootWidthPx * 0.62f)
            val stationaryAvailRight = rootWidthPx - (startCardLeftPx + rawCardW + sideGapPx) - horizontalMarginPx
            val stationaryAvailLeft = startCardLeftPx - sideGapPx - horizontalMarginPx
            val maxSlidSideAvail = rootWidthPx - 2f * horizontalMarginPx - rawCardW - sideGapPx
            val useSideBySide = !isExplicitSingleOrDetailed && maxSlidSideAvail >= minSideMenuPx

            val targetCardLeftPx: Float
            val uniformFitScale: Float
            val cardPivotX: Float
            val visualCardW: Float
            val visualCardH: Float
            val menuWidthPx: Float
            val menuLeftPx: Float
            val menuPivotX: Float
            val maxGroupHeightPx: Float
            val estimatedCapsuleHeightPx = 50.dp.toPx()

            if (useSideBySide) {
                val bestStationary = maxOf(stationaryAvailLeft, stationaryAvailRight)
                val cardOnEdgeRail = startCardLeftPx <= horizontalMarginPx + edgeSnapSlopPx ||
                    (startCardLeftPx + rawCardW) >= (rootWidthPx - horizontalMarginPx - edgeSnapSlopPx)
                val menuOnRight: Boolean
                val chosenAvailPx: Float
                if (bestStationary >= idealSideMenuPx || (bestStationary >= minSideMenuPx && cardOnEdgeRail)) {
                    targetCardLeftPx = startCardLeftPx
                    menuOnRight = stationaryAvailRight >= stationaryAvailLeft
                    chosenAvailPx = bestStationary
                } else {
                    val cardCenter = startCardLeftPx + rawCardW * 0.5f
                    if (cardCenter <= rootWidthPx * 0.505f) {
                        targetCardLeftPx = horizontalMarginPx
                        menuOnRight = true
                    } else {
                        targetCardLeftPx = (rootWidthPx - horizontalMarginPx - rawCardW).coerceAtLeast(horizontalMarginPx)
                        menuOnRight = false
                    }
                    chosenAvailPx = maxSlidSideAvail
                }

                uniformFitScale = if (actualCardH > safeHeightPx) {
                    (safeHeightPx / actualCardH).coerceIn(0.55f, 1f)
                } else {
                    1f
                }
                cardPivotX = if (menuOnRight) 0f else 1f
                visualCardW = rawCardW * uniformFitScale
                visualCardH = actualCardH * uniformFitScale
                val visualTargetCardLeftPx = if (menuOnRight) {
                    targetCardLeftPx
                } else {
                    targetCardLeftPx + rawCardW - visualCardW
                }

                menuWidthPx = chosenAvailPx.coerceIn(minSideMenuPx, maxSideMenuPx)
                val maxMenuLeftPx = (rootWidthPx - menuWidthPx - horizontalMarginPx).coerceAtLeast(horizontalMarginPx)
                menuLeftPx = if (menuOnRight) {
                    (visualTargetCardLeftPx + visualCardW + sideGapPx).coerceIn(horizontalMarginPx, maxMenuLeftPx)
                } else {
                    (visualTargetCardLeftPx - sideGapPx - menuWidthPx).coerceIn(horizontalMarginPx, maxMenuLeftPx)
                }
                menuPivotX = if (menuOnRight) 0f else 1f
                maxGroupHeightPx = (safeHeightPx - estimatedCapsuleHeightPx - gapCapsuleToGroupPx)
                    .coerceAtLeast(96.dp.toPx())
            } else {
                val minCardReservePx = 84.dp.toPx()
                val provisionalMenuH = 260.dp.toPx().coerceAtMost(safeHeightPx * 0.52f)
                val maxAllowedCardH = (safeHeightPx - verticalGapPx - provisionalMenuH).coerceAtLeast(minCardReservePx)
                uniformFitScale = if (actualCardH > maxAllowedCardH) {
                    (maxAllowedCardH / actualCardH).coerceIn(0.45f, 1f)
                } else {
                    1f
                }
                cardPivotX = 0.5f
                targetCardLeftPx = startCardLeftPx
                visualCardW = rawCardW * uniformFitScale
                visualCardH = actualCardH * uniformFitScale
                val visualCardLeftPx = startCardLeftPx + (rawCardW - visualCardW) * 0.5f

                val maxAvailW = (rootWidthPx - 2f * horizontalMarginPx).coerceAtLeast(160f)
                menuWidthPx = visualCardW.coerceIn(160f.coerceAtMost(maxAvailW), maxAvailW)
                menuLeftPx = visualCardLeftPx.coerceIn(
                    horizontalMarginPx,
                    (rootWidthPx - menuWidthPx - horizontalMarginPx).coerceAtLeast(horizontalMarginPx)
                )
                menuPivotX = 0.5f
                maxGroupHeightPx = (safeHeightPx - visualCardH - verticalGapPx - estimatedCapsuleHeightPx - gapCapsuleToGroupPx)
                    .coerceAtLeast(104.dp.toPx())
            }

            val menuWidthDp = menuWidthPx.toDp()
            val maxGroupHeightDp = maxGroupHeightPx.toDp()
            val isCompactMenu = menuWidthDp < 185.dp

            val menuPlaceable = subcompose("context_menu") {
                Column(
                    modifier = Modifier
                        .width(menuWidthDp)
                        .graphicsLayer {
                            val rawP = enterProgress.value
                            val clamped = clampUnitAlpha(rawP)
                            val menuProgress = if (reduceMotion) {
                                clamped
                            } else if (isExiting) {
                                (clamped / CONTEXT_MENU_EXIT_MENU_FADE_RATIO).coerceIn(0f, 1f)
                            } else {
                                rawP.coerceIn(0f, 1.04f)
                            }
                            val capsuleScale = 0.90f + 0.10f * menuProgress
                            val baseTop = layoutGeom.startMenuTopPx +
                                (layoutGeom.targetMenuTopPx - layoutGeom.startMenuTopPx) * clamped
                            val slideFactor = if (isExiting) (1f - menuProgress) else (1f - clamped)
                            translationX = layoutGeom.menuLeftPx + slideFactor * layoutGeom.menuSlideDirX
                            translationY = baseTop + slideFactor * layoutGeom.menuSlideDirY
                            scaleX = capsuleScale
                            scaleY = capsuleScale
                            alpha = if (isExiting) {
                                menuProgress
                            } else {
                                (menuProgress * 1.4f).coerceIn(0f, 1f)
                            }
                            transformOrigin = TransformOrigin(
                                pivotFractionX = layoutGeom.menuPivotX,
                                pivotFractionY = 0f
                            )
                        },
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FluentAcrylicBackdropSurface(
                        shape = CircleShape,
                        backdropState = backdropState,
                        elevation = 14.dp,
                        clipContent = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {}
                            )
                    ) {
                        val hasResume = activeTarget.resumePage > 1
                        val readWeight = if (hasResume) 1.12f else 1f
                        val sideWeight = if (hasResume) 0.94f else 1f
                        val readLabel = if (hasResume) "Continue" else "Read"
                        val favLabel = "Fav"
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .padding(if (isCompactMenu) 3.dp else 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(if (isCompactMenu) 2.dp else 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CapsuleQuickActionSlot(
                                iconRes = R.drawable.ic_play,
                                label = readLabel,
                                tint = fluent.accent,
                                containerColor = fluent.accent.copy(alpha = 0.18f),
                                onClick = {
                                    if (!canAct()) return@CapsuleQuickActionSlot
                                    onDismiss()
                                    onReadNow(
                                        activeTarget.gallery.id.coerceAtLeast(0),
                                        activeTarget.resumePage.coerceAtLeast(1),
                                        resolvedLocalPath
                                    )
                                },
                                modifier = Modifier.weight(readWeight),
                                compact = isCompactMenu
                            )
                            if (activeTarget.isDownloaded) {
                                CapsuleQuickActionSlot(
                                    iconRes = R.drawable.ic_check_circle,
                                    label = "Saved",
                                    tint = fluent.success,
                                    containerColor = Color.Transparent,
                                    onClick = {
                                        if (!canAct()) return@CapsuleQuickActionSlot
                                        onDismiss()
                                        onOpenDetail(activeTarget.gallery)
                                    },
                                    modifier = Modifier.weight(sideWeight),
                                    compact = isCompactMenu
                                )
                            } else if (activeTarget.gallery.id > 0) {
                                CapsuleQuickActionSlot(
                                    iconRes = R.drawable.ic_meta_download,
                                    label = "Save",
                                    tint = fluent.textPrimary,
                                    containerColor = Color.Transparent,
                                    onClick = {
                                        if (!canAct()) return@CapsuleQuickActionSlot
                                        val coverRect = resolveLiftedCoverRectInRoot()
                                        flyingArcController?.launchArc(
                                            sourceRectInRoot = coverRect,
                                            coverModel = effectiveArcCoverModel,
                                            isMasked = isMaskedForArc,
                                            targetKind = FlyingArcTargetKind.DOWNLOAD_ADD
                                        )
                                        onDismiss()
                                        container.downloadRepository.enqueueById(activeTarget.gallery.id)
                                        container.statusFeedback.show("Queued #${activeTarget.gallery.id} for download")
                                    },
                                    modifier = Modifier.weight(sideWeight),
                                    compact = isCompactMenu
                                )
                            }
                            if (activeTarget.gallery.id > 0) {
                                FavCapsuleQuickActionSlot(
                                    isFavorited = localFavoritedState,
                                    label = favLabel,
                                    activeTint = fluent.danger,
                                    inactiveTint = fluent.textPrimary,
                                    onClick = {
                                        if (!canAct()) return@FavCapsuleQuickActionSlot
                                        val gId = activeTarget.gallery.id
                                        val nextFav = !localFavoritedState
                                        val confirmUnfavorite = activeTarget.onConfirmUnfavorite
                                        if (!nextFav && confirmUnfavorite != null) {
                                            val resolvedCoverRect = resolveLiftedCoverRectInRoot()
                                            onDismiss()
                                            confirmUnfavorite(activeTarget.gallery, resolvedCoverRect)
                                            return@FavCapsuleQuickActionSlot
                                        }
                                        favToggleInFlight = true
                                        localFavoritedState = nextFav
                                        flyingArcController?.launchArc(
                                            sourceRectInRoot = resolveLiftedCoverRectInRoot(),
                                            coverModel = effectiveArcCoverModel,
                                            isMasked = isMaskedForArc,
                                            targetKind = if (nextFav) {
                                                FlyingArcTargetKind.FAVORITE_ADD
                                            } else {
                                                FlyingArcTargetKind.FAVORITE_REMOVE
                                            }
                                        )
                                        container.toggleFavoriteFromOverlay(
                                            galleryId = gId,
                                            nextFavorite = nextFav,
                                            onCompleted = { nowFav ->
                                                onFavoriteChanged?.invoke(gId, nowFav)
                                            }
                                        )
                                        if (!nextFav || reduceMotion) {
                                            onDismiss()
                                        }
                                    },
                                    modifier = Modifier.weight(sideWeight),
                                    compact = isCompactMenu
                                )
                            }
                        }
                    }

                    FluentAcrylicBackdropSurface(
                        shape = RoundedCornerShape(18.dp),
                        backdropState = backdropState,
                        elevation = 14.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = maxGroupHeightDp)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {}
                            )
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(vertical = 4.dp)
                        ) {
                            if (activeTarget.gallery.id > 0 && onFindSimilar != null) {
                                ContextMenuActionRow(
                                    iconRes = R.drawable.ic_search,
                                    label = "Find Similar",
                                    compact = isCompactMenu,
                                    onClick = {
                                        if (!canAct()) return@ContextMenuActionRow
                                        onDismiss()
                                        onFindSimilar(activeTarget.gallery.id, activeTarget.gallery.title)
                                    }
                                )
                            }

                            if (primaryCreatorTag != null && onSearchArtist != null) {
                                ContextMenuActionRow(
                                    iconRes = R.drawable.ic_person,
                                    label = "More by ${primaryCreatorTag.name}",
                                    compact = isCompactMenu,
                                    onClick = {
                                        if (!canAct()) return@ContextMenuActionRow
                                        onDismiss()
                                        onSearchArtist(primaryCreatorTag.toQueryTag(TagStatus.ACCEPTED), primaryCreatorTag.name)
                                    }
                                )
                            }

                            if (resolvedExportItem != null) {
                                ContextMenuActionRow(
                                    iconRes = R.drawable.ic_archive,
                                    label = "Export...",
                                    compact = isCompactMenu,
                                    onClick = {
                                        if (!canAct()) return@ContextMenuActionRow
                                        onDismiss()
                                        exportPickerItem = resolvedExportItem
                                    }
                                )
                            }

                            if (activeTarget.onChangeStatus != null) {
                                ContextMenuActionRow(
                                    iconRes = R.drawable.ic_meta_status_shelf,
                                    label = "Change Status",
                                    compact = isCompactMenu,
                                    onClick = {
                                        if (!canAct()) return@ContextMenuActionRow
                                        onDismiss()
                                        activeTarget.onChangeStatus.invoke()
                                    }
                                )
                            }

                            if (activeTarget.gallery.id > 0) {
                                ContextMenuActionRow(
                                    iconRes = R.drawable.ic_hashtag,
                                    label = "Copy #${activeTarget.gallery.id}",
                                    compact = isCompactMenu,
                                    onClick = {
                                        if (!canAct()) return@ContextMenuActionRow
                                        onDismiss()
                                        ClipboardFeedbackHelper.copyWithFeedback(
                                            context = context,
                                            haptic = haptic,
                                            statusFeedback = container.statusFeedback,
                                            label = "Gallery ID",
                                            rawValue = activeTarget.gallery.id.toString(),
                                            stripCountSuffix = false
                                        )
                                    }
                                )
                            } else {
                                ContextMenuActionRow(
                                    iconRes = R.drawable.ic_content_copy,
                                    label = "Copy Title",
                                    compact = isCompactMenu,
                                    onClick = {
                                        if (!canAct()) return@ContextMenuActionRow
                                        onDismiss()
                                        ClipboardFeedbackHelper.copyWithFeedback(
                                            context = context,
                                            haptic = haptic,
                                            statusFeedback = container.statusFeedback,
                                            label = "Title",
                                            rawValue = activeTarget.gallery.title,
                                            stripCountSuffix = false
                                        )
                                    }
                                )
                            }

                            if (activeTarget.canSelectMultiple && activeTarget.onSelectMultiple != null) {
                                ContextMenuActionRow(
                                    iconRes = R.drawable.ic_select_all,
                                    label = "Select Multiple",
                                    compact = isCompactMenu,
                                    onClick = {
                                        if (!canAct()) return@ContextMenuActionRow
                                        onDismiss()
                                        activeTarget.onSelectMultiple.invoke()
                                    }
                                )
                            }

                            if (hasDestructiveRow) {
                                HorizontalDivider(
                                    color = fluent.border.copy(alpha = 0.55f),
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp)
                                )
                                ContextMenuActionRow(
                                    iconRes = activeTarget.destructiveIconRes,
                                    label = activeTarget.destructiveLabel.orEmpty(),
                                    tint = fluent.danger,
                                    compact = isCompactMenu,
                                    onClick = {
                                        if (!canAct()) return@ContextMenuActionRow
                                        val snapCoverRect = resolveLiftedCoverRectInRoot()
                                        val arcKind = activeTarget.destructiveArcKind
                                        val destructiveWithRect = activeTarget.onDestructiveActionWithCoverRect
                                        val destructiveAction = activeTarget.onDestructiveAction
                                        if (arcKind != null) {
                                            flyingArcController?.launchArc(
                                                sourceRectInRoot = snapCoverRect,
                                                coverModel = effectiveArcCoverModel,
                                                isMasked = isMaskedForArc,
                                                targetKind = arcKind
                                            )
                                        }
                                        onDismiss()
                                        if (destructiveWithRect != null) {
                                            destructiveWithRect(snapCoverRect)
                                        } else {
                                            destructiveAction?.invoke()
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }.firstOrNull()?.measure(
                Constraints(
                    minWidth = 0,
                    maxWidth = menuWidthPx.roundToInt().coerceAtLeast(1),
                    minHeight = 0,
                    maxHeight = constraints.maxHeight
                )
            )

            val actualMenuH = menuPlaceable?.height?.toFloat()?.takeIf { it > 0f } ?: 220.dp.toPx()

            val startCardTopPx: Float
            val targetCardTopPx: Float
            val startMenuTopPx: Float
            val targetMenuTopPx: Float

            if (useSideBySide) {
                val rawStartTop = if (hasValidBounds) {
                    localBounds.top.coerceIn(safeTopPx, (safeBottomPx - visualCardH).coerceAtLeast(safeTopPx))
                } else {
                    safeTopPx
                }
                startCardTopPx = rawStartTop
                targetCardTopPx = rawStartTop.coerceIn(safeTopPx, (safeBottomPx - visualCardH).coerceAtLeast(safeTopPx))
                val staticMenuTopPx = targetCardTopPx.coerceIn(safeTopPx, (safeBottomPx - actualMenuH).coerceAtLeast(safeTopPx))
                startMenuTopPx = staticMenuTopPx
                targetMenuTopPx = staticMenuTopPx
            } else {
                val totalStageH = visualCardH + verticalGapPx + actualMenuH
                val maxCardTopPx = (safeBottomPx - totalStageH).coerceAtLeast(safeTopPx)
                startCardTopPx = if (hasValidBounds) {
                    localBounds.top.coerceIn(safeTopPx, (safeBottomPx - visualCardH).coerceAtLeast(safeTopPx))
                } else {
                    safeTopPx
                }
                targetCardTopPx = if (hasValidBounds) {
                    localBounds.top.coerceIn(safeTopPx, maxCardTopPx)
                } else {
                    safeTopPx
                }
                startMenuTopPx = startCardTopPx + visualCardH + verticalGapPx
                targetMenuTopPx = targetCardTopPx + visualCardH + verticalGapPx
            }

            layoutGeom.startCardLeftPx = startCardLeftPx
            layoutGeom.targetCardLeftPx = targetCardLeftPx
            layoutGeom.startCardTopPx = startCardTopPx
            layoutGeom.targetCardTopPx = targetCardTopPx
            layoutGeom.uniformFitScale = uniformFitScale
            layoutGeom.cardPivotX = cardPivotX
            layoutGeom.menuLeftPx = menuLeftPx
            layoutGeom.startMenuTopPx = startMenuTopPx
            layoutGeom.targetMenuTopPx = targetMenuTopPx
            layoutGeom.menuPivotX = menuPivotX
            layoutGeom.menuSlideDirX = if (useSideBySide) {
                if (menuPivotX == 0f) -menuSlidePx else menuSlidePx
            } else {
                0f
            }
            layoutGeom.menuSlideDirY = if (useSideBySide) 0f else menuSlidePx

            layout(constraints.maxWidth, constraints.maxHeight) {
                cardPlaceable?.place(0, 0)
                menuPlaceable?.place(0, 0)
            }
        }
    }
}

@Composable
private fun CapsuleQuickActionSlot(
    @DrawableRes iconRes: Int,
    label: String,
    tint: Color,
    containerColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    Column(
        modifier = modifier
            .heightIn(min = 40.dp)
            .clip(CircleShape)
            .background(containerColor)
            .clickable(onClick = onClick)
            .padding(horizontal = if (compact) 2.dp else 4.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(1.dp, Alignment.CenterVertically)
    ) {
        Box(
            modifier = Modifier.size(20.dp),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(16.dp)
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = tint,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun FavCapsuleQuickActionSlot(
    isFavorited: Boolean,
    label: String,
    activeTint: Color,
    inactiveTint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val interactionSource = remember { MutableInteractionSource() }
    val labelTint = if (isFavorited) activeTint else inactiveTint
    Box(
        modifier = modifier
            .heightIn(min = 40.dp)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .clip(CircleShape)
                .indication(interactionSource, LocalIndication.current)
        )
        Column(
            modifier = Modifier.padding(horizontal = if (compact) 2.dp else 4.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(1.dp, Alignment.CenterVertically)
        ) {
            LucianHeartBurstIcon(
                isFavorited = isFavorited,
                size = 20.dp,
                inactiveTint = inactiveTint
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = labelTint,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ContextMenuActionRow(
    @DrawableRes iconRes: Int,
    label: String,
    onClick: () -> Unit,
    tint: Color = LocalFluentColors.current.textPrimary,
    compact: Boolean = false
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = if (compact) 38.dp else 42.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = if (compact) 11.dp else 14.dp, vertical = if (compact) 6.dp else 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp)
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(if (compact) 16.dp else 18.dp)
        )
        Text(
            text = label,
            style = if (compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
fun QuickSearchFabMenuOverlay(
    visible: Boolean,
    backdropState: ContentBackdropState,
    clipboardCode: Int?,
    onDismiss: () -> Unit,
    onOpenFilterTags: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenCodeDialog: () -> Unit,
    fabBoundsInRoot: Rect = Rect.Zero,
    bottomSafeInset: Dp = 0.dp,
    isSessionLocked: Boolean = false
) {
    val fsm = rememberOverlayLifecycleState<Unit>()
    val scrimAnim = remember { Animatable(0f) }
    val reduceMotion = LocalReduceMotion.current
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val containerSize = LocalWindowInfo.current.containerSize

    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    LaunchedEffect(visible) {
        if (visible) {
            if (!fsm.isInteractive) {
                pendingAction = null
                fsm.open(Unit)
            }
        } else if (fsm.isMounted) {
            fsm.requestClose()
        }
    }

    LaunchedEffect(isSessionLocked) {
        if (isSessionLocked && fsm.isMounted) {
            pendingAction = null
            fsm.snapClosed()
            scrimAnim.snapTo(0f)
            onDismiss()
        }
    }

    val blurProgressLambda = remember(scrimAnim) {
        { clampUnitAlpha(scrimAnim.value) }
    }
    SideEffect {
        if (fsm.isMounted) {
            backdropState.isOverlayMounted = true
            backdropState.blurProgressProvider = blurProgressLambda
        } else if (backdropState.blurProgressProvider === blurProgressLambda) {
            backdropState.isOverlayMounted = false
            backdropState.blurProgressProvider = null
        }
    }
    DisposableEffect(backdropState) {
        onDispose {
            if (backdropState.blurProgressProvider === blurProgressLambda) {
                backdropState.isOverlayMounted = false
                backdropState.blurProgressProvider = null
            }
        }
    }

    val expanded = fsm.isInteractive
    LaunchedEffect(expanded, fsm.isMounted, reduceMotion) {
        if (!fsm.isMounted) {
            scrimAnim.snapTo(0f)
            return@LaunchedEffect
        }
        val gen = fsm.generation
        if (expanded) {
            scrimAnim.animateTo(
                targetValue = 1f,
                animationSpec = LucianMotionTokens.tweenOrInstant(
                    durationMillis = 180,
                    easing = LucianMotionTokens.Ease,
                    reduceMotion = reduceMotion
                )
            )
            fsm.markEntered(gen)
        } else {
            scrimAnim.animateTo(
                targetValue = 0f,
                animationSpec = LucianMotionTokens.tweenOrInstant(
                    durationMillis = 220,
                    easing = LucianMotionTokens.Ease,
                    reduceMotion = reduceMotion
                )
            )
        }
    }

    if (!fsm.isMounted) return

    fun requestAnimatedDismiss(afterClose: (() -> Unit)? = null) {
        if (!fsm.isInteractive) return
        pendingAction = afterClose
        fsm.requestClose()
    }

    BackHandler(enabled = fsm.isInteractive) {
        requestAnimatedDismiss()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        pendingAction = null
        fsm.snapClosed()
        onDismiss()
    }
    val initialConfigKey = remember(fsm.generation) {
        configuration.orientation to containerSize
    }
    val currentConfigKey = configuration.orientation to containerSize
    LaunchedEffect(currentConfigKey) {
        if (currentConfigKey != initialConfigKey) {
            pendingAction = null
            fsm.snapClosed()
            onDismiss()
        }
    }

    var interactionsArmed by remember(fsm.generation) { mutableStateOf(false) }
    LaunchedEffect(fsm.generation) {
        if (fsm.phase == OverlayPhase.ENTERING) {
            delay(170L)
            interactionsArmed = true
        }
    }

    val actions = remember(
        clipboardCode,
        onOpenFilterTags,
        onOpenHistory,
        onOpenCodeDialog
    ) {
        listOf(
            LucianGooeyFabAction(
                key = "tags",
                label = "Filter Tags",
                iconRes = R.drawable.ic_sort,
                onClick = onOpenFilterTags
            ),
            LucianGooeyFabAction(
                key = "history",
                label = "History",
                iconRes = R.drawable.ic_access_time,
                onClick = onOpenHistory
            ),
            LucianGooeyFabAction(
                key = "jump",
                label = if (clipboardCode != null) "Jump #$clipboardCode" else "Jump #ID",
                iconRes = R.drawable.ic_hashtag,
                accent = clipboardCode != null,
                onClick = onOpenCodeDialog
            )
        )
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .drawBehind {
                drawRect(Color.Black.copy(alpha = 0.35f * scrimAnim.value.coerceIn(0f, 1f)))
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {
                    if (interactionsArmed) {
                        requestAnimatedDismiss()
                    }
                }
            )
    ) {
        val rootW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val rootH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val defaultFabSizePx = with(density) { FloatingControlHeight.toPx() }
        val edgeMarginPx = with(density) { 12.dp.toPx() }
        val safeTopPx = with(density) { 8.dp.toPx() }
        val safeBottomPx = (rootH - with(density) { (bottomSafeInset + 10.dp).toPx() })
            .coerceAtLeast(safeTopPx + defaultFabSizePx)

        val localFab = fabBoundsInRoot.translate(
            -backdropState.stageOriginInRoot.x,
            -backdropState.stageOriginInRoot.y
        )
        val hasFabBounds = localFab.width > 16f && localFab.height > 16f
        val fabW = if (hasFabBounds) localFab.width else defaultFabSizePx
        val fabH = if (hasFabBounds) localFab.height else defaultFabSizePx
        val fabLeftPx = if (hasFabBounds) {
            localFab.left.coerceIn(
                edgeMarginPx,
                (rootW - fabW - edgeMarginPx).coerceAtLeast(edgeMarginPx)
            )
        } else {
            rootW - fabW - edgeMarginPx
        }
        val fabTopPx = if (hasFabBounds) {
            localFab.top.coerceIn(
                safeTopPx,
                (safeBottomPx - fabH).coerceAtLeast(safeTopPx)
            )
        } else {
            (safeBottomPx - fabH).coerceAtLeast(safeTopPx)
        }
        val fabCenterX = fabLeftPx + fabW * 0.5f
        val fabCenterY = fabTopPx + fabH * 0.5f
        val anchorSizePx = maxOf(fabW, fabH)

        LucianGooeyFabMenu(
            expanded = expanded,
            actions = actions,
            anchorCenterX = fabCenterX,
            anchorCenterY = fabCenterY,
            anchorSizePx = anchorSizePx,
            viewportWidthPx = rootW,
            viewportHeightPx = rootH,
            safeTopPx = safeTopPx,
            edgeMarginPx = edgeMarginPx,
            interactionsArmed = interactionsArmed,
            onDismissRequest = {
                if (interactionsArmed) {
                    requestAnimatedDismiss()
                }
            },
            onActionSelected = { selected ->
                if (interactionsArmed) {
                    requestAnimatedDismiss(afterClose = selected.onClick)
                }
            },
            onClosedSettled = {
                val actionToRun = pendingAction
                pendingAction = null
                fsm.markClosed(fsm.generation)
                onDismiss()
                actionToRun?.invoke()
            }
        )
    }
}

@Composable
fun JumpToGalleryCodeDialog(
    visible: Boolean,
    initialCode: Int? = null,
    onDismiss: () -> Unit,
    onOpenGalleryById: (Int) -> Unit,
    isSessionLocked: Boolean = false,
    container: MetaContainer? = null
) {
    if (!visible || isSessionLocked || LocalSessionLocked.current) return
    val fluent = LocalFluentColors.current
    var rawText by remember(initialCode) { mutableStateOf(initialCode?.toString().orEmpty()) }
    val focusRequester = remember { FocusRequester() }
    val parsedTarget = remember(rawText) {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) {
            null
        } else {
            val normalized = if (trimmed.startsWith("#")) trimmed else "#$trimmed"
            GalleryCodeJumpPolicy.parseJumpTarget(normalized)
                ?: GalleryCodeJumpPolicy.parseJumpTarget(trimmed)
        }
    }
    val parsedId = parsedTarget?.galleryId

    fun recordAndOpen(id: Int) {
        val target = parsedTarget ?: com.kana.meta.core.policy.GalleryCodeJumpTarget(galleryId = id)
        if (container != null && !container.incognitoActive.value) {
            container.searchHistoryStore.addSearch(
                query = GalleryCodeJumpPolicy.formatHistoryToken(target),
                keepHistory = container.settingsStore.current.keepSearchHistory
            )
        }
        onDismiss()
        onOpenGalleryById(id)
    }

    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        onDismiss()
    }
    LaunchedEffect(isSessionLocked) {
        if (isSessionLocked) onDismiss()
    }
    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = fluent.surfaceElevated,
        titleContentColor = fluent.textPrimary,
        textContentColor = fluent.textSecondary,
        shape = RoundedCornerShape(20.dp),
        title = { Text("Jump to Gallery #ID") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Enter a 5- or 6-digit gallery code to open directly.",
                    style = MaterialTheme.typography.bodySmall,
                    color = fluent.textSecondary
                )
                OutlinedTextField(
                    value = rawText,
                    onValueChange = { next ->
                        val parsedJump = if (next.any { !it.isDigit() }) {
                            GalleryCodeJumpPolicy.parseJumpTarget(next)
                        } else {
                            null
                        }
                        rawText = parsedJump?.galleryId?.toString()
                            ?: next.filter { it.isDigit() }.take(7)
                    },
                    singleLine = true,
                    prefix = { Text("#") },
                    placeholder = { Text("177013") },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Go
                    ),
                    keyboardActions = KeyboardActions(
                        onGo = {
                            val id = parsedId
                            if (id != null) {
                                recordAndOpen(id)
                            }
                        }
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .registerFocusedTextFieldBounds()
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val id = parsedId ?: return@Button
                    recordAndOpen(id)
                },
                enabled = parsedId != null,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = fluent.accent,
                    contentColor = fluent.onAccent
                )
            ) {
                Text("Open")
            }
        }
    )
}
