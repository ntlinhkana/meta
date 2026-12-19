package com.kana.meta.ui.screens.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.ReadingMode
import com.kana.meta.core.policy.DisplayAdjustmentParams
import com.kana.meta.core.policy.ReaderBackgroundMode
import com.kana.meta.core.policy.ReaderColorPreset
import com.kana.meta.core.policy.ReaderSpreadMode
import com.kana.meta.core.policy.ReaderTapAction
import com.kana.meta.core.policy.ReaderTapInvertMode
import com.kana.meta.core.policy.ReaderTapZoneLayout
import com.kana.meta.core.policy.ReaderVisualPolicy
import com.kana.meta.data.cache.CoverImageRequestFactory
import com.kana.meta.resources.Res
import com.kana.meta.resources.ic_arrow_back
import com.kana.meta.resources.ic_arrow_forward
import com.kana.meta.resources.ic_check_circle
import com.kana.meta.resources.ic_close
import com.kana.meta.resources.ic_favorite
import com.kana.meta.resources.ic_favorite_border
import com.kana.meta.ui.components.BeforeAfterMangaPreviewCard
import com.kana.meta.ui.components.FluentSpringSwitch
import com.kana.meta.ui.components.MetaIcons
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import org.jetbrains.compose.resources.painterResource
import kotlin.math.abs
import kotlin.math.roundToInt

