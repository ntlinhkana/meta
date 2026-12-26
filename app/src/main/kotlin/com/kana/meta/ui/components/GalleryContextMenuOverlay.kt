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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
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
import androidx.compose.ui.graphics.RenderEffect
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
import kotlin.math.abs
import kotlin.math.roundToInt

@Stable
class ContentBackdropState internal constructor(
    val graphicsLayer: GraphicsLayer
) {
    internal var stageOriginInRoot by mutableStateOf(Offset.Zero)
    internal var stageCoords: LayoutCoordinates? = null
    internal var stageSize by mutableStateOf(IntSize.Zero)
    internal var lastReportedBoundsInRoot: Rect = Rect.Zero
    var isOverlayMounted by mutableStateOf(false)
        internal set
    internal var isRecordingFrozen by mutableStateOf(false)
    internal var blurProgressProvider by mutableStateOf<(() -> Float)?>(null)
    internal var ambientBlurProgressProvider by mutableStateOf<(() -> Float)?>(null)
    internal var peekingTarget by mutableStateOf<GalleryContextMenuTarget?>(null)
    internal var snapshotRevision by mutableLongStateOf(0L)
    val hasPeekingCard: Boolean
        get() = peekingTarget != null

    private var cachedBlurHalfPxStep: Int = -1
    private var cachedBlurEffect: RenderEffect? = null

    fun invalidateSnapshot() {
        isRecordingFrozen = false
        snapshotRevision += 1L
    }

    fun resetOverlayState() {
        isOverlayMounted = false
        isRecordingFrozen = false
        blurProgressProvider = null
        ambientBlurProgressProvider = null
        peekingTarget = null
        snapshotRevision += 1L
    }

    internal fun resolveStageOriginInRoot(): Offset {
        return stageCoords?.takeIf { it.isAttached }?.positionInRoot() ?: stageOriginInRoot
    }

    internal fun blurEffectForRadiusPx(radiusPx: Float): RenderEffect? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        if (!radiusPx.isFinite()) return null
        val halfPxStep = (radiusPx * 2f).roundToInt()
        if (halfPxStep < 1) return null
        if (halfPxStep != cachedBlurHalfPxStep || cachedBlurEffect == null) {
            val quantizedPx = halfPxStep * 0.5f
            cachedBlurHalfPxStep = halfPxStep
            cachedBlurEffect = BlurEffect(quantizedPx, quantizedPx, TileMode.Clamp)
        }
        return cachedBlurEffect
    }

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
    private val tabBackdropStates: List<ContentBackdropState>,
    val onDismissSearchFabMenu: () -> Unit
) {
    var activeTabIndex by mutableIntStateOf(0)
    var searchFabMenuActive by mutableStateOf(false)
    var cardPeekActive by mutableStateOf(false)
    private val tabContentBoundsInRoot = mutableStateMapOf<Int, Rect>()
    var dismissActiveCardPeek: (() -> Unit)? = null

    fun backdropForTab(tabIndex: Int): ContentBackdropState {
        return tabBackdropStates[tabIndex.coerceIn(0, tabBackdropStates.lastIndex)]
    }

    val activeBackdropState: ContentBackdropState
        get() = backdropForTab(activeTabIndex)

    val activeTabContentBoundsInRoot: Rect
        get() = tabContentBoundsInRoot[activeTabIndex] ?: Rect.Zero

    fun reportTabContentBounds(tabIndex: Int, bounds: Rect) {
        if (bounds.width <= 0f || bounds.height <= 0f) return
        val prev = tabContentBoundsInRoot[tabIndex]
        if (prev != bounds) {
            tabContentBoundsInRoot[tabIndex] = bounds
        }
    }

    fun onActiveTabSwitched(nextTabIndex: Int) {
        activeTabIndex = nextTabIndex.coerceIn(0, tabBackdropStates.lastIndex)
        tabBackdropStates.forEachIndexed { idx, state ->
            if (idx != activeTabIndex) {
                state.resetOverlayState()
            } else {
                state.invalidateSnapshot()
            }
        }
    }
}

val LocalShellOverlayBridge = staticCompositionLocalOf<ShellOverlayBridge?> { null }

