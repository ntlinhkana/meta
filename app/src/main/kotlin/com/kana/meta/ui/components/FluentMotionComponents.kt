package com.kana.meta.ui.components

import android.annotation.SuppressLint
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
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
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
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Search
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kana.meta.R
import com.kana.meta.ui.theme.DesignBookmarkMotionTokens
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LocalTabActive
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

@OptIn(ExperimentalSharedTransitionApi::class)
val LocalSharedTransitionScope = compositionLocalOf<SharedTransitionScope?> { null }

val LocalAnimatedVisibilityScope = compositionLocalOf<AnimatedVisibilityScope?> { null }

val LocalSharedCoverGalleryId = compositionLocalOf<Int> { 0 }

val LocalSharedCoverClearer = compositionLocalOf<() -> Unit> { {} }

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

@SuppressLint("ModifierFactoryExtensionFunction")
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

@SuppressLint("ModifierFactoryExtensionFunction")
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

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.metaSharedGalleryCover(
    galleryId: Int,
    enabled: Boolean = true
): Modifier {
    if (!enabled || galleryId <= 0 || !LocalTabActive.current || LocalReduceMotion.current) {
        return this
    }
    val activeSharedId = LocalSharedCoverGalleryId.current
    if (activeSharedId != 0 && activeSharedId != galleryId) {
        return this
    }
    val sharedScope = LocalSharedTransitionScope.current ?: return this
    val animScope = LocalAnimatedVisibilityScope.current ?: return this
    return with(sharedScope) {
        this@metaSharedGalleryCover.sharedElement(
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
@Composable
fun Modifier.renderAboveSharedCoverOverlay(
    enabled: Boolean = true,
    zIndex: Float = 2f
): Modifier {
    if (!enabled) return this
    val sharedScope = LocalSharedTransitionScope.current ?: return this
    return with(sharedScope) {
        this@renderAboveSharedCoverOverlay.renderInSharedTransitionScopeOverlay(
            zIndexInOverlay = zIndex
        )
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.renderTopChromeAboveSharedCover(
    enabled: Boolean = true,
    zIndex: Float = 2f
): Modifier {
    if (!enabled) return this
    val sharedScope = LocalSharedTransitionScope.current ?: return this
    val animScope = LocalAnimatedVisibilityScope.current
    return with(sharedScope) {
        this@renderTopChromeAboveSharedCover.renderInSharedTransitionScopeOverlay(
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
            } else if (favoriting) {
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
private fun rememberFluentShimmerShiftState(): State<Float> {
    val active = LocalTabActive.current
    val reduceMotion = LocalReduceMotion.current
    if (!active || reduceMotion) {
        return remember { mutableFloatStateOf(Float.NaN) }
    }
    val transition = rememberInfiniteTransition(label = "fluentShimmer")
    return transition.animateFloat(
        initialValue = -320f,
        targetValue = 980f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1250, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "shimmerShift"
    )
}

private fun Modifier.fluentShimmerBackground(
    shiftState: State<Float>,
    baseColor: Color,
    highlightColor: Color
): Modifier = drawWithCache {
    val brush = Brush.linearGradient(
        colors = listOf(baseColor, highlightColor, baseColor),
        start = Offset.Zero,
        end = Offset(340f, 260f)
    )
    onDrawBehind {
        val shift = shiftState.value
        if (shift.isNaN()) {
            drawRect(color = baseColor)
        } else {
            drawRect(color = baseColor)
            translate(left = shift, top = shift * 0.45f) {
                drawRect(
                    brush = brush,
                    topLeft = Offset(-shift, -shift * 0.45f),
                    size = size
                )
            }
        }
    }
}

@Composable
fun FluentGalleryGridShimmer(
    columns: Int,
    modifier: Modifier = Modifier,
    itemCount: Int = 8,
    contentPadding: PaddingValues = PaddingValues(12.dp)
) {
    val fluent = LocalFluentColors.current
    val shimmerShift = rememberFluentShimmerShiftState()
    val shimmerBase = fluent.sunken
    val shimmerHighlight = fluent.accent.copy(alpha = if (fluent.isDark) 0.14f else 0.10f)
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
                        .fluentShimmerBackground(shimmerShift, shimmerBase, shimmerHighlight)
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
                            .fluentShimmerBackground(shimmerShift, shimmerBase, shimmerHighlight)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.92f)
                            .height(13.dp)
                            .clip(SkeletonBarShape)
                            .fluentShimmerBackground(shimmerShift, shimmerBase, shimmerHighlight)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.68f)
                            .height(12.dp)
                            .clip(SkeletonBarShape)
                            .fluentShimmerBackground(shimmerShift, shimmerBase, shimmerHighlight)
                    )
                }
            }
        }
    }
}

@Composable
fun FluentDetailSkeleton(modifier: Modifier = Modifier) {
    val fluent = LocalFluentColors.current
    val shimmerShift = rememberFluentShimmerShiftState()
    val shimmerBase = fluent.sunken
    val shimmerHighlight = fluent.accent.copy(alpha = if (fluent.isDark) 0.14f else 0.10f)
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
                    .fluentShimmerBackground(shimmerShift, shimmerBase, shimmerHighlight)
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
                        .fluentShimmerBackground(shimmerShift, shimmerBase, shimmerHighlight)
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.75f)
                        .height(16.dp)
                        .clip(SkeletonBarShape)
                        .fluentShimmerBackground(shimmerShift, shimmerBase, shimmerHighlight)
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.45f)
                        .height(14.dp)
                        .clip(SkeletonBarShape)
                        .fluentShimmerBackground(shimmerShift, shimmerBase, shimmerHighlight)
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.60f)
                        .height(22.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .fluentShimmerBackground(shimmerShift, shimmerBase, shimmerHighlight)
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
                .clip(SkeletonCardShape)
                .fluentShimmerBackground(shimmerShift, shimmerBase, shimmerHighlight)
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
                        .fluentShimmerBackground(shimmerShift, shimmerBase, shimmerHighlight)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeat(3) {
                        Box(
                            modifier = Modifier
                                .width(78.dp)
                                .height(26.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .fluentShimmerBackground(shimmerShift, shimmerBase, shimmerHighlight)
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
    val shimmerShift = rememberFluentShimmerShiftState()
    val shimmerBase = fluent.sunken
    val shimmerHighlight = fluent.accent.copy(alpha = if (fluent.isDark) 0.14f else 0.10f)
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
                        .fluentShimmerBackground(shimmerShift, shimmerBase, shimmerHighlight)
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
                            .fluentShimmerBackground(shimmerShift, shimmerBase, shimmerHighlight)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.90f)
                            .height(11.dp)
                            .clip(SkeletonBarShape)
                            .fluentShimmerBackground(shimmerShift, shimmerBase, shimmerHighlight)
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
    val active = LocalTabActive.current && !LocalReduceMotion.current
    val pulseState: State<Float> = if (active) {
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
