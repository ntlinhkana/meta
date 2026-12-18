package com.kana.meta.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kana.meta.R
import com.kana.meta.ui.theme.DesignBookmarkMotionTokens
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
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
    onRandomButtonCenterChanged: ((Offset) -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val density = LocalDensity.current
    val insetXPx = with(density) { 6.dp.toPx() }
    val navBarInset = rememberMainShellNavBarInset()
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

        if (!hasSnappedInitial || reduceMotion || idx == prevTabOrdinal) {
            edgeA.snapTo(targetLeft)
            edgeB.snapTo(targetRight)
            hasSnappedInitial = true
            prevTabOrdinal = idx
        } else {
            val dir = if (idx > prevTabOrdinal) 1 else -1
            prevTabOrdinal = idx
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
            val specA = if (dir > 0) trailSpec else leadSpec
            val specB = if (dir > 0) leadSpec else trailSpec
            coroutineScope {
                launch {
                    edgeA.animateTo(targetValue = targetLeft, animationSpec = specA)
                }
                launch {
                    edgeB.animateTo(targetValue = targetRight, animationSpec = specB)
                }
            }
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
                        val centerX = w / 2f
                        val cradleHalf = 46.dp.toPx()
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
                        val cradleRadius = 31.dp.toPx()
                        val cradleCutoutPath = Path().apply {
                            addOval(
                                Rect(
                                    left = centerX - cradleRadius,
                                    top = -cradleRadius,
                                    right = centerX + cradleRadius,
                                    bottom = cradleRadius
                                )
                            )
                        }
                        val pillTopPx = 4.dp.toPx()
                        val pillHeightPx = (size.height - 8.dp.toPx()).coerceAtLeast(0f)
                        val pillCornerPx = 14.dp.toPx()
                        val pillCornerRadius = CornerRadius(pillCornerPx, pillCornerPx)

                        onDrawBehind {
                            val left = edgeA.value
                            val right = edgeB.value
                            val width = (right - left).coerceAtLeast(0f)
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
                    modifier = Modifier
                        .weight(1f)
                        .onPlaced { recordTabBounds(MainShellTab.HOME, it) }
                )
                BottomNavTabItem(
                    tab = MainShellTab.FAVORITE,
                    selected = activeTab == MainShellTab.FAVORITE,
                    onClick = { onSelectTab(MainShellTab.FAVORITE) },
                    onLongClick = onTabLongClick?.let { cb -> { cb(MainShellTab.FAVORITE) } },
                    modifier = Modifier
                        .weight(1f)
                        .onPlaced { recordTabBounds(MainShellTab.FAVORITE, it) }
                )
                Spacer(Modifier.width(72.dp))
                BottomNavTabItem(
                    tab = MainShellTab.DOWNLOADED,
                    selected = activeTab == MainShellTab.DOWNLOADED,
                    onClick = { onSelectTab(MainShellTab.DOWNLOADED) },
                    onLongClick = onTabLongClick?.let { cb -> { cb(MainShellTab.DOWNLOADED) } },
                    modifier = Modifier
                        .weight(1f)
                        .onPlaced { recordTabBounds(MainShellTab.DOWNLOADED, it) }
                )
                BottomNavTabItem(
                    tab = MainShellTab.SETTINGS,
                    selected = activeTab == MainShellTab.SETTINGS,
                    onClick = { onSelectTab(MainShellTab.SETTINGS) },
                    onLongClick = onTabLongClick?.let { cb -> { cb(MainShellTab.SETTINGS) } },
                    modifier = Modifier
                        .weight(1f)
                        .onPlaced { recordTabBounds(MainShellTab.SETTINGS, it) }
                )
            }
        }

        EditorialScreentoneSurface(
            shape = CircleShape,
            onClick = onRandomClick,
            onLongClick = onRandomLongClick,
            elevation = 8.dp,
            pressedScale = 0.92f,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .size(52.dp)
                .onGloballyPositioned { coords ->
                    if (onRandomButtonCenterChanged != null && coords.isAttached) {
                        val pos = coords.positionInRoot()
                        onRandomButtonCenterChanged(
                            Offset(
                                x = pos.x + coords.size.width / 2f,
                                y = pos.y + coords.size.height / 2f
                            )
                        )
                    }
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BottomNavTabItem(
    tab: MainShellTab,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val largeFont = LocalDensity.current.fontScale >= 1.35f
    val interactionSource = remember { MutableInteractionSource() }
    val fg by animateColorAsState(
        targetValue = if (selected) fluent.accent else fluent.textSecondary,
        animationSpec = tween(150),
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
        targetValue = if (selected && !reduceMotion) 1.07f else 1f,
        animationSpec = iconScaleSpec,
        label = "tabIconScale"
    )

    Column(
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(14.dp))
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
                onLongClick = onLongClick
            )
            .padding(horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (largeFont) 2.dp else 3.dp, Alignment.CenterVertically)
    ) {
        Icon(
            painter = painterResource(tab.iconRes),
            contentDescription = tab.label,
            tint = fg,
            modifier = Modifier
                .size(if (largeFont) 19.dp else 21.dp)
                .graphicsLayer {
                    val s = iconScaleState.value
                    scaleX = s
                    scaleY = s
                }
        )
        Text(
            text = tab.label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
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
        enter = fadeIn(tween(240, easing = easing)) +
            scaleIn(tween(280, easing = easing), initialScale = 0.90f) +
            slideInHorizontally(tween(320, easing = easing)) { it + 72 },
        exit = fadeOut(tween(200, easing = easing)) +
            scaleOut(tween(220, easing = easing), targetScale = 0.90f) +
            slideOutHorizontally(tween(260, easing = easing)) { it + 72 }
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
