package com.kana.meta.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColor
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kana.meta.resources.Res
import com.kana.meta.resources.ic_favorite
import com.kana.meta.resources.ic_favorite_border
import com.kana.meta.ui.theme.DesignBookmarkMotionTokens
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LocalTabActive
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

@OptIn(ExperimentalSharedTransitionApi::class)
val LocalSharedTransitionScope = compositionLocalOf<SharedTransitionScope?> { null }

val LocalAnimatedVisibilityScope = compositionLocalOf<AnimatedVisibilityScope?> { null }

val LocalSharedCoverGalleryId = compositionLocalOf<Int> { 0 }

enum class FluentEmptyKind {
    HOME_OFFLINE,
    FAVORITES,
    DOWNLOADED,
    SEARCH_TAGS_HISTORY
}

val SharedGalleryCoverShape = RoundedCornerShape(13.dp)
private val SkeletonCardShape = RoundedCornerShape(14.dp)
private val SkeletonBarShape = RoundedCornerShape(6.dp)
private val SkeletonHeroShape = RoundedCornerShape(16.dp)

@OptIn(ExperimentalSharedTransitionApi::class)
fun Modifier.metaSharedGalleryCover(
    galleryId: Int,
    enabled: Boolean = true
): Modifier = composed {
    if (!enabled || galleryId <= 0 || !LocalTabActive.current || LocalReduceMotion.current) {
        return@composed this
    }
    val activeSharedId = LocalSharedCoverGalleryId.current
    if (activeSharedId != 0 && activeSharedId != galleryId) {
        return@composed this
    }
    val sharedScope = LocalSharedTransitionScope.current ?: return@composed this
    val animScope = LocalAnimatedVisibilityScope.current ?: return@composed this
    with(sharedScope) {
        this@composed.sharedElement(
            sharedContentState = rememberSharedContentState(key = "gallery_cover_$galleryId"),
            animatedVisibilityScope = animScope,
            boundsTransform = { _, _ ->
                tween(durationMillis = 280, easing = SmoothOutEasing)
            },
            clipInOverlayDuringTransition = OverlayClip(SharedGalleryCoverShape),
            zIndexInOverlay = 0f
        )
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
fun Modifier.renderAboveSharedCoverOverlay(
    enabled: Boolean = true,
    zIndex: Float = 2f
): Modifier = composed {
    if (!enabled) return@composed this
    val sharedScope = LocalSharedTransitionScope.current ?: return@composed this
    with(sharedScope) {
        this@composed.renderInSharedTransitionScopeOverlay(
            zIndexInOverlay = zIndex
        )
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
fun Modifier.renderTopChromeAboveSharedCover(
    enabled: Boolean = true,
    zIndex: Float = 2f
): Modifier = composed {
    if (!enabled) return@composed this
    val sharedScope = LocalSharedTransitionScope.current ?: return@composed this
    val animScope = LocalAnimatedVisibilityScope.current
    with(sharedScope) {
        this@composed.renderInSharedTransitionScopeOverlay(
            renderInOverlay = {
                isTransitionActive &&
                    (animScope == null || animScope.transition.targetState == EnterExitState.Visible)
            },
            zIndexInOverlay = zIndex
        )
    }
}

@Composable
fun Modifier.animateTopChromeFade(): Modifier {
    if (LocalReduceMotion.current) return this
    val animScope = LocalAnimatedVisibilityScope.current ?: return this
    return with(animScope) {
        this@animateTopChromeFade.animateEnterExit(
            enter = fadeIn(tween(220, easing = SmoothOutEasing)),
            exit = fadeOut(tween(180, easing = SmoothOutEasing))
        )
    }
}

@Composable
fun Modifier.animateBottomChromeSlide(): Modifier {
    if (LocalReduceMotion.current) return this
    val animScope = LocalAnimatedVisibilityScope.current ?: return this
    return with(animScope) {
        this@animateBottomChromeSlide.animateEnterExit(
            enter = slideInVertically(tween(320, easing = SmoothOutEasing)) { it } +
                fadeIn(tween(240, easing = SmoothOutEasing)),
            exit = slideOutVertically(tween(260, easing = SmoothOutEasing)) { it } +
                fadeOut(tween(200, easing = SmoothOutEasing))
        )
    }
}

@Composable
fun Modifier.animateEndFabSlide(): Modifier {
    if (LocalReduceMotion.current) return this
    val animScope = LocalAnimatedVisibilityScope.current ?: return this
    return with(animScope) {
        this@animateEndFabSlide.animateEnterExit(
            enter = slideInHorizontally(tween(320, easing = SmoothOutEasing)) { it + 72 } +
                fadeIn(tween(240, easing = SmoothOutEasing)),
            exit = slideOutHorizontally(tween(260, easing = SmoothOutEasing)) { it + 72 } +
                fadeOut(tween(200, easing = SmoothOutEasing))
        )
    }
}

@Composable
fun AnimatedFavoriteHeartButton(
    isFavorite: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val interactionSource = remember { MutableInteractionSource() }
    val scaleAnim = remember { Animatable(1f) }
    val burstProgress = remember { Animatable(0f) }
    var prevFavorite by remember { mutableStateOf(isFavorite) }
    var showBurst by remember { mutableStateOf(false) }

    LaunchedEffect(isFavorite, reduceMotion) {
        if (isFavorite != prevFavorite) {
            val favoriting = isFavorite
            prevFavorite = isFavorite
            if (reduceMotion) {
                showBurst = false
                scaleAnim.snapTo(1f)
                return@LaunchedEffect
            }
            if (favoriting) {
                showBurst = true
                burstProgress.snapTo(0f)
                launch {
                    scaleAnim.animateTo(1.38f, tween(110, easing = FastOutSlowInEasing))
                    scaleAnim.animateTo(0.90f, tween(90, easing = FastOutSlowInEasing))
                    scaleAnim.animateTo(1f, spring(dampingRatio = 0.65f, stiffness = 500f))
                }
                burstProgress.animateTo(1f, tween(380, easing = FastOutSlowInEasing))
                showBurst = false
            } else {
                scaleAnim.animateTo(0.84f, tween(95, easing = FastOutSlowInEasing))
                scaleAnim.animateTo(1f, tween(130, easing = FastOutSlowInEasing))
            }
        }
    }

    Box(
        modifier = modifier
            .size(42.dp)
            .clip(CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        if (showBurst) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val p = burstProgress.value
                val cx = size.width / 2f
                val cy = size.height / 2f
                val maxR = size.minDimension * 0.48f
                val alpha = (1f - p).coerceIn(0f, 1f)
                drawCircle(
                    color = fluent.danger.copy(alpha = alpha * 0.65f),
                    radius = (maxR * 0.35f) + (maxR * 0.65f * p),
                    center = Offset(cx, cy),
                    style = Stroke(width = (2.dp.toPx() * (1f - p * 0.6f)).coerceAtLeast(0.5f))
                )
                val count = 8
                for (i in 0 until count) {
                    val angle = (2.0 * PI * i / count)
                    val dist = (maxR * 0.35f) + (maxR * 0.65f * p)
                    val px = cx + (cos(angle) * dist).toFloat()
                    val py = cy + (sin(angle) * dist).toFloat()
                    val dotRadius = (2.6.dp.toPx() * (1f - p)).coerceAtLeast(0f)
                    val color = if (i % 2 == 0) fluent.danger else fluent.accent
                    if (dotRadius > 0.2f) {
                        drawCircle(
                            color = color.copy(alpha = alpha),
                            radius = dotRadius,
                            center = Offset(px, py)
                        )
                    }
                }
            }
        }
        Icon(
            painter = painterResource(if (isFavorite) Res.drawable.ic_favorite else Res.drawable.ic_favorite_border),
            contentDescription = if (isFavorite) "Remove favorite" else "Add favorite",
            tint = if (isFavorite) fluent.danger else fluent.textPrimary,
            modifier = Modifier
                .size(22.dp)
                .graphicsLayer {
                    val s = scaleAnim.value
                    scaleX = s
                    scaleY = s
                }
        )
    }
}

@Composable
fun RandomWaveOverlay(
    triggerNonce: Int,
    originOffset: Offset,
    onWavePeak: () -> Unit,
    onWaveDone: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (triggerNonce <= 0) return
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    if (reduceMotion) {
        LaunchedEffect(triggerNonce) {
            onWavePeak()
            onWaveDone()
        }
        return
    }
    val radiusProgress = remember(triggerNonce) { Animatable(0f) }
    val overlayAlpha = remember(triggerNonce) { Animatable(1f) }

    LaunchedEffect(triggerNonce) {
        radiusProgress.snapTo(0f)
        overlayAlpha.snapTo(1f)
        radiusProgress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing)
        )
        onWavePeak()
        overlayAlpha.animateTo(
            targetValue = 0f,
            animationSpec = tween(durationMillis = 140, easing = FastOutSlowInEasing)
        )
        onWaveDone()
    }

    Spacer(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer { alpha = overlayAlpha.value }
            .drawWithCache {
                val origin = if (originOffset == Offset.Zero) {
                    Offset(size.width / 2f, size.height - 44.dp.toPx())
                } else {
                    originOffset
                }
                val maxRadius = hypot(
                    maxOf(origin.x, size.width - origin.x).toDouble(),
                    maxOf(origin.y, size.height - origin.y).toDouble()
                ).toFloat().coerceAtLeast(1f)
                val baseRadiusPx = 26.dp.toPx()
                val rimStroke = Stroke(width = 1.5.dp.toPx())
                val fillColor = fluent.accent.copy(alpha = 0.92f)
                val rimColor = fluent.onAccent.copy(alpha = 0.14f)
                onDrawBehind {
                    val currentRadius = (baseRadiusPx + maxRadius * radiusProgress.value).coerceAtLeast(1f)
                    drawCircle(
                        color = fillColor,
                        radius = currentRadius,
                        center = origin
                    )
                    drawCircle(
                        color = rimColor,
                        radius = currentRadius,
                        center = origin,
                        style = rimStroke
                    )
                }
            }
    )
}

@Composable
private fun rememberFluentSkeletonColor(): Color {
    val fluent = LocalFluentColors.current
    val active = LocalTabActive.current
    val reduceMotion = LocalReduceMotion.current
    val base = fluent.sunken
    val peak = fluent.surfaceElevated
    if (!active || reduceMotion) return base
    val transition = rememberInfiniteTransition(label = "fluentSkeletonPulse")
    val color by transition.animateColor(
        initialValue = base,
        targetValue = peak,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "skeletonPulseColor"
    )
    return color
}

@Composable
fun FluentGalleryGridShimmer(
    columns: Int,
    modifier: Modifier = Modifier,
    itemCount: Int = 8,
    contentPadding: PaddingValues = PaddingValues(12.dp)
) {
    val fluent = LocalFluentColors.current
    val pulseColor = rememberFluentSkeletonColor()
    LazyVerticalGrid(
        columns = GridCells.Fixed(columns.coerceIn(1, 6)),
        userScrollEnabled = false,
        modifier = modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(itemCount, key = { "shimmer_$it" }, contentType = { "shimmer_card" }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(SkeletonCardShape)
                    .background(fluent.surface)
                    .border(BorderStroke(1.dp, fluent.border), SkeletonCardShape)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(100f / 140f)
                        .background(pulseColor)
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.55f)
                            .height(10.dp)
                            .clip(SkeletonBarShape)
                            .background(pulseColor)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.92f)
                            .height(13.dp)
                            .clip(SkeletonBarShape)
                            .background(pulseColor)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.68f)
                            .height(12.dp)
                            .clip(SkeletonBarShape)
                            .background(pulseColor)
                    )
                }
            }
        }
    }
}

