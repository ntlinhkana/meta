package com.kana.meta.ui.screens.gallery

import com.kana.meta.core.util.runSuspendCatching

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.MetaApiError
import com.kana.meta.core.model.MetaApiException
import com.kana.meta.core.model.ReadingStatus
import com.kana.meta.core.policy.CacheFreshness
import com.kana.meta.core.policy.HistoryPruningPolicy
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.cache.CachedGallerySnapshot
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.data.storage.LocalGalleryRecord
import com.kana.meta.data.storage.LocalLibraryIndex
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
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
import java.io.IOException

@Immutable
data class GalleryDetailUiState(
    val activeId: Int,
    val activeLocalPath: String?,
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
    val shuffling: Boolean = false,
    val deadUpstream404: Boolean = false,
    val servingStaleOnRateLimit: Boolean = false,
    val isRateLimitedError: Boolean = false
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
                commentCount = if (cached.commentCount >= 0) cached.commentCount else cached.detail.commentCount,
                currentStatus = cached.readingStatus,
                hasPendingDbDownload = cached.hasPendingDbDownload,
                onDiskPageCount = cached.onDiskPageCount
            )
            immediateLocalDetail != null && knownLocal != null -> GalleryDetailUiState(
                activeId = immediateLocalDetail.id,
                activeLocalPath = knownLocal.directory.absolutePath,
                detail = immediateLocalDetail,
                related = immediateLocalDetail.related.toImmutableList(),
                loading = false,
                commentCount = immediateLocalDetail.commentCount,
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
            loadGallery(initialGalleryId, cleanLocal)
        }
    }

    private fun enrichImmediateLocalAsync(initialLocal: GalleryDetail, record: LocalGalleryRecord) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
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
            val seededCommentCount = merged.commentCount.takeIf { it >= 0 } ?: _uiState.value.commentCount

            container.galleryDetailCache.put(
                CachedGallerySnapshot(
                    detail = merged,
                    isFavorite = isFav,
                    readingStatus = status,
                    resumePage = resume,
                    commentCount = seededCommentCount,
                    onDiskPageCount = diskCount,
                    hasPendingDbDownload = pendingDl
                )
            )
            _uiState.update { prev ->
                if (prev.activeId != merged.id) return@update prev
                prev.copy(
                    activeLocalPath = merged.localFolderPath ?: record.directory.absolutePath,
                    detail = merged,
                    related = if (prev.related.isNotEmpty()) prev.related else merged.related.toImmutableList(),
                    loading = false,
                    isFavorite = isFav,
                    resumePage = resume,
                    commentCount = if (prev.commentCount >= 0) prev.commentCount else merged.commentCount,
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

    fun loadGallery(targetId: Int, localPath: String?) {
        loadJob?.cancel()
        val knownLocal = if (targetId > 0) {
            container.localLibraryIndex.getRecord(targetId)
        } else {
            null
        }
        val rawCached = if (targetId > 0) {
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
                    detail = cached.detail,
                    related = cached.detail.related.toImmutableList(),
                    loading = false,
                    errorMessage = null,
                    deadUpstream404 = false,
                    servingStaleOnRateLimit = false,
                    isRateLimitedError = false,
                    isFavorite = cached.isFavorite,
                    resumePage = cached.resumePage,
                    commentCount = if (cached.commentCount >= 0) cached.commentCount else cached.detail.commentCount,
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
                    loading = prev.detail == null || prev.activeId != targetId,
                    errorMessage = null,
                    deadUpstream404 = false,
                    servingStaleOnRateLimit = false,
                    isRateLimitedError = false
                )
            }
            val titleType = container.settingsStore.current.titleType
            val probedLocal = if (targetId > 0) {
                container.localLibraryIndex.findOrProbe(targetId)
            } else {
                null
            }
            val persistentCached = if (targetId > 0) {
                withContext(Dispatchers.IO) { container.apiCache.getDetail(targetId) }
            } else {
                null
            }
            var recoveredFromDead404 = false
            var recoveredFromRateLimit = false
            var recoveredFromRateLimitAnonymous = false
            val resolved: Result<GalleryDetail> = try {
                val built: GalleryDetail = run {
                    if (!localPath.isNullOrBlank()) {
                        val parsed = withContext(Dispatchers.IO) {
                            container.localScanner.parseLocalFolder(File(localPath), titleType)
                        }
                        val parsedDetail = parsed?.detail
                        if (parsed != null && parsedDetail != null) {
                            val effectiveRecord = probedLocal ?: LocalLibraryIndex.buildRecordFromItem(parsed)
                            if (effectiveRecord != null && effectiveRecord.isPartial && parsed.id > 0) {
                                val remoteBase = resolveFullMetadataForPartial(parsed.id, persistentCached?.value, persistentCached?.freshness)
                                    ?: parsedDetail
                                return@run LocalLibraryIndex.mergeLocalPagesIntoDetail(remoteBase, effectiveRecord)
                            }
                            if (effectiveRecord != null) {
                                val richerBase = persistentCached?.value?.takeIf { it.pages.isNotEmpty() }
                                    ?: runSuspendCatching { container.database.getGalleryById(parsed.id) }.getOrNull()?.takeIf { it.pages.isNotEmpty() }
                                    ?: parsedDetail
                                return@run LocalLibraryIndex.mergeLocalPagesIntoDetail(richerBase, effectiveRecord)
                            }
                            return@run parsedDetail
                        }
                    }
                    if (probedLocal != null && probedLocal.isComplete) {
                        val dbDetail = runSuspendCatching { container.database.getGalleryById(targetId) }.getOrNull()
                        val base = persistentCached?.value?.takeIf { it.pages.isNotEmpty() }
                            ?: dbDetail?.takeIf { it.pages.isNotEmpty() }
                            ?: probedLocal.localGalleryItem?.detail
                        if (base != null) {
                            return@run LocalLibraryIndex.mergeLocalPagesIntoDetail(base, probedLocal)
                        }
                    }
                    if (probedLocal != null && probedLocal.isPartial) {
                        val base = resolveFullMetadataForPartial(targetId, persistentCached?.value, persistentCached?.freshness)
                            ?: probedLocal.localGalleryItem?.detail
                        if (base != null) {
                            return@run LocalLibraryIndex.mergeLocalPagesIntoDetail(base, probedLocal)
                        }
                    }
                    if (persistentCached != null &&
                        persistentCached.freshness == CacheFreshness.FRESH &&
                        persistentCached.value != null
                    ) {
                        return@run persistentCached.value
                    }
                    val fetched = if (targetId <= 0 && randomMode == "RANDOM") {
                        container.randomGalleryPool.nextRandomGallery()
                    } else {
                        container.api.fetchGalleryDetail(targetId, includeRelatedAndFav = true)
                    }
                    if (fetched.id > 0) {
                        val randomLocal = container.localLibraryIndex.findOrProbe(fetched.id)
                        if (randomLocal != null) {
                            withContext(Dispatchers.IO) {
                                runCatching { container.apiCache.putDetail(fetched) }
                            }
                            return@run LocalLibraryIndex.mergeLocalPagesIntoDetail(fetched, randomLocal)
                        }
                    }
                    fetched
                }
                Result.success(built)
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                val isRateLimited = isRateLimitError(err)
                val isAnonymous = isAnonymousAccount()
                if (isTransportNetworkError(err)) {
                    container.maybeAutoEnableIspBypassOnError(err)
                }
                val httpCode = when (err) {
                    is MetaApiException -> err.statusCode
                    is NhentaiApi.HttpStatusException -> err.code
                    else -> 0
                }
                val isUpstreamGone = httpCode == 404 || httpCode == 410
                val rescueCached = persistentCached?.value
                    ?: (if (targetId > 0) withContext(Dispatchers.IO) { container.apiCache.getDetail(targetId).value } else null)
                val rescueLocal = probedLocal
                    ?: (if (targetId > 0) container.localLibraryIndex.findOrProbe(targetId) else null)
                val rescueDb = if (targetId > 0) {
                    runSuspendCatching { container.database.getGalleryById(targetId) }.getOrNull()
                } else {
                    null
                }
                val fallback = rescueCached
                    ?: rescueLocal?.localGalleryItem?.detail
                    ?: rescueDb
                    ?: _uiState.value.detail?.takeIf { it.id == targetId && targetId > 0 }
                if (fallback != null) {
                    if (isUpstreamGone) {
                        recoveredFromDead404 = true
                    } else if (isRateLimited) {
                        recoveredFromRateLimit = true
                        recoveredFromRateLimitAnonymous = isAnonymous
                    }
                    val mergedFallback = if (rescueLocal != null) {
                        LocalLibraryIndex.mergeLocalPagesIntoDetail(fallback, rescueLocal)
                    } else {
                        fallback
                    }
                    Result.success(mergedFallback)
                } else {
                    Result.failure(err)
                }
            }

            resolved.onSuccess { loaded ->
                val resolvedLocalPath = loaded.localFolderPath ?: localPath
                val badges = if (loaded.id > 0) {
                    container.database.loadGalleryBadges(loaded.id)
                } else {
                    null
                }
                val isFav = (badges?.isFavorite ?: false) || loaded.onlineFavorite
                val resume = if (loaded.id > 0) {
                    badges?.resumePage ?: 0
                } else {
                    container.archiveResumeStore.getResumePage(resolvedLocalPath)
                }
                val status = badges?.currentStatus
                val statuses = badges?.allStatuses.orEmpty()
                val pendingDl = badges?.isPendingDownload ?: false
                val activeLocalRecord = if (loaded.id <= 0) {
                    null
                } else {
                    probedLocal ?: container.localLibraryIndex.getRecord(loaded.id)
                }
                val diskCount = activeLocalRecord?.downloadedPageCount ?: resolveDiskPageCount(loaded)
                val seededCommentCount = loaded.commentCount

                if (loaded.id > 0) {
                    container.galleryDetailCache.put(
                        CachedGallerySnapshot(
                            detail = loaded,
                            isFavorite = isFav,
                            readingStatus = status,
                            resumePage = resume,
                            commentCount = seededCommentCount,
                            onDiskPageCount = diskCount,
                            hasPendingDbDownload = pendingDl
                        )
                    )
                }

                _uiState.update {
                    it.copy(
                        activeId = loaded.id,
                        activeLocalPath = resolvedLocalPath,
                        detail = loaded,
                        related = loaded.related.toImmutableList(),
                        loading = false,
                        errorMessage = null,
                        isFavorite = isFav,
                        resumePage = resume,
                        commentCount = seededCommentCount,
                        currentStatus = status,
                        allStatuses = statuses.toImmutableList(),
                        hasPendingDbDownload = pendingDl,
                        onDiskPageCount = diskCount,
                        deadUpstream404 = recoveredFromDead404,
                        servingStaleOnRateLimit = recoveredFromRateLimit,
                        isRateLimitedError = false
                    )
                }

                container.chapterPreloadManager.startFromDetail(loaded, resume.coerceAtLeast(1))
                if (recoveredFromRateLimit) {
                    val pillMsg = if (recoveredFromRateLimitAnonymous) {
                        "Rate limited · Sign in or add API key in Settings for 2× limits"
                    } else {
                        "Rate limited · Showing cached page"
                    }
                    container.statusFeedback.show(pillMsg, 2400L)
                    if (!container.incognitoActive.value && !isRandomSession && loaded.id > 0) {
                        recordReadingHistoryIfEligible(loaded)
                    }
                } else {
                    fetchBackgroundMeta(loaded)
                    if (loaded.id > 0) {
                        persistLoadedGalleryAsync(loaded, titleType)
                    }
                }
            }.onFailure { err ->
                val isRateLimited = isRateLimitError(err)
                val isAnonymous = isAnonymousAccount()
                val rawFriendly = NhentaiApi.friendlyErrorMessage(err, "Cannot reach nhentai. Check your network connection or VPN.")
                val friendly = if (isRateLimited) formatRateLimitMessage(rawFriendly, isAnonymous) else rawFriendly
                val hadDetail = _uiState.value.detail != null
                _uiState.update {
                    it.copy(
                        loading = false,
                        errorMessage = friendly,
                        servingStaleOnRateLimit = false,
                        isRateLimitedError = isRateLimited
                    )
                }
                if (hadDetail) {
                    container.statusFeedback.show(friendly, 2200L)
                }
            }
        }
    }

    private suspend fun resolveFullMetadataForPartial(
        galleryId: Int,
        cachedValue: GalleryDetail?,
        cachedFreshness: CacheFreshness?
    ): GalleryDetail? {
        if (cachedFreshness == CacheFreshness.FRESH && cachedValue != null && cachedValue.pages.isNotEmpty()) {
            return cachedValue
        }
        val fetchResult = runSuspendCatching {
            container.api.fetchGalleryDetail(galleryId, includeRelatedAndFav = true)
        }
        fetchResult.onFailure { err ->
            if (isTransportNetworkError(err)) {
                container.maybeAutoEnableIspBypassOnError(err)
            }
        }
        val fetched = fetchResult.getOrNull()
        if (fetched != null) {
            withContext(Dispatchers.IO) {
                runSuspendCatching { container.apiCache.putDetail(fetched) }
            }
            return fetched
        }
        if (cachedValue != null && cachedValue.pages.isNotEmpty()) {
            return cachedValue
        }
        return runSuspendCatching { container.database.getGalleryById(galleryId) }
            .getOrNull()
            ?.takeIf { it.pages.isNotEmpty() }
    }

    fun refreshBadgesOnResume() {
        val currentDetail = _uiState.value.detail ?: return
        refreshBadgesSilently(currentDetail)
    }

    fun verifyAndRepairCurrentGallery(onResult: (String) -> Unit) {
        val currentDetail = _uiState.value.detail ?: return
        val localPath = _uiState.value.activeLocalPath ?: currentDetail.localFolderPath
        viewModelScope.launch {
            val report = container.downloadRepository.verifyAndRepairLocalGallery(currentDetail, localPath)
            refreshBadgesSilently(currentDetail)
            onResult(report.message)
        }
    }

    private fun refreshBadgesSilently(loaded: GalleryDetail) {
        if (loaded.id <= 0) {
            val archivePath = loaded.localFolderPath ?: _uiState.value.activeLocalPath
            val archiveResume = container.archiveResumeStore.getResumePage(archivePath)
            _uiState.update { prev ->
                if (prev.activeLocalPath != archivePath && prev.detail !== loaded) return@update prev
                prev.copy(resumePage = archiveResume)
            }
            return
        }
        viewModelScope.launch {
            val badges = container.database.loadGalleryBadges(loaded.id)
            val isFav = badges.isFavorite || loaded.onlineFavorite
            val resume = badges.resumePage
            val status = badges.currentStatus
            val statuses = badges.allStatuses
            val pendingDl = badges.isPendingDownload
            val localRec = container.localLibraryIndex.getRecord(loaded.id)
            val diskCount = localRec?.downloadedPageCount ?: resolveDiskPageCount(loaded)
            val effectiveDetail = if (localRec != null) {
                LocalLibraryIndex.mergeLocalPagesIntoDetail(loaded, localRec)
            } else {
                loaded
            }

            val effectiveCommentCount = if (_uiState.value.commentCount >= 0) {
                _uiState.value.commentCount
            } else {
                effectiveDetail.commentCount
            }

            container.galleryDetailCache.put(
                CachedGallerySnapshot(
                    detail = effectiveDetail,
                    isFavorite = isFav,
                    readingStatus = status,
                    resumePage = resume,
                    commentCount = effectiveCommentCount,
                    onDiskPageCount = diskCount,
                    hasPendingDbDownload = pendingDl
                )
            )
            _uiState.update { prev ->
                if (prev.detail?.id != loaded.id) return@update prev
                prev.copy(
                    detail = effectiveDetail,
                    activeLocalPath = effectiveDetail.localFolderPath ?: prev.activeLocalPath,
                    isFavorite = isFav,
                    resumePage = resume,
                    commentCount = if (prev.commentCount >= 0) prev.commentCount else effectiveDetail.commentCount,
                    currentStatus = status,
                    allStatuses = statuses.toImmutableList(),
                    hasPendingDbDownload = pendingDl,
                    onDiskPageCount = diskCount
                )
            }
            if (effectiveCommentCount < 0) {
                fetchBackgroundMeta(effectiveDetail)
            }
        }
    }

    private fun fetchBackgroundMeta(loaded: GalleryDetail) {
        if (loaded.id <= 0) return
        if (loaded.commentCount < 0 && _uiState.value.commentCount < 0 && container.networkMonitor.isOnline) {
            viewModelScope.launch {
                try {
                    val count = container.api.fetchCommentCount(loaded.id)
                    container.galleryDetailCache.updateBadges(galleryId = loaded.id, commentCount = count)
                    _uiState.update { prev ->
                        if (prev.detail?.id == loaded.id) prev.copy(commentCount = count) else prev
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Throwable) {
                    val code = when (err) {
                        is MetaApiException -> err.statusCode
                        is NhentaiApi.HttpStatusException -> err.code
                        else -> 0
                    }
                    if (code == 404 || code == 410) {
                        _uiState.update { prev ->
                            if (prev.detail?.id == loaded.id) prev.copy(deadUpstream404 = true) else prev
                        }
                    }
                }
            }
        }
        if (loaded.related.isEmpty()) {
            viewModelScope.launch {
                val cachedRelated = withContext(Dispatchers.IO) {
                    container.apiCache.getRelated(loaded.id).value
                }
                if (!cachedRelated.isNullOrEmpty()) {
                    _uiState.update { prev ->
                        if (prev.detail?.id == loaded.id && prev.related.isEmpty()) {
                            prev.copy(related = cachedRelated.toImmutableList())
                        } else {
                            prev
                        }
                    }
                    return@launch
                }
                if (!loaded.isLocal || !container.networkMonitor.isOnline) return@launch
                try {
                    val online = container.api.fetchGalleryDetail(
                        id = loaded.id,
                        includeRelatedAndFav = true,
                        allowInteractiveChallenge = false
                    )
                    withContext(Dispatchers.IO) {
                        runCatching { container.apiCache.putDetail(online) }
                        if (online.related.isNotEmpty()) {
                            runCatching { container.apiCache.putRelated(loaded.id, online.related) }
                        }
                    }
                    if (online.related.isNotEmpty()) {
                        _uiState.update { prev ->
                            if (prev.detail?.id == loaded.id && prev.related.isEmpty()) {
                                prev.copy(related = online.related.toImmutableList())
                            } else {
                                prev
                            }
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                }
            }
        }
    }

    fun dismissError() {
        _uiState.update { it.copy(errorMessage = null, isRateLimitedError = false) }
    }

    fun toggleFavorite(onToast: (String) -> Unit) {
        val d = _uiState.value.detail ?: return
        if (d.id <= 0) {
            onToast("External archive has no online gallery ID")
            return
        }
        val next = !_uiState.value.isFavorite
        _uiState.update { it.copy(isFavorite = next) }
        container.galleryDetailCache.updateBadges(galleryId = d.id, isFavorite = next)
        container.appScope.launch {
            if (next) container.database.addFavorite(d) else container.database.removeFavorite(d.id)
            val report = container.favoriteSyncEngine.syncOrQueueSingleFavorite(d.id, next)
            withContext(Dispatchers.Main.immediate) {
                onToast(report.userMessage)
            }
        }
    }

    fun markDownloadPending() {
        val id = _uiState.value.detail?.id ?: return
        _uiState.update { it.copy(hasPendingDbDownload = true) }
        container.galleryDetailCache.updateBadges(galleryId = id, hasPendingDbDownload = true)
    }

    fun updateStatus(picked: ReadingStatus?) {
        val d = _uiState.value.detail ?: return
        if (d.id <= 0) return
        _uiState.update { it.copy(currentStatus = picked) }
        container.galleryDetailCache.updateBadges(
            galleryId = d.id,
            readingStatus = picked,
            updateStatus = true
        )
        container.appScope.launch {
            container.database.setGalleryStatus(d, picked)
        }
    }

    fun createStatus(name: String, colorArgb: Int) {
        container.appScope.launch {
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
                        loadGallery(pick, localPath = null)
                        onScrolledTop()
                    } else {
                        onToast("No other favorites available")
                    }
                } else {
                    val rawNext = container.randomGalleryPool.nextRandomGallery()
                    val localRec = container.localLibraryIndex.findOrProbe(rawNext.id)
                    val next = if (localRec != null) {
                        LocalLibraryIndex.mergeLocalPagesIntoDetail(rawNext, localRec)
                    } else {
                        rawNext
                    }
                    val titleType = container.settingsStore.current.titleType
                    val badges = container.database.loadGalleryBadges(next.id)
                    val isFav = badges.isFavorite || next.onlineFavorite
                    val resume = badges.resumePage
                    val status = badges.currentStatus
                    val pendingDl = badges.isPendingDownload
                    val diskCount = localRec?.downloadedPageCount ?: resolveDiskPageCount(next)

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
                            activeLocalPath = next.localFolderPath,
                            detail = next,
                            related = next.related.toImmutableList(),
                            loading = false,
                            errorMessage = null,
                            deadUpstream404 = false,
                            servingStaleOnRateLimit = false,
                            isRateLimitedError = false,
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
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                if (isTransportNetworkError(e)) {
                    container.maybeAutoEnableIspBypassOnError(e)
                }
                val rawFriendly = NhentaiApi.friendlyErrorMessage(e, "Cannot reach nhentai. Check network or VPN.")
                val friendly = if (isRateLimitError(e)) {
                    formatRateLimitMessage(rawFriendly, isAnonymousAccount())
                } else {
                    rawFriendly
                }
                onToast(friendly)
            } finally {
                _uiState.update { it.copy(shuffling = false) }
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

    private fun persistLoadedGalleryAsync(
        loaded: GalleryDetail,
        titleType: com.kana.meta.core.model.TitleType
    ) {
        val settings = container.settingsStore.current
        val recordReadingHistory = !isRandomSession && HistoryPruningPolicy.shouldRecordDetailOpen(
            galleryId = loaded.id,
            isRandomSession = false,
            lastRecordedGalleryId = lastRecordedHistoryId,
            recordDetailViewsEnabled = settings.recordDetailViewsInHistory
        )
        if (recordReadingHistory) {
            lastRecordedHistoryId = loaded.id
        }
        viewModelScope.launch(Dispatchers.IO + NonCancellable) {
            runSuspendCatching {
                if (!loaded.isLocal && loaded.pages.none { !it.localPath.isNullOrBlank() }) {
                    container.apiCache.putDetail(loaded)
                }
                val incognito = container.incognitoActive.value
                if (incognito) {
                    container.database.upsertGallery(loaded)
                } else if (isRandomSession) {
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
        if (loaded.id <= 0) return
        if (container.incognitoActive.value) return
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
        viewModelScope.launch(Dispatchers.IO + NonCancellable) {
            runSuspendCatching {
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
