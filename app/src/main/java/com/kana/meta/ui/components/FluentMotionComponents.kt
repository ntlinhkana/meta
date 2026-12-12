package com.kana.meta.ui.components

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.kana.meta.R
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalTabActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

@OptIn(ExperimentalSharedTransitionApi::class)
val LocalSharedTransitionScope = compositionLocalOf<SharedTransitionScope?> { null }

val LocalAnimatedVisibilityScope = compositionLocalOf<AnimatedVisibilityScope?> { null }

val LocalSharedCoverGalleryId = compositionLocalOf<Int> { -1 }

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
    val activeSharedId = LocalSharedCoverGalleryId.current
    if (!enabled || galleryId <= 0 || galleryId != activeSharedId || !LocalTabActive.current) {
        return@composed this
    }
    val sharedScope = LocalSharedTransitionScope.current ?: return@composed this
    val animScope = LocalAnimatedVisibilityScope.current ?: return@composed this
    with(sharedScope) {
        this@composed.sharedBounds(
            sharedContentState = rememberSharedContentState(key = "gallery_cover_$galleryId"),
            animatedVisibilityScope = animScope,
            boundsTransform = { _, _ ->
                tween(durationMillis = 220, easing = FastOutSlowInEasing)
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

fun Modifier.animateTopChromeFade(): Modifier = composed {
    val animScope = LocalAnimatedVisibilityScope.current ?: return@composed this
    with(animScope) {
        this@composed.animateEnterExit(
            enter = fadeIn(tween(150, easing = FastOutSlowInEasing)),
            exit = fadeOut(tween(110, easing = FastOutSlowInEasing))
        )
    }
}

fun Modifier.animateBottomChromeSlide(): Modifier = composed {
    val animScope = LocalAnimatedVisibilityScope.current ?: return@composed this
    with(animScope) {
        this@composed.animateEnterExit(
            enter = slideInVertically(tween(180, easing = FastOutSlowInEasing)) { it } +
                fadeIn(tween(140, easing = FastOutSlowInEasing)),
            exit = slideOutVertically(tween(150, easing = FastOutSlowInEasing)) { it } +
                fadeOut(tween(110, easing = FastOutSlowInEasing))
        )
    }
}

fun Modifier.animateEndFabSlide(): Modifier = composed {
    val animScope = LocalAnimatedVisibilityScope.current ?: return@composed this
    with(animScope) {
        this@composed.animateEnterExit(
            enter = slideInHorizontally(tween(180, easing = FastOutSlowInEasing)) { it + 96 } +
                fadeIn(tween(140, easing = FastOutSlowInEasing)),
            exit = slideOutHorizontally(tween(140, easing = FastOutSlowInEasing)) { it + 96 } +
                fadeOut(tween(110, easing = FastOutSlowInEasing))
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
    val interactionSource = remember { MutableInteractionSource() }
    val scaleAnim = remember { Animatable(1f) }
    val burstProgress = remember { Animatable(0f) }
    var prevFavorite by remember { mutableStateOf(isFavorite) }
    var showBurst by remember { mutableStateOf(false) }

    LaunchedEffect(isFavorite) {
        if (isFavorite != prevFavorite) {
            val favoriting = isFavorite
            prevFavorite = isFavorite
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
            painter = painterResource(if (isFavorite) R.drawable.ic_favorite else R.drawable.ic_favorite_border),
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

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer { alpha = overlayAlpha.value }
    ) {
        val origin = if (originOffset == Offset.Zero) {
            Offset(size.width / 2f, size.height - 44.dp.toPx())
        } else {
            originOffset
        }
        val maxRadius = hypot(
            maxOf(origin.x, size.width - origin.x).toDouble(),
            maxOf(origin.y, size.height - origin.y).toDouble()
        ).toFloat().coerceAtLeast(1f)
        val currentRadius = (26.dp.toPx() + maxRadius * radiusProgress.value).coerceAtLeast(1f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    fluent.accent.copy(alpha = 0.94f),
                    fluent.accentSecondary.copy(alpha = 0.88f),
                    fluent.canvas.copy(alpha = 0.82f)
                ),
                center = origin,
                radius = currentRadius
            ),
            radius = currentRadius,
            center = origin
        )
    }
}

@Composable
private fun rememberFluentShimmerBrush(): Brush {
    val fluent = LocalFluentColors.current
    val active = LocalTabActive.current
    val base = fluent.sunken
    val highlight = fluent.accent.copy(alpha = if (fluent.isDark) 0.14f else 0.10f)
    if (!active) {
        return Brush.linearGradient(colors = listOf(base, base))
    }
    val transition = rememberInfiniteTransition(label = "fluentShimmer")
    val shift by transition.animateFloat(
        initialValue = -320f,
        targetValue = 980f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1250, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "shimmerShift"
    )
    return Brush.linearGradient(
        colors = listOf(base, highlight, base),
        start = Offset(shift, shift * 0.45f),
        end = Offset(shift + 340f, shift * 0.45f + 260f)
    )
}

@Composable
fun FluentGalleryGridShimmer(
    columns: Int,
    modifier: Modifier = Modifier,
    itemCount: Int = 8,
    contentPadding: PaddingValues = PaddingValues(12.dp)
) {
    val fluent = LocalFluentColors.current
    val shimmerBrush = rememberFluentShimmerBrush()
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
                        .background(shimmerBrush)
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
                            .background(shimmerBrush)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.92f)
                            .height(13.dp)
                            .clip(SkeletonBarShape)
                            .background(shimmerBrush)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.68f)
                            .height(12.dp)
                            .clip(SkeletonBarShape)
                            .background(shimmerBrush)
                    )
                }
            }
        }
    }
}

