package com.kana.meta.data.root

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.SharedPreferences
import android.os.ParcelFileDescriptor
import android.os.Process
import androidx.core.content.edit
import com.kana.meta.BuildConfig
import com.kana.meta.core.util.MetaLog
import com.kana.meta.core.util.runSuspendCatching
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class RootManager(
    private val appContext: Context,
    private val allowedRootsProvider: () -> List<String>
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val initMutex = Mutex()
    private val refreshRateMutex = Mutex()
    private val activeHighPrioritySessions = AtomicInteger(0)

    private val prefs: SharedPreferences by lazy {
        appContext.getSharedPreferences(PREFS_FILE_NAME, Context.MODE_PRIVATE)
    }

    private val shizukuBridge: ShizukuBridge by lazy { ShizukuBridge(appContext) }
    private val shellSession: RootShellSession by lazy { RootShellSession() }
    private val daemonClient: RootDaemonClient by lazy {
        RootDaemonClient(appContext, shellSession, allowedRootsProvider)
    }

    private val _settings = MutableStateFlow(readSettingsFromPrefs())
    val settings: StateFlow<RootPowerSettings> = _settings.asStateFlow()

    private val _status = MutableStateFlow(RootStatusSnapshot())
    val status: StateFlow<RootStatusSnapshot> = _status.asStateFlow()

    @Volatile
    private var appForegrounded: Boolean = false

    val currentSettings: RootPowerSettings
        get() = _settings.value

    val currentStatus: RootStatusSnapshot
        get() = _status.value

    val isEnabled: Boolean
        get() = _settings.value.masterEnabled

    fun isFuseBypassActive(): Boolean {
        val s = _settings.value
        val st = _status.value
        return s.masterEnabled && s.fuseBypassEnabled &&
            st.daemonRunning && st.supports(RootCapability.FUSE_BYPASS)
    }

    fun isScmRightsFdActive(): Boolean {
        val s = _settings.value
        val st = _status.value
        return s.masterEnabled && s.fuseBypassEnabled && s.scmRightsFdEnabled &&
            st.daemonRunning && st.supports(RootCapability.SCM_RIGHTS_FD)
    }

    fun isIoprioActive(): Boolean {
        val s = _settings.value
        val st = _status.value
        return s.masterEnabled && s.ioprioSeparationEnabled &&
            st.daemonRunning && st.supports(RootCapability.IOPRIO_RT)
    }

    fun isSilentOtaActive(): Boolean {
        val s = _settings.value
        val st = _status.value
        return s.masterEnabled && s.silentOtaInstallEnabled &&
            st.supports(RootCapability.SILENT_OTA)
    }

    fun isKernelNfqueueRequested(): Boolean {
        val s = _settings.value
        val st = _status.value
        return s.masterEnabled && s.nfqueueDpiEnabled &&
            st.daemonRunning && st.supports(RootCapability.NFQUEUE_DPI)
    }

    suspend fun initializeIfEnabled(): RootStatusSnapshot {
        if (!_settings.value.masterEnabled) {
            return _status.value
        }
        return runSuspendCatching {
            probeAndStartInternal(requestShizukuPermission = false)
        }.getOrElse { err ->
            MetaLog.w("RootManager.initializeIfEnabled failed: ${err.javaClass.simpleName}: ${err.message}")
            val fallback = RootStatusSnapshot(
                enabled = false,
                lastError = err.message ?: "Power Engine startup failed"
            )
            _status.value = fallback
            fallback
        }
    }

    suspend fun enableMasterAndProbe(requestShizukuPermission: Boolean = true): RootStatusSnapshot {
        updateSettings { it.copy(masterEnabled = true) }
        val snap = runSuspendCatching {
            probeAndStartInternal(requestShizukuPermission = requestShizukuPermission)
        }.getOrElse { err ->
            MetaLog.w("RootManager.enableMasterAndProbe failed: ${err.javaClass.simpleName}: ${err.message}")
            RootStatusSnapshot(enabled = false, lastError = err.message ?: "Privilege probe failed")
        }
        if (snap.tier == PrivilegeTier.NONE) {
            updateSettings { it.copy(masterEnabled = false) }
            val reset = snap.copy(enabled = false)
            _status.value = reset
            return reset
        }
        return snap
    }

    suspend fun disableMasterAndCleanup(): RootStatusSnapshot {
        runSuspendCatching { restoreSystemTweaksBeforeDisable() }
            .onFailure { MetaLog.w("RootManager.restoreSystemTweaksBeforeDisable failed: ${it.message}") }
        updateSettings { it.copy(masterEnabled = false) }
        runSuspendCatching { shutdownInternal() }
        val cleared = RootStatusSnapshot(enabled = false)
        _status.value = cleared
        return cleared
    }

    suspend fun checkOrRequestAccess(): RootStatusSnapshot {
        if (!_settings.value.masterEnabled) {
            return enableMasterAndProbe(requestShizukuPermission = true)
        }
        return runSuspendCatching {
            probeAndStartInternal(requestShizukuPermission = true)
        }.getOrElse { err ->
            MetaLog.w("RootManager.checkOrRequestAccess failed: ${err.javaClass.simpleName}: ${err.message}")
            val fallback = _status.value.copy(
                enabled = false,
                daemonRunning = false,
                lastError = err.message ?: "Access check failed"
            )
            _status.value = fallback
            fallback
        }
    }

    private suspend fun probeAndStartInternal(
        requestShizukuPermission: Boolean
    ): RootStatusSnapshot = initMutex.withLock {
        withContext(Dispatchers.IO) {
            val s = _settings.value
            if (!s.masterEnabled) {
                return@withContext RootStatusSnapshot(enabled = false)
            }

            var tier = PrivilegeTier.NONE
            var backend = RootBackendKind.NONE
            var caps = 0L
            var kernelInfo = RootKernelInfo()
            var daemonRunning = false
            var daemonPid = 0
            var lastError = ""

            suspend fun tryShizuku(): Boolean {
                val shizukuAlive = shizukuBridge.isBinderAlive()
                val shizukuGranted = if (shizukuAlive) {
                    if (shizukuBridge.hasPermission()) true
                    else if (requestShizukuPermission) shizukuBridge.requestPermissionIfNeeded()
                    else false
                } else {
                    false
                }
                if (shizukuGranted && shizukuBridge.pingUid() != null) {
                    tier = PrivilegeTier.SHIZUKU
                    backend = RootBackendKind.SHIZUKU
                    caps = RootCapability.SHIZUKU_CAP_MASK
                    return true
                }
                if (shizukuAlive) {
                    lastError = "Shizuku permission denied"
                }
                return false
            }

            suspend fun tryRoot(): Boolean {
                val rootBackend = runCatching { shellSession.probeRootBackend() }
                    .getOrDefault(RootBackendKind.NONE)
                if (rootBackend == RootBackendKind.NONE) return false
                tier = PrivilegeTier.ROOT
                backend = rootBackend
                val daemonRes = daemonClient.ensureStarted()
                if (daemonRes is RootOpResult.Ok) {
                    daemonRunning = true
                    daemonPid = daemonRes.value.daemonPid
                    caps = daemonRes.value.capabilityMask
                    kernelInfo = daemonRes.value.kernelInfo
                } else if (daemonRes is RootOpResult.Err) {
                    caps = RootCapability.SHIZUKU_CAP_MASK or RootCapability.FSTRIM
                    lastError = daemonRes.message
                }
                return true
            }

            val rootPreferred = !s.preferShizukuFirst ||
                s.fuseBypassEnabled ||
                s.scmRightsFdEnabled ||
                s.nfqueueDpiEnabled ||
                s.tmpfsScratchEnabled ||
                s.mlockIndexEnabled ||
                s.f2fsCompressEnabled ||
                s.activeOomProtectEnabled ||
                s.ioprioSeparationEnabled ||
                s.tcpTuningEnabled
            val connected = if (rootPreferred) {
                tryRoot() || tryShizuku()
            } else {
                tryShizuku() || tryRoot()
            }
            if (!connected && lastError.isEmpty()) {
                lastError = "Neither Root (su) nor Shizuku is active"
            }

            val snap = RootStatusSnapshot(
                enabled = tier != PrivilegeTier.NONE,
                tier = tier,
                backend = backend,
                daemonRunning = daemonRunning,
                daemonPid = daemonPid,
                capabilityMask = caps,
                kernelInfo = kernelInfo,
                lastError = lastError,
                probedAtMs = System.currentTimeMillis()
            )
            _status.value = snap

            if (snap.enabled) {
                applyEnabledStartupCapabilities(snap, s)
            }
            snap
        }
    }

    private suspend fun applyEnabledStartupCapabilities(
        snap: RootStatusSnapshot,
        s: RootPowerSettings
    ) {
        if (s.tmpfsScratchEnabled && snap.daemonRunning && snap.supports(RootCapability.TMPFS)) {
            val ok = runSuspendCatching { daemonClient.mountTmpfs(s.tmpfsSizeMb).isOk }
                .onFailure { MetaLog.w("RootManager startup tmpfs mount failed: ${it.message}") }
                .getOrDefault(false)
            _status.update { it.copy(tmpfsActive = ok) }
        }
        if (s.mlockIndexEnabled && snap.daemonRunning && snap.supports(RootCapability.MLOCK)) {
            runSuspendCatching { applyMlockInternal() }
                .onFailure {
                    MetaLog.w("RootManager startup mlock failed: ${it.message}")
                    _status.update { st -> st.copy(mlockActive = false) }
                }
        }
        if (s.f2fsCompressEnabled && snap.daemonRunning && snap.supports(RootCapability.F2FS_COMPRESS)) {
            runSuspendCatching { applyF2fsCompressionInternal() }
                .onFailure { MetaLog.w("RootManager startup F2FS compress failed: ${it.message}") }
        }
        if (s.tcpTuningEnabled && snap.tier == PrivilegeTier.ROOT) {
            runSuspendCatching { applyTcpTuningInternal(enable = true) }
                .onFailure { MetaLog.w("RootManager startup TCP tuning failed: ${it.message}") }
        }
        if (s.autoArtCompileAfterOta && snap.supports(RootCapability.ART_COMPILE)) {
            val stamp = "${BuildConfig.VERSION_CODE}_${BuildConfig.GIT_COMMIT_SHA}"
            if (s.lastArtCompiledStamp != stamp) {
                scope.launch {
                    runSuspendCatching {
                        val res = runArtCompile(fullSpeed = s.artUseFullSpeed)
                        if (res.isOk) {
                            updateSettings { it.copy(lastArtCompiledStamp = stamp) }
                        }
                    }.onFailure { MetaLog.w("RootManager auto ART compile failed: ${it.message}") }
                }
            }
        }
    }

    /* ---------------- Lifecycle hooks ---------------- */

    fun onAppForegrounded(maxSupportedRefreshRateHz: Float = 0f) {
        appForegrounded = true
        val s = _settings.value
        if (!s.masterEnabled) return
        if (s.lockMaxRefreshRateEnabled && maxSupportedRefreshRateHz >= 60f) {
            scope.launch {
                runSuspendCatching { applyRefreshRateLock(maxSupportedRefreshRateHz) }
                    .onFailure { MetaLog.w("RootManager.onAppForegrounded refresh lock failed: ${it.message}") }
            }
        }
    }

    fun onAppBackgrounded() {
        appForegrounded = false
        val s = _settings.value
        if (!s.masterEnabled) return
        if (s.lockMaxRefreshRateEnabled) {
            scope.launch {
                runSuspendCatching { restoreRefreshRateSettings() }
                    .onFailure { MetaLog.w("RootManager.onAppBackgrounded refresh restore failed: ${it.message}") }
            }
        }
        if (activeHighPrioritySessions.get() <= 0 && _status.value.oomAdjApplied != 0) {
            scope.launch {
                runSuspendCatching { resetOomScoreAdj() }
                    .onFailure { MetaLog.w("RootManager.onAppBackgrounded oom reset failed: ${it.message}") }
            }
        }
    }

    fun onTrimMemory(level: Int) {
        if (!_settings.value.masterEnabled) return
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND || level == TRIM_MEMORY_RUNNING_CRITICAL_LEVEL) {
            scope.launch {
                if (_status.value.tmpfsActive) {
                    runSuspendCatching { daemonClient.umountTmpfs() }
                    _status.update { it.copy(tmpfsActive = false) }
                }
                if (_status.value.mlockActive) {
                    runSuspendCatching { daemonClient.munlockAll() }
                    _status.update { it.copy(mlockActive = false) }
                }
            }
        }
    }

    fun beginProtectedSession() {
        val count = activeHighPrioritySessions.incrementAndGet()
        val s = _settings.value
        if (count == 1 && s.masterEnabled && s.activeOomProtectEnabled &&
            _status.value.daemonRunning && _status.value.supports(RootCapability.OOM_ADJ)
        ) {
            scope.launch {
                runSuspendCatching {
                    if (daemonClient.setOomScoreAdj(-50).isOk) {
                        _status.update { it.copy(oomAdjApplied = -50) }
                    }
                }.onFailure { MetaLog.w("RootManager.beginProtectedSession oom failed: ${it.message}") }
            }
        }
    }

    fun endProtectedSession() {
        val count = activeHighPrioritySessions.updateAndGet { (it - 1).coerceAtLeast(0) }
        if (count == 0 && _status.value.oomAdjApplied != 0) {
            scope.launch {
                runSuspendCatching { resetOomScoreAdj() }
                    .onFailure { MetaLog.w("RootManager.endProtectedSession oom reset failed: ${it.message}") }
            }
        }
    }

    suspend fun resetOomScoreAdj() {
        runSuspendCatching {
            if (_status.value.daemonRunning) {
                daemonClient.setOomScoreAdj(0)
            }
        }.onFailure { MetaLog.w("RootManager.resetOomScoreAdj failed: ${it.message}") }
        _status.update { it.copy(oomAdjApplied = 0) }
    }

    suspend fun shutdown() {
        runSuspendCatching { restoreSystemTweaksBeforeDisable() }
        runSuspendCatching { shutdownInternal() }
    }

    private suspend fun shutdownInternal() {
        runSuspendCatching { daemonClient.shutdown() }
        runSuspendCatching { shellSession.close() }
        runSuspendCatching { shizukuBridge.shutdown() }
    }

    private suspend fun restoreSystemTweaksBeforeDisable() {
        val s = _settings.value
        if (_status.value.nfqueueActive) {
            runSuspendCatching { stopKernelNfqueue() }
        }
        if (_status.value.refreshRateLockedHz > 0f || s.lockMaxRefreshRateEnabled || s.savedMinRefreshRate.isNotEmpty() || s.savedPeakRefreshRate.isNotEmpty()) {
            runSuspendCatching { restoreRefreshRateSettings() }
        }
        if (s.tcpTuningEnabled) {
            runSuspendCatching { applyTcpTuningInternal(enable = false) }
        }
        if (_status.value.tmpfsActive) {
            runSuspendCatching { daemonClient.umountTmpfs() }
        }
        if (_status.value.mlockActive) {
            runSuspendCatching { daemonClient.munlockAll() }
        }
        if (_status.value.oomAdjApplied != 0) {
            runSuspendCatching { daemonClient.setOomScoreAdj(0) }
        }
        if (s.dozeExemptEnabled) {
            runSuspendCatching { setDozeExemptInternal(exempt = false) }
        }
    }

    /* ---------------- Feature 1: FUSE Bypass ---------------- */

    suspend fun listDownloadRootDirsViaFuseBypass(dir: File): ByteArray? {
        if (!isFuseBypassActive()) return null
        return runSuspendCatching {
            val mapped = RootCommandPolicy.mapEmulatedToFuseBypassPath(dir.absolutePath) ?: return null
            daemonClient.listRootDirsRaw(mapped).getOrNull()
        }.onFailure { MetaLog.w("RootManager.listDownloadRootDirsViaFuseBypass failed: ${it.message}") }.getOrNull()
    }

    suspend fun scanGalleryBatchViaFuseBypass(dirs: List<File>): List<RootdScannedGalleryRaw>? {
        if (!isFuseBypassActive() || dirs.isEmpty()) return null
        return runSuspendCatching {
            val mapped = dirs.map {
                RootCommandPolicy.mapEmulatedToFuseBypassPath(it.absolutePath) ?: return null
            }
            daemonClient.scanGalleryBatch(mapped).getOrNull()
        }.onFailure { MetaLog.w("RootManager.scanGalleryBatchViaFuseBypass failed: ${it.message}") }.getOrNull()
    }

    suspend fun openLocalFileDescriptorViaFuseBypass(file: File): ParcelFileDescriptor? {
        if (!isScmRightsFdActive()) return null
        return runSuspendCatching {
            val mapped = RootCommandPolicy.mapEmulatedToFuseBypassPath(file.absolutePath) ?: return null
            daemonClient.openFileDescriptorReadOnly(mapped).getOrNull()
        }.onFailure { MetaLog.w("RootManager.openLocalFileDescriptorViaFuseBypass failed: ${it.message}") }.getOrNull()
    }

    suspend fun deleteGalleryTreeFast(target: File): Boolean {
        if (!isFuseBypassActive()) return false
        return runSuspendCatching {
            val mapped = RootCommandPolicy.mapEmulatedToFuseBypassPath(target.absolutePath)
                ?: target.absolutePath
            val allowed = allowedRootsProvider().flatMap { root ->
                listOfNotNull(root, RootCommandPolicy.mapEmulatedToFuseBypassPath(root))
            }
            if (!RootCommandPolicy.isStrictChildOfAnyAllowedRoot(mapped, allowed)) {
                return false
            }
            daemonClient.deleteTree(mapped).isOk
        }.onFailure { MetaLog.w("RootManager.deleteGalleryTreeFast failed: ${it.message}") }.getOrDefault(false)
    }

    suspend fun fixOwnershipIfNeeded(target: File) {
        if (!isFuseBypassActive()) return
        runSuspendCatching {
            val mapped = RootCommandPolicy.mapEmulatedToFuseBypassPath(target.absolutePath)
                ?: target.absolutePath
            daemonClient.fixOwnership(mapped)
        }.onFailure { MetaLog.w("RootManager.fixOwnershipIfNeeded failed: ${it.message}") }
    }

    /* ---------------- Feature 2: I/O Priority ---------------- */

    suspend fun applyThreadIoPriority(tid: Int, highPriority: Boolean) {
        if (!isIoprioActive() || tid <= 0) return
        runSuspendCatching {
            val ioprio = if (highPriority) {
                RootdOpcodes.ioprioValue(RootdOpcodes.IOPRIO_CLASS_BE, 0)
            } else {
                RootdOpcodes.ioprioValue(RootdOpcodes.IOPRIO_CLASS_IDLE, 0)
            }
            daemonClient.setIoprio(tid, ioprio)
        }.onFailure { MetaLog.w("RootManager.applyThreadIoPriority failed: ${it.message}") }
    }

    suspend fun restoreThreadIoPriority(tid: Int) {
        if (!isIoprioActive() || tid <= 0) return
        runSuspendCatching {
            val defaultBe = RootdOpcodes.ioprioValue(RootdOpcodes.IOPRIO_CLASS_BE, 4)
            daemonClient.setIoprio(tid, defaultBe)
        }.onFailure { MetaLog.w("RootManager.restoreThreadIoPriority failed: ${it.message}") }
    }

    /* ---------------- Feature 3: Instant ART Compilation ---------------- */

    suspend fun runArtCompile(fullSpeed: Boolean = _settings.value.artUseFullSpeed): RootOpResult<Long> {
        return runSuspendCatching {
            val st = _status.value
            if (!st.enabled || !st.supports(RootCapability.ART_COMPILE)) {
                return@runSuspendCatching RootOpResult.Err(-1, "Root or Shizuku access required")
            }
            val mode = if (fullSpeed) "speed" else "speed-profile"
            val startMs = System.currentTimeMillis()
            val res = when (st.tier) {
                PrivilegeTier.SHIZUKU -> shizukuBridge.compilePackage(mode)
                PrivilegeTier.ROOT -> {
                    val r = shellSession.execTokens(
                        listOf("cmd", "package", "compile", "-m", mode, "-f", BuildConfig.APPLICATION_ID),
                        timeoutMs = RootShellSession.LONG_OP_TIMEOUT_MS
                    )
                    if (r is RootOpResult.Ok && r.value.exitCode == 0) RootOpResult.Ok(Unit)
                    else RootOpResult.Err(r.getOrNull()?.exitCode ?: -5, "ART compile failed")
                }
                PrivilegeTier.NONE -> RootOpResult.Err(-1, "Not privileged")
            }
            if (res is RootOpResult.Ok) {
                val stamp = "${BuildConfig.VERSION_CODE}_${BuildConfig.GIT_COMMIT_SHA}"
                updateSettings { it.copy(lastArtCompiledStamp = stamp) }
                RootOpResult.Ok(System.currentTimeMillis() - startMs)
            } else {
                val err = res as RootOpResult.Err
                RootOpResult.Err(err.code, err.message)
            }
        }.getOrElse { err ->
            MetaLog.w("RootManager.runArtCompile failed: ${err.javaClass.simpleName}: ${err.message}")
            RootOpResult.Err(-5, err.message ?: "ART compile failed")
        }
    }

    /* ---------------- Feature 4: Silent OTA Install ---------------- */

    suspend fun trySilentOtaInstall(apkFile: File, allowDowngrade: Boolean): RootOpResult<Unit> {
        return runSuspendCatching {
            val st = _status.value
            if (!isSilentOtaActive()) {
                return@runSuspendCatching RootOpResult.Err(-1, "Silent OTA disabled")
            }
            val isSymlink = runCatching { java.nio.file.Files.isSymbolicLink(apkFile.toPath()) }.getOrDefault(true)
            val canonApk = runCatching { apkFile.canonicalPath }.getOrNull().orEmpty()
            val canonCache = runCatching { appContext.cacheDir.canonicalPath }.getOrNull().orEmpty()
            val canonFiles = runCatching { appContext.filesDir.canonicalPath }.getOrNull().orEmpty()
            if (isSymlink ||
                !RootCommandPolicy.isAllowedApkPath(
                    canonApk,
                    canonCache,
                    canonFiles
                ) || !apkFile.isFile
            ) {
                return@runSuspendCatching RootOpResult.Err(-22, "Invalid APK path")
            }
            val sizeBytes = apkFile.length()
            if (sizeBytes <= 0L) return@runSuspendCatching RootOpResult.Err(-22, "Empty APK")

            val safeApkFile = File(canonApk)
            when (st.tier) {
                PrivilegeTier.SHIZUKU -> {
                    val pfd = ParcelFileDescriptor.open(safeApkFile, ParcelFileDescriptor.MODE_READ_ONLY)
                    pfd.use { fd ->
                        shizukuBridge.installApkFd(fd, sizeBytes, allowDowngrade)
                    }
                }
                PrivilegeTier.ROOT -> installApkViaRootShell(safeApkFile, sizeBytes, allowDowngrade)
                PrivilegeTier.NONE -> RootOpResult.Err(-1, "Not privileged")
            }
        }.getOrElse { err ->
            MetaLog.w("RootManager.trySilentOtaInstall failed: ${err.javaClass.simpleName}: ${err.message}")
            RootOpResult.Err(-5, err.message ?: "Silent OTA install failed")
        }
    }

    private suspend fun installApkViaRootShell(
        apkFile: File,
        sizeBytes: Long,
        allowDowngrade: Boolean
    ): RootOpResult<Unit> {
        val createArgs = ArrayList<String>(6).apply {
            add("pm"); add("install-create"); add("-r")
            if (allowDowngrade) add("-d")
            add("-S"); add(sizeBytes.toString())
        }
        val created = shellSession.execTokens(createArgs, timeoutMs = 30_000L)
        val out = created.getOrNull() ?: return RootOpResult.Err(-5, "pm install-create failed")
        if (out.exitCode != 0) return RootOpResult.Err(-out.exitCode, "pm install-create exit ${out.exitCode}")
        val sid = Regex("\\[(\\d+)\\]").find(out.stdout)?.groupValues?.get(1)
            ?: return RootOpResult.Err(-5, "Could not parse install session id")
        val quotedPath = RootCommandPolicy.shellQuoteStrict(apkFile.absolutePath)
            ?: return RootOpResult.Err(-22, "Invalid APK path")
        val writeRes = shellSession.execAllowlistedPipeline(
            commandLine = "pm install-write -S $sizeBytes $sid base.apk - < $quotedPath",
            timeoutMs = RootShellSession.LONG_OP_TIMEOUT_MS
        )
        if (writeRes !is RootOpResult.Ok || writeRes.value.exitCode != 0) {
            shellSession.execTokens(listOf("pm", "install-abandon", sid), timeoutMs = 10_000L)
            return RootOpResult.Err(-5, "pm install-write failed")
        }
        val commitRes = shellSession.execTokens(
            listOf("pm", "install-commit", sid),
            timeoutMs = RootShellSession.LONG_OP_TIMEOUT_MS
        )
        val commitOut = commitRes.getOrNull()
        return if (commitOut != null && commitOut.exitCode == 0 &&
            commitOut.stdout.contains("Success", ignoreCase = true)
        ) {
            RootOpResult.Ok(Unit)
        } else {
            RootOpResult.Err(-5, "pm install-commit failed")
        }
    }

    /* ---------------- Feature 5: Doze Exemption ---------------- */

    suspend fun setDozeExempt(exempt: Boolean): RootOpResult<Unit> {
        return runSuspendCatching {
            if (!exempt) {
                runSuspendCatching { setDozeExemptInternal(exempt = false) }
                updateSettings { it.copy(dozeExemptEnabled = false) }
                return@runSuspendCatching RootOpResult.Ok(Unit)
            }
            val res = setDozeExemptInternal(exempt = true)
            if (res.isOk) {
                updateSettings { it.copy(dozeExemptEnabled = true) }
            } else {
                updateSettings { it.copy(dozeExemptEnabled = false) }
            }
            res
        }.getOrElse { err ->
            updateSettings { it.copy(dozeExemptEnabled = false) }
            MetaLog.w("RootManager.setDozeExempt failed: ${err.javaClass.simpleName}: ${err.message}")
            RootOpResult.Err(-5, err.message ?: "Doze exemption failed")
        }
    }

    private suspend fun setDozeExemptInternal(exempt: Boolean): RootOpResult<Unit> {
        val st = _status.value
        if (!st.enabled || !st.supports(RootCapability.DOZE_WHITELIST)) {
            return RootOpResult.Err(-1, "Privilege required")
        }
        return when (st.tier) {
            PrivilegeTier.SHIZUKU -> shizukuBridge.setDozeExempt(exempt)
            PrivilegeTier.ROOT -> {
                val op = if (exempt) "+${BuildConfig.APPLICATION_ID}" else "-${BuildConfig.APPLICATION_ID}"
                val mode = if (exempt) "allow" else "default"
                val r1 = shellSession.execTokens(listOf("dumpsys", "deviceidle", "whitelist", op))
                val r2 = shellSession.execTokens(
                    listOf("cmd", "appops", "set", BuildConfig.APPLICATION_ID, "RUN_ANY_IN_BACKGROUND", mode)
                )
                if (r1.isOk && r2.isOk) RootOpResult.Ok(Unit)
                else RootOpResult.Err(-5, "Doze exemption failed")
            }
            PrivilegeTier.NONE -> RootOpResult.Err(-1, "Not privileged")
        }
    }

    /* ---------------- Feature 6: Legacy NClientV3 Read-Only Staging ---------------- */

    suspend fun stageLegacyNclientDataForImport(): RootOpResult<RootdLegacyCopyResult> {
        return runSuspendCatching {
            val st = _status.value
            if (!st.enabled || !st.daemonRunning || !st.supports(RootCapability.DATA_MIGRATION)) {
                return@runSuspendCatching RootOpResult.Err(-2, "Legacy NClientV3 data or root daemon unavailable")
            }
            daemonClient.copyLegacyNclientData()
        }.getOrElse { err ->
            MetaLog.w("RootManager.stageLegacyNclientDataForImport failed: ${err.javaClass.simpleName}: ${err.message}")
            RootOpResult.Err(-5, err.message ?: "Legacy data staging failed")
        }
    }

    /* ---------------- Feature 7: tmpfs, mlock, F2FS, fstrim, TCP ---------------- */

    suspend fun setTmpfsScratchEnabled(enabled: Boolean, sizeMb: Int = _settings.value.tmpfsSizeMb): RootOpResult<Unit> {
        return runSuspendCatching {
            val clamped = RootCommandPolicy.clampTmpfsSizeMb(sizeMb)
            if (!enabled) {
                if (_status.value.daemonRunning) {
                    runSuspendCatching { daemonClient.umountTmpfs() }
                }
                _status.update { it.copy(tmpfsActive = false) }
                updateSettings { it.copy(tmpfsScratchEnabled = false, tmpfsSizeMb = clamped) }
                return@runSuspendCatching RootOpResult.Ok(Unit)
            }
            if (!_status.value.daemonRunning) {
                updateSettings { it.copy(tmpfsScratchEnabled = false) }
                return@runSuspendCatching RootOpResult.Err(-1, "Root daemon not running")
            }
            val res = daemonClient.mountTmpfs(clamped)
            if (res.isOk) {
                _status.update { it.copy(tmpfsActive = true) }
                updateSettings { it.copy(tmpfsScratchEnabled = true, tmpfsSizeMb = clamped) }
            } else {
                _status.update { it.copy(tmpfsActive = false) }
                updateSettings { it.copy(tmpfsScratchEnabled = false) }
            }
            res
        }.getOrElse { err ->
            _status.update { it.copy(tmpfsActive = false) }
            updateSettings { it.copy(tmpfsScratchEnabled = false) }
            MetaLog.w("RootManager.setTmpfsScratchEnabled failed: ${err.javaClass.simpleName}: ${err.message}")
            RootOpResult.Err(-5, err.message ?: "Could not configure tmpfs")
        }
    }

    suspend fun setMlockIndexEnabled(enabled: Boolean): RootOpResult<Unit> {
        return runSuspendCatching {
            if (!enabled) {
                if (_status.value.daemonRunning) {
                    runSuspendCatching { daemonClient.munlockAll() }
                }
                _status.update { it.copy(mlockActive = false) }
                updateSettings { it.copy(mlockIndexEnabled = false) }
                return@runSuspendCatching RootOpResult.Ok(Unit)
            }
            if (!_status.value.daemonRunning) {
                updateSettings { it.copy(mlockIndexEnabled = false) }
                return@runSuspendCatching RootOpResult.Err(-1, "Root daemon not running")
            }
            val res = applyMlockInternal()
            if (res.isOk) {
                updateSettings { it.copy(mlockIndexEnabled = true) }
            } else {
                updateSettings { it.copy(mlockIndexEnabled = false) }
            }
            res
        }.getOrElse { err ->
            _status.update { it.copy(mlockActive = false) }
            updateSettings { it.copy(mlockIndexEnabled = false) }
            MetaLog.w("RootManager.setMlockIndexEnabled failed: ${err.javaClass.simpleName}: ${err.message}")
            RootOpResult.Err(-5, err.message ?: "Could not configure mlock")
        }
    }

    private suspend fun applyMlockInternal(): RootOpResult<Unit> {
        val dbFile = appContext.getDatabasePath("Entries.db")
        if (!dbFile.isFile) return RootOpResult.Err(-2, "Entries.db not found")
        val res = daemonClient.mlockFile(dbFile.absolutePath)
        _status.update { it.copy(mlockActive = res.isOk) }
        return res
    }

    suspend fun setF2fsCompressEnabled(enabled: Boolean): RootOpResult<Unit> {
        return runSuspendCatching {
            if (!enabled) {
                updateSettings { it.copy(f2fsCompressEnabled = false) }
                return@runSuspendCatching RootOpResult.Ok(Unit)
            }
            val res = applyF2fsCompressionInternal()
            if (res.isOk) {
                updateSettings { it.copy(f2fsCompressEnabled = true) }
            } else {
                updateSettings { it.copy(f2fsCompressEnabled = false) }
            }
            res
        }.getOrElse { err ->
            updateSettings { it.copy(f2fsCompressEnabled = false) }
            MetaLog.w("RootManager.setF2fsCompressEnabled failed: ${err.javaClass.simpleName}: ${err.message}")
            RootOpResult.Err(-5, err.message ?: "Could not apply F2FS compression")
        }
    }

    private suspend fun applyF2fsCompressionInternal(): RootOpResult<Unit> {
        if (!_status.value.daemonRunning || !_status.value.supports(RootCapability.F2FS_COMPRESS)) {
            return RootOpResult.Err(-95, "F2FS compression not supported")
        }
        val targets = listOf(
            appContext.getDatabasePath("Entries.db"),
            File(appContext.filesDir, "meta_reading_stats.json"),
            File(appContext.filesDir.parentFile, "shared_prefs/Settings.xml")
        ).filter { it.isFile }
        var anyOk = false
        for (f in targets) {
            if (daemonClient.setF2fsCompression(f.absolutePath).isOk) {
                anyOk = true
            }
        }
        return if (anyOk) RootOpResult.Ok(Unit) else RootOpResult.Err(-95, "F2FS ioctl rejected")
    }

    suspend fun runFstrim(): RootOpResult<String> {
        return runSuspendCatching {
            if (_status.value.tier != PrivilegeTier.ROOT) {
                return@runSuspendCatching RootOpResult.Err(-1, "Root required for fstrim")
            }
            val sm = shellSession.execTokens(listOf("sm", "fstrim"), timeoutMs = 60_000L)
            if (sm is RootOpResult.Ok && sm.value.exitCode == 0) {
                return@runSuspendCatching RootOpResult.Ok("Storage trimmed via sm fstrim")
            }
            val direct = shellSession.execTokens(listOf("fstrim", "/data"), timeoutMs = 60_000L)
            if (direct is RootOpResult.Ok && direct.value.exitCode == 0) {
                RootOpResult.Ok("Storage trimmed via fstrim /data")
            } else {
                RootOpResult.Err(-5, "fstrim unavailable on this ROM")
            }
        }.getOrElse { err ->
            MetaLog.w("RootManager.runFstrim failed: ${err.javaClass.simpleName}: ${err.message}")
            RootOpResult.Err(-5, err.message ?: "fstrim failed")
        }
    }

    suspend fun setTcpTuningEnabled(enabled: Boolean): RootOpResult<Unit> {
        return runSuspendCatching {
            if (!enabled) {
                runSuspendCatching { applyTcpTuningInternal(enable = false) }
                updateSettings { it.copy(tcpTuningEnabled = false) }
                return@runSuspendCatching RootOpResult.Ok(Unit)
            }
            val res = applyTcpTuningInternal(enable = true)
            if (res.isOk) {
                updateSettings { it.copy(tcpTuningEnabled = true) }
            } else {
                updateSettings { it.copy(tcpTuningEnabled = false) }
            }
            res
        }.getOrElse { err ->
            updateSettings { it.copy(tcpTuningEnabled = false) }
            MetaLog.w("RootManager.setTcpTuningEnabled failed: ${err.javaClass.simpleName}: ${err.message}")
            RootOpResult.Err(-5, err.message ?: "TCP tuning failed")
        }
    }

    private suspend fun applyTcpTuningInternal(enable: Boolean): RootOpResult<Unit> {
        if (_status.value.tier != PrivilegeTier.ROOT) return RootOpResult.Err(-1, "Root required")
        val s = _settings.value
        if (enable) {
            if (s.savedTcpCongestion.isEmpty()) {
                val curCc = shellSession.execTokens(listOf("cat", "/proc/sys/net/ipv4/tcp_congestion_control"))
                    .getOrNull()?.stdout?.trim().orEmpty()
                val curTfo = shellSession.execTokens(listOf("cat", "/proc/sys/net/ipv4/tcp_fastopen"))
                    .getOrNull()?.stdout?.trim().orEmpty()
                val curSlow = shellSession.execTokens(listOf("cat", "/proc/sys/net/ipv4/tcp_slow_start_after_idle"))
                    .getOrNull()?.stdout?.trim().orEmpty()
                updateSettings(commitSync = true) {
                    it.copy(
                        savedTcpCongestion = curCc,
                        savedTcpFastOpen = curTfo,
                        savedTcpSlowStart = curSlow
                    )
                }
            }
            if (_status.value.supports(RootCapability.TCP_BBR)) {
                shellSession.execTokens(listOf("sysctl", "-w", "net.ipv4.tcp_congestion_control=bbr"))
            }
            if (_status.value.supports(RootCapability.TCP_FASTOPEN)) {
                shellSession.execTokens(listOf("sysctl", "-w", "net.ipv4.tcp_fastopen=3"))
            }
            shellSession.execTokens(listOf("sysctl", "-w", "net.ipv4.tcp_slow_start_after_idle=0"))
            return RootOpResult.Ok(Unit)
        } else {
            if (RootCommandPolicy.isValidTcpCongestionToken(s.savedTcpCongestion)) {
                shellSession.execTokens(
                    listOf("sysctl", "-w", "net.ipv4.tcp_congestion_control=${s.savedTcpCongestion}")
                )
            }
            if (s.savedTcpFastOpen.all { it.isDigit() } && s.savedTcpFastOpen.isNotEmpty()) {
                shellSession.execTokens(listOf("sysctl", "-w", "net.ipv4.tcp_fastopen=${s.savedTcpFastOpen}"))
            }
            if (s.savedTcpSlowStart == "0" || s.savedTcpSlowStart == "1") {
                shellSession.execTokens(
                    listOf("sysctl", "-w", "net.ipv4.tcp_slow_start_after_idle=${s.savedTcpSlowStart}")
                )
            }
            return RootOpResult.Ok(Unit)
        }
    }

    /* ---------------- Feature 8: Kernel NFQUEUE DPI Bypass ---------------- */

    suspend fun startKernelNfqueue(enableIpv6: Boolean): RootOpResult<Unit> {
        return runSuspendCatching {
            val s = _settings.value
            val st = _status.value
            if (!st.enabled || !st.daemonRunning || !st.supports(RootCapability.NFQUEUE_DPI)) {
                return@runSuspendCatching RootOpResult.Err(-95, "Kernel NFQUEUE unsupported")
            }
            val res = daemonClient.startNfqueue(
                mode = s.nfqueueDesyncMode,
                fakeTtl = s.nfqueueFakeTtl,
                includeQuic = s.nfqueueIncludeQuic,
                enableIpv6 = enableIpv6
            )
            _status.update { it.copy(nfqueueActive = res.isOk) }
            res
        }.getOrElse { err ->
            _status.update { it.copy(nfqueueActive = false) }
            MetaLog.w("RootManager.startKernelNfqueue failed: ${err.javaClass.simpleName}: ${err.message}")
            RootOpResult.Err(-5, err.message ?: "Kernel NFQUEUE start failed")
        }
    }

    suspend fun stopKernelNfqueue(): RootOpResult<Unit> {
        return runSuspendCatching {
            val res = if (_status.value.daemonRunning) {
                daemonClient.stopNfqueue()
            } else {
                RootOpResult.Ok(Unit)
            }
            _status.update { it.copy(nfqueueActive = false) }
            res
        }.getOrElse { err ->
            _status.update { it.copy(nfqueueActive = false) }
            MetaLog.w("RootManager.stopKernelNfqueue failed: ${err.javaClass.simpleName}: ${err.message}")
            RootOpResult.Err(-5, err.message ?: "Kernel NFQUEUE stop failed")
        }
    }

    suspend fun queryNfqueueStatus(): RootdNfqueueStatus? {
        if (!_status.value.daemonRunning) return null
        return runSuspendCatching {
            daemonClient.queryNfqueueStatus().getOrNull()
        }.getOrNull()
    }

    /* ---------------- Feature 9: 120Hz Refresh Rate Lock ---------------- */

    suspend fun setLockMaxRefreshRateEnabled(enabled: Boolean, targetHz: Float = 120f): RootOpResult<Unit> {
        return runSuspendCatching {
            if (!enabled) {
                updateSettings { it.copy(lockMaxRefreshRateEnabled = false) }
                restoreRefreshRateSettings()
                return@runSuspendCatching RootOpResult.Ok(Unit)
            }
            val res = applyRefreshRateLock(targetHz)
            if (res.isOk) {
                updateSettings { it.copy(lockMaxRefreshRateEnabled = true) }
            } else {
                updateSettings { it.copy(lockMaxRefreshRateEnabled = false) }
            }
            res
        }.getOrElse { err ->
            updateSettings { it.copy(lockMaxRefreshRateEnabled = false) }
            MetaLog.w("RootManager.setLockMaxRefreshRateEnabled failed: ${err.javaClass.simpleName}: ${err.message}")
            RootOpResult.Err(-5, err.message ?: "Refresh rate lock failed")
        }
    }

    suspend fun applyRefreshRateLock(targetHz: Float): RootOpResult<Unit> = refreshRateMutex.withLock {
        runSuspendCatching {
            val st = _status.value
            if (!st.enabled || !st.supports(RootCapability.REFRESH_RATE) || !appForegrounded) {
                return@runSuspendCatching RootOpResult.Err(-1, "Not foregrounded or privilege unavailable")
            }
            val hzToken = targetHz.toInt().coerceIn(60, 240).toString()
            if (!RootCommandPolicy.isValidRefreshRateToken(hzToken)) {
                return@runSuspendCatching RootOpResult.Err(-22, "Invalid refresh rate")
            }
            val s = _settings.value
            if (s.savedMinRefreshRate.isEmpty() && s.savedPeakRefreshRate.isEmpty()) {
                val prev = readCurrentRefreshRateSettings(st.tier)
                if (prev != null) {
                    val savedMin = prev.first.ifEmpty { "null" }
                    val savedPeak = prev.second.ifEmpty { "null" }
                    updateSettings(commitSync = true) {
                        it.copy(
                            savedMinRefreshRate = savedMin,
                            savedPeakRefreshRate = savedPeak
                        )
                    }
                }
            }
            if (!appForegrounded) {
                return@runSuspendCatching RootOpResult.Err(-1, "Backgrounded before lock applied")
            }
            val res = writeRefreshRateSettings(st.tier, hzToken, hzToken)
            if (res.isOk) {
                _status.update { it.copy(refreshRateLockedHz = targetHz) }
            }
            res
        }.getOrElse { err ->
            MetaLog.w("RootManager.applyRefreshRateLock failed: ${err.javaClass.simpleName}: ${err.message}")
            RootOpResult.Err(-5, err.message ?: "Refresh rate lock failed")
        }
    }

    suspend fun restoreRefreshRateSettings() = refreshRateMutex.withLock {
        runSuspendCatching {
            val st = _status.value
            val s = _settings.value
            if (st.tier == PrivilegeTier.NONE) {
                _status.update { it.copy(refreshRateLockedHz = 0f) }
                return@runSuspendCatching
            }
            val rawMin = s.savedMinRefreshRate.ifEmpty { "null" }
            val rawPeak = s.savedPeakRefreshRate.ifEmpty { "null" }
            val minRestore = if (RootCommandPolicy.isValidRefreshRateToken(rawMin)) rawMin else "delete"
            val peakRestore = if (RootCommandPolicy.isValidRefreshRateToken(rawPeak)) rawPeak else "delete"
            val res = writeRefreshRateSettings(st.tier, minRestore, peakRestore)
            if (res.isOk && !s.lockMaxRefreshRateEnabled) {
                updateSettings(commitSync = true) {
                    it.copy(savedMinRefreshRate = "", savedPeakRefreshRate = "")
                }
            }
            _status.update { it.copy(refreshRateLockedHz = 0f) }
        }.onFailure { err ->
            MetaLog.w("RootManager.restoreRefreshRateSettings failed: ${err.javaClass.simpleName}: ${err.message}")
            _status.update { it.copy(refreshRateLockedHz = 0f) }
        }
    }

    private suspend fun readCurrentRefreshRateSettings(tier: PrivilegeTier): Pair<String, String>? {
        return when (tier) {
            PrivilegeTier.SHIZUKU -> shizukuBridge.getRefreshRateSettings()
            PrivilegeTier.ROOT -> {
                val minOut = shellSession.execTokens(listOf("settings", "get", "system", "min_refresh_rate"))
                    .getOrNull()?.stdout?.trim().orEmpty()
                val peakOut = shellSession.execTokens(listOf("settings", "get", "system", "peak_refresh_rate"))
                    .getOrNull()?.stdout?.trim().orEmpty()
                minOut to peakOut
            }
            PrivilegeTier.NONE -> null
        }
    }

    private suspend fun writeRefreshRateSettings(
        tier: PrivilegeTier,
        minToken: String,
        peakToken: String
    ): RootOpResult<Unit> {
        if (!RootCommandPolicy.isValidRefreshRateToken(minToken) ||
            !RootCommandPolicy.isValidRefreshRateToken(peakToken)
        ) {
            return RootOpResult.Err(-22, "Invalid refresh rate token")
        }
        return when (tier) {
            PrivilegeTier.SHIZUKU -> shizukuBridge.setRefreshRateSettings(minToken, peakToken)
            PrivilegeTier.ROOT -> {
                val cmd1 = if (minToken == "null" || minToken == "delete") {
                    listOf("settings", "delete", "system", "min_refresh_rate")
                } else {
                    listOf("settings", "put", "system", "min_refresh_rate", minToken)
                }
                val cmd2 = if (peakToken == "null" || peakToken == "delete") {
                    listOf("settings", "delete", "system", "peak_refresh_rate")
                } else {
                    listOf("settings", "put", "system", "peak_refresh_rate", peakToken)
                }
                val r1 = shellSession.execTokens(cmd1)
                val r2 = shellSession.execTokens(cmd2)
                if (r1.isOk && r2.isOk) RootOpResult.Ok(Unit)
                else RootOpResult.Err(-5, "Failed writing refresh rate")
            }
            PrivilegeTier.NONE -> RootOpResult.Err(-1, "Not privileged")
        }
    }

    /* ---------------- Preference mutations ---------------- */

    fun updatePowerSettings(transform: (RootPowerSettings) -> RootPowerSettings) {
        updateSettings(transform = transform)
    }

    fun formatRedactedDiagnosticSummary(): String {
        val s = _settings.value
        val st = _status.value
        return buildString {
            append("enabled=").append(s.masterEnabled)
            append(", tier=").append(st.tier.name)
            append(", backend=").append(st.backend.label)
            append(", rootd=").append(if (st.daemonRunning) "running(pid=${st.daemonPid})" else "stopped")
            append(", caps=").append(st.supportedCount).append('/').append(RootCapability.TOTAL_CAPABILITY_COUNT)
            append(" (0x").append(st.capabilityMask.toString(16)).append(')')
            append(", active=[")
            val active = ArrayList<String>()
            if (isFuseBypassActive()) active.add("fuse")
            if (isScmRightsFdActive()) active.add("fd")
            if (isIoprioActive()) active.add("ioprio")
            if (isSilentOtaActive()) active.add("ota")
            if (st.tmpfsActive) active.add("tmpfs:${s.tmpfsSizeMb}M")
            if (st.mlockActive) active.add("mlock")
            if (st.nfqueueActive) active.add("nfq:${s.nfqueueDesyncMode.name}")
            if (st.oomAdjApplied != 0) active.add("oom:${st.oomAdjApplied}")
            if (st.refreshRateLockedHz > 0f) active.add("hz:${st.refreshRateLockedHz.toInt()}")
            append(active.joinToString(","))
            append(']')
            if (st.lastError.isNotEmpty()) {
                append(", lastErr=").append(st.lastError.take(96))
            }
        }
    }

    private fun updateSettings(
        commitSync: Boolean = false,
        transform: (RootPowerSettings) -> RootPowerSettings
    ) {
        val updated = transform(_settings.value)
        _settings.value = updated
        persistSettingsToPrefs(updated, commitSync = commitSync)
    }

    private fun readSettingsFromPrefs(): RootPowerSettings {
        val p = prefs
        return RootPowerSettings(
            masterEnabled = p.getBoolean(KEY_MASTER_ENABLED, false),
            preferShizukuFirst = p.getBoolean(KEY_PREFER_SHIZUKU, true),
            fuseBypassEnabled = p.getBoolean(KEY_FUSE_BYPASS, false),
            scmRightsFdEnabled = p.getBoolean(KEY_SCM_RIGHTS_FD, false),
            ioprioSeparationEnabled = p.getBoolean(KEY_IOPRIO, false),
            autoArtCompileAfterOta = p.getBoolean(KEY_AUTO_ART, false),
            artUseFullSpeed = p.getBoolean(KEY_ART_FULL_SPEED, false),
            silentOtaInstallEnabled = p.getBoolean(KEY_SILENT_OTA, false),
            silentOtaAllowDowngrade = p.getBoolean(KEY_SILENT_OTA_DOWNGRADE, false),
            dozeExemptEnabled = p.getBoolean(KEY_DOZE_EXEMPT, false),
            activeOomProtectEnabled = p.getBoolean(KEY_OOM_PROTECT, false),
            tmpfsScratchEnabled = p.getBoolean(KEY_TMPFS_ENABLED, false),
            tmpfsSizeMb = RootCommandPolicy.clampTmpfsSizeMb(p.getInt(KEY_TMPFS_SIZE_MB, 128)),
            mlockIndexEnabled = p.getBoolean(KEY_MLOCK_ENABLED, false),
            f2fsCompressEnabled = p.getBoolean(KEY_F2FS_COMPRESS, false),
            tcpTuningEnabled = p.getBoolean(KEY_TCP_TUNING, false),
            savedTcpCongestion = p.getString(KEY_SAVED_TCP_CC, "").orEmpty(),
            savedTcpFastOpen = p.getString(KEY_SAVED_TCP_TFO, "").orEmpty(),
            savedTcpSlowStart = p.getString(KEY_SAVED_TCP_SLOW, "").orEmpty(),
            nfqueueDpiEnabled = p.getBoolean(KEY_NFQUEUE_DPI, false),
            nfqueueDesyncMode = NfqueueDesyncMode.fromStorageKey(p.getInt(KEY_NFQUEUE_MODE, 1)),
            nfqueueFakeTtl = p.getInt(KEY_NFQUEUE_TTL, 5).coerceIn(3, 8),
            nfqueueIncludeQuic = p.getBoolean(KEY_NFQUEUE_QUIC, false),
            lockMaxRefreshRateEnabled = p.getBoolean(KEY_LOCK_REFRESH_RATE, false),
            savedMinRefreshRate = p.getString(KEY_SAVED_MIN_HZ, "").orEmpty(),
            savedPeakRefreshRate = p.getString(KEY_SAVED_PEAK_HZ, "").orEmpty(),
            lastArtCompiledStamp = p.getString(KEY_LAST_ART_STAMP, "").orEmpty()
        )
    }

    private fun persistSettingsToPrefs(s: RootPowerSettings, commitSync: Boolean = false) {
        prefs.edit(commit = commitSync) {
            putBoolean(KEY_MASTER_ENABLED, s.masterEnabled)
            putBoolean(KEY_PREFER_SHIZUKU, s.preferShizukuFirst)
            putBoolean(KEY_FUSE_BYPASS, s.fuseBypassEnabled)
            putBoolean(KEY_SCM_RIGHTS_FD, s.scmRightsFdEnabled)
            putBoolean(KEY_IOPRIO, s.ioprioSeparationEnabled)
            putBoolean(KEY_AUTO_ART, s.autoArtCompileAfterOta)
            putBoolean(KEY_ART_FULL_SPEED, s.artUseFullSpeed)
            putBoolean(KEY_SILENT_OTA, s.silentOtaInstallEnabled)
            putBoolean(KEY_SILENT_OTA_DOWNGRADE, s.silentOtaAllowDowngrade)
            putBoolean(KEY_DOZE_EXEMPT, s.dozeExemptEnabled)
            putBoolean(KEY_OOM_PROTECT, s.activeOomProtectEnabled)
            putBoolean(KEY_TMPFS_ENABLED, s.tmpfsScratchEnabled)
            putInt(KEY_TMPFS_SIZE_MB, s.tmpfsSizeMb)
            putBoolean(KEY_MLOCK_ENABLED, s.mlockIndexEnabled)
            putBoolean(KEY_F2FS_COMPRESS, s.f2fsCompressEnabled)
            putBoolean(KEY_TCP_TUNING, s.tcpTuningEnabled)
            putString(KEY_SAVED_TCP_CC, s.savedTcpCongestion)
            putString(KEY_SAVED_TCP_TFO, s.savedTcpFastOpen)
            putString(KEY_SAVED_TCP_SLOW, s.savedTcpSlowStart)
            putBoolean(KEY_NFQUEUE_DPI, s.nfqueueDpiEnabled)
            putInt(KEY_NFQUEUE_MODE, s.nfqueueDesyncMode.storageKey)
            putInt(KEY_NFQUEUE_TTL, s.nfqueueFakeTtl)
            putBoolean(KEY_NFQUEUE_QUIC, s.nfqueueIncludeQuic)
            putBoolean(KEY_LOCK_REFRESH_RATE, s.lockMaxRefreshRateEnabled)
            putString(KEY_SAVED_MIN_HZ, s.savedMinRefreshRate)
            putString(KEY_SAVED_PEAK_HZ, s.savedPeakRefreshRate)
            putString(KEY_LAST_ART_STAMP, s.lastArtCompiledStamp)
        }
    }

    companion object {
        const val PREFS_FILE_NAME: String = "PowerEngine"
        private const val TRIM_MEMORY_RUNNING_CRITICAL_LEVEL = 15
        private const val KEY_MASTER_ENABLED = "meta_root_master_enabled"
        private const val KEY_PREFER_SHIZUKU = "meta_shizuku_prefer_first"
        private const val KEY_FUSE_BYPASS = "meta_root_fuse_bypass"
        private const val KEY_SCM_RIGHTS_FD = "meta_root_scm_rights_fd"
        private const val KEY_IOPRIO = "meta_root_ioprio"
        private const val KEY_AUTO_ART = "meta_root_auto_art_ota"
        private const val KEY_ART_FULL_SPEED = "meta_root_art_full_speed"
        private const val KEY_SILENT_OTA = "meta_root_silent_ota"
        private const val KEY_SILENT_OTA_DOWNGRADE = "meta_root_silent_ota_downgrade"
        private const val KEY_DOZE_EXEMPT = "meta_root_doze_exempt"
        private const val KEY_OOM_PROTECT = "meta_root_oom_protect"
        private const val KEY_TMPFS_ENABLED = "meta_root_tmpfs_enabled"
        private const val KEY_TMPFS_SIZE_MB = "meta_root_tmpfs_size_mb"
        private const val KEY_MLOCK_ENABLED = "meta_root_mlock_enabled"
        private const val KEY_F2FS_COMPRESS = "meta_root_f2fs_compress"
        private const val KEY_TCP_TUNING = "meta_root_tcp_tuning"
        private const val KEY_SAVED_TCP_CC = "meta_root_saved_tcp_cc"
        private const val KEY_SAVED_TCP_TFO = "meta_root_saved_tcp_tfo"
        private const val KEY_SAVED_TCP_SLOW = "meta_root_saved_tcp_slow"
        private const val KEY_NFQUEUE_DPI = "meta_root_nfqueue_dpi"
        private const val KEY_NFQUEUE_MODE = "meta_root_nfqueue_mode"
        private const val KEY_NFQUEUE_TTL = "meta_root_nfqueue_ttl"
        private const val KEY_NFQUEUE_QUIC = "meta_root_nfqueue_quic"
        private const val KEY_LOCK_REFRESH_RATE = "meta_root_lock_refresh_rate"
        private const val KEY_SAVED_MIN_HZ = "meta_root_saved_min_hz"
        private const val KEY_SAVED_PEAK_HZ = "meta_root_saved_peak_hz"
        private const val KEY_LAST_ART_STAMP = "meta_root_last_art_stamp"
    }
}
