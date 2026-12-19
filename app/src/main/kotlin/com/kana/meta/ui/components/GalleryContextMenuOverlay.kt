package com.kana.meta.ui.components

import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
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
import androidx.compose.foundation.layout.offset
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
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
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
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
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
import androidx.compose.ui.unit.IntOffset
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
    if (!active) return positioned
    val softened = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        positioned
            .clipToBounds()
            .blur(blurRadius, BlurredEdgeTreatment.Rectangle)
    } else {
        positioned.clipToBounds()
    }
    return softened.then(BackdropRecordElement(backdropState, canvasColor))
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

@Immutable
data class QuickFabExtraAction(
    val label: String,
    @param:DrawableRes val iconRes: Int,
    val onClick: () -> Unit
)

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
        ModalBottomSheet(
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

    if (target == null) return
    val reduceMotion = LocalReduceMotion.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val containerSize = LocalWindowInfo.current.containerSize

    BackHandler {
        onDismiss()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        onDismiss()
    }
    LaunchedEffect(isSessionLocked) {
        if (isSessionLocked) onDismiss()
    }
    val initialConfigKey = remember(target.gallery.id, target.localPath) {
        configuration.orientation to containerSize.width
    }
    val currentConfigKey = configuration.orientation to containerSize.width
    LaunchedEffect(currentConfigKey) {
        if (currentConfigKey != initialConfigKey) {
            onDismiss()
        }
    }

    var interactionsArmed by remember(target.gallery.id, target.localPath) { mutableStateOf(false) }
    LaunchedEffect(target.gallery.id, target.localPath) {
        delay(170L)
        interactionsArmed = true
    }

    var localFavoritedState by remember(target.gallery.id, target.localPath) {
        mutableStateOf(target.isFavorite)
    }
    var favToggleInFlight by remember(target.gallery.id, target.localPath) {
        mutableStateOf(false)
    }
    LaunchedEffect(target.gallery.id, target.localPath, target.isFavorite) {
        if (!favToggleInFlight) {
            localFavoritedState = target.isFavorite
        }
    }
    LaunchedEffect(favToggleInFlight, localFavoritedState, reduceMotion) {
        if (favToggleInFlight && localFavoritedState && !reduceMotion) {
            delay(520L)
            onDismiss()
        }
    }

    val resolvedLocalPath = remember(target, container) {
        target.localPath?.takeIf { it.isNotBlank() }
            ?: (if (target.gallery.id > 0) container.localLibraryIndex.getRecord(target.gallery.id)?.directory?.absolutePath else null)
            ?: target.gallery.localFolderPath
    }
    val resolvedExportItem = remember(target, container, resolvedLocalPath) {
        target.localItemForExport
            ?: (if (target.gallery.id > 0) container.localLibraryIndex.getRecord(target.gallery.id)?.localGalleryItem else null)
            ?: resolvedLocalPath?.let { path ->
                container.localLibraryIndex.items.value.firstOrNull { it.folderPath == path }
            }
    }
    val primaryCreatorTag = remember(target.gallery.tags) {
        val cand = target.gallery.tags.forType(TagType.ARTIST).firstOrNull()
            ?: target.gallery.tags.forType(TagType.GROUP).firstOrNull()
        cand?.takeIf { it.name.isNotBlank() && !it.name.equals("Jane Doe", ignoreCase = true) }
    }
    val hasDestructiveRow = !target.destructiveLabel.isNullOrBlank() &&
        (target.onDestructiveAction != null || target.onDestructiveActionWithCoverRect != null)
    val liftedCoverRectRef = remember(target.gallery.id, target.localPath) { arrayOf(Rect.Zero) }
    val isMaskedForArc = target.isArcMasked ?: (target.isAvoided && !target.avoidedRevealed)
    val effectiveArcCoverModel = target.localCoverPath?.takeIf { it.isNotBlank() } ?: target.gallery.thumbnailUrl
    fun resolveLiftedCoverRectInRoot(): Rect {
        val measured = liftedCoverRectRef[0]
        return if (measured.width > 1f && measured.height > 1f) {
            measured
        } else {
            target.anchorBoundsInRoot
        }
    }
    val estimatedActionRows = remember(target, onFindSimilar, primaryCreatorTag, onSearchArtist, resolvedExportItem, hasDestructiveRow) {
        var count = 1
        if (target.gallery.id > 0 && onFindSimilar != null) count++
        if (primaryCreatorTag != null && onSearchArtist != null) count++
        if (resolvedExportItem != null) count++
        if (target.onChangeStatus != null) count++
        if (target.canSelectMultiple && target.onSelectMultiple != null) count++
        if (hasDestructiveRow) count++
        count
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

    var measuredCardHeightPx by remember(target.gallery.id, target.localPath) {
        mutableIntStateOf(0)
    }
    var measuredCapsuleHeightPx by remember(target.gallery.id, target.localPath) {
        mutableIntStateOf(with(density) { 48.dp.roundToPx() })
    }
    var measuredMenuColumnHeightPx by remember(target.gallery.id, target.localPath) {
        mutableIntStateOf(0)
    }

    val localBoundsPreview = target.anchorBoundsInRoot.translate(
        -backdropState.stageOriginInRoot.x,
        -backdropState.stageOriginInRoot.y
    )
    val hasValidBoundsPreview = localBoundsPreview.width > 20f && localBoundsPreview.height > 20f
    val layoutMeasured = (!hasValidBoundsPreview || measuredCardHeightPx > 0) && measuredMenuColumnHeightPx > 0

    val enterProgress = remember(target.gallery.id, target.localPath) { Animatable(0f) }
    LaunchedEffect(target.gallery.id, target.localPath, reduceMotion, layoutMeasured) {
        if (!layoutMeasured) return@LaunchedEffect
        if (reduceMotion) {
            enterProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 110)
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
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .drawBehind {
                drawRect(Color.Black.copy(alpha = 0.35f * enterProgress.value.coerceIn(0f, 1f)))
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { if (interactionsArmed) onDismiss() }
            )
    ) {
        val rootWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val rootHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val safeBottomPx = (rootHeightPx - with(density) { (bottomSafeInset + 10.dp).toPx() })
            .coerceAtLeast(safeTopPx + with(density) { 160.dp.toPx() })
        val safeHeightPx = (safeBottomPx - safeTopPx)
            .coerceAtLeast(with(density) { 160.dp.toPx() })

        val localBounds = target.anchorBoundsInRoot.translate(
            -backdropState.stageOriginInRoot.x,
            -backdropState.stageOriginInRoot.y
        )
        val hasValidBounds = localBounds.width > 20f && localBounds.height > 20f

        val rawCardW = if (hasValidBounds) {
            localBounds.width.coerceIn(
                with(density) { 96.dp.toPx() },
                (rootWidthPx - 2f * horizontalMarginPx).coerceAtLeast(120f)
            )
        } else {
            with(density) { 168.dp.toPx() }
        }
        val rawCardH = if (hasValidBounds) {
            localBounds.height.coerceAtLeast(with(density) { 64.dp.toPx() })
        } else {
            with(density) { 235.dp.toPx() }
        }
        val actualCardH = if (measuredCardHeightPx > 0) measuredCardHeightPx.toFloat() else rawCardH

        val estimatedColH = with(density) { (48 + 6 + estimatedActionRows * 42 + 8).dp.toPx() }
        val effectiveCapsuleHeightPx = measuredCapsuleHeightPx.toFloat().coerceAtLeast(with(density) { 44.dp.toPx() })
        val effColH = if (measuredMenuColumnHeightPx > 0) measuredMenuColumnHeightPx.toFloat() else estimatedColH

        val startCardLeftPx = if (hasValidBounds) {
            localBounds.left.coerceIn(
                horizontalMarginPx,
                (rootWidthPx - rawCardW - horizontalMarginPx).coerceAtLeast(horizontalMarginPx)
            )
        } else {
            (rootWidthPx - rawCardW) * 0.5f
        }

        val isExplicitSingleOrDetailed = target.displayMode == LibraryDisplayMode.DETAILED_LIST ||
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
        val startMenuTopPx: Float
        val targetMenuTopPx: Float
        val startCardTopPx: Float
        val targetCardTopPx: Float
        val menuPivotX: Float
        val maxGroupHeightPx: Float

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

            val rawStartTop = if (hasValidBounds) {
                localBounds.top.coerceIn(safeTopPx, (safeBottomPx - visualCardH).coerceAtLeast(safeTopPx))
            } else {
                safeTopPx
            }
            startCardTopPx = rawStartTop
            targetCardTopPx = rawStartTop.coerceIn(safeTopPx, (safeBottomPx - visualCardH).coerceAtLeast(safeTopPx))
            val staticMenuTopPx = targetCardTopPx.coerceIn(safeTopPx, (safeBottomPx - effColH).coerceAtLeast(safeTopPx))
            startMenuTopPx = staticMenuTopPx
            targetMenuTopPx = staticMenuTopPx
            maxGroupHeightPx = (safeHeightPx - effectiveCapsuleHeightPx - gapCapsuleToGroupPx)
                .coerceAtLeast(with(density) { 96.dp.toPx() })
        } else {
            val minCardReservePx = with(density) { 84.dp.toPx() }
            val maxAllowedCardH = (safeHeightPx - verticalGapPx - effColH).coerceAtLeast(minCardReservePx)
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

            val totalStageH = visualCardH + verticalGapPx + effColH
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
            maxGroupHeightPx = (safeHeightPx - visualCardH - verticalGapPx - effectiveCapsuleHeightPx - gapCapsuleToGroupPx)
                .coerceAtLeast(with(density) { 104.dp.toPx() })
        }

        val menuWidthDp = with(density) { menuWidthPx.toDp() }
        val maxGroupHeightDp = with(density) { maxGroupHeightPx.toDp() }
        val isCompactMenu = menuWidthDp < 185.dp

        if (hasValidBounds) {
            Box(
                modifier = Modifier
                    .offset {
                        val p = enterProgress.value.coerceIn(0f, 1f)
                        val leftPx = startCardLeftPx + (targetCardLeftPx - startCardLeftPx) * p
                        val topPx = startCardTopPx + (targetCardTopPx - startCardTopPx) * p
                        IntOffset(leftPx.roundToInt(), topPx.roundToInt())
                    }
                    .width(with(density) { rawCardW.toDp() })
                    .onSizeChanged { measuredCardHeightPx = it.height }
                    .graphicsLayer {
                        val rawP = enterProgress.value
                        val clamped = rawP.coerceIn(0f, 1f)
                        val popProgress = if (reduceMotion) clamped else rawP.coerceIn(0f, 1.03f)
                        val popFactor = 0.97f + 0.03f * popProgress
                        val currentCardScale = (1f + (uniformFitScale - 1f) * clamped) * popFactor
                        alpha = if (layoutMeasured) 1f else 0f
                        scaleX = currentCardScale
                        scaleY = currentCardScale
                        transformOrigin = TransformOrigin(cardPivotX, 0f)
                    }
                    .shadow(16.dp, RoundedCornerShape(14.dp), clip = false)
            ) {
                FluentGalleryCard(
                    gallery = target.gallery,
                    onClick = {
                        if (!interactionsArmed) return@FluentGalleryCard
                        onDismiss()
                        onOpenDetail(target.gallery)
                    },
                    coverModifier = Modifier.onGloballyPositioned { coords ->
                        if (coords.isAttached) {
                            val pos = coords.positionInRoot()
                            liftedCoverRectRef[0] = Rect(
                                left = pos.x,
                                top = pos.y,
                                right = pos.x + coords.size.width.toFloat(),
                                bottom = pos.y + coords.size.height.toFloat()
                            )
                        }
                    },
                    enableSharedCover = false,
                    showTitles = target.showTitles,
                    isAvoided = target.isAvoided,
                    avoidedRevealed = target.avoidedRevealed,
                    isDownloaded = target.isDownloaded,
                    localCoverPath = target.localCoverPath,
                    resumePage = target.resumePage,
                    displayMode = target.displayMode,
                    subtitleMeta = target.subtitleMeta,
                    relationBadge = target.relationBadge,
                    isPeekClone = true
                )
            }
        }

        val menuSlidePx = with(density) { 10.dp.toPx() }
        val menuSlideDirX = if (useSideBySide) {
            if (menuPivotX == 0f) -menuSlidePx else menuSlidePx
        } else {
            0f
        }
        val menuSlideDirY = if (useSideBySide) 0f else menuSlidePx

        Column(
            modifier = Modifier
                .offset {
                    val p = enterProgress.value.coerceIn(0f, 1f)
                    val topPx = startMenuTopPx + (targetMenuTopPx - startMenuTopPx) * p
                    IntOffset(menuLeftPx.roundToInt(), topPx.roundToInt())
                }
                .width(menuWidthDp)
                .onSizeChanged { measuredMenuColumnHeightPx = it.height }
                .graphicsLayer {
                    val rawP = enterProgress.value
                    val clamped = rawP.coerceIn(0f, 1f)
                    val menuProgress = if (reduceMotion) clamped else rawP.coerceIn(0f, 1.04f)
                    val capsuleScale = 0.92f + 0.08f * menuProgress
                    scaleX = capsuleScale
                    scaleY = capsuleScale
                    translationX = (1f - clamped) * menuSlideDirX
                    translationY = (1f - clamped) * menuSlideDirY
                    alpha = if (layoutMeasured) (menuProgress * 1.4f).coerceIn(0f, 1f) else 0f
                    transformOrigin = TransformOrigin(
                        pivotFractionX = menuPivotX,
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
                    .onSizeChanged { measuredCapsuleHeightPx = it.height }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
            ) {
                val hasResume = target.resumePage > 1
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
                            if (!interactionsArmed) return@CapsuleQuickActionSlot
                            onDismiss()
                            onReadNow(
                                target.gallery.id.coerceAtLeast(0),
                                target.resumePage.coerceAtLeast(1),
                                resolvedLocalPath
                            )
                        },
                        modifier = Modifier.weight(readWeight),
                        compact = isCompactMenu
                    )
                    if (target.isDownloaded) {
                        CapsuleQuickActionSlot(
                            iconRes = R.drawable.ic_check_circle,
                            label = "Saved",
                            tint = fluent.success,
                            containerColor = Color.Transparent,
                            onClick = {
                                if (!interactionsArmed) return@CapsuleQuickActionSlot
                                onDismiss()
                                onOpenDetail(target.gallery)
                            },
                            modifier = Modifier.weight(sideWeight),
                            compact = isCompactMenu
                        )
                    } else if (target.gallery.id > 0) {
                        CapsuleQuickActionSlot(
                            iconRes = R.drawable.ic_meta_download,
                            label = "Save",
                            tint = fluent.textPrimary,
                            containerColor = Color.Transparent,
                            onClick = {
                                if (!interactionsArmed) return@CapsuleQuickActionSlot
                                onDismiss()
                                container.downloadRepository.enqueueById(target.gallery.id)
                                container.statusFeedback.show("Queued #${target.gallery.id} for download")
                            },
                            modifier = Modifier.weight(sideWeight),
                            compact = isCompactMenu
                        )
                    }
                    if (target.gallery.id > 0) {
                        FavCapsuleQuickActionSlot(
                            isFavorited = localFavoritedState,
                            label = favLabel,
                            activeTint = fluent.danger,
                            inactiveTint = fluent.textPrimary,
                            onClick = {
                                if (!interactionsArmed || favToggleInFlight) return@FavCapsuleQuickActionSlot
                                val gId = target.gallery.id
                                val nextFav = !localFavoritedState
                                val confirmUnfavorite = target.onConfirmUnfavorite
                                if (!nextFav && confirmUnfavorite != null) {
                                    val resolvedCoverRect = resolveLiftedCoverRectInRoot()
                                    onDismiss()
                                    confirmUnfavorite(target.gallery, resolvedCoverRect)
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
                    if (target.gallery.id > 0 && onFindSimilar != null) {
                        ContextMenuActionRow(
                            iconRes = R.drawable.ic_search,
                            label = "Find Similar",
                            compact = isCompactMenu,
                            onClick = {
                                if (!interactionsArmed) return@ContextMenuActionRow
                                onDismiss()
                                onFindSimilar(target.gallery.id, target.gallery.title)
                            }
                        )
                    }

                    if (primaryCreatorTag != null && onSearchArtist != null) {
                        ContextMenuActionRow(
                            iconRes = R.drawable.ic_person,
                            label = "More by ${primaryCreatorTag.name}",
                            compact = isCompactMenu,
                            onClick = {
                                if (!interactionsArmed) return@ContextMenuActionRow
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
                                if (!interactionsArmed) return@ContextMenuActionRow
                                onDismiss()
                                exportPickerItem = resolvedExportItem
                            }
                        )
                    }

                    if (target.onChangeStatus != null) {
                        ContextMenuActionRow(
                            iconRes = R.drawable.ic_meta_status_shelf,
                            label = "Change Status",
                            compact = isCompactMenu,
                            onClick = {
                                if (!interactionsArmed) return@ContextMenuActionRow
                                onDismiss()
                                target.onChangeStatus.invoke()
                            }
                        )
                    }

                    if (target.gallery.id > 0) {
                        ContextMenuActionRow(
                            iconRes = R.drawable.ic_hashtag,
                            label = "Copy #${target.gallery.id}",
                            compact = isCompactMenu,
                            onClick = {
                                if (!interactionsArmed) return@ContextMenuActionRow
                                onDismiss()
                                ClipboardFeedbackHelper.copyWithFeedback(
                                    context = context,
                                    haptic = haptic,
                                    statusFeedback = container.statusFeedback,
                                    label = "Gallery ID",
                                    rawValue = target.gallery.id.toString(),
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
                                if (!interactionsArmed) return@ContextMenuActionRow
                                onDismiss()
                                ClipboardFeedbackHelper.copyWithFeedback(
                                    context = context,
                                    haptic = haptic,
                                    statusFeedback = container.statusFeedback,
                                    label = "Title",
                                    rawValue = target.gallery.title,
                                    stripCountSuffix = false
                                )
                            }
                        )
                    }

                    if (target.canSelectMultiple && target.onSelectMultiple != null) {
                        ContextMenuActionRow(
                            iconRes = R.drawable.ic_select_all,
                            label = "Select Multiple",
                            compact = isCompactMenu,
                            onClick = {
                                if (!interactionsArmed) return@ContextMenuActionRow
                                onDismiss()
                                target.onSelectMultiple.invoke()
                            }
                        )
                    }

                    if (hasDestructiveRow) {
                        HorizontalDivider(
                            color = fluent.border.copy(alpha = 0.55f),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp)
                        )
                        ContextMenuActionRow(
                            iconRes = target.destructiveIconRes,
                            label = target.destructiveLabel.orEmpty(),
                            tint = fluent.danger,
                            compact = isCompactMenu,
                            onClick = {
                                if (!interactionsArmed) return@ContextMenuActionRow
                                val snapCoverRect = resolveLiftedCoverRectInRoot()
                                val arcKind = target.destructiveArcKind
                                val destructiveWithRect = target.onDestructiveActionWithCoverRect
                                val destructiveAction = target.onDestructiveAction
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

@Suppress("UNUSED_PARAMETER")
@Composable
fun QuickSearchFabMenuOverlay(
    visible: Boolean,
    backdropState: ContentBackdropState,
    clipboardCode: Int?,
    offlineCount: Int,
    onDismiss: () -> Unit,
    onSearchOffline: () -> Unit,
    onOpenCodeDialog: () -> Unit,
    onOpenClipboardCode: (Int) -> Unit,
    onRandom: (() -> Unit)? = null,
    randomLabel: String = "Random",
    extraAction: QuickFabExtraAction? = null,
    fabBoundsInRoot: Rect = Rect.Zero,
    bottomSafeInset: Dp = 0.dp,
    fabShape: Shape = RoundedCornerShape(16.dp),
    isSessionLocked: Boolean = false
) {
    if (!visible) return
    val reduceMotion = LocalReduceMotion.current
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val containerSize = LocalWindowInfo.current.containerSize

    var expanded by remember { mutableStateOf(true) }
    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    fun requestAnimatedDismiss(afterClose: (() -> Unit)? = null) {
        if (!expanded) return
        pendingAction = afterClose
        expanded = false
    }

    BackHandler {
        requestAnimatedDismiss()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        pendingAction = null
        onDismiss()
    }
    LaunchedEffect(isSessionLocked) {
        if (isSessionLocked) {
            pendingAction = null
            onDismiss()
        }
    }
    val initialConfigKey = remember {
        configuration.orientation to containerSize
    }
    val currentConfigKey = configuration.orientation to containerSize
    LaunchedEffect(currentConfigKey) {
        if (currentConfigKey != initialConfigKey) {
            pendingAction = null
            onDismiss()
        }
    }

    var interactionsArmed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(170L)
        interactionsArmed = true
    }

    val scrimAnim = remember { Animatable(0f) }
    LaunchedEffect(expanded, reduceMotion) {
        if (expanded) {
            scrimAnim.animateTo(
                targetValue = 1f,
                animationSpec = LucianMotionTokens.tweenOrInstant(
                    durationMillis = 180,
                    easing = LucianMotionTokens.Ease,
                    reduceMotion = reduceMotion
                )
            )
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

    val actions = remember(
        clipboardCode,
        offlineCount,
        onRandom,
        randomLabel,
        extraAction,
        onSearchOffline,
        onOpenCodeDialog,
        onOpenClipboardCode
    ) {
        buildList {
            if (clipboardCode != null) {
                add(
                    LucianGooeyFabAction(
                        key = "clip",
                        label = "Open #$clipboardCode",
                        iconRes = R.drawable.ic_hashtag,
                        accent = true,
                        onClick = { onOpenClipboardCode(clipboardCode) }
                    )
                )
            }
            if (extraAction != null) {
                add(
                    LucianGooeyFabAction(
                        key = "extra",
                        label = extraAction.label,
                        iconRes = extraAction.iconRes,
                        onClick = extraAction.onClick
                    )
                )
            }
            if (onRandom != null) {
                add(
                    LucianGooeyFabAction(
                        key = "random",
                        label = randomLabel,
                        iconRes = R.drawable.ic_shuffle,
                        onClick = onRandom
                    )
                )
            }
            add(
                LucianGooeyFabAction(
                    key = "offline",
                    label = if (offlineCount > 0) "Search Offline ($offlineCount)" else "Search Offline",
                    iconRes = R.drawable.ic_folder,
                    onClick = onSearchOffline
                )
            )
            add(
                LucianGooeyFabAction(
                    key = "jump",
                    label = "Jump to #ID",
                    iconRes = R.drawable.ic_hashtag,
                    onClick = onOpenCodeDialog
                )
            )
        }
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
    isSessionLocked: Boolean = false
) {
    if (!visible) return
    val fluent = LocalFluentColors.current
    var rawText by remember(initialCode) { mutableStateOf(initialCode?.toString().orEmpty()) }
    val focusRequester = remember { FocusRequester() }
    val parsedId = remember(rawText) {
        rawText.trim().removePrefix("#").toIntOrNull()?.takeIf { it in 1..9_999_999 }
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
                                onDismiss()
                                onOpenGalleryById(id)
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
                    onDismiss()
                    onOpenGalleryById(id)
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
