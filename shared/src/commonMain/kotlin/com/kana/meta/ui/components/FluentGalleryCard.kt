package com.kana.meta.ui.components

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.data.cache.CoverImageRequestFactory
import com.kana.meta.resources.Res
import com.kana.meta.resources.ic_check
import com.kana.meta.resources.ic_meta_eye_off
import com.kana.meta.ui.theme.LocalFluentColors
import org.jetbrains.compose.resources.painterResource

private val CardShape = RoundedCornerShape(14.dp)
private val PageBadgeShape = RoundedCornerShape(7.dp)
private val ParodyPillShape = RoundedCornerShape(6.dp)
private val PageBadgeBg = Color(0xBD0D1117)
private val UnselectedCheckBg = Color(0x990F141D)
private val SelectionEnter = fadeIn(tween(130)) + scaleIn(tween(150), initialScale = 0.75f)
private val SelectionExit = fadeOut(tween(110)) + scaleOut(tween(110), targetScale = 0.75f)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FluentGalleryCard(
    gallery: GallerySummary,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    coverModifier: Modifier = Modifier,
    enableSharedCover: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    showTitles: Boolean = true,
    isAvoided: Boolean = false,
    avoidedRevealed: Boolean = false,
    onRevealAvoided: (() -> Unit)? = null,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    isDownloaded: Boolean = false,
    localCoverPath: String? = null,
    relationBadge: String? = null
) {
    val fluent = LocalFluentColors.current
    val borderColor = if (selected) fluent.accent else fluent.border
    val borderWidth = if (selected) 2.dp else 1.dp

    val effectiveCoverUrl = localCoverPath?.takeIf { it.isNotBlank() } ?: gallery.thumbnailUrl
    val imageRequest = remember(effectiveCoverUrl) {
        CoverImageRequestFactory.build(rawUrl = effectiveCoverUrl)
    }

    val maskedByAvoid = isAvoided && !avoidedRevealed
    val author = remember(gallery.tags) { gallery.authorDisplay }
    val parody = remember(gallery.tags) { gallery.parodyDisplay }
    val hasBottomMeta = (gallery.language != Language.UNKNOWN && gallery.language != Language.ALL) || !parody.isNullOrBlank()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(fluent.surface)
            .border(BorderStroke(borderWidth, borderColor), CardShape)
            .combinedClickable(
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
            modifier = coverModifier
                .metaSharedGalleryCover(gallery.id, enabled = enableSharedCover)
                .fillMaxWidth()
                .aspectRatio(100f / 140f)
                .clip(SharedGalleryCoverShape)
                .background(fluent.sunken)
        ) {
            if (imageRequest != null) {
                AsyncImage(
                    model = imageRequest,
                    contentDescription = gallery.title,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(SharedGalleryCoverShape)
                        .graphicsLayer { alpha = if (maskedByAvoid) 0.14f else 1f }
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

            if (!selectionMode && !relationBadge.isNullOrBlank() && !maskedByAvoid) {
                val isPartBadge = relationBadge.startsWith("Part ") || relationBadge == "Prologue"
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .background(
                            color = if (isPartBadge) fluent.accent else PageBadgeBg,
                            shape = PageBadgeShape
                        )
                        .then(
                            if (isPartBadge) {
                                Modifier
                            } else {
                                Modifier.border(
                                    width = 0.75.dp,
                                    color = fluent.accent.copy(alpha = 0.65f),
                                    shape = PageBadgeShape
                                )
                            }
                        )
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = relationBadge,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (isPartBadge) FontWeight.Bold else FontWeight.SemiBold,
                        color = if (isPartBadge) fluent.onAccent else fluent.accent,
                        maxLines = 1
                    )
                }
            }

            if (gallery.pageCount > 0 || isDownloaded) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp),
                    shape = PageBadgeShape,
                    color = PageBadgeBg
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        if (isDownloaded) {
                            Icon(
                                imageVector = MetaIcons.CheckCircle,
                                contentDescription = "Downloaded offline",
                                tint = fluent.success,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                        val fmt = gallery.formatBadge
                        if (!fmt.isNullOrBlank()) {
                            Text(
                                text = fmt,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = fluent.accent
                            )
                        }
                        if (gallery.pageCount > 0) {
                            Text(
                                text = "${gallery.pageCount}P",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White
                            )
                        }
                    }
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
                        painter = painterResource(Res.drawable.ic_meta_eye_off),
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
                enter = SelectionEnter,
                exit = SelectionExit,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(if (selected) fluent.accent else UnselectedCheckBg)
                        .border(
                            width = 1.5.dp,
                            color = if (selected) fluent.onAccent else Color.White.copy(alpha = 0.85f),
                            shape = CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (selected) {
                        Icon(
                            painter = painterResource(Res.drawable.ic_check),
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
                        fontWeight = FontWeight.Medium,
                        color = fluent.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = gallery.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = fluent.textPrimary,
                    minLines = 2,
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
                        VectorLanguageFlag(
                            language = gallery.language,
                            width = 20.dp,
                            height = 14.dp
                        )
                        if (!parody.isNullOrBlank()) {
                            Surface(
                                shape = ParodyPillShape,
                                color = fluent.sunken,
                                border = BorderStroke(0.75.dp, fluent.borderStrong)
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
