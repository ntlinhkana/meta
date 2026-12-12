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
    val changelog: String
)

@Immutable
data class OtaManifest(
    val schemaVersion: Int,
    val applicationId: String,
    val minSdk: Int,
    val beta: OtaReleaseInfo?,
    val stable: OtaReleaseInfo?
)

object OtaUpdatePolicy {
    const val DEFAULT_MANIFEST_URL: String =
        "https://raw.githubusercontent.com/ntlinhkana/meta/main/update.json"

    fun formatDisplayVersion(versionName: String, versionCode: Int): String {
        val cleanBase = versionName.substringBefore('(').substringBefore('-').trim().ifEmpty { "1.0" }
        return "$cleanBase($versionCode)"
    }

    fun formatApkFileName(versionName: String, versionCode: Int): String {
        val cleanBase = versionName.substringBefore('(').substringBefore('-').trim().ifEmpty { "1.0" }
        return "Meta_${cleanBase}_${versionCode}.apk"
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
        if (candidate.apkUrl.isBlank()) return false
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
