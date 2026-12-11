package com.maxwai.nclientv3.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.maxwai.nclientv3.R
import com.maxwai.nclientv3.ui.theme.LocalFluentColors

@Composable
fun ErgonomicPageSwitcher(
    currentPage: Int,
    totalPages: Int,
    onSelectPage: (Int) -> Unit,
    onOpenJumpSheet: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (totalPages <= 1) return
    val fluent = LocalFluentColors.current
    val safeTotal = totalPages.coerceAtLeast(1)
    val safePage = currentPage.coerceIn(1, safeTotal)
    val canPrev = safePage > 1
    val canNext = safePage < safeTotal

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(24.dp),
        color = fluent.surfaceElevated,
        border = BorderStroke(1.dp, fluent.borderStrong),
        shadowElevation = 4.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            PagerArrowButton(
                iconRes = R.drawable.ic_first_page,
                contentDescription = "First page",
                enabled = canPrev,
                onClick = { onSelectPage(1) }
            )
            PagerArrowButton(
                iconRes = R.drawable.ic_keyboard_arrow_left,
                contentDescription = "Previous page",
                enabled = canPrev,
                onClick = { onSelectPage((safePage - 1).coerceAtLeast(1)) }
            )
            Surface(
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(onClick = onOpenJumpSheet),
                shape = RoundedCornerShape(16.dp),
                color = fluent.accentContainer,
                border = BorderStroke(1.dp, fluent.accent.copy(alpha = 0.30f))
            ) {
                Text(
                    text = "$safePage / $safeTotal",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.textPrimary,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                )
            }
            PagerArrowButton(
                iconRes = R.drawable.ic_keyboard_arrow_right,
                contentDescription = "Next page",
                enabled = canNext,
                onClick = { onSelectPage((safePage + 1).coerceAtMost(safeTotal)) }
            )
            PagerArrowButton(
                iconRes = R.drawable.ic_last_page,
                contentDescription = "Last page",
                enabled = canNext,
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
    onClick: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(48.dp)
            .tactilePressScale(interactionSource, 0.92f)
            .clip(RoundedCornerShape(14.dp))
            .background(if (enabled) fluent.surface else fluent.surface.copy(alpha = 0.45f))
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
            tint = if (enabled) fluent.textPrimary else fluent.textTertiary.copy(alpha = 0.38f),
            modifier = Modifier.size(24.dp)
        )
    }
}
