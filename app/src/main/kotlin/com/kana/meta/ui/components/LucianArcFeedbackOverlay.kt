/* Lucian UX/UI Prompt #442 · MIT License (c) 2026 Seokwoooo · https://lucianlabs.dev/uxui-prompt/#442 */
package com.kana.meta.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import com.kana.meta.R
import com.kana.meta.data.cache.CoverImageRequestFactory
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LocalSessionLocked
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlin.math.abs
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class FlyingArcTargetKind {
    FAVORITE_ADD,
    DOWNLOAD_ADD,
    FAVORITE_REMOVE,
    DELETE_TRASH
}

data class FlyingArcRequest(
    val id: Long,
    val sourceRectInRoot: Rect,
    val coverModel: Any?,
    val isMasked: Boolean,
    val targetKind: FlyingArcTargetKind
)

@Stable
class LucianFlyingArcController {
    private var nextId: Long = 1L
    private val targetCenters = mutableStateMapOf<FlyingArcTargetKind, Offset>()
    private val _activeArcs = mutableStateListOf<FlyingArcRequest>()
    private val _hitNonces = mutableStateMapOf<FlyingArcTargetKind, Int>()
    private val _sessionHitCounts = mutableStateMapOf<FlyingArcTargetKind, Int>()

    val activeArcs: List<FlyingArcRequest>
        get() = _activeArcs

    val hitNonces: Map<FlyingArcTargetKind, Int>
        get() = _hitNonces

    fun registerTarget(kind: FlyingArcTargetKind, centerInRoot: Offset) {
        if (!centerInRoot.x.isFinite() || !centerInRoot.y.isFinite()) return
        val prev = targetCenters[kind]
        if (prev == null ||
            abs(prev.x - centerInRoot.x) > 0.5f ||
            abs(prev.y - centerInRoot.y) > 0.5f
        ) {
            targetCenters[kind] = centerInRoot
        }
    }

    fun targetCenterOrNull(kind: FlyingArcTargetKind): Offset? = targetCenters[kind]

    fun hitNonceFor(kind: FlyingArcTargetKind): Int = _hitNonces[kind] ?: 0

    internal fun sessionHitCountFor(kind: FlyingArcTargetKind): Int = _sessionHitCounts[kind] ?: 0

    fun launchArc(
        sourceRectInRoot: Rect,
        coverModel: Any?,
        isMasked: Boolean,
        targetKind: FlyingArcTargetKind
    ) {
        if (_activeArcs.size >= MAX_CONCURRENT_ARCS) {
            val evicted = _activeArcs.removeAt(0)
            recordImpact(evicted.targetKind)
        }
        val safeModel = if (isMasked) null else coverModel
        _activeArcs.add(
            FlyingArcRequest(
                id = nextId++,
                sourceRectInRoot = sourceRectInRoot,
                coverModel = safeModel,
                isMasked = isMasked,
                targetKind = targetKind
            )
        )
    }

    internal fun completeArc(request: FlyingArcRequest) {
        val removed = _activeArcs.removeAll { it.id == request.id }
        if (removed) {
            recordImpact(request.targetKind)
        }
    }

    internal fun recordImpact(kind: FlyingArcTargetKind) {
        _hitNonces[kind] = (_hitNonces[kind] ?: 0) + 1
        _sessionHitCounts[kind] = (_sessionHitCounts[kind] ?: 0) + 1
    }

    internal fun resetSessionCount(kind: FlyingArcTargetKind) {
        _sessionHitCounts[kind] = 0
    }

    fun clearAll() {
        _activeArcs.clear()
        _sessionHitCounts.clear()
    }

    companion object {
        const val MAX_CONCURRENT_ARCS: Int = 6
    }
}

val LocalFlyingArcController = staticCompositionLocalOf<LucianFlyingArcController?> { null }

