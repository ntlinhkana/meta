package com.kana.meta.ui.screens.insights

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.kana.meta.core.model.TagType
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.prefs.DailyReadingBucket
import com.kana.meta.data.prefs.ReadingAnalyticsStore
import com.kana.meta.data.tags.CompactGalleryCorpus
import com.kana.meta.data.tags.EntityHistogramEntry
import com.kana.meta.platform.PlatformBackHandler
import com.kana.meta.ui.components.ClipboardFeedbackHelper
import com.kana.meta.ui.components.ConfirmActionSheet
import com.kana.meta.ui.components.DirectionalContentTransition
import com.kana.meta.ui.components.FluentCard
import com.kana.meta.ui.components.FluentExpandableSection
import com.kana.meta.ui.components.FluentSegmentedTabPill
import com.kana.meta.ui.components.FluentTabSegment
import com.kana.meta.ui.components.FluentTopBar
import com.kana.meta.ui.components.lucianAnimateItem
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class HistogramTabOption(
    val label: String,
    val fieldIdx: Int,
    val tagType: TagType
)

private val HistogramTabs = listOf(
    HistogramTabOption("Artists", CompactGalleryCorpus.FIELD_ARTIST, TagType.ARTIST),
    HistogramTabOption("Parodies", CompactGalleryCorpus.FIELD_PARODY, TagType.PARODY),
    HistogramTabOption("Characters", CompactGalleryCorpus.FIELD_CHARACTER, TagType.CHARACTER),
    HistogramTabOption("Groups", CompactGalleryCorpus.FIELD_GROUP, TagType.GROUP),
    HistogramTabOption("Tags", CompactGalleryCorpus.FIELD_TAG, TagType.TAG)
)

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun ReadingInsightsScreen(
    container: MetaContainer,
    onBack: () -> Unit,
    onDrillDownEntity: (query: String, label: String) -> Unit
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val haptic = LocalHapticFeedback.current
    val analytics by container.readingAnalyticsStore.snapshot.collectAsState()
    val offlineItems by container.localLibraryIndex.items.collectAsState()
    var chartShowPages by rememberSaveable { mutableStateOf(false) }
    var chartWindow30Days by rememberSaveable { mutableStateOf(false) }
    var selectedHistogramTab by rememberSaveable { mutableIntStateOf(0) }
    var selectedDayIndex by rememberSaveable { mutableIntStateOf(-1) }
    var hasPlayedKpiIntro by rememberSaveable { mutableStateOf(false) }
    var hasPlayedChartIntro by rememberSaveable { mutableStateOf(false) }
    var playedBreakdownTabMask by rememberSaveable { mutableIntStateOf(0) }
    var histogramsByField by remember { mutableStateOf<Map<Int, List<EntityHistogramEntry>>>(emptyMap()) }
    var resolvedHistogramFields by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var showResetConfirm by remember { mutableStateOf(false) }
    var showResetSection by rememberSaveable { mutableStateOf(false) }
    val totalOfflinePages = remember(offlineItems) {
        offlineItems.sumOf { it.sortPageCount.coerceAtLeast(it.pageFiles.size).coerceAtLeast(0) }
    }

    val activeHistogramOption = HistogramTabs.getOrElse(selectedHistogramTab) { HistogramTabs.first() }
    val activeHistogramEntries = histogramsByField[activeHistogramOption.fieldIdx].orEmpty()
    val hasActiveHistogramLoaded = activeHistogramOption.fieldIdx in resolvedHistogramFields

    LaunchedEffect(offlineItems) {
        if (offlineItems.isEmpty()) {
            histogramsByField = emptyMap()
            resolvedHistogramFields = HistogramTabs.mapTo(HashSet(HistogramTabs.size)) { it.fieldIdx }
            return@LaunchedEffect
        }
        val computed = withContext(Dispatchers.Default) {
            container.gallerySearchIndex.indexLocalGalleries(offlineItems)
            val map = HashMap<Int, List<EntityHistogramEntry>>(HistogramTabs.size)
            for (tab in HistogramTabs) {
                map[tab.fieldIdx] = container.gallerySearchIndex.computeLocalEntityHistogram(
                    fieldIdx = tab.fieldIdx,
                    localItems = offlineItems,
                    topK = 25,
                    mergeNameSwaps = true
                )
            }
            map
        }
        histogramsByField = computed
        resolvedHistogramFields = computed.keys
    }

    LaunchedEffect(hasPlayedKpiIntro) {
        if (!hasPlayedKpiIntro) hasPlayedKpiIntro = true
    }

    LaunchedEffect(selectedHistogramTab, hasActiveHistogramLoaded) {
        if (hasActiveHistogramLoaded) {
            val bit = 1 shl selectedHistogramTab
            if ((playedBreakdownTabMask and bit) == 0) {
                playedBreakdownTabMask = playedBreakdownTabMask or bit
            }
        }
    }

    PlatformBackHandler(onBack = onBack)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
            .navigationBarsPadding()
    ) {
        FluentTopBar(
            title = "Reading Insights",
            onBack = onBack
        )

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item(key = "kpi_grid") {
                Column(
                    modifier = lucianAnimateItem(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        InsightKpiCard(
                            title = "Current Streak",
                            value = "${analytics.currentStreakDays}d",
                            caption = "Best: ${analytics.longestStreakDays} days",
                            modifier = Modifier.weight(1f)
                        )
                        InsightKpiCard(
                            title = "Active Reading",
                            value = ReadingAnalyticsStore.formatDurationShort(analytics.totalActiveSeconds),
                            caption = "${analytics.totalSessions} sessions",
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        InsightKpiCard(
                            title = "Pages Turned",
                            value = "${analytics.totalPagesTurned}",
                            caption = "${analytics.completedGalleriesCount} completed",
                            modifier = Modifier.weight(1f)
                        )
                        InsightKpiCard(
                            title = "Offline Library",
                            value = "${offlineItems.size}",
                            caption = "$totalOfflinePages offline pages",
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            item(key = "activity_chart") {
                val buckets = if (chartWindow30Days) {
                    analytics.last30Days.ifEmpty { analytics.last14Days }
                } else {
                    analytics.last14Days
                }
                FluentCard(modifier = lucianAnimateItem()) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.padding(end = 8.dp)) {
                            Text(
                                text = if (chartWindow30Days) "Last 30 Days Activity" else "Last 14 Days Activity",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.textPrimary
                            )
                            Text(
                                text = if (chartShowPages) "Pages turned per day (tap or drag bars)" else "Active reading minutes per day (tap or drag bars)",
                                style = MaterialTheme.typography.labelSmall,
                                color = fluent.textSecondary
                            )
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val windowSegments = remember {
                                listOf(
                                    FluentTabSegment("14d", "14d"),
                                    FluentTabSegment("30d", "30d")
                                )
                            }
                            FluentSegmentedTabPill(
                                segments = windowSegments,
                                selectedIndex = if (chartWindow30Days) 1 else 0,
                                onSelectIndex = { idx ->
                                    chartWindow30Days = idx == 1
                                    selectedDayIndex = -1
                                },
                                scrollable = false,
                                compact = true,
                                modifier = Modifier.fillMaxWidth(0.46f)
                            )
                            val metricSegments = remember {
                                listOf(
                                    FluentTabSegment("time", "Time"),
                                    FluentTabSegment("pages", "Pages")
                                )
                            }
                            FluentSegmentedTabPill(
                                segments = metricSegments,
                                selectedIndex = if (chartShowPages) 1 else 0,
                                onSelectIndex = { idx ->
                                    chartShowPages = idx == 1
                                },
                                scrollable = false,
                                compact = true,
                                modifier = Modifier.fillMaxWidth(0.50f)
                            )
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    ActivityBarChart(
                        buckets = buckets,
                        showPages = chartShowPages,
                        selectedDayIndex = selectedDayIndex,
                        reduceMotion = reduceMotion,
                        hasPlayedIntro = hasPlayedChartIntro,
                        onIntroPlayed = { hasPlayedChartIntro = true },
                        onScrubDay = { idx ->
                            if (idx != selectedDayIndex) {
                                selectedDayIndex = idx
                                if (idx >= 0) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                            }
                        }
                    )
                }
            }

            item(key = "histogram_header") {
                FluentCard {
                    Text(
                        text = "Offline Library Breakdown",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = fluent.textPrimary
                    )
                    Text(
                        text = "Your most collected creators, series, and themes. Tap any row to browse matching galleries, or press and hold to copy.",
                        style = MaterialTheme.typography.bodySmall,
                        color = fluent.textSecondary
                    )
                    Spacer(Modifier.height(10.dp))
                    val breakdownSegments = remember {
                        HistogramTabs.mapIndexed { idx, tab ->
                            FluentTabSegment(key = "hist_tab_$idx", label = tab.label)
                        }
                    }
                    FluentSegmentedTabPill(
                        segments = breakdownSegments,
                        selectedIndex = selectedHistogramTab.coerceIn(0, HistogramTabs.lastIndex),
                        onSelectIndex = { idx ->
                            selectedHistogramTab = idx.coerceIn(0, HistogramTabs.lastIndex)
                        },
                        scrollable = true,
                        compact = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            item(key = "histogram_body") {
                DirectionalContentTransition(
                    targetState = selectedHistogramTab,
                    orderSelector = { it },
                    label = "insightsBreakdownTab",
                    modifier = Modifier.fillMaxWidth().animateContentSize(animationSpec = tween(220))
                ) { tabIdx ->
                    val tabOption = HistogramTabs.getOrElse(tabIdx) { HistogramTabs.first() }
                    val entries = histogramsByField[tabOption.fieldIdx].orEmpty()
                    if (entries.isEmpty()) {
                        FluentCard {
                            Text(
                                text = if (offlineItems.isEmpty()) {
                                    "Download galleries to unlock creator and tag analytics."
                                } else {
                                    "No ${tabOption.label.lowercase()} recorded across your local items yet."
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = fluent.textSecondary
                            )
                        }
                    } else {
                        val maxFreq = entries.maxOfOrNull { it.count }?.coerceAtLeast(1) ?: 1
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            entries.forEach { entry ->
                                val single = tabOption.tagType.single
                                val prefix = if (single.isEmpty()) "" else "$single:"
                                val query = if (entry.name.contains(' ')) {
                                    "$prefix\"${entry.name.lowercase()}\""
                                } else {
                                    "$prefix${entry.name.lowercase()}"
                                }
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .combinedClickable(
                                            onClick = { onDrillDownEntity(query, entry.name) },
                                            onLongClick = {
                                                ClipboardFeedbackHelper.copyWithFeedback(
                                                    haptic = haptic,
                                                    statusFeedback = container.statusFeedback,
                                                    rawValue = entry.name,
                                                    stripCountSuffix = false
                                                )
                                            }
                                        ),
                                    shape = RoundedCornerShape(12.dp),
                                    color = fluent.surface,
                                    border = BorderStroke(1.dp, fluent.border)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = entry.name,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Medium,
                                                color = fluent.textPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Text(
                                                text = "${entry.count}",
                                                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                                fontWeight = FontWeight.SemiBold,
                                                color = fluent.accent
                                            )
                                        }
                                        val fillFrac = (entry.count.toFloat() / maxFreq.toFloat()).coerceIn(0.04f, 1f)
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(6.dp)
                                                .clip(RoundedCornerShape(3.dp))
                                                .background(fluent.sunken)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxHeight()
                                                    .fillMaxWidth(fillFrac)
                                                    .clip(RoundedCornerShape(3.dp))
                                                    .background(fluent.accent)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item(key = "reset_stats_footer") {
                Spacer(Modifier.height(6.dp))
                FluentCard(modifier = Modifier.fillMaxWidth().animateContentSize(tween(220))) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Reading Stats Data",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = fluent.textPrimary
                        )
                        androidx.compose.material3.TextButton(onClick = { showResetSection = !showResetSection }) {
                            Text(if (showResetSection) "Hide" else "Manage")
                        }
                    }
                    FluentExpandableSection(visible = showResetSection) {
                        Column(
                            modifier = Modifier.padding(top = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Reset streaks, active duration log, and daily page counters. Offline galleries and bookmarks remain untouched.",
                                style = MaterialTheme.typography.bodySmall,
                                color = fluent.textSecondary
                            )
                            OutlinedButton(
                                onClick = { showResetConfirm = true },
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, fluent.danger.copy(alpha = 0.55f)),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = fluent.danger),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "Reset Reading Stats",
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    if (showResetConfirm) {
        ConfirmActionSheet(
            title = "Reset Reading Stats",
            message = "Clear your local reading streaks, active duration log, and daily pages-turned counters? Offline galleries and bookmarks stay untouched.",
            confirmLabel = "Reset Stats",
            destructive = true,
            onDismiss = { showResetConfirm = false },
            onConfirm = {
                showResetConfirm = false
                container.readingAnalyticsStore.clearAll()
            }
        )
    }
}

@Composable
private fun InsightKpiCard(
    title: String,
    value: String,
    caption: String,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = fluent.surface,
        border = BorderStroke(1.dp, fluent.border)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = fluent.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value,
                style = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.Bold,
                color = fluent.accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = caption,
                style = MaterialTheme.typography.labelSmall,
                color = fluent.textTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ActivityBarChart(
    buckets: List<DailyReadingBucket>,
    showPages: Boolean,
    selectedDayIndex: Int,
    reduceMotion: Boolean,
    hasPlayedIntro: Boolean,
    onIntroPlayed: () -> Unit,
    onScrubDay: (Int) -> Unit
) {
    val fluent = LocalFluentColors.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val fontScale = LocalDensity.current.fontScale
    val latestOnScrubDay by rememberUpdatedState(onScrubDay)
    if (buckets.isEmpty()) return

    val barIntro = remember { Animatable(if (hasPlayedIntro || reduceMotion) 1f else 0f) }
    LaunchedEffect(hasPlayedIntro, reduceMotion) {
        if (!hasPlayedIntro && !reduceMotion) {
            barIntro.snapTo(0f)
            barIntro.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 480, easing = LucianMotionTokens.Ease)
            )
            onIntroPlayed()
        } else {
            barIntro.snapTo(1f)
            if (!hasPlayedIntro) onIntroPlayed()
        }
    }

    val values = remember(buckets, showPages) {
        buckets.map { b ->
            if (showPages) b.pagesTurned.toFloat() else (b.activeSeconds / 60f)
        }
    }
    val maxVal = (values.maxOrNull() ?: 0f).coerceAtLeast(1f)
    val clampedSelected = if (selectedDayIndex in buckets.indices) selectedDayIndex else -1
    val labelStride = when {
        buckets.size > 16 && fontScale >= 1.25f -> 6
        buckets.size > 16 -> 4
        fontScale >= 1.25f -> 4
        else -> 2
    }
    val chartSummary = remember(buckets, showPages) {
        val dayCount = buckets.size
        if (showPages) {
            val totalPages = buckets.sumOf { it.pagesTurned }
            val peakBucket = buckets.maxByOrNull { it.pagesTurned }
            if (peakBucket != null && peakBucket.pagesTurned > 0) {
                "Last $dayCount days reading activity: $totalPages pages turned total. Peak day ${peakBucket.dateIso} with ${peakBucket.pagesTurned} pages."
            } else {
                "Last $dayCount days reading activity: no pages turned."
            }
        } else {
            val totalSeconds = buckets.sumOf { it.activeSeconds }
            val peakBucket = buckets.maxByOrNull { it.activeSeconds }
            if (peakBucket != null && peakBucket.activeSeconds > 0L) {
                val totalFormatted = ReadingAnalyticsStore.formatDurationShort(totalSeconds)
                val peakFormatted = ReadingAnalyticsStore.formatDurationShort(peakBucket.activeSeconds)
                "Last $dayCount days reading activity: $totalFormatted active reading total. Peak day ${peakBucket.dateIso} with $peakFormatted."
            } else {
                "Last $dayCount days reading activity: no active reading time recorded."
            }
        }
    }

    val selectedStateLabel = if (clampedSelected >= 0) {
        val picked = buckets[clampedSelected]
        val metricLabel = if (showPages) {
            "${picked.pagesTurned} page${if (picked.pagesTurned == 1) "" else "s"}"
        } else {
            ReadingAnalyticsStore.formatDurationShort(picked.activeSeconds)
        }
        "Selected ${picked.dateIso}: $metricLabel"
    } else {
        "No day selected"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {
                contentDescription = chartSummary
                stateDescription = selectedStateLabel
                customActions = buildList {
                    if (buckets.isNotEmpty()) {
                        add(
                            CustomAccessibilityAction("Previous day") {
                                val next = if (clampedSelected <= 0) 0 else clampedSelected - 1
                                latestOnScrubDay(next)
                                true
                            }
                        )
                        add(
                            CustomAccessibilityAction("Next day") {
                                val next = if (clampedSelected < 0) 0 else (clampedSelected + 1).coerceAtMost(buckets.lastIndex)
                                latestOnScrubDay(next)
                                true
                            }
                        )
                    }
                }
            },
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (clampedSelected >= 0) {
            val picked = buckets[clampedSelected]
            val metricLabel = if (showPages) {
                "${picked.pagesTurned} page${if (picked.pagesTurned == 1) "" else "s"}"
            } else {
                ReadingAnalyticsStore.formatDurationShort(picked.activeSeconds)
            }
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = fluent.accentContainer,
                border = BorderStroke(1.dp, fluent.accent.copy(alpha = 0.5f))
            ) {
                Text(
                    text = "${picked.dateIso} · $metricLabel",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.accent,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }
        val count = buckets.size.coerceAtLeast(1)
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(108.dp)
                .pointerInput(count, isRtl) {
                    detectTapGestures { pos ->
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val normX = if (isRtl) (w - pos.x) else pos.x
                        val idx = ((normX / w) * count).toInt().coerceIn(0, count - 1)
                        latestOnScrubDay(idx)
                    }
                }
                .pointerInput(count, isRtl) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        fun pick(x: Float) {
                            val normX = if (isRtl) (w - x) else x
                            latestOnScrubDay(((normX / w) * count).toInt().coerceIn(0, count - 1))
                        }
                        var dragging = false
                        while (true) {
                            val ev = awaitPointerEvent()
                            val change = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            val dx = kotlin.math.abs(change.position.x - down.position.x)
                            val dy = kotlin.math.abs(change.position.y - down.position.y)
                            if (!dragging && dx > viewConfiguration.touchSlop && dx > dy) {
                                dragging = true
                            }
                            if (dragging) {
                                change.consume()
                                pick(change.position.x)
                            }
                        }
                    }
                }
        ) {
            val barCount = values.size.coerceAtLeast(1)
            val slotW = size.width / barCount.toFloat()
            val barW = (slotW * (if (barCount > 16) 0.58f else 0.52f)).coerceAtLeast(3.dp.toPx())
            val maxBarH = (size.height - 6.dp.toPx()).coerceAtLeast(10f)
            val radius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
            val intro = barIntro.value.coerceIn(0f, 1f)
            val hasSelection = clampedSelected >= 0

            for (i in values.indices) {
                val frac = (values[i] / maxVal).coerceIn(0f, 1f) * intro
                val visualIndex = if (isRtl) (barCount - 1 - i) else i
                val x = visualIndex * slotW + (slotW - barW) * 0.5f
                val isSelected = i == clampedSelected
                drawRoundRect(
                    color = if (isSelected) fluent.accentContainer else fluent.sunken,
                    topLeft = Offset(x, 0f),
                    size = Size(barW, maxBarH),
                    cornerRadius = radius
                )
                if (values[i] > 0f) {
                    val h = (maxBarH * frac).coerceAtLeast(4.dp.toPx())
                    val barAlpha = when {
                        isSelected -> 1f
                        hasSelection -> 0.42f
                        values[i] >= maxVal -> 1f
                        else -> 0.78f
                    }
                    drawRoundRect(
                        color = fluent.accent.copy(alpha = barAlpha),
                        topLeft = Offset(x, maxBarH - h),
                        size = Size(barW, h),
                        cornerRadius = radius
                    )
                }
            }
        }
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height((18f * fontScale.coerceIn(1f, 1.5f)).dp)
                .clearAndSetSemantics {}
        ) {
            val totalW = maxWidth
            val slotWDp = totalW / count.toFloat()
            val labelW = (totalW / (count / labelStride.toFloat()).coerceAtLeast(2f)).coerceAtLeast(36.dp)
            buckets.forEachIndexed { idx, bucket ->
                val showLabel = idx == 0 ||
                    idx == buckets.lastIndex ||
                    (idx % labelStride == 0 && idx < buckets.lastIndex - (labelStride / 2).coerceAtLeast(1))
                if (showLabel) {
                    val visualIdx = if (isRtl) (count - 1 - idx) else idx
                    val centerX = slotWDp * (visualIdx + 0.5f)
                    val startOffset = (centerX - labelW * 0.5f).coerceIn(0.dp, (totalW - labelW).coerceAtLeast(0.dp))
                    Text(
                        text = bucket.shortLabel,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = if (idx == clampedSelected) fluent.accent else fluent.textTertiary,
                        fontWeight = if (idx == clampedSelected) FontWeight.Bold else FontWeight.Normal,
                        softWrap = false,
                        maxLines = 1,
                        overflow = TextOverflow.Clip,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .offset(x = startOffset)
                            .fillMaxWidth(fraction = (labelW / totalW).coerceIn(0.05f, 1f))
                    )
                }
            }
        }
    }
}
