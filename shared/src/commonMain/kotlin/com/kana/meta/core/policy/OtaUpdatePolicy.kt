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
    val minIosVersion: String = "16.0",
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
    val stable: OtaReleaseInfo?,
    val minIosVersion: String = "16.0"
)

object OtaUpdatePolicy {
    const val DEFAULT_MANIFEST_URL: String =
        "https://raw.githubusercontent.com/ntlinhkana/meta/main/update.json"
    const val DEFAULT_IOS_MANIFEST_URL: String =
        "https://raw.githubusercontent.com/ntlinhkana/meta/ios/update-ios.json"
    const val VERSION_CODE_BASE: Int = 100_000
    const val VERSION_CODE_MINOR_STEP: Int = 10_000

    private val SEMVER_BASE_REGEX = Regex("^(\\d+)\\.(\\d+)")
    private val APK_VERSION_AND_SHA_REGEX =
        Regex("^Meta_(\\d+\\.\\d+(?:\\.\\d+)?|beta)(?:_(\\d+))?(?:_([0-9a-fA-F]{6,12}))?\\.apk$")
    private val IPA_VERSION_AND_SHA_REGEX =
        Regex("^Meta_iOS_(?:(beta)_)?(\\d+\\.\\d+(?:\\.\\d+)?)(?:_(\\d+))?(?:_([0-9a-fA-F]{6,12}))?\\.ipa$")
    private val VALID_COMMIT_SHA_REGEX = Regex("^[0-9a-fA-F]{7,40}$")
    private val UNSAFE_VERSION_CHARS_REGEX = Regex("[^A-Za-z0-9._-]")
    private val ALLOWED_OTA_HOSTS = setOf(
        "github.com",
        "raw.githubusercontent.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com"
    )
    private val COMMIT_SHA_PREFIX_REGEX = Regex("^\\[[0-9a-fA-F]{6,12}]\\s*")
    private val HEADING_PREFIX_REGEX = Regex("^#{1,6}\\s*")
    private val BULLET_PREFIX_REGEX = Regex("^(?:[•\\-*+]\\s+)+")
    private val CONVENTIONAL_PREFIX_REGEX =
        Regex("^(?:feat|fix|perf|refactor|docs|chore|ci|build|style|test)(?:\\([^)]*\\))?!?:\\s*", RegexOption.IGNORE_CASE)
    private val MULTI_SPACE_REGEX = Regex("\\s+")
    private val TECHNICAL_DETAIL_PREFIX_REGEX = Regex("^(?:Before|After)\\s*:", RegexOption.IGNORE_CASE)
    private const val MAX_SUMMARY_BULLETS: Int = 5
    private const val MAX_SUMMARY_BULLET_CHARS: Int = 150
    private val REJECTED_PACKAGE_CONTENT_TYPES = listOf(
        "text/html",
        "text/plain",
        "text/xml",
        "application/json",
        "application/xml",
        "application/xhtml+xml"
    )

    fun baseCodeForVersion(versionName: String): Int {
        val clean = versionName.substringBefore('(').substringBefore('-').trim()
        val match = SEMVER_BASE_REGEX.find(clean) ?: return VERSION_CODE_BASE
        val major = match.groupValues[1].toIntOrNull() ?: 1
        val minor = match.groupValues[2].toIntOrNull() ?: 0
        return (major * VERSION_CODE_BASE) + (minor * VERSION_CODE_MINOR_STEP)
    }

    fun extractBuildNumber(versionCode: Int): Int {
        return if (versionCode >= VERSION_CODE_BASE) {
            versionCode % VERSION_CODE_MINOR_STEP
        } else {
            versionCode
        }
    }

    fun versionCodeForBuild(buildNumber: Int, versionName: String = "1.0"): Int {
        return if (buildNumber >= VERSION_CODE_BASE) {
            buildNumber
        } else {
            baseCodeForVersion(versionName) + buildNumber
        }
    }

    fun isValidCommitSha(rawSha: String?): Boolean {
        val trimmed = rawSha?.trim().orEmpty()
        return VALID_COMMIT_SHA_REGEX.matches(trimmed)
    }

    fun shortCommitSha(rawSha: String?): String {
        val trimmed = rawSha?.trim().orEmpty()
        return if (isValidCommitSha(trimmed)) trimmed.take(7).lowercase() else ""
    }

