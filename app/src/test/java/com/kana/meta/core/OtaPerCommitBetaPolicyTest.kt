package com.kana.meta.core

import com.kana.meta.core.policy.OtaManifest
import com.kana.meta.core.policy.OtaReleaseInfo
import com.kana.meta.core.policy.OtaUpdatePolicy
import com.kana.meta.data.prefs.SettingsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class OtaPerCommitBetaPolicyTest {

    @Test
    fun betaChannelDefaultsToOff() {
        assertFalse(SettingsStore.DEFAULT_RECEIVE_BETA_UPDATES)
        val settingsFile = listOf(
            File("src/main/java/com/kana/meta/data/prefs/SettingsStore.kt"),
            File("app/src/main/java/com/kana/meta/data/prefs/SettingsStore.kt")
        ).firstOrNull { it.isFile } ?: error("SettingsStore.kt not found")
        val src = settingsFile.readText()
        assertTrue(
            "SettingsStore must default receiveBetaUpdates to DEFAULT_RECEIVE_BETA_UPDATES (false)",
            src.contains("receiveBetaUpdates = readBooleanFrom(all, KEY_BETA_UPDATES, DEFAULT_RECEIVE_BETA_UPDATES)")
        )
    }

    @Test
    fun betaOffIgnoresBetaCommitsWhileBetaOnTriggersOnVersionOrCommitShaChange() {
        val stable = OtaReleaseInfo(
            versionName = "1.0",
            versionCode = 100013,
            displayVersion = "1.0(13)",
            channel = "stable",
            apkUrl = "https://github.com/ntlinhkana/meta/releases/download/v1.0-13/Meta_1.0_13.apk",
            sha256 = "0".repeat(64),
            sizeBytes = 12_000_000L,
            publishedAt = "2026-12-14T00:00:00Z",
            changelog = "Official stable 1.0(13)",
            commitSha = "111aaaa"
        )
        val betaSameVersionNewCommit = OtaReleaseInfo(
            versionName = "1.0",
            versionCode = 100013,
            displayVersion = "1.0(13)",
            channel = "beta",
            apkUrl = "https://github.com/ntlinhkana/meta/releases/download/beta-latest/Meta_beta_13_f4e5d6c.apk",
            sha256 = "1".repeat(64),
            sizeBytes = 12_500_000L,
            publishedAt = "2026-12-14T09:00:00Z",
            changelog = "[f4e5d6c] Add direct 5/6-digit gallery code jump\n\nDetailed paragraph.",
            commitSha = "f4e5d6c",
            commitTitle = "Add direct 5/6-digit gallery code jump",
            commitTimestamp = "2026-12-14T09:00:00Z"
        )
        val manifest = OtaManifest(
            schemaVersion = 1,
            applicationId = "com.kana.meta",
            minSdk = 28,
            beta = betaSameVersionNewCommit,
            stable = stable
        )

        val stableCandidate = OtaUpdatePolicy.selectCandidate(manifest, includeBeta = false)
        assertEquals(stable, stableCandidate)
        assertFalse(
            OtaUpdatePolicy.isUpdateAvailable(
                currentVersionCode = 100013,
                deviceSdkInt = 35,
                manifest = manifest,
                candidate = stableCandidate,
                currentCommitSha = "a1b2c3d"
            )
        )

        val betaCandidate = OtaUpdatePolicy.selectCandidate(manifest, includeBeta = true)
        assertEquals(betaSameVersionNewCommit, betaCandidate)
        assertTrue(
            OtaUpdatePolicy.isUpdateAvailable(
                currentVersionCode = 100013,
                deviceSdkInt = 35,
                manifest = manifest,
                candidate = betaCandidate,
                currentCommitSha = "a1b2c3d"
            )
        )
        assertFalse(
            OtaUpdatePolicy.isUpdateAvailable(
                currentVersionCode = 100013,
                deviceSdkInt = 35,
                manifest = manifest,
                candidate = betaCandidate,
                currentCommitSha = "f4e5d6c"
            )
        )
        assertFalse(
            OtaUpdatePolicy.isUpdateAvailable(
                currentVersionCode = 100013,
                deviceSdkInt = 35,
                manifest = manifest,
                candidate = betaCandidate,
                currentCommitSha = "F4E5D6C99999"
            )
        )
        assertFalse(
            OtaUpdatePolicy.isUpdateAvailable(
                currentVersionCode = 100013,
                deviceSdkInt = 35,
                manifest = manifest,
                candidate = betaCandidate,
                currentCommitSha = "local"
            )
        )
        assertTrue(
            OtaUpdatePolicy.isUpdateAvailable(
                currentVersionCode = 100012,
                deviceSdkInt = 35,
                manifest = manifest,
                candidate = betaCandidate,
                currentCommitSha = "local"
            )
        )
    }

    @Test
    fun shaIsolatedCachedApkFilenamesAndStaleCleanupWorkAcrossCommits() {
        assertEquals("Meta_1.0_14.apk", OtaUpdatePolicy.formatApkFileName("1.0", 100014))
        assertEquals("Meta_1.0_14_a1b2c3d.apk", OtaUpdatePolicy.formatApkFileName("1.0", 100014, "A1B2C3D999"))
        assertEquals("Meta_1.0_14.apk", OtaUpdatePolicy.formatApkFileName("1.0", 100014, "local"))

        assertTrue(OtaUpdatePolicy.isStaleCachedApk("Meta_1.0_13_a1b2c3d.apk", 100014, "f4e5d6c"))
        assertTrue(OtaUpdatePolicy.isStaleCachedApk("Meta_1.0_14_f4e5d6c.apk", 100014, "f4e5d6c"))
        assertTrue(OtaUpdatePolicy.isStaleCachedApk("Meta_beta_14_f4e5d6c.apk", 100014, "f4e5d6c"))
        assertFalse(OtaUpdatePolicy.isStaleCachedApk("Meta_1.0_14_a1b2c3d.apk", 100014, "f4e5d6c"))
        assertFalse(OtaUpdatePolicy.isStaleCachedApk("Meta_beta_14_a1b2c3d.apk", 100014, "f4e5d6c"))
        assertFalse(OtaUpdatePolicy.isStaleCachedApk("Meta_1.0_15_a1b2c3d.apk", 100014, "f4e5d6c"))
    }

    @Test
    fun manifestJsonParserPreservesCommitMetadataAndMultilineChangelog() {
        val raw = """
            {
              "schemaVersion": 1,
              "applicationId": "com.kana.meta",
              "minSdk": 28,
              "beta": {
                "versionName": "1.0",
                "buildNumber": 14,
                "versionCode": 100014,
                "displayVersion": "1.0(14)",
                "channel": "beta",
                "commitSha": "68af3f1",
                "commitTitle": "Add native multi-corpus gallery fuzzy search",
                "commitTimestamp": "2026-12-14T08:52:10Z",
                "apkUrl": "https://github.com/ntlinhkana/meta/releases/download/beta-latest/Meta_beta_14_68af3f1.apk",
                "sha256": "${"a".repeat(64)}",
                "sizeBytes": 12345678,
                "publishedAt": "2026-12-14T08:55:00Z",
                "changelog": "[68af3f1] Add native multi-corpus gallery fuzzy search\n\n- Paragraph one\n- Paragraph two"
              },
              "stable": {
                "versionName": "1.0",
                "buildNumber": 11,
                "versionCode": 100011,
                "displayVersion": "1.0(11)",
                "channel": "stable",
                "apkUrl": "https://github.com/ntlinhkana/meta/releases/download/1.0/Meta_1.0_11.apk",
                "sha256": "${"b".repeat(64)}",
                "sizeBytes": 10991341,
                "publishedAt": "2026-12-12T07:44:01Z",
                "changelog": "Meta 1.0(11) baseline release."
              }
            }
        """.trimIndent()

        val parsed = OtaUpdatePolicy.parseManifestJson(raw)
        assertNotNull(parsed.beta)
        assertEquals("68af3f1", parsed.beta!!.commitSha)
        assertEquals("Add native multi-corpus gallery fuzzy search", parsed.beta!!.commitTitle)
        assertEquals("2026-12-14T08:52:10Z", parsed.beta!!.commitTimestamp)
        assertTrue(parsed.beta!!.changelog.contains("- Paragraph one"))
        assertTrue(parsed.beta!!.changelog.contains("- Paragraph two"))
        assertEquals("", parsed.stable!!.commitSha)
    }

    @Test
    fun otaWorkflowEnforcesLoudFailureOnMissingSecretsAndRollingBetaLatest() {
        val otaFile = listOf(
            File("../.github/workflows/ota-release.yml"),
            File(".github/workflows/ota-release.yml")
        ).firstOrNull { it.isFile } ?: error("ota-release.yml not found")
        val yml = otaFile.readText()
        assertTrue("ota-release.yml must require signing secrets loudly", yml.contains("Require release signing secrets"))
        assertTrue("ota-release.yml must publish rolling beta-latest pre-release", yml.contains("tag = \"beta-latest\""))
        assertTrue("ota-release.yml must pass metaCommitSha to Gradle", yml.contains("-PmetaCommitSha="))
        assertTrue("ota-release.yml must record commitSha in update.json", yml.contains("\"commitSha\""))
        assertTrue("ota-release.yml must prune stale rolling beta assets beyond latest 3", yml.contains("assets[3:]"))
    }
}