@Composable
fun ProvideLucianArcOverlay(
    bottomClearanceDp: Dp,
    modifier: Modifier = Modifier,
    overlayZIndex: Float = 12f,
    content: @Composable BoxScope.() -> Unit
) {
    val controller = remember { LucianFlyingArcController() }
    CompositionLocalProvider(LocalFlyingArcController provides controller) {
        Box(modifier = modifier) {
            content()
            LucianArcFeedbackOverlay(
                controller = controller,
                bottomClearanceDp = bottomClearanceDp,
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(overlayZIndex)
            )
        }
    }
}

private val ArcThumbWidth = 56.dp
private val ArcThumbHeight = 76.dp
private val ArcThumbShape = RoundedCornerShape(12.dp)
private val CatchPillSize = 52.dp
private val CatchBadgeShape = RoundedCornerShape(999.dp)

@Composable
fun LucianArcFeedbackOverlay(
    controller: LucianFlyingArcController,
    modifier: Modifier = Modifier,
    bottomClearanceDp: Dp = 96.dp
) {
    val density = LocalDensity.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val isSessionLocked = LocalSessionLocked.current
    val statusBarTopPx = WindowInsets.statusBars.getTop(density).toFloat()
    val navBarBottomPx = WindowInsets.navigationBars.getBottom(density).toFloat()
    var overlayOriginInRoot by remember { mutableStateOf(Offset.Zero) }

    LaunchedEffect(isSessionLocked) {
        if (isSessionLocked) {
            controller.clearAll()
        }
    }
    if (isSessionLocked) return

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BoxWithConstraints(
            modifier = modifier
                .fillMaxSize()
                .onGloballyPositioned { coords ->
                    if (coords.isAttached) {
                        val pos = coords.positionInRoot()
                        if (overlayOriginInRoot != pos) {
                            overlayOriginInRoot = pos
                        }
                    }
                }
                .clearAndSetSemantics {}
        ) {
            val rootW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
            val rootH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
            val edgeClampPx = with(density) { 32.dp.toPx() }
            val topClampPx = statusBarTopPx + with(density) { 30.dp.toPx() }
            val bottomClampPx = with(density) { 28.dp.toPx() }
            val bottomClearancePx = with(density) { bottomClearanceDp.toPx() }
            val sideDockPx = with(density) { 42.dp.toPx() }
            val dockCenterHalfHeightPx = with(density) { 21.dp.toPx() }
            val fallbackBottomOffsetPx = with(density) { 36.dp.toPx() }

            fun resolveTargetCenterLocal(kind: FlyingArcTargetKind): Offset {
                val maxX = (rootW - edgeClampPx).coerceAtLeast(edgeClampPx)
                val maxY = (rootH - bottomClampPx).coerceAtLeast(topClampPx)
                val registered = controller.targetCenterOrNull(kind)
                if (registered != null && registered.x.isFinite() && registered.y.isFinite()) {
                    return Offset(
                        x = (registered.x - overlayOriginInRoot.x).coerceIn(edgeClampPx, maxX),
                        y = (registered.y - overlayOriginInRoot.y).coerceIn(topClampPx, maxY)
                    )
                }
                return when (kind) {
                    FlyingArcTargetKind.FAVORITE_ADD -> Offset(
                        x = (if (isRtl) rootW * 0.66f else rootW * 0.34f).coerceIn(edgeClampPx, maxX),
                        y = (rootH - navBarBottomPx - fallbackBottomOffsetPx).coerceIn(topClampPx, maxY)
                    )
                    FlyingArcTargetKind.DOWNLOAD_ADD -> Offset(
                        x = (if (isRtl) rootW * 0.34f else rootW * 0.66f).coerceIn(edgeClampPx, maxX),
                        y = (rootH - navBarBottomPx - fallbackBottomOffsetPx).coerceIn(topClampPx, maxY)
                    )
                    FlyingArcTargetKind.FAVORITE_REMOVE,
                    FlyingArcTargetKind.DELETE_TRASH -> {
                        val dockX = (if (isRtl) rootW - sideDockPx else sideDockPx).coerceIn(edgeClampPx, maxX)
                        val dockY = (rootH - bottomClearancePx - dockCenterHalfHeightPx).coerceIn(topClampPx, maxY)
                        Offset(x = dockX, y = dockY)
                    }
                }
            }

            val activeArcs = controller.activeArcs

            FlyingArcTargetKind.entries.forEach { kind ->
                key(kind) {
                    val hasInFlight = activeArcs.any { it.targetKind == kind }
                    val hitNonce = controller.hitNonceFor(kind)
                    val sessionCount = controller.sessionHitCountFor(kind)
                    FloatingCatchPill(
                        kind = kind,
                        targetCenterLocal = resolveTargetCenterLocal(kind),
                        hasInFlight = hasInFlight,
                        hitNonce = hitNonce,
                        sessionCount = sessionCount,
                        onHiddenSettled = { controller.resetSessionCount(kind) }
                    )
                }
            }

            activeArcs.forEach { request ->
                key(request.id) {
                    FlyingArcThumbnail(
                        request = request,
                        overlayOriginInRoot = overlayOriginInRoot,
                        rootWidthPx = rootW,
                        rootHeightPx = rootH,
                        statusBarTopPx = statusBarTopPx,
                        targetCenterLocal = resolveTargetCenterLocal(request.targetKind),
                        onImpact = { controller.completeArc(it) }
                    )
                }
            }
        }
    }
}

