package com.maxwai.nclientv3.data.storage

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
import com.maxwai.nclientv3.core.model.Page
import com.maxwai.nclientv3.core.policy.SavedImageConfig
import com.maxwai.nclientv3.core.util.MetaLog
import com.maxwai.nclientv3.data.prefs.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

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
        val sourceBytes = resolveRawBytes(page)
            ?: return@withContext SaveImageResult.Failure("Unable to read image bytes")

        val ext = SavedImageConfig.normalizeExtension(page.localPath ?: page.imageUrl)
        val mime = SavedImageConfig.mimeTypeForExtension(ext)
        val fileName = SavedImageConfig.buildFileName("${galleryId}_${page.index + 1}", ext)
        val settings = settingsStore.current

        when (settings.savedImageMode) {
            SavedImageConfig.Destination.CUSTOM_SAF -> {
                val treeStr = settings.savedImageTreeUri
                val safResult = if (!treeStr.isNullOrBlank()) {
                    writeToSaf(Uri.parse(treeStr), fileName, mime, sourceBytes, settings.savedImageTreeLabel)
                } else {
                    null
                }
                if (safResult != null) return@withContext safResult
                val fallback = writeToPublicOrPrivate(fileName, mime, sourceBytes)
                when (fallback) {
                    is SaveImageResult.Success -> fallback.copy(fellBackFromSaf = true)
                    is SaveImageResult.Failure -> fallback
                }
            }
            SavedImageConfig.Destination.PUBLIC_GALLERY -> writeToPublicOrPrivate(fileName, mime, sourceBytes)
            SavedImageConfig.Destination.APP_PRIVATE -> writeToAppPrivate(fileName, sourceBytes)
        }
    }

    suspend fun prepareShareUri(galleryId: Int, page: Page): Uri? = withContext(Dispatchers.IO) {
        val bytes = resolveRawBytes(page) ?: return@withContext null
        val ext = SavedImageConfig.normalizeExtension(page.localPath ?: page.imageUrl)
        val shareDir = File(appContext.cacheDir, "shared_pages").apply { mkdirs() }
        val file = File(shareDir, "meta_${galleryId}_${page.index + 1}.$ext")
        runCatching {
            FileOutputStream(file).use { it.write(bytes) }
            FileProvider.getUriForFile(appContext, "${appContext.packageName}.provider", file)
        }.getOrNull()
    }

    @OptIn(ExperimentalCoilApi::class)
    private suspend fun resolveRawBytes(page: Page): ByteArray? {
        val localPath = page.localPath
        if (!localPath.isNullOrBlank()) {
            val f = File(localPath)
            if (f.isFile && f.length() > 0L) {
                return runCatching { FileInputStream(f).use { it.readBytes() } }.getOrNull()
            }
        }
        val url = page.imageUrl
        if (url.isBlank()) return null

        val diskCache = imageLoader.diskCache
        if (diskCache != null) {
            diskCache.openSnapshot(url)?.use { snapshot ->
                val file = snapshot.data.toFile()
                if (file.isFile && file.length() > 0L) {
                    return runCatching { file.readBytes() }.getOrNull()
                }
            }
        }

        val req = ImageRequest.Builder(appContext)
            .data(url)
            .memoryCachePolicy(CachePolicy.DISABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .build()
        runCatching { imageLoader.execute(req) }

        if (diskCache != null) {
            diskCache.openSnapshot(url)?.use { snapshot ->
                val file = snapshot.data.toFile()
                if (file.isFile && file.length() > 0L) {
                    return runCatching { file.readBytes() }.getOrNull()
                }
            }
        }

        return runCatching {
            imageHttpClient.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                if (!resp.isSuccessful) null else resp.body?.bytes()
            }
        }.onFailure { MetaLog.w("Direct byte fetch failed for $url", it) }.getOrNull()
    }

    private fun writeToSaf(
        treeUri: Uri,
        fileName: String,
        mime: String,
        bytes: ByteArray,
        label: String
    ): SaveImageResult? {
        return runCatching {
            val tree = DocumentFile.fromTreeUri(appContext, treeUri) ?: return null
            if (!tree.canWrite()) return null
            tree.findFile(fileName)?.delete()
            val doc = tree.createFile(mime, fileName) ?: return null
            appContext.contentResolver.openOutputStream(doc.uri)?.use { out ->
                out.write(bytes)
                out.flush()
            } ?: return null
            SaveImageResult.Success(label)
        }.getOrNull()
    }

    private fun writeToPublicOrPrivate(fileName: String, mime: String, bytes: ByteArray): SaveImageResult {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return runCatching {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, mime)
                    put(
                        MediaStore.Images.Media.RELATIVE_PATH,
                        "${Environment.DIRECTORY_PICTURES}/${SavedImageConfig.PUBLIC_SUBFOLDER}"
                    )
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = appContext.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return SaveImageResult.Failure("MediaStore insert returned null")
                resolver.openOutputStream(uri)?.use { out ->
                    out.write(bytes)
                    out.flush()
                } ?: return SaveImageResult.Failure("Failed opening MediaStore output stream")
                val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
                SaveImageResult.Success(SavedImageConfig.PUBLIC_DISPLAY_LABEL)
            }.getOrElse {
                MetaLog.w("MediaStore save failed, falling back to app-private", it)
                writeToAppPrivate(fileName, bytes)
            }
        }
        return writeToAppPrivate(fileName, bytes)
    }

    private fun writeToAppPrivate(fileName: String, bytes: ByteArray): SaveImageResult {
        return runCatching {
            storageTree.ensureDirectories()
            val outFile = File(storageTree.screenFolder, fileName)
            FileOutputStream(outFile).use { it.write(bytes) }
            SaveImageResult.Success(SavedImageConfig.PRIVATE_DISPLAY_LABEL)
        }.getOrElse {
            SaveImageResult.Failure(it.message ?: "Write failed")
        }
    }
}