    fun formatDisplayVersion(versionName: String, versionCode: Int): String {
        val cleanBase = versionName.substringBefore('(').substringBefore('-').trim().ifEmpty { "1.1" }
        val displayBuild = extractBuildNumber(versionCode)
        return if (displayBuild == 0) cleanBase else "$cleanBase($displayBuild)"
    }

    fun formatApkFileName(
        versionName: String,
        versionCode: Int,
        commitSha: String = ""
    ): String {
        val rawBase = versionName.substringBefore('(').substringBefore('-').trim()
        val cleanBase = UNSAFE_VERSION_CHARS_REGEX.replace(rawBase, "").ifEmpty { "1.0" }
        val displayBuild = extractBuildNumber(versionCode)
        val shortSha = shortCommitSha(commitSha)
        return when {
            shortSha.isNotEmpty() && displayBuild == 0 -> "Meta_${cleanBase}_${shortSha}.apk"
            shortSha.isNotEmpty() -> "Meta_${cleanBase}_${displayBuild}_${shortSha}.apk"
            displayBuild == 0 -> "Meta_${cleanBase}.apk"
            else -> "Meta_${cleanBase}_${displayBuild}.apk"
        }
    }

    fun formatIpaFileName(
        versionName: String,
        versionCode: Int,
        commitSha: String = ""
    ): String {
        val rawBase = versionName.substringBefore('(').substringBefore('-').trim()
        val cleanBase = UNSAFE_VERSION_CHARS_REGEX.replace(rawBase, "").ifEmpty { "1.1" }
        val displayBuild = extractBuildNumber(versionCode)
        val shortSha = shortCommitSha(commitSha)
        return when {
            shortSha.isNotEmpty() && displayBuild == 0 -> "Meta_iOS_${cleanBase}_${shortSha}.ipa"
            shortSha.isNotEmpty() -> "Meta_iOS_${cleanBase}_${displayBuild}_${shortSha}.ipa"
            displayBuild == 0 -> "Meta_iOS_${cleanBase}.ipa"
            else -> "Meta_iOS_${cleanBase}_${displayBuild}.ipa"
        }
    }

    fun isSafeDownloadUrl(
        rawUrl: String?,
        allowedExtensions: List<String> = listOf(".ipa", ".apk")
    ): Boolean {
        val trimmed = rawUrl?.trim().orEmpty()
        if (!trimmed.startsWith("https://")) return false
        for (i in trimmed.indices) {
            val c = trimmed[i]
            if (c.isWhitespace() || c == '(' || c == ')') return false
        }
        val afterScheme = trimmed.substring(8)
        val slashIdx = afterScheme.indexOf('/')
        if (slashIdx <= 0 || slashIdx >= afterScheme.length - 1) return false
        val host = afterScheme.substring(0, slashIdx).lowercase()
        val path = afterScheme.substring(slashIdx)
        if (!isAllowedOtaHost(host)) return false
        val cleanPath = path.substringBefore('?').substringBefore('#')
        return allowedExtensions.any { ext -> cleanPath.endsWith(ext, ignoreCase = true) }
    }

    fun isAllowedOtaHost(rawHost: String?): Boolean {
        val normalized = rawHost?.trim()?.lowercase().orEmpty()
        return normalized.isNotEmpty() && normalized in ALLOWED_OTA_HOSTS
    }

    fun isSafeIpaDownloadUrl(rawUrl: String?): Boolean = isSafeDownloadUrl(rawUrl, listOf(".ipa"))

    fun isSafeApkDownloadUrl(rawUrl: String?): Boolean = isSafeDownloadUrl(rawUrl, listOf(".apk"))

    fun isAcceptablePackageContentType(rawContentType: String?): Boolean {
        val normalized = rawContentType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        if (normalized.isEmpty()) return true
        for (rejected in REJECTED_PACKAGE_CONTENT_TYPES) {
            if (normalized == rejected || normalized.startsWith("$rejected+")) {
                return false
            }
        }
        return true
    }

    fun hasPackageZipMagic(bytes: ByteArray, length: Int): Boolean {
        if (length < 4 || bytes.size < 4) return false
        return bytes[0] == 0x50.toByte() &&
            bytes[1] == 0x4B.toByte() &&
            bytes[2] == 0x03.toByte() &&
            bytes[3] == 0x04.toByte()
    }

