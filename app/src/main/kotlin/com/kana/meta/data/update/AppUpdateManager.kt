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
import kotlinx.coroutines.CoroutineStart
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
    PAUSED,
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
    val lastCheckedAtMs: Long = 0L,
    val speedBytesPerSec: Long = 0L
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
    private val pausedGenerations = HashSet<Long>()
    private val downloadStateLock = Any()

    @Volatile
    private var activePartFileName: String? = null

    @Volatile
    private var pausedPartFileName: String? = null

    private val _state = MutableStateFlow(AppUpdateUiState())
    val state: StateFlow<AppUpdateUiState> = _state.asStateFlow()

    @Volatile
    private var checkJob: Job? = null

    @Volatile
    private var downloadJob: Job? = null

    @Volatile
    private var lastDownloadJob: Job? = null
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
                    val pausedName = pausedPartFileName
                    if ((activeName != null && file.name == activeName) ||
                        (pausedName != null && file.name == pausedName)
                    ) {
                        return@forEach
                    }
                    if (file.name.endsWith(".part")) {
                        if (downloadJob?.isActive == true || _state.value.phase == OtaPhase.PAUSED) {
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
        val currentPhase = _state.value.phase
        if (downloadJob?.isActive == true ||
            currentPhase == OtaPhase.DOWNLOADING ||
            (!userInitiated && currentPhase == OtaPhase.PAUSED)
        ) {
            return
        }
        checkJob = scope.launch {
            if (downloadJob?.isActive == true ||
                _state.value.phase == OtaPhase.DOWNLOADING ||
                (!userInitiated && _state.value.phase == OtaPhase.PAUSED)
            ) {
                return@launch
            }
            _state.update {
                if (it.phase == OtaPhase.DOWNLOADING || (!userInitiated && it.phase == OtaPhase.PAUSED)) {
                    it
                } else {
                    it.copy(
                        phase = OtaPhase.CHECKING,
                        speedBytesPerSec = 0L,
                        errorMessage = null
                    )
                }
            }
            val result = runSuspendCatching { fetchManifest() }
            if (downloadJob?.isActive == true ||
                _state.value.phase == OtaPhase.DOWNLOADING ||
                (!userInitiated && _state.value.phase == OtaPhase.PAUSED)
            ) {
                return@launch
            }
            result.onSuccess { manifest ->
                val includeBeta = settingsStore.current.receiveBetaUpdates
                val isCelebi = BuildConfig.IS_CELEBI
                val candidate = OtaUpdatePolicy.selectCandidate(manifest, includeBeta, isCelebi = isCelebi)
                val available = OtaUpdatePolicy.isUpdateAvailable(
                    currentVersionCode = BuildConfig.VERSION_CODE,
                    deviceSdkInt = Build.VERSION.SDK_INT,
                    manifest = manifest,
                    candidate = candidate,
                    currentCommitSha = BuildConfig.GIT_COMMIT_SHA,
                    isCelebi = isCelebi
                )
                val mismatch = !OtaUpdatePolicy.isPackageCompatibleForInPlaceUpdate(
                    installedApplicationId = BuildConfig.APPLICATION_ID,
                    manifestApplicationId = manifest.applicationId
                )
                if (downloadJob?.isActive == true ||
                    _state.value.phase == OtaPhase.DOWNLOADING ||
                    (!userInitiated && _state.value.phase == OtaPhase.PAUSED)
                ) {
                    return@launch
                }
                if (available && candidate != null) {
                    val existingApk = resolveValidCachedApk(candidate)
                    val snap = settingsStore.current
                    val dismissedForCandidate = !userInitiated &&
                        snap.dismissedOtaVersionCode == candidate.versionCode &&
                        snap.dismissedOtaCommitSha.equals(candidate.commitSha.trim(), ignoreCase = true)
                    _state.update {
                        if (it.phase == OtaPhase.DOWNLOADING || (!userInitiated && it.phase == OtaPhase.PAUSED)) {
                            it
                        } else {
                            it.copy(
                                phase = if (existingApk != null) OtaPhase.READY_TO_INSTALL else OtaPhase.AVAILABLE,
                                showSheet = !dismissedForCandidate,
                                manifest = manifest,
                                candidate = candidate,
                                downloadedApkPath = existingApk?.absolutePath,
                                downloadedBytes = existingApk?.length() ?: 0L,
                                totalBytes = existingApk?.length() ?: candidate.effectiveSizeBytes(isCelebi),
                                speedBytesPerSec = 0L,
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
                                speedBytesPerSec = 0L,
                                errorMessage = null,
                                lastCheckedAtMs = System.currentTimeMillis()
                            )
                        }
                    }
                    if (userInitiated) {
                        val currentDisplay = OtaUpdatePolicy.formatInstalledVersionLabel(
                            BuildConfig.VERSION_NAME,
                            BuildConfig.VERSION_CODE,
                            BuildConfig.IS_CELEBI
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
                            speedBytesPerSec = 0L,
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
                OtaPhase.PAUSED,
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

    fun pauseDownload() {
        val candidate = _state.value.candidate
        val jobToCancel: Job?
        synchronized(downloadStateLock) {
            if (_state.value.phase != OtaPhase.DOWNLOADING) return
            val currentGen = downloadGeneration.get()
            pausedGenerations.add(currentGen)
            downloadGeneration.incrementAndGet()
            pausedPartFileName = activePartFileName
                ?: candidate?.let { "${candidateApkFileName(it)}.resume.part" }
            jobToCancel = downloadJob
            downloadJob = null
        }
        activeDownloadCall.getAndSet(null)?.cancel()
        jobToCancel?.cancel()
        notifications?.cancel(OTA_NOTIFICATION_ID)
        _state.update {
            if (it.phase == OtaPhase.DOWNLOADING) {
                it.copy(
                    phase = OtaPhase.PAUSED,
                    speedBytesPerSec = 0L
                )
            } else {
                it
            }
        }
    }

    fun resumeDownload(onReadyToInstall: ((File) -> Unit)? = null) {
        if (_state.value.phase != OtaPhase.PAUSED) return
        startDownload(resumeFromPart = true, onReadyToInstall = onReadyToInstall)
    }

    fun togglePauseResume() {
        when (_state.value.phase) {
            OtaPhase.DOWNLOADING -> pauseDownload()
            OtaPhase.PAUSED -> resumeDownload()
            else -> Unit
        }
    }

    fun reDownload(onReadyToInstall: ((File) -> Unit)? = null) {
        val candidate = _state.value.candidate ?: return
        val jobToCancel: Job?
        synchronized(downloadStateLock) {
            pausedGenerations.clear()
            activePartFileName = null
            pausedPartFileName = null
            jobToCancel = downloadJob
            downloadJob = null
        }
        activeDownloadCall.getAndSet(null)?.cancel()
        jobToCancel?.cancel()
        notifications?.cancel(OTA_NOTIFICATION_ID)
        _state.update {
            it.copy(
                phase = OtaPhase.AVAILABLE,
                downloadedApkPath = null,
                downloadedBytes = 0L,
                totalBytes = candidate.sizeBytes,
                speedBytesPerSec = 0L,
                errorMessage = null
            )
        }
        startDownloadInternal(
            resumeFromPart = false,
            forceRedownload = true,
            onReadyToInstall = onReadyToInstall
        )
    }

    fun cancelDownload() {
        val candidate = _state.value.candidate
        val toDeleteNames = LinkedHashSet<String>()
        val jobToCancel: Job?
        val prevJob: Job?
        val cancelGen: Long
        synchronized(downloadStateLock) {
            pausedGenerations.clear()
            cancelGen = downloadGeneration.incrementAndGet()
            activePartFileName?.let { toDeleteNames.add(it) }
            pausedPartFileName?.let { toDeleteNames.add(it) }
            activePartFileName = null
            pausedPartFileName = null
            jobToCancel = downloadJob
            downloadJob = null
            prevJob = lastDownloadJob
        }
        activeDownloadCall.getAndSet(null)?.cancel()
        jobToCancel?.cancel()
        notifications?.cancel(OTA_NOTIFICATION_ID)
        if (candidate != null) {
            toDeleteNames.add("${candidateApkFileName(candidate)}.resume.part")
        }
        val cleanupJob = scope.launch(start = CoroutineStart.LAZY) {
            prevJob?.join()
            if (downloadGeneration.get() != cancelGen) return@launch
            toDeleteNames.forEach { name ->
                runCatching { File(updatesDir, name).delete() }
            }
        }
        val shouldStartCleanup = synchronized(downloadStateLock) {
            if (downloadGeneration.get() == cancelGen) {
                lastDownloadJob = cleanupJob
                true
            } else {
                false
            }
        }
        if (shouldStartCleanup) {
            cleanupJob.start()
        } else {
            cleanupJob.cancel()
        }
        _state.update {
            it.copy(
                phase = if (it.candidate != null) OtaPhase.AVAILABLE else OtaPhase.IDLE,
                downloadedBytes = 0L,
                speedBytesPerSec = 0L,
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

    fun startDownload(
        resumeFromPart: Boolean = false,
        onReadyToInstall: ((File) -> Unit)? = null
    ) {
        startDownloadInternal(
            resumeFromPart = resumeFromPart,
            forceRedownload = false,
            onReadyToInstall = onReadyToInstall
        )
    }

    private fun startDownloadInternal(
        resumeFromPart: Boolean,
        forceRedownload: Boolean,
        onReadyToInstall: ((File) -> Unit)?
    ) {
        val candidate = _state.value.candidate ?: return
        val isCelebi = BuildConfig.IS_CELEBI
        val targetApkUrl = candidate.effectiveApkUrl(isCelebi)
        val targetSha256 = candidate.effectiveSha256(isCelebi)
        val targetSizeBytes = candidate.effectiveSizeBytes(isCelebi)
        val gen: Long
        val prevJob: Job?
        synchronized(downloadStateLock) {
            if (!forceRedownload && downloadJob?.isActive == true) return
            prevJob = lastDownloadJob
            gen = downloadGeneration.incrementAndGet()
        }
        _state.update {
            it.copy(
                phase = OtaPhase.DOWNLOADING,
                downloadedBytes = if (resumeFromPart && !forceRedownload) it.downloadedBytes else 0L,
                totalBytes = if (it.totalBytes > 0L) it.totalBytes else targetSizeBytes,
                downloadedApkPath = if (forceRedownload) null else it.downloadedApkPath,
                speedBytesPerSec = 0L,
                errorMessage = null
            )
        }
        val newJob = scope.launch(start = CoroutineStart.LAZY) {
            prevJob?.join()
            currentCoroutineContext().ensureActive()
            if (downloadGeneration.get() != gen) return@launch

            val fileName = candidateApkFileName(candidate)
            val targetFile = File(updatesDir, fileName)
            val partFile = File(updatesDir, "$fileName.resume.part")

            if (forceRedownload) {
                runCatching { targetFile.delete() }
                runCatching { partFile.delete() }
            } else {
                val cached = resolveValidCachedApk(candidate)
                if (cached != null) {
                    runCatching { partFile.delete() }
                    synchronized(downloadStateLock) {
                        if (pausedPartFileName == partFile.name) {
                            pausedPartFileName = null
                        }
                    }
                    if (downloadGeneration.get() != gen) return@launch
                    _state.update {
                        it.copy(
                            phase = OtaPhase.READY_TO_INSTALL,
                            downloadedApkPath = cached.absolutePath,
                            downloadedBytes = cached.length(),
                            totalBytes = cached.length(),
                            speedBytesPerSec = 0L,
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
            }

            val expectedTotal = targetSizeBytes.takeIf { it > 0L } ?: _state.value.totalBytes
            var resumeOffset = 0L
            if (resumeFromPart && !forceRedownload && partFile.isFile) {
                val partLen = partFile.length()
                if (expectedTotal > 0L && partLen == expectedTotal && partLen >= 100_000L && hasValidApkMagicHeader(partFile)) {
                    if (verifyApkSha256(partFile, targetSha256)) {
                        if (downloadGeneration.get() != gen || !currentCoroutineContext().isActive) {
                            throw CancellationException("Download canceled")
                        }
                        promotePartToTarget(partFile, targetFile)
                        synchronized(downloadStateLock) {
                            if (pausedPartFileName == partFile.name) {
                                pausedPartFileName = null
                            }
                        }
                        if (downloadGeneration.get() != gen) return@launch
                        notifications?.cancel(OTA_NOTIFICATION_ID)
                        _state.update {
                            it.copy(
                                phase = OtaPhase.READY_TO_INSTALL,
                                downloadedApkPath = targetFile.absolutePath,
                                downloadedBytes = targetFile.length(),
                                totalBytes = targetFile.length(),
                                speedBytesPerSec = 0L,
                                errorMessage = null
                            )
                        }
                        withContext(Dispatchers.Main) {
                            if (downloadGeneration.get() == gen) {
                                onReadyToInstall?.invoke(targetFile)
                            }
                        }
                        return@launch
                    } else {
                        runCatching { partFile.delete() }
                    }
                } else {
                    val withinRange = if (expectedTotal > 4L) {
                        partLen in 4L until expectedTotal
                    } else {
                        partLen >= 4L
                    }
                    if (withinRange && hasValidApkMagicHeader(partFile)) {
                        resumeOffset = partLen
                    } else {
                        runCatching { partFile.delete() }
                    }
                }
            } else if (!resumeFromPart) {
                runCatching { partFile.delete() }
            }

            synchronized(downloadStateLock) {
                if (downloadGeneration.get() != gen) return@launch
                activePartFileName = partFile.name
                pausedPartFileName = null
            }

            if (downloadGeneration.get() != gen) return@launch
            _state.update {
                it.copy(
                    phase = OtaPhase.DOWNLOADING,
                    downloadedBytes = resumeOffset,
                    totalBytes = maxOf(expectedTotal, resumeOffset),
                    downloadedApkPath = if (forceRedownload) null else it.downloadedApkPath,
                    speedBytesPerSec = 0L,
                    errorMessage = null
                )
            }

            var call: Call? = null
            var wasPaused = false
            try {
                if (!OtaUpdatePolicy.isSafeApkDownloadUrl(targetApkUrl)) {
                    throw IOException("Invalid or untrusted APK download URL")
                }
                var retriedAfter416 = false
                downloadAttempt@ while (true) {
                    val reqBuilder = Request.Builder()
                        .url(targetApkUrl)
                        .header("User-Agent", otaUserAgent)
                        .header("Accept", "application/octet-stream")
                        .get()
                    if (resumeOffset > 0L) {
                        reqBuilder.header("Range", "bytes=$resumeOffset-")
                    }
                    val req = reqBuilder.build()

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
                    var shouldRetryFromZero = false
                    try {
                        createdCall.execute().use { resp ->
                            if (downloadGeneration.get() != gen) {
                                throw CancellationException("Download canceled")
                            }
                            val finalUrl = resp.request.url
                            if (!finalUrl.isHttps || !OtaUpdatePolicy.isAllowedOtaHost(finalUrl.host)) {
                                throw IOException("Blocked insecure or untrusted APK redirect (${finalUrl.scheme}://${finalUrl.host})")
                            }
                            if (resp.code == 416 && resumeOffset > 0L && !retriedAfter416) {
                                val partLen = if (partFile.isFile) partFile.length() else 0L
                                val sizeMatches = expectedTotal <= 0L || partLen == expectedTotal
                                if (partLen >= 100_000L &&
                                    sizeMatches &&
                                    hasValidApkMagicHeader(partFile) &&
                                    verifyApkSha256(partFile, targetSha256)
                                ) {
                                    if (downloadGeneration.get() != gen || !currentCoroutineContext().isActive) {
                                        throw CancellationException("Download canceled")
                                    }
                                    promotePartToTarget(partFile, targetFile)
                                    synchronized(downloadStateLock) {
                                        if (pausedPartFileName == partFile.name) {
                                            pausedPartFileName = null
                                        }
                                    }
                                    if (downloadGeneration.get() != gen) return@use
                                    notifications?.cancel(OTA_NOTIFICATION_ID)
                                    _state.update {
                                        it.copy(
                                            phase = OtaPhase.READY_TO_INSTALL,
                                            downloadedApkPath = targetFile.absolutePath,
                                            downloadedBytes = targetFile.length(),
                                            totalBytes = targetFile.length(),
                                            speedBytesPerSec = 0L,
                                            errorMessage = null
                                        )
                                    }
                                    withContext(Dispatchers.Main) {
                                        if (downloadGeneration.get() == gen) {
                                            onReadyToInstall?.invoke(targetFile)
                                        }
                                    }
                                    return@launch
                                } else {
                                    runCatching { partFile.delete() }
                                    resumeOffset = 0L
                                    retriedAfter416 = true
                                    shouldRetryFromZero = true
                                    if (downloadGeneration.get() == gen) {
                                        _state.update {
                                            it.copy(
                                                phase = OtaPhase.DOWNLOADING,
                                                downloadedBytes = 0L,
                                                totalBytes = expectedTotal,
                                                speedBytesPerSec = 0L,
                                                errorMessage = null
                                            )
                                        }
                                    }
                                    return@use
                                }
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
                            val digest = MessageDigest.getInstance("SHA-256")
                            val buffer = ByteArray(IO_BUFFER_BYTES)
                            val magicHeader = ByteArray(4)
                            var magicCaptured = 0
                            var written = 0L
                            val appendMode: Boolean
                            val expectedResponseTotal: Long

                            if (resumeOffset > 0L && resp.code == 206) {
                                val contentRange = resp.header("Content-Range")?.trim()
                                if (!contentRange.isNullOrEmpty() &&
                                    !contentRange.startsWith("bytes $resumeOffset-", ignoreCase = true)
                                ) {
                                    partFile.delete()
                                    throw IOException("Server returned unexpected partial range ($contentRange)")
                                }
                                var hashed = 0L
                                partFile.inputStream().use { existingIn ->
                                    while (hashed < resumeOffset) {
                                        currentCoroutineContext().ensureActive()
                                        if (downloadGeneration.get() != gen) {
                                            throw CancellationException("Download canceled")
                                        }
                                        val toRead = minOf(buffer.size.toLong(), resumeOffset - hashed).toInt()
                                        val read = existingIn.read(buffer, 0, toRead)
                                        if (read < 0) {
                                            throw IOException("Partial update file truncated before resume")
                                        }
                                        if (magicCaptured < 4) {
                                            val take = minOf(read, 4 - magicCaptured)
                                            System.arraycopy(buffer, 0, magicHeader, magicCaptured, take)
                                            magicCaptured += take
                                            if (magicCaptured == 4 && !OtaUpdatePolicy.hasApkZipMagic(magicHeader, 4)) {
                                                throw IOException("Resumed file is not a valid APK package")
                                            }
                                        }
                                        digest.update(buffer, 0, read)
                                        hashed += read
                                    }
                                }
                                appendMode = true
                                written = resumeOffset
                                expectedResponseTotal = if (responseContentLength > 0L) {
                                    resumeOffset + responseContentLength
                                } else {
                                    -1L
                                }
                            } else {
                                appendMode = false
                                written = 0L
                                expectedResponseTotal = responseContentLength
                            }

                            val contentLength = expectedResponseTotal.takeIf { it > 0L } ?: targetSizeBytes
                            if (downloadGeneration.get() == gen) {
                                _state.update {
                                    it.copy(
                                        downloadedBytes = written,
                                        totalBytes = maxOf(contentLength, written)
                                    )
                                }
                            }

                            var lastEmitMs = SystemClock.elapsedRealtime()
                            var lastEmitWritten = written
                            var smoothedSpeed = 0.0

                            body.byteStream().use { input ->
                                BufferedOutputStream(FileOutputStream(partFile, /* append = */ appendMode), IO_BUFFER_BYTES).use { output ->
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
                                        val elapsedMs = now - lastEmitMs
                                        if (elapsedMs >= 120L || (contentLength > 0L && written >= contentLength)) {
                                            val deltaBytes = (written - lastEmitWritten).coerceAtLeast(0L)
                                            if (elapsedMs > 0L && deltaBytes > 0L) {
                                                val instantBytesPerSec = (deltaBytes.toDouble() * 1000.0) / elapsedMs.toDouble()
                                                smoothedSpeed = if (smoothedSpeed <= 0.0) {
                                                    instantBytesPerSec
                                                } else {
                                                    (0.35 * instantBytesPerSec) + (0.65 * smoothedSpeed)
                                                }
                                            }
                                            lastEmitMs = now
                                            lastEmitWritten = written
                                            val speedLong = smoothedSpeed.toLong().coerceAtLeast(0L)
                                            if (downloadGeneration.get() == gen) {
                                                _state.update {
                                                    it.copy(
                                                        downloadedBytes = written,
                                                        totalBytes = maxOf(contentLength, written),
                                                        speedBytesPerSec = speedLong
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

                            if (partFile.length() != written) {
                                partFile.delete()
                                throw IOException("Downloaded APK file length mismatch")
                            }

                            if (expectedResponseTotal > 0L && written != expectedResponseTotal) {
                                partFile.delete()
                                throw IOException("Downloaded APK size mismatch (expected $expectedResponseTotal bytes, got $written)")
                            }

                            if (targetSizeBytes > 0L && written != targetSizeBytes) {
                                partFile.delete()
                                throw IOException("Downloaded APK size does not match manifest (expected $targetSizeBytes bytes, got $written)")
                            }

                            val actualSha = bytesToHex(digest.digest())
                            if (!OtaUpdatePolicy.isSha256Valid(targetSha256, actualSha)) {
                                partFile.delete()
                                throw IOException("APK checksum verification failed")
                            }

                            if (downloadGeneration.get() != gen || !currentCoroutineContext().isActive) {
                                throw CancellationException("Download canceled")
                            }

                            promotePartToTarget(partFile, targetFile)

                            if (downloadGeneration.get() != gen) return@use
                            notifications?.cancel(OTA_NOTIFICATION_ID)
                            _state.update {
                                it.copy(
                                    phase = OtaPhase.READY_TO_INSTALL,
                                    downloadedApkPath = targetFile.absolutePath,
                                    downloadedBytes = targetFile.length(),
                                    totalBytes = targetFile.length(),
                                    speedBytesPerSec = 0L,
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
                    if (shouldRetryFromZero) {
                        continue@downloadAttempt
                    }
                    break@downloadAttempt
                }
            } catch (e: CancellationException) {
                val isPausing = synchronized(downloadStateLock) { pausedGenerations.remove(gen) }
                wasPaused = isPausing
                if (!isPausing) {
                    runCatching { partFile.delete() }
                } else {
                    val flushedBytes = runCatching { if (partFile.isFile) partFile.length() else 0L }.getOrDefault(0L)
                    if (flushedBytes > 0L) {
                        _state.update {
                            if (it.phase == OtaPhase.PAUSED) {
                                it.copy(downloadedBytes = flushedBytes, speedBytesPerSec = 0L)
                            } else {
                                it
                            }
                        }
                    }
                }
                if (downloadGeneration.get() == gen) {
                    notifications?.cancel(OTA_NOTIFICATION_ID)
                }
                throw e
            } catch (t: Throwable) {
                val isPausing = synchronized(downloadStateLock) { pausedGenerations.remove(gen) }
                wasPaused = isPausing
                if (!isPausing) {
                    runCatching { partFile.delete() }
                } else {
                    val flushedBytes = runCatching { if (partFile.isFile) partFile.length() else 0L }.getOrDefault(0L)
                    if (flushedBytes > 0L) {
                        _state.update {
                            if (it.phase == OtaPhase.PAUSED) {
                                it.copy(downloadedBytes = flushedBytes, speedBytesPerSec = 0L)
                            } else {
                                it
                            }
                        }
                    }
                }
                val canceled = isPausing ||
                    !currentCoroutineContext().isActive ||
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
                            speedBytesPerSec = 0L,
                            errorMessage = t.message?.takeIf { m -> m.isNotBlank() } ?: "APK download failed"
                        )
                    }
                }
            } finally {
                synchronized(downloadStateLock) {
                    if (activePartFileName == partFile.name) {
                        activePartFileName = null
                    }
                    val removedPause = pausedGenerations.remove(gen)
                    if ((wasPaused || removedPause) && _state.value.phase == OtaPhase.PAUSED) {
                        pausedPartFileName = partFile.name
                    }
                }
            }
        }
        newJob.invokeOnCompletion {
            synchronized(downloadStateLock) {
                pausedGenerations.remove(gen)
            }
        }
        val shouldStart = synchronized(downloadStateLock) {
            if (downloadGeneration.get() == gen) {
                downloadJob = newJob
                lastDownloadJob = newJob
                true
            } else {
                false
            }
        }
        if (shouldStart) {
            newJob.start()
        } else {
            newJob.cancel()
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

    private fun candidateApkFileName(candidate: OtaReleaseInfo): String {
        return OtaUpdatePolicy.formatApkFileName(
            versionName = candidate.versionName,
            versionCode = candidate.versionCode,
            commitSha = if (candidate.channel.equals("beta", ignoreCase = true)) candidate.commitSha else "",
            isCelebi = BuildConfig.IS_CELEBI
        )
    }

    private fun hasValidApkMagicHeader(file: File): Boolean {
        if (!file.isFile || file.length() < 4L) return false
        return runCatching {
            val header = ByteArray(4)
            file.inputStream().use { input ->
                var offset = 0
                while (offset < 4) {
                    val read = input.read(header, offset, 4 - offset)
                    if (read < 0) return@use false
                    offset += read
                }
                OtaUpdatePolicy.hasApkZipMagic(header, 4)
            }
        }.getOrDefault(false)
    }

    private fun resolveValidCachedApk(candidate: OtaReleaseInfo): File? {
        val isCelebi = BuildConfig.IS_CELEBI
        val expectedSize = candidate.effectiveSizeBytes(isCelebi)
        val expectedSha = candidate.effectiveSha256(isCelebi)
        val fileName = candidateApkFileName(candidate)
        val file = File(updatesDir, fileName)
        if (!file.isFile || file.length() < 100_000L) return null
        if (expectedSize > 0L && file.length() != expectedSize) {
            runCatching { file.delete() }
            return null
        }
        val actual = computeSha256(file) ?: return null
        if (!OtaUpdatePolicy.isSha256Valid(expectedSha, actual)) {
            if (expectedSha.trim().length == 64) {
                runCatching { file.delete() }
            }
            return null
        }
        return file
    }

    private fun promotePartToTarget(partFile: File, targetFile: File) {
        if (!partFile.renameTo(targetFile)) {
            if (targetFile.exists()) targetFile.delete()
            if (!partFile.renameTo(targetFile)) {
                partFile.copyTo(targetFile, overwrite = true)
                partFile.delete()
            }
        }
    }

    private fun verifyApkSha256(file: File, expectedSha256: String): Boolean {
        val actualSha = computeSha256(file) ?: return false
        return OtaUpdatePolicy.isSha256Valid(expectedSha256, actualSha)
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
