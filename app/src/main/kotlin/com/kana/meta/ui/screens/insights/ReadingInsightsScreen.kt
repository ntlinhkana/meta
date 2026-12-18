package com.kana.meta.ui.screens.insights

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kana.meta.core.model.TagType
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.prefs.DailyReadingBucket
import com.kana.meta.data.prefs.ReadingAnalyticsStore
import com.kana.meta.data.tags.CompactGalleryCorpus
import com.kana.meta.data.tags.EntityHistogramEntry
import com.kana.meta.ui.components.ClipboardFeedbackHelper
import com.kana.meta.ui.components.ConfirmActionSheet
import com.kana.meta.ui.components.FluentCard
import com.kana.meta.ui.components.FluentChip
import com.kana.meta.ui.components.FluentTopBar
import com.kana.meta.ui.theme.LocalFluentColors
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
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val analytics by container.readingAnalyticsStore.snapshot.collectAsState()
    val offlineItems by container.localLibraryIndex.items.collectAsState()
    var chartShowPages by rememberSaveable { mutableStateOf(false) }
    var selectedHistogramTab by rememberSaveable { mutableIntStateOf(0) }
    var histogramEntries by remember { mutableStateOf<List<EntityHistogramEntry>>(emptyList()) }
    var showResetConfirm by remember { mutableStateOf(false) }

    val activeHistogramOption = HistogramTabs.getOrElse(selectedHistogramTab) { HistogramTabs.first() }

    LaunchedEffect(offlineItems, activeHistogramOption.fieldIdx) {
        if (offlineItems.isEmpty()) {
            histogramEntries = emptyList()
            return@LaunchedEffect
        }
        histogramEntries = withContext(Dispatchers.Default) {
            container.gallerySearchIndex.indexLocalGalleries(offlineItems)
            container.gallerySearchIndex.computeLocalEntityHistogram(
                fieldIdx = activeHistogramOption.fieldIdx,
                localItems = offlineItems,
                topK = 25,
                mergeNameSwaps = true
            )
        }
    }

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
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        InsightKpiCard(
                            title = "Current Streak",
                            value = "${analytics.currentStreakDays}d",
                            caption = "Best: ${analytics.longestStreakDays} days",
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        )
                        InsightKpiCard(
                            title = "Active Reading",
                            value = ReadingAnalyticsStore.formatDurationShort(analytics.totalActiveSeconds),
                            caption = "${analytics.totalSessions} sessions",
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        InsightKpiCard(
                            title = "Pages Turned",
                            value = "${analytics.totalPagesTurned}",
                            caption = "${analytics.completedGalleriesCount} completed",
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        )
                        InsightKpiCard(
                            title = "Offline Library",
                            value = "${offlineItems.size}",
                            caption = "${offlineItems.sumOf { it.pageFiles.size }} offline pages",
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        )
                    }
                }
            }

            item(key = "activity_chart") {
                FluentCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Last 14 Days Activity",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.textPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (chartShowPages) "Pages turned per day" else "Active reading minutes per day",
                                style = MaterialTheme.typography.labelSmall,
                                color = fluent.textSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FluentChip(
                                label = "Time",
                                selected = !chartShowPages,
                                onClick = { chartShowPages = false }
                            )
                            FluentChip(
                                label = "Pages",
                                selected = chartShowPages,
                                onClick = { chartShowPages = true }
                            )
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    FourteenDayBarChart(
                        buckets = analytics.last14Days,
                        showPages = chartShowPages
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
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        HistogramTabs.forEachIndexed { idx, tab ->
                            FluentChip(
                                label = tab.label,
                                selected = selectedHistogramTab == idx,
                                onClick = { selectedHistogramTab = idx }
                            )
                        }
                    }
                }
            }

            if (histogramEntries.isEmpty()) {
                item(key = "histogram_empty") {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = fluent.surface,
                        border = BorderStroke(1.dp, fluent.border)
                    ) {
                        Text(
                            text = if (offlineItems.isEmpty()) {
                                "Download galleries or connect an external CBZ/PDF archive folder to see your library breakdown."
                            } else {
                                "No ${activeHistogramOption.label.lowercase()} metadata found in your offline library."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = fluent.textSecondary,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            } else {
                val maxCount = histogramEntries.firstOrNull()?.count?.coerceAtLeast(1) ?: 1
                items(
                    items = histogramEntries,
                    key = { "hist_${activeHistogramOption.fieldIdx}_${it.name}" },
                    contentType = { "histogram_row" }
                ) { entry ->
                    val fraction = (entry.count.toFloat() / maxCount.toFloat()).coerceIn(0.04f, 1f)
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .combinedClickable(
                                onClick = {
                                    val prefix = activeHistogramOption.tagType.single
                                    val query = if (prefix.isNotEmpty()) "$prefix:\"${entry.name}\"" else "\"${entry.name}\""
                                    onDrillDownEntity(query, entry.name)
                                },
                                onLongClick = {
                                    ClipboardFeedbackHelper.copyWithFeedback(
                                        context = context,
                                        haptic = haptic,
                                        statusFeedback = container.statusFeedback,
                                        label = activeHistogramOption.label.removeSuffix("s"),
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
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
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
                                    fontWeight = FontWeight.SemiBold,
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
                                        .fillMaxWidth(fraction)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(fluent.accent)
                                )
                            }
                        }
                    }
                }
            }

            if (analytics.totalActiveSeconds > 0L || analytics.totalPagesTurned > 0) {
                item(key = "reset_stats_footer") {
                    OutlinedButton(
                        onClick = { showResetConfirm = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp, bottom = 12.dp),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, fluent.danger.copy(alpha = 0.55f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = fluent.danger)
                    ) {
                        Text(
                            text = "Reset Reading Stats",
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }

    if (showResetConfirm) {
        ConfirmActionSheet(
            title = "Reset Reading Insights",
            message = "Clear recorded active reading time, page-turn totals, and daily streak history?",
            confirmLabel = "Reset Stats",
            destructive = true,
            onDismiss = { showResetConfirm = false },
            onConfirm = {
                container.readingAnalyticsStore.clearAll()
                container.statusFeedback.show("Reading insights reset")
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
    FluentCard(modifier = modifier) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = fluent.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.Bold,
            color = fluent.accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = caption,
            style = MaterialTheme.typography.labelSmall,
            color = fluent.textTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun FourteenDayBarChart(
    buckets: List<DailyReadingBucket>,
    showPages: Boolean
) {
    val fluent = LocalFluentColors.current
    if (buckets.isEmpty()) return
    val values = remember(buckets, showPages) {
        buckets.map { b ->
            if (showPages) b.pagesTurned.toFloat() else (b.activeSeconds.toFloat() / 60f)
        }
    }
    val maxVal = (values.maxOrNull() ?: 0f).coerceAtLeast(1f)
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

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {
                contentDescription = chartSummary
            },
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(126.dp)
        ) {
            val count = values.size
            if (count == 0) return@Canvas
            val gap = 6.dp.toPx()
            val barWidth = ((size.width - gap * (count - 1)) / count).coerceAtLeast(4f)
            val corner = CornerRadius(4.dp.toPx(), 4.dp.toPx())

            for (i in 0 until count) {
                val x = i * (barWidth + gap)
                drawRoundRect(
                    color = fluent.sunken,
                    topLeft = Offset(x, 0f),
                    size = Size(barWidth, size.height),
                    cornerRadius = corner
                )
                val v = values[i]
                if (v > 0.01f) {
                    val frac = (v / maxVal).coerceIn(0.06f, 1f)
                    val barH = size.height * frac
                    val isToday = i == count - 1
                    drawRoundRect(
                        color = if (isToday) fluent.accent else fluent.accent.copy(alpha = 0.72f),
                        topLeft = Offset(x, size.height - barH),
                        size = Size(barWidth, barH),
                        cornerRadius = corner
                    )
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clearAndSetSemantics {},
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            buckets.forEachIndexed { idx, bucket ->
                val showLabel = idx == buckets.lastIndex || (idx % 2 == 0 && idx != buckets.lastIndex - 1)
                Text(
                    text = if (showLabel) bucket.shortLabel else "",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = if (idx == buckets.lastIndex) fluent.accent else fluent.textTertiary,
                    textAlign = TextAlign.Center,
                    softWrap = false,
                    maxLines = 1,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}
