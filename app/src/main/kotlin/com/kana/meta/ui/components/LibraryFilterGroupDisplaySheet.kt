package com.kana.meta.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kana.meta.R
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.LocalSortConfig
import com.kana.meta.core.policy.LibraryDisplayMode
import com.kana.meta.core.policy.LibraryFilterState
import com.kana.meta.core.policy.LibraryGroupBy
import com.kana.meta.core.policy.LibraryLengthBucket
import com.kana.meta.core.policy.LibraryProgressBucket
import com.kana.meta.core.policy.SmartShelfPreset
import com.kana.meta.core.policy.TriStateFilterChipState
import com.kana.meta.data.archive.LocalContainerFormat
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens

private val LanguageFacetOptions = listOf(
    Language.ENGLISH,
    Language.JAPANESE,
    Language.CHINESE
)

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalLayoutApi::class
)
@Composable
fun LibraryFilterGroupDisplaySheet(
    filterState: LibraryFilterState,
    sortConfig: LocalSortConfig,
    groupBy: LibraryGroupBy,
    displayMode: LibraryDisplayMode,
    showTitles: Boolean,
    portraitColumns: Int,
    landscapeColumns: Int,
    availableFolders: List<String>,
    selectedFolder: String?,
    hasCollapsedGroups: Boolean,
    onDismiss: () -> Unit,
    onUpdateFilter: (LibraryFilterState) -> Unit,
    onUpdateSort: (LocalSortConfig) -> Unit,
    onReshuffleRandom: () -> Unit,
    onUpdateGroupBy: (LibraryGroupBy) -> Unit,
    onExpandAllGroups: () -> Unit,
    onSelectFolder: (String?) -> Unit,
    onUpdateDisplayMode: (LibraryDisplayMode) -> Unit,
    onUpdateShowTitles: (Boolean) -> Unit,
    onUpdatePortraitColumns: (Int) -> Unit,
    onUpdateLandscapeColumns: (Int) -> Unit
) {
    val fluent = LocalFluentColors.current
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = fluent.surfaceElevated,
        contentColor = fluent.textPrimary,
        dragHandle = { FluentSheetDragHandle() },
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Library Shelf Studio",
                    style = MaterialTheme.typography.titleLarge,
                    color = fluent.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (filterState.isActive || groupBy != LibraryGroupBy.NONE || selectedFolder != null) {
                    TextButton(
                        onClick = {
                            onUpdateFilter(LibraryFilterState.EMPTY)
                            onUpdateGroupBy(LibraryGroupBy.NONE)
                            if (selectedFolder != null) onSelectFolder(null)
                        }
                    ) {
                        Text(
                            text = "Reset All",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            val sheetTabSegments = remember(filterState.activeChipCount, groupBy) {
                val groupTabLabel = if (groupBy != LibraryGroupBy.NONE) {
                    "Sort · ${groupBy.label}"
                } else {
                    "Sort & Group"
                }
                listOf(
                    FluentTabSegment(
                        key = "filter",
                        label = "Filter",
                        badgeCount = filterState.activeChipCount.takeIf { it > 0 }
                    ),
                    FluentTabSegment(
                        key = "sort_group",
                        label = groupTabLabel,
                        showModifiedDot = groupBy != LibraryGroupBy.NONE
                    ),
                    FluentTabSegment(
                        key = "display",
                        label = "Display"
                    )
                )
            }
            FluentSegmentedTabPill(
                segments = sheetTabSegments,
                selectedIndex = selectedTab,
                onSelectIndex = { selectedTab = it },
                modifier = Modifier.fillMaxWidth(),
                scrollable = false,
                compact = true
            )

            DirectionalContentTransition(
                targetState = selectedTab,
                orderSelector = { it },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false),
                label = "libraryShelfStudioTab"
            ) { shownTab ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    when (shownTab) {
                        0 -> FilterTabSection(
                            filterState = filterState,
                            onUpdateFilter = onUpdateFilter
                        )
                        1 -> SortAndGroupTabSection(
                            sortConfig = sortConfig,
                            groupBy = groupBy,
                            availableFolders = availableFolders,
                            selectedFolder = selectedFolder,
                            hasCollapsedGroups = hasCollapsedGroups,
                            onUpdateSort = onUpdateSort,
                            onReshuffleRandom = onReshuffleRandom,
                            onUpdateGroupBy = onUpdateGroupBy,
                            onExpandAllGroups = onExpandAllGroups,
                            onSelectFolder = onSelectFolder
                        )
                        else -> DisplayTabSection(
                            displayMode = displayMode,
                            showTitles = showTitles,
                            portraitColumns = portraitColumns,
                            landscapeColumns = landscapeColumns,
                            onUpdateDisplayMode = onUpdateDisplayMode,
                            onUpdateShowTitles = onUpdateShowTitles,
                            onUpdatePortraitColumns = onUpdatePortraitColumns,
                            onUpdateLandscapeColumns = onUpdateLandscapeColumns
                        )
                    }
                }
            }

            Button(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = fluent.accent,
                    contentColor = fluent.onAccent
                )
            ) {
                Text("Done")
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilterTabSection(
    filterState: LibraryFilterState,
    onUpdateFilter: (LibraryFilterState) -> Unit
) {
    val fluent = LocalFluentColors.current

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "1-Tap Smart Shelves",
                style = MaterialTheme.typography.titleSmall,
                color = fluent.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (filterState.isActive) {
                TextButton(
                    onClick = {
                        if (filterState.activePreset != null) {
                            onUpdateFilter(filterState.copy(activePreset = null))
                        } else {
                            onUpdateFilter(LibraryFilterState.EMPTY)
                        }
                    }
                ) {
                    Text(
                        text = if (filterState.activePreset != null) "Unpack" else "Clear Filters",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SmartShelfPreset.entries.forEach { preset ->
                val isSelected = filterState.activePreset == preset
                FluentChip(
                    label = preset.label,
                    selected = isSelected,
                    onClick = {
                        if (isSelected) {
                            onUpdateFilter(LibraryFilterState.EMPTY)
                        } else {
                            onUpdateFilter(LibraryFilterState.fromPreset(preset))
                        }
                    }
                )
            }
        }
    }

    Text(
        text = "Tap any chip to include · Long-press to NOT exclude",
        style = MaterialTheme.typography.labelSmall,
        color = fluent.textTertiary
    )

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "Reading Progress",
            style = MaterialTheme.typography.titleSmall,
            color = fluent.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            LibraryProgressBucket.entries.forEach { bucket ->
                val state = filterState.stateOfProgress(bucket)
                TriStateFilterChip(
                    label = bucket.label,
                    state = state,
                    onTap = { onUpdateFilter(filterState.withProgress(bucket, state.nextOnTap())) },
                    onLongPress = { onUpdateFilter(filterState.withProgress(bucket, state.nextOnLongPress())) }
                )
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "Container Format",
            style = MaterialTheme.typography.titleSmall,
            color = fluent.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            LocalContainerFormat.entries.forEach { format ->
                val state = filterState.stateOfFormat(format)
                val label = format.badgeLabel ?: "Folder"
                TriStateFilterChip(
                    label = label,
                    state = state,
                    onTap = { onUpdateFilter(filterState.withFormat(format, state.nextOnTap())) },
                    onLongPress = { onUpdateFilter(filterState.withFormat(format, state.nextOnLongPress())) }
                )
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "Language",
            style = MaterialTheme.typography.titleSmall,
            color = fluent.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            LanguageFacetOptions.forEach { lang ->
                val state = filterState.stateOfLanguage(lang)
                TriStateFilterChip(
                    label = lang.displayName,
                    state = state,
                    onTap = { onUpdateFilter(filterState.withLanguage(lang, state.nextOnTap())) },
                    onLongPress = { onUpdateFilter(filterState.withLanguage(lang, state.nextOnLongPress())) }
                )
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "Page Length",
            style = MaterialTheme.typography.titleSmall,
            color = fluent.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            LibraryLengthBucket.entries.forEach { bucket ->
                val state = filterState.stateOfLength(bucket)
                TriStateFilterChip(
                    label = bucket.label,
                    state = state,
                    onTap = { onUpdateFilter(filterState.withLength(bucket, state.nextOnTap())) },
                    onLongPress = { onUpdateFilter(filterState.withLength(bucket, state.nextOnLongPress())) }
                )
            }
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Favorites Only",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = fluent.textPrimary
            )
            Text(
                text = "Show only offline items also saved in Favorites",
                style = MaterialTheme.typography.labelSmall,
                color = fluent.textSecondary
            )
        }
        FluentSwitch(
            checked = filterState.favoritesOnly,
            onCheckedChange = { onUpdateFilter(filterState.copy(favoritesOnly = it, activePreset = null)) }
        )
    }
}

@Composable
private fun TriStateFilterChip(
    label: String,
    state: TriStateFilterChipState,
    onTap: () -> Unit,
    onLongPress: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val chipState = when (state) {
        TriStateFilterChipState.OFF -> LucianTagChipState.NEUTRAL
        TriStateFilterChipState.INCLUDE -> LucianTagChipState.INCLUDED
        TriStateFilterChipState.EXCLUDE -> LucianTagChipState.EXCLUDED
    }
    val stateLabel = when (state) {
        TriStateFilterChipState.OFF -> "Not selected"
        TriStateFilterChipState.INCLUDE -> "Included"
        TriStateFilterChipState.EXCLUDE -> "Excluded"
    }
    LucianTagChip(
        label = label,
        state = chipState,
        onClick = onTap,
        onLongClick = {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            onLongPress()
        },
        stateDescriptionText = stateLabel,
        strikeThroughExcluded = true
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SortAndGroupTabSection(
    sortConfig: LocalSortConfig,
    groupBy: LibraryGroupBy,
    availableFolders: List<String>,
    selectedFolder: String?,
    hasCollapsedGroups: Boolean,
    onUpdateSort: (LocalSortConfig) -> Unit,
    onReshuffleRandom: () -> Unit,
    onUpdateGroupBy: (LibraryGroupBy) -> Unit,
    onExpandAllGroups: () -> Unit,
    onSelectFolder: (String?) -> Unit
) {
    val fluent = LocalFluentColors.current

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "Sort Order",
            style = MaterialTheme.typography.titleSmall,
            color = fluent.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            LocalSortConfig.Type.entries.forEach { type ->
                FluentChip(
                    label = type.displayLabel,
                    selected = sortConfig.type == type,
                    onClick = { onUpdateSort(sortConfig.copy(type = type)) }
                )
            }
        }
        FluentExpandableSection(visible = sortConfig.type == LocalSortConfig.Type.RANDOM) {
            OutlinedButton(
                onClick = onReshuffleRandom,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_shuffle),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.size(8.dp))
                Text("Reshuffle Random Order")
            }
        }
        FluentExpandableSection(visible = sortConfig.type != LocalSortConfig.Type.RANDOM) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = if (sortConfig.descending) "Descending order" else "Ascending order",
                    style = MaterialTheme.typography.bodyMedium,
                    color = fluent.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                FluentSwitch(
                    checked = sortConfig.descending,
                    onCheckedChange = { onUpdateSort(sortConfig.copy(descending = it)) }
                )
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Dynamic 8-Field Grouping",
                style = MaterialTheme.typography.titleSmall,
                color = fluent.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (hasCollapsedGroups && groupBy != LibraryGroupBy.NONE) {
                TextButton(onClick = onExpandAllGroups) {
                    Text(
                        text = "Expand All",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            LibraryGroupBy.entries.forEach { mode ->
                FluentChip(
                    label = mode.label,
                    selected = groupBy == mode,
                    onClick = { onUpdateGroupBy(mode) }
                )
            }
        }
    }

    if (availableFolders.size > 1 || selectedFolder != null) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Storage Root Scope",
                style = MaterialTheme.typography.titleSmall,
                color = fluent.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            StorageScopeOptionRow(
                label = "All storage folders",
                selected = selectedFolder == null,
                onClick = { onSelectFolder(null) }
            )
            availableFolders.forEach { path ->
                StorageScopeOptionRow(
                    label = path,
                    selected = selectedFolder == path,
                    onClick = { onSelectFolder(path) }
                )
            }
        }
    }
}

@Composable
private fun StorageScopeOptionRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val bgColor by animateColorAsState(
        targetValue = if (selected) fluent.accentContainer else fluent.surface,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 180,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "storageScopeBg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) fluent.accent else fluent.border,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 180,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "storageScopeBorder"
    )
    val iconTint by animateColorAsState(
        targetValue = if (selected) fluent.accent else fluent.textSecondary,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 180,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "storageScopeIcon"
    )
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = bgColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_folder),
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = fluent.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            AnimatedVisibility(
                visible = selected,
                enter = if (reduceMotion) {
                    fadeIn(tween(110, easing = LucianMotionTokens.Ease))
                } else {
                    fadeIn(tween(160, easing = LucianMotionTokens.Ease)) +
                        scaleIn(tween(180, easing = LucianMotionTokens.Ease), initialScale = 0.7f)
                },
                exit = if (reduceMotion) {
                    fadeOut(tween(90, easing = LucianMotionTokens.Ease))
                } else {
                    fadeOut(tween(120, easing = LucianMotionTokens.Ease)) +
                        scaleOut(tween(120, easing = LucianMotionTokens.Ease), targetScale = 0.7f)
                }
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_check),
                    contentDescription = null,
                    tint = fluent.accent,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
