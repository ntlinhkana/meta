package com.kana.meta.ui.screens.history

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.TimestampedGallerySummary
import com.kana.meta.core.policy.GalleryCodeJumpPolicy
import com.kana.meta.core.policy.HistoryPruningPolicy
import com.kana.meta.core.policy.ScrollTopCommand
import com.kana.meta.core.policy.ScrollTopDispatchMode
import com.kana.meta.core.policy.ScrollViewportTracker
import com.kana.meta.core.util.CivilDate
import com.kana.meta.core.util.FormattingUtils
import com.kana.meta.core.util.runSuspendCatching
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.tags.PascalGallerySearchIndex
import com.kana.meta.platform.PlatformBackHandler
import com.kana.meta.platform.PlatformTime
import com.kana.meta.resources.Res
import com.kana.meta.resources.ic_close
import com.kana.meta.resources.ic_delete
import com.kana.meta.resources.ic_search
import com.kana.meta.resources.ic_select_all
import com.kana.meta.ui.components.ConfirmActionSheet
import com.kana.meta.ui.components.DirectGalleryCodeBanner
import com.kana.meta.ui.components.FloatingMonetActionButton
import com.kana.meta.ui.components.FluentChip
import com.kana.meta.ui.components.FluentEmptyKind
import com.kana.meta.ui.components.FluentEmptyState
import com.kana.meta.ui.components.FluentGalleryCard
import com.kana.meta.ui.components.FluentGalleryGridShimmer
import com.kana.meta.ui.components.FluentGridFastScroller
import com.kana.meta.ui.components.FluentIconButton
import com.kana.meta.ui.components.FluentInlineSearchBar
import com.kana.meta.ui.components.FluentSheetDragHandle
import com.kana.meta.ui.components.FluentTopBar
import com.kana.meta.ui.components.FlyingArcTargetKind
import com.kana.meta.ui.components.GalleryContextMenuOverlay
import com.kana.meta.ui.components.GalleryContextMenuTarget
import com.kana.meta.ui.components.JumpToGalleryCodeDialog
import com.kana.meta.ui.components.LocalFlyingArcController
import com.kana.meta.ui.components.LocalLucianUndoController
import com.kana.meta.ui.components.LucianActiveFilterChip
import com.kana.meta.ui.components.LucianArcFeedbackOverlay
import com.kana.meta.ui.components.LucianEmptySearchRecovery
import com.kana.meta.ui.components.LucianFlyingArcController
import com.kana.meta.ui.components.LucianHistoryDatePickerSheet
import com.kana.meta.ui.components.LucianUndoPillHost
import com.kana.meta.ui.components.QuickSearchFabMenuOverlay
import com.kana.meta.ui.components.animateTopChromeFade
import com.kana.meta.ui.components.chromeTapToDismissIfActive
import com.kana.meta.ui.components.epochMillisToLocalDayKey
import com.kana.meta.ui.components.formatHistoryPickerChipLabel
import com.kana.meta.ui.components.inlineSearchContentDismiss
import com.kana.meta.ui.components.lucianStaggeredFloatIn
import com.kana.meta.ui.components.lucianUndoableItemMotion
import com.kana.meta.ui.components.readSafeClipboardGalleryCode
import com.kana.meta.ui.components.recordAndSoftenContentBackdrop
import com.kana.meta.ui.components.rememberContentBackdropState
import com.kana.meta.ui.components.rememberDeterministicGridState
import com.kana.meta.ui.components.rememberIsLandscape
import com.kana.meta.ui.components.rememberLucianUndoController
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class HistoryViewMode {
    READING,
    RANDOM
}

private enum class HistoryDateFilter(val label: String) {
    ALL("All"),
    TODAY("Today"),
    SEVEN_DAYS("7 Days"),
    THIRTY_DAYS("30 Days"),
    OLDER("Older")
}

private data class HistoryDateSection(
    val key: String,
    val title: String,
    val items: List<GallerySummary>
)

private const val MIN_PLAUSIBLE_HISTORY_MS: Long = 946_684_800_000L

private fun matchesHistoryDateFilter(
    rawTimestampMs: Long,
    filter: HistoryDateFilter,
    today: CivilDate
): Boolean {
    if (filter == HistoryDateFilter.ALL) return true
    val normalized = HistoryPruningPolicy.normalizeEpochMillis(rawTimestampMs)
    if (normalized <= MIN_PLAUSIBLE_HISTORY_MS) {
        return filter == HistoryDateFilter.OLDER
    }
    val date = CivilDate.fromLocalEpochMillis(normalized)
    return when (filter) {
        HistoryDateFilter.ALL -> true
        HistoryDateFilter.TODAY -> !date.isBefore(today)
        HistoryDateFilter.SEVEN_DAYS -> !date.isBefore(today.minusDays(6))
        HistoryDateFilter.THIRTY_DAYS -> !date.isBefore(today.minusDays(29))
        HistoryDateFilter.OLDER -> date.isBefore(today.minusDays(29))
    }
}

