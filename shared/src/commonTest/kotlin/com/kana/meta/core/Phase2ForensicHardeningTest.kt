package com.kana.meta.core

import com.kana.meta.core.policy.SettingsSearchIndex
import com.kana.meta.data.db.EntriesDatabaseHelper
import com.kana.meta.data.db.MetaDatabase
import com.kana.meta.data.network.CloudflareChallengeBridge
import com.kana.meta.data.prefs.AppFontChoice
import com.kana.meta.data.prefs.FontStore
import com.kana.meta.data.prefs.GalleryNotesAndBookmarksStore
import com.kana.meta.data.prefs.SearchHistoryStore
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.data.storage.BackupManager
import com.kana.meta.data.storage.BackupRestoreMode
import com.kana.meta.platform.InMemoryKeyValueStore
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformZip
import com.kana.meta.platform.ZipCompression
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class Phase2ForensicHardeningTest {

    @Test
    fun backupStreamReaderFiltersUnknownColumnsAndPopulatesNotNullDefaults() = runBlocking {
        val tmpDir = PlatformFs.createTempDir("p2_backup_schema")
        val dbPath = tmpDir / "Entries.db"
        val backupZip = tmpDir / "forward_schema.zip"
        val helper = EntriesDatabaseHelper(databasePath = dbPath)
        try {
            val database = MetaDatabase(helper)
            val settings = SettingsStore(InMemoryKeyValueStore(), proxyAuthPrefs = InMemoryKeyValueStore())
            val search = SearchHistoryStore(InMemoryKeyValueStore(), InMemoryKeyValueStore())
            val backup = BackupManager(database, settings, search, appSupportDir = tmpDir)

            val dbJson = """
                {
                  "Tags": [
                    {
                      "idTag": 9001,
                      "name": "schema_tag",
                      "status": 1,
                      "future_unknown_col": "ignore_me",
                      "type": null
                    }
                  ],
                  "Gallery": [
                    {
                      "idGallery": 777001,
                      "mediaId": 888001,
                      "title_pretty": "Future Backup Gallery",
                      "title_eng": null,
                      "future_field": 42
                    }
                  ]
                }
            """.trimIndent()
            PlatformZip.writeZip(backupZip) { writer ->
                writer.writeEntryBytes("Database.json", dbJson.encodeToByteArray(), ZipCompression.DEFLATE)
            }

            val result = backup.importFromPath(backupZip, mode = BackupRestoreMode.MERGE)
            assertTrue(result.success, result.message)
            val restoredGallery = database.getGalleryById(777001)
            assertNotNull(restoredGallery)
            assertEquals("Future Backup Gallery", restoredGallery.titlePretty)
            val restoredTags = database.getTagsByIds(listOf(9001))
            assertEquals(1, restoredTags.size)
            assertEquals("schema_tag", restoredTags[9001]?.name)
        } finally {
            helper.close()
            PlatformFs.deleteRecursively(tmpDir)
        }
    }

    @Test
    fun backupMergePreservesBookmarksAcrossDevicesInsteadOfOverwriting() = runBlocking {
        val tmpDir = PlatformFs.createTempDir("p2_notes_merge")
        val dbPath = tmpDir / "Entries.db"
        val backupZip = tmpDir / "notes_merge.zip"
        val helper = EntriesDatabaseHelper(databasePath = dbPath)
        try {
            val database = MetaDatabase(helper)
            val settings = SettingsStore(InMemoryKeyValueStore(), proxyAuthPrefs = InMemoryKeyValueStore())
            val search = SearchHistoryStore(InMemoryKeyValueStore(), InMemoryKeyValueStore())
            val backup = BackupManager(database, settings, search, appSupportDir = tmpDir)

            val localNotes = """
                {
                  "version": 1,
                  "items": [
                    {
                      "key": "id:12345",
                      "galleryId": 12345,
                      "rating": 5,
                      "note": "Local note",
                      "updatedAtMs": 1000,
                      "bookmarks": [
                        {"page": 4, "label": "Local Pg 4", "createdAtMs": 900}
                      ]
                    }
                  ]
                }
            """.trimIndent()
            PlatformFs.atomicWriteBytes(tmpDir / GalleryNotesAndBookmarksStore.FILE_NAME, localNotes.encodeToByteArray())

            val incomingExtensions = """
                {
                  "version": 1,
                  "files": {
                    "${GalleryNotesAndBookmarksStore.FILE_NAME}": {
                      "version": 1,
                      "items": [
                        {
                          "key": "id:12345",
                          "galleryId": 12345,
                          "note": "",
                          "updatedAtMs": 2000,
                          "bookmarks": [
                            {"page": 19, "label": "Remote Pg 19", "createdAtMs": 1800}
                          ]
                        }
                      ]
                    }
                  }
                }
            """.trimIndent()
            PlatformZip.writeZip(backupZip) { writer ->
                writer.writeEntryBytes("Database.json", "{}".encodeToByteArray(), ZipCompression.DEFLATE)
                writer.writeEntryBytes("MetaExtensions.json", incomingExtensions.encodeToByteArray(), ZipCompression.DEFLATE)
            }

            val res = backup.importFromPath(backupZip, mode = BackupRestoreMode.MERGE)
            assertTrue(res.success, res.message)

            val store = GalleryNotesAndBookmarksStore(tmpDir / GalleryNotesAndBookmarksStore.FILE_NAME)
            val merged = store.annotationsByKey.value["id:12345"]
            assertNotNull(merged)
            assertEquals("Local note", merged.note)
            assertEquals(listOf(4, 19), merged.bookmarks.map { it.pageOneBased })
        } finally {
            helper.close()
            PlatformFs.deleteRecursively(tmpDir)
        }
    }

    @Test
    fun fontStoreFallsBackToDefaultWhenCustomFontFileMissingOnDisk() {
        val tmpDir = PlatformFs.createTempDir("p2_font_missing")
        try {
            val prefs = InMemoryKeyValueStore()
            prefs.edit {
                putString(FontStore.KEY_APP_FONT_CHOICE, AppFontChoice.CUSTOM.prefKey)
                putString(FontStore.KEY_CUSTOM_FONT_NAME, "RestoredFont")
                putString(FontStore.KEY_CUSTOM_FONT_FILE, "does_not_exist.ttf")
            }
            val store = FontStore(prefs = prefs, appSupportDir = tmpDir, loadInitialAsync = false)
            assertEquals(AppFontChoice.DEFAULT, store.state.value.choice)
            assertFalse(store.state.value.hasCustomFile)
        } finally {
            PlatformFs.deleteRecursively(tmpDir)
        }
    }

    @Test
    fun cloudflareBridgeRefCountsOfflineReaderSessionsAcrossTransitions() {
        val bridge = CloudflareChallengeBridge(clockMs = { 5_000L })
        assertTrue(bridge.canPresentInteractiveChallenge())

        bridge.setOfflineReaderSessionActive(sessionToken = 101L, active = true)
        assertFalse(bridge.canPresentInteractiveChallenge())

        bridge.setOfflineReaderSessionActive(sessionToken = 102L, active = true)
        assertFalse(bridge.canPresentInteractiveChallenge())

        bridge.setOfflineReaderSessionActive(sessionToken = 101L, active = false)
        assertFalse(bridge.canPresentInteractiveChallenge())

        bridge.setOfflineReaderSessionActive(sessionToken = 102L, active = false)
        assertTrue(bridge.canPresentInteractiveChallenge())
    }

    @Test
    fun settingsSearchIndexCoversUpdateAndWizardWithoutDeadIosKeys() {
        val keys = SettingsSearchIndex.defaultEntries.map { it.key }.toSet()
        assertFalse("volume_override" in keys)
        assertFalse("maximum_notification" in keys)
        assertFalse("fetch_metadata" in keys)

        val updateHits = SettingsSearchIndex.search("update")
        assertTrue(updateHits.any { it.key == "check_update" })

        val wizardHits = SettingsSearchIndex.search("wizard")
        assertTrue(wizardHits.any { it.key == "meta_run_onboarding" })
    }
}
