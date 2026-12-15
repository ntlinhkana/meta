package com.kana.meta.ui.components

import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import coil3.compose.AsyncImage
import com.kana.meta.R
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.policy.GalleryCodeJumpPolicy
import com.kana.meta.data.MetaContainer
import com.kana.meta.ui.theme.LocalFluentColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

fun Modifier.contextualBlurIfActive(active: Boolean): Modifier {
    return if (active && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        this.blur(10.dp)
    } else {
        this
    }
}

@Immutable
data class GalleryContextMenuTarget(
    val gallery: GallerySummary,
    val anchorBoundsInRoot: Rect,
    val localPath: String? = null,
    val isDownloaded: Boolean = false,
    val localCoverPath: String? = null,
    val isFavorite: Boolean = false,
    val resumePage: Int = 0,
    val canSelectMultiple: Boolean = false,
    val onSelectMultiple: (() -> Unit)? = null
)

@Immutable
data class QuickFabExtraAction(
    val label: String,
    @param:DrawableRes val iconRes: Int,
    val onClick: () -> Unit
)

fun readSafeClipboardGalleryCode(context: Context): Int? {
    return try {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val raw = cm?.primaryClip
            ?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)
            ?.coerceToText(context)
            ?.toString()
        GalleryCodeJumpPolicy.extractClipboardGalleryCode(raw)
    } catch (_: SecurityException) {
        null
    } catch (_: Throwable) {
        null
    }
}