private fun DisplayTabSection(
    displayMode: LibraryDisplayMode,
    showTitles: Boolean,
    portraitColumns: Int,
    landscapeColumns: Int,
    onUpdateDisplayMode: (LibraryDisplayMode) -> Unit,
    onUpdateShowTitles: (Boolean) -> Unit,
    onUpdatePortraitColumns: (Int) -> Unit,
    onUpdateLandscapeColumns: (Int) -> Unit
) {
    val fluent = LocalFluentColors.current
    val displayModeSegments = remember {
        LibraryDisplayMode.entries.map { mode ->
            FluentTabSegment(key = mode.name, label = mode.label)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "Layout Mode",
            style = MaterialTheme.typography.titleSmall,
            color = fluent.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        FluentSegmentedTabPill(
            segments = displayModeSegments,
            selectedIndex = LibraryDisplayMode.entries.indexOf(displayMode).coerceAtLeast(0),
            onSelectIndex = { idx ->
                LibraryDisplayMode.entries.getOrNull(idx)?.let(onUpdateDisplayMode)
            },
            modifier = Modifier.fillMaxWidth(),
            scrollable = true,
            compact = false
        )
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = fluent.surface,
            border = BorderStroke(1.dp, fluent.border)
        ) {
            DirectionalContentTransition(
                targetState = displayMode,
                orderSelector = { it.ordinal },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                slideDistance = 20.dp,
                label = "displayModeSubtitle"
            ) { shownMode ->
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = shownMode.label,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = fluent.textPrimary
                    )
                    Text(
                        text = shownMode.subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = fluent.textSecondary
                    )
                }
            }
        }
    }

    FluentExpandableSection(visible = displayMode != LibraryDisplayMode.DETAILED_LIST) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "Grid Density",
                style = MaterialTheme.typography.titleSmall,
                color = fluent.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            ColumnStepperRow(
                label = "Portrait columns",
                value = portraitColumns,
                min = 1,
                max = 6,
                onChange = onUpdatePortraitColumns
            )
            ColumnStepperRow(
                label = "Landscape columns",
                value = landscapeColumns,
                min = 1,
                max = 8,
                onChange = onUpdateLandscapeColumns
            )
        }
    }

    FluentExpandableSection(
        visible = displayMode == LibraryDisplayMode.COMFORTABLE || displayMode == LibraryDisplayMode.COMPACT
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Show Card Titles",
                style = MaterialTheme.typography.bodyMedium,
                color = fluent.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            FluentSwitch(
                checked = showTitles,
                onCheckedChange = onUpdateShowTitles
            )
        }
    }
}

@Composable
private fun ColumnStepperRow(
    label: String,
    value: Int,
    min: Int,
    max: Int,
    onChange: (Int) -> Unit
) {
    val fluent = LocalFluentColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = fluent.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FluentIconButton(
                iconRes = R.drawable.ic_remove,
                contentDescription = "Decrease $label",
                enabled = value > min,
                onClick = { onChange((value - 1).coerceAtLeast(min)) },
                containerColor = fluent.surface,
                size = 34.dp,
                iconSize = 18.dp
            )
            Text(
                text = "$value",
                style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.SemiBold,
                color = fluent.accent
            )
            FluentIconButton(
                iconRes = R.drawable.ic_add,
                contentDescription = "Increase $label",
                enabled = value < max,
                onClick = { onChange((value + 1).coerceAtMost(max)) },
                containerColor = fluent.surface,
                size = 34.dp,
                iconSize = 18.dp
            )
        }
    }
}
