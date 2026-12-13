package com.kana.meta.data.storage

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import coil3.ImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import com.kana.meta.core.model.Page
import com.kana.meta.core.policy.SavedImageConfig
import com.kana.meta.core.util.MetaLog
import com.kana.meta.data.cache.DISK_ONLY_PRELOAD_EXTRA
import com.kana.meta.data.prefs.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream

sealed interface SaveImageResult {
    data class Success(val destinationLabel: String, val fellBackFromSaf: Boolean = false) : SaveImageResult
    data class Failure(val message: String) : SaveImageResult
}

class PageImageSaver(
    private val appContext: Context,
    private val settingsStore: SettingsStore,
    private val storageTree: StorageTree,
    private val imageLoader: ImageLoader,
    private val imageHttpClient: OkHttpClient
) {

    @OptIn(ExperimentalCoilApi::class)
    suspend fun savePage(galleryId: Int, page: Page): SaveImageResult = withContext(Dispatchers.IO) {
        val ext = SavedImageConfig.normalizeExtension(page.localPath ?: page.imageUrl)
        val mime = SavedImageConfig.mimeTypeForExtension(ext)
        val fileName = SavedImageConfig.buildFileName("${galleryId}_${page.index + 1}", ext)
        val settings = settingsStore.current

        withPageSourceStream(page) { source ->
            when (settings.savedImageMode) {
                SavedImageConfig.Destination.CUSTOM_SAF -> {
                    val treeStr = settings.savedImageTreeUri
                    val safResult = if (!treeStr.isNullOrBlank()) {
                        writeStreamToSaf(Uri.parse(treeStr), fileName, mime, source, settings.savedImageTreeLabel)
                    } else {
                        null
                    }
                    if (safResult != null) {
                        safResult
                    } else {
                        val fallback = reopenOrCopyFallback(page, fileName, mime, source, safAttempted = !treeStr.isNullOrBlank())
                        when (fallback) {
                            is SaveImageResult.Success -> fallback.copy(fellBackFromSaf = true)
                            is SaveImageResult.Failure -> fallback
                        }
                    }
                }
                SavedImageConfig.Destination.PUBLIC_GALLERY -> {
                    val primary = writeStreamToPublicOrPrivate(fileName, mime, source)
                    if (primary is SaveImageResult.Success || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                        primary
                    } else {
                        withPageSourceStream(page) { fresh ->
                            writeStreamToAppPrivate(fileName, fresh)
                        } ?: primary
                    }
                }
                SavedImageConfig.Destination.APP_PRIVATE -> writeStreamToAppPrivate(fileName, source)
            }
        } ?: SaveImageResult.Failure("Unable to read image bytes")
    }

    suspend fun prepareShareUri(galleryId: Int, page: Page): Uri? = withContext(Dispatchers.IO) {
        val ext = SavedImageConfig.normalizeExtension(page.localPath ?: page.imageUrl)
        val shareDir = File(appContext.cacheDir, "shared_pages").apply { mkdirs() }
        pruneShareDir(shareDir)
        val file = File(shareDir, "meta_${galleryId}_${page.index + 1}.$ext")
        val copied = withPageSourceStream(page) { source ->
            runCatching {
                BufferedOutputStream(FileOutputStream(file), COPY_BUFFER_BYTES).use { out ->
                    copyStream(source, out)
                    out.flush()
                }
                true
            }.getOrDefault(false)
        } ?: false
        if (!copied) return@withContext null
        runCatching {
            FileProvider.getUriForFile(appContext, "${appContext.packageName}.provider", file)
        }.getOrNull()
    }

    private suspend fun reopenOrCopyFallback(
        page: Page,
        fileName: String,
        mime: String,
        initialSource: InputStream,
        safAttempted: Boolean
    ): SaveImageResult {
        if (!safAttempted) {
            return writeStreamToPublicOrPrivate(fileName, mime, initialSource)
        }
        return withPageSourceStream(page) { freshSource ->
            writeStreamToPublicOrPrivate(fileName, mime, freshSource)
        } ?: SaveImageResult.Failure("Unable to read image bytes")
    }

    @OptIn(ExperimentalCoilApi::class)
    private suspend fun <R> withPageSourceStream(page: Page, consumer: suspend (InputStream) -> R): R? {
        val localPath = page.localPath
        if (!localPath.isNullOrBlank()) {
            val f = File(localPath)
            if (f.isFile && f.length() > 0L) {
                return runCatching {
                    FileInputStream(f).use { input -> consumer(input) }
                }.getOrNull()
            }
        }
        val url = page.imageUrl
        if (url.isBlank()) return null

        val diskCache = imageLoader.diskCache
        if (diskCache != null) {
            diskCache.openSnapshot(url)?.use { snapshot ->
                val file = snapshot.data.toFile()
                if (file.isFile && file.length() > 0L) {
                    return runCatching {
                        FileInputStream(file).use { input -> consumer(input) }
                    }.getOrNull()
                }
            }
        }

        val req = ImageRequest.Builder(appContext)
            .data(url)
            .diskCacheKey(url)
            .memoryCachePolicy(CachePolicy.DISABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .apply { extras[DISK_ONLY_PRELOAD_EXTRA] = true }
            .build()
        runCatching { imageLoader.execute(req) }

        if (diskCache != null) {
            diskCache.openSnapshot(url)?.use { snapshot ->
                val file = snapshot.data.toFile()
                if (file.isFile && file.length() > 0L) {
                    return runCatching {
                        FileInputStream(file).use { input -> consumer(input) }
                    }.getOrNull()
                }
            }
        }

        return runCatching {
            imageHttpClient.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    null
                } else {
                    val body = resp.body ?: return@use null
                    body.byteStream().use { input -> consumer(input) }
                }
            }
        }.onFailure { MetaLog.w("Direct stream fetch failed for $url", it) }.getOrNull()
    }

    private fun writeStreamToSaf(
        treeUri: Uri,
        fileName: String,
        mime: String,
        source: InputStream,
        label: String
    ): SaveImageResult? {
        return runCatching {
            val tree = DocumentFile.fromTreeUri(appContext, treeUri) ?: return null
            if (!tree.canWrite()) return null
            tree.findFile(fileName)?.delete()
            val doc = tree.createFile(mime, fileName) ?: return null
            val out = appContext.contentResolver.openOutputStream(doc.uri) ?: return null
            BufferedOutputStream(out, COPY_BUFFER_BYTES).use { buffered ->
                copyStream(source, buffered)
                buffered.flush()
            }
            SaveImageResult.Success(label)
        }.getOrNull()
    }

    private fun writeStreamToPublicOrPrivate(
        fileName: String,
        mime: String,
        source: InputStream
    ): SaveImageResult {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = appContext.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, mime)
                put(
                    MediaStore.Images.Media.RELATIVE_PATH,
                    "${Environment.DIRECTORY_PICTURES}/${SavedImageConfig.PUBLIC_SUBFOLDER}"
                )
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            var insertedUri: Uri? = null
            return runCatching {
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return SaveImageResult.Failure("MediaStore insert returned null")
                insertedUri = uri
                val out = resolver.openOutputStream(uri)
                    ?: return SaveImageResult.Failure("Failed opening MediaStore output stream")
                BufferedOutputStream(out, COPY_BUFFER_BYTES).use { buffered ->
                    copyStream(source, buffered)
                    buffered.flush()
                }
                val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
                SaveImageResult.Success(SavedImageConfig.PUBLIC_DISPLAY_LABEL)
            }.getOrElse {
                insertedUri?.let { uri -> runCatching { resolver.delete(uri, null, null) } }
                MetaLog.w("MediaStore save failed, falling back to app-private", it)
                SaveImageResult.Failure(it.message ?: "MediaStore write failed")
            }
        }
        return writeStreamToAppPrivate(fileName, source)
    }

    private fun writeStreamToAppPrivate(fileName: String, source: InputStream): SaveImageResult {
        return runCatching {
            storageTree.ensureDirectories()
            val outFile = File(storageTree.screenFolder, fileName)
            BufferedOutputStream(FileOutputStream(outFile), COPY_BUFFER_BYTES).use { buffered ->
                copyStream(source, buffered)
                buffered.flush()
            }
            SaveImageResult.Success(SavedImageConfig.PRIVATE_DISPLAY_LABEL)
        }.getOrElse {
            SaveImageResult.Failure(it.message ?: "Write failed")
        }
    }

    private fun copyStream(source: InputStream, dest: OutputStream) {
        val buf = ByteArray(COPY_BUFFER_BYTES)
        while (true) {
            val read = source.read(buf)
            if (read <= 0) break
            dest.write(buf, 0, read)
        }
    }

    private fun pruneShareDir(shareDir: File) {
        val files = shareDir.listFiles() ?: return
        if (files.size <= MAX_SHARED_PAGE_FILES) return
        files.sortBy { it.lastModified() }
        val toDelete = files.size - MAX_SHARED_PAGE_FILES
        for (i in 0 until toDelete) {
            runCatching { files[i].delete() }
        }
    }

    companion object {
        private const val COPY_BUFFER_BYTES = 64 * 1024
        private const val MAX_SHARED_PAGE_FILES = 20
    }
}
