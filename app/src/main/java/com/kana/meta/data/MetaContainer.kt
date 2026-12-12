package com.kana.meta.data

import android.content.Context
import com.kana.meta.BuildConfig
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.policy.HistoryPruningPolicy
import com.kana.meta.core.policy.OnboardingDefaults
import com.kana.meta.data.auth.DefaultPoWSolver
import com.kana.meta.data.auth.PascalPoWSolver
import com.kana.meta.data.auth.PoWSolver
import com.kana.meta.data.cache.ChapterPreloadManager
import com.kana.meta.data.cache.FeedThumbnailPrefetcher
import com.kana.meta.data.cache.GalleryDetailCache
import com.kana.meta.data.cache.MetaApiCache
import java.io.File
import com.kana.meta.data.db.EntriesDatabaseHelper
import com.kana.meta.data.db.MetaDatabase
import com.kana.meta.data.download.DownloadRepository
import com.kana.meta.data.download.MetaNotificationHelper
import com.kana.meta.data.network.CloudflareChallengeBridge
import com.kana.meta.data.network.HttpClientProvider
import com.kana.meta.data.network.NetworkMonitor
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.data.prefs.MetaAuthStore
import com.kana.meta.data.prefs.RandomHistoryStore
import com.kana.meta.data.prefs.SearchHistoryStore
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.data.storage.BackupManager
import com.kana.meta.data.storage.LocalLibraryScanner
import com.kana.meta.data.storage.PageImageSaver
import com.kana.meta.data.storage.StorageTree
import com.kana.meta.data.sync.FavoriteSyncEngine
import com.kana.meta.data.sync.LoginManager
import com.kana.meta.data.sync.MetaScrapeTagsWorker
import com.kana.meta.data.sync.RandomGalleryPool
import com.kana.meta.data.tags.PascalTagSearchIndex
import com.kana.meta.data.update.AppUpdateManager
import com.kana.meta.ui.components.StatusFeedbackController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class MetaContainer private constructor(val appContext: Context) {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val settingsStore: SettingsStore = SettingsStore(appContext)
    val authStore: MetaAuthStore = MetaAuthStore(appContext)
    val searchHistoryStore: SearchHistoryStore = SearchHistoryStore(appContext)
    val randomHistoryStore: RandomHistoryStore = RandomHistoryStore(appContext)
    val storageTree: StorageTree = StorageTree(appContext, settingsStore)

    private val _tagFilterRevision = MutableStateFlow(0L)
    val tagFilterRevision: StateFlow<Long> = _tagFilterRevision.asStateFlow()

    fun notifyTagFiltersChanged() {
        apiCache.invalidateAllFeeds()
        _tagFilterRevision.update { it + 1L }
    }
    val databaseHelper: EntriesDatabaseHelper = EntriesDatabaseHelper(appContext)
    val database: MetaDatabase = MetaDatabase(databaseHelper)
    val tagSearchIndex: PascalTagSearchIndex = PascalTagSearchIndex(
        loadCorpus = { database.loadAllTagsCompact() },
        hydrateTagsByIds = { ids -> database.getTagsByIds(ids) }
    )
    val networkMonitor: NetworkMonitor = NetworkMonitor(appContext, settingsStore)
    val cloudflareBridge: CloudflareChallengeBridge = CloudflareChallengeBridge()
    val statusFeedback: StatusFeedbackController = StatusFeedbackController()
    val powSolver: PoWSolver = PascalPoWSolver(fallback = DefaultPoWSolver())
    val notifications: MetaNotificationHelper = MetaNotificationHelper(appContext)

    lateinit var loginManager: LoginManager
        private set

    val httpProvider: HttpClientProvider = HttpClientProvider(
        appContext = appContext,
        authStore = authStore,
        challengeBridge = cloudflareBridge,
        onSessionRejected = {
            if (::loginManager.isInitialized) {
                loginManager.onSessionExpiredFromInterceptor()
            }
        },
        onSessionRefreshed = { session ->
            if (::loginManager.isInitialized) {
                loginManager.onSessionRefreshedFromInterceptor(session)
            }
        }
    )

    val api: NhentaiApi = NhentaiApi(
        client = httpProvider.apiClient,
        tagResolver = { ids -> database.getTagsByIds(ids) },
        authClient = httpProvider.authRefreshClient
    )
    val localScanner: LocalLibraryScanner = LocalLibraryScanner(storageTree)
    val pageImageSaver: PageImageSaver = PageImageSaver(
        appContext = appContext,
        settingsStore = settingsStore,
        storageTree = storageTree,
        imageLoader = httpProvider.imageLoader,
        imageHttpClient = httpProvider.imageClient
    )
    val backupManager: BackupManager = BackupManager(appContext, database, settingsStore, searchHistoryStore)
    val downloadRepository: DownloadRepository = DownloadRepository(
        appContext = appContext,
        database = database,
        api = api,
        imageClient = httpProvider.imageClient,
        storageTree = storageTree,
        scanner = localScanner,
        settingsStore = settingsStore,
        notifications = notifications
    )
    val favoriteSyncEngine: FavoriteSyncEngine = FavoriteSyncEngine(database, api, settingsStore)
    val randomGalleryPool: RandomGalleryPool = RandomGalleryPool(api)
    val galleryDetailCache: GalleryDetailCache = GalleryDetailCache()
    val apiCache: MetaApiCache = MetaApiCache(File(appContext.cacheDir, "meta_api_cache"))
    val feedThumbnailPrefetcher: FeedThumbnailPrefetcher = FeedThumbnailPrefetcher(
        appContext = appContext,
        imageLoader = httpProvider.imageLoader,
        networkMonitor = networkMonitor
    )
    val chapterPreloadManager: ChapterPreloadManager = ChapterPreloadManager(
        appContext = appContext,
        imageLoader = httpProvider.imageLoader,
        networkMonitor = networkMonitor
    )
    val appUpdateManager: AppUpdateManager = AppUpdateManager(
        appContext = appContext,
        settingsStore = settingsStore
    )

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

    fun persistResumePageAsync(galleryId: Int, pageOneBased: Int) {
        if (galleryId <= 0 || pageOneBased <= 0) return
        appScope.launch {
            runCatching { database.setResumePage(galleryId, pageOneBased) }
        }
    }

    init {
        loginManager = LoginManager(authStore, settingsStore, httpProvider, api, database)
        storageTree.ensureDirectories()
        notifications.ensureChannels()
        networkMonitor.start()
        runStartupChecks()
    }

    private fun runStartupChecks() {
        appScope.launch {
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
            if (settingsStore.current.lastVersion != BuildConfig.VERSION_NAME) {
                runCatching { storageTree.updateFolder.deleteRecursively(); storageTree.updateFolder.mkdirs() }
                settingsStore.setLastVersion(BuildConfig.VERSION_NAME)
            }
            downloadRepository.restorePendingFromDatabase()
            appUpdateManager.cleanupStaleApks()
            MetaScrapeTagsWorker.schedule(appContext, force = false)
            loginManager.ensureIdentityLoaded(force = false)
        }
    }

    companion object {
        @Volatile
        private var instance: MetaContainer? = null

        fun get(context: Context): MetaContainer {
            return instance ?: synchronized(this) {
                instance ?: MetaContainer(context.applicationContext).also { instance = it }
            }
        }
    }
}
