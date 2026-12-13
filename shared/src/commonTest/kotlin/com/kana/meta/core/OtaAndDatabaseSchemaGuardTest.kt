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
        assertFalse("ota_updates" in StorageTree.CLEARABLE_CACHE_DIRS)
        assertTrue("coil_image_cache" in StorageTree.CLEARABLE_CACHE_DIRS)
        assertTrue("meta_api_cache" in StorageTree.CLEARABLE_CACHE_DIRS)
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

        assertEquals("1.0(11)", OtaUpdatePolicy.formatDisplayVersion("1.0(11)-debug", 100011))
        assertEquals("1.0(12)", OtaUpdatePolicy.formatDisplayVersion("1.0", 100012))
        assertEquals("Meta_1.0_12.apk", OtaUpdatePolicy.formatApkFileName("1.0(12)", 100012))
        assertEquals("Meta_iOS_1.0_12.ipa", OtaUpdatePolicy.formatIpaFileName("1.0(12)", 100012))
        assertTrue(OtaUpdatePolicy.isStaleCachedApk("Meta_1.0_11.apk", 100011))
        assertFalse(OtaUpdatePolicy.isStaleCachedApk("Meta_1.0_12.apk", 100011))

        val stable = OtaReleaseInfo(
            versionName = "1.0",
            versionCode = 100010,
            displayVersion = "1.0(10)",
            channel = "stable",
            apkUrl = "https://github.com/ntlinhkana/meta/releases/download/v1.0-10/Meta_1.0_10.apk",
            sha256 = "",
            sizeBytes = 10_000_000L,
            publishedAt = "",
            changelog = "Baseline"
        )
        val beta = OtaReleaseInfo(
            versionName = "1.0",
            versionCode = 100012,
            displayVersion = "1.0(12)",
            channel = "beta",
            apkUrl = "https://github.com/ntlinhkana/meta/releases/download/beta-1.0-12/Meta_1.0_12.apk",
            sha256 = "abcdef",
            sizeBytes = 11_000_000L,
            publishedAt = "2026-12-12T00:00:00Z",
            changelog = "Beta 12"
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
        assertTrue(OtaUpdatePolicy.isUpdateAvailable(100000, 34, manifest, beta))
        assertTrue(OtaUpdatePolicy.isUpdateAvailable(100011, 34, manifest, beta))
        assertFalse(OtaUpdatePolicy.isUpdateAvailable(100012, 34, manifest, beta))
        assertFalse(OtaUpdatePolicy.isUpdateAvailable(100011, 27, manifest, beta))
        assertTrue(OtaUpdatePolicy.isPackageCompatibleForInPlaceUpdate("com.kana.meta", "com.kana.meta"))
        assertFalse(OtaUpdatePolicy.isPackageCompatibleForInPlaceUpdate("com.kana.meta.debug", "com.kana.meta"))
        assertTrue(OtaUpdatePolicy.isSha256Valid("ABCDEF", "abcdef"))
        assertFalse(OtaUpdatePolicy.isSha256Valid("abcdef", "123456"))
    }
}
