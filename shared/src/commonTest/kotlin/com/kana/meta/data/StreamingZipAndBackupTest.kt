package com.kana.meta.data

import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.model.TagType
import com.kana.meta.data.db.EntriesDatabaseHelper
import com.kana.meta.data.db.MetaDatabase
import com.kana.meta.data.prefs.SearchHistoryStore
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.data.storage.BackupManager
import com.kana.meta.platform.KeyValueStoreFactory
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformTime
import com.kana.meta.platform.PlatformZip
import com.kana.meta.platform.ZipCompression
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StreamingZipAndBackupTest {
    @Test
    fun streamingDeflateAndStoreFilesRoundTripAcrossMultiple64KbChunks() {
        val fs = PlatformFs.fileSystem
        val dir = PlatformFs.createTempDir("meta_zip_stream")
        try {
            val largeDeflateSrc = dir / "large_database.json"
            val largeStoreSrc = dir / "page_001.bin"
            val emptySrc = dir / "empty.txt"
            val archivePath = dir / "bundle.zip"
            val extractDir = dir / "extracted"

            val jsonPayload = buildString {
                append("{\"Gallery\":[")
                repeat(4500) { idx ->
                    if (idx > 0) append(',')
                    append("{\"idGallery\":$idx,\"title_pretty\":\"Gallery Title #$idx with \\\"quotes\\\" and unicode あいう\"}")
                }
                append("]}")
            }.encodeToByteArray()
            assertTrue(jsonPayload.size > 260_000, "Test payload should exceed multiple 64 KiB streaming chunks")

            val binaryPayload = ByteArray(150_000) { i -> ((i * 73 + 19) and 0xFF).toByte() }
            val smallBytes = "settings-entry-payload".encodeToByteArray()

            fs.write(largeDeflateSrc) { write(jsonPayload) }
            fs.write(largeStoreSrc) { write(binaryPayload) }
            fs.write(emptySrc) { write(ByteArray(0)) }

            PlatformZip.writeZip(archivePath) { writer ->
                writer.writeEntryFile("Database.json", largeDeflateSrc, ZipCompression.DEFLATE)
                writer.writeEntryFile("001.bin", largeStoreSrc, ZipCompression.STORE)
                writer.writeEntryFile("empty.txt", emptySrc, ZipCompression.DEFLATE)
                writer.writeEntryBytes("Settings.json", smallBytes, ZipCompression.DEFLATE)
            }

            val readBack = LinkedHashMap<String, ByteArray>()
            PlatformZip.readZipEntries(archivePath) { name, readBytes ->
                if (name != "001.bin") {
                    readBack[name] = readBytes()
                }
            }
            assertEquals(setOf("Database.json", "empty.txt", "Settings.json"), readBack.keys)
            assertContentEquals(jsonPayload, readBack["Database.json"])
            assertContentEquals(ByteArray(0), readBack["empty.txt"])
            assertContentEquals(smallBytes, readBack["Settings.json"])

            var storeBytes: ByteArray? = null
            PlatformZip.readZipEntries(archivePath) { name, readBytes ->
                if (name == "001.bin") {
                    storeBytes = readBytes()
                }
            }
            assertContentEquals(binaryPayload, storeBytes)

            val extracted = PlatformZip.extractEntriesToDir(
                sourcePath = archivePath,
                targetDir = extractDir,
                entryNames = setOf("Database.json", "001.bin", "empty.txt")
            )
            assertEquals(setOf("Database.json", "001.bin", "empty.txt"), extracted.keys)
            assertContentEquals(jsonPayload, fs.read(extracted["Database.json"]!!) { readByteArray() })
            assertContentEquals(binaryPayload, fs.read(extracted["001.bin"]!!) { readByteArray() })
            assertContentEquals(ByteArray(0), fs.read(extracted["empty.txt"]!!) { readByteArray() })
        } finally {
            PlatformFs.deleteRecursively(dir)
        }
    }

    @Test
    fun streamingBackupImportRestoresTenThousandTagsAndCleansTempImportZip() = runTest {
        val fs = PlatformFs.fileSystem
        val dir = PlatformFs.createTempDir("meta_stream_backup_10k")
        val dbPath = dir / "Entries.db"
        val tempImportZip = dir / "meta_import_${PlatformTime.currentTimeMillis()}.zip"
        val helper = EntriesDatabaseHelper(databasePath = dbPath)
        try {
            val database = MetaDatabase(helper)
            val tags = (1..10_000).map { i ->
                val name = if (i == 42) "tag \"quoted\" \\ slash \n newline 日本語" else "stream_tag_$i"
                Tag(
                    id = 50_000 + i,
                    name = name,
                    count = i * 3,
                    type = TagType.TAG,
                    status = if (i % 500 == 0) TagStatus.ACCEPTED else TagStatus.DEFAULT
                )
            }
            database.bulkUpsertScrapedTags(tags)
            val suffix = PlatformTime.currentTimeMillis().toString()
            val settings = SettingsStore(KeyValueStoreFactory.open("stream_settings_$suffix", secure = false))
            val search = SearchHistoryStore(
                historyPrefs = KeyValueStoreFactory.open("stream_hist_$suffix", secure = false),
                scrapedTagsPrefs = KeyValueStoreFactory.open("stream_scraped_$suffix", secure = false)
            )
            val backup = BackupManager(database, settings, search)

            val exportRes = backup.exportToPath(tempImportZip)
            assertTrue(exportRes.success, exportRes.message)
            assertTrue(fs.exists(tempImportZip))

            database.runWrite { d -> d.exec("DELETE FROM Tags") }
            assertEquals(0, database.loadAllTagsCompact().size)

            val importRes = backup.importFromPath(tempImportZip)
            assertTrue(importRes.success, importRes.message)
            assertFalse(fs.exists(tempImportZip), "Temp meta_import_*.zip must be cleaned up after import")

            val restoredCorpus = database.loadAllTagsCompact()
            assertTrue(restoredCorpus.size >= 10_000)
            val special = database.getTagsByIds(listOf(50_042, 60_000))
            assertEquals("tag \"quoted\" \\ slash \n newline 日本語", special[50_042]?.name)
            assertEquals("stream_tag_10000", special[60_000]?.name)
            assertEquals(30_000, special[60_000]?.count)
        } finally {
            helper.close()
            PlatformFs.deleteRecursively(dir)
        }
    }
}
