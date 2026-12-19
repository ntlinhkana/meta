package com.kana.meta.data

import coil3.ImageLoader
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.ReadingStatus
import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.ThemeMode
import com.kana.meta.core.policy.HistoryPruningPolicy
import com.kana.meta.core.policy.NhentaiRateLimiter
import com.kana.meta.core.policy.OnboardingDefaults
import com.kana.meta.core.policy.PinLockGracePolicy
import com.kana.meta.core.util.runSuspendCatching
import com.kana.meta.data.prefs.FontStore
import com.kana.meta.data.archive.ArchiveDocumentEngine
import com.kana.meta.data.archive.ArchiveResumeStore
import com.kana.meta.data.auth.DefaultPoWSolver
import com.kana.meta.data.auth.PascalPoWSolver
import com.kana.meta.data.auth.PoWSolver
import com.kana.meta.data.cache.ChapterPreloadManager
import com.kana.meta.data.cache.FeedThumbnailPrefetcher
import com.kana.meta.data.cache.GalleryDetailCache
import com.kana.meta.data.cache.ImageCacheTtlIndex
import com.kana.meta.data.cache.ManagedCoilDiskCache
import com.kana.meta.data.cache.MetaApiCache
import com.kana.meta.data.db.EntriesDatabaseHelper
import com.kana.meta.data.db.MetaDatabase
import com.kana.meta.data.download.DownloadRepository
import com.kana.meta.data.download.MetaNotificationHelper
import com.kana.meta.data.network.CloudflareChallengeBridge
import com.kana.meta.data.network.HttpClientProvider
import com.kana.meta.data.network.MetaDpiBypassManager
import com.kana.meta.data.network.NetworkMonitor
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.data.prefs.GalleryNotesAndBookmarksStore
import com.kana.meta.data.prefs.MetaAuthStore
import com.kana.meta.data.prefs.RandomHistoryStore
import com.kana.meta.data.prefs.ReaderOverridesStore
import com.kana.meta.data.prefs.ReadingAnalyticsStore
import com.kana.meta.data.prefs.SearchHistoryStore
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.data.reader.ReaderCropRepository
import com.kana.meta.data.storage.BackupManager
import com.kana.meta.data.storage.CacheHygieneManager
import com.kana.meta.data.storage.HygieneSweepReport
import com.kana.meta.data.storage.LocalLibraryIndex
import com.kana.meta.data.storage.LocalLibraryScanner
import com.kana.meta.data.storage.LocalLibrarySnapshotStore
import com.kana.meta.data.storage.PageImageSaver
import com.kana.meta.data.storage.StorageTree
import com.kana.meta.data.sync.ArtistCatalogRepository
import com.kana.meta.data.sync.FavoriteSyncEngine
import com.kana.meta.data.sync.LoginManager
import com.kana.meta.data.sync.OtherVersionsRepository
import com.kana.meta.data.sync.RandomGalleryPool
import com.kana.meta.data.sync.RelatedBlendedRepository
import com.kana.meta.data.sync.TagsRefreshScheduler
import com.kana.meta.data.tags.PascalGallerySearchIndex
import com.kana.meta.data.tags.PascalTagSearchIndex
import com.kana.meta.data.update.AppBuildInfo
import com.kana.meta.data.update.AppUpdateManager
import com.kana.meta.data.update.OtaPhase
import com.kana.meta.platform.MetaImageLoaderFactory
import com.kana.meta.platform.PlatformExternalFolderAccess
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.PlatformNotifications
import com.kana.meta.platform.PlatformPaths
import com.kana.meta.platform.PlatformTime
import com.kana.meta.platform.PlatformUserAgent
import com.kana.meta.platform.installMetaCrashHandler
import com.kana.meta.ui.screens.reader.WebtoonTileDecoder
import com.kana.meta.platform.TransportKind
import com.kana.meta.platform.withLock
import com.kana.meta.ui.components.StatusFeedbackController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.Path
import okio.Path.Companion.toPath
import kotlin.concurrent.Volatile

