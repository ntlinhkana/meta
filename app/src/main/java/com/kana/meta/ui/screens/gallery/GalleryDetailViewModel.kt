package com.kana.meta.ui.screens.gallery

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.ReadingStatus
import com.kana.meta.core.policy.CacheFreshness
import com.kana.meta.core.policy.HistoryPruningPolicy
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.cache.CachedGallerySnapshot
import com.kana.meta.data.network.NhentaiApi
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Immutable
data class GalleryDetailUiState(
    val activeId: Int,
    val activeLocalPath: String?,
    val forceOnline: Boolean = false,
    val detail: GalleryDetail? = null,
    val related: ImmutableList<GallerySummary> = persistentListOf(),
    val loading: Boolean = true,
    val errorMessage: String? = null,
    val isFavorite: Boolean = false,
    val resumePage: Int = 1,
    val commentCount: Int = -1,
    val currentStatus: ReadingStatus? = null,
    val allStatuses: ImmutableList<ReadingStatus> = persistentListOf(),
    val hasPendingDbDownload: Boolean = false,
    val onDiskPageCount: Int = 0,
    val shuffling: Boolean = false
)

class GalleryDetailViewModel(
    val container: MetaContainer,
    initialGalleryId: Int,
    initialLocalPath: String?,
    private val randomMode: String
) : ViewModel() {

    private val isRandomSession: Boolean = randomMode == "RANDOM" || randomMode == "RANDOM_FAVORITE"

    private val _uiState: MutableStateFlow<GalleryDetailUiState>
    val uiState: StateFlow<GalleryDetailUiState>

    private var loadJob: Job? = null
    private var lastRecordedHistoryId: Int = -1

    init {
        val cleanLocal = initialLocalPath?.takeIf { it.isNotBlank() }
        val cached = if (initialGalleryId > 0 && cleanLocal == null) {
            container.galleryDetailCache.get(initialGalleryId)
        } else if (initialGalleryId > 0) {
            container.galleryDetailCache.get(initialGalleryId)?.takeIf {
                it.detail.localFolderPath == cleanLocal
            }
        } else {
            null
        }

        val initialState = if (cached != null) {
            GalleryDetailUiState(
                activeId = cached.detail.id,
                activeLocalPath = cached.detail.localFolderPath ?: cleanLocal,
                detail = cached.detail,
                related = cached.detail.related.toImmutableList(),
                loading = false,
                isFavorite = cached.isFavorite,
                resumePage = cached.resumePage,
                commentCount = cached.commentCount,
                currentStatus = cached.readingStatus,
                hasPendingDbDownload = cached.hasPendingDbDownload,
                onDiskPageCount = cached.onDiskPageCount
            )
        } else {
            GalleryDetailUiState(
                activeId = initialGalleryId,
                activeLocalPath = cleanLocal,
                loading = true
            )
        }
        _uiState = MutableStateFlow(initialState)
        uiState = _uiState.asStateFlow()

        if (cached != null) {
            if (isRandomSession) {
                container.randomHistoryStore.record(cached.detail, container.settingsStore.current.titleType)
            } else {
                recordReadingHistoryIfEligible(cached.detail)
            }
            container.chapterPreloadManager.startFromDetail(cached.detail, cached.resumePage.coerceAtLeast(1))
            refreshBadgesSilently(cached.detail)
        } else {
            loadGallery(initialGalleryId, cleanLocal, onlineOverride = false)
        }
    }

    fun loadGallery(targetId: Int, localPath: String?, onlineOverride: Boolean) {
        val cached = if (!onlineOverride && targetId > 0) {
            container.galleryDetailCache.get(targetId)?.takeIf {
                localPath.isNullOrBlank() || it.detail.localFolderPath == localPath
            }
        } else {
            null
        }
        if (cached != null) {
            _uiState.update {
                it.copy(
                    activeId = cached.detail.id,
                    activeLocalPath = cached.detail.localFolderPath ?: localPath,
                    forceOnline = onlineOverride,
                    detail = cached.detail,
                    related = cached.detail.related.toImmutableList(),
                    loading = false,
                    errorMessage = null,
                    isFavorite = cached.isFavorite,
                    resumePage = cached.resumePage,
                    commentCount = cached.commentCount,
                    currentStatus = cached.readingStatus,
                    hasPendingDbDownload = cached.hasPendingDbDownload,
                    onDiskPageCount = cached.onDiskPageCount
                )
            }
            if (isRandomSession) {
                container.randomHistoryStore.record(cached.detail, container.settingsStore.current.titleType)
            } else {
                recordReadingHistoryIfEligible(cached.detail)
            }
            container.chapterPreloadManager.startFromDetail(cached.detail, cached.resumePage.coerceAtLeast(1))
            refreshBadgesSilently(cached.detail)
            return
        }

        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update { prev ->
                prev.copy(
                    activeId = targetId,
                    activeLocalPath = localPath,
                    forceOnline = onlineOverride,
                    loading = prev.detail == null || prev.activeId != targetId,
                    errorMessage = null
                )
            }
            val titleType = container.settingsStore.current.titleType
            val persistentCached = if (!onlineOverride && targetId > 0 && localPath.isNullOrBlank()) {
                withContext(Dispatchers.IO) { container.apiCache.getDetail(targetId) }
            } else {
                null
            }
            val resolved: Result<GalleryDetail> = runCatching {
                if (!onlineOverride && !localPath.isNullOrBlank()) {
                    val parsed = withContext(Dispatchers.IO) {
                        container.localScanner.parseLocalFolder(File(localPath), titleType)
                    }
                    if (parsed?.detail != null) {
                        return@runCatching parsed.detail
                    }
                }
                if (persistentCached != null &&
                    persistentCached.freshness == CacheFreshness.FRESH &&
                    persistentCached.value != null
                ) {
                    return@runCatching persistentCached.value
                }
                if (targetId <= 0 && randomMode == "RANDOM") {
                    container.randomGalleryPool.nextRandomGallery()
                } else {
                    container.api.fetchGalleryDetail(targetId, includeRelatedAndFav = true)
                }
            }.recoverCatching { err ->
                persistentCached?.value ?: throw err
            }

            resolved.onSuccess { loaded ->
                val badges = container.database.loadGalleryBadges(loaded.id)
                val isFav = badges.isFavorite || loaded.onlineFavorite
                val resume = badges.resumePage
                val status = badges.currentStatus
                val statuses = badges.allStatuses
                val pendingDl = badges.isPendingDownload
                val diskCount = resolveDiskPageCount(loaded)

                container.galleryDetailCache.put(
                    CachedGallerySnapshot(
                        detail = loaded,
                        isFavorite = isFav,
                        readingStatus = status,
                        resumePage = resume,
                        commentCount = -1,
                        onDiskPageCount = diskCount,
                        hasPendingDbDownload = pendingDl
                    )
                )

                _uiState.update {
                    it.copy(
                        activeId = loaded.id,
                        activeLocalPath = loaded.localFolderPath ?: localPath,
                        detail = loaded,
                        related = loaded.related.toImmutableList(),
                        loading = false,
                        errorMessage = null,
                        isFavorite = isFav,
                        resumePage = resume,
                        commentCount = -1,
                        currentStatus = status,
                        allStatuses = statuses.toImmutableList(),
                        hasPendingDbDownload = pendingDl,
                        onDiskPageCount = diskCount
                    )
                }

                container.chapterPreloadManager.startFromDetail(loaded, resume.coerceAtLeast(1))
                fetchBackgroundMeta(loaded)
                persistLoadedGalleryAsync(loaded, titleType)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        loading = false,
                        errorMessage = NhentaiApi.friendlyErrorMessage(err, "Unable to load gallery")
                    )
                }
            }
        }
    }

    fun refreshBadgesOnResume() {
        val currentDetail = _uiState.value.detail ?: return
        refreshBadgesSilently(currentDetail)
    }

    private fun refreshBadgesSilently(loaded: GalleryDetail) {
        viewModelScope.launch {
            val badges = container.database.loadGalleryBadges(loaded.id)
            val isFav = badges.isFavorite || loaded.onlineFavorite
            val resume = badges.resumePage
            val status = badges.currentStatus
            val statuses = badges.allStatuses
            val pendingDl = badges.isPendingDownload
            val diskCount = resolveDiskPageCount(loaded)

            container.galleryDetailCache.updateBadges(
                galleryId = loaded.id,
                isFavorite = isFav,
                readingStatus = status,
                updateStatus = true,
                resumePage = resume,
                onDiskPageCount = diskCount,
                hasPendingDbDownload = pendingDl
            )
            _uiState.update { prev ->
                if (prev.detail?.id != loaded.id) return@update prev
                prev.copy(
                    isFavorite = isFav,
                    resumePage = resume,
                    currentStatus = status,
                    allStatuses = statuses.toImmutableList(),
                    hasPendingDbDownload = pendingDl,
                    onDiskPageCount = diskCount
                )
            }
            if (_uiState.value.commentCount < 0) {
                fetchBackgroundMeta(loaded)
            }
        }
    }

    private fun fetchBackgroundMeta(loaded: GalleryDetail) {
        if (loaded.id <= 0) return
        viewModelScope.launch {
            runCatching { container.api.fetchCommentCount(loaded.id) }.onSuccess { count ->
                container.galleryDetailCache.updateBadges(galleryId = loaded.id, commentCount = count)
                _uiState.update { prev ->
                    if (prev.detail?.id == loaded.id) prev.copy(commentCount = count) else prev
                }
            }
        }
        if (loaded.isLocal && loaded.related.isEmpty()) {
            viewModelScope.launch {
                runCatching { container.api.fetchGalleryDetail(loaded.id, includeRelatedAndFav = true) }
                    .onSuccess { online ->
                        if (online.related.isNotEmpty()) {
                            _uiState.update { prev ->
                                if (prev.detail?.id == loaded.id && prev.related.isEmpty()) {
                                    prev.copy(related = online.related.toImmutableList())
                                } else {
                                    prev
                                }
                            }
                        }
                    }
            }
        }
    }

    fun toggleFavorite(onToast: (String) -> Unit) {
        val d = _uiState.value.detail ?: return
        val next = !_uiState.value.isFavorite
        _uiState.update { it.copy(isFavorite = next) }
        container.galleryDetailCache.updateBadges(galleryId = d.id, isFavorite = next)
        viewModelScope.launch {
            if (next) container.database.addFavorite(d) else container.database.removeFavorite(d.id)
            if (container.loginManager.accountState.value.canSyncFavorites && d.id > 0) {
                runCatching { container.api.setOnlineFavorite(d.id, next) }
            }
            onToast(if (next) "Added to Favorites" else "Removed from Favorites")
        }
    }

    fun markDownloadPending() {
        val id = _uiState.value.detail?.id ?: return
        _uiState.update { it.copy(hasPendingDbDownload = true) }
        container.galleryDetailCache.updateBadges(galleryId = id, hasPendingDbDownload = true)
    }

    fun updateStatus(picked: ReadingStatus?) {
        val d = _uiState.value.detail ?: return
        viewModelScope.launch {
            container.database.setGalleryStatus(d, picked)
            container.galleryDetailCache.updateBadges(
                galleryId = d.id,
                readingStatus = picked,
                updateStatus = true
            )
            _uiState.update { it.copy(currentStatus = picked) }
        }
    }

    fun createStatus(name: String, colorArgb: Int) {
        viewModelScope.launch {
            val created = ReadingStatus(name, colorArgb)
            container.database.upsertStatus(created)
            val all = container.database.getAllStatuses()
            _uiState.update { it.copy(allStatuses = all.toImmutableList()) }
        }
    }

    fun shuffleNext(onScrolledTop: () -> Unit, onToast: (String) -> Unit) {
        if (_uiState.value.shuffling) return
        _uiState.update { it.copy(shuffling = true) }
        viewModelScope.launch {
            try {
                if (randomMode == "RANDOM_FAVORITE") {
                    val curId = _uiState.value.activeId
                    val ids = container.database.getAllFavoriteIds().filter { it != curId }
                    val pick = ids.randomOrNull()
                    if (pick != null) {
                        loadGallery(pick, localPath = null, onlineOverride = false)
                        onScrolledTop()
                    } else {
                        onToast("No other favorites available")
                    }
                } else {
                    val next = container.randomGalleryPool.nextRandomGallery()
                    val titleType = container.settingsStore.current.titleType
                    val badges = container.database.loadGalleryBadges(next.id)
                    val isFav = badges.isFavorite || next.onlineFavorite
                    val resume = badges.resumePage
                    val status = badges.currentStatus
                    val pendingDl = badges.isPendingDownload
                    val diskCount = resolveDiskPageCount(next)

                    container.galleryDetailCache.put(
                        CachedGallerySnapshot(
                            detail = next,
                            isFavorite = isFav,
                            readingStatus = status,
                            resumePage = resume,
                            commentCount = -1,
                            onDiskPageCount = diskCount,
                            hasPendingDbDownload = pendingDl
                        )
                    )
                    _uiState.update {
                        it.copy(
                            activeId = next.id,
                            activeLocalPath = null,
                            forceOnline = false,
                            detail = next,
                            related = next.related.toImmutableList(),
                            loading = false,
                            errorMessage = null,
                            isFavorite = isFav,
                            resumePage = resume,
                            commentCount = -1,
                            currentStatus = status,
                            allStatuses = badges.allStatuses.toImmutableList(),
                            hasPendingDbDownload = pendingDl,
                            onDiskPageCount = diskCount
                        )
                    }
                    container.chapterPreloadManager.startFromDetail(next, resume.coerceAtLeast(1))
                    fetchBackgroundMeta(next)
                    onScrolledTop()
                    persistLoadedGalleryAsync(next, titleType)
                }
            } catch (e: Exception) {
                onToast(e.message ?: "Unable to fetch random gallery")
            } finally {
                _uiState.update { it.copy(shuffling = false) }
            }
        }
    }

    private fun persistLoadedGalleryAsync(
        loaded: GalleryDetail,
        titleType: com.kana.meta.core.model.TitleType
    ) {
        val recordReadingHistory = !isRandomSession && HistoryPruningPolicy.shouldRecordDetailOpen(
            galleryId = loaded.id,
            isRandomSession = false,
            lastRecordedGalleryId = lastRecordedHistoryId
        )
        if (recordReadingHistory) {
            lastRecordedHistoryId = loaded.id
        }
        val settings = container.settingsStore.current
        viewModelScope.launch(Dispatchers.IO + NonCancellable) {
            runCatching {
                if (!loaded.isLocal) {
                    container.apiCache.putDetail(loaded)
                    if (loaded.related.isNotEmpty()) {
                        container.apiCache.putRelated(loaded.id, loaded.related)
                    }
                }
                if (isRandomSession) {
                    container.randomHistoryStore.record(loaded, titleType)
                    container.database.upsertGallery(loaded)
                } else if (recordReadingHistory) {
                    container.database.upsertGalleryAndAddHistory(
                        detail = loaded,
                        summary = loaded.toSummary(settings.titleType),
                        configuredCap = settings.effectiveHistoryCap
                    )
                } else {
                    container.database.upsertGallery(loaded)
                }
            }
        }
    }

    private fun recordReadingHistoryIfEligible(
        loaded: GalleryDetail
    ) {
        if (!HistoryPruningPolicy.shouldRecordDetailOpen(
                galleryId = loaded.id,
                isRandomSession = isRandomSession,
                lastRecordedGalleryId = lastRecordedHistoryId
            )
        ) {
            return
        }
        lastRecordedHistoryId = loaded.id
        val settings = container.settingsStore.current
        viewModelScope.launch(Dispatchers.IO + NonCancellable) {
            runCatching {
                container.database.upsertGalleryAndAddHistory(
                    detail = loaded,
                    summary = loaded.toSummary(settings.titleType),
                    configuredCap = settings.effectiveHistoryCap
                )
            }
        }
    }

    private suspend fun resolveDiskPageCount(loaded: GalleryDetail): Int = withContext(Dispatchers.IO) {
        val diskFolder = loaded.localFolderPath?.let(::File)
            ?: container.storageTree.findGalleryFolder(loaded.id, loaded.titlePretty)
        container.localScanner.countOnDiskPages(diskFolder)
    }

    class Factory(
        private val container: MetaContainer,
        private val initialGalleryId: Int,
        private val initialLocalPath: String?,
        private val randomMode: String
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return GalleryDetailViewModel(container, initialGalleryId, initialLocalPath, randomMode) as T
        }
    }
}
