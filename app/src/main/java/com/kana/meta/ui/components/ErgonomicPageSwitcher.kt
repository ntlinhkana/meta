package com.kana.meta.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kana.meta.R
import com.kana.meta.ui.theme.LocalFluentColors

val FloatingPagerHostBottomOffset: Dp = 73.dp
val FloatingPagerChildBottomOffset: Dp = 12.dp
val FloatingPagerListClearance: Dp = 62.dp

@Composable
fun BoxScope.FloatingPageSwitcherOverlay(
    visible: Boolean,
    currentPage: Int,
    totalPages: Int,
    onSelectPage: (Int) -> Unit,
    onOpenJumpSheet: () -> Unit,
    hostFabMode: Boolean,
    renderAboveSharedCover: Boolean = true,
    hostBottomOffset: Dp = FloatingPagerHostBottomOffset
) {
    val placement = if (hostFabMode) {
        Modifier
            .align(Alignment.BottomStart)
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = 10.dp, end = 76.dp, bottom = hostBottomOffset)
    } else {
        Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = 12.dp, end = 12.dp, bottom = FloatingPagerChildBottomOffset)
    }
    AnimatedVisibility(
        visible = visible && totalPages > 1,
        modifier = placement.renderAboveSharedCoverOverlay(enabled = renderAboveSharedCover),
        enter = fadeIn(tween(200, easing = FastOutSlowInEasing)) +
            slideInVertically(tween(220, easing = FastOutSlowInEasing)) { it / 2 },
        exit = fadeOut(tween(160, easing = FastOutSlowInEasing)) +
            slideOutVertically(tween(180, easing = FastOutSlowInEasing)) { it / 2 }
    ) {
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            ErgonomicPageSwitcher(
                currentPage = currentPage,
                totalPages = totalPages,
                onSelectPage = onSelectPage,
                onOpenJumpSheet = onOpenJumpSheet,
                compactForHostFab = hostFabMode
            )
        }
    }
}

private val PagerCapsuleShape = RoundedCornerShape(22.dp)
private val PagerArrowShape = RoundedCornerShape(13.dp)
private val PagerPillShape = RoundedCornerShape(14.dp)

@Composable
fun ErgonomicPageSwitcher(
    currentPage: Int,
    totalPages: Int,
    onSelectPage: (Int) -> Unit,
    onOpenJumpSheet: () -> Unit,
    modifier: Modifier = Modifier,
    compactForHostFab: Boolean = false
) {
    if (totalPages <= 1) return
    val fluent = LocalFluentColors.current
    val safeTotal = totalPages.coerceAtLeast(1)
    val safePage = currentPage.coerceIn(1, safeTotal)
    val canPrev = safePage > 1
    val canNext = safePage < safeTotal

    val buttonWidth = if (compactForHostFab) 40.dp else 48.dp
    val buttonHeight = if (compactForHostFab) 42.dp else 44.dp
    val iconSize = if (compactForHostFab) 21.dp else 24.dp
    val capsuleBg = if (fluent.isAmoled) {
        Color(0xFF14161D)
    } else if (fluent.isDark) {
        Color(0xFF1E222C)
    } else {
        fluent.surfaceElevated
    }

    Surface(
        modifier = modifier,
        shape = PagerCapsuleShape,
        color = capsuleBg,
        border = BorderStroke(1.dp, fluent.borderStrong),
        shadowElevation = 6.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = if (compactForHostFab) 4.dp else 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compactForHostFab) 2.dp else 4.dp)
        ) {
            PagerArrowButton(
                iconRes = R.drawable.ic_first_page,
                contentDescription = "First page",
                enabled = canPrev,
                width = buttonWidth,
                height = buttonHeight,
                iconSize = iconSize,
                onClick = { onSelectPage(1) }
            )
            PagerArrowButton(
                iconRes = R.drawable.ic_keyboard_arrow_left,
                contentDescription = "Previous page",
                enabled = canPrev,
                width = buttonWidth,
                height = buttonHeight,
                iconSize = iconSize,
                onClick = { onSelectPage((safePage - 1).coerceAtLeast(1)) }
            )
            Surface(
                modifier = Modifier
                    .height(buttonHeight)
                    .clip(PagerPillShape)
                    .clickable(onClick = onOpenJumpSheet),
                shape = PagerPillShape,
                color = fluent.accentContainer,
                border = BorderStroke(1.dp, fluent.accent.copy(alpha = 0.48f))
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = if (compactForHostFab) 10.dp else 14.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "$safePage / $safeTotal",
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontSize = if (compactForHostFab) 12.5.sp else 14.sp,
                            fontWeight = FontWeight.Bold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = fluent.textPrimary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Clip
                    )
                }
            }
            PagerArrowButton(
                iconRes = R.drawable.ic_keyboard_arrow_right,
                contentDescription = "Next page",
                enabled = canNext,
                width = buttonWidth,
                height = buttonHeight,
                iconSize = iconSize,
                onClick = { onSelectPage((safePage + 1).coerceAtMost(safeTotal)) }
            )
            PagerArrowButton(
                iconRes = R.drawable.ic_last_page,
                contentDescription = "Last page",
                enabled = canNext,
                width = buttonWidth,
                height = buttonHeight,
                iconSize = iconSize,
                onClick = { onSelectPage(safeTotal) }
            )
        }
    }
}

@Composable
private fun PagerArrowButton(
    @DrawableRes iconRes: Int,
    contentDescription: String,
    enabled: Boolean,
    width: Dp,
    height: Dp,
    iconSize: Dp,
    onClick: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val enabledFill = if (fluent.isDark) {
        fluent.accent.copy(alpha = 0.16f)
    } else {
        fluent.surface
    }
    val fill = if (enabled) enabledFill else Color.Transparent
    val borderMod = if (enabled) {
        Modifier.border(BorderStroke(1.dp, fluent.borderStrong), PagerArrowShape)
    } else {
        Modifier
    }

    Box(
        modifier = Modifier
            .width(width)
            .height(height)
            .tactilePressScale(interactionSource, 0.92f)
            .clip(PagerArrowShape)
            .background(fill)
            .then(borderMod)
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            tint = if (enabled) fluent.textPrimary else fluent.textSecondary.copy(alpha = 0.45f),
            modifier = Modifier.size(iconSize)
        )
    }
}
