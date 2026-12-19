package com.kana.meta.data

import com.kana.meta.core.model.CommentItem
import com.kana.meta.core.policy.SettingsSearchIndex
import com.kana.meta.data.cache.ImageCacheTtlIndex
import com.kana.meta.data.cache.MetaApiCache
import com.kana.meta.data.network.CommentsPage
import com.kana.meta.data.prefs.ImageCacheTtlOption
import com.kana.meta.data.prefs.MaxImageCacheSizeOption
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.data.storage.CacheHygieneManager
import com.kana.meta.data.storage.StorageTree
import com.kana.meta.platform.MetaPlatformPaths
import com.kana.meta.platform.PlatformFs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okio.Path
import okio.Path.Companion.toPath
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Milestone8CoilTtlCacheHygieneTest {

    private fun createTempRoot(label: String): Path {
        val base = PlatformFs.fileSystem.canonicalize(".".toPath()) / "build" / "tmp_m8_${label}_${Random.nextInt(100_000, 999_999)}"
        PlatformFs.fileSystem.createDirectories(base)
        return base
    }

    private fun fakePaths(root: Path): MetaPlatformPaths = object : MetaPlatformPaths {
        override val documentsDir: Path = root / "documents"
        override val appSupportDir: Path = root / "support"
        override val cacheDir: Path = root / "cache"
        override val databasePath: Path = root / "support" / "Entries.db"
        override val bundleId: String = "com.kana.meta"
        override val osApiLevel: Int = 34
        override val isIos: Boolean = true
        override val appVersionName: String = "1.3"
        override val appBuildNumber: Int = 1
    }

    @Test
    fun ttlIndexRoundTripsBinaryAndReordersLruOnTouch() = runBlocking {
        val root = createTempRoot("ttl_idx")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val fs = PlatformFs.fileSystem
            val indexPath = root / ImageCacheTtlIndex.FILE_NAME
            val coilDir = root / "coil_image_cache"
            fs.createDirectories(coilDir)

            val idx = ImageCacheTtlIndex(indexPath, coilDir, scope)
            idx.touch("a", nowMs = 1_000L)
            idx.touch("b", nowMs = 2_000L)
            idx.touch("c", nowMs = 3_000L)
            idx.touch("a", nowMs = 4_000L)

            assertEquals(listOf("b", "c", "a"), idx.oldestKeys())
            assertEquals(listOf("b", "c"), idx.expiredKeys(nowMs = 4_500L, ttlMs = 1_500L))
            idx.flushNow()

            val reloaded = ImageCacheTtlIndex(indexPath, coilDir, scope)
            reloaded.loadFromDiskSync()
            assertEquals(3, reloaded.entryCount)
            assertEquals(4_000L, reloaded.lastActivityEpochMs)
            assertEquals(listOf("b", "c", "a"), reloaded.oldestKeys())
            assertFalse(reloaded.hasLegacyUntrackedEntries)

            reloaded.clear()
            reloaded.flushNow()
            assertEquals(0, reloaded.entryCount)
            assertEquals(0L, reloaded.lastActivityEpochMs)

            PlatformFs.atomicWriteBytes(indexPath, byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05))
            val legacyFile = coilDir / "legacy_entry"
            fs.write(legacyFile) { writeUtf8("legacy") }
            val corruptReload = ImageCacheTtlIndex(indexPath, coilDir, scope)
            corruptReload.loadFromDiskSync()
            assertEquals(0, corruptReload.entryCount)
            assertTrue(corruptReload.hasLegacyUntrackedEntries)
            assertTrue(corruptReload.lastActivityEpochMs > 0L)
        } finally {
            scope.cancel()
            PlatformFs.deleteRecursively(root)
        }
    }

    @Test
    fun apiCachePrunesExpiredDiskAndL1Entries() = runBlocking {
        val root = createTempRoot("api_prune")
        try {
            var now = 10_000L
            val cache = MetaApiCache(
                diskDir = root / "meta_api_cache",
                clockMs = { now }
            )
            cache.putComments(
                galleryId = 42,
                page = 1,
                commentsPage = CommentsPage(
                    comments = listOf(
                        CommentItem(
                            id = 1,
                            galleryId = 42,
                            posterId = 7,
                            posterUsername = "reader",
                            posterSlug = "reader",
                            posterAvatarUrl = null,
                            isStaff = false,
                            isSuperuser = false,
                            postDateMillis = 10_000L,
                            body = "hello"
                        )
                    ),
                    page = 1,
                    totalPages = 1,
                    totalCount = 1
                )
            )
            cache.flushDiskForTest()

            val reportTooEarly = cache.pruneExpiredDiskEntries(maxAgeMs = 5_000L, nowMs = now + 1_000L)
            assertEquals(0, reportTooEarly.deletedFileCount)

            now += 100_000_000L
            val reportExpired = cache.pruneExpiredDiskEntries(maxAgeMs = 5_000L, nowMs = now)
            assertEquals(1, reportExpired.deletedFileCount)
            assertTrue(reportExpired.reclaimedBytes > 0L)
            assertEquals(null, cache.getComments(42, 1).value)
        } finally {
            PlatformFs.deleteRecursively(root)
        }
    }

    @Test
    fun cacheHygieneRespectsOtaProtectionAndCoilBlock() = runBlocking {
        val root = createTempRoot("hygiene_guard")
        try {
            val fs = PlatformFs.fileSystem
            val paths = fakePaths(root)
            fs.createDirectories(paths.cacheDir / StorageTree.OTA_UPDATES_CACHE_DIR_NAME)
            fs.createDirectories(paths.cacheDir / "image_manager_disk_cache")
            fs.createDirectories(paths.cacheDir / "coil_image_cache")
            fs.createDirectories(paths.appSupportDir)
            fs.createDirectories(paths.documentsDir)

            val otaFile = paths.cacheDir / StorageTree.OTA_UPDATES_CACHE_DIR_NAME / "Meta_iOS.ipa"
            val legacyFile = paths.cacheDir / "image_manager_disk_cache" / "old.bin"
            val coilFile = paths.cacheDir / "coil_image_cache" / "journal"
            fs.write(otaFile) { writeUtf8("ipa-bytes") }
            fs.write(legacyFile) { writeUtf8("legacy-bytes") }
            fs.write(coilFile) { writeUtf8("coil-journal") }

            val settings = SettingsStore()
            val tree = StorageTree(settingsStore = settings, paths = paths)

            tree.clearImageCache(skipOtaUpdates = true)
            assertTrue(fs.exists(otaFile))
            assertTrue(fs.exists(coilFile))
            assertFalse(fs.exists(legacyFile))

            var otaProtected = true
            var coilBlocked = true
            fs.createDirectories(paths.cacheDir / "image_manager_disk_cache")
            fs.write(legacyFile) { writeUtf8("legacy-bytes-2") }
            val futureClock = 4_000_000_000_000L
            val manager = CacheHygieneManager(
                storageTree = tree,
                databasePath = paths.databasePath,
                appSupportDir = paths.appSupportDir,
                cacheDir = paths.cacheDir,
                isCoilEvictionBlockedProvider = { coilBlocked },
                isOtaUpdatesProtectedProvider = { otaProtected },
                clockMs = { futureClock }
            )

            manager.sweepExpiredCaches()
            assertTrue(fs.exists(otaFile))
            assertTrue(fs.exists(legacyFile))

            otaProtected = false
            coilBlocked = false
            val report = manager.sweepExpiredCaches()
            assertTrue(report.deletedFileCount >= 2)
            assertFalse(fs.exists(otaFile))
            assertFalse(fs.exists(legacyFile))
            assertTrue(fs.exists(coilFile))
        } finally {
            PlatformFs.deleteRecursively(root)
        }
    }

    @Test
    fun settingsCacheEnumsAndSearchIndexMatchAndroidParity() {
        assertEquals(ImageCacheTtlOption.TWO_HOURS, ImageCacheTtlOption.fromHours(999))
        assertEquals(MaxImageCacheSizeOption.MB_640, MaxImageCacheSizeOption.fromMegabytes(999))
        assertEquals(
            listOf(200, 400, 640, 1024),
            MaxImageCacheSizeOption.entries.map { it.megabytes }
        )
        assertEquals(
            listOf(1, 2, 6, 24, 0),
            ImageCacheTtlOption.entries.map { it.hours }
        )
        val keys = SettingsSearchIndex.defaultEntries.map { it.key }.toSet()
        assertTrue("meta_image_cache_ttl_hours" in keys)
        assertTrue("meta_max_image_cache_mb" in keys)
    }
}
