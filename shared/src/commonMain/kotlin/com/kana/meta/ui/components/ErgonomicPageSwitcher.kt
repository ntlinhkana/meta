package com.kana.meta.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kana.meta.resources.Res
import com.kana.meta.resources.ic_first_page
import com.kana.meta.resources.ic_keyboard_arrow_left
import com.kana.meta.resources.ic_keyboard_arrow_right
import com.kana.meta.resources.ic_last_page
import com.kana.meta.ui.theme.LocalFluentColors
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

val FloatingControlHeight: Dp = 52.dp
val FloatingOverlayHorizontalMargin: Dp = 12.dp
val FloatingOverlayClusterGap: Dp = 12.dp
val FloatingHostOverlayBottomOffset: Dp = FluentBottomBarContentClearance + 12.dp
val FloatingChildOverlayBottomOffset: Dp = 14.dp
val FloatingPagerListClearance: Dp = 74.dp

object PagerArrowContrastPolicy {
    fun resolveBorderAlpha(enabled: Boolean, isDark: Boolean): Float {
        return when {
            enabled && isDark -> 0.30f
            enabled -> 0.32f
            isDark -> 0.10f
            else -> 0.10f
        }
    }

    fun resolveIconAlpha(enabled: Boolean): Float {
        return if (enabled) 1.0f else 0.36f
    }
}

@Composable
fun BoxScope.FloatingPageSwitcherOverlay(
    visible: Boolean,
    currentPage: Int,
    totalPages: Int,
    onSelectPage: (Int) -> Unit,
    onOpenJumpSheet: () -> Unit,
    hostFabMode: Boolean,
    renderAboveSharedCover: Boolean = false,
    hostBottomOffset: Dp = FloatingHostOverlayBottomOffset
) {
    val placement = if (hostFabMode) {
        Modifier
            .align(Alignment.BottomStart)
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(
                start = FloatingOverlayHorizontalMargin,
                end = FloatingOverlayHorizontalMargin + FloatingControlHeight + FloatingOverlayClusterGap,
                bottom = hostBottomOffset
            )
    } else {
        Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(
                horizontal = FloatingOverlayHorizontalMargin,
                vertical = FloatingChildOverlayBottomOffset
            )
    }
    AnimatedVisibility(
        visible = visible && totalPages > 1,
        modifier = placement.renderAboveSharedCoverOverlay(enabled = renderAboveSharedCover),
        enter = fadeIn(tween(240, easing = SmoothOutEasing)) +
            slideInVertically(tween(320, easing = SmoothOutEasing)) { it },
        exit = fadeOut(tween(200, easing = SmoothOutEasing)) +
            slideOutVertically(tween(260, easing = SmoothOutEasing)) { it }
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
                compactForHostFab = hostFabMode,
                fillCapsuleWidth = hostFabMode
            )
        }
    }
}

private val PagerCapsuleShape = RoundedCornerShape(18.dp)
private val PagerArrowShape = RoundedCornerShape(12.dp)
private val PagerPillShape = RoundedCornerShape(12.dp)

