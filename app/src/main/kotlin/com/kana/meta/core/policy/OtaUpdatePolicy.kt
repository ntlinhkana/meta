package com.kana.meta.core.policy

import androidx.compose.runtime.Immutable
import org.json.JSONObject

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

object OtaUpdatePolicy {
    const val DEFAULT_MANIFEST_URL: String =
        "https://raw.githubusercontent.com/ntlinhkana/meta/main/update.json"
    const val VERSION_CODE_BASE: Int = 100_000
    const val VERSION_CODE_MINOR_STEP: Int = 10_000
    private val SEMVER_BASE_REGEX = Regex("^(\\d+)\\.(\\d+)")
    private val APK_VERSION_AND_SHA_REGEX =
        Regex("^Meta_(\\d+\\.\\d+(?:\\.\\d+)?|beta)(?:_(\\d+))?(?:_([0-9a-fA-F]{6,12}))?\\.apk$")
    private val VALID_COMMIT_SHA_REGEX = Regex("^[0-9a-fA-F]{7,40}$")
    private val UNSAFE_VERSION_CHARS_REGEX = Regex("[^A-Za-z0-9._-]")
    private val ALLOWED_OTA_HOSTS = setOf(
        "github.com",
        "raw.githubusercontent.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com"
    )
    private val COMMIT_SHA_PREFIX_REGEX = Regex("^\\[[0-9a-fA-F]{6,12}\\]\\s*")
    private val HEADING_PREFIX_REGEX = Regex("^#{1,6}\\s*")
    private val BULLET_PREFIX_REGEX = Regex("^(?:[•\\-*+]\\s+)+")
    private val CONVENTIONAL_PREFIX_REGEX =
        Regex("^(?:feat|fix|perf|refactor|docs|chore|ci|build|style|test)(?:\\([^)]*\\))?!?:\\s*", RegexOption.IGNORE_CASE)
    private val MULTI_SPACE_REGEX = Regex("\\s+")
    private val TECHNICAL_DETAIL_PREFIX_REGEX = Regex("^(?:Before|After)\\s*:", RegexOption.IGNORE_CASE)
    private val MAX_SUMMARY_BULLETS: Int = 5
    private val MAX_SUMMARY_BULLET_CHARS: Int = 150
    private val REJECTED_APK_CONTENT_TYPES = listOf(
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
        val cleanBase = stripVersionDecorators(versionName)
        val displayBuild = extractBuildNumber(versionCode)
        return if (displayBuild == 0) cleanBase else "$cleanBase($displayBuild)"
    }

    fun formatInstalledVersionLabel(
        versionName: String,
        versionCode: Int,
        isCelebi: Boolean = false
    ): String {
        val cleanBase = stripVersionDecorators(versionName)
        val buildNumber = extractBuildNumber(versionCode)
        val baseLabel = if (buildNumber == 0) cleanBase else "$cleanBase($buildNumber) Beta"
        return if (isCelebi) "$baseLabel · Celebi" else baseLabel
    }

    private fun stripVersionDecorators(versionName: String): String {
        var clean = versionName.trim()
        while (clean.endsWith(" Beta", ignoreCase = true)) {
            clean = clean.dropLast(5).trimEnd()
        }
        clean = clean.substringBefore('(').substringBefore('-').trim()
        while (clean.endsWith(" Beta", ignoreCase = true)) {
            clean = clean.dropLast(5).trimEnd()
        }
        return clean.ifEmpty { "1.0" }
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

    fun isAllowedOtaHost(rawHost: String?): Boolean {
        val host = rawHost?.trim()?.lowercase().orEmpty()
        return host.isNotEmpty() && host in ALLOWED_OTA_HOSTS
    }

    fun isSafeApkDownloadUrl(rawUrl: String?): Boolean {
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
        return cleanPath.endsWith(".apk", ignoreCase = true)
    }

    fun isAcceptableApkContentType(rawContentType: String?): Boolean {
        val normalized = rawContentType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        if (normalized.isEmpty()) return true
        for (rejected in REJECTED_APK_CONTENT_TYPES) {
            if (normalized == rejected || normalized.startsWith("$rejected+")) {
                return false
            }
        }
        return true
    }

    fun hasApkZipMagic(bytes: ByteArray, length: Int): Boolean {
        if (length < 4) return false
        return bytes[0] == 0x50.toByte() &&
            bytes[1] == 0x4B.toByte() &&
            bytes[2] == 0x03.toByte() &&
            bytes[3] == 0x04.toByte()
    }

    fun formatHttpErrorMessage(httpCode: Int, isManifest: Boolean): String {
        return when {
            isManifest && httpCode == 404 -> "Update manifest not found (HTTP 404)"
            isManifest -> "Manifest request failed (HTTP $httpCode)"
            httpCode == 404 -> "Update APK not found on server (HTTP 404)"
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
        val rawGroup2 = match.groupValues.getOrNull(2).orEmpty().trim()
        val rawGroup3 = match.groupValues.getOrNull(3).orEmpty().trim()
        val group2IsCommitSha = rawGroup2.length >= 6 && rawGroup3.isEmpty()
        val buildPart = if (group2IsCommitSha) 0 else (rawGroup2.toIntOrNull() ?: 0)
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
        if (!isSafeApkDownloadUrl(candidate.apkUrl)) return false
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
        return installedApplicationId == manifestApplicationId
    }

    fun isSha256Valid(expectedHex: String, actualHex: String): Boolean {
        val expected = expectedHex.trim()
        val actual = actualHex.trim()
        if (expected.length != 64 || actual.length != 64) return false
        var invalid = 0
        var diff = 0
        for (i in 0 until 64) {
            val e = asciiHexDigitLower(expected[i])
            val a = asciiHexDigitLower(actual[i])
            if (e < 0 || a < 0) invalid = 1
            diff = diff or (e xor a)
        }
        return invalid == 0 && diff == 0
    }

    private fun asciiHexDigitLower(ch: Char): Int {
        return when (ch) {
            in '0'..'9' -> ch.code - '0'.code
            in 'a'..'f' -> ch.code - 'a'.code + 10
            in 'A'..'F' -> ch.code - 'A'.code + 10
            else -> -1
        }
    }

    fun parseManifestJson(rawJson: String): OtaManifest {
        val root = JSONObject(rawJson)
        return OtaManifest(
            schemaVersion = root.optInt("schemaVersion", 1),
            applicationId = root.optString("applicationId", "com.kana.meta"),
            minSdk = root.optInt("minSdk", 28),
            beta = parseReleaseJson(root.optJSONObject("beta"), "beta"),
            stable = parseReleaseJson(root.optJSONObject("stable"), "stable")
        )
    }

    fun parseReleaseJson(obj: JSONObject?, defaultChannel: String): OtaReleaseInfo? {
        if (obj == null) return null
        val code = obj.optInt("versionCode", 0)
        val url = obj.optString("apkUrl").trim()
        if (code <= 0 || url.isBlank()) return null
        val name = obj.optString("versionName", "1.0").trim().ifEmpty { "1.0" }
        val display = obj.optString("displayVersion").trim()
            .ifEmpty { formatDisplayVersion(name, code) }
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
            commitTimestamp = obj.optString("commitTimestamp").trim()
        )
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
