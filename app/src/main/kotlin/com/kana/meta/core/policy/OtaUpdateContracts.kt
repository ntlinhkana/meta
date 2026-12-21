package com.kana.meta.core.policy

import androidx.compose.runtime.Immutable

@Immutable
data class OtaReleaseInfo @JvmOverloads constructor(
    val versionName: String,
    val versionCode: Int,
    val displayVersion: String,
    val channel: String,
    val apkUrl: String,
    val sha256: String,
    val sizeBytes: Long,
    val publishedAt: String,
    val changelog: String,
    val commitSha: String = "",
    val commitTitle: String = "",
    val commitTimestamp: String = "",
    val celebiApkUrl: String = "",
    val celebiSha256: String = "",
    val celebiSizeBytes: Long = 0L,
    val celebiMinSdk: Int = 34
) {
    fun effectiveApkUrl(isCelebi: Boolean): String = if (isCelebi) celebiApkUrl else apkUrl

    fun effectiveSha256(isCelebi: Boolean): String = if (isCelebi) celebiSha256 else sha256

    fun effectiveSizeBytes(isCelebi: Boolean): Long = if (isCelebi) celebiSizeBytes else sizeBytes

    fun hasArtifactFor(isCelebi: Boolean): Boolean {
        val url = effectiveApkUrl(isCelebi).trim()
        if (url.isEmpty()) return false
        return if (isCelebi) effectiveSha256(true).trim().length == 64 else true
    }
}

@Immutable
data class OtaFormattedChangelog(
    val summaryBullets: List<String>,
    val fullLines: List<String>,
    val hasMoreDetails: Boolean
)

@Immutable
data class OtaManifest @JvmOverloads constructor(
    val schemaVersion: Int,
    val applicationId: String,
    val minSdk: Int,
    val beta: OtaReleaseInfo?,
    val stable: OtaReleaseInfo?,
    val celebiMinSdk: Int = 34
)
