package com.kana.meta.ui.screens.history

import com.kana.meta.core.util.runSuspendCatching

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kana.meta.R
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.policy.GalleryCodeJumpPolicy
import com.kana.meta.core.policy.HistoryPruningPolicy
import com.kana.meta.core.policy.OnlineQueryCompiler
import com.kana.meta.core.policy.ScrollTopCommand
import com.kana.meta.core.policy.ScrollTopDispatchMode
import com.kana.meta.core.policy.ScrollViewportTracker
import com.kana.meta.core.util.FormattingUtils
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.db.TimestampedGallerySummary
import com.kana.meta.data.tags.PascalGallerySearchIndex
import com.kana.meta.ui.components.ConfirmActionSheet
import com.kana.meta.ui.components.DirectGalleryCodeBanner
import com.kana.meta.ui.components.DirectionalContentTransition
import com.kana.meta.ui.components.FloatingMonetActionButton
import com.kana.meta.ui.components.FluentChip
import com.kana.meta.ui.components.FluentEmptyKind
import com.kana.meta.ui.components.FluentEmptyState
import com.kana.meta.ui.components.FluentExpandableSection
import com.kana.meta.ui.components.FluentGalleryCard
import com.kana.meta.ui.components.FluentGalleryGridShimmer
import com.kana.meta.ui.components.FluentGridFastScroller
import com.kana.meta.ui.components.FluentIconButton
import com.kana.meta.ui.components.FluentInlineSearchBar
import com.kana.meta.ui.components.FluentSegmentedTabPill
import com.kana.meta.ui.components.FluentTabSegment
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
import com.kana.meta.ui.components.LucianFilterLooseningSuggestion
import com.kana.meta.ui.components.LucianFlyingArcController
import com.kana.meta.ui.components.LucianHistoryDatePickerSheet
import com.kana.meta.ui.components.LucianUndoPillHost
import com.kana.meta.ui.components.LucianBackToTopButton
import com.kana.meta.ui.components.QuickSearchFabMenuOverlay
import com.kana.meta.ui.components.animateTopChromeFade
import com.kana.meta.ui.components.chromeTapToDismissIfActive
import com.kana.meta.ui.components.formatHistoryPickerChipLabel
import com.kana.meta.ui.components.formatHistoryPickerFullDate
import com.kana.meta.ui.components.inlineSearchContentDismiss
import com.kana.meta.ui.components.lucianStaggeredFloatIn
import com.kana.meta.ui.components.lucianUndoableItemMotion
import com.kana.meta.ui.components.readSafeClipboardGalleryCode
import com.kana.meta.ui.components.recordAndSoftenContentBackdrop
import com.kana.meta.ui.components.rememberContentBackdropState
import com.kana.meta.ui.components.rememberDeterministicGridState
import com.kana.meta.ui.components.rememberLucianUndoController
import com.kana.meta.ui.components.renderTopChromeAboveSharedCover
import com.kana.meta.ui.components.toLocalDayKey
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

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

private val HistorySiblingPlacementSpec = tween<IntOffset>(
    durationMillis = 420,
    delayMillis = 120,
    easing = CubicBezierEasing(0.65f, 0f, 0.35f, 1f)
)

private data class HistoryCoverArcSnapshot(
    val rect: Rect,
    val coverModel: Any?,
    val isMasked: Boolean
)

private data class HistoryDateSection(
    val key: String,
    val title: String,
    val items: List<GallerySummary>
)

@Immutable
private data class HistoryTransitionKey(
    val mode: HistoryViewMode,
    val dateFilter: HistoryDateFilter,
    val customDayKey: Int?
) {
    val dateOrder: Int
        get() = if (customDayKey != null) HistoryDateFilter.entries.size else dateFilter.ordinal
}

private const val MIN_PLAUSIBLE_HISTORY_MS: Long = 946_684_800_000L
private val HISTORY_MONTH_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MMMM yyyy", Locale.US)

private fun matchesHistoryDateFilter(
    rawTimestampMs: Long,
    filter: HistoryDateFilter,
    zone: ZoneId,
    today: LocalDate
): Boolean {
    if (filter == HistoryDateFilter.ALL) return true
    val normalized = HistoryPruningPolicy.normalizeEpochMillis(rawTimestampMs)
    if (normalized <= MIN_PLAUSIBLE_HISTORY_MS) {
        return filter == HistoryDateFilter.OLDER
    }
    val date = runCatching { Instant.ofEpochMilli(normalized).atZone(zone).toLocalDate() }.getOrNull()
        ?: return filter == HistoryDateFilter.OLDER
    return when (filter) {
        HistoryDateFilter.ALL -> true
        HistoryDateFilter.TODAY -> !date.isBefore(today)
        HistoryDateFilter.SEVEN_DAYS -> !date.isBefore(today.minusDays(6))
        HistoryDateFilter.THIRTY_DAYS -> !date.isBefore(today.minusDays(29))
        HistoryDateFilter.OLDER -> date.isBefore(today.minusDays(29))
    }
}

private fun matchesCustomHistoryDayKey(
    rawTimestampMs: Long,
    selectedDayKey: Int,
    zone: ZoneId
): Boolean {
    val normalized = HistoryPruningPolicy.normalizeEpochMillis(rawTimestampMs)
    if (normalized <= MIN_PLAUSIBLE_HISTORY_MS) return false
    return runCatching { toLocalDayKey(normalized, zone) == selectedDayKey }.getOrDefault(false)
}

private fun filterHistoryByDate(
    items: List<GallerySummary>,
    timestampsById: Map<Int, Long>,
    dateFilter: HistoryDateFilter,
    selectedCustomDayKey: Int?
): List<GallerySummary> {
    if (selectedCustomDayKey != null) {
        val zone = ZoneId.systemDefault()
        return items.filter { item ->
            matchesCustomHistoryDayKey(
                rawTimestampMs = timestampsById[item.id] ?: 0L,
                selectedDayKey = selectedCustomDayKey,
                zone = zone
            )
        }
    }
    if (dateFilter == HistoryDateFilter.ALL) return items
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    return items.filter { item ->
        matchesHistoryDateFilter(timestampsById[item.id] ?: 0L, dateFilter, zone, today)
    }
}

