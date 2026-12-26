package com.kana.meta.ui.screens.insights

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.TaskAlt
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagType
import com.kana.meta.core.policy.ScrollTopCommand
import com.kana.meta.core.policy.ScrollTopDispatchMode
import com.kana.meta.core.policy.ScrollViewportTracker
import com.kana.meta.core.util.FormattingUtils
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.prefs.DailyReadingBucket
import com.kana.meta.data.prefs.ReadingAnalyticsSnapshot
import com.kana.meta.data.prefs.ReadingAnalyticsStore
import com.kana.meta.data.tags.ActivityDerivedMetrics
import com.kana.meta.data.tags.CompactGalleryCorpus
import com.kana.meta.data.tags.CompletedBreakdown
import com.kana.meta.data.tags.EntityHistogramEntry
import com.kana.meta.data.tags.ReadingInsightsAggregator
import com.kana.meta.data.tags.ScopedBreakdownResult
import com.kana.meta.data.tags.TopBreakdownScope
import com.kana.meta.ui.components.ClipboardFeedbackHelper
import com.kana.meta.ui.components.ConfirmActionSheet
import com.kana.meta.ui.components.DirectionalContentTransition
import com.kana.meta.ui.components.FluentExpandableSection
import com.kana.meta.ui.components.FluentSegmentedTabPill
import com.kana.meta.ui.components.FluentTabSegment
import com.kana.meta.ui.components.FluentTopBar
import com.kana.meta.ui.components.LucianBackToTopButton
import com.kana.meta.ui.components.lucianAnimateItem
import com.kana.meta.ui.components.rememberDeterministicListState
import com.kana.meta.ui.components.tactilePressScale
import com.kana.meta.ui.theme.FluentColorTokens
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LocalSessionLocked
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private const val KPI_COUNT_UP_DURATION_MS = 900
private const val KPI_LIVE_UPDATE_DURATION_MS = 380
private const val BAR_ENTRANCE_DURATION_MS = 750
private const val BAR_ENTRANCE_BASE_DELAY_MS = 60
private const val BAR_ENTRANCE_STAGGER_MS = 28
private const val BAR_MORPH_DURATION_MS = 420
private const val BAR_DIM_DURATION_MS = 240
private const val BAR_SCALE_DURATION_MS = 260
private const val BAR_UNSELECTED_DIM_ALPHA = 0.35f
private const val BAR_FOCUSED_SCALE_X = 1.14f
private const val CALLOUT_ROLL_DURATION_MS = 400
private const val CALLOUT_FADE_DURATION_MS = 200
private const val CALLOUT_TICK_DURATION_MS = 340
private const val CALLOUT_ROLL_OFFSET_DP = 12f
private const val CALLOUT_TICK_OFFSET_DP = 4f
private const val BREAKDOWN_BAR_DURATION_MS = 520
private const val BREAKDOWN_BAR_BASE_DELAY_MS = 55
private const val BREAKDOWN_BAR_STAGGER_MS = 45
private const val BREAKDOWN_BAR_MAX_STAGGER_INDEX = 10
private const val COMPACT_HEADER_WIDTH_DP = 290f
private const val LARGE_FONT_SCALE_THRESHOLD = 1.2f

private val HeroCardShape = RoundedCornerShape(18.dp)
private val BreakdownRowShape = RoundedCornerShape(14.dp)
private val CalloutStripShape = RoundedCornerShape(12.dp)
private val DerivedChipShape = RoundedCornerShape(12.dp)
private val RankBadgeShape = RoundedCornerShape(8.dp)
private val IconBadgeShape = RoundedCornerShape(9.dp)
private val ProgressTrackShape = RoundedCornerShape(999.dp)
private val ResetButtonShape = RoundedCornerShape(14.dp)

private val BucketDateFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MMM d", Locale.US)

private val KpiCountUpEasing: Easing = Easing { fraction ->
    val k = LucianMotionTokens.clampUnit(fraction)
    val inv = 1f - k
    1f - inv * inv * inv
}

@Immutable
private data class HistogramTabOption(
    val label: String,
    val singularLabel: String,
    val fieldIdx: Int,
    val tagType: TagType
)

@Immutable
private data class OfflineLibraryTotals(
    val count: Int,
    val totalBytes: Long,
    val totalPages: Int
)

private val HistogramTabs = listOf(
    HistogramTabOption("Artists", "Artist", CompactGalleryCorpus.FIELD_ARTIST, TagType.ARTIST),
    HistogramTabOption("Parodies", "Parody", CompactGalleryCorpus.FIELD_PARODY, TagType.PARODY),
    HistogramTabOption("Characters", "Character", CompactGalleryCorpus.FIELD_CHARACTER, TagType.CHARACTER),
    HistogramTabOption("Groups", "Group", CompactGalleryCorpus.FIELD_GROUP, TagType.GROUP),
    HistogramTabOption("Tags", "Tag", CompactGalleryCorpus.FIELD_TAG, TagType.TAG)
)

private val ChartModeSegments = listOf(
    FluentTabSegment(key = "time", label = "Time"),
    FluentTabSegment(key = "pages", label = "Pages")
)

private val ScopeFilterSegments = TopBreakdownScope.entries.map { scope ->
    FluentTabSegment(key = scope.name.lowercase(Locale.US), label = scope.label)
}

private val BreakdownTabSegments = HistogramTabs.map { tab ->
    FluentTabSegment(key = tab.label, label = tab.label)
}

private fun formatBucketDate(dateIso: String): String {
    return runCatching {
        LocalDate.parse(dateIso).format(BucketDateFormatter)
    }.getOrDefault(dateIso)
}

private fun formatBucketShortDateOrToday(
    bucket: DailyReadingBucket,
    todayIso: String
): String {
    return if (bucket.dateIso == todayIso) "Today" else formatBucketDate(bucket.dateIso)
}

private fun formatGroupedInt(value: Int): String {
    val digits = value.toString()
    val start = if (digits.startsWith('-')) 1 else 0
    val len = digits.length - start
    if (len <= 3) return digits
    val out = StringBuilder(digits.length + (len - 1) / 3)
    if (start == 1) out.append('-')
    for (i in 0 until len) {
        if (i > 0 && (len - i) % 3 == 0) out.append(',')
        out.append(digits[start + i])
    }
    return out.toString()
}

private fun resolveDayIndexFromX(
    rawX: Float,
    widthPx: Float,
    count: Int,
    isRtl: Boolean
): Int {
    if (count <= 0 || widthPx <= 0f) return 0
    val logicalX = (if (isRtl) widthPx - rawX else rawX).coerceIn(0f, widthPx)
    return ((logicalX / widthPx) * count).toInt().coerceIn(0, count - 1)
}

private fun formatBucketSpokenSummary(
    bucket: DailyReadingBucket,
    isToday: Boolean
): String {
    val dateText = formatBucketDate(bucket.dateIso)
    val dayPrefix = if (isToday) "$dateText, Today" else dateText
    if (bucket.activeSeconds <= 0L && bucket.pagesTurned <= 0 && bucket.sessionsCount <= 0) {
        return "$dayPrefix, no reading activity"
    }
    val durationText = ReadingAnalyticsStore.formatDurationDetailed(bucket.activeSeconds)
    val pagesText = if (bucket.pagesTurned == 1) "1 page" else "${bucket.pagesTurned} pages"
    val sessionsText = if (bucket.sessionsCount == 1) "1 session" else "${bucket.sessionsCount} sessions"
    return "$dayPrefix, $durationText active reading, $pagesText, $sessionsText"
}

