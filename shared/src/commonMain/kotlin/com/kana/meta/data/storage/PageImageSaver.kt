package com.kana.meta.data.storage

import coil3.ImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import com.kana.meta.core.model.Page
import com.kana.meta.core.policy.SavedImageConfig
import com.kana.meta.core.util.MetaLog
import com.kana.meta.data.cache.DISK_ONLY_PRELOAD_EXTRA
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.platform.PlatformCoilSupport
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformPaths
import com.kana.meta.platform.PlatformPhotosAndShare
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.readRawBytes
import io.ktor.http.isSuccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath

sealed interface SaveImageResult {
    data class Success(val destinationLabel: String, val fellBackFromSaf: Boolean = false) : SaveImageResult
    data class Failure(val message: String) : SaveImageResult
}

class PageImageSaver(
    private val settingsStore: SettingsStore,
    private val storageTree: StorageTree,
    private val imageLoader: ImageLoader,
    private val imageHttpClient: HttpClient,
    private val fs: FileSystem = PlatformFs.fileSystem,
    private val cacheDir: Path = PlatformPaths.cacheDir
) {

    suspend fun savePage(galleryId: Int, page: Page): SaveImageResult = withContext(Dispatchers.IO) {
        val sourceBytes = resolveRawBytes(page)
            ?: return@withContext SaveImageResult.Failure("Unable to read image bytes")

        val ext = SavedImageConfig.normalizeExtension(page.localPath ?: page.imageUrl)
        val fileName = SavedImageConfig.buildFileName("${galleryId}_${page.index + 1}", ext)
        val settings = settingsStore.current

        when (settings.savedImageMode) {
            SavedImageConfig.Destination.PUBLIC_GALLERY,
            SavedImageConfig.Destination.CUSTOM_SAF -> writeToPhotosOrFiles(fileName, sourceBytes)
            SavedImageConfig.Destination.APP_PRIVATE -> writeToAppFiles(fileName, sourceBytes)
        }
    }

    suspend fun prepareSharePath(galleryId: Int, page: Page): Path? = withContext(Dispatchers.IO) {
        val bytes = resolveRawBytes(page) ?: return@withContext null
        val ext = SavedImageConfig.normalizeExtension(page.localPath ?: page.imageUrl)
        val shareDir = cacheDir / "shared_pages"
        runCatching {
            if (!fs.exists(shareDir)) fs.createDirectories(shareDir)
            val file = shareDir / "meta_${galleryId}_${page.index + 1}.$ext"
            fs.write(file) { write(bytes) }
            file
        }.getOrNull()
    }

    suspend fun sharePage(galleryId: Int, page: Page, title: String): Boolean {
        val path = prepareSharePath(galleryId, page) ?: return false
        PlatformPhotosAndShare.shareFile(path, title)
        return true
    }

    @OptIn(ExperimentalCoilApi::class)
    private suspend fun resolveRawBytes(page: Page): ByteArray? {
        val localPath = page.localPath
        if (!localPath.isNullOrBlank()) {
            val p = localPath.toPath()
            val meta = runCatching { fs.metadataOrNull(p) }.getOrNull()
            if (meta?.isRegularFile == true && (meta.size ?: 0L) > 0L) {
                return runCatching { fs.read(p) { readByteArray() } }.getOrNull()
            }
        }
        val url = page.imageUrl
        if (url.isBlank()) return null

        val diskCache = imageLoader.diskCache
        if (diskCache != null) {
            diskCache.openSnapshot(url)?.use { snapshot ->
                val dataPath = snapshot.data
                val meta = runCatching { fs.metadataOrNull(dataPath) }.getOrNull()
                if (meta?.isRegularFile == true && (meta.size ?: 0L) > 0L) {
                    return runCatching { fs.read(dataPath) { readByteArray() } }.getOrNull()
                }
            }
        }

        val req = ImageRequest.Builder(PlatformCoilSupport.platformContext())
            .data(url)
            .diskCacheKey(url)
            .memoryCachePolicy(CachePolicy.DISABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .apply {
                extras[DISK_ONLY_PRELOAD_EXTRA] = true
            }
            .build()
        runCatching { imageLoader.execute(req) }

        if (diskCache != null) {
            diskCache.openSnapshot(url)?.use { snapshot ->
                val dataPath = snapshot.data
                val meta = runCatching { fs.metadataOrNull(dataPath) }.getOrNull()
                if (meta?.isRegularFile == true && (meta.size ?: 0L) > 0L) {
                    return runCatching { fs.read(dataPath) { readByteArray() } }.getOrNull()
                }
            }
        }

        return runCatching {
            val resp = imageHttpClient.get(url)
            if (!resp.status.isSuccess()) null else resp.readRawBytes()
        }.onFailure { MetaLog.w("Direct byte fetch failed for $url", it) }.getOrNull()
    }

    private suspend fun writeToPhotosOrFiles(fileName: String, bytes: ByteArray): SaveImageResult {
        val (ok, label) = runCatching {
            PlatformPhotosAndShare.saveImageToPhotos(bytes, fileName)
        }.getOrDefault(false to "Photos permission denied")
        if (ok) {
            return SaveImageResult.Success(label)
        }
        MetaLog.w("Photos save unavailable ($label), falling back to Files app NClientV3/Screen")
        return writeToAppFiles(fileName, bytes)
    }

    private fun writeToAppFiles(fileName: String, bytes: ByteArray): SaveImageResult {
        return runCatching {
            storageTree.ensureDirectories()
            val outFile = storageTree.screenFolder / fileName
            fs.write(outFile) { write(bytes) }
            SaveImageResult.Success("Files App (NClientV3/Screen)")
        }.getOrElse {
            SaveImageResult.Failure(it.message ?: "Write failed")
        }
    }
}
