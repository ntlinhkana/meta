package com.kana.meta.core

import com.kana.meta.core.policy.OtaManifest
import com.kana.meta.core.policy.OtaReleaseInfo
import com.kana.meta.core.policy.OtaUpdatePolicy
import com.kana.meta.data.db.EntriesDatabaseHelper
import com.kana.meta.data.db.MetaDatabase
import com.kana.meta.data.storage.StorageTree
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OtaAndDatabaseSchemaGuardTest {

    @Test
    fun canonicalTablesAndIndicesMatchEntriesDbV15() {
        assertEquals(11, EntriesDatabaseHelper.CANONICAL_TABLES.size)
        assertEquals(4, EntriesDatabaseHelper.CANONICAL_TAG_INDICES.size)
        assertEquals(15, EntriesDatabaseHelper.DATABASE_VERSION)
        assertTrue("coil_image_cache" in StorageTree.CLEARABLE_CACHE_DIRS)
        assertTrue(StorageTree.OTA_UPDATES_CACHE_DIR_NAME in StorageTree.CLEARABLE_CACHE_DIRS)
        assertTrue("meta_api_cache" in StorageTree.CLEARABLE_CACHE_DIRS)
        assertFalse("coil_image_cache" in StorageTree.CLEARABLE_RAW_CACHE_DIRS)
        assertFalse("meta_api_cache" in StorageTree.CLEARABLE_RAW_CACHE_DIRS)
        assertTrue(StorageTree.OTA_UPDATES_CACHE_DIR_NAME in StorageTree.CLEARABLE_RAW_CACHE_DIRS)
    }

    @Test
    fun sqlBatchInClauseChunks1250IdsIntoSafe400Slices() {
        val ids = (1..1250).toList() + listOf(1, 2, 0, -5)
        val chunks = MetaDatabase.chunkIdsForInClause(ids)
        assertEquals(400, MetaDatabase.SQL_IN_CHUNK_SIZE)
        assertEquals(listOf(400, 400, 400, 50), chunks.map { it.size })
        assertTrue(chunks.all { it.size <= 400 })
        assertEquals(1250, chunks.flatten().distinct().size)
    }

    @Test
    fun otaPolicyFormatsVersionsAndDetectsUpdates() {
        assertEquals(11, OtaUpdatePolicy.extractBuildNumber(100011))
        assertEquals(11, OtaUpdatePolicy.extractBuildNumber(11))
        assertEquals(100012, OtaUpdatePolicy.versionCodeForBuild(12))
        assertEquals(100012, OtaUpdatePolicy.versionCodeForBuild(100012))
        assertEquals(110000, OtaUpdatePolicy.baseCodeForVersion("1.1"))
        assertEquals(110000, OtaUpdatePolicy.versionCodeForBuild(0, "1.1"))
        assertEquals(110001, OtaUpdatePolicy.versionCodeForBuild(1, "1.1"))

        assertEquals("1.0(11)", OtaUpdatePolicy.formatDisplayVersion("1.0(11)-debug", 100011))
        assertEquals("1.0(12)", OtaUpdatePolicy.formatDisplayVersion("1.0", 100012))
        assertEquals("1.1", OtaUpdatePolicy.formatDisplayVersion("1.1", 110000))
        assertEquals("1.1(1)", OtaUpdatePolicy.formatDisplayVersion("1.1", 110001))
        assertEquals("Meta_1.0_12.apk", OtaUpdatePolicy.formatApkFileName("1.0(12)", 100012))
        assertEquals("Meta_iOS_1.0_12.ipa", OtaUpdatePolicy.formatIpaFileName("1.0(12)", 100012))
        assertEquals("Meta_iOS_1.1.ipa", OtaUpdatePolicy.formatIpaFileName("1.1", 110000))
        assertEquals(
            "Meta_iOS_1.1_1_abc1234.ipa",
            OtaUpdatePolicy.formatIpaFileName("1.1(1)", 110001, commitSha = "ABC1234def567")
        )
        assertTrue(OtaUpdatePolicy.isStaleCachedApk("Meta_1.0_11.apk", 100011))
        assertFalse(OtaUpdatePolicy.isStaleCachedApk("Meta_1.0_12.apk", 100011))
        assertTrue(OtaUpdatePolicy.isStaleCachedIpa("Meta_iOS_1.1_0_deadbee.ipa", 110001, "feedbac"))
        assertTrue(OtaUpdatePolicy.isStaleCachedIpa("Meta_iOS_1.1_1_deadbee.ipa", 110001, "deadbee"))
        assertFalse(OtaUpdatePolicy.isStaleCachedIpa("Meta_iOS_1.1_1_feedbac.ipa", 110001, "deadbee"))

        val stable = OtaReleaseInfo(
            versionName = "1.1",
            versionCode = 110000,
            displayVersion = "1.1",
            channel = "stable",
            apkUrl = "https://github.com/ntlinhkana/meta/releases/download/ios-v1.1/Meta_iOS_1.1.ipa",
            sha256 = "",
            sizeBytes = 10_000_000L,
            publishedAt = "",
            changelog = "Baseline 1.1"
        )
        val beta = OtaReleaseInfo(
            versionName = "1.1",
            versionCode = 110001,
            displayVersion = "1.1(1)",
            channel = "beta",
            apkUrl = "",
            sha256 = "a".repeat(64),
            sizeBytes = 11_000_000L,
            publishedAt = "2026-12-15T00:00:00Z",
            changelog = "Beta 1",
            ipaUrl = "https://github.com/ntlinhkana/meta/releases/download/ios-beta-latest/Meta_iOS_beta_1.1_1_1111aaa.ipa",
            commitSha = "1111aaa"
        )
        val manifest = OtaManifest(
            schemaVersion = 1,
            applicationId = "com.kana.meta",
            minSdk = 28,
            beta = beta,
            stable = stable
        )

        assertEquals(beta, OtaUpdatePolicy.selectCandidate(manifest, includeBeta = true))
        assertEquals(stable, OtaUpdatePolicy.selectCandidate(manifest, includeBeta = false))
        assertTrue(OtaUpdatePolicy.isUpdateAvailable(100012, 34, manifest, beta))
        assertTrue(OtaUpdatePolicy.isUpdateAvailable(110000, 34, manifest, beta))
        assertFalse(OtaUpdatePolicy.isUpdateAvailable(110001, 34, manifest, beta))
        assertFalse(
            OtaUpdatePolicy.isUpdateAvailable(
                currentVersionCode = 110000,
                deviceSdkInt = 34,
                manifest = manifest,
                candidate = beta,
                currentCommitSha = "1111AAA"
            ),
            "Same-commit beta guard must suppress prompts when running commit matches candidate"
        )
        assertTrue(
            OtaUpdatePolicy.isUpdateAvailable(
                currentVersionCode = 110001,
                deviceSdkInt = 34,
                manifest = manifest,
                candidate = beta,
                currentCommitSha = "2222bbb"
            ),
            "Same versionCode beta with different commitSha must report update available"
        )
        assertFalse(OtaUpdatePolicy.isUpdateAvailable(110000, 27, manifest, beta))
        assertTrue(OtaUpdatePolicy.isPackageCompatibleForInPlaceUpdate("com.kana.meta", "com.kana.meta"))
        assertFalse(OtaUpdatePolicy.isPackageCompatibleForInPlaceUpdate("com.kana.meta.debug", "com.kana.meta"))
        val expectedSha = "abcdef0123456789".repeat(4)
        assertTrue(OtaUpdatePolicy.isSha256Valid(expectedSha.uppercase(), expectedSha))
        assertFalse(OtaUpdatePolicy.isSha256Valid("", expectedSha))
        assertFalse(OtaUpdatePolicy.isSha256Valid("abcdef", "abcdef"))
        assertFalse(OtaUpdatePolicy.isSha256Valid(expectedSha, "123456".padEnd(64, '0')))
        assertFalse(OtaUpdatePolicy.isSha256Valid("z".repeat(64), "z".repeat(64)))
        assertTrue(OtaUpdatePolicy.isAllowedOtaHost("objects.githubusercontent.com"))
        assertFalse(OtaUpdatePolicy.isAllowedOtaHost("evil.example.com"))
        assertTrue(
            OtaUpdatePolicy.isStaleCachedIpa(
                fileName = "Meta_iOS_1.1_3000389.ipa",
                currentVersionCode = OtaUpdatePolicy.versionCodeForBuild(1, "1.1"),
                currentCommitSha = "deadbee"
            )
        )

        assertTrue(OtaUpdatePolicy.isSafeIpaDownloadUrl(beta.ipaUrl))
        assertFalse(OtaUpdatePolicy.isSafeIpaDownloadUrl("http://github.com/ntlinhkana/meta/releases/a.ipa"))
        assertFalse(OtaUpdatePolicy.isSafeIpaDownloadUrl("https://evil.example.com/Meta.ipa"))
        assertFalse(OtaUpdatePolicy.isAcceptablePackageContentType("text/html; charset=utf-8"))
        assertTrue(OtaUpdatePolicy.isAcceptablePackageContentType("application/octet-stream"))
        assertTrue(OtaUpdatePolicy.hasPackageZipMagic(byteArrayOf(0x50, 0x4B, 0x03, 0x04), 4))
        assertFalse(OtaUpdatePolicy.hasPackageZipMagic("<htm".encodeToByteArray(), 4))

        val formatted = OtaUpdatePolicy.formatChangelogForDisplay(
            rawChangelog = """
                ## Release Notes
                • [abc1234] feat(ios): Add new wordmark and semantic OTA pipeline
                • fix(reader): Improve 120Hz scrolling smoothness
                • perf(pascal): Upgrade fuzzy search engine
                • feat(offline): Global Offline-First `LocalLibraryIndex`
                • feat(search): **OnlineQueryCompiler** entity chips
                • fix(ui): Fix z-order overlay chrome
                Before: Plain text
                After: Vector wordmark
            """.trimIndent()
        )
        assertEquals(5, formatted.summaryBullets.size)
        assertFalse(formatted.summaryBullets.first().contains("[abc1234]"))
        assertFalse(formatted.summaryBullets.first().startsWith("feat(ios):"))
        assertTrue(formatted.hasMoreDetails)
    }
}
