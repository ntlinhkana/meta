package com.maxwai.nclientv3.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.size.Precision
import com.maxwai.nclientv3.R
import com.maxwai.nclientv3.core.model.GallerySummary
import com.maxwai.nclientv3.core.model.Language
import com.maxwai.nclientv3.ui.theme.LocalFluentColors
import java.io.File

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FluentGalleryCard(
    gallery: GallerySummary,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    showTitles: Boolean = true,
    isAvoided: Boolean = false,
    avoidedRevealed: Boolean = false,
    onRevealAvoided: (() -> Unit)? = null,
    selectionMode: Boolean = false,
    selected: Boolean = false
) {
    val fluent = LocalFluentColors.current
    val context = LocalContext.current
    val interactionSource = remember { MutableInteractionSource() }
    val cardShape = RoundedCornerShape(14.dp)

    val borderColor by animateColorAsState(
        targetValue = if (selected) fluent.accent else fluent.border,
        animationSpec = tween(160),
        label = "cardBorder"
    )
    val borderWidth = if (selected) 2.dp else 1.dp

    val imageModel = remember(gallery.thumbnailUrl, gallery.isLocal) {
        val raw = gallery.thumbnailUrl
        when {
            raw.isBlank() -> null
            raw.startsWith("http://") || raw.startsWith("https://") -> raw
            raw.startsWith("file://") || raw.startsWith("content://") -> raw
            else -> File(raw)
        }
    }

    val imageRequest = remember(context, imageModel) {
        imageModel?.let {
            ImageRequest.Builder(context)
                .data(it)
                .size(400, 560)
                .precision(Precision.INEXACT)
                .build()
        }
    }

    val maskedByAvoid = isAvoided && !avoidedRevealed
    val author = remember(gallery.tags) { gallery.authorDisplay }
    val parody = remember(gallery.tags) { gallery.parodyDisplay }
    val hasBottomMeta = gallery.language != Language.UNKNOWN && gallery.language != Language.ALL || !parody.isNullOrBlank()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .tactilePressScale(interactionSource, 0.975f)
            .clip(cardShape)
            .background(fluent.surface)
            .border(BorderStroke(borderWidth, borderColor), cardShape)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = {
                    if (maskedByAvoid && onRevealAvoided != null) {
                        onRevealAvoided()
                    } else {
                        onClick()
                    }
                },
                onLongClick = onLongClick
            )
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(100f / 140f)
                .background(fluent.sunken)
        ) {
            if (imageRequest != null) {
                AsyncImage(
                    model = imageRequest,
                    contentDescription = gallery.title,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(if (maskedByAvoid) 0.14f else 1f)
                )
            }

            if (gallery.statusColorArgb != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .align(Alignment.TopCenter)
                        .background(Color(gallery.statusColorArgb))
                )
            }

            if (gallery.pageCount > 0) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp),
                    shape = RoundedCornerShape(7.dp),
                    color = Color(0xBD0D1117)
                ) {
                    Text(
                        text = "${gallery.pageCount}P",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            if (maskedByAvoid) {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_meta_eye_off),
                        contentDescription = null,
                        tint = fluent.textSecondary,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = "Avoided tag",
                        style = MaterialTheme.typography.labelMedium,
                        color = fluent.textSecondary
                    )
                    Text(
                        text = "Tap to reveal",
                        style = MaterialTheme.typography.labelSmall,
                        color = fluent.textTertiary
                    )
                }
            }

            androidx.compose.animation.AnimatedVisibility(
                visible = selectionMode,
                enter = fadeIn(tween(130)) + scaleIn(tween(150), initialScale = 0.75f),
                exit = fadeOut(tween(110)) + scaleOut(tween(110), targetScale = 0.75f),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(if (selected) fluent.accent else Color(0x990F141D))
                        .border(
                            width = 1.5.dp,
                            color = if (selected) fluent.onAccent else Color.White.copy(alpha = 0.85f),
                            shape = CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (selected) {
                        Icon(
                            painter = painterResource(R.drawable.ic_check),
                            contentDescription = "Selected",
                            tint = fluent.onAccent,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
        }

        if (showTitles) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 7.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                if (!author.isNullOrBlank()) {
                    Text(
                        text = author,
                        style = MaterialTheme.typography.labelSmall,
                        color = fluent.textTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = gallery.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = fluent.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (hasBottomMeta) {
                    Spacer(Modifier.height(1.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        VectorLanguageFlag(language = gallery.language)
                        if (!parody.isNullOrBlank()) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = fluent.sunken,
                                border = BorderStroke(0.75.dp, fluent.border)
                            ) {
                                Text(
                                    text = parody,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = fluent.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
