package com.kana.meta.data

import com.kana.meta.core.util.runSuspendCatching

import android.content.ComponentCallbacks2
import android.content.Context
import android.os.SystemClock
import com.kana.meta.BuildConfig
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.SortType
import com.kana.meta.core.policy.HistoryPruningPolicy
import com.kana.meta.core.policy.NhentaiRateLimitInterceptor
import com.kana.meta.core.policy.OnboardingDefaults
import com.kana.meta.core.util.MetaLog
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
import com.kana.meta.data.network.TransportKind
import com.kana.meta.data.prefs.FontStore
import com.kana.meta.data.prefs.GalleryNotesAndBookmarksStore
import com.kana.meta.data.prefs.MetaAuthStore
import com.kana.meta.data.prefs.RandomHistoryStore
import com.kana.meta.data.prefs.ReaderOverridesStore
import com.kana.meta.data.prefs.ReadingAnalyticsStore
import com.kana.meta.data.prefs.SearchHistoryStore
import com.kana.meta.data.prefs.PinLockGracePeriod
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.data.reader.ReaderCropRepository
import com.kana.meta.data.root.RootManager
import com.kana.meta.data.root.RootOpResult
import com.kana.meta.data.storage.BackupDiffPreview
import com.kana.meta.data.storage.BackupManager
import com.kana.meta.data.storage.CacheHygieneManager
import com.kana.meta.data.storage.HygieneSweepReport
import com.kana.meta.data.storage.LocalLibraryIndex
import com.kana.meta.data.storage.LocalLibraryScanner
import com.kana.meta.data.storage.LocalLibrarySnapshotStore
import com.kana.meta.data.storage.MetaCacheHygieneWorker
import com.kana.meta.data.storage.PageImageSaver
import com.kana.meta.data.storage.StorageTree
import com.kana.meta.data.sync.ArtistCatalogRepository
import com.kana.meta.data.sync.FavoriteSyncEngine
import com.kana.meta.data.sync.LoginManager
import com.kana.meta.data.sync.OtherVersionsRepository
import com.kana.meta.data.sync.RelatedBlendedRepository
import com.kana.meta.data.sync.MetaScrapeTagsWorker
import com.kana.meta.data.sync.RandomGalleryPool
import com.kana.meta.data.tags.PascalGallerySearchIndex
import com.kana.meta.data.tags.PascalTagSearchIndex
import com.kana.meta.data.update.AppUpdateManager
import com.kana.meta.data.update.OtaPhase
import com.kana.meta.ui.components.StatusFeedbackController
import com.kana.meta.ui.screens.reader.WebtoonTileDecoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

class MetaContainer private constructor(val appContext: Context) {
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val settingsStore: SettingsStore = SettingsStore(appContext)
    val fontStore: FontStore = FontStore(appContext)
    val authStore: MetaAuthStore by lazy { MetaAuthStore(appContext) }
    val searchHistoryStore: SearchHistoryStore by lazy { SearchHistoryStore(appContext) }
    val randomHistoryStore: RandomHistoryStore = RandomHistoryStore(appContext, asyncScope = appScope)
    val readerOverridesStore: ReaderOverridesStore by lazy {
        ReaderOverridesStore(File(appContext.filesDir, ReaderOverridesStore.FILE_NAME), scope = appScope)
    }
    val archiveResumeStore: ArchiveResumeStore by lazy {
        ArchiveResumeStore(File(appContext.filesDir, ArchiveResumeStore.FILE_NAME), scope = appScope)
    }
    val galleryNotesStore: GalleryNotesAndBookmarksStore by lazy {
        GalleryNotesAndBookmarksStore(appContext, scope = appScope)
    }
    val readingAnalyticsStore: ReadingAnalyticsStore by lazy {
        ReadingAnalyticsStore(appContext, scope = appScope)
    }
    val storageTree: StorageTree = StorageTree(appContext, settingsStore)

    private val _incognitoActive = MutableStateFlow(false)
    val incognitoActive: StateFlow<Boolean> = _incognitoActive.asStateFlow()

    data class ChainedSearchBreadcrumb(
        val query: String,
        val sort: SortType,
        val displayTitle: String
    )

    private val chainedSearchLock = Any()
    private val chainedSearchDeque = ArrayDeque<ChainedSearchBreadcrumb>()
    private val _previousChainedSearch = MutableStateFlow<ChainedSearchBreadcrumb?>(null)
    val previousChainedSearch: StateFlow<ChainedSearchBreadcrumb?> = _previousChainedSearch.asStateFlow()

