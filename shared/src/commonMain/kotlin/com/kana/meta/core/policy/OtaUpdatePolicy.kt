package com.kana.meta.core.policy

import androidx.compose.runtime.Immutable

@Immutable
data class OtaReleaseInfo(
    val versionName: String,
    val versionCode: Int,
    val displayVersion: String,
    val channel: String,
    val apkUrl: String,
    val sha256: String,
    val sizeBytes: Long,
    val publishedAt: String,
    val changelog: String,
    val ipaUrl: String = "",
    val altStoreSourceUrl: String = "",
    val minIosVersion: String = "16.0"
)

@Immutable
data class OtaManifest(
    val schemaVersion: Int,
    val applicationId: String,
    val minSdk: Int,
    val beta: OtaReleaseInfo?,
    val stable: OtaReleaseInfo?,
    val minIosVersion: String = "16.0"
)

object OtaUpdatePolicy {
    const val DEFAULT_MANIFEST_URL: String =
        "https://raw.githubusercontent.com/ntlinhkana/meta/main/update.json"
    const val DEFAULT_IOS_MANIFEST_URL: String =
        "https://raw.githubusercontent.com/ntlinhkana/meta/ios/update-ios.json"
    const val VERSION_CODE_BASE: Int = 100_000

    fun extractBuildNumber(versionCode: Int): Int {
        return if (versionCode >= VERSION_CODE_BASE) {
            versionCode - VERSION_CODE_BASE
        } else {
            versionCode
        }
    }

    fun versionCodeForBuild(buildNumber: Int): Int {
        return if (buildNumber >= VERSION_CODE_BASE) {
            buildNumber
        } else {
            VERSION_CODE_BASE + buildNumber
        }
    }

    fun formatDisplayVersion(versionName: String, versionCode: Int): String {
        val cleanBase = versionName.substringBefore('(').substringBefore('-').trim().ifEmpty { "1.0" }
        val displayBuild = extractBuildNumber(versionCode)
        return "$cleanBase($displayBuild)"
    }

    fun formatApkFileName(versionName: String, versionCode: Int): String {
        val cleanBase = versionName.substringBefore('(').substringBefore('-').trim().ifEmpty { "1.0" }
        val displayBuild = extractBuildNumber(versionCode)
        return "Meta_${cleanBase}_${displayBuild}.apk"
    }

    fun formatIpaFileName(versionName: String, versionCode: Int): String {
        val cleanBase = versionName.substringBefore('(').substringBefore('-').trim().ifEmpty { "1.0" }
        val displayBuild = extractBuildNumber(versionCode)
        return "Meta_iOS_${cleanBase}_${displayBuild}.ipa"
    }

    fun isStaleCachedApk(fileName: String, currentVersionCode: Int): Boolean {
        val parsed = Regex("_(\\d+)\\.apk$").find(fileName)?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?: return false
        val fileVersionCode = versionCodeForBuild(parsed)
        return fileVersionCode <= currentVersionCode
    }

    fun selectCandidate(
        manifest: OtaManifest,
        includeBeta: Boolean
    ): OtaReleaseInfo? {
        if (!includeBeta) {
            return manifest.stable
        }
        val beta = manifest.beta
        val stable = manifest.stable
        return when {
            beta == null -> stable
            stable == null -> beta
            beta.versionCode >= stable.versionCode -> beta
            else -> stable
        }
    }

    fun isUpdateAvailable(
        currentVersionCode: Int,
        deviceSdkInt: Int,
        manifest: OtaManifest,
        candidate: OtaReleaseInfo?
    ): Boolean {
        if (candidate == null) return false
        if (candidate.versionCode <= currentVersionCode) return false
        val downloadUrl = candidate.ipaUrl.ifBlank { candidate.apkUrl }
        if (downloadUrl.isBlank()) return false
        if (manifest.minSdk > 0 && deviceSdkInt < manifest.minSdk) return false
        return true
    }

    fun isPackageCompatibleForInPlaceUpdate(
        installedApplicationId: String,
        manifestApplicationId: String
    ): Boolean {
        if (manifestApplicationId.isBlank()) return true
        return installedApplicationId == manifestApplicationId
    }

    fun isSha256Valid(expectedHex: String, actualHex: String): Boolean {
        val expected = expectedHex.trim().lowercase()
        if (expected.isEmpty()) return true
        return expected == actualHex.trim().lowercase()
    }
}
