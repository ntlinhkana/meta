package com.kana.meta.data.storage

import androidx.compose.runtime.Immutable
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.Page
import com.kana.meta.core.model.TitleType
import com.kana.meta.data.prefs.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets

@Immutable
data class LocalGalleryRecord(
    val galleryId: Int,
    val directory: File,
    val nomediaFile: File?,
    val coverFile: File?,
    val pageFilesByNumber: Map<Int, File>,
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
    private val downloadDirsProvider: () -> List<File>,
    private val findFolderById: (Int) -> File?,
    private val scanner: LocalLibraryScanner,
    private val titleTypeProvider: () -> TitleType,
    private val invalidateStorageCaches: () -> Unit = {},
    private val onItemsChanged: (List<LocalGalleryItem>) -> Unit = {},
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    constructor(
        storageTree: StorageTree,
        scanner: LocalLibraryScanner,
        settingsStore: SettingsStore,
        onItemsChanged: (List<LocalGalleryItem>) -> Unit = {}
    ) : this(
        downloadDirsProvider = { storageTree.resolveDownloadDirs() },
        findFolderById = { id -> storageTree.findGalleryFolder(id) },
        scanner = scanner,
        titleTypeProvider = { settingsStore.current.titleType },
        invalidateStorageCaches = {
            storageTree.invalidateDirectoryCache()
            scanner.invalidateCache()
        },
        onItemsChanged = onItemsChanged
    )

    private val stateLock = Any()

    private val _records = MutableStateFlow<Map<Int, LocalGalleryRecord>>(emptyMap())
    val records: StateFlow<Map<Int, LocalGalleryRecord>> = _records.asStateFlow()

    private val _downloadedIds = MutableStateFlow<Set<Int>>(emptySet())
    val downloadedIds: StateFlow<Set<Int>> = _downloadedIds.asStateFlow()

    @Volatile
    private var hasCompletedInitialScan: Boolean = false

    @Volatile
    private var activeScanJob: Job? = null

    fun warmUpAsync() {
        synchronized(stateLock) {
            if (hasCompletedInitialScan || activeScanJob?.isActive == true) return
            activeScanJob = scope.launch {
                rescanInternal()
            }
        }
    }

    fun rescanAsync() {
        synchronized(stateLock) {
            activeScanJob?.cancel()
            activeScanJob = scope.launch {
                rescanInternal()
            }
        }
    }

    suspend fun rescanNow(): Map<Int, LocalGalleryRecord> = withContext(Dispatchers.IO) {
        rescanInternal()
    }

    private suspend fun rescanInternal(): Map<Int, LocalGalleryRecord> {
        val dirs = runCatching { downloadDirsProvider() }.getOrDefault(emptyList())
        val items = runCatching {
            scanner.scanDirectories(dirs, titleTypeProvider())
        }.getOrDefault(emptyList())
        val rebuilt = HashMap<Int, LocalGalleryRecord>(items.size)
        for (item in items) {
            val rec = buildRecordFromItem(item) ?: continue
            val existing = rebuilt[rec.galleryId]
            if (existing == null || rec.downloadedPageCount > existing.downloadedPageCount) {
                rebuilt[rec.galleryId] = rec
            }
        }
        synchronized(stateLock) {
            _records.value = rebuilt
            _downloadedIds.value = rebuilt.keys.toSet()
            hasCompletedInitialScan = true
        }
        runCatching { onItemsChanged(items) }
        return rebuilt
    }

    fun replaceFromScannedItems(items: List<LocalGalleryItem>) {
        val rebuilt = HashMap<Int, LocalGalleryRecord>(items.size)
        for (item in items) {
            val rec = buildRecordFromItem(item) ?: continue
            val existing = rebuilt[rec.galleryId]
            if (existing == null || rec.downloadedPageCount > existing.downloadedPageCount) {
                rebuilt[rec.galleryId] = rec
            }
        }
        synchronized(stateLock) {
            _records.value = rebuilt
            _downloadedIds.value = rebuilt.keys.toSet()
            hasCompletedInitialScan = true
        }
        runCatching { onItemsChanged(items) }
    }

    fun getRecord(galleryId: Int): LocalGalleryRecord? {
        if (galleryId <= 0) return null
        val rec = _records.value[galleryId] ?: return null
        if (!rec.directory.isDirectory) {
            onGalleryDeleted(galleryId, rec.directory.absolutePath)
            return null
        }
        return rec
    }

    fun getPageFile(galleryId: Int, pageNumberOneBased: Int): File? {
        if (galleryId <= 0 || pageNumberOneBased <= 0) return null
        val rec = _records.value[galleryId] ?: return null
        val file = rec.pageFilesByNumber[pageNumberOneBased] ?: return null
        return if (file.isFile && file.length() > 0L) file else null
    }

    fun getCoverFile(galleryId: Int): File? {
        if (galleryId <= 0) return null
        val rec = _records.value[galleryId] ?: return null
        val cover = rec.coverFile ?: return null
        return if (cover.isFile && cover.length() > 0L) cover else null
    }

    suspend fun findOrProbe(galleryId: Int): LocalGalleryRecord? = withContext(Dispatchers.IO) {
        if (galleryId <= 0) return@withContext null
        val existing = getRecord(galleryId)
        if (existing != null) {
            return@withContext existing
        }
        val probedDir = runCatching { findFolderById(galleryId) }.getOrNull()
        if (probedDir != null && probedDir.isDirectory) {
            val parsed = runCatching {
                scanner.parseLocalFolder(probedDir, titleTypeProvider())
            }.getOrNull()
            if (parsed != null) {
                val rec = buildRecordFromItem(parsed)
                if (rec != null) {
                    upsertRecord(rec)
                    return@withContext rec
                }
            }
        }
        null
    }

    fun onPageDownloaded(
        galleryId: Int,
        folder: File,
        pageNumberOneBased: Int,
        pageFile: File,
        expectedTotalPages: Int
    ) {
        if (galleryId <= 0 || pageNumberOneBased <= 0) return
        if (!pageFile.isFile || pageFile.length() <= 0L) return
        synchronized(stateLock) {
            val currentMap = _records.value
            val prev = currentMap[galleryId]
            val nextPages = if (prev != null) {
                LinkedHashMap(prev.pageFilesByNumber).apply { put(pageNumberOneBased, pageFile) }
            } else {
                linkedMapOf(pageNumberOneBased to pageFile)
            }
            val nomedia = prev?.nomediaFile ?: File(folder, ".nomedia").takeIf { it.isFile }
            val cover = prev?.coverFile?.takeIf { it.isFile && it.length() > 0L }
                ?: nextPages[1]
                ?: pageFile
            val total = maxOf(
                expectedTotalPages,
                prev?.expectedTotalPages ?: 0,
                nextPages.size
            )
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

    fun onGalleryDownloadCompleted(galleryId: Int, folder: File) {
        if (galleryId <= 0) return
        scanner.invalidateCache(folder.absolutePath)
        val parsed = runCatching {
            scanner.parseLocalFolder(folder, titleTypeProvider())
        }.getOrNull()
        val rec = parsed?.let { buildRecordFromItem(it) }
        if (rec != null) {
            upsertRecord(rec)
        }
    }

    fun onGalleryDeleted(galleryId: Int, folderPath: String? = null) {
        val snapshot = synchronized(stateLock) {
            val currentMap = _records.value
            val targetId = if (galleryId > 0) {
                galleryId
            } else if (!folderPath.isNullOrBlank()) {
                currentMap.values.firstOrNull { it.directory.absolutePath == folderPath }?.galleryId ?: -1
            } else {
                -1
            }
            if (targetId <= 0 || !currentMap.containsKey(targetId)) return
            val nextMap = HashMap(currentMap)
            nextMap.remove(targetId)
            _records.value = nextMap
            _downloadedIds.value = nextMap.keys.toSet()
            nextMap.values.mapNotNull { it.localGalleryItem }
        }
        runCatching { onItemsChanged(snapshot) }
    }

    fun onSavePathChanged() {
        invalidateStorageCaches()
        synchronized(stateLock) {
            hasCompletedInitialScan = false
        }
        rescanAsync()
    }

    private fun upsertRecord(record: LocalGalleryRecord) {
        val snapshot = synchronized(stateLock) {
            val nextMap = HashMap(_records.value)
            nextMap[record.galleryId] = record
            _records.value = nextMap
            _downloadedIds.value = nextMap.keys.toSet()
            nextMap.values.mapNotNull { it.localGalleryItem }
        }
        runCatching { onItemsChanged(snapshot) }
    }

    companion object {

        fun buildRecordFromItem(item: LocalGalleryItem): LocalGalleryRecord? {
            if (item.id <= 0) return null
            val dir = File(item.folderPath)
            if (!dir.isDirectory) return null
            val pageMap = LinkedHashMap<Int, File>(item.pageFiles.size)
            var maxPageNum = 0
            for (p in item.pageFiles) {
                val path = p.localPath?.takeIf { it.isNotBlank() } ?: continue
                val file = File(path)
                if (!file.isFile || file.length() <= 0L) continue
                val parsedNum = LocalLibraryScanner.parsePageNumber(file.name)
                val pageNum = if (parsedNum > 0) parsedNum else p.index + 1
                pageMap[pageNum] = file
                if (pageNum > maxPageNum) maxPageNum = pageNum
            }
            if (pageMap.isEmpty()) return null
            val nomediaFile = File(dir, ".nomedia").takeIf { it.isFile }
            val nomediaNumPages = readNomediaNumPages(nomediaFile)
            val expectedTotal = maxOf(nomediaNumPages, item.detail?.pageCount ?: 0, maxPageNum, pageMap.size)
            val coverCandidate = pageMap[1]
                ?: item.coverFilePath.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isFile && it.length() > 0L }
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
            record: LocalGalleryRecord
        ): GalleryDetail {
            val localPages = record.pageFilesByNumber
            if (localPages.isEmpty()) return base
            val mergedPages: List<Page> = if (base.pages.isNotEmpty()) {
                base.pages.map { page ->
                    val pageNum = page.index + 1
                    val localFile = localPages[pageNum]?.takeIf { it.isFile && it.length() > 0L }
                    if (localFile != null) {
                        page.copy(localPath = localFile.absolutePath)
                    } else {
                        page
                    }
                }
            } else {
                record.localGalleryItem?.detail?.pages.orEmpty()
            }
            val localCoverPath = record.coverFile
                ?.takeIf { it.isFile && it.length() > 0L }
                ?.absolutePath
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
                localFolderPath = record.directory.absolutePath
            )
        }

        private fun readNomediaNumPages(nomediaFile: File?): Int {
            if (nomediaFile == null || !nomediaFile.isFile || nomediaFile.length() <= 0L) return 0
            return runCatching {
                val text = nomediaFile.readText(StandardCharsets.UTF_8)
                val obj = JSONObject(text)
                val fromNumPages = obj.optInt("num_pages", 0)
                if (fromNumPages > 0) {
                    fromNumPages
                } else {
                    obj.optJSONObject("images")?.optJSONArray("pages")?.length() ?: 0
                }
            }.getOrDefault(0)
        }
    }
}
