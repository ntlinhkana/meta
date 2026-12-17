package com.kana.meta.ui.screens.shell

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kana.meta.core.model.FeedPage
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.LocalSortConfig
import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.ApiCachePolicy
import com.kana.meta.core.policy.CacheFreshness
import com.kana.meta.core.policy.LocalSortComparators
import com.kana.meta.core.policy.OneShotScrollNonceTracker
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.archive.ArchiveDocumentEngine
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.data.tags.PascalGallerySearchIndex
import com.kana.meta.platform.PlatformFs
import com.kana.meta.ui.components.MainShellTab
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.Path.Companion.toPath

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
    val loadingMore: Boolean = false,
    val refreshing: Boolean = false,
    val errorMessage: String? = null,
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
    val loadingMore: Boolean = false,
    val loadedOnce: Boolean = false
)

@Immutable
data class DownloadedTabUiState(
    val items: ImmutableList<LocalGalleryItem> = persistentListOf(),
    val availableFolders: ImmutableList<String> = persistentListOf(),
    val selectedFolder: String? = null,
    val query: String = "",
    val sortConfig: LocalSortConfig = LocalSortConfig(),
    val loading: Boolean = false,
    val loadedOnce: Boolean = false,
    val selectedPaths: ImmutableSet<String> = persistentSetOf()
) {
    val selectionMode: Boolean
        get() = selectedPaths.isNotEmpty()
}

