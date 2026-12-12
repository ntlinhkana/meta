package com.kana.meta.data.storage

import android.content.Context
import android.os.Build
import android.os.Environment
import com.kana.meta.data.prefs.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class StorageTree(
    private val appContext: Context,
    private val settingsStore: SettingsStore
) {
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
            val key = f.absolutePath.trimEnd('/')
            if (key.isNotEmpty() && seen.add(key)) {
                out.add(f)
            }
        }
        addUnique(rootParent)
        appContext.getExternalFilesDirs(null)?.filterNotNull()?.forEach { addUnique(it) }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()) {
            runCatching { Environment.getExternalStorageDirectory() }.getOrNull()?.let { addUnique(it) }
        }
        addUnique(appContext.filesDir)
        return out
    }

    fun resolveDownloadDirs(selectedRootPath: String? = null): List<File> {
        val roots = if (!selectedRootPath.isNullOrBlank()) {
            listOf(File(selectedRootPath))
        } else {
            getUsableStorageRoots()
        }
        return resolveDownloadDirsForRoots(roots)
    }

    fun isExternalStorageManager(): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()
    }

    fun findGalleryFolder(galleryId: Int, fallbackTitle: String? = null): File? {
        val activeDir = downloadFolder
        findInDownloadDir(activeDir, galleryId, fallbackTitle)?.let { return it }
        for (candidate in resolveDownloadDirs()) {
            if (candidate.absolutePath == activeDir.absolutePath) continue
            findInDownloadDir(candidate, galleryId, fallbackTitle)?.let { return it }
        }
        return null
    }

    private fun findInDownloadDir(dir: File, galleryId: Int, fallbackTitle: String?): File? {
        if (!dir.isDirectory) return null
        val children = dir.listFiles() ?: return null
        if (galleryId > 0) {
            val idMarker = ".$galleryId"
            for (sub in children) {
                if (sub.isDirectory && File(sub, idMarker).exists()) {
                    return sub
                }
            }
        }
        if (!fallbackTitle.isNullOrBlank()) {
            for (sub in children) {
                if (sub.isDirectory && sub.name.equals(fallbackTitle, ignoreCase = true)) {
                    return sub
                }
            }
        }
        return null
    }

    fun allocateDownloadFolder(sanitizedTitle: String, galleryId: Int): File {
        ensureDirectories()
        findInDownloadDir(downloadFolder, galleryId, null)?.let { return it }
        var candidate = File(downloadFolder, sanitizedTitle)
        var dup = 1
        while (candidate.exists()) {
            val existingMarker = File(candidate, ".$galleryId")
            if (existingMarker.exists()) return candidate
            candidate = File(downloadFolder, "$sanitizedTitle.DUP$dup")
            dup++
        }
        candidate.mkdirs()
        if (galleryId > 0) {
            runCatching { File(candidate, ".$galleryId").createNewFile() }
        }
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

    suspend fun clearImageCache() = withContext(Dispatchers.IO) {
        val cache = appContext.cacheDir
        cache.listFiles()?.forEach { child ->
            if (child.name in CLEARABLE_CACHE_DIRS) {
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
        val CLEARABLE_CACHE_DIRS: Set<String> = setOf(
            "coil_image_cache",
            "image_manager_disk_cache",
            "meta_api_cache"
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

        fun resolveDownloadDirsForRoots(roots: List<File>): List<File> {
            val seen = LinkedHashSet<String>()
            val out = ArrayList<File>(roots.size)
            for (root in roots) {
                val candidate = downloadDirForRoot(root)
                val key = candidate.absolutePath.trimEnd('/', '\\')
                if (seen.add(key)) {
                    out.add(candidate)
                }
            }
            return out
        }
    }
}