private val DisplayAdjustmentParamsSaver: Saver<DisplayAdjustmentParams, List<Int>> = Saver(
    save = { it.toSaveableIntList() },
    restore = { DisplayAdjustmentParams.fromSaveableIntList(it) }
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReaderVisualStudioOverlay(
    visible: Boolean,
    galleryId: Int,
    hasLayoutGalleryOverride: Boolean,
    hasVisualGalleryOverride: Boolean,
    committedDisplayParams: DisplayAdjustmentParams,
    effectiveReadingMode: ReadingMode,
    effectiveUseRtl: Boolean,
    effectiveAutoCrop: Boolean,
    effectiveSpreadMode: ReaderSpreadMode,
    effectiveCoverSingle: Boolean,
    bleedCutout: Boolean,
    keepScreenOn: Boolean,
    tapZoneLayout: ReaderTapZoneLayout,
    tapInvertMode: ReaderTapInvertMode,
    navigateToPan: Boolean,
    leftHandedControls: Boolean = false,
    confirmExitOnBack: Boolean = true,
    volumeOverride: Boolean = false,
    volumeYieldMedia: Boolean = true,
    autoScrollActive: Boolean,
    autoScrollSpeedDp: Int,
    imageLoader: ImageLoader? = null,
    currentPagePreviewPathOrUrl: String? = null,
    detectedPageBgArgb: Int? = null,
    onDismiss: () -> Unit,
    onApplyDisplayParams: (params: DisplayAdjustmentParams, applyToThisGalleryOnly: Boolean) -> Unit,
    onSelectReadingMode: (ReadingMode) -> Unit,
    onToggleUseRtl: (Boolean) -> Unit,
    onToggleAutoCrop: (Boolean) -> Unit,
    onSelectSpreadMode: (ReaderSpreadMode) -> Unit,
    onToggleCoverSingle: (Boolean) -> Unit,
    onToggleBleedCutout: (Boolean) -> Unit,
    onToggleKeepScreenOn: (Boolean) -> Unit,
    onSelectTapZoneLayout: (ReaderTapZoneLayout) -> Unit,
    onSelectTapInvertMode: (ReaderTapInvertMode) -> Unit,
    onPreviewTapZones: () -> Unit,
    onToggleNavigateToPan: (Boolean) -> Unit,
    onToggleLeftHandedControls: (Boolean) -> Unit = {},
    onToggleConfirmExitOnBack: (Boolean) -> Unit = {},
    onToggleVolumeYieldMedia: (Boolean) -> Unit = {},
    onToggleAutoScroll: (Boolean) -> Unit,
    onUpdateAutoScrollSpeed: (Int) -> Unit,
    onSaveGalleryOverride: () -> Unit,
    onClearGalleryOverride: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val density = LocalDensity.current
    val containerSize = LocalWindowInfo.current.containerSize
    val windowWidthDp = remember(containerSize.width, density) {
        if (containerSize.width > 0) with(density) { containerSize.width.toDp() } else 0.dp
    }
    val windowHeightDp = remember(containerSize.height, density) {
        if (containerSize.height > 0) with(density) { containerSize.height.toDp() } else 0.dp
    }
    val isLandscapeTwoColumn = windowHeightDp > 0.dp &&
        windowHeightDp < 460.dp &&
        windowWidthDp >= 520.dp
    val maxStudioHeight = remember(windowHeightDp, isLandscapeTwoColumn) {
        when {
            windowHeightDp <= 0.dp -> 520.dp
            isLandscapeTwoColumn -> (windowHeightDp * 0.86f).coerceIn(260.dp, 420.dp)
            else -> (windowHeightDp * 0.74f).coerceIn(280.dp, 680.dp)
        }
    }
    val landscapePreviewPaneHeight = remember(maxStudioHeight) {
        (maxStudioHeight - 190.dp).coerceIn(112.dp, 186.dp)
    }

    var activeTab by rememberSaveable { mutableIntStateOf(0) }
    var draftDisplay by rememberSaveable(stateSaver = DisplayAdjustmentParamsSaver) {
        mutableStateOf(committedDisplayParams)
    }
    var applyThisGalleryOnly by rememberSaveable {
        mutableStateOf(hasVisualGalleryOverride)
    }
    var wasVisible by remember { mutableStateOf(visible) }
    LaunchedEffect(visible) {
        if (visible && !wasVisible) {
            draftDisplay = committedDisplayParams
            applyThisGalleryOnly = hasVisualGalleryOverride
        }
        wasVisible = visible
    }
    val hasPendingDisplayChanges = draftDisplay != committedDisplayParams ||
        (galleryId > 0 && applyThisGalleryOnly != hasVisualGalleryOverride)

    AnimatedVisibility(
        visible = visible,
        enter = if (reduceMotion) fadeIn(tween(120)) else fadeIn(tween(150)) + slideInVertically(tween(190)) { it / 2 },
        exit = if (reduceMotion) fadeOut(tween(100)) else fadeOut(tween(130)) + slideOutVertically(tween(160)) { it / 2 },
        modifier = Modifier.fillMaxSize()
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss
                    )
            )

            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .heightIn(max = maxStudioHeight)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    ),
                shape = RoundedCornerShape(22.dp),
                color = fluent.surfaceElevated.copy(alpha = 0.94f),
                border = BorderStroke(1.dp, fluent.borderStrong),
                shadowElevation = 10.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StudioTabPill(
                                label = "Display",
                                selected = activeTab == 0,
                                showUnsavedDot = hasPendingDisplayChanges,
                                onClick = { activeTab = 0 }
                            )
                            StudioTabPill(
                                label = "Layout",
                                selected = activeTab == 1,
                                onClick = { activeTab = 1 }
                            )
                            StudioTabPill(
                                label = "Controls",
                                selected = activeTab == 2,
                                onClick = { activeTab = 2 }
                            )
                        }
                        Surface(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .clickable(onClick = onDismiss),
                            shape = CircleShape,
                            color = fluent.surface,
                            border = BorderStroke(1.dp, fluent.border)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    painter = painterResource(Res.drawable.ic_close),
                                    contentDescription = "Close studio",
                                    tint = fluent.textPrimary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }

                    if (activeTab == 0 && isLandscapeTwoColumn) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(0.46f)
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                BeforeAfterMangaPreviewCard(
                                    draftParams = draftDisplay,
                                    isAmoledTheme = fluent.isAmoled,
                                    livePageUrlOrPath = currentPagePreviewPathOrUrl,
                                    imageLoader = imageLoader,
                                    compactOverlayMode = true,
                                    detectedPageBgArgb = detectedPageBgArgb,
                                    previewPaneHeight = landscapePreviewPaneHeight
                                )
                            }
                            Column(
                                modifier = Modifier
                                    .weight(0.54f)
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                DisplayStudioControlsContent(
                                    galleryId = galleryId,
                                    draftDisplay = draftDisplay,
                                    onDraftChange = { draftDisplay = it },
                                    applyThisGalleryOnly = applyThisGalleryOnly,
                                    onApplyThisGalleryOnlyChange = { applyThisGalleryOnly = it },
                                    bleedCutout = bleedCutout,
                                    onToggleBleedCutout = onToggleBleedCutout,
                                    keepScreenOn = keepScreenOn,
                                    onToggleKeepScreenOn = onToggleKeepScreenOn
                                )
                            }
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            when (activeTab) {
                                0 -> {
                                    BeforeAfterMangaPreviewCard(
                                        draftParams = draftDisplay,
                                        isAmoledTheme = fluent.isAmoled,
                                        livePageUrlOrPath = currentPagePreviewPathOrUrl,
                                        imageLoader = imageLoader,
                                        compactOverlayMode = true,
                                        detectedPageBgArgb = detectedPageBgArgb
                                    )
                                    DisplayStudioControlsContent(
                                        galleryId = galleryId,
                                        draftDisplay = draftDisplay,
                                        onDraftChange = { draftDisplay = it },
                                        applyThisGalleryOnly = applyThisGalleryOnly,
                                        onApplyThisGalleryOnlyChange = { applyThisGalleryOnly = it },
                                        bleedCutout = bleedCutout,
                                        onToggleBleedCutout = onToggleBleedCutout,
                                        keepScreenOn = keepScreenOn,
                                        onToggleKeepScreenOn = onToggleKeepScreenOn
                                    )
                                }

                                1 -> {
                                    StudioSectionLabel("Reading Mode")
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        ReadingMode.entries.forEach { rm ->
                                            StudioChoiceChip(
                                                label = rm.displayLabel,
                                                selected = effectiveReadingMode == rm,
                                                onClick = { onSelectReadingMode(rm) }
                                            )
                                        }
                                    }

                                    if (effectiveReadingMode == ReadingMode.PAGED) {
                                        StudioCompactToggle("Right-to-Left (RTL)", effectiveUseRtl, onToggleUseRtl)
                                        StudioSectionLabel("Double Spreads & Wide Gutter Split")
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            ReaderSpreadMode.entries.forEach { sm ->
                                                StudioChoiceChip(
                                                    label = sm.displayLabel,
                                                    selected = effectiveSpreadMode == sm,
                                                    onClick = { onSelectSpreadMode(sm) }
                                                )
                                            }
                                        }
                                        if (effectiveSpreadMode == ReaderSpreadMode.DOUBLE || effectiveSpreadMode == ReaderSpreadMode.AUTOMATIC) {
                                            StudioCompactToggle(
                                                label = "Keep Page 1 Solo (1 | 2-3 Cover Shift)",
                                                checked = effectiveCoverSingle,
                                                onCheckedChange = onToggleCoverSingle
                                            )
                                        }
                                    }

                                    StudioCompactToggle(
                                        label = "Auto-Crop Blank Borders",
                                        checked = effectiveAutoCrop,
                                        onCheckedChange = onToggleAutoCrop
                                    )

                                    if (galleryId > 0) {
                                        Surface(
                                            modifier = Modifier.fillMaxWidth(),
                                            shape = RoundedCornerShape(12.dp),
                                            color = fluent.surface,
                                            border = BorderStroke(
                                                1.dp,
                                                if (hasLayoutGalleryOverride) fluent.accent else fluent.border
                                            )
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = if (hasLayoutGalleryOverride) {
                                                            "Per-Gallery Layout Override Active"
                                                        } else {
                                                            "Using Global Layout Defaults"
                                                        },
                                                        style = MaterialTheme.typography.labelMedium,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = if (hasLayoutGalleryOverride) fluent.accent else fluent.textPrimary
                                                    )
                                                    Text(
                                                        text = "Pin reading mode, RTL, crop & spreads for #$galleryId",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = fluent.textSecondary
                                                    )
                                                }
                                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    StudioChoiceChip(
                                                        label = "Pin Here",
                                                        selected = hasLayoutGalleryOverride,
                                                        onClick = onSaveGalleryOverride
                                                    )
                                                    if (hasLayoutGalleryOverride) {
                                                        StudioChoiceChip(
                                                            label = "Reset",
                                                            selected = false,
                                                            onClick = onClearGalleryOverride
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                2 -> {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        StudioSectionLabel("Tap Zone Layout")
                                        StudioChoiceChip(
                                            label = "Preview Zones",
                                            selected = false,
                                            onClick = onPreviewTapZones
                                        )
                                    }
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        ReaderTapZoneLayout.entries.forEach { layout ->
                                            StudioChoiceChip(
                                                label = layout.displayLabel,
                                                selected = tapZoneLayout == layout,
                                                onClick = { onSelectTapZoneLayout(layout) }
                                            )
                                        }
                                    }

                                    if (tapZoneLayout != ReaderTapZoneLayout.DISABLED) {
                                        StudioSectionLabel("Invert Tap Zones")
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            ReaderTapInvertMode.entries.forEach { inv ->
                                                StudioChoiceChip(
                                                    label = inv.displayLabel,
                                                    selected = tapInvertMode == inv,
                                                    onClick = { onSelectTapInvertMode(inv) }
                                                )
                                            }
                                        }
                                    }

                                    StudioCompactToggle(
                                        label = "Pan Zoomed Spreads Before Turning",
                                        checked = navigateToPan,
                                        onCheckedChange = onToggleNavigateToPan
                                    )

                                    StudioCompactToggle(
                                        label = "Left-Handed Controls (Mirror Dock)",
                                        checked = leftHandedControls,
                                        onCheckedChange = onToggleLeftHandedControls
                                    )

                                    StudioCompactToggle(
                                        label = "Confirm Exit on Back Swipe",
                                        checked = confirmExitOnBack,
                                        onCheckedChange = onToggleConfirmExitOnBack
                                    )

                                    if (volumeOverride) {
                                        StudioCompactToggle(
                                            label = "Allow Volume Keys for Playing Media",
                                            checked = volumeYieldMedia,
                                            onCheckedChange = onToggleVolumeYieldMedia
                                        )
                                    }

                                    StudioCompactToggle(
                                        label = "Hands-Free Auto-Scroll",
                                        checked = autoScrollActive,
                                        onCheckedChange = onToggleAutoScroll
                                    )
                                    Text(
                                        text = "Auto-Scroll Speed: $autoScrollSpeedDp dp/s",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = fluent.textSecondary
                                    )
                                    Slider(
                                        value = autoScrollSpeedDp.toFloat(),
                                        onValueChange = { onUpdateAutoScrollSpeed(it.roundToInt()) },
                                        valueRange = 30f..360f,
                                        colors = SliderDefaults.colors(
                                            thumbColor = fluent.accent,
                                            activeTrackColor = fluent.accent
                                        )
                                    )
                                }
                            }
                        }
                    }

                    if (activeTab == 0 || hasPendingDisplayChanges) {
                        val canResetDisplay = !draftDisplay.isDefaultVisuals
                        HorizontalDivider(
                            thickness = 1.dp,
                            color = fluent.border
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            TextButton(
                                onClick = {
                                    draftDisplay = DisplayAdjustmentParams(
                                        customFilterArgb = if (draftDisplay.colorPreset == ReaderColorPreset.CUSTOM) {
                                            ReaderVisualPolicy.DEFAULT_CUSTOM_FILTER_ARGB
                                        } else {
                                            draftDisplay.customFilterArgb
                                        }
                                    )
                                },
                                enabled = canResetDisplay,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(
                                    text = "Reset",
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (canResetDisplay) {
                                        fluent.textPrimary
                                    } else {
                                        fluent.textTertiary
                                    }
                                )
                            }
                            OutlinedButton(
                                onClick = onDismiss,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, fluent.borderStrong),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = "Cancel",
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    fontWeight = FontWeight.SemiBold,
                                    color = fluent.textPrimary
                                )
                            }
                            Button(
                                onClick = {
                                    onApplyDisplayParams(draftDisplay, applyThisGalleryOnly)
                                    onDismiss()
                                },
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = fluent.accent,
                                    contentColor = fluent.onAccent
                                ),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                modifier = Modifier.weight(1.15f)
                            ) {
                                Text(
                                    text = "Apply",
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DisplayStudioControlsContent(
    galleryId: Int,
    draftDisplay: DisplayAdjustmentParams,
    onDraftChange: (DisplayAdjustmentParams) -> Unit,
    applyThisGalleryOnly: Boolean,
    onApplyThisGalleryOnlyChange: (Boolean) -> Unit,
    bleedCutout: Boolean,
    onToggleBleedCutout: (Boolean) -> Unit,
    keepScreenOn: Boolean,
    onToggleKeepScreenOn: (Boolean) -> Unit
) {
    val fluent = LocalFluentColors.current
    val haptic = LocalHapticFeedback.current

    StudioSectionLabel("Page Color Preset")
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        ReaderColorPreset.entries.forEach { preset ->
            StudioChoiceChip(
                label = preset.displayLabel,
                selected = draftDisplay.colorPreset == preset,
                onClick = { onDraftChange(draftDisplay.copy(colorPreset = preset)) }
            )
        }
    }

    if (draftDisplay.colorPreset == ReaderColorPreset.CUSTOM) {
        val curA = ((draftDisplay.customFilterArgb ushr 24) and 0xFF).coerceIn(0, 220)
        val curR = (draftDisplay.customFilterArgb ushr 16) and 0xFF
        val curG = (draftDisplay.customFilterArgb ushr 8) and 0xFF
        val curB = draftDisplay.customFilterArgb and 0xFF
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            StudioSectionLabel("Custom RGB Tint")
            StudioChoiceChip(label = "Reset", selected = false) {
                onDraftChange(
                    draftDisplay.copy(
                        customFilterArgb = ReaderVisualPolicy.DEFAULT_CUSTOM_FILTER_ARGB
                    )
                )
            }
        }
        CustomChannelSlider("Strength", curA, maxValue = 220) { nextA ->
            onDraftChange(
                draftDisplay.copy(
                    customFilterArgb = (nextA shl 24) or (curR shl 16) or (curG shl 8) or curB
                )
            )
        }
        CustomChannelSlider("Red", curR) { nextR ->
            onDraftChange(
                draftDisplay.copy(
                    customFilterArgb = (curA shl 24) or (nextR shl 16) or (curG shl 8) or curB
                )
            )
        }
        CustomChannelSlider("Green", curG) { nextG ->
            onDraftChange(
                draftDisplay.copy(
                    customFilterArgb = (curA shl 24) or (curR shl 16) or (nextG shl 8) or curB
                )
            )
        }
        CustomChannelSlider("Blue", curB) { nextB ->
            onDraftChange(
                draftDisplay.copy(
                    customFilterArgb = (curA shl 24) or (curR shl 16) or (curG shl 8) or nextB
                )
            )
        }
    }

    StudioAdjustmentSlider(
        label = when {
            draftDisplay.brightnessLevel == 0 -> "Brightness / OLED Dim: System"
            draftDisplay.brightnessLevel < 0 -> "OLED Sub-Zero Dim: ${draftDisplay.brightnessLevel}%"
            else -> "Screen Brightness: ${draftDisplay.brightnessLevel}%"
        },
        value = draftDisplay.brightnessLevel,
        minValue = ReaderVisualPolicy.MIN_BRIGHTNESS,
        maxValue = ReaderVisualPolicy.MAX_BRIGHTNESS,
        detentRadius = 4,
        onValueChange = { next ->
            if (next == 0 && draftDisplay.brightnessLevel != 0) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
            onDraftChange(draftDisplay.copy(brightnessLevel = next))
        }
    )

    StudioAdjustmentSlider(
        label = when {
            draftDisplay.contrast == 0 -> "Contrast: 0%"
            draftDisplay.contrast > 0 -> "Contrast: +${draftDisplay.contrast}%"
            else -> "Contrast: ${draftDisplay.contrast}%"
        },
        value = draftDisplay.contrast,
        minValue = ReaderVisualPolicy.MIN_CONTRAST,
        maxValue = ReaderVisualPolicy.MAX_CONTRAST,
        detentRadius = 3,
        onValueChange = { next ->
            if (next == 0 && draftDisplay.contrast != 0) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
            onDraftChange(draftDisplay.copy(contrast = next))
        }
    )

    StudioAdjustmentSlider(
        label = when {
            draftDisplay.saturation == 0 -> "Saturation: 0%"
            draftDisplay.saturation > 0 -> "Saturation: +${draftDisplay.saturation}%"
            else -> "Saturation: ${draftDisplay.saturation}%"
        },
        value = draftDisplay.saturation,
        minValue = ReaderVisualPolicy.MIN_SATURATION,
        maxValue = ReaderVisualPolicy.MAX_SATURATION,
        detentRadius = 3,
        onValueChange = { next ->
            if (next == 0 && draftDisplay.saturation != 0) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
            onDraftChange(draftDisplay.copy(saturation = next))
        }
    )

    StudioAdjustmentSlider(
        label = when {
            draftDisplay.warmth == 0 -> "Warmth: Neutral"
            draftDisplay.warmth > 0 -> "Warmth: +${draftDisplay.warmth}% Warm"
            else -> "Warmth: ${draftDisplay.warmth}% Cool"
        },
        value = draftDisplay.warmth,
        minValue = ReaderVisualPolicy.MIN_WARMTH,
        maxValue = ReaderVisualPolicy.MAX_WARMTH,
        detentRadius = 3,
        onValueChange = { next ->
            if (next == 0 && draftDisplay.warmth != 0) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
            onDraftChange(draftDisplay.copy(warmth = next))
        }
    )

    StudioSectionLabel("Canvas Background")
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        ReaderBackgroundMode.entries.forEach { bgMode ->
            StudioChoiceChip(
                label = bgMode.displayLabel,
                selected = draftDisplay.backgroundMode == bgMode,
                onClick = { onDraftChange(draftDisplay.copy(backgroundMode = bgMode)) }
            )
        }
    }

    if (galleryId > 0) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable { onApplyThisGalleryOnlyChange(!applyThisGalleryOnly) },
            shape = RoundedCornerShape(12.dp),
            color = fluent.surface,
            border = BorderStroke(
                1.dp,
                if (applyThisGalleryOnly) fluent.accent else fluent.border
            )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "Apply to this gallery only",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (applyThisGalleryOnly) fluent.accent else fluent.textPrimary
                    )
                    Text(
                        text = "Save display tuning only for #$galleryId without changing global defaults",
                        style = MaterialTheme.typography.labelSmall,
                        color = fluent.textSecondary
                    )
                }
                FluentSpringSwitch(
                    checked = applyThisGalleryOnly,
                    onCheckedChange = onApplyThisGalleryOnlyChange
                )
            }
        }
    }

    StudioCompactToggle("Bleed Into Display Cutout", bleedCutout, onToggleBleedCutout)
    StudioCompactToggle("Keep Screen Awake", keepScreenOn, onToggleKeepScreenOn)
}