class MainShellViewModel(
    val container: MetaContainer
) : ViewModel() {

    private val _activeTab = MutableStateFlow(MainShellTab.HOME)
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
        DownloadedTabUiState(sortConfig = container.settingsStore.current.localSortConfig)
    )
    val downloadedState: StateFlow<DownloadedTabUiState> = _downloadedState.asStateFlow()

    private val _avoidedTagIds = MutableStateFlow<Set<Int>>(emptySet())
    val avoidedTagIds: StateFlow<Set<Int>> = _avoidedTagIds.asStateFlow()

    private val _revealedGalleryIds = MutableStateFlow<Set<Int>>(emptySet())
    val revealedGalleryIds: StateFlow<Set<Int>> = _revealedGalleryIds.asStateFlow()

    private val _searchFabVisible = MutableStateFlow(true)
    val searchFabVisible: StateFlow<Boolean> = _searchFabVisible.asStateFlow()

    private val _homeScrollToTopNonce = MutableStateFlow(0L)
    val homeScrollToTopNonce: StateFlow<Long> = _homeScrollToTopNonce.asStateFlow()

    private val _favoriteScrollToTopNonce = MutableStateFlow(0L)
    val favoriteScrollToTopNonce: StateFlow<Long> = _favoriteScrollToTopNonce.asStateFlow()

    private val homeScrollNonceTracker = OneShotScrollNonceTracker()
    private val favoriteScrollNonceTracker = OneShotScrollNonceTracker()

    var savedHomeScrollIndex: Int = 0
        private set
    var savedHomeScrollOffset: Int = 0
        private set
    var savedFavoriteScrollIndex: Int = 0
        private set
    var savedFavoriteScrollOffset: Int = 0
        private set
    var savedDownloadedScrollIndex: Int = 0
        private set
    var savedDownloadedScrollOffset: Int = 0
        private set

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
    private var lastAppliedIndexItems: List<LocalGalleryItem>? = null

    init {
        refreshAvoidedTagCache()
        val initialIndexedItems = container.localLibraryIndex.items.value
        if (initialIndexedItems.isNotEmpty()) {
            allScannedItems = initialIndexedItems
            lastAppliedIndexItems = initialIndexedItems
            val initialSorted = initialIndexedItems.sortedWith(
                LocalSortComparators.comparatorFor(container.settingsStore.current.localSortConfig)
            )
            _downloadedState.update { prev ->
                prev.copy(
                    items = initialSorted.toImmutableList(),
                    loading = false,
                    loadedOnce = true
                )
            }
        }
        if (container.settingsStore.current.onboardingCompleted) {
            ensureHomeInitialized()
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
                    currentState.query.isBlank()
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
                val sorted = withContext(Dispatchers.Default) {
                    resolveLocalItems(indexedItems, query, sort)
                }
                lastAppliedIndexItems = indexedItems
                _downloadedState.update { prev ->
                    prev.copy(
                        items = sorted.toImmutableList(),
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
            var lastLang = container.settingsStore.current.feedLanguage
            var lastDefaultSort = container.settingsStore.current.defaultSortType
            var lastTitleType = container.settingsStore.current.titleType
            var lastRemoveAvoided = container.settingsStore.current.removeAvoidedGalleries
            container.settingsStore.state.collect { snap ->
                val langChanged = snap.feedLanguage != lastLang
                val defaultSortChanged = snap.defaultSortType != lastDefaultSort
                val titleTypeChanged = snap.titleType != lastTitleType
                val removeAvoidedChanged = snap.removeAvoidedGalleries != lastRemoveAvoided
                if (langChanged) {
                    lastLang = snap.feedLanguage
                }
                if (defaultSortChanged) {
                    lastDefaultSort = snap.defaultSortType
                }
                if (titleTypeChanged) {
                    lastTitleType = snap.titleType
                }
                if (removeAvoidedChanged) {
                    lastRemoveAvoided = snap.removeAvoidedGalleries
                    refreshAvoidedTagCache()
                }
                if (defaultSortChanged && (!userManuallySelectedSort || !_homeState.value.loadedOnce)) {
                    _homeState.update { it.copy(sort = snap.defaultSortType, page = 1) }
                    if (_homeState.value.loadedOnce) {
                        loadHome(page = 1, forceNetwork = false)
                    }
                } else if ((langChanged || removeAvoidedChanged) && _homeState.value.loadedOnce) {
                    loadHome(page = 1, forceNetwork = false)
                } else if (titleTypeChanged && _homeState.value.loadedOnce) {
                    loadHome(page = _homeState.value.page, forceNetwork = false)
                }
                if (titleTypeChanged) {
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
            }
        }
        viewModelScope.launch {
            container.favoritesRevision.collect { rev ->
                if (rev != lastAppliedFavoritesRevision) {
                    lastAppliedFavoritesRevision = rev
                    cachedAllFavorites = emptyList()
                    cachedFavCount = -1
                    cachedFavHeadId = -1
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
        requestHomeScrollToTop()
        loadHome(page = 1, forceNetwork = false)
    }

    fun requestHomeScrollToTop() {
        savedHomeScrollIndex = 0
        savedHomeScrollOffset = 0
        _homeScrollToTopNonce.update { it + 1L }
    }

    fun consumeHomeScrollToTop(nonce: Long): Boolean {
        return homeScrollNonceTracker.consumeIfPending(nonce)
    }

    fun saveHomeScrollPosition(firstVisibleItemIndex: Int, firstVisibleItemScrollOffset: Int) {
        savedHomeScrollIndex = firstVisibleItemIndex.coerceAtLeast(0)
        savedHomeScrollOffset = firstVisibleItemScrollOffset.coerceAtLeast(0)
    }

    fun consumeFavoriteScrollToTop(nonce: Long): Boolean {
        return favoriteScrollNonceTracker.consumeIfPending(nonce)
    }

    fun saveFavoriteScrollPosition(firstVisibleItemIndex: Int, firstVisibleItemScrollOffset: Int) {
        savedFavoriteScrollIndex = firstVisibleItemIndex.coerceAtLeast(0)
        savedFavoriteScrollOffset = firstVisibleItemScrollOffset.coerceAtLeast(0)
    }

    fun saveDownloadedScrollPosition(firstVisibleItemIndex: Int, firstVisibleItemScrollOffset: Int) {
        savedDownloadedScrollIndex = firstVisibleItemIndex.coerceAtLeast(0)
        savedDownloadedScrollOffset = firstVisibleItemScrollOffset.coerceAtLeast(0)
    }

    fun selectTab(tab: MainShellTab) {
        _activeTab.value = tab
        _searchFabVisible.value = true
        when (tab) {
            MainShellTab.HOME -> {
                if (!_homeState.value.loadedOnce) loadHome(page = 1, forceNetwork = false)
            }
            MainShellTab.FAVORITE -> loadFavorites(
                page = _favoriteState.value.page,
                scrollToTop = !_favoriteState.value.loadedOnce
            )
            MainShellTab.DOWNLOADED -> loadDownloaded(forceRescan = !_downloadedState.value.loadedOnce)
            MainShellTab.SETTINGS -> Unit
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
            val avoided = runCatching { container.database.getAvoidedTags(includeOnline) }.getOrDefault(emptyList())
            _avoidedTagIds.value = avoided.map { it.id }.toSet()
        }
    }

    fun syncHomeWithTagFilterRevisionIfNeeded() {
        val rev = container.tagFilterRevision.value
        if (rev != lastAppliedTagRevision) {
            lastAppliedTagRevision = rev
            _homeState.update { it.copy(page = 1) }
            requestHomeScrollToTop()
            loadHome(page = 1, forceNetwork = false)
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
        _homeState.update { it.copy(sort = sort, page = 1) }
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
        if (append && (current.loadingMore || current.loading || page <= current.page || page > current.totalPages)) {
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
            return
        }
        if (append) {
            _homeState.update {
                it.copy(
                    requestedPage = page,
                    loadingMore = true,
                    errorMessage = null
                )
            }
        } else {
            homeLoadJob?.cancel()
        }
        homeLoadJob = viewModelScope.launch {
            val snap = container.settingsStore.current
            val activeSort = _homeState.value.sort
            val globalTags = runCatching {
                container.database.getFilteredTags(includeAvoided = snap.removeAvoidedGalleries)
            }.getOrDefault(emptyList())
            val avoided = runCatching {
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
            val direction = if (page >= _homeState.value.page) 1 else -1
            val isPageTurn = !append && !isPullRefresh && _homeState.value.loadedOnce &&
                (page != _homeState.value.loadedPage || activeSort != _homeState.value.loadedSort)
            if (!forceNetwork && cachedLookup.freshness == CacheFreshness.FRESH && cachedLookup.value != null) {
                applyLoadedHomeFeed(
                    feedPage = cachedLookup.value,
                    page = page,
                    direction = direction,
                    append = append,
                    removeAvoided = snap.removeAvoidedGalleries,
                    feedLanguage = snap.feedLanguage
                )
                return@launch
            }

            _homeState.update {
                it.copy(
                    page = if (isPageTurn) page else it.page,
                    requestedPage = page,
                    pageDirection = direction,
                    turningPage = isPageTurn,
                    loading = !isPullRefresh && !append,
                    loadingMore = append,
                    refreshing = isPullRefresh,
                    errorMessage = null
                )
            }

            val result = runCatching {
                container.api.fetchHomeFeed(
                    page = page,
                    sort = activeSort,
                    feedLanguage = snap.feedLanguage,
                    globalTags = globalTags,
                    titleType = snap.titleType
                )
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
                    feedLanguage = snap.feedLanguage
                )
            }.onFailure { err ->
                val stale = cachedLookup.value
                if (stale != null) {
                    applyLoadedHomeFeed(
                        feedPage = stale,
                        page = page,
                        direction = direction,
                        append = append,
                        removeAvoided = snap.removeAvoidedGalleries,
                        feedLanguage = snap.feedLanguage
                    )
                    showToast("Offline · showing cached feed")
                } else {
                    _homeState.update { prev ->
                        prev.copy(
                            loading = false,
                            loadingMore = false,
                            turningPage = false,
                            refreshing = false,
                            errorMessage = NhentaiApi.friendlyErrorMessage(err, "Unable to connect to the site")
                        )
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
        feedLanguage: Language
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
        container.feedThumbnailPrefetcher.prefetchCovers("home", enriched)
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
                loadingMore = false,
                refreshing = false,
                errorMessage = null,
                loadedOnce = true,
                loadedLanguage = feedLanguage,
                loadedSort = prev.sort,
                loadedPage = feedPage.page,
                loadedTagRevision = container.tagFilterRevision.value,
                loadedTitleType = container.settingsStore.current.titleType,
                loadedRemoveAvoided = removeAvoided
            )
        }
        if (!append) {
            savedHomeScrollIndex = 0
            savedHomeScrollOffset = 0
            _homeScrollToTopNonce.update { it + 1L }
        }
    }

    fun loadFavorites(
        page: Int = _favoriteState.value.page,
        query: String = _favoriteState.value.query,
        append: Boolean = false,
        scrollToTop: Boolean = true
    ) {
        val current = _favoriteState.value
        if (append && (current.loadingMore || current.loading || page <= current.page || page > current.totalPages)) {
            return
        }
        val direction = if (page >= current.page) 1 else -1
        if (append) {
            _favoriteState.update { it.copy(loadingMore = true, pageDirection = direction) }
        } else {
            favLoadJob?.cancel()
        }
        favLoadJob = viewModelScope.launch {
            _favoriteState.update {
                it.copy(
                    loading = !append,
                    loadingMore = append,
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
                totalCount = runCatching { container.database.getFavoriteCount("") }.getOrDefault(0)
                totalPages = ((totalCount + pageSize - 1) / pageSize).coerceAtLeast(1)
                safePage = page.coerceIn(1, totalPages)
                list = runCatching {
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
                val totalAll = runCatching { container.database.getFavoriteCount("") }.getOrDefault(0)
                val headId = runCatching {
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
                    val loaded = runCatching {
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
            container.feedThumbnailPrefetcher.prefetchCovers("favorite", enriched)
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
                    loadingMore = false,
                    loadedOnce = true
                )
            }
            if (!append && scrollToTop) {
                savedFavoriteScrollIndex = 0
                savedFavoriteScrollOffset = 0
                _favoriteScrollToTopNonce.update { it + 1L }
            }
        }
    }

    fun triggerFavoriteTwoWaySync() {
        val started = container.favoriteSyncEngine.startSync {
            cachedAllFavorites = emptyList()
            cachedFavCount = -1
            cachedFavHeadId = -1
            loadFavorites(page = 1, query = _favoriteState.value.query)
        }
        if (!started) {
            showToast("Sync is already running")
        }
    }

    suspend fun pickRandomFavoriteId(): Int? {
        val ids = runCatching { container.database.getAllFavoriteIds() }.getOrDefault(emptyList())
        return ids.randomOrNull()
    }

    fun downloadAllFavorites() {
        viewModelScope.launch {
            val ids = runCatching { container.database.getAllFavoriteIds() }.getOrDefault(emptyList())
            if (ids.isEmpty()) {
                showToast("No favorites to download")
                return@launch
            }
            var queued = 0
            for (id in ids) {
                if (container.storageTree.findGalleryFolder(id) == null) {
                    container.downloadRepository.enqueueById(id)
                    queued++
                }
            }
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
                val sorted = withContext(Dispatchers.Default) {
                    resolveLocalItems(
                        items = indexedItems,
                        query = _downloadedState.value.query,
                        sort = _downloadedState.value.sortConfig
                    )
                }
                _downloadedState.update { prev ->
                    prev.copy(
                        items = sorted.toImmutableList(),
                        availableFolders = roots.toImmutableList(),
                        loading = false,
                        loadedOnce = true,
                        selectedPaths = prev.selectedPaths.intersect(sorted.map { it.folderPath }.toSet()).toImmutableSet()
                    )
                }
                if (userInitiated) {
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
            val sorted = withContext(Dispatchers.Default) {
                container.gallerySearchIndex.indexLocalGalleries(uniqueScanned)
                resolveLocalItems(
                    items = uniqueScanned,
                    query = _downloadedState.value.query,
                    sort = _downloadedState.value.sortConfig
                )
            }
            _downloadedState.update { prev ->
                prev.copy(
                    items = sorted.toImmutableList(),
                    availableFolders = folders.toImmutableList(),
                    loading = false,
                    loadedOnce = true,
                    selectedPaths = prev.selectedPaths.intersect(sorted.map { it.folderPath }.toSet()).toImmutableSet()
                )
            }
            if (userInitiated) {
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
        val sort = _downloadedState.value.sortConfig
        _downloadedState.update { it.copy(query = query) }
        localFilterJob?.cancel()
        localFilterJob = viewModelScope.launch {
            val filtered = withContext(Dispatchers.Default) {
                resolveLocalItems(allScannedItems, query, sort)
            }
            _downloadedState.update { prev ->
                if (prev.query != query) return@update prev
                val validPaths = filtered.mapTo(HashSet(filtered.size * 2)) { it.folderPath }
                prev.copy(
                    items = filtered.toImmutableList(),
                    selectedPaths = prev.selectedPaths.filter { it in validPaths }.toImmutableSet()
                )
            }
        }
    }

    fun updateDownloadedSort(sort: LocalSortConfig) {
        container.settingsStore.setLocalSortConfig(sort)
        val query = _downloadedState.value.query
        _downloadedState.update { it.copy(sortConfig = sort) }
        localFilterJob?.cancel()
        localFilterJob = viewModelScope.launch {
            val sorted = withContext(Dispatchers.Default) {
                resolveLocalItems(allScannedItems, query, sort)
            }
            _downloadedState.update { prev ->
                if (prev.sortConfig != sort) return@update prev
                prev.copy(items = sorted.toImmutableList())
            }
        }
    }

    fun updateDownloadedFolderFilter(folderPath: String?) {
        _downloadedState.update { it.copy(selectedFolder = folderPath) }
        loadDownloaded(forceRescan = true)
    }

    fun toggleDownloadedSelection(folderPath: String) {
        _downloadedState.update { prev ->
            val next = if (folderPath in prev.selectedPaths) {
                prev.selectedPaths - folderPath
            } else {
                prev.selectedPaths + folderPath
            }
            prev.copy(selectedPaths = next.toImmutableSet())
        }
    }

    fun selectAllDownloaded() {
        _downloadedState.update { prev ->
            val all = prev.items.map { it.folderPath }.toSet()
            prev.copy(selectedPaths = if (prev.selectedPaths.size == all.size) persistentSetOf() else all.toImmutableSet())
        }
    }

    fun clearDownloadedSelection() {
        _downloadedState.update { it.copy(selectedPaths = persistentSetOf()) }
    }

    fun exportSelectedDownloaded(asPdf: Boolean) {
        val current = _downloadedState.value
        val targets = current.items.filter { it.folderPath in current.selectedPaths }
        if (targets.isEmpty()) return
        targets.forEachIndexed { idx, item ->
            container.downloadRepository.enqueueExport(
                item = item,
                asPdf = asPdf,
                shareAfter = targets.size == 1 && idx == 0
            )
        }
        clearDownloadedSelection()
        showToast("Exporting ${targets.size} gallery(ies) as ${if (asPdf) "PDF" else "ZIP"}")
    }

    fun deleteSelectedDownloaded() {
        val current = _downloadedState.value
        val targets = current.items.filter { it.folderPath in current.selectedPaths }
        if (targets.isEmpty()) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                val fs = PlatformFs.fileSystem
                val deletedTargets = ArrayList<Pair<Int, String?>>(targets.size)
                targets.forEach { item ->
                    if (item.containerFormat.isArchiveFile) {
                        ArchiveDocumentEngine.closeSessionsSync(item.folderPath)
                    }
                    runCatching { fs.deleteRecursively(item.folderPath.toPath()) }
                    if (item.id > 0) {
                        container.database.removePendingDownload(item.id)
                    }
                    deletedTargets.add(item.id to item.folderPath)
                }
                container.localLibraryIndex.onGalleriesDeletedBatch(deletedTargets)
                container.storageTree.invalidateDirectoryCache()
            }
            clearDownloadedSelection()
            loadDownloaded(forceRescan = true)
            showToast("Deleted ${targets.size} downloaded gallery(ies)")
        }
    }

    private suspend fun resolveLocalItems(
        items: List<LocalGalleryItem>,
        query: String,
        sort: LocalSortConfig
    ): List<LocalGalleryItem> {
        val trimmed = query.trim()
        if (trimmed.isNotEmpty()) {
            return container.gallerySearchIndex.searchLocalGalleries(
                query = trimmed,
                items = items,
                limit = 500
            )
        }
        return if (sort.type == LocalSortConfig.Type.RANDOM) {
            items.shuffled()
        } else {
            items.sortedWith(LocalSortComparators.comparatorFor(sort))
        }
    }

    private suspend fun enrichStatusColors(items: List<GallerySummary>): List<GallerySummary> {
        if (items.isEmpty()) return items
        val ids = items.map { it.id }.distinct()
        val statuses = runCatching { container.database.getStatusesForGalleries(ids) }.getOrDefault(emptyMap())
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