@Composable
fun GalleryContextMenuOverlay(
    target: GalleryContextMenuTarget?,
    container: MetaContainer,
    onDismiss: () -> Unit,
    onReadNow: (galleryId: Int, page: Int, localPath: String?) -> Unit,
    onOpenDetail: (GallerySummary) -> Unit,
    onFindSimilar: ((galleryId: Int, title: String) -> Unit)? = null,
    onSearchArtist: ((artistQuery: String, artistName: String) -> Unit)? = null,
    onFavoriteChanged: ((galleryId: Int, isFavorite: Boolean) -> Unit)? = null
) {
    if (target == null) return
    val fluent = LocalFluentColors.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val scaleAnim = remember(target.gallery.id, target.localPath) { Animatable(0.94f) }
    LaunchedEffect(target.gallery.id, target.localPath) {
        scaleAnim.animateTo(
            targetValue = 1f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioLowBouncy,
                stiffness = Spring.StiffnessMediumLow
            )
        )
    }

    val statusTopPx = with(density) { WindowInsets.statusBars.asPaddingValues().calculateTopPadding().toPx() }
    val navBottomPx = with(density) { WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding().toPx() }
    val menuWidthDp = 216.dp
    val menuWidthPx = with(density) { menuWidthDp.toPx() }
    val edgeMarginPx = with(density) { 10.dp.toPx() }
    val gapPx = with(density) { 10.dp.toPx() }
    var measuredMenuHeightPx by remember { mutableIntStateOf(with(density) { 310.dp.roundToPx() }) }

    val resolvedLocalPath = remember(target, container) {
        target.localPath?.takeIf { it.isNotBlank() }
            ?: (if (target.gallery.id > 0) container.localLibraryIndex.getRecord(target.gallery.id)?.directory?.absolutePath else null)
            ?: target.gallery.localFolderPath
    }
    val artistName = remember(target.gallery.tags) {
        target.gallery.authorDisplay?.trim()?.takeIf { it.isNotEmpty() && !it.equals("Jane Doe", ignoreCase = true) }
    }
    val effectiveCover = target.localCoverPath?.takeIf { it.isNotBlank() } ?: target.gallery.thumbnailUrl
    val previewCoverReq = remember(context, effectiveCover) {
        com.kana.meta.data.cache.CoverImageRequestFactory.build(context, effectiveCover)
    }

    val scrimColor = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        Color(0xAD070A10)
    } else {
        Color(0xCF070A10)
    }

    Popup(
        alignment = Alignment.TopStart,
        onDismissRequest = onDismiss,
        properties = PopupProperties(
            focusable = true,
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            clippingEnabled = false
        )
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(scrimColor)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
        ) {
            val rootWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
            val rootHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
            val bounds = target.anchorBoundsInRoot
            val hasValidBounds = bounds.width > 20f && bounds.height > 20f
            val isWideSingleCol = hasValidBounds && bounds.width > rootWidthPx * 0.68f

            if (hasValidBounds && !isWideSingleCol) {
                val previewW = bounds.width.coerceIn(with(density) { 96.dp.toPx() }, rootWidthPx * 0.56f)
                val previewH = bounds.height.coerceIn(with(density) { 120.dp.toPx() }, rootHeightPx * 0.62f)
                val previewLeft = bounds.left.coerceIn(edgeMarginPx, (rootWidthPx - previewW - edgeMarginPx).coerceAtLeast(edgeMarginPx))
                val previewTop = bounds.top.coerceIn(
                    statusTopPx + edgeMarginPx,
                    (rootHeightPx - navBottomPx - previewH - edgeMarginPx).coerceAtLeast(statusTopPx + edgeMarginPx)
                )
                val cardScale = 0.97f + 0.06f * scaleAnim.value
                Box(
                    modifier = Modifier
                        .offset { IntOffset(previewLeft.roundToInt(), previewTop.roundToInt()) }
                        .size(
                            width = with(density) { previewW.toDp() },
                            height = with(density) { previewH.toDp() }
                        )
                        .graphicsLayer {
                            scaleX = cardScale
                            scaleY = cardScale
                        }
                        .shadow(18.dp, RoundedCornerShape(14.dp), clip = false)
                        .clip(RoundedCornerShape(14.dp))
                        .background(fluent.surfaceElevated)
                        .border(1.5.dp, fluent.accent, RoundedCornerShape(14.dp))
                        .clickable {
                            onDismiss()
                            onOpenDetail(target.gallery)
                        }
                ) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .background(fluent.sunken)
                        ) {
                            if (previewCoverReq != null) {
                                AsyncImage(
                                    model = previewCoverReq,
                                    contentDescription = target.gallery.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                        Text(
                            text = target.gallery.title,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = fluent.textPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            val menuLeftPx = when {
                !hasValidBounds -> (rootWidthPx - menuWidthPx) / 2f
                isWideSingleCol -> (bounds.right - menuWidthPx).coerceIn(
                    edgeMarginPx,
                    (rootWidthPx - menuWidthPx - edgeMarginPx).coerceAtLeast(edgeMarginPx)
                )
                bounds.center.x <= rootWidthPx / 2f -> {
                    val rightCandidate = bounds.right + gapPx
                    if (rightCandidate + menuWidthPx + edgeMarginPx <= rootWidthPx) {
                        rightCandidate
                    } else {
                        (rootWidthPx - menuWidthPx - edgeMarginPx).coerceAtLeast(edgeMarginPx)
                    }
                }
                else -> {
                    val leftCandidate = bounds.left - menuWidthPx - gapPx
                    if (leftCandidate >= edgeMarginPx) {
                        leftCandidate
                    } else {
                        edgeMarginPx
                    }
                }
            }

            val minTopPx = statusTopPx + edgeMarginPx
            val maxTopPx = (rootHeightPx - navBottomPx - measuredMenuHeightPx - edgeMarginPx).coerceAtLeast(minTopPx)
            val rawTopPx = when {
                !hasValidBounds -> (rootHeightPx - measuredMenuHeightPx) / 2f
                isWideSingleCol -> if (bounds.bottom + gapPx + measuredMenuHeightPx <= rootHeightPx - navBottomPx) {
                    bounds.bottom + gapPx
                } else {
                    bounds.top - measuredMenuHeightPx - gapPx
                }
                else -> bounds.top
            }
            val menuTopPx = rawTopPx.coerceIn(minTopPx, maxTopPx)

            Surface(
                modifier = Modifier
                    .offset { IntOffset(menuLeftPx.roundToInt(), menuTopPx.roundToInt()) }
                    .width(menuWidthDp)
                    .onSizeChanged { measuredMenuHeightPx = it.height }
                    .graphicsLayer {
                        scaleX = scaleAnim.value
                        scaleY = scaleAnim.value
                        alpha = ((scaleAnim.value - 0.90f) / 0.10f).coerceIn(0f, 1f)
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    ),
                shape = RoundedCornerShape(16.dp),
                color = fluent.surfaceElevated,
                shadowElevation = 16.dp,
                border = BorderStroke(1.dp, fluent.borderStrong)
            ) {
                Column(modifier = Modifier.padding(vertical = 6.dp)) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = target.gallery.title,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = fluent.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val metaSub = buildString {
                            if (target.gallery.id > 0) append("#${target.gallery.id}")
                            if (target.gallery.pageCount > 0) {
                                if (isNotEmpty()) append(" · ")
                                append("${target.gallery.pageCount}P")
                            }
                            if (target.isDownloaded) {
                                if (isNotEmpty()) append(" · ")
                                append("Offline")
                            }
                        }
                        if (metaSub.isNotEmpty()) {
                            Text(
                                text = metaSub,
                                style = MaterialTheme.typography.labelSmall,
                                color = fluent.textSecondary,
                                maxLines = 1
                            )
                        }
                    }

                    HorizontalDivider(color = fluent.border)

                    val readLabel = if (target.resumePage > 1) {
                        "Continue Page ${target.resumePage}"
                    } else {
                        "Read Now"
                    }
                    ContextMenuActionRow(
                        iconRes = R.drawable.ic_play,
                        label = readLabel,
                        tint = fluent.accent,
                        bold = true,
                        onClick = {
                            onDismiss()
                            onReadNow(
                                target.gallery.id.coerceAtLeast(0),
                                target.resumePage.coerceAtLeast(1),
                                resolvedLocalPath
                            )
                        }
                    )

                    if (target.isDownloaded) {
                        ContextMenuActionRow(
                            iconRes = R.drawable.ic_check_circle,
                            label = "Saved Offline · Details",
                            tint = fluent.success,
                            onClick = {
                                onDismiss()
                                onOpenDetail(target.gallery)
                            }
                        )
                    } else if (target.gallery.id > 0) {
                        ContextMenuActionRow(
                            iconRes = R.drawable.ic_meta_download,
                            label = "Download Offline",
                            onClick = {
                                onDismiss()
                                container.downloadRepository.enqueueById(target.gallery.id)
                                container.statusFeedback.show("Queued #${target.gallery.id} for download")
                            }
                        )
                    }

                    if (target.gallery.id > 0) {
                        ContextMenuActionRow(
                            iconRes = if (target.isFavorite) R.drawable.ic_favorite else R.drawable.ic_favorite_border,
                            label = if (target.isFavorite) "Remove Favorite" else "Add to Favorites",
                            tint = if (target.isFavorite) fluent.danger else fluent.textPrimary,
                            onClick = {
                                val gId = target.gallery.id
                                val nextFav = !target.isFavorite
                                onDismiss()
                                scope.launch {
                                    try {
                                        if (nextFav) {
                                            val existing = container.database.getGalleryById(gId)
                                                ?: container.localLibraryIndex.getRecord(gId)?.localGalleryItem?.detail
                                            if (existing != null) {
                                                container.database.addFavorite(existing)
                                            } else {
                                                val fetched = container.api.fetchGalleryDetail(gId, includeRelatedAndFav = false)
                                                container.database.addFavorite(fetched)
                                            }
                                        } else {
                                            container.database.removeFavorite(gId)
                                        }
                                        onFavoriteChanged?.invoke(gId, nextFav)
                                        var remoteOk = true
                                        if (container.loginManager.accountState.value.canSyncFavorites) {
                                            remoteOk = try {
                                                container.api.setOnlineFavorite(gId, nextFav)
                                                true
                                            } catch (ce: CancellationException) {
                                                throw ce
                                            } catch (_: Throwable) {
                                                false
                                            }
                                        }
                                        container.statusFeedback.show(
                                            when {
                                                !remoteOk && nextFav -> "Saved to local Favorites (offline)"
                                                !remoteOk -> "Removed from local Favorites (offline)"
                                                nextFav -> "Added to Favorites"
                                                else -> "Removed from Favorites"
                                            }
                                        )
                                    } catch (ce: CancellationException) {
                                        throw ce
                                    } catch (_: Throwable) {
                                        container.statusFeedback.show("Cannot reach nhentai to save favorite right now")
                                    }
                                }
                            }
                        )
                    }

                    if (target.gallery.id > 0 && onFindSimilar != null) {
                        ContextMenuActionRow(
                            iconRes = R.drawable.ic_search,
                            label = "Find Similar",
                            onClick = {
                                onDismiss()
                                onFindSimilar(target.gallery.id, target.gallery.title)
                            }
                        )
                    }

                    if (artistName != null && onSearchArtist != null) {
                        ContextMenuActionRow(
                            iconRes = R.drawable.ic_person,
                            label = "More by $artistName",
                            onClick = {
                                onDismiss()
                                onSearchArtist("artist:\"$artistName\"", artistName)
                            }
                        )
                    }

                    if (target.canSelectMultiple && target.onSelectMultiple != null) {
                        ContextMenuActionRow(
                            iconRes = R.drawable.ic_select_all,
                            label = "Select Multiple",
                            onClick = {
                                onDismiss()
                                target.onSelectMultiple.invoke()
                            }
                        )
                    }

                    HorizontalDivider(color = fluent.border, modifier = Modifier.padding(vertical = 2.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (target.gallery.id > 0) {
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(9.dp))
                                    .clickable {
                                        onDismiss()
                                        ClipboardFeedbackHelper.copyWithFeedback(
                                            context = context,
                                            haptic = haptic,
                                            statusFeedback = container.statusFeedback,
                                            label = "Gallery ID",
                                            rawValue = target.gallery.id.toString(),
                                            stripCountSuffix = false
                                        )
                                    },
                                shape = RoundedCornerShape(9.dp),
                                color = fluent.surface,
                                border = BorderStroke(1.dp, fluent.border)
                            ) {
                                Text(
                                    text = "Copy #${target.gallery.id}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = fluent.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp)
                                )
                            }
                        }
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(9.dp))
                                .clickable {
                                    onDismiss()
                                    ClipboardFeedbackHelper.copyWithFeedback(
                                        context = context,
                                        haptic = haptic,
                                        statusFeedback = container.statusFeedback,
                                        label = "Title",
                                        rawValue = target.gallery.title,
                                        stripCountSuffix = false
                                    )
                                },
                            shape = RoundedCornerShape(9.dp),
                            color = fluent.surface,
                            border = BorderStroke(1.dp, fluent.border)
                        ) {
                            Text(
                                text = "Copy Title",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.textPrimary,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ContextMenuActionRow(
    @DrawableRes iconRes: Int,
    label: String,
    tint: Color = LocalFluentColors.current.textPrimary,
    bold: Boolean = false,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 42.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
fun QuickSearchFabMenuOverlay(
    visible: Boolean,
    clipboardCode: Int?,
    offlineCount: Int,
    onDismiss: () -> Unit,
    onSearchOnline: () -> Unit,
    onSearchOffline: () -> Unit,
    onOpenCodeDialog: () -> Unit,
    onOpenClipboardCode: (Int) -> Unit,
    extraAction: QuickFabExtraAction? = null
) {
    if (!visible) return
    val fluent = LocalFluentColors.current
    val density = LocalDensity.current
    val navBottomDp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val scaleAnim = remember { Animatable(0.92f) }

    LaunchedEffect(Unit) {
        scaleAnim.animateTo(
            targetValue = 1f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioLowBouncy,
                stiffness = Spring.StiffnessMedium
            )
        )
    }

    Popup(
        alignment = Alignment.TopStart,
        onDismissRequest = onDismiss,
        properties = PopupProperties(
            focusable = true,
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            clippingEnabled = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0x99070A10))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
        ) {
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(
                        end = 14.dp,
                        bottom = navBottomDp + 126.dp
                    )
                    .width(232.dp)
                    .graphicsLayer {
                        scaleX = scaleAnim.value
                        scaleY = scaleAnim.value
                        alpha = ((scaleAnim.value - 0.88f) / 0.12f).coerceIn(0f, 1f)
                        translationY = with(density) { ((1f - scaleAnim.value) * 18.dp.toPx()) }
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    ),
                shape = RoundedCornerShape(16.dp),
                color = fluent.surfaceElevated,
                shadowElevation = 16.dp,
                border = BorderStroke(1.dp, fluent.borderStrong)
            ) {
                Column(modifier = Modifier.padding(vertical = 6.dp)) {
                    Text(
                        text = "Quick Search Actions",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = fluent.textTertiary,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                    )
                    HorizontalDivider(color = fluent.border)

                    if (clipboardCode != null) {
                        ContextMenuActionRow(
                            iconRes = R.drawable.ic_hashtag,
                            label = "Open #$clipboardCode (clipboard)",
                            tint = fluent.accent,
                            bold = true,
                            onClick = {
                                onDismiss()
                                onOpenClipboardCode(clipboardCode)
                            }
                        )
                    }

                    ContextMenuActionRow(
                        iconRes = R.drawable.ic_search,
                        label = "Search Online",
                        bold = clipboardCode == null,
                        tint = if (clipboardCode == null) fluent.accent else fluent.textPrimary,
                        onClick = {
                            onDismiss()
                            onSearchOnline()
                        }
                    )

                    ContextMenuActionRow(
                        iconRes = R.drawable.ic_hashtag,
                        label = "Jump to #ID...",
                        onClick = {
                            onDismiss()
                            onOpenCodeDialog()
                        }
                    )

                    ContextMenuActionRow(
                        iconRes = R.drawable.ic_folder,
                        label = if (offlineCount > 0) "Search Offline ($offlineCount)" else "Search Offline Library",
                        onClick = {
                            onDismiss()
                            onSearchOffline()
                        }
                    )

                    if (extraAction != null) {
                        ContextMenuActionRow(
                            iconRes = extraAction.iconRes,
                            label = extraAction.label,
                            onClick = {
                                onDismiss()
                                extraAction.onClick()
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun JumpToGalleryCodeDialog(
    visible: Boolean,
    initialCode: Int? = null,
    onDismiss: () -> Unit,
    onOpenGalleryById: (Int) -> Unit
) {
    if (!visible) return
    val fluent = LocalFluentColors.current
    var rawText by remember(initialCode) { mutableStateOf(initialCode?.toString().orEmpty()) }
    val focusRequester = remember { FocusRequester() }
    val parsedId = remember(rawText) {
        rawText.trim().removePrefix("#").toIntOrNull()?.takeIf { it in 1..9_999_999 }
    }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = fluent.surfaceElevated,
        titleContentColor = fluent.textPrimary,
        textContentColor = fluent.textSecondary,
        shape = RoundedCornerShape(18.dp),
        title = { Text("Jump to Gallery #ID") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Enter a 5- or 6-digit gallery code to open directly.",
                    style = MaterialTheme.typography.bodySmall,
                    color = fluent.textSecondary
                )
                OutlinedTextField(
                    value = rawText,
                    onValueChange = { next ->
                        rawText = next.filter { it.isDigit() }.take(7)
                    },
                    singleLine = true,
                    prefix = { Text("#") },
                    placeholder = { Text("177013") },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Go
                    ),
                    keyboardActions = KeyboardActions(
                        onGo = {
                            val id = parsedId
                            if (id != null) {
                                onDismiss()
                                onOpenGalleryById(id)
                            }
                        }
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val id = parsedId ?: return@Button
                    onDismiss()
                    onOpenGalleryById(id)
                },
                enabled = parsedId != null,
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = fluent.accent,
                    contentColor = fluent.onAccent
                )
            ) {
                Text(if (parsedId != null) "Open #$parsedId" else "Open")
            }
        }
    )
}