@Composable
fun ErgonomicPageSwitcher(
    currentPage: Int,
    totalPages: Int,
    onSelectPage: (Int) -> Unit,
    onOpenJumpSheet: () -> Unit,
    modifier: Modifier = Modifier,
    compactForHostFab: Boolean = false,
    fillCapsuleWidth: Boolean = false
) {
    if (totalPages <= 1) return
    val fluent = LocalFluentColors.current
    val safeTotal = totalPages.coerceAtLeast(1)
    val safePage = currentPage.coerceIn(1, safeTotal)
    val canPrev = safePage > 1
    val canNext = safePage < safeTotal

    val buttonWidth = if (compactForHostFab) 36.dp else 44.dp
    val buttonHeight = 40.dp
    val iconSize = if (compactForHostFab) 19.dp else 22.dp
    val capsuleBg = if (fluent.isAmoled) {
        Color(0xFF14161D)
    } else if (fluent.isDark) {
        Color(0xFF1E222C)
    } else {
        fluent.surfaceElevated
    }

    val surfaceModifier = modifier
        .height(FloatingControlHeight)
        .let { if (fillCapsuleWidth) it.fillMaxWidth() else it }
        .clip(PagerCapsuleShape)

    Surface(
        modifier = surfaceModifier,
        shape = PagerCapsuleShape,
        color = capsuleBg,
        border = BorderStroke(1.dp, fluent.borderStrong),
        shadowElevation = 5.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxHeight()
                .let { if (fillCapsuleWidth) it.fillMaxWidth() else it }
                .padding(horizontal = if (compactForHostFab) 4.dp else 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compactForHostFab) 3.dp else 4.dp)
        ) {
            PagerArrowButton(
                iconRes = Res.drawable.ic_first_page,
                contentDescription = "First page",
                enabled = canPrev,
                width = buttonWidth,
                height = buttonHeight,
                iconSize = iconSize,
                onClick = { onSelectPage(1) }
            )
            PagerArrowButton(
                iconRes = Res.drawable.ic_keyboard_arrow_left,
                contentDescription = "Previous page",
                enabled = canPrev,
                width = buttonWidth,
                height = buttonHeight,
                iconSize = iconSize,
                onClick = { onSelectPage((safePage - 1).coerceAtLeast(1)) }
            )
            val pillModifier = if (fillCapsuleWidth) {
                Modifier
                    .weight(1f)
                    .height(buttonHeight)
                    .clip(PagerPillShape)
                    .clickable(onClick = onOpenJumpSheet)
            } else {
                Modifier
                    .widthIn(min = 84.dp)
                    .height(buttonHeight)
                    .clip(PagerPillShape)
                    .clickable(onClick = onOpenJumpSheet)
            }
            Surface(
                modifier = pillModifier,
                shape = PagerPillShape,
                color = fluent.accentContainer,
                border = BorderStroke(1.dp, fluent.accent.copy(alpha = 0.48f))
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = if (compactForHostFab) 8.dp else 14.dp),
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
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            PagerArrowButton(
                iconRes = Res.drawable.ic_keyboard_arrow_right,
                contentDescription = "Next page",
                enabled = canNext,
                width = buttonWidth,
                height = buttonHeight,
                iconSize = iconSize,
                onClick = { onSelectPage((safePage + 1).coerceAtMost(safeTotal)) }
            )
            PagerArrowButton(
                iconRes = Res.drawable.ic_last_page,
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
fun CompactInfinitePageIndicatorPill(
    currentPage: Int,
    totalPages: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (totalPages <= 1) return
    val fluent = LocalFluentColors.current
    val safeTotal = totalPages.coerceAtLeast(1)
    val safePage = currentPage.coerceIn(1, safeTotal)
    val pillBg = if (fluent.isAmoled) {
        Color(0xE814161D)
    } else if (fluent.isDark) {
        Color(0xE81E222C)
    } else {
        fluent.surfaceElevated.copy(alpha = 0.94f)
    }

    Surface(
        modifier = modifier
            .heightIn(min = 38.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = pillBg,
        border = BorderStroke(1.dp, fluent.accent.copy(alpha = 0.55f)),
        shadowElevation = 4.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                text = "P.$safePage / $safeTotal",
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.Bold,
                    fontFeatureSettings = "tnum"
                ),
                color = fluent.textPrimary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun PagerArrowButton(
    iconRes: DrawableResource,
    contentDescription: String,
    enabled: Boolean,
    width: Dp,
    height: Dp,
    iconSize: Dp,
    onClick: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val fill = when {
        !enabled -> Color.Transparent
        fluent.isDark -> fluent.accent.copy(alpha = 0.16f)
        else -> fluent.accentContainer.copy(alpha = 0.48f)
    }
    val borderBase = if (fluent.isDark) Color.White else Color(0xFF0F172A)
    val borderColor = borderBase.copy(
        alpha = PagerArrowContrastPolicy.resolveBorderAlpha(enabled = enabled, isDark = fluent.isDark)
    )
    val iconTint = if (enabled) {
        fluent.textPrimary.copy(alpha = PagerArrowContrastPolicy.resolveIconAlpha(enabled = true))
    } else {
        fluent.textTertiary.copy(alpha = PagerArrowContrastPolicy.resolveIconAlpha(enabled = false))
    }

    Box(
        modifier = Modifier
            .width(width)
            .height(height)
            .tactilePressScale(interactionSource, 0.92f)
            .clip(PagerArrowShape)
            .background(fill)
            .border(BorderStroke(1.dp, borderColor), PagerArrowShape)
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
            tint = iconTint,
            modifier = Modifier.size(iconSize)
        )
    }
}