private class BackdropRecordNode(
    var backdropState: ContentBackdropState,
    var canvasColor: Color,
    var active: Boolean,
    var isTabActive: Boolean,
    var snapshotRevision: Long
) : Modifier.Node(), DrawModifierNode {
    private var lastRecordedSize: IntSize = IntSize.Zero
    private var needsRecord: Boolean = true
    private var wasRecordingActive: Boolean = false
    private var lastRecordedPeekingId: Int = Int.MIN_VALUE
    private var lastRecordedPeekingPath: String? = null
    private var lastRecordedRevision: Long = -1L

    override fun onAttach() {
        needsRecord = true
        wasRecordingActive = false
        lastRecordedSize = IntSize.Zero
        lastRecordedPeekingId = Int.MIN_VALUE
        lastRecordedPeekingPath = null
        lastRecordedRevision = -1L
    }

    fun updateParams(
        nextState: ContentBackdropState,
        nextColor: Color,
        nextActive: Boolean,
        nextIsTabActive: Boolean,
        nextRevision: Long
    ) {
        val stateOrColorChanged = backdropState !== nextState || canvasColor != nextColor
        val activeChanged = active != nextActive
        val tabChanged = isTabActive != nextIsTabActive
        val revChanged = snapshotRevision != nextRevision
        if (stateOrColorChanged || activeChanged || tabChanged || revChanged) {
            backdropState = nextState
            canvasColor = nextColor
            active = nextActive
            isTabActive = nextIsTabActive
            snapshotRevision = nextRevision
            if (stateOrColorChanged || nextActive || nextIsTabActive || revChanged) {
                needsRecord = true
            }
            invalidateDraw()
        }
    }

    override fun ContentDrawScope.draw() {
        val recordingActive = isTabActive && (active || backdropState.isOverlayMounted)
        if (!recordingActive) {
            wasRecordingActive = false
            needsRecord = true
            lastRecordedPeekingId = Int.MIN_VALUE
            lastRecordedPeekingPath = null
            drawContent()
            return
        }
        val drawScope = this
        val currentSize = IntSize(size.width.roundToInt(), size.height.roundToInt())
        if (currentSize.width <= 0 || currentSize.height <= 0) {
            drawContent()
            return
        }
        if (!wasRecordingActive) {
            needsRecord = true
            wasRecordingActive = true
        }
        val currentRev = backdropState.snapshotRevision
        if (currentRev != lastRecordedRevision) {
            needsRecord = true
        }
        val currentPeeking = backdropState.peekingTarget
        val currentPeekingId = currentPeeking?.gallery?.id ?: Int.MIN_VALUE
        val currentPeekingPath = currentPeeking?.localPath
        if (!backdropState.isRecordingFrozen &&
            (currentPeekingId != lastRecordedPeekingId || currentPeekingPath != lastRecordedPeekingPath)
        ) {
            needsRecord = true
        }
        val hasValidSnapshot = lastRecordedSize.width > 0 && lastRecordedSize.height > 0
        if ((needsRecord || lastRecordedSize != currentSize) &&
            (!backdropState.isRecordingFrozen || !hasValidSnapshot)
        ) {
            backdropState.graphicsLayer.record(size = currentSize) {
                drawRect(canvasColor)
                drawScope.drawContent()
            }
            lastRecordedSize = currentSize
            lastRecordedPeekingId = currentPeekingId
            lastRecordedPeekingPath = currentPeekingPath
            lastRecordedRevision = currentRev
            needsRecord = false
        }
        drawLayer(backdropState.graphicsLayer)
    }
}

private data class BackdropRecordElement(
    val backdropState: ContentBackdropState,
    val canvasColor: Color,
    val active: Boolean,
    val isTabActive: Boolean,
    val snapshotRevision: Long
) : ModifierNodeElement<BackdropRecordNode>() {
    override fun create(): BackdropRecordNode = BackdropRecordNode(
        backdropState = backdropState,
        canvasColor = canvasColor,
        active = active,
        isTabActive = isTabActive,
        snapshotRevision = snapshotRevision
    )

    override fun update(node: BackdropRecordNode) {
        node.updateParams(backdropState, canvasColor, active, isTabActive, snapshotRevision)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "backdropRecord"
        properties["canvasColor"] = canvasColor
        properties["active"] = active
        properties["isTabActive"] = isTabActive
        properties["snapshotRevision"] = snapshotRevision
    }
}