private fun groupHistoryByDate(
    items: List<GallerySummary>,
    timestampsById: Map<Int, Long>
): List<HistoryDateSection> {
    if (items.isEmpty()) return emptyList()
    val today = CivilDate.today()
    val yesterday = today.minusDays(1)
    val weekStart = today.minusDays(6)
    val currentMonthLabel = today.formatMonthYear()

    val sortedItems = items.sortedByDescending { item ->
        HistoryPruningPolicy.normalizeEpochMillis(timestampsById[item.id] ?: 0L)
    }

    val todayList = ArrayList<GallerySummary>()
    val yesterdayList = ArrayList<GallerySummary>()
    val weekList = ArrayList<GallerySummary>()
    val earlierThisMonthList = ArrayList<GallerySummary>()
    val monthlyLists = LinkedHashMap<String, MutableList<GallerySummary>>()
    val longTimeAgoList = ArrayList<GallerySummary>()

    for (item in sortedItems) {
        val ts = HistoryPruningPolicy.normalizeEpochMillis(timestampsById[item.id] ?: 0L)
        if (ts <= MIN_PLAUSIBLE_HISTORY_MS) {
            longTimeAgoList.add(item)
            continue
        }
        val date = CivilDate.fromLocalEpochMillis(ts)
        val monthLabel = date.formatMonthYear()
        when {
            !date.isBefore(today) -> todayList.add(item)
            !date.isBefore(yesterday) -> yesterdayList.add(item)
            !date.isBefore(weekStart) -> weekList.add(item)
            monthLabel == currentMonthLabel -> earlierThisMonthList.add(item)
            else -> monthlyLists.getOrPut(monthLabel) { ArrayList() }.add(item)
        }
    }

    val out = ArrayList<HistoryDateSection>(6 + monthlyLists.size)
    if (todayList.isNotEmpty()) out.add(HistoryDateSection("today", "Today", todayList))
    if (yesterdayList.isNotEmpty()) out.add(HistoryDateSection("yesterday", "Yesterday", yesterdayList))
    if (weekList.isNotEmpty()) out.add(HistoryDateSection("week", "This Week", weekList))
    if (earlierThisMonthList.isNotEmpty()) {
        out.add(HistoryDateSection("earlier_this_month", "Earlier This Month", earlierThisMonthList))
    }
    for ((monthLabel, bucket) in monthlyLists) {
        if (bucket.isNotEmpty()) {
            out.add(
                HistoryDateSection(
                    key = "month_$monthLabel",
                    title = monthLabel,
                    items = bucket
                )
            )
        }
    }
    if (longTimeAgoList.isNotEmpty()) {
        out.add(HistoryDateSection("long_time_ago", "A long time ago", longTimeAgoList))
    }
    return out
}

class HistoryViewModel : ViewModel() {
    val readingScrollTracker: ScrollViewportTracker = ScrollViewportTracker()
    val randomScrollTracker: ScrollViewportTracker = ScrollViewportTracker()

    private val _cachedReadingTimestamped = MutableStateFlow<List<TimestampedGallerySummary>>(emptyList())
    val cachedReadingTimestamped: StateFlow<List<TimestampedGallerySummary>> = _cachedReadingTimestamped.asStateFlow()

    private val _hasLoadedReadingOnceState = MutableStateFlow(false)
    val hasLoadedReadingOnceState: StateFlow<Boolean> = _hasLoadedReadingOnceState.asStateFlow()

    private val _readingScrollCommand = MutableStateFlow(ScrollTopCommand())
    val readingScrollCommand: StateFlow<ScrollTopCommand> = _readingScrollCommand.asStateFlow()

    private val _randomScrollCommand = MutableStateFlow(ScrollTopCommand())
    val randomScrollCommand: StateFlow<ScrollTopCommand> = _randomScrollCommand.asStateFlow()

    fun updateCachedReadingHistory(items: List<TimestampedGallerySummary>) {
        _cachedReadingTimestamped.value = items
        _hasLoadedReadingOnceState.value = true
    }

