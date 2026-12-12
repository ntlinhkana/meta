package com.kana.meta.core

import com.kana.meta.core.policy.OtaManifest
import com.kana.meta.core.policy.OtaReleaseInfo
import com.kana.meta.core.policy.OtaUpdatePolicy
import com.kana.meta.data.db.MetaDatabase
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
        assertEquals("1.0(11)", OtaUpdatePolicy.formatDisplayVersion("1.0(11)-debug", 11))
        assertEquals("1.0(12)", OtaUpdatePolicy.formatDisplayVersion("1.0", 12))
        assertEquals("Meta_1.0_12.apk", OtaUpdatePolicy.formatApkFileName("1.0(12)", 12))

        val stable = OtaReleaseInfo(
            versionName = "1.0",
            versionCode = 10,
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
            versionCode = 12,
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
        assertTrue(OtaUpdatePolicy.isUpdateAvailable(11, 34, manifest, beta))
        assertFalse(OtaUpdatePolicy.isUpdateAvailable(12, 34, manifest, beta))
        assertFalse(OtaUpdatePolicy.isUpdateAvailable(11, 27, manifest, beta))
        assertTrue(OtaUpdatePolicy.isPackageCompatibleForInPlaceUpdate("com.kana.meta", "com.kana.meta"))
        assertFalse(OtaUpdatePolicy.isPackageCompatibleForInPlaceUpdate("com.kana.meta.debug", "com.kana.meta"))
        assertTrue(OtaUpdatePolicy.isSha256Valid("ABCDEF", "abcdef"))
        assertFalse(OtaUpdatePolicy.isSha256Valid("abcdef", "123456"))
    }
}
