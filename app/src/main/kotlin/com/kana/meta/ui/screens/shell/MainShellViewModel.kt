package com.kana.meta.ui.screens.shell

import com.kana.meta.core.util.runSuspendCatching

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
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
import com.kana.meta.core.policy.PaginatedFeedKeyPolicy
import com.kana.meta.core.policy.ScrollTopCommand
import com.kana.meta.core.policy.ScrollTopDispatchMode
import com.kana.meta.core.policy.ScrollViewportTracker
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.archive.ArchiveDocumentEngine
import com.kana.meta.data.archive.GalleryExportFormat
import com.kana.meta.data.cache.CachedGallerySnapshot
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.data.storage.DownloadRootStatus
import com.kana.meta.data.storage.LocalLibraryIndex
import com.kana.meta.data.tags.PascalGallerySearchIndex
import com.kana.meta.ui.components.MainShellTab
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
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
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

@Immutable
sealed interface RandomRollCandidateResult {
    @Immutable
    data class Success(
        val galleryId: Int,
        val title: String,
        val coverModel: Any?,
        val isMasked: Boolean,
        val randomMode: String
    ) : RandomRollCandidateResult

    data object EmptyFavorites : RandomRollCandidateResult

    @Immutable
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
    val refreshing: Boolean = false,
    val appendingNextPage: Boolean = false,
    val appendErrorMessage: String? = null,
    val errorMessage: String? = null,
    val isRateLimitedError: Boolean = false,
    val failedPage: Int? = null,
    val failedSort: SortType? = null,
    val loadedOnce: Boolean = false,
    val loadedLanguage: Language = Language.ALL,
    val loadedSort: SortType = SortType.POPULAR_WEEKLY,
    val loadedPage: Int = 0,
    val loadedTagRevision: Long = -1L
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
    val lastSelectedId: Int? = null,
    val loadedPage: Int = 1,
    val loadedQuery: String = ""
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
    val backgroundSyncing: Boolean = false,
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
            MainShellTab.entries.getOrElse(snap.lastActiveTabOrdinal) { MainShellTab.HOME }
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

    private val initialLocalSortConfig: LocalSortConfig = container.settingsStore.current.localSortConfig
    private val initialSeedItems: List<LocalGalleryItem> = container.localLibraryIndex.items.value

