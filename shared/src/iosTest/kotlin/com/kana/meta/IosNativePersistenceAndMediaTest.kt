package com.kana.meta

import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.Page
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagType
import com.kana.meta.data.db.EntriesDatabaseHelper
import com.kana.meta.data.db.MetaDatabase
import com.kana.meta.data.prefs.SearchHistoryStore
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.data.storage.BackupManager
import com.kana.meta.platform.KeyValueStoreFactory
import com.kana.meta.platform.PlatformCoilSupport
import com.kana.meta.platform.PlatformCrypto
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformPaths
import com.kana.meta.platform.PlatformStartupTheme
import com.kana.meta.platform.PlatformTime
import com.kana.meta.platform.PlatformUserAgent
import com.kana.meta.platform.PlatformZip
import com.kana.meta.platform.ZipCompression
import com.kana.meta.platform.sha256Hex
import kotlinx.coroutines.test.runTest
import platform.Foundation.NSUserDefaults
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IosNativePersistenceAndMediaTest {

    @Test
    fun commonCryptoSha256MatchesNistVector() {
        val digest = PlatformCrypto.sha256Hex("abc".encodeToByteArray())
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            digest
        )
    }

    @Test
    fun jetsamMemoryCacheBudgetWithinSafeBounds() {
        val bytes = PlatformCoilSupport.recommendedMemoryCacheBytes()
        assertTrue(bytes in (32L * 1024L * 1024L)..(192L * 1024L * 1024L))
    }

    @Test
    fun zlibZipSupportsDeflateAndStoreRoundtrip() {
        val fs = PlatformFs.fileSystem
        val root = PlatformPaths.cacheDir / "ios_zip_test_${PlatformTime.currentTimeMillis()}"
        fs.createDirectories(root)
        try {
            val zipPath = root / "bundle.zip"
            val sample = "Meta iOS zlib test payload repeated ".repeat(64).encodeToByteArray()
            val multiChunkTailDrainSample = ("ZLIB_MULTI_CHUNK_TAIL_DRAIN_0123456789ABCDEF\n")
                .repeat(7500)
                .encodeToByteArray()
            assertTrue(multiChunkTailDrainSample.size > 300_000)
            val rawBin = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02, 0xFF.toByte(), 0xD9.toByte())
            PlatformZip.writeZip(zipPath) { writer ->
                writer.writeEntryBytes("deflated.txt", sample, ZipCompression.DEFLATE)
                writer.writeEntryBytes("large_tail_drain.txt", multiChunkTailDrainSample, ZipCompression.DEFLATE)
                writer.writeEntryBytes("stored.jpg", rawBin, ZipCompression.STORE)
            }
            val readBack = HashMap<String, ByteArray>()
            PlatformZip.readZipEntries(zipPath) { name, readBytes ->
                readBack[name] = readBytes()
            }
            assertEquals(sample.decodeToString(), readBack["deflated.txt"]?.decodeToString())
            assertTrue(
                multiChunkTailDrainSample.contentEquals(readBack["large_tail_drain.txt"]),
                "Expected full ${multiChunkTailDrainSample.size} bytes, got ${readBack["large_tail_drain.txt"]?.size}"
            )
            assertTrue(rawBin.contentEquals(readBack["stored.jpg"]))

            val extractDir = root / "extracted"
            val extracted = PlatformZip.extractEntriesToDir(
                zipPath,
                extractDir,
                setOf("large_tail_drain.txt")
            )
            val extractedFile = extracted["large_tail_drain.txt"]
            assertTrue(extractedFile != null)
            val diskBytes = fs.read(extractedFile) { readByteArray() }
            assertTrue(multiChunkTailDrainSample.contentEquals(diskBytes))

            val t0 = PlatformTime.elapsedRealtimeMillis()
            val t1 = PlatformTime.elapsedRealtimeMillis()
            assertTrue(t0 > 0L && t1 >= t0)
        } finally {
            runCatching { fs.deleteRecursively(root) }
        }
    }

    @Test
    fun libsqlite3V15SchemaChunkedInQueryAndBackupRoundtrip() = runTest {
        val fs = PlatformFs.fileSystem
        val root = PlatformPaths.cacheDir / "ios_db_test_${PlatformTime.currentTimeMillis()}"
        fs.createDirectories(root)
        val dbPath = root / "Entries.db"
        val backupPath = root / "MetaBackup.zip"
        val helper = EntriesDatabaseHelper(databasePath = dbPath)
        try {
            val database = MetaDatabase(helper)
            val tags = (1..1250).map { i ->
                Tag(id = 10_000 + i, name = "ios_tag_$i", count = i, type = TagType.TAG)
            }
            database.bulkUpsertScrapedTags(tags)
            val resolved = database.getTagsByIds(tags.map { it.id })
            assertEquals(1250, resolved.size)

            val gallery = GalleryDetail(
                id = 555111,
                mediaId = 999111,
                titlePretty = "iOS SQLite Native Gallery",
                titleEnglish = "iOS SQLite Native Gallery",
                titleJapanese = "iOS SQLite Native Gallery",
                favoriteCount = 10,
                uploadDateMillis = 1700000000000L,
                pageCount = 1,
                coverUrl = "https://t3.nhentai.net/galleries/999111/cover.webp",
                thumbnailUrl = "https://t3.nhentai.net/galleries/999111/thumb.webp",
                tags = TagList.fromFlatList(tags.take(3)),
                pages = listOf(Page(0, "https://i3.nhentai.net/galleries/999111/1.webp")),
                language = Language.ENGLISH
            )
            database.addFavorite(gallery)
            assertTrue(database.isFavorite(555111))

            val settings = SettingsStore(KeyValueStoreFactory.open("ios_test_settings_${PlatformTime.currentTimeMillis()}", secure = false))
            val search = SearchHistoryStore(
                historyPrefs = KeyValueStoreFactory.open("ios_test_hist_${PlatformTime.currentTimeMillis()}", secure = false),
                scrapedTagsPrefs = KeyValueStoreFactory.open("ios_test_scraped_${PlatformTime.currentTimeMillis()}", secure = false)
            )
            val backup = BackupManager(database, settings, search)
            val exp = backup.exportToPath(backupPath)
            assertTrue(exp.success, exp.message)

            database.removeFavorite(555111)
            assertEquals(false, database.isFavorite(555111))

            val imp = backup.importFromPath(backupPath)
            assertTrue(imp.success, imp.message)
            assertTrue(database.isFavorite(555111))
        } finally {
            helper.close()
            runCatching { fs.deleteRecursively(root) }
        }
    }

    @Test
    fun startupThemeReadsPersistedUserDefaultsWithoutContainer() {
        val defaults = NSUserDefaults(suiteName = "com.kana.meta.${SettingsStore.PREFS_NAME}")
            ?: NSUserDefaults.standardUserDefaults
        val prevTheme = defaults.objectForKey(SettingsStore.KEY_THEME_SELECT)
        val prevBlack = defaults.objectForKey(SettingsStore.KEY_BLACK_THEME)
        try {
            defaults.setObject("light", forKey = SettingsStore.KEY_THEME_SELECT)
            defaults.setBool(false, forKey = SettingsStore.KEY_BLACK_THEME)
            assertFalse(PlatformStartupTheme.isPersistedDarkTheme())

            defaults.setObject("black", forKey = SettingsStore.KEY_THEME_SELECT)
            assertTrue(PlatformStartupTheme.isPersistedDarkTheme())

            assertTrue(PlatformUserAgent.current().contains("AppleWebKit"))
        } finally {
            if (prevTheme == null) {
                defaults.removeObjectForKey(SettingsStore.KEY_THEME_SELECT)
            } else {
                defaults.setObject(prevTheme, forKey = SettingsStore.KEY_THEME_SELECT)
            }
            if (prevBlack == null) {
                defaults.removeObjectForKey(SettingsStore.KEY_BLACK_THEME)
            } else {
                defaults.setObject(prevBlack, forKey = SettingsStore.KEY_BLACK_THEME)
            }
        }
    }

    @Test
    fun keyValueStoreClearBeforeCommitDropsStagedSecrets() {
        val store = KeyValueStoreFactory.open("m5_secret_clear_test", secure = true)
        try {
            store.edit(commit = true) {
                putString("meta_test_nonsecret", "keep")
                clear()
            }
            store.edit(commit = true) {
                putString("user_access_token", "stale_token_123")
                clear()
            }
            assertEquals(null, store.getString("user_access_token", null))
        } finally {
            store.edit(commit = true) { clear() }
        }
    }
}
