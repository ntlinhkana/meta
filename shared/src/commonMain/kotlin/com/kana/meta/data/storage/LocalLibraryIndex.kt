package com.kana.meta.data.storage

import androidx.compose.runtime.Immutable
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.Page
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.util.MetaJson
import com.kana.meta.core.util.MetaLog
import com.kana.meta.core.util.optArray
import com.kana.meta.core.util.optInt
import com.kana.meta.core.util.optObject
import com.kana.meta.data.archive.ArchiveDocumentEngine
import com.kana.meta.data.archive.ArchivePageUri
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.PlatformPaths
import com.kana.meta.platform.PlatformTime
import com.kana.meta.platform.withLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import kotlin.concurrent.Volatile

@Immutable
data class RootDirDiagnostic(
    val path: String,
    val status: DownloadRootStatus,
    val errno: Int,
    val subdirCount: Int,
    val indexedGalleryCount: Int = 0,
    val isPrimaryWriteTarget: Boolean = false
) {
    fun statusSummary(): String = when (status) {
        DownloadRootStatus.OK_WITH_ENTRIES -> "OK · $subdirCount dirs ($indexedGalleryCount indexed)"
        DownloadRootStatus.OK_EMPTY -> "OK · empty (0 dirs)"
        DownloadRootStatus.MISSING -> "MISSING · ${DownloadRootStatus.formatErrno(errno)}"
        DownloadRootStatus.ACCESS_DENIED -> "ACCESS DENIED · ${DownloadRootStatus.formatErrno(errno)}"
    }
}

@Immutable
data class LocalLibraryDiagnostics(
    val roots: List<RootDirDiagnostic> = emptyList(),
    val primaryWriteDirPath: String = "",
    val snapshotEntryCount: Int = 0,
    val snapshotFileBytes: Long = 0L,
    val indexedGalleryCount: Int = 0,
    val snapshotWipePrevented: Boolean = false,
    val hasAccessDeniedRoot: Boolean = false,
    val warningMessage: String? = null,
    val lastScanEpochMillis: Long = 0L
)

@Immutable
data class LocalGalleryRecord(
    val galleryId: Int,
    val directory: Path,
    val nomediaFile: Path?,
    val coverFile: Path?,
    val pageFilesByNumber: Map<Int, Path>,
    val expectedTotalPages: Int,
    val localGalleryItem: LocalGalleryItem? = null,
    val archivePageUrisByNumber: Map<Int, String> = emptyMap()
) {
    val downloadedPageCount: Int
        get() = if (archivePageUrisByNumber.isNotEmpty()) archivePageUrisByNumber.size else pageFilesByNumber.size

    val isComplete: Boolean
        get() = expectedTotalPages > 0 && downloadedPageCount >= expectedTotalPages

    val isPartial: Boolean
        get() = downloadedPageCount > 0 && !isComplete
}

