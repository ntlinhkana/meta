package com.kana.meta.data.storage

import androidx.compose.runtime.Immutable
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.Page
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.util.MetaJson
import com.kana.meta.core.util.optArray
import com.kana.meta.core.util.optInt
import com.kana.meta.core.util.optObject
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.withLock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import kotlin.concurrent.Volatile

@Immutable
data class LocalGalleryRecord(
    val galleryId: Int,
    val directory: Path,
    val nomediaFile: Path?,
    val coverFile: Path?,
    val pageFilesByNumber: Map<Int, Path>,
    val expectedTotalPages: Int,
    val localGalleryItem: LocalGalleryItem? = null
) {
    val downloadedPageCount: Int
        get() = pageFilesByNumber.size

    val isComplete: Boolean
        get() = expectedTotalPages > 0 && pageFilesByNumber.size >= expectedTotalPages

    val isPartial: Boolean
        get() = pageFilesByNumber.isNotEmpty() && !isComplete
}

class LocalLibraryIndex(
    private val downloadDirsProvider: () -> List<Path>,
    private val findFolderById: (Int) -> Path?,
    private val scanner: LocalLibraryScanner,
    private val titleTypeProvider: () -> TitleType,
    private val snapshotStore: LocalLibrarySnapshotStore? = null,
    private val invalidateStorageCaches: () -> Unit = {},
    private val onItemsChanged: (List<LocalGalleryItem>) -> Unit = {},
    private val fs: FileSystem = PlatformFs.fileSystem,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    constructor(
        storageTree: StorageTree,
        scanner: LocalLibraryScanner,
        settingsStore: SettingsStore,
        snapshotStore: LocalLibrarySnapshotStore? = null,
        onItemsChanged: (List<LocalGalleryItem>) -> Unit = {}
    ) : this(
        downloadDirsProvider = { storageTree.resolveDownloadDirs() },
        findFolderById = { id -> storageTree.findGalleryFolder(id) },
        scanner = scanner,
        titleTypeProvider = { settingsStore.current.titleType },
        snapshotStore = snapshotStore,
        invalidateStorageCaches = {
            storageTree.invalidateDirectoryCache()
            scanner.invalidateCache()
        },
        onItemsChanged = onItemsChanged
    )

    private val stateLock = PlatformLock()

    private val _records = MutableStateFlow<Map<Int, LocalGalleryRecord>>(emptyMap())
    val records: StateFlow<Map<Int, LocalGalleryRecord>> = _records.asStateFlow()

    private val _downloadedIds = MutableStateFlow<Set<Int>>(emptySet())
    val downloadedIds: StateFlow<Set<Int>> = _downloadedIds.asStateFlow()

    private val _items = MutableStateFlow<List<LocalGalleryItem>>(emptyList())
    val items: StateFlow<List<LocalGalleryItem>> = _items.asStateFlow()

    private val _hasHydratedOrScanned = MutableStateFlow(false)
    val hasHydratedOrScanned: StateFlow<Boolean> = _hasHydratedOrScanned.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private var snapshotByPath: LinkedHashMap<String, LocalLibrarySnapshotEntry> = LinkedHashMap()

    @Volatile
    private var hasHydratedFromSnapshot: Boolean = false

    @Volatile
    private var hasCompletedInitialScan: Boolean = false

    @Volatile
    private var activeScanJob: Job? = null

    fun currentSnapshotMap(): Map<String, LocalLibrarySnapshotEntry> {
        return stateLock.withLock {
            HashMap(snapshotByPath)
        }
    }

    fun warmUpAsync() {
        stateLock.withLock {
            if (hasCompletedInitialScan || activeScanJob?.isActive == true) return
            activeScanJob = scope.launch {
                hydrateSnapshotIfNeeded()
                rescanInternal(forceFullVerify = false)
            }
        }
    }

    fun refreshIncrementalAsync() {
        stateLock.withLock {
            if (activeScanJob?.isActive == true) return
            activeScanJob = scope.launch {
                hydrateSnapshotIfNeeded()
                rescanInternal(forceFullVerify = false)
            }
        }
    }

    fun rescanAsync(forceFullVerify: Boolean = false) {
        stateLock.withLock {
            activeScanJob?.cancel()
            activeScanJob = scope.launch {
                hydrateSnapshotIfNeeded()
                rescanInternal(forceFullVerify = forceFullVerify)
            }
        }
    }

    suspend fun rescanNow(forceFullVerify: Boolean = true): Map<Int, LocalGalleryRecord> = withContext(Dispatchers.IO) {
        hydrateSnapshotIfNeeded()
        rescanInternal(forceFullVerify = forceFullVerify)
    }

    internal fun hydrateSnapshotNowForTest() {
        hydrateSnapshotIfNeeded()
    }

    private fun hydrateSnapshotIfNeeded() {
        if (hasHydratedFromSnapshot) return
        val store = snapshotStore ?: run {
            hasHydratedFromSnapshot = true
            return
        }
        val entries = runCatching { store.loadEntries() }.getOrDefault(emptyList())
        if (entries.isEmpty()) {
            hasHydratedFromSnapshot = true
            return
        }
        val titleType = titleTypeProvider()
        val hydratedItems = ArrayList<LocalGalleryItem>(entries.size)
        for (entry in entries) {
            hydratedItems.add(entry.toLocalGalleryItem(titleType))
        }
        val rebuiltRecords = buildRecordsMap(hydratedItems, entries, trustPreScanned = true)
        stateLock.withLock {
            if (hasHydratedFromSnapshot) return
            snapshotByPath = LinkedHashMap<String, LocalLibrarySnapshotEntry>(entries.size * 2).apply {
                for (e in entries) put(e.dirPath, e)
            }
            _records.value = rebuiltRecords
            _downloadedIds.value = rebuiltRecords.keys.toSet()
            _items.value = hydratedItems
            _hasHydratedOrScanned.value = true
            hasHydratedFromSnapshot = true
        }
        runCatching { onItemsChanged(hydratedItems) }
    }

    private suspend fun rescanInternal(forceFullVerify: Boolean): Map<Int, LocalGalleryRecord> {
        _isScanning.value = true
        try {
            val dirs = runCatching { downloadDirsProvider() }.getOrDefault(emptyList())
            val titleType = titleTypeProvider()
            val baseSnapshot = currentSnapshotMap()
            val allowProgressiveEmit = baseSnapshot.isEmpty()

            val result = runCatching {
                scanner.scanIncremental(
                    downloadDirs = dirs,
                    existingByPath = baseSnapshot,
                    preferredTitle = titleType,
                    forceFullVerify = forceFullVerify,
                    skipUnchangedMaterialization = baseSnapshot.isNotEmpty() && !forceFullVerify,
                    onBatchProgress = if (allowProgressiveEmit) {
                        { partialItems, partialEntries ->
                            applyScannedState(
                                items = partialItems,
                                entries = partialEntries,
                                markCompleted = false,
                                notifySearchIndex = false
                            )
                        }
                    } else {
                        null
                    }
                )
            }.getOrNull() ?: IncrementalScanResult(
                entries = baseSnapshot.values.toList(),
                items = _items.value,
                mutated = false,
                scannedFolderCount = 0
            )

            if (!result.mutated && baseSnapshot.isNotEmpty() && !forceFullVerify) {
                stateLock.withLock {
                    hasCompletedInitialScan = true
                    _hasHydratedOrScanned.value = true
                }
                return _records.value
            }

            val rebuilt = applyScannedState(
                items = result.items,
                entries = result.entries,
                markCompleted = true,
                notifySearchIndex = result.mutated || baseSnapshot.isEmpty() || forceFullVerify
            )

            val store = snapshotStore
            if (store != null && (result.mutated || baseSnapshot.isEmpty() || forceFullVerify)) {
                runCatching { store.saveEntries(result.entries) }
            }
            return rebuilt
        } finally {
            _isScanning.value = false
        }
    }

    private fun applyScannedState(
        items: List<LocalGalleryItem>,
        entries: List<LocalLibrarySnapshotEntry>,
        markCompleted: Boolean,
        notifySearchIndex: Boolean
    ): Map<Int, LocalGalleryRecord> {
        val rebuilt = buildRecordsMap(items, entries, trustPreScanned = true)
        stateLock.withLock {
            snapshotByPath = LinkedHashMap<String, LocalLibrarySnapshotEntry>(entries.size * 2).apply {
                for (e in entries) put(e.dirPath, e)
            }
            _records.value = rebuilt
            _downloadedIds.value = rebuilt.keys.toSet()
            _items.value = items
            _hasHydratedOrScanned.value = true
            if (markCompleted) {
                hasCompletedInitialScan = true
            }
        }
        if (notifySearchIndex) {
            runCatching { onItemsChanged(items) }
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
        val rec = _records.value[galleryId] ?: return null
        if (!isExistingDirectory(fs, rec.directory)) {
            onGalleryDeleted(galleryId, rec.directory.toString())
            return null
        }
        return rec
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
        if (existing != null) return@withContext existing
        val probedDir = runCatching { findFolderById(galleryId) }.getOrNull()
        if (probedDir != null && isExistingDirectory(fs, probedDir)) {
            val parsed = runCatching {
                scanner.parseLocalFolderDetailed(probedDir, titleTypeProvider())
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
        if (!isNonEmptyRegularFile(fs, pagePath)) return
        stateLock.withLock {
            val currentMap = _records.value
            val prev = currentMap[galleryId]
            val nextPages = if (prev != null) {
                LinkedHashMap(prev.pageFilesByNumber).apply { put(pageNumberOneBased, pagePath) }
            } else {
                linkedMapOf(pageNumberOneBased to pagePath)
            }
            val nomediaCandidate = folder / ".nomedia"
            val nomedia = prev?.nomediaFile ?: nomediaCandidate.takeIf { isNonEmptyRegularFile(fs, it) }
            val cover = prev?.coverFile?.takeIf { isNonEmptyRegularFile(fs, it) }
                ?: nextPages[1]
                ?: pagePath
            val total = maxOf(expectedTotalPages, prev?.expectedTotalPages ?: 0, nextPages.size)
            val updated = LocalGalleryRecord(
                galleryId = galleryId,
                directory = folder,
                nomediaFile = nomedia,
                coverFile = cover,
                pageFilesByNumber = nextPages,
                expectedTotalPages = total,
                localGalleryItem = prev?.localGalleryItem
            )
            val nextMap = HashMap(currentMap)
            nextMap[galleryId] = updated
            _records.value = nextMap
            if (galleryId !in _downloadedIds.value) {
                _downloadedIds.value = nextMap.keys.toSet()
            }
        }
    }

    fun onGalleryDownloadCompleted(galleryId: Int, folder: Path) {
        if (galleryId <= 0) return
        scanner.invalidateCache(folder.toString())
        val parsed = runCatching {
            scanner.parseLocalFolderDetailed(folder, titleTypeProvider())
        }.getOrNull() ?: return
        val rec = buildRecordFromItem(
            item = parsed.item,
            expectedTotalPagesOverride = parsed.snapshot.expectedTotalPages,
            trustPreScanned = true,
            fs = fs
        ) ?: return
        upsertRecord(rec, parsed.snapshot)
    }

    fun onGalleryDeleted(galleryId: Int, folderPath: String? = null) {
        val (nextItems, nextEntries) = stateLock.withLock {
            val currentMap = _records.value
            val targetId = when {
                galleryId > 0 -> galleryId
                !folderPath.isNullOrBlank() ->
                    currentMap.values.firstOrNull { it.directory.toString() == folderPath }?.galleryId ?: -1
                else -> -1
            }
            val removedRec = if (targetId > 0) currentMap[targetId] else null
            val targetDirPath = folderPath?.takeIf { it.isNotBlank() } ?: removedRec?.directory?.toString()
            if (removedRec == null && (targetDirPath == null || !snapshotByPath.containsKey(targetDirPath))) {
                return
            }
            val nextMap = HashMap(currentMap)
            if (targetId > 0) {
                nextMap.remove(targetId)
            }
            if (targetDirPath != null) {
                snapshotByPath.remove(targetDirPath)
            }
            val updatedItems = _items.value.filterNot { item ->
                (targetId > 0 && item.id == targetId) ||
                    (targetDirPath != null && item.folderPath == targetDirPath)
            }
            _records.value = nextMap
            _downloadedIds.value = nextMap.keys.toSet()
            _items.value = updatedItems
            updatedItems to snapshotByPath.values.toList()
        }
        runCatching { onItemsChanged(nextItems) }
        persistSnapshotAsync(nextEntries)
    }

    fun onSavePathChanged() {
        invalidateStorageCaches()
        stateLock.withLock {
            hasCompletedInitialScan = false
        }
        rescanAsync(forceFullVerify = false)
    }

    fun reapplyTitleType(titleType: TitleType) {
        val entries = stateLock.withLock {
            if (snapshotByPath.isEmpty()) return
            snapshotByPath.values.toList()
        }
        val rebuiltItems = ArrayList<LocalGalleryItem>(entries.size)
        for (entry in entries) {
            rebuiltItems.add(entry.toLocalGalleryItem(titleType))
        }
        applyScannedState(
            items = rebuiltItems,
            entries = entries,
            markCompleted = hasCompletedInitialScan,
            notifySearchIndex = true
        )
    }

    private fun upsertRecord(record: LocalGalleryRecord, snapshotEntry: LocalLibrarySnapshotEntry?) {
        val (nextItems, nextEntries) = stateLock.withLock {
            val nextMap = HashMap(_records.value)
            nextMap[record.galleryId] = record
            if (snapshotEntry != null) {
                snapshotByPath[snapshotEntry.dirPath] = snapshotEntry
            }
            val item = record.localGalleryItem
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
            _items.value = updatedItems
            _hasHydratedOrScanned.value = true
            updatedItems to snapshotByPath.values.toList()
        }
        runCatching { onItemsChanged(nextItems) }
        persistSnapshotAsync(nextEntries)
    }

    private fun persistSnapshotAsync(entries: List<LocalLibrarySnapshotEntry>) {
        val store = snapshotStore ?: return
        scope.launch {
            runCatching { store.saveEntries(entries) }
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
            if (!trustPreScanned && !isExistingDirectory(fs, dir)) return null
            val pageMap = LinkedHashMap<Int, Path>(item.pageFiles.size)
            var maxPageNum = 0
            for (p in item.pageFiles) {
                val pathStr = p.localPath?.takeIf { it.isNotBlank() } ?: continue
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
                ?: item.coverFilePath.takeIf { it.isNotBlank() }?.toPath()?.let { candidate ->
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
            fs: FileSystem = PlatformFs.fileSystem
        ): GalleryDetail {
            val localPages = record.pageFilesByNumber
            if (localPages.isEmpty()) return base
            val mergedPages: List<Page> = if (base.pages.isNotEmpty()) {
                base.pages.map { page ->
                    val pageNum = page.index + 1
                    val localPath = localPages[pageNum]?.takeIf { isNonEmptyRegularFile(fs, it) }
                    if (localPath != null) {
                        page.copy(localPath = localPath.toString())
                    } else {
                        page
                    }
                }
            } else {
                record.localGalleryItem?.detail?.pages.orEmpty()
            }
            val localCoverPath = record.coverFile
                ?.takeIf { isNonEmptyRegularFile(fs, it) }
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