@Composable
fun ReadingInsightsScreen(
    container: MetaContainer,
    onBack: () -> Unit,
    onDrillDownEntity: (query: String, label: String) -> Unit
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val analytics by container.readingAnalyticsStore.snapshot.collectAsState()
    val offlineItems by container.localLibraryIndex.items.collectAsState()
    val archiveResumeByPath by container.archiveResumeStore.pagesByPath.collectAsState()

    var chartShowPages by rememberSaveable { mutableStateOf(false) }
    var selectedDayIndex by rememberSaveable { mutableIntStateOf(-1) }
    var selectedScopeIndex by rememberSaveable { mutableIntStateOf(TopBreakdownScope.ALL.ordinal) }
    var selectedHistogramTab by rememberSaveable { mutableIntStateOf(0) }
    var hasPlayedKpiIntro by rememberSaveable { mutableStateOf(false) }
    var hasPlayedChartIntro by rememberSaveable { mutableStateOf(false) }
    var playedBreakdownTabMask by rememberSaveable { mutableIntStateOf(0) }
    var completedBreakdown by remember { mutableStateOf(CompletedBreakdown()) }
    var historyCount by remember { mutableIntStateOf(0) }
    var favoriteCount by remember { mutableIntStateOf(0) }
    var scopedBreakdown by remember { mutableStateOf(ScopedBreakdownResult()) }
    var breakdownLoaded by remember { mutableStateOf(false) }
    var showResetConfirm by remember { mutableStateOf(false) }
    var resumeRefreshNonce by remember { mutableIntStateOf(0) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        resumeRefreshNonce += 1
    }

    val offlineTotals = remember(offlineItems) {
        var bytes = 0L
        var pages = 0
        for (item in offlineItems) {
            bytes += item.totalSizeBytes.coerceAtLeast(0L)
            pages += item.sortPageCount.coerceAtLeast(item.pageFiles.size).coerceAtLeast(0)
        }
        OfflineLibraryTotals(
            count = offlineItems.size,
            totalBytes = bytes,
            totalPages = pages
        )
    }

    val activeScope = TopBreakdownScope.entries.getOrElse(selectedScopeIndex) { TopBreakdownScope.ALL }
    val safeHistogramTab = selectedHistogramTab.coerceIn(0, HistogramTabs.lastIndex)
    val activeHistogramOption = HistogramTabs[safeHistogramTab]
    val activeScopeEntries = scopedBreakdown.histogramsByScopeAndField[activeScope]
        ?.get(activeHistogramOption.fieldIdx)
        .orEmpty()
    val activeScopeGalleryCount = scopedBreakdown.galleryCountByScope[activeScope] ?: 0
    val trackedAllGalleryCount = scopedBreakdown.galleryCountByScope[TopBreakdownScope.ALL] ?: 0
    val hasResettableStats = analytics.totalActiveSeconds > 0L ||
        analytics.totalPagesTurned > 0 ||
        analytics.totalSessions > 0 ||
        analytics.completedGalleriesCount > 0 ||
        analytics.readGallerySnapshots.isNotEmpty()

    LaunchedEffect(analytics.last14Days.size) {
        if (selectedDayIndex >= analytics.last14Days.size) {
            selectedDayIndex = -1
        }
    }

    LaunchedEffect(
        offlineItems,
        archiveResumeByPath,
        analytics.completedGalleryKeys,
        analytics.readGallerySnapshots,
        resumeRefreshNonce
    ) {
        val computed = withContext(Dispatchers.IO) {
            val dbCompletedIds = container.database.getCompletedGalleryIdsFromStatusAndResume()
            val (histCnt, favCnt) = container.database.getHistoryAndFavoriteCounts()
            val rawOnlineTags = container.database.getTrackedOnlineGalleryTags()
            val enrichedOnlineTags = LinkedHashMap<Int, TagList>(rawOnlineTags.size)
            for ((gid, tagList) in rawOnlineTags) {
                if (tagList.allTags.isNotEmpty()) {
                    enrichedOnlineTags[gid] = tagList
                } else {
                    val cached = container.galleryDetailCache.get(gid)?.detail?.tags
                        ?: container.apiCache.getDetail(gid).value?.tags
                    enrichedOnlineTags[gid] = if (cached != null && cached.allTags.isNotEmpty()) cached else tagList
                }
            }

            withContext(Dispatchers.Default) {
                val completed = ReadingInsightsAggregator.computeCompletedBreakdown(
                    statusAndResumeCompletedIds = dbCompletedIds,
                    archiveResumePagesByPath = archiveResumeByPath,
                    analyticsCompletedKeys = analytics.completedGalleryKeys,
                    offlineItems = offlineItems
                )
                val nativeOfflineMap = if (offlineItems.isNotEmpty()) {
                    container.gallerySearchIndex.indexLocalGalleries(offlineItems)
                    val out = LinkedHashMap<Int, List<EntityHistogramEntry>>(HistogramTabs.size)
                    for (tab in HistogramTabs) {
                        out[tab.fieldIdx] = container.gallerySearchIndex.computeLocalEntityHistogram(
                            fieldIdx = tab.fieldIdx,
                            localItems = offlineItems,
                            topK = 25,
                            mergeNameSwaps = true
                        )
                    }
                    out
                } else {
                    emptyMap()
                }
                val scoped = ReadingInsightsAggregator.computeScopedBreakdowns(
                    offlineItems = offlineItems,
                    onlineDbTagsById = enrichedOnlineTags,
                    analyticsSnapshots = analytics.readGallerySnapshots,
                    nativeOfflineHistograms = nativeOfflineMap,
                    topK = 25
                )
                QuadInsightsState(
                    completed = completed,
                    scoped = scoped,
                    historyCount = histCnt,
                    favoriteCount = favCnt
                )
            }
        }
        completedBreakdown = computed.completed
        scopedBreakdown = computed.scoped
        historyCount = computed.historyCount
        favoriteCount = computed.favoriteCount
        breakdownLoaded = true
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

        val insightsScrollTracker = remember { ScrollViewportTracker() }
        var insightsScrollCommand by remember { mutableStateOf(ScrollTopCommand()) }
        val insightsListState = rememberDeterministicListState(
            tracker = insightsScrollTracker,
            command = insightsScrollCommand,
            datasetVersion = selectedScopeIndex * 10 + safeHistogramTab
        )
        val isInsightsSessionLocked = LocalSessionLocked.current

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            LazyColumn(
                state = insightsListState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 84.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item(key = "kpi_hero_grid") {
                    KpiHeroGrid(
                        snapshot = analytics,
                        completedBreakdown = completedBreakdown,
                        trackedGalleriesCount = trackedAllGalleryCount,
                        reduceMotion = reduceMotion,
                        hasPlayedIntro = hasPlayedKpiIntro,
                        onIntroPlayed = { hasPlayedKpiIntro = true },
                        modifier = lucianAnimateItem()
                    )
                }

                item(key = "activity_bar_chart") {
                    ActivityBarChartCard(
                        buckets = analytics.last14Days,
                        previous14DaysSeconds = analytics.previous14DaysSeconds,
                        previous14DaysPages = analytics.previous14DaysPages,
                        showPages = chartShowPages,
                        selectedDayIndex = selectedDayIndex,
                        reduceMotion = reduceMotion,
                        hasPlayedIntro = hasPlayedChartIntro,
                        onIntroPlayed = { hasPlayedChartIntro = true },
                        onModeChange = { nextShowPages -> chartShowPages = nextShowPages },
                        onSelectedDayChange = { nextIndex -> selectedDayIndex = nextIndex },
                        modifier = lucianAnimateItem()
                    )
                }

                if (offlineTotals.count > 0 || historyCount > 0 || favoriteCount > 0) {
                    item(key = "library_overview_strip") {
                        LibraryOverviewStripCard(
                            offlineTotals = offlineTotals,
                            historyCount = historyCount,
                            favoriteCount = favoriteCount,
                            modifier = lucianAnimateItem()
                        )
                    }
                }

                item(key = "breakdown_header") {
                    BreakdownSectionHeader(
                        selectedScopeIndex = activeScope.ordinal,
                        selectedTabIndex = safeHistogramTab,
                        entryCount = activeScopeEntries.size,
                        scope = activeScope,
                        scopeGalleryCount = activeScopeGalleryCount,
                        onSelectScope = { nextScope -> selectedScopeIndex = nextScope },
                        onSelectTab = { nextTab -> selectedHistogramTab = nextTab },
                        modifier = lucianAnimateItem()
                    )
                }

                item(key = "breakdown_content") {
                    val transitionOrder = activeScope.ordinal * 10 + safeHistogramTab
                    DirectionalContentTransition(
                        targetState = activeScope to safeHistogramTab,
                        orderSelector = { (sc, idx) -> sc.ordinal * 10 + idx },
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(lucianAnimateItem()),
                        slideDistance = 28.dp,
                        label = "insightsBreakdownTabTransition"
                    ) { (shownScope, tabIndex) ->
                        val option = HistogramTabs.getOrElse(tabIndex) { HistogramTabs.first() }
                        val entries = scopedBreakdown.histogramsByScopeAndField[shownScope]
                            ?.get(option.fieldIdx)
                            .orEmpty()
                        val scopeCount = scopedBreakdown.galleryCountByScope[shownScope] ?: 0

                        if (entries.isEmpty()) {
                            if (breakdownLoaded) {
                                val emptyMsg = when (shownScope) {
                                    TopBreakdownScope.OFFLINE -> if (offlineItems.isEmpty()) {
                                        "No downloaded galleries yet. Download galleries or connect an archive folder to inspect your offline breakdown."
                                    } else {
                                        "No ${option.label.lowercase(Locale.US)} metadata found in your downloaded library."
                                    }
                                    TopBreakdownScope.ONLINE -> if (scopeCount == 0) {
                                        "No online reading data yet. Open a gallery to start tracking your top artists, parodies, and tags."
                                    } else {
                                        "No ${option.label.lowercase(Locale.US)} metadata found across your tracked online galleries."
                                    }
                                    TopBreakdownScope.ALL -> if (scopeCount == 0) {
                                        "Start reading online or download galleries to build your reading breakdown."
                                    } else {
                                        "No ${option.label.lowercase(Locale.US)} metadata found across your tracked galleries."
                                    }
                                }
                                BreakdownEmptyCard(message = emptyMsg)
                            } else {
                                Spacer(modifier = Modifier.height(72.dp))
                            }
                        } else {
                            val maxCount = entries.firstOrNull()?.count?.coerceAtLeast(1) ?: 1
                            val tabBit = 1 shl (transitionOrder % 30)
                            val hasPlayedTabIntro = (playedBreakdownTabMask and tabBit) != 0
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                entries.forEachIndexed { index, entry ->
                                    key("${shownScope.name}_${tabIndex}_${entry.name}") {
                                        BreakdownRankedRow(
                                            rank = index + 1,
                                            tabKey = "${shownScope.name}_$tabIndex",
                                            entry = entry,
                                            maxCount = maxCount,
                                            reduceMotion = reduceMotion,
                                            hasPlayedIntro = hasPlayedTabIntro,
                                            onIntroPlayed = {
                                                playedBreakdownTabMask = playedBreakdownTabMask or tabBit
                                            },
                                            onClick = {
                                                val prefix = option.tagType.single
                                                val query = if (prefix.isNotEmpty()) {
                                                    "$prefix:\"${entry.name}\""
                                                } else {
                                                    "\"${entry.name}\""
                                                }
                                                onDrillDownEntity(query, entry.name)
                                            },
                                            onLongClick = {
                                                ClipboardFeedbackHelper.copyWithFeedback(
                                                    context = context,
                                                    haptic = haptic,
                                                    statusFeedback = container.statusFeedback,
                                                    label = option.singularLabel,
                                                    rawValue = entry.name,
                                                    stripCountSuffix = false
                                                )
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                item(key = "reset_stats_footer") {
                    FluentExpandableSection(
                        visible = hasResettableStats,
                        modifier = lucianAnimateItem()
                    ) {
                        OutlinedButton(
                            onClick = { showResetConfirm = true },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp, bottom = 12.dp),
                            shape = ResetButtonShape,
                            border = BorderStroke(1.dp, fluent.danger.copy(alpha = 0.55f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = fluent.danger)
                        ) {
                            Text(
                                text = "Reset Reading Stats",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            LucianBackToTopButton(
                visible = insightsScrollTracker.isScrolledDown && !isInsightsSessionLocked,
                progressProvider = { insightsScrollTracker.scrollProgress },
                onClick = {
                    insightsScrollCommand = insightsScrollTracker.nextCommand(ScrollTopDispatchMode.ANIMATE)
                },
                isScrollingProvider = { insightsScrollTracker.isScrollInProgress },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = 18.dp)
            )
        }
    }

    if (showResetConfirm) {
        ConfirmActionSheet(
            title = "Reset Reading Insights",
            message = "Clear recorded active reading time, page-turn totals, tracked read snapshots, and daily streak history?",
            confirmLabel = "Reset Stats",
            destructive = true,
            onDismiss = { showResetConfirm = false },
            onConfirm = {
                selectedDayIndex = -1
                container.readingAnalyticsStore.clearAll()
                container.statusFeedback.show("Reading insights reset")
            }
        )
    }
}

private data class QuadInsightsState(
    val completed: CompletedBreakdown,
    val scoped: ScopedBreakdownResult,
    val historyCount: Int,
    val favoriteCount: Int
)

@Composable
private fun KpiHeroGrid(
    snapshot: ReadingAnalyticsSnapshot,
    completedBreakdown: CompletedBreakdown,
    trackedGalleriesCount: Int,
    reduceMotion: Boolean,
    hasPlayedIntro: Boolean,
    onIntroPlayed: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val skipIntro = reduceMotion || hasPlayedIntro

    var fromStreak by remember { mutableIntStateOf(if (skipIntro) snapshot.currentStreakDays else 0) }
    var toStreak by remember { mutableIntStateOf(snapshot.currentStreakDays) }
    var fromSeconds by remember { mutableLongStateOf(if (skipIntro) snapshot.totalActiveSeconds else 0L) }
    var toSeconds by remember { mutableLongStateOf(snapshot.totalActiveSeconds) }
    var fromPages by remember { mutableIntStateOf(if (skipIntro) snapshot.totalPagesTurned else 0) }
    var toPages by remember { mutableIntStateOf(snapshot.totalPagesTurned) }
    var fromCompleted by remember { mutableIntStateOf(if (skipIntro) completedBreakdown.totalUnique else 0) }
    var toCompleted by remember { mutableIntStateOf(completedBreakdown.totalUnique) }

    var completedInitialSweep by remember { mutableStateOf(skipIntro) }
    val countProgress = remember { Animatable(if (skipIntro) 1f else 0f) }

    LaunchedEffect(
        snapshot.currentStreakDays,
        snapshot.totalActiveSeconds,
        snapshot.totalPagesTurned,
        completedBreakdown.totalUnique,
        reduceMotion
    ) {
        if (reduceMotion) {
            fromStreak = snapshot.currentStreakDays
            toStreak = snapshot.currentStreakDays
            fromSeconds = snapshot.totalActiveSeconds
            toSeconds = snapshot.totalActiveSeconds
            fromPages = snapshot.totalPagesTurned
            toPages = snapshot.totalPagesTurned
            fromCompleted = completedBreakdown.totalUnique
            toCompleted = completedBreakdown.totalUnique
            countProgress.snapTo(1f)
            completedInitialSweep = true
            onIntroPlayed()
            return@LaunchedEffect
        }
        val currentT = LucianMotionTokens.clampUnit(countProgress.value)
        if (!completedInitialSweep && currentT <= 0.001f) {
            fromStreak = 0
            fromSeconds = 0L
            fromPages = 0
            fromCompleted = 0
        } else {
            fromStreak = (fromStreak + (toStreak - fromStreak) * currentT).roundToInt()
            fromSeconds = (fromSeconds + (toSeconds - fromSeconds) * currentT.toDouble()).roundToLong()
            fromPages = (fromPages + (toPages - fromPages) * currentT).roundToInt()
            fromCompleted = (fromCompleted + (toCompleted - fromCompleted) * currentT).roundToInt()
        }
        toStreak = snapshot.currentStreakDays
        toSeconds = snapshot.totalActiveSeconds
        toPages = snapshot.totalPagesTurned
        toCompleted = completedBreakdown.totalUnique

        val hasDelta = fromStreak != toStreak ||
            fromSeconds != toSeconds ||
            fromPages != toPages ||
            fromCompleted != toCompleted
        if (!hasDelta) {
            countProgress.snapTo(1f)
            completedInitialSweep = true
            onIntroPlayed()
            return@LaunchedEffect
        }

        val durationMs = if (!completedInitialSweep) {
            KPI_COUNT_UP_DURATION_MS
        } else {
            KPI_LIVE_UPDATE_DURATION_MS
        }
        completedInitialSweep = true
        onIntroPlayed()
        countProgress.snapTo(0f)
        countProgress.animateTo(
            targetValue = 1f,
            animationSpec = tween(
                durationMillis = durationMs,
                easing = KpiCountUpEasing
            )
        )
    }

    val progressT = LucianMotionTokens.clampUnit(countProgress.value)
    val animatedStreak = (fromStreak + (toStreak - fromStreak) * progressT).roundToInt().coerceAtLeast(0)
    val animatedSeconds = (fromSeconds + (toSeconds - fromSeconds) * progressT.toDouble()).roundToLong().coerceAtLeast(0L)
    val animatedPages = (fromPages + (toPages - fromPages) * progressT).roundToInt().coerceAtLeast(0)
    val animatedCompleted = (fromCompleted + (toCompleted - fromCompleted) * progressT).roundToInt().coerceAtLeast(0)

    val streakSubtitle = if (snapshot.longestStreakDays > 0) {
        "Best: ${snapshot.longestStreakDays}d"
    } else {
        "Start reading today"
    }
    val sessionsSubtitle = if (snapshot.totalSessions == 1) {
        "1 session"
    } else {
        "${formatGroupedInt(snapshot.totalSessions)} sessions"
    }
    val pagesSubtitle = if (trackedGalleriesCount > 0) {
        "Across ${formatGroupedInt(trackedGalleriesCount)} galleries"
    } else {
        "Across all sessions"
    }
    val completedSubtitle = "${formatGroupedInt(completedBreakdown.onlineCount)} online · " +
        "${formatGroupedInt(completedBreakdown.offlineCount)} offline"

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            InsightKpiCard(
                title = "Active Streak",
                value = "${animatedStreak}d",
                subtitle = streakSubtitle,
                icon = Icons.Rounded.LocalFireDepartment,
                iconTint = if (snapshot.currentStreakDays > 0) fluent.accent else fluent.textTertiary,
                iconBadgeColor = if (snapshot.currentStreakDays > 0) {
                    fluent.accentContainer.copy(alpha = if (fluent.isDark) 0.52f else 0.78f)
                } else {
                    fluent.sunken
                },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                emphasizeHero = snapshot.currentStreakDays > 0
            )
            InsightKpiCard(
                title = "Active Time",
                value = ReadingAnalyticsStore.formatDurationDetailed(animatedSeconds),
                subtitle = sessionsSubtitle,
                icon = Icons.Rounded.Schedule,
                iconTint = fluent.accent,
                iconBadgeColor = fluent.sunken,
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
                title = "Pages Read",
                value = formatGroupedInt(animatedPages),
                subtitle = pagesSubtitle,
                icon = Icons.Rounded.AutoStories,
                iconTint = fluent.accentSecondary,
                iconBadgeColor = fluent.sunken,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            )
            InsightKpiCard(
                title = "Completed",
                value = formatGroupedInt(animatedCompleted),
                subtitle = completedSubtitle,
                icon = Icons.Rounded.TaskAlt,
                iconTint = fluent.success,
                iconBadgeColor = fluent.sunken,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            )
        }
    }
}

@Composable
private fun LibraryOverviewStripCard(
    offlineTotals: OfflineLibraryTotals,
    historyCount: Int,
    favoriteCount: Int,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val cardColor = if (fluent.isDark) fluent.surfaceElevated else fluent.surface
    val line1 = if (offlineTotals.count > 0) {
        "Offline: ${formatGroupedInt(offlineTotals.count)} · " +
            "${FormattingUtils.formatByteSize(offlineTotals.totalBytes)} · " +
            "${formatGroupedInt(offlineTotals.totalPages)}p"
    } else {
        "Offline: 0 downloaded"
    }
    val line2 = "History: ${formatGroupedInt(historyCount)} · Favorites: ${formatGroupedInt(favoriteCount)}"

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {
                contentDescription = "Library Overview. $line1. $line2"
            },
        shape = BreakdownRowShape,
        color = cardColor,
        border = BorderStroke(1.dp, fluent.border)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 13.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(IconBadgeShape)
                    .background(fluent.sunken),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Folder,
                    contentDescription = null,
                    tint = fluent.textSecondary,
                    modifier = Modifier.size(16.dp)
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "Library Overview",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "$line1  ·  $line2",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFeatureSettings = "tnum",
                        lineHeight = 15.sp
                    ),
                    color = fluent.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun InsightKpiCard(
    title: String,
    value: String,
    subtitle: String,
    icon: ImageVector,
    iconTint: Color,
    iconBadgeColor: Color,
    modifier: Modifier = Modifier,
    emphasizeHero: Boolean = false
) {
    val fluent = LocalFluentColors.current
    val fontScale = LocalDensity.current.fontScale
    val isLargeFont = fontScale > 1.25f
    val cardColor = if (fluent.isDark) fluent.surfaceElevated else fluent.surface
    val borderColor = if (emphasizeHero) {
        fluent.accent.copy(alpha = if (fluent.isDark) 0.42f else 0.34f)
    } else {
        fluent.border
    }
    val metricStyle = if (isLargeFont) {
        MaterialTheme.typography.titleLarge.copy(
            fontSize = 20.sp,
            lineHeight = 24.sp,
            fontWeight = FontWeight.Bold,
            fontFeatureSettings = "tnum"
        )
    } else {
        MaterialTheme.typography.headlineMedium.copy(
            fontWeight = FontWeight.Bold,
            fontFeatureSettings = "tnum"
        )
    }
    val iconBadgeSize = if (isLargeFont) 22.dp else 28.dp
    val iconInnerSize = if (isLargeFont) 13.dp else 16.dp
    val cardHorizontalPad = if (isLargeFont) 11.dp else 13.dp
    val headerSpacing = if (isLargeFont) 6.dp else 8.dp
    val titleStyle = if (isLargeFont) {
        MaterialTheme.typography.labelMedium.copy(lineHeight = 14.sp)
    } else {
        MaterialTheme.typography.labelMedium
    }

    Surface(
        modifier = modifier.semantics(mergeDescendants = true) {
            contentDescription = "$title: $value. $subtitle"
        },
        shape = HeroCardShape,
        color = cardColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = cardHorizontalPad, vertical = 12.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(headerSpacing)
            ) {
                Box(
                    modifier = Modifier
                        .size(iconBadgeSize)
                        .clip(IconBadgeShape)
                        .background(iconBadgeColor),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(iconInnerSize)
                    )
                }
                Text(
                    text = title,
                    style = titleStyle,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = value,
                    style = metricStyle,
                    color = if (emphasizeHero) fluent.accent else fluent.textPrimary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFeatureSettings = "tnum",
                        lineHeight = 14.sp
                    ),
                    color = fluent.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ActivityBarChartCard(
    buckets: List<DailyReadingBucket>,
    previous14DaysSeconds: Long,
    previous14DaysPages: Int,
    showPages: Boolean,
    selectedDayIndex: Int,
    reduceMotion: Boolean,
    hasPlayedIntro: Boolean,
    onIntroPlayed: () -> Unit,
    onModeChange: (Boolean) -> Unit,
    onSelectedDayChange: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val haptic = LocalHapticFeedback.current
    val localDensity = LocalDensity.current
    val cardColor = if (fluent.isDark) fluent.surfaceElevated else fluent.surface

    val safeSelected = if (selectedDayIndex in buckets.indices) selectedDayIndex else -1
    var lastSelectedDayIndex by rememberSaveable {
        mutableIntStateOf((buckets.lastIndex).coerceAtLeast(0))
    }
    LaunchedEffect(safeSelected, buckets.size) {
        if (safeSelected in buckets.indices) {
            lastSelectedDayIndex = safeSelected
        } else if (lastSelectedDayIndex !in buckets.indices && buckets.isNotEmpty()) {
            lastSelectedDayIndex = buckets.lastIndex
        }
    }

    val tickOffsetDp = remember { Animatable(0f) }
    var previousSelectedForTick by remember { mutableIntStateOf(-1) }
    LaunchedEffect(safeSelected, reduceMotion) {
        val prev = previousSelectedForTick
        previousSelectedForTick = safeSelected
        if (!reduceMotion && prev >= 0 && safeSelected >= 0 && prev != safeSelected) {
            tickOffsetDp.snapTo(CALLOUT_TICK_OFFSET_DP)
            tickOffsetDp.animateTo(
                targetValue = 0f,
                animationSpec = tween(
                    durationMillis = CALLOUT_TICK_DURATION_MS,
                    easing = LucianMotionTokens.Overshoot16
                )
            )
        } else {
            tickOffsetDp.snapTo(0f)
        }
    }

    val derived = remember(buckets, previous14DaysSeconds, previous14DaysPages) {
        ReadingInsightsAggregator.computeActivityDerivedMetrics(
            buckets = buckets,
            previous14DaysSeconds = previous14DaysSeconds,
            previous14DaysPages = previous14DaysPages
        )
    }

    val todayIso = remember(buckets) {
        buckets.lastOrNull()?.dateIso.orEmpty()
    }

    val chartSummary = remember(buckets, showPages, derived) {
        val dayCount = buckets.size
        if (showPages) {
            val peakBucket = derived.peakPagesBucket
            if (peakBucket != null && peakBucket.pagesTurned > 0) {
                "Last $dayCount days reading activity: ${derived.totalPages} pages read across ${derived.activeDaysCount} active days. " +
                    "Peak day ${formatBucketDate(peakBucket.dateIso)} with ${peakBucket.pagesTurned} pages."
            } else {
                "Last $dayCount days reading activity: no pages read."
            }
        } else {
            val peakBucket = derived.peakTimeBucket
            if (peakBucket != null && peakBucket.activeSeconds > 0L) {
                val totalFmt = ReadingAnalyticsStore.formatDurationDetailed(derived.totalSeconds)
                val peakFmt = ReadingAnalyticsStore.formatDurationDetailed(peakBucket.activeSeconds)
                "Last $dayCount days reading activity: $totalFmt active reading across ${derived.activeDaysCount} active days. " +
                    "Peak day ${formatBucketDate(peakBucket.dateIso)} with $peakFmt."
            } else {
                "Last $dayCount days reading activity: no active reading time recorded."
            }
        }
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = HeroCardShape,
        color = cardColor,
        border = BorderStroke(1.dp, fluent.border)
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            val stackHeader = localDensity.fontScale > LARGE_FONT_SCALE_THRESHOLD ||
                maxWidth.value < COMPACT_HEADER_WIDTH_DP

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (stackHeader) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "14-Day Activity",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = fluent.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        FluentSegmentedTabPill(
                            segments = ChartModeSegments,
                            selectedIndex = if (showPages) 1 else 0,
                            onSelectIndex = { idx -> onModeChange(idx == 1) },
                            modifier = Modifier.fillMaxWidth(),
                            scrollable = false,
                            compact = true
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "14-Day Activity",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = fluent.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        FluentSegmentedTabPill(
                            segments = ChartModeSegments,
                            selectedIndex = if (showPages) 1 else 0,
                            onSelectIndex = { idx -> onModeChange(idx == 1) },
                            modifier = Modifier.width(136.dp),
                            scrollable = false,
                            compact = true
                        )
                    }
                }

                if (buckets.isNotEmpty()) {
                    val displayBucket = buckets[lastSelectedDayIndex.coerceIn(0, buckets.lastIndex)]
                    ActivityRollingDetailStrip(
                        isDaySelected = safeSelected >= 0,
                        derived = derived,
                        focusedBucket = displayBucket,
                        showPages = showPages,
                        tickOffsetDpProvider = { tickOffsetDp.value },
                        chartSummaryDescription = chartSummary,
                        reduceMotion = reduceMotion,
                        onClearSelection = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelectedDayChange(-1)
                        }
                    )

                    InteractiveFourteenDayBarChart(
                        buckets = buckets,
                        showPages = showPages,
                        selectedDayIndex = safeSelected,
                        reduceMotion = reduceMotion,
                        hasPlayedIntro = hasPlayedIntro,
                        onIntroPlayed = onIntroPlayed,
                        onTapDay = { dayIdx ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelectedDayChange(if (safeSelected == dayIdx) -1 else dayIdx)
                        },
                        onScrubDay = { dayIdx ->
                            if (dayIdx != safeSelected) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelectedDayChange(dayIdx)
                            }
                        }
                    )

                    DirectionalContentTransition(
                        targetState = showPages,
                        orderSelector = { if (it) 1 else 0 },
                        modifier = Modifier.fillMaxWidth(),
                        slideDistance = 20.dp,
                        label = "activityDerivedMetricsRow"
                    ) { isPagesMode ->
                        ActivityDerivedMetricsStrip(
                            derived = derived,
                            showPages = isPagesMode,
                            todayIso = todayIso
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ActivityDerivedMetricsStrip(
    derived: ActivityDerivedMetrics,
    showPages: Boolean,
    todayIso: String,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current

    val chip1Label = "Avg / Active Day"
    val chip1Value = if (showPages) {
        if (derived.activeDaysCount > 0 && derived.avgPagesPerActiveDay > 0.0) {
            if (derived.avgPagesPerActiveDay < 1.0) {
                "${ReadingInsightsAggregator.formatOneDecimal(derived.avgPagesPerActiveDay)}p"
            } else {
                "${formatGroupedInt(derived.avgPagesPerActiveDay.roundToInt())}p"
            }
        } else {
            "—"
        }
    } else {
        if (derived.activeDaysCount > 0 && derived.avgSecondsPerActiveDay > 0L) {
            ReadingAnalyticsStore.formatDurationDetailed(derived.avgSecondsPerActiveDay)
        } else {
            "—"
        }
    }

    val chip2Label = "Peak Day"
    val chip2Value = if (showPages) {
        val peak = derived.peakPagesBucket
        if (peak != null && peak.pagesTurned > 0) {
            "${formatBucketShortDateOrToday(peak, todayIso)} · ${formatGroupedInt(peak.pagesTurned)}p"
        } else {
            "—"
        }
    } else {
        val peak = derived.peakTimeBucket
        if (peak != null && peak.activeSeconds > 0L) {
            "${formatBucketShortDateOrToday(peak, todayIso)} · ${ReadingAnalyticsStore.formatDurationShort(peak.activeSeconds)}"
        } else {
            "—"
        }
    }

    val chip3Label = if (showPages) "Reading Pace" else "Avg Session"
    val chip3Value = if (showPages) {
        if (derived.readingPacePagesPerMinute > 0.0) {
            "${ReadingInsightsAggregator.formatOneDecimal(derived.readingPacePagesPerMinute)} p/m"
        } else {
            "—"
        }
    } else {
        if (derived.avgSecondsPerSession > 0L) {
            ReadingAnalyticsStore.formatDurationDetailed(derived.avgSecondsPerSession)
        } else {
            "—"
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        DerivedMetricChip(
            label = chip1Label,
            value = chip1Value,
            fluent = fluent,
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
        )
        DerivedMetricChip(
            label = chip2Label,
            value = chip2Value,
            fluent = fluent,
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
        )
        DerivedMetricChip(
            label = chip3Label,
            value = chip3Value,
            fluent = fluent,
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
        )
    }
}

@Composable
private fun DerivedMetricChip(
    label: String,
    value: String,
    fluent: FluentColorTokens,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.semantics(mergeDescendants = true) {
            contentDescription = "$label: $value"
        },
        shape = DerivedChipShape,
        color = fluent.sunken,
        border = BorderStroke(1.dp, fluent.border.copy(alpha = 0.72f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 9.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 13.sp),
                color = fluent.textTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFeatureSettings = "tnum",
                    fontWeight = FontWeight.Bold
                ),
                color = fluent.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ActivityRollingDetailStrip(
    isDaySelected: Boolean,
    derived: ActivityDerivedMetrics,
    focusedBucket: DailyReadingBucket,
    showPages: Boolean,
    tickOffsetDpProvider: () -> Float,
    chartSummaryDescription: String,
    reduceMotion: Boolean,
    onClearSelection: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val density = LocalDensity.current
    val rollOffsetPx = with(density) { CALLOUT_ROLL_OFFSET_DP.dp.toPx() }
    val densityScale = density.density
    val maxTextLines = if (density.fontScale > LARGE_FONT_SCALE_THRESHOLD) 3 else 2

    val summaryTranslateYState = animateFloatAsState(
        targetValue = if (isDaySelected) -rollOffsetPx else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = CALLOUT_ROLL_DURATION_MS,
            easing = LucianMotionTokens.Overshoot15,
            reduceMotion = reduceMotion
        ),
        label = "activitySummaryRollY"
    )
    val summaryAlphaState = animateFloatAsState(
        targetValue = if (isDaySelected) 0f else 1f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = CALLOUT_FADE_DURATION_MS,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "activitySummaryAlpha"
    )
    val detailTranslateYState = animateFloatAsState(
        targetValue = if (isDaySelected) 0f else rollOffsetPx,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = CALLOUT_ROLL_DURATION_MS,
            easing = LucianMotionTokens.Overshoot15,
            reduceMotion = reduceMotion
        ),
        label = "activityDetailRollY"
    )
    val detailAlphaState = animateFloatAsState(
        targetValue = if (isDaySelected) 1f else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = CALLOUT_FADE_DURATION_MS,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "activityDetailAlpha"
    )

    val activeDaysWord = if (derived.activeDaysCount == 1) "active day" else "active days"
    val summaryAnnotated = buildAnnotatedString {
        withStyle(SpanStyle(color = fluent.textSecondary, fontWeight = FontWeight.Medium)) {
            append("Last 14 days · ")
        }
        if (showPages) {
            val pagesWord = if (derived.totalPages == 1) "page" else "pages"
            withStyle(SpanStyle(color = fluent.textPrimary, fontWeight = FontWeight.Bold)) {
                append("${formatGroupedInt(derived.totalPages)} $pagesWord")
            }
            withStyle(SpanStyle(color = fluent.textSecondary)) {
                append(" · ${derived.activeDaysCount} $activeDaysWord")
            }
            derived.deltaVsPriorPagesPct?.let { pct ->
                withStyle(
                    SpanStyle(
                        color = if (pct >= 0) fluent.success else fluent.textTertiary,
                        fontWeight = FontWeight.SemiBold
                    )
                ) {
                    append(" · ${ReadingInsightsAggregator.formatPercentDelta(pct)} vs prior 14d")
                }
            }
        } else {
            withStyle(SpanStyle(color = fluent.textPrimary, fontWeight = FontWeight.Bold)) {
                append("${ReadingAnalyticsStore.formatDurationDetailed(derived.totalSeconds)} active")
            }
            withStyle(SpanStyle(color = fluent.textSecondary)) {
                append(" · ${derived.activeDaysCount} $activeDaysWord")
            }
            derived.deltaVsPriorTimePct?.let { pct ->
                withStyle(
                    SpanStyle(
                        color = if (pct >= 0) fluent.success else fluent.textTertiary,
                        fontWeight = FontWeight.SemiBold
                    )
                ) {
                    append(" · ${ReadingInsightsAggregator.formatPercentDelta(pct)} vs prior 14d")
                }
            }
        }
    }

    val focusedDate = formatBucketDate(focusedBucket.dateIso)
    val hasActivity = focusedBucket.activeSeconds > 0L ||
        focusedBucket.pagesTurned > 0 ||
        focusedBucket.sessionsCount > 0
    val detailAnnotated = buildAnnotatedString {
        withStyle(SpanStyle(color = fluent.accent, fontWeight = FontWeight.Bold)) {
            append(focusedDate)
        }
        if (!hasActivity) {
            withStyle(SpanStyle(color = fluent.textSecondary, fontWeight = FontWeight.Medium)) {
                append(" · No reading activity")
            }
        } else if (showPages) {
            val dayPagesStr = if (focusedBucket.pagesTurned == 1) {
                "1 page"
            } else {
                "${formatGroupedInt(focusedBucket.pagesTurned)} pages"
            }
            val pPerSession = if (focusedBucket.sessionsCount > 0 && focusedBucket.pagesTurned > 0) {
                "${ReadingInsightsAggregator.formatOneDecimal(focusedBucket.pagesTurned.toDouble() / focusedBucket.sessionsCount)} p/session"
            } else {
                "— p/session"
            }
            val pPerMin = if (focusedBucket.activeSeconds > 0L && focusedBucket.pagesTurned > 0) {
                "${ReadingInsightsAggregator.formatOneDecimal((focusedBucket.pagesTurned.toDouble() * 60.0) / focusedBucket.activeSeconds)} p/m"
            } else {
                "— p/m"
            }
            val vsAvgPct = ReadingInsightsAggregator.computePercentVsAverage(
                value = focusedBucket.pagesTurned.toDouble(),
                average = derived.avgPagesPerActiveDay
            )
            withStyle(SpanStyle(color = fluent.textSecondary)) { append(" · ") }
            withStyle(SpanStyle(color = fluent.textPrimary, fontWeight = FontWeight.Bold)) {
                append(dayPagesStr)
            }
            withStyle(SpanStyle(color = fluent.textSecondary)) {
                append(" · $pPerSession · $pPerMin")
            }
            if (vsAvgPct != null) {
                withStyle(SpanStyle(color = fluent.textTertiary, fontWeight = FontWeight.SemiBold)) {
                    append(" · ${ReadingInsightsAggregator.formatPercentDelta(vsAvgPct)} vs avg")
                }
            }
        } else {
            val durStr = ReadingAnalyticsStore.formatDurationDetailed(focusedBucket.activeSeconds)
            val daySessionsStr = if (focusedBucket.sessionsCount == 1) {
                "1 session"
            } else {
                "${focusedBucket.sessionsCount} sessions"
            }
            val avgSessStr = if (focusedBucket.sessionsCount > 0 && focusedBucket.activeSeconds > 0L) {
                val avgSec = (focusedBucket.activeSeconds.toDouble() / focusedBucket.sessionsCount).roundToLong()
                "avg ${ReadingAnalyticsStore.formatDurationDetailed(avgSec)}/session"
            } else {
                "avg —/session"
            }
            val vsAvgPct = ReadingInsightsAggregator.computePercentVsAverage(
                value = focusedBucket.activeSeconds.toDouble(),
                average = derived.avgSecondsPerActiveDay.toDouble()
            )
            withStyle(SpanStyle(color = fluent.textSecondary)) { append(" · ") }
            withStyle(SpanStyle(color = fluent.textPrimary, fontWeight = FontWeight.Bold)) {
                append(durStr)
            }
            withStyle(SpanStyle(color = fluent.textSecondary)) {
                append(" · $daySessionsStr · $avgSessStr")
            }
            if (vsAvgPct != null) {
                withStyle(SpanStyle(color = fluent.textTertiary, fontWeight = FontWeight.SemiBold)) {
                    append(" · ${ReadingInsightsAggregator.formatPercentDelta(vsAvgPct)} vs avg")
                }
            }
        }
    }

    val pillBgColor = fluent.accentContainer.copy(alpha = if (fluent.isDark) 0.50f else 0.72f)
    val pillBorderColor = fluent.accent.copy(alpha = if (fluent.isDark) 0.45f else 0.36f)
    val clearInteraction = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clipToBounds(),
        contentAlignment = Alignment.CenterStart
    ) {
        val summaryModifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                translationY = summaryTranslateYState.value
                alpha = LucianMotionTokens.clampUnit(summaryAlphaState.value)
            }
            .let { base ->
                if (isDaySelected) {
                    base.clearAndSetSemantics {}
                } else {
                    base.semantics(mergeDescendants = true) {
                        contentDescription = chartSummaryDescription
                    }
                }
            }

        Surface(
            modifier = summaryModifier,
            shape = CalloutStripShape,
            color = fluent.sunken,
            border = BorderStroke(1.dp, fluent.border.copy(alpha = 0.75f))
        ) {
            Text(
                text = summaryAnnotated,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFeatureSettings = "tnum",
                    lineHeight = 16.sp
                ),
                maxLines = maxTextLines,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 11.dp, vertical = 9.dp)
            )
        }

        val focusedModifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                translationY = detailTranslateYState.value + tickOffsetDpProvider() * densityScale
                alpha = LucianMotionTokens.clampUnit(detailAlphaState.value)
            }
            .let { base ->
                if (isDaySelected) {
                    base.clickable(
                        interactionSource = clearInteraction,
                        indication = null,
                        role = Role.Button,
                        onClickLabel = "Clear selected day",
                        onClick = onClearSelection
                    )
                } else {
                    base.clearAndSetSemantics {}
                }
            }

        Surface(
            modifier = focusedModifier,
            shape = CalloutStripShape,
            color = pillBgColor,
            border = BorderStroke(1.dp, pillBorderColor)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 11.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(fluent.accent)
                )
                Text(
                    text = detailAnnotated,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFeatureSettings = "tnum",
                        lineHeight = 16.sp
                    ),
                    maxLines = maxTextLines,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(fluent.accent.copy(alpha = if (fluent.isDark) 0.22f else 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = if (isDaySelected) "Clear selected day" else null,
                        tint = fluent.accent,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun InteractiveFourteenDayBarChart(
    buckets: List<DailyReadingBucket>,
    showPages: Boolean,
    selectedDayIndex: Int,
    reduceMotion: Boolean,
    hasPlayedIntro: Boolean,
    onIntroPlayed: () -> Unit,
    onTapDay: (Int) -> Unit,
    onScrubDay: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val count = buckets.size
    if (count == 0) return

    val (maxAxisLabel, midAxisLabel, zeroAxisLabel, targetFractions) = remember(buckets, showPages) {
        val raw = FloatArray(count) { i ->
            val b = buckets[i]
            if (showPages) b.pagesTurned.toFloat() else b.activeSeconds.toFloat()
        }
        val peakVal = raw.maxOrNull() ?: 0f
        val safePeak = peakVal.coerceAtLeast(1f)
        val fractions = List(count) { i ->
            val v = raw[i]
            if (v <= 0f) 0f else (v / safePeak).coerceIn(0.08f, 1f)
        }
        if (showPages) {
            val peakInt = peakVal.roundToInt()
            val midInt = (peakInt / 2).coerceAtLeast(if (peakInt > 0) 1 else 0)
            AxisScaleQuad(
                maxLabel = ReadingAnalyticsStore.formatAxisPages(peakInt),
                midLabel = ReadingAnalyticsStore.formatAxisPages(midInt),
                zeroLabel = "0p",
                fractions = fractions
            )
        } else {
            val peakSec = peakVal.roundToLong()
            val midSec = (peakSec / 2L).coerceAtLeast(if (peakSec > 0L) 1L else 0L)
            AxisScaleQuad(
                maxLabel = ReadingAnalyticsStore.formatAxisTime(peakSec),
                midLabel = ReadingAnalyticsStore.formatAxisTime(midSec),
                zeroLabel = "0m",
                fractions = fractions
            )
        }
    }

    val skipEntrance = reduceMotion || hasPlayedIntro
    val entranceProgress = remember(count) {
        List(count) { Animatable(if (skipEntrance) 1f else 0f) }
    }
    var entranceStarted by remember(count) { mutableStateOf(skipEntrance) }

    LaunchedEffect(count, reduceMotion) {
        if (reduceMotion) {
            entranceStarted = true
            onIntroPlayed()
            entranceProgress.forEach { it.snapTo(1f) }
        } else if (!entranceStarted) {
            entranceStarted = true
            onIntroPlayed()
            entranceProgress.forEachIndexed { idx, anim ->
                launch {
                    anim.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(
                            durationMillis = BAR_ENTRANCE_DURATION_MS,
                            delayMillis = BAR_ENTRANCE_BASE_DELAY_MS + idx * BAR_ENTRANCE_STAGGER_MS,
                            easing = LucianMotionTokens.BarGrowEase
                        )
                    )
                }
            }
        }
    }

    val barMorphFractions = remember(count) {
        List(count) { idx -> Animatable(targetFractions.getOrElse(idx) { 0f }) }
    }
    var hasInitializedMorph by remember(count) { mutableStateOf(false) }

    LaunchedEffect(targetFractions, reduceMotion) {
        if (!hasInitializedMorph || reduceMotion) {
            hasInitializedMorph = true
            barMorphFractions.forEachIndexed { idx, anim ->
                anim.snapTo(targetFractions.getOrElse(idx) { 0f })
            }
        } else {
            barMorphFractions.forEachIndexed { idx, anim ->
                val target = targetFractions.getOrElse(idx) { 0f }
                launch {
                    anim.animateTo(
                        targetValue = target,
                        animationSpec = tween(
                            durationMillis = BAR_MORPH_DURATION_MS,
                            easing = LucianMotionTokens.Spring
                        )
                    )
                }
            }
        }
    }

    val hasSelection = selectedDayIndex in 0 until count
    val barAlphaStates = List(count) { idx ->
        key(idx) {
            animateFloatAsState(
                targetValue = if (!hasSelection || selectedDayIndex == idx) 1f else BAR_UNSELECTED_DIM_ALPHA,
                animationSpec = LucianMotionTokens.tweenOrInstant(
                    durationMillis = BAR_DIM_DURATION_MS,
                    easing = LucianMotionTokens.Ease,
                    reduceMotion = reduceMotion
                ),
                label = "dayBarAlpha_$idx"
            )
        }
    }
    val barScaleXStates = List(count) { idx ->
        key(idx) {
            animateFloatAsState(
                targetValue = if (selectedDayIndex == idx) BAR_FOCUSED_SCALE_X else 1f,
                animationSpec = LucianMotionTokens.tweenOrInstant(
                    durationMillis = BAR_SCALE_DURATION_MS,
                    easing = LucianMotionTokens.Overshoot15,
                    reduceMotion = reduceMotion
                ),
                label = "dayBarScaleX_$idx"
            )
        }
    }
    val barFocusGlowStates = List(count) { idx ->
        key(idx) {
            animateFloatAsState(
                targetValue = if (selectedDayIndex == idx) 1f else 0f,
                animationSpec = LucianMotionTokens.tweenOrInstant(
                    durationMillis = BAR_DIM_DURATION_MS,
                    easing = LucianMotionTokens.Ease,
                    reduceMotion = reduceMotion
                ),
                label = "dayBarFocusGlow_$idx"
            )
        }
    }

    val latestOnTapDay by rememberUpdatedState(onTapDay)
    val latestOnScrubDay by rememberUpdatedState(onScrubDay)
    val selectedDayIndexState = rememberUpdatedState(selectedDayIndex)
    val barPath = remember { Path() }
    val dashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(152.dp),
            verticalAlignment = Alignment.Top
        ) {
            Column(
                modifier = Modifier
                    .width(38.dp)
                    .fillMaxHeight()
                    .padding(top = 8.dp, bottom = 0.dp, end = 6.dp)
                    .clearAndSetSemantics {},
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End
            ) {
                Text(
                    text = maxAxisLabel,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    color = fluent.textTertiary,
                    maxLines = 1,
                    softWrap = false
                )
                Text(
                    text = midAxisLabel,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    color = fluent.textTertiary,
                    maxLines = 1,
                    softWrap = false
                )
                Text(
                    text = zeroAxisLabel,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    color = fluent.textTertiary,
                    maxLines = 1,
                    softWrap = false
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .pointerInput(count, isRtl) {
                        detectTapGestures(
                            onTap = { tapOffset ->
                                val idx = resolveDayIndexFromX(
                                    rawX = tapOffset.x,
                                    widthPx = size.width.toFloat(),
                                    count = count,
                                    isRtl = isRtl
                                )
                                latestOnTapDay(idx)
                            }
                        )
                    }
                    .pointerInput(count, isRtl) {
                        var lastScrubbedIdx = -1
                        detectHorizontalDragGestures(
                            onDragStart = { startOffset ->
                                val idx = resolveDayIndexFromX(
                                    rawX = startOffset.x,
                                    widthPx = size.width.toFloat(),
                                    count = count,
                                    isRtl = isRtl
                                )
                                lastScrubbedIdx = idx
                                latestOnScrubDay(idx)
                            },
                            onDragEnd = { lastScrubbedIdx = -1 },
                            onDragCancel = { lastScrubbedIdx = -1 },
                            onHorizontalDrag = { change, _ ->
                                change.consume()
                                val idx = resolveDayIndexFromX(
                                    rawX = change.position.x,
                                    widthPx = size.width.toFloat(),
                                    count = count,
                                    isRtl = isRtl
                                )
                                if (idx != lastScrubbedIdx) {
                                    lastScrubbedIdx = idx
                                    latestOnScrubDay(idx)
                                }
                            }
                        )
                    }
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clearAndSetSemantics {}
                        .drawWithCache {
                            val topHeadroomPx = 14.dp.toPx()
                            val bottomBaselinePx = 2.dp.toPx()
                            val chartBottom = size.height - bottomBaselinePx
                            val maxBarHeight = (chartBottom - topHeadroomPx).coerceAtLeast(16f)
                            val slotWidth = size.width / count.toFloat()
                            val gapPx = 4.dp.toPx()
                            val baseBarWidth = (slotWidth - gapPx).coerceAtLeast(4.5.dp.toPx())
                            val maxDrawWidth = (slotWidth - 1.5.dp.toPx()).coerceAtLeast(4f)
                            val guideStrokePx = 1.dp.toPx()
                            val focusHairlineStrokePx = 1.25.dp.toPx()
                            val focusDotY = 4.dp.toPx()
                            val focusDotRadius = 2.8.dp.toPx()
                            val bottomCornerPx = 2.dp.toPx()
                            val maxTopCornerPx = 6.dp.toPx()
                            val haloPad = 2.dp.toPx()
                            val capHeight = 3.5.dp.toPx()
                            val capRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                            val maxAllowedBarH = (chartBottom - 2.dp.toPx()).coerceAtLeast(0f)

                            val gridColor = fluent.border.copy(alpha = if (fluent.isDark) 0.50f else 0.65f)
                            val midGridColor = gridColor.copy(alpha = LucianMotionTokens.clampUnit(gridColor.alpha * 0.72f))
                            val baselineColor = fluent.border
                            val sunkenColor = fluent.sunken
                            val accentColor = fluent.accent
                            val trackBaseAlpha = if (fluent.isDark) 0.52f else 0.70f

                            val focusedBarBrush = Brush.verticalGradient(
                                colors = listOf(
                                    fluent.accent,
                                    fluent.accentSecondary.copy(alpha = 0.88f)
                                ),
                                startY = topHeadroomPx,
                                endY = chartBottom
                            )
                            val todayBarBrush = Brush.verticalGradient(
                                colors = listOf(
                                    fluent.accent.copy(alpha = 0.96f),
                                    fluent.accentSecondary.copy(alpha = 0.76f)
                                ),
                                startY = topHeadroomPx,
                                endY = chartBottom
                            )
                            val regularBarBrush = Brush.verticalGradient(
                                colors = listOf(
                                    fluent.accent.copy(alpha = 0.84f),
                                    fluent.accent.copy(alpha = 0.46f)
                                ),
                                startY = topHeadroomPx,
                                endY = chartBottom
                            )

                            onDrawBehind {
                                drawLine(
                                    color = gridColor,
                                    start = Offset(0f, topHeadroomPx),
                                    end = Offset(size.width, topHeadroomPx),
                                    strokeWidth = guideStrokePx,
                                    pathEffect = dashEffect
                                )
                                drawLine(
                                    color = midGridColor,
                                    start = Offset(0f, topHeadroomPx + maxBarHeight * 0.5f),
                                    end = Offset(size.width, topHeadroomPx + maxBarHeight * 0.5f),
                                    strokeWidth = guideStrokePx,
                                    pathEffect = dashEffect
                                )
                                drawLine(
                                    color = baselineColor,
                                    start = Offset(0f, chartBottom),
                                    end = Offset(size.width, chartBottom),
                                    strokeWidth = guideStrokePx
                                )

                                val activeSelectedDay = selectedDayIndexState.value
                                for (i in 0 until count) {
                                    val visualCol = if (isRtl) (count - 1 - i) else i
                                    val centerX = visualCol * slotWidth + slotWidth * 0.5f
                                    val alphaFactor = LucianMotionTokens.clampUnit(barAlphaStates[i].value)
                                    val scaleXFactor = barScaleXStates[i].value.coerceIn(0.92f, 1.24f)
                                    val focusGlow = LucianMotionTokens.clampUnit(barFocusGlowStates[i].value)
                                    val drawWidth = (baseBarWidth * scaleXFactor).coerceAtMost(maxDrawWidth)
                                    val left = centerX - drawWidth * 0.5f
                                    val right = centerX + drawWidth * 0.5f
                                    val topRadius = min(drawWidth * 0.46f, maxTopCornerPx)

                                    val trackAlpha = LucianMotionTokens.clampUnit(
                                        trackBaseAlpha * if (activeSelectedDay == i) 1f else alphaFactor
                                    )
                                    barPath.reset()
                                    barPath.addRoundRect(
                                        RoundRect(
                                            left = left,
                                            top = topHeadroomPx,
                                            right = right,
                                            bottom = chartBottom,
                                            topLeftCornerRadius = CornerRadius(topRadius, topRadius),
                                            topRightCornerRadius = CornerRadius(topRadius, topRadius),
                                            bottomRightCornerRadius = CornerRadius(bottomCornerPx, bottomCornerPx),
                                            bottomLeftCornerRadius = CornerRadius(bottomCornerPx, bottomCornerPx)
                                        )
                                    )
                                    drawPath(
                                        path = barPath,
                                        color = sunkenColor.copy(alpha = trackAlpha)
                                    )

                                    if (focusGlow > 0.01f) {
                                        val hairlineAlpha = LucianMotionTokens.clampUnit(0.42f * focusGlow)
                                        drawLine(
                                            color = accentColor.copy(alpha = hairlineAlpha),
                                            start = Offset(centerX, focusDotY),
                                            end = Offset(centerX, chartBottom),
                                            strokeWidth = focusHairlineStrokePx,
                                            cap = StrokeCap.Round,
                                            pathEffect = dashEffect
                                        )
                                        drawCircle(
                                            color = accentColor.copy(alpha = LucianMotionTokens.clampUnit(0.95f * focusGlow)),
                                            radius = focusDotRadius,
                                            center = Offset(centerX, focusDotY)
                                        )
                                    }

                                    val entranceFactor = LucianMotionTokens.clampUnit(entranceProgress[i].value)
                                    val effectiveFrac = (barMorphFractions[i].value * entranceFactor).coerceAtLeast(0f)
                                    val barH = (maxBarHeight * effectiveFrac).coerceIn(0f, maxAllowedBarH)

                                    if (barH >= 1f) {
                                        val barTop = chartBottom - barH
                                        val effectiveTopRadius = min(topRadius, barH * 0.5f)
                                        val effectiveBottomRadius = min(bottomCornerPx, barH * 0.35f)
                                        val isToday = i == count - 1
                                        val isFocused = activeSelectedDay == i

                                        if (focusGlow > 0.01f) {
                                            barPath.reset()
                                            barPath.addRoundRect(
                                                RoundRect(
                                                    left = (left - haloPad).coerceAtLeast(0f),
                                                    top = (barTop - haloPad).coerceAtLeast(0f),
                                                    right = (right + haloPad).coerceAtMost(size.width),
                                                    bottom = chartBottom,
                                                    topLeftCornerRadius = CornerRadius(effectiveTopRadius + haloPad, effectiveTopRadius + haloPad),
                                                    topRightCornerRadius = CornerRadius(effectiveTopRadius + haloPad, effectiveTopRadius + haloPad),
                                                    bottomRightCornerRadius = CornerRadius(effectiveBottomRadius, effectiveBottomRadius),
                                                    bottomLeftCornerRadius = CornerRadius(effectiveBottomRadius, effectiveBottomRadius)
                                                )
                                            )
                                            drawPath(
                                                path = barPath,
                                                color = accentColor.copy(alpha = LucianMotionTokens.clampUnit(0.20f * focusGlow))
                                            )
                                        }

                                        val barBrush = when {
                                            isFocused -> focusedBarBrush
                                            isToday -> todayBarBrush
                                            else -> regularBarBrush
                                        }

                                        barPath.reset()
                                        barPath.addRoundRect(
                                            RoundRect(
                                                left = left,
                                                top = barTop,
                                                right = right,
                                                bottom = chartBottom,
                                                topLeftCornerRadius = CornerRadius(effectiveTopRadius, effectiveTopRadius),
                                                topRightCornerRadius = CornerRadius(effectiveTopRadius, effectiveTopRadius),
                                                bottomRightCornerRadius = CornerRadius(effectiveBottomRadius, effectiveBottomRadius),
                                                bottomLeftCornerRadius = CornerRadius(effectiveBottomRadius, effectiveBottomRadius)
                                            )
                                        )
                                        drawPath(
                                            path = barPath,
                                            brush = barBrush,
                                            alpha = if (isFocused) 1f else alphaFactor
                                        )
                                    } else if (focusGlow > 0.01f) {
                                        val capTop = chartBottom - capHeight
                                        barPath.reset()
                                        barPath.addRoundRect(
                                            RoundRect(
                                                left = left,
                                                top = capTop,
                                                right = right,
                                                bottom = chartBottom,
                                                topLeftCornerRadius = capRadius,
                                                topRightCornerRadius = capRadius,
                                                bottomRightCornerRadius = capRadius,
                                                bottomLeftCornerRadius = capRadius
                                            )
                                        )
                                        drawPath(
                                            path = barPath,
                                            color = accentColor.copy(alpha = LucianMotionTokens.clampUnit(0.70f * focusGlow))
                                        )
                                    }
                                }
                            }
                        }
                )

                Row(modifier = Modifier.fillMaxSize()) {
                    buckets.forEachIndexed { idx, bucket ->
                        val isDaySelected = selectedDayIndex == idx
                        val spoken = formatBucketSpokenSummary(
                            bucket = bucket,
                            isToday = idx == buckets.lastIndex
                        )
                        val actionLabel = if (isDaySelected) {
                            "Clear selection"
                        } else {
                            "Inspect ${formatBucketDate(bucket.dateIso)}"
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .semantics {
                                    contentDescription = spoken
                                    selected = isDaySelected
                                    role = Role.Button
                                    onClick(label = actionLabel) {
                                        latestOnTapDay(idx)
                                        true
                                    }
                                }
                        )
                    }
                }
            }
        }

        ActivityDateTicksRow(
            buckets = buckets,
            selectedDayIndex = selectedDayIndex,
            fluent = fluent,
            modifier = Modifier.padding(start = 38.dp)
        )
    }
}

private data class AxisScaleQuad(
    val maxLabel: String,
    val midLabel: String,
    val zeroLabel: String,
    val fractions: List<Float>
)

@Composable
private fun ActivityDateTicksRow(
    buckets: List<DailyReadingBucket>,
    selectedDayIndex: Int,
    fluent: FluentColorTokens,
    modifier: Modifier = Modifier
) {
    val count = buckets.size
    if (count == 0) return

    val visibleIndices = remember(count, selectedDayIndex) {
        val anchors = buildList {
            var idx = 0
            while (idx < count - 2) {
                add(idx)
                idx += 3
            }
            add(count - 1)
        }
        if (selectedDayIndex !in 0 until count) {
            anchors
        } else {
            val filtered = anchors.filter { anchor ->
                anchor == selectedDayIndex || abs(anchor - selectedDayIndex) > 2
            }
            (filtered + selectedDayIndex).distinct().sorted()
        }
    }

    Layout(
        modifier = modifier
            .fillMaxWidth()
            .clearAndSetSemantics {},
        content = {
            visibleIndices.forEach { idx ->
                val isSelected = idx == selectedDayIndex
                val isToday = idx == count - 1
                val tickLabel = if (isToday) "Today" else buckets[idx].shortLabel
                val tickColor = when {
                    isSelected -> fluent.accent
                    selectedDayIndex >= 0 -> fluent.textTertiary.copy(alpha = 0.48f)
                    isToday -> fluent.accent
                    else -> fluent.textTertiary
                }
                Text(
                    text = tickLabel,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFeatureSettings = "tnum",
                        fontWeight = if (isSelected || isToday) FontWeight.Bold else FontWeight.Medium
                    ),
                    color = tickColor,
                    softWrap = false,
                    maxLines = 1
                )
            }
        }
    ) { measurables, constraints ->
        val childConstraints = constraints.copy(minWidth = 0, minHeight = 0)
        val placeables = measurables.map { it.measure(childConstraints) }
        val totalWidth = constraints.maxWidth
        val totalHeight = placeables.maxOfOrNull { it.height } ?: 0
        val slotWidth = totalWidth.toFloat() / count.toFloat()
        val minGapPx = 4.dp.roundToPx()

        layout(totalWidth, totalHeight) {
            val positioned = visibleIndices.indices.map { i ->
                val dayIdx = visibleIndices[i]
                val placeable = placeables[i]
                val center = (dayIdx + 0.5f) * slotWidth
                val maxX = (totalWidth - placeable.width).coerceAtLeast(0)
                val x = (center - placeable.width * 0.5f).roundToInt().coerceIn(0, maxX)
                Triple(dayIdx, x, placeable)
            }

            val selectedEntry = positioned.firstOrNull { it.first == selectedDayIndex }
            val selectedRange = selectedEntry?.let { (_, sx, sp) ->
                (sx - minGapPx)..(sx + sp.width + minGapPx)
            }

            var lastPlacedRight = Int.MIN_VALUE
            positioned.forEach { (dayIdx, x, placeable) ->
                val isSelected = dayIdx == selectedDayIndex
                if (!isSelected && selectedRange != null) {
                    val right = x + placeable.width
                    if (x <= selectedRange.last && right >= selectedRange.first) {
                        return@forEach
                    }
                }
                if (isSelected || x >= lastPlacedRight + minGapPx) {
                    val y = ((totalHeight - placeable.height) / 2).coerceAtLeast(0)
                    placeable.placeRelative(x = x, y = y)
                    lastPlacedRight = maxOf(lastPlacedRight, x + placeable.width)
                }
            }
        }
    }
}

@Composable
private fun BreakdownSectionHeader(
    selectedScopeIndex: Int,
    selectedTabIndex: Int,
    entryCount: Int,
    scope: TopBreakdownScope,
    scopeGalleryCount: Int,
    onSelectScope: (Int) -> Unit,
    onSelectTab: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val cardColor = if (fluent.isDark) fluent.surfaceElevated else fluent.surface
    val coverageSubtitle = when (scope) {
        TopBreakdownScope.ALL -> "Based on ${formatGroupedInt(scopeGalleryCount)} unique galleries · Tap to browse · Hold to copy"
        TopBreakdownScope.ONLINE -> "Based on ${formatGroupedInt(scopeGalleryCount)} tracked online galleries · Tap to browse"
        TopBreakdownScope.OFFLINE -> "Based on ${formatGroupedInt(scopeGalleryCount)} downloaded galleries · Tap to browse"
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = HeroCardShape,
        color = cardColor,
        border = BorderStroke(1.dp, fluent.border)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "Top Breakdown",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = fluent.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = coverageSubtitle,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = fluent.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (entryCount > 0) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .clip(ProgressTrackShape)
                            .background(fluent.sunken)
                            .border(1.dp, fluent.border, ProgressTrackShape)
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Top $entryCount",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFeatureSettings = "tnum",
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = fluent.textSecondary,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }

            FluentSegmentedTabPill(
                segments = ScopeFilterSegments,
                selectedIndex = selectedScopeIndex,
                onSelectIndex = onSelectScope,
                modifier = Modifier.fillMaxWidth(),
                scrollable = false,
                compact = true
            )

            FluentSegmentedTabPill(
                segments = BreakdownTabSegments,
                selectedIndex = selectedTabIndex,
                onSelectIndex = onSelectTab,
                modifier = Modifier.fillMaxWidth(),
                scrollable = true,
                compact = true
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BreakdownRankedRow(
    rank: Int,
    tabKey: String,
    entry: EntityHistogramEntry,
    maxCount: Int,
    reduceMotion: Boolean,
    hasPlayedIntro: Boolean,
    onIntroPlayed: () -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val interactionSource = remember { MutableInteractionSource() }
    val targetFraction = (entry.count.toFloat() / maxCount.coerceAtLeast(1).toFloat()).coerceIn(0.05f, 1f)
    val skipIntro = reduceMotion || hasPlayedIntro
    val barProgress = remember(tabKey, entry.name) {
        Animatable(if (skipIntro) 1f else 0f)
    }
    var introStarted by remember(tabKey, entry.name) { mutableStateOf(skipIntro) }

    LaunchedEffect(tabKey, entry.name, reduceMotion) {
        if (reduceMotion) {
            introStarted = true
            if (!hasPlayedIntro) {
                onIntroPlayed()
            }
            barProgress.snapTo(1f)
        } else if (!introStarted) {
            introStarted = true
            onIntroPlayed()
            val staggerStep = (rank - 1).coerceIn(0, BREAKDOWN_BAR_MAX_STAGGER_INDEX)
            barProgress.snapTo(0f)
            barProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = BREAKDOWN_BAR_DURATION_MS,
                    delayMillis = BREAKDOWN_BAR_BASE_DELAY_MS + staggerStep * BREAKDOWN_BAR_STAGGER_MS,
                    easing = LucianMotionTokens.BarGrowEase
                )
            )
        }
    }

    val isTopThree = rank <= 3
    val badgeBg = when (rank) {
        1 -> fluent.accent
        2, 3 -> fluent.accentContainer.copy(alpha = if (fluent.isDark) 0.58f else 0.85f)
        else -> fluent.sunken
    }
    val badgeTextColor = when (rank) {
        1 -> fluent.onAccent
        2, 3 -> fluent.accent
        else -> fluent.textSecondary
    }
    val badgeBorderColor = when (rank) {
        2, 3 -> fluent.accent.copy(alpha = if (fluent.isDark) 0.42f else 0.30f)
        else -> Color.Transparent
    }
    val fillColors = remember(isTopThree, fluent, isRtl) {
        val raw = if (isTopThree) {
            listOf(fluent.accent, fluent.accentSecondary)
        } else {
            listOf(
                fluent.accent.copy(alpha = 0.78f),
                fluent.accent.copy(alpha = 0.54f)
            )
        }
        if (isRtl) raw.reversed() else raw
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .tactilePressScale(interactionSource, pressedScale = 0.985f)
            .clip(BreakdownRowShape)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClickLabel = "Browse ${entry.name}",
                onLongClickLabel = "Copy ${entry.name}",
                onClick = onClick,
                onLongClick = onLongClick
            )
            .semantics(mergeDescendants = true) {
                contentDescription = "Rank $rank, ${entry.name}, ${entry.count} galleries"
            },
        shape = BreakdownRowShape,
        color = fluent.surface,
        border = BorderStroke(1.dp, fluent.border)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 13.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Box(
                    modifier = Modifier
                        .widthIn(min = 34.dp)
                        .heightIn(min = 24.dp)
                        .clip(RankBadgeShape)
                        .background(badgeBg)
                        .border(1.dp, badgeBorderColor, RankBadgeShape)
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "#$rank",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFeatureSettings = "tnum",
                            fontWeight = if (isTopThree) FontWeight.Bold else FontWeight.SemiBold
                        ),
                        color = badgeTextColor,
                        maxLines = 1,
                        softWrap = false
                    )
                }

                Text(
                    text = entry.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = formatGroupedInt(entry.count),
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontFeatureSettings = "tnum",
                            fontWeight = FontWeight.Bold
                        ),
                        color = if (isTopThree) fluent.accent else fluent.textSecondary,
                        maxLines = 1,
                        softWrap = false
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = null,
                        tint = fluent.textTertiary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clearAndSetSemantics {}
                    .drawWithCache {
                        val radius = size.height * 0.5f
                        val corner = CornerRadius(radius, radius)
                        val trackColor = fluent.sunken
                        val fillBrush = Brush.horizontalGradient(
                            colors = fillColors,
                            startX = 0f,
                            endX = size.width.coerceAtLeast(1f)
                        )
                        onDrawBehind {
                            drawRoundRect(
                                color = trackColor,
                                topLeft = Offset.Zero,
                                size = size,
                                cornerRadius = corner
                            )
                            val frac = LucianMotionTokens.clampUnit(targetFraction * barProgress.value)
                            val fillW = (size.width * frac).coerceAtLeast(0f)
                            if (fillW >= 1f) {
                                val left = if (isRtl) size.width - fillW else 0f
                                drawRoundRect(
                                    brush = fillBrush,
                                    topLeft = Offset(left, 0f),
                                    size = Size(fillW, size.height),
                                    cornerRadius = corner
                                )
                            }
                        }
                    }
            )
        }
    }
}

@Composable
private fun BreakdownEmptyCard(
    message: String,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = BreakdownRowShape,
        color = fluent.surface,
        border = BorderStroke(1.dp, fluent.border)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(IconBadgeShape)
                    .background(fluent.sunken),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoStories,
                    contentDescription = null,
                    tint = fluent.textTertiary,
                    modifier = Modifier.size(18.dp)
                )
            }
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = fluent.textSecondary,
                modifier = Modifier.weight(1f)
            )
        }
    }
}
