package com.kana.meta.platform

import com.kana.meta.core.util.CrashCaptureStore
import okio.Path
import kotlin.concurrent.Volatile

actual object PlatformCrashHandler {
    @Volatile
    private var installed: Boolean = false

    @Volatile
    private var capturedAppSupportDir: Path = PlatformPaths.appSupportDir

    @Volatile
    private var capturedBundleId: String = "com.kana.meta"

    @Volatile
    private var capturedVersionName: String = "1.3"

    @Volatile
    private var capturedVersionCode: Int = 130000

    @Volatile
    private var capturedCommitSha: String = "unknown"

    actual fun install(
        appSupportDir: Path,
        bundleId: String,
        versionName: String,
        versionCode: Int,
        commitSha: String
    ) {
        capturedAppSupportDir = appSupportDir
        capturedBundleId = bundleId
        capturedVersionName = versionName
        capturedVersionCode = versionCode
        capturedCommitSha = commitSha
        if (installed) return
        installed = true
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            val report = CrashCaptureStore.buildFormattedReport(
                bundleId = capturedBundleId,
                versionName = capturedVersionName,
                versionCode = capturedVersionCode,
                commitSha = capturedCommitSha,
                platformDetails = "JVM ${System.getProperty("os.name").orEmpty()}",
                threadLabel = "${thread.name} (prio=${thread.priority})",
                stackTrace = throwable.stackTraceToString()
            )
            CrashCaptureStore.writeCrashReportSynchronously(
                report = report,
                appSupportDir = capturedAppSupportDir
            )
            prev?.uncaughtException(thread, throwable)
        }
    }

    actual fun recordNativeException(
        name: String,
        reason: String,
        callStack: String
    ) {
        val report = CrashCaptureStore.buildFormattedReport(
            bundleId = capturedBundleId,
            versionName = capturedVersionName,
            versionCode = capturedVersionCode,
            commitSha = capturedCommitSha,
            platformDetails = "JVM",
            threadLabel = Thread.currentThread().name,
            stackTrace = "$name: $reason\n$callStack"
        )
        CrashCaptureStore.writeCrashReportSynchronously(
            report = report,
            appSupportDir = capturedAppSupportDir
        )
    }
}
