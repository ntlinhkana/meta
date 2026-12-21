package com.kana.meta.data.storage

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.IOException
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.SequenceInputStream

sealed interface SaveImageResult {
    data class Success(val destinationLabel: String, val fellBackFromSaf: Boolean = false) : SaveImageResult
    data class Failure(val message: String) : SaveImageResult
}

data class PreparedShareFile(
    val uri: Uri,
    val mimeType: String,
    val fileName: String
)

class PageImageSaver(
    private val appContext: Context,
    private val settingsStore: SettingsStore,
    private val storageTree: StorageTree,
    private val imageLoader: ImageLoader,
    private val imageHttpClient: OkHttpClient
) {

    suspend fun inspectPageSource(page: Page, resolvedLocalFile: File? = null): PageSourceResolution =
        withContext(Dispatchers.IO) {
            val archiveUri = resolveArchivePageUri(page)
            if (archiveUri != null) {
                return@withContext ReaderLongPressPolicy.resolveSourcePriority(
                    localFileExists = true,
                    localPath = archiveUri,
                    inDiskCache = false,
                    remoteUrl = null
                )
            }
            val localCandidate = resolveExistingLocalFile(page, resolvedLocalFile)
            val remoteUrl = page.imageUrl.takeIf { it.isNotBlank() }
            val inDiskCache = if (localCandidate == null && remoteUrl != null) {
                runCatching {
                    imageLoader.diskCache?.openSnapshot(remoteUrl)?.use { snap ->
                        snap.data.toFile().let { it.isFile && it.length() > 0L }
                    } ?: false
                }.getOrDefault(false)
            } else {
                false
            }
            ReaderLongPressPolicy.resolveSourcePriority(
                localFileExists = localCandidate != null,
                localPath = localCandidate?.absolutePath,
                inDiskCache = inDiskCache,
                remoteUrl = remoteUrl
            )
        }

    @OptIn(ExperimentalCoilApi::class)
    suspend fun savePage(
        galleryId: Int,
        page: Page,
        resolvedLocalFile: File? = null
    ): SaveImageResult = withContext(Dispatchers.IO) {
        val effectiveLocal = resolveExistingLocalFile(page, resolvedLocalFile)
        val settings = settingsStore.current

        withPageSourceStream(page, effectiveLocal) { source ->
            val header = ByteArray(12)
            val headerRead = readHeaderBytes(source, header)
            val fullStream = if (headerRead > 0) {
                SequenceInputStream(ByteArrayInputStream(header, 0, headerRead), source)
            } else {
                source
            }
            val (ext, mime) = ReaderLongPressPolicy.resolveExtensionAndMime(
                localPath = effectiveLocal?.absolutePath ?: page.localPath,
                remoteUrl = page.imageUrl,
                headerBytes = header,
                headerLength = headerRead
            )
            val fileName = SavedImageConfig.buildFileName("${galleryId}_${page.index + 1}", ext)
            when (settings.savedImageMode) {
                SavedImageConfig.Destination.CUSTOM_SAF -> {
                    val treeStr = settings.savedImageTreeUri
                    val safResult = if (!treeStr.isNullOrBlank()) {
                        writeStreamToSaf(treeStr.toUri(), fileName, mime, fullStream, settings.savedImageTreeLabel)
                    } else {
                        null
                    }
                    if (safResult != null) {
                        safResult
                    } else {
                        val fallback = reopenOrCopyFallback(
                            page = page,
                            resolvedLocalFile = effectiveLocal,
                            fileName = fileName,
                            mime = mime,
                            initialSource = fullStream,
                            safAttempted = !treeStr.isNullOrBlank()
                        )
                        when (fallback) {
                            is SaveImageResult.Success -> fallback.copy(fellBackFromSaf = true)
                            is SaveImageResult.Failure -> fallback
                        }
                    }
                }
                SavedImageConfig.Destination.PUBLIC_GALLERY -> {
                    val primary = writeStreamToPublicOrPrivate(fileName, mime, fullStream)
                    if (primary is SaveImageResult.Success || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                        primary
                    } else {
                        withPageSourceStream(page, effectiveLocal) { fresh ->
                            writeStreamToAppPrivate(fileName, fresh)
                        } ?: primary
                    }
                }
                SavedImageConfig.Destination.APP_PRIVATE -> writeStreamToAppPrivate(fileName, fullStream)
            }
        } ?: SaveImageResult.Failure("Unable to read image bytes")
    }

    suspend fun prepareShareFile(
        galleryId: Int,
        page: Page,
        resolvedLocalFile: File? = null
    ): PreparedShareFile? = withContext(Dispatchers.IO) {
        val effectiveLocal = resolveExistingLocalFile(page, resolvedLocalFile)
        val shareDir = File(appContext.cacheDir, "shared_pages").apply { mkdirs() }
        pruneShareDir(shareDir)

        val result = withPageSourceStream(page, effectiveLocal) { source ->
            val header = ByteArray(12)
            val headerRead = readHeaderBytes(source, header)
            val (ext, mime) = ReaderLongPressPolicy.resolveExtensionAndMime(
                localPath = effectiveLocal?.absolutePath ?: page.localPath,
                remoteUrl = page.imageUrl,
                headerBytes = header,
                headerLength = headerRead
            )
            val fileName = "meta_${galleryId}_${page.index + 1}.$ext"
            val file = File(shareDir, fileName)
            val fullStream = if (headerRead > 0) {
                SequenceInputStream(ByteArrayInputStream(header, 0, headerRead), source)
            } else {
                source
            }
            val written = runCatching {
                BufferedOutputStream(FileOutputStream(file), COPY_BUFFER_BYTES).use { out ->
                    val bytes = copyStream(fullStream, out)
                    out.flush()
                    bytes
                }
            }.getOrDefault(0L)
            if (written <= 0L) {
                runCatching { file.delete() }
                null
            } else {
                Triple(file, mime, fileName)
            }
        } ?: return@withContext null

        val (file, mime, fileName) = result
        val uri = runCatching {
            FileProvider.getUriForFile(appContext, "${appContext.packageName}.provider", file)
        }.getOrNull() ?: return@withContext null
        PreparedShareFile(uri = uri, mimeType = mime, fileName = fileName)
    }

    suspend fun prepareShareUri(galleryId: Int, page: Page): Uri? {
        return prepareShareFile(galleryId, page)?.uri
    }

    private fun resolveArchivePageUri(page: Page): String? {
        return page.localPath?.takeIf { ArchivePageUri.isArchiveUri(it) }
            ?: page.imageUrl.takeIf { ArchivePageUri.isArchiveUri(it) }
    }

    private fun resolveExistingLocalFile(page: Page, overrideFile: File?): File? {
        if (overrideFile != null && overrideFile.isFile && overrideFile.length() > 0L) {
            return overrideFile
        }
        val localPath = page.localPath
        if (!localPath.isNullOrBlank() && !ArchivePageUri.isArchiveUri(localPath)) {
            val f = File(localPath)
            if (f.isFile && f.length() > 0L) {
                return f
            }
        }
        return null
    }

    private fun readHeaderBytes(source: InputStream, dest: ByteArray): Int {
        var offset = 0
        while (offset < dest.size) {
            val r = source.read(dest, offset, dest.size - offset)
            if (r <= 0) break
            offset += r
        }
        return offset
    }

    private suspend fun reopenOrCopyFallback(
        page: Page,
        resolvedLocalFile: File?,
        fileName: String,
        mime: String,
        initialSource: InputStream,
        safAttempted: Boolean
    ): SaveImageResult {
        if (!safAttempted) {
            return writeStreamToPublicOrPrivate(fileName, mime, initialSource)
        }
        return withPageSourceStream(page, resolvedLocalFile) { freshSource ->
            writeStreamToPublicOrPrivate(fileName, mime, freshSource)
        } ?: SaveImageResult.Failure("Unable to read image bytes")
    }

    @OptIn(ExperimentalCoilApi::class)
    private suspend fun <R> withPageSourceStream(
        page: Page,
        resolvedLocalFile: File? = null,
        consumer: suspend (InputStream) -> R
    ): R? {
        val localFile = resolveExistingLocalFile(page, resolvedLocalFile)
        if (localFile != null) {
            return runSuspendCatching {
                FileInputStream(localFile).use { input -> consumer(input) }
            }.getOrNull()
        }
        val archiveUri = resolveArchivePageUri(page)
        if (archiveUri != null) {
            val opened = ArchiveDocumentEngine.openArchivePageStream(archiveUri) ?: return null
            return runSuspendCatching {
                opened.first.use { input -> consumer(input) }
            }.getOrNull()
        }
        val url = page.imageUrl
        if (url.isBlank()) return null

        val diskCache = imageLoader.diskCache
        if (diskCache != null) {
            diskCache.openSnapshot(url)?.use { snapshot ->
                val file = snapshot.data.toFile()
                if (file.isFile && file.length() > 0L) {
                    return runSuspendCatching {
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
        runSuspendCatching { imageLoader.execute(req) }

        if (diskCache != null) {
            diskCache.openSnapshot(url)?.use { snapshot ->
                val file = snapshot.data.toFile()
                if (file.isFile && file.length() > 0L) {
                    return runSuspendCatching {
                        FileInputStream(file).use { input -> consumer(input) }
                    }.getOrNull()
                }
            }
        }

        return runSuspendCatching {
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
        var createdDoc: DocumentFile? = null
        return runCatching {
            val tree = DocumentFile.fromTreeUri(appContext, treeUri) ?: return null
            if (!tree.canWrite()) return null
            tree.findFile(fileName)?.delete()
            val doc = tree.createFile(mime, fileName) ?: return null
            createdDoc = doc
            val out = appContext.contentResolver.openOutputStream(doc.uri)
                ?: throw IOException("Failed opening SAF output stream")
            BufferedOutputStream(out, COPY_BUFFER_BYTES).use { buffered ->
                copyStream(source, buffered)
                buffered.flush()
            }
            SaveImageResult.Success(label)
        }.onFailure {
            runCatching { createdDoc?.delete() }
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
                    ?: throw IOException("MediaStore insert returned null")
                insertedUri = uri
                val out = resolver.openOutputStream(uri)
                    ?: throw IOException("Failed opening MediaStore output stream")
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
        var tmpFile: File? = null
        return runCatching {
            storageTree.ensureDirectories()
            val outFile = File(storageTree.screenFolder, fileName)
            val staged = File(storageTree.screenFolder, "$fileName.tmp.${System.nanoTime()}")
            tmpFile = staged
            BufferedOutputStream(FileOutputStream(staged), COPY_BUFFER_BYTES).use { buffered ->
                copyStream(source, buffered)
                buffered.flush()
            }
            if (!staged.renameTo(outFile)) {
                if (outFile.exists()) outFile.delete()
                if (!staged.renameTo(outFile)) {
                    staged.copyTo(outFile, overwrite = true)
                    staged.delete()
                }
            }
            SaveImageResult.Success(SavedImageConfig.PRIVATE_DISPLAY_LABEL)
        }.getOrElse {
            runCatching { tmpFile?.delete() }
            SaveImageResult.Failure(it.message ?: "Write failed")
        }
    }

    private fun copyStream(source: InputStream, dest: OutputStream): Long {
        val buf = ByteArray(COPY_BUFFER_BYTES)
        var total = 0L
        while (true) {
            val read = source.read(buf)
            if (read <= 0) break
            dest.write(buf, 0, read)
            total += read
        }
        return total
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