@Composable
private fun StudioTabPill(
    label: String,
    selected: Boolean,
    showUnsavedDot: Boolean = false,
    onClick: () -> Unit
) {
    val fluent = LocalFluentColors.current
    Surface(
        modifier = Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick),
        shape = CircleShape,
        color = if (selected) fluent.accent else fluent.surface,
        border = BorderStroke(1.dp, if (selected) fluent.accent else fluent.border)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (selected) fluent.onAccent else fluent.textPrimary,
                maxLines = 1,
                softWrap = false
            )
            if (showUnsavedDot) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(if (selected) fluent.onAccent else fluent.accent)
                )
            }
        }
    }
}

@Composable
private fun StudioChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val fluent = LocalFluentColors.current
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = if (selected) fluent.accentContainer else fluent.surface,
        border = BorderStroke(1.dp, if (selected) fluent.accent else fluent.border)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) fluent.accent else fluent.textPrimary,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        )
    }
}

@Composable
private fun StudioSectionLabel(text: String) {
    val fluent = LocalFluentColors.current
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = fluent.textSecondary
    )
}

@Composable
private fun StudioCompactToggle(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val fluent = LocalFluentColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = fluent.textPrimary,
            modifier = Modifier.weight(1f)
        )
        FluentSpringSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

@Composable
private fun StudioAdjustmentSlider(
    label: String,
    value: Int,
    minValue: Int,
    maxValue: Int,
    detentRadius: Int,
    onValueChange: (Int) -> Unit
) {
    val fluent = LocalFluentColors.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = fluent.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (value != 0) {
                StudioChoiceChip(label = "Reset", selected = false) {
                    onValueChange(0)
                }
            }
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { raw ->
                val rounded = raw.roundToInt().coerceIn(minValue, maxValue)
                val snapped = if (abs(rounded) <= detentRadius) 0 else rounded
                onValueChange(snapped)
            },
            valueRange = minValue.toFloat()..maxValue.toFloat(),
            colors = SliderDefaults.colors(
                thumbColor = fluent.accent,
                activeTrackColor = fluent.accent
            )
        )
    }
}

