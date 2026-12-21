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
        val betaEligible = manifest.beta?.takeIf { it.hasArtifactFor(isCelebi) }
        val stableEligible = manifest.stable?.takeIf { it.hasArtifactFor(isCelebi) }
        val choice = NetworkFacade.selectOtaCandidateOrd(
            includeBeta,
            betaEligible != null,
            betaEligible?.versionCode ?: 0,
            stableEligible != null,
            stableEligible?.versionCode ?: 0
        )
        return when (choice) {
            1 -> stableEligible
            2 -> betaEligible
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
    ): Boolean {
        if (candidate == null || !candidate.hasArtifactFor(isCelebi)) return false
        val requiredMinSdk = if (isCelebi) {
            maxOf(manifest.celebiMinSdk, candidate.celebiMinSdk, 34)
        } else {
            manifest.minSdk
        }
        return NetworkFacade.isOtaUpdateAvailable(
            currentVersionCode,
            deviceSdkInt,
            requiredMinSdk,
            true,
            candidate.versionCode,
            candidate.channel,
            candidate.effectiveApkUrl(isCelebi),
            candidate.commitSha,
            currentCommitSha
        )
    }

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
