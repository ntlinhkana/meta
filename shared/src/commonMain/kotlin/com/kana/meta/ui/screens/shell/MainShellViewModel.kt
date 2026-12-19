package com.kana.meta.ui.screens.shell

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kana.meta.core.model.FeedPage
import com.kana.meta.core.model.GalleryExportFormat
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.LocalSortConfig
import com.kana.meta.core.model.MetaApiError
import com.kana.meta.core.model.MetaApiException
import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.ApiCachePolicy
import com.kana.meta.core.policy.CacheFreshness
import com.kana.meta.core.policy.LibraryFilterState
import com.kana.meta.core.policy.LibraryShelfPolicy
import com.kana.meta.core.policy.LocalSortComparators
import com.kana.meta.core.policy.ScrollTopCommand
import com.kana.meta.core.policy.ScrollTopDispatchMode
import com.kana.meta.core.policy.ScrollViewportTracker
import com.kana.meta.core.util.runSuspendCatching
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.archive.ArchiveDocumentEngine
import com.kana.meta.data.cache.CachedGallerySnapshot
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.data.storage.LocalLibraryIndex
import com.kana.meta.data.tags.PascalGallerySearchIndex
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.PlatformTime
import com.kana.meta.platform.withLock
import com.kana.meta.ui.components.LucianSettingsCategory
import com.kana.meta.ui.components.MainShellTab
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.Path.Companion.toPath

sealed interface RandomRollCandidateResult {
    data class Success(
        val galleryId: Int,
        val title: String,
        val coverModel: Any?,
        val isMasked: Boolean,
        val randomMode: String
    ) : RandomRollCandidateResult

    data object EmptyFavorites : RandomRollCandidateResult

    data class Error(val message: String) : RandomRollCandidateResult
}

@Immutable
data class HomeTabUiState(
    val galleries: ImmutableList<GallerySummary> = persistentListOf(),
    val sort: SortType = SortType.POPULAR_WEEKLY,
    val page: Int = 1,
    val requestedPage: Int = 1,
    val pageDirection: Int = 1,
    val turningPage: Boolean = false,
    val totalPages: Int = 1,
    val loading: Boolean = false,
    val appendingNextPage: Boolean = false,
    val appendErrorMessage: String? = null,
    val refreshing: Boolean = false,
    val errorMessage: String? = null,
    val isRateLimitedError: Boolean = false,
    val failedPage: Int? = null,
    val failedSort: SortType? = null,
    val loadedOnce: Boolean = false,
    val loadedLanguage: Language = Language.ALL,
    val loadedSort: SortType = SortType.POPULAR_WEEKLY,
    val loadedPage: Int = 0,
    val loadedTagRevision: Long = -1L,
    val loadedTitleType: TitleType = TitleType.PRETTY,
    val loadedRemoveAvoided: Boolean = false
)

@Immutable
data class FavoriteTabUiState(
    val galleries: ImmutableList<GallerySummary> = persistentListOf(),
    val page: Int = 1,
    val pageDirection: Int = 1,
    val totalPages: Int = 1,
    val totalCount: Int = 0,
    val query: String = "",
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val appendingNextPage: Boolean = false,
    val appendErrorMessage: String? = null,
    val loadedOnce: Boolean = false,
    val selectedIds: ImmutableSet<Int> = persistentSetOf(),
    val lastSelectedId: Int? = null
) {
    val selectionMode: Boolean
        get() = selectedIds.isNotEmpty()
}

@Immutable
data class DownloadedTabUiState(
    val items: ImmutableList<LocalGalleryItem> = persistentListOf(),
    val totalUnfilteredCount: Int = 0,
    val availableFolders: ImmutableList<String> = persistentListOf(),
    val selectedFolder: String? = null,
    val query: String = "",
    val sortConfig: LocalSortConfig = LocalSortConfig(),
    val filterState: LibraryFilterState = LibraryFilterState.EMPTY,
    val randomSeed: Long = 0x5EED_CAFE_1200L,
    val loading: Boolean = false,
    val loadedOnce: Boolean = false,
    val selectedPaths: ImmutableSet<String> = persistentSetOf(),
    val lastSelectedPath: String? = null
) {
    val selectionMode: Boolean
        get() = selectedPaths.isNotEmpty()
}

