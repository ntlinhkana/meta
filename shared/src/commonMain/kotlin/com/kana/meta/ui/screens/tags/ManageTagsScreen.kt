package com.kana.meta.ui.screens.tags

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.model.TagType
import com.kana.meta.core.policy.OnlineQueryCompiler
import com.kana.meta.core.policy.TagFilterPolicy
import com.kana.meta.core.util.runSuspendCatching
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.platform.PlatformIme
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.withLock
import com.kana.meta.resources.Res
import com.kana.meta.resources.ic_close
import com.kana.meta.resources.ic_delete
import com.kana.meta.resources.ic_search
import com.kana.meta.resources.ic_sort
import com.kana.meta.resources.ic_sort_by_alpha
import com.kana.meta.ui.components.ClipboardFeedbackHelper
import com.kana.meta.ui.components.ConfirmActionSheet
import com.kana.meta.ui.components.LucianActiveFilterChip
import com.kana.meta.ui.components.LucianEmptySearchRecovery
import com.kana.meta.ui.components.LucianFilterLooseningSuggestion
import com.kana.meta.ui.components.LucianTagChip
import com.kana.meta.ui.components.LucianTagChipState
import com.kana.meta.ui.components.lucianAnimateGridItem
import com.kana.meta.ui.components.FloatingMonetActionButton
import com.kana.meta.ui.components.FluentChip
import com.kana.meta.ui.components.FluentEmptyKind
import com.kana.meta.ui.components.FluentEmptyState
import com.kana.meta.ui.components.FluentGridFastScroller
import com.kana.meta.ui.components.FluentIconButton
import com.kana.meta.ui.components.FluentInlineSearchBar
import com.kana.meta.ui.components.FluentListRowShimmer
import com.kana.meta.ui.components.FluentSheetDragHandle
import com.kana.meta.ui.components.FluentSlider
import com.kana.meta.ui.components.FluentTopBar
import com.kana.meta.ui.components.JumpToGalleryCodeDialog
import com.kana.meta.ui.components.QuickSearchFabMenuOverlay
import com.kana.meta.ui.components.chromeTapToDismissIfActive
import com.kana.meta.ui.components.readSafeClipboardGalleryCode
import com.kana.meta.ui.components.recordAndSoftenContentBackdrop
import com.kana.meta.ui.components.rememberContentBackdropState
import com.kana.meta.ui.components.MetaIcons
import com.kana.meta.ui.components.inlineSearchContentDismiss
import com.kana.meta.ui.theme.LocalFluentColors
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile
import kotlin.math.roundToInt

private val TagCardShape = RoundedCornerShape(12.dp)
private val HomeFabShape = RoundedCornerShape(14.dp)

@Immutable
data class TagScopeTab(
    val scopeId: Int,
    val label: String,
    val type: TagType?
)

@Immutable
data class TagTabChunkState(
    val items: ImmutableList<Tag> = persistentListOf(),
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val hasMore: Boolean = true,
    val signature: TagFilterPolicy.QuerySignature? = null
)

