package com.kana.meta.core.policy

import org.json.JSONObject

object OtaUpdatePolicy {
    const val DEFAULT_MANIFEST_URL: String =
        "https://raw.githubusercontent.com/ntlinhkana/meta/main/update.json"
    const val VERSION_CODE_BASE: Int = OtaUpdateCoreEngine.VERSION_CODE_BASE
    const val VERSION_CODE_MINOR_STEP: Int = OtaUpdateCoreEngine.VERSION_CODE_MINOR_STEP

    fun baseCodeForVersion(versionName: String): Int {
        return OtaUpdateCoreEngine.baseCodeForVersion(versionName)
    }

    fun extractBuildNumber(versionCode: Int): Int {
        return OtaUpdateCoreEngine.extractBuildNumber(versionCode)
    }

    fun versionCodeForBuild(buildNumber: Int, versionName: String = "1.0"): Int {
        return OtaUpdateCoreEngine.versionCodeForBuild(buildNumber, versionName)
    }

    fun isValidCommitSha(rawSha: String?): Boolean {
        return OtaUpdateCoreEngine.isValidCommitSha(rawSha)
    }

    fun shortCommitSha(rawSha: String?): String {
        return OtaUpdateCoreEngine.shortCommitSha(rawSha)
    }

    fun formatDisplayVersion(versionName: String, versionCode: Int): String {
        return OtaUpdateCoreEngine.formatDisplayVersion(versionName, versionCode)
    }

    fun formatInstalledVersionLabel(
        versionName: String,
        versionCode: Int,
        isCelebi: Boolean = false
    ): String {
        return OtaUpdateCoreEngine.formatInstalledVersionLabel(versionName, versionCode, isCelebi)
    }

    fun formatApkFileName(
        versionName: String,
        versionCode: Int,
        commitSha: String = "",
        isCelebi: Boolean = false
    ): String {
        return OtaUpdateCoreEngine.formatApkFileName(versionName, versionCode, commitSha, isCelebi)
    }

    fun isAllowedOtaHost(rawHost: String?): Boolean {
        return OtaUpdateCoreEngine.isAllowedOtaHost(rawHost)
    }

    fun isSafeApkDownloadUrl(rawUrl: String?): Boolean {
        return OtaUpdateCoreEngine.isSafeApkDownloadUrl(rawUrl)
    }

    fun isAcceptableApkContentType(rawContentType: String?): Boolean {
        return OtaUpdateCoreEngine.isAcceptableApkContentType(rawContentType)
    }

    fun hasApkZipMagic(bytes: ByteArray, length: Int): Boolean {
        return OtaUpdateCoreEngine.hasApkZipMagic(bytes, length)
    }

    fun formatHttpErrorMessage(httpCode: Int, isManifest: Boolean): String {
        return OtaUpdateCoreEngine.formatHttpErrorMessage(httpCode, isManifest)
    }

    fun isStaleCachedApk(
        fileName: String,
        currentVersionCode: Int,
        currentCommitSha: String = ""
    ): Boolean {
        return OtaUpdateCoreEngine.isStaleCachedApk(fileName, currentVersionCode, currentCommitSha)
    }

    fun selectCandidate(
        manifest: OtaManifest,
        includeBeta: Boolean,
        isCelebi: Boolean = false
    ): OtaReleaseInfo? {
        return OtaUpdateCoreEngine.selectCandidate(manifest, includeBeta, isCelebi)
    }

    fun isUpdateAvailable(
        currentVersionCode: Int,
        deviceSdkInt: Int,
        manifest: OtaManifest,
        candidate: OtaReleaseInfo?,
        currentCommitSha: String = "",
        isCelebi: Boolean = false
    ): Boolean {
        return OtaUpdateCoreEngine.isUpdateAvailable(
            currentVersionCode = currentVersionCode,
            deviceSdkInt = deviceSdkInt,
            manifest = manifest,
            candidate = candidate,
            currentCommitSha = currentCommitSha,
            isCelebi = isCelebi
        )
    }

    fun isPackageCompatibleForInPlaceUpdate(
        installedApplicationId: String,
        manifestApplicationId: String
    ): Boolean {
        return OtaUpdateCoreEngine.isPackageCompatibleForInPlaceUpdate(
            installedApplicationId = installedApplicationId,
            manifestApplicationId = manifestApplicationId
        )
    }

    fun isSha256Valid(expectedHex: String, actualHex: String): Boolean {
        return OtaUpdateCoreEngine.isSha256Valid(expectedHex, actualHex)
    }

    fun parseManifestJson(rawJson: String): OtaManifest {
        val root = JSONObject(rawJson)
        val manifestCelebiMinSdk = root.optInt("celebiMinSdk", 34).coerceAtLeast(34)
        return OtaManifest(
            schemaVersion = root.optInt("schemaVersion", 1),
            applicationId = root.optString("applicationId", "com.kana.meta"),
            minSdk = root.optInt("minSdk", 28),
            beta = parseReleaseJson(root.optJSONObject("beta"), "beta", manifestCelebiMinSdk),
            stable = parseReleaseJson(root.optJSONObject("stable"), "stable", manifestCelebiMinSdk),
            celebiMinSdk = manifestCelebiMinSdk
        )
    }

    fun parseReleaseJson(
        obj: JSONObject?,
        defaultChannel: String,
        defaultCelebiMinSdk: Int = 34
    ): OtaReleaseInfo? {
        if (obj == null) return null
        val code = obj.optInt("versionCode", 0)
        val url = obj.optString("apkUrl").trim()
        val celebiUrl = obj.optString("celebiApkUrl").trim()
        if (code <= 0 || (url.isBlank() && celebiUrl.isBlank())) return null
        val name = obj.optString("versionName", "1.0").trim().ifEmpty { "1.0" }
        val display = obj.optString("displayVersion").trim()
            .ifEmpty { formatDisplayVersion(name, code) }
        val releaseCelebiMinSdk = obj.optInt("celebiMinSdk", defaultCelebiMinSdk)
            .coerceAtLeast(34)
        return OtaReleaseInfo(
            versionName = name,
            versionCode = code,
            displayVersion = display,
            channel = obj.optString("channel", defaultChannel).trim().ifEmpty { defaultChannel },
            apkUrl = url,
            sha256 = obj.optString("sha256").trim(),
            sizeBytes = obj.optLong("sizeBytes", 0L).coerceAtLeast(0L),
            publishedAt = obj.optString("publishedAt").trim(),
            changelog = obj.optString("changelog").trim(),
            commitSha = obj.optString("commitSha").trim(),
            commitTitle = obj.optString("commitTitle").trim(),
            commitTimestamp = obj.optString("commitTimestamp").trim(),
            celebiApkUrl = celebiUrl,
            celebiSha256 = obj.optString("celebiSha256").trim(),
            celebiSizeBytes = obj.optLong("celebiSizeBytes", 0L).coerceAtLeast(0L),
            celebiMinSdk = releaseCelebiMinSdk
        )
    }

    fun stripMarkdownLine(rawLine: String): String {
        return OtaUpdateCoreEngine.stripMarkdownLine(rawLine)
    }

    fun formatChangelogForDisplay(
        rawChangelog: String,
        commitTitle: String = ""
    ): OtaFormattedChangelog {
        return OtaUpdateCoreEngine.formatChangelogForDisplay(rawChangelog, commitTitle)
    }
}
