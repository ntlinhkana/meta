package com.kana.meta.ui.screens.tags

import com.kana.meta.core.util.runSuspendCatching

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kana.meta.R
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.model.TagType
import com.kana.meta.core.policy.OnlineQueryCompiler
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.stopScroll
import com.kana.meta.core.policy.ScrollTopCommand
import com.kana.meta.core.policy.ScrollTopDispatchMode
import com.kana.meta.core.policy.ScrollViewportTracker
import com.kana.meta.ui.components.LucianBackToTopButton
import com.kana.meta.ui.components.rememberDeterministicGridState
import com.kana.meta.core.policy.TagFilterPolicy
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.network.NhentaiApi
import kotlinx.coroutines.CancellationException
import com.kana.meta.ui.components.ClipboardFeedbackHelper
import com.kana.meta.ui.components.ConfirmActionSheet
import com.kana.meta.ui.components.FloatingMonetActionButton
import com.kana.meta.ui.components.FluentEmptyKind
import com.kana.meta.ui.components.FluentEmptyState
import com.kana.meta.ui.components.FluentGridFastScroller
import com.kana.meta.ui.components.FluentIconButton
import com.kana.meta.ui.components.FluentInlineSearchBar
import com.kana.meta.ui.components.FluentListRowShimmer
import com.kana.meta.ui.components.FluentSegmentedTabPill
import com.kana.meta.ui.components.FluentSheetDragHandle
import com.kana.meta.ui.components.FluentSlider
import com.kana.meta.ui.components.FluentTabSegment
import com.kana.meta.ui.components.FluentTopBar
import com.kana.meta.ui.components.JumpToGalleryCodeDialog
import com.kana.meta.ui.components.LucianTagChip
import com.kana.meta.ui.components.LucianTagChipState
import com.kana.meta.ui.components.QuickSearchFabMenuOverlay
import com.kana.meta.ui.components.chromeTapToDismissIfActive
import com.kana.meta.ui.components.inlineSearchContentDismiss
import com.kana.meta.ui.components.lucianAnimateGridItem
import com.kana.meta.ui.components.readSafeClipboardGalleryCode
import com.kana.meta.ui.components.recordAndSoftenContentBackdrop
import com.kana.meta.ui.components.rememberContentBackdropState
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.roundToInt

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
    private val scopeFlows = ConcurrentHashMap<Int, MutableStateFlow<TagTabChunkState>>()

    private val _counts = MutableStateFlow(0 to 0)
    val counts: StateFlow<Pair<Int, Int>> = _counts.asStateFlow()

    private val loadJobs = ConcurrentHashMap<Int, Job>()
    private val loadMoreJobs = ConcurrentHashMap<Int, Job>()
    private val inFlightSignatures = ConcurrentHashMap<Int, TagFilterPolicy.QuerySignature>()
    private val inFlightOnlineRemovals = ConcurrentHashMap.newKeySet<Int>()
    private val _removingOnlineTagIds = MutableStateFlow<Set<Int>>(emptySet())
    val removingOnlineTagIds: StateFlow<Set<Int>> = _removingOnlineTagIds.asStateFlow()
    private val mutationMutex = Mutex()
    private val pendingLocalMutations = AtomicInteger(0)
    private val resetGeneration = AtomicInteger(0)
    @Volatile
    private var latestQuery: String = ""
    @Volatile
    private var latestSortByName: Boolean = false
    @Volatile
    private var latestMinCount: Int = 2

    init {
        refreshCounts()
    }

    fun stateForScope(scopeId: Int): StateFlow<TagTabChunkState> {
        return getOrCreateScopeFlow(scopeId).asStateFlow()
    }

    private fun getOrCreateScopeFlow(scopeId: Int): MutableStateFlow<TagTabChunkState> {
        return scopeFlows.computeIfAbsent(scopeId) {
            MutableStateFlow(TagTabChunkState(loading = true))
        }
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
        debounce: Boolean
    ) {
        latestQuery = query
        latestSortByName = sortByName
        latestMinCount = minCount
        val signature = TagFilterPolicy.QuerySignature.create(
            rawQuery = query,
            scopeId = tab.scopeId,
            sortByName = sortByName,
            minCount = minCount,
            dataRevision = revision
        )
        val flow = getOrCreateScopeFlow(tab.scopeId)
        val activeLoad = loadJobs[tab.scopeId]
        if (!TagFilterPolicy.shouldReload(flow.value.signature, signature) ||
            (activeLoad?.isActive == true && inFlightSignatures[tab.scopeId] == signature)
        ) {
            return
        }
        loadJobs.remove(tab.scopeId)?.cancel()
        loadMoreJobs.remove(tab.scopeId)?.cancel()
        inFlightSignatures[tab.scopeId] = signature
        loadJobs[tab.scopeId] = viewModelScope.launch {
            try {
                if (debounce) {
                    val waitMs = TagFilterPolicy.resolveDebounceDelayMs(userTyping = query.isNotBlank())
                    if (waitMs > 0L) delay(waitMs)
                }
                flow.update { prev -> prev.copy(loading = true, loadingMore = false) }
                val chunk = queryChunk(tab, query, sortByName, minCount, offset = 0)
                    .distinctBy { it.type.id to it.id }
                flow.value = TagTabChunkState(
                    items = chunk.toImmutableList(),
                    loading = false,
                    loadingMore = false,
                    hasMore = chunk.size >= TagFilterPolicy.PAGE_SIZE,
                    signature = signature
                )
            } finally {
                inFlightSignatures.remove(tab.scopeId, signature)
            }
        }
    }

    fun loadMore(
        tab: TagScopeTab,
        query: String,
        sortByName: Boolean,
        minCount: Int
    ) {
        val flow = scopeFlows[tab.scopeId] ?: return
        val cur = flow.value
        if (cur.loading || cur.loadingMore || !cur.hasMore) return
        val expectedSignature = cur.signature ?: return
        val offset = cur.items.size
        flow.update { it.copy(loadingMore = true) }
        loadMoreJobs.remove(tab.scopeId)?.cancel()
        loadMoreJobs[tab.scopeId] = viewModelScope.launch {
            val extra = try {
                queryChunk(tab, query, sortByName, minCount, offset = offset)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                flow.update { latest ->
                    if (latest.signature != expectedSignature) latest else latest.copy(loadingMore = false)
                }
                return@launch
            }
            flow.update { latest ->
                if (latest.signature != expectedSignature) {
                    return@update latest
                }
                val merged = (latest.items + extra).distinctBy { it.type.id to it.id }.toImmutableList()
                latest.copy(
                    items = merged,
                    loadingMore = false,
                    hasMore = extra.size >= TagFilterPolicy.PAGE_SIZE
                )
            }
        }
    }

    private fun resolveLatestTagStatus(tab: TagScopeTab, tag: Tag): TagStatus {
        val activeItems = scopeFlows[tab.scopeId]?.value?.items
        if (activeItems != null) {
            val match = activeItems.firstOrNull { it.id == tag.id && it.type == tag.type }
            if (match != null) return match.status
        }
        for ((scopeId, flow) in scopeFlows) {
            if (scopeId == TagFilterPolicy.SCOPE_ONLINE) continue
            val match = flow.value.items.firstOrNull { it.id == tag.id && it.type == tag.type }
            if (match != null) return match.status
        }
        return tag.status
    }

    private fun advanceCategorySignatures(settledRev: Int) {
        for ((scopeId, flow) in scopeFlows) {
            if (scopeId == TagFilterPolicy.SCOPE_APPLIED || scopeId == TagFilterPolicy.SCOPE_ONLINE) {
                continue
            }
            val curSig = flow.value.signature ?: continue
            val updatedSig = curSig.copy(dataRevision = settledRev)
            val inFlight = inFlightSignatures[scopeId]
            if (inFlight != null && inFlight == updatedSig) {
                loadJobs.remove(scopeId)?.cancel()
                inFlightSignatures.remove(scopeId, inFlight)
            }
            val hadActiveLoadMore = loadMoreJobs.remove(scopeId)?.let { job ->
                val active = job.isActive
                job.cancel()
                active
            } ?: false
            flow.update { cur ->
                val sig = cur.signature ?: return@update cur
                val nextSig = sig.copy(dataRevision = settledRev)
                cur.copy(
                    loading = if (inFlight != null && inFlight == nextSig) false else cur.loading,
                    loadingMore = if (hadActiveLoadMore) false else cur.loadingMore,
                    signature = nextSig
                )
            }
        }
    }

    fun toggleTagStatus(
        tab: TagScopeTab,
        tag: Tag,
        query: String,
        sortByName: Boolean,
        minCount: Int,
        localRevision: Int
    ) {
        latestQuery = query
        latestSortByName = sortByName
        latestMinCount = minCount
        if (tab.scopeId == TagFilterPolicy.SCOPE_ONLINE) {
            if (!inFlightOnlineRemovals.add(tag.id)) return
            _removingOnlineTagIds.value = inFlightOnlineRemovals.toSet()
            val myResetGen = resetGeneration.get()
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
                    if (resetGeneration.get() == myResetGen) {
                        ensureLoaded(
                            TagScopeTab(TagFilterPolicy.SCOPE_ONLINE, "Online", null),
                            latestQuery,
                            latestSortByName,
                            latestMinCount,
                            settledRev,
                            debounce = false
                        )
                    }
                } finally {
                    inFlightOnlineRemovals.remove(tag.id)
                    _removingOnlineTagIds.value = inFlightOnlineRemovals.toSet()
                }
            }
            return
        }

        val myResetGen = resetGeneration.get()
        val nextStatus = resolveLatestTagStatus(tab, tag).nextCycle()
        for ((scopeId, flow) in scopeFlows) {
            if (scopeId == TagFilterPolicy.SCOPE_ONLINE) continue
            flow.update { cur ->
                val idx = cur.items.indexOfFirst { it.id == tag.id && it.type == tag.type }
                if (idx < 0) {
                    cur
                } else {
                    val copied = cur.items.toMutableList()
                    copied[idx] = copied[idx].copy(status = nextStatus)
                    cur.copy(items = copied.toImmutableList())
                }
            }
        }
        pendingLocalMutations.incrementAndGet()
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
                    val remaining = pendingLocalMutations.decrementAndGet()
                    if (remaining == 0 && resetGeneration.get() == myResetGen) {
                        viewModelScope.launch {
                            refreshCounts()
                            ensureLoaded(
                                TagScopeTab(TagFilterPolicy.SCOPE_APPLIED, "Applied", null),
                                latestQuery,
                                latestSortByName,
                                latestMinCount,
                                settledRev,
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
        localRevision: Int,
        onDone: () -> Unit
    ) {
        resetGeneration.incrementAndGet()
        viewModelScope.launch {
            var settledRev = container.tagFilterRevision.value.toInt() + localRevision
            val writeJob = container.appScope.launch(start = CoroutineStart.UNDISPATCHED) {
                mutationMutex.withLock {
                    withContext(Dispatchers.IO) {
                        runSuspendCatching { container.database.resetAllTagStatuses() }
                        container.notifyTagFiltersChangedSuspend()
                        settledRev = container.tagFilterRevision.value.toInt() + localRevision
                    }
                }
            }
            writeJob.join()
            refreshCounts()
            for (job in loadJobs.values) {
                job.cancel()
            }
            loadJobs.clear()
            for (job in loadMoreJobs.values) {
                job.cancel()
            }
            loadMoreJobs.clear()
            inFlightSignatures.clear()
            for (flow in scopeFlows.values) {
                flow.value = TagTabChunkState(loading = true)
            }
            ensureLoaded(activeTab, query, sortByName, minCount, settledRev, debounce = false)
            onDone()
        }
    }

    private suspend fun queryChunk(
        tab: TagScopeTab,
        query: String,
        sortByName: Boolean,
        minCount: Int,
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
        val effectiveType = tab.type ?: qualifiedType
        val effectiveQuery = if (qualifiedType != null) qualifiedTerm else trimmed
        if (!isFilteredScope && effectiveQuery.isNotEmpty()) {
            val maxFuzzyWindow = 200
            if (offset >= maxFuzzyWindow) {
                return emptyList()
            }
            val fetchLimit = (offset + TagFilterPolicy.PAGE_SIZE).coerceAtMost(maxFuzzyWindow)
            var fuzzy = container.tagSearchIndex.searchTags(
                query = effectiveQuery,
                type = effectiveType,
                minCount = minCount,
                limit = fetchLimit
            )
            if (fuzzy.isEmpty() && effectiveType == TagType.CATEGORY && qualifiedType == TagType.CATEGORY) {
                fuzzy = container.tagSearchIndex.searchTags(
                    query = effectiveQuery,
                    type = TagType.TAG,
                    minCount = minCount.coerceAtLeast(1),
                    limit = fetchLimit
                )
            }
            if (fuzzy.isNotEmpty() || container.tagSearchIndex.indexedCount > 0) {
                return fuzzy.drop(offset).take(TagFilterPolicy.PAGE_SIZE)
            }
        }
        return container.database.queryTagsPaged(
            query = effectiveQuery,
            type = effectiveType,
            onlyApplied = tab.scopeId == TagFilterPolicy.SCOPE_APPLIED,
            onlyOnline = tab.scopeId == TagFilterPolicy.SCOPE_ONLINE,
            sortByName = sortByName,
            minCount = if (isFilteredScope) 0 else minCount,
            limit = TagFilterPolicy.PAGE_SIZE,
            offset = offset
        )
    }

    class Factory(private val container: MetaContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ManageTagsViewModel(container) as T
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManageTagsScreen(
    container: MetaContainer,
    onBack: () -> Unit,
    onGoHome: () -> Unit,
    onOpenGalleryById: ((Int) -> Unit)? = null,
    onOpenHistory: () -> Unit = {}
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val viewModel: ManageTagsViewModel = viewModel(factory = ManageTagsViewModel.Factory(container))
    val account by container.loginManager.accountState.collectAsState()
    val minCount by container.searchHistoryStore.tagMinCount.collectAsState()
    val sortByName by container.searchHistoryStore.tagSortByName.collectAsState()
    val counts by viewModel.counts.collectAsState()
    val removingOnlineTagIds by viewModel.removingOnlineTagIds.collectAsState()
    val tagFilterRevision by container.tagFilterRevision.collectAsState()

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
    var jumpTargetPage by remember { mutableStateOf<Int?>(null) }
    var jumpJob by remember { mutableStateOf<Job?>(null) }
    val displayedTabIndex = (jumpTargetPage ?: pagerState.currentPage).coerceIn(0, tabs.lastIndex)
    val activeTab = tabs[displayedTabIndex]

    var searchOpen by remember { mutableStateOf(false) }
    var searchFocusNonce by remember { mutableIntStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }
    var showMinCountSheet by remember { mutableStateOf(false) }
    var showResetConfirm by remember { mutableStateOf(false) }
    var pendingRemoveOnlineTag by remember { mutableStateOf<Tag?>(null) }
    var localRevision by remember { mutableIntStateOf(0) }
    var showQuickFabMenu by remember { mutableStateOf(false) }
    var quickFabClipboardCode by remember { mutableStateOf<Int?>(null) }
    var quickFabBounds by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    var showJumpCodeDialog by remember { mutableStateOf(false) }

    fun dismissTagSearchKeyboard() {
        searchOpen = false
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
    }

    androidx.activity.compose.BackHandler(enabled = searchOpen) {
        searchQuery = ""
        dismissTagSearchKeyboard()
    }

    LaunchedEffect(tabs.size) {
        if (tabs.isNotEmpty() && pagerState.currentPage > tabs.lastIndex) {
            pagerState.scrollToPage(tabs.lastIndex)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
        }
    }

    val effectiveRevision = (tagFilterRevision.toInt() + localRevision)

    LaunchedEffect(pagerState.currentPage, jumpTargetPage, searchQuery, sortByName, minCount, effectiveRevision, tabs) {
        val pendingJump = jumpTargetPage?.coerceIn(0, tabs.lastIndex)
        if (pendingJump != null && pagerState.currentPage != pendingJump) {
            viewModel.ensureLoaded(tabs[pendingJump], searchQuery, sortByName, minCount, effectiveRevision, debounce = false)
            return@LaunchedEffect
        }
        val currentIdx = pagerState.currentPage.coerceIn(0, tabs.lastIndex)
        viewModel.ensureLoaded(tabs[currentIdx], searchQuery, sortByName, minCount, effectiveRevision, debounce = true)
        if (currentIdx - 1 >= 0) {
            viewModel.ensureLoaded(tabs[currentIdx - 1], searchQuery, sortByName, minCount, effectiveRevision, debounce = false)
        }
        if (currentIdx + 1 <= tabs.lastIndex) {
            viewModel.ensureLoaded(tabs[currentIdx + 1], searchQuery, sortByName, minCount, effectiveRevision, debounce = false)
        }
    }

    val backdropState = rememberContentBackdropState()
    val isSessionLocked by container.isSessionLocked.collectAsState()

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
                        iconRes = if (sortByName) R.drawable.ic_sort_by_alpha else R.drawable.ic_sort,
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

            val tabSegments = remember(tabs) {
                tabs.map { tab ->
                    FluentTabSegment(
                        key = "tag_scope_${tab.scopeId}",
                        label = tab.label
                    )
                }
            }
            FluentSegmentedTabPill(
                segments = tabSegments,
                selectedIndex = displayedTabIndex,
                onSelectIndex = { index ->
                    val target = index.coerceIn(0, tabs.lastIndex)
                    val effectiveCurrent = (jumpTargetPage ?: pagerState.currentPage).coerceIn(0, tabs.lastIndex)
                    if (target != effectiveCurrent) {
                        jumpJob?.cancel()
                        jumpTargetPage = target
                        val current = pagerState.currentPage
                        val job = scope.launch(start = CoroutineStart.LAZY) {
                            try {
                                if (target == current || reduceMotion) {
                                    pagerState.scrollToPage(target)
                                } else if (abs(target - current) > 1) {
                                    val preStage = if (target > current) target - 1 else target + 1
                                    pagerState.scrollToPage(preStage)
                                    pagerState.animateScrollToPage(target)
                                } else {
                                    pagerState.animateScrollToPage(target)
                                }
                            } finally {
                                if (jumpJob === coroutineContext[Job]) {
                                    jumpTargetPage = null
                                    jumpJob = null
                                }
                            }
                        }
                        jumpJob = job
                        job.start()
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                scrollable = true,
                compact = true
            )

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
                val trackersByScope = remember { HashMap<Int, ScrollViewportTracker>() }
                val commandsByScope = remember { androidx.compose.runtime.mutableStateMapOf<Int, ScrollTopCommand>() }
                val activePageScopeId = tabs.getOrNull(pagerState.currentPage)?.scopeId ?: TagFilterPolicy.SCOPE_APPLIED
                val activeTabTracker = remember(activePageScopeId) {
                    trackersByScope.getOrPut(activePageScopeId) { ScrollViewportTracker() }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .recordAndSoftenContentBackdrop(
                            backdropState = backdropState,
                            active = showQuickFabMenu,
                            blurRadius = 5.dp,
                            canvasColor = fluent.canvas
                        )
                ) {
                    HorizontalPager(
                        state = pagerState,
                        beyondViewportPageCount = 1,
                        modifier = Modifier
                            .fillMaxSize()
                            .inlineSearchContentDismiss(
                                searchOpen = searchOpen,
                                queryIsBlank = searchQuery.isBlank(),
                                onCollapseBlankSearch = {
                                    searchQuery = ""
                                    searchOpen = false
                                }
                            )
                    ) { pageIndex ->
                val pageTab = tabs.getOrNull(pageIndex) ?: return@HorizontalPager
                val chunkStateFlow = remember(viewModel, pageTab.scopeId) {
                    viewModel.stateForScope(pageTab.scopeId)
                }
                val chunkState by chunkStateFlow.collectAsState()
                val pageTracker = remember(pageTab.scopeId) {
                    trackersByScope.getOrPut(pageTab.scopeId) { ScrollViewportTracker() }
                }
                val pageCommand = commandsByScope[pageTab.scopeId] ?: ScrollTopCommand()
                TagScopeGridPage(
                    tab = pageTab,
                    chunkState = chunkState,
                    scrollTracker = pageTracker,
                    scrollCommand = pageCommand,
                    onRequestSnapTop = {
                        commandsByScope[pageTab.scopeId] = pageTracker.nextCommand(ScrollTopDispatchMode.SNAP)
                    },
                    sortByName = sortByName,
                    hasActiveQuery = searchQuery.isNotBlank(),
                    minCount = minCount,
                    removingOnlineTagIds = if (pageTab.scopeId == TagFilterPolicy.SCOPE_ONLINE) {
                        removingOnlineTagIds
                    } else {
                        emptySet()
                    },
                    onClearSearch = {
                        searchQuery = ""
                        searchOpen = false
                    },
                    onResetMinCount = {
                        container.searchHistoryStore.setTagMinCount(2)
                    },
                    onRequestLoadMore = {
                        viewModel.loadMore(pageTab, searchQuery, sortByName, minCount)
                    },
                    onTagClick = { tag ->
                        if (pageTab.scopeId == TagFilterPolicy.SCOPE_ONLINE) {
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
                                localRevision = localRevision
                            )
                        }
                    },
                    onTagLongClick = { tag ->
                        ClipboardFeedbackHelper.copyWithFeedback(
                            context = context,
                            haptic = haptic,
                            statusFeedback = container.statusFeedback,
                            label = "Tag",
                            rawValue = tag.name,
                            stripCountSuffix = false
                        )
                    },
                    onRequestResetApplied = { showResetConfirm = true }
                )
            }

            Column(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                LucianBackToTopButton(
                    visible = activeTabTracker.isScrolledDown &&
                        !searchOpen &&
                        !showQuickFabMenu &&
                        !backdropState.isOverlayMounted &&
                        !isSessionLocked,
                    progressProvider = { activeTabTracker.scrollProgress },
                    onClick = {
                        commandsByScope[activePageScopeId] =
                            activeTabTracker.nextCommand(ScrollTopDispatchMode.ANIMATE)
                    },
                    isScrollingProvider = { activeTabTracker.isScrollInProgress }
                )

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
                        imageVector = Icons.Rounded.Home,
                        contentDescription = "Return to Home",
                        tint = fluent.accent,
                        modifier = Modifier.size(22.dp)
                    )
                }

                FloatingMonetActionButton(
                    visible = true,
                    iconRes = if (searchOpen) R.drawable.ic_close else R.drawable.ic_search,
                    contentDescription = if (searchOpen) "Close tag search" else "Search tags",
                    onClick = {
                        if (searchOpen) {
                            searchQuery = ""
                            searchOpen = false
                        } else {
                            searchOpen = true
                            searchFocusNonce++
                        }
                    },
                    onLongClickWithBounds = { fabBounds ->
                        dismissTagSearchKeyboard()
                        haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                        quickFabClipboardCode = readSafeClipboardGalleryCode(context)
                        quickFabBounds = fabBounds
                        showQuickFabMenu = true
                    },
                    hiddenForOverlay = showQuickFabMenu
                )
            }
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
                    onOpenCodeDialog = { showJumpCodeDialog = true },
                    fabBoundsInRoot = quickFabBounds,
                    isSessionLocked = isSessionLocked
                )
            }
        }
    }

    if (onOpenGalleryById != null) {
        JumpToGalleryCodeDialog(
            visible = showJumpCodeDialog,
            initialCode = quickFabClipboardCode,
            onDismiss = { showJumpCodeDialog = false },
            onOpenGalleryById = { code -> onOpenGalleryById(code) },
            isSessionLocked = isSessionLocked,
            container = container
        )
    }

    if (showMinCountSheet && !isSessionLocked) {
        var tempMin by remember(minCount) { mutableIntStateOf(minCount) }
        com.kana.meta.ui.components.FluentModalBottomSheet(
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
                localRevision++
                viewModel.resetAllLocalTags(
                    activeTab = activeTab,
                    query = searchQuery,
                    sortByName = sortByName,
                    minCount = minCount,
                    localRevision = localRevision,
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
                        localRevision = localRevision
                    )
                }
            }
        )
    }
}

