package com.kana.meta.ui.screens.gallery

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.ReadingStatus
import com.kana.meta.core.policy.CacheFreshness
import com.kana.meta.core.policy.HistoryPruningPolicy
import com.kana.meta.core.util.runSuspendCatching
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.archive.ArchiveDocumentEngine
import com.kana.meta.data.cache.CachedGallerySnapshot
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.data.storage.LocalGalleryRecord
import com.kana.meta.data.storage.LocalLibraryIndex
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.Path.Companion.toPath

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
    private var badgeRefreshJob: Job? = null
    private var lastRecordedHistoryId: Int = -1
    private var favoriteExplicitlyToggled: Boolean = false
    private var favoriteMutationVersion: Long = 0L
    private var statusMutationVersion: Long = 0L
    private var downloadMutationVersion: Long = 0L

    init {
        val cleanLocal = initialLocalPath?.takeIf { it.isNotBlank() }
        val knownLocal = if (initialGalleryId > 0) container.localLibraryIndex.getRecord(initialGalleryId) else null
        val rawCached = if (initialGalleryId > 0 && cleanLocal == null) {
            container.galleryDetailCache.get(initialGalleryId)
        } else if (initialGalleryId > 0) {
            container.galleryDetailCache.get(initialGalleryId)?.takeIf {
                it.detail.localFolderPath == cleanLocal
            }
        } else {
            null
        }
        val cached = if (rawCached != null && rawCached.detail.isLocal && knownLocal == null && cleanLocal == null) {
            null
        } else if (rawCached != null && knownLocal != null) {
            val mergedDetail = LocalLibraryIndex.mergeLocalPagesIntoDetail(rawCached.detail, knownLocal)
            rawCached.copy(
                detail = mergedDetail,
                onDiskPageCount = maxOf(rawCached.onDiskPageCount, knownLocal.downloadedPageCount)
            )
        } else {
            rawCached
        }

        val immediateLocalDetail = if (cached == null && knownLocal != null && knownLocal.isComplete) {
            knownLocal.localGalleryItem?.detail
        } else {
            null
        }

        val initialState = when {
            cached != null -> GalleryDetailUiState(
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
            immediateLocalDetail != null && knownLocal != null -> GalleryDetailUiState(
                activeId = immediateLocalDetail.id,
                activeLocalPath = knownLocal.directory.toString(),
                detail = immediateLocalDetail,
                related = immediateLocalDetail.related.toImmutableList(),
                loading = false,
                onDiskPageCount = knownLocal.downloadedPageCount
            )
            else -> GalleryDetailUiState(
                activeId = initialGalleryId,
                activeLocalPath = cleanLocal,
                loading = true
            )
        }
        _uiState = MutableStateFlow(initialState)
        uiState = _uiState.asStateFlow()

        if (cached != null) {
            if (knownLocal != null) {
                container.galleryDetailCache.put(cached)
            }
            if (!container.incognitoActive.value) {
                if (isRandomSession) {
                    container.randomHistoryStore.record(cached.detail, container.settingsStore.current.titleType)
                } else {
                    recordReadingHistoryIfEligible(cached.detail)
                }
            }
            container.chapterPreloadManager.startFromDetail(cached.detail, cached.resumePage.coerceAtLeast(1))
            refreshBadgesSilently(cached.detail)
        } else if (immediateLocalDetail != null && knownLocal != null) {
            if (!container.incognitoActive.value) {
                if (isRandomSession) {
                    container.randomHistoryStore.record(immediateLocalDetail, container.settingsStore.current.titleType)
                } else {
                    recordReadingHistoryIfEligible(immediateLocalDetail)
                }
            }
            container.chapterPreloadManager.startFromDetail(immediateLocalDetail, 1)
            enrichImmediateLocalAsync(immediateLocalDetail, knownLocal)
        } else {
            loadGallery(initialGalleryId, cleanLocal, onlineOverride = false)
        }

        viewModelScope.launch {
            container.downloadRepository.completedLibraryVersion.collect { version ->
                if (version > 0) {
                    val currentDetail = _uiState.value.detail
                    if (currentDetail != null) {
                        refreshBadgesSilently(currentDetail)
                    }
                }
            }
        }
    }

    private fun enrichImmediateLocalAsync(initialLocal: GalleryDetail, record: LocalGalleryRecord) {
        viewModelScope.launch {
            val persistentCached = withContext(Dispatchers.IO) {
                container.apiCache.getDetail(initialLocal.id).value
            }
            val dbDetail = runSuspendCatching { container.database.getGalleryById(initialLocal.id) }.getOrNull()
            val richerBase = persistentCached?.takeIf { it.pages.isNotEmpty() }
                ?: dbDetail?.takeIf { it.pages.isNotEmpty() }
                ?: initialLocal
            val merged = LocalLibraryIndex.mergeLocalPagesIntoDetail(richerBase, record)
            val badges = container.database.loadGalleryBadges(merged.id)
            val isFav = badges.isFavorite || merged.onlineFavorite
            val resume = badges.resumePage
            val status = badges.currentStatus
            val statuses = badges.allStatuses
            val pendingDl = badges.isPendingDownload
            val diskCount = record.downloadedPageCount

            container.galleryDetailCache.put(
                CachedGallerySnapshot(
                    detail = merged,
                    isFavorite = isFav,
                    readingStatus = status,
                    resumePage = resume,
                    commentCount = -1,
                    onDiskPageCount = diskCount,
                    hasPendingDbDownload = pendingDl
                )
            )
            _uiState.update { prev ->
                if (prev.activeId != merged.id) return@update prev
                prev.copy(
                    activeLocalPath = merged.localFolderPath ?: record.directory.toString(),
                    detail = merged,
                    related = if (prev.related.isNotEmpty()) prev.related else merged.related.toImmutableList(),
                    loading = false,
                    isFavorite = isFav,
                    resumePage = resume,
                    currentStatus = status,
                    allStatuses = statuses.toImmutableList(),
                    hasPendingDbDownload = pendingDl,
                    onDiskPageCount = diskCount
                )
            }
            container.chapterPreloadManager.startFromDetail(merged, resume.coerceAtLeast(1))
            fetchBackgroundMeta(merged)
        }
    }

    fun loadGallery(targetId: Int, localPath: String?, onlineOverride: Boolean) {
        if (targetId != _uiState.value.activeId) {
            favoriteExplicitlyToggled = false
        }
        val knownLocal = if (!onlineOverride && targetId > 0) {
            container.localLibraryIndex.getRecord(targetId)
        } else {
            null
        }
        val rawCached = if (!onlineOverride && targetId > 0) {
            container.galleryDetailCache.get(targetId)?.takeIf {
                localPath.isNullOrBlank() || it.detail.localFolderPath == localPath
            }
        } else {
            null
        }
        val cached = if (rawCached != null && rawCached.detail.isLocal && knownLocal == null && localPath.isNullOrBlank()) {
            null
        } else if (rawCached != null && knownLocal != null) {
            val mergedDetail = LocalLibraryIndex.mergeLocalPagesIntoDetail(rawCached.detail, knownLocal)
            rawCached.copy(
                detail = mergedDetail,
                onDiskPageCount = maxOf(rawCached.onDiskPageCount, knownLocal.downloadedPageCount)
            )
        } else {
            rawCached
        }
        if (cached != null) {
            if (knownLocal != null) {
                container.galleryDetailCache.put(cached)
            }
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
            if (!container.incognitoActive.value) {
                if (isRandomSession) {
                    container.randomHistoryStore.record(cached.detail, container.settingsStore.current.titleType)
                } else {
                    recordReadingHistoryIfEligible(cached.detail)
                }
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
            val probedLocal = if (!onlineOverride && targetId > 0) {
                container.localLibraryIndex.findOrProbe(targetId)
            } else {
                null
            }
            val persistentCached = if (!onlineOverride && targetId > 0) {
                withContext(Dispatchers.IO) { container.apiCache.getDetail(targetId) }
            } else {
                null
            }
            val resolved: Result<GalleryDetail> = runSuspendCatching {
                if (!onlineOverride && !localPath.isNullOrBlank()) {
                    val isArchive = ArchiveDocumentEngine.isSupportedArchiveFileName(localPath)
                    val parsed = withContext(Dispatchers.IO) {
                        if (isArchive) {
                            container.localLibraryIndex.getItemByPath(localPath)
                                ?: ArchiveDocumentEngine.scanArchiveFile(
                                    archivePath = localPath.toPath(),
                                    coverRootDir = container.archiveCoverRootDir,
                                    preferredTitle = titleType
                                )?.first
                        } else {
                            container.localScanner.parseLocalFolder(localPath.toPath(), titleType)
                        }
                    }
                    val parsedDetail = parsed?.detail
                    if (parsed != null && parsedDetail != null) {
                        val effectiveRecord = probedLocal ?: LocalLibraryIndex.buildRecordFromItem(parsed)
                        if (effectiveRecord != null && effectiveRecord.isPartial && parsed.id > 0) {
                            val remoteBase = resolveFullMetadataForPartial(
                                parsed.id,
                                persistentCached?.value,
                                persistentCached?.freshness
                            ) ?: parsedDetail
                            return@runSuspendCatching LocalLibraryIndex.mergeLocalPagesIntoDetail(remoteBase, effectiveRecord)
                        }
                        if (effectiveRecord != null) {
                            val richerBase = if (parsed.id > 0) {
                                persistentCached?.value?.takeIf { it.pages.isNotEmpty() }
                                    ?: runSuspendCatching { container.database.getGalleryById(parsed.id) }.getOrNull()?.takeIf { it.pages.isNotEmpty() }
                                    ?: parsedDetail
                            } else {
                                parsedDetail
                            }
                            return@runSuspendCatching LocalLibraryIndex.mergeLocalPagesIntoDetail(richerBase, effectiveRecord)
                        }
                        return@runSuspendCatching parsedDetail
                    }
                }
                if (!onlineOverride && probedLocal != null && probedLocal.isComplete) {
                    val dbDetail = runSuspendCatching { container.database.getGalleryById(targetId) }.getOrNull()
                    val base = persistentCached?.value?.takeIf { it.pages.isNotEmpty() }
                        ?: dbDetail?.takeIf { it.pages.isNotEmpty() }
                        ?: probedLocal.localGalleryItem?.detail
                    if (base != null) {
                        return@runSuspendCatching LocalLibraryIndex.mergeLocalPagesIntoDetail(base, probedLocal)
                    }
                }
                if (!onlineOverride && probedLocal != null && probedLocal.isPartial) {
                    val base = resolveFullMetadataForPartial(targetId, persistentCached?.value, persistentCached?.freshness)
                        ?: probedLocal.localGalleryItem?.detail
                    if (base != null) {
                        return@runSuspendCatching LocalLibraryIndex.mergeLocalPagesIntoDetail(base, probedLocal)
                    }
                }
                if (persistentCached != null &&
                    persistentCached.freshness == CacheFreshness.FRESH &&
                    persistentCached.value != null
                ) {
                    val fresh = persistentCached.value
                    return@runSuspendCatching if (probedLocal != null) {
                        LocalLibraryIndex.mergeLocalPagesIntoDetail(fresh, probedLocal)
                    } else {
                        fresh
                    }
                }
                val networkDetail = if (targetId <= 0 && randomMode == "RANDOM") {
                    container.randomGalleryPool.nextRandomGallery()
                } else {
                    container.api.fetchGalleryDetail(targetId, includeRelatedAndFav = true)
                }
                if (probedLocal != null) {
                    LocalLibraryIndex.mergeLocalPagesIntoDetail(networkDetail, probedLocal)
                } else {
                    networkDetail
                }
            }.recoverCatching { err ->
                val fallback = persistentCached?.value ?: throw err
                if (probedLocal != null) {
                    LocalLibraryIndex.mergeLocalPagesIntoDetail(fallback, probedLocal)
                } else {
                    fallback
                }
            }

            resolved.onSuccess { loaded ->
                val archPath = loaded.localFolderPath ?: localPath
                val isUnlinkedArchive = loaded.id <= 0 && !archPath.isNullOrBlank() &&
                    ArchiveDocumentEngine.isSupportedArchiveFileName(archPath)
                val badges = if (loaded.id > 0) {
                    container.database.loadGalleryBadges(loaded.id)
                } else {
                    com.kana.meta.data.db.GalleryBadgesSnapshot(
                        isFavorite = false,
                        resumePage = if (isUnlinkedArchive) {
                            container.archiveResumeStore.getResumePage(archPath)
                        } else {
                            0
                        },
                        currentStatus = null,
                        allStatuses = emptyList(),
                        isPendingDownload = false
                    )
                }
                val dbFav = badges.isFavorite
                val isFav = if (favoriteExplicitlyToggled) dbFav else (dbFav || loaded.onlineFavorite)
                val resume = badges.resumePage
                val status = badges.currentStatus
                val statuses = badges.allStatuses
                val pendingDl = badges.isPendingDownload
                val diskCount = resolveDiskPageCount(loaded)

                if (!loaded.isLocal) {
                    withContext(Dispatchers.IO) {
                        container.apiCache.putDetail(loaded)
                        if (loaded.related.isNotEmpty()) {
                            container.apiCache.putRelated(loaded.id, loaded.related)
                        }
                    }
                }
                if (container.incognitoActive.value) {
                    container.database.upsertGallery(loaded)
                } else if (isRandomSession) {
                    container.database.upsertGallery(loaded)
                    container.randomHistoryStore.record(loaded, titleType)
                } else {
                    recordGalleryAndHistoryIfEligible(loaded)
                }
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
        badgeRefreshJob?.cancel()
        val favVer = favoriteMutationVersion
        val statusVer = statusMutationVersion
        val dlVer = downloadMutationVersion
        badgeRefreshJob = viewModelScope.launch {
            val archPath = loaded.localFolderPath
            val isUnlinkedArchive = loaded.id <= 0 && !archPath.isNullOrBlank() &&
                ArchiveDocumentEngine.isSupportedArchiveFileName(archPath)
            val badges = if (loaded.id > 0) {
                container.database.loadGalleryBadges(loaded.id)
            } else {
                com.kana.meta.data.db.GalleryBadgesSnapshot(
                    isFavorite = false,
                    resumePage = if (isUnlinkedArchive) {
                        container.archiveResumeStore.getResumePage(archPath)
                    } else {
                        0
                    },
                    currentStatus = null,
                    allStatuses = emptyList(),
                    isPendingDownload = false
                )
            }
            val isFav = badges.isFavorite
            val resume = badges.resumePage
            val status = badges.currentStatus
            val statuses = badges.allStatuses
            val pendingDl = badges.isPendingDownload
            val diskCount = resolveDiskPageCount(loaded)

            val applyFav = favoriteMutationVersion == favVer
            val applyStatus = statusMutationVersion == statusVer
            val applyDl = downloadMutationVersion == dlVer
            container.galleryDetailCache.updateBadges(
                galleryId = loaded.id,
                isFavorite = if (applyFav) isFav else null,
                readingStatus = status,
                updateStatus = applyStatus,
                resumePage = resume,
                onDiskPageCount = diskCount,
                hasPendingDbDownload = if (applyDl) pendingDl else null
            )
            _uiState.update { prev ->
                if (prev.detail?.id != loaded.id) return@update prev
                prev.copy(
                    isFavorite = if (applyFav) isFav else prev.isFavorite,
                    resumePage = resume,
                    currentStatus = if (applyStatus) status else prev.currentStatus,
                    allStatuses = statuses.toImmutableList(),
                    hasPendingDbDownload = if (applyDl) pendingDl else prev.hasPendingDbDownload,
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
            runSuspendCatching { container.api.fetchCommentCount(loaded.id) }.onSuccess { count ->
                container.galleryDetailCache.updateBadges(galleryId = loaded.id, commentCount = count)
                _uiState.update { prev ->
                    if (prev.detail?.id == loaded.id) prev.copy(commentCount = count) else prev
                }
            }
        }
        if (loaded.isLocal && loaded.related.isEmpty()) {
            viewModelScope.launch {
                runSuspendCatching { container.api.fetchGalleryDetail(loaded.id, includeRelatedAndFav = true) }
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
        if (d.id <= 0) {
            onToast("External archive has no online gallery ID")
            return
        }
        val next = !_uiState.value.isFavorite
        val updatedDetail = d.copy(onlineFavorite = next)
        favoriteExplicitlyToggled = true
        favoriteMutationVersion++
        badgeRefreshJob?.cancel()
        _uiState.update { it.copy(isFavorite = next, detail = updatedDetail) }
        container.galleryDetailCache.updateBadges(galleryId = d.id, isFavorite = next)
        viewModelScope.launch {
            if (next) container.database.addFavorite(updatedDetail) else container.database.removeFavorite(d.id)
            if (!updatedDetail.isLocal) {
                withContext(Dispatchers.IO) {
                    container.apiCache.putDetail(updatedDetail)
                }
            }
            container.notifyFavoritesChanged()
            val report = container.favoriteSyncEngine.syncOrQueueSingleFavorite(d.id, next)
            onToast(report.userMessage)
        }
    }

    fun markDownloadPending() {
        val id = _uiState.value.detail?.id ?: return
        downloadMutationVersion++
        badgeRefreshJob?.cancel()
        _uiState.update { it.copy(hasPendingDbDownload = true) }
        container.galleryDetailCache.updateBadges(galleryId = id, hasPendingDbDownload = true)
    }

    fun updateStatus(picked: ReadingStatus?) {
        val d = _uiState.value.detail ?: return
        statusMutationVersion++
        badgeRefreshJob?.cancel()
        viewModelScope.launch {
            container.database.setGalleryStatus(d, picked)
            container.galleryDetailCache.updateBadges(
                galleryId = d.id,
                readingStatus = picked,
                updateStatus = true
            )
            container.notifyStatusChanged()
            _uiState.update { it.copy(currentStatus = picked) }
        }
    }

    fun createStatus(name: String, colorArgb: Int) {
        viewModelScope.launch {
            val created = ReadingStatus(name, colorArgb)
            container.database.upsertStatus(created)
            container.notifyStatusChanged()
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
                    withContext(Dispatchers.IO) {
                        container.apiCache.putDetail(next)
                        if (next.related.isNotEmpty()) {
                            container.apiCache.putRelated(next.id, next.related)
                        }
                    }
                    container.database.upsertGallery(next)
                    if (!container.incognitoActive.value) {
                        container.randomHistoryStore.record(next, titleType)
                    }
                    favoriteExplicitlyToggled = false
                    val isFav = container.database.isFavorite(next.id) || next.onlineFavorite
                    val resume = container.database.getResumePage(next.id)
                    val status = container.database.getStatusForGallery(next.id)
                    val pendingDl = container.database.isPendingDownload(next.id)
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
                            hasPendingDbDownload = pendingDl,
                            onDiskPageCount = diskCount
                        )
                    }
                    container.chapterPreloadManager.startFromDetail(next, resume.coerceAtLeast(1))
                    fetchBackgroundMeta(next)
                    onScrolledTop()
                }
            } catch (e: Throwable) {
                onToast(e.message ?: "Unable to fetch random gallery")
            } finally {
                _uiState.update { it.copy(shuffling = false) }
            }
        }
    }

    private suspend fun recordGalleryAndHistoryIfEligible(loaded: GalleryDetail) {
        val settings = container.settingsStore.current
        if (container.incognitoActive.value || !HistoryPruningPolicy.shouldRecordDetailOpen(
                galleryId = loaded.id,
                isRandomSession = isRandomSession,
                lastRecordedGalleryId = lastRecordedHistoryId,
                recordDetailViewsEnabled = settings.recordDetailViewsInHistory
            )
        ) {
            if (loaded.id > 0) {
                runSuspendCatching { container.database.upsertGallery(loaded) }
            }
            return
        }
        lastRecordedHistoryId = loaded.id
        runSuspendCatching {
            container.database.upsertGalleryAndRecordHistory(
                detail = loaded,
                summary = loaded.toSummary(settings.titleType),
                configuredCap = settings.effectiveHistoryCap
            )
        }
    }

    private fun recordReadingHistoryIfEligible(
        loaded: GalleryDetail,
        alreadyUpserted: Boolean = false
    ) {
        if (loaded.id <= 0) return
        if (container.incognitoActive.value) {
            if (!alreadyUpserted) {
                viewModelScope.launch {
                    runSuspendCatching { container.database.upsertGallery(loaded) }
                }
            }
            return
        }
        val settings = container.settingsStore.current
        if (!HistoryPruningPolicy.shouldRecordDetailOpen(
                galleryId = loaded.id,
                isRandomSession = isRandomSession,
                lastRecordedGalleryId = lastRecordedHistoryId,
                recordDetailViewsEnabled = settings.recordDetailViewsInHistory
            )
        ) {
            return
        }
        lastRecordedHistoryId = loaded.id
        viewModelScope.launch {
            runSuspendCatching {
                if (!alreadyUpserted) {
                    container.database.upsertGallery(loaded)
                }
                container.database.addHistory(
                    summary = loaded.toSummary(settings.titleType),
                    configuredCap = settings.effectiveHistoryCap
                )
            }
        }
    }

    private suspend fun resolveFullMetadataForPartial(
        galleryId: Int,
        cachedValue: GalleryDetail?,
        cachedFreshness: CacheFreshness?
    ): GalleryDetail? {
        if (cachedValue != null && cachedValue.pages.isNotEmpty() && cachedFreshness == CacheFreshness.FRESH) {
            return cachedValue
        }
        val dbDetail = runSuspendCatching { container.database.getGalleryById(galleryId) }.getOrNull()
        val fetched = runSuspendCatching { container.api.fetchGalleryDetail(galleryId, includeRelatedAndFav = true) }.getOrNull()
        if (fetched != null) {
            withContext(Dispatchers.IO) {
                container.apiCache.putDetail(fetched)
                if (fetched.related.isNotEmpty()) {
                    container.apiCache.putRelated(fetched.id, fetched.related)
                }
            }
            return fetched
        }
        return cachedValue?.takeIf { it.pages.isNotEmpty() } ?: dbDetail?.takeIf { it.pages.isNotEmpty() }
    }

    private suspend fun resolveDiskPageCount(loaded: GalleryDetail): Int = withContext(Dispatchers.IO) {
        val indexed = if (loaded.id > 0) container.localLibraryIndex.getRecord(loaded.id) else null
        if (indexed != null) return@withContext indexed.downloadedPageCount
        val folderPath = loaded.localFolderPath
        if (!folderPath.isNullOrBlank() && ArchiveDocumentEngine.isSupportedArchiveFileName(folderPath)) {
            val archItem = container.localLibraryIndex.getItemByPath(folderPath)
            return@withContext archItem?.pageFiles?.size ?: loaded.pages.size.coerceAtLeast(loaded.pageCount)
        }
        val diskFolder = folderPath?.toPath()
            ?: container.storageTree.findGalleryFolder(loaded.id, loaded.titlePretty)
        container.localScanner.countOnDiskPages(diskFolder)
    }
}