@Composable
private fun CustomChannelSlider(
    label: String,
    value: Int,
    maxValue: Int = 255,
    onValueChange: (Int) -> Unit
) {
    val fluent = LocalFluentColors.current
    val clamped = value.coerceIn(0, maxValue)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "$label: $clamped",
            style = MaterialTheme.typography.labelSmall,
            color = fluent.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(88.dp)
        )
        Slider(
            value = clamped.toFloat(),
            onValueChange = { onValueChange(it.roundToInt().coerceIn(0, maxValue)) },
            valueRange = 0f..maxValue.toFloat(),
            modifier = Modifier.weight(1f),
            colors = SliderDefaults.colors(
                thumbColor = fluent.accent,
                activeTrackColor = fluent.accent
            )
        )
    }
}

@Composable
fun AutoScrollFloatingPill(
    active: Boolean,
    speedDpPerSec: Int,
    onToggleActive: () -> Unit,
    onStepSpeed: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = fluent.surfaceElevated.copy(alpha = 0.94f),
        border = BorderStroke(1.dp, fluent.accent.copy(alpha = 0.70f)),
        shadowElevation = 5.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Box(
                modifier = Modifier
                    .sizeIn(minWidth = 40.dp, minHeight = 40.dp)
                    .clip(CircleShape)
                    .semantics(mergeDescendants = true) {
                        role = Role.Button
                        contentDescription = if (active) "Pause auto-scroll" else "Resume auto-scroll"
                    }
                    .clickable(role = Role.Button, onClick = onToggleActive),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(fluent.accentContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (active) MetaIcons.Pause else MetaIcons.PlayArrow,
                        contentDescription = null,
                        tint = fluent.accent,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            Box(
                modifier = Modifier
                    .sizeIn(minWidth = 40.dp, minHeight = 40.dp)
                    .clip(CircleShape)
                    .semantics(mergeDescendants = true) {
                        role = Role.Button
                        contentDescription = "Decrease auto-scroll speed"
                    }
                    .clickable(role = Role.Button) { onStepSpeed(-20) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "−",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = fluent.textPrimary,
                    modifier = Modifier.clearAndSetSemantics {}
                )
            }
            Text(
                text = "${speedDpPerSec}dp/s",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = fluent.textPrimary
            )
            Box(
                modifier = Modifier
                    .sizeIn(minWidth = 40.dp, minHeight = 40.dp)
                    .clip(CircleShape)
                    .semantics(mergeDescendants = true) {
                        role = Role.Button
                        contentDescription = "Increase auto-scroll speed"
                    }
                    .clickable(role = Role.Button) { onStepSpeed(20) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "+",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = fluent.textPrimary,
                    modifier = Modifier.clearAndSetSemantics {}
                )
            }
        }
    }
}