    fun formatHttpErrorMessage(httpCode: Int, isManifest: Boolean, packageLabel: String = "IPA"): String {
        return when {
            isManifest && httpCode == 404 -> "Update manifest not found (HTTP 404)"
            isManifest -> "Manifest request failed (HTTP $httpCode)"
            httpCode == 404 -> "Update $packageLabel not found on server (HTTP 404)"
            else -> "Download failed (HTTP $httpCode)"
        }
    }

    fun isStaleCachedApk(
        fileName: String,
        currentVersionCode: Int,
        currentCommitSha: String = ""
    ): Boolean {
        val match = APK_VERSION_AND_SHA_REGEX.find(fileName) ?: return false
        val versionPart = match.groupValues.getOrNull(1).orEmpty()
        val rawGroup2 = match.groupValues.getOrNull(2).orEmpty()
        val rawGroup3 = match.groupValues.getOrNull(3).orEmpty().trim()
        val group2IsCommitSha = rawGroup2.length >= 6 && rawGroup3.isEmpty()
        val buildPart = if (group2IsCommitSha) 0 else rawGroup2.toIntOrNull() ?: 0
        val fileVersionCode = if (versionPart.equals("beta", ignoreCase = true)) {
            versionCodeForBuild(buildPart, "1.0")
        } else {
            versionCodeForBuild(buildPart, versionPart)
        }
        if (fileVersionCode < currentVersionCode) return true
        if (fileVersionCode > currentVersionCode) return false
        val fileSha = if (group2IsCommitSha) rawGroup2 else rawGroup3
        if (fileSha.isEmpty()) return true
        val installedShort = shortCommitSha(currentCommitSha)
        if (installedShort.isEmpty()) return true
        return fileSha.take(7).equals(installedShort, ignoreCase = true)
    }

    fun isStaleCachedIpa(
        fileName: String,
        currentVersionCode: Int,
        currentCommitSha: String = ""
    ): Boolean {
        val match = IPA_VERSION_AND_SHA_REGEX.find(fileName) ?: return false
        val versionPart = match.groupValues.getOrNull(2).orEmpty()
        val rawGroup3 = match.groupValues.getOrNull(3).orEmpty()
        val rawGroup4 = match.groupValues.getOrNull(4).orEmpty().trim()
        val group3IsCommitSha = rawGroup3.length >= 6 && rawGroup4.isEmpty()
        val buildPart = if (group3IsCommitSha) 0 else rawGroup3.toIntOrNull() ?: 0
        val fileVersionCode = versionCodeForBuild(buildPart, versionPart)
        if (fileVersionCode < currentVersionCode) return true
        if (fileVersionCode > currentVersionCode) return false
        val fileSha = if (group3IsCommitSha) rawGroup3 else rawGroup4
        if (fileSha.isEmpty()) return true
        val installedShort = shortCommitSha(currentCommitSha)
        if (installedShort.isEmpty()) return true
        return fileSha.take(7).equals(installedShort, ignoreCase = true)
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
        candidate: OtaReleaseInfo?,
        currentCommitSha: String = ""
    ): Boolean {
        if (candidate == null) return false
        val downloadUrl = candidate.ipaUrl.ifBlank { candidate.apkUrl }
        if (!isSafeDownloadUrl(downloadUrl)) return false
        if (manifest.minSdk > 0 && deviceSdkInt < manifest.minSdk) return false
        val candShort = shortCommitSha(candidate.commitSha)
        val curShort = shortCommitSha(currentCommitSha)
        if (candidate.channel.equals("beta", ignoreCase = true) &&
            candShort.isNotEmpty() &&
            curShort.isNotEmpty() &&
            candShort == curShort
        ) {
            return false
        }
        if (candidate.versionCode > currentVersionCode) return true
        if (candidate.channel.equals("beta", ignoreCase = true) &&
            candidate.versionCode == currentVersionCode
        ) {
            if (candShort.isNotEmpty() && curShort.isNotEmpty() && candShort != curShort) {
                return true
            }
        }
        return false
    }

