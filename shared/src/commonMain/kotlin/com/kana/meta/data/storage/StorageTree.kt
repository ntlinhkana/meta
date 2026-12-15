package com.kana.meta.data.storage

import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.platform.MetaPlatformPaths
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.PlatformPaths
import com.kana.meta.platform.withLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath

class StorageTree(
    private val settingsStore: SettingsStore,
    private val paths: MetaPlatformPaths = PlatformPaths,
    private val fs: FileSystem = PlatformFs.fileSystem
) {
    private val cacheLock = PlatformLock()
    private var cachedDirPath: String? = null
    private var idToFolder: Map<Int, Path> = emptyMap()
    private var lowerNameToFolder: Map<String, Path> = emptyMap()

    val rootParent: Path
        get() = settingsStore.current.savePath.toPath()

    val mainFolder: Path
        get() = mainFolderForRoot(rootParent)

    val downloadFolder: Path
        get() = mainFolder / "Download"

    val screenFolder: Path
        get() = mainFolder / "Screen"

    val pdfFolder: Path
        get() = mainFolder / "PDF"

    val zipFolder: Path
        get() = mainFolder / "ZIP"

    val updateFolder: Path
        get() = mainFolder / "Update"

    val torrentFolder: Path
        get() = mainFolder / "Torrents"

    val backupFolder: Path
        get() = mainFolder / "Backup"

    fun ensureDirectories() {
        val dirs = listOf(
            mainFolder,
            downloadFolder,
            screenFolder,
            pdfFolder,
            zipFolder,
            updateFolder,
            torrentFolder,
            backupFolder
        )
        for (dir in dirs) {
            if (!fs.exists(dir)) {
                runCatching { fs.createDirectories(dir) }
            }
        }
        val nomedia = mainFolder / ".nomedia"
        if (!fs.exists(nomedia)) {
            runCatching { fs.write(nomedia) { } }
        }
    }

    fun invalidateDirectoryCache() {
        cacheLock.withLock {
            cachedDirPath = null
            idToFolder = emptyMap()
            lowerNameToFolder = emptyMap()
        }
    }

    fun getUsableStorageRoots(): List<Path> {
        val seen = LinkedHashSet<String>()
        val out = ArrayList<Path>()
        fun addUnique(p: Path) {
            val key = p.toString().trimEnd('/', '\\')
            if (key.isNotEmpty() && seen.add(key)) {
                out.add(p)
            }
        }
        addUnique(rootParent)
        addUnique(paths.documentsDir)
        addUnique(paths.appSupportDir)
        return out
    }

    fun resolveDownloadDirs(selectedRootPath: String? = null): List<Path> {
        val roots = if (!selectedRootPath.isNullOrBlank()) {
            listOf(selectedRootPath.toPath())
        } else {
            getUsableStorageRoots()
        }
        return resolveDownloadDirsForRoots(roots)
    }

    fun resolveExistingReadableDownloadDirs(): List<Path> {
        return resolveDownloadDirs().filter { dir ->
            runCatching { fs.metadataOrNull(dir)?.isDirectory == true }.getOrDefault(false)
        }
    }

    fun isExternalStorageManager(): Boolean = true

    fun findGalleryFolder(galleryId: Int, fallbackTitle: String? = null): Path? {
        val activeDir = downloadFolder
        findInActiveDownloadDirCached(activeDir, galleryId, fallbackTitle)?.let { return it }
        val activeKey = activeDir.toString().trimEnd('/', '\\')
        for (candidate in resolveDownloadDirs()) {
            if (candidate.toString().trimEnd('/', '\\') == activeKey) continue
            findInDownloadDirUncached(candidate, galleryId, fallbackTitle)?.let { return it }
        }
        return null
    }

    private fun findInActiveDownloadDirCached(dir: Path, galleryId: Int, fallbackTitle: String?): Path? {
        val key = dir.toString().trimEnd('/', '\\')
        val (byId, byName) = cacheLock.withLock {
            if (cachedDirPath != key) {
                rebuildCacheLocked(dir, key)
            }
            idToFolder to lowerNameToFolder
        }
        if (galleryId > 0) {
            byId[galleryId]?.let { candidate ->
                if (fs.exists(candidate)) return candidate
                invalidateDirectoryCache()
            }
        }
        if (!fallbackTitle.isNullOrBlank()) {
            byName[fallbackTitle.lowercase()]?.let { candidate ->
                if (fs.exists(candidate)) return candidate
                invalidateDirectoryCache()
            }
        }
        return null
    }

    private fun rebuildCacheLocked(dir: Path, key: String) {
        val idMap = HashMap<Int, Path>()
        val nameMap = HashMap<String, Path>()
        val meta = runCatching { fs.metadataOrNull(dir) }.getOrNull()
        if (meta?.isDirectory == true) {
            val children = runCatching { fs.list(dir) }.getOrDefault(emptyList())
            for (sub in children) {
                if (runCatching { fs.metadataOrNull(sub)?.isDirectory == true }.getOrDefault(false)) {
                    nameMap[sub.name.lowercase()] = sub
                    val inner = runCatching { fs.list(sub) }.getOrDefault(emptyList())
                    for (f in inner) {
                        val parsedId = parseDotIdFileName(f.name)
                        if (parsedId > 0) {
                            idMap[parsedId] = sub
                            break
                        }
                    }
                }
            }
        }
        cachedDirPath = key
        idToFolder = idMap
        lowerNameToFolder = nameMap
    }

    private fun findInDownloadDirUncached(dir: Path, galleryId: Int, fallbackTitle: String?): Path? {
        if (runCatching { fs.metadataOrNull(dir)?.isDirectory != true }.getOrDefault(true)) return null
        val children = runCatching { fs.list(dir) }.getOrDefault(emptyList())
        if (galleryId > 0) {
            val idMarker = ".$galleryId"
            for (sub in children) {
                if (runCatching { fs.metadataOrNull(sub)?.isDirectory == true }.getOrDefault(false)) {
                    if (fs.exists(sub / idMarker)) {
                        return sub
                    }
                }
            }
        }
        if (!fallbackTitle.isNullOrBlank()) {
            for (sub in children) {
                if (runCatching { fs.metadataOrNull(sub)?.isDirectory == true }.getOrDefault(false) &&
                    sub.name.equals(fallbackTitle, ignoreCase = true)
                ) {
                    return sub
                }
            }
        }
        return null
    }

    fun allocateDownloadFolder(sanitizedTitle: String, galleryId: Int): Path {
        ensureDirectories()
        findInActiveDownloadDirCached(downloadFolder, galleryId, null)?.let { return it }
        var candidate = downloadFolder / sanitizedTitle
        var dup = 1
        while (fs.exists(candidate)) {
            if (galleryId > 0 && fs.exists(candidate / ".$galleryId")) {
                invalidateDirectoryCache()
                return candidate
            }
            candidate = downloadFolder / "$sanitizedTitle.DUP$dup"
            dup++
        }
        fs.createDirectories(candidate)
        if (galleryId > 0) {
            runCatching { fs.write(candidate / ".$galleryId") { } }
        }
        invalidateDirectoryCache()
        return candidate
    }

    suspend fun calculateCacheSizeBytes(): Long = withContext(Dispatchers.IO) {
        val cache = paths.cacheDir
        var total = 0L
        val children = runCatching { fs.list(cache) }.getOrDefault(emptyList())
        for (child in children) {
            if (child.name in CLEARABLE_CACHE_DIRS) {
                total += recursiveSize(child)
            }
        }
        total
    }

    suspend fun clearImageCache() = withContext(Dispatchers.IO) {
        val cache = paths.cacheDir
        val children = runCatching { fs.list(cache) }.getOrDefault(emptyList())
        for (child in children) {
            if (child.name in CLEARABLE_CACHE_DIRS) {
                PlatformFs.deleteRecursively(child)
            }
        }
    }

    fun recursiveSize(path: Path): Long {
        val meta = runCatching { fs.metadataOrNull(path) }.getOrNull() ?: return 0L
        if (!meta.isDirectory) return meta.size ?: 0L
        var total = 0L
        val children = runCatching { fs.list(path) }.getOrDefault(emptyList())
        for (child in children) {
            total += recursiveSize(child)
        }
        return total
    }

    companion object {
        const val MAIN_FOLDER_NAME: String = "NClientV3"
        val CLEARABLE_CACHE_DIRS: Set<String> = setOf(
            "coil_image_cache",
            "image_manager_disk_cache",
            "meta_api_cache",
            "shared_pages"
        )

        fun mainFolderForRoot(root: Path): Path {
            return if (root.name.equals(MAIN_FOLDER_NAME, ignoreCase = true)) {
                root
            } else {
                root / MAIN_FOLDER_NAME
            }
        }

        fun downloadDirForRoot(root: Path): Path {
            return mainFolderForRoot(root) / "Download"
        }

        fun resolveDownloadDirsForRoots(roots: List<Path>): List<Path> {
            val seen = LinkedHashSet<String>()
            val out = ArrayList<Path>(roots.size)
            for (root in roots) {
                val candidate = downloadDirForRoot(root)
                val key = candidate.toString().trimEnd('/', '\\')
                if (seen.add(key)) {
                    out.add(candidate)
                }
            }
            return out
        }

        internal fun parseDotIdFileName(name: String): Int {
            if (name.length < 2 || name[0] != '.') return -1
            var value = 0
            for (i in 1 until name.length) {
                val d = name[i] - '0'
                if (d !in 0..9) return -1
                value = value * 10 + d
                if (value > 1_000_000_000) return -1
            }
            return value
        }
    }
}