private data class TapZoneNormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val action: ReaderTapAction
)

private data class CachedTapZoneRect(
    val color: Color,
    val topLeft: Offset,
    val size: Size
)

private val TapZonePrevColor = Color(0x523B82F6)
private val TapZoneNextColor = Color(0x5210B981)
private val TapZoneMenuColor = Color(0x456B7280)
private val TapZoneGridStrokeColor = Color.White.copy(alpha = 0.22f)

private fun buildTapZoneNormalizedRects(
    layout: ReaderTapZoneLayout,
    useRtl: Boolean,
    invertMode: ReaderTapInvertMode,
    readingMode: ReadingMode
): List<TapZoneNormalizedRect> {
    if (readingMode == ReadingMode.VERTICAL ||
        readingMode == ReadingMode.WEBTOON ||
        layout == ReaderTapZoneLayout.DISABLED
    ) {
        return listOf(TapZoneNormalizedRect(0f, 0f, 1f, 1f, ReaderTapAction.MENU))
    }
    val base = when (layout) {
        ReaderTapZoneLayout.RIGHT_AND_LEFT -> listOf(
            TapZoneNormalizedRect(0f, 0f, 0.15f, 1f, ReaderTapAction.PREV),
            TapZoneNormalizedRect(0.15f, 0f, 0.85f, 1f, ReaderTapAction.MENU),
            TapZoneNormalizedRect(0.85f, 0f, 1f, 1f, ReaderTapAction.NEXT)
        )
        ReaderTapZoneLayout.EDGE -> listOf(
            TapZoneNormalizedRect(0f, 0f, 0.14f, 1f, ReaderTapAction.PREV),
            TapZoneNormalizedRect(0.14f, 0f, 0.86f, 1f, ReaderTapAction.MENU),
            TapZoneNormalizedRect(0.86f, 0f, 1f, 1f, ReaderTapAction.NEXT)
        )
        ReaderTapZoneLayout.KINDLE -> listOf(
            TapZoneNormalizedRect(0f, 0f, 1f, 0.20f, ReaderTapAction.MENU),
            TapZoneNormalizedRect(0f, 0.20f, 0.25f, 1f, ReaderTapAction.PREV),
            TapZoneNormalizedRect(0.25f, 0.20f, 1f, 1f, ReaderTapAction.NEXT)
        )
        ReaderTapZoneLayout.L_SHAPED -> listOf(
            TapZoneNormalizedRect(0f, 0f, 1f, 0.30f, ReaderTapAction.PREV),
            TapZoneNormalizedRect(0f, 0.30f, 0.30f, 0.72f, ReaderTapAction.PREV),
            TapZoneNormalizedRect(0.30f, 0.30f, 0.70f, 0.70f, ReaderTapAction.MENU),
            TapZoneNormalizedRect(0.70f, 0.30f, 1f, 1f, ReaderTapAction.NEXT),
            TapZoneNormalizedRect(0.30f, 0.70f, 0.70f, 1f, ReaderTapAction.NEXT),
            TapZoneNormalizedRect(0f, 0.72f, 0.30f, 1f, ReaderTapAction.NEXT)
        )
        ReaderTapZoneLayout.DISABLED -> listOf(
            TapZoneNormalizedRect(0f, 0f, 1f, 1f, ReaderTapAction.MENU)
        )
    }
    val flipX = useRtl xor invertMode.invertX
    val flipY = invertMode.invertY
    if (!flipX && !flipY) return base
    return base.map { r ->
        val l = if (flipX) 1f - r.right else r.left
        val ri = if (flipX) 1f - r.left else r.right
        val t = if (flipY) 1f - r.bottom else r.top
        val b = if (flipY) 1f - r.top else r.bottom
        TapZoneNormalizedRect(l, t, ri, b, r.action)
    }
}

