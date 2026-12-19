package com.kana.meta.data.update

import androidx.compose.runtime.Immutable
import com.kana.meta.core.policy.OtaManifest
import com.kana.meta.core.policy.OtaReleaseInfo
import com.kana.meta.core.policy.OtaUpdatePolicy
import com.kana.meta.core.util.MetaJson
import com.kana.meta.core.util.UrlUtils
import com.kana.meta.core.util.optInt
import com.kana.meta.core.util.optLong
import com.kana.meta.core.util.optObject
import com.kana.meta.core.util.optString
import com.kana.meta.core.util.runSuspendCatching
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.platform.HttpClientRole
import com.kana.meta.platform.PlatformCrypto
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformHttpEngineFactory
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.PlatformPaths
import com.kana.meta.platform.PlatformPhotosAndShare
import com.kana.meta.platform.PlatformTime
import com.kana.meta.platform.sha256FileHex
import com.kana.meta.platform.withLock
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.contentLength
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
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
import kotlinx.serialization.json.JsonObject
import okio.FileSystem
import okio.Path
import okio.buffer
import okio.use

object AppBuildInfo {
    val APPLICATION_ID: String
        get() = PlatformPaths.bundleId
    val VERSION_NAME: String
        get() = PlatformPaths.appVersionName
    val VERSION_CODE: Int
        get() = OtaUpdatePolicy.versionCodeForBuild(
            PlatformPaths.appBuildNumber,
            PlatformPaths.appVersionName
        )
    val GIT_COMMIT_SHA: String
        get() = AppGitBuildInfo.GIT_COMMIT_SHA
    val GIT_COMMIT_FULL_SHA: String
        get() = AppGitBuildInfo.GIT_COMMIT_FULL_SHA
    const val PLATFORM_NAME: String = "iOS"
    const val MIN_IOS_VERSION: String = "16.0"
}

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
    val speedBytesPerSec: Long = 0L,
    val downloadedPackagePath: String? = null,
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
    private val settingsStore: SettingsStore,
    private val manifestUrl: String = OtaUpdatePolicy.DEFAULT_IOS_MANIFEST_URL,
    private val httpClient: HttpClient = HttpClient(PlatformHttpEngineFactory.create(HttpClientRole.OTA)),
    private val fs: FileSystem = PlatformFs.fileSystem,
    private val cacheDir: Path = PlatformPaths.cacheDir
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val otaUserAgent: String = "Meta/${AppBuildInfo.VERSION_NAME} (${AppBuildInfo.PLATFORM_NAME} ${AppBuildInfo.MIN_IOS_VERSION})"

    private val _state = MutableStateFlow(AppUpdateUiState())
    val state: StateFlow<AppUpdateUiState> = _state.asStateFlow()

    private val downloadStateLock = PlatformLock()
    private val pausedGenerations = HashSet<Long>()
    private var downloadGeneration: Long = 0L
    private var activePartFileName: String? = null
    private var pausedPartFileName: String? = null
    private var checkJob: Job? = null
    private var downloadJob: Job? = null
    private var lastDownloadJob: Job? = null
    private var startupChecked: Boolean = false

    val updatesDir: Path
        get() {
            val dir = cacheDir / "ota_updates"
            if (!fs.exists(dir)) runCatching { fs.createDirectories(dir) }
            return dir
        }

    fun cleanupStalePackages() {
        scope.launch {
            runCatching {
                val dir = updatesDir
                val currentCode = AppBuildInfo.VERSION_CODE
                val currentSha = AppBuildInfo.GIT_COMMIT_SHA
                val protectedPart = downloadStateLock.withLock { activePartFileName ?: pausedPartFileName }
                val children = fs.listOrNull(dir).orEmpty()
                for (path in children) {
                    val meta = fs.metadataOrNull(path) ?: continue
                    if (!meta.isRegularFile) continue
                    val name = path.name
                    if (name.endsWith(".part")) {
                        if (protectedPart != null && name == protectedPart) continue
                        runCatching { fs.delete(path) }
                        continue
                    }
                    if (OtaUpdatePolicy.isStaleCachedApk(name, currentCode, currentSha) ||
                        OtaUpdatePolicy.isStaleCachedIpa(name, currentCode, currentSha)
                    ) {
                        runCatching { fs.delete(path) }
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
        if (downloadJob?.isActive == true || _state.value.phase == OtaPhase.DOWNLOADING) return
        if (checkJob?.isActive == true) return
        checkJob = scope.launch {
            _state.update { current ->
                if (current.phase == OtaPhase.DOWNLOADING) current else current.copy(phase = OtaPhase.CHECKING, errorMessage = null)
            }
            val result = runSuspendCatching { fetchManifest() }
            result.onSuccess { manifest ->
                if (downloadJob?.isActive == true || _state.value.phase == OtaPhase.DOWNLOADING) return@onSuccess
                val includeBeta = settingsStore.current.receiveBetaUpdates
                val candidate = OtaUpdatePolicy.selectCandidate(manifest, includeBeta)
                val available = OtaUpdatePolicy.isUpdateAvailable(
                    currentVersionCode = AppBuildInfo.VERSION_CODE,
                    deviceSdkInt = 35,
                    manifest = manifest,
                    candidate = candidate,
                    currentCommitSha = AppBuildInfo.GIT_COMMIT_SHA
                )
                val mismatch = !OtaUpdatePolicy.isPackageCompatibleForInPlaceUpdate(
                    installedApplicationId = AppBuildInfo.APPLICATION_ID,
                    manifestApplicationId = manifest.applicationId
                )
                if (available && candidate != null) {
                    val existing = resolveValidCachedIpa(candidate)
                    val existingSize = existing?.let { fs.metadataOrNull(it)?.size } ?: 0L
                    val snap = settingsStore.current
                    val dismissedForCandidate = !userInitiated &&
                        snap.dismissedOtaVersionCode == candidate.versionCode &&
                        snap.dismissedOtaCommitSha.equals(candidate.commitSha.trim(), ignoreCase = true)
                    _state.update { current ->
                        if (current.phase == OtaPhase.DOWNLOADING) current
                        else current.copy(
                            phase = if (existing != null) OtaPhase.READY_TO_INSTALL else OtaPhase.AVAILABLE,
                            showSheet = !dismissedForCandidate,
                            manifest = manifest,
                            candidate = candidate,
                            downloadedPackagePath = existing?.toString(),
                            downloadedBytes = existingSize,
                            totalBytes = if (existingSize > 0L) existingSize else candidate.sizeBytes,
                            packageMismatchWarning = mismatch,
                            errorMessage = null,
                            lastCheckedAtMs = PlatformTime.currentTimeMillis()
                        )
                    }
                } else {
                    _state.update { current ->
                        if (current.phase == OtaPhase.DOWNLOADING) current
                        else current.copy(
                            phase = OtaPhase.UP_TO_DATE,
                            showSheet = false,
                            manifest = manifest,
                            candidate = candidate,
                            errorMessage = null,
                            lastCheckedAtMs = PlatformTime.currentTimeMillis()
                        )
                    }
                    if (userInitiated) {
                        val currentDisplay = OtaUpdatePolicy.formatDisplayVersion(
                            AppBuildInfo.VERSION_NAME,
                            AppBuildInfo.VERSION_CODE
                        )
                        withContext(Dispatchers.Main) {
                            onStatusMessage?.invoke("Up to date · $currentDisplay")
                        }
                    }
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                val msg = err.message?.takeIf { it.isNotBlank() } ?: "Unable to check for updates"
                _state.update { current ->
                    if (current.phase == OtaPhase.DOWNLOADING) current
                    else current.copy(
                        phase = if (userInitiated) OtaPhase.ERROR else OtaPhase.IDLE,
                        errorMessage = if (userInitiated) msg else null,
                        lastCheckedAtMs = PlatformTime.currentTimeMillis()
                    )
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
        val prevJob: Job?
        val pausedBytes: Long
        val pausedName: String?
        downloadStateLock.withLock {
            if (_state.value.phase != OtaPhase.DOWNLOADING) return
            pausedGenerations.add(downloadGeneration)
            pausedName = activePartFileName ?: _state.value.candidate?.let {
                "${candidateIpaFileName(it)}.resume.part"
            }
            pausedPartFileName = pausedName
            activePartFileName = null
            prevJob = downloadJob
            downloadJob = null
        }
        prevJob?.cancel()
        pausedBytes = pausedName?.let { name ->
            runCatching { fs.metadataOrNull(updatesDir / name)?.size ?: 0L }.getOrDefault(0L)
        } ?: _state.value.downloadedBytes
        _state.update {
            it.copy(
                phase = OtaPhase.PAUSED,
                downloadedBytes = maxOf(it.downloadedBytes, pausedBytes),
                speedBytesPerSec = 0L,
                errorMessage = null
            )
        }
    }

    fun resumeDownload(onReadyToShare: ((Path) -> Unit)? = null) {
        if (_state.value.phase != OtaPhase.PAUSED) return
        startDownload(resumeFromPart = true, onReadyToShare = onReadyToShare)
    }

    fun togglePauseResume(onReadyToShare: ((Path) -> Unit)? = null) {
        when (_state.value.phase) {
            OtaPhase.DOWNLOADING -> pauseDownload()
            OtaPhase.PAUSED -> resumeDownload(onReadyToShare)
            else -> Unit
        }
    }

    fun cancelDownload() {
        val prevJob: Job?
        val toDelete = ArrayList<String>(2)
        downloadStateLock.withLock {
            downloadGeneration += 1L
            pausedGenerations.clear()
            activePartFileName?.let(toDelete::add)
            pausedPartFileName?.let(toDelete::add)
            activePartFileName = null
            pausedPartFileName = null
            prevJob = lastDownloadJob
            downloadJob = null
        }
        prevJob?.cancel()
        _state.value.candidate?.let { toDelete.add("${candidateIpaFileName(it)}.resume.part") }
        scope.launch {
            prevJob?.join()
            for (name in toDelete.distinct()) {
                runCatching { fs.delete(updatesDir / name, mustExist = false) }
            }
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

    private fun candidateIpaFileName(candidate: OtaReleaseInfo): String = OtaUpdatePolicy.formatIpaFileName(
        versionName = candidate.versionName,
        versionCode = candidate.versionCode,
        commitSha = if (candidate.channel.equals("beta", ignoreCase = true)) candidate.commitSha else ""
    )

    private fun hasValidZipMagicHeader(path: Path): Boolean {
        return runCatching {
            val header = ByteArray(4)
            fs.source(path).buffer().use { src ->
                val read = src.read(header, 0, 4)
                read == 4 && OtaUpdatePolicy.hasPackageZipMagic(header, 4)
            }
        }.getOrDefault(false)
    }

    fun resolvedDownloadUrl(candidate: OtaReleaseInfo? = _state.value.candidate): String {
        if (candidate == null) return ""
        return candidate.ipaUrl.ifBlank { candidate.apkUrl }.trim()
    }

    fun openDownloadInBrowser(): Boolean {
        val url = resolvedDownloadUrl()
        if (url.isBlank()) return false
        return PlatformPhotosAndShare.openExternalUrl(url)
    }

    fun openInSideStoreOrAltStore(): Boolean {
        val candidate = _state.value.candidate ?: return false
        val urls = buildSideStoreFallbackUrls(candidate)
        if (urls.isEmpty()) return false
        return PlatformPhotosAndShare.openExternalUrlWithFallback(urls)
    }

    internal fun buildSideStoreFallbackUrls(candidate: OtaReleaseInfo): List<String> {
        val urls = ArrayList<String>(3)
        val sourceUrl = candidate.altStoreSourceUrl.trim()
        if (sourceUrl.isNotBlank()) {
            val encoded = UrlUtils.encodeQueryParam(sourceUrl)
            urls.add("sidestore://source?url=$encoded")
            urls.add("altstore://source?url=$encoded")
        }
        val direct = resolvedDownloadUrl(candidate)
        if (direct.isNotBlank()) {
            urls.add(direct)
        }
        return urls
    }

    fun copyDownloadUrl(): Boolean {
        val url = resolvedDownloadUrl()
        if (url.isBlank()) return false
        PlatformPhotosAndShare.copyToClipboard(url)
        return true
    }

    fun startDownload(
        resumeFromPart: Boolean = false,
        onReadyToShare: ((Path) -> Unit)? = null
    ) {
        val candidate = _state.value.candidate ?: return
        val downloadUrl = resolvedDownloadUrl(candidate)
        if (downloadUrl.isBlank()) return
        val prevJob: Job?
        val gen = downloadStateLock.withLock {
            if (downloadJob?.isActive == true) return
            prevJob = lastDownloadJob
            downloadGeneration += 1L
            downloadGeneration
        }
        _state.update {
            it.copy(
                phase = OtaPhase.DOWNLOADING,
                downloadedBytes = if (resumeFromPart) it.downloadedBytes else 0L,
                totalBytes = if (it.totalBytes > 0L) it.totalBytes else candidate.sizeBytes,
                speedBytesPerSec = 0L,
                errorMessage = null
            )
        }
        val newJob = scope.launch(start = CoroutineStart.LAZY) {
            prevJob?.join()
            currentCoroutineContext().ensureActive()
            if (downloadStateLock.withLock { downloadGeneration != gen }) return@launch

            val fileName = candidateIpaFileName(candidate)
            val targetPath = updatesDir / fileName
            val partFileName = "$fileName.resume.part"
            val partPath = updatesDir / partFileName

            val cached = resolveValidCachedIpa(candidate)
            if (cached != null) {
                runCatching { fs.delete(partPath, mustExist = false) }
                downloadStateLock.withLock {
                    if (pausedPartFileName == partFileName) pausedPartFileName = null
                }
                if (downloadStateLock.withLock { downloadGeneration != gen }) return@launch
                val len = fs.metadataOrNull(cached)?.size ?: 0L
                _state.update {
                    it.copy(
                        phase = OtaPhase.READY_TO_INSTALL,
                        downloadedPackagePath = cached.toString(),
                        downloadedBytes = len,
                        totalBytes = len,
                        speedBytesPerSec = 0L,
                        errorMessage = null
                    )
                }
                withContext(Dispatchers.Main) {
                    if (downloadStateLock.withLock { downloadGeneration == gen }) {
                        onReadyToShare?.invoke(cached)
                    }
                }
                return@launch
            }

            val expectedTotal = candidate.sizeBytes.takeIf { it > 0L } ?: _state.value.totalBytes
            var resumeOffset = 0L
            if (resumeFromPart && fs.metadataOrNull(partPath)?.isRegularFile == true) {
                val partLen = fs.metadataOrNull(partPath)?.size ?: 0L
                if (expectedTotal > 0L && partLen == expectedTotal && partLen >= 100_000L && hasValidZipMagicHeader(partPath)) {
                    val actual = runCatching { PlatformCrypto.sha256FileHex(partPath) }.getOrNull().orEmpty()
                    if (OtaUpdatePolicy.isSha256Valid(candidate.sha256, actual)) {
                        if (downloadStateLock.withLock { downloadGeneration != gen }) return@launch
                        if (fs.exists(targetPath)) runCatching { fs.delete(targetPath) }
                        runCatching { fs.atomicMove(partPath, targetPath) }.onFailure {
                            fs.copy(partPath, targetPath)
                            runCatching { fs.delete(partPath) }
                        }
                        val finalSize = fs.metadataOrNull(targetPath)?.size ?: partLen
                        if (downloadStateLock.withLock { downloadGeneration != gen }) return@launch
                        _state.update {
                            it.copy(
                                phase = OtaPhase.READY_TO_INSTALL,
                                downloadedPackagePath = targetPath.toString(),
                                downloadedBytes = finalSize,
                                totalBytes = finalSize,
                                speedBytesPerSec = 0L,
                                errorMessage = null
                            )
                        }
                        withContext(Dispatchers.Main) {
                            if (downloadStateLock.withLock { downloadGeneration == gen }) {
                                onReadyToShare?.invoke(targetPath)
                            }
                        }
                        return@launch
                    } else {
                        runCatching { fs.delete(partPath, mustExist = false) }
                    }
                } else {
                    val withinRange = if (expectedTotal > 4L) partLen in 4L until expectedTotal else partLen >= 4L
                    if (withinRange && hasValidZipMagicHeader(partPath)) {
                        resumeOffset = partLen
                    } else {
                        runCatching { fs.delete(partPath, mustExist = false) }
                    }
                }
            } else if (!resumeFromPart) {
                runCatching { fs.delete(partPath, mustExist = false) }
            }

            downloadStateLock.withLock {
                if (downloadGeneration == gen) {
                    activePartFileName = partFileName
                    pausedPartFileName = null
                }
            }

            var wasPaused = false
            try {
                if (!OtaUpdatePolicy.isSafeDownloadUrl(downloadUrl)) {
                    throw okio.IOException("Invalid or untrusted IPA download URL")
                }
                var retriedAfter416 = false
                downloadAttempt@ while (true) {
                    var shouldRetryFromZero = false
                    httpClient.prepareGet(downloadUrl) {
                        header(HttpHeaders.UserAgent, otaUserAgent)
                        header(HttpHeaders.Accept, "application/octet-stream, */*")
                        if (resumeOffset > 0L) {
                            header(HttpHeaders.Range, "bytes=$resumeOffset-")
                        }
                    }.execute { resp ->
                        val finalUrl = resp.call.request.url
                        val finalScheme = finalUrl.protocol.name
                        val finalHost = finalUrl.host
                        if (!finalScheme.equals("https", ignoreCase = true) ||
                            !OtaUpdatePolicy.isAllowedOtaHost(finalHost)
                        ) {
                            throw okio.IOException("Untrusted IPA redirect host: $finalHost")
                        }
                        if (resp.status.value == 416 && resumeOffset > 0L && !retriedAfter416) {
                            val partLen = fs.metadataOrNull(partPath)?.size ?: 0L
                            val sizeMatches = expectedTotal <= 0L || partLen == expectedTotal
                            if (partLen >= 100_000L && sizeMatches && hasValidZipMagicHeader(partPath)) {
                                val actual = runCatching { PlatformCrypto.sha256FileHex(partPath) }.getOrNull().orEmpty()
                                if (OtaUpdatePolicy.isSha256Valid(candidate.sha256, actual)) {
                                    if (downloadStateLock.withLock { downloadGeneration != gen }) {
                                        throw CancellationException("Superseded OTA download")
                                    }
                                    if (fs.exists(targetPath)) runCatching { fs.delete(targetPath) }
                                    runCatching { fs.atomicMove(partPath, targetPath) }.onFailure {
                                        fs.copy(partPath, targetPath)
                                        runCatching { fs.delete(partPath) }
                                    }
                                    val finalSize = fs.metadataOrNull(targetPath)?.size ?: partLen
                                    if (downloadStateLock.withLock { downloadGeneration != gen }) {
                                        throw CancellationException("Superseded OTA download")
                                    }
                                    _state.update {
                                        it.copy(
                                            phase = OtaPhase.READY_TO_INSTALL,
                                            downloadedPackagePath = targetPath.toString(),
                                            downloadedBytes = finalSize,
                                            totalBytes = finalSize,
                                            speedBytesPerSec = 0L,
                                            errorMessage = null
                                        )
                                    }
                                    withContext(Dispatchers.Main) {
                                        if (downloadStateLock.withLock { downloadGeneration == gen }) {
                                            onReadyToShare?.invoke(targetPath)
                                        }
                                    }
                                    return@execute
                                }
                            }
                            runCatching { fs.delete(partPath, mustExist = false) }
                            resumeOffset = 0L
                            retriedAfter416 = true
                            shouldRetryFromZero = true
                            _state.update {
                                it.copy(
                                    phase = OtaPhase.DOWNLOADING,
                                    downloadedBytes = 0L,
                                    totalBytes = expectedTotal,
                                    speedBytesPerSec = 0L,
                                    errorMessage = null
                                )
                            }
                            return@execute
                        }
                        if (!resp.status.isSuccess()) {
                            throw okio.IOException(
                                OtaUpdatePolicy.formatHttpErrorMessage(resp.status.value, isManifest = false)
                            )
                        }
                        val contentType = resp.headers[HttpHeaders.ContentType]
                        if (!OtaUpdatePolicy.isAcceptablePackageContentType(contentType)) {
                            throw okio.IOException("Unexpected response type (${contentType.orEmpty().ifBlank { "unknown" }})")
                        }
                        val responseContentLength = resp.contentLength() ?: -1L
                        val appendMode = resumeOffset > 0L && resp.status.value == 206
                        val contentLength = if (appendMode && responseContentLength > 0L) {
                            resumeOffset + responseContentLength
                        } else {
                            responseContentLength.takeIf { it > 0L } ?: candidate.sizeBytes
                        }
                        if (appendMode) {
                            val contentRange = resp.headers[HttpHeaders.ContentRange]?.trim()
                            if (contentRange.isNullOrEmpty() ||
                                !contentRange.startsWith("bytes $resumeOffset-", ignoreCase = true)
                            ) {
                                runCatching { fs.delete(partPath, mustExist = false) }
                                throw okio.IOException("Server returned unexpected partial range (${contentRange.orEmpty().ifBlank { "missing" }})")
                            }
                            if (candidate.sizeBytes > 0L && contentLength != candidate.sizeBytes) {
                                runCatching { fs.delete(partPath, mustExist = false) }
                                throw okio.IOException("IPA size mismatch (expected ${candidate.sizeBytes}, got $contentLength)")
                            }
                        }
                        _state.update {
                            it.copy(
                                downloadedBytes = if (appendMode) resumeOffset else 0L,
                                totalBytes = maxOf(contentLength, if (appendMode) resumeOffset else 0L)
                            )
                        }

                        val channel = resp.bodyAsChannel()
                        val buffer = ByteArray(32 * 1024)
                        val magicHeader = ByteArray(4)
                        var magicCaptured = if (appendMode) 4 else 0
                        var written = if (appendMode) resumeOffset else 0L
                        var lastEmit = PlatformTime.elapsedRealtimeMillis()
                        var lastEmitWritten = written
                        var smoothedSpeed = 0.0

                        val rawSink = if (appendMode) fs.appendingSink(partPath) else fs.sink(partPath)
                        rawSink.buffer().use { sink ->
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                if (downloadStateLock.withLock { downloadGeneration != gen }) {
                                    throw CancellationException("Superseded OTA download")
                                }
                                val read = channel.readAvailable(buffer, 0, buffer.size)
                                if (read < 0) break
                                if (read > 0) {
                                    if (magicCaptured < 4) {
                                        val take = minOf(read, 4 - magicCaptured)
                                        buffer.copyInto(magicHeader, magicCaptured, 0, take)
                                        magicCaptured += take
                                        if (magicCaptured == 4 && !OtaUpdatePolicy.hasPackageZipMagic(magicHeader, 4)) {
                                            throw okio.IOException("Downloaded file is not a valid IPA package")
                                        }
                                    }
                                    sink.write(buffer, 0, read)
                                    written += read
                                    val now = PlatformTime.elapsedRealtimeMillis()
                                    val elapsed = now - lastEmit
                                    if (elapsed >= 120L || (contentLength > 0L && written >= contentLength)) {
                                        val deltaBytes = (written - lastEmitWritten).coerceAtLeast(0L)
                                        if (elapsed > 0L && deltaBytes > 0L) {
                                            val instant = (deltaBytes.toDouble() * 1000.0) / elapsed.toDouble()
                                            smoothedSpeed = if (smoothedSpeed <= 0.0) instant else smoothedSpeed * 0.7 + instant * 0.3
                                        }
                                        lastEmit = now
                                        lastEmitWritten = written
                                        _state.update {
                                            it.copy(
                                                downloadedBytes = written,
                                                totalBytes = maxOf(contentLength, written),
                                                speedBytesPerSec = smoothedSpeed.toLong().coerceAtLeast(0L)
                                            )
                                        }
                                    }
                                }
                            }
                            sink.flush()
                        }

                        if (written < 100_000L) {
                            runCatching { fs.delete(partPath, mustExist = false) }
                            throw okio.IOException("Downloaded IPA package is incomplete")
                        }
                        if (contentLength > 0L && written != contentLength) {
                            runCatching { fs.delete(partPath, mustExist = false) }
                            throw okio.IOException("IPA size mismatch (expected $contentLength, got $written)")
                        }

                        val actualSha = PlatformCrypto.sha256FileHex(partPath)
                        if (!OtaUpdatePolicy.isSha256Valid(candidate.sha256, actualSha)) {
                            runCatching { fs.delete(partPath, mustExist = false) }
                            throw okio.IOException("IPA checksum verification failed")
                        }

                        val stillCurrent = currentCoroutineContext().isActive &&
                            downloadStateLock.withLock { downloadGeneration == gen }
                        if (!stillCurrent) {
                            runCatching { fs.delete(partPath, mustExist = false) }
                            throw CancellationException("Superseded OTA download")
                        }

                        if (fs.exists(targetPath)) runCatching { fs.delete(targetPath) }
                        runCatching { fs.atomicMove(partPath, targetPath) }.onFailure {
                            fs.copy(partPath, targetPath)
                            runCatching { fs.delete(partPath) }
                        }

                        val finalSize = fs.metadataOrNull(targetPath)?.size ?: written
                        if (downloadStateLock.withLock { downloadGeneration != gen }) {
                            throw CancellationException("Superseded OTA download")
                        }
                        _state.update {
                            it.copy(
                                phase = OtaPhase.READY_TO_INSTALL,
                                downloadedPackagePath = targetPath.toString(),
                                downloadedBytes = finalSize,
                                totalBytes = finalSize,
                                speedBytesPerSec = 0L,
                                errorMessage = null
                            )
                        }
                        withContext(Dispatchers.Main) {
                            if (downloadStateLock.withLock { downloadGeneration == gen }) {
                                onReadyToShare?.invoke(targetPath)
                            }
                        }
                    }
                    if (!shouldRetryFromZero) break@downloadAttempt
                }
            } catch (e: CancellationException) {
                wasPaused = downloadStateLock.withLock { gen in pausedGenerations }
                if (!wasPaused) {
                    runCatching { fs.delete(partPath, mustExist = false) }
                }
                throw e
            } catch (t: Throwable) {
                val pausedOrStale = downloadStateLock.withLock {
                    val paused = gen in pausedGenerations
                    if (paused) wasPaused = true
                    paused to (downloadGeneration != gen)
                }
                if (!pausedOrStale.first) {
                    runCatching { fs.delete(partPath, mustExist = false) }
                }
                if (!pausedOrStale.first && !pausedOrStale.second) {
                    _state.update {
                        it.copy(
                            phase = OtaPhase.ERROR,
                            speedBytesPerSec = 0L,
                            errorMessage = t.message?.takeIf { m -> m.isNotBlank() } ?: "IPA download failed"
                        )
                    }
                }
            } finally {
                downloadStateLock.withLock {
                    pausedGenerations.remove(gen)
                    if (downloadGeneration == gen) {
                        if (!wasPaused) {
                            activePartFileName = null
                        }
                        downloadJob = null
                    }
                }
            }
        }
        downloadStateLock.withLock {
            downloadJob = newJob
            lastDownloadJob = newJob
        }
        newJob.start()
    }

    fun shareDownloadedIpa(): Boolean {
        val raw = _state.value.downloadedPackagePath ?: return false
        val path = okio.Path.Companion.run { raw.toPath() }
        if (fs.metadataOrNull(path)?.isRegularFile != true) return false
        PlatformPhotosAndShare.shareFile(path, path.name)
        return true
    }

    private fun resolveValidCachedIpa(candidate: OtaReleaseInfo): Path? {
        val fileName = OtaUpdatePolicy.formatIpaFileName(
            versionName = candidate.versionName,
            versionCode = candidate.versionCode,
            commitSha = if (candidate.channel.equals("beta", ignoreCase = true)) candidate.commitSha else ""
        )
        val path = updatesDir / fileName
        val meta = runCatching { fs.metadataOrNull(path) }.getOrNull() ?: return null
        if (!meta.isRegularFile || (meta.size ?: 0L) < 100_000L) return null
        if (candidate.sizeBytes > 0L && (meta.size ?: -1L) != candidate.sizeBytes) {
            runCatching { fs.delete(path) }
            return null
        }
        val actual = runCatching { PlatformCrypto.sha256FileHex(path) }.getOrNull() ?: return null
        if (!OtaUpdatePolicy.isSha256Valid(candidate.sha256, actual)) {
            runCatching { fs.delete(path) }
            return null
        }
        return path
    }

    private suspend fun fetchManifest(): OtaManifest {
        val sep = if ('?' in manifestUrl) '&' else '?'
        val url = "${manifestUrl}${sep}t=${PlatformTime.currentTimeMillis() / 30_000L}"
        val resp = httpClient.get(url) {
            header(HttpHeaders.UserAgent, otaUserAgent)
            header(HttpHeaders.Accept, "application/json")
            header(HttpHeaders.CacheControl, "no-cache")
        }
        if (!resp.status.isSuccess()) {
            throw okio.IOException(
                OtaUpdatePolicy.formatHttpErrorMessage(resp.status.value, isManifest = true)
            )
        }
        val text = resp.bodyAsText()
        val root = MetaJson.parseObjectOrNull(text)
            ?: throw okio.IOException("Invalid update manifest JSON")
        return parseManifest(root)
    }

    companion object {
        fun parseManifest(root: JsonObject): OtaManifest {
            return OtaManifest(
                schemaVersion = root.optInt("schemaVersion", 1),
                applicationId = root.optString("applicationId", AppBuildInfo.APPLICATION_ID),
                minSdk = root.optInt("minSdk", 0),
                beta = parseRelease(root.optObject("beta"), "beta"),
                stable = parseRelease(root.optObject("stable"), "stable"),
                minIosVersion = root.optString("minIosVersion", AppBuildInfo.MIN_IOS_VERSION)
            )
        }

        private fun parseRelease(obj: JsonObject?, defaultChannel: String): OtaReleaseInfo? {
            if (obj == null) return null
            val code = obj.optInt("versionCode", 0)
            val ipaUrl = obj.optString("ipaUrl").trim()
            val apkUrl = obj.optString("apkUrl").trim()
            if (code <= 0 || (ipaUrl.isBlank() && apkUrl.isBlank())) return null
            val name = obj.optString("versionName", AppBuildInfo.VERSION_NAME).trim().ifEmpty { AppBuildInfo.VERSION_NAME }
            val display = obj.optString("displayVersion").trim()
                .ifEmpty { OtaUpdatePolicy.formatDisplayVersion(name, code) }
            return OtaReleaseInfo(
                versionName = name,
                versionCode = code,
                displayVersion = display,
                channel = obj.optString("channel", defaultChannel).trim().ifEmpty { defaultChannel },
                apkUrl = apkUrl,
                sha256 = obj.optString("sha256").trim(),
                sizeBytes = obj.optLong("sizeBytes", 0L).coerceAtLeast(0L),
                publishedAt = obj.optString("publishedAt").trim(),
                changelog = obj.optString("changelog").trim(),
                ipaUrl = ipaUrl,
                altStoreSourceUrl = obj.optString("altStoreSourceUrl").trim(),
                minIosVersion = obj.optString("minIosVersion", AppBuildInfo.MIN_IOS_VERSION).trim(),
                commitSha = obj.optString("commitSha").trim(),
                commitTitle = obj.optString("commitTitle").trim(),
                commitTimestamp = obj.optString("commitTimestamp").trim()
            )
        }
    }
}
