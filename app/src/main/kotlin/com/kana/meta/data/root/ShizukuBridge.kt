package com.kana.meta.data.root

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.ParcelFileDescriptor
import com.kana.meta.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.util.concurrent.atomic.AtomicBoolean

class ShizukuBridge(
    private val appContext: Context
) {
    private val bindMutex = Mutex()
    private val listenersRegistered = AtomicBoolean(false)

    @Volatile
    private var boundService: IRootShellService? = null

    @Volatile
    private var activeConnection: ServiceConnection? = null

    @Volatile
    private var pendingBind: CompletableDeferred<IRootShellService?>? = null

    @Volatile
    private var pendingPermission: CompletableDeferred<Boolean>? = null

    private val permissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == REQUEST_CODE_SHIZUKU) {
            pendingPermission?.complete(grantResult == PackageManager.PERMISSION_GRANTED)
            pendingPermission = null
        }
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        boundService = null
        activeConnection = null
        pendingBind?.complete(null)
        pendingBind = null
    }

    private val userServiceArgs: Shizuku.UserServiceArgs by lazy {
        Shizuku.UserServiceArgs(
            ComponentName(appContext.packageName, ShizukuUserService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("root_shizuku")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    fun isBinderAlive(): Boolean {
        return runCatching { Shizuku.pingBinder() }.getOrDefault(false)
    }

    fun hasPermission(): Boolean {
        if (!isBinderAlive()) return false
        return runCatching {
            if (Shizuku.isPreV11()) false
            else Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
    }

    suspend fun requestPermissionIfNeeded(): Boolean {
        if (!isBinderAlive()) return false
        if (hasPermission()) return true
        ensureListenersRegistered()
        val deferred = CompletableDeferred<Boolean>()
        pendingPermission = deferred
        val requested = runCatching {
            Shizuku.requestPermission(REQUEST_CODE_SHIZUKU)
            true
        }.getOrDefault(false)
        if (!requested) {
            pendingPermission = null
            return false
        }
        return withTimeoutOrNull(30_000L) { deferred.await() } ?: false
    }

    suspend fun getService(): IRootShellService? = withContext(Dispatchers.IO) {
        if (!hasPermission()) return@withContext null
        val existing = boundService
        if (existing != null && runCatching { existing.asBinder().isBinderAlive }.getOrDefault(false)) {
            return@withContext existing
        }
        bindMutex.withLock {
            val recheck = boundService
            if (recheck != null && runCatching { recheck.asBinder().isBinderAlive }.getOrDefault(false)) {
                return@withLock recheck
            }
            ensureListenersRegistered()
            val deferred = CompletableDeferred<IRootShellService?>()
            pendingBind = deferred
            val conn = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                    val stub = if (service != null && service.pingBinder()) {
                        IRootShellService.Stub.asInterface(service)
                    } else {
                        null
                    }
                    boundService = stub
                    deferred.complete(stub)
                }

                override fun onServiceDisconnected(name: ComponentName?) {
                    boundService = null
                    if (!deferred.isCompleted) {
                        deferred.complete(null)
                    }
                }
            }
            activeConnection = conn
            val bindInitiated = runCatching {
                Shizuku.bindUserService(userServiceArgs, conn)
                true
            }.getOrDefault(false)
            if (!bindInitiated) {
                activeConnection = null
                pendingBind = null
                return@withLock null
            }
            val result = withTimeoutOrNull(6_000L) { deferred.await() }
            pendingBind = null
            if (result == null) {
                unbindLocked()
            }
            result
        }
    }

    suspend fun pingUid(): Int? = withService { it.pingUid() }

    suspend fun compilePackage(mode: String): RootOpResult<Unit> {
        val rc = withService { it.compilePackage(BuildConfig.APPLICATION_ID, mode) }
            ?: return RootOpResult.Err(-1, "Shizuku service unavailable")
        return if (rc == 0) RootOpResult.Ok(Unit)
        else RootOpResult.Err(rc, "ART compile exited with code $rc")
    }

    suspend fun installApkFd(apkFd: ParcelFileDescriptor, sizeBytes: Long, allowDowngrade: Boolean): RootOpResult<Unit> {
        val rc = withService { it.installApkFd(apkFd, sizeBytes, allowDowngrade) }
            ?: return RootOpResult.Err(-1, "Shizuku service unavailable")
        return if (rc == 0) RootOpResult.Ok(Unit)
        else RootOpResult.Err(rc, "Silent install failed (code $rc)")
    }

    suspend fun setDozeExempt(exempt: Boolean): RootOpResult<Unit> {
        val rc1 = withService { it.setDozeWhitelist(BuildConfig.APPLICATION_ID, exempt) }
            ?: return RootOpResult.Err(-1, "Shizuku service unavailable")
        val rc2 = withService { it.setRunAnyInBackground(BuildConfig.APPLICATION_ID, exempt) } ?: rc1
        return if (rc1 == 0 && rc2 == 0) RootOpResult.Ok(Unit)
        else RootOpResult.Err(if (rc1 != 0) rc1 else rc2, "Doze exemption command failed")
    }

    suspend fun getRefreshRateSettings(): Pair<String, String>? {
        val raw = withService { it.getRefreshRateSettings() } ?: return null
        val sep = raw.indexOf('|')
        if (sep < 0) return null
        return raw.substring(0, sep) to raw.substring(sep + 1)
    }

    suspend fun setRefreshRateSettings(minHz: String, peakHz: String): RootOpResult<Unit> {
        val rc = withService { it.setRefreshRateSettings(minHz, peakHz) }
            ?: return RootOpResult.Err(-1, "Shizuku service unavailable")
        return if (rc == 0) RootOpResult.Ok(Unit)
        else RootOpResult.Err(rc, "Refresh rate update failed (code $rc)")
    }

    suspend fun shutdown() {
        bindMutex.withLock {
            unbindLocked()
            if (listenersRegistered.compareAndSet(true, false)) {
                runCatching { Shizuku.removeRequestPermissionResultListener(permissionListener) }
                runCatching { Shizuku.removeBinderDeadListener(binderDeadListener) }
            }
        }
    }

    private suspend inline fun <T> withService(crossinline block: (IRootShellService) -> T): T? {
        val svc = getService() ?: return null
        return withContext(Dispatchers.IO) {
            try {
                block(svc)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                boundService = null
                null
            }
        }
    }

    private fun ensureListenersRegistered() {
        if (listenersRegistered.compareAndSet(false, true)) {
            runCatching { Shizuku.addRequestPermissionResultListener(permissionListener) }
            runCatching { Shizuku.addBinderDeadListener(binderDeadListener) }
        }
    }

    private fun unbindLocked() {
        val conn = activeConnection
        if (conn != null) {
            runCatching { Shizuku.unbindUserService(userServiceArgs, conn, true) }
        }
        activeConnection = null
        boundService = null
    }

    companion object {
        private const val REQUEST_CODE_SHIZUKU = 41072
    }
}
