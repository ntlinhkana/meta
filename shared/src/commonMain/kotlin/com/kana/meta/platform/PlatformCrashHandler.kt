package com.kana.meta.platform

import com.kana.meta.core.util.CrashCaptureStore
import com.kana.meta.data.update.AppBuildInfo
import okio.Path

expect object PlatformCrashHandler {
    fun install(
        appSupportDir: Path,
        bundleId: String,
        versionName: String,
        versionCode: Int,
        commitSha: String
    )

    fun recordNativeException(
        name: String,
        reason: String,
        callStack: String
    )
}

fun installMetaCrashHandler(
    appSupportDir: Path = PlatformPaths.appSupportDir
) {
    PlatformCrashHandler.install(
        appSupportDir = appSupportDir,
        bundleId = AppBuildInfo.APPLICATION_ID,
        versionName = AppBuildInfo.VERSION_NAME,
        versionCode = AppBuildInfo.VERSION_CODE,
        commitSha = AppBuildInfo.GIT_COMMIT_SHA
    )
}
