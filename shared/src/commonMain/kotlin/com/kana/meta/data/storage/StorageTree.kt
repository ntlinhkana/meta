package com.kana.meta.data.storage

import com.kana.meta.core.util.UrlUtils
import com.kana.meta.data.archive.ArchiveDocumentEngine
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.platform.MetaPlatformPaths
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.PlatformPaths
import com.kana.meta.platform.PlatformTime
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
    private data class DirIndex(
        val dirMtimeMs: Long,
        val cachedAtElapsedMs: Long,
        val generation: Long,
        val idToFolder: Map<Int, Path>,
        val lowerNameToFolder: Map<String, Path>
    )

    private val cacheLock = PlatformLock()
    private var dirIndexGeneration: Long = 0L
    private val dirIndexCache = HashMap<String, DirIndex>(8)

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
        val excludedBulkDirs = listOf(
            downloadFolder,
            zipFolder,
            pdfFolder,
            updateFolder,
            torrentFolder
        )
        for (bulkDir in excludedBulkDirs) {
            runCatching { PlatformFs.setExcludedFromBackup(bulkDir, true) }
        }
        val nomedia = mainFolder / ".nomedia"
        if (!fs.exists(nomedia)) {
            runCatching { fs.write(nomedia) { } }
        }
    }

    fun invalidateDirectoryCache() {
        invalidateDirectoryCache(dir = null)
    }

    fun invalidateDirectoryCache(dir: Path? = null) {
        cacheLock.withLock {
            if (dir == null) {
                dirIndexGeneration++
                dirIndexCache.clear()
            } else {
                dirIndexGeneration++
                val rawKey = dir.toString().trimEnd('/', '\\')
                dirIndexCache.remove(rawKey)
                val canonKey = dirCacheKey(dir)
                dirIndexCache.remove(canonKey)
            }
        }
    }

    private fun dirCacheKey(dir: Path): String {
        return runCatching { fs.canonicalize(dir).toString() }
            .getOrElse { dir.normalized().toString() }
            .trimEnd('/', '\\')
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

    fun resolveArchiveCandidateDirs(selectedRootPath: String? = null): List<Path> {
        val seen = LinkedHashSet<String>()
        val out = ArrayList<Path>()
        fun addUnique(dir: Path?) {
            if (dir == null) return
            val key = dirCacheKey(dir)
            if (key.isNotEmpty() && seen.add(key)) {
                out.add(dir)
            }
        }
        for (dlDir in resolveDownloadDirs(selectedRootPath)) {
            addUnique(dlDir)
        }
        if (!selectedRootPath.isNullOrBlank()) {
            val selectedRoot = selectedRootPath.toPath()
            val main = mainFolderForRoot(selectedRoot)
            addUnique(main / "ZIP")
            addUnique(main / "PDF")
            return out
        }
        addUnique(zipFolder)
        addUnique(pdfFolder)
        for (root in getUsableStorageRoots()) {
            val main = mainFolderForRoot(root)
            addUnique(main / "ZIP")
            addUnique(main / "PDF")
        }
        val extPath = settingsStore.current.externalArchivesPath.trim()
        if (extPath.isNotEmpty()) {
            val extDir = extPath.toPath()
            addUnique(extDir)
            val children = runCatching { fs.list(extDir) }.getOrDefault(emptyList())
            for (child in children) {
                if (!child.name.startsWith(".") && runCatching { fs.metadataOrNull(child)?.isDirectory == true }.getOrDefault(false)) {
                    addUnique(child)
                }
            }
        }
        return out
    }

    fun resolveArchiveScanDirs(selectedRootPath: String? = null): List<Path> {
        return resolveArchiveCandidateDirs(selectedRootPath).filter { dir ->
            runCatching { fs.metadataOrNull(dir)?.isDirectory == true }.getOrDefault(false)
        }
    }

    fun findGalleryContainer(galleryId: Int, fallbackTitle: String? = null): Path? {
        findGalleryFolder(galleryId, fallbackTitle)?.let { return it }
        if (galleryId <= 0) return null
        val bracketToken = "[$galleryId]"
        val parenToken = "($galleryId)"
        val allowParenMatch = galleryId >= 10_000
        for (dir in resolveArchiveScanDirs()) {
            val children = runCatching { fs.list(dir) }.getOrDefault(emptyList())
            for (child in children) {
                val meta = runCatching { fs.metadataOrNull(child) }.getOrNull() ?: continue
                if (!meta.isRegularFile) continue
                val name = child.name
                if (!ArchiveDocumentEngine.isSupportedArchiveFileName(name)) continue
                val stem = name.substringBeforeLast('.', name)
                if (stem.contains(bracketToken) ||
                    (allowParenMatch && stem.contains(parenToken)) ||
                    extractArchiveStemGalleryId(stem) == galleryId
                ) {
                    return child
                }
            }
        }
        return null
    }

    private fun extractArchiveStemGalleryId(stem: String): Int {
        for (match in ARCHIVE_STEM_ID_REGEX.findAll(stem)) {
            for (g in 1 until match.groupValues.size) {
                val token = match.groupValues[g]
                if (token.isNotEmpty()) {
                    val parsed = token.toIntOrNull()
                    if (parsed != null && parsed > 0) return parsed
                }
            }
        }
        return ArchiveDocumentEngine.extractBracketGalleryId(stem)
    }

    fun collectExistingGalleryContainerIds(): Set<Int> {
        val ids = HashSet<Int>(128)
        for (dir in resolveDownloadDirs()) {
            if (runCatching { fs.metadataOrNull(dir)?.isDirectory != true }.getOrDefault(true)) continue
            val children = runCatching { fs.list(dir) }.getOrDefault(emptyList())
            for (sub in children) {
                if (sub.name.startsWith(".")) continue
                val meta = runCatching { fs.metadataOrNull(sub) }.getOrNull() ?: continue
                if (meta.isDirectory) {
                    val inner = runCatching { fs.list(sub) }.getOrDefault(emptyList())
                    var found = -1
                    for (f in inner) {
                        val parsed = parseDotIdFileName(f.name)
                        if (parsed > 0) {
                            found = parsed
                            break
                        }
                    }
                    if (found <= 0) {
                        val nomedia = sub / ".nomedia"
                        val nmMeta = runCatching { fs.metadataOrNull(nomedia) }.getOrNull()
                        if (nmMeta?.isRegularFile == true && (nmMeta.size ?: 0L) > 2L) {
                            val raw = runCatching { fs.read(nomedia) { readUtf8() } }.getOrDefault("")
                            val m = Regex(""""id"\s*:\s*(\d+)""").find(raw)
                            found = m?.groupValues?.getOrNull(1)?.toIntOrNull() ?: -1
                        }
                    }
                    if (found > 0) ids.add(found)
                } else if (meta.isRegularFile && ArchiveDocumentEngine.isSupportedArchiveFileName(sub.name)) {
                    val stem = sub.name.substringBeforeLast('.', sub.name)
                    val parsed = ArchiveDocumentEngine.extractBracketGalleryId(stem)
                    if (parsed > 0) ids.add(parsed)
                }
            }
        }
        for (dir in resolveArchiveScanDirs()) {
            val children = runCatching { fs.list(dir) }.getOrDefault(emptyList())
            for (child in children) {
                if (child.name.startsWith(".")) continue
                val meta = runCatching { fs.metadataOrNull(child) }.getOrNull() ?: continue
                if (!meta.isRegularFile || !ArchiveDocumentEngine.isSupportedArchiveFileName(child.name)) continue
                val stem = child.name.substringBeforeLast('.', child.name)
                val parsed = ArchiveDocumentEngine.extractBracketGalleryId(stem)
                if (parsed > 0) ids.add(parsed)
            }
        }
        return ids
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
        if (runCatching { fs.metadataOrNull(dir)?.isDirectory != true }.getOrDefault(true)) return null
        val key = dirCacheKey(dir)
        val dirMtime = PlatformFs.lastModifiedMillis(dir)
        val nowElapsed = PlatformTime.elapsedRealtimeMillis()
        val sanitizedFallbackTitle = fallbackTitle
            ?.takeIf { it.isNotBlank() }
            ?.let { UrlUtils.sanitizeFolderName(it, galleryId) }
            ?.takeIf { it.isNotBlank() && it != "." && it != ".." }
        val cached = cacheLock.withLock {
            val existing = dirIndexCache[key]
            if (existing != null &&
                (dirMtime <= 0L || existing.dirMtimeMs == dirMtime) &&
                (nowElapsed - existing.cachedAtElapsedMs) in 0L..DIR_CACHE_TTL_MS
            ) {
                existing
            } else {
                buildDirIndexLocked(dir, key, dirMtime, nowElapsed)
            }
        }
        val byId = cached.idToFolder
        val byName = cached.lowerNameToFolder
        if (galleryId > 0) {
            byId[galleryId]?.let { candidate ->
                if (runCatching { fs.metadataOrNull(candidate)?.isDirectory == true }.getOrDefault(false)) {
                    return candidate
                }
                invalidateDirectoryCache(dir)
            }
        }
        if (!fallbackTitle.isNullOrBlank()) {
            val hit = byName[PlatformFs.normalizeUnicodeNfc(fallbackTitle).lowercase()]
                ?: sanitizedFallbackTitle?.let { byName[PlatformFs.normalizeUnicodeNfc(it).lowercase()] }
            if (hit != null) {
                if (runCatching { fs.metadataOrNull(hit)?.isDirectory == true }.getOrDefault(false)) {
                    return hit
                }
                invalidateDirectoryCache(dir)
            }
        }
        return probeDirectFallbackDir(dir, galleryId, fallbackTitle, sanitizedFallbackTitle)
    }

    private fun buildDirIndexLocked(dir: Path, key: String, dirMtime: Long, nowElapsed: Long): DirIndex {
        val genBefore = dirIndexGeneration
        val idMap = HashMap<Int, Path>()
        val nameMap = HashMap<String, Path>()
        val meta = runCatching { fs.metadataOrNull(dir) }.getOrNull()
        if (meta?.isDirectory == true) {
            val children = runCatching { fs.list(dir) }.getOrDefault(emptyList())
            for (sub in children) {
                if (!sub.name.startsWith(".") &&
                    runCatching { fs.metadataOrNull(sub)?.isDirectory == true }.getOrDefault(false)
                ) {
                    nameMap[PlatformFs.normalizeUnicodeNfc(sub.name).lowercase()] = sub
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
        val built = DirIndex(
            dirMtimeMs = dirMtime,
            cachedAtElapsedMs = nowElapsed,
            generation = genBefore,
            idToFolder = idMap,
            lowerNameToFolder = nameMap
        )
        if (dirIndexGeneration == genBefore) {
            dirIndexCache[key] = built
        }
        return built
    }

    private fun findInDownloadDirUncached(dir: Path, galleryId: Int, fallbackTitle: String?): Path? {
        if (runCatching { fs.metadataOrNull(dir)?.isDirectory != true }.getOrDefault(true)) return null
        val sanitizedFallbackTitle = fallbackTitle
            ?.takeIf { it.isNotBlank() }
            ?.let { UrlUtils.sanitizeFolderName(it, galleryId) }
            ?.takeIf { it.isNotBlank() && it != "." && it != ".." }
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
            val normFallback = PlatformFs.normalizeUnicodeNfc(fallbackTitle)
            val normSanitized = sanitizedFallbackTitle?.let { PlatformFs.normalizeUnicodeNfc(it) }
            for (sub in children) {
                val normSub = PlatformFs.normalizeUnicodeNfc(sub.name)
                if (runCatching { fs.metadataOrNull(sub)?.isDirectory == true }.getOrDefault(false) &&
                    (normSub.equals(normFallback, ignoreCase = true) ||
                        (normSanitized != null && normSub.equals(normSanitized, ignoreCase = true)))
                ) {
                    return sub
                }
            }
        }
        return probeDirectFallbackDir(dir, galleryId, fallbackTitle, sanitizedFallbackTitle)
    }

    private fun probeDirectFallbackDir(
        dir: Path,
        galleryId: Int,
        rawFallbackTitle: String?,
        sanitizedFallbackTitle: String?
    ): Path? {
        if (sanitizedFallbackTitle != null) {
            val directSanitized = dir / sanitizedFallbackTitle
            if (matchesDirectFolderProbe(directSanitized, galleryId)) {
                invalidateDirectoryCache(dir)
                return directSanitized
            }
        }
        val cleanRaw = rawFallbackTitle?.trim()
        if (!cleanRaw.isNullOrEmpty() &&
            cleanRaw != sanitizedFallbackTitle &&
            cleanRaw != "." &&
            cleanRaw != ".." &&
            !cleanRaw.contains('/') &&
            !cleanRaw.contains('\\')
        ) {
            val directRaw = dir / cleanRaw
            if (matchesDirectFolderProbe(directRaw, galleryId)) {
                invalidateDirectoryCache(dir)
                return directRaw
            }
        }
        return null
    }

    private fun matchesDirectFolderProbe(candidate: Path, galleryId: Int): Boolean {
        if (!runCatching { fs.metadataOrNull(candidate)?.isDirectory == true }.getOrDefault(false)) return false
        if (galleryId <= 0) return true
        val children = runCatching { fs.list(candidate) }.getOrNull() ?: return true
        var sawAnyMarker = false
        for (child in children) {
            val parsed = parseDotIdFileName(child.name)
            if (parsed > 0) {
                if (parsed == galleryId) return true
                sawAnyMarker = true
            }
        }
        return !sawAnyMarker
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

    suspend fun clearImageCache(skipOtaUpdates: Boolean = false) = clearManagedCacheFiles(skipOtaUpdates)

    suspend fun clearManagedCacheFiles(skipOtaUpdates: Boolean = false) = withContext(Dispatchers.IO) {
        val cache = paths.cacheDir
        val children = runCatching { fs.list(cache) }.getOrDefault(emptyList())
        for (child in children) {
            if (child.name in CLEARABLE_RAW_CACHE_DIRS) {
                if (skipOtaUpdates && child.name == OTA_UPDATES_CACHE_DIR_NAME) {
                    continue
                }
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
        private const val DIR_CACHE_TTL_MS: Long = 8_000L
        private val ARCHIVE_STEM_ID_REGEX = Regex(
            """\[#?(\d{5,7})\]|\[#(\d{1,7})\]|\((\d{5,7})\)\s*$|(?:^|[\s_-])(\d{5,7})\s*$"""
        )
        const val OTA_UPDATES_CACHE_DIR_NAME: String = "ota_updates"
        val CLEARABLE_CACHE_DIRS: Set<String> = setOf(
            "coil_image_cache",
            "image_manager_disk_cache",
            "meta_api_cache",
            "shared_pages",
            "meta_archive_pages",
            OTA_UPDATES_CACHE_DIR_NAME
        )
        internal val CLEARABLE_RAW_CACHE_DIRS: Set<String> = setOf(
            "image_manager_disk_cache",
            "shared_pages",
            OTA_UPDATES_CACHE_DIR_NAME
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