@Composable
fun FluentDetailSkeleton(modifier: Modifier = Modifier) {
    val fluent = LocalFluentColors.current
    val pulseColor = rememberFluentSkeletonColor()
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(SkeletonHeroShape)
                .background(fluent.surface)
                .border(BorderStroke(1.dp, fluent.border), SkeletonHeroShape)
                .padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .width(122.dp)
                    .aspectRatio(100f / 140f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(pulseColor)
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(18.dp)
                        .clip(SkeletonBarShape)
                        .background(pulseColor)
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.75f)
                        .height(16.dp)
                        .clip(SkeletonBarShape)
                        .background(pulseColor)
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.45f)
                        .height(14.dp)
                        .clip(SkeletonBarShape)
                        .background(pulseColor)
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.60f)
                        .height(22.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(pulseColor)
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
                .clip(SkeletonCardShape)
                .background(pulseColor)
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            repeat(5) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(56.dp)
                        .clip(SkeletonCardShape)
                        .background(fluent.surface)
                        .border(BorderStroke(1.dp, fluent.border), SkeletonCardShape)
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(110.dp)
                .clip(SkeletonHeroShape)
                .background(fluent.surface)
                .border(BorderStroke(1.dp, fluent.border), SkeletonHeroShape)
                .padding(14.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.30f)
                        .height(12.dp)
                        .clip(SkeletonBarShape)
                        .background(pulseColor)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeat(3) {
                        Box(
                            modifier = Modifier
                                .width(78.dp)
                                .height(26.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(pulseColor)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun FluentListRowShimmer(
    modifier: Modifier = Modifier,
    rowCount: Int = 6
) {
    val fluent = LocalFluentColors.current
    val pulseColor = rememberFluentSkeletonColor()
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        repeat(rowCount) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(SkeletonCardShape)
                    .background(fluent.surface)
                    .border(BorderStroke(1.dp, fluent.border), SkeletonCardShape)
                    .padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(pulseColor)
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.45f)
                            .height(13.dp)
                            .clip(SkeletonBarShape)
                            .background(pulseColor)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.90f)
                            .height(11.dp)
                            .clip(SkeletonBarShape)
                            .background(pulseColor)
                    )
                }
            }
        }
    }
}

