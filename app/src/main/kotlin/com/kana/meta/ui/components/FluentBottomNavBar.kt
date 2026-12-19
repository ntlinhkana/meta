package com.kana.meta.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kana.meta.R
import com.kana.meta.ui.theme.DesignBookmarkMotionTokens
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlin.math.abs
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

val FluentBottomBarRowHeight: Dp = 58.dp
val FluentBottomBarCradleProtrusion: Dp = 16.dp
val FluentBottomBarContentClearance: Dp = 74.dp

enum class MainShellTab(
    val label: String,
    @param:DrawableRes val iconRes: Int
) {
    HOME("Home", R.drawable.ic_meta_home),
    FAVORITE("Favorite", R.drawable.ic_favorite),
    DOWNLOADED("Downloaded", R.drawable.ic_meta_download),
    SETTINGS("Settings", R.drawable.ic_settings)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun rememberMainShellNavBarInset(): Dp {
    val visible = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val ignoring = WindowInsets.navigationBarsIgnoringVisibility.asPaddingValues().calculateBottomPadding()
    return maxOf(visible, ignoring)
}

@Composable
fun rememberMainShellBottomPadding(extra: Dp = 0.dp): Dp {
    val navInset = rememberMainShellNavBarInset()
    return FluentBottomBarContentClearance + navInset + extra
}

@Composable
fun FluentBottomNavBar(
    activeTab: MainShellTab,
    onSelectTab: (MainShellTab) -> Unit,
    onRandomClick: () -> Unit,
    modifier: Modifier = Modifier,
    onRandomLongClick: (() -> Unit)? = null,
    onTabLongClick: ((MainShellTab) -> Unit)? = null,
    onTabIconBoundsInRoot: ((MainShellTab, Rect) -> Unit)? = null,
    isRollingRandom: Boolean = false,
    rollTriggerNonce: Int = 0
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val layoutDirection = LocalLayoutDirection.current
    val insetXPx = with(density) { 6.dp.toPx() }
    val navBarInset = rememberMainShellNavBarInset()
    val horizontalNavPadding = WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal).asPaddingValues()
    val navStartDp = horizontalNavPadding.calculateStartPadding(layoutDirection)
    val navEndDp = horizontalNavPadding.calculateEndPadding(layoutDirection)
    val navStartPx = with(density) { navStartDp.toPx() }
    val navEndPx = with(density) { navEndDp.toPx() }
    val windowWidthDp = with(density) { LocalWindowInfo.current.containerSize.width.toDp() }
    val usableWidthDp = (windowWidthDp - navStartDp - navEndDp).coerceAtLeast(0.dp)
    val centerSpacerWidth = if (usableWidthDp > 0.dp && usableWidthDp <= 360.dp) 60.dp else 72.dp
    val totalHeight = FluentBottomBarCradleProtrusion + FluentBottomBarRowHeight + navBarInset
    val pillColor = fluent.accentContainer.copy(alpha = 0.72f)

    val tabCount = MainShellTab.entries.size
    val tabLeftPx = remember { FloatArray(tabCount) { Float.NaN } }
    val tabRightPx = remember { FloatArray(tabCount) { Float.NaN } }
    var activeBoundsNonce by remember { mutableIntStateOf(0) }
    val currentActiveTabState = rememberUpdatedState(activeTab)
    val edgeA = remember { Animatable(0f) }
    val edgeB = remember { Animatable(0f) }
    var prevTabOrdinal by remember { mutableIntStateOf(activeTab.ordinal) }
    var lastTravelDir by remember { mutableIntStateOf(1) }
    var pillInFlight by remember { mutableStateOf(false) }
    var hasSnappedInitial by remember { mutableStateOf(false) }

    val recordTabBounds: (MainShellTab, LayoutCoordinates) -> Unit = remember {
        { tab, coords ->
            if (coords.isAttached) {
                val idx = tab.ordinal
                val left = coords.positionInParent().x
                val right = left + coords.size.width.toFloat()
                if (right > left) {
                    val oldLeft = tabLeftPx[idx]
                    val oldRight = tabRightPx[idx]
                    val changed = oldLeft.isNaN() ||
                        oldRight.isNaN() ||
                        abs(oldLeft - left) > 0.5f ||
                        abs(oldRight - right) > 0.5f
                    if (changed) {
                        tabLeftPx[idx] = left
                        tabRightPx[idx] = right
                        if (tab == currentActiveTabState.value) {
                            activeBoundsNonce += 1
                        }
                    }
                }
            }
        }
    }

    LaunchedEffect(activeTab, activeBoundsNonce, reduceMotion, insetXPx) {
        val idx = activeTab.ordinal
        val rawLeft = tabLeftPx[idx]
        val rawRight = tabRightPx[idx]
        if (rawLeft.isNaN() || rawRight.isNaN() || rawRight <= rawLeft) {
            return@LaunchedEffect
        }
        val maxInset = ((rawRight - rawLeft) * 0.25f).coerceAtLeast(0f)
        val effectiveInset = insetXPx.coerceAtMost(maxInset)
        val targetLeft = rawLeft + effectiveInset
        val targetRight = rawRight - effectiveInset

        val isIdleSameTab = idx == prevTabOrdinal &&
            !edgeA.isRunning &&
            !edgeB.isRunning &&
            !pillInFlight
        if (!hasSnappedInitial || reduceMotion || isIdleSameTab) {
            pillInFlight = false
            edgeA.snapTo(targetLeft)
            edgeB.snapTo(targetRight)
            hasSnappedInitial = true
            prevTabOrdinal = idx
        } else {
            val currentCenter = (edgeA.value + edgeB.value) * 0.5f
            val targetCenter = (targetLeft + targetRight) * 0.5f
            val movingRight = if (abs(targetCenter - currentCenter) > 0.5f) {
                targetCenter > currentCenter
            } else {
                lastTravelDir > 0
            }
            lastTravelDir = if (movingRight) 1 else -1
            prevTabOrdinal = idx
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
            val specA = if (movingRight) trailSpec else leadSpec
            val specB = if (movingRight) leadSpec else trailSpec
            coroutineScope {
                launch {
                    edgeA.animateTo(targetValue = targetLeft, animationSpec = specA)
                }
                launch {
                    edgeB.animateTo(targetValue = targetRight, animationSpec = specB)
                }
            }
            pillInFlight = false
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(totalHeight),
        contentAlignment = Alignment.BottomCenter
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(FluentBottomBarRowHeight + navBarInset)
                .align(Alignment.BottomCenter)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        ) {
            Spacer(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val w = size.width
                        val h = size.height + 4.dp.toPx()
                        val safeSpan = (w - navStartPx - navEndPx).coerceAtLeast(0f)
                        val centerX = navStartPx + safeSpan / 2f
                        val cradleHalf = 46.dp.toPx().coerceAtMost(safeSpan / 2f)
                        val cradleDepth = 22.dp.toPx()

                        val fillPath = Path().apply {
                            moveTo(0f, 0f)
                            lineTo(centerX - cradleHalf, 0f)
                            cubicTo(
                                centerX - cradleHalf * 0.62f, 0f,
                                centerX - cradleHalf * 0.45f, cradleDepth,
                                centerX, cradleDepth
                            )
                            cubicTo(
                                centerX + cradleHalf * 0.45f, cradleDepth,
                                centerX + cradleHalf * 0.62f, 0f,
                                centerX + cradleHalf, 0f
                            )
                            lineTo(w, 0f)
                            lineTo(w, h)
                            lineTo(0f, h)
                            close()
                        }

                        val strokePath = Path().apply {
                            moveTo(0f, 0.5f)
                            lineTo(centerX - cradleHalf, 0.5f)
                            cubicTo(
                                centerX - cradleHalf * 0.62f, 0.5f,
                                centerX - cradleHalf * 0.45f, cradleDepth + 0.5f,
                                centerX, cradleDepth + 0.5f
                            )
                            cubicTo(
                                centerX + cradleHalf * 0.45f, cradleDepth + 0.5f,
                                centerX + cradleHalf * 0.62f, 0.5f,
                                centerX + cradleHalf, 0.5f
                            )
                            lineTo(w, 0.5f)
                        }
                        val strokeStyle = Stroke(width = 1.dp.toPx(), cap = StrokeCap.Round)

                        onDrawBehind {
                            drawPath(path = fillPath, color = fluent.navBarBg)
                            drawPath(path = strokePath, color = fluent.navBarStroke, style = strokeStyle)
                        }
                    }
            )

            if (navBarInset > 0.dp) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(navBarInset + 2.dp)
                        .background(fluent.navBarBg)
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(FluentBottomBarRowHeight)
                    .align(Alignment.TopCenter)
                    .padding(horizontalNavPadding)
                    .padding(horizontal = 6.dp)
                    .drawWithCache {
                        val centerX = size.width / 2f
                        val cradleHalf = 46.dp.toPx().coerceAtMost(centerX)
                        val cradleDepth = 22.dp.toPx()
                        val strokeInset = 1.dp.toPx()
                        val horizontalPad = 6.dp.toPx()
                        val cradleBodyPath = Path().apply {
                            moveTo(-horizontalPad, strokeInset)
                            lineTo(centerX - cradleHalf, strokeInset)
                            cubicTo(
                                centerX - cradleHalf * 0.62f, strokeInset,
                                centerX - cradleHalf * 0.45f, cradleDepth + strokeInset,
                                centerX, cradleDepth + strokeInset
                            )
                            cubicTo(
                                centerX + cradleHalf * 0.45f, cradleDepth + strokeInset,
                                centerX + cradleHalf * 0.62f, strokeInset,
                                centerX + cradleHalf, strokeInset
                            )
                            lineTo(size.width + horizontalPad, strokeInset)
                            lineTo(size.width + horizontalPad, size.height)
                            lineTo(-horizontalPad, size.height)
                            close()
                        }
                        val cradleCenterY = 10.dp.toPx()
                        val cradleRadius = 30.dp.toPx()
                        val cradleCutoutPath = Path().apply {
                            addOval(
                                Rect(
                                    left = centerX - cradleRadius,
                                    top = cradleCenterY - cradleRadius,
                                    right = centerX + cradleRadius,
                                    bottom = cradleCenterY + cradleRadius
                                )
                            )
                        }
                        val pillTopPx = 4.dp.toPx()
                        val pillHeightPx = (size.height - 8.dp.toPx()).coerceAtLeast(0f)
                        val pillCornerPx = 14.dp.toPx()
                        val pillCornerRadius = CornerRadius(pillCornerPx, pillCornerPx)

                        onDrawBehind {
                            val a = edgeA.value
                            val b = edgeB.value
                            val left = minOf(a, b)
                            val width = abs(b - a)
                            if (width > 1f && pillHeightPx > 0f) {
                                clipPath(path = cradleBodyPath, clipOp = ClipOp.Intersect) {
                                    clipPath(path = cradleCutoutPath, clipOp = ClipOp.Difference) {
                                        drawRoundRect(
                                            color = pillColor,
                                            topLeft = Offset(left, pillTopPx),
                                            size = Size(width, pillHeightPx),
                                            cornerRadius = pillCornerRadius
                                        )
                                    }
                                }
                            }
                        }
                    },
                verticalAlignment = Alignment.CenterVertically
            ) {
                BottomNavTabItem(
                    tab = MainShellTab.HOME,
                    selected = activeTab == MainShellTab.HOME,
                    onClick = { onSelectTab(MainShellTab.HOME) },
                    onLongClick = onTabLongClick?.let { cb -> { cb(MainShellTab.HOME) } },
                    onIconBoundsInRoot = onTabIconBoundsInRoot?.let { cb -> { rect -> cb(MainShellTab.HOME, rect) } },
                    modifier = Modifier
                        .weight(1f)
                        .onPlaced { recordTabBounds(MainShellTab.HOME, it) }
                )
                BottomNavTabItem(
                    tab = MainShellTab.FAVORITE,
                    selected = activeTab == MainShellTab.FAVORITE,
                    onClick = { onSelectTab(MainShellTab.FAVORITE) },
                    onLongClick = onTabLongClick?.let { cb -> { cb(MainShellTab.FAVORITE) } },
                    onIconBoundsInRoot = onTabIconBoundsInRoot?.let { cb -> { rect -> cb(MainShellTab.FAVORITE, rect) } },
                    modifier = Modifier
                        .weight(1f)
                        .onPlaced { recordTabBounds(MainShellTab.FAVORITE, it) }
                )
                Spacer(Modifier.width(centerSpacerWidth))
                BottomNavTabItem(
                    tab = MainShellTab.DOWNLOADED,
                    selected = activeTab == MainShellTab.DOWNLOADED,
                    onClick = { onSelectTab(MainShellTab.DOWNLOADED) },
                    onLongClick = onTabLongClick?.let { cb -> { cb(MainShellTab.DOWNLOADED) } },
                    onIconBoundsInRoot = onTabIconBoundsInRoot?.let { cb -> { rect -> cb(MainShellTab.DOWNLOADED, rect) } },
                    modifier = Modifier
                        .weight(1f)
                        .onPlaced { recordTabBounds(MainShellTab.DOWNLOADED, it) }
                )
                BottomNavTabItem(
                    tab = MainShellTab.SETTINGS,
                    selected = activeTab == MainShellTab.SETTINGS,
                    onClick = { onSelectTab(MainShellTab.SETTINGS) },
                    onLongClick = onTabLongClick?.let { cb -> { cb(MainShellTab.SETTINGS) } },
                    onIconBoundsInRoot = onTabIconBoundsInRoot?.let { cb -> { rect -> cb(MainShellTab.SETTINGS, rect) } },
                    modifier = Modifier
                        .weight(1f)
                        .onPlaced { recordTabBounds(MainShellTab.SETTINGS, it) }
                )
            }
        }

        val triggerSquishScale = remember { Animatable(1f) }
        var lastRollNonce by remember { mutableIntStateOf(rollTriggerNonce) }
        LaunchedEffect(rollTriggerNonce, reduceMotion) {
            if (rollTriggerNonce > lastRollNonce) {
                lastRollNonce = rollTriggerNonce
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                if (reduceMotion) {
                    triggerSquishScale.snapTo(1f)
                } else {
                    triggerSquishScale.animateTo(
                        targetValue = 0.88f,
                        animationSpec = tween(
                            durationMillis = 70,
                            easing = LucianMotionTokens.Ease
                        )
                    )
                    triggerSquishScale.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(
                            durationMillis = 200,
                            easing = LucianMotionTokens.Spring
                        )
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(horizontalNavPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            Box(
                modifier = Modifier.size(52.dp),
                contentAlignment = Alignment.Center
            ) {
                RandomOrbitalProgressRing(
                    visible = isRollingRandom,
                    accentColor = fluent.accent,
                    reduceMotion = reduceMotion,
                    modifier = Modifier.fillMaxSize()
                )
                EditorialScreentoneSurface(
                    shape = CircleShape,
                    onClick = onRandomClick,
                    onLongClick = onRandomLongClick,
                    elevation = 8.dp,
                    pressedScale = 0.88f,
                    modifier = Modifier
                        .size(52.dp)
                        .graphicsLayer {
                            val s = if (reduceMotion) 1f else triggerSquishScale.value
                            scaleX = s
                            scaleY = s
                        }
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_shuffle),
                        contentDescription = "Random gallery",
                        tint = fluent.onAccent,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun RandomOrbitalProgressRing(
    visible: Boolean,
    accentColor: Color,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier
) {
    val effectiveReduceMotion = reduceMotion || LocalReduceMotion.current
    val ringAlphaState = animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 160,
            easing = LucianMotionTokens.Ease,
            reduceMotion = effectiveReduceMotion
        ),
        label = "randomOrbitalRingAlpha"
    )
    if (!visible && ringAlphaState.value <= 0.005f) return

    val orbitalAngleState = if (effectiveReduceMotion) {
        null
    } else {
        val transition = rememberInfiniteTransition(label = "randomOrbitalTransition")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 820, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "randomOrbitalAngle"
        )
    }

    Spacer(
        modifier = modifier.drawWithCache {
            val strokePx = 2.dp.toPx()
            val outsetPx = 2.5.dp.toPx()
            val arcTopLeft = Offset(-outsetPx, -outsetPx)
            val arcSize = Size(size.width + outsetPx * 2f, size.height + outsetPx * 2f)
            val ringRadius = size.minDimension * 0.5f + outsetPx
            val ringCenter = Offset(size.width * 0.5f, size.height * 0.5f)
            val trackStroke = Stroke(width = strokePx)
            val arcStroke = Stroke(width = strokePx, cap = StrokeCap.Round)

            onDrawBehind {
                val clamped = LucianMotionTokens.clampUnit(ringAlphaState.value)
                if (clamped <= 0.002f) return@onDrawBehind
                if (orbitalAngleState == null) {
                    drawCircle(
                        color = accentColor.copy(alpha = LucianMotionTokens.clampUnit(0.55f * clamped)),
                        radius = ringRadius,
                        center = ringCenter,
                        style = trackStroke
                    )
                } else {
                    drawCircle(
                        color = accentColor.copy(alpha = LucianMotionTokens.clampUnit(0.20f * clamped)),
                        radius = ringRadius,
                        center = ringCenter,
                        style = trackStroke
                    )
                    drawArc(
                        color = accentColor.copy(alpha = LucianMotionTokens.clampUnit(0.94f * clamped)),
                        startAngle = orbitalAngleState.value - 90f,
                        sweepAngle = 115f,
                        useCenter = false,
                        topLeft = arcTopLeft,
                        size = arcSize,
                        style = arcStroke
                    )
                }
            }
        }
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BottomNavTabItem(
    tab: MainShellTab,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onIconBoundsInRoot: ((Rect) -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val fontScale = LocalDensity.current.fontScale
    val largeFont = fontScale >= 1.35f
    val compactLabel = fontScale > 1.15f
    val isSelected = selected
    val interactionSource = remember { MutableInteractionSource() }
    val fgState = animateColorAsState(
        targetValue = if (isSelected) fluent.accent else fluent.textSecondary,
        animationSpec = if (reduceMotion) snap() else tween(250),
        label = "tabFg"
    )
    val iconScaleSpec = remember(reduceMotion) {
        DesignBookmarkMotionTokens.floatSpring(
            stiffness = DesignBookmarkMotionTokens.Shared.POP_K,
            damping = DesignBookmarkMotionTokens.Shared.POP_C,
            reduceMotion = reduceMotion
        )
    }
    val iconScaleState = animateFloatAsState(
        targetValue = if (isSelected && !reduceMotion) 1.07f else 1f,
        animationSpec = iconScaleSpec,
        label = "tabIconScale"
    )
    val effectiveSp = if (fontScale > 1.15f) {
        (12.075f / fontScale.coerceAtMost(1.4f)).coerceIn(8.6f, 10.5f).sp
    } else {
        10.5.sp
    }
    val labelStyle = MaterialTheme.typography.labelSmall.copy(
        fontSize = effectiveSp,
        lineHeight = (effectiveSp.value * 1.2f).sp,
        letterSpacing = if (compactLabel) (-0.2).sp else 0.sp,
        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
    )
    val iconPainter = painterResource(tab.iconRes)

    Column(
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(14.dp))
            .semantics(mergeDescendants = true) {
                role = Role.Tab
                this.selected = isSelected
            }
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
                onLongClick = onLongClick
            )
            .padding(horizontal = if (compactLabel) 2.dp else 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (largeFont) 2.dp else 3.dp, Alignment.CenterVertically)
    ) {
        val iconSize = if (largeFont) 19.dp else 21.dp
        Box(
            modifier = Modifier
                .size(iconSize)
                .then(
                    if (onIconBoundsInRoot != null) {
                        Modifier.onGloballyPositioned { coords ->
                            if (coords.isAttached) {
                                val sz = coords.size.toSize()
                                if (sz.width > 0f && sz.height > 0f) {
                                    onIconBoundsInRoot(Rect(coords.positionInRoot(), sz))
                                }
                            }
                        }
                    } else {
                        Modifier
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            Spacer(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val s = iconScaleState.value
                        scaleX = s
                        scaleY = s
                    }
                    .drawBehind {
                        with(iconPainter) {
                            draw(
                                size = size,
                                colorFilter = ColorFilter.tint(fgState.value)
                            )
                        }
                    }
            )
        }
        BasicText(
            text = tab.label,
            style = labelStyle,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            color = { fgState.value }
        )
    }
}

@Composable
fun FloatingMonetActionButton(
    visible: Boolean,
    @DrawableRes iconRes: Int,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onLongClickWithBounds: ((Rect) -> Unit)? = null,
    hiddenForOverlay: Boolean = false,
    shape: Shape = RoundedCornerShape(16.dp)
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val easing = SmoothOutEasing
    var outerCoordsRef by remember { mutableStateOf<LayoutCoordinates?>(null) }

    val effectiveLongClick: (() -> Unit)? = when {
        hiddenForOverlay -> null
        onLongClickWithBounds != null -> {
            {
                val coords = outerCoordsRef
                val bounds = if (coords != null && coords.isAttached) {
                    coords.boundsInRoot()
                } else {
                    Rect.Zero
                }
                onLongClickWithBounds(bounds)
            }
        }
        onLongClick != null -> onLongClick
        else -> null
    }

    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = if (reduceMotion) {
            fadeIn(tween(120))
        } else {
            fadeIn(tween(240, easing = easing)) +
                scaleIn(tween(280, easing = easing), initialScale = 0.90f) +
                slideInHorizontally(tween(320, easing = easing)) { it + 72 }
        },
        exit = if (reduceMotion) {
            fadeOut(tween(100))
        } else {
            fadeOut(tween(200, easing = easing)) +
                scaleOut(tween(220, easing = easing), targetScale = 0.90f) +
                slideOutHorizontally(tween(260, easing = easing)) { it + 72 }
        }
    ) {
        val baseBoxMod = Modifier
            .size(FloatingControlHeight)
            .onGloballyPositioned { coords ->
                if (onLongClickWithBounds != null) {
                    outerCoordsRef = coords
                }
            }
            .graphicsLayer {
                alpha = if (hiddenForOverlay) 0f else 1f
            }
            .focusProperties { canFocus = !hiddenForOverlay }
        val finalBoxMod = if (hiddenForOverlay) {
            baseBoxMod.clearAndSetSemantics {}
        } else {
            baseBoxMod
        }
        Box(modifier = finalBoxMod) {
            EditorialScreentoneSurface(
                shape = shape,
                onClick = if (hiddenForOverlay) ({}) else onClick,
                onLongClick = effectiveLongClick,
                elevation = 6.dp,
                pressedScale = 0.94f,
                modifier = Modifier.fillMaxSize()
            ) {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = if (hiddenForOverlay) null else contentDescription,
                    tint = fluent.onAccent,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
    }
}