class LocalLibraryIndex(
    private val downloadDirsProvider: () -> List<Path>,
    private val primaryWriteDirProvider: () -> Path = { downloadDirsProvider().firstOrNull() ?: "".toPath() },
    private val findFolderById: (Int) -> Path?,
    private val scanner: LocalLibraryScanner,
    private val titleTypeProvider: () -> TitleType,
    private val snapshotStore: LocalLibrarySnapshotStore? = null,
    private val invalidateStorageCaches: () -> Unit = {},
    private val onItemsChanged: (List<LocalGalleryItem>) -> Unit = {},
    private val fs: FileSystem = PlatformFs.fileSystem,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val archiveDirsProvider: () -> List<Path> = { emptyList() },
    private val archiveCoverRootDirProvider: () -> Path = { PlatformPaths.appSupportDir }
) {
    constructor(
        storageTree: StorageTree,
        scanner: LocalLibraryScanner,
        settingsStore: SettingsStore,
        snapshotStore: LocalLibrarySnapshotStore? = null,
        onItemsChanged: (List<LocalGalleryItem>) -> Unit = {},
        archiveCoverRootDir: Path = PlatformPaths.appSupportDir
    ) : this(
        downloadDirsProvider = { storageTree.resolveDownloadDirs() },
        primaryWriteDirProvider = { storageTree.downloadFolder },
        findFolderById = { id -> storageTree.findGalleryContainer(id) },
        scanner = scanner,
        titleTypeProvider = { settingsStore.current.titleType },
        snapshotStore = snapshotStore,
        invalidateStorageCaches = {
            storageTree.invalidateDirectoryCache()
            scanner.invalidateCache()
        },
        onItemsChanged = onItemsChanged,
        archiveDirsProvider = { storageTree.resolveArchiveCandidateDirs() },
        archiveCoverRootDirProvider = { archiveCoverRootDir }
    )

    private val stateLock = PlatformLock()
    private val hydrateLock = PlatformLock()
    private val scanMutex = Mutex()
    private val snapshotPersistMutex = Mutex()
    private val persistGenerationLock = PlatformLock()
    private var persistGeneration: Long = 0L
    private var pendingIncrementalRefresh: Boolean = false
    private val storageReadyGate = CompletableDeferred<Unit>()

    private val _records = MutableStateFlow<Map<Int, LocalGalleryRecord>>(emptyMap())
    val records: StateFlow<Map<Int, LocalGalleryRecord>> = _records.asStateFlow()

    private val _downloadedIds = MutableStateFlow<Set<Int>>(emptySet())
    val downloadedIds: StateFlow<Set<Int>> = _downloadedIds.asStateFlow()

    private val _coverPathsById = MutableStateFlow<Map<Int, String>>(emptyMap())
    val coverPathsById: StateFlow<Map<Int, String>> = _coverPathsById.asStateFlow()

    private val _items = MutableStateFlow<List<LocalGalleryItem>>(emptyList())
    val items: StateFlow<List<LocalGalleryItem>> = _items.asStateFlow()

    private val _itemCount = MutableStateFlow(0)
    val itemCount: StateFlow<Int> = _itemCount.asStateFlow()

    private val _hasHydratedOrScanned = MutableStateFlow(false)
    val hasHydratedOrScanned: StateFlow<Boolean> = _hasHydratedOrScanned.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    @Volatile
    var hasCleanVerifiedScan: Boolean = false
        private set

    private val _diagnostics = MutableStateFlow(LocalLibraryDiagnostics())
    val diagnostics: StateFlow<LocalLibraryDiagnostics> = _diagnostics.asStateFlow()

    private var snapshotByPath: LinkedHashMap<String, LocalLibrarySnapshotEntry> = LinkedHashMap()
    private var mutationVersion: Long = 0L
    private var scanInProgress: Boolean = false
    private val deletedPathsDuringScan = HashSet<String>()
    private val deletedIdsDuringScan = HashSet<Int>()
    private val deletedPathsBeforeHydration = HashSet<String>()
    private val deletedIdsBeforeHydration = HashSet<Int>()
    private val upsertedDuringScan = LinkedHashMap<String, Pair<LocalGalleryItem, LocalLibrarySnapshotEntry>>()

    @Volatile
    private var hasHydratedFromSnapshot: Boolean = false

    @Volatile
    private var hasCompletedInitialScan: Boolean = false

    @Volatile
    private var activeScanJob: Job? = null

    fun currentSnapshotMap(): Map<String, LocalLibrarySnapshotEntry> {
        return stateLock.withLock {
            LinkedHashMap(snapshotByPath)
        }
    }

    fun markStorageReconciled() {
        storageReadyGate.complete(Unit)
    }

    fun hydrateSnapshotAsync() {
        if (hasHydratedFromSnapshot) return
        scope.launch {
            hydrateSnapshotIfNeeded()
        }
    }

    fun warmUpAsync() {
        stateLock.withLock {
            if (hasCompletedInitialScan || activeScanJob?.isActive == true) return
            activeScanJob = scope.launch {
                hydrateSnapshotIfNeeded()
                withTimeoutOrNull(1500L) { storageReadyGate.await() }
                rescanInternal(forceFullVerify = false, userInitiated = false)
            }
        }
    }

    fun refreshIncrementalAsync() {
        stateLock.withLock {
            if (activeScanJob?.isActive == true || scanInProgress) {
                pendingIncrementalRefresh = true
                return
            }
            pendingIncrementalRefresh = false
            activeScanJob = scope.launch {
                hydrateSnapshotIfNeeded()
                withTimeoutOrNull(1500L) { storageReadyGate.await() }
                rescanInternal(forceFullVerify = false, userInitiated = false)
            }
        }
    }

    fun rescanAsync(forceFullVerify: Boolean = false, userInitiated: Boolean = false) {
        stateLock.withLock {
            activeScanJob?.cancel()
            pendingIncrementalRefresh = false
            activeScanJob = scope.launch {
                hydrateSnapshotIfNeeded()
                if (!userInitiated) {
                    withTimeoutOrNull(1500L) { storageReadyGate.await() }
                }
                rescanInternal(forceFullVerify = forceFullVerify, userInitiated = userInitiated)
            }
        }
    }

    suspend fun rescanNow(
        forceFullVerify: Boolean = true,
        userInitiated: Boolean = false
    ): Map<Int, LocalGalleryRecord> = withContext(Dispatchers.IO) {
        hydrateSnapshotIfNeeded()
        rescanInternal(forceFullVerify = forceFullVerify, userInitiated = userInitiated)
    }

    internal fun hydrateSnapshotNowForTest() {
        hydrateSnapshotIfNeeded()
    }

    private fun hydrateSnapshotIfNeeded() {
        if (hasHydratedFromSnapshot) return
        var notifyTarget: List<LocalGalleryItem>? = null
        hydrateLock.withLock {
            if (hasHydratedFromSnapshot) return
            val store = snapshotStore ?: run {
                stateLock.withLock {
                    hasHydratedFromSnapshot = true
                    deletedPathsBeforeHydration.clear()
                    deletedIdsBeforeHydration.clear()
                }
                return
            }
            val entries = try {
                store.loadEntries()
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                MetaLog.w("LocalLibrary: hydrateSnapshotIfNeeded loadEntries threw", t)
                emptyList()
            }
            val fileBytes = runCatching { store.snapshotFileSizeBytes() }.getOrDefault(0L)
            if (entries.isEmpty()) {
                stateLock.withLock {
                    hasHydratedFromSnapshot = true
                    deletedPathsBeforeHydration.clear()
                    deletedIdsBeforeHydration.clear()
                }
                _diagnostics.value = _diagnostics.value.copy(
                    snapshotEntryCount = 0,
                    snapshotFileBytes = fileBytes
                )
                return
            }
            val titleType = titleTypeProvider()
            val hydratedItems = ArrayList<LocalGalleryItem>(entries.size)
            for (entry in entries) {
                hydratedItems.add(entry.toLocalGalleryItem(titleType))
            }
            val rebuiltRecords = buildRecordsMap(hydratedItems, entries, trustPreScanned = true)
            val (committedItems, committedEntryCount) = stateLock.withLock {
                if (hasHydratedFromSnapshot) return
                val hasLiveStateOrDeletes = snapshotByPath.isNotEmpty() ||
                    deletedPathsBeforeHydration.isNotEmpty() ||
                    deletedIdsBeforeHydration.isNotEmpty()
                if (!hasLiveStateOrDeletes) {
                    snapshotByPath = LinkedHashMap<String, LocalLibrarySnapshotEntry>(entries.size * 2).apply {
                        for (e in entries) put(e.dirPath, e)
                    }
                    _records.value = rebuiltRecords
                    _downloadedIds.value = rebuiltRecords.keys.toSet()
                    _coverPathsById.value = buildCoverPathsMap(rebuiltRecords)
                    _items.value = hydratedItems
                    _itemCount.value = hydratedItems.size
                    _hasHydratedOrScanned.value = true
                    hasHydratedFromSnapshot = true
                    hydratedItems to entries.size
                } else {
                    val liveItemsByPath = HashMap<String, LocalGalleryItem>(_items.value.size * 2)
                    for (it in _items.value) {
                        liveItemsByPath[it.folderPath] = it
                    }
                    val liveIds = HashSet<Int>(snapshotByPath.size * 2)
                    for (liveEntry in snapshotByPath.values) {
                        if (liveEntry.galleryId > 0) liveIds.add(liveEntry.galleryId)
                    }
                    val mergedSnapshot = LinkedHashMap<String, LocalLibrarySnapshotEntry>(
                        (entries.size + snapshotByPath.size) * 2
                    )
                    val mergedItems = ArrayList<LocalGalleryItem>(entries.size + snapshotByPath.size)
                    for (i in entries.indices) {
                        val entry = entries[i]
                        if (entry.dirPath in deletedPathsBeforeHydration) continue
                        if (entry.galleryId > 0 && entry.galleryId in deletedIdsBeforeHydration) continue
                        if (entry.dirPath in snapshotByPath) continue
                        if (entry.galleryId > 0 && entry.galleryId in liveIds) continue
                        mergedSnapshot[entry.dirPath] = entry
                        mergedItems.add(hydratedItems[i])
                    }
                    for ((livePath, liveEntry) in snapshotByPath) {
                        mergedSnapshot[livePath] = liveEntry
                        mergedItems.add(liveItemsByPath[livePath] ?: liveEntry.toLocalGalleryItem(titleType))
                    }
                    val mergedEntries = mergedSnapshot.values.toList()
                    val mergedRecords = buildRecordsMap(mergedItems, mergedEntries, trustPreScanned = true)
                    snapshotByPath = mergedSnapshot
                    _records.value = mergedRecords
                    _downloadedIds.value = mergedRecords.keys.toSet()
                    _coverPathsById.value = buildCoverPathsMap(mergedRecords)
                    _items.value = mergedItems
                    _itemCount.value = mergedItems.size
                    _hasHydratedOrScanned.value = true
                    hasHydratedFromSnapshot = true
                    deletedPathsBeforeHydration.clear()
                    deletedIdsBeforeHydration.clear()
                    mutationVersion++
                    mergedItems to mergedEntries.size
                }
            }
            _diagnostics.value = _diagnostics.value.copy(
                snapshotEntryCount = committedEntryCount,
                snapshotFileBytes = fileBytes,
                indexedGalleryCount = committedItems.size
            )
            notifyTarget = committedItems
        }
        notifyTarget?.let { items ->
            runCatching { onItemsChanged(items) }
        }
    }

    private suspend fun rescanInternal(
        forceFullVerify: Boolean,
        userInitiated: Boolean = false
    ): Map<Int, LocalGalleryRecord> = scanMutex.withLock {
        _isScanning.value = true
        stateLock.withLock {
            scanInProgress = true
            deletedPathsDuringScan.clear()
            deletedIdsDuringScan.clear()
            upsertedDuringScan.clear()
        }
        var cancelled = false
        try {
            val dirs = runCatching { downloadDirsProvider() }.getOrDefault(emptyList())
            val primaryWritePath = runCatching {
                primaryWriteDirProvider().toString().trimEnd('/', '\\')
            }.getOrDefault("")
            val titleType = titleTypeProvider()
            val baseSnapshot = currentSnapshotMap()
            val allowProgressiveEmit = baseSnapshot.isEmpty()

            val result = try {
                scanner.scanIncremental(
                    downloadDirs = dirs,
                    existingByPath = baseSnapshot,
                    preferredTitle = titleType,
                    forceFullVerify = forceFullVerify,
                    skipUnchangedMaterialization = baseSnapshot.isNotEmpty() && !forceFullVerify,
                    extraArchiveDirs = runCatching { archiveDirsProvider() }.getOrDefault(emptyList()),
                    onBatchProgress = if (allowProgressiveEmit) {
                        { partialItems, partialEntries ->
                            applyScannedState(
                                items = partialItems,
                                entries = partialEntries,
                                markCompleted = false,
                                notifySearchIndex = false,
                                mergeConcurrentMutations = true
                            )
                        }
                    } else {
                        null
                    }
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                MetaLog.w("LocalLibrary: scanIncremental failed; preserving existing snapshot", t)
                null
            } ?: run {
                val (fallbackEntries, fallbackItems) = stateLock.withLock {
                    val itemsByPath = HashMap<String, LocalGalleryItem>(_items.value.size * 2)
                    for (it in _items.value) {
                        itemsByPath[it.folderPath] = it
                    }
                    val entriesList = ArrayList<LocalLibrarySnapshotEntry>(snapshotByPath.size)
                    val itemsList = ArrayList<LocalGalleryItem>(snapshotByPath.size)
                    for (entry in snapshotByPath.values) {
                        entriesList.add(entry)
                        itemsList.add(itemsByPath[entry.dirPath] ?: entry.toLocalGalleryItem(titleType))
                    }
                    entriesList to itemsList
                }
                IncrementalScanResult(
                    entries = fallbackEntries,
                    items = fallbackItems,
                    mutated = false,
                    scannedFolderCount = 0
                )
            }

            val latestSnapshot = currentSnapshotMap()
            val effectiveBaseSnapshot = if (latestSnapshot.size > baseSnapshot.size) latestSnapshot else baseSnapshot

            val readableVerifiedRoots = HashSet<String>(result.rootProbes.size * 2)
            for (probe in result.rootProbes) {
                if (probe.status == DownloadRootStatus.OK_EMPTY || probe.status == DownloadRootStatus.OK_WITH_ENTRIES) {
                    val clean = probe.rootPath.trimEnd('/', '\\')
                    if (clean.isNotEmpty()) {
                        readableVerifiedRoots.add(clean)
                        val canon = runCatching { fs.canonicalize(clean.toPath()).toString() }.getOrDefault(clean).trimEnd('/', '\\')
                        if (canon.isNotEmpty()) readableVerifiedRoots.add(canon)
                    }
                }
            }

            fun isUnderReadableVerifiedRoot(entryPath: String): Boolean {
                val parentRaw = entryPath.toPath().parent?.toString()?.trimEnd('/', '\\').orEmpty()
                if (parentRaw.isEmpty()) return false
                if (parentRaw in readableVerifiedRoots) return true
                val parentCanon = runCatching { fs.canonicalize(parentRaw.toPath()).toString() }.getOrDefault(parentRaw).trimEnd('/', '\\')
                return parentCanon in readableVerifiedRoots
            }

            val anyPreviousRootUnverified = effectiveBaseSnapshot.isNotEmpty() && effectiveBaseSnapshot.keys.any { prevDirPath ->
                !isUnderReadableVerifiedRoot(prevDirPath)
            }

            val allProbedRootsConfirmedEmpty = result.rootProbes.isNotEmpty() &&
                !result.hadAccessDeniedError &&
                !anyPreviousRootUnverified &&
                result.rootProbes.none { it.status == DownloadRootStatus.OK_WITH_ENTRIES }

            val preventCatastrophicWipe = (effectiveBaseSnapshot.isNotEmpty() || _items.value.isNotEmpty()) &&
                result.entries.isEmpty() &&
                (!userInitiated || !allProbedRootsConfirmedEmpty)

            if (preventCatastrophicWipe) {
                hasCleanVerifiedScan = false
                MetaLog.w(
                    "LocalLibrary: Catastrophic wipe prevented: keeping ${_items.value.size} items / ${effectiveBaseSnapshot.size} snapshot entries"
                )
                stateLock.withLock {
                    hasCompletedInitialScan = true
                    _hasHydratedOrScanned.value = true
                }
                updateDiagnosticsFromScan(
                    rootProbes = result.rootProbes,
                    primaryWritePath = primaryWritePath,
                    activeEntries = effectiveBaseSnapshot.values.toList(),
                    indexedCount = _items.value.size,
                    wipePrevented = true,
                    preservedUnreadableCount = effectiveBaseSnapshot.size.coerceAtLeast(_items.value.size),
                    hadAccessDenied = result.hadAccessDeniedError
                )
                return _records.value
            }

            var mergedEntries: List<LocalLibrarySnapshotEntry> = result.entries
            var mergedItems: List<LocalGalleryItem> = result.items
            var preservedFromUnverifiedCount = 0
            if (anyPreviousRootUnverified && effectiveBaseSnapshot.isNotEmpty()) {
                val resultPaths = HashSet<String>(result.entries.size * 2)
                val resultIds = HashSet<Int>(result.entries.size * 2)
                for (entry in result.entries) {
                    resultPaths.add(entry.dirPath)
                    if (entry.galleryId > 0) resultIds.add(entry.galleryId)
                }
                val preservedEntries = ArrayList<LocalLibrarySnapshotEntry>()
                for ((prevPath, prevEntry) in effectiveBaseSnapshot) {
                    if (prevPath in resultPaths) continue
                    if (prevEntry.galleryId > 0 && prevEntry.galleryId in resultIds) continue
                    if (!isUnderReadableVerifiedRoot(prevPath)) {
                        preservedEntries.add(prevEntry)
                    }
                }
                if (preservedEntries.isNotEmpty()) {
                    preservedFromUnverifiedCount = preservedEntries.size
                    val existingItemsByPath = stateLock.withLock {
                        HashMap<String, LocalGalleryItem>(_items.value.size * 2).apply {
                            for (it in _items.value) put(it.folderPath, it)
                        }
                    }
                    val combinedEntries = ArrayList<LocalLibrarySnapshotEntry>(result.entries.size + preservedEntries.size)
                    val combinedItems = ArrayList<LocalGalleryItem>(result.entries.size + preservedEntries.size)
                    val itemsAligned = result.items.size == result.entries.size
                    for (i in result.entries.indices) {
                        val entry = result.entries[i]
                        combinedEntries.add(entry)
                        combinedItems.add(
                            if (itemsAligned) {
                                result.items[i]
                            } else {
                                existingItemsByPath[entry.dirPath] ?: entry.toLocalGalleryItem(titleType)
                            }
                        )
                    }
                    for (prevEntry in preservedEntries) {
                        combinedEntries.add(prevEntry)
                        combinedItems.add(
                            existingItemsByPath[prevEntry.dirPath] ?: prevEntry.toLocalGalleryItem(titleType)
                        )
                    }
                    mergedEntries = combinedEntries
                    mergedItems = combinedItems
                }
            }
            val effectivePreservedUnreadable = result.preservedUnreadableCount + preservedFromUnverifiedCount
            val isCleanVerifiedScan = !result.hadAccessDeniedError &&
                !anyPreviousRootUnverified &&
                effectivePreservedUnreadable == 0

            if (!result.mutated && preservedFromUnverifiedCount == 0 && effectiveBaseSnapshot.isNotEmpty() && !forceFullVerify) {
                hasCleanVerifiedScan = isCleanVerifiedScan
                stateLock.withLock {
                    hasCompletedInitialScan = true
                    _hasHydratedOrScanned.value = true
                }
                if (isCleanVerifiedScan) {
                    val liveCovers = HashSet<String>(64)
                    for (item in _items.value) {
                        if (item.containerFormat.isArchiveFile && item.coverFilePath.isNotBlank()) {
                            liveCovers.add(item.coverFilePath)
                        }
                    }
                    runCatching {
                        ArchiveDocumentEngine.pruneOrphanArchiveCovers(archiveCoverRootDirProvider(), liveCovers, fs)
                    }
                }
                updateDiagnosticsFromScan(
                    rootProbes = result.rootProbes,
                    primaryWritePath = primaryWritePath,
                    activeEntries = effectiveBaseSnapshot.values.toList(),
                    indexedCount = _items.value.size,
                    wipePrevented = false,
                    preservedUnreadableCount = effectivePreservedUnreadable,
                    hadAccessDenied = result.hadAccessDeniedError
                )
                return _records.value
            }

            val rebuilt = applyScannedState(
                items = mergedItems,
                entries = mergedEntries,
                markCompleted = true,
                notifySearchIndex = result.mutated || preservedFromUnverifiedCount > 0 || baseSnapshot.isEmpty() || forceFullVerify,
                mergeConcurrentMutations = true
            )
            val committedEntries = stateLock.withLock { snapshotByPath.values.toList() }
            val committedItems = _items.value
            hasCleanVerifiedScan = isCleanVerifiedScan
            if (isCleanVerifiedScan) {
                val liveCovers = HashSet<String>(64)
                for (item in committedItems) {
                    if (item.containerFormat.isArchiveFile && item.coverFilePath.isNotBlank()) {
                        liveCovers.add(item.coverFilePath)
                    }
                }
                runCatching {
                    ArchiveDocumentEngine.pruneOrphanArchiveCovers(archiveCoverRootDirProvider(), liveCovers, fs)
                }
            }

            val store = snapshotStore
            val shouldPersistSnapshot = store != null &&
                (result.mutated || preservedFromUnverifiedCount > 0 || (baseSnapshot.isEmpty() && committedEntries.isNotEmpty()) || forceFullVerify) &&
                (committedEntries.isNotEmpty() || (userInitiated && allProbedRootsConfirmedEmpty))
            if (shouldPersistSnapshot && store != null) {
                val gen = nextPersistGeneration()
                persistSnapshotSerialized(store, committedEntries, gen)
            }

            updateDiagnosticsFromScan(
                rootProbes = result.rootProbes,
                primaryWritePath = primaryWritePath,
                activeEntries = committedEntries,
                indexedCount = committedItems.size,
                wipePrevented = false,
                preservedUnreadableCount = effectivePreservedUnreadable,
                hadAccessDenied = result.hadAccessDeniedError
            )
            return rebuilt
        } catch (ce: CancellationException) {
            cancelled = true
            throw ce
        } finally {
            stateLock.withLock {
                scanInProgress = false
                deletedPathsDuringScan.clear()
                deletedIdsDuringScan.clear()
                upsertedDuringScan.clear()
                if (!cancelled && pendingIncrementalRefresh) {
                    pendingIncrementalRefresh = false
                    activeScanJob = scope.launch {
                        hydrateSnapshotIfNeeded()
                        withTimeoutOrNull(1500L) { storageReadyGate.await() }
                        rescanInternal(forceFullVerify = false, userInitiated = false)
                    }
                }
            }
            _isScanning.value = false
        }
    }

    private fun nextPersistGeneration(): Long = persistGenerationLock.withLock {
        persistGeneration += 1L
        persistGeneration
    }

    private fun currentPersistGeneration(): Long = persistGenerationLock.withLock { persistGeneration }

    private fun updateDiagnosticsFromScan(
        rootProbes: List<RootDirProbeResult>,
        primaryWritePath: String,
        activeEntries: List<LocalLibrarySnapshotEntry>,
        indexedCount: Int,
        wipePrevented: Boolean,
        preservedUnreadableCount: Int,
        hadAccessDenied: Boolean
    ) {
        val countByRoot = HashMap<String, Int>()
        for (entry in activeEntries) {
            val parent = entry.dirPath.toPath().parent?.toString()?.trimEnd('/', '\\') ?: continue
            countByRoot[parent] = (countByRoot[parent] ?: 0) + 1
        }
        val rootDiagnostics = rootProbes.map { probe ->
            val clean = probe.rootPath.trimEnd('/', '\\')
            RootDirDiagnostic(
                path = clean,
                status = probe.status,
                errno = probe.errno,
                subdirCount = probe.subdirs.size,
                indexedGalleryCount = countByRoot[clean] ?: 0,
                isPrimaryWriteTarget = primaryWritePath.isNotEmpty() && clean == primaryWritePath
            )
        }
        val firstDenied = rootProbes.firstOrNull { it.status == DownloadRootStatus.ACCESS_DENIED }
        val deniedErrnoLabel = firstDenied?.let { DownloadRootStatus.formatErrno(it.errno) } ?: "EACCES"
        val warning = when {
            wipePrevented && hadAccessDenied ->
                "Storage access denied ($deniedErrnoLabel) · Keeping $indexedCount cached offline galleries safe"
            wipePrevented ->
                "Storage folder unavailable · Keeping $indexedCount cached offline galleries safe"
            preservedUnreadableCount > 0 && hadAccessDenied ->
                "Storage access denied ($deniedErrnoLabel) · Preserving $preservedUnreadableCount cached offline galleries"
            preservedUnreadableCount > 0 ->
                "Storage folder unavailable · Preserving $preservedUnreadableCount cached offline galleries"
            indexedCount == 0 && firstDenied != null ->
                "Storage permission needed for ${firstDenied.rootPath} ($deniedErrnoLabel)"
            else -> null
        }
        val fileBytes = snapshotStore?.let { runCatching { it.snapshotFileSizeBytes() }.getOrDefault(0L) } ?: 0L
        _diagnostics.value = LocalLibraryDiagnostics(
            roots = rootDiagnostics,
            primaryWriteDirPath = primaryWritePath,
            snapshotEntryCount = activeEntries.size,
            snapshotFileBytes = fileBytes,
            indexedGalleryCount = indexedCount,
            snapshotWipePrevented = wipePrevented,
            hasAccessDeniedRoot = hadAccessDenied || firstDenied != null,
            warningMessage = warning,
            lastScanEpochMillis = PlatformTime.currentTimeMillis()
        )
    }

    private fun applyScannedState(
        items: List<LocalGalleryItem>,
        entries: List<LocalLibrarySnapshotEntry>,
        markCompleted: Boolean,
        notifySearchIndex: Boolean,
        mergeConcurrentMutations: Boolean = false
    ): Map<Int, LocalGalleryRecord> {
        val (effectiveItems, rebuilt) = stateLock.withLock {
            val outItems: List<LocalGalleryItem>
            val outEntries: List<LocalLibrarySnapshotEntry>
            if (mergeConcurrentMutations &&
                (deletedPathsDuringScan.isNotEmpty() || deletedIdsDuringScan.isNotEmpty() || upsertedDuringScan.isNotEmpty())
            ) {
                val filteredItems = ArrayList<LocalGalleryItem>(items.size + upsertedDuringScan.size)
                val filteredEntries = ArrayList<LocalLibrarySnapshotEntry>(entries.size + upsertedDuringScan.size)
                val upsertedIds = HashSet<Int>(upsertedDuringScan.size * 2)
                for ((_, pair) in upsertedDuringScan) {
                    if (pair.first.id > 0) upsertedIds.add(pair.first.id)
                }
                val pairCount = minOf(items.size, entries.size)
                for (i in 0 until pairCount) {
                    val item = items[i]
                    val entry = entries[i]
                    if (entry.dirPath in deletedPathsDuringScan) continue
                    if (entry.galleryId > 0 && entry.galleryId in deletedIdsDuringScan) continue
                    if (entry.dirPath in upsertedDuringScan) continue
                    if (entry.galleryId > 0 && entry.galleryId in upsertedIds) continue
                    filteredItems.add(item)
                    filteredEntries.add(entry)
                }
                for ((_, pair) in upsertedDuringScan) {
                    filteredItems.add(pair.first)
                    filteredEntries.add(pair.second)
                }
                outItems = filteredItems
                outEntries = filteredEntries
            } else {
                outItems = items
                outEntries = entries
            }
            val builtMap = buildRecordsMap(outItems, outEntries, trustPreScanned = true)
            snapshotByPath = LinkedHashMap<String, LocalLibrarySnapshotEntry>(outEntries.size * 2).apply {
                for (e in outEntries) put(e.dirPath, e)
            }
            _records.value = builtMap
            _downloadedIds.value = builtMap.keys.toSet()
            _coverPathsById.value = buildCoverPathsMap(builtMap)
            _items.value = outItems
            _itemCount.value = outItems.size
            _hasHydratedOrScanned.value = true
            mutationVersion++
            if (markCompleted) {
                hasHydratedFromSnapshot = true
                hasCompletedInitialScan = true
                deletedPathsBeforeHydration.clear()
                deletedIdsBeforeHydration.clear()
            }
            outItems to builtMap
        }
        if (notifySearchIndex) {
            runCatching { onItemsChanged(effectiveItems) }
        }
        return rebuilt
    }

    fun replaceFromScannedItems(items: List<LocalGalleryItem>): Map<Int, LocalGalleryRecord> {
        val entries = ArrayList<LocalLibrarySnapshotEntry>(items.size)
        for (item in items) {
            val existing = stateLock.withLock { snapshotByPath[item.folderPath] }
            entries.add(
                LocalLibrarySnapshotEntry.fromItem(
                    item = item,
                    dirMtimeSec = existing?.dirMtimeSec ?: (item.lastModifiedMillis / 1000L),
                    nomediaMtimeSec = existing?.nomediaMtimeSec ?: 0L,
                    expectedTotalPages = maxOf(
                        existing?.expectedTotalPages ?: 0,
                        item.detail?.pageCount ?: 0,
                        item.pageFiles.size
                    )
                )
            )
        }
        val rebuilt = applyScannedState(
            items = items,
            entries = entries,
            markCompleted = true,
            notifySearchIndex = true
        )
        persistSnapshotAsync(entries)
        return rebuilt
    }

    fun getRecord(galleryId: Int): LocalGalleryRecord? {
        if (galleryId <= 0) return null
        return _records.value[galleryId]
    }

    fun getItemByPath(folderPath: String): LocalGalleryItem? {
        if (folderPath.isBlank()) return null
        val norm = PlatformFs.normalizeUnicodeNfc(folderPath)
        return _items.value.firstOrNull {
            it.folderPath == norm || it.folderPath == folderPath
        }
    }

    fun getArchivePageUri(galleryId: Int, pageNumberOneBased: Int): String? {
        if (galleryId <= 0 || pageNumberOneBased <= 0) return null
        val rec = _records.value[galleryId] ?: return null
        return rec.archivePageUrisByNumber[pageNumberOneBased]
    }

    fun getPagePath(galleryId: Int, pageNumberOneBased: Int): Path? {
        if (galleryId <= 0 || pageNumberOneBased <= 0) return null
        val rec = _records.value[galleryId] ?: return null
        val pagePath = rec.pageFilesByNumber[pageNumberOneBased] ?: return null
        return if (isNonEmptyRegularFile(fs, pagePath)) pagePath else null
    }

    fun getCoverPath(galleryId: Int): Path? {
        if (galleryId <= 0) return null
        val rec = _records.value[galleryId] ?: return null
        val cover = rec.coverFile ?: return null
        return if (isNonEmptyRegularFile(fs, cover)) cover else null
    }

    suspend fun findOrProbe(galleryId: Int): LocalGalleryRecord? = withContext(Dispatchers.IO) {
        if (galleryId <= 0) return@withContext null
        hydrateSnapshotIfNeeded()
        val existing = getRecord(galleryId)
        if (existing != null && (isExistingDirectory(fs, existing.directory) || isNonEmptyRegularFile(fs, existing.directory))) {
            return@withContext existing
        }
        if (hasCompletedInitialScan) {
            return@withContext null
        }
        val probedContainer = runCatching { findFolderById(galleryId) }.getOrNull()
        if (probedContainer != null) {
            if (isExistingDirectory(fs, probedContainer)) {
                val parsed = runCatching {
                    scanner.parseLocalFolderDetailed(probedContainer, titleTypeProvider())
                }.getOrNull()
                if (parsed != null) {
                    val rec = buildRecordFromItem(
                        item = parsed.item,
                        expectedTotalPagesOverride = parsed.snapshot.expectedTotalPages,
                        trustPreScanned = true,
                        fs = fs
                    )
                    if (rec != null) {
                        upsertRecord(rec, parsed.snapshot)
                        return@withContext rec
                    }
                }
            } else if (isNonEmptyRegularFile(fs, probedContainer) &&
                ArchiveDocumentEngine.isSupportedArchiveFileName(probedContainer.name)
            ) {
                val scanned = runCatching {
                    ArchiveDocumentEngine.scanArchiveFile(
                        archivePath = probedContainer,
                        coverRootDir = archiveCoverRootDirProvider(),
                        preferredTitle = titleTypeProvider(),
                        fs = fs
                    )
                }.getOrNull()
                if (scanned != null) {
                    val rec = buildRecordFromItem(
                        item = scanned.first,
                        expectedTotalPagesOverride = scanned.second.expectedTotalPages,
                        trustPreScanned = true,
                        fs = fs
                    )
                    if (rec != null) {
                        upsertRecord(rec, scanned.second)
                        return@withContext rec
                    }
                }
            }
        }
        null
    }

    fun onPageDownloaded(
        galleryId: Int,
        folder: Path,
        pageNumberOneBased: Int,
        pagePath: Path,
        expectedTotalPages: Int
    ) {
        if (galleryId <= 0 || pageNumberOneBased <= 0) return
        val pageSizeBytes = runCatching { fs.metadataOrNull(pagePath) }
            .getOrNull()
            ?.takeIf { it.isRegularFile }
            ?.size
            ?.takeIf { it > 0L }
            ?: return
        val folderPath = folder.toString()
        val folderName = folder.name
        val folderMtimeSec = (PlatformFs.lastModifiedMillis(folder) / 1000L).coerceAtLeast(0L)
        val nomediaCandidate = folder / ".nomedia"
        val nomediaOnDisk = nomediaCandidate.takeIf { isNonEmptyRegularFile(fs, it) }
        val nomediaMtimeSecDisk = nomediaOnDisk?.let { (PlatformFs.lastModifiedMillis(it) / 1000L).coerceAtLeast(0L) } ?: 0L
        val titleType = titleTypeProvider()
        stateLock.withLock {
            val currentMap = _records.value
            val prev = currentMap[galleryId]
            val alreadyHadPage = prev?.pageFilesByNumber?.containsKey(pageNumberOneBased) == true
            val nextPages = if (prev != null) {
                LinkedHashMap(prev.pageFilesByNumber).apply { put(pageNumberOneBased, pagePath) }
            } else {
                linkedMapOf(pageNumberOneBased to pagePath)
            }
            val nomedia = prev?.nomediaFile ?: nomediaOnDisk
            val cover = nextPages[1]?.takeIf { isNonEmptyRegularFile(fs, it) }
                ?: prev?.coverFile?.takeIf { isNonEmptyRegularFile(fs, it) }
                ?: pagePath
            val total = maxOf(expectedTotalPages, prev?.expectedTotalPages ?: 0, nextPages.size)
            val sortedPages = nextPages.entries.sortedBy { it.key }
            val pageNumsArr = IntArray(sortedPages.size)
            val pageRelNames = ArrayList<String>(sortedPages.size)
            for (i in sortedPages.indices) {
                pageNumsArr[i] = sortedPages[i].key
                pageRelNames.add(sortedPages[i].value.name)
            }
            val prevSnap = snapshotByPath[folderPath]
            val prevItem = prev?.localGalleryItem
            val nextTotalBytes = (prevSnap?.totalSizeBytes ?: prevItem?.totalSizeBytes ?: 0L) +
                if (alreadyHadPage) 0L else pageSizeBytes
            val updatedSnap = if (prevSnap != null) {
                prevSnap.copy(
                    dirMtimeSec = maxOf(folderMtimeSec, prevSnap.dirMtimeSec),
                    nomediaMtimeSec = maxOf(nomediaMtimeSecDisk, prevSnap.nomediaMtimeSec),
                    galleryId = galleryId,
                    expectedTotalPages = total,
                    hasNomediaMetadata = prevSnap.hasNomediaMetadata || nomedia != null,
                    coverRelativeName = cover.name,
                    pageNumbers = pageNumsArr,
                    pageRelativeNames = pageRelNames,
                    totalSizeBytes = nextTotalBytes
                )
            } else {
                val prevDetail = prevItem?.detail
                LocalLibrarySnapshotEntry(
                    dirPath = folderPath,
                    dirMtimeSec = folderMtimeSec,
                    nomediaMtimeSec = nomediaMtimeSecDisk,
                    galleryId = galleryId,
                    mediaId = prevDetail?.mediaId ?: 0,
                    uploadDateMillis = prevDetail?.uploadDateMillis ?: 0L,
                    favoriteCount = prevDetail?.favoriteCount ?: 0,
                    expectedTotalPages = total,
                    hasNomediaMetadata = nomedia != null,
                    titlePretty = prevDetail?.titlePretty?.ifBlank { folderName }
                        ?: prevItem?.title?.ifBlank { folderName }
                        ?: folderName,
                    titleEnglish = prevDetail?.titleEnglish?.ifBlank { folderName } ?: folderName,
                    titleJapanese = prevDetail?.titleJapanese.orEmpty(),
                    coverRelativeName = cover.name,
                    pageNumbers = pageNumsArr,
                    pageRelativeNames = pageRelNames,
                    tags = prevItem?.tags ?: prevDetail?.tags ?: TagList(),
                    totalSizeBytes = nextTotalBytes
                )
            }
            val updatedItem = updatedSnap.toLocalGalleryItem(titleType)
            val updated = LocalGalleryRecord(
                galleryId = galleryId,
                directory = folder,
                nomediaFile = nomedia,
                coverFile = cover,
                pageFilesByNumber = nextPages,
                expectedTotalPages = total,
                localGalleryItem = updatedItem
            )
            val nextMap = HashMap(currentMap)
            nextMap[galleryId] = updated
            snapshotByPath[folderPath] = updatedSnap
            if (!hasHydratedFromSnapshot) {
                deletedPathsBeforeHydration.remove(folderPath)
                deletedIdsBeforeHydration.remove(galleryId)
            }
            if (scanInProgress) {
                deletedPathsDuringScan.remove(folderPath)
                deletedIdsDuringScan.remove(galleryId)
                val iter = upsertedDuringScan.entries.iterator()
                while (iter.hasNext()) {
                    if (iter.next().value.first.id == galleryId) iter.remove()
                }
                upsertedDuringScan[folderPath] = updatedItem to updatedSnap
            }
            val prevItems = _items.value
            val updatedItems = ArrayList<LocalGalleryItem>(prevItems.size + 1)
            var replaced = false
            for (existing in prevItems) {
                if ((existing.id > 0 && existing.id == galleryId) || existing.folderPath == folderPath) {
                    if (!replaced) {
                        updatedItems.add(updatedItem)
                        replaced = true
                    }
                } else {
                    updatedItems.add(existing)
                }
            }
            if (!replaced) updatedItems.add(updatedItem)
            _records.value = nextMap
            if (galleryId !in _downloadedIds.value) {
                _downloadedIds.value = nextMap.keys.toSet()
            }
            val coverPath = cover.toString()
            if (_coverPathsById.value[galleryId] != coverPath) {
                val nextCovers = HashMap(_coverPathsById.value)
                nextCovers[galleryId] = coverPath
                _coverPathsById.value = nextCovers
            }
            _items.value = updatedItems
            _itemCount.value = updatedItems.size
            mutationVersion++
        }
    }

    fun onGalleryDownloadCompleted(galleryId: Int, folder: Path, detailOverride: GalleryDetail? = null) {
        if (galleryId <= 0) return
        scanner.invalidateCache(folder.toString())
        val isArchiveFile = runCatching { fs.metadataOrNull(folder)?.isRegularFile == true }.getOrDefault(false) &&
            ArchiveDocumentEngine.isSupportedArchiveFileName(folder.name)
        val parsedPair: Pair<LocalGalleryItem, LocalLibrarySnapshotEntry>? = if (isArchiveFile) {
            val basePair = runCatching {
                ArchiveDocumentEngine.scanArchiveFile(
                    archivePath = folder,
                    coverRootDir = archiveCoverRootDirProvider(),
                    preferredTitle = titleTypeProvider(),
                    fs = fs
                )
            }.getOrNull()
            if (basePair != null && detailOverride != null) {
                ArchiveDocumentEngine.enrichSnapshotWithDetail(
                    snapshot = basePair.second,
                    detail = detailOverride,
                    preferredTitle = titleTypeProvider()
                )
            } else {
                basePair
            }
        } else {
            runCatching {
                scanner.parseLocalFolderDetailed(folder, titleTypeProvider())
            }.getOrNull()?.let { it.item to it.snapshot }
        }
        val (item, snap) = parsedPair ?: return
        val rec = buildRecordFromItem(
            item = item,
            expectedTotalPagesOverride = snap.expectedTotalPages,
            trustPreScanned = true,
            fs = fs
        ) ?: return
        upsertRecord(rec, snap)
    }

    fun onGalleryDeleted(galleryId: Int, folderPath: String? = null) {
        onGalleriesDeletedBatch(listOf(galleryId to folderPath))
    }

    fun onGalleriesDeletedBatch(targets: List<Pair<Int, String?>>) {
        if (targets.isEmpty()) return
        val outcome = stateLock.withLock {
            val currentMap = _records.value
            val currentItems = _items.value
            val idsToRemove = HashSet<Int>(targets.size * 2)
            val pathsToRemove = HashSet<String>(targets.size * 2)
            val tombstoneIds = HashSet<Int>(targets.size * 2)
            val tombstonePaths = HashSet<String>(targets.size * 2)
            for ((galleryId, folderPath) in targets) {
                val targetId = if (galleryId > 0) {
                    galleryId
                } else if (!folderPath.isNullOrBlank()) {
                    currentMap.values.firstOrNull { it.directory.toString() == folderPath }?.galleryId ?: -1
                } else {
                    -1
                }
                val removedRec = if (targetId > 0) currentMap[targetId] else null
                val targetDirPath = folderPath?.takeIf { it.isNotBlank() } ?: removedRec?.directory?.toString()
                if (targetId > 0) tombstoneIds.add(targetId)
                if (targetDirPath != null) tombstonePaths.add(targetDirPath)
                val presentInItems = currentItems.any { item ->
                    (targetId > 0 && item.id == targetId) || (targetDirPath != null && item.folderPath == targetDirPath)
                }
                if (removedRec == null &&
                    !presentInItems &&
                    (targetDirPath == null || !snapshotByPath.containsKey(targetDirPath))
                ) {
                    continue
                }
                if (targetId > 0) idsToRemove.add(targetId)
                if (targetDirPath != null) pathsToRemove.add(targetDirPath)
            }
            if (scanInProgress) {
                for (path in tombstonePaths) {
                    deletedPathsDuringScan.add(path)
                    upsertedDuringScan.remove(path)
                }
                if (tombstoneIds.isNotEmpty()) {
                    deletedIdsDuringScan.addAll(tombstoneIds)
                    val iter = upsertedDuringScan.entries.iterator()
                    while (iter.hasNext()) {
                        if (iter.next().value.first.id in tombstoneIds) iter.remove()
                    }
                }
            }
            if (!hasHydratedFromSnapshot) {
                deletedPathsBeforeHydration.addAll(tombstonePaths)
                deletedIdsBeforeHydration.addAll(tombstoneIds)
            }
            if (idsToRemove.isEmpty() && pathsToRemove.isEmpty()) {
                return
            }
            val nextMap = HashMap(currentMap)
            for (tid in idsToRemove) {
                nextMap.remove(tid)
            }
            for (path in pathsToRemove) {
                snapshotByPath.remove(path)
            }
            val updatedItems = currentItems.filterNot { item ->
                (item.id > 0 && item.id in idsToRemove) || item.folderPath in pathsToRemove
            }
            _records.value = nextMap
            _downloadedIds.value = nextMap.keys.toSet()
            if (idsToRemove.isNotEmpty()) {
                val curCovers = _coverPathsById.value
                var anyCover = false
                for (tid in idsToRemove) {
                    if (curCovers.containsKey(tid)) {
                        anyCover = true
                        break
                    }
                }
                if (anyCover) {
                    val nextCovers = HashMap(curCovers)
                    for (tid in idsToRemove) nextCovers.remove(tid)
                    _coverPathsById.value = nextCovers
                }
            }
            _items.value = updatedItems
            _itemCount.value = updatedItems.size
            mutationVersion++
            Triple(updatedItems, snapshotByPath.values.toList(), pathsToRemove.toList())
        }
        val (nextItems, nextEntries, removedPaths) = outcome
        for (removedPath in removedPaths) {
            if (ArchiveDocumentEngine.isSupportedArchiveFileName(removedPath)) {
                ArchiveDocumentEngine.closeSessionsSync(removedPath)
            }
        }
        runCatching { onItemsChanged(nextItems) }
        persistSnapshotAsync(nextEntries, debounceMs = SNAPSHOT_DELETE_DEBOUNCE_MS)
    }

    fun enrichArchiveWithDetail(archivePath: String, detail: GalleryDetail) {
        if (archivePath.isBlank() || detail.id <= 0) return
        val existingSnap = stateLock.withLock { snapshotByPath[archivePath] } ?: return
        val (enrichedItem, enrichedSnap) = ArchiveDocumentEngine.enrichSnapshotWithDetail(
            snapshot = existingSnap,
            detail = detail,
            preferredTitle = titleTypeProvider()
        )
        val rec = buildRecordFromItem(
            item = enrichedItem,
            expectedTotalPagesOverride = enrichedSnap.expectedTotalPages,
            trustPreScanned = true,
            fs = fs
        )
        if (rec != null) {
            upsertRecord(rec, enrichedSnap)
        } else {
            val nextEntries = stateLock.withLock {
                snapshotByPath[archivePath] = enrichedSnap
                val updatedItems = _items.value.map {
                    if (it.folderPath == archivePath) enrichedItem else it
                }
                _items.value = updatedItems
                mutationVersion++
                snapshotByPath.values.toList()
            }
            persistSnapshotAsync(nextEntries)
        }
    }

    fun onSavePathChanged() {
        invalidateStorageCaches()
        stateLock.withLock {
            hasCompletedInitialScan = false
        }
        rescanAsync(forceFullVerify = false)
    }

    fun reapplyTitleType(titleType: TitleType) {
        repeat(2) {
            val (entries, startVer) = stateLock.withLock {
                if (snapshotByPath.isEmpty()) return
                snapshotByPath.values.toList() to mutationVersion
            }
            val rebuiltItems = ArrayList<LocalGalleryItem>(entries.size)
            for (entry in entries) {
                rebuiltItems.add(entry.toLocalGalleryItem(titleType))
            }
            val rebuiltRecords = buildRecordsMap(rebuiltItems, entries, trustPreScanned = true)
            val applied = stateLock.withLock {
                if (mutationVersion != startVer) {
                    false
                } else {
                    _records.value = rebuiltRecords
                    _downloadedIds.value = rebuiltRecords.keys.toSet()
                    _coverPathsById.value = buildCoverPathsMap(rebuiltRecords)
                    _items.value = rebuiltItems
                    _itemCount.value = rebuiltItems.size
                    mutationVersion++
                    true
                }
            }
            if (applied) {
                runCatching { onItemsChanged(rebuiltItems) }
                return
            }
        }
    }

    private fun upsertRecord(record: LocalGalleryRecord, snapshotEntry: LocalLibrarySnapshotEntry?) {
        val (nextItems, nextEntries) = stateLock.withLock {
            val nextMap = HashMap(_records.value)
            nextMap[record.galleryId] = record
            if (snapshotEntry != null) {
                if (record.galleryId > 0) {
                    val iter = snapshotByPath.entries.iterator()
                    while (iter.hasNext()) {
                        val existingEntry = iter.next()
                        if (existingEntry.value.galleryId == record.galleryId && existingEntry.key != snapshotEntry.dirPath) {
                            iter.remove()
                        }
                    }
                }
                snapshotByPath[snapshotEntry.dirPath] = snapshotEntry
            }
            if (!hasHydratedFromSnapshot) {
                if (snapshotEntry != null) deletedPathsBeforeHydration.remove(snapshotEntry.dirPath)
                if (record.galleryId > 0) deletedIdsBeforeHydration.remove(record.galleryId)
            }
            val item = record.localGalleryItem
            if (scanInProgress && item != null && snapshotEntry != null) {
                deletedPathsDuringScan.remove(snapshotEntry.dirPath)
                if (record.galleryId > 0) {
                    deletedIdsDuringScan.remove(record.galleryId)
                    val iter = upsertedDuringScan.entries.iterator()
                    while (iter.hasNext()) {
                        if (iter.next().value.first.id == record.galleryId) iter.remove()
                    }
                }
                upsertedDuringScan[snapshotEntry.dirPath] = item to snapshotEntry
            }
            val updatedItems = if (item != null) {
                val prev = _items.value
                val out = ArrayList<LocalGalleryItem>(prev.size + 1)
                var replaced = false
                for (existing in prev) {
                    if ((item.id > 0 && existing.id == item.id) || existing.folderPath == item.folderPath) {
                        if (!replaced) {
                            out.add(item)
                            replaced = true
                        }
                    } else {
                        out.add(existing)
                    }
                }
                if (!replaced) out.add(item)
                out
            } else {
                _items.value
            }
            _records.value = nextMap
            _downloadedIds.value = nextMap.keys.toSet()
            val coverPath = record.coverFile?.toString() ?: record.archivePageUrisByNumber[1].orEmpty()
            if (_coverPathsById.value[record.galleryId] != coverPath) {
                val nextCovers = HashMap(_coverPathsById.value)
                nextCovers[record.galleryId] = coverPath
                _coverPathsById.value = nextCovers
            }
            _items.value = updatedItems
            _itemCount.value = updatedItems.size
            _hasHydratedOrScanned.value = true
            mutationVersion++
            updatedItems to snapshotByPath.values.toList()
        }
        runCatching { onItemsChanged(nextItems) }
        persistSnapshotAsync(nextEntries)
    }

    private suspend fun persistSnapshotSerialized(
        store: LocalLibrarySnapshotStore,
        entries: List<LocalLibrarySnapshotEntry>,
        generation: Long
    ) = withContext(Dispatchers.IO + NonCancellable) {
        snapshotPersistMutex.withLock {
            if (generation < currentPersistGeneration()) return@withLock
            try {
                store.saveEntries(entries)
            } catch (t: Throwable) {
                MetaLog.w("LocalLibrary: persistSnapshotSerialized failed", t)
            }
            val bytes = runCatching { store.snapshotFileSizeBytes() }.getOrDefault(0L)
            _diagnostics.value = _diagnostics.value.copy(
                snapshotEntryCount = entries.size,
                snapshotFileBytes = bytes
            )
        }
    }

    private fun persistSnapshotAsync(entries: List<LocalLibrarySnapshotEntry>, debounceMs: Long = 0L) {
        val store = snapshotStore ?: return
        val gen = nextPersistGeneration()
        scope.launch {
            if (debounceMs > 0L) {
                delay(debounceMs)
                if (gen < currentPersistGeneration()) return@launch
            }
            persistSnapshotSerialized(store, entries, gen)
        }
    }

    private fun buildRecordsMap(
        items: List<LocalGalleryItem>,
        entries: List<LocalLibrarySnapshotEntry>,
        trustPreScanned: Boolean
    ): HashMap<Int, LocalGalleryRecord> {
        val expectedByPath = HashMap<String, Int>(entries.size * 2)
        for (e in entries) {
            expectedByPath[e.dirPath] = e.expectedTotalPages
        }
        val rebuilt = HashMap<Int, LocalGalleryRecord>(items.size * 2)
        for (item in items) {
            val expectedOverride = expectedByPath[item.folderPath] ?: 0
            val rec = buildRecordFromItem(
                item = item,
                expectedTotalPagesOverride = expectedOverride,
                trustPreScanned = trustPreScanned,
                fs = fs
            ) ?: continue
            val existing = rebuilt[rec.galleryId]
            if (existing == null || rec.downloadedPageCount > existing.downloadedPageCount) {
                rebuilt[rec.galleryId] = rec
            }
        }
        return rebuilt
    }

    companion object {
        private const val SNAPSHOT_DELETE_DEBOUNCE_MS: Long = 250L

        internal fun isExistingDirectory(fs: FileSystem, path: Path): Boolean {
            return runCatching { fs.metadataOrNull(path)?.isDirectory == true }.getOrDefault(false)
        }

        internal fun isNonEmptyRegularFile(fs: FileSystem, path: Path): Boolean {
            val meta = runCatching { fs.metadataOrNull(path) }.getOrNull() ?: return false
            return meta.isRegularFile && (meta.size ?: 0L) > 0L
        }

        fun buildRecordFromItem(
            item: LocalGalleryItem,
            expectedTotalPagesOverride: Int = 0,
            trustPreScanned: Boolean = false,
            fs: FileSystem = PlatformFs.fileSystem
        ): LocalGalleryRecord? {
            if (item.id <= 0) return null
            val dir = item.folderPath.toPath()
            if (item.containerFormat.isArchiveFile) {
                if (!trustPreScanned && !isNonEmptyRegularFile(fs, dir)) return null
                val archiveUris = LinkedHashMap<Int, String>(item.pageFiles.size)
                for (p in item.pageFiles) {
                    val uri = p.localPath?.takeIf { it.isNotBlank() } ?: p.imageUrl.takeIf { it.isNotBlank() } ?: continue
                    archiveUris[p.index + 1] = uri
                }
                if (archiveUris.isEmpty()) return null
                val expectedTotal = maxOf(expectedTotalPagesOverride, item.detail?.pageCount ?: 0, archiveUris.size)
                val coverFile = item.coverFilePath
                    .takeIf { it.isNotBlank() && !ArchivePageUri.isArchiveUri(it) }
                    ?.toPath()
                    ?.takeIf { trustPreScanned || isNonEmptyRegularFile(fs, it) }
                return LocalGalleryRecord(
                    galleryId = item.id,
                    directory = dir,
                    nomediaFile = null,
                    coverFile = coverFile,
                    pageFilesByNumber = emptyMap(),
                    expectedTotalPages = expectedTotal,
                    localGalleryItem = item,
                    archivePageUrisByNumber = archiveUris
                )
            }
            if (!trustPreScanned && !isExistingDirectory(fs, dir)) return null
            val pageMap = LinkedHashMap<Int, Path>(item.pageFiles.size)
            var maxPageNum = 0
            for (p in item.pageFiles) {
                val pathStr = p.localPath?.takeIf { it.isNotBlank() } ?: continue
                if (ArchivePageUri.isArchiveUri(pathStr)) continue
                val pagePath = pathStr.toPath()
                if (!trustPreScanned && !isNonEmptyRegularFile(fs, pagePath)) continue
                val parsedNum = LocalLibraryScanner.parsePageFileNameFast(pagePath.name)
                val pageNum = if (parsedNum > 0) parsedNum else p.index + 1
                pageMap[pageNum] = pagePath
                if (pageNum > maxPageNum) maxPageNum = pageNum
            }
            if (pageMap.isEmpty()) return null
            val nomediaCandidate = dir / ".nomedia"
            val nomediaFile = if (trustPreScanned) {
                if (item.hasNomediaMetadata) nomediaCandidate else null
            } else {
                nomediaCandidate.takeIf { isNonEmptyRegularFile(fs, it) }
            }
            val nomediaNumPages = if (trustPreScanned) {
                expectedTotalPagesOverride
            } else {
                maxOf(expectedTotalPagesOverride, readNomediaNumPages(nomediaFile, fs))
            }
            val expectedTotal = maxOf(nomediaNumPages, item.detail?.pageCount ?: 0, maxPageNum, pageMap.size)
            val coverCandidate = pageMap[1]
                ?: item.coverFilePath.takeIf { it.isNotBlank() && !ArchivePageUri.isArchiveUri(it) }?.toPath()?.let { candidate ->
                    if (trustPreScanned || isNonEmptyRegularFile(fs, candidate)) candidate else null
                }
                ?: pageMap.values.firstOrNull()
            return LocalGalleryRecord(
                galleryId = item.id,
                directory = dir,
                nomediaFile = nomediaFile,
                coverFile = coverCandidate,
                pageFilesByNumber = pageMap,
                expectedTotalPages = expectedTotal,
                localGalleryItem = item
            )
        }

        fun mergeLocalPagesIntoDetail(
            base: GalleryDetail,
            record: LocalGalleryRecord,
            fs: FileSystem = PlatformFs.fileSystem,
            verifyFilesOnDisk: Boolean = false
        ): GalleryDetail {
            val archiveUris = record.archivePageUrisByNumber
            if (archiveUris.isNotEmpty()) {
                if (verifyFilesOnDisk && !isNonEmptyRegularFile(fs, record.directory)) {
                    return base
                }
                val archivePages = record.localGalleryItem?.detail?.pages.orEmpty()
                val mergedPages = if (base.pages.isNotEmpty() && base.pages.size == archiveUris.size) {
                    base.pages.map { page ->
                        val pageNum = page.index + 1
                        val uri = archiveUris[pageNum]
                        val archPage = archivePages.getOrNull(page.index)
                        val nextW = if (page.width > 0) page.width else (archPage?.width ?: 0)
                        val nextH = if (page.height > 0) page.height else (archPage?.height ?: 0)
                        if (uri != null) {
                            page.copy(imageUrl = uri, thumbUrl = uri, localPath = uri, width = nextW, height = nextH)
                        } else {
                            page
                        }
                    }
                } else if (archivePages.isNotEmpty()) {
                    archivePages
                } else {
                    base.pages
                }
                val localCoverPath = record.coverFile
                    ?.takeIf { !verifyFilesOnDisk || isNonEmptyRegularFile(fs, it) }
                    ?.toString()
                    ?: archiveUris[1]
                val resolvedTags = if (!base.tags.isEmpty()) {
                    base.tags
                } else {
                    record.localGalleryItem?.tags ?: base.tags
                }
                return base.copy(
                    coverUrl = localCoverPath ?: base.coverUrl,
                    thumbnailUrl = localCoverPath ?: base.thumbnailUrl,
                    pages = mergedPages,
                    pageCount = maxOf(base.pageCount, mergedPages.size, record.expectedTotalPages),
                    tags = resolvedTags,
                    isLocal = true,
                    localFolderPath = record.directory.toString()
                )
            }
            val localPages = record.pageFilesByNumber
            if (localPages.isEmpty()) return base
            val localDimsByPageNum: Map<Int, Pair<Int, Int>> = record.localGalleryItem?.pageFiles
                ?.let { pList ->
                    val map = HashMap<Int, Pair<Int, Int>>(pList.size * 2)
                    for (lp in pList) {
                        if (lp.width > 0 && lp.height > 0) {
                            val relName = lp.localPath?.takeIf { it.isNotBlank() }?.toPath()?.name.orEmpty()
                            val pNum = LocalLibraryScanner.parsePageFileNameFast(relName).let { if (it > 0) it else lp.index + 1 }
                            map[pNum] = lp.width to lp.height
                        }
                    }
                    map
                }
                .orEmpty()
            val mergedPages: List<Page> = if (base.pages.isNotEmpty()) {
                base.pages.map { page ->
                    val pageNum = page.index + 1
                    val candidate = localPages[pageNum]
                    val localPath = if (candidate != null && (!verifyFilesOnDisk || isNonEmptyRegularFile(fs, candidate))) {
                        candidate
                    } else {
                        null
                    }
                    val fallbackDims = if (page.width <= 0 || page.height <= 0) localDimsByPageNum[pageNum] else null
                    val nextW = fallbackDims?.first ?: page.width
                    val nextH = fallbackDims?.second ?: page.height
                    if (localPath != null) {
                        page.copy(localPath = localPath.toString(), width = nextW, height = nextH)
                    } else if (fallbackDims != null) {
                        page.copy(width = nextW, height = nextH)
                    } else {
                        page
                    }
                }
            } else {
                record.localGalleryItem?.detail?.pages.orEmpty()
            }
            val localCoverPath = record.coverFile
                ?.takeIf { !verifyFilesOnDisk || isNonEmptyRegularFile(fs, it) }
                ?.toString()
            val allPagesLocal = mergedPages.isNotEmpty() && mergedPages.all { !it.localPath.isNullOrBlank() }
            val resolvedTags = if (!base.tags.isEmpty()) {
                base.tags
            } else {
                record.localGalleryItem?.tags ?: base.tags
            }
            return base.copy(
                coverUrl = localCoverPath ?: base.coverUrl,
                thumbnailUrl = localCoverPath ?: base.thumbnailUrl,
                pages = mergedPages,
                pageCount = maxOf(base.pageCount, mergedPages.size, record.expectedTotalPages),
                tags = resolvedTags,
                isLocal = allPagesLocal || record.isComplete,
                localFolderPath = record.directory.toString()
            )
        }

        private fun buildCoverPathsMap(records: Map<Int, LocalGalleryRecord>): Map<Int, String> {
            if (records.isEmpty()) return emptyMap()
            val out = HashMap<Int, String>(records.size * 2)
            for ((id, rec) in records) {
                out[id] = rec.coverFile?.toString() ?: rec.archivePageUrisByNumber[1].orEmpty()
            }
            return out
        }

        private fun readNomediaNumPages(nomediaPath: Path?, fs: FileSystem): Int {
            if (nomediaPath == null || !isNonEmptyRegularFile(fs, nomediaPath)) return 0
            return runCatching {
                val text = fs.read(nomediaPath) { readUtf8() }
                val obj = MetaJson.parseObjectOrNull(text) ?: return@runCatching 0
                val fromNumPages = obj.optInt("num_pages", 0)
                if (fromNumPages > 0) {
                    fromNumPages
                } else {
                    obj.optObject("images")?.optArray("pages")?.size ?: 0
                }
            }.getOrDefault(0)
        }
    }
}