fun Modifier.recordAndSoftenContentBackdrop(
    backdropState: ContentBackdropState,
    active: Boolean,
    blurRadius: Dp,
    canvasColor: Color,
    isTabActive: Boolean = true,
    onBoundsInRootChanged: ((Rect) -> Unit)? = null,
    fallbackProgressProvider: (() -> Float)? = null
): Modifier {
    val positioned = this.onGloballyPositioned { coords ->
        if (isTabActive && coords.isAttached) {
            backdropState.stageCoords = coords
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
    val recorded = positioned
        .clipToBounds()
        .then(
            BackdropRecordElement(
                backdropState = backdropState,
                canvasColor = canvasColor,
                active = active,
                isTabActive = isTabActive,
                snapshotRevision = backdropState.snapshotRevision
            )
        )
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
        return recorded
    }
    return recorded.graphicsLayer {
        if (!isTabActive) {
            renderEffect = null
            clip = true
            return@graphicsLayer
        }
        val rawProgress = backdropState.blurProgressProvider?.invoke()
            ?: fallbackProgressProvider?.invoke()
            ?: backdropState.ambientBlurProgressProvider?.invoke()
            ?: 0f
        val clamped = clampUnitAlpha(rawProgress)
        val radiusPx = blurRadius.toPx() * clamped
        renderEffect = backdropState.blurEffectForRadiusPx(radiusPx)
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
                    backdropState.blurProgressProvider?.invoke()
                    val liveOrigin = coordsRef[0]?.takeIf { it.isAttached }?.positionInRoot() ?: surfaceOriginInRoot
                    val localOffset = liveOrigin - backdropState.resolveStageOriginInRoot()
                    drawRect(color = fluent.canvas)
                    val layer = backdropState.graphicsLayer
                    if (!layer.isReleased && layer.size.width > 0 && layer.size.height > 0) {
                        translate(
                            left = -localOffset.x + haloPx.toFloat(),
                            top = -localOffset.y + haloPx.toFloat()
                        ) {
                            drawLayer(layer)
                        }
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
    val showDownloadedBadgeOnCard: Boolean = isDownloaded,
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

internal data class PeekFrozenGeometry(
    val startLeftPx: Float,
    val startTopPx: Float,
    val targetLeftPx: Float,
    val targetTopPx: Float,
    val rawCardWidthPx: Float,
    val rawCardHeightPx: Float,
    val uniformFitScale: Float,
    val cardPivotX: Float,
    val menuLeftPx: Float,
    val startMenuTopPx: Float,
    val targetMenuTopPx: Float,
    val menuWidthPx: Float,
    val menuPivotX: Float,
    val menuSlideDirX: Float,
    val menuSlideDirY: Float,
    val useSideBySide: Boolean
)

internal data class PeekCardTransform(
    val translationX: Float,
    val translationY: Float,
    val scale: Float,
    val shadowElevationPx: Float
)

internal fun evaluatePeekCardTransform(
    geom: PeekFrozenGeometry,
    progress: Float,
    maxShadowElevationPx: Float,
    reduceMotion: Boolean
): PeekCardTransform {
    val clampedT = clampUnitAlpha(progress)
    val scaleT = if (reduceMotion) clampedT else progress.coerceIn(0f, 1.04f)
    val targetScale = geom.uniformFitScale * (if (reduceMotion || geom.uniformFitScale < 0.999f) 1f else 1.03f)
    val currentScale = 1f + (targetScale - 1f) * scaleT
    val currentLeft = geom.startLeftPx + (geom.targetLeftPx - geom.startLeftPx) * clampedT
    val currentTop = geom.startTopPx + (geom.targetTopPx - geom.startTopPx) * clampedT
    val shadowPx = (maxShadowElevationPx * clampedT).coerceAtLeast(0f)
    return PeekCardTransform(
        translationX = currentLeft,
        translationY = currentTop,
        scale = currentScale,
        shadowElevationPx = shadowPx
    )
}

internal fun evaluatePeekExitMenuProgress(
    progress: Float,
    isExiting: Boolean,
    reduceMotion: Boolean
): Float {
    val clamped = clampUnitAlpha(progress)
    return when {
        reduceMotion -> clamped
        isExiting -> ((clamped - 0.33f) / (1f - 0.33f)).coerceIn(0f, 1f)
        else -> progress.coerceIn(0f, 1.04f)
    }
}

private data class PeekHorizontalPlan(
    val rawCardWidthPx: Float,
    val rawCardHeightPx: Float,
    val startLeftPx: Float,
    val targetLeftPx: Float,
    val uniformFitScale: Float,
    val cardPivotX: Float,
    val visualCardHeightPx: Float,
    val menuWidthPx: Float,
    val menuLeftPx: Float,
    val menuPivotX: Float,
    val useSideBySide: Boolean
)

private fun computePeekHorizontalPlan(
    localLeftPx: Float,
    localWidthPx: Float,
    localHeightPx: Float,
    hasValidBounds: Boolean,
    rootWidthPx: Float,
    safeTopPx: Float,
    safeBottomPx: Float,
    measuredCardHeightPx: Float,
    isDetailedList: Boolean,
    horizontalMarginPx: Float,
    sideGapPx: Float,
    verticalGapPx: Float,
    minSideMenuPx: Float,
    idealSideMenuPx: Float,
    maxSideMenuPx: Float,
    edgeSnapSlopPx: Float,
    minCardReservePx: Float,
    provisionalMenuHeightPx: Float,
    fallbackCardWidthPx: Float,
    fallbackCardHeightPx: Float
): PeekHorizontalPlan {
    val safeRootW = rootWidthPx.coerceAtLeast(1f)
    val safeHeightPx = (safeBottomPx - safeTopPx).coerceAtLeast(1f)
    val rawCardW = if (hasValidBounds) {
        localWidthPx.coerceAtLeast(1f)
    } else {
        fallbackCardWidthPx.coerceAtLeast(1f)
    }
    val rawCardH = measuredCardHeightPx.takeIf { it > 0f }
        ?: if (hasValidBounds) localHeightPx.coerceAtLeast(1f) else fallbackCardHeightPx.coerceAtLeast(1f)

    val maxTargetLeftPx = (safeRootW - rawCardW - horizontalMarginPx).coerceAtLeast(horizontalMarginPx)
    val startLeftPx = if (hasValidBounds) {
        localLeftPx
    } else {
        (safeRootW - rawCardW) * 0.5f
    }
    val clampedStartLeftPx = startLeftPx.coerceIn(horizontalMarginPx, maxTargetLeftPx)

    val isExplicitSingleOrDetailed = isDetailedList ||
        (hasValidBounds && rawCardW > safeRootW * 0.62f)
    val stationaryAvailRight = safeRootW - (clampedStartLeftPx + rawCardW + sideGapPx) - horizontalMarginPx
    val stationaryAvailLeft = clampedStartLeftPx - sideGapPx - horizontalMarginPx
    val maxSlidSideAvail = safeRootW - 2f * horizontalMarginPx - rawCardW - sideGapPx
    val useSideBySide = !isExplicitSingleOrDetailed && maxSlidSideAvail >= minSideMenuPx

    val targetLeftPx: Float
    val uniformFitScale: Float
    val cardPivotX: Float
    val visualCardW: Float
    val visualCardH: Float
    val menuWidthPx: Float
    val menuLeftPx: Float
    val menuPivotX: Float

    if (useSideBySide) {
        val bestStationary = maxOf(stationaryAvailLeft, stationaryAvailRight)
        val cardOnEdgeRail = clampedStartLeftPx <= horizontalMarginPx + edgeSnapSlopPx ||
            (clampedStartLeftPx + rawCardW) >= (safeRootW - horizontalMarginPx - edgeSnapSlopPx)
        val menuOnRight: Boolean
        val chosenAvailPx: Float
        if (bestStationary >= idealSideMenuPx || (bestStationary >= minSideMenuPx && cardOnEdgeRail)) {
            targetLeftPx = clampedStartLeftPx
            menuOnRight = stationaryAvailRight >= stationaryAvailLeft
            chosenAvailPx = bestStationary
        } else {
            val cardCenter = clampedStartLeftPx + rawCardW * 0.5f
            if (cardCenter <= safeRootW * 0.505f) {
                targetLeftPx = horizontalMarginPx
                menuOnRight = true
            } else {
                targetLeftPx = maxTargetLeftPx
                menuOnRight = false
            }
            chosenAvailPx = maxSlidSideAvail
        }

        uniformFitScale = if (rawCardH > safeHeightPx) {
            (safeHeightPx / rawCardH).coerceIn(0.55f, 1f)
        } else {
            1f
        }
        cardPivotX = if (menuOnRight) 0f else 1f
        visualCardW = rawCardW * uniformFitScale
        visualCardH = rawCardH * uniformFitScale
        val visualTargetCardLeftPx = if (menuOnRight) {
            targetLeftPx
        } else {
            targetLeftPx + rawCardW - visualCardW
        }

        val upperSideMenuPx = maxSideMenuPx.coerceAtLeast(minSideMenuPx)
        menuWidthPx = chosenAvailPx.coerceIn(minSideMenuPx, upperSideMenuPx)
        val maxMenuLeftPx = (safeRootW - menuWidthPx - horizontalMarginPx).coerceAtLeast(horizontalMarginPx)
        menuLeftPx = if (menuOnRight) {
            (visualTargetCardLeftPx + visualCardW + sideGapPx).coerceIn(horizontalMarginPx, maxMenuLeftPx)
        } else {
            (visualTargetCardLeftPx - sideGapPx - menuWidthPx).coerceIn(horizontalMarginPx, maxMenuLeftPx)
        }
        menuPivotX = if (menuOnRight) 0f else 1f
    } else {
        val provisionalMenuH = provisionalMenuHeightPx.coerceAtMost(safeHeightPx * 0.52f)
        val maxAllowedCardH = (safeHeightPx - verticalGapPx - provisionalMenuH).coerceAtLeast(minCardReservePx)
        uniformFitScale = if (rawCardH > maxAllowedCardH) {
            (maxAllowedCardH / rawCardH).coerceIn(0.45f, 1f)
        } else {
            1f
        }
        cardPivotX = 0.5f
        targetLeftPx = clampedStartLeftPx
        visualCardW = rawCardW * uniformFitScale
        visualCardH = rawCardH * uniformFitScale
        val visualCardLeftPx = targetLeftPx + (rawCardW - visualCardW) * 0.5f

        val maxAvailW = (safeRootW - 2f * horizontalMarginPx).coerceAtLeast(160f)
        val minStackedMenuW = minSideMenuPx.coerceAtMost(maxAvailW)
        menuWidthPx = visualCardW.coerceIn(minStackedMenuW, maxAvailW)
        val maxMenuLeftPx = (safeRootW - menuWidthPx - horizontalMarginPx).coerceAtLeast(horizontalMarginPx)
        menuLeftPx = visualCardLeftPx.coerceIn(horizontalMarginPx, maxMenuLeftPx)
        menuPivotX = 0.5f
    }

    return PeekHorizontalPlan(
        rawCardWidthPx = rawCardW,
        rawCardHeightPx = rawCardH,
        startLeftPx = startLeftPx,
        targetLeftPx = targetLeftPx,
        uniformFitScale = uniformFitScale,
        cardPivotX = cardPivotX,
        visualCardHeightPx = visualCardH,
        menuWidthPx = menuWidthPx,
        menuLeftPx = menuLeftPx,
        menuPivotX = menuPivotX,
        useSideBySide = useSideBySide
    )
}

internal fun computePeekFrozenGeometry(
    localLeftPx: Float,
    localTopPx: Float,
    localWidthPx: Float,
    localHeightPx: Float,
    hasValidBounds: Boolean,
    rootWidthPx: Float,
    safeTopPx: Float,
    safeBottomPx: Float,
    measuredCardHeightPx: Float,
    measuredMenuHeightPx: Float,
    isDetailedList: Boolean = false,
    horizontalMarginPx: Float = 36f,
    sideGapPx: Float = 30f,
    verticalGapPx: Float = 24f,
    minSideMenuPx: Float = 480f,
    idealSideMenuPx: Float = 600f,
    maxSideMenuPx: Float = 672f,
    edgeSnapSlopPx: Float = 42f,
    menuSlidePx: Float = 30f,
    minCardReservePx: Float = 252f,
    provisionalMenuHeightPx: Float = 780f,
    fallbackCardWidthPx: Float = 504f,
    fallbackCardHeightPx: Float = 705f
): PeekFrozenGeometry {
    val plan = computePeekHorizontalPlan(
        localLeftPx = localLeftPx,
        localWidthPx = localWidthPx,
        localHeightPx = localHeightPx,
        hasValidBounds = hasValidBounds,
        rootWidthPx = rootWidthPx,
        safeTopPx = safeTopPx,
        safeBottomPx = safeBottomPx,
        measuredCardHeightPx = measuredCardHeightPx,
        isDetailedList = isDetailedList,
        horizontalMarginPx = horizontalMarginPx,
        sideGapPx = sideGapPx,
        verticalGapPx = verticalGapPx,
        minSideMenuPx = minSideMenuPx,
        idealSideMenuPx = idealSideMenuPx,
        maxSideMenuPx = maxSideMenuPx,
        edgeSnapSlopPx = edgeSnapSlopPx,
        minCardReservePx = minCardReservePx,
        provisionalMenuHeightPx = provisionalMenuHeightPx,
        fallbackCardWidthPx = fallbackCardWidthPx,
        fallbackCardHeightPx = fallbackCardHeightPx
    )
    val startTopPx = if (hasValidBounds) localTopPx else safeTopPx
    val actualMenuH = measuredMenuHeightPx.coerceAtLeast(1f)
    val targetTopPx: Float
    val startMenuTopPx: Float
    val targetMenuTopPx: Float

    if (plan.useSideBySide) {
        val maxCardTopPx = (safeBottomPx - plan.visualCardHeightPx).coerceAtLeast(safeTopPx)
        targetTopPx = startTopPx.coerceIn(safeTopPx, maxCardTopPx)
        val staticMenuTopPx = targetTopPx.coerceIn(
            safeTopPx,
            (safeBottomPx - actualMenuH).coerceAtLeast(safeTopPx)
        )
        startMenuTopPx = staticMenuTopPx
        targetMenuTopPx = staticMenuTopPx
    } else {
        val totalStageH = plan.visualCardHeightPx + verticalGapPx + actualMenuH
        val maxCardTopPx = (safeBottomPx - totalStageH).coerceAtLeast(safeTopPx)
        targetTopPx = if (hasValidBounds) {
            startTopPx.coerceIn(safeTopPx, maxCardTopPx)
        } else {
            safeTopPx
        }
        startMenuTopPx = startTopPx + plan.visualCardHeightPx + verticalGapPx
        targetMenuTopPx = targetTopPx + plan.visualCardHeightPx + verticalGapPx
    }

    val menuSlideDirX = if (plan.useSideBySide) {
        if (plan.menuPivotX == 0f) -menuSlidePx else menuSlidePx
    } else {
        0f
    }
    val menuSlideDirY = if (plan.useSideBySide) 0f else menuSlidePx

    return PeekFrozenGeometry(
        startLeftPx = plan.startLeftPx,
        startTopPx = startTopPx,
        targetLeftPx = plan.targetLeftPx,
        targetTopPx = targetTopPx,
        rawCardWidthPx = plan.rawCardWidthPx,
        rawCardHeightPx = plan.rawCardHeightPx,
        uniformFitScale = plan.uniformFitScale,
        cardPivotX = plan.cardPivotX,
        menuLeftPx = plan.menuLeftPx,
        startMenuTopPx = startMenuTopPx,
        targetMenuTopPx = targetMenuTopPx,
        menuWidthPx = plan.menuWidthPx,
        menuPivotX = plan.menuPivotX,
        menuSlideDirX = menuSlideDirX,
        menuSlideDirY = menuSlideDirY,
        useSideBySide = plan.useSideBySide
    )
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
    var openSessionKey by remember { mutableLongStateOf(0L) }
    val reduceMotion = LocalReduceMotion.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val containerSize = LocalWindowInfo.current.containerSize
    val latestOnDismiss by rememberUpdatedState(onDismiss)
    val blurProgressLambda = remember(enterProgress) {
        { clampUnitAlpha(enterProgress.value) }
    }

    fun snapClosedAtomically() {
        Snapshot.withMutableSnapshot {
            fsm.snapClosed()
            openSessionKey += 1L
            backdropState.peekingTarget = null
            backdropState.isOverlayMounted = false
            backdropState.isRecordingFrozen = false
            if (backdropState.blurProgressProvider === blurProgressLambda) {
                backdropState.blurProgressProvider = null
            }
        }
    }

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
                Snapshot.withMutableSnapshot {
                    fsm.open(target)
                    backdropState.isOverlayMounted = true
                    backdropState.isRecordingFrozen = false
                    backdropState.peekingTarget = target
                    backdropState.blurProgressProvider = blurProgressLambda
                }
            }
        } else if (fsm.isMounted) {
            Snapshot.withMutableSnapshot {
                fsm.requestClose()
                backdropState.isRecordingFrozen = true
            }
        } else if (backdropState.blurProgressProvider === blurProgressLambda) {
            Snapshot.withMutableSnapshot {
                backdropState.peekingTarget = null
                backdropState.isOverlayMounted = false
                backdropState.isRecordingFrozen = false
                backdropState.blurProgressProvider = null
            }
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
                Snapshot.withMutableSnapshot {
                    if (fsm.markClosed(gen)) {
                        openSessionKey += 1L
                        backdropState.peekingTarget = null
                        backdropState.isOverlayMounted = false
                        backdropState.isRecordingFrozen = false
                        if (backdropState.blurProgressProvider === blurProgressLambda) {
                            backdropState.blurProgressProvider = null
                        }
                    }
                }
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

    val activeTarget = fsm.rendered ?: target
    val shouldRender = fsm.isMounted || target != null

    SideEffect {
        if (shouldRender && activeTarget != null) {
            if (!backdropState.isOverlayMounted) {
                backdropState.isOverlayMounted = true
            }
            if (backdropState.peekingTarget !== activeTarget) {
                backdropState.peekingTarget = activeTarget
            }
            if (backdropState.blurProgressProvider !== blurProgressLambda) {
                backdropState.blurProgressProvider = blurProgressLambda
            }
        }
    }
    DisposableEffect(backdropState) {
        onDispose {
            Snapshot.withMutableSnapshot {
                backdropState.peekingTarget = null
                backdropState.isOverlayMounted = false
                backdropState.isRecordingFrozen = false
                if (backdropState.blurProgressProvider === blurProgressLambda) {
                    backdropState.blurProgressProvider = null
                }
            }
        }
    }

    LaunchedEffect(isSessionLocked) {
        if (isSessionLocked && (fsm.isMounted || target != null)) {
            snapClosedAtomically()
            onDismiss()
            enterProgress.snapTo(0f)
        }
    }

    if (!shouldRender || activeTarget == null) return
    val isExiting = fsm.phase == OverlayPhase.EXITING

    BackHandler(enabled = fsm.isInteractive || target != null) {
        onDismiss()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        snapClosedAtomically()
        onDismiss()
    }
    val initialConfigKey = remember(activeTarget.gallery.id, activeTarget.localPath, openSessionKey) {
        configuration.orientation to containerSize.width
    }
    val currentConfigKey = configuration.orientation to containerSize.width
    LaunchedEffect(currentConfigKey) {
        if (currentConfigKey != initialConfigKey) {
            snapClosedAtomically()
            onDismiss()
            enterProgress.snapTo(0f)
        }
    }

    var interactionsArmed by remember(activeTarget.gallery.id, activeTarget.localPath, openSessionKey) {
        mutableStateOf(false)
    }
    LaunchedEffect(activeTarget.gallery.id, activeTarget.localPath, openSessionKey) {
        delay(170L)
        interactionsArmed = true
    }

    var localFavoritedState by remember(activeTarget.gallery.id, activeTarget.localPath, openSessionKey) {
        mutableStateOf(activeTarget.isFavorite)
    }
    var favToggleInFlight by remember(activeTarget.gallery.id, activeTarget.localPath, openSessionKey) {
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
    val liftedCoverRectRef = remember(activeTarget.gallery.id, activeTarget.localPath, openSessionKey) {
        arrayOf(Rect.Zero)
    }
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
    val estimatedCapsuleHeightPx = with(density) { 50.dp.toPx() }
    val minSideGroupHeightPx = with(density) { 96.dp.toPx() }
    val minStackedGroupHeightPx = with(density) { 104.dp.toPx() }
    val minCardReservePx = with(density) { 84.dp.toPx() }
    val provisionalMenuHeightPx = with(density) { 260.dp.toPx() }
    val fallbackCardWidthPx = with(density) { 168.dp.toPx() }
    val fallbackCardHeightPx = with(density) { 235.dp.toPx() }
    val defaultMenuHeightPx = with(density) { 220.dp.toPx() }
    val frozenHolder = remember(activeTarget.gallery.id, activeTarget.localPath, openSessionKey) {
        arrayOfNulls<PeekFrozenGeometry>(1)
    }
    val frozenMaxGroupHeightRef = remember(activeTarget.gallery.id, activeTarget.localPath, openSessionKey) {
        floatArrayOf(0f)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds()
            .pointerInput(activeTarget.gallery.id, activeTarget.localPath, openSessionKey) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val startPos = down.position
                    val slop = viewConfiguration.touchSlop
                    var dragLocked = false
                    while (true) {
                        val event = awaitPointerEvent()
                        event.changes.forEach { change ->
                            if (!change.isConsumed) {
                                if (!dragLocked) {
                                    val dx = abs(change.position.x - startPos.x)
                                    val dy = abs(change.position.y - startPos.y)
                                    if (dx > slop || dy > slop) {
                                        dragLocked = true
                                    }
                                }
                                if (dragLocked) {
                                    change.consume()
                                }
                            }
                        }
                        if (event.changes.none { it.pressed }) {
                            break
                        }
                    }
                }
            }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    drawRect(Color.Black.copy(alpha = 0.35f * clampUnitAlpha(enterProgress.value)))
                }
                .pointerInput(activeTarget.gallery.id, activeTarget.localPath, fsm.generation) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        val startPos = down.position
                        val slop = viewConfiguration.touchSlop
                        var moved = false
                        while (true) {
                            val event = awaitPointerEvent()
                            event.changes.forEach { change ->
                                if (!moved && (change.position - startPos).getDistance() > slop) {
                                    moved = true
                                }
                                change.consume()
                            }
                            if (event.changes.none { it.pressed }) {
                                break
                            }
                        }
                        if (!moved && interactionsArmed && fsm.isInteractive) {
                            latestOnDismiss()
                        }
                    }
                }
        )
        SubcomposeLayout(modifier = Modifier.fillMaxSize()) { constraints ->
            val rootWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
            val rootHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
            val safeBottomPx = (rootHeightPx - (bottomSafeInset + 10.dp).toPx())
                .coerceAtLeast(safeTopPx + 160.dp.toPx())
            val safeHeightPx = (safeBottomPx - safeTopPx)
                .coerceAtLeast(160.dp.toPx())

            val existingFrozen = frozenHolder[0]
            val liveStageOrigin = backdropState.resolveStageOriginInRoot()
            val localBounds = activeTarget.anchorBoundsInRoot.translate(
                -liveStageOrigin.x,
                -liveStageOrigin.y
            )
            val hasValidBounds = localBounds.width > 20f && localBounds.height > 20f

            val rawCardW = existingFrozen?.rawCardWidthPx ?: if (hasValidBounds) {
                localBounds.width.coerceAtLeast(1f)
            } else {
                fallbackCardWidthPx
            }
            val rawCardH = existingFrozen?.rawCardHeightPx ?: if (hasValidBounds) {
                localBounds.height.coerceAtLeast(1f)
            } else {
                fallbackCardHeightPx
            }

            val cardPlaceable = if (hasValidBounds) {
                subcompose("lifted_card") {
                    Box(
                        modifier = Modifier
                            .width(rawCardW.toDp())
                            .graphicsLayer {
                                val geom = frozenHolder[0] ?: return@graphicsLayer
                                val tx = evaluatePeekCardTransform(
                                    geom = geom,
                                    progress = enterProgress.value,
                                    maxShadowElevationPx = cardShadowMaxPx,
                                    reduceMotion = reduceMotion
                                )
                                translationX = tx.translationX
                                translationY = tx.translationY
                                scaleX = tx.scale
                                scaleY = tx.scale
                                shadowElevation = tx.shadowElevationPx
                                shape = RoundedCornerShape(14.dp)
                                clip = false
                                transformOrigin = TransformOrigin(geom.cardPivotX, 0f)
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
                            isDownloaded = activeTarget.showDownloadedBadgeOnCard,
                            localCoverPath = activeTarget.localCoverPath,
                            resumePage = activeTarget.resumePage,
                            onResumeClick = if (activeTarget.resumePage > 1 ||
                                activeTarget.displayMode == LibraryDisplayMode.DETAILED_LIST
                            ) {
                                {
                                    if (canAct()) {
                                        onDismiss()
                                        onReadNow(
                                            activeTarget.gallery.id.coerceAtLeast(0),
                                            activeTarget.resumePage.coerceAtLeast(1),
                                            resolvedLocalPath
                                        )
                                    }
                                }
                            } else {
                                null
                            },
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
                        maxHeight = maxOf(constraints.maxHeight, rawCardH.roundToInt().coerceAtLeast(1))
                    )
                )
            } else {
                null
            }

            val actualCardH = existingFrozen?.rawCardHeightPx
                ?: cardPlaceable?.height?.toFloat()?.takeIf { it > 0f }
                ?: rawCardH

            val plan = if (existingFrozen == null) {
                computePeekHorizontalPlan(
                    localLeftPx = localBounds.left,
                    localWidthPx = localBounds.width,
                    localHeightPx = localBounds.height,
                    hasValidBounds = hasValidBounds,
                    rootWidthPx = rootWidthPx,
                    safeTopPx = safeTopPx,
                    safeBottomPx = safeBottomPx,
                    measuredCardHeightPx = actualCardH,
                    isDetailedList = activeTarget.displayMode == LibraryDisplayMode.DETAILED_LIST,
                    horizontalMarginPx = horizontalMarginPx,
                    sideGapPx = sideGapPx,
                    verticalGapPx = verticalGapPx,
                    minSideMenuPx = minSideMenuPx,
                    idealSideMenuPx = idealSideMenuPx,
                    maxSideMenuPx = maxSideMenuPx,
                    edgeSnapSlopPx = edgeSnapSlopPx,
                    minCardReservePx = minCardReservePx,
                    provisionalMenuHeightPx = provisionalMenuHeightPx,
                    fallbackCardWidthPx = fallbackCardWidthPx,
                    fallbackCardHeightPx = fallbackCardHeightPx
                )
            } else {
                null
            }

            val menuWidthPx = existingFrozen?.menuWidthPx ?: plan!!.menuWidthPx
            val maxGroupHeightPx = if (existingFrozen != null) {
                frozenMaxGroupHeightRef[0].takeIf { it > 0f } ?: minSideGroupHeightPx
            } else if (plan!!.useSideBySide) {
                (safeHeightPx - estimatedCapsuleHeightPx - gapCapsuleToGroupPx)
                    .coerceAtLeast(minSideGroupHeightPx)
            } else {
                (safeHeightPx - plan.visualCardHeightPx - verticalGapPx - estimatedCapsuleHeightPx - gapCapsuleToGroupPx)
                    .coerceAtLeast(minStackedGroupHeightPx)
            }

            val menuWidthDp = menuWidthPx.toDp()
            val maxGroupHeightDp = maxGroupHeightPx.toDp()
            val isCompactMenu = menuWidthDp < 185.dp

            val menuPlaceable = subcompose("context_menu") {
                Column(
                    modifier = Modifier
                        .width(menuWidthDp)
                        .graphicsLayer {
                            val geom = frozenHolder[0] ?: return@graphicsLayer
                            val rawP = enterProgress.value
                            val clamped = clampUnitAlpha(rawP)
                            val menuProgress = evaluatePeekExitMenuProgress(
                                progress = rawP,
                                isExiting = isExiting,
                                reduceMotion = reduceMotion
                            )
                            val capsuleScale = 0.90f + 0.10f * menuProgress
                            val baseTop = geom.startMenuTopPx +
                                (geom.targetMenuTopPx - geom.startMenuTopPx) * clamped
                            val slideFactor = if (isExiting) (1f - menuProgress) else (1f - clamped)
                            translationX = geom.menuLeftPx + slideFactor * geom.menuSlideDirX
                            translationY = baseTop + slideFactor * geom.menuSlideDirY
                            scaleX = capsuleScale
                            scaleY = capsuleScale
                            alpha = if (isExiting) {
                                menuProgress
                            } else {
                                (menuProgress * 1.4f).coerceIn(0f, 1f)
                            }
                            transformOrigin = TransformOrigin(
                                pivotFractionX = geom.menuPivotX,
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
                    maxHeight = maxOf(
                        constraints.maxHeight,
                        (maxGroupHeightPx + estimatedCapsuleHeightPx + gapCapsuleToGroupPx + 16.dp.toPx()).roundToInt()
                    )
                )
            )

            if (existingFrozen == null) {
                val actualMenuH = menuPlaceable?.height?.toFloat()?.takeIf { it > 0f } ?: defaultMenuHeightPx
                frozenHolder[0] = computePeekFrozenGeometry(
                    localLeftPx = localBounds.left,
                    localTopPx = localBounds.top,
                    localWidthPx = localBounds.width,
                    localHeightPx = localBounds.height,
                    hasValidBounds = hasValidBounds,
                    rootWidthPx = rootWidthPx,
                    safeTopPx = safeTopPx,
                    safeBottomPx = safeBottomPx,
                    measuredCardHeightPx = actualCardH,
                    measuredMenuHeightPx = actualMenuH,
                    isDetailedList = activeTarget.displayMode == LibraryDisplayMode.DETAILED_LIST,
                    horizontalMarginPx = horizontalMarginPx,
                    sideGapPx = sideGapPx,
                    verticalGapPx = verticalGapPx,
                    minSideMenuPx = minSideMenuPx,
                    idealSideMenuPx = idealSideMenuPx,
                    maxSideMenuPx = maxSideMenuPx,
                    edgeSnapSlopPx = edgeSnapSlopPx,
                    menuSlidePx = menuSlidePx,
                    minCardReservePx = minCardReservePx,
                    provisionalMenuHeightPx = provisionalMenuHeightPx,
                    fallbackCardWidthPx = fallbackCardWidthPx,
                    fallbackCardHeightPx = fallbackCardHeightPx
                )
                frozenMaxGroupHeightRef[0] = maxGroupHeightPx
            }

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
    val blurProgressLambda = remember(scrimAnim) {
        { clampUnitAlpha(scrimAnim.value) }
    }

    fun snapQuickMenuClosedAtomically() {
        Snapshot.withMutableSnapshot {
            fsm.snapClosed()
            if (backdropState.blurProgressProvider === blurProgressLambda) {
                backdropState.isOverlayMounted = false
                backdropState.isRecordingFrozen = false
                backdropState.blurProgressProvider = null
            }
        }
    }

    LaunchedEffect(visible) {
        if (visible) {
            if (!fsm.isInteractive) {
                pendingAction = null
                if (fsm.phase == OverlayPhase.CLOSED) {
                    scrimAnim.snapTo(0f)
                }
                Snapshot.withMutableSnapshot {
                    fsm.open(Unit)
                    backdropState.isOverlayMounted = true
                    backdropState.isRecordingFrozen = false
                    backdropState.blurProgressProvider = blurProgressLambda
                }
            }
        } else if (fsm.isMounted) {
            Snapshot.withMutableSnapshot {
                fsm.requestClose()
                backdropState.isRecordingFrozen = true
            }
        } else if (backdropState.blurProgressProvider === blurProgressLambda) {
            Snapshot.withMutableSnapshot {
                backdropState.isOverlayMounted = false
                backdropState.isRecordingFrozen = false
                backdropState.blurProgressProvider = null
            }
        }
    }

    LaunchedEffect(isSessionLocked) {
        if (isSessionLocked && fsm.isMounted) {
            pendingAction = null
            snapQuickMenuClosedAtomically()
            onDismiss()
            scrimAnim.snapTo(0f)
        }
    }

    SideEffect {
        if (fsm.isMounted) {
            if (!backdropState.isOverlayMounted) {
                backdropState.isOverlayMounted = true
            }
            if (backdropState.blurProgressProvider !== blurProgressLambda && backdropState.peekingTarget == null) {
                backdropState.blurProgressProvider = blurProgressLambda
            }
        }
    }
    DisposableEffect(backdropState) {
        onDispose {
            Snapshot.withMutableSnapshot {
                if (backdropState.blurProgressProvider === blurProgressLambda) {
                    backdropState.isOverlayMounted = false
                    backdropState.isRecordingFrozen = false
                    backdropState.blurProgressProvider = null
                }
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
        Snapshot.withMutableSnapshot {
            fsm.requestClose()
            backdropState.isRecordingFrozen = true
        }
    }

    BackHandler(enabled = fsm.isInteractive) {
        requestAnimatedDismiss()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        pendingAction = null
        snapQuickMenuClosedAtomically()
        onDismiss()
    }
    val initialConfigKey = remember(fsm.generation) {
        configuration.orientation to containerSize
    }
    val currentConfigKey = configuration.orientation to containerSize
    LaunchedEffect(currentConfigKey) {
        if (currentConfigKey != initialConfigKey) {
            pendingAction = null
            snapQuickMenuClosedAtomically()
            onDismiss()
            scrimAnim.snapTo(0f)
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
            .clipToBounds()
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    drawRect(Color.Black.copy(alpha = 0.35f * scrimAnim.value.coerceIn(0f, 1f)))
                }
                .pointerInput(fsm.generation) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        val startPos = down.position
                        val slop = viewConfiguration.touchSlop
                        var moved = false
                        while (true) {
                            val event = awaitPointerEvent()
                            event.changes.forEach { change ->
                                if (!moved && (change.position - startPos).getDistance() > slop) {
                                    moved = true
                                }
                                change.consume()
                            }
                            if (event.changes.none { it.pressed }) {
                                break
                            }
                        }
                        if (!moved && interactionsArmed && fsm.isInteractive) {
                            requestAnimatedDismiss()
                        }
                    }
                }
        )
        val rootW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val rootH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val defaultFabSizePx = with(density) { FloatingControlHeight.toPx() }
        val edgeMarginPx = with(density) { 12.dp.toPx() }
        val safeTopPx = with(density) { 8.dp.toPx() }
        val safeBottomPx = (rootH - with(density) { (bottomSafeInset + 10.dp).toPx() })
            .coerceAtLeast(safeTopPx + defaultFabSizePx)

        val liveStageOrigin = backdropState.resolveStageOriginInRoot()
        val localFab = fabBoundsInRoot.translate(
            -liveStageOrigin.x,
            -liveStageOrigin.y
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
                Snapshot.withMutableSnapshot {
                    if (fsm.markClosed(fsm.generation)) {
                        if (backdropState.blurProgressProvider === blurProgressLambda) {
                            backdropState.isOverlayMounted = false
                            backdropState.isRecordingFrozen = false
                            backdropState.blurProgressProvider = null
                        }
                    }
                }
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
