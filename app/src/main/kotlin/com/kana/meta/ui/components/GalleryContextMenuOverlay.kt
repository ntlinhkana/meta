package com.kana.meta.ui.components

import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.view.View
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.kana.meta.R
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.model.TagType
import com.kana.meta.core.policy.GalleryCodeJumpPolicy
import com.kana.meta.core.policy.LibraryDisplayMode
import com.kana.meta.data.MetaContainer
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

fun computeScreenBounds(view: View, coords: LayoutCoordinates): Rect {
    if (!coords.isAttached) return Rect.Zero
    val loc = IntArray(2)
    view.getLocationOnScreen(loc)
    val pos = coords.positionInWindow()
    val sz = coords.size
    val left = loc[0].toFloat() + pos.x
    val top = loc[1].toFloat() + pos.y
    return Rect(left, top, left + sz.width.toFloat(), top + sz.height.toFloat())
}

fun computeScreenOrigin(view: View, coords: LayoutCoordinates): Offset {
    if (!coords.isAttached) return Offset.Zero
    val loc = IntArray(2)
    view.getLocationOnScreen(loc)
    val pos = coords.positionInWindow()
    return Offset(loc[0].toFloat() + pos.x, loc[1].toFloat() + pos.y)
}

fun Modifier.contextualBlurIfActive(active: Boolean, radius: Dp = 9.dp): Modifier {
    return if (active && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        this.blur(radius)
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
    val onSelectMultiple: (() -> Unit)? = null,
    val displayMode: LibraryDisplayMode = LibraryDisplayMode.COMFORTABLE,
    val showTitles: Boolean = true,
    val subtitleMeta: String? = null,
    val relationBadge: String? = null,
    val isAvoided: Boolean = false,
    val avoidedRevealed: Boolean = false
) {
    fun matchesCard(galleryId: Int, cardLocalPath: String? = null): Boolean {
        if (!cardLocalPath.isNullOrBlank() && !localPath.isNullOrBlank()) {
            return cardLocalPath == localPath
        }
        return galleryId > 0 && gallery.id == galleryId
    }
}

@Immutable
data class QuickFabExtraAction(
    val label: String,
    @param:DrawableRes val iconRes: Int,
    val onClick: () -> Unit
)

private data class SpeedDialItem(
    val key: String,
    val label: String,
    @param:DrawableRes val iconRes: Int,
    val accent: Boolean = false,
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
    onFavoriteChanged: ((galleryId: Int, isFavorite: Boolean) -> Unit)? = null,
    bottomNavBarHeight: Dp = 0.dp
) {
    if (target == null) return
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val containerSize = LocalWindowInfo.current.containerSize
    val isSessionLocked by container.isSessionLocked.collectAsState()
    val hostStatusTopPx = with(density) { WindowInsets.statusBars.asPaddingValues().calculateTopPadding().toPx() }
    val hostNavBottomPx = with(density) { rememberMainShellNavBarInset().toPx() }

    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        onDismiss()
    }
    LaunchedEffect(isSessionLocked) {
        if (isSessionLocked) onDismiss()
    }
    val initialConfigKey = remember(target.gallery.id, target.localPath) {
        configuration.orientation to containerSize
    }
    val currentConfigKey = configuration.orientation to containerSize
    LaunchedEffect(currentConfigKey) {
        if (currentConfigKey != initialConfigKey) {
            onDismiss()
        }
    }

    var interactionsArmed by remember(target.gallery.id, target.localPath) { mutableStateOf(false) }
    LaunchedEffect(target.gallery.id, target.localPath) {
        delay(170L)
        interactionsArmed = true
    }

    val enterProgress = remember(target.gallery.id, target.localPath) { Animatable(0f) }
    LaunchedEffect(target.gallery.id, target.localPath, reduceMotion) {
        if (reduceMotion) {
            enterProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 110)
            )
        } else {
            enterProgress.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioLowBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
        }
    }

    val resolvedLocalPath = remember(target, container) {
        target.localPath?.takeIf { it.isNotBlank() }
            ?: (if (target.gallery.id > 0) container.localLibraryIndex.getRecord(target.gallery.id)?.directory?.absolutePath else null)
            ?: target.gallery.localFolderPath
    }
    val primaryCreatorTag = remember(target.gallery.tags) {
        val cand = target.gallery.tags.forType(TagType.ARTIST).firstOrNull()
            ?: target.gallery.tags.forType(TagType.GROUP).firstOrNull()
        cand?.takeIf { it.name.isNotBlank() && !it.name.equals("Jane Doe", ignoreCase = true) }
    }
    val estimatedActionRows = remember(target, onFindSimilar, primaryCreatorTag, onSearchArtist) {
        var count = 1
        if (target.gallery.id > 0 && onFindSimilar != null) count++
        if (primaryCreatorTag != null && onSearchArtist != null) count++
        if (target.canSelectMultiple && target.onSelectMultiple != null) count++
        count
    }

    val horizontalMarginPx = with(density) { 12.dp.toPx() }
    val verticalSafePadPx = with(density) { 14.dp.toPx() }
    val bottomBarClearancePx = with(density) { bottomNavBarHeight.toPx() }
    val gapPx = with(density) { 10.dp.toPx() }
    var measuredMenuHeightPx by remember(target.gallery.id, target.localPath) {
        mutableIntStateOf(with(density) { (66 + estimatedActionRows * 44).dp.roundToPx() })
    }
    var hasMeasuredMenu by remember(target.gallery.id, target.localPath) { mutableStateOf(false) }
    var measuredCardHeightPx by remember(target.gallery.id, target.localPath) { mutableIntStateOf(0) }
    var popupOriginOnScreen by remember { mutableStateOf(Offset.Zero) }
    var hasPopupOrigin by remember(target.gallery.id, target.localPath) { mutableStateOf(false) }

    val baseScrimAlpha = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) 0.40f else 0.64f

    Popup(
        alignment = Alignment.TopStart,
        onDismissRequest = onDismiss,
        properties = PopupProperties(
            focusable = true,
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
            clippingEnabled = false
        )
    ) {
        val popupView = LocalView.current
        val popupStatusTopPx = with(density) { WindowInsets.statusBars.asPaddingValues().calculateTopPadding().toPx() }
        val popupNavBottomPx = with(density) { WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding().toPx() }
        val statusTopPx = maxOf(hostStatusTopPx, popupStatusTopPx)
        val navBottomPx = maxOf(hostNavBottomPx, popupNavBottomPx)
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { coords ->
                    if (coords.isAttached) {
                        popupOriginOnScreen = computeScreenOrigin(popupView, coords)
                        hasPopupOrigin = true
                    }
                }
                .background(Color.Black.copy(alpha = baseScrimAlpha * enterProgress.value.coerceIn(0f, 1f)))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { if (interactionsArmed) onDismiss() }
                )
        ) {
            val rootWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
            val rootHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
            val safeTopPx = statusTopPx + verticalSafePadPx
            val safeBottomPx = (rootHeightPx - navBottomPx - bottomBarClearancePx - verticalSafePadPx)
                .coerceAtLeast(safeTopPx + with(density) { 160.dp.toPx() })
            val safeHeightPx = (safeBottomPx - safeTopPx)
                .coerceAtLeast(with(density) { 160.dp.toPx() })

            val rawBounds = target.anchorBoundsInRoot
            val hasValidBounds = rawBounds.width > 20f && rawBounds.height > 20f
            val localLeft = rawBounds.left - popupOriginOnScreen.x
            val localTop = rawBounds.top - popupOriginOnScreen.y
            val localWidth = rawBounds.width
            val localHeight = rawBounds.height

            val cardWidthPx = if (hasValidBounds) {
                localWidth.coerceIn(
                    with(density) { 96.dp.toPx() },
                    (rootWidthPx - 2f * horizontalMarginPx).coerceAtLeast(120f)
                )
            } else {
                with(density) { 168.dp.toPx() }
            }
            val isSingleColOrDetailed = target.displayMode == LibraryDisplayMode.DETAILED_LIST ||
                (hasValidBounds && cardWidthPx > rootWidthPx * 0.62f)
            val maxAvailMenuWidthDp = with(density) {
                (rootWidthPx - 2f * horizontalMarginPx).coerceAtLeast(160f).toDp()
            }
            val compactMenuWidthDp = (
                if (isSingleColOrDetailed) {
                    220.dp
                } else {
                    with(density) { cardWidthPx.toDp() }.coerceIn(184.dp, 232.dp)
                }
            ).coerceAtMost(maxAvailMenuWidthDp)
            val menuWidthPx = with(density) { compactMenuWidthDp.toPx() }

            val maxMenuHeightPx = (safeHeightPx - with(density) { 96.dp.toPx() } - gapPx)
                .coerceAtLeast(with(density) { 132.dp.toPx() })
            val maxMenuHeightDp = with(density) { maxMenuHeightPx.toDp() }
            val effectiveMenuHeightPx = measuredMenuHeightPx.toFloat().coerceAtMost(maxMenuHeightPx)

            val maxCardDisplayHeightPx = minOf(
                safeHeightPx * 0.42f,
                (safeHeightPx - effectiveMenuHeightPx - gapPx).coerceAtLeast(with(density) { 88.dp.toPx() })
            )
            val peekCoverMaxHeightDp = if (
                hasValidBounds &&
                target.displayMode != LibraryDisplayMode.DETAILED_LIST &&
                localHeight > maxCardDisplayHeightPx
            ) {
                val naturalCoverPx = cardWidthPx * 1.4f
                val footerPx = (localHeight - naturalCoverPx).coerceIn(0f, maxCardDisplayHeightPx * 0.48f)
                val cappedCoverPx = (maxCardDisplayHeightPx - footerPx)
                    .coerceAtLeast(with(density) { 64.dp.toPx() })
                with(density) { cappedCoverPx.toDp() }
            } else {
                Dp.Unspecified
            }

            val plannedCardHeightPx = if (hasValidBounds) {
                localHeight.coerceIn(with(density) { 64.dp.toPx() }, maxCardDisplayHeightPx)
            } else {
                with(density) { 210.dp.toPx() }
            }
            val effectiveCardHeightPx = if (measuredCardHeightPx > 0) {
                measuredCardHeightPx.toFloat().coerceAtMost(maxCardDisplayHeightPx + 4f)
            } else {
                plannedCardHeightPx
            }

            val cardLeftPx = if (hasValidBounds) {
                localLeft.coerceIn(
                    horizontalMarginPx,
                    (rootWidthPx - cardWidthPx - horizontalMarginPx).coerceAtLeast(horizontalMarginPx)
                )
            } else {
                (rootWidthPx - cardWidthPx) * 0.5f
            }

            val totalStageHeightPx = effectiveCardHeightPx + gapPx + effectiveMenuHeightPx
            val maxCardTopPx = (safeBottomPx - totalStageHeightPx).coerceAtLeast(safeTopPx)
            val targetCardTopPx = if (hasValidBounds) {
                localTop.coerceIn(safeTopPx, maxCardTopPx)
            } else {
                safeTopPx
            }
            val startCardTopPx = if (hasValidBounds) {
                localTop.coerceIn(safeTopPx, (safeBottomPx - effectiveCardHeightPx).coerceAtLeast(safeTopPx))
            } else {
                safeTopPx
            }
            val clampedProgress = enterProgress.value.coerceIn(0f, 1f)
            val animatedCardTop = startCardTopPx + (targetCardTopPx - startCardTopPx) * clampedProgress
            val menuTopPx = (targetCardTopPx + effectiveCardHeightPx + gapPx)
                .coerceIn(safeTopPx, (safeBottomPx - effectiveMenuHeightPx).coerceAtLeast(safeTopPx))

            val maxMenuLeftPx = (rootWidthPx - menuWidthPx - horizontalMarginPx).coerceAtLeast(horizontalMarginPx)
            val alignFlushLeft = !isSingleColOrDetailed && (cardLeftPx + cardWidthPx * 0.5f) <= rootWidthPx * 0.505f
            val menuLeftPx = if (alignFlushLeft) {
                cardLeftPx.coerceIn(horizontalMarginPx, maxMenuLeftPx)
            } else {
                (cardLeftPx + cardWidthPx - menuWidthPx).coerceIn(horizontalMarginPx, maxMenuLeftPx)
            }

            if (hasValidBounds) {
                val p = if (reduceMotion) clampedProgress else enterProgress.value.coerceIn(0f, 1.03f)
                val liftScale = 0.97f + 0.03f * p
                Box(
                    modifier = Modifier
                        .offset { IntOffset(cardLeftPx.roundToInt(), animatedCardTop.roundToInt()) }
                        .width(with(density) { cardWidthPx.toDp() })
                        .heightIn(max = with(density) { (maxCardDisplayHeightPx + 4f).toDp() })
                        .onSizeChanged { measuredCardHeightPx = it.height }
                        .graphicsLayer {
                            scaleX = liftScale
                            scaleY = liftScale
                            alpha = if (hasPopupOrigin) 1f else 0f
                        }
                        .shadow(16.dp, RoundedCornerShape(14.dp), clip = false)
                ) {
                    FluentGalleryCard(
                        gallery = target.gallery,
                        onClick = {
                            if (!interactionsArmed) return@FluentGalleryCard
                            onDismiss()
                            onOpenDetail(target.gallery)
                        },
                        enableSharedCover = false,
                        showTitles = target.showTitles,
                        isAvoided = target.isAvoided,
                        avoidedRevealed = target.avoidedRevealed,
                        isDownloaded = target.isDownloaded,
                        localCoverPath = target.localCoverPath,
                        resumePage = target.resumePage,
                        displayMode = target.displayMode,
                        subtitleMeta = target.subtitleMeta,
                        relationBadge = target.relationBadge,
                        isPeekClone = true,
                        peekCoverMaxHeight = peekCoverMaxHeightDp
                    )
                }
            }

            val menuProgress = if (reduceMotion) clampedProgress else enterProgress.value.coerceIn(0f, 1.04f)
            val menuScale = 0.92f + 0.08f * menuProgress
            val menuSlidePx = with(density) { 8.dp.toPx() }
            Surface(
                modifier = Modifier
                    .offset { IntOffset(menuLeftPx.roundToInt(), menuTopPx.roundToInt()) }
                    .width(compactMenuWidthDp)
                    .heightIn(max = maxMenuHeightDp)
                    .onSizeChanged {
                        measuredMenuHeightPx = it.height
                        hasMeasuredMenu = true
                    }
                    .graphicsLayer {
                        scaleX = menuScale
                        scaleY = menuScale
                        translationY = (1f - clampedProgress) * menuSlidePx
                        alpha = if (hasMeasuredMenu && hasPopupOrigin) (menuProgress * 1.4f).coerceIn(0f, 1f) else 0f
                        transformOrigin = TransformOrigin(
                            pivotFractionX = if (alignFlushLeft) 0f else 1f,
                            pivotFractionY = 0f
                        )
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    ),
                shape = RoundedCornerShape(20.dp),
                color = fluent.surfaceElevated.copy(alpha = 0.96f),
                shadowElevation = 16.dp,
                border = BorderStroke(0.5.dp, fluent.textPrimary.copy(alpha = 0.10f))
            ) {
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 6.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val readShortLabel = when {
                            target.resumePage <= 1 -> "Read"
                            compactMenuWidthDp >= 216.dp && target.resumePage < 100 -> "Continue P.${target.resumePage}"
                            else -> "P.${target.resumePage}"
                        }
                        PeekQuickActionTile(
                            iconRes = R.drawable.ic_play,
                            label = readShortLabel,
                            tint = fluent.accent,
                            containerColor = fluent.accentContainer.copy(alpha = 0.62f),
                            onClick = {
                                if (!interactionsArmed) return@PeekQuickActionTile
                                onDismiss()
                                onReadNow(
                                    target.gallery.id.coerceAtLeast(0),
                                    target.resumePage.coerceAtLeast(1),
                                    resolvedLocalPath
                                )
                            },
                            modifier = Modifier.weight(1f)
                        )
                        if (target.isDownloaded) {
                            PeekQuickActionTile(
                                iconRes = R.drawable.ic_check_circle,
                                label = "Saved",
                                tint = fluent.success,
                                containerColor = Color.Transparent,
                                onClick = {
                                    if (!interactionsArmed) return@PeekQuickActionTile
                                    onDismiss()
                                    onOpenDetail(target.gallery)
                                },
                                modifier = Modifier.weight(1f)
                            )
                        } else if (target.gallery.id > 0) {
                            PeekQuickActionTile(
                                iconRes = R.drawable.ic_meta_download,
                                label = "Save",
                                tint = fluent.textPrimary,
                                containerColor = Color.Transparent,
                                onClick = {
                                    if (!interactionsArmed) return@PeekQuickActionTile
                                    onDismiss()
                                    container.downloadRepository.enqueueById(target.gallery.id)
                                    container.statusFeedback.show("Queued #${target.gallery.id} for download")
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (target.gallery.id > 0) {
                            PeekQuickActionTile(
                                iconRes = if (target.isFavorite) R.drawable.ic_favorite else R.drawable.ic_favorite_border,
                                label = if (target.isFavorite) "Favorited" else "Fav",
                                tint = if (target.isFavorite) fluent.danger else fluent.textPrimary,
                                containerColor = Color.Transparent,
                                onClick = {
                                    if (!interactionsArmed) return@PeekQuickActionTile
                                    val gId = target.gallery.id
                                    val nextFav = !target.isFavorite
                                    onDismiss()
                                    container.toggleFavoriteFromOverlay(
                                        galleryId = gId,
                                        nextFavorite = nextFav,
                                        onCompleted = { nowFav ->
                                            onFavoriteChanged?.invoke(gId, nowFav)
                                        }
                                    )
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = fluent.textPrimary.copy(alpha = 0.08f),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp)
                    )

                    if (target.gallery.id > 0 && onFindSimilar != null) {
                        ContextMenuActionRow(
                            iconRes = R.drawable.ic_search,
                            label = "Find Similar",
                            onClick = {
                                if (!interactionsArmed) return@ContextMenuActionRow
                                onDismiss()
                                onFindSimilar(target.gallery.id, target.gallery.title)
                            }
                        )
                    }

                    if (primaryCreatorTag != null && onSearchArtist != null) {
                        ContextMenuActionRow(
                            iconRes = R.drawable.ic_person,
                            label = "More by ${primaryCreatorTag.name}",
                            onClick = {
                                if (!interactionsArmed) return@ContextMenuActionRow
                                onDismiss()
                                onSearchArtist(primaryCreatorTag.toQueryTag(TagStatus.ACCEPTED), primaryCreatorTag.name)
                            }
                        )
                    }

                    if (target.gallery.id > 0) {
                        ContextMenuActionRow(
                            iconRes = R.drawable.ic_hashtag,
                            label = "Copy #${target.gallery.id}",
                            onClick = {
                                if (!interactionsArmed) return@ContextMenuActionRow
                                onDismiss()
                                ClipboardFeedbackHelper.copyWithFeedback(
                                    context = context,
                                    haptic = haptic,
                                    statusFeedback = container.statusFeedback,
                                    label = "Gallery ID",
                                    rawValue = target.gallery.id.toString(),
                                    stripCountSuffix = false
                                )
                            }
                        )
                    } else {
                        ContextMenuActionRow(
                            iconRes = R.drawable.ic_content_copy,
                            label = "Copy Title",
                            onClick = {
                                if (!interactionsArmed) return@ContextMenuActionRow
                                onDismiss()
                                ClipboardFeedbackHelper.copyWithFeedback(
                                    context = context,
                                    haptic = haptic,
                                    statusFeedback = container.statusFeedback,
                                    label = "Title",
                                    rawValue = target.gallery.title,
                                    stripCountSuffix = false
                                )
                            }
                        )
                    }

                    if (target.canSelectMultiple && target.onSelectMultiple != null) {
                        ContextMenuActionRow(
                            iconRes = R.drawable.ic_select_all,
                            label = "Select Multiple",
                            onClick = {
                                if (!interactionsArmed) return@ContextMenuActionRow
                                onDismiss()
                                target.onSelectMultiple.invoke()
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PeekQuickActionTile(
    @DrawableRes iconRes: Int,
    label: String,
    tint: Color,
    containerColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = containerColor
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = tint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ContextMenuActionRow(
    @DrawableRes iconRes: Int,
    label: String,
    onClick: () -> Unit,
    tint: Color = LocalFluentColors.current.textPrimary
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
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
            fontWeight = FontWeight.Medium,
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
    onSearchOffline: () -> Unit,
    onOpenCodeDialog: () -> Unit,
    onOpenClipboardCode: (Int) -> Unit,
    onRandom: (() -> Unit)? = null,
    randomLabel: String = "Random",
    extraAction: QuickFabExtraAction? = null,
    fabBoundsInWindow: Rect = Rect.Zero,
    bottomNavBarHeight: Dp = 0.dp,
    fabShape: Shape = RoundedCornerShape(16.dp),
    isSessionLocked: Boolean = false
) {
    if (!visible) return
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val containerSize = LocalWindowInfo.current.containerSize
    val hostNavBottomPx = with(density) { rememberMainShellNavBarInset().toPx() }
    val hostStatusTopPx = with(density) { WindowInsets.statusBars.asPaddingValues().calculateTopPadding().toPx() }

    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        onDismiss()
    }
    LaunchedEffect(isSessionLocked) {
        if (isSessionLocked) onDismiss()
    }
    val initialConfigKey = remember {
        configuration.orientation to containerSize
    }
    val currentConfigKey = configuration.orientation to containerSize
    LaunchedEffect(currentConfigKey) {
        if (currentConfigKey != initialConfigKey) {
            onDismiss()
        }
    }

    var interactionsArmed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(170L)
        interactionsArmed = true
    }

    val scrimAnim = remember { Animatable(0f) }
    val fabMorphAnim = remember { Animatable(0f) }
    var popupOriginOnScreen by remember { mutableStateOf(Offset.Zero) }
    var hasPopupOrigin by remember { mutableStateOf(false) }
    var dialColumnSize by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(reduceMotion) {
        launch {
            scrimAnim.animateTo(1f, tween(durationMillis = if (reduceMotion) 100 else 160))
        }
        launch {
            if (reduceMotion) {
                fabMorphAnim.animateTo(1f, tween(durationMillis = 110))
            } else {
                fabMorphAnim.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMedium
                    )
                )
            }
        }
    }

    val actions = remember(clipboardCode, offlineCount, onRandom, randomLabel, extraAction) {
        buildList {
            if (extraAction != null) {
                add(
                    SpeedDialItem(
                        key = "extra",
                        label = extraAction.label,
                        iconRes = extraAction.iconRes,
                        onClick = {
                            if (!interactionsArmed) return@SpeedDialItem
                            onDismiss()
                            extraAction.onClick()
                        }
                    )
                )
            }
            if (onRandom != null) {
                add(
                    SpeedDialItem(
                        key = "random",
                        label = randomLabel,
                        iconRes = R.drawable.ic_shuffle,
                        onClick = {
                            if (!interactionsArmed) return@SpeedDialItem
                            onDismiss()
                            onRandom()
                        }
                    )
                )
            }
            add(
                SpeedDialItem(
                    key = "offline",
                    label = if (offlineCount > 0) "Search Offline ($offlineCount)" else "Search Offline",
                    iconRes = R.drawable.ic_folder,
                    onClick = {
                        if (!interactionsArmed) return@SpeedDialItem
                        onDismiss()
                        onSearchOffline()
                    }
                )
            )
            add(
                SpeedDialItem(
                    key = "jump",
                    label = "Jump to #ID",
                    iconRes = R.drawable.ic_hashtag,
                    onClick = {
                        if (!interactionsArmed) return@SpeedDialItem
                        onDismiss()
                        onOpenCodeDialog()
                    }
                )
            )
            if (clipboardCode != null) {
                add(
                    SpeedDialItem(
                        key = "clip",
                        label = "Open #$clipboardCode",
                        iconRes = R.drawable.ic_hashtag,
                        accent = true,
                        onClick = {
                            if (!interactionsArmed) return@SpeedDialItem
                            onDismiss()
                            onOpenClipboardCode(clipboardCode)
                        }
                    )
                )
            }
        }
    }

    val baseScrimAlpha = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) 0.38f else 0.62f
    val bottomBarClearancePx = with(density) { bottomNavBarHeight.toPx() }
    val verticalSafePadPx = with(density) { 14.dp.toPx() }

    Popup(
        alignment = Alignment.TopStart,
        onDismissRequest = onDismiss,
        properties = PopupProperties(
            focusable = true,
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
            clippingEnabled = false
        )
    ) {
        val popupView = LocalView.current
        val popupNavBottomPx = with(density) { WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding().toPx() }
        val popupStatusTopPx = with(density) { WindowInsets.statusBars.asPaddingValues().calculateTopPadding().toPx() }
        val navBottomPx = maxOf(hostNavBottomPx, popupNavBottomPx)
        val statusTopPx = maxOf(hostStatusTopPx, popupStatusTopPx)
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { coords ->
                    if (coords.isAttached) {
                        popupOriginOnScreen = computeScreenOrigin(popupView, coords)
                        hasPopupOrigin = true
                    }
                }
                .background(Color.Black.copy(alpha = baseScrimAlpha * scrimAnim.value))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { if (interactionsArmed) onDismiss() }
                )
        ) {
            val rootW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
            val rootH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
            val defaultFabSizePx = with(density) { FloatingControlHeight.toPx() }
            val edgeMarginPx = with(density) { 12.dp.toPx() }
            val dialGapPx = with(density) { 12.dp.toPx() }
            val safeTopPx = statusTopPx + verticalSafePadPx
            val safeBottomPx = (rootH - navBottomPx - bottomBarClearancePx - verticalSafePadPx)
                .coerceAtLeast(safeTopPx + defaultFabSizePx)

            val hasFabBounds = fabBoundsInWindow.width > 16f && fabBoundsInWindow.height > 16f
            val fabW = if (hasFabBounds) fabBoundsInWindow.width else defaultFabSizePx
            val fabH = if (hasFabBounds) fabBoundsInWindow.height else defaultFabSizePx
            val fabLeftPx = if (hasFabBounds) {
                (fabBoundsInWindow.left - popupOriginOnScreen.x).coerceIn(
                    edgeMarginPx,
                    (rootW - fabW - edgeMarginPx).coerceAtLeast(edgeMarginPx)
                )
            } else {
                rootW - fabW - edgeMarginPx
            }
            val fabTopPx = if (hasFabBounds) {
                (fabBoundsInWindow.top - popupOriginOnScreen.y).coerceIn(
                    safeTopPx,
                    (safeBottomPx - fabH).coerceAtLeast(safeTopPx)
                )
            } else {
                (safeBottomPx - fabH).coerceAtLeast(safeTopPx)
            }
            val fabRightPx = fabLeftPx + fabW

            val columnLeftPx = (fabRightPx - dialColumnSize.width)
                .coerceIn(edgeMarginPx, (rootW - dialColumnSize.width - edgeMarginPx).coerceAtLeast(edgeMarginPx))
            val columnTopPx = (fabTopPx - dialGapPx - dialColumnSize.height)
                .coerceAtLeast(safeTopPx)

            Column(
                modifier = Modifier
                    .offset { IntOffset(columnLeftPx.roundToInt(), columnTopPx.roundToInt()) }
                    .onSizeChanged { dialColumnSize = it }
                    .graphicsLayer { alpha = if (dialColumnSize.width > 0 && hasPopupOrigin) 1f else 0f }
                    .widthIn(max = 264.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                actions.forEachIndexed { idx, item ->
                    val reverseIdx = (actions.lastIndex - idx).coerceAtLeast(0)
                    SpeedDialActionPill(
                        item = item,
                        staggerDelayMs = if (reduceMotion) 0L else reverseIdx * 24L,
                        reduceMotion = reduceMotion
                    )
                }
            }

            Box(
                modifier = Modifier
                    .offset { IntOffset(fabLeftPx.roundToInt(), fabTopPx.roundToInt()) }
                    .graphicsLayer { alpha = if (hasPopupOrigin) 1f else 0f }
                    .size(
                        width = with(density) { fabW.toDp() },
                        height = with(density) { fabH.toDp() }
                    )
            ) {
                EditorialScreentoneSurface(
                    shape = fabShape,
                    onClick = { if (interactionsArmed) onDismiss() },
                    elevation = 10.dp,
                    pressedScale = 0.94f,
                    modifier = Modifier.fillMaxSize()
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_close),
                        contentDescription = "Close quick actions",
                        tint = fluent.onAccent,
                        modifier = Modifier
                            .size(24.dp)
                            .graphicsLayer {
                                val mv = if (reduceMotion) fabMorphAnim.value.coerceIn(0f, 1f) else fabMorphAnim.value
                                rotationZ = -45f + 45f * mv
                                val s = 0.85f + 0.15f * mv
                                scaleX = s
                                scaleY = s
                            }
                    )
                }
            }
        }
    }
}

@Composable
private fun SpeedDialActionPill(
    item: SpeedDialItem,
    staggerDelayMs: Long,
    reduceMotion: Boolean
) {
    val fluent = LocalFluentColors.current
    val density = LocalDensity.current
    val anim = remember(item.key) { Animatable(0f) }

    LaunchedEffect(item.key, reduceMotion) {
        if (staggerDelayMs > 0L) {
            delay(staggerDelayMs)
        }
        if (reduceMotion) {
            anim.animateTo(1f, tween(durationMillis = 100))
        } else {
            anim.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioLowBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
        }
    }

    val slidePx = with(density) { 16.dp.toPx() }
    Surface(
        modifier = Modifier
            .graphicsLayer {
                val v = if (reduceMotion) anim.value.coerceIn(0f, 1f) else anim.value
                alpha = (v * 1.4f).coerceIn(0f, 1f)
                translationY = (1f - v.coerceIn(0f, 1f)) * slidePx
                val s = 0.88f + 0.12f * v
                scaleX = s
                scaleY = s
                transformOrigin = TransformOrigin(1f, 0.5f)
            }
            .heightIn(min = 42.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = item.onClick),
        shape = RoundedCornerShape(16.dp),
        color = if (item.accent) fluent.accentContainer.copy(alpha = 0.96f) else fluent.surfaceElevated.copy(alpha = 0.96f),
        shadowElevation = 12.dp,
        border = BorderStroke(
            0.5.dp,
            if (item.accent) fluent.accent.copy(alpha = 0.35f) else fluent.textPrimary.copy(alpha = 0.10f)
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 15.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Icon(
                painter = painterResource(item.iconRes),
                contentDescription = null,
                tint = if (item.accent) fluent.accent else fluent.textPrimary,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = item.label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = if (item.accent) fluent.accent else fluent.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun JumpToGalleryCodeDialog(
    visible: Boolean,
    initialCode: Int? = null,
    onDismiss: () -> Unit,
    onOpenGalleryById: (Int) -> Unit,
    isSessionLocked: Boolean = false
) {
    if (!visible) return
    val fluent = LocalFluentColors.current
    var rawText by remember(initialCode) { mutableStateOf(initialCode?.toString().orEmpty()) }
    val focusRequester = remember { FocusRequester() }
    val parsedId = remember(rawText) {
        rawText.trim().removePrefix("#").toIntOrNull()?.takeIf { it in 1..9_999_999 }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        onDismiss()
    }
    LaunchedEffect(isSessionLocked) {
        if (isSessionLocked) onDismiss()
    }
    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = fluent.surfaceElevated,
        titleContentColor = fluent.textPrimary,
        textContentColor = fluent.textSecondary,
        shape = RoundedCornerShape(20.dp),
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
                        val parsedJump = if (next.any { !it.isDigit() }) {
                            GalleryCodeJumpPolicy.parseJumpTarget(next)
                        } else {
                            null
                        }
                        rawText = parsedJump?.galleryId?.toString()
                            ?: next.filter { it.isDigit() }.take(7)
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
                        .registerFocusedTextFieldBounds()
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
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = fluent.accent,
                    contentColor = fluent.onAccent
                )
            ) {
                Text("Open")
            }
        }
    )
}