@Composable
fun BespokeEmptyEmblem(
    kind: FluentEmptyKind,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val active = LocalTabActive.current
    val reduceMotion = LocalReduceMotion.current
    val pulseState: State<Float> = if (active && !reduceMotion) {
        val inf = rememberInfiniteTransition(label = "emptyEmblem_${kind.name}")
        inf.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2200, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "emptyPulse"
        )
    } else {
        remember { mutableFloatStateOf(0.5f) }
    }

    val icon = when (kind) {
        FluentEmptyKind.HOME_OFFLINE -> MetaIcons.Explore
        FluentEmptyKind.FAVORITES -> MetaIcons.Favorite
        FluentEmptyKind.DOWNLOADED -> MetaIcons.FolderZip
        FluentEmptyKind.SEARCH_TAGS_HISTORY -> MetaIcons.Search
    }
    val tint = when (kind) {
        FluentEmptyKind.FAVORITES -> fluent.danger
        FluentEmptyKind.DOWNLOADED -> fluent.accentSecondary
        FluentEmptyKind.HOME_OFFLINE, FluentEmptyKind.SEARCH_TAGS_HISTORY -> fluent.accent
    }

    Box(
        modifier = modifier.size(116.dp),
        contentAlignment = Alignment.Center
    ) {
        Spacer(
            modifier = Modifier
                .fillMaxSize()
                .drawWithCache {
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val minDim = size.minDimension
                    val midR = minDim * 0.31f
                    val outerStroke = Stroke(width = 1.25.dp.toPx())
                    val midStroke = Stroke(width = 1.dp.toPx())
                    val outerBorderColor = tint.copy(alpha = 0.22f)
                    onDrawBehind {
                        val pulse = pulseState.value
                        val outerR = minDim * (0.42f + 0.04f * pulse)
                        drawCircle(
                            color = tint.copy(alpha = 0.08f + 0.05f * pulse),
                            radius = outerR,
                            center = center
                        )
                        drawCircle(
                            color = outerBorderColor,
                            radius = outerR,
                            center = center,
                            style = outerStroke
                        )
                        drawCircle(
                            color = fluent.surfaceElevated,
                            radius = midR,
                            center = center
                        )
                        drawCircle(
                            color = fluent.borderStrong,
                            radius = midR,
                            center = center,
                            style = midStroke
                        )
                    }
                }
        )
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(32.dp)
        )
        if (kind == FluentEmptyKind.SEARCH_TAGS_HISTORY) {
            Icon(
                imageVector = MetaIcons.BookmarkBorder,
                contentDescription = null,
                tint = fluent.accentSecondary,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(18.dp)
                    .size(16.dp)
            )
        }
    }
}

enum class SubmitMorphState {
    IDLE,
    LOADING,
    SUCCESS
}

private val SubmitSuccessGreen = Color(0xFF34D17A)
private val SubmitOnSuccessGreen = Color(0xFF04140A)

