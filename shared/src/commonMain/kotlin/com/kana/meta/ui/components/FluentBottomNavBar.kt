package com.kana.meta.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kana.meta.resources.Res
import com.kana.meta.resources.ic_favorite
import com.kana.meta.resources.ic_meta_download
import com.kana.meta.resources.ic_meta_home
import com.kana.meta.resources.ic_settings
import com.kana.meta.resources.ic_shuffle
import com.kana.meta.ui.theme.LocalFluentColors
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

val FluentBottomBarRowHeight: Dp = 58.dp
val FluentBottomBarCradleProtrusion: Dp = 16.dp
val FluentBottomBarContentClearance: Dp = 74.dp

enum class MainShellTab(
    val label: String,
    val iconRes: DrawableResource
) {
    HOME("Home", Res.drawable.ic_meta_home),
    FAVORITE("Favorite", Res.drawable.ic_favorite),
    DOWNLOADED("Downloaded", Res.drawable.ic_meta_download),
    SETTINGS("Settings", Res.drawable.ic_settings)
}

@Composable
fun rememberMainShellNavBarInset(): Dp {
    return WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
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
    val haptic = LocalHapticFeedback.current
    val navBarInset = rememberMainShellNavBarInset()
    val totalHeight = FluentBottomBarCradleProtrusion + FluentBottomBarRowHeight + navBarInset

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
            Canvas(modifier = Modifier.fillMaxSize()) {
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
                drawPath(path = fillPath, color = fluent.navBarBg)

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
                drawPath(
                    path = strokePath,
                    color = fluent.navBarStroke,
                    style = Stroke(width = 1.dp.toPx(), cap = StrokeCap.Round)
                )
            }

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
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BottomNavTabItem(
                    tab = MainShellTab.HOME,
                    selected = activeTab == MainShellTab.HOME,
                    onClick = { onSelectTab(MainShellTab.HOME) },
                    onLongClick = onTabLongClick?.let { cb ->
                        {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            cb(MainShellTab.HOME)
                        }
                    },
                    modifier = Modifier.weight(1f)
                )
                BottomNavTabItem(
                    tab = MainShellTab.FAVORITE,
                    selected = activeTab == MainShellTab.FAVORITE,
                    onClick = { onSelectTab(MainShellTab.FAVORITE) },
                    onLongClick = onTabLongClick?.let { cb ->
                        {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            cb(MainShellTab.FAVORITE)
                        }
                    },
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(72.dp))
                BottomNavTabItem(
                    tab = MainShellTab.DOWNLOADED,
                    selected = activeTab == MainShellTab.DOWNLOADED,
                    onClick = { onSelectTab(MainShellTab.DOWNLOADED) },
                    onLongClick = onTabLongClick?.let { cb ->
                        {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            cb(MainShellTab.DOWNLOADED)
                        }
                    },
                    modifier = Modifier.weight(1f)
                )
                BottomNavTabItem(
                    tab = MainShellTab.SETTINGS,
                    selected = activeTab == MainShellTab.SETTINGS,
                    onClick = { onSelectTab(MainShellTab.SETTINGS) },
                    onLongClick = onTabLongClick?.let { cb ->
                        {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            cb(MainShellTab.SETTINGS)
                        }
                    },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        EditorialScreentoneSurface(
            shape = CircleShape,
            onClick = onRandomClick,
            onLongClick = onRandomLongClick?.let { cb ->
                {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    cb()
                }
            },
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
                painter = painterResource(Res.drawable.ic_shuffle),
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
    val largeFont = LocalDensity.current.fontScale >= 1.35f
    val interactionSource = remember { MutableInteractionSource() }
    val fg by animateColorAsState(
        targetValue = if (selected) fluent.accent else fluent.textSecondary,
        animationSpec = tween(150),
        label = "tabFg"
    )
    val pillBg by animateColorAsState(
        targetValue = if (selected) fluent.accentContainer.copy(alpha = 0.72f) else Color.Transparent,
        animationSpec = tween(150),
        label = "tabPill"
    )
    val iconScaleState = animateFloatAsState(
        targetValue = if (selected) 1.07f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "tabIconScale"
    )

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
                onLongClick = onLongClick
            )
            .padding(vertical = if (largeFont) 2.dp else 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (largeFont) 1.dp else 2.dp)
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(pillBg)
                .padding(horizontal = if (largeFont) 10.dp else 12.dp, vertical = if (largeFont) 1.dp else 3.dp),
            contentAlignment = Alignment.Center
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
        }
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
    iconRes: DrawableResource,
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