class ManageTagsViewModel(
    private val container: MetaContainer
) : ViewModel() {
    private val _tabStates = MutableStateFlow<Map<Int, TagTabChunkState>>(emptyMap())
    val tabStates: StateFlow<Map<Int, TagTabChunkState>> = _tabStates.asStateFlow()

    private val _counts = MutableStateFlow(0 to 0)
    val counts: StateFlow<Pair<Int, Int>> = _counts.asStateFlow()

    private val stateLock = PlatformLock()
    private val inFlightOnlineRemovals = HashSet<Int>()
    private val _removingOnlineTagIds = MutableStateFlow<Set<Int>>(emptySet())
    val removingOnlineTagIds: StateFlow<Set<Int>> = _removingOnlineTagIds.asStateFlow()
    private val loadJobs = HashMap<Int, Job>()
    private val loadMoreJobs = HashMap<Int, Job>()
    private val inFlightSignatures = HashMap<Int, TagFilterPolicy.QuerySignature>()
    private val mutationMutex = Mutex()
    private var pendingLocalMutations: Int = 0
    private var resetGeneration: Int = 0
    @Volatile
    private var latestQuery: String = ""
    @Volatile
    private var latestSortByName: Boolean = false
    @Volatile
    private var latestMinCount: Int = 2
    @Volatile
    private var latestExactTagMatch: Boolean = false

    init {
        refreshCounts()
    }

    fun refreshCounts() {
        viewModelScope.launch {
            _counts.value = runSuspendCatching { container.database.getFilteredTagCounts() }.getOrDefault(0 to 0)
        }
    }

    fun ensureLoaded(
        tab: TagScopeTab,
        query: String,
        sortByName: Boolean,
        minCount: Int,
        revision: Int,
        exactTagMatch: Boolean,
        debounce: Boolean
    ) {
        latestQuery = query
        latestSortByName = sortByName
        latestMinCount = minCount
        latestExactTagMatch = exactTagMatch
        val signature = TagFilterPolicy.QuerySignature.create(
            rawQuery = query,
            scopeId = tab.scopeId,
            sortByName = sortByName,
            minCount = minCount,
            dataRevision = revision,
            exactMatch = exactTagMatch
        )
        val existing = _tabStates.value[tab.scopeId]
        val shouldSkip = stateLock.withLock {
            val activeLoad = loadJobs[tab.scopeId]
            !TagFilterPolicy.shouldReload(existing?.signature, signature) ||
                (activeLoad?.isActive == true && inFlightSignatures[tab.scopeId] == signature)
        }
        if (shouldSkip) {
            return
        }
        stateLock.withLock {
            loadJobs.remove(tab.scopeId)?.cancel()
            loadMoreJobs.remove(tab.scopeId)?.cancel()
            inFlightSignatures[tab.scopeId] = signature
        }
        val launched = viewModelScope.launch {
            try {
                if (debounce) {
                    val waitMs = TagFilterPolicy.resolveDebounceDelayMs(userTyping = query.isNotBlank())
                    if (waitMs > 0L) delay(waitMs)
                }
                _tabStates.update { map ->
                    val prev = map[tab.scopeId] ?: TagTabChunkState()
                    map + (tab.scopeId to prev.copy(loading = true, loadingMore = false))
                }
                val chunk = queryChunk(tab, query, sortByName, minCount, exactTagMatch, offset = 0)
                    .distinctBy { it.type.id to it.id }
                _tabStates.update { map ->
                    map + (tab.scopeId to TagTabChunkState(
                        items = chunk.toImmutableList(),
                        loading = false,
                        loadingMore = false,
                        hasMore = chunk.size >= TagFilterPolicy.PAGE_SIZE,
                        signature = signature
                    ))
                }
            } finally {
                stateLock.withLock {
                    if (inFlightSignatures[tab.scopeId] == signature) {
                        inFlightSignatures.remove(tab.scopeId)
                    }
                }
            }
        }
        stateLock.withLock {
            loadJobs[tab.scopeId] = launched
        }
    }

    fun loadMore(
        tab: TagScopeTab,
        query: String,
        sortByName: Boolean,
        minCount: Int,
        exactTagMatch: Boolean
    ) {
        val cur = _tabStates.value[tab.scopeId] ?: return
        if (cur.loading || cur.loadingMore || !cur.hasMore) return
        val expectedSignature = cur.signature ?: return
        val offset = cur.items.size
        _tabStates.update { map ->
            map + (tab.scopeId to cur.copy(loadingMore = true))
        }
        stateLock.withLock {
            loadMoreJobs.remove(tab.scopeId)?.cancel()
        }
        val launched = viewModelScope.launch {
            val extra = try {
                queryChunk(tab, query, sortByName, minCount, exactTagMatch, offset = offset)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                _tabStates.update { map ->
                    val latest = map[tab.scopeId] ?: return@update map
                    if (latest.signature != expectedSignature) map else map + (tab.scopeId to latest.copy(loadingMore = false))
                }
                return@launch
            }
            _tabStates.update { map ->
                val latest = map[tab.scopeId] ?: return@update map
                if (latest.signature != expectedSignature) {
                    return@update map
                }
                val merged = (latest.items + extra).distinctBy { it.type.id to it.id }.toImmutableList()
                map + (tab.scopeId to latest.copy(
                    items = merged,
                    loadingMore = false,
                    hasMore = extra.size >= TagFilterPolicy.PAGE_SIZE
                ))
            }
        }
        stateLock.withLock {
            loadMoreJobs[tab.scopeId] = launched
        }
    }

    private fun resolveLatestTagStatus(tab: TagScopeTab, tag: Tag): TagStatus {
        val snapshot = _tabStates.value
        val activeItems = snapshot[tab.scopeId]?.items
        if (activeItems != null) {
            val match = activeItems.firstOrNull { it.id == tag.id && it.type == tag.type }
            if (match != null) return match.status
        }
        for ((scopeId, state) in snapshot) {
            if (scopeId == TagFilterPolicy.SCOPE_ONLINE) continue
            val match = state.items.firstOrNull { it.id == tag.id && it.type == tag.type }
            if (match != null) return match.status
        }
        return tag.status
    }

    private fun advanceCategorySignatures(settledRev: Int) {
        val snapshot = _tabStates.value
        for ((scopeId, curState) in snapshot) {
            if (scopeId == TagFilterPolicy.SCOPE_APPLIED || scopeId == TagFilterPolicy.SCOPE_ONLINE) {
                continue
            }
            val curSig = curState.signature ?: continue
            val updatedSig = curSig.copy(dataRevision = settledRev)
            var canceledInFlight = false
            var hadActiveLoadMore = false
            stateLock.withLock {
                val inFlight = inFlightSignatures[scopeId]
                if (inFlight != null && inFlight == updatedSig) {
                    loadJobs.remove(scopeId)?.cancel()
                    inFlightSignatures.remove(scopeId)
                    canceledInFlight = true
                }
                loadMoreJobs.remove(scopeId)?.let { job ->
                    hadActiveLoadMore = job.isActive
                    job.cancel()
                }
            }
            _tabStates.update { map ->
                val cur = map[scopeId] ?: return@update map
                val sig = cur.signature ?: return@update map
                val nextSig = sig.copy(dataRevision = settledRev)
                map + (scopeId to cur.copy(
                    loading = if (canceledInFlight) false else cur.loading,
                    loadingMore = if (hadActiveLoadMore) false else cur.loadingMore,
                    signature = nextSig
                ))
            }
        }
    }

    fun toggleTagStatus(
        tab: TagScopeTab,
        tag: Tag,
        query: String,
        sortByName: Boolean,
        minCount: Int,
        exactTagMatch: Boolean,
        localRevision: Int = 0
    ) {
        latestQuery = query
        latestSortByName = sortByName
        latestMinCount = minCount
        latestExactTagMatch = exactTagMatch
        if (tab.scopeId == TagFilterPolicy.SCOPE_ONLINE) {
            val acquired = stateLock.withLock {
                if (inFlightOnlineRemovals.add(tag.id)) {
                    _removingOnlineTagIds.value = inFlightOnlineRemovals.toSet()
                    true
                } else {
                    false
                }
            }
            if (!acquired) return
            val myResetGen = stateLock.withLock { resetGeneration }
            viewModelScope.launch {
                try {
                    val res = try {
                        Result.success(container.api.updateOnlineBlacklist(tag.id, add = false))
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        Result.failure(t)
                    }
                    val ok = res.getOrDefault(false)
                    if (!ok) {
                        val err = res.exceptionOrNull()
                        val msg = if (err != null) {
                            NhentaiApi.friendlyErrorMessage(err, "Cannot update online blacklist. Check network or VPN.")
                        } else {
                            "Could not update online blacklist. Verify your nhentai session."
                        }
                        container.statusFeedback.show(msg, 2400L)
                        return@launch
                    }
                    var settledRev = container.tagFilterRevision.value.toInt() + localRevision
                    val writeJob = container.appScope.launch(start = CoroutineStart.UNDISPATCHED) {
                        mutationMutex.withLock {
                            withContext(Dispatchers.IO) {
                                runSuspendCatching { container.database.setOnlineTagBlacklisted(tag.id, false) }
                                container.notifyTagFiltersChangedSuspend()
                                settledRev = container.tagFilterRevision.value.toInt() + localRevision
                                advanceCategorySignatures(settledRev)
                            }
                        }
                    }
                    writeJob.join()
                    refreshCounts()
                    container.statusFeedback.show("Removed \"${tag.name}\" from online blacklist")
                    if (stateLock.withLock { resetGeneration } == myResetGen) {
                        ensureLoaded(
                            TagScopeTab(TagFilterPolicy.SCOPE_ONLINE, "Online", null),
                            latestQuery,
                            latestSortByName,
                            latestMinCount,
                            settledRev,
                            latestExactTagMatch,
                            debounce = false
                        )
                    }
                } finally {
                    stateLock.withLock {
                        inFlightOnlineRemovals.remove(tag.id)
                        _removingOnlineTagIds.value = inFlightOnlineRemovals.toSet()
                    }
                }
            }
            return
        }

        val myResetGen = stateLock.withLock { resetGeneration }
        val nextStatus = resolveLatestTagStatus(tab, tag).nextCycle()
        _tabStates.update { map ->
            val updatedMap = map.toMutableMap()
            for ((scopeId, state) in map) {
                if (scopeId == TagFilterPolicy.SCOPE_ONLINE) continue
                val idx = state.items.indexOfFirst { it.id == tag.id && it.type == tag.type }
                if (idx >= 0) {
                    val copied = state.items.toMutableList()
                    copied[idx] = copied[idx].copy(status = nextStatus)
                    updatedMap[scopeId] = state.copy(items = copied.toImmutableList())
                }
            }
            updatedMap
        }
        stateLock.withLock { pendingLocalMutations += 1 }
        container.appScope.launch(start = CoroutineStart.UNDISPATCHED) {
            mutationMutex.withLock {
                var settledRev = container.tagFilterRevision.value.toInt() + localRevision
                try {
                    withContext(Dispatchers.IO) {
                        runSuspendCatching { container.database.updateTagStatus(tag, nextStatus) }
                        container.notifyTagFiltersChangedSuspend()
                        settledRev = container.tagFilterRevision.value.toInt() + localRevision
                        advanceCategorySignatures(settledRev)
                    }
                } finally {
                    val shouldRefresh = stateLock.withLock {
                        pendingLocalMutations -= 1
                        pendingLocalMutations == 0 && resetGeneration == myResetGen
                    }
                    if (shouldRefresh) {
                        viewModelScope.launch {
                            refreshCounts()
                            ensureLoaded(
                                TagScopeTab(TagFilterPolicy.SCOPE_APPLIED, "Applied", null),
                                latestQuery,
                                latestSortByName,
                                latestMinCount,
                                settledRev,
                                latestExactTagMatch,
                                debounce = false
                            )
                        }
                    }
                }
            }
        }
    }

    fun resetAllLocalTags(
        activeTab: TagScopeTab,
        query: String,
        sortByName: Boolean,
        minCount: Int,
        exactTagMatch: Boolean,
        nextRevision: Int,
        onDone: () -> Unit
    ) {
        stateLock.withLock { resetGeneration += 1 }
        viewModelScope.launch {
            var settledRev = container.tagFilterRevision.value.toInt() + nextRevision
            val writeJob = container.appScope.launch(start = CoroutineStart.UNDISPATCHED) {
                mutationMutex.withLock {
                    withContext(Dispatchers.IO) {
                        runSuspendCatching { container.database.resetAllTagStatuses() }
                        container.notifyTagFiltersChangedSuspend()
                        settledRev = container.tagFilterRevision.value.toInt() + nextRevision
                    }
                }
            }
            writeJob.join()
            refreshCounts()
            stateLock.withLock {
                for (job in loadJobs.values) {
                    job.cancel()
                }
                loadJobs.clear()
                for (job in loadMoreJobs.values) {
                    job.cancel()
                }
                loadMoreJobs.clear()
                inFlightSignatures.clear()
            }
            _tabStates.value = emptyMap()
            ensureLoaded(activeTab, query, sortByName, minCount, settledRev, exactTagMatch, debounce = false)
            onDone()
        }
    }

    private suspend fun queryChunk(
        tab: TagScopeTab,
        query: String,
        sortByName: Boolean,
        minCount: Int,
        exactTagMatch: Boolean,
        offset: Int
    ): List<Tag> {
        val isFilteredScope = tab.scopeId == TagFilterPolicy.SCOPE_APPLIED ||
            tab.scopeId == TagFilterPolicy.SCOPE_ONLINE
        val trimmed = query.trim()
        val (qualifiedType, qualifiedTerm) = if (tab.type == null && !isFilteredScope) {
            OnlineQueryCompiler.parseManageTagsQualifier(trimmed)
        } else {
            null to trimmed
        }
        val effectiveType = qualifiedType ?: tab.type
        val effectiveTerm = qualifiedTerm
        if (!isFilteredScope && effectiveTerm.isNotEmpty()) {
            val maxFuzzyWindow = 200
            if (offset >= maxFuzzyWindow) {
                return emptyList()
            }
            val fetchLimit = if (exactTagMatch) maxFuzzyWindow else (offset + TagFilterPolicy.PAGE_SIZE).coerceAtMost(maxFuzzyWindow)
            val fuzzy = container.tagSearchIndex.searchTags(
                query = effectiveTerm,
                type = effectiveType,
                minCount = minCount,
                limit = fetchLimit
            )
            if (fuzzy.isNotEmpty() || container.tagSearchIndex.indexedCount > 0) {
                val filtered = if (exactTagMatch) TagFilterPolicy.filterExactOrPrefix(fuzzy, effectiveTerm) else fuzzy
                return filtered.drop(offset).take(TagFilterPolicy.PAGE_SIZE)
            }
        }
        val dbRows = container.database.queryTagsPaged(
            query = effectiveTerm,
            type = effectiveType,
            onlyApplied = tab.scopeId == TagFilterPolicy.SCOPE_APPLIED,
            onlyOnline = tab.scopeId == TagFilterPolicy.SCOPE_ONLINE,
            sortByName = sortByName,
            minCount = if (isFilteredScope) 0 else minCount,
            limit = TagFilterPolicy.PAGE_SIZE,
            offset = offset
        )
        return if (exactTagMatch && effectiveTerm.isNotEmpty()) {
            TagFilterPolicy.filterExactOrPrefix(dbRows, effectiveTerm)
        } else {
            dbRows
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManageTagsScreen(
    container: MetaContainer,
    onBack: () -> Unit,
    onGoHome: () -> Unit,
    onOpenHistory: () -> Unit = {},
    onOpenSearchOffline: () -> Unit = {},
    onOpenGalleryById: (Int) -> Unit = {}
) {
    val fluent = LocalFluentColors.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val viewModel: ManageTagsViewModel = viewModel { ManageTagsViewModel(container) }
    val account by container.loginManager.accountState.collectAsState()
    val settings by container.settingsStore.state.collectAsState()
    val offlineCount by container.localLibraryIndex.itemCount.collectAsState()
    val isSessionLocked by container.isSessionLocked.collectAsState()
    val backdropState = rememberContentBackdropState()
    var showQuickFabMenu by remember { mutableStateOf(false) }
    var quickFabClipboardCode by remember { mutableStateOf<Int?>(null) }
    var quickFabBounds by remember { mutableStateOf(Rect.Zero) }
    var showJumpToCodeDialog by remember { mutableStateOf(false) }
    val exactTagMatch = settings.exactTagMatch
    val minCount by container.searchHistoryStore.tagMinCount.collectAsState()
    val sortByName by container.searchHistoryStore.tagSortByName.collectAsState()
    val tabStates by viewModel.tabStates.collectAsState()
    val counts by viewModel.counts.collectAsState()
    val removingOnlineTagIds by viewModel.removingOnlineTagIds.collectAsState()

    val tabs = remember(account.isSignedIn) {
        buildList {
            add(TagScopeTab(TagFilterPolicy.SCOPE_APPLIED, "Applied", null))
            add(TagScopeTab(TagType.TAG.id, "Tags", TagType.TAG))
            add(TagScopeTab(TagType.ARTIST.id, "Artists", TagType.ARTIST))
            add(TagScopeTab(TagType.CHARACTER.id, "Characters", TagType.CHARACTER))
            add(TagScopeTab(TagType.PARODY.id, "Parodies", TagType.PARODY))
            add(TagScopeTab(TagType.GROUP.id, "Groups", TagType.GROUP))
            add(TagScopeTab(TagType.LANGUAGE.id, "Languages", TagType.LANGUAGE))
            add(TagScopeTab(TagType.CATEGORY.id, "Categories", TagType.CATEGORY))
            if (account.isSignedIn) {
                add(TagScopeTab(TagFilterPolicy.SCOPE_ONLINE, "Online", null))
            }
        }
    }

    val pagerState = rememberPagerState(initialPage = 0, pageCount = { tabs.size })
    val tabRowState = rememberLazyListState()
    val activeTab = tabs[pagerState.currentPage.coerceIn(0, tabs.lastIndex)]

    var searchOpen by remember { mutableStateOf(false) }
    var searchFocusNonce by remember { mutableIntStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }
    var showMinCountSheet by remember { mutableStateOf(false) }
    var showResetConfirm by remember { mutableStateOf(false) }
    var pendingRemoveOnlineTag by remember { mutableStateOf<Tag?>(null) }
    val tagFilterRevision by container.tagFilterRevision.collectAsState()
    var resetRevision by remember { mutableIntStateOf(0) }
    val combinedRevision = tagFilterRevision.toInt() + resetRevision

    fun dismissTagSearchKeyboard() {
        searchOpen = false
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        PlatformIme.dismissKeyboard()
    }

    DisposableEffect(Unit) {
        onDispose {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
            PlatformIme.dismissKeyboard()
        }
    }

    LaunchedEffect(pagerState.currentPage) {
        tabRowState.animateScrollToItem(pagerState.currentPage.coerceIn(0, tabs.lastIndex))
    }

    LaunchedEffect(pagerState.currentPage, searchQuery, sortByName, minCount, exactTagMatch, combinedRevision, tabs) {
        val currentIdx = pagerState.currentPage.coerceIn(0, tabs.lastIndex)
        viewModel.ensureLoaded(tabs[currentIdx], searchQuery, sortByName, minCount, combinedRevision, exactTagMatch, debounce = true)
        if (currentIdx - 1 >= 0) {
            viewModel.ensureLoaded(tabs[currentIdx - 1], searchQuery, sortByName, minCount, combinedRevision, exactTagMatch, debounce = false)
        }
        if (currentIdx + 1 <= tabs.lastIndex) {
            viewModel.ensureLoaded(tabs[currentIdx + 1], searchQuery, sortByName, minCount, combinedRevision, exactTagMatch, debounce = false)
        }
    }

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
                    .chromeTapToDismissIfActive(
                        active = showQuickFabMenu,
                        onDismiss = { showQuickFabMenu = false }
                    )
            ) {
            FluentTopBar(
                title = "Manage Tags",
                subtitle = "${counts.first} included · ${counts.second} avoided",
                onBack = {
                    dismissTagSearchKeyboard()
                    onBack()
                },
                actions = {
                    FluentIconButton(
                        iconRes = if (sortByName) Res.drawable.ic_sort_by_alpha else Res.drawable.ic_sort,
                        contentDescription = "Toggle sort order",
                        onClick = {
                            val byName = container.searchHistoryStore.toggleTagSortByName()
                            container.statusFeedback.show(
                                if (byName) "Sorted A–Z" else "Sorted by popularity"
                            )
                        }
                    )
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { showMinCountSheet = true },
                        shape = RoundedCornerShape(10.dp),
                        color = fluent.surface,
                        border = BorderStroke(1.dp, fluent.border)
                    ) {
                        Text(
                            text = "≥ $minCount",
                            style = MaterialTheme.typography.labelMedium,
                            color = fluent.textPrimary,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                        )
                    }
                }
            )

            LazyRow(
                state = tabRowState,
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(tabs, key = { _, tab -> tab.scopeId }, contentType = { _, _ -> "tag_tab" }) { index, tab ->
                    FluentChip(
                        label = tab.label,
                        selected = pagerState.currentPage == index,
                        onClick = {
                            scope.launch {
                                if (TagFilterPolicy.shouldAnimateTabTransition(pagerState.currentPage, index)) {
                                    pagerState.animateScrollToPage(index)
                                } else {
                                    pagerState.scrollToPage(index)
                                }
                            }
                        }
                    )
                }
            }

            FluentInlineSearchBar(
                visible = searchOpen,
                query = searchQuery,
                onQueryChange = { searchQuery = it },
                placeholder = "Filter ${activeTab.label.lowercase()}...",
                onClose = {
                    searchQuery = ""
                    searchOpen = false
                },
                focusRequestNonce = searchFocusNonce
            )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
            HorizontalPager(
                state = pagerState,
                beyondViewportPageCount = 1,
                modifier = Modifier
                    .fillMaxSize()
                    .recordAndSoftenContentBackdrop(
                        backdropState = backdropState,
                        active = showQuickFabMenu,
                        blurRadius = 18.dp,
                        canvasColor = fluent.canvas,
                        recordBackdrop = false
                    )
                    .inlineSearchContentDismiss(
                        searchOpen = searchOpen,
                        queryIsBlank = searchQuery.isBlank(),
                        onCollapseBlankSearch = {
                            searchQuery = ""
                            searchOpen = false
                        }
                    )
            ) { pageIndex ->
                val pageTab = tabs[pageIndex]
                val chunkState = tabStates[pageTab.scopeId] ?: TagTabChunkState(loading = true)
                TagScopeGridPage(
                    tab = pageTab,
                    chunkState = chunkState,
                    sortByName = sortByName,
                    hasActiveQuery = searchQuery.isNotBlank(),
                    minCount = minCount,
                    removingOnlineTagIds = removingOnlineTagIds,
                    onClearSearch = {
                        searchQuery = ""
                        searchOpen = false
                    },
                    onResetMinCount = {
                        container.searchHistoryStore.setTagMinCount(2)
                    },
                    onRequestLoadMore = {
                        viewModel.loadMore(pageTab, searchQuery, sortByName, minCount, exactTagMatch)
                    },
                    onTagClick = { tag ->
                        if (pageTab.scopeId == TagFilterPolicy.SCOPE_ONLINE && tag.online) {
                            if (tag.id !in removingOnlineTagIds) {
                                pendingRemoveOnlineTag = tag
                            }
                        } else {
                            viewModel.toggleTagStatus(
                                tab = pageTab,
                                tag = tag,
                                query = searchQuery,
                                sortByName = sortByName,
                                minCount = minCount,
                                exactTagMatch = exactTagMatch,
                                localRevision = resetRevision
                            )
                        }
                    },
                    onTagLongClick = { tag ->
                        ClipboardFeedbackHelper.copyWithFeedback(
                            haptic = haptic,
                            statusFeedback = container.statusFeedback,
                            rawValue = tag.name,
                            stripCountSuffix = false
                        )
                    },
                    onRequestResetApplied = { showResetConfirm = true }
                )
            }
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 16.dp, bottom = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(HomeFabShape)
                    .background(fluent.surfaceElevated)
                    .border(BorderStroke(1.dp, fluent.accent), HomeFabShape)
                    .clickable {
                        dismissTagSearchKeyboard()
                        onGoHome()
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = MetaIcons.Home,
                    contentDescription = "Return to Home",
                    tint = fluent.accent,
                    modifier = Modifier.size(22.dp)
                )
            }

            FloatingMonetActionButton(
                visible = true,
                iconRes = if (searchOpen) Res.drawable.ic_close else Res.drawable.ic_search,
                contentDescription = if (searchOpen) "Close tag search" else "Search tags",
                hiddenForOverlay = showQuickFabMenu,
                onLongClickWithBounds = { fabBounds ->
                    dismissTagSearchKeyboard()
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    quickFabBounds = fabBounds
                    showQuickFabMenu = true
                    scope.launch {
                        quickFabClipboardCode = readSafeClipboardGalleryCode()
                    }
                },
                onClick = {
                    if (searchOpen) {
                        searchQuery = ""
                        searchOpen = false
                    } else {
                        searchOpen = true
                        searchFocusNonce++
                    }
                }
            )
        }

        QuickSearchFabMenuOverlay(
            visible = showQuickFabMenu,
            backdropState = backdropState,
            clipboardCode = quickFabClipboardCode,
            onDismiss = { showQuickFabMenu = false },
            onOpenFilterTags = {
                searchOpen = true
                searchFocusNonce++
            },
            onOpenHistory = onOpenHistory,
            onOpenCodeDialog = { showJumpToCodeDialog = true },
            fabBoundsInRoot = quickFabBounds,
            isSessionLocked = isSessionLocked
        )
    }

    JumpToGalleryCodeDialog(
        visible = showJumpToCodeDialog,
        initialCode = quickFabClipboardCode,
        onDismiss = { showJumpToCodeDialog = false },
        onOpenGalleryById = { code -> onOpenGalleryById(code) },
        isSessionLocked = isSessionLocked
    )

    if (showMinCountSheet) {
        var tempMin by remember(minCount) { mutableIntStateOf(minCount) }
        ModalBottomSheet(
            onDismissRequest = { showMinCountSheet = false },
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
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Minimum Tag Gallery Count",
                    style = MaterialTheme.typography.titleLarge,
                    color = fluent.textPrimary
                )
                FluentSlider(
                    value = tempMin.toFloat(),
                    onValueChange = { tempMin = it.roundToInt() },
                    valueRange = 2f..100f,
                    valueLabel = "≥ $tempMin"
                )
                Button(
                    onClick = {
                        container.searchHistoryStore.setTagMinCount(tempMin)
                        showMinCountSheet = false
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = fluent.accent,
                        contentColor = fluent.onAccent
                    )
                ) {
                    Text("Apply")
                }
            }
        }
    }

    if (showResetConfirm) {
        ConfirmActionSheet(
            title = "Reset Tag Filters",
            message = "Clear all locally included and avoided tag filters?",
            confirmLabel = "Reset All",
            destructive = true,
            onDismiss = { showResetConfirm = false },
            onConfirm = {
                val nextResetRev = resetRevision + 1
                resetRevision = nextResetRev
                viewModel.resetAllLocalTags(
                    activeTab = activeTab,
                    query = searchQuery,
                    sortByName = sortByName,
                    minCount = minCount,
                    exactTagMatch = exactTagMatch,
                    nextRevision = nextResetRev,
                    onDone = {
                        container.statusFeedback.show("All local tag filters cleared")
                    }
                )
            }
        )
    }

    pendingRemoveOnlineTag?.let { targetTag ->
        ConfirmActionSheet(
            title = "Remove Online Blacklist Tag",
            message = "Remove \"${targetTag.name}\" from your synced nhentai account blacklist?",
            confirmLabel = "Remove",
            destructive = true,
            onDismiss = { pendingRemoveOnlineTag = null },
            onConfirm = {
                pendingRemoveOnlineTag = null
                if (targetTag.id !in removingOnlineTagIds) {
                    viewModel.toggleTagStatus(
                        tab = TagScopeTab(TagFilterPolicy.SCOPE_ONLINE, "Online", null),
                        tag = targetTag,
                        query = searchQuery,
                        sortByName = sortByName,
                        minCount = minCount,
                        exactTagMatch = exactTagMatch,
                        localRevision = resetRevision
                    )
                }
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TagScopeGridPage(
    tab: TagScopeTab,
    chunkState: TagTabChunkState,
    sortByName: Boolean,
    hasActiveQuery: Boolean,
    minCount: Int,
    removingOnlineTagIds: Set<Int> = emptySet(),
    onClearSearch: () -> Unit,
    onResetMinCount: () -> Unit,
    onRequestLoadMore: () -> Unit,
    onTagClick: (Tag) -> Unit,
    onTagLongClick: (Tag) -> Unit,
    onRequestResetApplied: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val gridState = rememberLazyGridState()
    val tags = chunkState.items

    val shouldLoadMore by remember(tags.size, chunkState.loadingMore, chunkState.hasMore) {
        derivedStateOf {
            val lastVisible = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            TagFilterPolicy.shouldPrefetchNextChunk(
                lastVisibleIndex = lastVisible,
                totalLoaded = tags.size,
                isLoadingMore = chunkState.loadingMore,
                hasMore = chunkState.hasMore
            )
        }
    }

    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) {
            onRequestLoadMore()
        }
    }

    when {
        chunkState.loading && tags.isEmpty() -> {
            FluentListRowShimmer(rowCount = 8)
        }
        tags.isEmpty() && (hasActiveQuery || (minCount > 2 && tab.scopeId != TagFilterPolicy.SCOPE_APPLIED)) -> {
            val activeChips = buildList {
                if (hasActiveQuery) {
                    add(LucianActiveFilterChip(key = "tag_q", label = "Search active", onRemove = onClearSearch))
                }
                if (minCount > 2 && tab.scopeId != TagFilterPolicy.SCOPE_APPLIED) {
                    add(LucianActiveFilterChip(key = "tag_min", label = "Min ≥ $minCount", onRemove = onResetMinCount))
                }
            }
            val suggestions = buildList {
                if (minCount > 2 && tab.scopeId != TagFilterPolicy.SCOPE_APPLIED) {
                    add(
                        LucianFilterLooseningSuggestion(
                            key = "lower_min_count",
                            filterLabel = "min count",
                            predictedCount = null,
                            actionLabel = "Lower minimum count to ≥ 2",
                            onApply = onResetMinCount
                        )
                    )
                }
            }
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                LucianEmptySearchRecovery(
                    title = "No tags found",
                    subtitle = "Try lowering the minimum count threshold or clearing the search filter.",
                    activeFilters = activeChips,
                    suggestions = suggestions,
                    onClearAll = {
                        if (hasActiveQuery) onClearSearch()
                        if (minCount > 2 && tab.scopeId != TagFilterPolicy.SCOPE_APPLIED) onResetMinCount()
                    },
                    clearAllLabel = if (hasActiveQuery && minCount > 2 && tab.scopeId != TagFilterPolicy.SCOPE_APPLIED) {
                        "Clear All Filters"
                    } else if (hasActiveQuery) {
                        "Clear Search Filter"
                    } else {
                        "Lower Min Count to ≥ 2"
                    }
                )
            }
        }
        tags.isEmpty() -> {
            FluentEmptyState(
                title = "No tags found",
                subtitle = if (tab.scopeId == TagFilterPolicy.SCOPE_APPLIED) {
                    "Swipe to another category tab to include or avoid tags."
                } else {
                    "Try lowering the minimum count threshold or clearing the search filter."
                },
                emptyKind = FluentEmptyKind.SEARCH_TAGS_HISTORY
            )
        }
        else -> {
            Box(modifier = Modifier.fillMaxSize()) {
                Column(modifier = Modifier.fillMaxSize()) {
                    if (chunkState.loading) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp),
                            color = fluent.accent,
                            trackColor = fluent.border
                        )
                    }
                    if (tab.scopeId == TagFilterPolicy.SCOPE_APPLIED && tags.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${tags.size} active ${if (tags.size == 1) "filter" else "filters"}",
                                style = MaterialTheme.typography.labelMedium,
                                color = fluent.textSecondary
                            )
                            Surface(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onRequestResetApplied() },
                                shape = RoundedCornerShape(10.dp),
                                color = fluent.danger.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, fluent.danger.copy(alpha = 0.45f))
                            ) {
                                Text(
                                    text = "Reset Applied",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = fluent.danger,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        state = gridState,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(
                            start = 12.dp,
                            end = 12.dp,
                            top = 6.dp,
                            bottom = 148.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(
                            items = tags,
                            key = { "${it.type.id}_${it.id}" },
                            contentType = { "tag_grid_card" }
                        ) { tag ->
                            val isRemovingOnline = tab.scopeId == TagFilterPolicy.SCOPE_ONLINE && tag.id in removingOnlineTagIds
                            val chipState = when {
                                tab.scopeId == TagFilterPolicy.SCOPE_ONLINE -> LucianTagChipState.EXCLUDED
                                tag.status == TagStatus.ACCEPTED -> LucianTagChipState.INCLUDED
                                tag.status == TagStatus.AVOIDED -> LucianTagChipState.EXCLUDED
                                else -> LucianTagChipState.NEUTRAL
                            }
                            val statusMeta = when {
                                isRemovingOnline -> "Removing..."
                                tab.scopeId == TagFilterPolicy.SCOPE_ONLINE -> "Online"
                                tag.status == TagStatus.ACCEPTED -> "Included"
                                tag.status == TagStatus.AVOIDED -> "Avoided"
                                else -> tag.type.single
                            }
                            val countLabel = OnlineQueryCompiler.formatCompactCount(tag.count)
                            val subtitleText = if (countLabel.isNotBlank()) "$countLabel · $statusMeta" else statusMeta
                            val stateDesc = when {
                                isRemovingOnline -> "Removing from online blacklist"
                                tab.scopeId == TagFilterPolicy.SCOPE_ONLINE -> "Online blacklisted"
                                tag.status == TagStatus.ACCEPTED -> "Included"
                                tag.status == TagStatus.AVOIDED -> "Avoided"
                                else -> "Not selected"
                            }
                            LucianTagChip(
                                label = tag.name,
                                state = chipState,
                                onClick = { if (!isRemovingOnline) onTagClick(tag) },
                                subtitle = subtitleText,
                                onLongClick = { onTagLongClick(tag) },
                                enabled = !isRemovingOnline,
                                stateDescriptionText = stateDesc,
                                strikeThroughExcluded = true,
                                subtitleBelow = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(lucianAnimateGridItem())
                            )
                        }
                    }
                }
                FluentGridFastScroller(
                    gridState = gridState,
                    itemCount = tags.size,
                    bottomPadding = 140.dp,
                    bubbleLabelForIndex = { idx ->
                        val t = tags.getOrNull(idx)
                        if (sortByName) {
                            t?.name?.firstOrNull()?.uppercaseChar()?.toString() ?: ""
                        } else {
                            t?.let { "${it.count}" } ?: ""
                        }
                    },
                    modifier = Modifier.align(Alignment.CenterEnd)
                )
            }
        }
    }
}