class MainShellViewModel(
    val container: MetaContainer
) : ViewModel() {

    private val initialTab: MainShellTab = run {
        val snap = container.settingsStore.current
        if (snap.rememberLastTabOnLaunch) {
            MainShellTab.entries.firstOrNull { it.name == snap.lastActiveTabName } ?: MainShellTab.HOME
        } else {
            MainShellTab.HOME
        }
    }

    private val _activeTab = MutableStateFlow(initialTab)
    val activeTab: StateFlow<MainShellTab> = _activeTab.asStateFlow()

    private val _homeState = MutableStateFlow(
        HomeTabUiState(
            sort = container.settingsStore.current.defaultSortType,
            loadedLanguage = container.settingsStore.current.feedLanguage
        )
    )
    val homeState: StateFlow<HomeTabUiState> = _homeState.asStateFlow()

    private val _favoriteState = MutableStateFlow(FavoriteTabUiState())
    val favoriteState: StateFlow<FavoriteTabUiState> = _favoriteState.asStateFlow()

    private val _downloadedState = MutableStateFlow(
        run {
            val initialSort = container.settingsStore.current.localSortConfig
            val initialItems = container.localLibraryIndex.items.value
            val initialSeed = 0x5EED_CAFE_1200L
            DownloadedTabUiState(
                items = if (initialItems.isNotEmpty()) {
                    applyLocalSortOnly(initialItems, initialSort, initialSeed).toImmutableList()
                } else {
                    persistentListOf()
                },
                totalUnfilteredCount = initialItems.size,
                sortConfig = initialSort,
                randomSeed = initialSeed,
                loadedOnce = initialItems.isNotEmpty()
            )
        }
    )
    val downloadedState: StateFlow<DownloadedTabUiState> = _downloadedState.asStateFlow()

    private val _avoidedTagIds = MutableStateFlow<Set<Int>>(emptySet())
    val avoidedTagIds: StateFlow<Set<Int>> = _avoidedTagIds.asStateFlow()

    private val _revealedGalleryIds = MutableStateFlow<Set<Int>>(emptySet())
    val revealedGalleryIds: StateFlow<Set<Int>> = _revealedGalleryIds.asStateFlow()

    private val _favoriteIdsSet = MutableStateFlow<Set<Int>>(emptySet())
    val favoriteIdsSet: StateFlow<Set<Int>> = _favoriteIdsSet.asStateFlow()

    private val _searchFabVisible = MutableStateFlow(true)
    val searchFabVisible: StateFlow<Boolean> = _searchFabVisible.asStateFlow()

    private val _favoriteSearchDraft = MutableStateFlow("")
    val favoriteSearchDraft: StateFlow<String> = _favoriteSearchDraft.asStateFlow()

    private val _downloadedSearchDraft = MutableStateFlow("")
    val downloadedSearchDraft: StateFlow<String> = _downloadedSearchDraft.asStateFlow()

    private val _settingsSearchQuery = MutableStateFlow("")
    val settingsSearchQuery: StateFlow<String> = _settingsSearchQuery.asStateFlow()

    private var favQueryDebounceJob: Job? = null
    private var downQueryDebounceJob: Job? = null

    fun setFavoriteSearchDraft(query: String, immediate: Boolean = false) {
        _favoriteSearchDraft.value = query
        favQueryDebounceJob?.cancel()
        if (immediate || query.isBlank()) {
            favQueryDebounceJob = null
            if (_favoriteState.value.query != query || query.isBlank()) {
                loadFavorites(page = 1, query = query, scrollToTop = true)
            }
            return
        }
        favQueryDebounceJob = viewModelScope.launch {
            delay(140L)
            if (_favoriteState.value.query != query) {
                loadFavorites(page = 1, query = query, scrollToTop = true)
            }
        }
    }

    fun setDownloadedSearchDraft(query: String, immediate: Boolean = false) {
        _downloadedSearchDraft.value = query
        downQueryDebounceJob?.cancel()
        if (immediate || query.isBlank()) {
            downQueryDebounceJob = null
            if (_downloadedState.value.query != query || query.isBlank()) {
                updateDownloadedQuery(query)
            }
            return
        }
        downQueryDebounceJob = viewModelScope.launch {
            delay(140L)
            if (_downloadedState.value.query != query) {
                updateDownloadedQuery(query)
            }
        }
    }

    fun updateSettingsSearchQuery(query: String) {
        _settingsSearchQuery.value = query
    }

    private val _activeSettingsCategory = MutableStateFlow<LucianSettingsCategory?>(null)
    val activeSettingsCategory: StateFlow<LucianSettingsCategory?> = _activeSettingsCategory.asStateFlow()

    private val settingsTrackersLock = PlatformLock()
    private val settingsCategoryScrollTrackersMap = HashMap<String, ScrollViewportTracker>()

    fun settingsCategoryScrollTracker(categoryId: String): ScrollViewportTracker {
        return settingsTrackersLock.withLock {
            settingsCategoryScrollTrackersMap.getOrPut(categoryId) { ScrollViewportTracker() }
        }
    }

    private val _settingsPushSequence = MutableStateFlow(0)
    val settingsPushSequence: StateFlow<Int> = _settingsPushSequence.asStateFlow()
    private var lastHandledSettingsPushSequence: Int = 0

    fun consumeSettingsPushResetIfNew(sequence: Int): Boolean {
        if (sequence <= lastHandledSettingsPushSequence) return false
        lastHandledSettingsPushSequence = sequence
        return true
    }

    private val _settingsPopToRootNonce = MutableStateFlow(0L)
    val settingsPopToRootNonce: StateFlow<Long> = _settingsPopToRootNonce.asStateFlow()

    private val _settingsInstantResetNonce = MutableStateFlow(0)
    val settingsInstantResetNonce: StateFlow<Int> = _settingsInstantResetNonce.asStateFlow()

    val isSettingsTabActive: Boolean
        get() = _activeTab.value == MainShellTab.SETTINGS

    fun pushSettingsCategory(category: LucianSettingsCategory) {
        _activeSettingsCategory.value = category
        _settingsPushSequence.value += 1
    }

    fun selectSettingsCategory(category: LucianSettingsCategory?) {
        if (category != null) {
            pushSettingsCategory(category)
        } else {
            _activeSettingsCategory.value = null
        }
    }

    fun popSettingsCategory() {
        _activeSettingsCategory.value = null
    }

    fun resetSettingsToRootAndTopSnap() {
        _activeSettingsCategory.value = null
        settingsScrollTracker.updatePosition(0, 0)
        settingsTrackersLock.withLock {
            for (t in settingsCategoryScrollTrackersMap.values) {
                t.updatePosition(0, 0)
            }
        }
        _settingsInstantResetNonce.value += 1
        requestSettingsScrollToTop(ScrollTopDispatchMode.SNAP)
    }

    val homeScrollTracker: ScrollViewportTracker = ScrollViewportTracker()
    val favoriteScrollTracker: ScrollViewportTracker = ScrollViewportTracker()
    val downloadedScrollTracker: ScrollViewportTracker = ScrollViewportTracker()
    val settingsScrollTracker: ScrollViewportTracker = ScrollViewportTracker()

    private val _homeScrollCommand = MutableStateFlow(ScrollTopCommand())
    val homeScrollCommand: StateFlow<ScrollTopCommand> = _homeScrollCommand.asStateFlow()

    private val _favoriteScrollCommand = MutableStateFlow(ScrollTopCommand())
    val favoriteScrollCommand: StateFlow<ScrollTopCommand> = _favoriteScrollCommand.asStateFlow()

    private val _downloadedScrollCommand = MutableStateFlow(ScrollTopCommand())
    val downloadedScrollCommand: StateFlow<ScrollTopCommand> = _downloadedScrollCommand.asStateFlow()

    private val _settingsScrollCommand = MutableStateFlow(ScrollTopCommand())
    val settingsScrollCommand: StateFlow<ScrollTopCommand> = _settingsScrollCommand.asStateFlow()

    private var allScannedItems: List<LocalGalleryItem> = emptyList()
    private var homeLoadJob: Job? = null
    private var favLoadJob: Job? = null
    private var localLoadJob: Job? = null
    private var localFilterJob: Job? = null
    private var cachedAllFavorites: List<GallerySummary> = emptyList()
    private var cachedFavCount: Int = -1
    private var cachedFavHeadId: Int = -1
    private var cachedFavTitleType: TitleType? = null
    private var lastAppliedTagRevision: Long = container.tagFilterRevision.value
    private var lastAppliedFavoritesRevision: Long = container.favoritesRevision.value
    private var lastAppliedStatusRevision: Long = container.statusRevision.value
    private var userManuallySelectedSort: Boolean = false
    private var isShellResumed: Boolean = true
    private var lastAppliedIndexItems: List<LocalGalleryItem>? = null

    init {
        refreshAvoidedTagCache()
        refreshFavoriteIdsSet()
        val initialIndexedItems = container.localLibraryIndex.items.value
        if (initialIndexedItems.isNotEmpty()) {
            allScannedItems = initialIndexedItems
            lastAppliedIndexItems = initialIndexedItems
        }
        if (container.settingsStore.current.onboardingCompleted) {
            if (initialTab == MainShellTab.HOME) {
                ensureHomeInitialized()
            } else {
                selectTab(initialTab)
            }
        }
        viewModelScope.launch {
            combine(
                container.localLibraryIndex.items,
                container.localLibraryIndex.hasHydratedOrScanned,
                container.localLibraryIndex.isScanning
            ) { indexedItems, hydrated, scanning ->
                Triple(indexedItems, hydrated, scanning)
            }.collectLatest { (indexedItems, hydrated, scanning) ->
                if (_downloadedState.value.selectedFolder != null) return@collectLatest
                if (!hydrated && indexedItems.isEmpty()) return@collectLatest
                val currentState = _downloadedState.value
                val unmaterializedNonEmpty = currentState.items.isEmpty() &&
                    indexedItems.isNotEmpty() &&
                    currentState.query.isBlank() &&
                    !currentState.filterState.isActive
                if (indexedItems === lastAppliedIndexItems && currentState.loadedOnce && !unmaterializedNonEmpty) {
                    if (currentState.loading && !scanning) {
                        _downloadedState.update { it.copy(loading = false) }
                    }
                    return@collectLatest
                }
                val roots = container.storageTree.getUsableStorageRoots().map { it.toString() }
                allScannedItems = indexedItems
                val query = currentState.query
                val sort = currentState.sortConfig
                val filter = currentState.filterState
                val randomSeed = currentState.randomSeed
                val sorted = withContext(Dispatchers.Default) {
                    resolveLocalItems(indexedItems, query, sort, filter, randomSeed)
                }
                lastAppliedIndexItems = indexedItems
                _downloadedState.update { prev ->
                    prev.copy(
                        items = sorted.toImmutableList(),
                        totalUnfilteredCount = indexedItems.size,
                        availableFolders = roots.toImmutableList(),
                        loading = false,
                        loadedOnce = true,
                        selectedPaths = prev.selectedPaths.intersect(sorted.map { it.folderPath }.toSet()).toImmutableSet()
                    )
                }
            }
        }
        viewModelScope.launch {
            container.downloadRepository.completedLibraryVersion.collect { version ->
                if (version > 0) {
                    loadDownloaded(forceRescan = true)
                }
            }
        }
        viewModelScope.launch {
            container.tagFilterRevision.drop(1).collect {
                refreshAvoidedTagCache()
                if (isShellResumed && _activeTab.value == MainShellTab.HOME) {
                    syncHomeWithTagFilterRevisionIfNeeded()
                }
            }
        }
        viewModelScope.launch {
            var lastLang = container.settingsStore.current.feedLanguage
            var lastDefaultSort = container.settingsStore.current.defaultSortType
            var lastTitleType = container.settingsStore.current.titleType
            var lastRemoveAvoided = container.settingsStore.current.removeAvoidedGalleries
            var lastUseAccountTags = container.settingsStore.current.useAccountTags
            container.settingsStore.state.collect { snap ->
                val langChanged = snap.feedLanguage != lastLang
                val defaultSortChanged = snap.defaultSortType != lastDefaultSort
                val titleTypeChanged = snap.titleType != lastTitleType
                val removeAvoidedChanged = snap.removeAvoidedGalleries != lastRemoveAvoided
                val useAccountTagsChanged = snap.useAccountTags != lastUseAccountTags
                if (langChanged) {
                    lastLang = snap.feedLanguage
                }
                if (defaultSortChanged) {
                    lastDefaultSort = snap.defaultSortType
                }
                if (titleTypeChanged) {
                    lastTitleType = snap.titleType
                    _homeState.update { prev ->
                        if (prev.galleries.isEmpty()) {
                            prev.copy(loadedTitleType = snap.titleType)
                        } else {
                            prev.copy(
                                galleries = prev.galleries
                                    .map { it.withPreferredTitle(snap.titleType) }
                                    .toImmutableList(),
                                loadedTitleType = snap.titleType
                            )
                        }
                    }
                    container.localLibraryIndex.reapplyTitleType(snap.titleType)
                    if (_favoriteState.value.loadedOnce) {
                        loadFavorites(
                            page = _favoriteState.value.page,
                            query = _favoriteState.value.query,
                            append = false,
                            scrollToTop = false
                        )
                    }
                    if (_downloadedState.value.loadedOnce && _downloadedState.value.selectedFolder != null) {
                        loadDownloaded(forceRescan = true)
                    }
                }
                if (removeAvoidedChanged) {
                    lastRemoveAvoided = snap.removeAvoidedGalleries
                }
                if (useAccountTagsChanged) {
                    lastUseAccountTags = snap.useAccountTags
                }
                val avoidedSettingChanged = removeAvoidedChanged || useAccountTagsChanged
                if (avoidedSettingChanged) {
                    refreshAvoidedTagCache()
                    container.notifyTagFiltersChangedSuspend()
                    lastAppliedTagRevision = container.tagFilterRevision.value
                }
                if (defaultSortChanged && (!userManuallySelectedSort || !_homeState.value.loadedOnce)) {
                    _homeState.update { it.copy(sort = snap.defaultSortType, page = 1) }
                    if (_homeState.value.loadedOnce) {
                        loadHome(page = 1, forceNetwork = avoidedSettingChanged)
                    }
                } else if (avoidedSettingChanged && _homeState.value.loadedOnce) {
                    loadHome(page = 1, forceNetwork = true)
                } else if (langChanged && _homeState.value.loadedOnce) {
                    loadHome(page = 1, forceNetwork = false)
                }
            }
        }
        viewModelScope.launch {
            container.favoritesRevision.collect { rev ->
                if (rev != lastAppliedFavoritesRevision) {
                    lastAppliedFavoritesRevision = rev
                    cachedAllFavorites = emptyList()
                    cachedFavCount = -1
                    cachedFavHeadId = -1
                    refreshFavoriteIdsSet()
                    if (_favoriteState.value.loadedOnce) {
                        loadFavorites(
                            page = _favoriteState.value.page,
                            query = _favoriteState.value.query,
                            append = false,
                            scrollToTop = false
                        )
                    }
                }
            }
        }
        viewModelScope.launch {
            container.statusRevision.collect { rev ->
                if (rev != lastAppliedStatusRevision) {
                    lastAppliedStatusRevision = rev
                    refreshVisibleStatusBadgesSilently()
                }
            }
        }
    }

    fun ensureHomeInitialized() {
        val snap = container.settingsStore.current
        if (!_homeState.value.loadedOnce && homeLoadJob == null) {
            _homeState.update {
                it.copy(
                    sort = snap.defaultSortType,
                    loadedLanguage = snap.feedLanguage,
                    page = 1
                )
            }
            loadHome(page = 1, forceNetwork = false)
        }
    }

    fun syncFromSettingsAndReloadHome() {
        val snap = container.settingsStore.current
        userManuallySelectedSort = false
        lastAppliedTagRevision = container.tagFilterRevision.value
        _activeTab.value = MainShellTab.HOME
        _homeState.update {
            it.copy(
                sort = snap.defaultSortType,
                loadedLanguage = snap.feedLanguage,
                page = 1
            )
        }
        requestHomeScrollToTop(ScrollTopDispatchMode.SNAP)
        loadHome(page = 1, forceNetwork = true)
    }

    fun requestHomeScrollToTop(mode: ScrollTopDispatchMode = ScrollTopDispatchMode.SNAP) {
        _homeScrollCommand.value = homeScrollTracker.nextCommand(mode)
    }

    fun requestFavoriteScrollToTop(mode: ScrollTopDispatchMode = ScrollTopDispatchMode.SNAP) {
        _favoriteScrollCommand.value = favoriteScrollTracker.nextCommand(mode)
    }

    fun requestDownloadedScrollToTop(mode: ScrollTopDispatchMode = ScrollTopDispatchMode.SNAP) {
        _downloadedScrollCommand.value = downloadedScrollTracker.nextCommand(mode)
    }

    fun requestSettingsScrollToTop(mode: ScrollTopDispatchMode = ScrollTopDispatchMode.SNAP) {
        _settingsScrollCommand.value = settingsScrollTracker.nextCommand(mode)
    }

    fun onTabSelectedOrReselected(tab: MainShellTab) {
        if (tab != _activeTab.value) {
            selectTab(tab)
            return
        }
        _searchFabVisible.value = true
        when (tab) {
            MainShellTab.HOME -> {
                if (!homeScrollTracker.isAtTop) {
                    requestHomeScrollToTop(ScrollTopDispatchMode.ANIMATE)
                } else {
                    val targetPage = if (container.settingsStore.current.infiniteScrollHome) {
                        1
                    } else {
                        _homeState.value.page
                    }
                    loadHome(page = targetPage, forceNetwork = true, isPullRefresh = true)
                }
            }
            MainShellTab.FAVORITE -> {
                if (!favoriteScrollTracker.isAtTop) {
                    requestFavoriteScrollToTop(ScrollTopDispatchMode.ANIMATE)
                } else {
                    val targetPage = if (container.settingsStore.current.infiniteScrollFavorite) {
                        1
                    } else {
                        _favoriteState.value.page
                    }
                    loadFavorites(
                        page = targetPage,
                        query = _favoriteState.value.query,
                        scrollToTop = true,
                        isPullRefresh = true,
                        scrollTopMode = ScrollTopDispatchMode.ANIMATE
                    )
                }
            }
            MainShellTab.DOWNLOADED -> {
                if (!downloadedScrollTracker.isAtTop) {
                    requestDownloadedScrollToTop(ScrollTopDispatchMode.ANIMATE)
                } else {
                    loadDownloaded(forceRescan = true, userInitiated = true)
                }
            }
            MainShellTab.SETTINGS -> {
                val activeCat = _activeSettingsCategory.value
                if (activeCat != null) {
                    popSettingsCategory()
                } else {
                    _settingsPopToRootNonce.value += 1L
                }
            }
        }
    }

    fun selectTab(tab: MainShellTab) {
        val previousTab = _activeTab.value
        val switchedTabs = previousTab != tab
        _activeTab.value = tab
        container.settingsStore.setLastActiveTabName(tab.name)
        _searchFabVisible.value = true
        if (switchedTabs && (previousTab == MainShellTab.SETTINGS || tab == MainShellTab.SETTINGS)) {
            resetSettingsToRootAndTopSnap()
        }
        when (tab) {
            MainShellTab.HOME -> {
                requestHomeScrollToTop(ScrollTopDispatchMode.SNAP)
                val currentTagRev = container.tagFilterRevision.value
                val homeSnap = _homeState.value
                if (currentTagRev != lastAppliedTagRevision) {
                    syncHomeWithTagFilterRevisionIfNeeded()
                } else if (homeSnap.loadedOnce &&
                    homeSnap.loadedTagRevision != currentTagRev &&
                    homeLoadJob?.isActive != true
                ) {
                    loadHome(page = 1, forceNetwork = true)
                } else if (!homeSnap.loadedOnce) {
                    loadHome(page = 1, forceNetwork = false)
                }
            }
            MainShellTab.FAVORITE -> {
                requestFavoriteScrollToTop(ScrollTopDispatchMode.SNAP)
                val targetPage = if (container.settingsStore.current.infiniteScrollFavorite) {
                    1
                } else {
                    _favoriteState.value.page
                }
                loadFavorites(page = targetPage, scrollToTop = true)
            }
            MainShellTab.DOWNLOADED -> {
                requestDownloadedScrollToTop(ScrollTopDispatchMode.SNAP)
                loadDownloaded(forceRescan = !_downloadedState.value.loadedOnce)
            }
            MainShellTab.SETTINGS -> {
                if (!switchedTabs) {
                    requestSettingsScrollToTop(ScrollTopDispatchMode.SNAP)
                }
            }
        }
    }

    fun onShellResumed() {
        isShellResumed = true
        viewModelScope.launch { container.refreshResumePagesCache() }
        refreshFavoriteIdsSet()
        refreshAvoidedTagCache()
        syncRevisionsOnResume(_activeTab.value)
        if (_downloadedState.value.filterState.isActive) {
            reapplyDownloadedFilterAndSortAsync()
        }
    }

    fun onShellPaused() {
        isShellResumed = false
    }

    fun refreshFavoriteIdsSet() {
        viewModelScope.launch {
            val ids = runSuspendCatching { container.database.getAllFavoriteIds().toSet() }.getOrDefault(emptySet())
            _favoriteIdsSet.value = ids
        }
    }

    fun removeFavoriteInMemory(galleryId: Int) {
        _favoriteIdsSet.update { it - galleryId }
        _favoriteState.update { st ->
            val filtered = st.galleries.filterNot { it.id == galleryId }
            if (filtered.size == st.galleries.size) {
                st
            } else {
                val nextCount = (st.totalCount - 1).coerceAtLeast(filtered.size)
                st.copy(
                    galleries = filtered.toImmutableList(),
                    totalCount = nextCount,
                    selectedIds = (st.selectedIds - galleryId).toImmutableSet()
                )
            }
        }
    }

    fun setSearchFabVisible(visible: Boolean) {
        if (_searchFabVisible.value != visible) {
            _searchFabVisible.value = visible
        }
    }

    fun revealAvoidedGallery(galleryId: Int) {
        _revealedGalleryIds.update { it + galleryId }
    }

    fun showToast(msg: String, durationMs: Long = 1100L) {
        container.statusFeedback.show(msg, durationMs)
    }

    fun refreshAvoidedTagCache() {
        viewModelScope.launch {
            val includeOnline = container.settingsStore.current.useAccountTags
            val avoided = runSuspendCatching { container.database.getAvoidedTags(includeOnline) }.getOrDefault(emptyList())
            _avoidedTagIds.value = avoided.map { it.id }.toSet()
        }
    }

    fun syncHomeWithTagFilterRevisionIfNeeded() {
        val rev = container.tagFilterRevision.value
        if (rev != lastAppliedTagRevision) {
            lastAppliedTagRevision = rev
            _homeState.update { it.copy(page = 1) }
            requestHomeScrollToTop(ScrollTopDispatchMode.SNAP)
            loadHome(page = 1, forceNetwork = true)
        }
    }

    fun syncRevisionsOnResume(activeTab: MainShellTab) {
        if (activeTab == MainShellTab.HOME) {
            syncHomeWithTagFilterRevisionIfNeeded()
        }
        val favRev = container.favoritesRevision.value
        if (favRev != lastAppliedFavoritesRevision) {
            lastAppliedFavoritesRevision = favRev
            if (activeTab == MainShellTab.FAVORITE || _favoriteState.value.loadedOnce) {
                loadFavorites(
                    page = _favoriteState.value.page,
                    query = _favoriteState.value.query,
                    append = false,
                    scrollToTop = false
                )
            }
        }
        val statusRev = container.statusRevision.value
        if (statusRev != lastAppliedStatusRevision) {
            lastAppliedStatusRevision = statusRev
            refreshVisibleStatusBadgesSilently()
        }
    }

    private fun refreshVisibleStatusBadgesSilently() {
        viewModelScope.launch {
            val homeItems = _homeState.value.galleries
            if (homeItems.isNotEmpty()) {
                val refreshedHome = enrichStatusColors(homeItems)
                _homeState.update { prev ->
                    if (prev.galleries.size == refreshedHome.size &&
                        prev.galleries.map { it.id } == refreshedHome.map { it.id }
                    ) {
                        prev.copy(galleries = refreshedHome.toImmutableList())
                    } else {
                        prev
                    }
                }
            }
            val favItems = _favoriteState.value.galleries
            if (favItems.isNotEmpty()) {
                val refreshedFav = enrichStatusColors(favItems)
                _favoriteState.update { prev ->
                    if (prev.galleries.size == refreshedFav.size &&
                        prev.galleries.map { it.id } == refreshedFav.map { it.id }
                    ) {
                        prev.copy(galleries = refreshedFav.toImmutableList())
                    } else {
                        prev
                    }
                }
            }
        }
    }

    fun selectHomeSort(sort: SortType) {
        userManuallySelectedSort = true
        if (_homeState.value.sort == sort && _homeState.value.loadedOnce) return
        _homeState.update { it.copy(sort = sort, page = 1, requestedPage = 1) }
        requestHomeScrollToTop(ScrollTopDispatchMode.SNAP)
        loadHome(page = 1, forceNetwork = false)
    }

    fun selectHomeFeedLanguage(language: Language) {
        val normalized = if (language == Language.UNKNOWN) Language.ALL else language
        val prev = container.settingsStore.current.feedLanguage
        if (prev == normalized && _homeState.value.loadedLanguage == normalized && _homeState.value.loadedOnce) {
            return
        }
        container.settingsStore.setFeedLanguage(normalized)
        _homeState.update {
            it.copy(
                page = 1,
                requestedPage = 1,
                loadedPage = 0,
                loadedLanguage = normalized
            )
        }
        requestHomeScrollToTop(ScrollTopDispatchMode.SNAP)
        loadHome(page = 1, forceNetwork = true)
    }

    fun loadHome(
        page: Int = _homeState.value.page,
        forceNetwork: Boolean = false,
        append: Boolean = false,
        isPullRefresh: Boolean = false
    ) {
        val current = _homeState.value
        val snapNow = container.settingsStore.current
        val revNow = container.tagFilterRevision.value
        if (append && (current.appendingNextPage || current.loading || page <= current.page || page > current.totalPages)) {
            return
        }
        if (!forceNetwork && !append && current.loadedOnce &&
            page == current.loadedPage &&
            current.sort == current.loadedSort &&
            snapNow.feedLanguage == current.loadedLanguage &&
            revNow == current.loadedTagRevision &&
            snapNow.titleType == current.loadedTitleType &&
            snapNow.removeAvoidedGalleries == current.loadedRemoveAvoided
        ) {
            if (homeLoadJob?.isActive == true ||
                current.loading ||
                current.turningPage ||
                current.refreshing ||
                current.page != current.loadedPage ||
                current.requestedPage != current.loadedPage
            ) {
                homeLoadJob?.cancel()
                homeLoadJob = null
                _homeState.update { prev ->
                    prev.copy(
                        page = prev.loadedPage,
                        requestedPage = prev.loadedPage,
                        loading = false,
                        turningPage = false,
                        refreshing = false,
                        appendingNextPage = false,
                        appendErrorMessage = null
                    )
                }
            }
            return
        }
        if (append) {
            _homeState.update {
                it.copy(
                    requestedPage = page,
                    appendingNextPage = true,
                    appendErrorMessage = null
                )
            }
        } else {
            homeLoadJob?.cancel()
        }
        homeLoadJob = viewModelScope.launch {
            val snap = container.settingsStore.current
            val activeSort = _homeState.value.sort
            val globalTags = runSuspendCatching {
                container.database.getFilteredTags(includeAvoided = snap.removeAvoidedGalleries)
            }.getOrDefault(emptyList())
            val avoided = runSuspendCatching {
                container.database.getAvoidedTags(snap.useAccountTags)
            }.getOrDefault(emptyList())
            _avoidedTagIds.value = avoided.map { it.id }.toSet()

            val tagSig = ApiCachePolicy.buildTagFilterSignature(globalTags, snap.removeAvoidedGalleries)
            val cacheKey = ApiCachePolicy.buildFeedCacheKey(
                scope = "home",
                query = "",
                sort = activeSort,
                feedLanguage = snap.feedLanguage,
                tagSignature = tagSig,
                titleType = snap.titleType,
                page = page
            )

            val cachedLookup = withContext(Dispatchers.IO) {
                container.apiCache.getFeed(cacheKey)
            }
            val prevState = _homeState.value
            val filtersChanged = snap.feedLanguage != prevState.loadedLanguage ||
                container.tagFilterRevision.value != prevState.loadedTagRevision
            val isSameContextRefresh = !append && prevState.loadedOnce &&
                page == prevState.loadedPage &&
                activeSort == prevState.loadedSort &&
                !filtersChanged
            val direction = if (page >= prevState.page) 1 else -1
            val isPageTurn = !append && !isPullRefresh && !isSameContextRefresh && prevState.loadedOnce &&
                (page != prevState.loadedPage || activeSort != prevState.loadedSort)
            val shouldScrollTop = !append
            val scrollTopMode = if (isPullRefresh || isSameContextRefresh) {
                ScrollTopDispatchMode.ANIMATE
            } else {
                ScrollTopDispatchMode.SNAP
            }
            if (!forceNetwork && cachedLookup.freshness == CacheFreshness.FRESH && cachedLookup.value != null) {
                applyLoadedHomeFeed(
                    feedPage = cachedLookup.value,
                    page = page,
                    direction = direction,
                    append = append,
                    removeAvoided = snap.removeAvoidedGalleries,
                    feedLanguage = snap.feedLanguage,
                    scrollToTop = shouldScrollTop,
                    scrollTopMode = scrollTopMode
                )
                return@launch
            }

            val showInlineRefresh = (isPullRefresh || (forceNetwork && (isSameContextRefresh || filtersChanged))) &&
                prevState.galleries.isNotEmpty()
            _homeState.update {
                it.copy(
                    page = if (isPageTurn) page else it.page,
                    requestedPage = page,
                    pageDirection = direction,
                    turningPage = isPageTurn && !showInlineRefresh,
                    loading = !showInlineRefresh && !append,
                    appendingNextPage = append,
                    appendErrorMessage = null,
                    refreshing = showInlineRefresh,
                    errorMessage = if (append) it.errorMessage else null,
                    isRateLimitedError = if (append) it.isRateLimitedError else false,
                    failedPage = if (append) it.failedPage else null,
                    failedSort = if (append) it.failedSort else null
                )
            }

            val result = try {
                Result.success(
                    container.api.fetchHomeFeed(
                        page = page,
                        sort = activeSort,
                        feedLanguage = snap.feedLanguage,
                        globalTags = globalTags,
                        titleType = snap.titleType
                    )
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Result.failure(t)
            }
            result.onSuccess { feedPage ->
                withContext(Dispatchers.IO) {
                    if (forceNetwork && snap.infiniteScrollHome && page == 1) {
                        container.apiCache.invalidateFeedPagesFrom(
                            scope = "home",
                            query = "",
                            sort = activeSort,
                            feedLanguage = snap.feedLanguage,
                            tagSignature = tagSig,
                            fromPage = 2
                        )
                    }
                    container.apiCache.putFeed(cacheKey, feedPage)
                }
                applyLoadedHomeFeed(
                    feedPage = feedPage,
                    page = page,
                    direction = direction,
                    append = append,
                    removeAvoided = snap.removeAvoidedGalleries,
                    feedLanguage = snap.feedLanguage,
                    scrollToTop = shouldScrollTop,
                    scrollTopMode = scrollTopMode
                )
            }.onFailure { err ->
                val isRateLimited = (err as? MetaApiException)?.let {
                    it.statusCode == 429 || it.apiError is MetaApiError.RateLimited
                } == true || err is NhentaiApi.RateLimitException
                val isAnon = !container.loginManager.accountState.value.canSyncFavorites &&
                    container.authStore.getAuthorizationHeader() == null
                val stale = cachedLookup.value
                if (stale != null) {
                    applyLoadedHomeFeed(
                        feedPage = stale,
                        page = page,
                        direction = direction,
                        append = append,
                        removeAvoided = snap.removeAvoidedGalleries,
                        feedLanguage = snap.feedLanguage,
                        scrollToTop = shouldScrollTop,
                        scrollTopMode = scrollTopMode
                    )
                    showToast(
                        if (isRateLimited && isAnon) {
                            "Rate limited · Sign in or add API key in Settings for 2× limits"
                        } else if (isRateLimited) {
                            "Rate limited · Showing cached page"
                        } else {
                            "Offline · showing cached feed"
                        },
                        2400L
                    )
                } else if (append) {
                    val friendly = NhentaiApi.friendlyErrorMessage(err, "Unable to connect to the site")
                    _homeState.update { prev ->
                        prev.copy(
                            loading = false,
                            appendingNextPage = false,
                            appendErrorMessage = friendly,
                            turningPage = false,
                            refreshing = false
                        )
                    }
                } else {
                    val baseFriendly = NhentaiApi.friendlyErrorMessage(err, "Unable to connect to the site")
                    val friendly = if (isRateLimited && isAnon && !baseFriendly.contains("2×")) {
                        "$baseFriendly Sign in or add an API key in Settings for 2× higher rate limits."
                    } else {
                        baseFriendly
                    }
                    val hadItems = _homeState.value.galleries.isNotEmpty()
                    _homeState.update { prev ->
                        val revertedPage = if (prev.loadedOnce && prev.loadedPage > 0) prev.loadedPage else 1
                        val revertedSort = if (prev.loadedOnce && prev.galleries.isNotEmpty()) prev.loadedSort else prev.sort
                        prev.copy(
                            page = revertedPage,
                            requestedPage = revertedPage,
                            sort = revertedSort,
                            loading = false,
                            appendingNextPage = false,
                            appendErrorMessage = null,
                            turningPage = false,
                            refreshing = false,
                            errorMessage = friendly,
                            isRateLimitedError = isRateLimited,
                            failedPage = page,
                            failedSort = activeSort
                        )
                    }
                    if (hadItems) {
                        showToast(friendly, 2200L)
                    }
                }
            }
        }
    }

    private suspend fun applyLoadedHomeFeed(
        feedPage: FeedPage,
        page: Int,
        direction: Int,
        append: Boolean,
        removeAvoided: Boolean,
        feedLanguage: Language,
        scrollToTop: Boolean = !append,
        scrollTopMode: ScrollTopDispatchMode = ScrollTopDispatchMode.SNAP
    ) {
        val snapTitleType = container.settingsStore.current.titleType
        val projected = feedPage.galleries.map { it.withPreferredTitle(snapTitleType) }
        val filtered = if (removeAvoided && _avoidedTagIds.value.isNotEmpty()) {
            projected.filterNot { g ->
                g.tags.allTags.any { it.id in _avoidedTagIds.value }
            }
        } else {
            projected
        }
        val enriched = enrichStatusColors(filtered).distinctBy { it.id }
        container.feedThumbnailPrefetcher.prefetchCovers("home", enriched, retainExisting = append)
        _homeState.update { prev ->
            val merged = if (append && page > prev.page) {
                (prev.galleries + enriched).distinctBy { it.id }
            } else {
                enriched
            }
            prev.copy(
                galleries = merged.toImmutableList(),
                page = feedPage.page,
                requestedPage = feedPage.page,
                pageDirection = direction,
                turningPage = false,
                totalPages = feedPage.totalPages.coerceAtLeast(1),
                loading = false,
                appendingNextPage = false,
                appendErrorMessage = null,
                refreshing = false,
                errorMessage = null,
                isRateLimitedError = false,
                failedPage = null,
                failedSort = null,
                loadedOnce = true,
                loadedLanguage = feedLanguage,
                loadedSort = prev.sort,
                loadedPage = feedPage.page,
                loadedTagRevision = container.tagFilterRevision.value,
                loadedTitleType = snapTitleType,
                loadedRemoveAvoided = removeAvoided
            )
        }
        if (!append && scrollToTop) {
            requestHomeScrollToTop(scrollTopMode)
        }
    }

    fun loadFavorites(
        page: Int = _favoriteState.value.page,
        query: String = _favoriteState.value.query,
        append: Boolean = false,
        scrollToTop: Boolean = true,
        isPullRefresh: Boolean = false,
        scrollTopMode: ScrollTopDispatchMode = if (isPullRefresh) ScrollTopDispatchMode.ANIMATE else ScrollTopDispatchMode.SNAP
    ) {
        if (_favoriteSearchDraft.value != query && !append) {
            _favoriteSearchDraft.value = query
        }
        val current = _favoriteState.value
        if (append && (current.appendingNextPage || current.loading || current.refreshing || page <= current.page || page > current.totalPages)) {
            return
        }
        val showPullRefresh = isPullRefresh && !append
        val direction = if (page >= current.page) 1 else -1
        if (!append) {
            favLoadJob?.cancel()
        }
        favLoadJob = viewModelScope.launch {
            _favoriteState.update {
                it.copy(
                    loading = !showPullRefresh && !append,
                    refreshing = showPullRefresh,
                    appendingNextPage = append,
                    appendErrorMessage = null,
                    query = query,
                    pageDirection = direction
                )
            }
            val pageSize = 25
            val titleType = container.settingsStore.current.titleType
            val trimmedQuery = query.trim()
            val totalCount: Int
            val totalPages: Int
            val safePage: Int
            val list: List<GallerySummary>

            if (trimmedQuery.isEmpty()) {
                totalCount = runSuspendCatching { container.database.getFavoriteCount("") }.getOrDefault(0)
                totalPages = ((totalCount + pageSize - 1) / pageSize).coerceAtLeast(1)
                safePage = page.coerceIn(1, totalPages)
                list = runSuspendCatching {
                    container.database.getFavoritesPage(
                        query = "",
                        sortByTitle = false,
                        titleType = titleType,
                        limit = pageSize,
                        offset = (safePage - 1) * pageSize
                    )
                }.getOrDefault(emptyList())
                if (safePage == 1 && !append) {
                    val headId = list.firstOrNull()?.id ?: -1
                    if (totalCount != cachedFavCount || headId != cachedFavHeadId || titleType != cachedFavTitleType) {
                        cachedAllFavorites = emptyList()
                    }
                }
            } else {
                val totalAll = runSuspendCatching { container.database.getFavoriteCount("") }.getOrDefault(0)
                val headId = runSuspendCatching {
                    container.database.getFavoritesPage(
                        query = "",
                        sortByTitle = false,
                        titleType = titleType,
                        limit = 1,
                        offset = 0
                    ).firstOrNull()?.id ?: -1
                }.getOrDefault(-1)
                val allFavs = if (cachedAllFavorites.isNotEmpty() &&
                    cachedFavCount == totalAll &&
                    cachedFavHeadId == headId &&
                    cachedFavTitleType == titleType
                ) {
                    cachedAllFavorites
                } else {
                    val loaded = runSuspendCatching {
                        container.database.getFavoritesPage(
                            query = "",
                            sortByTitle = false,
                            titleType = titleType,
                            limit = 5000,
                            offset = 0
                        )
                    }.getOrDefault(emptyList())
                    cachedAllFavorites = loaded
                    cachedFavCount = totalAll
                    cachedFavHeadId = headId
                    cachedFavTitleType = titleType
                    loaded
                }
                val ranked = container.gallerySearchIndex.searchSummaries(
                    corpusId = PascalGallerySearchIndex.CORPUS_FAVORITES,
                    query = trimmedQuery,
                    items = allFavs,
                    limit = 500
                )
                totalCount = ranked.size
                totalPages = ((totalCount + pageSize - 1) / pageSize).coerceAtLeast(1)
                safePage = page.coerceIn(1, totalPages)
                val startIdx = ((safePage - 1) * pageSize).coerceAtMost(ranked.size)
                val endIdx = (startIdx + pageSize).coerceAtMost(ranked.size)
                list = if (startIdx < endIdx) ranked.subList(startIdx, endIdx) else emptyList()
            }
            val enriched = enrichStatusColors(list).distinctBy { it.id }
            container.feedThumbnailPrefetcher.prefetchCovers("favorite", enriched, retainExisting = append)
            _favoriteState.update { prev ->
                val merged = if (append && safePage > prev.page) {
                    (prev.galleries + enriched).distinctBy { it.id }
                } else {
                    enriched
                }
                prev.copy(
                    galleries = merged.toImmutableList(),
                    page = safePage,
                    pageDirection = direction,
                    totalPages = totalPages,
                    totalCount = totalCount,
                    query = query,
                    loading = false,
                    refreshing = false,
                    appendingNextPage = false,
                    appendErrorMessage = null,
                    loadedOnce = true
                )
            }
            if (!append && (scrollToTop || isPullRefresh)) {
                requestFavoriteScrollToTop(scrollTopMode)
            }
        }
    }

    fun triggerFavoriteTwoWaySync() {
        val started = container.favoriteSyncEngine.startSync {
            cachedAllFavorites = emptyList()
            cachedFavCount = -1
            cachedFavHeadId = -1
            val targetPage = if (container.settingsStore.current.infiniteScrollFavorite) {
                1
            } else {
                _favoriteState.value.page
            }
            loadFavorites(page = targetPage, query = _favoriteState.value.query, scrollToTop = true, isPullRefresh = true)
        }
        if (!started) {
            showToast("Sync is already running")
        }
    }

    suspend fun pickRandomFavoriteId(): Int? {
        val ids = runSuspendCatching { container.database.getAllFavoriteIds() }.getOrDefault(emptyList())
        return ids.randomOrNull()
    }

    suspend fun resolveRandomGalleryCandidate(preferFavorite: Boolean): RandomRollCandidateResult {
        val titleType = container.settingsStore.current.titleType
        val avoided = avoidedTagIds.value
        val revealed = revealedGalleryIds.value
        if (preferFavorite) {
            val favId = pickRandomFavoriteId() ?: return RandomRollCandidateResult.EmptyFavorites
            val summary = _favoriteState.value.galleries.firstOrNull { it.id == favId }
                ?: runSuspendCatching {
                    container.database.getGallerySummaryByIdForRandom(favId, titleType)
                }.getOrNull()
            if (summary != null) {
                container.rememberGalleryPreview(summary)
            }
            val isMasked = summary != null &&
                avoided.isNotEmpty() &&
                (summary.tags.hasAnyId(avoided) || summary.rawTagIds.any { it in avoided }) &&
                favId !in revealed
            val coverModel = container.localLibraryIndex.coverPathsById.value[favId]
                ?.takeIf { it.isNotBlank() }
                ?: summary?.thumbnailUrl?.takeIf { it.isNotBlank() }
            return RandomRollCandidateResult.Success(
                galleryId = favId,
                title = summary?.title?.takeIf { it.isNotBlank() } ?: "#$favId",
                coverModel = coverModel,
                isMasked = isMasked,
                randomMode = "RANDOM_FAVORITE"
            )
        }
        val rawDetail = try {
            container.randomGalleryPool.nextRandomGallery()
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            val isRateLimited = (err as? MetaApiException)?.let {
                it.statusCode == 429 || it.apiError is MetaApiError.RateLimited
            } == true || err is NhentaiApi.RateLimitException
            val isAnon = !container.loginManager.accountState.value.isSignedIn
            val baseFriendly = NhentaiApi.friendlyErrorMessage(
                err,
                "Cannot reach nhentai. Check your network connection or VPN."
            )
            val friendly = if (isRateLimited && isAnon && !baseFriendly.contains("2×")) {
                "$baseFriendly · Sign in for 2× rate limits."
            } else {
                baseFriendly
            }
            return RandomRollCandidateResult.Error(friendly)
        }
        val localRecord = if (rawDetail.id > 0) {
            container.localLibraryIndex.findOrProbe(rawDetail.id)
        } else {
            null
        }
        val detail = if (localRecord != null) {
            LocalLibraryIndex.mergeLocalPagesIntoDetail(rawDetail, localRecord)
        } else {
            rawDetail
        }
        if (detail.id > 0) {
            val badges = runSuspendCatching { container.database.loadGalleryBadges(detail.id) }.getOrNull()
            val isFav = (badges?.isFavorite ?: false) || detail.onlineFavorite
            val resume = badges?.resumePage ?: -1
            val status = badges?.currentStatus
            val pendingDl = badges?.isPendingDownload ?: false
            val diskCount = localRecord?.downloadedPageCount ?: detail.pages.count { !it.localPath.isNullOrBlank() }
            container.galleryDetailCache.put(
                CachedGallerySnapshot(
                    detail = detail,
                    isFavorite = isFav,
                    readingStatus = status,
                    resumePage = resume,
                    commentCount = detail.commentCount,
                    onDiskPageCount = diskCount,
                    hasPendingDbDownload = pendingDl
                )
            )
            container.rememberGalleryPreview(detail.toSummary(titleType))
        }
        val isMasked = avoided.isNotEmpty() &&
            detail.tags.hasAnyId(avoided) &&
            detail.id !in revealed
        val coverModel = container.localLibraryIndex.coverPathsById.value[detail.id]
            ?.takeIf { it.isNotBlank() }
            ?: localRecord?.coverFile?.toString()?.takeIf { it.isNotBlank() }
            ?: detail.coverUrl.ifBlank { detail.thumbnailUrl }.takeIf { it.isNotBlank() }
        return RandomRollCandidateResult.Success(
            galleryId = detail.id,
            title = detail.displayTitle(titleType),
            coverModel = coverModel,
            isMasked = isMasked,
            randomMode = "RANDOM"
        )
    }

    fun toggleFavoriteSelection(galleryId: Int) {
        if (galleryId <= 0) return
        _favoriteState.update { prev ->
            val adding = galleryId !in prev.selectedIds
            val next = if (adding) prev.selectedIds + galleryId else prev.selectedIds - galleryId
            prev.copy(
                selectedIds = next.toImmutableSet(),
                lastSelectedId = if (adding) galleryId else prev.lastSelectedId
            )
        }
    }

    fun extendFavoriteSelectionBetweenBounds() {
        _favoriteState.update { prev ->
            if (prev.selectedIds.size < 2 || prev.galleries.isEmpty()) return@update prev
            var minIdx = Int.MAX_VALUE
            var maxIdx = -1
            for (i in prev.galleries.indices) {
                if (prev.galleries[i].id in prev.selectedIds) {
                    if (i < minIdx) minIdx = i
                    if (i > maxIdx) maxIdx = i
                }
            }
            if (minIdx >= maxIdx || maxIdx < 0) return@update prev
            val filled = LinkedHashSet<Int>(prev.selectedIds)
            for (i in minIdx..maxIdx) {
                filled.add(prev.galleries[i].id)
            }
            prev.copy(selectedIds = filled.toImmutableSet())
        }
    }

    fun selectAllVisibleFavorites() {
        _favoriteState.update { prev ->
            val all = prev.galleries.map { it.id }.toSet()
            prev.copy(
                selectedIds = if (prev.selectedIds.size == all.size) persistentSetOf() else all.toImmutableSet(),
                lastSelectedId = null
            )
        }
    }

    fun clearFavoriteSelection() {
        _favoriteState.update { it.copy(selectedIds = persistentSetOf(), lastSelectedId = null) }
    }

    fun downloadSelectedFavorites() {
        val ids = _favoriteState.value.selectedIds
        if (ids.isEmpty()) return
        clearFavoriteSelection()
        viewModelScope.launch {
            val queued = withContext(Dispatchers.IO) {
                container.downloadRepository.enqueueBatchLazyByIds(ids.toList())
            }
            showToast(
                if (queued > 0) {
                    "Queued $queued selected ${if (queued == 1) "favorite" else "favorites"} for download"
                } else {
                    "Selected favorites are already downloaded"
                }
            )
        }
    }

    fun removeSelectedFavorites() {
        val ids = _favoriteState.value.selectedIds.toList()
        if (ids.isEmpty()) return
        clearFavoriteSelection()
        viewModelScope.launch {
            container.database.removeFavorites(ids)
            container.favoriteSyncEngine.enqueueBatchFavoriteIntents(ids, favorite = false)
            cachedAllFavorites = emptyList()
            cachedFavCount = -1
            cachedFavHeadId = -1
            refreshFavoriteIdsSet()
            loadFavorites(page = _favoriteState.value.page, query = _favoriteState.value.query, scrollToTop = false)
            val syncHint = if (container.loginManager.accountState.value.canSyncFavorites && !container.networkMonitor.isOnline) {
                " · Offline - queued for next sync"
            } else {
                ""
            }
            showToast("Removed ${ids.size} ${if (ids.size == 1) "favorite" else "favorites"}$syncHint")
        }
    }

    fun downloadAllFavorites() {
        viewModelScope.launch {
            val ids = runSuspendCatching { container.database.getAllFavoriteIds() }.getOrDefault(emptyList())
            if (ids.isEmpty()) {
                showToast("No favorites to download")
                return@launch
            }
            val queued = container.downloadRepository.enqueueBatchLazyByIds(ids)
            showToast(if (queued > 0) "Queued $queued favorites for download" else "All favorites are already downloaded")
        }
    }

    fun loadDownloaded(forceRescan: Boolean = true, userInitiated: Boolean = false) {
        if (!forceRescan && _downloadedState.value.loadedOnce) return
        val selectedFolder = _downloadedState.value.selectedFolder
        if (selectedFolder == null) {
            localLoadJob?.cancel()
            localLoadJob = viewModelScope.launch {
                val hadCached = allScannedItems.isNotEmpty() || container.localLibraryIndex.hasHydratedOrScanned.value
                if (!hadCached) {
                    _downloadedState.update { it.copy(loading = true) }
                }
                if (forceRescan || !container.localLibraryIndex.hasHydratedOrScanned.value) {
                    container.storageTree.invalidateDirectoryCache()
                    container.localScanner.invalidateCache()
                    container.localLibraryIndex.rescanNow(forceFullVerify = userInitiated, userInitiated = userInitiated)
                }
                val indexedItems = container.localLibraryIndex.items.value
                val roots = container.storageTree.getUsableStorageRoots().map { it.toString() }
                allScannedItems = indexedItems
                val currentSnap = _downloadedState.value
                val sorted = withContext(Dispatchers.Default) {
                    resolveLocalItems(
                        items = indexedItems,
                        query = currentSnap.query,
                        sort = currentSnap.sortConfig,
                        filter = currentSnap.filterState,
                        randomSeed = currentSnap.randomSeed
                    )
                }
                _downloadedState.update { prev ->
                    prev.copy(
                        items = sorted.toImmutableList(),
                        totalUnfilteredCount = indexedItems.size,
                        availableFolders = roots.toImmutableList(),
                        loading = false,
                        loadedOnce = true,
                        selectedPaths = prev.selectedPaths.intersect(sorted.map { it.folderPath }.toSet()).toImmutableSet()
                    )
                }
                if (userInitiated) {
                    requestDownloadedScrollToTop(ScrollTopDispatchMode.ANIMATE)
                    val msg = if (sorted.isEmpty()) {
                        "0 offline galleries found"
                    } else {
                        "Scanned ${sorted.size} offline galleries"
                    }
                    showToast(msg)
                }
            }
            return
        }
        localLoadJob?.cancel()
        localLoadJob = viewModelScope.launch {
            _downloadedState.update { it.copy(loading = true) }
            if (forceRescan) {
                container.storageTree.invalidateDirectoryCache()
                container.localScanner.invalidateCache()
            }
            val roots = container.storageTree.getUsableStorageRoots()
            val folders = roots.map { it.toString() }
            val downloadDirs = container.storageTree.resolveDownloadDirs(selectedFolder)
            val titleType = container.settingsStore.current.titleType
            val scanned = mutableListOf<LocalGalleryItem>()
            for (downloadDir in downloadDirs) {
                scanned.addAll(container.localScanner.scanFolder(downloadDir, titleType))
            }
            val uniqueScanned = scanned.distinctBy { it.folderPath }
            allScannedItems = uniqueScanned
            val currentSnap = _downloadedState.value
            val sorted = withContext(Dispatchers.Default) {
                container.gallerySearchIndex.indexLocalGalleries(uniqueScanned)
                resolveLocalItems(
                    items = uniqueScanned,
                    query = currentSnap.query,
                    sort = currentSnap.sortConfig,
                    filter = currentSnap.filterState,
                    randomSeed = currentSnap.randomSeed
                )
            }
            _downloadedState.update { prev ->
                prev.copy(
                    items = sorted.toImmutableList(),
                    totalUnfilteredCount = uniqueScanned.size,
                    availableFolders = folders.toImmutableList(),
                    loading = false,
                    loadedOnce = true,
                    selectedPaths = prev.selectedPaths.intersect(sorted.map { it.folderPath }.toSet()).toImmutableSet()
                )
            }
            if (userInitiated) {
                requestDownloadedScrollToTop(ScrollTopDispatchMode.ANIMATE)
                val msg = if (sorted.isEmpty()) {
                    "0 offline galleries found"
                } else {
                    "Scanned ${sorted.size} offline galleries"
                }
                showToast(msg)
            }
        }
    }

    fun updateDownloadedQuery(query: String) {
        if (_downloadedSearchDraft.value != query) {
            _downloadedSearchDraft.value = query
        }
        _downloadedState.update { it.copy(query = query) }
        requestDownloadedScrollToTop(ScrollTopDispatchMode.SNAP)
        reapplyDownloadedFilterAndSortAsync()
    }

    fun updateDownloadedSort(sort: LocalSortConfig) {
        container.settingsStore.setLocalSortConfig(sort)
        _downloadedState.update { it.copy(sortConfig = sort) }
        requestDownloadedScrollToTop(ScrollTopDispatchMode.SNAP)
        reapplyDownloadedFilterAndSortAsync()
    }

    fun updateDownloadedFilter(filter: LibraryFilterState) {
        _downloadedState.update { it.copy(filterState = filter) }
        requestDownloadedScrollToTop(ScrollTopDispatchMode.SNAP)
        reapplyDownloadedFilterAndSortAsync()
    }

    fun reshuffleDownloadedRandomOrder() {
        val nextSeed = PlatformTime.elapsedRealtimeMillis() xor 0x9E3779B97F4A7C15UL.toLong()
        val nextSort = _downloadedState.value.sortConfig.copy(type = LocalSortConfig.Type.RANDOM)
        _downloadedState.update {
            it.copy(
                sortConfig = nextSort,
                randomSeed = nextSeed
            )
        }
        container.settingsStore.setLocalSortConfig(nextSort)
        requestDownloadedScrollToTop(ScrollTopDispatchMode.SNAP)
        reapplyDownloadedFilterAndSortAsync()
    }

    fun toggleCollapsedLibraryGroup(groupKey: String) {
        container.settingsStore.toggleCollapsedLibraryGroupKey(groupKey)
    }

    fun expandAllLibraryGroups() {
        container.settingsStore.expandAllLibraryGroups()
    }

    private fun reapplyDownloadedFilterAndSortAsync() {
        val snap = _downloadedState.value
        localFilterJob?.cancel()
        localFilterJob = viewModelScope.launch {
            val filtered = withContext(Dispatchers.Default) {
                resolveLocalItems(
                    items = allScannedItems,
                    query = snap.query,
                    sort = snap.sortConfig,
                    filter = snap.filterState,
                    randomSeed = snap.randomSeed
                )
            }
            _downloadedState.update { prev ->
                if (prev.query != snap.query ||
                    prev.sortConfig != snap.sortConfig ||
                    prev.filterState != snap.filterState ||
                    prev.randomSeed != snap.randomSeed
                ) {
                    return@update prev
                }
                val validPaths = filtered.mapTo(HashSet(filtered.size * 2)) { it.folderPath }
                prev.copy(
                    items = filtered.toImmutableList(),
                    selectedPaths = prev.selectedPaths.filter { it in validPaths }.toImmutableSet()
                )
            }
        }
    }

    fun updateDownloadedFolderFilter(folderPath: String?) {
        _downloadedState.update { it.copy(selectedFolder = folderPath) }
        requestDownloadedScrollToTop(ScrollTopDispatchMode.SNAP)
        loadDownloaded(forceRescan = true)
    }

    fun toggleDownloadedSelection(folderPath: String) {
        _downloadedState.update { prev ->
            val adding = folderPath !in prev.selectedPaths
            val next = if (adding) prev.selectedPaths + folderPath else prev.selectedPaths - folderPath
            prev.copy(
                selectedPaths = next.toImmutableSet(),
                lastSelectedPath = if (adding) folderPath else prev.lastSelectedPath
            )
        }
    }

    fun extendDownloadedSelectionBetweenBounds() {
        _downloadedState.update { prev ->
            if (prev.selectedPaths.size < 2 || prev.items.isEmpty()) return@update prev
            var minIdx = Int.MAX_VALUE
            var maxIdx = -1
            for (i in prev.items.indices) {
                if (prev.items[i].folderPath in prev.selectedPaths) {
                    if (i < minIdx) minIdx = i
                    if (i > maxIdx) maxIdx = i
                }
            }
            if (minIdx >= maxIdx || maxIdx < 0) return@update prev
            val filled = LinkedHashSet<String>(prev.selectedPaths)
            for (i in minIdx..maxIdx) {
                filled.add(prev.items[i].folderPath)
            }
            prev.copy(selectedPaths = filled.toImmutableSet())
        }
    }

    fun selectAllDownloaded() {
        _downloadedState.update { prev ->
            val all = prev.items.map { it.folderPath }.toSet()
            prev.copy(
                selectedPaths = if (prev.selectedPaths.size == all.size) persistentSetOf() else all.toImmutableSet(),
                lastSelectedPath = null
            )
        }
    }

    fun clearDownloadedSelection() {
        _downloadedState.update { it.copy(selectedPaths = persistentSetOf(), lastSelectedPath = null) }
    }

    fun exportSelectedDownloaded(asPdf: Boolean) {
        val current = _downloadedState.value
        val targets = current.items.filter { it.folderPath in current.selectedPaths }
        if (targets.isEmpty()) return
        val format = if (asPdf) GalleryExportFormat.PDF else GalleryExportFormat.ZIP
        container.downloadRepository.enqueueExportBatch(
            items = targets,
            format = format,
            shareAfter = targets.size == 1
        )
        clearDownloadedSelection()
        showToast("Exporting ${targets.size} gallery(ies) as ${format.label}")
    }

    suspend fun deleteLocalDownloadedItems(targets: List<LocalGalleryItem>): Pair<Int, Long> {
        if (targets.isEmpty()) return 0 to 0L
        var removedCount = 0
        var freedBytes = 0L
        withContext(Dispatchers.IO) {
            val fs = PlatformFs.fileSystem
            val deletedTargets = ArrayList<Pair<Int, String?>>(targets.size)
            targets.forEach { item ->
                if (item.containerFormat.isArchiveFile) {
                    ArchiveDocumentEngine.closeSessionsSync(item.folderPath)
                }
                val deleted = runCatching {
                    fs.deleteRecursively(item.folderPath.toPath())
                    !fs.exists(item.folderPath.toPath())
                }.getOrDefault(false)
                if (deleted) {
                    removedCount++
                    freedBytes += item.totalSizeBytes.coerceAtLeast(0L)
                }
                if (item.id > 0) {
                    container.database.removePendingDownload(item.id)
                }
                deletedTargets.add(item.id to item.folderPath)
            }
            container.localLibraryIndex.onGalleriesDeletedBatch(deletedTargets)
            container.storageTree.invalidateDirectoryCache()
        }
        loadDownloaded(forceRescan = true)
        return removedCount to freedBytes
    }

    fun deleteSelectedDownloaded() {
        val current = _downloadedState.value
        val targets = current.items.filter { it.folderPath in current.selectedPaths }
        if (targets.isEmpty()) return
        viewModelScope.launch {
            val (removedCount, _) = deleteLocalDownloadedItems(targets)
            clearDownloadedSelection()
            showToast("Deleted $removedCount downloaded gallery(ies)")
        }
    }

    private suspend fun resolveLocalItems(
        items: List<LocalGalleryItem>,
        query: String,
        sort: LocalSortConfig,
        filter: LibraryFilterState,
        randomSeed: Long
    ): List<LocalGalleryItem> {
        val trimmed = query.trim()
        val base = if (trimmed.isNotEmpty()) {
            container.gallerySearchIndex.searchLocalGalleries(
                query = trimmed,
                items = items,
                limit = 500
            )
        } else {
            items
        }
        val filtered = if (filter.isActive) {
            val resumeById = container.resumePagesById.value
            val archiveByPath = container.archiveResumeStore.pagesByPath.value
            val favIds = _favoriteIdsSet.value
            base.filter { item ->
                val resume = LibraryShelfPolicy.resolveResumePageForLocalItem(item, resumeById, archiveByPath)
                LibraryShelfPolicy.matchesFilter(item, filter, resume, favIds)
            }
        } else {
            base
        }
        return if (trimmed.isNotEmpty()) {
            filtered
        } else {
            applyLocalSortOnly(filtered, sort, randomSeed)
        }
    }

    private fun applyLocalSortOnly(
        items: List<LocalGalleryItem>,
        sort: LocalSortConfig,
        randomSeed: Long
    ): List<LocalGalleryItem> {
        return if (sort.type == LocalSortConfig.Type.RANDOM) {
            LibraryShelfPolicy.sortDeterministicRandom(items, randomSeed)
        } else {
            items.sortedWith(LocalSortComparators.comparatorFor(sort))
        }
    }

    private suspend fun enrichStatusColors(items: List<GallerySummary>): List<GallerySummary> {
        if (items.isEmpty()) return items
        val ids = items.map { it.id }.distinct()
        val statuses = runSuspendCatching { container.database.getStatusesForGalleries(ids) }.getOrDefault(emptyMap())
        return items.map { summary ->
            val st = statuses[summary.id]
            if (st != null) {
                if (summary.statusName == st.name && summary.statusColorArgb == st.colorArgb) {
                    summary
                } else {
                    summary.copy(statusName = st.name, statusColorArgb = st.colorArgb)
                }
            } else if (summary.statusName != null || summary.statusColorArgb != null) {
                summary.copy(statusName = null, statusColorArgb = null)
            } else {
                summary
            }
        }
    }
}