@Composable
private fun TagScopeGridPage(
    tab: TagScopeTab,
    chunkState: TagTabChunkState,
    scrollTracker: ScrollViewportTracker,
    scrollCommand: ScrollTopCommand,
    onRequestSnapTop: () -> Unit,
    sortByName: Boolean,
    hasActiveQuery: Boolean,
    minCount: Int,
    removingOnlineTagIds: Set<Int>,
    onClearSearch: () -> Unit,
    onResetMinCount: () -> Unit,
    onRequestLoadMore: () -> Unit,
    onTagClick: (Tag) -> Unit,
    onTagLongClick: (Tag) -> Unit,
    onRequestResetApplied: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val committedFilterKey = remember(chunkState.signature) {
        chunkState.signature?.let { Triple(it.normalizedQuery, it.sortByName, it.minCount) }
    }
    val gridState = rememberDeterministicGridState(
        tracker = scrollTracker,
        command = scrollCommand,
        datasetVersion = committedFilterKey
    )
    val tags = chunkState.items

    var lastCommittedFilterKey by remember(tab.scopeId) {
        mutableStateOf<Triple<String, Boolean, Int>?>(null)
    }
    LaunchedEffect(committedFilterKey, chunkState.loading, tags.size) {
        if (!chunkState.loading && committedFilterKey != null) {
            val prev = lastCommittedFilterKey
            if (prev != null && prev != committedFilterKey) {
                runCatching { gridState.stopScroll(MutatePriority.UserInput) }
                gridState.scrollToItem(0, 0)
                onRequestSnapTop()
            }
            lastCommittedFilterKey = committedFilterKey
        }
    }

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
        tags.isEmpty() -> {
            FluentEmptyState(
                title = "No tags found",
                subtitle = if (tab.scopeId == TagFilterPolicy.SCOPE_APPLIED) {
                    "Swipe to another category tab to include or avoid tags."
                } else {
                    "Try lowering the minimum count threshold or clearing the search filter."
                },
                emptyKind = FluentEmptyKind.SEARCH_TAGS_HISTORY,
                actionLabel = when {
                    hasActiveQuery -> "Clear Search Filter"
                    minCount > 2 && tab.scopeId != TagFilterPolicy.SCOPE_APPLIED -> "Lower Min Count to ≥ 2"
                    else -> null
                },
                onAction = when {
                    hasActiveQuery -> onClearSearch
                    minCount > 2 && tab.scopeId != TagFilterPolicy.SCOPE_APPLIED -> onResetMinCount
                    else -> null
                }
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
                            val chipState = when {
                                tab.scopeId == TagFilterPolicy.SCOPE_ONLINE -> LucianTagChipState.EXCLUDED
                                tag.status == TagStatus.ACCEPTED -> LucianTagChipState.INCLUDED
                                tag.status == TagStatus.AVOIDED -> LucianTagChipState.EXCLUDED
                                else -> LucianTagChipState.NEUTRAL
                            }
                            val countLabel = OnlineQueryCompiler.formatCompactCount(tag.count)
                            val isRemovingOnline = tab.scopeId == TagFilterPolicy.SCOPE_ONLINE &&
                                tag.id in removingOnlineTagIds
                            val statusMeta = when {
                                isRemovingOnline -> "Removing..."
                                tab.scopeId == TagFilterPolicy.SCOPE_ONLINE -> "Online"
                                tag.status == TagStatus.ACCEPTED -> "Included"
                                tag.status == TagStatus.AVOIDED -> "Avoided"
                                else -> tag.type.single
                            }
                            val subtitleText = if (countLabel.isNotEmpty()) {
                                "$countLabel · $statusMeta"
                            } else {
                                statusMeta
                            }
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
                                onClick = { onTagClick(tag) },
                                modifier = lucianAnimateGridItem().fillMaxWidth(),
                                subtitle = subtitleText,
                                onLongClick = { onTagLongClick(tag) },
                                stateDescriptionText = stateDesc,
                                strikeThroughExcluded = true,
                                subtitleBelow = true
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