    fun isPackageCompatibleForInPlaceUpdate(
        installedApplicationId: String,
        manifestApplicationId: String
    ): Boolean {
        if (manifestApplicationId.isBlank()) return true
        if (installedApplicationId == manifestApplicationId) return true
        val prefix = "$manifestApplicationId."
        if (installedApplicationId.startsWith(prefix)) {
            val suffix = installedApplicationId.substring(prefix.length)
            if (suffix.length == 10 && suffix.all { it in 'A'..'Z' || it in '0'..'9' }) {
                return true
            }
        }
        return false
    }

    private fun isHexChar(c: Char): Boolean {
        return c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'
    }

    private fun hexNibble(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }

    fun isSha256Valid(expectedHex: String, actualHex: String): Boolean {
        val expected = expectedHex.trim()
        val actual = actualHex.trim()
        if (expected.length != 64 || actual.length != 64) return false
        var diff = 0
        for (i in 0 until 64) {
            val eChar = expected[i]
            val aChar = actual[i]
            if (!isHexChar(eChar) || !isHexChar(aChar)) return false
            diff = diff or (hexNibble(eChar) xor hexNibble(aChar))
        }
        return diff == 0
    }

    fun stripMarkdownLine(rawLine: String): String {
        var text = rawLine.trim()
        if (text.isEmpty()) return ""
        text = COMMIT_SHA_PREFIX_REGEX.replaceFirst(text, "")
        text = HEADING_PREFIX_REGEX.replaceFirst(text, "")
        text = BULLET_PREFIX_REGEX.replaceFirst(text, "")
        text = CONVENTIONAL_PREFIX_REGEX.replaceFirst(text, "")
        text = text.replace("`", "")
            .replace("**", "")
            .replace("__", "")
            .replace("*", "")
        text = MULTI_SPACE_REGEX.replace(text, " ").trim()
        return text
    }

    fun formatChangelogForDisplay(
        rawChangelog: String,
        commitTitle: String = ""
    ): OtaFormattedChangelog {
        val rawLines = rawChangelog.replace("\r\n", "\n").split('\n')
        val fullLines = ArrayList<String>(rawLines.size.coerceAtMost(24))
        val seenFull = LinkedHashSet<String>()
        val summaryCandidates = ArrayList<String>(MAX_SUMMARY_BULLETS + 2)
        val seenSummary = LinkedHashSet<String>()

        for (raw in rawLines) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed == "---") continue
            val cleaned = stripMarkdownLine(trimmed)
            if (cleaned.isEmpty()) continue
            val lowerKey = cleaned.lowercase()
            if (seenFull.add(lowerKey)) {
                fullLines.add(cleaned)
            }
            val isExplicitSummaryLine = trimmed.startsWith("•") ||
                COMMIT_SHA_PREFIX_REGEX.containsMatchIn(trimmed) ||
                HEADING_PREFIX_REGEX.containsMatchIn(trimmed)
            val isTechnicalDetail = TECHNICAL_DETAIL_PREFIX_REGEX.containsMatchIn(cleaned)
            if (isExplicitSummaryLine && !isTechnicalDetail && seenSummary.add(lowerKey)) {
                summaryCandidates.add(cleaned)
            }
        }

        if (summaryCandidates.isEmpty()) {
            for (line in fullLines) {
                if (!TECHNICAL_DETAIL_PREFIX_REGEX.containsMatchIn(line) && seenSummary.add(line.lowercase())) {
                    summaryCandidates.add(line)
                    if (summaryCandidates.size >= MAX_SUMMARY_BULLETS) break
                }
            }
        }
        if (summaryCandidates.isEmpty()) {
            val fallbackTitle = stripMarkdownLine(commitTitle)
            if (fallbackTitle.isNotEmpty()) {
                summaryCandidates.add(fallbackTitle)
                if (fullLines.isEmpty()) fullLines.add(fallbackTitle)
            }
        }

        var truncatedAny = false
        val summaryBullets = summaryCandidates
            .take(MAX_SUMMARY_BULLETS)
            .map { line ->
                if (line.length > MAX_SUMMARY_BULLET_CHARS) {
                    truncatedAny = true
                    line.take(MAX_SUMMARY_BULLET_CHARS - 1).trimEnd() + "…"
                } else {
                    line
                }
            }

        val hasMoreDetails = fullLines.size > summaryBullets.size || truncatedAny
        return OtaFormattedChangelog(
            summaryBullets = summaryBullets,
            fullLines = fullLines,
            hasMoreDetails = hasMoreDetails
        )
    }
}