    private val _downloadedState = MutableStateFlow(
        run {
            val initialSeed = 0x5EED_CAFE_1200L
            val initialSorted = if (initialSeedItems.isNotEmpty()) {
                applyLocalSortOnly(initialSeedItems, initialLocalSortConfig, initialSeed)
            } else {
                emptyList()
            }
            DownloadedTabUiState(
                items = initialSorted.toImmutableList(),
                totalUnfilteredCount = initialSeedItems.size,
                sortConfig = initialLocalSortConfig,
                randomSeed = initialSeed,
                loadedOnce = initialSeedItems.isNotEmpty() || container.localLibraryIndex.hasHydratedOrScanned.value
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

    private val _settingsPopToRootNonce = MutableStateFlow(0L)
    val settingsPopToRootNonce: StateFlow<Long> = _settingsPopToRootNonce.asStateFlow()

    private val _settingsActiveCategoryId = MutableStateFlow<String?>(null)
    val settingsActiveCategoryId: StateFlow<String?> = _settingsActiveCategoryId.asStateFlow()

    private val _settingsPushSequence = MutableStateFlow(0)
    val settingsPushSequence: StateFlow<Int> = _settingsPushSequence.asStateFlow()

    private var lastHandledSettingsPushSequence: Int = 0

    private val _settingsInstantResetNonce = MutableStateFlow(0)
    val settingsInstantResetNonce: StateFlow<Int> = _settingsInstantResetNonce.asStateFlow()

    private var pendingSettingsRootReset: Boolean = false
    val hasPendingSettingsRootReset: Boolean
        get() = pendingSettingsRootReset

    private val settingsCategoryScrollTrackersMap: ConcurrentHashMap<String, ScrollViewportTracker> =
        ConcurrentHashMap<String, ScrollViewportTracker>().apply {
            listOf(
                "appearance",
                "browsing",
                "reader",
                "network",
                "storage",
                "privacy",
                "backup_about"
            ).forEach { id -> put(id, ScrollViewportTracker()) }
        }
    val settingsCategoryScrollTrackers: Map<String, ScrollViewportTracker>
        get() = settingsCategoryScrollTrackersMap

    val isSettingsTabActive: Boolean
        get() = _activeTab.value == MainShellTab.SETTINGS

    private var homeLoadJob: Job? = null
    private var favLoadJob: Job? = null
    private var localLoadJob: Job? = null
    private var localFilterJob: Job? = null
    private var favQueryDebounceJob: Job? = null
    private var downQueryDebounceJob: Job? = null
    private var lastAppliedTagRevision: Long = container.tagFilterRevision.value
    private var isShellResumed: Boolean = true
    private var userManuallySelectedSort: Boolean = false
    private var allScannedLocalItems: List<LocalGalleryItem> = initialSeedItems
    private var lastAppliedIndexItems: List<LocalGalleryItem>? = initialSeedItems.takeIf { it.isNotEmpty() }
    private var cachedAllFavorites: List<GallerySummary> = emptyList()
    private var cachedFavCount: Int = -1
    private var cachedFavHeadId: Int = -1
    private var cachedFavTitleType: TitleType? = null

    init {
        refreshAvoidedTagCache()
        refreshFavoriteIdsSet()
        if (container.settingsStore.current.onboardingCompleted) {
            when (initialTab) {
                MainShellTab.HOME -> ensureHomeInitialized()
                MainShellTab.FAVORITE -> loadFavorites(page = 1, scrollToTop = true)
                MainShellTab.DOWNLOADED -> loadDownloaded(forceRescan = false, userInitiated = false)
                MainShellTab.SETTINGS -> Unit
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            val usable = runCatching {
                container.storageTree.getUsableStorageRoots().map { it.absolutePath }
            }.getOrDefault(emptyList())
            if (usable.isNotEmpty()) {
                _downloadedState.update { prev ->
                    if (prev.availableFolders.isNotEmpty()) prev else prev.copy(availableFolders = usable.toImmutableList())
                }
            }
        }
        viewModelScope.launch {
            combine(
                container.localLibraryIndex.items,
                container.localLibraryIndex.hasHydratedOrScanned,
                container.localLibraryIndex.isScanning
            ) { items, hasHydrated, isScanning ->
                Triple(items, hasHydrated, isScanning)
            }.collectLatest { (items, hasHydrated, isScanning) ->
                if (_downloadedState.value.selectedFolder != null) return@collectLatest
                val currentState = _downloadedState.value
                val unmaterializedNonEmpty = currentState.items.isEmpty() &&
                    items.isNotEmpty() &&
                    currentState.query.isBlank() &&
                    !currentState.filterState.isActive
                val itemsChanged = lastAppliedIndexItems == null ||
                    (items !== lastAppliedIndexItems && items != lastAppliedIndexItems) ||
                    unmaterializedNonEmpty
                if (!itemsChanged) {
                    _downloadedState.update { prev ->
                        prev.copy(
                            totalUnfilteredCount = items.size,
                            backgroundSyncing = isScanning,
                            loadedOnce = prev.loadedOnce || hasHydrated || items.isNotEmpty()
                        )
                    }
                    return@collectLatest
                }
                val resolved = withContext(Dispatchers.Default) {
                    resolveLocalItems(
                        items = items,
                        query = currentState.query,
                        sort = currentState.sortConfig,
                        filter = currentState.filterState,
                        randomSeed = currentState.randomSeed
                    )
                }
                allScannedLocalItems = items
                lastAppliedIndexItems = items
                _downloadedState.update { prev ->
                    if (prev.selectedFolder != null) return@update prev
                    val nextSelected = if (prev.selectedPaths.isEmpty()) {
                        prev.selectedPaths
                    } else {
                        val validPaths = resolved.mapTo(HashSet(resolved.size * 2)) { it.folderPath }
                        prev.selectedPaths.filter { it in validPaths }.toImmutableSet()
                    }
                    prev.copy(
                        items = resolved.toImmutableList(),
                        totalUnfilteredCount = items.size,
                        backgroundSyncing = isScanning,
                        loadedOnce = prev.loadedOnce || hasHydrated || items.isNotEmpty(),
                        selectedPaths = nextSelected
                    )
                }
            }
        }
        viewModelScope.launch {
            container.downloadRepository.completedLibraryVersion.collect { version ->
                if (version > 0 && _downloadedState.value.selectedFolder != null) {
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
            var lastSavePath = container.settingsStore.current.savePath
            var lastRemoveAvoided = container.settingsStore.current.removeAvoidedGalleries
            var lastUseAccountTags = container.settingsStore.current.useAccountTags
            container.settingsStore.state.collect { snap ->
                val langChanged = snap.feedLanguage != lastLang
                val defaultSortChanged = snap.defaultSortType != lastDefaultSort
                val titleTypeChanged = snap.titleType != lastTitleType
                val savePathChanged = snap.savePath != lastSavePath
                val removeAvoidedChanged = snap.removeAvoidedGalleries != lastRemoveAvoided
                val useAccountTagsChanged = snap.useAccountTags != lastUseAccountTags
                if (savePathChanged) {
                    lastSavePath = snap.savePath
                    val refreshedFolders = withContext(Dispatchers.IO) {
                        runCatching {
                            container.storageTree.getUsableStorageRoots().map { it.absolutePath }
                        }.getOrDefault(emptyList())
                    }
                    if (refreshedFolders.isNotEmpty()) {
                        _downloadedState.update { it.copy(availableFolders = refreshedFolders.toImmutableList()) }
                    }
                }
                if (langChanged) {
                    lastLang = snap.feedLanguage
                }
                if (defaultSortChanged) {
                    lastDefaultSort = snap.defaultSortType
                }
                if (removeAvoidedChanged) {
                    lastRemoveAvoided = snap.removeAvoidedGalleries
                }
                if (useAccountTagsChanged) {
                    lastUseAccountTags = snap.useAccountTags
                }
                if (titleTypeChanged) {
                    lastTitleType = snap.titleType
                    _homeState.update { prev ->
                        if (prev.galleries.isEmpty()) {
                            prev
                        } else {
                            prev.copy(
                                galleries = prev.galleries
                                    .map { it.withPreferredTitle(snap.titleType) }
                                    .toImmutableList()
                            )
                        }
                    }
                    if (_favoriteState.value.loadedOnce) {
                        loadFavorites(page = _favoriteState.value.page, scrollToTop = false)
                    }
                    withContext(Dispatchers.Default) {
                        container.localLibraryIndex.reapplyTitleType(snap.titleType)
                    }
                    if (_downloadedState.value.selectedFolder != null) {
                        loadDownloaded(forceRescan = true)
                    }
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
                    _homeState.update {
                        it.copy(
                            page = 1,
                            errorMessage = null,
                            isRateLimitedError = false,
                            failedPage = null,
                            failedSort = null
                        )
                    }
                    requestHomeScrollToTop(ScrollTopDispatchMode.SNAP)
                    loadHome(page = 1, forceNetwork = false)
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
        if (_activeTab.value == MainShellTab.SETTINGS) {
            resetSettingsToRootAndTopSnap()
        }
        _activeTab.value = MainShellTab.HOME
        _homeState.update {
            it.copy(
                sort = snap.defaultSortType,
                loadedLanguage = snap.feedLanguage,
                page = 1
            )
        }
        requestHomeScrollToTop()
        loadHome(page = 1, forceNetwork = true)
    }

    fun settingsCategoryScrollTracker(categoryId: String): ScrollViewportTracker {
        return settingsCategoryScrollTrackersMap.getOrPut(categoryId) { ScrollViewportTracker() }
    }

    fun pushSettingsCategory(categoryId: String) {
        _settingsActiveCategoryId.value = categoryId
        _settingsPushSequence.value += 1
    }

    fun popSettingsCategory() {
        _settingsActiveCategoryId.value = null
    }

    fun consumeSettingsPushResetIfNew(sequence: Int): Boolean {
        if (sequence > lastHandledSettingsPushSequence) {
            lastHandledSettingsPushSequence = sequence
            return true
        }
        return false
    }

    fun resetSettingsToRootAndTopSnap() {
        pendingSettingsRootReset = false
        _settingsActiveCategoryId.value = null
        settingsScrollTracker.updatePosition(0, 0)
        settingsCategoryScrollTrackersMap.values.forEach { tracker ->
            tracker.updatePosition(0, 0)
        }
        _settingsInstantResetNonce.value += 1
        requestSettingsScrollToTop(ScrollTopDispatchMode.SNAP)
    }

    fun consumeDeferredSettingsResetIfHidden() {
        if (_activeTab.value != MainShellTab.SETTINGS && pendingSettingsRootReset) {
            resetSettingsToRootAndTopSnap()
        }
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
                        isPullRefresh = true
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
                if (_settingsActiveCategoryId.value != null) {
                    popSettingsCategory()
                } else {
                    _settingsPopToRootNonce.value += 1L
                }
            }
        }
    }

    fun selectTab(tab: MainShellTab) {
        val previousTab = _activeTab.value
        _activeTab.value = tab
        container.settingsStore.setLastActiveTabOrdinal(tab.ordinal)
        _searchFabVisible.value = true
        val switchedTabs = previousTab != tab
        if (switchedTabs && previousTab == MainShellTab.SETTINGS && tab != MainShellTab.SETTINGS) {
            pendingSettingsRootReset = true
        } else if (switchedTabs && tab == MainShellTab.SETTINGS && pendingSettingsRootReset) {
            resetSettingsToRootAndTopSnap()
        }
        when (tab) {
            MainShellTab.HOME -> {
                if (switchedTabs) {
                    homeScrollTracker.updatePosition(0, 0)
                }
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
                if (switchedTabs) {
                    favoriteScrollTracker.updatePosition(0, 0)
                }
                requestFavoriteScrollToTop(ScrollTopDispatchMode.SNAP)
                val targetPage = if (container.settingsStore.current.infiniteScrollFavorite) {
                    1
                } else {
                    _favoriteState.value.page
                }
                loadFavorites(page = targetPage, scrollToTop = true)
            }
            MainShellTab.DOWNLOADED -> {
                if (switchedTabs) {
                    downloadedScrollTracker.updatePosition(0, 0)
                }
                requestDownloadedScrollToTop(ScrollTopDispatchMode.SNAP)
                loadDownloaded(forceRescan = false, userInitiated = false)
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
        container.refreshResumeMapAsync()
        refreshFavoriteIdsSet()
        refreshAvoidedTagCache()
        if (_activeTab.value == MainShellTab.HOME) {
            syncHomeWithTagFilterRevisionIfNeeded()
        }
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

    fun setFavoriteSearchDraft(query: String, immediate: Boolean = false) {
        _favoriteSearchDraft.value = query
        favQueryDebounceJob?.cancel()
        if (immediate || query.isBlank()) {
            if (_favoriteState.value.query != query) {
                loadFavorites(page = 1, query = query, scrollToTop = true)
            }
        } else {
            favQueryDebounceJob = viewModelScope.launch {
                delay(140L)
                if (_favoriteState.value.query != query) {
                    loadFavorites(page = 1, query = query, scrollToTop = true)
                }
            }
        }
    }

    fun setDownloadedSearchDraft(query: String, immediate: Boolean = false) {
        _downloadedSearchDraft.value = query
        downQueryDebounceJob?.cancel()
        if (immediate || query.isBlank()) {
            if (_downloadedState.value.query != query) {
                applyDownloadedQuery(query)
            }
        } else {
            downQueryDebounceJob = viewModelScope.launch {
                delay(140L)
                if (_downloadedState.value.query != query) {
                    applyDownloadedQuery(query)
                }
            }
        }
    }

    fun updateSettingsSearchQuery(query: String) {
        if (_settingsSearchQuery.value != query) {
            _settingsSearchQuery.value = query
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

    fun dismissHomeError() {
        _homeState.update {
            it.copy(errorMessage = null, isRateLimitedError = false, failedPage = null, failedSort = null)
        }
    }

    fun retryFailedHomeRequest() {
        val snap = _homeState.value
        val targetSort = snap.failedSort ?: snap.sort
        val targetPage = snap.failedPage ?: snap.page
        if (targetSort != snap.sort) {
            _homeState.update { it.copy(sort = targetSort) }
        }
        loadHome(page = targetPage, forceNetwork = true)
    }

    fun selectHomeFeedLanguage(language: Language) {
        if (container.settingsStore.current.feedLanguage == language) return
        container.settingsStore.setFeedLanguage(language)
    }

    fun selectHomeSort(sort: SortType) {
        userManuallySelectedSort = true
        if (_homeState.value.sort == sort && _homeState.value.loadedOnce && _homeState.value.errorMessage == null) return
        _homeState.update {
            it.copy(sort = sort, errorMessage = null, isRateLimitedError = false, failedPage = null, failedSort = null)
        }
        requestHomeScrollToTop()
        loadHome(page = 1, forceNetwork = false)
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
        if (append) {
            if (current.appendingNextPage || current.loading || page <= current.page) {
                return
            }
        } else if (!forceNetwork && current.loadedOnce &&
            page == current.loadedPage &&
            current.sort == current.loadedSort &&
            snapNow.feedLanguage == current.loadedLanguage &&
            revNow == current.loadedTagRevision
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
        homeLoadJob?.cancel()
        homeLoadJob = viewModelScope.launch {
            val snap = container.settingsStore.current
            val activeSort = _homeState.value.sort
            val tagRevision = container.tagFilterRevision.value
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
                tagRevision != prevState.loadedTagRevision
            val isSameContextRefresh = !append && prevState.loadedOnce &&
                page == prevState.loadedPage &&
                activeSort == prevState.loadedSort &&
                !filtersChanged
            val basePage = if (prevState.loadedPage > 0) prevState.loadedPage else prevState.page
            val direction = if (page >= basePage) 1 else -1
            val isPageTurn = !append && !isPullRefresh && !isSameContextRefresh && !filtersChanged &&
                prevState.loadedOnce &&
                page != prevState.loadedPage &&
                activeSort == prevState.loadedSort
            val shouldScrollTop = !append
            val scrollTopMode = if (isPullRefresh || isSameContextRefresh) {
                ScrollTopDispatchMode.ANIMATE
            } else {
                ScrollTopDispatchMode.SNAP
            }
            if (!forceNetwork && cachedLookup.freshness == CacheFreshness.FRESH && cachedLookup.value != null) {
                applyLoadedHomeFeed(
                    feedPage = cachedLookup.value,
                    activeSort = activeSort,
                    direction = direction,
                    append = append,
                    removeAvoided = snap.removeAvoidedGalleries,
                    feedLanguage = snap.feedLanguage,
                    tagRevision = tagRevision,
                    scrollToTop = shouldScrollTop,
                    scrollTopMode = scrollTopMode
                )
                return@launch
            }

            val showInlineRefresh = (isPullRefresh || (forceNetwork && (isSameContextRefresh || filtersChanged))) &&
                prevState.galleries.isNotEmpty()
            _homeState.update {
                it.copy(
                    page = if (isPageTurn || activeSort != prevState.loadedSort) page else it.page,
                    requestedPage = page,
                    pageDirection = direction,
                    turningPage = isPageTurn && !showInlineRefresh,
                    loading = !showInlineRefresh && !append,
                    refreshing = showInlineRefresh,
                    appendingNextPage = append,
                    appendErrorMessage = null,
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
                withContext(NonCancellable + Dispatchers.IO) {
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
                    activeSort = activeSort,
                    direction = direction,
                    append = append,
                    removeAvoided = snap.removeAvoidedGalleries,
                    feedLanguage = snap.feedLanguage,
                    tagRevision = tagRevision,
                    scrollToTop = shouldScrollTop,
                    scrollTopMode = scrollTopMode
                )
            }.onFailure { err ->
                val isRateLimited = isRateLimitError(err)
                val isAnonymous = isAnonymousAccount()
                if (isTransportNetworkError(err)) {
                    container.maybeAutoEnableIspBypassOnError(err)
                }
                val stale = cachedLookup.value
                if (stale != null) {
                    applyLoadedHomeFeed(
                        feedPage = stale,
                        activeSort = activeSort,
                        direction = direction,
                        append = append,
                        removeAvoided = snap.removeAvoidedGalleries,
                        feedLanguage = snap.feedLanguage,
                        tagRevision = tagRevision,
                        scrollToTop = shouldScrollTop,
                        scrollTopMode = scrollTopMode
                    )
                    if (isRateLimited) {
                        val pillMsg = if (isAnonymous) {
                            "Rate limited · Sign in or add API key in Settings for 2× limits"
                        } else {
                            "Rate limited · Showing cached page"
                        }
                        container.statusFeedback.show(pillMsg, 2400L)
                    } else {
                        showToast("Offline · showing cached feed")
                    }
                } else if (append) {
                    val rawFriendly = NhentaiApi.friendlyErrorMessage(err, "Cannot reach nhentai. Check your network connection or VPN.")
                    val friendly = if (isRateLimited) formatRateLimitMessage(rawFriendly, isAnonymous) else rawFriendly
                    _homeState.update { prev ->
                        prev.copy(
                            loading = false,
                            turningPage = false,
                            refreshing = false,
                            appendingNextPage = false,
                            appendErrorMessage = friendly
                        )
                    }
                } else {
                    val rawFriendly = NhentaiApi.friendlyErrorMessage(err, "Cannot reach nhentai. Check your network connection or VPN.")
                    val friendly = if (isRateLimited) formatRateLimitMessage(rawFriendly, isAnonymous) else rawFriendly
                    val hadItems = _homeState.value.galleries.isNotEmpty()
                    _homeState.update { prev ->
                        val revertedPage = if (prev.loadedOnce && prev.loadedPage > 0) prev.loadedPage else 1
                        val revertedSort = if (prev.loadedOnce && prev.galleries.isNotEmpty()) prev.loadedSort else prev.sort
                        prev.copy(
                            page = revertedPage,
                            requestedPage = revertedPage,
                            sort = revertedSort,
                            loading = false,
                            turningPage = false,
                            refreshing = false,
                            appendingNextPage = false,
                            appendErrorMessage = null,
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

    private fun isRateLimitError(err: Throwable): Boolean {
        return when (err) {
            is MetaApiException -> err.statusCode == 429 || err.apiError is MetaApiError.RateLimited
            is NhentaiApi.RateLimitException -> true
            is NhentaiApi.HttpStatusException -> err.code == 429
            else -> false
        }
    }

    private fun isTransportNetworkError(err: Throwable): Boolean {
        return when (err) {
            is MetaApiException -> err.statusCode == null && err.apiError is MetaApiError.NetworkTransport
            is NhentaiApi.HttpStatusException -> false
            is IOException -> true
            else -> false
        }
    }

    private fun isAnonymousAccount(): Boolean {
        return !container.loginManager.accountState.value.canSyncFavorites &&
            container.authStore.getAuthorizationHeader() == null
    }

    private fun formatRateLimitMessage(baseFriendly: String, isAnonymous: Boolean): String {
        if (!isAnonymous) return baseFriendly
        if (baseFriendly.contains("2×") ||
            baseFriendly.contains("2x", ignoreCase = true) ||
            baseFriendly.contains("Sign in", ignoreCase = true)
        ) {
            return baseFriendly
        }
        return "$baseFriendly Sign in or add an API key in Settings for 2× higher rate limits."
    }

    private suspend fun applyLoadedHomeFeed(
        feedPage: com.kana.meta.core.model.FeedPage,
        activeSort: SortType,
        direction: Int,
        append: Boolean,
        removeAvoided: Boolean,
        feedLanguage: Language,
        tagRevision: Long,
        scrollToTop: Boolean = !append,
        scrollTopMode: ScrollTopDispatchMode = ScrollTopDispatchMode.SNAP
    ) {
        val activeTitleType = container.settingsStore.current.titleType
        val avoidedIds = _avoidedTagIds.value
        val projected = feedPage.galleries.map { it.withPreferredTitle(activeTitleType) }
        val filtered = if (removeAvoided && avoidedIds.isNotEmpty()) {
            projected.filterNot { g -> g.tags.hasAnyId(avoidedIds) }
        } else {
            projected
        }
        val enriched = enrichStatusColors(filtered).distinctBy { it.id }
        withContext(Dispatchers.IO) {
            container.feedThumbnailPrefetcher.prefetchCovers("home", enriched, retainExisting = append)
        }
        _homeState.update { prev ->
            val merged = if (append) {
                PaginatedFeedKeyPolicy.deduplicatePreservingOrder(
                    existing = prev.galleries,
                    incoming = enriched,
                    append = true,
                    idOf = { it.id }
                ).toImmutableList()
            } else {
                enriched.toImmutableList()
            }
            prev.copy(
                galleries = merged,
                page = feedPage.page,
                requestedPage = feedPage.page,
                pageDirection = direction,
                turningPage = false,
                totalPages = feedPage.totalPages.coerceAtLeast(1),
                loading = false,
                refreshing = false,
                appendingNextPage = false,
                appendErrorMessage = null,
                errorMessage = null,
                isRateLimitedError = false,
                failedPage = null,
                failedSort = null,
                loadedOnce = true,
                loadedLanguage = feedLanguage,
                loadedSort = activeSort,
                loadedPage = feedPage.page,
                loadedTagRevision = tagRevision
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
        scrollTopMode: ScrollTopDispatchMode = if (isPullRefresh) {
            ScrollTopDispatchMode.ANIMATE
        } else {
            ScrollTopDispatchMode.SNAP
        }
    ) {
        val curFav = _favoriteState.value
        if (append && (curFav.appendingNextPage || curFav.loading || curFav.refreshing || page <= curFav.page)) {
            return
        }
        if (!append && favQueryDebounceJob?.isActive != true && _favoriteSearchDraft.value != query) {
            _favoriteSearchDraft.value = query
        }
        val showPullRefresh = isPullRefresh && !append
        val direction = if (page >= curFav.page) 1 else -1
        favLoadJob?.cancel()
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
            try {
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
                withContext(Dispatchers.IO) {
                    container.feedThumbnailPrefetcher.prefetchCovers("favorite", enriched, retainExisting = append)
                }
                _favoriteState.update { prev ->
                    val merged = if (append) {
                        PaginatedFeedKeyPolicy.deduplicatePreservingOrder(
                            existing = prev.galleries,
                            incoming = enriched,
                            append = true,
                            idOf = { it.id }
                        ).toImmutableList()
                    } else {
                        enriched.toImmutableList()
                    }
                    prev.copy(
                        galleries = merged,
                        page = safePage,
                        pageDirection = direction,
                        totalPages = totalPages,
                        totalCount = totalCount,
                        query = query,
                        loading = false,
                        refreshing = false,
                        appendingNextPage = false,
                        appendErrorMessage = null,
                        loadedOnce = true,
                        loadedPage = safePage,
                        loadedQuery = query
                    )
                }
                if (!append && (scrollToTop || isPullRefresh)) {
                    requestFavoriteScrollToTop(scrollTopMode)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _favoriteState.update { prev ->
                    prev.copy(
                        loading = false,
                        refreshing = false,
                        appendingNextPage = false,
                        appendErrorMessage = if (append) (t.message ?: "Failed to load more favorites") else prev.appendErrorMessage
                    )
                }
            }
        }
    }

    fun triggerFavoriteTwoWaySync() {
        val started = container.favoriteSyncEngine.startSync {
            cachedAllFavorites = emptyList()
            cachedFavCount = -1
            cachedFavHeadId = -1
            val targetFavPage = if (container.settingsStore.current.infiniteScrollFavorite) {
                1
            } else {
                _favoriteState.value.page
            }
            loadFavorites(
                page = targetFavPage,
                query = _favoriteState.value.query,
                scrollToTop = false
            )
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
            if (isTransportNetworkError(err)) {
                container.maybeAutoEnableIspBypassOnError(err)
            }
            val isRateLimited = isRateLimitError(err)
            val isAnonymous = isAnonymousAccount()
            val rawFriendly = NhentaiApi.friendlyErrorMessage(
                err,
                "Cannot reach nhentai. Check your network connection or VPN."
            )
            val friendly = if (isRateLimited) formatRateLimitMessage(rawFriendly, isAnonymous) else rawFriendly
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
            ?: localRecord?.coverFile?.absolutePath?.takeIf { it.isNotBlank() }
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
            val batch = ids.map { id ->
                val matched = _favoriteState.value.galleries.firstOrNull { it.id == id }
                Triple(id, matched?.title ?: "Gallery #$id", matched?.thumbnailUrl.orEmpty())
            }
            val queued = withContext(Dispatchers.IO) {
                container.downloadRepository.enqueueBatchLazyByIds(batch)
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
            val ids = try {
                container.database.getAllFavoriteIds()
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                emptyList()
            }
            if (ids.isEmpty()) {
                showToast("No favorites to download")
                return@launch
            }
            val visibleById = _favoriteState.value.galleries.associateBy { it.id }
            val batch = ids.map { id ->
                val vis = visibleById[id]
                Triple(id, vis?.title ?: "Gallery #$id", vis?.thumbnailUrl.orEmpty())
            }
            val queued = withContext(Dispatchers.IO) {
                container.downloadRepository.enqueueBatchLazyByIds(batch)
            }
            showToast(if (queued > 0) "Queued $queued favorites for download" else "All favorites are already downloaded")
        }
    }

    fun loadDownloaded(forceRescan: Boolean = true, userInitiated: Boolean = false) {
        val selectedFolder = _downloadedState.value.selectedFolder
        if (selectedFolder == null && !forceRescan && !userInitiated) {
            if (container.localLibraryIndex.hasHydratedOrScanned.value) {
                container.localLibraryIndex.refreshIncrementalAsync()
            } else {
                container.localLibraryIndex.warmUpAsync()
            }
            return
        }
        if (selectedFolder != null && !forceRescan && !userInitiated && _downloadedState.value.loadedOnce) {
            return
        }
        localLoadJob?.cancel()
        val launchedJob = viewModelScope.launch {
            _downloadedState.update { it.copy(loading = true) }
            try {
                val folders = withContext(Dispatchers.IO) {
                    container.storageTree.getUsableStorageRoots().map { it.absolutePath }
                }
                if (selectedFolder == null) {
                    if (userInitiated) {
                        withContext(Dispatchers.IO) {
                            container.settingsStore.reconcileStorageRootAsync(maxAttempts = 2)
                            container.storageTree.invalidateDirectoryCache()
                            container.localScanner.invalidateCache()
                        }
                    }
                    container.localLibraryIndex.rescanNow(
                        forceFullVerify = userInitiated,
                        userInitiated = userInitiated
                    )
                    val latestItems = container.localLibraryIndex.items.value
                    lastAppliedIndexItems = latestItems
                    allScannedLocalItems = latestItems
                    val curSnap = _downloadedState.value
                    val sorted = withContext(Dispatchers.Default) {
                        resolveLocalItems(
                            items = latestItems,
                            query = curSnap.query,
                            sort = curSnap.sortConfig,
                            filter = curSnap.filterState,
                            randomSeed = curSnap.randomSeed
                        )
                    }
                    _downloadedState.update { prev ->
                        val validPaths = sorted.mapTo(HashSet(sorted.size * 2)) { it.folderPath }
                        prev.copy(
                            items = sorted.toImmutableList(),
                            totalUnfilteredCount = latestItems.size,
                            availableFolders = folders.toImmutableList(),
                            loading = false,
                            loadedOnce = true,
                            selectedPaths = prev.selectedPaths.filter { it in validPaths }.toImmutableSet()
                        )
                    }
                    if (userInitiated) {
                        requestDownloadedScrollToTop(ScrollTopDispatchMode.ANIMATE)
                        val diag = container.localLibraryIndex.diagnostics.value
                        val msg = when {
                            diag.warningMessage != null -> diag.warningMessage
                            latestItems.isEmpty() -> "0 offline galleries found"
                            else -> "Scanned ${latestItems.size} offline galleries"
                        }
                        showToast(msg)
                    }
                } else {
                    val (downloadDirs, extraArchives) = withContext(Dispatchers.IO) {
                        container.storageTree.resolveDownloadDirs(selectedFolder) to
                            container.storageTree.resolveArchiveScanDirs(selectedFolder)
                    }
                    val titleType = container.settingsStore.current.titleType
                    val result = try {
                        container.localScanner.scanIncremental(
                            downloadDirs = downloadDirs,
                            existingByPath = container.localLibraryIndex.currentSnapshotMap(),
                            preferredTitle = titleType,
                            forceFullVerify = userInitiated,
                            extraArchiveDirs = extraArchives
                        )
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        return@launch
                    }
                    val confirmedEmptyFolder = result.rootProbes.isNotEmpty() &&
                        !result.hadAccessDeniedError &&
                        result.rootProbes.all { it.status == DownloadRootStatus.OK_EMPTY }
                    val previousItems = allScannedLocalItems
                    val uniqueScanned = if (result.items.isEmpty() &&
                        previousItems.isNotEmpty() &&
                        (!userInitiated || !confirmedEmptyFolder)
                    ) {
                        previousItems
                    } else {
                        result.items
                    }
                    withContext(Dispatchers.Default) {
                        container.gallerySearchIndex.indexLocalGalleries(uniqueScanned)
                    }
                    allScannedLocalItems = uniqueScanned
                    val curSnap = _downloadedState.value
                    val sorted = withContext(Dispatchers.Default) {
                        resolveLocalItems(
                            items = uniqueScanned,
                            query = curSnap.query,
                            sort = curSnap.sortConfig,
                            filter = curSnap.filterState,
                            randomSeed = curSnap.randomSeed
                        )
                    }
                    _downloadedState.update { prev ->
                        val validPaths = sorted.mapTo(HashSet(sorted.size * 2)) { it.folderPath }
                        prev.copy(
                            items = sorted.toImmutableList(),
                            totalUnfilteredCount = container.localLibraryIndex.items.value.size.coerceAtLeast(uniqueScanned.size),
                            availableFolders = folders.toImmutableList(),
                            loading = false,
                            loadedOnce = true,
                            selectedPaths = prev.selectedPaths.filter { it in validPaths }.toImmutableSet()
                        )
                    }
                    if (userInitiated) {
                        requestDownloadedScrollToTop(ScrollTopDispatchMode.ANIMATE)
                        val msg = if (uniqueScanned.isEmpty()) {
                            "0 offline galleries found in selected folder"
                        } else {
                            "Scanned ${uniqueScanned.size} offline galleries"
                        }
                        showToast(msg)
                    }
                }
            } finally {
                if (localLoadJob == null || localLoadJob === coroutineContext[kotlinx.coroutines.Job]) {
                    _downloadedState.update { prev -> if (prev.loading) prev.copy(loading = false) else prev }
                }
            }
        }
        localLoadJob = launchedJob
    }

    fun updateDownloadedQuery(query: String) {
        downQueryDebounceJob?.cancel()
        _downloadedSearchDraft.value = query
        applyDownloadedQuery(query)
    }

    private fun applyDownloadedQuery(query: String) {
        if (!_downloadedState.value.loadedOnce) {
            _downloadedState.update { it.copy(query = query) }
            loadDownloaded(forceRescan = true)
            requestDownloadedScrollToTop(ScrollTopDispatchMode.SNAP)
            return
        }
        _downloadedState.update { it.copy(query = query) }
        reapplyDownloadedFilterAndSortAsync(scrollToTop = true)
    }

    fun updateDownloadedSort(sort: LocalSortConfig) {
        container.settingsStore.setLocalSortConfig(sort)
        _downloadedState.update { it.copy(sortConfig = sort) }
        reapplyDownloadedFilterAndSortAsync(scrollToTop = true)
    }

    fun updateDownloadedFilter(filter: LibraryFilterState) {
        _downloadedState.update { it.copy(filterState = filter) }
        reapplyDownloadedFilterAndSortAsync(scrollToTop = true)
    }

    fun reshuffleDownloadedRandomOrder() {
        val nextSeed = System.nanoTime() xor 0x9E3779B97F4A7C15UL.toLong()
        _downloadedState.update {
            it.copy(
                sortConfig = it.sortConfig.copy(type = LocalSortConfig.Type.RANDOM),
                randomSeed = nextSeed
            )
        }
        container.settingsStore.setLocalSortConfig(
            _downloadedState.value.sortConfig.copy(type = LocalSortConfig.Type.RANDOM)
        )
        reapplyDownloadedFilterAndSortAsync(scrollToTop = true)
    }

    fun toggleCollapsedLibraryGroup(groupKey: String) {
        val cur = container.settingsStore.current.collapsedLibraryGroupKeys
        val next = if (groupKey in cur) cur - groupKey else cur + groupKey
        container.settingsStore.setCollapsedLibraryGroupKeys(next)
    }

    fun expandAllLibraryGroups() {
        container.settingsStore.setCollapsedLibraryGroupKeys(emptySet())
    }

    private fun reapplyDownloadedFilterAndSortAsync(scrollToTop: Boolean = false) {
        val source = allScannedLocalItems
        localFilterJob?.cancel()
        val snap = _downloadedState.value
        localFilterJob = viewModelScope.launch {
            val resolved = withContext(Dispatchers.Default) {
                resolveLocalItems(
                    items = source,
                    query = snap.query,
                    sort = snap.sortConfig,
                    filter = snap.filterState,
                    randomSeed = snap.randomSeed
                )
            }
            var committed = false
            _downloadedState.update { prev ->
                if (prev.query != snap.query ||
                    prev.sortConfig != snap.sortConfig ||
                    prev.filterState != snap.filterState ||
                    prev.randomSeed != snap.randomSeed
                ) {
                    return@update prev
                }
                committed = true
                val nextSelected = if (prev.selectedPaths.isEmpty()) {
                    prev.selectedPaths
                } else {
                    val validSet = resolved.mapTo(HashSet(resolved.size * 2)) { it.folderPath }
                    prev.selectedPaths.filter { it in validSet }.toImmutableSet()
                }
                prev.copy(
                    items = resolved.toImmutableList(),
                    selectedPaths = nextSelected
                )
            }
            if (committed && scrollToTop) {
                requestDownloadedScrollToTop(ScrollTopDispatchMode.SNAP)
            }
        }
    }

    fun updateDownloadedFolderFilter(folderPath: String?) {
        _downloadedState.update { it.copy(selectedFolder = folderPath) }
        if (folderPath == null) {
            localLoadJob?.cancel()
            val cachedItems = container.localLibraryIndex.items.value
            lastAppliedIndexItems = cachedItems
            allScannedLocalItems = cachedItems
            viewModelScope.launch {
                val snap = _downloadedState.value
                val sorted = withContext(Dispatchers.Default) {
                    container.gallerySearchIndex.indexLocalGalleries(cachedItems)
                    resolveLocalItems(
                        items = cachedItems,
                        query = snap.query,
                        sort = snap.sortConfig,
                        filter = snap.filterState,
                        randomSeed = snap.randomSeed
                    )
                }
                var committed = false
                _downloadedState.update { prev ->
                    if (prev.selectedFolder != null) return@update prev
                    committed = true
                    prev.copy(
                        items = sorted.toImmutableList(),
                        totalUnfilteredCount = cachedItems.size,
                        loading = false,
                        loadedOnce = prev.loadedOnce || container.localLibraryIndex.hasHydratedOrScanned.value
                    )
                }
                if (committed) {
                    requestDownloadedScrollToTop(ScrollTopDispatchMode.SNAP)
                }
            }
            container.localLibraryIndex.refreshIncrementalAsync()
        } else {
            loadDownloaded(forceRescan = true)
            requestDownloadedScrollToTop(ScrollTopDispatchMode.SNAP)
        }
    }

    fun toggleDownloadedSelection(folderPath: String) {
        _downloadedState.update { prev ->
            val adding = folderPath !in prev.selectedPaths
            val next = if (adding) {
                prev.selectedPaths + folderPath
            } else {
                prev.selectedPaths - folderPath
            }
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

    fun exportSelectedDownloaded(asPdf: Boolean): List<UUID> {
        return exportSelectedDownloaded(if (asPdf) GalleryExportFormat.PDF else GalleryExportFormat.ZIP)
    }

    fun exportSelectedDownloaded(format: GalleryExportFormat): List<UUID> {
        val current = _downloadedState.value
        val targets = current.items.filter { it.folderPath in current.selectedPaths }
        if (targets.isEmpty()) return emptyList()
        val workIds = container.downloadRepository.enqueueExportBatch(targets, format)
        clearDownloadedSelection()
        if (workIds.isEmpty()) {
            showToast("Could not queue export")
        }
        return workIds
    }

    suspend fun deleteLocalDownloadedItems(targets: List<LocalGalleryItem>): Pair<Int, Long> {
        if (targets.isEmpty()) return 0 to 0L
        var deletedCount = 0
        var reclaimedBytes = 0L
        withContext(Dispatchers.IO) {
            val deletedIndexTargets = ArrayList<Pair<Int, String?>>(targets.size)
            for (item in targets) {
                ArchiveDocumentEngine.closeSessionsSync(item.folderPath)
                val targetFile = File(item.folderPath)
                val existed = targetFile.exists()
                val approxBytes = item.totalSizeBytes.coerceAtLeast(0L)
                val removed = try {
                    if (existed) {
                        val fastDeleted = if (container.rootManager.isFuseBypassActive()) {
                            com.kana.meta.core.util.runSuspendCatching {
                                container.rootManager.deleteGalleryTreeFast(targetFile)
                            }.getOrDefault(false)
                        } else {
                            false
                        }
                        if (fastDeleted) {
                            true
                        } else {
                            targetFile.deleteRecursively()
                        }
                    } else {
                        true
                    }
                } catch (_: SecurityException) {
                    false
                }
                if (removed || !targetFile.exists()) {
                    deletedCount++
                    reclaimedBytes += approxBytes
                    container.localScanner.invalidateCache(item.folderPath)
                    deletedIndexTargets.add(item.id to item.folderPath)
                    if (item.id > 0) {
                        container.galleryDetailCache.invalidate(item.id)
                        container.database.removePendingDownload(item.id)
                    }
                }
            }
            if (deletedIndexTargets.isNotEmpty()) {
                container.localLibraryIndex.onGalleriesDeletedBatch(deletedIndexTargets)
            }
            container.storageTree.invalidateDirectoryCache()
        }
        val deletedPathSet = targets.mapTo(HashSet()) { it.folderPath }
        _downloadedState.update { prev ->
            if (prev.selectedPaths.none { it in deletedPathSet }) {
                prev
            } else {
                prev.copy(selectedPaths = (prev.selectedPaths - deletedPathSet).toImmutableSet())
            }
        }
        if (_downloadedState.value.selectedFolder != null) {
            loadDownloaded(forceRescan = true)
        }
        return deletedCount to reclaimedBytes
    }

    fun deleteSelectedDownloaded() {
        val current = _downloadedState.value
        val targets = current.items.filter { it.folderPath in current.selectedPaths }
        if (targets.isEmpty()) return
        viewModelScope.launch {
            val (deletedCount, _) = deleteLocalDownloadedItems(targets)
            clearDownloadedSelection()
            showToast("Deleted $deletedCount downloaded gallery(ies)")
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
        val ids = ArrayList<Int>(items.size)
        for (item in items) {
            if (item.id > 0 && item.statusColorArgb == null) ids.add(item.id)
        }
        if (ids.isEmpty()) return items
        val statusMap = runSuspendCatching { container.database.getStatusesForGalleries(ids) }.getOrDefault(emptyMap())
        if (statusMap.isEmpty()) return items
        return items.map { summary ->
            val st = statusMap[summary.id]
            if (st != null && summary.statusColorArgb == null) {
                summary.copy(statusName = st.name, statusColorArgb = st.colorArgb)
            } else {
                summary
            }
        }
    }

    class Factory(private val container: MetaContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return MainShellViewModel(container) as T
        }
    }
}
