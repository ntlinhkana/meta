package com.kana.meta.platform

import com.kana.meta.core.util.CrashCaptureStore
import okio.Path
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSThread
import kotlin.concurrent.Volatile
import kotlin.experimental.ExperimentalNativeApi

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

    @OptIn(ExperimentalNativeApi::class)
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
        setUnhandledExceptionHook { throwable ->
            val osVer = NSProcessInfo.processInfo.operatingSystemVersionString
            val threadDesc = if (NSThread.isMainThread) "main" else "worker"
            val stackText = runCatching { throwable.stackTraceToString() }
                .getOrElse { "${throwable::class.simpleName}: ${throwable.message}" }
            val report = CrashCaptureStore.buildFormattedReport(
                bundleId = capturedBundleId,
                versionName = capturedVersionName,
                versionCode = capturedVersionCode,
                commitSha = capturedCommitSha,
                platformDetails = "iOS $osVer (arm64)",
                threadLabel = threadDesc,
                stackTrace = stackText
            )
            CrashCaptureStore.writeCrashReportSynchronously(
                report = report,
                appSupportDir = capturedAppSupportDir
            )
            terminateWithUnhandledException(throwable)
        }
    }

    actual fun recordNativeException(
        name: String,
        reason: String,
        callStack: String
    ) {
        val osVer = NSProcessInfo.processInfo.operatingSystemVersionString
        val threadDesc = if (NSThread.isMainThread) "main (NSException)" else "worker (NSException)"
        val trace = buildString {
            appendLine("$name: $reason")
            append(callStack)
        }
        val report = CrashCaptureStore.buildFormattedReport(
            bundleId = capturedBundleId,
            versionName = capturedVersionName,
            versionCode = capturedVersionCode,
            commitSha = capturedCommitSha,
            platformDetails = "iOS $osVer (arm64)",
            threadLabel = threadDesc,
            stackTrace = trace
        )
        CrashCaptureStore.writeCrashReportSynchronously(
            report = report,
            appSupportDir = capturedAppSupportDir
        )
    }
}
