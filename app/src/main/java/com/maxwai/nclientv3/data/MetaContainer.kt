package com.maxwai.nclientv3.data

import android.content.Context
import com.maxwai.nclientv3.BuildConfig
import com.maxwai.nclientv3.core.policy.HistoryPruningPolicy
import com.maxwai.nclientv3.core.policy.OnboardingDefaults
import com.maxwai.nclientv3.data.db.EntriesDatabaseHelper
import com.maxwai.nclientv3.data.db.MetaDatabase
import com.maxwai.nclientv3.data.download.DownloadRepository
import com.maxwai.nclientv3.data.download.MetaNotificationHelper
import com.maxwai.nclientv3.data.network.CloudflareChallengeBridge
import com.maxwai.nclientv3.data.network.HttpClientProvider
import com.maxwai.nclientv3.data.network.NetworkMonitor
import com.maxwai.nclientv3.data.network.NhentaiApi
import com.maxwai.nclientv3.data.prefs.MetaAuthStore
import com.maxwai.nclientv3.data.prefs.SearchHistoryStore
import com.maxwai.nclientv3.data.prefs.SettingsStore
import com.maxwai.nclientv3.data.storage.BackupManager
import com.maxwai.nclientv3.data.storage.LocalLibraryScanner
import com.maxwai.nclientv3.data.storage.PageImageSaver
import com.maxwai.nclientv3.data.storage.StorageTree
import com.maxwai.nclientv3.data.sync.FavoriteSyncEngine
import com.maxwai.nclientv3.data.sync.LoginManager
import com.maxwai.nclientv3.data.sync.MetaScrapeTagsWorker
import com.maxwai.nclientv3.data.sync.RandomGalleryPool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class MetaContainer private constructor(val appContext: Context) {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val settingsStore: SettingsStore = SettingsStore(appContext)
    val authStore: MetaAuthStore = MetaAuthStore(appContext)
    val searchHistoryStore: SearchHistoryStore = SearchHistoryStore(appContext)
    val storageTree: StorageTree = StorageTree(appContext, settingsStore)
    val databaseHelper: EntriesDatabaseHelper = EntriesDatabaseHelper(appContext)
    val database: MetaDatabase = MetaDatabase(databaseHelper)
    val networkMonitor: NetworkMonitor = NetworkMonitor(appContext, settingsStore)
    val cloudflareBridge: CloudflareChallengeBridge = CloudflareChallengeBridge()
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
        }
    )

    val api: NhentaiApi = NhentaiApi(httpProvider.apiClient)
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