@Composable
fun FluentDetailSkeleton(modifier: Modifier = Modifier) {
    val fluent = LocalFluentColors.current
    val shimmerBrush = rememberFluentShimmerBrush()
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
                    .background(shimmerBrush)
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
                        .background(shimmerBrush)
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.75f)
                        .height(16.dp)
                        .clip(SkeletonBarShape)
                        .background(shimmerBrush)
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.45f)
                        .height(14.dp)
                        .clip(SkeletonBarShape)
                        .background(shimmerBrush)
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.60f)
                        .height(22.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(shimmerBrush)
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
                .clip(SkeletonCardShape)
                .background(shimmerBrush)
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
                        .background(shimmerBrush)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeat(3) {
                        Box(
                            modifier = Modifier
                                .width(78.dp)
                                .height(26.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(shimmerBrush)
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
    val shimmerBrush = rememberFluentShimmerBrush()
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
                        .background(shimmerBrush)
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
                            .background(shimmerBrush)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.90f)
                            .height(11.dp)
                            .clip(SkeletonBarShape)
                            .background(shimmerBrush)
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
    val pulse = if (active) {
        val inf = rememberInfiniteTransition(label = "emptyEmblem_${kind.name}")
        inf.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2200, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "emptyPulse"
        ).value
    } else {
        0.5f
    }

    val icon = when (kind) {
        FluentEmptyKind.HOME_OFFLINE -> Icons.Rounded.Explore
        FluentEmptyKind.FAVORITES -> Icons.Rounded.Favorite
        FluentEmptyKind.DOWNLOADED -> Icons.Rounded.FolderZip
        FluentEmptyKind.SEARCH_TAGS_HISTORY -> Icons.Rounded.Search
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
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val outerR = size.minDimension * (0.42f + 0.04f * pulse)
            val midR = size.minDimension * 0.31f
            drawCircle(
                color = tint.copy(alpha = 0.08f + 0.05f * pulse),
                radius = outerR,
                center = Offset(cx, cy)
            )
            drawCircle(
                color = tint.copy(alpha = 0.22f),
                radius = outerR,
                center = Offset(cx, cy),
                style = Stroke(width = 1.25.dp.toPx())
            )
            drawCircle(
                color = fluent.surfaceElevated,
                radius = midR,
                center = Offset(cx, cy)
            )
            drawCircle(
                color = fluent.borderStrong,
                radius = midR,
                center = Offset(cx, cy),
                style = Stroke(width = 1.dp.toPx())
            )
        }
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(32.dp)
        )
        if (kind == FluentEmptyKind.SEARCH_TAGS_HISTORY) {
            Icon(
                imageVector = Icons.Rounded.BookmarkBorder,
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
