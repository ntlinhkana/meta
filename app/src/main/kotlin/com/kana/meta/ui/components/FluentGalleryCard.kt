package com.kana.meta.ui.components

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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.kana.meta.R
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.policy.LibraryDisplayMode
import com.kana.meta.data.cache.CoverImageRequestFactory
import com.kana.meta.ui.theme.LocalFluentColors

private val CardShape = RoundedCornerShape(14.dp)
private val PageBadgeShape = RoundedCornerShape(7.dp)
private val ResumePillShape = RoundedCornerShape(8.dp)
private val ParodyPillShape = RoundedCornerShape(6.dp)
private val PageBadgeBg = Color(0xBD0D1117)
private val ResumePillBg = Color(0xE00D1117)
private val UnselectedCheckBg = Color(0x990F141D)
private val PosterOverlayBrush = Brush.verticalGradient(
    colors = listOf(Color.Transparent, Color(0xCC0A0D14))
)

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
            isHiddenForPeek = isHiddenForPeek,
            isPeekClone = isPeekClone
        )
        return
    }

    val fluent = LocalFluentColors.current
    val context = LocalContext.current
    val borderColor = if (selected) fluent.accent else fluent.border
    val borderWidth = if (selected) 2.dp else 1.dp

    val effectiveCoverUrl = localCoverPath?.takeIf { it.isNotBlank() } ?: gallery.thumbnailUrl
    val imageRequest = remember(context, effectiveCoverUrl) {
        CoverImageRequestFactory.build(context, effectiveCoverUrl)
    }

    val maskedByAvoid = isAvoided && !avoidedRevealed
    val author = remember(gallery.tags) { gallery.authorDisplay }
    val parody = remember(gallery.tags) { gallery.parodyDisplay }
    val hasBottomMeta = (gallery.language != Language.UNKNOWN && gallery.language != Language.ALL) ||
        !parody.isNullOrBlank() ||
        !subtitleMeta.isNullOrBlank()
    val progressFraction = remember(resumePage, gallery.pageCount) {
        if (resumePage > 1 && gallery.pageCount > 1) {
            (resumePage.toFloat() / gallery.pageCount.toFloat()).coerceIn(0.04f, 1f)
        } else {
            0f
        }
    }
    val showResumePill = resumePage > 1 && !maskedByAvoid && !selectionMode && onResumeClick != null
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
                if (!isPeekClone && onLongClickWithBounds != null) {
                    layoutCoordsRef[0] = coords
                }
            }
            .graphicsLayer { alpha = if (isHiddenForPeek) 0f else 1f }
            .clip(CardShape)
            .background(fluent.surface)
            .border(BorderStroke(borderWidth, borderColor), CardShape)
            .then(
                if (isPeekClone) {
                    Modifier.clickable {
                        if (maskedByAvoid && onRevealAvoided != null) {
                            onRevealAvoided()
                        } else {
                            onClick()
                        }
                    }
                } else {
                    Modifier.combinedClickable(
                        onClick = {
                            if (maskedByAvoid && onRevealAvoided != null) {
                                onRevealAvoided()
                            } else {
                                onClick()
                            }
                        },
                        onLongClick = effectiveLongClick
                    )
                }
            )
    ) {
        Box(
            modifier = coverModifier
                .metaSharedGalleryCover(gallery.id, enabled = enableSharedCover && !isPeekClone)
                .fillMaxWidth()
                .aspectRatio(100f / 140f)
                .clip(SharedGalleryCoverShape)
                .background(fluent.sunken)
        ) {
            if (imageRequest != null) {
                AsyncImage(
                    model = imageRequest,
                    contentDescription = gallery.title,
                    contentScale = if (displayMode == LibraryDisplayMode.COVER_POSTER) ContentScale.Crop else ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .then(if (maskedByAvoid) Modifier.graphicsLayer { alpha = 0.14f } else Modifier)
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
                val isPartBadge = relationBadge.startsWith("Part ")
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

            val hasFormatBadge = !gallery.formatBadge.isNullOrBlank()
            if (gallery.pageCount > 0 || isDownloaded || hasFormatBadge) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .background(PageBadgeBg, PageBadgeShape)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    if (isDownloaded) {
                        Icon(
                            painter = painterResource(R.drawable.ic_check_circle),
                            contentDescription = "Downloaded offline",
                            tint = fluent.success,
                            modifier = Modifier.size(12.dp)
                        )
                    }
                    if (hasFormatBadge) {
                        Text(
                            text = gallery.formatBadge.orEmpty(),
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

            if (displayMode == LibraryDisplayMode.COVER_POSTER && showTitles && !maskedByAvoid) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .background(PosterOverlayBrush)
                        .padding(
                            start = 8.dp,
                            end = 8.dp,
                            top = 24.dp,
                            bottom = if (progressFraction > 0f) 9.dp else 7.dp
                        )
                ) {
                    Text(
                        text = gallery.title,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = if (showResumePill) 26.dp else 0.dp)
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

            if (enableSelection && selectionMode) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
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
                            painter = painterResource(R.drawable.ic_check),
                            contentDescription = "Selected",
                            tint = fluent.onAccent,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
        }

        if (showTitles && displayMode != LibraryDisplayMode.COVER_POSTER) {
            val isCompact = displayMode == LibraryDisplayMode.COMPACT
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = if (isCompact) 7.dp else 8.dp,
                        vertical = if (isCompact) 5.dp else 7.dp
                    ),
                verticalArrangement = Arrangement.spacedBy(if (isCompact) 2.dp else 3.dp)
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
                    minLines = if (isCompact) 1 else 2,
                    maxLines = if (isCompact) 1 else 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (hasBottomMeta && !isCompact) {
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
                            Box(
                                modifier = Modifier
                                    .weight(1f, fill = false)
                                    .background(fluent.sunken, ParodyPillShape)
                                    .border(0.75.dp, fluent.borderStrong, ParodyPillShape)
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = parody,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = fluent.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (!subtitleMeta.isNullOrBlank()) {
                            Spacer(Modifier.weight(1f))
                            Text(
                                text = subtitleMeta,
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = fluent.textTertiary,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                } else if (!subtitleMeta.isNullOrBlank() && isCompact) {
                    Text(
                        text = subtitleMeta,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = fluent.textTertiary,
                        maxLines = 1
                    )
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
    isHiddenForPeek: Boolean = false,
    isPeekClone: Boolean = false
) {
    val fluent = LocalFluentColors.current
    val context = LocalContext.current
    val borderColor = if (selected) fluent.accent else fluent.border
    val borderWidth = if (selected) 2.dp else 1.dp
    val effectiveCoverUrl = localCoverPath?.takeIf { it.isNotBlank() } ?: gallery.thumbnailUrl
    val imageRequest = remember(context, effectiveCoverUrl) {
        CoverImageRequestFactory.build(context, effectiveCoverUrl)
    }
    val maskedByAvoid = isAvoided && !avoidedRevealed
    val author = remember(gallery.tags) { gallery.authorDisplay }
    val parody = remember(gallery.tags) { gallery.parodyDisplay }
    val progressFraction = remember(resumePage, gallery.pageCount) {
        if (resumePage > 1 && gallery.pageCount > 1) {
            (resumePage.toFloat() / gallery.pageCount.toFloat()).coerceIn(0.04f, 1f)
        } else {
            0f
        }
    }

    val rowCoordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val effectiveRowLongClick: (() -> Unit)? = when {
        onLongClickWithBounds != null -> {
            {
                val coords = rowCoordsRef[0]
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
                if (!isPeekClone && onLongClickWithBounds != null) {
                    rowCoordsRef[0] = coords
                }
            }
            .graphicsLayer { alpha = if (isHiddenForPeek) 0f else 1f }
            .clip(CardShape)
            .background(fluent.surface)
            .border(BorderStroke(borderWidth, borderColor), CardShape)
            .then(
                if (isPeekClone) {
                    Modifier.clickable {
                        if (maskedByAvoid && onRevealAvoided != null) {
                            onRevealAvoided()
                        } else {
                            onClick()
                        }
                    }
                } else {
                    Modifier.combinedClickable(
                        onClick = {
                            if (maskedByAvoid && onRevealAvoided != null) {
                                onRevealAvoided()
                            } else {
                                onClick()
                            }
                        },
                        onLongClick = effectiveRowLongClick
                    )
                }
            )
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = coverModifier
                .metaSharedGalleryCover(gallery.id, enabled = enableSharedCover && !isPeekClone)
                .size(width = 66.dp, height = 94.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(fluent.sunken)
        ) {
            if (imageRequest != null) {
                AsyncImage(
                    model = imageRequest,
                    contentDescription = gallery.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .then(if (maskedByAvoid) Modifier.graphicsLayer { alpha = 0.14f } else Modifier)
                )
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
                            .background(if (progressFraction >= 0.999f) fluent.success else fluent.accent)
                    )
                }
            }
            if (enableSelection && selectionMode) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(4.dp)
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(if (selected) fluent.accent else UnselectedCheckBg)
                        .border(1.2.dp, Color.White.copy(alpha = 0.85f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    if (selected) {
                        Icon(
                            painter = painterResource(R.drawable.ic_check),
                            contentDescription = "Selected",
                            tint = fluent.onAccent,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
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
                fontWeight = FontWeight.SemiBold,
                color = fluent.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                VectorLanguageFlag(
                    language = gallery.language,
                    width = 18.dp,
                    height = 13.dp
                )
                if (isDownloaded) {
                    Icon(
                        painter = painterResource(R.drawable.ic_check_circle),
                        contentDescription = null,
                        tint = fluent.success,
                        modifier = Modifier.size(13.dp)
                    )
                }
                val metaLine = subtitleMeta?.takeIf { it.isNotBlank() } ?: buildString {
                    if (!gallery.formatBadge.isNullOrBlank()) {
                        append(gallery.formatBadge)
                        append(" · ")
                    }
                    if (gallery.pageCount > 0) {
                        append("${gallery.pageCount}P")
                    }
                    if (!parody.isNullOrBlank()) {
                        if (isNotEmpty()) append(" · ")
                        append(parody)
                    }
                }
                if (metaLine.isNotBlank()) {
                    Text(
                        text = metaLine,
                        style = MaterialTheme.typography.labelSmall,
                        color = fluent.textTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        if (!selectionMode && !maskedByAvoid && onResumeClick != null) {
            val isResuming = resumePage > 1
            val isCompleted = gallery.pageCount > 1 && resumePage >= gallery.pageCount
            val ctaText = when {
                isCompleted -> "P.$resumePage ✓"
                isResuming && gallery.pageCount > 0 -> "P.$resumePage/${gallery.pageCount} ▶"
                isResuming -> "P.$resumePage ▶"
                else -> "Read ▶"
            }
            Surface(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onResumeClick() },
                shape = RoundedCornerShape(10.dp),
                color = if (isResuming) fluent.accentContainer else fluent.surfaceElevated,
                border = BorderStroke(
                    1.dp,
                    if (isCompleted) fluent.success else if (isResuming) fluent.accent else fluent.borderStrong
                )
            ) {
                Text(
                    text = ctaText,
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.SemiBold,
                    color = if (isCompleted) fluent.success else if (isResuming) fluent.accent else fluent.textPrimary,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                )
            }
        }
    }
}
