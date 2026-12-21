package com.kana.meta.data.storage

import android.content.Context
import android.os.Build
import android.os.Environment
import com.kana.meta.core.util.UrlUtils
import com.kana.meta.data.archive.ArchiveDocumentEngine
import com.kana.meta.data.prefs.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

class StorageTree(
    private val appContext: Context,
    private val settingsStore: SettingsStore
) {
    private class DirIndex(
        val lastModified: Long,
        val cachedAtNanos: Long,
        val generation: Long,
        val keyGeneration: Long,
        val byId: HashMap<Int, File>,
        val byLowerName: HashMap<String, File>
    )

    private class ArchiveDirIndex(
        val lastModified: Long,
        val cachedAtNanos: Long,
        val generation: Long,
        val keyGeneration: Long,
        val archiveFiles: List<File>,
        val byId: HashMap<Int, File>
    )

    private val dirIndexCache = ConcurrentHashMap<String, DirIndex>()
    private val archiveDirCache = ConcurrentHashMap<String, ArchiveDirIndex>()
    private val dirIndexGeneration = AtomicLong(0L)
    private val dirKeyGenerations = ConcurrentHashMap<String, AtomicLong>()

    private fun dirCacheKey(dir: File): String {
        return runCatching { dir.canonicalPath }
            .getOrDefault(dir.absolutePath)
            .trimEnd('/', '\\')
    }

    fun invalidateDirectoryCache(dir: File? = null) {
        if (dir == null) {
            dirIndexGeneration.incrementAndGet()
            dirIndexCache.clear()
            archiveDirCache.clear()
        } else {
            val canonKey = dirCacheKey(dir)
            val absKey = dir.absolutePath.trimEnd('/', '\\')
            dirKeyGenerations.computeIfAbsent(canonKey) { AtomicLong(0L) }.incrementAndGet()
            dirIndexCache.remove(canonKey)
            archiveDirCache.remove(canonKey)
            if (absKey != canonKey) {
                dirKeyGenerations.computeIfAbsent(absKey) { AtomicLong(0L) }.incrementAndGet()
                dirIndexCache.remove(absKey)
                archiveDirCache.remove(absKey)
            }
        }
    }
    val rootParent: File
        get() = File(settingsStore.current.savePath)

    val mainFolder: File
        get() = mainFolderForRoot(rootParent)

    val downloadFolder: File
        get() = File(mainFolder, "Download")

    val screenFolder: File
        get() = File(mainFolder, "Screen")

    val pdfFolder: File
        get() = File(mainFolder, "PDF")

    val zipFolder: File
        get() = File(mainFolder, "ZIP")

    val updateFolder: File
        get() = File(mainFolder, "Update")

    val torrentFolder: File
        get() = File(mainFolder, "Torrents")

    val backupFolder: File
        get() = File(mainFolder, "Backup")

    fun ensureDirectories() {
        val dirs = listOf(mainFolder, downloadFolder, screenFolder, pdfFolder, zipFolder, updateFolder, torrentFolder, backupFolder)
        for (dir in dirs) {
            if (!dir.exists()) dir.mkdirs()
        }
        val nomedia = File(mainFolder, ".nomedia")
        if (!nomedia.exists()) {
            runCatching { nomedia.createNewFile() }
        }
    }

    fun getUsableStorageRoots(): List<File> {
        val seen = LinkedHashSet<String>()
        val out = ArrayList<File>()
        fun addUnique(f: File?) {
            if (f == null) return
            val key = f.absolutePath.trimEnd('/', '\\')
            if (key.isNotEmpty() && seen.add(key)) {
                out.add(f)
            }
        }
        addUnique(rootParent)
        settingsStore.rawConfiguredSavePath()?.let { raw ->
            addUnique(File(raw))
        }
        runCatching { appContext.getExternalFilesDirs(null) }
            .getOrNull()
            ?.filterNotNull()
            ?.forEach { addUnique(it) }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()) {
            runCatching { Environment.getExternalStorageDirectory() }.getOrNull()?.let { addUnique(it) }
        }
        addUnique(appContext.filesDir)
        return out
    }

    fun getDiagnosticCandidateRoots(): List<File> {
        val seen = LinkedHashSet<String>()
        val out = ArrayList<File>()
        fun addUnique(f: File?) {
            if (f == null) return
            val key = f.absolutePath.trimEnd('/', '\\')
            if (key.isNotEmpty() && seen.add(key)) {
                out.add(f)
            }
        }
        addUnique(rootParent)
        settingsStore.rawConfiguredSavePath()?.let { raw ->
            addUnique(File(raw))
        }
        runCatching { appContext.getExternalFilesDirs(null) }
            .getOrNull()
            ?.filterNotNull()
            ?.forEach { addUnique(it) }
        runCatching { Environment.getExternalStorageDirectory() }.getOrNull()?.let { addUnique(it) }
        addUnique(appContext.filesDir)
        return out
    }

    fun resolveDownloadDirs(selectedRootPath: String? = null): List<File> {
        if (!selectedRootPath.isNullOrBlank()) {
            return resolveDownloadDirsForRoots(listOf(File(selectedRootPath)))
        }
        val roots = getDiagnosticCandidateRoots()
        return resolveDownloadDirsForRoots(roots)
    }

    fun resolveExistingReadableDownloadDirs(): List<File> {
        return resolveDownloadDirs().filter { dir ->
            runCatching { dir.isDirectory && dir.canRead() }.getOrDefault(false)
        }
    }

    fun resolveArchiveCandidateDirs(selectedRootPath: String? = null): List<File> {
        val seen = LinkedHashSet<String>()
        val out = ArrayList<File>()
        fun addUnique(dir: File?) {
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
            val selectedRoot = File(selectedRootPath)
            val main = mainFolderForRoot(selectedRoot)
            addUnique(File(main, "ZIP"))
            addUnique(File(main, "PDF"))
            return out
        }
        addUnique(zipFolder)
        addUnique(pdfFolder)
        for (root in getDiagnosticCandidateRoots()) {
            val main = mainFolderForRoot(root)
            addUnique(File(main, "ZIP"))
            addUnique(File(main, "PDF"))
        }
        val extPath = settingsStore.current.externalArchivesPath.trim()
        if (extPath.isNotEmpty()) {
            val extDir = File(extPath)
            addUnique(extDir)
            runCatching { extDir.listFiles() }.getOrNull()?.forEach { child ->
                if (child.isDirectory && !child.name.startsWith(".")) {
                    addUnique(child)
                }
            }
        }
        return out
    }

    fun resolveArchiveScanDirs(selectedRootPath: String? = null): List<File> {
        return resolveArchiveCandidateDirs(selectedRootPath).filter { dir ->
            runCatching { dir.isDirectory && dir.canRead() }.getOrDefault(false)
        }
    }

    fun findGalleryContainer(galleryId: Int, fallbackTitle: String? = null): File? {
        findGalleryFolder(galleryId, fallbackTitle)?.let { return it }
        if (galleryId <= 0) return null
        val bracketToken = "[$galleryId]"
        val parenToken = "($galleryId)"
        val allowParenMatch = galleryId >= 10_000
        for (dir in resolveArchiveScanDirs()) {
            repeat(2) {
                val archIdx = getOrBuildArchiveDirIndex(dir) ?: return@repeat
                val directHit = archIdx.byId[galleryId]
                if (directHit != null) {
                    if (directHit.isFile) return directHit
                    invalidateDirectoryCache(dir)
                    return@repeat
                }
                var sawStale = false
                for (file in archIdx.archiveFiles) {
                    val stem = file.nameWithoutExtension
                    if (stem.contains(bracketToken) || (allowParenMatch && stem.contains(parenToken))) {
                        if (file.isFile) return file
                        sawStale = true
                        break
                    }
                }
                if (!sawStale) return@repeat
                invalidateDirectoryCache(dir)
            }
        }
        return null
    }

    fun collectExistingGalleryContainerIds(): Set<Int> {
        val ids = HashSet<Int>(128)
        for (dir in resolveDownloadDirs()) {
            val index = getOrBuildDirIndex(dir) ?: continue
            for ((id, folder) in index.byId) {
                if (id > 0 && folder.isDirectory) {
                    ids.add(id)
                }
            }
        }
        for (dir in resolveArchiveScanDirs()) {
            val archIdx = getOrBuildArchiveDirIndex(dir) ?: continue
            for ((id, file) in archIdx.byId) {
                if (id > 0 && file.isFile) {
                    ids.add(id)
                }
            }
        }
        return ids
    }

    private fun getOrBuildArchiveDirIndex(dir: File): ArchiveDirIndex? {
        if (!dir.isDirectory) return null
        val key = dirCacheKey(dir)
        val globalGenBefore = dirIndexGeneration.get()
        val keyGenBefore = dirKeyGenerations[key]?.get() ?: 0L
        val mtime = dir.lastModified()
        val nowNanos = System.nanoTime()
        val cached = archiveDirCache[key]
        if (cached != null &&
            mtime > 0L &&
            cached.lastModified == mtime &&
            cached.generation == globalGenBefore &&
            cached.keyGeneration == keyGenBefore &&
            (nowNanos - cached.cachedAtNanos) in 0L..DIR_CACHE_TTL_NANOS
        ) {
            return cached
        }
        val files = runCatching { dir.listFiles() }.getOrNull() ?: return null
        val archiveFiles = ArrayList<File>()
        val byId = HashMap<Int, File>()
        for (file in files) {
            if (!file.isFile || !ArchiveDocumentEngine.isSupportedArchiveFileName(file.name)) continue
            archiveFiles.add(file)
            val stem = file.nameWithoutExtension
            for (match in ARCHIVE_STEM_ID_REGEX.findAll(stem)) {
                var id = -1
                for (g in 1 until match.groupValues.size) {
                    val token = match.groupValues[g]
                    if (token.isNotEmpty()) {
                        id = token.toIntOrNull() ?: -1
                        break
                    }
                }
                if (id > 0) {
                    byId.putIfAbsent(id, file)
                }
            }
        }
        val built = ArchiveDirIndex(mtime, System.nanoTime(), globalGenBefore, keyGenBefore, archiveFiles, byId)
        if (dirIndexGeneration.get() == globalGenBefore &&
            (dirKeyGenerations[key]?.get() ?: 0L) == keyGenBefore
        ) {
            archiveDirCache[key] = built
        }
        return built
    }

    fun isExternalStorageManager(): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()
    }

    fun findGalleryFolder(galleryId: Int, fallbackTitle: String? = null): File? {
        val activeDir = downloadFolder
        findInDownloadDir(activeDir, galleryId, fallbackTitle)?.let { return it }
        val activeKey = dirCacheKey(activeDir)
        for (candidate in resolveDownloadDirs()) {
            if (dirCacheKey(candidate) == activeKey) continue
            findInDownloadDir(candidate, galleryId, fallbackTitle)?.let { return it }
        }
        return null
    }

    private fun findInDownloadDir(dir: File, galleryId: Int, fallbackTitle: String?): File? {
        if (!dir.isDirectory) return null
        val sanitizedFallbackTitle = fallbackTitle
            ?.takeIf { it.isNotBlank() }
            ?.let { UrlUtils.sanitizeFolderName(it, galleryId) }
            ?.takeIf { it.isNotBlank() && it != "." && it != ".." }
        repeat(2) {
            val index = getOrBuildDirIndex(dir) ?: return probeDirectFallbackDir(dir, galleryId, fallbackTitle, sanitizedFallbackTitle)
            var sawStale = false
            if (galleryId > 0) {
                val hit = index.byId[galleryId]
                if (hit != null && hit.isDirectory) {
                    return hit
                }
                if (hit != null) {
                    sawStale = true
                }
            }
            if (!fallbackTitle.isNullOrBlank()) {
                val hit = index.byLowerName[fallbackTitle.lowercase(Locale.ROOT)]
                    ?: sanitizedFallbackTitle?.let { index.byLowerName[it.lowercase(Locale.ROOT)] }
                if (hit != null && hit.isDirectory) {
                    return hit
                }
                if (hit != null) {
                    sawStale = true
                }
            }
            if (!sawStale) {
                return probeDirectFallbackDir(dir, galleryId, fallbackTitle, sanitizedFallbackTitle)
            }
            invalidateDirectoryCache(dir)
        }
        return probeDirectFallbackDir(dir, galleryId, fallbackTitle, sanitizedFallbackTitle)
    }

    private fun probeDirectFallbackDir(
        dir: File,
        galleryId: Int,
        rawFallbackTitle: String?,
        sanitizedFallbackTitle: String?
    ): File? {
        if (sanitizedFallbackTitle != null) {
            val directSanitized = File(dir, sanitizedFallbackTitle)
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
            val directRaw = File(dir, cleanRaw)
            if (matchesDirectFolderProbe(directRaw, galleryId)) {
                invalidateDirectoryCache(dir)
                return directRaw
            }
        }
        return null
    }

    private fun matchesDirectFolderProbe(candidate: File, galleryId: Int): Boolean {
        if (!candidate.isDirectory) return false
        if (galleryId <= 0) return true
        val entryNames = candidate.list() ?: return true
        var sawAnyMarker = false
        for (name in entryNames) {
            val parsed = parseMarkerId(name)
            if (parsed > 0) {
                if (parsed == galleryId) return true
                sawAnyMarker = true
            }
        }
        return !sawAnyMarker
    }

    private fun getOrBuildDirIndex(dir: File): DirIndex? {
        val key = dirCacheKey(dir)
        val genBefore = dirIndexGeneration.get()
        val keyGenBefore = dirKeyGenerations[key]?.get() ?: 0L
        val mtime = dir.lastModified()
        val nowNanos = System.nanoTime()
        val cached = dirIndexCache[key]
        if (cached != null &&
            mtime > 0L &&
            cached.lastModified == mtime &&
            cached.generation == genBefore &&
            cached.keyGeneration == keyGenBefore &&
            (nowNanos - cached.cachedAtNanos) in 0L..DIR_CACHE_TTL_NANOS
        ) {
            return cached
        }
        val children = dir.listFiles() ?: return null
        val byId = HashMap<Int, File>(children.size)
        val byLowerName = HashMap<String, File>(children.size)
        for (sub in children) {
            if (!sub.isDirectory || sub.name.startsWith(".")) continue
            byLowerName[sub.name.lowercase(Locale.ROOT)] = sub
            val entryNames = sub.list() ?: continue
            for (entryName in entryNames) {
                val parsedId = parseMarkerId(entryName)
                if (parsedId > 0) {
                    byId[parsedId] = sub
                    break
                }
            }
        }
        val built = DirIndex(mtime, System.nanoTime(), genBefore, keyGenBefore, byId, byLowerName)
        if (dirIndexGeneration.get() == genBefore &&
            (dirKeyGenerations[key]?.get() ?: 0L) == keyGenBefore
        ) {
            dirIndexCache[key] = built
        }
        return built
    }

    private fun parseMarkerId(name: String): Int {
        val len = name.length
        if (len < 2 || len > 10 || name[0] != '.') return -1
        var value = 0
        for (i in 1 until len) {
            val digit = name[i].code - '0'.code
            if (digit !in 0..9) return -1
            if (value > (Int.MAX_VALUE - digit) / 10) return -1
            value = value * 10 + digit
        }
        return if (value > 0) value else -1
    }

    fun allocateDownloadFolder(sanitizedTitle: String, galleryId: Int): File {
        ensureDirectories()
        val targetDownloadDir = downloadFolder
        findInDownloadDir(targetDownloadDir, galleryId, null)?.let { return it }
        var candidate = File(targetDownloadDir, sanitizedTitle)
        var dup = 1
        while (candidate.exists()) {
            val existingMarker = File(candidate, ".$galleryId")
            if (existingMarker.exists()) {
                invalidateDirectoryCache(targetDownloadDir)
                return candidate
            }
            candidate = File(targetDownloadDir, "$sanitizedTitle.DUP$dup")
            dup++
        }
        val created = candidate.mkdirs() || candidate.isDirectory
        if (!created) {
            val fallback = File(targetDownloadDir, "gallery_${galleryId.coerceAtLeast(0)}")
            fallback.mkdirs()
            if (fallback.isDirectory) {
                candidate = fallback
            }
        }
        if (galleryId > 0) {
            runCatching { File(candidate, ".$galleryId").createNewFile() }
        }
        invalidateDirectoryCache(targetDownloadDir)
        return candidate
    }

    suspend fun calculateCacheSizeBytes(): Long = withContext(Dispatchers.IO) {
        val cache = appContext.cacheDir
        var total = 0L
        cache.listFiles()?.forEach { child ->
            if (child.name in CLEARABLE_CACHE_DIRS) {
                total += recursiveSize(child)
            }
        }
        total
    }

    suspend fun clearImageCache(skipOtaUpdates: Boolean = false) = clearManagedCacheFiles(skipOtaUpdates)

    suspend fun clearManagedCacheFiles(skipOtaUpdates: Boolean = false) = withContext(Dispatchers.IO) {
        val cache = appContext.cacheDir
        cache.listFiles()?.forEach { child ->
            if (child.name in CLEARABLE_RAW_CACHE_DIRS) {
                if (skipOtaUpdates && child.name == OTA_UPDATES_CACHE_DIR_NAME) {
                    return@forEach
                }
                child.deleteRecursively()
            }
        }
    }

    fun recursiveSize(file: File): Long {
        if (!file.exists()) return 0L
        if (file.isFile) return file.length()
        var total = 0L
        file.listFiles()?.forEach { child ->
            total += if (child.isFile) child.length() else recursiveSize(child)
        }
        return total
    }

    companion object {
        const val MAIN_FOLDER_NAME: String = "NClientV3"
        const val OTA_UPDATES_CACHE_DIR_NAME: String = "ota_updates"
        val CLEARABLE_CACHE_DIRS: Set<String> = setOf(
            "coil_image_cache",
            "image_manager_disk_cache",
            "meta_api_cache",
            "shared_pages",
            "meta_archive_pages",
            OTA_UPDATES_CACHE_DIR_NAME
        )
        private val CLEARABLE_RAW_CACHE_DIRS: Set<String> = setOf(
            "image_manager_disk_cache",
            "shared_pages",
            OTA_UPDATES_CACHE_DIR_NAME
        )

        fun mainFolderForRoot(root: File): File {
            return if (root.name.equals(MAIN_FOLDER_NAME, ignoreCase = true)) {
                root
            } else {
                File(root, MAIN_FOLDER_NAME)
            }
        }

        fun downloadDirForRoot(root: File): File {
            return File(mainFolderForRoot(root), "Download")
        }

        fun resolveDownloadDirsForRoots(
            roots: List<File>,
            extraCandidateDirs: List<File> = emptyList()
        ): List<File> {
            val seen = LinkedHashSet<String>()
            val out = ArrayList<File>(roots.size * 3)
            fun addUnique(dir: File, requireExistsOnDisk: Boolean) {
                if (requireExistsOnDisk) {
                    val exists = runCatching { dir.exists() }.getOrDefault(false)
                    if (!exists) return
                }
                val normalized = runCatching { dir.canonicalPath }
                    .getOrElse { dir.absolutePath }
                    .trimEnd('/', '\\')
                if (normalized.isNotEmpty() && seen.add(normalized)) {
                    out.add(dir)
                }
            }
            for ((index, root) in roots.withIndex()) {
                val isPrimaryTarget = index == 0
                addUnique(downloadDirForRoot(root), requireExistsOnDisk = false)
                if (root.name.equals("Download", ignoreCase = true)) {
                    addUnique(root, requireExistsOnDisk = !isPrimaryTarget)
                }
                val flatDownload = File(root, "Download")
                if (!flatDownload.name.equals(MAIN_FOLDER_NAME, ignoreCase = true)) {
                    val parentIsNClient = root.name.equals(MAIN_FOLDER_NAME, ignoreCase = true)
                    if (parentIsNClient) {
                        addUnique(flatDownload, requireExistsOnDisk = !isPrimaryTarget)
                    }
                }
                val nestedInDownload = File(File(File(root, "Download"), MAIN_FOLDER_NAME), "Download")
                addUnique(nestedInDownload, requireExistsOnDisk = true)
                val nestedInDocuments = File(File(File(root, "Documents"), MAIN_FOLDER_NAME), "Download")
                addUnique(nestedInDocuments, requireExistsOnDisk = true)
                if (root.name.equals("files", ignoreCase = true)) {
                    val pkgDir = root.parentFile
                    if (pkgDir != null) {
                        addUnique(File(File(pkgDir, MAIN_FOLDER_NAME), "Download"), requireExistsOnDisk = true)
                        addUnique(File(pkgDir, "Download"), requireExistsOnDisk = true)
                    }
                }
            }
            for (extra in extraCandidateDirs) {
                addUnique(extra, requireExistsOnDisk = true)
            }
            return out
        }

        private const val DIR_CACHE_TTL_MS: Long = 8_000L
        private const val DIR_CACHE_TTL_NANOS: Long = DIR_CACHE_TTL_MS * 1_000_000L
        private val ARCHIVE_STEM_ID_REGEX = Regex(
            """\[#?(\d{5,7})\]|\[#(\d{1,7})\]|\((\d{5,7})\)\s*$|(?:^|[\s_-])(\d{5,7})\s*$"""
        )
    }
}