private fun groupHistoryByDate(
    items: List<GallerySummary>,
    timestampsById: Map<Int, Long>
): List<HistoryDateSection> {
    if (items.isEmpty()) return emptyList()
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    val yesterday = today.minusDays(1)
    val weekStart = today.minusDays(6)
    val currentMonth = YearMonth.from(today)

    val sortedItems = items.sortedByDescending { item ->
        HistoryPruningPolicy.normalizeEpochMillis(timestampsById[item.id] ?: 0L)
    }

    val todayList = ArrayList<GallerySummary>()
    val yesterdayList = ArrayList<GallerySummary>()
    val weekList = ArrayList<GallerySummary>()
    val earlierThisMonthList = ArrayList<GallerySummary>()
    val monthlyLists = LinkedHashMap<YearMonth, MutableList<GallerySummary>>()
    val longTimeAgoList = ArrayList<GallerySummary>()

    for (item in sortedItems) {
        val ts = HistoryPruningPolicy.normalizeEpochMillis(timestampsById[item.id] ?: 0L)
        if (ts <= MIN_PLAUSIBLE_HISTORY_MS) {
            longTimeAgoList.add(item)
            continue
        }
        val date = runCatching { Instant.ofEpochMilli(ts).atZone(zone).toLocalDate() }.getOrNull()
        if (date == null) {
            longTimeAgoList.add(item)
            continue
        }
        when {
            !date.isBefore(today) -> todayList.add(item)
            !date.isBefore(yesterday) -> yesterdayList.add(item)
            !date.isBefore(weekStart) -> weekList.add(item)
            YearMonth.from(date) == currentMonth -> earlierThisMonthList.add(item)
            else -> {
                val ym = YearMonth.from(date)
                monthlyLists.getOrPut(ym) { ArrayList() }.add(item)
            }
        }
    }

    val out = ArrayList<HistoryDateSection>(6 + monthlyLists.size)
    if (todayList.isNotEmpty()) out.add(HistoryDateSection("today", "Today", todayList))
    if (yesterdayList.isNotEmpty()) out.add(HistoryDateSection("yesterday", "Yesterday", yesterdayList))
    if (weekList.isNotEmpty()) out.add(HistoryDateSection("week", "This Week", weekList))
    if (earlierThisMonthList.isNotEmpty()) {
        out.add(HistoryDateSection("earlier_this_month", "Earlier This Month", earlierThisMonthList))
    }
    val sortedMonths = monthlyLists.keys.sortedDescending()
    for (ym in sortedMonths) {
        val bucket = monthlyLists[ym].orEmpty()
        if (bucket.isNotEmpty()) {
            out.add(
                HistoryDateSection(
                    key = "month_${ym.year}_${ym.monthValue}",
                    title = ym.format(HISTORY_MONTH_FORMATTER),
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

    private val _readingScrollCommand = MutableStateFlow(ScrollTopCommand())
    val readingScrollCommand: StateFlow<ScrollTopCommand> = _readingScrollCommand.asStateFlow()

    private val _randomScrollCommand = MutableStateFlow(ScrollTopCommand())
    val randomScrollCommand: StateFlow<ScrollTopCommand> = _randomScrollCommand.asStateFlow()

    private val _cachedReadingTimestamped = MutableStateFlow<List<TimestampedGallerySummary>>(emptyList())
    val cachedReadingTimestamped: StateFlow<List<TimestampedGallerySummary>> = _cachedReadingTimestamped.asStateFlow()

    private val _hasLoadedReadingOnce = MutableStateFlow(false)
    val hasLoadedReadingOnceState: StateFlow<Boolean> = _hasLoadedReadingOnce.asStateFlow()

    val hasLoadedReadingOnce: Boolean
        get() = _hasLoadedReadingOnce.value

    private var cachedReadingSearchQuery: String = ""
    private var cachedReadingSearchResults: List<GallerySummary> = emptyList()
    private var cachedRandomSearchQuery: String = ""
    private var cachedRandomSearchResults: List<GallerySummary> = emptyList()

    fun updateCachedReadingHistory(items: List<TimestampedGallerySummary>) {
        _cachedReadingTimestamped.value = items
        _hasLoadedReadingOnce.value = true
    }

    fun getCachedSearchResults(isRandom: Boolean, query: String): List<GallerySummary>? {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return null
        return if (isRandom) {
            cachedRandomSearchResults.takeIf { cachedRandomSearchQuery == trimmed }
        } else {
            cachedReadingSearchResults.takeIf { cachedReadingSearchQuery == trimmed }
        }
    }

    fun updateCachedSearchResults(isRandom: Boolean, query: String, results: List<GallerySummary>) {
        val trimmed = query.trim()
        if (isRandom) {
            cachedRandomSearchQuery = trimmed
            cachedRandomSearchResults = results
        } else {
            cachedReadingSearchQuery = trimmed
            cachedReadingSearchResults = results
        }
    }

    fun requestScrollTop(isRandom: Boolean, mode: ScrollTopDispatchMode = ScrollTopDispatchMode.SNAP) {
        if (isRandom) {
            _randomScrollCommand.value = randomScrollTracker.nextCommand(mode)
        } else {
            _readingScrollCommand.value = readingScrollTracker.nextCommand(mode)
        }
    }
}

@Composable
fun HistoryScreen(
    container: MetaContainer,
    onBack: () -> Unit,
    onOpenGallery: (GallerySummary) -> Unit,
    onOpenGalleryById: (Int) -> Unit = {},
    onOpenReaderDirect: ((galleryId: Int, page: Int, localPath: String?) -> Unit)? = null,
    onOpenReadingInsights: (() -> Unit)? = null,
    onOpenRelated: ((galleryId: Int, title: String) -> Unit)? = null,
    onSearchOnlineQuery: ((String) -> Unit)? = null,
    onOpenManageTags: () -> Unit = {}
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val historyViewModel: HistoryViewModel = viewModel()
    val readingScrollCommand by historyViewModel.readingScrollCommand.collectAsState()
    val randomScrollCommand by historyViewModel.randomScrollCommand.collectAsState()
    val settings by container.settingsStore.state.collectAsState()
    val localCovers by container.localLibraryIndex.coverPathsById.collectAsState()
    val isSessionLocked by container.isSessionLocked.collectAsState()
    val resumeById by container.resumePagesById.collectAsState()
    val randomItems by container.randomHistoryStore.items.collectAsState()
    val scope = rememberCoroutineScope()
    val flyingArcController = remember { LucianFlyingArcController() }
    val undoController = rememberLucianUndoController(
        statusFeedback = container.statusFeedback
    )
    val navBarBottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val historyBottomClearance = navBarBottomInset + 21.dp
    val coverBoundsByKey = remember { HashMap<String, Rect>() }
    var pendingBatchDeleteSnapshots by remember { mutableStateOf<List<HistoryCoverArcSnapshot>>(emptyList()) }
    val pendingHiddenKeys = remember(undoController) {
        derivedStateOf<Set<String>> {
            val keys = undoController.hiddenKeys
            if (keys.isEmpty()) emptySet() else keys.filterTo(HashSet()) { it.startsWith("hist:") }
        }
    }.value
    val exitingKeys = remember(undoController) {
        derivedStateOf<Set<String>> {
            val keys = undoController.exitingKeys
            if (keys.isEmpty()) emptySet() else keys.filterTo(HashSet()) { it.startsWith("hist:") }
        }
    }.value
    val restoredKeys = remember(undoController) {
        derivedStateOf<Set<String>> {
            val keys = undoController.restoredBounceKeys
            if (keys.isEmpty()) emptySet() else keys.filterTo(HashSet()) { it.startsWith("hist:") }
        }
    }.value
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val columns = (if (isLandscape) settings.colLandHistory.coerceIn(1, 8) else settings.colPortHistory.coerceIn(1, 6))

    var viewModeName by rememberSaveable { mutableStateOf(HistoryViewMode.READING.name) }
    val viewMode = remember(viewModeName) {
        HistoryViewMode.entries.firstOrNull { it.name == viewModeName } ?: HistoryViewMode.READING
    }
    var dateFilterName by rememberSaveable { mutableStateOf(HistoryDateFilter.ALL.name) }
    val dateFilter = remember(dateFilterName) {
        HistoryDateFilter.entries.firstOrNull { it.name == dateFilterName } ?: HistoryDateFilter.ALL
    }
    var selectedCustomDayKey by rememberSaveable { mutableStateOf<Int?>(null) }
    var showDatePickerSheet by remember { mutableStateOf(false) }
    val readingTimestamped by historyViewModel.cachedReadingTimestamped.collectAsState()
    val loadedOnce by historyViewModel.hasLoadedReadingOnceState.collectAsState()
    val readingItems = remember(readingTimestamped) { readingTimestamped.map { it.summary } }
    val readingTimestampsById = remember(readingTimestamped) {
        readingTimestamped.associate { it.summary.id to HistoryPruningPolicy.normalizeEpochMillis(it.timestampMs) }
    }
    val randomTimestampsById = remember(randomItems) {
        randomItems.associate { it.id to HistoryPruningPolicy.normalizeEpochMillis(it.rolledAtMs) }
    }

    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var searchFocusNonce by remember { mutableIntStateOf(0) }
    var searchedReading by remember {
        mutableStateOf(historyViewModel.getCachedSearchResults(isRandom = false, query = searchQuery).orEmpty())
    }
    var searchedRandom by remember {
        mutableStateOf(historyViewModel.getCachedSearchResults(isRandom = true, query = searchQuery).orEmpty())
    }
    var loading by remember { mutableStateOf(!loadedOnce) }
    var showColdShimmer by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var showBatchDeleteConfirm by remember { mutableStateOf(false) }
    var contextMenuTarget by remember { mutableStateOf<GalleryContextMenuTarget?>(null) }
    var showQuickFabMenu by remember { mutableStateOf(false) }
    var quickFabClipboardCode by remember { mutableStateOf<Int?>(null) }
    var quickFabBounds by remember { mutableStateOf(Rect.Zero) }
    var showJumpCodeDialog by remember { mutableStateOf(false) }
    var favIdsSnapshot by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var floatInRevealActive by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        favIdsSnapshot = runSuspendCatching { container.database.getAllFavoriteIds().toSet() }.getOrDefault(emptySet())
    }

    val selectionMode = selectedIds.isNotEmpty()
    var lastSelectedCount by remember { mutableIntStateOf(0) }
    if (selectedIds.isNotEmpty()) {
        lastSelectedCount = selectedIds.size
    }

    LaunchedEffect(selectionMode, contextMenuTarget, showDatePickerSheet) {
        if (selectionMode || contextMenuTarget != null || showDatePickerSheet) {
            showQuickFabMenu = false
        }
    }

    BackHandler(enabled = selectionMode || searchOpen) {
        if (selectionMode) {
            selectedIds = emptySet()
        } else {
            searchOpen = false
            searchQuery = ""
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
    val filteredReading = if (searchQuery.isBlank()) readingItems else searchedReading
    val filteredRandom = if (searchQuery.isBlank()) randomSummaries else searchedRandom

    suspend fun reloadReading(silentIfLoaded: Boolean = false) {
        if (!silentIfLoaded || !historyViewModel.hasLoadedReadingOnce) {
            loading = true
        }
        val loaded = container.database.getHistoryWithTimestamps(limit = 1000)
        val seen = HashSet<Int>(loaded.size)
        historyViewModel.updateCachedReadingHistory(loaded.filter { seen.add(it.summary.id) })
        loading = false
    }

    LaunchedEffect(Unit) { reloadReading(silentIfLoaded = true) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && historyViewModel.hasLoadedReadingOnce) {
                scope.launch {
                    val loaded = container.database.getHistoryWithTimestamps(limit = 1000)
                    val seen = HashSet<Int>(loaded.size)
                    historyViewModel.updateCachedReadingHistory(loaded.filter { seen.add(it.summary.id) })
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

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

    var committedReadingSearchQuery by remember { mutableStateOf("") }
    var committedRandomSearchQuery by remember { mutableStateOf("") }

    LaunchedEffect(readingItems, searchQuery) {
        val trimmed = searchQuery.trim()
        if (trimmed.isEmpty()) {
            searchedReading = readingItems
            committedReadingSearchQuery = ""
        } else {
            val hasWarmCache = historyViewModel.getCachedSearchResults(isRandom = false, query = trimmed) != null
            if (!hasWarmCache) {
                delay(90L)
            }
            val results = container.gallerySearchIndex.searchSummaries(
                corpusId = PascalGallerySearchIndex.CORPUS_HISTORY,
                query = trimmed,
                items = readingItems,
                limit = 500
            )
            searchedReading = results
            committedReadingSearchQuery = trimmed
            historyViewModel.updateCachedSearchResults(isRandom = false, query = trimmed, results = results)
        }
    }

    LaunchedEffect(randomSummaries, searchQuery) {
        val trimmed = searchQuery.trim()
        if (trimmed.isEmpty()) {
            searchedRandom = randomSummaries
            committedRandomSearchQuery = ""
        } else {
            val hasWarmCache = historyViewModel.getCachedSearchResults(isRandom = true, query = trimmed) != null
            if (!hasWarmCache) {
                delay(90L)
            }
            val results = container.gallerySearchIndex.searchSummaries(
                corpusId = PascalGallerySearchIndex.CORPUS_RANDOM_HISTORY,
                query = trimmed,
                items = randomSummaries,
                limit = 500
            )
            searchedRandom = results
            committedRandomSearchQuery = trimmed
            historyViewModel.updateCachedSearchResults(isRandom = true, query = trimmed, results = results)
        }
    }

    val visibleReadingItems = remember(readingItems, pendingHiddenKeys) {
        if (pendingHiddenKeys.isEmpty()) {
            readingItems
        } else {
            readingItems.filterNot { "hist:${HistoryViewMode.READING.name}:${it.id}" in pendingHiddenKeys }
        }
    }
    val visibleRandomSummaries = remember(randomSummaries, pendingHiddenKeys) {
        if (pendingHiddenKeys.isEmpty()) {
            randomSummaries
        } else {
            randomSummaries.filterNot { "hist:${HistoryViewMode.RANDOM.name}:${it.id}" in pendingHiddenKeys }
        }
    }
    val visibleFilteredReading = remember(filteredReading, pendingHiddenKeys) {
        if (pendingHiddenKeys.isEmpty()) {
            filteredReading
        } else {
            filteredReading.filterNot { "hist:${HistoryViewMode.READING.name}:${it.id}" in pendingHiddenKeys }
        }
    }
    val visibleFilteredRandom = remember(filteredRandom, pendingHiddenKeys) {
        if (pendingHiddenKeys.isEmpty()) {
            filteredRandom
        } else {
            filteredRandom.filterNot { "hist:${HistoryViewMode.RANDOM.name}:${it.id}" in pendingHiddenKeys }
        }
    }

    val activeSourceItems = if (viewMode == HistoryViewMode.READING) visibleReadingItems else visibleRandomSummaries
    val activeTimestampsMap = if (viewMode == HistoryViewMode.READING) readingTimestampsById else randomTimestampsById
    val entryCountsByDayKey = remember(activeSourceItems, activeTimestampsMap) {
        val zone = ZoneId.systemDefault()
        val counts = HashMap<Int, Int>()
        for (item in activeSourceItems) {
            val normalized = HistoryPruningPolicy.normalizeEpochMillis(activeTimestampsMap[item.id] ?: 0L)
            if (normalized <= MIN_PLAUSIBLE_HISTORY_MS) continue
            val dayKey = runCatching { toLocalDayKey(normalized, zone) }.getOrNull() ?: continue
            counts[dayKey] = (counts[dayKey] ?: 0) + 1
        }
        counts
    }
    val rawSearchFiltered = if (viewMode == HistoryViewMode.READING) visibleFilteredReading else visibleFilteredRandom
    val activeDisplayedItems = remember(rawSearchFiltered, activeTimestampsMap, dateFilter, selectedCustomDayKey) {
        filterHistoryByDate(
            items = rawSearchFiltered,
            timestampsById = activeTimestampsMap,
            dateFilter = dateFilter,
            selectedCustomDayKey = selectedCustomDayKey
        )
    }
    val isFiltering = searchQuery.isNotBlank() || dateFilter != HistoryDateFilter.ALL || selectedCustomDayKey != null
    LaunchedEffect(floatInRevealActive, activeDisplayedItems.isNotEmpty()) {
        if (floatInRevealActive && activeDisplayedItems.isNotEmpty()) {
            delay(1200L)
            floatInRevealActive = false
        }
    }
    val dateFilterKey = remember(dateFilterName, selectedCustomDayKey) {
        selectedCustomDayKey?.let { "day_$it" } ?: dateFilterName
    }

    val readingGridState = rememberDeterministicGridState(
        tracker = historyViewModel.readingScrollTracker,
        command = readingScrollCommand,
        datasetVersion = Triple(committedReadingSearchQuery, dateFilterKey, filteredReading.firstOrNull()?.id)
    )
    val randomGridState = rememberDeterministicGridState(
        tracker = historyViewModel.randomScrollTracker,
        command = randomScrollCommand,
        datasetVersion = Triple(committedRandomSearchQuery, dateFilterKey, filteredRandom.firstOrNull()?.id)
    )

    var lastReadingFilterSnapKey by remember { mutableStateOf(Pair(committedReadingSearchQuery, dateFilterKey)) }
    LaunchedEffect(committedReadingSearchQuery, dateFilterKey) {
        val nextKey = Pair(committedReadingSearchQuery, dateFilterKey)
        if (nextKey != lastReadingFilterSnapKey) {
            lastReadingFilterSnapKey = nextKey
            historyViewModel.requestScrollTop(isRandom = false, mode = ScrollTopDispatchMode.SNAP)
        }
    }
    var lastRandomFilterSnapKey by remember { mutableStateOf(Pair(committedRandomSearchQuery, dateFilterKey)) }
    LaunchedEffect(committedRandomSearchQuery, dateFilterKey) {
        val nextKey = Pair(committedRandomSearchQuery, dateFilterKey)
        if (nextKey != lastRandomFilterSnapKey) {
            lastRandomFilterSnapKey = nextKey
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

    val backdropState = rememberContentBackdropState()

    CompositionLocalProvider(
        LocalFlyingArcController provides flyingArcController,
        LocalLucianUndoController provides undoController
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(fluent.canvas)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding()
                    .imePadding()
            ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .renderTopChromeAboveSharedCover(zIndex = 2f)
                .background(fluent.canvas)
                .chromeTapToDismissIfActive(
                    active = contextMenuTarget != null || showQuickFabMenu,
                    onDismiss = {
                        contextMenuTarget = null
                        showQuickFabMenu = false
                    }
                )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .animateTopChromeFade()
            ) {
                AnimatedContent(
                    targetState = selectionMode,
                    transitionSpec = {
                        if (reduceMotion) {
                            (fadeIn(tween(1)) togetherWith fadeOut(tween(1)))
                                .using(SizeTransform(clip = false))
                        } else {
                            (fadeIn(tween(200, easing = LucianMotionTokens.Ease)) +
                                slideInVertically(tween(220, easing = LucianMotionTokens.Ease)) { h ->
                                    if (targetState) -h / 3 else h / 3
                                } togetherWith
                                fadeOut(tween(140, easing = LucianMotionTokens.Ease)) +
                                slideOutVertically(tween(160, easing = LucianMotionTokens.Ease)) { h ->
                                    if (targetState) h / 3 else -h / 3
                                }).using(SizeTransform(clip = false))
                        }
                    },
                    label = "historyTopBarMode"
                ) { inSelectionMode ->
                    if (inSelectionMode) {
                        val displayedSelectedCount = if (selectedIds.isNotEmpty()) selectedIds.size else lastSelectedCount
                        FluentTopBar(
                            title = "$displayedSelectedCount selected",
                            onBack = { selectedIds = emptySet() },
                            actions = {
                                FluentIconButton(
                                    iconRes = R.drawable.ic_select_all,
                                    contentDescription = "Select all",
                                    onClick = {
                                        val allVisible = activeDisplayedItems.mapTo(LinkedHashSet()) { it.id }
                                        selectedIds = if (selectedIds.size == allVisible.size) emptySet() else allVisible
                                    }
                                )
                                FluentIconButton(
                                    iconRes = R.drawable.ic_delete,
                                    contentDescription = "Delete selected history",
                                    tint = fluent.danger,
                                    onClick = {
                                        val selectedGalleries = activeDisplayedItems.filter { it.id in selectedIds }
                                        val visibleSnapshots = selectedGalleries
                                            .mapNotNull { gallery ->
                                                val rect = coverBoundsByKey["${viewMode.name}:${gallery.id}"]
                                                    ?: return@mapNotNull null
                                                if (rect.width <= 1f || rect.height <= 1f) return@mapNotNull null
                                                val localCover = localCovers[gallery.id]?.takeIf { it.isNotEmpty() }
                                                HistoryCoverArcSnapshot(
                                                    rect = rect,
                                                    coverModel = localCover ?: gallery.thumbnailUrl,
                                                    isMasked = false
                                                )
                                            }
                                            .take(4)
                                        pendingBatchDeleteSnapshots = visibleSnapshots.ifEmpty {
                                            selectedGalleries.take(1).map { gallery ->
                                                val localCover = localCovers[gallery.id]?.takeIf { it.isNotEmpty() }
                                                HistoryCoverArcSnapshot(
                                                    rect = Rect.Zero,
                                                    coverModel = localCover ?: gallery.thumbnailUrl,
                                                    isMasked = false
                                                )
                                            }
                                        }
                                        showBatchDeleteConfirm = true
                                    }
                                )
                            }
                        )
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
                }

                FluentExpandableSection(
                    visible = selectionMode && (selectedIds.size >= 2 || activeSourceItems.isNotEmpty()),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val displayedSelectedCount = if (selectedIds.isNotEmpty()) selectedIds.size else lastSelectedCount
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "$displayedSelectedCount of ${activeDisplayedItems.size} visible",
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
                                    .clickable { showClearConfirm = true },
                                shape = RoundedCornerShape(10.dp),
                                color = fluent.surface,
                                border = BorderStroke(1.dp, fluent.danger.copy(alpha = 0.55f))
                            ) {
                                Text(
                                    text = "Clear…",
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

                val directJumpTarget = remember(searchOpen, selectionMode, searchQuery) {
                    if (searchOpen && !selectionMode) GalleryCodeJumpPolicy.parseJumpTarget(searchQuery) else null
                }
                DirectGalleryCodeBanner(
                    galleryId = directJumpTarget?.galleryId,
                    pageOneBased = directJumpTarget?.pageOneBased,
                    onOpenGalleryById = { id ->
                        val target = directJumpTarget ?: com.kana.meta.core.policy.GalleryCodeJumpTarget(galleryId = id)
                        if (!container.incognitoActive.value) {
                            container.searchHistoryStore.addSearch(
                                query = GalleryCodeJumpPolicy.formatHistoryToken(target),
                                keepHistory = settings.keepSearchHistory
                            )
                        }
                        val page = target.pageOneBased
                        if (page != null && page > 1 && onOpenReaderDirect != null) {
                            val localDir = container.localLibraryIndex.getRecord(target.galleryId)?.directory?.absolutePath
                            onOpenReaderDirect(target.galleryId, page, localDir)
                        } else {
                            onOpenGalleryById(id)
                        }
                    }
                )

                FluentExpandableSection(
                    visible = !selectionMode,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        val modeSegments = remember(visibleReadingItems.size, visibleRandomSummaries.size) {
                            listOf(
                                FluentTabSegment(
                                    key = "history_mode_reading",
                                    label = "Reading",
                                    badgeCount = visibleReadingItems.size.takeIf { it > 0 }
                                ),
                                FluentTabSegment(
                                    key = "history_mode_random",
                                    label = "Random",
                                    badgeCount = visibleRandomSummaries.size.takeIf { it > 0 }
                                )
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FluentSegmentedTabPill(
                                segments = modeSegments,
                                selectedIndex = if (viewMode == HistoryViewMode.READING) 0 else 1,
                                onSelectIndex = { idx ->
                                    viewModeName = if (idx == 0) {
                                        HistoryViewMode.READING.name
                                    } else {
                                        HistoryViewMode.RANDOM.name
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                scrollable = false,
                                compact = true
                            )
                            if (onOpenReadingInsights != null) {
                                FluentChip(
                                    label = "Insights",
                                    selected = false,
                                    onClick = onOpenReadingInsights
                                )
                            }
                        }

                        FluentExpandableSection(
                            visible = activeSourceItems.isNotEmpty() || selectedCustomDayKey != null,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            val pickDateLabel = remember(selectedCustomDayKey) {
                                formatHistoryPickerChipLabel(selectedCustomDayKey)
                            }
                            val dateSegments = remember(pickDateLabel) {
                                buildList {
                                    HistoryDateFilter.entries.forEach { pill ->
                                        add(
                                            FluentTabSegment(
                                                key = "hist_date_${pill.name}",
                                                label = pill.label
                                            )
                                        )
                                    }
                                    add(
                                        FluentTabSegment(
                                            key = "hist_date_pick",
                                            label = pickDateLabel
                                        )
                                    )
                                }
                            }
                            val selectedDateIndex = if (selectedCustomDayKey != null) {
                                HistoryDateFilter.entries.size
                            } else {
                                dateFilter.ordinal
                            }
                            FluentSegmentedTabPill(
                                segments = dateSegments,
                                selectedIndex = selectedDateIndex,
                                onSelectIndex = { idx ->
                                    if (idx >= HistoryDateFilter.entries.size) {
                                        showDatePickerSheet = true
                                    } else {
                                        selectedCustomDayKey = null
                                        dateFilterName = HistoryDateFilter.entries[idx].name
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 6.dp),
                                scrollable = true,
                                compact = true
                            )
                        }
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
        val activeTransitionKey = remember(viewMode, dateFilter, selectedCustomDayKey) {
            HistoryTransitionKey(
                mode = viewMode,
                dateFilter = dateFilter,
                customDayKey = selectedCustomDayKey
            )
        }
        DirectionalContentTransition(
            targetState = activeTransitionKey,
            orderSelector = { it.mode.ordinal * 20 + it.dateOrder },
            label = "historyModeContent",
            modifier = Modifier
                .fillMaxSize()
                .recordAndSoftenContentBackdrop(
                    backdropState = backdropState,
                    active = contextMenuTarget != null || showQuickFabMenu,
                    blurRadius = 6.dp,
                    canvasColor = fluent.canvas
                )
                .inlineSearchContentDismiss(
                    searchOpen = searchOpen && !selectionMode,
                    queryIsBlank = searchQuery.isBlank(),
                    onCollapseBlankSearch = { searchOpen = false }
                )
        ) { paneKey ->
            val mode = paneKey.mode
            val paneDateFilter = paneKey.dateFilter
            val paneCustomDayKey = paneKey.customDayKey
            val isActivePane = paneKey == activeTransitionKey
            val modeSourceItems = if (mode == HistoryViewMode.READING) visibleReadingItems else visibleRandomSummaries
            val modeCorpusId = if (mode == HistoryViewMode.READING) {
                PascalGallerySearchIndex.CORPUS_HISTORY
            } else {
                PascalGallerySearchIndex.CORPUS_RANDOM_HISTORY
            }
            val modeRawFiltered = if (mode == HistoryViewMode.READING) visibleFilteredReading else visibleFilteredRandom
            val timestampsMap = if (mode == HistoryViewMode.READING) readingTimestampsById else randomTimestampsById
            val displayed = remember(modeRawFiltered, timestampsMap, paneDateFilter, paneCustomDayKey) {
                filterHistoryByDate(
                    items = modeRawFiltered,
                    timestampsById = timestampsMap,
                    dateFilter = paneDateFilter,
                    selectedCustomDayKey = paneCustomDayKey
                )
            }
            val dateSections = remember(displayed, timestampsMap) {
                groupHistoryByDate(displayed, timestampsMap)
            }
            val paneIsFiltering = searchQuery.isNotBlank() || paneDateFilter != HistoryDateFilter.ALL || paneCustomDayKey != null

            when {
                mode == HistoryViewMode.READING && !loadedOnce && showColdShimmer -> {
                    FluentGalleryGridShimmer(columns = columns)
                }
                mode == HistoryViewMode.READING && !loadedOnce && loading -> {
                    Box(modifier = Modifier.fillMaxSize())
                }
                displayed.isEmpty() -> {
                    if (modeSourceItems.isNotEmpty() && paneIsFiltering) {
                        val trimmedQuery = searchQuery.trim()
                        val customDateFormatted = remember(paneCustomDayKey) {
                            paneCustomDayKey?.let(::formatHistoryPickerFullDate)
                        }
                        val customDateChipLabel = remember(paneCustomDayKey) {
                            paneCustomDayKey?.let(::formatHistoryPickerChipLabel)
                        }
                        val clearAllHistoryFilters: () -> Unit = {
                            floatInRevealActive = true
                            searchQuery = ""
                            selectedCustomDayKey = null
                            dateFilterName = HistoryDateFilter.ALL.name
                        }

                        val activeFilterChips = remember(
                            trimmedQuery,
                            paneDateFilter,
                            paneCustomDayKey,
                            customDateChipLabel
                        ) {
                            val chips = ArrayList<LucianActiveFilterChip>()
                            if (paneCustomDayKey != null) {
                                chips.add(
                                    LucianActiveFilterChip(
                                        key = "hist_custom_date_$paneCustomDayKey",
                                        label = "Date: ${customDateChipLabel ?: "Selected"}",
                                        onRemove = {
                                            floatInRevealActive = true
                                            selectedCustomDayKey = null
                                            dateFilterName = HistoryDateFilter.ALL.name
                                        }
                                    )
                                )
                            } else if (paneDateFilter != HistoryDateFilter.ALL) {
                                chips.add(
                                    LucianActiveFilterChip(
                                        key = "hist_preset_date_${paneDateFilter.name}",
                                        label = paneDateFilter.label,
                                        onRemove = {
                                            floatInRevealActive = true
                                            dateFilterName = HistoryDateFilter.ALL.name
                                        }
                                    )
                                )
                            }
                            if (trimmedQuery.isNotEmpty()) {
                                val clauses = OnlineQueryCompiler.splitRemovableQueryClauses(trimmedQuery)
                                if (clauses.isNotEmpty()) {
                                    clauses.forEachIndexed { idx, clause ->
                                        chips.add(
                                            LucianActiveFilterChip(
                                                key = "hist_q_${idx}_${clause.rawClause}",
                                                label = clause.displayLabel,
                                                onRemove = {
                                                    floatInRevealActive = true
                                                    searchQuery = clause.remainingQuery
                                                }
                                            )
                                        )
                                    }
                                } else {
                                    chips.add(
                                        LucianActiveFilterChip(
                                            key = "hist_query_all",
                                            label = "\"$trimmedQuery\"",
                                            onRemove = {
                                                floatInRevealActive = true
                                                searchQuery = ""
                                            }
                                        )
                                    )
                                }
                            }
                            chips
                        }

                        var looseningSuggestions by remember(
                            mode,
                            trimmedQuery,
                            paneDateFilter,
                            paneCustomDayKey,
                            modeSourceItems.size
                        ) { mutableStateOf<List<LucianFilterLooseningSuggestion>>(emptyList()) }
                        var typoSuggestion by remember(
                            mode,
                            trimmedQuery,
                            paneDateFilter,
                            paneCustomDayKey,
                            modeSourceItems.size
                        ) { mutableStateOf<Pair<String, String>?>(null) }

                        LaunchedEffect(
                            mode,
                            modeSourceItems,
                            modeRawFiltered,
                            timestampsMap,
                            trimmedQuery,
                            paneDateFilter,
                            paneCustomDayKey
                        ) {
                            val computed = withContext(Dispatchers.Default) {
                                val candidates = ArrayList<LucianFilterLooseningSuggestion>()
                                if (paneCustomDayKey != null && modeRawFiltered.isNotEmpty()) {
                                    candidates.add(
                                        LucianFilterLooseningSuggestion(
                                            key = "drop_hist_custom_date_$paneCustomDayKey",
                                            filterLabel = customDateChipLabel ?: "Selected Date",
                                            predictedCount = modeRawFiltered.size,
                                            onApply = {
                                                floatInRevealActive = true
                                                selectedCustomDayKey = null
                                                dateFilterName = HistoryDateFilter.ALL.name
                                            }
                                        )
                                    )
                                } else if (paneDateFilter != HistoryDateFilter.ALL && modeRawFiltered.isNotEmpty()) {
                                    candidates.add(
                                        LucianFilterLooseningSuggestion(
                                            key = "drop_hist_preset_${paneDateFilter.name}",
                                            filterLabel = paneDateFilter.label,
                                            predictedCount = modeRawFiltered.size,
                                            onApply = {
                                                floatInRevealActive = true
                                                dateFilterName = HistoryDateFilter.ALL.name
                                            }
                                        )
                                    )
                                }

                                var addedClauseMatch = false
                                if (trimmedQuery.isNotEmpty()) {
                                    val clauses = OnlineQueryCompiler.splitRemovableQueryClauses(trimmedQuery)
                                    if (clauses.isNotEmpty()) {
                                        clauses.forEachIndexed { idx, clause ->
                                            val searched = container.gallerySearchIndex.searchSummaries(
                                                corpusId = modeCorpusId,
                                                query = clause.remainingQuery,
                                                items = modeSourceItems,
                                                limit = 1000
                                            )
                                            val dateCount = filterHistoryByDate(
                                                items = searched,
                                                timestampsById = timestampsMap,
                                                dateFilter = paneDateFilter,
                                                selectedCustomDayKey = paneCustomDayKey
                                            ).size
                                            if (dateCount > 0) {
                                                addedClauseMatch = true
                                                candidates.add(
                                                    LucianFilterLooseningSuggestion(
                                                        key = "drop_hist_q_${idx}_${clause.rawClause}",
                                                        filterLabel = clause.displayLabel,
                                                        predictedCount = dateCount,
                                                        onApply = {
                                                            floatInRevealActive = true
                                                            searchQuery = clause.remainingQuery
                                                        }
                                                    )
                                                )
                                            }
                                        }
                                    }
                                    if (!addedClauseMatch) {
                                        val withoutQueryCount = filterHistoryByDate(
                                            items = modeSourceItems,
                                            timestampsById = timestampsMap,
                                            dateFilter = paneDateFilter,
                                            selectedCustomDayKey = paneCustomDayKey
                                        ).size
                                        if (withoutQueryCount > 0) {
                                            candidates.add(
                                                LucianFilterLooseningSuggestion(
                                                    key = "drop_hist_query_all",
                                                    filterLabel = "\"$trimmedQuery\"",
                                                    predictedCount = withoutQueryCount,
                                                    onApply = {
                                                        floatInRevealActive = true
                                                        searchQuery = ""
                                                    }
                                                )
                                            )
                                        }
                                    }
                                }

                                var resolvedTypo: Pair<String, String>? = null
                                if (trimmedQuery.isNotEmpty()) {
                                    val recovery = runSuspendCatching {
                                        OnlineQueryCompiler.buildZeroResultRecovery(
                                            rawQuery = trimmedQuery,
                                            tagSearchIndex = container.tagSearchIndex,
                                            limit = 4
                                        )
                                    }.getOrNull()
                                    if (recovery != null) {
                                        val typoCandidates = LinkedHashSet<String>()
                                        recovery.combinedQuery?.compiledQuery?.let { typoCandidates.add(it) }
                                        recovery.suggestedTags.forEach { typoCandidates.add(it.name) }
                                        for (cand in typoCandidates) {
                                            if (cand.equals(trimmedQuery, ignoreCase = true)) continue
                                            val searched = container.gallerySearchIndex.searchSummaries(
                                                corpusId = modeCorpusId,
                                                query = cand,
                                                items = modeSourceItems,
                                                limit = 1000
                                            )
                                            val dateCount = filterHistoryByDate(
                                                items = searched,
                                                timestampsById = timestampsMap,
                                                dateFilter = paneDateFilter,
                                                selectedCustomDayKey = paneCustomDayKey
                                            ).size
                                            if (dateCount > 0) {
                                                resolvedTypo = "Did you mean \"$cand\"? ($dateCount)" to cand
                                                break
                                            }
                                        }
                                    }
                                }

                                val topTwo = candidates
                                    .filter { (it.predictedCount ?: 0) > 0 }
                                    .sortedByDescending { it.predictedCount ?: 0 }
                                    .take(2)
                                topTwo to resolvedTypo
                            }
                            looseningSuggestions = computed.first
                            typoSuggestion = computed.second
                        }

                        val headline = if (paneCustomDayKey != null) {
                            "No history on ${customDateFormatted ?: "selected date"}"
                        } else {
                            "No matching history"
                        }
                        val subtitle = when {
                            looseningSuggestions.isNotEmpty() ->
                                "0 of ${modeSourceItems.size} entries match. Remove one filter to reveal matches."
                            paneCustomDayKey != null && trimmedQuery.isNotEmpty() ->
                                "No entries match \"$trimmedQuery\" on ${customDateFormatted ?: "this date"}."
                            paneCustomDayKey != null ->
                                "Try picking another date with an activity dot or clear the date filter."
                            else ->
                                "Try a different date range, title, artist, tag, or #ID."
                        }
                        LucianEmptySearchRecovery(
                            headline = headline,
                            subtitle = subtitle,
                            modifier = Modifier.fillMaxSize(),
                            activeFilters = activeFilterChips,
                            looseningSuggestions = looseningSuggestions,
                            typoSuggestionLabel = typoSuggestion?.first,
                            onApplyTypoSuggestion = typoSuggestion?.second?.let { suggested ->
                                {
                                    floatInRevealActive = true
                                    searchQuery = suggested
                                }
                            },
                            fallbackActionLabel = "Clear Filters",
                            onFallbackAction = clearAllHistoryFilters,
                            secondaryActionLabel = "Pick Another Date",
                            onSecondaryAction = { showDatePickerSheet = true },
                            onResetFilters = if (activeFilterChips.size >= 2) clearAllHistoryFilters else null,
                            bottomPadding = 72.dp
                        )
                    } else {
                        FluentEmptyState(
                            title = if (mode == HistoryViewMode.READING) "No reading history" else "No random rolls yet",
                            subtitle = if (mode == HistoryViewMode.READING) {
                                "Galleries you read are logged here automatically in chronological order."
                            } else {
                                "Galleries rolled from the Random button or Shuffle FAB appear here separately."
                            },
                            emptyKind = FluentEmptyKind.SEARCH_TAGS_HISTORY
                        )
                    }
                }
                else -> {
                    val gridState = if (isActivePane) {
                        if (mode == HistoryViewMode.READING) readingGridState else randomGridState
                    } else {
                        val tracker = if (mode == HistoryViewMode.READING) {
                            historyViewModel.readingScrollTracker
                        } else {
                            historyViewModel.randomScrollTracker
                        }
                        rememberLazyGridState(
                            initialFirstVisibleItemIndex = tracker.currentIndex,
                            initialFirstVisibleItemScrollOffset = tracker.currentOffset
                        )
                    }
                    val nowMs = remember(displayed, timestampsMap) { System.currentTimeMillis() }
                    Box(modifier = Modifier.fillMaxSize()) {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(columns),
                            state = gridState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 88.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            var runningCardOffset = 0
                            dateSections.forEach { sec ->
                                val sectionBaseIndex = runningCardOffset
                                runningCardOffset += sec.items.size
                                item(
                                    key = "${mode.name}_sec_${sec.key}",
                                    span = { GridItemSpan(maxLineSpan) },
                                    contentType = "history_date_header"
                                ) {
                                    val headerPlacementModifier = if (reduceMotion) {
                                        Modifier
                                    } else {
                                        Modifier.animateItem(
                                            fadeInSpec = tween(durationMillis = 220, easing = LucianMotionTokens.Ease),
                                            placementSpec = HistorySiblingPlacementSpec,
                                            fadeOutSpec = null
                                        )
                                    }
                                    Row(
                                        modifier = headerPlacementModifier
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
                                ) { secItemIdx, gallery ->
                                    val globalIdx = sectionBaseIndex + secItemIdx
                                    val itemUndoKey = "hist:${mode.name}:${gallery.id}"
                                    val coverBoundKey = "${mode.name}:${gallery.id}"
                                    val localCover = localCovers[gallery.id]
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
                                    val cardPlacementModifier = if (reduceMotion) {
                                        Modifier
                                    } else {
                                        Modifier.animateItem(
                                            fadeInSpec = if (itemUndoKey in restoredKeys) {
                                                null
                                            } else {
                                                tween(durationMillis = 220, easing = LucianMotionTokens.Ease)
                                            },
                                            placementSpec = HistorySiblingPlacementSpec,
                                            fadeOutSpec = null
                                        )
                                    }
                                    FluentGalleryCard(
                                        gallery = gallery,
                                        modifier = cardPlacementModifier
                                            .lucianUndoableItemMotion(
                                                itemKey = itemUndoKey,
                                                exitingKeys = exitingKeys,
                                                restoredBounceKeys = restoredKeys
                                            )
                                            .lucianStaggeredFloatIn(
                                                index = globalIdx,
                                                enabled = floatInRevealActive && globalIdx <= 8
                                            ),
                                        coverModifier = Modifier.onGloballyPositioned { coords ->
                                            if (coords.isAttached && isActivePane) {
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
                                        enableSharedCover = isActivePane && !selectionMode,
                                        enableSelection = true,
                                        selectionMode = selectionMode,
                                        selected = isSelected,
                                        isDownloaded = localCover != null,
                                        localCoverPath = localCover?.takeIf { it.isNotEmpty() },
                                        resumePage = savedResume,
                                        subtitleMeta = relBadge,
                                        isHiddenForPeek = isActivePane && (backdropState.isPeekingCard(gallery.id) || contextMenuTarget?.matchesCard(gallery.id) == true),
                                        onResumeClick = if (onOpenReaderDirect != null) {
                                            {
                                                if (isActivePane) {
                                                    val lp = container.localLibraryIndex.getRecord(gallery.id)?.directory?.absolutePath
                                                        ?: gallery.localFolderPath
                                                    onOpenReaderDirect(gallery.id, savedResume.coerceAtLeast(1), lp)
                                                }
                                            }
                                        } else null,
                                        onClick = {
                                            if (isActivePane) {
                                                if (selectionMode) {
                                                    toggleSelection(gallery.id)
                                                } else {
                                                    onOpenGallery(gallery)
                                                }
                                            }
                                        },
                                        onLongClickWithBounds = if (!selectionMode) {
                                            { bounds ->
                                                if (isActivePane) {
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    val lp = container.localLibraryIndex.getRecord(gallery.id)?.directory?.absolutePath
                                                        ?: gallery.localFolderPath
                                                    contextMenuTarget = GalleryContextMenuTarget(
                                                        gallery = gallery,
                                                        anchorBoundsInRoot = bounds,
                                                        localPath = lp,
                                                        isDownloaded = localCover != null,
                                                        localCoverPath = localCover?.takeIf { it.isNotEmpty() },
                                                        isFavorite = gallery.id in favIdsSnapshot,
                                                        resumePage = savedResume,
                                                        canSelectMultiple = true,
                                                        onSelectMultiple = { toggleSelection(gallery.id) },
                                                        showTitles = settings.showTitles,
                                                        subtitleMeta = relBadge,
                                                        destructiveLabel = "Remove from History",
                                                        onDestructiveActionWithCoverRect = { fallbackCoverRect ->
                                                            val snappedRect = coverBoundsByKey[coverBoundKey]
                                                                ?.takeIf { it.width > 1f && it.height > 1f }
                                                                ?: fallbackCoverRect
                                                            val arcCover = localCover?.takeIf { it.isNotEmpty() }
                                                                ?: gallery.thumbnailUrl
                                                            flyingArcController.launchArc(
                                                                sourceRectInRoot = snappedRect,
                                                                coverModel = arcCover,
                                                                isMasked = false,
                                                                targetKind = FlyingArcTargetKind.DELETE_TRASH
                                                            )
                                                            val modeLabel = if (mode == HistoryViewMode.READING) {
                                                                "reading history"
                                                            } else {
                                                                "random history"
                                                            }
                                                            val description = gallery.title.takeIf { it.isNotBlank() }
                                                                ?.let { "Removed \"$it\"" }
                                                                ?: "Removed from $modeLabel"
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
                                            }
                                        } else null,
                                        onLongClick = if (selectionMode) {
                                            {
                                                if (isActivePane) {
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    toggleSelection(gallery.id)
                                                    fillSelectionRange()
                                                }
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
        val activeHistoryTracker = if (viewMode == HistoryViewMode.READING) {
            historyViewModel.readingScrollTracker
        } else {
            historyViewModel.randomScrollTracker
        }
        LucianBackToTopButton(
            visible = activeHistoryTracker.isScrolledDown &&
                !selectionMode &&
                !searchOpen &&
                !showQuickFabMenu &&
                !backdropState.isOverlayMounted &&
                contextMenuTarget == null &&
                !isSessionLocked,
            progressProvider = { activeHistoryTracker.scrollProgress },
            onClick = {
                historyViewModel.requestScrollTop(
                    isRandom = viewMode == HistoryViewMode.RANDOM,
                    mode = ScrollTopDispatchMode.ANIMATE
                )
            },
            isScrollingProvider = { activeHistoryTracker.isScrollInProgress },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 21.dp, bottom = 82.dp)
        )
        FloatingMonetActionButton(
            visible = !selectionMode && !backdropState.isOverlayMounted && contextMenuTarget == null,
            iconRes = if (searchOpen) R.drawable.ic_close else R.drawable.ic_search,
            contentDescription = if (searchOpen) "Close history search" else "Search history",
            onClick = {
                if (searchOpen) {
                    searchOpen = false
                    searchQuery = ""
                } else {
                    searchOpen = true
                    searchFocusNonce++
                }
            },
            onLongClickWithBounds = { fabBounds ->
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                quickFabClipboardCode = readSafeClipboardGalleryCode(context)
                quickFabBounds = fabBounds
                showQuickFabMenu = true
            },
            hiddenForOverlay = showQuickFabMenu,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 16.dp, bottom = 16.dp)
        )
        GalleryContextMenuOverlay(
            target = contextMenuTarget,
            backdropState = backdropState,
            container = container,
            onDismiss = { contextMenuTarget = null },
            onReadNow = { gId, page, lp ->
                onOpenReaderDirect?.invoke(gId, page, lp)
            },
            onOpenDetail = { g -> onOpenGallery(g) },
            onFindSimilar = onOpenRelated,
            onSearchArtist = if (onSearchOnlineQuery != null) {
                { q, _ -> onSearchOnlineQuery(q) }
            } else null,
            onFavoriteChanged = { gId, nowFav ->
                favIdsSnapshot = if (nowFav) favIdsSnapshot + gId else favIdsSnapshot - gId
            }
        )
        QuickSearchFabMenuOverlay(
            visible = showQuickFabMenu,
            backdropState = backdropState,
            clipboardCode = quickFabClipboardCode,
            onDismiss = { showQuickFabMenu = false },
            onOpenFilterTags = onOpenManageTags,
            onOpenHistory = {
                historyViewModel.requestScrollTop(
                    isRandom = viewMode == HistoryViewMode.RANDOM,
                    mode = ScrollTopDispatchMode.ANIMATE
                )
            },
            onOpenCodeDialog = { showJumpCodeDialog = true },
            fabBoundsInRoot = quickFabBounds,
            isSessionLocked = isSessionLocked
        )
        }
            }

            LucianUndoPillHost(
                controller = undoController,
                bottomPadding = historyBottomClearance,
                modifier = Modifier.zIndex(11f)
            )

            LucianArcFeedbackOverlay(
                controller = flyingArcController,
                bottomClearanceDp = historyBottomClearance,
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(12f)
            )
        }
    }

    LucianHistoryDatePickerSheet(
        visible = showDatePickerSheet,
        selectedDayKey = selectedCustomDayKey,
        entryCountsByDayKey = entryCountsByDayKey,
        onSelectDayKey = { dayKey ->
            selectedCustomDayKey = dayKey
            dateFilterName = HistoryDateFilter.ALL.name
        },
        onDismiss = { showDatePickerSheet = false }
    )

    JumpToGalleryCodeDialog(
        visible = showJumpCodeDialog,
        initialCode = quickFabClipboardCode,
        onDismiss = { showJumpCodeDialog = false },
        onOpenGalleryById = { code -> onOpenGalleryById(code) },
        isSessionLocked = isSessionLocked,
        container = container
    )

    if (showBatchDeleteConfirm && selectedIds.isNotEmpty()) {
        val isReading = viewMode == HistoryViewMode.READING
        val count = selectedIds.size
        ConfirmActionSheet(
            title = if (isReading) "Delete Selected Reading History" else "Delete Selected Random History",
            message = "Remove $count selected ${if (count == 1) "entry" else "entries"} from ${if (isReading) "reading" else "random"} history?",
            confirmLabel = "Delete ($count)",
            destructive = true,
            onDismiss = {
                showBatchDeleteConfirm = false
                pendingBatchDeleteSnapshots = emptyList()
            },
            onConfirm = {
                val modeAtConfirm = viewMode
                val isReadingAtConfirm = modeAtConfirm == HistoryViewMode.READING
                val idsToRemove = selectedIds
                val snapshots = pendingBatchDeleteSnapshots
                showBatchDeleteConfirm = false
                pendingBatchDeleteSnapshots = emptyList()
                selectedIds = emptySet()
                if (snapshots.isNotEmpty()) {
                    val first = snapshots.first()
                    flyingArcController.launchArc(
                        sourceRectInRoot = first.rect,
                        coverModel = first.coverModel,
                        isMasked = first.isMasked,
                        targetKind = FlyingArcTargetKind.DELETE_TRASH
                    )
                    if (snapshots.size > 1) {
                        scope.launch {
                            for (idx in 1 until snapshots.size) {
                                delay(55L)
                                val snap = snapshots[idx]
                                flyingArcController.launchArc(
                                    sourceRectInRoot = snap.rect,
                                    coverModel = snap.coverModel,
                                    isMasked = snap.isMasked,
                                    targetKind = FlyingArcTargetKind.DELETE_TRASH
                                )
                            }
                        }
                    }
                }
                val itemKeys = idsToRemove.mapTo(LinkedHashSet(idsToRemove.size)) { id ->
                    "hist:${modeAtConfirm.name}:$id"
                }
                val modeLabel = if (isReadingAtConfirm) "reading history" else "random history"
                val description = "Removed ${idsToRemove.size} ${if (idsToRemove.size == 1) "entry" else "entries"} from $modeLabel"
                undoController.stageDelete(
                    scopeKey = "history_${modeAtConfirm.name}",
                    itemKeys = itemKeys,
                    description = description,
                    exitDelayMs = if (reduceMotion) 0L else 320L,
                    onUndo = {},
                    onCommit = {
                        if (isReadingAtConfirm) {
                            val latest = historyViewModel.cachedReadingTimestamped.value
                            historyViewModel.updateCachedReadingHistory(
                                latest.filterNot { it.summary.id in idsToRemove }
                            )
                            container.database.removeHistoryBatch(idsToRemove)
                        } else {
                            container.randomHistoryStore.removeBatch(idsToRemove)
                        }
                    }
                )
            }
        )
    }

    if (showClearConfirm) {
        val isReading = viewMode == HistoryViewMode.READING
        ConfirmActionSheet(
            title = if (isReading) "Clear Reading History" else "Clear Random Roll History",
            message = if (isReading) {
                "Remove all ${readingItems.size} reading history entries from Meta?"
            } else {
                "Remove all ${randomItems.size} rolled random entries? Your reading history will not be affected."
            },
            confirmLabel = "Clear All",
            destructive = true,
            onDismiss = { showClearConfirm = false },
            onConfirm = {
                selectedIds = emptySet()
                selectedCustomDayKey = null
                if (isReading) {
                    scope.launch {
                        container.database.clearHistory()
                        reloadReading(silentIfLoaded = false)
                    }
                } else {
                    container.randomHistoryStore.clearAll()
                }
            }
        )
    }
}