@Composable
fun TapZonePreviewOverlay(
    visible: Boolean,
    layout: ReaderTapZoneLayout,
    useRtl: Boolean,
    invertMode: ReaderTapInvertMode,
    modifier: Modifier = Modifier,
    readingMode: ReadingMode = ReadingMode.PAGED
) {
    val fluent = LocalFluentColors.current
    val normalizedRects = remember(layout, useRtl, invertMode, readingMode) {
        buildTapZoneNormalizedRects(layout, useRtl, invertMode, readingMode)
    }
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(140)),
        exit = fadeOut(tween(320)),
        modifier = modifier.fillMaxSize()
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Spacer(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val w = size.width
                        val h = size.height
                        val cachedRects = normalizedRects.map { r ->
                            val fill = when (r.action) {
                                ReaderTapAction.PREV -> TapZonePrevColor
                                ReaderTapAction.NEXT -> TapZoneNextColor
                                ReaderTapAction.MENU -> TapZoneMenuColor
                            }
                            CachedTapZoneRect(
                                color = fill,
                                topLeft = Offset(r.left * w, r.top * h),
                                size = Size((r.right - r.left) * w, (r.bottom - r.top) * h)
                            )
                        }
                        val borderStroke = Stroke(width = 2.dp.toPx())
                        onDrawBehind {
                            for (i in cachedRects.indices) {
                                val rect = cachedRects[i]
                                drawRect(
                                    color = rect.color,
                                    topLeft = rect.topLeft,
                                    size = rect.size
                                )
                            }
                            drawRect(
                                color = TapZoneGridStrokeColor,
                                size = size,
                                style = borderStroke
                            )
                        }
                    }
            )

            Surface(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(16.dp),
                shape = RoundedCornerShape(16.dp),
                color = fluent.surfaceElevated.copy(alpha = 0.94f),
                border = BorderStroke(1.dp, fluent.borderStrong),
                shadowElevation = 6.dp
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = if (readingMode == ReadingMode.PAGED) {
                            "Tap Zones · ${layout.displayLabel}"
                        } else {
                            "Continuous Scroll · Tap Anywhere for HUD"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = fluent.textPrimary
                    )
                    if (readingMode == ReadingMode.PAGED) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            ZoneLegendDot(color = Color(0xFF3B82F6), label = "Previous")
                            ZoneLegendDot(color = Color(0xFF9CA3AF), label = "HUD / Zoom")
                            ZoneLegendDot(color = Color(0xFF10B981), label = "Next")
                        }
                    } else {
                        Text(
                            text = "Edge page-turn taps are disabled in Vertical & Webtoon scrolling",
                            style = MaterialTheme.typography.bodySmall,
                            color = fluent.textSecondary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ZoneLegendDot(color: Color, label: String) {
    val fluent = LocalFluentColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(color)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = fluent.textSecondary
        )
    }
}