class MetaContainer internal constructor(
    private val runStartupTasks: Boolean = true,
    private val databasePath: Path = PlatformPaths.databasePath,
    private val cacheDir: Path = PlatformPaths.cacheDir,
    private val appSupportDir: Path = PlatformPaths.appSupportDir,
    val settingsStore: SettingsStore = SettingsStore(),
    val authStore: MetaAuthStore = MetaAuthStore(),
    httpProviderOverride: HttpClientProvider? = null
) {
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val searchHistoryStore: SearchHistoryStore = SearchHistoryStore()
    val randomHistoryStore: RandomHistoryStore = RandomHistoryStore(asyncScope = appScope)
    val storageTree: StorageTree = StorageTree(settingsStore)

    private val _tagFilterRevision = MutableStateFlow(0L)
    val tagFilterRevision: StateFlow<Long> = _tagFilterRevision.asStateFlow()

    private val _favoritesRevision = MutableStateFlow(0L)
    val favoritesRevision: StateFlow<Long> = _favoritesRevision.asStateFlow()

    private val _statusRevision = MutableStateFlow(0L)
    val statusRevision: StateFlow<Long> = _statusRevision.asStateFlow()

    private val _cacheHygieneRevision = MutableStateFlow(0L)
    val cacheHygieneRevision: StateFlow<Long> = _cacheHygieneRevision.asStateFlow()

    private val hygieneThrottleLock = PlatformLock()
    private var lastAutoHygieneSweepElapsedMs: Long = 0L

    private val readerCountLock = PlatformLock()
    private var activeReaderSessionCount: Int = 0

    fun onReaderSessionEntered() {
        readerCountLock.withLock { activeReaderSessionCount++ }
    }

    fun onReaderSessionExited() {
        readerCountLock.withLock {
            if (activeReaderSessionCount > 0) activeReaderSessionCount--
        }
    }

    fun isReaderOrPreloadActive(): Boolean {
        val count = readerCountLock.withLock { activeReaderSessionCount }
        return count > 0 ||
            (chapterPreloadManagerLazy.isInitialized() &&
                chapterPreloadManagerLazy.value.hasActivePreloadOrReaderSession)
    }

    private fun isOtaUpdatesProtected(): Boolean {
        if (!appUpdateManagerLazy.isInitialized()) return false
        val phase = appUpdateManagerLazy.value.state.value.phase
        return phase == OtaPhase.DOWNLOADING ||
            phase == OtaPhase.PAUSED ||
            phase == OtaPhase.READY_TO_INSTALL
    }

    private val _incognitoActive = MutableStateFlow(false)
    val incognitoActive: StateFlow<Boolean> = _incognitoActive.asStateFlow()

    private val _isSessionLocked = MutableStateFlow(settingsStore.current.hasCredentialsLock)
    val isSessionLocked: StateFlow<Boolean> = _isSessionLocked.asStateFlow()

    private val lifecycleLock = PlatformLock()
    private var lastBackgroundAtElapsedMs: Long = 0L
    private var screenTurnedOffWhileBackgrounded: Boolean = false

    fun setSessionLocked(locked: Boolean) {
        _isSessionLocked.value = locked
    }

    data class ChainedSearchBreadcrumb(
        val query: String,
        val sort: SortType,
        val displayTitle: String
    )

    private val chainedSearchLock = PlatformLock()
    private val chainedSearchDeque = ArrayDeque<ChainedSearchBreadcrumb>()
    private val _previousChainedSearch = MutableStateFlow<ChainedSearchBreadcrumb?>(null)
    val previousChainedSearch: StateFlow<ChainedSearchBreadcrumb?> = _previousChainedSearch.asStateFlow()

    fun pushChainedSearch(query: String, sort: SortType, displayTitle: String = query) {
        val clean = query.trim()
        if (clean.isEmpty()) return
        chainedSearchLock.withLock {
            val top = chainedSearchDeque.lastOrNull()
            if (top != null && top.query.equals(clean, ignoreCase = true)) {
                return
            }
            chainedSearchDeque.addLast(
                ChainedSearchBreadcrumb(
                    query = clean,
                    sort = sort,
                    displayTitle = displayTitle.ifBlank { clean }
                )
            )
            while (chainedSearchDeque.size > 12) {
                chainedSearchDeque.removeFirst()
            }
            _previousChainedSearch.value = chainedSearchDeque.lastOrNull()
        }
    }

    fun popChainedSearch(currentQueryToSkip: String? = null): ChainedSearchBreadcrumb? {
        return chainedSearchLock.withLock {
            while (chainedSearchDeque.isNotEmpty()) {
                val popped = chainedSearchDeque.removeLast()
                _previousChainedSearch.value = chainedSearchDeque.lastOrNull()
                if (currentQueryToSkip == null || !popped.query.equals(currentQueryToSkip.trim(), ignoreCase = true)) {
                    return@withLock popped
                }
            }
            _previousChainedSearch.value = null
            null
        }
    }

    fun clearChainedSearches() {
        chainedSearchLock.withLock {
            chainedSearchDeque.clear()
            _previousChainedSearch.value = null
        }
    }

    fun setIncognitoActive(enabled: Boolean) {
        _incognitoActive.value = enabled
    }

    fun toggleIncognitoSession(): Boolean {
        val next = !_incognitoActive.value
        _incognitoActive.value = next
        return next
    }

    private val _resumePagesById = MutableStateFlow<Map<Int, Int>>(emptyMap())
    val resumePagesById: StateFlow<Map<Int, Int>> = _resumePagesById.asStateFlow()

    fun updateResumePageInMemory(galleryId: Int, pageOneBased: Int) {
        if (galleryId <= 0 || pageOneBased <= 0) return
        val cur = _resumePagesById.value
        if (cur[galleryId] == pageOneBased) return
        val next = HashMap(cur)
        next[galleryId] = pageOneBased
        _resumePagesById.value = next
    }

    suspend fun refreshResumePagesCache() {
        val loaded = runSuspendCatching { database.getAllResumePages() }.getOrNull() ?: return
        _resumePagesById.value = loaded
    }

    private val _incomingDeepLink = MutableStateFlow<String?>(null)
    val incomingDeepLink: StateFlow<String?> = _incomingDeepLink.asStateFlow()

    private fun clearTagSensitiveMemoryCaches() {
        apiCache.clearFeedAndRelatedMemoryOnly()
        if (relatedBlendedRepositoryLazy.isInitialized()) {
            relatedBlendedRepositoryLazy.value.clearMemory()
        }
        if (otherVersionsRepositoryLazy.isInitialized()) {
            otherVersionsRepositoryLazy.value.clearMemory()
        }
        if (artistCatalogRepositoryLazy.isInitialized()) {
            artistCatalogRepositoryLazy.value.clearMemory()
        }
    }

    fun notifyTagFiltersChanged() {
        clearTagSensitiveMemoryCaches()
        appScope.launch {
            runSuspendCatching { apiCache.invalidateAllFeeds() }
            runSuspendCatching { apiCache.invalidateAllRelated() }
        }
        _tagFilterRevision.update { it + 1L }
    }

    suspend fun notifyTagFiltersChangedSuspend() {
        clearTagSensitiveMemoryCaches()
        withContext(NonCancellable + Dispatchers.IO) {
            runSuspendCatching { apiCache.invalidateAllFeeds() }
            runSuspendCatching { apiCache.invalidateAllRelated() }
            _tagFilterRevision.update { it + 1L }
        }
    }

    fun notifyFavoritesChanged() {
        _favoritesRevision.update { it + 1L }
    }

    fun notifyStatusChanged() {
        _statusRevision.update { it + 1L }
    }

    fun toggleFavoriteFromOverlay(
        galleryId: Int,
        nextFavorite: Boolean,
        onCompleted: ((Boolean) -> Unit)? = null
    ) {
        if (galleryId <= 0) return
        galleryDetailCache.updateBadges(galleryId = galleryId, isFavorite = nextFavorite)
        appScope.launch {
            try {
                if (nextFavorite) {
                    val existing = database.getGalleryById(galleryId)
                        ?: localLibraryIndex.getRecord(galleryId)?.localGalleryItem?.detail
                    if (existing != null) {
                        database.addFavorite(existing)
                    } else {
                        val fetched = api.fetchGalleryDetail(galleryId, includeRelatedAndFav = false)
                        database.addFavorite(fetched)
                    }
                } else {
                    database.removeFavorite(galleryId)
                }
                notifyFavoritesChanged()
                if (onCompleted != null) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        onCompleted(nextFavorite)
                    }
                }
                val report = favoriteSyncEngine.syncOrQueueSingleFavorite(galleryId, nextFavorite)
                statusFeedback.show(report.userMessage)
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (_: Throwable) {
                statusFeedback.show("Could not update favorite")
            }
        }
    }

    fun setGalleryStatusFromOverlay(
        galleryId: Int,
        targetStatus: ReadingStatus?,
        fallbackTitle: String = "",
        onCompleted: ((ReadingStatus?) -> Unit)? = null
    ) {
        if (galleryId <= 0) return
        val effective = targetStatus?.takeUnless { it.name == ReadingStatus.DEFAULT_NONE }
        appScope.launch {
            try {
                if (effective != null) {
                    val detail = database.getGalleryById(galleryId)
                        ?: localLibraryIndex.getRecord(galleryId)?.localGalleryItem?.detail
                        ?: runSuspendCatching {
                            api.fetchGalleryDetail(galleryId, includeRelatedAndFav = false)
                        }.getOrNull()
                    if (detail != null) {
                        database.setGalleryStatus(detail, effective)
                    } else {
                        database.setGalleryStatusById(galleryId, effective, fallbackTitle)
                    }
                } else {
                    database.setGalleryStatusById(galleryId, null)
                }
                galleryDetailCache.updateBadges(
                    galleryId = galleryId,
                    readingStatus = effective,
                    updateStatus = true
                )
                notifyStatusChanged()
                statusFeedback.show(
                    if (effective == null) "Removed from status" else "Status set to ${effective.name}"
                )
                if (onCompleted != null) {
                    kotlinx.coroutines.withContext(Dispatchers.Main) {
                        onCompleted(effective)
                    }
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (_: Throwable) {
                statusFeedback.show("Could not update reading status")
            }
        }
    }

    fun submitDeepLink(url: String) {
        if (url.isBlank()) return
        _incomingDeepLink.value = url
    }

    fun consumeDeepLink(expected: String? = null) {
        if (expected == null || _incomingDeepLink.value == expected) {
            _incomingDeepLink.value = null
        }
    }

    val databaseHelper: EntriesDatabaseHelper = EntriesDatabaseHelper(databasePath)
    val database: MetaDatabase = MetaDatabase(databaseHelper)
    val tagSearchIndex: PascalTagSearchIndex = PascalTagSearchIndex(
        loadCorpus = { database.loadAllTagsCompact() },
        hydrateTagsByIds = { ids -> database.getTagsByIds(ids) }
    )
    val gallerySearchIndex: PascalGallerySearchIndex = PascalGallerySearchIndex(
        ensureTagIndexLoaded = { tagSearchIndex.ensureLoaded() },
        globalCountLookup = { type, name -> tagSearchIndex.lookupGlobalCount(type, name) }
    )
    val networkMonitor: NetworkMonitor = NetworkMonitor(settingsStore)
    val cloudflareBridge: CloudflareChallengeBridge = httpProviderOverride?.cloudflareBridge ?: CloudflareChallengeBridge()
    val statusFeedback: StatusFeedbackController = StatusFeedbackController()
    val powSolver: PoWSolver = PascalPoWSolver(fallback = DefaultPoWSolver())
    val notifications: MetaNotificationHelper = MetaNotificationHelper()

    lateinit var loginManager: LoginManager
        private set

    val dpiBypassManager: MetaDpiBypassManager = MetaDpiBypassManager(
        settingsStore = settingsStore,
        isOnlineSupplier = { networkMonitor.isOnline },
        isVpnActiveSupplier = { networkMonitor.isVpnActive.value },
        hasGlobalIpv6Supplier = { networkMonitor.hasGlobalUnicastIpv6() },
        isIpv6OnlySupplier = { networkMonitor.isIpv6OnlyNetwork() },
        initialIsCellular = networkMonitor.transport.value == TransportKind.CELLULAR,
        onRoutingChanged = { proxyConfig ->
            if (httpProviderLazy.isInitialized()) {
                httpProviderLazy.value.reconfigureProxy(proxyConfig)
            }
        },
        onAutoSwitchedStrategy = { mode ->
            statusFeedback.show("Connection recovered · Switched bypass to ${mode.displayLabel}", 2800L)
        },
        networkFingerprintSupplier = { networkMonitor.networkFingerprint() },
        onRuntimeAutoEnabled = { message ->
            statusFeedback.show(message, 3200L)
        }
    )

    val rateLimiter: NhentaiRateLimiter = NhentaiRateLimiter(
        onRateLimited429 = { _, _, _ ->
            val hasCf = httpProviderLazy.isInitialized() && httpProviderLazy.value.hasCfClearanceCookie()
            val customProxyActive = dpiBypassManager.isCustomProxyEffectivelyActive()
            val flipped = dpiBypassManager.dohDns.flipPreferredIpFamilyOn429(
                hasCfClearance = hasCf,
                hasGlobalIpv6 = networkMonitor.hasGlobalUnicastIpv6(),
                customProxyActive = customProxyActive
            )
            if (flipped) {
                rateLimiter.clearCooldownsForHostSwitch()
                if (httpProviderLazy.isInitialized()) {
                    httpProviderLazy.value.evictApiConnectionsOnly()
                }
            }
        }
    )

    private val httpProviderLazy = lazy {
        val provider = httpProviderOverride ?: HttpClientProvider(
            authStore = authStore,
            cloudflareBridge = cloudflareBridge,
            rateLimiter = rateLimiter,
            onProtectedTransportSuccess = { host ->
                dpiBypassManager.onProtectedTransportSuccess(host)
            },
            onProtectedTransportFailure = { host, error, ua, canceled ->
                dpiBypassManager.onProtectedTransportFailure(host, error, ua, canceled)
            },
            onApiKeyInvalidated = {
                if (::loginManager.isInitialized) {
                    loginManager.refreshLocalFlags()
                }
            }
        )
        if (httpProviderOverride == null) {
            dpiBypassManager.currentHttpProxyConfig()?.let { cfg ->
                provider.reconfigureProxy(cfg)
            }
        }
        provider
    }
    val httpProvider: HttpClientProvider by httpProviderLazy

    private val builtImageLoaderLazy = lazy {
        MetaImageLoaderFactory.buildWithManagedDiskCache(
            imageHttpClientProvider = { httpProvider.currentImageClient() },
            cacheRoot = cacheDir,
            indexPath = appSupportDir / ImageCacheTtlIndex.FILE_NAME,
            ioScope = appScope,
            maxSizeBytesProvider = { settingsStore.current.maxImageCacheSizeOption.maxBytes }
        )
    }
    val imageLoader: ImageLoader
        get() = builtImageLoaderLazy.value.imageLoader

    val managedCoilDiskCache: ManagedCoilDiskCache
        get() = builtImageLoaderLazy.value.managedDiskCache

    val api: NhentaiApi by lazy {
        NhentaiApi(
            httpProvider = httpProvider,
            tagResolver = { ids -> database.getTagsByIds(ids) },
            exactTagIdLookup = { type, name -> tagSearchIndex.resolveExactTagId(type, name) },
            speculativeHeadroomCheck = { bucket ->
                rateLimiter.hasSpeculativeHeadroom(
                    bucket = bucket,
                    isAuthenticated = authStore.getAuthorizationHeader() != null
                )
            }
        )
    }

    fun maybeAutoEnableIspBypassOnError(error: Throwable) {
        dpiBypassManager.maybeAutoEnableOnRuntimeBlock(error, PlatformUserAgent.current())
    }

    fun enableIspBypassAndRetry(onReady: () -> Unit) {
        settingsStore.setIspBypassUserExplicitOptOut(false)
        settingsStore.setIspBypassEnabled(true)
        statusFeedback.show("ISP Bypass enabled (Auto)")
        dpiBypassManager.applyCurrentSettingsAsync(onApplied = onReady)
    }
    val archiveCoverRootDir: Path = appSupportDir
    val archiveResumeStore: ArchiveResumeStore = ArchiveResumeStore(appSupportDir / ArchiveResumeStore.FILE_NAME)
    val localScanner: LocalLibraryScanner = LocalLibraryScanner(
        storageTree = storageTree,
        archiveCoverRootDirProvider = { archiveCoverRootDir }
    )
    val localLibrarySnapshotStore: LocalLibrarySnapshotStore = LocalLibrarySnapshotStore(
        snapshotPath = appSupportDir / LocalLibrarySnapshotStore.SNAPSHOT_FILE_NAME
    )
    val localLibraryIndex: LocalLibraryIndex = LocalLibraryIndex(
        storageTree = storageTree,
        scanner = localScanner,
        settingsStore = settingsStore,
        snapshotStore = localLibrarySnapshotStore,
        onItemsChanged = { items ->
            appScope.launch {
                gallerySearchIndex.indexLocalGalleries(items)
            }
        },
        archiveCoverRootDir = archiveCoverRootDir
    )
    val cacheHygieneManager: CacheHygieneManager by lazy {
        CacheHygieneManager(
            storageTree = storageTree,
            databasePath = databasePath,
            appSupportDir = appSupportDir,
            cacheDir = cacheDir,
            offlineLibraryBytesProvider = {
                localLibraryIndex.items.value.sumOf { it.totalSizeBytes.coerceAtLeast(0L) }
            },
            protectedDownloadIdsProvider = {
                val activeIds = if (downloadRepositoryLazy.isInitialized()) {
                    downloadRepositoryLazy.value.downloads.value.keys
                } else {
                    emptySet()
                }
                val dbIds = runSuspendCatching {
                    database.getAllPendingDownloads().map { it.first.id }
                }.getOrDefault(emptyList())
                (activeIds + dbIds).toSet()
            },
            liveArchiveCoverPathsProvider = {
                if (!localLibraryIndex.hasCleanVerifiedScan) {
                    null
                } else {
                    val live = HashSet<String>(64)
                    for (item in localLibraryIndex.items.value) {
                        if (item.containerFormat.isArchiveFile && item.coverFilePath.isNotBlank()) {
                            live.add(item.coverFilePath)
                        }
                    }
                    live
                }
            },
            managedCoilDiskCacheProvider = { managedCoilDiskCache },
            isCoilEvictionBlockedProvider = { isReaderOrPreloadActive() },
            isOtaUpdatesProtectedProvider = { isOtaUpdatesProtected() },
            imageCacheTtlMillisProvider = { settingsStore.current.imageCacheTtlOption.ttlMillis },
            maxImageCacheBytesProvider = { settingsStore.current.maxImageCacheSizeOption.maxBytes },
            apiCacheExpiredPruner = { maxAgeMs -> apiCache.pruneExpiredDiskEntries(maxAgeMs) }
        )
    }

    suspend fun clearAllManagedCaches() = withContext(Dispatchers.IO) {
        apiCache.clearAll()
        ArchiveDocumentEngine.clearTempPages(cacheDir)
        if (builtImageLoaderLazy.isInitialized()) {
            runCatching { builtImageLoaderLazy.value.imageLoader.memoryCache?.clear() }
            runCatching { builtImageLoaderLazy.value.managedDiskCache.clear() }
            runSuspendCatching { builtImageLoaderLazy.value.managedDiskCache.ttlIndex.flushNow() }
        } else {
            runCatching { PlatformFs.deleteRecursively(cacheDir / "coil_image_cache") }
            runCatching { PlatformFs.fileSystem.delete(appSupportDir / ImageCacheTtlIndex.FILE_NAME, mustExist = false) }
        }
        storageTree.clearImageCache(skipOtaUpdates = isOtaUpdatesProtected())
        cacheHygieneManager.sweepAllTempAndOrphansNow()
        _cacheHygieneRevision.update { it + 1L }
    }

    suspend fun sweepExpiredCachesNow(): HygieneSweepReport {
        hygieneThrottleLock.withLock {
            lastAutoHygieneSweepElapsedMs = PlatformTime.elapsedRealtimeMillis()
        }
        val report = cacheHygieneManager.sweepExpiredCaches()
        if (report.reclaimedBytes > 0L || report.deletedFileCount > 0) {
            _cacheHygieneRevision.update { it + 1L }
        }
        return report
    }

    fun sweepExpiredCachesAsync(force: Boolean = false) {
        val nowElapsed = PlatformTime.elapsedRealtimeMillis()
        val allowed = hygieneThrottleLock.withLock {
            if (!force && lastAutoHygieneSweepElapsedMs > 0L &&
                (nowElapsed - lastAutoHygieneSweepElapsedMs) < AUTO_HYGIENE_THROTTLE_MS
            ) {
                false
            } else {
                lastAutoHygieneSweepElapsedMs = nowElapsed
                true
            }
        }
        if (!allowed) return
        appScope.launch(Dispatchers.IO) {
            try {
                val report = cacheHygieneManager.sweepExpiredCaches()
                if (report.reclaimedBytes > 0L || report.deletedFileCount > 0) {
                    _cacheHygieneRevision.update { it + 1L }
                }
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
            }
        }
    }

    fun syncCacheHygieneSchedule() {
        sweepExpiredCachesAsync(force = true)
    }
    val pageImageSaver: PageImageSaver by lazy {
        PageImageSaver(
            settingsStore = settingsStore,
            storageTree = storageTree,
            imageLoader = imageLoader,
            imageHttpClient = httpProvider.imageClient,
            imageHttpClientProvider = { httpProvider.currentImageClient() }
        )
    }
    val backupManager: BackupManager = BackupManager(
        database = database,
        settingsStore = settingsStore,
        searchHistoryStore = searchHistoryStore,
        storageTree = storageTree,
        archiveResumeStore = archiveResumeStore,
        randomHistoryStore = randomHistoryStore,
        appSupportDir = appSupportDir,
        onAfterRestoreExtensions = { savePathChanged ->
            reloadAllExtensionStoresFromDisk(savePathChanged)
        },
        onBeforeWriteExtensions = {
            if (notesAndBookmarksStoreLazy.isInitialized()) runCatching { notesAndBookmarksStore.withWriteLock {} }
            if (readingAnalyticsStoreLazy.isInitialized()) runCatching { readingAnalyticsStore.withWriteLock {} }
            runCatching { randomHistoryStore.withWriteLock {} }
            runCatching { archiveResumeStore.withWriteLock {} }
        }
    )

    fun reloadAllExtensionStoresFromDisk(savePathChanged: Boolean = false) {
        runCatching { searchHistoryStore.refreshScrapedTagsPrefs() }
        if (notesAndBookmarksStoreLazy.isInitialized()) runCatching { notesAndBookmarksStore.reloadFromDisk() }
        if (readingAnalyticsStoreLazy.isInitialized()) runCatching { readingAnalyticsStore.reloadFromDisk() }
        runCatching { archiveResumeStore.reloadFromDisk() }
        runCatching { randomHistoryStore.reloadFromDisk() }
        if (readerOverridesStoreLazy.isInitialized()) runCatching { readerOverridesStore.reloadFromDisk() }
        if (fontStoreLazy.isInitialized()) runCatching { fontStore.refresh() }
        galleryDetailCache.clear()
        tagSearchIndex.invalidate()
        appScope.launch { runSuspendCatching { refreshResumePagesCache() } }
        notifyTagFiltersChanged()
        downloadRepository.restorePendingFromDatabase()
        if (savePathChanged) {
            localLibraryIndex.onSavePathChanged()
        }
    }
    private val downloadRepositoryLazy = lazy {
        DownloadRepository(
            database = database,
            api = api,
            imageClient = httpProvider.imageClient,
            storageTree = storageTree,
            scanner = localScanner,
            settingsStore = settingsStore,
            notifications = notifications,
            localLibraryIndex = localLibraryIndex,
            imageClientProvider = { httpProvider.currentImageClient() }
        )
    }
    val downloadRepository: DownloadRepository by downloadRepositoryLazy
    val favoriteSyncEngine: FavoriteSyncEngine by lazy {
        FavoriteSyncEngine(
            database = database,
            api = api,
            settingsStore = settingsStore,
            pendingQueueDir = appSupportDir,
            canSyncProvider = { loginManager.accountState.value.canSyncFavorites },
            isOnlineProvider = { networkMonitor.transport.value != TransportKind.OFFLINE },
            onFavoritesMutated = { notifyFavoritesChanged() }
        )
    }
    val randomGalleryPool: RandomGalleryPool by lazy { RandomGalleryPool(api) }
    private val notesAndBookmarksStoreLazy = lazy {
        GalleryNotesAndBookmarksStore(
            file = appSupportDir / GalleryNotesAndBookmarksStore.FILE_NAME,
            scope = appScope
        )
    }
    val notesAndBookmarksStore: GalleryNotesAndBookmarksStore by notesAndBookmarksStoreLazy
    private val readingAnalyticsStoreLazy = lazy {
        ReadingAnalyticsStore(
            file = appSupportDir / ReadingAnalyticsStore.FILE_NAME,
            scope = appScope
        )
    }
    val readingAnalyticsStore: ReadingAnalyticsStore by readingAnalyticsStoreLazy
    private val readerOverridesStoreLazy = lazy {
        ReaderOverridesStore(scope = appScope)
    }
    val readerOverridesStore: ReaderOverridesStore by readerOverridesStoreLazy
    private val readerCropRepositoryLazy = lazy {
        ReaderCropRepository(imageLoaderProvider = { imageLoader })
    }
    val readerCropRepository: ReaderCropRepository by readerCropRepositoryLazy
    val galleryDetailCache: GalleryDetailCache = GalleryDetailCache()
    val apiCache: MetaApiCache = MetaApiCache(cacheDir / "meta_api_cache")
    private val artistCatalogRepositoryLazy = lazy {
        ArtistCatalogRepository(
            api = api,
            apiCache = apiCache,
            tagSearchIndex = tagSearchIndex,
            networkMonitor = networkMonitor
        )
    }
    val artistCatalogRepository: ArtistCatalogRepository by artistCatalogRepositoryLazy
    private val otherVersionsRepositoryLazy = lazy {
        OtherVersionsRepository(
            api = api,
            localLibraryIndex = localLibraryIndex,
            tagSearchIndex = tagSearchIndex,
            networkMonitor = networkMonitor,
            artistCatalogRepository = artistCatalogRepository
        )
    }
    val otherVersionsRepository: OtherVersionsRepository by otherVersionsRepositoryLazy
    private val relatedBlendedRepositoryLazy = lazy {
        RelatedBlendedRepository(
            api = api,
            apiCache = apiCache,
            database = database,
            tagSearchIndex = tagSearchIndex,
            gallerySearchIndex = gallerySearchIndex,
            networkMonitor = networkMonitor,
            artistCatalogRepository = artistCatalogRepository,
            onSeedOtherVersions = { anchor, items ->
                otherVersionsRepository.seedPassiveCandidates(anchor, items)
            }
        )
    }
    val relatedBlendedRepository: RelatedBlendedRepository by relatedBlendedRepositoryLazy
    val feedThumbnailPrefetcher: FeedThumbnailPrefetcher by lazy {
        FeedThumbnailPrefetcher(
            imageLoader = imageLoader,
            networkMonitor = networkMonitor,
            localCoverProvider = { galleryId -> localLibraryIndex.getCoverPath(galleryId) }
        )
    }
    private val chapterPreloadManagerLazy = lazy {
        ChapterPreloadManager(
            imageLoader = imageLoader,
            networkMonitor = networkMonitor,
            offscreenLimitProvider = { settingsStore.current.offscreenLimit.coerceIn(1, ChapterPreloadManager.MAX_IOS_TIER1_AHEAD) },
            localPagePathProvider = { galleryId, pageOneBased -> localLibraryIndex.getPagePath(galleryId, pageOneBased) }
        )
    }
    val chapterPreloadManager: ChapterPreloadManager by chapterPreloadManagerLazy
    val tagsRefreshScheduler: TagsRefreshScheduler by lazy {
        TagsRefreshScheduler(
            httpProvider = httpProvider,
            database = database,
            settingsStore = settingsStore,
            tagSearchIndex = tagSearchIndex
        )
    }
    private val fontStoreLazy = lazy {
        FontStore(appSupportDir = appSupportDir)
    }
    val fontStore: FontStore by fontStoreLazy

    private val appUpdateManagerLazy = lazy {
        AppUpdateManager(
            settingsStore = settingsStore,
            httpClient = httpProvider.otaClient,
            cacheDir = cacheDir
        )
    }
    val appUpdateManager: AppUpdateManager by appUpdateManagerLazy

    private val previewLock = PlatformLock()
    private val gallerySummaryPreviews = LinkedHashMap<Int, GallerySummary>(128)
    private val activeReaderLock = PlatformLock()
    private var activeReaderGalleryId: Int = -1
    private var activeReaderPageOneBased: Int = -1
    private var activeReaderSessionTokenValue: Long = 0L

    fun rememberGalleryPreview(summary: GallerySummary) {
        if (summary.id <= 0) return
        previewLock.withLock {
            gallerySummaryPreviews.remove(summary.id)
            gallerySummaryPreviews[summary.id] = summary
            while (gallerySummaryPreviews.size > 256) {
                val oldest = gallerySummaryPreviews.keys.firstOrNull() ?: break
                gallerySummaryPreviews.remove(oldest)
            }
        }
    }

    fun getGalleryPreview(galleryId: Int): GallerySummary? {
        if (galleryId <= 0) return null
        return previewLock.withLock {
            val found = gallerySummaryPreviews.remove(galleryId) ?: return@withLock null
            gallerySummaryPreviews[galleryId] = found
            found
        }
    }

    fun claimReaderSession(): Long {
        return activeReaderLock.withLock {
            activeReaderSessionTokenValue += 1L
            activeReaderSessionTokenValue
        }
    }

    fun isCurrentReaderSession(token: Long): Boolean {
        if (token <= 0L) return false
        return activeReaderLock.withLock { activeReaderSessionTokenValue == token }
    }

    fun clearActiveReaderPageIfSession(token: Long) {
        if (token <= 0L) return
        activeReaderLock.withLock {
            if (activeReaderSessionTokenValue == token) {
                activeReaderGalleryId = -1
                activeReaderPageOneBased = -1
            }
        }
    }

    fun registerActiveReaderPage(galleryId: Int, pageOneBased: Int) {
        activeReaderLock.withLock {
            activeReaderGalleryId = galleryId
            activeReaderPageOneBased = pageOneBased
        }
    }

    fun clearActiveReaderPage() {
        activeReaderLock.withLock {
            activeReaderGalleryId = -1
            activeReaderPageOneBased = -1
        }
    }

    fun persistResumePageAsync(galleryId: Int, pageOneBased: Int) {
        if (galleryId <= 0 || pageOneBased <= 0 || _incognitoActive.value) return
        updateResumePageInMemory(galleryId, pageOneBased)
        appScope.launch {
            runSuspendCatching { database.setResumePage(galleryId, pageOneBased) }
        }
    }

    suspend fun resolveLastReadReaderTarget(): Triple<Int, Int, String?>? {
        val fs = PlatformFs.fileSystem
        val snap = settingsStore.current
        if (snap.lastReadGalleryId > 0) {
            val id = snap.lastReadGalleryId
            val page = (_resumePagesById.value[id] ?: runSuspendCatching { database.getResumePage(id) }.getOrDefault(1))
                .coerceAtLeast(1)
            val lp = snap.lastReadLocalPath.takeIf { it.isNotBlank() && runCatching { fs.exists(it.toPath()) }.getOrDefault(false) }
                ?: localLibraryIndex.getRecord(id)?.directory?.toString()
            return Triple(id, page, lp)
        }
        if (snap.lastReadLocalPath.isNotBlank() && runCatching { fs.exists(snap.lastReadLocalPath.toPath()) }.getOrDefault(false)) {
            val lp = snap.lastReadLocalPath
            val page = archiveResumeStore.getResumePage(lp).coerceAtLeast(1)
            return Triple(0, page, lp)
        }
        val recentHistId = runSuspendCatching { database.getMostRecentHistoryGalleryId() }.getOrDefault(-1)
        if (recentHistId > 0) {
            val page = (_resumePagesById.value[recentHistId] ?: runSuspendCatching { database.getResumePage(recentHistId) }.getOrDefault(1))
                .coerceAtLeast(1)
            val lp = localLibraryIndex.getRecord(recentHistId)?.directory?.toString()
            return Triple(recentHistId, page, lp)
        }
        val firstResumedOffline = localLibraryIndex.items.value.firstOrNull { item ->
            val p = if (item.id > 0) _resumePagesById.value[item.id] ?: 0 else archiveResumeStore.getResumePage(item.folderPath)
            p > 1
        }
        if (firstResumedOffline != null) {
            val p = if (firstResumedOffline.id > 0) {
                (_resumePagesById.value[firstResumedOffline.id] ?: 1).coerceAtLeast(1)
            } else {
                archiveResumeStore.getResumePage(firstResumedOffline.folderPath).coerceAtLeast(1)
            }
            return Triple(firstResumedOffline.id.coerceAtLeast(0), p, firstResumedOffline.folderPath)
        }
        return null
    }

    private var backgroundFlushJob: kotlinx.coroutines.Job? = null

    fun onMemoryWarning() {
        if (builtImageLoaderLazy.isInitialized()) {
            runCatching { builtImageLoaderLazy.value.imageLoader.memoryCache?.clear() }
        }
        runCatching { WebtoonTileDecoder.clearPool() }
        apiCache.clearMemoryOnly()
        galleryDetailCache.clear()
        if (artistCatalogRepositoryLazy.isInitialized()) artistCatalogRepository.clearMemory()
        if (otherVersionsRepositoryLazy.isInitialized()) otherVersionsRepository.clearMemory()
        if (relatedBlendedRepositoryLazy.isInitialized()) relatedBlendedRepository.clearMemory()
        if (readerCropRepositoryLazy.isInitialized()) readerCropRepository.clearCache()
        ArchiveDocumentEngine.closeAllSessions()
        previewLock.withLock { gallerySummaryPreviews.clear() }
        database.shrinkMemory()
    }

    fun onEnterBackground() {
        cloudflareBridge.setAppForegrounded(false)
        lifecycleLock.withLock {
            if (lastBackgroundAtElapsedMs == 0L) {
                lastBackgroundAtElapsedMs = PlatformTime.elapsedRealtimeMillis()
            }
        }
        ArchiveDocumentEngine.closeAllSessions()
        runCatching { WebtoonTileDecoder.clearPool() }
    }

    fun onProtectedDataWillBecomeUnavailable() {
        lifecycleLock.withLock {
            screenTurnedOffWhileBackgrounded = true
            if (lastBackgroundAtElapsedMs == 0L) {
                lastBackgroundAtElapsedMs = PlatformTime.elapsedRealtimeMillis()
            }
        }
        cancelBackgroundFlush()
        ArchiveDocumentEngine.closeAllSessions()
        runCatching { WebtoonTileDecoder.clearPool() }
    }

    fun onBecomeActive() {
        cloudflareBridge.setAppForegrounded(true)
        dpiBypassManager.ensureRelayHealthyOnForegroundResume()
        sweepExpiredCachesAsync(force = false)
        val (bgAt, screenOff) = lifecycleLock.withLock {
            val pair = lastBackgroundAtElapsedMs to screenTurnedOffWhileBackgrounded
            lastBackgroundAtElapsedMs = 0L
            screenTurnedOffWhileBackgrounded = false
            pair
        }
        if (bgAt > 0L || screenOff) {
            val snap = settingsStore.current
            val nowElapsed = PlatformTime.elapsedRealtimeMillis()
            if (PinLockGracePolicy.shouldLockOnResume(
                    pinLockEnabled = snap.hasCredentialsLock,
                    gracePeriod = snap.pinLockGracePeriod,
                    backgroundedAtEpochMs = bgAt,
                    nowEpochMs = nowElapsed,
                    screenLockedDuringBackground = screenOff
                )
            ) {
                _isSessionLocked.value = true
            }
        }
    }

    fun cancelBackgroundFlush() {
        val job = lifecycleLock.withLock {
            val prev = backgroundFlushJob
            backgroundFlushJob = null
            prev
        }
        job?.cancel()
    }

    fun flushResumePageBeforeBackground(onComplete: () -> Unit) {
        val (gid, page) = activeReaderLock.withLock { activeReaderGalleryId to activeReaderPageOneBased }
        val prevJob = lifecycleLock.withLock {
            val old = backgroundFlushJob
            backgroundFlushJob = null
            old
        }
        prevJob?.cancel()
        val job = appScope.launch(Dispatchers.IO) {
            try {
                if (gid > 0 && page > 0) {
                    runSuspendCatching { database.setResumePage(gid, page) }
                }
                if (builtImageLoaderLazy.isInitialized()) {
                    runSuspendCatching { builtImageLoaderLazy.value.managedDiskCache.ttlIndex.flushNow() }
                }
                runSuspendCatching { database.awaitIdleWrites() }
            } finally {
                lifecycleLock.withLock {
                    if (backgroundFlushJob === this@launch) {
                        backgroundFlushJob = null
                    }
                }
                onComplete()
            }
        }
        lifecycleLock.withLock {
            backgroundFlushJob = job
        }
    }

    fun currentThemeBackgroundHex(): Long {
        return when (settingsStore.current.themeMode) {
            ThemeMode.LIGHT -> 0xFFF7F7FA
            ThemeMode.DARK -> 0xFF141418
            ThemeMode.AMOLED -> 0xFF000000
        }
    }

    init {
        loginManager = LoginManager(
            authStore = authStore,
            settingsStore = settingsStore,
            httpProvider = httpProvider,
            api = api,
            database = database,
            onOnlineBlacklistChanged = { notifyTagFiltersChangedSuspend() }
        )
        httpProvider.onSessionExpired = {
            loginManager.onSessionExpiredFromInterceptor()
            loginManager.refreshLocalFlags()
        }
        httpProvider.onSessionRefreshed = { session ->
            loginManager.onSessionRefreshedFromInterceptor(session)
        }
        if (runStartupTasks) {
            installMetaCrashHandler(appSupportDir = appSupportDir)
            PlatformNotifications.setDisguiseModeActive(settingsStore.current.isCalculatorDisguiseActive)
            observeSettingsSecurityState()
            observeNetworkAndBypass()
            runStartupChecks()
        }
    }

    private fun observeSettingsSecurityState() {
        appScope.launch {
            settingsStore.state.collect { snap ->
                PlatformNotifications.setDisguiseModeActive(snap.isCalculatorDisguiseActive)
                if (!snap.hasCredentialsLock && _isSessionLocked.value) {
                    _isSessionLocked.value = false
                }
            }
        }
    }

    private fun observeNetworkAndBypass() {
        appScope.launch {
            var lastOnlineTransport: TransportKind? = networkMonitor.transport.value.takeIf { it != TransportKind.OFFLINE }
            networkMonitor.transport.collect { kind ->
                if (kind != TransportKind.OFFLINE) {
                    if (lastOnlineTransport != null && lastOnlineTransport != kind) {
                        dpiBypassManager.onOnlineTransportSwitched(kind)
                    }
                    lastOnlineTransport = kind
                    favoriteSyncEngine.replayPendingAsync { notifyFavoritesChanged() }
                }
            }
        }
        appScope.launch {
            var lastVpnActive = networkMonitor.isVpnActive.value
            networkMonitor.isVpnActive.collect { vpnActive ->
                if (vpnActive != lastVpnActive) {
                    lastVpnActive = vpnActive
                    dpiBypassManager.onVpnStateChanged(vpnActive)
                }
            }
        }
    }

    internal fun closeForTest() {
        dpiBypassManager.shutdown()
        networkMonitor.stop()
        appScope.cancel()
        databaseHelper.close()
    }

    private fun runStartupChecks() {
        localLibraryIndex.hydrateSnapshotAsync()
        appScope.launch {
            dpiBypassManager.applyCurrentSettings()
            runCatching { storageTree.ensureDirectories() }
            val extBookmark = settingsStore.current.externalArchivesBookmarkBase64
            if (extBookmark.isNotBlank()) {
                runCatching {
                    val restored = PlatformExternalFolderAccess.restorePersistedBookmark(extBookmark)
                    if (restored != null) {
                        val updatedBookmark = restored.refreshedBookmarkBase64 ?: extBookmark
                        if (restored.path != settingsStore.current.externalArchivesPath ||
                            restored.refreshedBookmarkBase64 != null
                        ) {
                            settingsStore.setExternalArchivesFolder(restored.path, updatedBookmark)
                        }
                    }
                }
            }
            localLibraryIndex.markStorageReconciled()
            runCatching { notifications.ensureChannels() }
            val favCount = runSuspendCatching { database.getFavoriteCount() }.getOrDefault(0)
            val histCount = runSuspendCatching { database.getHistoryCount() }.getOrDefault(0)
            val (acc, av) = runSuspendCatching { database.getFilteredTagCounts() }.getOrDefault(0 to 0)
            if (OnboardingDefaults.shouldAutoSkipOnboarding(
                    hasExplicitOnboardingKey = settingsStore.hasExplicitOnboardingKey(),
                    hasLastVersion = settingsStore.hasLastVersion(),
                    favoriteCount = favCount,
                    historyCount = histCount,
                    filteredTagCount = acc + av
                )
            ) {
                settingsStore.setOnboardingCompleted(true)
            }
            val configuredHistoryCap = settingsStore.current.effectiveHistoryCap
            if (HistoryPruningPolicy.shouldAutoRaiseStoredCap(configuredHistoryCap, histCount)) {
                settingsStore.setMaxHistorySize(histCount.coerceAtMost(HistoryPruningPolicy.MAX_SLIDER_CAP))
            }
            if (settingsStore.current.lastVersion != AppBuildInfo.VERSION_NAME) {
                runCatching {
                    val fs = PlatformFs.fileSystem
                    if (fs.exists(storageTree.updateFolder)) {
                        fs.deleteRecursively(storageTree.updateFolder)
                    }
                    fs.createDirectories(storageTree.updateFolder)
                }
                settingsStore.setLastVersion(AppBuildInfo.VERSION_NAME)
            }
            runSuspendCatching { refreshResumePagesCache() }
            runSuspendCatching { database.clearOrphanedGalleriesAsync() }
            localLibraryIndex.warmUpAsync()
            downloadRepository.restorePendingFromDatabase()
            appUpdateManager.cleanupStalePackages()
            cacheHygieneManager.scheduleStartupHygiene()
            runSuspendCatching { backupManager.runAutoBackupIfDue() }
            appScope.launch { runSuspendCatching { tagSearchIndex.ensureLoaded() } }
            tagsRefreshScheduler.schedule(force = false)
            loginManager.ensureIdentityLoaded(force = false)
            favoriteSyncEngine.replayPendingAsync { notifyFavoritesChanged() }
        }
    }

    companion object {
        private const val AUTO_HYGIENE_THROTTLE_MS: Long = 15L * 60_000L
        private val initLock = PlatformLock()

        @Volatile
        private var instance: MetaContainer? = null

        fun getOrNull(): MetaContainer? = instance

        fun get(): MetaContainer {
            return instance ?: initLock.withLock {
                instance ?: MetaContainer().also { instance = it }
            }
        }
    }
}
