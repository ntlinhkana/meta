package com.kana.meta.core

import com.kana.meta.core.policy.OtaManifest
import com.kana.meta.core.policy.OtaReleaseInfo
import com.kana.meta.core.policy.OtaUpdatePolicy
import com.kana.meta.data.db.MetaDatabase
import com.kana.meta.data.storage.StorageTree
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class OtaAndDatabaseSchemaGuardTest {

    @Test
    fun metaDatabaseReferencesOnlyCanonicalEntriesDbV15Tables() {
        val canonicalTables = setOf(
            "Gallery",
            "Tags",
            "GalleryTags",
            "Bookmark",
            "Downloads",
            "History",
            "Favorite",
            "FavoriteSyncBaseline",
            "Resume",
            "Status",
            "StatusManga"
        )
        val candidates = listOf(
            File("src/main/java/com/kana/meta/data/db/MetaDatabase.kt"),
            File("app/src/main/java/com/kana/meta/data/db/MetaDatabase.kt")
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("Unable to locate MetaDatabase.kt from ${File(".").absolutePath}")
        val src = file.readText()
        val patterns = listOf(
            Regex("\\bFROM\\s+`?([A-Za-z_][A-Za-z0-9_]*)`?"),
            Regex("\\bJOIN\\s+`?([A-Za-z_][A-Za-z0-9_]*)`?"),
            Regex("\\bINTO\\s+`?([A-Za-z_][A-Za-z0-9_]*)`?"),
            Regex("\\bd\\.(?:delete|update|insertWithOnConflict)\\(\\s*\"([A-Za-z_][A-Za-z0-9_]*)\"")
        )
        val found = LinkedHashSet<String>()
        for (p in patterns) {
            for (m in p.findAll(src)) {
                found.add(m.groupValues[1])
            }
        }
        val unknown = found - canonicalTables
        assertTrue("Unknown SQLite table names in MetaDatabase.kt: $unknown", unknown.isEmpty())
        assertTrue("Expected StatusManga reference", "StatusManga" in found)
        assertTrue("Expected Status reference", "Status" in found)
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

    @Test
    fun otaFileProviderPathsManifestAndCacheClearIsolationAreValid() {
        val providerXml = listOf(
            File("src/main/res/xml/provider_paths.xml"),
            File("app/src/main/res/xml/provider_paths.xml")
        ).firstOrNull { it.isFile } ?: error("provider_paths.xml not found")
        val xml = providerXml.readText()
        assertTrue(
            "provider_paths.xml must declare explicit ota_updates/ cache-path",
            Regex("<cache-path[^>]*name=\"ota_updates\"[^>]*path=\"ota_updates/\"[^>]*/>").containsMatchIn(xml)
        )

        val updateJsonFile = listOf(
            File("../update.json"),
            File("update.json")
        ).firstOrNull { it.isFile } ?: error("update.json not found")
        val root = JSONObject(updateJsonFile.readText())
        val betaObj = root.getJSONObject("beta")
        val stableObj = root.getJSONObject("stable")
        val betaBuild = betaObj.getInt("buildNumber")
        val betaCode = betaObj.getInt("versionCode")
        val betaVer = betaObj.getString("versionName")
        assertTrue(
            "beta.versionCode must exceed 100000 to avoid downgrade over 1.0.0",
            betaCode >= OtaUpdatePolicy.VERSION_CODE_BASE + 12
        )
        assertEquals(OtaUpdatePolicy.VERSION_CODE_BASE + betaBuild, betaCode)
        assertEquals("$betaVer($betaBuild)", betaObj.getString("displayVersion"))
        assertEquals(100010, stableObj.getInt("versionCode"))
        assertEquals("1.0(10)", stableObj.getString("displayVersion"))

        assertFalse(
            "Clear Image Cache must never wipe ota_updates/",
            "ota_updates" in StorageTree.CLEARABLE_CACHE_DIRS
        )
        assertTrue("coil_image_cache" in StorageTree.CLEARABLE_CACHE_DIRS)
        assertTrue("meta_api_cache" in StorageTree.CLEARABLE_CACHE_DIRS)
    }

    @Test
    fun githubWorkflowsPublishInstallableApksOnlyWithoutLeakingJsonMetadata() {
        val androidYml = listOf(
            File("../.github/workflows/android.yml"),
            File(".github/workflows/android.yml")
        ).firstOrNull { it.isFile } ?: error("android.yml not found")
        val androidText = androidYml.readText()
        assertTrue("android.yml must upload renamed Meta_*_debug.apk", androidText.contains("Meta_*_debug.apk"))
        assertFalse(
            "android.yml must not upload raw app/build/outputs/apk/ directory containing output-metadata.json",
            androidText.contains("path: app/build/outputs/apk/")
        )

        val otaYml = listOf(
            File("../.github/workflows/ota-release.yml"),
            File(".github/workflows/ota-release.yml")
        ).firstOrNull { it.isFile } ?: error("ota-release.yml not found")
        val otaText = otaYml.readText()
        assertTrue("ota-release.yml must verify APK signature", otaText.contains("apksigner"))
        assertTrue("ota-release.yml must upload signed APK artifact", otaText.contains("Meta-Release-APK"))
        assertTrue("ota-release.yml must keep [skip ci] loop guard", otaText.contains("[skip ci]"))
    }
}