    fun requestScrollTop(isRandom: Boolean, mode: ScrollTopDispatchMode = ScrollTopDispatchMode.SNAP) {
        if (isRandom) {
            _randomScrollCommand.value = randomScrollTracker.nextCommand(mode)
        } else {
            _readingScrollCommand.value = readingScrollTracker.nextCommand(mode)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(
    container: MetaContainer,
    onBack: () -> Unit,
    onOpenGallery: (GallerySummary) -> Unit,
    onOpenGalleryById: (Int) -> Unit = {},
    onOpenReaderDirect: ((galleryId: Int, page: Int, localPath: String?) -> Unit)? = null,
    onOpenReadingInsights: (() -> Unit)? = null,
    onOpenRelated: ((galleryId: Int, title: String) -> Unit)? = null,
    onSearchOnlineQuery: ((query: String, label: String) -> Unit)? = null,
    onOpenManageTags: (() -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val haptic = LocalHapticFeedback.current
    val historyViewModel: HistoryViewModel = viewModel()
    val readingScrollCommand by historyViewModel.readingScrollCommand.collectAsState()
    val randomScrollCommand by historyViewModel.randomScrollCommand.collectAsState()
    val settings by container.settingsStore.state.collectAsState()
    val favRevision by container.favoritesRevision.collectAsState()
    val randomItems by container.randomHistoryStore.items.collectAsState()
    val offlineRecords by container.localLibraryIndex.records.collectAsState()
    val resumeById by container.resumePagesById.collectAsState()
    val scope = rememberCoroutineScope()
    val isLandscape = rememberIsLandscape()
    val columns = (if (isLandscape) settings.colLandHistory else settings.colPortHistory).coerceIn(1, 6)

    var viewModeName by rememberSaveable { mutableStateOf(HistoryViewMode.READING.name) }
    val viewMode = remember(viewModeName) {
        HistoryViewMode.entries.firstOrNull { it.name == viewModeName } ?: HistoryViewMode.READING
    }
    var dateFilterName by rememberSaveable { mutableStateOf(HistoryDateFilter.ALL.name) }
    val dateFilter = remember(dateFilterName) {
        HistoryDateFilter.entries.firstOrNull { it.name == dateFilterName } ?: HistoryDateFilter.ALL
    }
    var selectedDayKey by rememberSaveable { mutableStateOf<Int?>(null) }
    var showDatePickerSheet by remember { mutableStateOf(false) }
    val readingTimestamped by historyViewModel.cachedReadingTimestamped.collectAsState()
    val readingItems = remember(readingTimestamped) { readingTimestamped.map { it.summary } }
    val readingTimestampsById = remember(readingTimestamped) {
        readingTimestamped.associate { it.summary.id to HistoryPruningPolicy.normalizeEpochMillis(it.timestampMillis) }
    }
    val randomTimestampsById = remember(randomItems) {
        randomItems.associate { it.id to HistoryPruningPolicy.normalizeEpochMillis(it.rolledAtMs) }
    }
    val hasLoadedReadingCache by historyViewModel.hasLoadedReadingOnceState.collectAsState()
    var filteredReading by remember { mutableStateOf<List<GallerySummary>>(emptyList()) }
    var filteredRandom by remember { mutableStateOf<List<GallerySummary>>(emptyList()) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var searchFocusNonce by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(!hasLoadedReadingCache) }
    var loadedOnce by remember { mutableStateOf(hasLoadedReadingCache) }
    var showColdShimmer by remember { mutableStateOf(false) }
    var showClearWindowSheet by remember { mutableStateOf(false) }
    var showClearAllRandomConfirm by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var showBatchDeleteConfirm by remember { mutableStateOf(false) }
    var favIdsSet by remember { mutableStateOf<Set<Int>>(emptySet()) }
    val flyingArcController = remember { LucianFlyingArcController() }
    val undoController = rememberLucianUndoController(statusFeedback = container.statusFeedback)
    val coverBoundsByKey = remember { HashMap<String, Rect>() }
    val pendingReadingHiddenKeys by remember(undoController) {
        derivedStateOf { undoController.hiddenKeys }
    }
    val pendingRandomHiddenKeys by remember(undoController) {
        derivedStateOf { undoController.hiddenKeys }
    }
    val exitingReadingKeys by remember(undoController) {
        derivedStateOf { undoController.exitingKeys }
    }
    val exitingRandomKeys by remember(undoController) {
        derivedStateOf { undoController.exitingKeys }
    }
    val restoredReadingKeys by remember(undoController) {
        derivedStateOf { undoController.restoredBounceKeys }
    }
    val restoredRandomKeys by remember(undoController) {
        derivedStateOf { undoController.restoredBounceKeys }
    }
    var floatInRevealActive by remember { mutableStateOf(false) }
    var contextMenuTarget by remember { mutableStateOf<GalleryContextMenuTarget?>(null) }
    var showQuickFabMenu by remember { mutableStateOf(false) }
    var quickFabBounds by remember { mutableStateOf(Rect.Zero) }
    var quickFabClipboardCode by remember { mutableStateOf<Int?>(null) }
    var showJumpToCodeDialog by remember { mutableStateOf(false) }
    val isSessionLocked by container.isSessionLocked.collectAsState()
    val anyOverlayActive = contextMenuTarget != null || showQuickFabMenu
    val backdropState = rememberContentBackdropState()
    val dismissOverlay = {
        contextMenuTarget = null
        showQuickFabMenu = false
    }

    LaunchedEffect(favRevision) {
        favIdsSet = runSuspendCatching { container.database.getAllFavoriteIds().toSet() }.getOrDefault(emptySet())
    }

    val selectionMode = selectedIds.isNotEmpty()

    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        contextMenuTarget = null
        showQuickFabMenu = false
    }

    LaunchedEffect(viewMode, selectionMode) {
        contextMenuTarget = null
        showQuickFabMenu = false
    }

    PlatformBackHandler(enabled = anyOverlayActive || selectionMode || searchOpen) {
        when {
            showQuickFabMenu -> showQuickFabMenu = false
            contextMenuTarget != null -> contextMenuTarget = null
            selectionMode -> selectedIds = emptySet()
            else -> {
                searchOpen = false
                searchQuery = ""
            }
        }
    }

    LaunchedEffect(viewMode) {
        selectedIds = emptySet()
    }

    LaunchedEffect(searchOpen) {
        if (!searchOpen && searchQuery.isNotEmpty()) {
            searchQuery = ""
        }
    }

    LaunchedEffect(loading, loadedOnce) {
        if (!loadedOnce && loading) {
            delay(160L)
            showColdShimmer = !loadedOnce && loading
        } else {
            showColdShimmer = false
        }
    }

    val randomSummaries = remember(randomItems) {
        randomItems.distinctBy { it.id }.map { it.toGallerySummary() }
    }

    suspend fun reloadReading() {
        loading = true
        val loaded = container.database.getHistoryWithTimestamps(limit = 1000)
        val seen = HashSet<Int>(loaded.size)
        historyViewModel.updateCachedReadingHistory(loaded.filter { seen.add(it.summary.id) })
        loading = false
        loadedOnce = true
    }

    LaunchedEffect(Unit) { reloadReading() }

    LaunchedEffect(readingItems) {
        if (readingItems.isNotEmpty()) {
            withContext(Dispatchers.Default) {
                container.gallerySearchIndex.indexSummaries(
                    PascalGallerySearchIndex.CORPUS_HISTORY,
                    readingItems
                )
            }
        }
    }

    LaunchedEffect(randomSummaries) {
        if (randomSummaries.isNotEmpty()) {
            withContext(Dispatchers.Default) {
                container.gallerySearchIndex.indexSummaries(
                    PascalGallerySearchIndex.CORPUS_RANDOM_HISTORY,
                    randomSummaries
                )
            }
        }
    }

    LaunchedEffect(readingItems, searchQuery) {
        val trimmed = searchQuery.trim()
        if (trimmed.isEmpty()) {
            filteredReading = readingItems
        } else {
            delay(90L)
            filteredReading = container.gallerySearchIndex.searchSummaries(
                corpusId = PascalGallerySearchIndex.CORPUS_HISTORY,
                query = trimmed,
                items = readingItems,
                limit = 500
            )
        }
    }

    LaunchedEffect(randomSummaries, searchQuery) {
        val trimmed = searchQuery.trim()
        if (trimmed.isEmpty()) {
            filteredRandom = randomSummaries
        } else {
            delay(90L)
            filteredRandom = container.gallerySearchIndex.searchSummaries(
                corpusId = PascalGallerySearchIndex.CORPUS_RANDOM_HISTORY,
                query = trimmed,
                items = randomSummaries,
                limit = 500
            )
        }
    }

    val activeSourceItems = if (viewMode == HistoryViewMode.READING) readingItems else randomSummaries
    val activeTimestampsMap = if (viewMode == HistoryViewMode.READING) readingTimestampsById else randomTimestampsById
    val rawSearchFiltered = if (viewMode == HistoryViewMode.READING) filteredReading else filteredRandom
    val entryCountsByDayKey = remember(activeSourceItems, activeTimestampsMap) {
        val counts = HashMap<Int, Int>()
        for (item in activeSourceItems) {
            val ts = activeTimestampsMap[item.id] ?: 0L
            if (ts > 0L) {
                val key = epochMillisToLocalDayKey(ts)
                counts[key] = (counts[key] ?: 0) + 1
            }
        }
        counts
    }
    val activeDisplayedItems = remember(rawSearchFiltered, activeTimestampsMap, dateFilter, selectedDayKey) {
        when {
            selectedDayKey != null -> {
                rawSearchFiltered.filter { item ->
                    val ts = activeTimestampsMap[item.id] ?: 0L
                    ts > 0L && epochMillisToLocalDayKey(ts) == selectedDayKey
                }
            }
            dateFilter == HistoryDateFilter.ALL -> rawSearchFiltered
            else -> {
                val today = CivilDate.today()
                rawSearchFiltered.filter { item ->
                    matchesHistoryDateFilter(activeTimestampsMap[item.id] ?: 0L, dateFilter, today)
                }
            }
        }
    }
    val isFiltering = searchQuery.isNotBlank() || dateFilter != HistoryDateFilter.ALL || selectedDayKey != null

    LaunchedEffect(floatInRevealActive, activeDisplayedItems.isNotEmpty()) {
        if (floatInRevealActive && activeDisplayedItems.isNotEmpty()) {
            delay(1200L)
            floatInRevealActive = false
        }
    }

    val readingGridState = rememberDeterministicGridState(
        tracker = historyViewModel.readingScrollTracker,
        command = readingScrollCommand,
        datasetVersion = Triple(searchQuery, dateFilterName, filteredReading.firstOrNull()?.id)
    )
    val randomGridState = rememberDeterministicGridState(
        tracker = historyViewModel.randomScrollTracker,
        command = randomScrollCommand,
        datasetVersion = Triple(searchQuery, dateFilterName, filteredRandom.firstOrNull()?.id)
    )

    var lastFilterSnapKey by remember { mutableStateOf(Pair(searchQuery, dateFilterName)) }
    LaunchedEffect(searchQuery, dateFilterName) {
        val nextKey = Pair(searchQuery, dateFilterName)
        if (nextKey != lastFilterSnapKey) {
            lastFilterSnapKey = nextKey
            historyViewModel.requestScrollTop(isRandom = false, mode = ScrollTopDispatchMode.SNAP)
            historyViewModel.requestScrollTop(isRandom = true, mode = ScrollTopDispatchMode.SNAP)
        }
    }

    fun toggleSelection(galleryId: Int) {
        selectedIds = if (galleryId in selectedIds) selectedIds - galleryId else selectedIds + galleryId
    }

    fun fillSelectionRange() {
        if (selectedIds.size < 2 || activeDisplayedItems.isEmpty()) return
        var minIdx = Int.MAX_VALUE
        var maxIdx = -1
        for (i in activeDisplayedItems.indices) {
            if (activeDisplayedItems[i].id in selectedIds) {
                if (i < minIdx) minIdx = i
                if (i > maxIdx) maxIdx = i
            }
        }
        if (minIdx in 0 until maxIdx) {
            val next = LinkedHashSet<Int>(selectedIds)
            for (i in minIdx..maxIdx) next.add(activeDisplayedItems[i].id)
            selectedIds = next
        }
    }

    CompositionLocalProvider(
        LocalFlyingArcController provides flyingArcController,
        LocalLucianUndoController provides undoController
    ) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
            .navigationBarsPadding()
            .imePadding()
    ) {
    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .animateTopChromeFade()
                .chromeTapToDismissIfActive(
                    active = anyOverlayActive,
                    onDismiss = dismissOverlay
                )
        ) {
            if (selectionMode) {
            FluentTopBar(
                title = "${selectedIds.size} selected",
                onBack = { selectedIds = emptySet() },
                actions = {
                    FluentIconButton(
                        iconRes = Res.drawable.ic_select_all,
                        contentDescription = "Select all",
                        size = 40.dp,
                        iconSize = 20.dp,
                        onClick = {
                            val allVisible = activeDisplayedItems.mapTo(LinkedHashSet()) { it.id }
                            selectedIds = if (selectedIds.size == allVisible.size) emptySet() else allVisible
                        }
                    )
                    FluentIconButton(
                        iconRes = Res.drawable.ic_delete,
                        contentDescription = "Delete selected history",
                        tint = fluent.danger,
                        size = 40.dp,
                        iconSize = 20.dp,
                        onClick = { showBatchDeleteConfirm = true }
                    )
                }
            )
            if (selectedIds.size >= 2 || activeSourceItems.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "${selectedIds.size} of ${activeDisplayedItems.size} visible",
                        style = MaterialTheme.typography.labelSmall,
                        color = fluent.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (selectedIds.size >= 2) {
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { fillSelectionRange() },
                            shape = RoundedCornerShape(10.dp),
                            color = fluent.accentContainer,
                            border = BorderStroke(1.dp, fluent.accent)
                        ) {
                            Text(
                                text = "Range",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.accent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                            )
                        }
                    }
                    if (activeSourceItems.isNotEmpty()) {
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    if (viewMode == HistoryViewMode.READING) {
                                        showClearWindowSheet = true
                                    } else {
                                        showClearAllRandomConfirm = true
                                    }
                                },
                            shape = RoundedCornerShape(10.dp),
                            color = fluent.surface,
                            border = BorderStroke(1.dp, fluent.danger.copy(alpha = 0.55f))
                        ) {
                            Text(
                                text = "Clear...",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.danger,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }
        } else {
            FluentTopBar(
                title = if (viewMode == HistoryViewMode.READING) "Reading History" else "Random History",
                subtitle = when {
                    isFiltering -> "${activeDisplayedItems.size} of ${activeSourceItems.size} matches"
                    activeSourceItems.isNotEmpty() -> "${activeSourceItems.size} entries"
                    else -> null
                },
                onBack = onBack
            )
        }

        FluentInlineSearchBar(
            visible = searchOpen && !selectionMode,
            query = searchQuery,
            onQueryChange = { searchQuery = it },
            placeholder = "Search history title, artist, tag, #ID...",
            onClose = {
                searchOpen = false
                searchQuery = ""
            },
            focusRequestNonce = searchFocusNonce
        )

        val directCodeId = remember(searchOpen, selectionMode, searchQuery) {
            if (searchOpen && !selectionMode) GalleryCodeJumpPolicy.parseDirectGalleryCode(searchQuery) else null
        }
        DirectGalleryCodeBanner(
            galleryId = directCodeId,
            onOpenGalleryById = onOpenGalleryById
        )

        if (!selectionMode) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FluentChip(
                    label = if (readingItems.isNotEmpty()) "Reading (${readingItems.size})" else "Reading",
                    selected = viewMode == HistoryViewMode.READING,
                    onClick = { viewModeName = HistoryViewMode.READING.name }
                )
                FluentChip(
                    label = if (randomItems.isNotEmpty()) "Random (${randomItems.size})" else "Random",
                    selected = viewMode == HistoryViewMode.RANDOM,
                    onClick = { viewModeName = HistoryViewMode.RANDOM.name }
                )
                if (activeSourceItems.isNotEmpty()) {
                    FluentChip(
                        label = formatHistoryPickerChipLabel(selectedDayKey),
                        selected = selectedDayKey != null,
                        onClick = { showDatePickerSheet = true }
                    )
                    HistoryDateFilter.entries.forEach { pill ->
                        FluentChip(
                            label = pill.label,
                            selected = selectedDayKey == null && dateFilter == pill,
                            onClick = {
                                selectedDayKey = null
                                dateFilterName = pill.name
                            }
                        )
                    }
                }
                if (onOpenReadingInsights != null) {
                    FluentChip(
                        label = "Insights",
                        selected = false,
                        onClick = onOpenReadingInsights
                    )
                }
            }
        }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            AnimatedContent(
                targetState = viewMode,
                transitionSpec = {
                    if (reduceMotion) {
                        fadeIn(snap()) togetherWith fadeOut(snap())
                    } else {
                        fadeIn(tween(150)) togetherWith fadeOut(tween(110))
                    }
                },
                label = "historyModeContent",
                modifier = Modifier
                    .fillMaxSize()
                    .recordAndSoftenContentBackdrop(
                        backdropState = backdropState,
                        active = anyOverlayActive,
                        blurRadius = if (showQuickFabMenu) 18.dp else 6.dp,
                        canvasColor = fluent.canvas,
                        recordBackdrop = contextMenuTarget != null
                    )
                    .inlineSearchContentDismiss(
                        searchOpen = searchOpen && !selectionMode,
                        queryIsBlank = searchQuery.isBlank(),
                        onCollapseBlankSearch = { searchOpen = false }
                    )
            ) { mode ->
            val modeRawFiltered = if (mode == HistoryViewMode.READING) filteredReading else filteredRandom
            val timestampsMap = if (mode == HistoryViewMode.READING) readingTimestampsById else randomTimestampsById
            val modePendingHidden = if (mode == HistoryViewMode.READING) pendingReadingHiddenKeys else pendingRandomHiddenKeys
            val modeExitingKeys = if (mode == HistoryViewMode.READING) exitingReadingKeys else exitingRandomKeys
            val modeRestoredKeys = if (mode == HistoryViewMode.READING) restoredReadingKeys else restoredRandomKeys
            val displayed = remember(modeRawFiltered, timestampsMap, dateFilter, selectedDayKey, modePendingHidden, mode) {
                val withoutHidden = modeRawFiltered.filterNot { item ->
                    "hist:${mode.name}:${item.id}" in modePendingHidden
                }
                when {
                    selectedDayKey != null -> {
                        withoutHidden.filter { item ->
                            val ts = timestampsMap[item.id] ?: 0L
                            ts > 0L && epochMillisToLocalDayKey(ts) == selectedDayKey
                        }
                    }
                    dateFilter == HistoryDateFilter.ALL -> withoutHidden
                    else -> {
                        val today = CivilDate.today()
                        withoutHidden.filter { item ->
                            matchesHistoryDateFilter(timestampsMap[item.id] ?: 0L, dateFilter, today)
                        }
                    }
                }
            }
            val dateSections = remember(displayed, timestampsMap) {
                groupHistoryByDate(displayed, timestampsMap)
            }
            when {
                mode == HistoryViewMode.READING && !loadedOnce && showColdShimmer -> {
                    FluentGalleryGridShimmer(columns = columns)
                }
                mode == HistoryViewMode.READING && !loadedOnce && loading -> {
                    Box(modifier = Modifier.fillMaxSize())
                }
                displayed.isEmpty() && isFiltering -> {
                    val activeChips = buildList {
                        if (searchQuery.isNotBlank()) {
                            add(
                                LucianActiveFilterChip(
                                    key = "hist_query",
                                    label = "Search: ${searchQuery.trim()}",
                                    onRemove = {
                                        searchQuery = ""
                                        searchOpen = false
                                    }
                                )
                            )
                        }
                        if (selectedDayKey != null) {
                            add(
                                LucianActiveFilterChip(
                                    key = "hist_day",
                                    label = formatHistoryPickerChipLabel(selectedDayKey),
                                    onRemove = { selectedDayKey = null }
                                )
                            )
                        } else if (dateFilter != HistoryDateFilter.ALL) {
                            add(
                                LucianActiveFilterChip(
                                    key = "hist_range",
                                    label = dateFilter.label,
                                    onRemove = { dateFilterName = HistoryDateFilter.ALL.name }
                                )
                            )
                        }
                    }
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        LucianEmptySearchRecovery(
                            title = "No matching history",
                            subtitle = "Try a different date range, title, artist, tag, or #ID.",
                            activeFilters = activeChips,
                            onClearAll = {
                                floatInRevealActive = true
                                searchQuery = ""
                                searchOpen = false
                                selectedDayKey = null
                                dateFilterName = HistoryDateFilter.ALL.name
                            },
                            clearAllLabel = "Clear All Filters"
                        )
                    }
                }
                displayed.isEmpty() -> {
                    FluentEmptyState(
                        title = if (mode == HistoryViewMode.READING) "No reading history" else "No random rolls yet",
                        subtitle = if (mode == HistoryViewMode.READING) {
                            "Galleries you open in the reader are logged here automatically."
                        } else {
                            "Galleries rolled from the Random button or Shuffle FAB appear here separately."
                        },
                        emptyKind = FluentEmptyKind.SEARCH_TAGS_HISTORY
                    )
                }
                else -> {
                    val gridState = if (mode == HistoryViewMode.READING) readingGridState else randomGridState
                    val nowMs = remember(displayed, timestampsMap) { PlatformTime.currentTimeMillis() }
                    Box(modifier = Modifier.fillMaxSize()) {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(columns),
                            state = gridState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 88.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            dateSections.forEach { sec ->
                                item(
                                    key = "${mode.name}_sec_${sec.key}",
                                    span = { GridItemSpan(maxLineSpan) },
                                    contentType = "history_date_header"
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 4.dp, bottom = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = sec.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = fluent.textSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Surface(
                                            shape = RoundedCornerShape(999.dp),
                                            color = fluent.sunken
                                        ) {
                                            Text(
                                                text = "${sec.items.size}",
                                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                                color = fluent.textTertiary,
                                                maxLines = 1,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }

                                itemsIndexed(
                                    items = sec.items,
                                    key = { _, it -> "${mode.name}_${sec.key}_${it.id}" },
                                    contentType = { _, _ -> "gallery_card" }
                                ) { itemIdx, gallery ->
                                    val offlineRec = offlineRecords[gallery.id]
                                    val savedResume = resumeById[gallery.id] ?: 0
                                    val isSelected = gallery.id in selectedIds
                                    val itemTs = timestampsMap[gallery.id] ?: 0L
                                    val relBadge = remember(itemTs, nowMs) {
                                        if (itemTs > MIN_PLAUSIBLE_HISTORY_MS) {
                                            FormattingUtils.formatRelativeDate(itemTs, nowMs)
                                        } else {
                                            "Long ago"
                                        }
                                    }
                                    val itemUndoKey = "hist:${mode.name}:${gallery.id}"
                                    val coverBoundKey = "${mode.name}:${gallery.id}"
                                    val arcCover = offlineRec?.coverFile?.toString() ?: gallery.thumbnailUrl
                                    FluentGalleryCard(
                                        gallery = gallery,
                                        modifier = Modifier
                                            .lucianStaggeredFloatIn(
                                                index = itemIdx,
                                                enabled = floatInRevealActive && itemIdx <= 8
                                            )
                                            .lucianUndoableItemMotion(
                                                itemKey = itemUndoKey,
                                                exitingKeys = modeExitingKeys,
                                                restoredBounceKeys = modeRestoredKeys
                                            )
                                            .onGloballyPositioned { coords ->
                                                if (coords.isAttached) {
                                                    val pos = coords.positionInRoot()
                                                    coverBoundsByKey[coverBoundKey] = Rect(
                                                        left = pos.x,
                                                        top = pos.y,
                                                        right = pos.x + coords.size.width.toFloat(),
                                                        bottom = pos.y + coords.size.height.toFloat()
                                                    )
                                                }
                                            },
                                        showTitles = settings.showTitles,
                                        enableSharedCover = mode == viewMode && !selectionMode,
                                        selectionMode = selectionMode,
                                        selected = isSelected,
                                        isDownloaded = offlineRec != null,
                                        localCoverPath = offlineRec?.coverFile?.toString(),
                                        resumePage = savedResume,
                                        subtitleMeta = relBadge,
                                        isHiddenForPeek = contextMenuTarget?.matchesCard(gallery.id, gallery.localFolderPath) == true,
                                        onResumeClick = if (onOpenReaderDirect != null) {
                                            {
                                                val lp = offlineRec?.directory?.toString() ?: gallery.localFolderPath
                                                onOpenReaderDirect(gallery.id, savedResume.coerceAtLeast(1), lp)
                                            }
                                        } else null,
                                        onClick = {
                                            if (selectionMode) {
                                                toggleSelection(gallery.id)
                                            } else {
                                                onOpenGallery(gallery)
                                            }
                                        },
                                        onLongClickWithBounds = if (!selectionMode) {
                                            { bounds ->
                                                contextMenuTarget = GalleryContextMenuTarget(
                                                    gallery = gallery,
                                                    anchorBoundsInRoot = bounds,
                                                    localPath = offlineRec?.directory?.toString() ?: gallery.localFolderPath,
                                                    isDownloaded = offlineRec != null,
                                                    localCoverPath = offlineRec?.coverFile?.toString(),
                                                    isFavorite = gallery.id in favIdsSet,
                                                    resumePage = savedResume,
                                                    canSelectMultiple = true,
                                                    onSelectMultiple = { toggleSelection(gallery.id) },
                                                    showTitles = settings.showTitles,
                                                    subtitleMeta = relBadge,
                                                    destructiveLabel = "Remove from History",
                                                    isArcMasked = false,
                                                    onDestructiveActionWithCoverRect = { fallbackRect ->
                                                        val snappedRect = coverBoundsByKey[coverBoundKey]
                                                            ?.takeIf { it.width > 1f && it.height > 1f }
                                                            ?: fallbackRect.takeIf { it.width > 1f && it.height > 1f }
                                                            ?: bounds
                                                        flyingArcController.launchArc(
                                                            sourceRectInRoot = snappedRect,
                                                            coverModel = arcCover,
                                                            isMasked = false,
                                                            targetKind = FlyingArcTargetKind.DELETE_TRASH
                                                        )
                                                        val description = gallery.title.takeIf { it.isNotBlank() }
                                                            ?.let { "Removed \"$it\"" }
                                                            ?: if (mode == HistoryViewMode.READING) "Removed from reading history" else "Removed from random history"
                                                        undoController.stageDelete(
                                                            scopeKey = "history_${mode.name}",
                                                            itemKeys = setOf(itemUndoKey),
                                                            description = description,
                                                            exitDelayMs = if (reduceMotion) 0L else 320L,
                                                            onUndo = {},
                                                            onCommit = {
                                                                if (mode == HistoryViewMode.READING) {
                                                                    val latest = historyViewModel.cachedReadingTimestamped.value
                                                                    historyViewModel.updateCachedReadingHistory(
                                                                        latest.filterNot { it.summary.id == gallery.id }
                                                                    )
                                                                    container.database.removeHistoryBatch(setOf(gallery.id))
                                                                } else {
                                                                    container.randomHistoryStore.remove(gallery.id)
                                                                }
                                                            }
                                                        )
                                                    }
                                                )
                                            }
                                        } else null,
                                        onLongClick = if (selectionMode) {
                                            {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                toggleSelection(gallery.id)
                                                fillSelectionRange()
                                            }
                                        } else null
                                    )
                                }
                            }
                        }
                        FluentGridFastScroller(
                            gridState = gridState,
                            itemCount = displayed.size + dateSections.size,
                            bottomPadding = 84.dp,
                            bubbleLabelForIndex = { idx -> "#${idx + 1}" },
                            modifier = Modifier.align(Alignment.CenterEnd)
                        )
                    }
                }
            }
        }

            FloatingMonetActionButton(
                visible = !selectionMode && contextMenuTarget == null,
                iconRes = if (searchOpen) Res.drawable.ic_close else Res.drawable.ic_search,
                contentDescription = if (searchOpen) "Close history search" else "Search history",
                hiddenForOverlay = showQuickFabMenu,
                onLongClickWithBounds = { fabBounds ->
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    quickFabBounds = fabBounds
                    showQuickFabMenu = true
                    scope.launch {
                        quickFabClipboardCode = readSafeClipboardGalleryCode()
                    }
                },
                onClick = {
                    if (searchOpen) {
                        searchOpen = false
                        searchQuery = ""
                    } else {
                        searchOpen = true
                        searchFocusNonce++
                    }
                },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = 16.dp)
            )

