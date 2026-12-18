package com.kana.meta.data.storage

import coil3.ImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import com.kana.meta.core.model.Page
import com.kana.meta.core.policy.PageSourceResolution
import com.kana.meta.core.policy.ReaderLongPressPolicy
import com.kana.meta.core.policy.SavedImageConfig
import com.kana.meta.core.util.MetaLog
import com.kana.meta.core.util.runSuspendCatching
import com.kana.meta.data.archive.ArchiveDocumentEngine
import com.kana.meta.data.archive.ArchivePageUri
import com.kana.meta.data.cache.DISK_ONLY_PRELOAD_EXTRA
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.platform.PlatformCoilSupport
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformPaths
import com.kana.meta.platform.PlatformPhotosAndShare
import com.kana.meta.platform.PlatformTime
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
import okio.use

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
    private val cacheDir: Path = PlatformPaths.cacheDir,
    private val imageHttpClientProvider: () -> HttpClient = { imageHttpClient }
) {

    @OptIn(ExperimentalCoilApi::class)
    suspend fun inspectPageSource(
        page: Page,
        resolvedLocalPath: Path? = null
    ): PageSourceResolution = withContext(Dispatchers.IO) {
        val localCandidate = resolveExistingLocalPath(page, resolvedLocalPath)
        val archiveUri = page.localPath?.takeIf { ArchivePageUri.isArchiveUri(it) }
            ?: page.imageUrl.takeIf { ArchivePageUri.isArchiveUri(it) }
        if (localCandidate == null && archiveUri != null) {
            return@withContext ReaderLongPressPolicy.resolveSourcePriority(
                localFileExists = true,
                localPath = archiveUri,
                inDiskCache = false,
                remoteUrl = archiveUri
            )
        }
        val remoteUrl = page.imageUrl.takeIf { it.isNotBlank() }
        val inDiskCache = if (localCandidate == null && remoteUrl != null) {
            runCatching {
                imageLoader.diskCache?.openSnapshot(remoteUrl)?.use { snap ->
                    val meta = fs.metadataOrNull(snap.data)
                    meta?.isRegularFile == true && (meta.size ?: 0L) > 0L
                } ?: false
            }.getOrDefault(false)
        } else {
            false
        }
        ReaderLongPressPolicy.resolveSourcePriority(
            localFileExists = localCandidate != null,
            localPath = localCandidate?.toString(),
            inDiskCache = inDiskCache,
            remoteUrl = remoteUrl
        )
    }

    suspend fun savePage(
        galleryId: Int,
        page: Page,
        resolvedLocalPath: Path? = null
    ): SaveImageResult = withContext(Dispatchers.IO) {
        val effectiveLocal = resolveExistingLocalPath(page, resolvedLocalPath)
        val sourceBytes = resolveRawBytes(page, effectiveLocal)
            ?: return@withContext SaveImageResult.Failure("Unable to read image bytes")

        val headerLen = minOf(sourceBytes.size, 12)
        val (ext, _) = ReaderLongPressPolicy.resolveExtensionAndMime(
            localPath = effectiveLocal?.toString() ?: page.localPath,
            remoteUrl = page.imageUrl,
            headerBytes = sourceBytes,
            headerLength = headerLen
        )
        val fileName = SavedImageConfig.buildFileName("${galleryId}_${page.index + 1}", ext)
        val settings = settingsStore.current

        when (settings.savedImageMode) {
            SavedImageConfig.Destination.PUBLIC_GALLERY,
            SavedImageConfig.Destination.CUSTOM_SAF -> writeToPhotosOrFiles(fileName, sourceBytes)
            SavedImageConfig.Destination.APP_PRIVATE -> writeToAppFiles(fileName, sourceBytes)
        }
    }

    suspend fun prepareSharePath(
        galleryId: Int,
        page: Page,
        resolvedLocalPath: Path? = null
    ): Path? = withContext(Dispatchers.IO) {
        val effectiveLocal = resolveExistingLocalPath(page, resolvedLocalPath)
        val bytes = resolveRawBytes(page, effectiveLocal) ?: return@withContext null
        val headerLen = minOf(bytes.size, 12)
        val (ext, _) = ReaderLongPressPolicy.resolveExtensionAndMime(
            localPath = effectiveLocal?.toString() ?: page.localPath,
            remoteUrl = page.imageUrl,
            headerBytes = bytes,
            headerLength = headerLen
        )
        val shareDir = cacheDir / "shared_pages"
        runCatching {
            if (!fs.exists(shareDir)) fs.createDirectories(shareDir)
            pruneShareDir(shareDir)
            val file = shareDir / "meta_${galleryId}_${page.index + 1}.$ext"
            fs.write(file) { write(bytes) }
            file
        }.getOrNull()
    }

    suspend fun sharePage(
        galleryId: Int,
        page: Page,
        title: String,
        resolvedLocalPath: Path? = null
    ): Boolean {
        val path = prepareSharePath(galleryId, page, resolvedLocalPath) ?: return false
        PlatformPhotosAndShare.shareFile(path, title)
        return true
    }

    private fun resolveExistingLocalPath(page: Page, explicitLocalPath: Path?): Path? {
        if (explicitLocalPath != null) {
            val meta = runCatching { fs.metadataOrNull(explicitLocalPath) }.getOrNull()
            if (meta?.isRegularFile == true && (meta.size ?: 0L) > 0L) {
                return explicitLocalPath
            }
        }
        val embedded = page.localPath?.takeIf { it.isNotBlank() } ?: return null
        if (ArchivePageUri.isArchiveUri(embedded)) return null
        val candidate = embedded.toPath()
        val meta = runCatching { fs.metadataOrNull(candidate) }.getOrNull()
        return if (meta?.isRegularFile == true && (meta.size ?: 0L) > 0L) candidate else null
    }

    @OptIn(ExperimentalCoilApi::class)
    private suspend fun resolveRawBytes(page: Page, resolvedLocal: Path?): ByteArray? {
        if (resolvedLocal != null) {
            return runCatching { fs.read(resolvedLocal) { readByteArray() } }.getOrNull()
        }
        val archiveUri = page.localPath?.takeIf { ArchivePageUri.isArchiveUri(it) }
            ?: page.imageUrl.takeIf { ArchivePageUri.isArchiveUri(it) }
        if (archiveUri != null) {
            return ArchiveDocumentEngine.readArchivePageBytes(archiveUri, fs = fs)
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
        runSuspendCatching { imageLoader.execute(req) }

        if (diskCache != null) {
            diskCache.openSnapshot(url)?.use { snapshot ->
                val dataPath = snapshot.data
                val meta = runCatching { fs.metadataOrNull(dataPath) }.getOrNull()
                if (meta?.isRegularFile == true && (meta.size ?: 0L) > 0L) {
                    return runCatching { fs.read(dataPath) { readByteArray() } }.getOrNull()
                }
            }
        }

        return runSuspendCatching {
            val resp = imageHttpClientProvider().get(url)
            if (!resp.status.isSuccess()) null else resp.readRawBytes()
        }.onFailure { MetaLog.w("Direct byte fetch failed for $url", it) }.getOrNull()
    }

    private fun pruneShareDir(shareDir: Path) {
        runCatching {
            val cutoff = PlatformTime.currentTimeMillis() - SHARE_CACHE_MAX_AGE_MS
            val children = fs.list(shareDir)
                .filter { runCatching { fs.metadataOrNull(it)?.isRegularFile == true }.getOrDefault(false) }
                .sortedByDescending { PlatformFs.lastModifiedMillis(it) }
            children.forEachIndexed { idx, file ->
                if (idx >= SHARE_CACHE_KEEP_COUNT || PlatformFs.lastModifiedMillis(file) < cutoff) {
                    runCatching { fs.delete(file, mustExist = false) }
                }
            }
        }
    }

    private suspend fun writeToPhotosOrFiles(fileName: String, bytes: ByteArray): SaveImageResult {
        val (ok, label) = runSuspendCatching {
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

    private companion object {
        const val SHARE_CACHE_KEEP_COUNT = 12
        const val SHARE_CACHE_MAX_AGE_MS = 24L * 60L * 60L * 1000L
    }
}