@Composable
fun FluentSubmitMorphButton(
    state: SubmitMorphState,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    idleLabel: String = "Post",
    successLabel: String = "Posted",
    idleWidth: Dp = 76.dp,
    loadingSize: Dp = 46.dp,
    successWidth: Dp = 96.dp,
    height: Dp = 46.dp
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val fontScale = LocalDensity.current.fontScale.coerceIn(1f, 1.5f)
    val scaledIdleWidth = (idleWidth.value * (1f + (fontScale - 1f) * 0.65f)).dp
    val scaledSuccessWidth = (successWidth.value * (1f + (fontScale - 1f) * 0.72f)).dp

    val targetWidthDp = when (state) {
        SubmitMorphState.IDLE -> scaledIdleWidth.value
        SubmitMorphState.LOADING -> loadingSize.value
        SubmitMorphState.SUCCESS -> scaledSuccessWidth.value
    }
    val targetText = if (state == SubmitMorphState.IDLE) 1f else 0f
    val targetSpin = if (state == SubmitMorphState.LOADING) 1f else 0f
    val targetDone = if (state == SubmitMorphState.SUCCESS) 1f else 0f
    val targetGreen = if (state == SubmitMorphState.SUCCESS) 1f else 0f
    val targetCheck = if (state == SubmitMorphState.SUCCESS) 1f else 0f

    val widthDp = remember { Animatable(targetWidthDp) }
    val textAlpha = remember { Animatable(targetText) }
    val spinAlpha = remember { Animatable(targetSpin) }
    val doneAlpha = remember { Animatable(targetDone) }
    val greenMix = remember { Animatable(targetGreen) }
    val checkDraw = remember { Animatable(targetCheck) }
    val spinRotationDeg = remember { mutableFloatStateOf(0f) }
    var previousState by remember { mutableStateOf(state) }

    val checkFullPath = remember { Path() }
    val checkDstPath = remember { Path() }
    val checkPathMeasure = remember { PathMeasure() }

    LaunchedEffect(state, reduceMotion, scaledIdleWidth, loadingSize, scaledSuccessWidth) {
        val prev = previousState
        previousState = state
        val tokens = DesignBookmarkMotionTokens.LoadingSuccess
        if (reduceMotion) {
            widthDp.snapTo(targetWidthDp)
            textAlpha.snapTo(targetText)
            spinAlpha.snapTo(targetSpin)
            doneAlpha.snapTo(targetDone)
            greenMix.snapTo(targetGreen)
            checkDraw.snapTo(targetCheck)
            return@LaunchedEffect
        }
        val isAlreadySettled = prev == state &&
            widthDp.value == targetWidthDp &&
            textAlpha.value == targetText &&
            spinAlpha.value == targetSpin &&
            doneAlpha.value == targetDone &&
            greenMix.value == targetGreen &&
            checkDraw.value == targetCheck
        if (isAlreadySettled) return@LaunchedEffect

        launch {
            widthDp.animateTo(
                targetValue = targetWidthDp,
                animationSpec = DesignBookmarkMotionTokens.floatSpring(
                    stiffness = tokens.WIDTH_K,
                    damping = tokens.WIDTH_C,
                    visibilityThreshold = 0.05f
                )
            )
        }
        launch {
            if (state == SubmitMorphState.IDLE && prev != SubmitMorphState.IDLE) {
                delay(tokens.IDLE_TEXT_DELAY_MS)
            }
            textAlpha.animateTo(
                targetValue = targetText,
                animationSpec = DesignBookmarkMotionTokens.floatSpring(
                    stiffness = tokens.TEXT_K,
                    damping = tokens.TEXT_C
                )
            )
        }
        launch {
            spinAlpha.animateTo(
                targetValue = targetSpin,
                animationSpec = DesignBookmarkMotionTokens.floatSpring(
                    stiffness = tokens.SPINNER_K,
                    damping = tokens.SPINNER_C
                )
            )
        }
        launch {
            doneAlpha.animateTo(
                targetValue = targetDone,
                animationSpec = DesignBookmarkMotionTokens.floatSpring(
                    stiffness = tokens.DONE_K,
                    damping = tokens.DONE_C
                )
            )
        }
        launch {
            greenMix.animateTo(
                targetValue = targetGreen,
                animationSpec = DesignBookmarkMotionTokens.floatSpring(
                    stiffness = tokens.TINT_K,
                    damping = tokens.TINT_C
                )
            )
        }
        launch {
            if (state == SubmitMorphState.SUCCESS && prev != SubmitMorphState.SUCCESS) {
                checkDraw.snapTo(0f)
                delay(tokens.CHECK_DELAY_MS)
            }
            checkDraw.animateTo(
                targetValue = targetCheck,
                animationSpec = DesignBookmarkMotionTokens.floatSpring(
                    stiffness = tokens.CHECK_K,
                    damping = tokens.CHECK_C
                )
            )
        }
    }

    LaunchedEffect(state, reduceMotion) {
        if (state != SubmitMorphState.LOADING && spinAlpha.value <= 0.01f) return@LaunchedEffect
        val degPerSec = if (reduceMotion) 210f else DesignBookmarkMotionTokens.LoadingSuccess.SPIN_DEG_PER_SEC
        var lastNanos = 0L
        while (state == SubmitMorphState.LOADING || spinAlpha.value > 0.01f) {
            withFrameNanos { frameNanos ->
                if (lastNanos != 0L) {
                    val dtSec = ((frameNanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 1f / 20f)
                    spinRotationDeg.floatValue = (spinRotationDeg.floatValue + dtSec * degPerSec) % 360f
                }
                lastNanos = frameNanos
            }
        }
    }

    val idleFill = if (enabled || state != SubmitMorphState.IDLE) fluent.accent else fluent.sunken
    val idleTextColor = if (enabled || state != SubmitMorphState.IDLE) fluent.onAccent else fluent.textTertiary
    val spinnerColor = fluent.onAccent
    val clickableEnabled = enabled && state == SubmitMorphState.IDLE
    val semanticLabel = when (state) {
        SubmitMorphState.IDLE -> idleLabel
        SubmitMorphState.LOADING -> "$idleLabel, loading"
        SubmitMorphState.SUCCESS -> successLabel
    }

    Box(
        modifier = modifier
            .layout { measurable, constraints ->
                val targetH = height.roundToPx().coerceIn(constraints.minHeight, constraints.maxHeight)
                val minBoundDp = (minOf(scaledIdleWidth.value, loadingSize.value, scaledSuccessWidth.value) * 0.8f)
                    .coerceAtLeast(1f)
                val maxBoundDp = (maxOf(scaledIdleWidth.value, loadingSize.value, scaledSuccessWidth.value) * 1.25f)
                    .coerceAtLeast(minBoundDp)
                val targetW = widthDp.value.coerceIn(minBoundDp, maxBoundDp).dp.roundToPx()
                    .coerceIn(constraints.minWidth, constraints.maxWidth)
                val placeable = measurable.measure(Constraints.fixed(targetW, targetH))
                layout(targetW, targetH) {
                    placeable.placeRelative(0, 0)
                }
            }
            .clip(CircleShape)
            .drawBehind {
                val g = greenMix.value.coerceIn(0f, 1f)
                val fill = if (g > 0.005f) {
                    lerp(idleFill, SubmitSuccessGreen, g)
                } else {
                    idleFill
                }
                drawRect(color = fill)
            }
            .semantics(mergeDescendants = true) {
                contentDescription = semanticLabel
                role = Role.Button
                liveRegion = LiveRegionMode.Polite
            }
            .clickable(
                enabled = clickableEnabled,
                role = Role.Button,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = idleLabel,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = idleTextColor,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier
                .wrapContentWidth(unbounded = true)
                .clearAndSetSemantics {}
                .graphicsLayer {
                    val t = textAlpha.value
                    alpha = t.coerceIn(0f, 1f)
                    translationY = (1f - t) * 14.dp.toPx()
                }
        )

        Spacer(
            modifier = Modifier
                .size(22.dp)
                .graphicsLayer {
                    val p = spinAlpha.value
                    alpha = p.coerceIn(0f, 1f)
                    val s = 0.6f + 0.4f * p.coerceIn(0f, 1.2f)
                    scaleX = s
                    scaleY = s
                    rotationZ = spinRotationDeg.floatValue
                }
                .drawWithCache {
                    val strokeWidth = 2.4.dp.toPx()
                    val inset = strokeWidth * 0.5f
                    val arcTopLeft = Offset(inset, inset)
                    val arcSize = Size(
                        (size.width - strokeWidth).coerceAtLeast(0f),
                        (size.height - strokeWidth).coerceAtLeast(0f)
                    )
                    val spinnerStroke = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                    val tailAlphaColors = listOf(
                        spinnerColor.copy(alpha = 0.16f),
                        spinnerColor.copy(alpha = 0.34f),
                        spinnerColor.copy(alpha = 0.56f),
                        spinnerColor.copy(alpha = 0.78f),
                        spinnerColor.copy(alpha = 0.94f),
                        spinnerColor
                    )
                    val segSweep = 264f / tailAlphaColors.size
                    onDrawBehind {
                        tailAlphaColors.forEachIndexed { segIndex, segColor ->
                            drawArc(
                                color = segColor,
                                startAngle = 36f + segIndex * segSweep,
                                sweepAngle = segSweep + 4f,
                                useCenter = false,
                                topLeft = arcTopLeft,
                                size = arcSize,
                                style = spinnerStroke
                            )
                        }
                    }
                }
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier
                .wrapContentWidth(unbounded = true)
                .graphicsLayer {
                    val d = doneAlpha.value
                    alpha = d.coerceIn(0f, 1f)
                    translationY = (1f - d) * 12.dp.toPx()
                }
        ) {
            Spacer(
                modifier = Modifier
                    .size(19.dp)
                    .drawWithCache {
                        val sx = size.width / 24f
                        val sy = size.height / 24f
                        checkFullPath.reset()
                        checkFullPath.moveTo(5f * sx, 12.5f * sy)
                        checkFullPath.lineTo(9.5f * sx, 17f * sy)
                        checkFullPath.lineTo(19f * sx, 7.5f * sy)
                        checkPathMeasure.setPath(checkFullPath, false)
                        val totalLen = checkPathMeasure.length
                        val checkStroke = Stroke(
                            width = 2.4.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round
                        )
                        onDrawBehind {
                            val progress = checkDraw.value.coerceIn(0f, 1f)
                            if (progress > 0.001f && totalLen > 0f) {
                                checkDstPath.reset()
                                checkPathMeasure.getSegment(
                                    0f,
                                    totalLen * progress,
                                    checkDstPath,
                                    true
                                )
                                drawPath(
                                    path = checkDstPath,
                                    color = SubmitOnSuccessGreen,
                                    style = checkStroke
                                )
                            }
                        }
                    }
            )
            Text(
                text = successLabel,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = SubmitOnSuccessGreen,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.clearAndSetSemantics {}
            )
        }
    }
}

private val SegmentedCapsuleShape = RoundedCornerShape(14.dp)
private val SegmentedPillShape = RoundedCornerShape(11.dp)
private val SegmentedBadgeShape = RoundedCornerShape(999.dp)

@Immutable
data class FluentTabSegment(
    val key: String,
    val label: String,
    val badgeCount: Int? = null,
    val showModifiedDot: Boolean = false,
    val subtitle: String? = null,
    val accentDotColor: Color? = null
)

@Composable
fun FluentSegmentedTabPill(
    segments: List<FluentTabSegment>,
    selectedIndex: Int,
    onSelectIndex: (Int) -> Unit,
    modifier: Modifier = Modifier,
    scrollable: Boolean = segments.size > 4,
    compact: Boolean = false,
    onSegmentSelectedWithCenterInRoot: ((index: Int, centerInRoot: Offset) -> Unit)? = null,
    continuousPagePositionProvider: (() -> Float)? = null,
    fixedHeight: Dp? = null
) {
    if (segments.isEmpty()) return
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val haptic = LocalHapticFeedback.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val safeSelected = selectedIndex.coerceIn(0, segments.lastIndex)
    val latestSelectedIndex by rememberUpdatedState(safeSelected)

    val segLeftPx = remember(segments.size) { FloatArray(segments.size) { Float.NaN } }
    val segRightPx = remember(segments.size) { FloatArray(segments.size) { Float.NaN } }
    val segCoords = remember(segments.size) { arrayOfNulls<LayoutCoordinates>(segments.size) }
    var boundsNonce by remember { mutableIntStateOf(0) }
    var hasSnappedInitial by remember { mutableStateOf(false) }
    var prevSelectedIndex by remember { mutableIntStateOf(safeSelected) }
    var prevSegmentCount by remember { mutableIntStateOf(segments.size) }
    var pillInFlight by remember { mutableStateOf(false) }
    var lastMovingRight by remember { mutableStateOf(true) }

    val pillLeft = remember { Animatable(0f) }
    val pillRight = remember { Animatable(0f) }

    val scrollState = rememberScrollState()
    var viewportWidthPx by remember { mutableIntStateOf(0) }
    var rowContentWidthPx by remember { mutableIntStateOf(0) }
    val resolvedMaxScroll = if (scrollState.maxValue == Int.MAX_VALUE) -1 else scrollState.maxValue

    val hasContinuousProvider = continuousPagePositionProvider != null

    LaunchedEffect(safeSelected, segments.size, boundsNonce, reduceMotion, hasContinuousProvider) {
        val targetLeft = segLeftPx.getOrNull(safeSelected) ?: Float.NaN
        val targetRight = segRightPx.getOrNull(safeSelected) ?: Float.NaN
        if (targetLeft.isNaN() || targetRight.isNaN() || targetRight <= targetLeft) {
            return@LaunchedEffect
        }
        val segmentCountChanged = segments.size != prevSegmentCount
        val isIdleSame = safeSelected == prevSelectedIndex &&
            !segmentCountChanged &&
            !pillLeft.isRunning &&
            !pillRight.isRunning &&
            !pillInFlight
        if (!hasSnappedInitial || reduceMotion || hasContinuousProvider || isIdleSame) {
            pillInFlight = false
            pillLeft.snapTo(targetLeft)
            pillRight.snapTo(targetRight)
            hasSnappedInitial = true
            prevSelectedIndex = safeSelected
            prevSegmentCount = segments.size
        } else {
            val currentCenter = (pillLeft.value + pillRight.value) * 0.5f
            val targetCenter = (targetLeft + targetRight) * 0.5f
            val movingRight = if (abs(targetCenter - currentCenter) > 0.5f) {
                targetCenter > currentCenter
            } else {
                lastMovingRight
            }
            lastMovingRight = movingRight
            prevSelectedIndex = safeSelected
            prevSegmentCount = segments.size
            pillInFlight = true
            val leadSpec = DesignBookmarkMotionTokens.floatSpring(
                stiffness = DesignBookmarkMotionTokens.TabPill.LEAD_K,
                damping = DesignBookmarkMotionTokens.TabPill.LEAD_C,
                reduceMotion = false,
                visibilityThreshold = 0.5f
            )
            val trailSpec = DesignBookmarkMotionTokens.floatSpring(
                stiffness = DesignBookmarkMotionTokens.TabPill.TRAIL_K,
                damping = DesignBookmarkMotionTokens.TabPill.TRAIL_C,
                reduceMotion = false,
                visibilityThreshold = 0.5f
            )
            val leftSpec = if (movingRight) trailSpec else leadSpec
            val rightSpec = if (movingRight) leadSpec else trailSpec
            coroutineScope {
                launch {
                    pillLeft.animateTo(targetValue = targetLeft, animationSpec = leftSpec)
                }
                launch {
                    pillRight.animateTo(targetValue = targetRight, animationSpec = rightSpec)
                }
            }
            pillInFlight = false
        }
    }

    LaunchedEffect(
        safeSelected,
        segments.size,
        boundsNonce,
        viewportWidthPx,
        rowContentWidthPx,
        resolvedMaxScroll,
        scrollable,
        reduceMotion,
        isRtl
    ) {
        if (!scrollable || viewportWidthPx <= 0 || resolvedMaxScroll <= 0) return@LaunchedEffect
        val segLeft = segLeftPx.getOrNull(safeSelected) ?: Float.NaN
        val segRight = segRightPx.getOrNull(safeSelected) ?: Float.NaN
        if (segLeft.isNaN() || segRight.isNaN() || segRight <= segLeft) return@LaunchedEffect
        val segCenter = (segLeft + segRight) * 0.5f
        val effectiveCenter = if (isRtl && rowContentWidthPx > 0) {
            rowContentWidthPx.toFloat() - segCenter
        } else {
            segCenter
        }
        val targetScroll = (effectiveCenter - viewportWidthPx * 0.5f)
            .roundToInt()
            .coerceIn(0, resolvedMaxScroll)
        if (abs(targetScroll - scrollState.value) <= 2) return@LaunchedEffect
        if (reduceMotion) {
            scrollState.scrollTo(targetScroll)
        } else {
            scrollState.animateScrollTo(
                value = targetScroll,
                animationSpec = tween(
                    durationMillis = 280,
                    easing = LucianMotionTokens.Ease
                )
            )
        }
    }

    val pillColor = fluent.accent
    val pillRowModifier = Modifier
        .let { if (scrollable) it else it.fillMaxWidth() }
        .let { if (fixedHeight != null) it.fillMaxHeight() else it }
        .onSizeChanged { rowContentWidthPx = it.width }
        .drawBehind {
            val drawLeft: Float
            val drawRight: Float
            val continuousProvider = continuousPagePositionProvider
            var usedContinuous = false
            var contLeft = Float.NaN
            var contRight = Float.NaN
            if (continuousProvider != null && segments.size >= 2) {
                val pos = continuousProvider().coerceIn(0f, (segments.size - 1).toFloat())
                val lower = floor(pos).toInt().coerceIn(0, segments.size - 1)
                val upper = (lower + 1).coerceIn(0, segments.size - 1)
                val frac = (pos - lower.toFloat()).coerceIn(0f, 1f)
                val l0 = segLeftPx.getOrNull(lower) ?: Float.NaN
                val r0 = segRightPx.getOrNull(lower) ?: Float.NaN
                val l1 = segLeftPx.getOrNull(upper) ?: Float.NaN
                val r1 = segRightPx.getOrNull(upper) ?: Float.NaN
                val boundsValid = !l0.isNaN() && !r0.isNaN() && r0 > l0 &&
                    !l1.isNaN() && !r1.isNaN() && r1 > l1
                if (boundsValid && (abs(pos - safeSelected.toFloat()) > 0.002f || prevSelectedIndex != safeSelected)) {
                    contLeft = l0 + (l1 - l0) * frac
                    contRight = r0 + (r1 - r0) * frac
                    usedContinuous = true
                }
            }
            if (usedContinuous) {
                drawLeft = contLeft
                drawRight = contRight
            } else if (hasSnappedInitial) {
                drawLeft = pillLeft.value
                drawRight = pillRight.value
            } else {
                drawLeft = segLeftPx.getOrNull(safeSelected) ?: Float.NaN
                drawRight = segRightPx.getOrNull(safeSelected) ?: Float.NaN
            }
            if (!drawLeft.isNaN() && !drawRight.isNaN() && drawRight > drawLeft) {
                val left = minOf(drawLeft, drawRight)
                val width = (maxOf(drawLeft, drawRight) - left).coerceAtLeast(1f)
                val cornerPx = 11.dp.toPx()
                drawRoundRect(
                    color = pillColor,
                    topLeft = Offset(left, 0f),
                    size = Size(width, size.height),
                    cornerRadius = CornerRadius(cornerPx, cornerPx)
                )
            }
        }
        .selectableGroup()

    val minSegHeight = if (compact) 36.dp else 40.dp
    val segHorizontalPad = when {
        scrollable && compact -> 11.dp
        scrollable -> 13.dp
        compact -> 6.dp
        else -> 8.dp
    }

    val containerModifier = modifier
        .let { if (fixedHeight != null) it.height(fixedHeight) else it }
        .clip(SegmentedCapsuleShape)
        .background(fluent.sunken)
        .border(1.dp, fluent.border, SegmentedCapsuleShape)
        .padding(3.dp)

    Box(modifier = containerModifier) {
        val trackHostModifier = if (scrollable) {
            Modifier
                .fillMaxWidth()
                .let { if (fixedHeight != null) it.fillMaxHeight() else it }
                .clip(SegmentedPillShape)
                .onSizeChanged { viewportWidthPx = it.width }
                .horizontalScroll(scrollState)
        } else {
            Modifier
                .fillMaxWidth()
                .let { if (fixedHeight != null) it.fillMaxHeight() else it }
                .clip(SegmentedPillShape)
        }

        Box(modifier = trackHostModifier) {
            Row(
                modifier = pillRowModifier,
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                segments.forEachIndexed { index, segment ->
                    val isSelected = index == safeSelected
                    val interactionSource = remember(segment.key) { MutableInteractionSource() }
                    val labelColor by animateColorAsState(
                        targetValue = if (isSelected) fluent.onAccent else fluent.textSecondary,
                        animationSpec = LucianMotionTokens.tweenOrInstant(
                            durationMillis = 180,
                            easing = LucianMotionTokens.Ease,
                            reduceMotion = reduceMotion
                        ),
                        label = "segmentedTabLabelColor"
                    )
                    val subtitleColor by animateColorAsState(
                        targetValue = if (isSelected) {
                            fluent.onAccent.copy(alpha = 0.88f)
                        } else {
                            fluent.textTertiary
                        },
                        animationSpec = LucianMotionTokens.tweenOrInstant(
                            durationMillis = 180,
                            easing = LucianMotionTokens.Ease,
                            reduceMotion = reduceMotion
                        ),
                        label = "segmentedTabSubtitleColor"
                    )
                    val segModifier = Modifier
                        .let { if (scrollable) it else it.weight(1f) }
                        .let { if (fixedHeight != null) it.fillMaxHeight() else it.heightIn(min = minSegHeight) }
                        .clip(SegmentedPillShape)
                        .onGloballyPositioned { coords ->
                            if (index < segCoords.size) {
                                segCoords[index] = if (coords.isAttached) coords else null
                            }
                            if (coords.isAttached) {
                                val left = coords.positionInParent().x
                                val right = left + coords.size.width.toFloat()
                                if (index < segLeftPx.size && right > left) {
                                    val oldLeft = segLeftPx[index]
                                    val oldRight = segRightPx[index]
                                    val changed = oldLeft.isNaN() ||
                                        oldRight.isNaN() ||
                                        abs(oldLeft - left) > 0.5f ||
                                        abs(oldRight - right) > 0.5f
                                    if (changed) {
                                        segLeftPx[index] = left
                                        segRightPx[index] = right
                                        if (index == latestSelectedIndex) {
                                            boundsNonce += 1
                                        }
                                    }
                                }
                            }
                        }
                        .selectable(
                            selected = isSelected,
                            interactionSource = interactionSource,
                            indication = null,
                            role = Role.Tab,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                val center = segCoords
                                    .getOrNull(index)
                                    ?.takeIf { it.isAttached }
                                    ?.boundsInRoot()
                                    ?.center
                                    ?: Offset.Unspecified
                                onSegmentSelectedWithCenterInRoot?.invoke(index, center)
                                onSelectIndex(index)
                            }
                        )
                        .padding(
                            horizontal = segHorizontalPad,
                            vertical = when {
                                fixedHeight != null -> 0.dp
                                segment.subtitle != null -> 4.dp
                                else -> 6.dp
                            }
                        )

                    Column(
                        modifier = segModifier,
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            if (segment.accentDotColor != null) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(segment.accentDotColor)
                                        .let { dotMod ->
                                            if (isSelected) {
                                                dotMod.border(
                                                    width = 1.dp,
                                                    color = fluent.onAccent.copy(alpha = 0.65f),
                                                    shape = CircleShape
                                                )
                                            } else {
                                                dotMod
                                            }
                                        }
                                )
                            }
                            val labelModifier = if (!scrollable && (segment.badgeCount != null || segment.showModifiedDot)) {
                                Modifier.weight(1f, fill = false)
                            } else {
                                Modifier
                            }
                            Text(
                                text = segment.label,
                                modifier = labelModifier,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontSize = if (compact) 12.sp else 12.5.sp,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                                ),
                                color = labelColor,
                                maxLines = 1,
                                softWrap = !scrollable && fixedHeight == null,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (segment.showModifiedDot) {
                                Box(
                                    modifier = Modifier
                                        .size(5.dp)
                                        .clip(CircleShape)
                                        .background(if (isSelected) fluent.onAccent else fluent.accent)
                                )
                            }
                            if (segment.badgeCount != null) {
                                val badgeBg = if (isSelected) {
                                    fluent.onAccent.copy(alpha = 0.20f)
                                } else {
                                    fluent.surfaceElevated
                                }
                                val badgeFg = if (isSelected) fluent.onAccent else fluent.textSecondary
                                Box(
                                    modifier = Modifier
                                        .height(18.dp)
                                        .clip(SegmentedBadgeShape)
                                        .background(badgeBg)
                                        .padding(horizontal = 5.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = segment.badgeCount.toString(),
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontSize = 10.sp,
                                            lineHeight = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            fontFeatureSettings = "tnum"
                                        ),
                                        color = badgeFg,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Clip
                                    )
                                }
                            }
                        }
                        if (!segment.subtitle.isNullOrBlank()) {
                            Text(
                                text = segment.subtitle,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 10.sp,
                                    lineHeight = 12.sp,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                    fontFeatureSettings = "tnum"
                                ),
                                color = subtitleColor,
                                maxLines = 1,
                                softWrap = !scrollable && fixedHeight == null,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun <T> DirectionalContentTransition(
    targetState: T,
    orderSelector: (T) -> Int,
    modifier: Modifier = Modifier,
    slideDistance: Dp = 32.dp,
    label: String = "directionalContent",
    content: @Composable AnimatedContentScope.(T) -> Unit
) {
    val reduceMotion = LocalReduceMotion.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val density = LocalDensity.current
    val slidePx = with(density) { slideDistance.roundToPx() }
    val exitSlidePx = (slidePx * 0.65f).roundToInt()

    AnimatedContent(
        targetState = targetState,
        modifier = modifier,
        label = label,
        transitionSpec = {
            if (reduceMotion) {
                (fadeIn(tween(durationMillis = 110, easing = LucianMotionTokens.Ease)) togetherWith
                    fadeOut(tween(durationMillis = 90, easing = LucianMotionTokens.Ease)))
                    .using(SizeTransform(clip = false))
            } else {
                val initialOrder = orderSelector(initialState)
                val targetOrder = orderSelector(targetState)
                val rawDir = when {
                    targetOrder > initialOrder -> 1
                    targetOrder < initialOrder -> -1
                    else -> 0
                }
                val dir = if (isRtl) -rawDir else rawDir
                if (dir == 0) {
                    (fadeIn(tween(durationMillis = 200, easing = LucianMotionTokens.Ease)) togetherWith
                        fadeOut(tween(durationMillis = 160, easing = LucianMotionTokens.Ease)))
                        .using(SizeTransform(clip = false))
                } else {
                    (slideInHorizontally(
                        animationSpec = tween(durationMillis = 280, easing = LucianMotionTokens.Ease),
                        initialOffsetX = { dir * slidePx }
                    ) + fadeIn(
                        animationSpec = tween(durationMillis = 240, easing = LucianMotionTokens.Ease)
                    ) togetherWith
                        slideOutHorizontally(
                            animationSpec = tween(durationMillis = 200, easing = LucianMotionTokens.Ease),
                            targetOffsetX = { -dir * exitSlidePx }
                        ) + fadeOut(
                            animationSpec = tween(durationMillis = 180, easing = LucianMotionTokens.Ease)
                        )).using(SizeTransform(clip = false))
                }
            }
        },
        content = content
    )
}

@Composable
fun FluentExpandableSection(
    visible: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable AnimatedVisibilityScope.() -> Unit
) {
    val reduceMotion = LocalReduceMotion.current
    val enter = remember(reduceMotion) {
        if (reduceMotion) {
            EnterTransition.None
        } else {
            expandVertically(
                animationSpec = tween(durationMillis = 260, easing = LucianMotionTokens.Ease)
            ) + fadeIn(
                animationSpec = tween(durationMillis = 200, easing = LucianMotionTokens.Ease)
            )
        }
    }
    val exit = remember(reduceMotion) {
        if (reduceMotion) {
            ExitTransition.None
        } else {
            shrinkVertically(
                animationSpec = tween(durationMillis = 220, easing = LucianMotionTokens.Ease)
            ) + fadeOut(
                animationSpec = tween(durationMillis = 150, easing = LucianMotionTokens.Ease)
            )
        }
    }
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = enter,
        exit = exit,
        content = content
    )
}

@Composable
fun LazyItemScope.lucianAnimateItem(): Modifier {
    if (LocalReduceMotion.current) return Modifier
    return Modifier.animateItem(
        fadeInSpec = tween(durationMillis = 220, easing = LucianMotionTokens.Ease),
        placementSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow,
            visibilityThreshold = IntOffset.VisibilityThreshold
        ),
        fadeOutSpec = tween(durationMillis = 160, easing = LucianMotionTokens.Ease)
    )
}

@Composable
fun LazyGridItemScope.lucianAnimateGridItem(): Modifier {
    if (LocalReduceMotion.current) return Modifier
    return Modifier.animateItem(
        fadeInSpec = tween(durationMillis = 220, easing = LucianMotionTokens.Ease),
        placementSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow,
            visibilityThreshold = IntOffset.VisibilityThreshold
        ),
        fadeOutSpec = tween(durationMillis = 160, easing = LucianMotionTokens.Ease)
    )
}