    fun pushChainedSearch(query: String, sort: SortType, displayTitle: String = query) {
        val clean = query.trim()
        if (clean.isEmpty()) return
        synchronized(chainedSearchLock) {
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
        synchronized(chainedSearchLock) {
            while (chainedSearchDeque.isNotEmpty()) {
                val popped = chainedSearchDeque.removeLast()
                _previousChainedSearch.value = chainedSearchDeque.lastOrNull()
                if (currentQueryToSkip == null || !popped.query.equals(currentQueryToSkip.trim(), ignoreCase = true)) {
                    return popped
                }
            }
            _previousChainedSearch.value = null
            return null
        }
    }

    fun clearChainedSearches() {
        synchronized(chainedSearchLock) {
            chainedSearchDeque.clear()
            _previousChainedSearch.value = null
        }
    }

    fun setIncognitoActive(active: Boolean) {
        _incognitoActive.value = active
    }

    fun toggleIncognitoSession(): Boolean {
        val next = !_incognitoActive.value
        _incognitoActive.value = next
        return next
    }

    private val _tagFilterRevision = MutableStateFlow(0L)
    val tagFilterRevision: StateFlow<Long> = _tagFilterRevision.asStateFlow()

    private val _memoryTrimEpoch = MutableStateFlow(0)
    val memoryTrimEpoch: StateFlow<Int> = _memoryTrimEpoch.asStateFlow()

    private val _resumePagesById = MutableStateFlow<Map<Int, Int>>(emptyMap())
    val resumePagesById: StateFlow<Map<Int, Int>> = _resumePagesById.asStateFlow()

    val activeReaderSessionToken: AtomicLong = AtomicLong(0L)
    private val activeReaderSessionCount: AtomicInteger = AtomicInteger(0)

    private val _cacheHygieneRevision = MutableStateFlow(0L)
    val cacheHygieneRevision: StateFlow<Long> = _cacheHygieneRevision.asStateFlow()
    private val lastAutoHygieneSweepMs = AtomicLong(0L)

    fun claimReaderSessionToken(): Long = activeReaderSessionToken.incrementAndGet()

    fun onReaderSessionEntered() {
        activeReaderSessionCount.incrementAndGet()
        rootManager.beginProtectedSession()
    }

    fun onReaderSessionExited() {
        activeReaderSessionCount.updateAndGet { cur -> if (cur > 0) cur - 1 else 0 }
        rootManager.endProtectedSession()
    }

    fun isReaderOrPreloadActive(): Boolean {
        return activeReaderSessionCount.get() > 0 ||
            (chapterPreloadManagerLazy.isInitialized() &&
                chapterPreloadManagerLazy.value.hasActivePreloadOrReaderSession())
    }

    private fun isOtaUpdatesProtected(): Boolean {
        if (!appUpdateManagerLazy.isInitialized()) return false
        val phase = appUpdateManagerLazy.value.state.value.phase
        return phase == OtaPhase.DOWNLOADING ||
            phase == OtaPhase.PAUSED ||
            phase == OtaPhase.READY_TO_INSTALL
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
                if (onCompleted != null) {
                    withContext(Dispatchers.Main) {
                        onCompleted(nextFavorite)
                    }
                }
                val report = favoriteSyncEngine.syncOrQueueSingleFavorite(galleryId, nextFavorite)
                statusFeedback.show(report.userMessage)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                galleryDetailCache.updateBadges(galleryId = galleryId, isFavorite = !nextFavorite)
                statusFeedback.show("Cannot reach nhentai to save favorite right now")
            }
        }
    }

    fun setGalleryStatusFromOverlay(
        galleryId: Int,
        status: com.kana.meta.core.model.ReadingStatus?,
        onCompleted: ((com.kana.meta.core.model.ReadingStatus?) -> Unit)? = null
    ) {
        if (galleryId <= 0) return
        val effective = status?.takeUnless { it.name == com.kana.meta.core.model.ReadingStatus.DEFAULT_NONE }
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
                        database.setGalleryStatusById(galleryId, effective)
                    }
                } else {
                    database.setGalleryStatusById(galleryId, null)
                }
                galleryDetailCache.updateBadges(
                    galleryId = galleryId,
                    readingStatus = effective,
                    updateStatus = true
                )
                statusFeedback.show(
                    if (effective == null) "Removed from status" else "Status set to ${effective.name}"
                )
                if (onCompleted != null) {
                    withContext(Dispatchers.Main) {
                        onCompleted(effective)
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                statusFeedback.show("Could not update reading status")
            }
        }
    }

    fun refreshResumeMapAsync() {
        appScope.launch {
            val loaded = runSuspendCatching { database.getAllResumePages() }.getOrDefault(emptyMap())
            _resumePagesById.value = loaded
        }
    }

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
        appScope.launch(NonCancellable + Dispatchers.IO) {
            runSuspendCatching { apiCache.invalidateAllFeeds() }
            runSuspendCatching { apiCache.invalidateAllRelated() }
            _tagFilterRevision.update { it + 1L }
        }
    }

    suspend fun notifyTagFiltersChangedSuspend() {
        clearTagSensitiveMemoryCaches()
        withContext(NonCancellable + Dispatchers.IO) {
            runSuspendCatching { apiCache.invalidateAllFeeds() }
            runSuspendCatching { apiCache.invalidateAllRelated() }
            _tagFilterRevision.update { it + 1L }
        }
    }

    val databaseHelper: EntriesDatabaseHelper = EntriesDatabaseHelper(appContext)
    val database: MetaDatabase = MetaDatabase(databaseHelper)
    val tagSearchIndex: PascalTagSearchIndex = PascalTagSearchIndex(
        loadCorpus = { database.loadAllTagsCompact() },
        hydrateTagsByIds = { ids -> database.getTagsByIds(ids) }
    )
    val gallerySearchIndex: PascalGallerySearchIndex = PascalGallerySearchIndex(
        ensureTagIndexLoaded = { tagSearchIndex.ensureLoaded() },
        globalCountLookup = { type, name -> tagSearchIndex.lookupGlobalCount(type, name) }
    )
    val networkMonitor: NetworkMonitor = NetworkMonitor(appContext, settingsStore)
    val cloudflareBridge: CloudflareChallengeBridge = CloudflareChallengeBridge()
    val statusFeedback: StatusFeedbackController = StatusFeedbackController()
    val powSolver: PoWSolver = PascalPoWSolver(fallback = DefaultPoWSolver())
    val notifications: MetaNotificationHelper = MetaNotificationHelper(
        appContext = appContext,
        maxActiveProvider = { settingsStore.current.maxNotifications },
        disguiseActiveProvider = { settingsStore.current.isCalculatorDisguiseActive }
    )

    private val lockSessionGuard = Any()
    private val _isSessionLocked = MutableStateFlow(settingsStore.current.hasCredentialsLock)
    val isSessionLocked: StateFlow<Boolean> = _isSessionLocked.asStateFlow()
    private var backgroundedAtElapsedMs: Long = -1L
    private var screenOffObserved: Boolean = false

    fun markPinUnlocked() {
        synchronized(lockSessionGuard) {
            backgroundedAtElapsedMs = -1L
            screenOffObserved = false
            _isSessionLocked.value = false
        }
    }

    fun onAppPaused() {
        rootManager.onAppBackgrounded()
    }

    fun onAppBackgrounded() {
        rootManager.onAppBackgrounded()
        synchronized(lockSessionGuard) {
            if (!settingsStore.current.hasCredentialsLock) {
                backgroundedAtElapsedMs = -1L
                screenOffObserved = false
                _isSessionLocked.value = false
            } else {
                backgroundedAtElapsedMs = SystemClock.elapsedRealtime()
                if (settingsStore.current.pinLockGracePeriod == PinLockGracePeriod.IMMEDIATELY) {
                    _isSessionLocked.value = true
                }
            }
        }
        appScope.launch(Dispatchers.IO) {
            if (httpProviderLazy.isInitialized() && httpProviderLazy.value.isManagedCoilDiskCacheInitialized()) {
                runSuspendCatching { httpProviderLazy.value.managedCoilDiskCache.ttlIndex.flushNow() }
            }
            sweepExpiredCachesAsync(force = false)
        }
    }

    fun onScreenTurnedOff() {
        synchronized(lockSessionGuard) {
            if (settingsStore.current.hasCredentialsLock) {
                screenOffObserved = true
                _isSessionLocked.value = true
            }
        }
    }

    fun evaluateLockOnForeground() {
        synchronized(lockSessionGuard) {
            val snap = settingsStore.current
            if (!snap.hasCredentialsLock) {
                backgroundedAtElapsedMs = -1L
                screenOffObserved = false
                _isSessionLocked.value = false
                return
            }
            if (_isSessionLocked.value || screenOffObserved) {
                _isSessionLocked.value = true
                return
            }
            val bgAt = backgroundedAtElapsedMs
            backgroundedAtElapsedMs = -1L
            if (bgAt <= 0L) return
            val elapsedMs = (SystemClock.elapsedRealtime() - bgAt).coerceAtLeast(0L)
            val grace = snap.pinLockGracePeriod
            val shouldLock = when (grace) {
                PinLockGracePeriod.IMMEDIATELY -> true
                PinLockGracePeriod.ON_SCREEN_OFF -> false
                PinLockGracePeriod.SECONDS_30,
                PinLockGracePeriod.MINUTE_1,
                PinLockGracePeriod.MINUTES_5 -> elapsedMs >= grace.durationMs
            }
            if (shouldLock) {
                _isSessionLocked.value = true
            }
        }
    }

    private val loginManagerLazy = lazy {
        LoginManager(
            authStore = authStore,
            settingsStore = settingsStore,
            httpProvider = httpProvider,
            api = api,
            database = database,
            onOnlineBlacklistChanged = { notifyTagFiltersChangedSuspend() }
        )
    }
    val loginManager: LoginManager by loginManagerLazy

    private val rateLimitInterceptorRef = AtomicReference<NhentaiRateLimitInterceptor?>(null)
    val rateLimitInterceptor: NhentaiRateLimitInterceptor = NhentaiRateLimitInterceptor(
        onRateLimited429 = { _, _, _ ->
            val hasCf = if (httpProviderLazy.isInitialized()) {
                httpProviderLazy.value.hasCfClearanceCookie()
            } else {
                false
            }
            val customProxyActive = dpiBypassManager.isCustomProxyEffectivelyActive()
            val flipped = dpiBypassManager.dohDns.flipPreferredIpFamilyOn429(
                hasCfClearance = hasCf,
                hasGlobalIpv6 = networkMonitor.hasGlobalUnicastIpv6(),
                customProxyActive = customProxyActive
            )
            if (flipped) {
                rateLimitInterceptorRef.get()?.clearCooldownsForHostSwitch()
                if (httpProviderLazy.isInitialized()) {
                    httpProviderLazy.value.evictApiConnectionsOnly()
                }
                MetaLog.i("Dual-stack 429 failover flipped preferred IP family (preferIpv6=${dpiBypassManager.dohDns.isPreferringIpv6})")
            }
        }
    ).also { rateLimitInterceptorRef.set(it) }

    private val httpProviderLazy = lazy {
        HttpClientProvider(
            appContext = appContext,
            authStore = authStore,
            challengeBridge = cloudflareBridge,
            customDns = dpiBypassManager.dohDns,
            customProxySelector = dpiBypassManager.okHttpProxySelector,
            rateLimitInterceptor = rateLimitInterceptor,
            onProtectedTransportSuccess = { host ->
                dpiBypassManager.onProtectedTransportSuccess(host)
            },
            onProtectedTransportFailure = { host, error, ua, canceled ->
                dpiBypassManager.onProtectedTransportFailure(host, error, ua, canceled)
            },
            onSessionRejected = {
                if (loginManagerLazy.isInitialized()) {
                    loginManager.onSessionExpiredFromInterceptor()
                    loginManager.refreshLocalFlags()
                }
            },
            onSessionRefreshed = { session ->
                if (loginManagerLazy.isInitialized()) {
                    loginManager.onSessionRefreshedFromInterceptor(session)
                }
            },
            onApiKeyInvalidated = {
                if (loginManagerLazy.isInitialized()) {
                    loginManagerLazy.value.refreshLocalFlags()
                }
            },
            maxImageCacheBytesProvider = { settingsStore.current.maxImageCacheSize.maxBytes },
            cacheIoScope = appScope
        )
    }
    val rootManager: RootManager = RootManager(
        appContext = appContext,
        allowedRootsProvider = { storageTree.resolveDownloadDirs().map { it.absolutePath } }
    )
    val dpiBypassManager: MetaDpiBypassManager = MetaDpiBypassManager(
        settingsStore = settingsStore,
        isOnlineSupplier = { networkMonitor.isOnline },
        isVpnActiveSupplier = { networkMonitor.isVpnActive.value },
        hasGlobalIpv6Supplier = { networkMonitor.hasGlobalUnicastIpv6() },
        initialIsCellular = networkMonitor.transport.value == TransportKind.CELLULAR,
        onRoutingChanged = {
            if (httpProviderLazy.isInitialized()) {
                httpProviderLazy.value.evictAllConnections()
            }
        },
        onAutoSwitchedStrategy = { mode ->
            statusFeedback.show("Connection recovered · Switched bypass to ${mode.displayLabel}", 2800L)
        },
        networkFingerprintSupplier = { networkMonitor.networkFingerprint() },
        onRuntimeAutoEnabled = { message ->
            statusFeedback.show(message, 3200L)
        },
        rootManager = rootManager
    )
    val httpProvider: HttpClientProvider by httpProviderLazy

    fun maybeAutoEnableIspBypassOnError(error: Throwable) {
        val ua = if (httpProviderLazy.isInitialized()) {
            httpProviderLazy.value.userAgent
        } else {
            DEFAULT_PROBE_USER_AGENT
        }
        dpiBypassManager.maybeAutoEnableOnRuntimeBlock(error, ua)
    }

    fun enableIspBypassAndRetry(onReady: () -> Unit) {
        settingsStore.setIspBypassUserExplicitOptOut(false)
        settingsStore.setIspBypassEnabled(true)
        statusFeedback.show("ISP Bypass enabled (Auto)")
        dpiBypassManager.applyCurrentSettingsAsync(onApplied = onReady)
    }

    val api: NhentaiApi by lazy {
        NhentaiApi(
            client = httpProvider.apiClient,
            tagResolver = { ids -> database.getTagsByIds(ids) },
            authClient = httpProvider.authRefreshClient,
            exactTagIdLookup = { type, name -> tagSearchIndex.resolveExactTagId(type, name) },
            speculativeHeadroomCheck = { bucket ->
                rateLimitInterceptor.hasSpeculativeHeadroom(
                    bucket = bucket,
                    isAuthenticated = authStore.getAuthorizationHeader() != null
                )
            }
        )
    }
    val localScanner: LocalLibraryScanner = LocalLibraryScanner(
        storageTree = storageTree,
        coverRootDirProvider = { appContext.filesDir },
        rootManager = rootManager
    )
    val localSnapshotStore: LocalLibrarySnapshotStore = LocalLibrarySnapshotStore(appContext)
    val localLibraryIndex: LocalLibraryIndex by lazy {
        LocalLibraryIndex(
            storageTree = storageTree,
            scanner = localScanner,
            settingsStore = settingsStore,
            snapshotStore = localSnapshotStore,
            archiveCoverRootDirProvider = { appContext.filesDir },
            onItemsChanged = { items -> gallerySearchIndex.indexLocalGalleries(items) }
        )
    }
    val pageImageSaver: PageImageSaver by lazy {
        PageImageSaver(
            appContext = appContext,
            settingsStore = settingsStore,
            storageTree = storageTree,
            imageLoader = httpProvider.imageLoader,
            imageHttpClient = httpProvider.imageClient
        )
    }
    val backupManager: BackupManager by lazy {
        BackupManager(
            appContext = appContext,
            database = database,
            settingsStore = settingsStore,
            searchHistoryStore = searchHistoryStore,
            storageTree = storageTree,
            onEnsureDefaultStatuses = { db -> databaseHelper.seedDefaultStatuses(db) },
            onAfterRestoreExtensions = { savePathChanged -> reloadAllExtensionStoresFromDisk(savePathChanged) },
            onBeforeWriteExtensions = {
                runCatching { galleryNotesStore.withWriteLock {} }
                runCatching { readingAnalyticsStore.withWriteLock {} }
                runCatching { randomHistoryStore.withWriteLock {} }
            }
        )
    }

    fun reloadAllExtensionStoresFromDisk(savePathChanged: Boolean = false) {
        runCatching { searchHistoryStore.refreshScrapedTagsPrefs() }
        runCatching { galleryNotesStore.reloadFromDisk() }
        runCatching { readingAnalyticsStore.reloadFromDisk() }
        runCatching { archiveResumeStore.reloadFromDisk() }
        runCatching { randomHistoryStore.reloadFromDisk() }
        runCatching { readerOverridesStore.reloadFromDisk() }
        galleryDetailCache.clear()
        tagSearchIndex.invalidate()
        refreshResumeMapAsync()
        notifyTagFiltersChanged()
        downloadRepository.restorePendingFromDatabase()
        if (savePathChanged) {
            localLibraryIndex.onSavePathChanged()
        }
    }

    suspend fun clearAllManagedCaches() = withContext(Dispatchers.IO) {
        apiCache.clearAll()
        ArchiveDocumentEngine.clearTempPages(appContext.cacheDir)
        if (httpProviderLazy.isInitialized()) {
            if (httpProviderLazy.value.isImageLoaderInitialized()) {
                runCatching { httpProviderLazy.value.imageLoader.memoryCache?.clear() }
            }
            runCatching { httpProviderLazy.value.managedCoilDiskCache.clear() }
            runSuspendCatching { httpProviderLazy.value.managedCoilDiskCache.ttlIndex.flushNow() }
        } else {
            runCatching { File(appContext.cacheDir, "coil_image_cache").deleteRecursively() }
            runCatching { File(appContext.filesDir, "meta_image_cache_ttl.bin").delete() }
        }
        storageTree.clearImageCache(skipOtaUpdates = isOtaUpdatesProtected())
        cacheHygieneManager.sweepAllTempAndOrphansNow()
        _cacheHygieneRevision.update { it + 1L }
    }

    suspend fun sweepExpiredCachesNow(): HygieneSweepReport {
        lastAutoHygieneSweepMs.set(SystemClock.elapsedRealtime())
        val report = cacheHygieneManager.sweepExpiredCaches()
        if (report.reclaimedBytes > 0L || report.deletedFileCount > 0) {
            _cacheHygieneRevision.update { it + 1L }
        }
        return report
    }

    fun sweepExpiredCachesAsync(force: Boolean = false) {
        val nowElapsed = SystemClock.elapsedRealtime()
        if (!force) {
            val prev = lastAutoHygieneSweepMs.get()
            if (prev > 0L && (nowElapsed - prev) < AUTO_HYGIENE_THROTTLE_MS) {
                return
            }
            if (!lastAutoHygieneSweepMs.compareAndSet(prev, nowElapsed)) {
                return
            }
        } else {
            lastAutoHygieneSweepMs.set(nowElapsed)
        }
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
        MetaCacheHygieneWorker.syncSchedule(appContext, settingsStore.current.imageCacheTtl)
        sweepExpiredCachesAsync(force = true)
    }

    val cacheHygieneManager: CacheHygieneManager by lazy {
        CacheHygieneManager(
            appContext = appContext,
            storageTree = storageTree,
            offlineLibraryBytesProvider = {
                localLibraryIndex.items.value.sumOf { it.totalSizeBytes.coerceAtLeast(0L) }
            },
            protectedDownloadIdsProvider = {
                val activeIds = downloadRepository.downloads.value.keys
                val dbPendingIds = runSuspendCatching {
                    database.getAllPendingDownloads().map { it.first.id }
                }.getOrDefault(emptyList())
                (activeIds + dbPendingIds).toSet()
            },
            managedCoilDiskCacheProvider = { httpProvider.managedCoilDiskCache },
            isCoilEvictionBlockedProvider = { isReaderOrPreloadActive() },
            isOtaUpdatesProtectedProvider = { isOtaUpdatesProtected() },
            imageCacheTtlMillisProvider = { settingsStore.current.imageCacheTtl.ttlMillis },
            maxImageCacheBytesProvider = { settingsStore.current.maxImageCacheSize.maxBytes },
            apiCacheExpiredPruner = { maxAgeMs -> apiCache.pruneExpiredDiskEntries(maxAgeMs) }
        )
    }
    val downloadRepository: DownloadRepository by lazy {
        DownloadRepository(
            appContext = appContext,
            database = database,
            api = api,
            imageClient = httpProvider.imageClient,
            storageTree = storageTree,
            scanner = localScanner,
            settingsStore = settingsStore,
            notifications = notifications,
            localLibraryIndex = localLibraryIndex,
            rootManager = rootManager
        )
    }
    private val artistCatalogRepositoryLazy = lazy {
        ArtistCatalogRepository(
            api = api,
            apiCache = apiCache,
            tagSearchIndex = tagSearchIndex,
            networkMonitor = networkMonitor
        )
    }
    val artistCatalogRepository: ArtistCatalogRepository by artistCatalogRepositoryLazy

    private val relatedBlendedRepositoryLazy = lazy {
        RelatedBlendedRepository(
            api = api,
            apiCache = apiCache,
            database = database,
            tagSearchIndex = tagSearchIndex,
            gallerySearchIndex = gallerySearchIndex,
            networkMonitor = networkMonitor,
            artistCatalogRepository = artistCatalogRepository,
            onSeedOtherVersions = { anchor, pool ->
                otherVersionsRepository.seedPassiveCandidates(anchor, pool)
            }
        )
    }
    val relatedBlendedRepository: RelatedBlendedRepository by relatedBlendedRepositoryLazy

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

    val favoriteSyncEngine: FavoriteSyncEngine by lazy {
        FavoriteSyncEngine(
            database = database,
            api = api,
            settingsStore = settingsStore,
            pendingQueueDir = appContext.filesDir,
            canSyncProvider = { loginManager.accountState.value.canSyncFavorites },
            isOnlineProvider = { networkMonitor.isOnline }
        )
    }
    val randomGalleryPool: RandomGalleryPool by lazy { RandomGalleryPool(api) }
    val galleryDetailCache: GalleryDetailCache = GalleryDetailCache()
    val readerCropRepository: ReaderCropRepository by lazy {
        ReaderCropRepository { httpProvider.imageLoader }
    }
    val apiCache: MetaApiCache = MetaApiCache(
        diskDir = File(appContext.cacheDir, "meta_api_cache"),
        asyncDiskWrites = true
    )
    val feedThumbnailPrefetcher: FeedThumbnailPrefetcher by lazy {
        FeedThumbnailPrefetcher(
            appContext = appContext,
            imageLoader = httpProvider.imageLoader,
            networkMonitor = networkMonitor,
            localCoverProvider = localLibraryIndex::getCoverFile
        )
    }
    private val chapterPreloadManagerLazy = lazy {
        ChapterPreloadManager(
            appContext = appContext,
            imageLoader = httpProvider.imageLoader,
            networkMonitor = networkMonitor,
            localPageFileProvider = localLibraryIndex::getPageFile,
            tier1AheadProvider = { settingsStore.current.offscreenLimit },
            allowFullDetailPreloadOnCellularProvider = { settingsStore.current.preloadFullChapterOnCellular }
        )
    }
    val chapterPreloadManager: ChapterPreloadManager by chapterPreloadManagerLazy

    private val appUpdateManagerLazy = lazy {
        AppUpdateManager(
            appContext = appContext,
            settingsStore = settingsStore,
            notifications = notifications
        )
    }
    val appUpdateManager: AppUpdateManager by appUpdateManagerLazy

    private val previewLock = Any()
    private val gallerySummaryPreviews = object : LinkedHashMap<Int, GallerySummary>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, GallerySummary>?): Boolean {
            return size > 256
        }
    }

    fun rememberGalleryPreview(summary: GallerySummary) {
        if (summary.id <= 0) return
        synchronized(previewLock) {
            gallerySummaryPreviews[summary.id] = summary
        }
    }

    fun getGalleryPreview(galleryId: Int): GallerySummary? {
        if (galleryId <= 0) return null
        return synchronized(previewLock) {
            gallerySummaryPreviews[galleryId]
        }
    }

    fun persistResumePageAsync(galleryId: Int, pageOneBased: Int, localPath: String? = null) {
        if (galleryId <= 0 || pageOneBased <= 0) return
        _resumePagesById.update { prev ->
            if (prev[galleryId] == pageOneBased) prev else (prev + (galleryId to pageOneBased))
        }
        val resolvedPath = localPath ?: localLibraryIndex.getRecord(galleryId)?.directory?.absolutePath
        settingsStore.setLastReadTarget(galleryId = galleryId, localPath = resolvedPath)
        appScope.launch {
            runSuspendCatching { database.setResumePage(galleryId, pageOneBased) }
        }
    }

    fun persistArchiveResumePage(archivePath: String?, pageOneBased: Int) {
        if (archivePath.isNullOrBlank() || pageOneBased <= 0) return
        archiveResumeStore.setResumePage(archivePath, pageOneBased)
        settingsStore.setLastReadTarget(galleryId = 0, localPath = archivePath)
    }

    suspend fun resolveLastReadReaderTarget(): Triple<Int, Int, String?>? {
        val snap = settingsStore.current
        if (snap.lastReadGalleryId > 0) {
            val id = snap.lastReadGalleryId
            val page = (_resumePagesById.value[id] ?: runSuspendCatching { database.getResumePage(id) }.getOrDefault(1))
                .coerceAtLeast(1)
            val lp = snap.lastReadLocalPath.takeIf { it.isNotBlank() && File(it).exists() }
                ?: localLibraryIndex.getRecord(id)?.directory?.absolutePath
            return Triple(id, page, lp)
        }
        if (snap.lastReadLocalPath.isNotBlank() && File(snap.lastReadLocalPath).exists()) {
            val lp = snap.lastReadLocalPath
            val page = archiveResumeStore.getResumePage(lp).coerceAtLeast(1)
            return Triple(0, page, lp)
        }
        val recentHistId = runSuspendCatching { database.getMostRecentHistoryGalleryId() }.getOrDefault(-1)
        if (recentHistId > 0) {
            val page = (_resumePagesById.value[recentHistId] ?: runSuspendCatching { database.getResumePage(recentHistId) }.getOrDefault(1))
                .coerceAtLeast(1)
            val lp = localLibraryIndex.getRecord(recentHistId)?.directory?.absolutePath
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

    fun clearApiCacheAsync(onDone: (() -> Unit)? = null) {
        apiCache.clearAllMemoryAndMarkInvalidated()
        if (relatedBlendedRepositoryLazy.isInitialized()) {
            relatedBlendedRepositoryLazy.value.clearMemory()
        }
        if (otherVersionsRepositoryLazy.isInitialized()) {
            otherVersionsRepositoryLazy.value.clearMemory()
        }
        if (artistCatalogRepositoryLazy.isInitialized()) {
            artistCatalogRepositoryLazy.value.clearMemory()
        }
        appScope.launch {
            runSuspendCatching { apiCache.clearAll() }
            onDone?.invoke()
        }
    }

    @Suppress("DEPRECATION")
    fun onTrimMemory(level: Int) {
        rootManager.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
        ) {
            apiCache.clearMemoryOnly()
            if (relatedBlendedRepositoryLazy.isInitialized()) {
                relatedBlendedRepositoryLazy.value.clearMemory()
            }
            if (otherVersionsRepositoryLazy.isInitialized()) {
                otherVersionsRepositoryLazy.value.clearMemory()
            }
            if (artistCatalogRepositoryLazy.isInitialized()) {
                artistCatalogRepositoryLazy.value.clearMemory()
            }
            galleryDetailCache.clear()
            readerCropRepository.clearCache()
            ArchiveDocumentEngine.closeAllPdfSessions()
            WebtoonTileDecoder.clearPool()
            synchronized(previewLock) {
                gallerySummaryPreviews.clear()
            }
            _memoryTrimEpoch.update { it + 1 }
        }
    }

    @Volatile
    private var lastKnownExternalStorageManager: Boolean = false

    @Volatile
    private var startupStorageReconciled: Boolean = false

    init {
        appScope.launch {
            networkMonitor.start()
        }
        observeFavoriteQueueReplayTriggers()
        runStartupChecks()
    }

    private fun observeFavoriteQueueReplayTriggers() {
        appScope.launch {
            var lastOnlineTransport: TransportKind? = networkMonitor.transport.value.takeIf { it != TransportKind.OFFLINE }
            networkMonitor.transport.collect { kind ->
                if (kind != TransportKind.OFFLINE) {
                    if (lastOnlineTransport != null && lastOnlineTransport != kind) {
                        dpiBypassManager.onOnlineTransportSwitched(kind)
                    }
                    lastOnlineTransport = kind
                }
                if (kind != TransportKind.OFFLINE && loginManager.accountState.value.canSyncFavorites) {
                    favoriteSyncEngine.replayPendingAsync()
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
        appScope.launch {
            loginManager.accountState.collect { account ->
                if (account.canSyncFavorites && networkMonitor.isOnline) {
                    favoriteSyncEngine.replayPendingAsync()
                }
            }
        }
        appScope.launch {
            settingsStore.state.collect { snap ->
                if (!snap.hasCredentialsLock) {
                    markPinUnlocked()
                }
            }
        }
    }

    suspend fun stageLegacyNclientMigrationPreview(): Result<BackupDiffPreview> {
        val staged = runSuspendCatching {
            rootManager.stageLegacyNclientDataForImport()
        }.getOrElse { err ->
            RootOpResult.Err(-5, err.message ?: "Legacy data staging failed")
        }
        return when (staged) {
            is RootOpResult.Ok -> backupManager.inspectLegacyNclientStageDir(File(staged.value.stageDirPath))
            is RootOpResult.Err -> Result.failure(IllegalStateException(staged.message))
        }
    }

    fun onAppForegrounded(maxRefreshRateHz: Float = 0f) {
        rootManager.onAppForegrounded(maxRefreshRateHz)
        if (!startupStorageReconciled) return
        sweepExpiredCachesAsync(force = false)
        appScope.launch {
            val nowGranted = storageTree.isExternalStorageManager()
            val permChanged = nowGranted != lastKnownExternalStorageManager
            lastKnownExternalStorageManager = nowGranted
            val pathUpgraded = try {
                settingsStore.reconcileStorageRootAsync(maxAttempts = 3)
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (_: Throwable) {
                false
            }
            val diag = localLibraryIndex.diagnostics.value
            if (permChanged || pathUpgraded) {
                storageTree.invalidateDirectoryCache()
                localScanner.invalidateCache()
                runCatching { storageTree.ensureDirectories() }
                localLibraryIndex.rescanAsync(forceFullVerify = false, userInitiated = false)
            } else {
                val shouldRetryHealthyScan = diag.hasAccessDeniedRoot ||
                    diag.snapshotWipePrevented ||
                    (localLibraryIndex.hasHydratedOrScanned.value &&
                        localLibraryIndex.items.value.isEmpty() &&
                        nowGranted)
                if (shouldRetryHealthyScan) {
                    localLibraryIndex.refreshIncrementalAsync()
                }
            }
            if (loginManager.accountState.value.canSyncFavorites && networkMonitor.isOnline) {
                favoriteSyncEngine.replayPendingAsync()
            }
        }
    }

    private fun runStartupChecks() {
        appScope.launch {
            com.kana.meta.ui.screens.reader.WebtoonTileDecoder.attachRootManager(rootManager)
            if (rootManager.isEnabled) {
                runSuspendCatching { rootManager.initializeIfEnabled() }
                    .onFailure { MetaLog.w("RootManager startup init failed cleanly: ${it.message}") }
            }
            runSuspendCatching { dpiBypassManager.applyCurrentSettings() }
                .onFailure { MetaLog.w("MetaDpiBypassManager startup apply failed cleanly: ${it.message}") }
            appScope.launch(Dispatchers.IO) {
                runSuspendCatching { tagSearchIndex.ensureLoaded() }
            }
            refreshResumeMapAsync()
            localLibraryIndex.hydrateSnapshotAsync()
            val pathUpgraded = try {
                settingsStore.reconcileStorageRootAsync(maxAttempts = 8)
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (_: Throwable) {
                false
            }
            lastKnownExternalStorageManager = storageTree.isExternalStorageManager()
            startupStorageReconciled = true
            if (pathUpgraded) {
                storageTree.invalidateDirectoryCache()
                localScanner.invalidateCache()
            }
            runCatching { storageTree.ensureDirectories() }
            localLibraryIndex.markStorageReconciled()
            runCatching { notifications.ensureChannels() }
            if (pathUpgraded) {
                localLibraryIndex.rescanAsync(forceFullVerify = false, userInitiated = false)
            } else {
                localLibraryIndex.warmUpAsync()
            }

            val hasOnboardingKey = settingsStore.hasExplicitOnboardingKey()
            val hasLastVersion = settingsStore.hasLastVersion()
            var histCount = -1

            if (!hasOnboardingKey) {
                val skipImmediately = hasLastVersion
                val shouldSkip = if (skipImmediately) {
                    true
                } else {
                    val favCount = runSuspendCatching { database.getFavoriteCount() }.getOrDefault(0)
                    histCount = runSuspendCatching { database.getHistoryCount() }.getOrDefault(0)
                    val (acc, av) = runSuspendCatching { database.getFilteredTagCounts() }.getOrDefault(0 to 0)
                    OnboardingDefaults.shouldAutoSkipOnboarding(
                        hasExplicitOnboardingKey = false,
                        hasLastVersion = false,
                        favoriteCount = favCount,
                        historyCount = histCount,
                        filteredTagCount = acc + av
                    )
                }
                if (shouldSkip) {
                    settingsStore.setOnboardingCompleted(true)
                }
            }

            val configuredHistoryCap = settingsStore.current.effectiveHistoryCap
            if (configuredHistoryCap > 0) {
                if (histCount < 0) {
                    histCount = runSuspendCatching { database.getHistoryCount() }.getOrDefault(0)
                }
                if (HistoryPruningPolicy.shouldAutoRaiseStoredCap(configuredHistoryCap, histCount)) {
                    settingsStore.setMaxHistorySize(histCount.coerceAtMost(HistoryPruningPolicy.MAX_SLIDER_CAP))
                }
            }

            if (settingsStore.current.lastVersion != BuildConfig.VERSION_NAME) {
                runCatching { storageTree.updateFolder.deleteRecursively(); storageTree.updateFolder.mkdirs() }
                settingsStore.setLastVersion(BuildConfig.VERSION_NAME)
            }

            runSuspendCatching { database.clearOrphanedGalleries() }
            downloadRepository.restorePendingFromDatabase()
            appUpdateManager.cleanupStaleApks()
            MetaScrapeTagsWorker.schedule(appContext, force = false)
            BackupManager.syncAutoBackupSchedule(appContext, settingsStore.current.autoBackupFrequency)
            MetaCacheHygieneWorker.syncSchedule(appContext, settingsStore.current.imageCacheTtl)
            loginManager.ensureIdentityLoaded(force = false)
            if (loginManager.accountState.value.canSyncFavorites && networkMonitor.isOnline) {
                favoriteSyncEngine.replayPendingAsync()
            }
            sweepExpiredCachesAsync(force = true)
        }
    }

    companion object {
        private const val AUTO_HYGIENE_THROTTLE_MS: Long = 15L * 60_000L
        private const val DEFAULT_PROBE_USER_AGENT: String =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        @Volatile
        private var instance: MetaContainer? = null

        fun get(context: Context): MetaContainer {
            return instance ?: synchronized(this) {
                instance ?: MetaContainer(context.applicationContext).also { instance = it }
            }
        }
    }
}
