package com.kana.meta.data.update

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.runtime.Immutable
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import com.kana.meta.BuildConfig
import com.kana.meta.R
import com.kana.meta.core.policy.OtaManifest
import com.kana.meta.core.policy.OtaReleaseInfo
import com.kana.meta.core.policy.OtaUpdatePolicy
import com.kana.meta.core.util.runSuspendCatching
import com.kana.meta.data.download.MetaNotificationHelper
import com.kana.meta.data.prefs.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

enum class OtaPhase {
    IDLE,
    CHECKING,
    UP_TO_DATE,
    AVAILABLE,
    DOWNLOADING,
    READY_TO_INSTALL,
    ERROR
}

@Immutable
data class AppUpdateUiState(
    val phase: OtaPhase = OtaPhase.IDLE,
    val showSheet: Boolean = false,
    val manifest: OtaManifest? = null,
    val candidate: OtaReleaseInfo? = null,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val downloadedApkPath: String? = null,
    val packageMismatchWarning: Boolean = false,
    val errorMessage: String? = null,
    val lastCheckedAtMs: Long = 0L
) {
    val progressFraction: Float
        get() = if (totalBytes > 0L) {
            (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
}

class AppUpdateManager(
    private val appContext: Context,
    private val settingsStore: SettingsStore,
    private val notifications: MetaNotificationHelper? = null,
    private val manifestUrl: String = OtaUpdatePolicy.DEFAULT_MANIFEST_URL,
    private val customHttpClient: OkHttpClient? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val otaUserAgent: String = "Meta/${BuildConfig.VERSION_NAME} (Android ${Build.VERSION.SDK_INT})"
    private val httpClient: OkHttpClient by lazy {
        customHttpClient ?: OkHttpClient.Builder()
            .cookieJar(CookieJar.NO_COOKIES)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }
    private val activeDownloadCall = AtomicReference<Call?>(null)
    private val downloadGeneration = AtomicLong(0L)
    private val downloadStateLock = Any()

    @Volatile
    private var activePartFileName: String? = null

    private val _state = MutableStateFlow(AppUpdateUiState())
    val state: StateFlow<AppUpdateUiState> = _state.asStateFlow()

    @Volatile
    private var checkJob: Job? = null

    @Volatile
    private var downloadJob: Job? = null
    private var startupChecked: Boolean = false

    val updatesDir: File
        get() = File(appContext.cacheDir, "ota_updates").apply { mkdirs() }

    fun cleanupStaleApks() {
        scope.launch {
            runCatching {
                val dir = updatesDir
                val currentCode = BuildConfig.VERSION_CODE
                val currentSha = BuildConfig.GIT_COMMIT_SHA
                dir.listFiles()?.forEach { file ->
                    if (!file.isFile) return@forEach
                    val activeName = activePartFileName
                    if (activeName != null && file.name == activeName) {
                        return@forEach
                    }
                    if (file.name.endsWith(".part")) {
                        if (downloadJob?.isActive == true) {
                            return@forEach
                        }
                        file.delete()
                        return@forEach
                    }
                    if (OtaUpdatePolicy.isStaleCachedApk(file.name, currentCode, currentSha)) {
                        file.delete()
                    }
                }
            }
        }
    }

    fun checkOnStartupIfEnabled() {
        if (startupChecked) return
        startupChecked = true
        if (!settingsStore.current.checkUpdateOnStartup) return
        checkForUpdates(userInitiated = false)
    }

    fun checkForUpdates(
        userInitiated: Boolean,
        onStatusMessage: ((String) -> Unit)? = null
    ) {
        if (checkJob?.isActive == true) return
        if (downloadJob?.isActive == true || _state.value.phase == OtaPhase.DOWNLOADING) return
        checkJob = scope.launch {
            if (downloadJob?.isActive == true || _state.value.phase == OtaPhase.DOWNLOADING) return@launch
            _state.update {
                if (it.phase == OtaPhase.DOWNLOADING) {
                    it
                } else {
                    it.copy(
                        phase = OtaPhase.CHECKING,
                        errorMessage = null
                    )
                }
            }
            val result = runSuspendCatching { fetchManifest() }
            if (downloadJob?.isActive == true || _state.value.phase == OtaPhase.DOWNLOADING) return@launch
            result.onSuccess { manifest ->
                val includeBeta = settingsStore.current.receiveBetaUpdates
                val candidate = OtaUpdatePolicy.selectCandidate(manifest, includeBeta)
                val available = OtaUpdatePolicy.isUpdateAvailable(
                    currentVersionCode = BuildConfig.VERSION_CODE,
                    deviceSdkInt = Build.VERSION.SDK_INT,
                    manifest = manifest,
                    candidate = candidate,
                    currentCommitSha = BuildConfig.GIT_COMMIT_SHA
                )
                val mismatch = !OtaUpdatePolicy.isPackageCompatibleForInPlaceUpdate(
                    installedApplicationId = BuildConfig.APPLICATION_ID,
                    manifestApplicationId = manifest.applicationId
                )
                if (downloadJob?.isActive == true || _state.value.phase == OtaPhase.DOWNLOADING) return@launch
                if (available && candidate != null) {
                    val existingApk = resolveValidCachedApk(candidate)
                    val snap = settingsStore.current
                    val dismissedForCandidate = !userInitiated &&
                        snap.dismissedOtaVersionCode == candidate.versionCode &&
                        snap.dismissedOtaCommitSha.equals(candidate.commitSha.trim(), ignoreCase = true)
                    _state.update {
                        if (it.phase == OtaPhase.DOWNLOADING) {
                            it
                        } else {
                            it.copy(
                                phase = if (existingApk != null) OtaPhase.READY_TO_INSTALL else OtaPhase.AVAILABLE,
                                showSheet = !dismissedForCandidate,
                                manifest = manifest,
                                candidate = candidate,
                                downloadedApkPath = existingApk?.absolutePath,
                                downloadedBytes = existingApk?.length() ?: 0L,
                                totalBytes = existingApk?.length() ?: candidate.sizeBytes,
                                packageMismatchWarning = mismatch,
                                errorMessage = null,
                                lastCheckedAtMs = System.currentTimeMillis()
                            )
                        }
                    }
                } else {
                    _state.update {
                        if (it.phase == OtaPhase.DOWNLOADING) {
                            it
                        } else {
                            it.copy(
                                phase = OtaPhase.UP_TO_DATE,
                                showSheet = false,
                                manifest = manifest,
                                candidate = candidate,
                                errorMessage = null,
                                lastCheckedAtMs = System.currentTimeMillis()
                            )
                        }
                    }
                    if (userInitiated) {
                        val currentDisplay = OtaUpdatePolicy.formatDisplayVersion(
                            BuildConfig.VERSION_NAME,
                            BuildConfig.VERSION_CODE
                        )
                        withContext(Dispatchers.Main) {
                            onStatusMessage?.invoke("Up to date · $currentDisplay")
                        }
                    }
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                if (downloadJob?.isActive == true || _state.value.phase == OtaPhase.DOWNLOADING) return@launch
                val msg = err.message?.takeIf { it.isNotBlank() } ?: "Unable to check for updates"
                _state.update {
                    if (it.phase == OtaPhase.DOWNLOADING) {
                        it
                    } else {
                        it.copy(
                            phase = if (userInitiated) OtaPhase.ERROR else OtaPhase.IDLE,
                            errorMessage = if (userInitiated) msg else null,
                            lastCheckedAtMs = System.currentTimeMillis()
                        )
                    }
                }
                if (userInitiated) {
                    withContext(Dispatchers.Main) {
                        onStatusMessage?.invoke("Update check failed")
                    }
                }
            }
        }
    }

    fun openUpdateSheetIfAvailable() {
        val st = _state.value
        if (st.candidate != null && st.phase in setOf(
                OtaPhase.AVAILABLE,
                OtaPhase.DOWNLOADING,
                OtaPhase.READY_TO_INSTALL,
                OtaPhase.ERROR
            )
        ) {
            _state.update { it.copy(showSheet = true) }
        }
    }

    fun dismissSheet() {
        _state.update { it.copy(showSheet = false) }
    }

    fun dismissLater() {
        val candidate = _state.value.candidate
        if (candidate != null) {
            settingsStore.setDismissedOtaCandidate(
                versionCode = candidate.versionCode,
                commitSha = candidate.commitSha
            )
        }
        _state.update { it.copy(showSheet = false) }
    }

    fun cancelDownload() {
        synchronized(downloadStateLock) {
            downloadGeneration.incrementAndGet()
            activePartFileName = null
        }
        activeDownloadCall.getAndSet(null)?.cancel()
        downloadJob?.cancel()
        downloadJob = null
        notifications?.cancel(OTA_NOTIFICATION_ID)
        _state.update {
            it.copy(
                phase = if (it.candidate != null) OtaPhase.AVAILABLE else OtaPhase.IDLE,
                downloadedBytes = 0L,
                errorMessage = null
            )
        }
    }

    private fun postOtaProgressNotification(written: Long, total: Long) {
        val helper = notifications ?: return
        helper.ensureChannels()
        val disguise = settingsStore.current.isCalculatorDisguiseActive
        val pct = if (total > 0L) ((written * 100L) / total).toInt().coerceIn(0, 100) else 0
        val title = if (disguise) "Updating data..." else "Downloading Meta Update"
        val body = if (disguise) "Processing files... ($pct%)" else "Downloading package ($pct%)"
        val notif = NotificationCompat.Builder(appContext, MetaNotificationHelper.CHANNEL_DOWNLOADS)
            .setSmallIcon(R.drawable.ic_meta_download)
            .setContentTitle(title)
            .setContentText(body)
            .setProgress(100, pct, total <= 0L)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .apply {
                if (disguise) setVisibility(NotificationCompat.VISIBILITY_SECRET)
            }
            .build()
        helper.notifySafe(OTA_NOTIFICATION_ID, notif)
    }

    fun startDownload(onReadyToInstall: ((File) -> Unit)? = null) {
        val candidate = _state.value.candidate ?: return
        if (downloadJob?.isActive == true) return
        val gen = downloadGeneration.incrementAndGet()
        downloadJob = scope.launch {
            if (downloadGeneration.get() != gen) return@launch
            val cached = resolveValidCachedApk(candidate)
            if (cached != null) {
                if (downloadGeneration.get() != gen) return@launch
                _state.update {
                    it.copy(
                        phase = OtaPhase.READY_TO_INSTALL,
                        downloadedApkPath = cached.absolutePath,
                        downloadedBytes = cached.length(),
                        totalBytes = cached.length(),
                        errorMessage = null
                    )
                }
                withContext(Dispatchers.Main) {
                    if (downloadGeneration.get() == gen) {
                        onReadyToInstall?.invoke(cached)
                    }
                }
                return@launch
            }

            if (downloadGeneration.get() != gen) return@launch
            _state.update {
                it.copy(
                    phase = OtaPhase.DOWNLOADING,
                    downloadedBytes = 0L,
                    totalBytes = candidate.sizeBytes,
                    errorMessage = null
                )
            }

            val fileName = OtaUpdatePolicy.formatApkFileName(
                versionName = candidate.versionName,
                versionCode = candidate.versionCode,
                commitSha = if (candidate.channel.equals("beta", ignoreCase = true)) candidate.commitSha else ""
            )
            val targetFile = File(updatesDir, fileName)
            val partFile = File(updatesDir, "$fileName.$gen.part")
            synchronized(downloadStateLock) {
                if (downloadGeneration.get() != gen) return@launch
                activePartFileName = partFile.name
            }

            var call: Call? = null
            try {
                if (!OtaUpdatePolicy.isSafeApkDownloadUrl(candidate.apkUrl)) {
                    throw IOException("Invalid or untrusted APK download URL")
                }
                val req = Request.Builder()
                    .url(candidate.apkUrl)
                    .header("User-Agent", otaUserAgent)
                    .header("Accept", "application/octet-stream")
                    .get()
                    .build()

                val createdCall = httpClient.newCall(req)
                call = createdCall
                while (true) {
                    if (downloadGeneration.get() != gen) {
                        throw CancellationException("Download canceled")
                    }
                    val prev = activeDownloadCall.get()
                    if (activeDownloadCall.compareAndSet(prev, createdCall)) {
                        if (downloadGeneration.get() != gen || !currentCoroutineContext().isActive) {
                            activeDownloadCall.compareAndSet(createdCall, null)
                            createdCall.cancel()
                            throw CancellationException("Download canceled")
                        }
                        break
                    }
                }
                try {
                    createdCall.execute().use { resp ->
                        if (downloadGeneration.get() != gen) {
                            throw CancellationException("Download canceled")
                        }
                        val finalUrl = resp.request.url
                        if (!finalUrl.isHttps || !OtaUpdatePolicy.isAllowedOtaHost(finalUrl.host)) {
                            throw IOException("Blocked insecure or untrusted APK redirect (${finalUrl.scheme}://${finalUrl.host})")
                        }
                        if (!resp.isSuccessful) {
                            throw IOException(OtaUpdatePolicy.formatHttpErrorMessage(resp.code, isManifest = false))
                        }
                        val contentType = resp.header("Content-Type")
                        if (!OtaUpdatePolicy.isAcceptableApkContentType(contentType)) {
                            throw IOException("Unexpected response type (${contentType.orEmpty().ifBlank { "unknown" }})")
                        }
                        val body = resp.body
                        val responseContentLength = body.contentLength()
                        val contentLength = responseContentLength.takeIf { it > 0L } ?: candidate.sizeBytes
                        if (downloadGeneration.get() == gen) {
                            _state.update { it.copy(totalBytes = contentLength) }
                        }

                        val digest = MessageDigest.getInstance("SHA-256")
                        val buffer = ByteArray(IO_BUFFER_BYTES)
                        val magicHeader = ByteArray(4)
                        var magicCaptured = 0
                        var written = 0L
                        var lastEmit = 0L

                        body.byteStream().use { input ->
                            BufferedOutputStream(FileOutputStream(partFile), IO_BUFFER_BYTES).use { output ->
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    if (downloadGeneration.get() != gen) {
                                        throw CancellationException("Download canceled")
                                    }
                                    val read = input.read(buffer)
                                    if (read < 0) break
                                    if (magicCaptured < 4) {
                                        val take = minOf(read, 4 - magicCaptured)
                                        System.arraycopy(buffer, 0, magicHeader, magicCaptured, take)
                                        magicCaptured += take
                                        if (magicCaptured == 4 && !OtaUpdatePolicy.hasApkZipMagic(magicHeader, 4)) {
                                            throw IOException("Downloaded file is not a valid APK package")
                                        }
                                    }
                                    output.write(buffer, 0, read)
                                    digest.update(buffer, 0, read)
                                    written += read
                                    val now = SystemClock.elapsedRealtime()
                                    if (now - lastEmit >= 120L || written == contentLength) {
                                        lastEmit = now
                                        if (downloadGeneration.get() == gen) {
                                            _state.update {
                                                it.copy(
                                                    downloadedBytes = written,
                                                    totalBytes = maxOf(contentLength, written)
                                                )
                                            }
                                            postOtaProgressNotification(written, maxOf(contentLength, written))
                                        }
                                    }
                                }
                                output.flush()
                            }
                        }

                        if (downloadGeneration.get() != gen || !currentCoroutineContext().isActive) {
                            throw CancellationException("Download canceled")
                        }

                        if (written < 100_000L) {
                            partFile.delete()
                            throw IOException("Downloaded APK file is incomplete")
                        }

                        if (responseContentLength > 0L && written != responseContentLength) {
                            partFile.delete()
                            throw IOException("Downloaded APK size mismatch (expected $responseContentLength bytes, got $written)")
                        }

                        if (candidate.sizeBytes > 0L && written != candidate.sizeBytes) {
                            partFile.delete()
                            throw IOException("Downloaded APK size does not match manifest (expected ${candidate.sizeBytes} bytes, got $written)")
                        }

                        val actualSha = bytesToHex(digest.digest())
                        if (!OtaUpdatePolicy.isSha256Valid(candidate.sha256, actualSha)) {
                            partFile.delete()
                            throw IOException("APK checksum verification failed")
                        }

                        if (downloadGeneration.get() != gen || !currentCoroutineContext().isActive) {
                            throw CancellationException("Download canceled")
                        }

                        if (targetFile.exists()) targetFile.delete()
                        if (!partFile.renameTo(targetFile)) {
                            partFile.copyTo(targetFile, overwrite = true)
                            partFile.delete()
                        }

                        if (downloadGeneration.get() != gen) return@use
                        notifications?.cancel(OTA_NOTIFICATION_ID)
                        _state.update {
                            it.copy(
                                phase = OtaPhase.READY_TO_INSTALL,
                                downloadedApkPath = targetFile.absolutePath,
                                downloadedBytes = targetFile.length(),
                                totalBytes = targetFile.length(),
                                errorMessage = null
                            )
                        }
                        withContext(Dispatchers.Main) {
                            if (downloadGeneration.get() == gen) {
                                onReadyToInstall?.invoke(targetFile)
                            }
                        }
                    }
                } finally {
                    activeDownloadCall.compareAndSet(createdCall, null)
                }
            } catch (e: CancellationException) {
                runCatching { partFile.delete() }
                if (downloadGeneration.get() == gen) {
                    notifications?.cancel(OTA_NOTIFICATION_ID)
                }
                throw e
            } catch (t: Throwable) {
                runCatching { partFile.delete() }
                val canceled = !currentCoroutineContext().isActive ||
                    call?.isCanceled() == true ||
                    downloadGeneration.get() != gen
                if (downloadGeneration.get() == gen) {
                    notifications?.cancel(OTA_NOTIFICATION_ID)
                }
                if (canceled) {
                    return@launch
                }
                if (downloadGeneration.get() == gen) {
                    _state.update {
                        it.copy(
                            phase = OtaPhase.ERROR,
                            errorMessage = t.message?.takeIf { m -> m.isNotBlank() } ?: "APK download failed"
                        )
                    }
                }
            } finally {
                synchronized(downloadStateLock) {
                    if (activePartFileName == partFile.name) {
                        activePartFileName = null
                    }
                }
            }
        }
    }

    fun canRequestPackageInstalls(context: Context = appContext): Boolean {
        return runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)
    }

    fun buildUnknownSourcesSettingsIntent(context: Context = appContext): Intent {
        return Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            "package:${context.packageName}".toUri()
        )
    }

    fun launchApkInstaller(context: Context, apkFile: File): Boolean {
        if (!apkFile.isFile) return false
        return try {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.provider",
                apkFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    private fun resolveValidCachedApk(candidate: OtaReleaseInfo): File? {
        val fileName = OtaUpdatePolicy.formatApkFileName(
            versionName = candidate.versionName,
            versionCode = candidate.versionCode,
            commitSha = if (candidate.channel.equals("beta", ignoreCase = true)) candidate.commitSha else ""
        )
        val file = File(updatesDir, fileName)
        if (!file.isFile || file.length() < 100_000L) return null
        if (candidate.sizeBytes > 0L && file.length() != candidate.sizeBytes) {
            runCatching { file.delete() }
            return null
        }
        val actual = computeSha256(file) ?: return null
        if (!OtaUpdatePolicy.isSha256Valid(candidate.sha256, actual)) {
            if (candidate.sha256.trim().length == 64) {
                runCatching { file.delete() }
            }
            return null
        }
        return file
    }

    private fun computeSha256(file: File): String? {
        return runCatching {
            val digest = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(IO_BUFFER_BYTES)
            file.inputStream().use { input ->
                while (true) {
                    val read = input.read(buf)
                    if (read < 0) break
                    digest.update(buf, 0, read)
                }
            }
            bytesToHex(digest.digest())
        }.getOrNull()
    }

    private fun bytesToHex(bytes: ByteArray): String {
        val hex = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            hex[i * 2] = HEX_CHARS[v ushr 4]
            hex[i * 2 + 1] = HEX_CHARS[v and 0x0F]
        }
        return String(hex)
    }

    companion object {
        private const val IO_BUFFER_BYTES = 64 * 1024
        private const val OTA_NOTIFICATION_ID = 987
        private val HEX_CHARS = "0123456789abcdef".toCharArray()
    }

    private fun fetchManifest(): OtaManifest {
        val sep = if ('?' in manifestUrl) '&' else '?'
        val url = "${manifestUrl}${sep}t=${System.currentTimeMillis() / 30_000L}"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", otaUserAgent)
            .header("Accept", "application/json")
            .header("Cache-Control", "no-cache")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException(OtaUpdatePolicy.formatHttpErrorMessage(resp.code, isManifest = true))
            }
            val text = resp.body.string()
            return OtaUpdatePolicy.parseManifestJson(text)
        }
    }
}