@Composable
private fun FlyingArcThumbnail(
    request: FlyingArcRequest,
    overlayOriginInRoot: Offset,
    rootWidthPx: Float,
    rootHeightPx: Float,
    statusBarTopPx: Float,
    targetCenterLocal: Offset,
    onImpact: (FlyingArcRequest) -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val density = LocalDensity.current
    val context = LocalContext.current

    val thumbWidthPx = with(density) { ArcThumbWidth.toPx() }
    val thumbHeightPx = with(density) { ArcThumbHeight.toPx() }
    val controlShiftXPx = with(density) { 20.dp.toPx() }
    val controlLiftYPx = with(density) { 90.dp.toPx() }
    val downwardLiftYPx = with(density) { 52.dp.toPx() }
    val minControlYPx = (statusBarTopPx - overlayOriginInRoot.y + with(density) { 12.dp.toPx() })
        .coerceAtLeast(with(density) { 12.dp.toPx() })

    val startPoint = remember(request.id) {
        val rect = request.sourceRectInRoot
        if (rect.width > 1f && rect.height > 1f) {
            Offset(
                x = (rect.center.x - overlayOriginInRoot.x) - thumbWidthPx * 0.5f,
                y = (rect.center.y - overlayOriginInRoot.y) - thumbHeightPx * 0.5f
            )
        } else {
            Offset(
                x = rootWidthPx * 0.5f - thumbWidthPx * 0.5f,
                y = rootHeightPx * 0.52f - thumbHeightPx * 0.5f
            )
        }
    }
    val endPoint = remember(request.id) {
        Offset(
            x = targetCenterLocal.x - thumbWidthPx * 0.5f,
            y = targetCenterLocal.y - thumbHeightPx * 0.5f
        )
    }
    val controlPoint = remember(
        startPoint,
        endPoint,
        rootWidthPx,
        thumbWidthPx,
        controlShiftXPx,
        controlLiftYPx,
        downwardLiftYPx,
        minControlYPx
    ) {
        val midX = (startPoint.x + endPoint.x) * 0.5f
        if (endPoint.y > startPoint.y) {
            val centerX = rootWidthPx * 0.5f - thumbWidthPx * 0.5f
            val centerNudgeX = ((centerX - midX) * 0.35f)
                .coerceIn(-controlShiftXPx * 1.5f, controlShiftXPx * 1.5f)
            Offset(
                x = midX + centerNudgeX,
                y = (startPoint.y - downwardLiftYPx).coerceAtLeast(minControlYPx)
            )
        } else {
            Offset(
                x = midX - controlShiftXPx,
                y = (minOf(startPoint.y, endPoint.y) - controlLiftYPx).coerceAtLeast(minControlYPx)
            )
        }
    }

    val progress = remember(request.id) { Animatable(0f) }

    LaunchedEffect(request.id, reduceMotion) {
        if (reduceMotion) {
            onImpact(request)
            return@LaunchedEffect
        }
        progress.snapTo(0f)
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(
                durationMillis = 720,
                easing = LucianMotionTokens.ArcEase
            )
        )
        onImpact(request)
    }

    if (reduceMotion) return

    val resolvedImageModel = remember(context, request.isMasked, request.coverModel) {
        if (request.isMasked) {
            null
        } else {
            when (val raw = request.coverModel) {
                is String -> CoverImageRequestFactory.build(context, raw)
                    ?: CoverImageRequestFactory.resolveDataModel(raw)
                else -> raw
            }
        }
    }

    Box(
        modifier = modifier
            .size(width = ArcThumbWidth, height = ArcThumbHeight)
            .graphicsLayer {
                val t = progress.value.coerceIn(0f, 1f)
                val u = 1f - t
                val x = u * u * startPoint.x + 2f * u * t * controlPoint.x + t * t * endPoint.x
                val y = u * u * startPoint.y + 2f * u * t * controlPoint.y + t * t * endPoint.y
                val scale = (1f - 0.66f * t).coerceIn(0.34f, 1f)
                val fadeAlpha = if (t > 0.92f) {
                    (1f - (t - 0.92f) / 0.08f).coerceIn(0f, 1f)
                } else {
                    1f
                }
                translationX = x
                translationY = y
                scaleX = scale
                scaleY = scale
                rotationZ = 24f * t
                alpha = fadeAlpha
                transformOrigin = TransformOrigin.Center
            }
            .shadow(10.dp, ArcThumbShape, clip = false)
            .clip(ArcThumbShape)
            .background(fluent.sunken)
            .border(BorderStroke(1.dp, fluent.border), ArcThumbShape),
        contentAlignment = Alignment.Center
    ) {
        if (request.isMasked) {
            Icon(
                painter = painterResource(R.drawable.ic_meta_eye_off),
                contentDescription = null,
                tint = fluent.textSecondary,
                modifier = Modifier.size(22.dp)
            )
        } else if (resolvedImageModel != null) {
            AsyncImage(
                model = resolvedImageModel,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            val fallbackIcon = when (request.targetKind) {
                FlyingArcTargetKind.FAVORITE_ADD -> R.drawable.ic_favorite
                FlyingArcTargetKind.DOWNLOAD_ADD -> R.drawable.ic_meta_download
                FlyingArcTargetKind.FAVORITE_REMOVE -> R.drawable.ic_favorite_border
                FlyingArcTargetKind.DELETE_TRASH -> R.drawable.ic_delete
            }
            Icon(
                painter = painterResource(fallbackIcon),
                contentDescription = null,
                tint = fluent.textSecondary,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

@Composable
private fun FloatingCatchPill(
    kind: FlyingArcTargetKind,
    targetCenterLocal: Offset,
    hasInFlight: Boolean,
    hitNonce: Int,
    sessionCount: Int,
    onHiddenSettled: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val density = LocalDensity.current

    var mounted by remember { mutableStateOf(false) }
    var lastHandledHit by remember { mutableIntStateOf(hitNonce) }
    val enterAnim = remember { Animatable(0f) }
    val wiggleAnim = remember { Animatable(0f) }
    val badgeBumpAnim = remember { Animatable(0f) }

    LaunchedEffect(hasInFlight, hitNonce, reduceMotion) {
        val hadNewHit = hitNonce > lastHandledHit
        if (hadNewHit) {
            lastHandledHit = hitNonce
        }
        if (hasInFlight || hadNewHit) {
            mounted = true
            enterAnim.animateTo(
                targetValue = 1f,
                animationSpec = LucianMotionTokens.tweenOrInstant(
                    durationMillis = 200,
                    easing = LucianMotionTokens.Spring,
                    reduceMotion = reduceMotion
                )
            )
        }
        if (!hasInFlight && mounted) {
            delay(if (reduceMotion) 800L else 1050L)
            enterAnim.animateTo(
                targetValue = 0f,
                animationSpec = LucianMotionTokens.tweenOrInstant(
                    durationMillis = 180,
                    easing = LucianMotionTokens.Ease,
                    reduceMotion = reduceMotion
                )
            )
            mounted = false
            onHiddenSettled()
        }
    }

    LaunchedEffect(hitNonce, reduceMotion) {
        if (hitNonce <= 0) return@LaunchedEffect
        if (reduceMotion) {
            wiggleAnim.snapTo(0f)
            badgeBumpAnim.snapTo(0f)
            return@LaunchedEffect
        }
        coroutineScope {
            launch {
                wiggleAnim.snapTo(0f)
                wiggleAnim.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = 600,
                        easing = LinearEasing
                    )
                )
                wiggleAnim.snapTo(0f)
            }
            launch {
                badgeBumpAnim.snapTo(0f)
                delay(50L)
                badgeBumpAnim.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = 550,
                        easing = LinearEasing
                    )
                )
                badgeBumpAnim.snapTo(0f)
            }
        }
    }

    if (!mounted) return

    val pillSizePx = with(density) { CatchPillSize.toPx() }
    val iconRes = when (kind) {
        FlyingArcTargetKind.FAVORITE_ADD -> R.drawable.ic_favorite
        FlyingArcTargetKind.DOWNLOAD_ADD -> R.drawable.ic_meta_download
        FlyingArcTargetKind.FAVORITE_REMOVE -> R.drawable.ic_favorite_border
        FlyingArcTargetKind.DELETE_TRASH -> R.drawable.ic_delete
    }
    val iconTint = when (kind) {
        FlyingArcTargetKind.FAVORITE_ADD -> fluent.danger
        FlyingArcTargetKind.DOWNLOAD_ADD -> fluent.accent
        FlyingArcTargetKind.FAVORITE_REMOVE -> fluent.textSecondary
        FlyingArcTargetKind.DELETE_TRASH -> fluent.danger
    }
    val badgeBg = when (kind) {
        FlyingArcTargetKind.DOWNLOAD_ADD -> fluent.accent
        else -> fluent.danger
    }
    val badgeContentColor = when (kind) {
        FlyingArcTargetKind.DOWNLOAD_ADD -> fluent.onAccent
        else -> fluent.onDanger
    }
    val badgeText = when (kind) {
        FlyingArcTargetKind.FAVORITE_ADD -> "+$sessionCount"
        FlyingArcTargetKind.DOWNLOAD_ADD -> "+$sessionCount"
        FlyingArcTargetKind.FAVORITE_REMOVE -> "-$sessionCount"
        FlyingArcTargetKind.DELETE_TRASH -> "$sessionCount"
    }

    Box(
        modifier = modifier
            .size(CatchPillSize)
            .graphicsLayer {
                val rawEnter = enterAnim.value
                val clampedAlpha = rawEnter.coerceIn(0f, 1f)
                val popScale = if (reduceMotion) 1f else (0.76f + 0.24f * rawEnter).coerceAtLeast(0.5f)
                translationX = targetCenterLocal.x - pillSizePx * 0.5f
                translationY = targetCenterLocal.y - pillSizePx * 0.5f
                scaleX = popScale
                scaleY = popScale
                alpha = clampedAlpha
                transformOrigin = TransformOrigin.Center
            },
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            shape = CircleShape,
            color = fluent.surfaceElevated,
            border = BorderStroke(1.dp, fluent.borderStrong),
            shadowElevation = 8.dp
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier
                        .size(22.dp)
                        .graphicsLayer {
                            val t = wiggleAnim.value.coerceIn(0f, 1f)
                            if (reduceMotion || t <= 0f || t >= 1f) {
                                translationY = 0f
                                scaleX = 1f
                                scaleY = 1f
                                rotationZ = 0f
                            } else {
                                val dropPx = 3.dp.toPx()
                                when {
                                    t < 0.20f -> {
                                        val p = LucianMotionTokens.IconSpinEase.transform((t / 0.20f).coerceIn(0f, 1f))
                                        translationY = dropPx * p
                                        scaleX = (1f + 0.08f * p).coerceAtLeast(0.75f)
                                        scaleY = (1f - 0.10f * p).coerceAtLeast(0.75f)
                                        rotationZ = 0f
                                    }
                                    t < 0.40f -> {
                                        val p = LucianMotionTokens.IconSpinEase.transform(((t - 0.20f) / 0.20f).coerceIn(0f, 1f))
                                        translationY = dropPx * (1f - p)
                                        scaleX = (1.08f - 0.08f * p).coerceAtLeast(0.75f)
                                        scaleY = (0.90f + 0.10f * p).coerceAtLeast(0.75f)
                                        rotationZ = -12f * p
                                    }
                                    t < 0.60f -> {
                                        val p = LucianMotionTokens.IconSpinEase.transform(((t - 0.40f) / 0.20f).coerceIn(0f, 1f))
                                        translationY = 0f
                                        scaleX = 1f
                                        scaleY = 1f
                                        rotationZ = -12f + 21f * p
                                    }
                                    t < 0.80f -> {
                                        val p = LucianMotionTokens.IconSpinEase.transform(((t - 0.60f) / 0.20f).coerceIn(0f, 1f))
                                        translationY = 0f
                                        scaleX = 1f
                                        scaleY = 1f
                                        rotationZ = 9f - 13f * p
                                    }
                                    else -> {
                                        val p = LucianMotionTokens.IconSpinEase.transform(((t - 0.80f) / 0.20f).coerceIn(0f, 1f))
                                        translationY = 0f
                                        scaleX = 1f
                                        scaleY = 1f
                                        rotationZ = -4f + 4f * p
                                    }
                                }
                            }
                            transformOrigin = TransformOrigin.Center
                        }
                )
            }
        }

        if (sessionCount > 0) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .graphicsLayer {
                        val baseOffsetPx = 4.dp.toPx()
                        val t = badgeBumpAnim.value.coerceIn(0f, 1f)
                        translationX = baseOffsetPx
                        if (reduceMotion || t <= 0f || t >= 1f) {
                            scaleX = 1f
                            scaleY = 1f
                            translationY = -baseOffsetPx
                        } else if (t <= 0.35f) {
                            val p = LucianMotionTokens.Overshoot18.transform((t / 0.35f).coerceIn(0f, 1f))
                            val s = (1f + 0.50f * p).coerceIn(0.6f, 1.75f)
                            scaleX = s
                            scaleY = s
                            translationY = -baseOffsetPx - 3.dp.toPx() * p
                        } else {
                            val p = LucianMotionTokens.Ease.transform(((t - 0.35f) / 0.65f).coerceIn(0f, 1f))
                            val s = (1.50f - 0.50f * p).coerceIn(0.6f, 1.75f)
                            scaleX = s
                            scaleY = s
                            translationY = -baseOffsetPx - 3.dp.toPx() * (1f - p)
                        }
                        transformOrigin = TransformOrigin.Center
                    }
                    .defaultMinSize(minWidth = 22.dp, minHeight = 22.dp)
                    .clip(CatchBadgeShape)
                    .background(badgeBg)
                    .border(BorderStroke(2.dp, fluent.surfaceElevated), CatchBadgeShape)
                    .padding(horizontal = 5.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = badgeText,
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.Bold,
                    color = badgeContentColor,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}
