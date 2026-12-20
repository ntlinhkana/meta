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
    val commitSha: String = "",
    val commitTitle: String = "",
    val commitTimestamp: String = ""
)

@Immutable
data class OtaFormattedChangelog(
    val summaryBullets: List<String>,
    val fullLines: List<String>,
    val hasMoreDetails: Boolean
)

@Immutable
data class OtaManifest(
    val schemaVersion: Int,
    val applicationId: String,
    val minSdk: Int,
    val beta: OtaReleaseInfo?,
    val stable: OtaReleaseInfo?
)