@Composable
fun ReaderContinuityCard(
    galleryTitle: String,
    totalPages: Int,
    isFavorited: Boolean,
    isCompletedStatus: Boolean,
    nextPartCandidate: GallerySummary?,
    similarInLibrary: List<GallerySummary>,
    localCoverPathsById: Map<Int, String>,
    imageLoader: ImageLoader,
    onToggleFavorite: () -> Unit,
    onToggleCompleted: () -> Unit,
    onReadGalleryNow: (GallerySummary) -> Unit,
    onOpenGalleryDetail: (GallerySummary) -> Unit,
    onFinishAndExit: () -> Unit,
    modifier: Modifier = Modifier,
    previousPartCandidate: GallerySummary? = null,
    previousPartNumber: Int? = null,
    nextPartNumber: Int? = null,
    isOnline: Boolean = true,
    embeddedInLazyList: Boolean = false
) {
    val fluent = LocalFluentColors.current

    val containerModifier = if (embeddedInLazyList) {
        modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 28.dp)
    } else {
        modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 28.dp)
    }

    Column(
        modifier = containerModifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Spacer(Modifier.height(24.dp))

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = fluent.surfaceElevated,
            border = BorderStroke(1.dp, fluent.borderStrong)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "END OF GALLERY · $totalPages PAGES",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.accent
                )
                Text(
                    text = galleryTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(onClick = onToggleFavorite),
                        shape = RoundedCornerShape(12.dp),
                        color = if (isFavorited) fluent.accentContainer else fluent.surface,
                        border = BorderStroke(1.dp, if (isFavorited) fluent.accent else fluent.border)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                painter = painterResource(
                                    if (isFavorited) Res.drawable.ic_favorite else Res.drawable.ic_favorite_border
                                ),
                                contentDescription = null,
                                tint = if (isFavorited) fluent.accent else fluent.textPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (isFavorited) "Favorited" else "Favorite",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isFavorited) fluent.accent else fluent.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(onClick = onToggleCompleted),
                        shape = RoundedCornerShape(12.dp),
                        color = if (isCompletedStatus) fluent.accentContainer else fluent.surface,
                        border = BorderStroke(1.dp, if (isCompletedStatus) fluent.accent else fluent.border)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                painter = painterResource(Res.drawable.ic_check_circle),
                                contentDescription = null,
                                tint = if (isCompletedStatus) fluent.accent else fluent.textPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (isCompletedStatus) "Completed" else "Mark Completed",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isCompletedStatus) fluent.accent else fluent.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        if (nextPartCandidate != null) {
            val localCover = localCoverPathsById[nextPartCandidate.id]?.takeIf { it.isNotBlank() }
            val req = remember(nextPartCandidate.id, nextPartCandidate.thumbnailUrl, localCover) {
                CoverImageRequestFactory.build(rawUrl = localCover ?: nextPartCandidate.thumbnailUrl)
            }
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = fluent.surfaceElevated,
                border = BorderStroke(1.dp, fluent.accent.copy(alpha = 0.65f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = if (nextPartNumber != null) "NEXT PART · PART $nextPartNumber" else "DETECTED NEXT PART",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = fluent.accent
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AsyncImage(
                            model = req,
                            imageLoader = imageLoader,
                            contentDescription = nextPartCandidate.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .width(64.dp)
                                .height(90.dp)
                                .clip(RoundedCornerShape(10.dp))
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = nextPartCandidate.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.textPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            val nextIsLocal = localCover != null || nextPartCandidate.isLocal
                            val nextOfflineBlocked = !isOnline && !nextIsLocal
                            val metaBits = buildString {
                                if (nextPartCandidate.pageCount > 0) append("${nextPartCandidate.pageCount}P")
                                if (nextIsLocal) {
                                    if (isNotEmpty()) append(" · ")
                                    append("Offline")
                                } else if (nextOfflineBlocked) {
                                    if (isNotEmpty()) append(" · ")
                                    append("Offline · Not downloaded")
                                }
                            }
                            if (metaBits.isNotEmpty()) {
                                Text(
                                    text = metaBits,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = fluent.textSecondary
                                )
                            }
                        }
                    }
                    val nextIsLocalCta = localCover != null || nextPartCandidate.isLocal
                    val nextOfflineBlockedCta = !isOnline && !nextIsLocalCta
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { onReadGalleryNow(nextPartCandidate) },
                            enabled = !nextOfflineBlockedCta,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = fluent.accent,
                                contentColor = fluent.onAccent
                            ),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = when {
                                    nextOfflineBlockedCta -> "Offline (Not Saved)"
                                    nextPartNumber != null -> "Read Part $nextPartNumber"
                                    else -> "Read Next Part"
                                },
                                fontWeight = FontWeight.SemiBold
                            )
                            if (!nextOfflineBlockedCta) {
                                Spacer(Modifier.width(4.dp))
                                Icon(
                                    painter = painterResource(Res.drawable.ic_arrow_forward),
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = { onOpenGalleryDetail(nextPartCandidate) },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Details")
                        }
                    }
                }
            }
        }

        if (previousPartCandidate != null) {
            val prevLocalCover = localCoverPathsById[previousPartCandidate.id]?.takeIf { it.isNotBlank() }
            val prevReq = remember(previousPartCandidate.id, previousPartCandidate.thumbnailUrl, prevLocalCover) {
                CoverImageRequestFactory.build(rawUrl = prevLocalCover ?: previousPartCandidate.thumbnailUrl)
            }
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = fluent.surfaceElevated,
                border = BorderStroke(1.dp, fluent.borderStrong)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = if (previousPartNumber != null) "PREVIOUS PART · PART $previousPartNumber" else "PREVIOUS PART",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = fluent.textSecondary
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AsyncImage(
                            model = prevReq,
                            imageLoader = imageLoader,
                            contentDescription = previousPartCandidate.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .width(54.dp)
                                .height(76.dp)
                                .clip(RoundedCornerShape(10.dp))
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = previousPartCandidate.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.textPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            val prevIsLocal = prevLocalCover != null || previousPartCandidate.isLocal
                            val prevOfflineBlocked = !isOnline && !prevIsLocal
                            val prevMetaBits = buildString {
                                if (previousPartCandidate.pageCount > 0) append("${previousPartCandidate.pageCount}P")
                                if (prevIsLocal) {
                                    if (isNotEmpty()) append(" · ")
                                    append("Offline")
                                } else if (prevOfflineBlocked) {
                                    if (isNotEmpty()) append(" · ")
                                    append("Offline · Not downloaded")
                                }
                            }
                            if (prevMetaBits.isNotEmpty()) {
                                Text(
                                    text = prevMetaBits,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = fluent.textSecondary
                                )
                            }
                        }
                    }
                    val prevIsLocalCta = prevLocalCover != null || previousPartCandidate.isLocal
                    val prevOfflineBlockedCta = !isOnline && !prevIsLocalCta
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onReadGalleryNow(previousPartCandidate) },
                            enabled = !prevOfflineBlockedCta,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            if (!prevOfflineBlockedCta) {
                                Icon(
                                    painter = painterResource(Res.drawable.ic_arrow_back),
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                            }
                            Text(
                                text = when {
                                    prevOfflineBlockedCta -> "Offline (Not Saved)"
                                    previousPartNumber != null -> "Read Part $previousPartNumber"
                                    else -> "Read Previous Part"
                                },
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        OutlinedButton(
                            onClick = { onOpenGalleryDetail(previousPartCandidate) },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Details")
                        }
                    }
                }
            }
        }

        if (similarInLibrary.isNotEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = fluent.surfaceElevated,
                border = BorderStroke(1.dp, fluent.border)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "MORE TO READ NEXT",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = fluent.textSecondary
                    )
                    similarInLibrary.take(3).forEach { cand ->
                        val localCover = localCoverPathsById[cand.id]?.takeIf { it.isNotBlank() }
                        val req = remember(cand.id, cand.thumbnailUrl, localCover) {
                            CoverImageRequestFactory.build(rawUrl = localCover ?: cand.thumbnailUrl)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onOpenGalleryDetail(cand) }
                                .padding(6.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AsyncImage(
                                model = req,
                                imageLoader = imageLoader,
                                contentDescription = cand.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .width(46.dp)
                                    .height(64.dp)
                                    .clip(RoundedCornerShape(8.dp))
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = cand.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = fluent.textPrimary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val sub = buildString {
                                    cand.authorDisplay?.let { append(it) }
                                    if (cand.pageCount > 0) {
                                        if (isNotEmpty()) append(" · ")
                                        append("${cand.pageCount}P")
                                    }
                                    if (localCover != null || cand.isLocal) {
                                        if (isNotEmpty()) append(" · ")
                                        append("Offline")
                                    }
                                }
                                if (sub.isNotEmpty()) {
                                    Text(
                                        text = sub,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = fluent.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            val candIsLocal = localCover != null || cand.isLocal
                            val candOfflineBlocked = !isOnline && !candIsLocal
                            Text(
                                text = if (candOfflineBlocked) "Offline" else "Read",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (candOfflineBlocked) fluent.textTertiary else fluent.accent,
                                modifier = if (candOfflineBlocked) {
                                    Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                } else {
                                    Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { onReadGalleryNow(cand) }
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                }
                            )
                        }
                    }
                }
            }
        }

        OutlinedButton(
            onClick = onFinishAndExit,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Back to Gallery Detail")
        }

        Spacer(Modifier.height(72.dp))
    }
}
