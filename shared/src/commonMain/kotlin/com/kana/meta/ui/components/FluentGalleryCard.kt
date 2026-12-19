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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.policy.LibraryDisplayMode
import com.kana.meta.data.cache.CoverImageRequestFactory
import com.kana.meta.resources.Res
import com.kana.meta.resources.ic_check
import com.kana.meta.resources.ic_meta_eye_off
import com.kana.meta.ui.theme.LocalFluentColors
import org.jetbrains.compose.resources.painterResource

private val CardShape = RoundedCornerShape(14.dp)
private val PageBadgeShape = RoundedCornerShape(7.dp)
private val ResumePillShape = RoundedCornerShape(8.dp)
private val ParodyPillShape = RoundedCornerShape(6.dp)
private val PageBadgeBg = Color(0xBD0D1117)
private val ResumePillBg = Color(0xE00D1117)
private val PosterOverlayBg = Color(0xB80A0D14)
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
    onLongClickWithBounds: ((Rect) -> Unit)? = null,
    showTitles: Boolean = true,
    isAvoided: Boolean = false,
    avoidedRevealed: Boolean = false,
    onRevealAvoided: (() -> Unit)? = null,
    enableSelection: Boolean = false,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    isDownloaded: Boolean = false,
    localCoverPath: String? = null,
    resumePage: Int = 0,
    onResumeClick: (() -> Unit)? = null,
    displayMode: LibraryDisplayMode = LibraryDisplayMode.COMFORTABLE,
    subtitleMeta: String? = null,
    relationBadge: String? = null,
    isHiddenForPeek: Boolean = false,
    isPeekClone: Boolean = false
) {
    if (displayMode == LibraryDisplayMode.DETAILED_LIST) {
        FluentGalleryDetailedRow(
            gallery = gallery,
            onClick = onClick,
            modifier = modifier,
            coverModifier = coverModifier,
            enableSharedCover = enableSharedCover,
            onLongClick = onLongClick,
            onLongClickWithBounds = onLongClickWithBounds,
            isAvoided = isAvoided,
            avoidedRevealed = avoidedRevealed,
            onRevealAvoided = onRevealAvoided,
            enableSelection = enableSelection,
            selectionMode = selectionMode,
            selected = selected,
            isDownloaded = isDownloaded,
            localCoverPath = localCoverPath,
            resumePage = resumePage,
            onResumeClick = onResumeClick,
            subtitleMeta = subtitleMeta,
            relationBadge = relationBadge,
            isHiddenForPeek = isHiddenForPeek,
            isPeekClone = isPeekClone
        )
        return
    }

    val fluent = LocalFluentColors.current
    val borderColor = when {
        selected -> fluent.accent
        isPeekClone -> fluent.textPrimary.copy(alpha = 0.14f)
        else -> fluent.border
    }
    val borderWidth = when {
        selected -> 2.dp
        isPeekClone -> 0.5.dp
        else -> 1.dp
    }

    val effectiveCoverUrl = localCoverPath?.takeIf { it.isNotBlank() } ?: gallery.thumbnailUrl
    val imageRequest = remember(effectiveCoverUrl) {
        CoverImageRequestFactory.build(rawUrl = effectiveCoverUrl)
    }

    val maskedByAvoid = isAvoided && !avoidedRevealed
    val author = remember(gallery.tags) { gallery.authorDisplay }
    val parody = remember(gallery.tags) { gallery.parodyDisplay }
    val hasBottomMeta = (gallery.language != Language.UNKNOWN && gallery.language != Language.ALL) || !parody.isNullOrBlank()
    val progressFraction = remember(resumePage, gallery.pageCount) {
        when {
            resumePage <= 1 || gallery.pageCount <= 1 -> 0f
            resumePage >= gallery.pageCount -> 1f
            else -> (resumePage.toFloat() / gallery.pageCount.toFloat()).coerceIn(0.04f, 0.98f)
        }
    }
    val showResumePill = resumePage > 1 && onResumeClick != null && !selectionMode && !maskedByAvoid
    val layoutCoordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val effectiveLongClick: (() -> Unit)? = when {
        onLongClickWithBounds != null -> {
            {
                val coords = layoutCoordsRef[0]
                val bounds = if (coords != null && coords.isAttached) {
                    val pos = coords.positionInRoot()
                    Rect(
                        left = pos.x,
                        top = pos.y,
                        right = pos.x + coords.size.width.toFloat(),
                        bottom = pos.y + coords.size.height.toFloat()
                    )
                } else {
                    Rect.Zero
                }
                onLongClickWithBounds(bounds)
            }
        }
        onLongClick != null -> onLongClick
        else -> null
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .onPlaced { coords ->
                if (onLongClickWithBounds != null) {
                    layoutCoordsRef[0] = coords
                }
            }
            .then(if (isHiddenForPeek) Modifier.graphicsLayer { alpha = 0f } else Modifier)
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
                onLongClick = effectiveLongClick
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
                    contentScale = if (isPeekClone || displayMode == LibraryDisplayMode.COVER_POSTER) ContentScale.Crop else ContentScale.Fit,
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

            if (displayMode == LibraryDisplayMode.COVER_POSTER && showTitles && !maskedByAvoid) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .background(PosterOverlayBg)
                        .padding(
                            start = 8.dp,
                            end = 8.dp,
                            top = if (showResumePill) 28.dp else 8.dp,
                            bottom = if (progressFraction > 0f) 9.dp else 7.dp
                        )
                ) {
                    Text(
                        text = gallery.title,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (showResumePill) {
                val isCompleted = gallery.pageCount > 1 && resumePage >= gallery.pageCount
                val pillLabel = when {
                    isCompleted -> "P.$resumePage ✓"
                    gallery.pageCount > 0 -> "P.$resumePage/${gallery.pageCount} ▶"
                    else -> "P.$resumePage ▶"
                }
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(
                            start = 6.dp,
                            bottom = if (progressFraction > 0f) 7.dp else 6.dp
                        )
                        .clip(ResumePillShape)
                        .clickable { onResumeClick?.invoke() },
                    shape = ResumePillShape,
                    color = ResumePillBg,
                    border = BorderStroke(
                        0.85.dp,
                        if (isCompleted) fluent.success.copy(alpha = 0.75f) else fluent.accent.copy(alpha = 0.8f)
                    )
                ) {
                    Text(
                        text = pillLabel,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        color = if (isCompleted) fluent.success else Color.White,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
                    )
                }
            }

            if (progressFraction > 0f && !maskedByAvoid) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .align(Alignment.BottomCenter)
                        .background(Color.Black.copy(alpha = 0.45f))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(progressFraction)
                            .background(
                                if (progressFraction >= 0.999f) fluent.success else fluent.accent
                            )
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

        if (showTitles && displayMode != LibraryDisplayMode.COVER_POSTER) {
            val compact = displayMode == LibraryDisplayMode.COMPACT
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = if (compact) 5.dp else 7.dp),
                verticalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 3.dp)
            ) {
                if (!compact && !author.isNullOrBlank()) {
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
                    minLines = if (compact) 1 else 2,
                    maxLines = if (compact) 1 else 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (compact && !subtitleMeta.isNullOrBlank()) {
                    Text(
                        text = subtitleMeta,
                        style = MaterialTheme.typography.labelSmall,
                        color = fluent.textTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                } else if (!compact && hasBottomMeta) {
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FluentGalleryDetailedRow(
    gallery: GallerySummary,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    coverModifier: Modifier = Modifier,
    enableSharedCover: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onLongClickWithBounds: ((Rect) -> Unit)? = null,
    isAvoided: Boolean = false,
    avoidedRevealed: Boolean = false,
    onRevealAvoided: (() -> Unit)? = null,
    enableSelection: Boolean = false,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    isDownloaded: Boolean = false,
    localCoverPath: String? = null,
    resumePage: Int = 0,
    onResumeClick: (() -> Unit)? = null,
    subtitleMeta: String? = null,
    relationBadge: String? = null,
    isHiddenForPeek: Boolean = false,
    isPeekClone: Boolean = false
) {
    val fluent = LocalFluentColors.current
    val effectiveCoverUrl = localCoverPath?.takeIf { it.isNotBlank() } ?: gallery.thumbnailUrl
    val imageRequest = remember(effectiveCoverUrl) {
        CoverImageRequestFactory.build(rawUrl = effectiveCoverUrl)
    }
    val maskedByAvoid = isAvoided && !avoidedRevealed
    val author = remember(gallery.tags) { gallery.authorDisplay }
    val parody = remember(gallery.tags) { gallery.parodyDisplay }
    val borderColor = when {
        selected -> fluent.accent
        isPeekClone -> fluent.textPrimary.copy(alpha = 0.14f)
        else -> fluent.border
    }
    val borderWidth = when {
        selected -> 2.dp
        isPeekClone -> 0.5.dp
        else -> 1.dp
    }
    val layoutCoordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val effectiveLongClick: (() -> Unit)? = when {
        onLongClickWithBounds != null -> {
            {
                val coords = layoutCoordsRef[0]
                val bounds = if (coords != null && coords.isAttached) {
                    val pos = coords.positionInRoot()
                    Rect(
                        left = pos.x,
                        top = pos.y,
                        right = pos.x + coords.size.width.toFloat(),
                        bottom = pos.y + coords.size.height.toFloat()
                    )
                } else {
                    Rect.Zero
                }
                onLongClickWithBounds(bounds)
            }
        }
        onLongClick != null -> onLongClick
        else -> null
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .onPlaced { coords ->
                if (onLongClickWithBounds != null) {
                    layoutCoordsRef[0] = coords
                }
            }
            .then(if (isHiddenForPeek) Modifier.graphicsLayer { alpha = 0f } else Modifier)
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
                onLongClick = effectiveLongClick
            )
            .padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = coverModifier
                .metaSharedGalleryCover(gallery.id, enabled = enableSharedCover)
                .width(72.dp)
                .aspectRatio(100f / 140f)
                .clip(RoundedCornerShape(10.dp))
                .background(fluent.sunken),
            contentAlignment = Alignment.Center
        ) {
            if (imageRequest != null) {
                AsyncImage(
                    model = imageRequest,
                    contentDescription = gallery.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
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
            if (selectionMode) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(4.dp)
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(if (selected) fluent.accent else UnselectedCheckBg)
                        .border(1.5.dp, if (selected) fluent.onAccent else Color.White, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    if (selected) {
                        Icon(
                            painter = painterResource(Res.drawable.ic_check),
                            contentDescription = "Selected",
                            tint = fluent.onAccent,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
            } else if (isDownloaded) {
                Icon(
                    imageVector = MetaIcons.CheckCircle,
                    contentDescription = "Downloaded offline",
                    tint = fluent.success,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(14.dp)
                )
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (!relationBadge.isNullOrBlank()) {
                Text(
                    text = relationBadge,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.accent,
                    maxLines = 1
                )
            }
            Text(
                text = gallery.title,
                style = MaterialTheme.typography.titleSmall,
                color = fluent.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (!author.isNullOrBlank()) {
                Text(
                    text = author,
                    style = MaterialTheme.typography.labelSmall,
                    color = fluent.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (gallery.language != Language.UNKNOWN && gallery.language != Language.ALL) {
                    VectorLanguageFlag(
                        language = gallery.language,
                        width = 18.dp,
                        height = 12.dp
                    )
                }
                val metaLabel = subtitleMeta ?: listOfNotNull(
                    gallery.formatBadge,
                    gallery.pageCount.takeIf { it > 0 }?.let { "${it}P" },
                    parody
                ).joinToString(" · ")
                if (metaLabel.isNotBlank()) {
                    Text(
                        text = metaLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = fluent.textTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        if (onResumeClick != null && !selectionMode && !maskedByAvoid) {
            val isCompleted = resumePage > 1 && gallery.pageCount > 1 && resumePage >= gallery.pageCount
            val label = when {
                isCompleted -> "P.$resumePage ✓"
                resumePage > 1 -> "P.$resumePage ▶"
                else -> "Read ▶"
            }
            Surface(
                modifier = Modifier
                    .clip(ResumePillShape)
                    .clickable(onClick = onResumeClick),
                shape = ResumePillShape,
                color = fluent.accentContainer,
                border = BorderStroke(1.dp, fluent.accent.copy(alpha = 0.65f))
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.SemiBold,
                    color = if (isCompleted) fluent.success else fluent.accent,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                )
            }
        }
    }
}