            GalleryContextMenuOverlay(
                target = contextMenuTarget,
                backdropState = backdropState,
                container = container,
                onDismiss = dismissOverlay,
                onReadNow = { galleryId, startPage, localPath ->
                    val lp = localPath ?: offlineRecords[galleryId]?.directory?.toString()
                    if (onOpenReaderDirect != null) {
                        onOpenReaderDirect(galleryId, startPage.coerceAtLeast(1), lp)
                    } else {
                        val hit = activeDisplayedItems.firstOrNull { it.id == galleryId }
                        if (hit != null) onOpenGallery(hit)
                    }
                },
                onOpenDetail = { gallery -> onOpenGallery(gallery) },
                onFindSimilar = onOpenRelated,
                onSearchArtist = onSearchOnlineQuery
            )

            QuickSearchFabMenuOverlay(
                visible = showQuickFabMenu,
                backdropState = backdropState,
                clipboardCode = quickFabClipboardCode,
                onDismiss = { showQuickFabMenu = false },
                onOpenFilterTags = { onOpenManageTags?.invoke() },
                onOpenHistory = {
                    historyViewModel.requestScrollTop(
                        isRandom = viewMode == HistoryViewMode.RANDOM,
                        mode = ScrollTopDispatchMode.ANIMATE
                    )
                },
                onOpenCodeDialog = { showJumpToCodeDialog = true },
                fabBoundsInRoot = quickFabBounds,
                isSessionLocked = isSessionLocked
            )
        }
    }

        LucianUndoPillHost(
            controller = undoController,
            bottomPadding = 16.dp,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .zIndex(11f)
        )

        LucianArcFeedbackOverlay(
            controller = flyingArcController,
            bottomClearanceDp = 16.dp,
            modifier = Modifier
                .fillMaxSize()
                .zIndex(12f)
        )
    }
    }

    JumpToGalleryCodeDialog(
        visible = showJumpToCodeDialog,
        initialCode = quickFabClipboardCode,
        onDismiss = { showJumpToCodeDialog = false },
        onOpenGalleryById = onOpenGalleryById,
        isSessionLocked = isSessionLocked
    )

    if (showBatchDeleteConfirm && selectedIds.isNotEmpty()) {
        val isReading = viewMode == HistoryViewMode.READING
        val activeMode = viewMode
        val count = selectedIds.size
        val idsSnapshot = selectedIds.toList()
        ConfirmActionSheet(
            title = if (isReading) "Delete Selected Reading History" else "Delete Selected Random History",
            message = "Remove $count selected ${if (count == 1) "entry" else "entries"} from ${if (isReading) "reading" else "random"} history?",
            confirmLabel = "Delete ($count)",
            destructive = true,
            onDismiss = { showBatchDeleteConfirm = false },
            onConfirm = {
                selectedIds = emptySet()
                val snapshots = idsSnapshot.take(LucianFlyingArcController.MAX_CONCURRENT_ARCS).map { id ->
                    val rect = coverBoundsByKey["${activeMode.name}:$id"] ?: Rect.Zero
                    val g = activeDisplayedItems.firstOrNull { it.id == id }
                    val cover = offlineRecords[id]?.coverFile?.toString() ?: g?.thumbnailUrl
                    rect to cover
                }
                if (snapshots.isNotEmpty()) {
                    val first = snapshots.first()
                    flyingArcController.launchArc(
                        sourceRectInRoot = first.first,
                        coverModel = first.second,
                        isMasked = false,
                        targetKind = FlyingArcTargetKind.DELETE_TRASH
                    )
                    if (snapshots.size > 1) {
                        scope.launch {
                            for (idx in 1 until snapshots.size) {
                                delay(55L)
                                val snap = snapshots[idx]
                                flyingArcController.launchArc(
                                    sourceRectInRoot = snap.first,
                                    coverModel = snap.second,
                                    isMasked = false,
                                    targetKind = FlyingArcTargetKind.DELETE_TRASH
                                )
                            }
                        }
                    }
                }
                val keys = idsSnapshot.mapTo(LinkedHashSet(idsSnapshot.size)) { id -> "hist:${activeMode.name}:$id" }
                undoController.stageDelete(
                    scopeKey = "history_${activeMode.name}",
                    itemKeys = keys,
                    description = "Removed $count ${if (isReading) "reading" else "random"} history ${if (count == 1) "entry" else "entries"}",
                    exitDelayMs = if (reduceMotion) 0L else 320L,
                    onUndo = {},
                    onCommit = {
                        if (activeMode == HistoryViewMode.READING) {
                            val idSet = idsSnapshot.toSet()
                            val latest = historyViewModel.cachedReadingTimestamped.value
                            historyViewModel.updateCachedReadingHistory(
                                latest.filterNot { it.summary.id in idSet }
                            )
                            container.database.removeHistoryBatch(idSet)
                        } else {
                            container.randomHistoryStore.removeBatch(idsSnapshot.toSet())
                        }
                    }
                )
            }
        )
    }

    if (showClearWindowSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showClearWindowSheet = false },
            sheetState = sheetState,
            containerColor = fluent.surfaceElevated,
            contentColor = fluent.textPrimary,
            dragHandle = { FluentSheetDragHandle() }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Clear Reading History",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.textPrimary
                )
                Text(
                    text = "Remove entries opened within a recent time window, or wipe all ${readingItems.size} entries.",
                    style = MaterialTheme.typography.bodySmall,
                    color = fluent.textSecondary
                )
                val now = PlatformTime.currentTimeMillis()
                val startOfToday = CivilDate.today(now).epochDay * 86_400_000L
                val windows = listOf(
                    "Last 1 Hour" to (now - 3_600_000L),
                    "Today" to startOfToday,
                    "Last 24 Hours" to (now - 86_400_000L),
                    "Last 7 Days" to (now - 7L * 86_400_000L),
                    "All History (${readingItems.size})" to 0L
                )
                windows.forEach { (label, minMs) ->
                    val isAll = minMs <= 0L
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                showClearWindowSheet = false
                                selectedIds = emptySet()
                                scope.launch {
                                    container.database.removeHistorySince(minMs)
                                    reloadReading()
                                    container.statusFeedback.show("Cleared $label")
                                }
                            },
                        shape = RoundedCornerShape(12.dp),
                        color = if (isAll) fluent.danger.copy(alpha = 0.14f) else fluent.surface,
                        border = BorderStroke(1.dp, if (isAll) fluent.danger else fluent.border)
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isAll) fluent.danger else fluent.textPrimary,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                        )
                    }
                }
            }
        }
    }

    LucianHistoryDatePickerSheet(
        visible = showDatePickerSheet,
        selectedDayKey = selectedDayKey,
        entryCountsByDayKey = entryCountsByDayKey,
        onDismiss = { showDatePickerSheet = false },
        onSelectDayKey = { nextKey ->
            selectedDayKey = nextKey
            if (nextKey != null) {
                dateFilterName = HistoryDateFilter.ALL.name
            }
        }
    )

    if (showClearAllRandomConfirm) {
        ConfirmActionSheet(
            title = "Clear Random Roll History",
            message = "Remove all ${randomItems.size} rolled random entries? Your reading history will not be affected.",
            confirmLabel = "Clear All",
            destructive = true,
            onDismiss = { showClearAllRandomConfirm = false },
            onConfirm = {
                selectedIds = emptySet()
                container.randomHistoryStore.clearAll()
            }
        )
    }
}
