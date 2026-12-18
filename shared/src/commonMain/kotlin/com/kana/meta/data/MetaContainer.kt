package com.kana.meta.data

import coil3.ImageLoader
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.ReadingStatus
import com.kana.meta.core.model.ThemeMode
import com.kana.meta.core.policy.HistoryPruningPolicy
import com.kana.meta.core.policy.NhentaiRateLimiter
import com.kana.meta.core.policy.OnboardingDefaults
import com.kana.meta.data.archive.ArchiveDocumentEngine
import com.kana.meta.data.archive.ArchiveResumeStore
import com.kana.meta.data.auth.DefaultPoWSolver
import com.kana.meta.data.auth.PascalPoWSolver
import com.kana.meta.data.auth.PoWSolver
import com.kana.meta.data.cache.ChapterPreloadManager
import com.kana.meta.data.cache.FeedThumbnailPrefetcher
import com.kana.meta.data.cache.GalleryDetailCache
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
import com.kana.meta.data.prefs.MetaAuthStore
import com.kana.meta.data.prefs.RandomHistoryStore
import com.kana.meta.data.prefs.ReaderOverridesStore
import com.kana.meta.data.prefs.SearchHistoryStore
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.data.reader.ReaderCropRepository
import com.kana.meta.data.storage.BackupManager
import com.kana.meta.data.storage.CacheHygieneManager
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
import com.kana.meta.platform.MetaImageLoaderFactory
import com.kana.meta.platform.PlatformExternalFolderAccess
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.PlatformPaths
import com.kana.meta.platform.PlatformUserAgent
import com.kana.meta.ui.screens.reader.WebtoonTileDecoder
import com.kana.meta.platform.TransportKind
import com.kana.meta.platform.withLock
import com.kana.meta.ui.components.StatusFeedbackController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okio.Path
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
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val searchHistoryStore: SearchHistoryStore = SearchHistoryStore()
    val randomHistoryStore: RandomHistoryStore = RandomHistoryStore()
    val storageTree: StorageTree = StorageTree(settingsStore)

    private val _tagFilterRevision = MutableStateFlow(0L)
    val tagFilterRevision: StateFlow<Long> = _tagFilterRevision.asStateFlow()

    private val _favoritesRevision = MutableStateFlow(0L)
    val favoritesRevision: StateFlow<Long> = _favoritesRevision.asStateFlow()

    private val _statusRevision = MutableStateFlow(0L)
    val statusRevision: StateFlow<Long> = _statusRevision.asStateFlow()

    private val _incomingDeepLink = MutableStateFlow<String?>(null)
    val incomingDeepLink: StateFlow<String?> = _incomingDeepLink.asStateFlow()

    fun notifyTagFiltersChanged() {
        apiCache.invalidateAllFeeds()
        apiCache.invalidateAllRelated()
        _tagFilterRevision.update { it + 1L }
    }

    fun notifyFavoritesChanged() {
        _favoritesRevision.update { it + 1L }
    }

    fun notifyStatusChanged() {
        _statusRevision.update { it + 1L }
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
                        ?: runCatching {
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
                dpiBypassManager.closeActiveTunnels()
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

    val imageLoader: ImageLoader by lazy {
        MetaImageLoaderFactory.build(
            imageHttpClientProvider = { httpProvider.currentImageClient() },
            cacheRoot = cacheDir
        )
    }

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
                runCatching { database.getAllPendingDownloads().mapTo(HashSet()) { it.first.id } }.getOrDefault(emptySet())
            },
            liveArchiveCoverPathsProvider = {
                val live = HashSet<String>(64)
                for (item in localLibraryIndex.items.value) {
                    if (item.containerFormat.isArchiveFile && item.coverFilePath.isNotBlank()) {
                        live.add(item.coverFilePath)
                    }
                }
                live
            }
        )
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
        appSupportDir = appSupportDir
    )
    val downloadRepository: DownloadRepository by lazy {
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
    val favoriteSyncEngine: FavoriteSyncEngine by lazy {
        FavoriteSyncEngine(
            database = database,
            api = api,
            settingsStore = settingsStore,
            onFavoritesMutated = { notifyFavoritesChanged() }
        )
    }
    val randomGalleryPool: RandomGalleryPool by lazy { RandomGalleryPool(api) }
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
    val chapterPreloadManager: ChapterPreloadManager by lazy {
        ChapterPreloadManager(
            imageLoader = imageLoader,
            networkMonitor = networkMonitor,
            offscreenLimitProvider = { settingsStore.current.offscreenLimit.coerceIn(1, ChapterPreloadManager.MAX_IOS_TIER1_AHEAD) },
            localPagePathProvider = { galleryId, pageOneBased -> localLibraryIndex.getPagePath(galleryId, pageOneBased) }
        )
    }
    val tagsRefreshScheduler: TagsRefreshScheduler by lazy {
        TagsRefreshScheduler(
            httpProvider = httpProvider,
            database = database,
            settingsStore = settingsStore,
            tagSearchIndex = tagSearchIndex
        )
    }
    val appUpdateManager: AppUpdateManager by lazy {
        AppUpdateManager(
            settingsStore = settingsStore,
            httpClient = httpProvider.otaClient,
            cacheDir = cacheDir
        )
    }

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
        if (galleryId <= 0 || pageOneBased <= 0) return
        appScope.launch {
            runCatching { database.setResumePage(galleryId, pageOneBased) }
        }
    }

    fun onMemoryWarning() {
        runCatching { imageLoader.memoryCache?.clear() }
        runCatching { WebtoonTileDecoder.clearPool() }
        apiCache.clearMemoryOnly()
        galleryDetailCache.clear()
        if (artistCatalogRepositoryLazy.isInitialized()) artistCatalogRepository.clearMemory()
        if (otherVersionsRepositoryLazy.isInitialized()) otherVersionsRepository.clearMemory()
        if (relatedBlendedRepositoryLazy.isInitialized()) relatedBlendedRepository.clearMemory()
        if (readerCropRepositoryLazy.isInitialized()) readerCropRepository.clearCache()
        ArchiveDocumentEngine.closeAllSessions()
        previewLock.withLock { gallerySummaryPreviews.clear() }
    }

    fun onEnterBackground() {
        val (gid, page) = activeReaderLock.withLock { activeReaderGalleryId to activeReaderPageOneBased }
        if (gid > 0 && page > 0) {
            persistResumePageAsync(gid, page)
        }
    }

    fun flushResumePageBeforeBackground(onComplete: () -> Unit) {
        val (gid, page) = activeReaderLock.withLock { activeReaderGalleryId to activeReaderPageOneBased }
        if (gid <= 0 || page <= 0) {
            onComplete()
            return
        }
        appScope.launch {
            try {
                runCatching { database.setResumePage(gid, page) }
            } finally {
                onComplete()
            }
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
        loginManager = LoginManager(authStore, settingsStore, httpProvider, api, database)
        httpProvider.onSessionExpired = {
            loginManager.onSessionExpiredFromInterceptor()
        }
        httpProvider.onSessionRefreshed = { session ->
            loginManager.onSessionRefreshedFromInterceptor(session)
        }
        if (runStartupTasks) {
            observeNetworkAndBypass()
            runStartupChecks()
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
            val favCount = runCatching { database.getFavoriteCount() }.getOrDefault(0)
            val histCount = runCatching { database.getHistoryCount() }.getOrDefault(0)
            val (acc, av) = runCatching { database.getFilteredTagCounts() }.getOrDefault(0 to 0)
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
            runCatching { database.clearOrphanedGalleriesAsync() }
            localLibraryIndex.warmUpAsync()
            downloadRepository.restorePendingFromDatabase()
            appUpdateManager.cleanupStalePackages()
            cacheHygieneManager.scheduleStartupHygiene()
            runCatching { backupManager.runAutoBackupIfDue() }
            appScope.launch { runCatching { tagSearchIndex.ensureLoaded() } }
            tagsRefreshScheduler.schedule(force = false)
            loginManager.ensureIdentityLoaded(force = false)
        }
    }

    companion object {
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
