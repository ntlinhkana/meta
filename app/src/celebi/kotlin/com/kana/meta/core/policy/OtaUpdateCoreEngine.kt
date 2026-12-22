package com.kana.meta.core.policy

import com.kana.meta.scalacore.network.NetworkFacade

object OtaUpdateCoreEngine {
    const val VERSION_CODE_BASE: Int = 100_000
    const val VERSION_CODE_MINOR_STEP: Int = 10_000

    fun baseCodeForVersion(versionName: String): Int =
        NetworkFacade.baseCodeForVersion(versionName)

    fun extractBuildNumber(versionCode: Int): Int =
        NetworkFacade.extractBuildNumber(versionCode)

    fun versionCodeForBuild(buildNumber: Int, versionName: String = "1.0"): Int =
        NetworkFacade.versionCodeForBuild(buildNumber, versionName)

    fun isValidCommitSha(rawSha: String?): Boolean =
        NetworkFacade.isValidCommitSha(rawSha)

    fun shortCommitSha(rawSha: String?): String =
        NetworkFacade.shortCommitSha(rawSha)

    fun formatDisplayVersion(versionName: String, versionCode: Int): String =
        NetworkFacade.formatDisplayVersion(versionName, versionCode)

    fun formatInstalledVersionLabel(
        versionName: String,
        versionCode: Int,
        isCelebi: Boolean = false
    ): String = NetworkFacade.formatInstalledVersionLabel(versionName, versionCode, isCelebi)

    @JvmOverloads
    fun formatApkFileName(
        versionName: String,
        versionCode: Int,
        commitSha: String = "",
        isCelebi: Boolean = false
    ): String = NetworkFacade.formatApkFileName(versionName, versionCode, commitSha, isCelebi)

    fun isAllowedOtaHost(rawHost: String?): Boolean =
        NetworkFacade.isAllowedOtaHost(rawHost)

    fun isSafeApkDownloadUrl(rawUrl: String?): Boolean =
        NetworkFacade.isSafeApkDownloadUrl(rawUrl)

    fun isAcceptableApkContentType(rawContentType: String?): Boolean =
        NetworkFacade.isAcceptableApkContentType(rawContentType)

    fun hasApkZipMagic(bytes: ByteArray, length: Int): Boolean =
        NetworkFacade.hasApkZipMagic(bytes, length)

    fun formatHttpErrorMessage(httpCode: Int, isManifest: Boolean): String =
        NetworkFacade.formatOtaHttpErrorMessage(httpCode, isManifest)

    fun isStaleCachedApk(
        fileName: String,
        currentVersionCode: Int,
        currentCommitSha: String = ""
    ): Boolean = NetworkFacade.isStaleCachedApk(fileName, currentVersionCode, currentCommitSha)

    @JvmOverloads
    fun selectCandidate(
        manifest: OtaManifest,
        includeBeta: Boolean,
        isCelebi: Boolean = false
    ): OtaReleaseInfo? {
        val beta = manifest.beta
        val stable = manifest.stable
        val choice = NetworkFacade.selectOtaCandidateForVariantOrd(
            includeBeta,
            isCelebi,
            beta != null,
            beta?.versionCode ?: 0,
            beta?.apkUrl ?: "",
            beta?.sha256 ?: "",
            beta?.celebiApkUrl ?: "",
            beta?.celebiSha256 ?: "",
            stable != null,
            stable?.versionCode ?: 0,
            stable?.apkUrl ?: "",
            stable?.sha256 ?: "",
            stable?.celebiApkUrl ?: "",
            stable?.celebiSha256 ?: ""
        )
        return when (choice) {
            1 -> stable
            2 -> beta
            else -> null
        }
    }

    @JvmOverloads
    fun isUpdateAvailable(
        currentVersionCode: Int,
        deviceSdkInt: Int,
        manifest: OtaManifest,
        candidate: OtaReleaseInfo?,
        currentCommitSha: String = "",
        isCelebi: Boolean = false
    ): Boolean = NetworkFacade.isOtaUpdateAvailableForVariant(
        currentVersionCode,
        deviceSdkInt,
        manifest.minSdk,
        manifest.celebiMinSdk,
        candidate != null,
        candidate?.versionCode ?: 0,
        candidate?.channel ?: "",
        candidate?.apkUrl ?: "",
        candidate?.sha256 ?: "",
        candidate?.celebiApkUrl ?: "",
        candidate?.celebiSha256 ?: "",
        candidate?.celebiMinSdk ?: 0,
        candidate?.commitSha ?: "",
        currentCommitSha,
        isCelebi
    )

    fun isPackageCompatibleForInPlaceUpdate(
        installedApplicationId: String,
        manifestApplicationId: String
    ): Boolean = NetworkFacade.isPackageCompatibleForInPlaceUpdate(
        installedApplicationId,
        manifestApplicationId
    )

    fun isSha256Valid(expectedHex: String, actualHex: String): Boolean =
        NetworkFacade.isSha256Valid(expectedHex, actualHex)

    fun stripMarkdownLine(rawLine: String): String =
        NetworkFacade.stripOtaMarkdownLine(rawLine)

    fun formatChangelogForDisplay(
        rawChangelog: String,
        commitTitle: String = ""
    ): OtaFormattedChangelog {
        val dto = NetworkFacade.formatChangelogForDisplay(rawChangelog, commitTitle)
        return OtaFormattedChangelog(
            summaryBullets = dto.summaryBullets.asList(),
            fullLines = dto.fullLines.asList(),
            hasMoreDetails = dto.hasMoreDetails
        )
    }
}
