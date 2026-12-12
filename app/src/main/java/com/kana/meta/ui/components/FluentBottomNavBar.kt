package com.kana.meta.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kana.meta.R
import com.kana.meta.ui.theme.LocalFluentColors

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

@Composable
fun rememberMainShellBottomPadding(extra: Dp = 0.dp): Dp {
    val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    return FluentBottomBarContentClearance + navInset + extra
}

@Composable
fun FluentBottomNavBar(
    activeTab: MainShellTab,
    onSelectTab: (MainShellTab) -> Unit,
    onRandomClick: () -> Unit,
    modifier: Modifier = Modifier,
    onRandomButtonCenterChanged: ((Offset) -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    val randomInteraction = remember { MutableInteractionSource() }
    val navBarInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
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
                    modifier = Modifier.weight(1f)
                )
                BottomNavTabItem(
                    tab = MainShellTab.FAVORITE,
                    selected = activeTab == MainShellTab.FAVORITE,
                    onClick = { onSelectTab(MainShellTab.FAVORITE) },
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(72.dp))
                BottomNavTabItem(
                    tab = MainShellTab.DOWNLOADED,
                    selected = activeTab == MainShellTab.DOWNLOADED,
                    onClick = { onSelectTab(MainShellTab.DOWNLOADED) },
                    modifier = Modifier.weight(1f)
                )
                BottomNavTabItem(
                    tab = MainShellTab.SETTINGS,
                    selected = activeTab == MainShellTab.SETTINGS,
                    onClick = { onSelectTab(MainShellTab.SETTINGS) },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .size(52.dp)
                .onGloballyPositioned { coords ->
                    if (onRandomButtonCenterChanged != null) {
                        val pos = coords.positionInRoot()
                        onRandomButtonCenterChanged(
                            Offset(
                                x = pos.x + coords.size.width / 2f,
                                y = pos.y + coords.size.height / 2f
                            )
                        )
                    }
                }
                .tactilePressScale(randomInteraction, 0.91f)
                .shadow(elevation = 10.dp, shape = CircleShape, clip = false)
                .clip(CircleShape)
                .background(monetGradientBrush(fluent))
                .border(width = 1.25.dp, color = Color.White.copy(alpha = 0.28f), shape = CircleShape)
                .clickable(
                    interactionSource = randomInteraction,
                    indication = null,
                    onClick = onRandomClick
                ),
            contentAlignment = Alignment.Center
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

@Composable
private fun BottomNavTabItem(
    tab: MainShellTab,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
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
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(pillBg)
                .padding(horizontal = 12.dp, vertical = 3.dp),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(tab.iconRes),
                contentDescription = tab.label,
                tint = fg,
                modifier = Modifier
                    .size(21.dp)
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
    @DrawableRes iconRes: Int,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(16.dp)
) {
    val fluent = LocalFluentColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val easing = FastOutSlowInEasing

    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(tween(140, easing = easing)) +
            scaleIn(tween(170, easing = easing), initialScale = 0.88f) +
            slideInHorizontally(tween(180, easing = easing)) { it + 96 },
        exit = fadeOut(tween(110, easing = easing)) +
            scaleOut(tween(130, easing = easing), targetScale = 0.88f) +
            slideOutHorizontally(tween(140, easing = easing)) { it + 96 }
    ) {
        Box(
            modifier = Modifier
                .size(FloatingControlHeight)
                .tactilePressScale(interactionSource, 0.92f)
                .shadow(elevation = 10.dp, shape = shape, clip = false)
                .clip(shape)
                .background(monetGradientBrush(fluent))
                .border(width = 1.25.dp, color = Color.White.copy(alpha = 0.28f), shape = shape)
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onClick
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = contentDescription,
                tint = fluent.onAccent,
                modifier = Modifier.size(24.dp)
            )
        }
    }
}
