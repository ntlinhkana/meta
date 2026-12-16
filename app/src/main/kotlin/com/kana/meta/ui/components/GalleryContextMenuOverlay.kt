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

fun Modifier.contextualBlurIfActive(active: Boolean): Modifier {
    return if (active && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        this.blur(12.dp)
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
    onFavoriteChanged: ((galleryId: Int, isFavorite: Boolean) -> Unit)? = null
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
    val hostNavBottomPx = with(density) { WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding().toPx() }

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

    val edgeMarginPx = with(density) { 12.dp.toPx() }
    val gapPx = with(density) { 10.dp.toPx() }
    var measuredMenuHeightPx by remember(target.gallery.id, target.localPath) {
        mutableIntStateOf(with(density) { 216.dp.roundToPx() })
    }
    var hasMeasuredMenu by remember(target.gallery.id, target.localPath) { mutableStateOf(false) }
    var popupOriginOnScreen by remember { mutableStateOf(Offset.Zero) }
    var hasPopupOrigin by remember(target.gallery.id, target.localPath) { mutableStateOf(false) }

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

    val baseScrimAlpha = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) 0.44f else 0.68f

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
            val safeTopPx = statusTopPx + edgeMarginPx
            val safeBottomPx = (rootHeightPx - navBottomPx - edgeMarginPx).coerceAtLeast(safeTopPx + 120f)
            val safeHeightPx = (safeBottomPx - safeTopPx).coerceAtLeast(120f)

            val rawBounds = target.anchorBoundsInRoot
            val hasValidBounds = rawBounds.width > 20f && rawBounds.height > 20f
            val localLeft = rawBounds.left - popupOriginOnScreen.x
            val localTop = rawBounds.top - popupOriginOnScreen.y
            val localWidth = rawBounds.width
            val localHeight = rawBounds.height

            val cardWidthPx = if (hasValidBounds) {
                localWidth.coerceIn(with(density) { 100.dp.toPx() }, (rootWidthPx - 2f * edgeMarginPx).coerceAtLeast(120f))
            } else {
                with(density) { 164.dp.toPx() }
            }
            val isWideCard = hasValidBounds && cardWidthPx > rootWidthPx * 0.62f
            val compactMenuWidthDp = if (isWideCard) {
                with(density) { cardWidthPx.coerceAtMost(268.dp.toPx()).toDp() }
            } else {
                214.dp
            }
            val menuWidthPx = with(density) { compactMenuWidthDp.toPx() }

            val canPlaceBeside = hasValidBounds && !isWideCard &&
                (localLeft >= menuWidthPx + gapPx + edgeMarginPx ||
                    (rootWidthPx - (localLeft + cardWidthPx)) >= menuWidthPx + gapPx + edgeMarginPx)

            val maxCardDisplayHeightPx = if (canPlaceBeside) {
                (safeHeightPx * 0.78f).coerceAtLeast(with(density) { 120.dp.toPx() })
            } else {
                (safeHeightPx - measuredMenuHeightPx - gapPx).coerceAtLeast(with(density) { 96.dp.toPx() })
            }
            val cardHeightPx = if (hasValidBounds) {
                localHeight.coerceIn(with(density) { 72.dp.toPx() }, maxCardDisplayHeightPx)
            } else {
                with(density) { 220.dp.toPx() }
            }

            val cardLeftPx = if (hasValidBounds) {
                localLeft.coerceIn(edgeMarginPx, (rootWidthPx - cardWidthPx - edgeMarginPx).coerceAtLeast(edgeMarginPx))
            } else {
                (rootWidthPx - cardWidthPx) / 2f
            }

            val cardTopPx: Float
            val menuLeftPx: Float
            val menuTopPx: Float

            if (canPlaceBeside) {
                cardTopPx = localTop.coerceIn(safeTopPx, (safeBottomPx - cardHeightPx).coerceAtLeast(safeTopPx))
                val placeRight = (cardLeftPx + cardWidthPx * 0.5f) <= rootWidthPx * 0.5f
                menuLeftPx = if (placeRight) {
                    val rightCand = cardLeftPx + cardWidthPx + gapPx
                    if (rightCand + menuWidthPx + edgeMarginPx <= rootWidthPx) {
                        rightCand
                    } else {
                        (cardLeftPx - menuWidthPx - gapPx).coerceAtLeast(edgeMarginPx)
                    }
                } else {
                    val leftCand = cardLeftPx - menuWidthPx - gapPx
                    if (leftCand >= edgeMarginPx) {
                        leftCand
                    } else {
                        (cardLeftPx + cardWidthPx + gapPx).coerceAtMost((rootWidthPx - menuWidthPx - edgeMarginPx).coerceAtLeast(edgeMarginPx))
                    }
                }
                menuTopPx = cardTopPx.coerceIn(safeTopPx, (safeBottomPx - measuredMenuHeightPx).coerceAtLeast(safeTopPx))
            } else {
                val clampedInitialTop = if (hasValidBounds) {
                    localTop.coerceIn(safeTopPx, (safeBottomPx - cardHeightPx).coerceAtLeast(safeTopPx))
                } else {
                    safeTopPx
                }
                val spaceBelow = safeBottomPx - (clampedInitialTop + cardHeightPx + gapPx)
                val spaceAbove = clampedInitialTop - gapPx - safeTopPx
                if (spaceBelow >= measuredMenuHeightPx) {
                    cardTopPx = clampedInitialTop
                    menuTopPx = cardTopPx + cardHeightPx + gapPx
                } else if (spaceAbove >= measuredMenuHeightPx) {
                    cardTopPx = clampedInitialTop
                    menuTopPx = cardTopPx - gapPx - measuredMenuHeightPx
                } else {
                    val totalGroupH = cardHeightPx + gapPx + measuredMenuHeightPx
                    val groupTop = (safeTopPx + (safeHeightPx - totalGroupH) * 0.5f).coerceAtLeast(safeTopPx)
                    cardTopPx = groupTop
                    menuTopPx = (cardTopPx + cardHeightPx + gapPx).coerceAtMost((safeBottomPx - measuredMenuHeightPx).coerceAtLeast(safeTopPx))
                }
                menuLeftPx = if (isWideCard) {
                    (cardLeftPx + cardWidthPx - menuWidthPx).coerceIn(edgeMarginPx, (rootWidthPx - menuWidthPx - edgeMarginPx).coerceAtLeast(edgeMarginPx))
                } else {
                    (cardLeftPx + (cardWidthPx - menuWidthPx) * 0.5f).coerceIn(edgeMarginPx, (rootWidthPx - menuWidthPx - edgeMarginPx).coerceAtLeast(edgeMarginPx))
                }
            }

            if (hasValidBounds) {
                val p = if (reduceMotion) enterProgress.value.coerceIn(0f, 1f) else enterProgress.value.coerceIn(0f, 1.1f)
                val liftScale = 1f + 0.03f * p
                val animatedCardTop = localTop + (cardTopPx - localTop) * p.coerceIn(0f, 1f)
                Box(
                    modifier = Modifier
                        .offset { IntOffset(cardLeftPx.roundToInt(), animatedCardTop.roundToInt()) }
                        .width(with(density) { cardWidthPx.toDp() })
                        .heightIn(max = with(density) { (cardHeightPx + 4f).toDp() })
                        .graphicsLayer {
                            scaleX = liftScale
                            scaleY = liftScale
                            alpha = if (hasPopupOrigin) 1f else 0f
                        }
                        .shadow(22.dp, RoundedCornerShape(14.dp), clip = false)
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
                        relationBadge = target.relationBadge
                    )
                }
            }

            val menuProgress = if (reduceMotion) enterProgress.value.coerceIn(0f, 1f) else enterProgress.value.coerceIn(0f, 1.08f)
            val menuScale = 0.90f + 0.10f * menuProgress
            val maxMenuHeightDp = with(density) { (safeHeightPx - 12f).coerceAtLeast(140f).toDp() }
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
                        alpha = if (hasMeasuredMenu && hasPopupOrigin) (menuProgress * 1.4f).coerceIn(0f, 1f) else 0f
                        transformOrigin = TransformOrigin(
                            pivotFractionX = if (menuLeftPx >= cardLeftPx) 0f else 1f,
                            pivotFractionY = if (menuTopPx >= cardTopPx) 0f else 1f
                        )
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    ),
                shape = RoundedCornerShape(16.dp),
                color = fluent.surfaceElevated,
                shadowElevation = 18.dp,
                border = BorderStroke(1.dp, fluent.borderStrong)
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
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val readShortLabel = if (target.resumePage > 1) "P.${target.resumePage}" else "Read"
                        QuickMenuIconButton(
                            iconRes = R.drawable.ic_play,
                            label = readShortLabel,
                            tint = fluent.accent,
                            containerColor = fluent.accentContainer.copy(alpha = 0.55f),
                            modifier = Modifier.weight(1f),
                            onClick = {
                                if (!interactionsArmed) return@QuickMenuIconButton
                                onDismiss()
                                onReadNow(
                                    target.gallery.id.coerceAtLeast(0),
                                    target.resumePage.coerceAtLeast(1),
                                    resolvedLocalPath
                                )
                            }
                        )
                        if (target.isDownloaded) {
                            QuickMenuIconButton(
                                iconRes = R.drawable.ic_check_circle,
                                label = "Offline",
                                tint = fluent.success,
                                containerColor = fluent.surface,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    if (!interactionsArmed) return@QuickMenuIconButton
                                    onDismiss()
                                    onOpenDetail(target.gallery)
                                }
                            )
                        } else if (target.gallery.id > 0) {
                            QuickMenuIconButton(
                                iconRes = R.drawable.ic_meta_download,
                                label = "Save",
                                tint = fluent.textPrimary,
                                containerColor = fluent.surface,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    if (!interactionsArmed) return@QuickMenuIconButton
                                    onDismiss()
                                    container.downloadRepository.enqueueById(target.gallery.id)
                                    container.statusFeedback.show("Queued #${target.gallery.id} for download")
                                }
                            )
                        }
                        if (target.gallery.id > 0) {
                            QuickMenuIconButton(
                                iconRes = if (target.isFavorite) R.drawable.ic_favorite else R.drawable.ic_favorite_border,
                                label = if (target.isFavorite) "Saved" else "Fav",
                                tint = if (target.isFavorite) fluent.danger else fluent.textPrimary,
                                containerColor = fluent.surface,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    if (!interactionsArmed) return@QuickMenuIconButton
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
                                }
                            )
                        }
                    }

                    HorizontalDivider(
                        color = fluent.border,
                        modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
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
private fun QuickMenuIconButton(
    @DrawableRes iconRes: Int,
    label: String,
    tint: Color,
    containerColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    Surface(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(11.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(11.dp),
        color = containerColor,
        border = BorderStroke(1.dp, fluent.border)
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
    tint: Color = LocalFluentColors.current.textPrimary,
    bold: Boolean = false,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(17.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Medium,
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
    extraAction: QuickFabExtraAction? = null,
    fabBoundsInWindow: Rect = Rect.Zero,
    fabShape: Shape = RoundedCornerShape(16.dp),
    isSessionLocked: Boolean = false
) {
    if (!visible) return
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val containerSize = LocalWindowInfo.current.containerSize
    val hostNavBottomPx = with(density) { WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding().toPx() }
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

    val actions = remember(clipboardCode, offlineCount, extraAction) {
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
            add(
                SpeedDialItem(
                    key = "online",
                    label = "Search Online",
                    iconRes = R.drawable.ic_search,
                    onClick = {
                        if (!interactionsArmed) return@SpeedDialItem
                        onDismiss()
                        onSearchOnline()
                    }
                )
            )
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
                .background(Color.Black.copy(alpha = 0.45f * scrimAnim.value))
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

            val hasFabBounds = fabBoundsInWindow.width > 16f && fabBoundsInWindow.height > 16f
            val fabW = if (hasFabBounds) fabBoundsInWindow.width else defaultFabSizePx
            val fabH = if (hasFabBounds) fabBoundsInWindow.height else defaultFabSizePx
            val fabLeftPx = if (hasFabBounds) {
                (fabBoundsInWindow.left - popupOriginOnScreen.x).coerceIn(edgeMarginPx, (rootW - fabW - edgeMarginPx).coerceAtLeast(edgeMarginPx))
            } else {
                rootW - fabW - with(density) { 14.dp.toPx() }
            }
            val fabTopPx = if (hasFabBounds) {
                (fabBoundsInWindow.top - popupOriginOnScreen.y).coerceIn(statusTopPx + edgeMarginPx, (rootH - navBottomPx - fabH - edgeMarginPx).coerceAtLeast(statusTopPx + edgeMarginPx))
            } else {
                (rootH - navBottomPx - with(density) { 78.dp.toPx() } - fabH).coerceAtLeast(statusTopPx + edgeMarginPx)
            }
            val fabRightPx = fabLeftPx + fabW

            val columnLeftPx = (fabRightPx - dialColumnSize.width)
                .coerceIn(edgeMarginPx, (rootW - dialColumnSize.width - edgeMarginPx).coerceAtLeast(edgeMarginPx))
            val columnTopPx = (fabTopPx - dialGapPx - dialColumnSize.height)
                .coerceAtLeast(statusTopPx + edgeMarginPx)

            Column(
                modifier = Modifier
                    .offset { IntOffset(columnLeftPx.roundToInt(), columnTopPx.roundToInt()) }
                    .onSizeChanged { dialColumnSize = it }
                    .graphicsLayer { alpha = if (dialColumnSize.width > 0 && hasPopupOrigin) 1f else 0f }
                    .widthIn(max = 264.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(10.dp)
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

    val slidePx = with(density) { 18.dp.toPx() }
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
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = item.onClick),
        shape = RoundedCornerShape(14.dp),
        color = if (item.accent) fluent.accentContainer else fluent.surfaceElevated,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, if (item.accent) fluent.accent else fluent.borderStrong)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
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
