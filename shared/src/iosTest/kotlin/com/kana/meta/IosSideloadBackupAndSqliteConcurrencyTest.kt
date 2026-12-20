package com.kana.meta

import com.kana.meta.core.policy.OtaUpdatePolicy
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.data.storage.StorageTree
import com.kana.meta.platform.KeyValueStoreFactory
import com.kana.meta.platform.MetaSqliteDriver
import com.kana.meta.platform.PlatformFs
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import platform.Foundation.NSNumber
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalForeignApi::class)
class IosSideloadBackupAndSqliteConcurrencyTest {

    @Test
    fun storageTreeExcludesBulkDirsFromBackupAndKeepsBackupFolderEligible() {
        val fs = PlatformFs.fileSystem
        val root = PlatformFs.createTempDir("meta_ios_backup_excl")
        try {
            val flagFile = root / "flag_test.bin"
            PlatformFs.atomicWriteBytes(flagFile, byteArrayOf(1, 2, 3, 4))
            assertTrue(PlatformFs.setExcludedFromBackup(flagFile, true))
            assertEquals(true, readExcludedFromBackupFlag(flagFile.toString()))
            assertTrue(PlatformFs.setExcludedFromBackup(flagFile, false))
            assertEquals(false, readExcludedFromBackupFlag(flagFile.toString()))

            val prefs = KeyValueStoreFactory.open("ios_backup_excl_settings", secure = false)
            val settings = SettingsStore(prefs)
            settings.setSavePath(root.toString())
            val tree = StorageTree(settingsStore = settings, fs = fs)
            tree.ensureDirectories()

            assertEquals(true, readExcludedFromBackupFlag(tree.downloadFolder.toString()))
            assertEquals(true, readExcludedFromBackupFlag(tree.zipFolder.toString()))
            assertEquals(true, readExcludedFromBackupFlag(tree.pdfFolder.toString()))
            assertEquals(true, readExcludedFromBackupFlag(tree.updateFolder.toString()))
            assertEquals(true, readExcludedFromBackupFlag(tree.torrentFolder.toString()))
            assertFalse(readExcludedFromBackupFlag(tree.backupFolder.toString()) == true)
        } finally {
            runCatching { fs.deleteRecursively(root) }
        }
    }

    @Test
    fun otaTeamIdCompatibilityAndSecureKeyValueSecretsRoundtrip() {
        assertTrue(OtaUpdatePolicy.isPackageCompatibleForInPlaceUpdate("com.kana.meta", "com.kana.meta"))
        assertTrue(OtaUpdatePolicy.isPackageCompatibleForInPlaceUpdate("com.kana.meta.ABCDE12345", "com.kana.meta"))
        assertFalse(OtaUpdatePolicy.isPackageCompatibleForInPlaceUpdate("com.kana.meta.debug", "com.kana.meta"))
        assertFalse(OtaUpdatePolicy.isPackageCompatibleForInPlaceUpdate("com.other.reader", "com.kana.meta"))

        val secure = KeyValueStoreFactory.open("ios_sec_proxy_audit_test", secure = true)
        try {
            secure.edit(commit = true) {
                clear()
                putString("proxy_username", "alice")
                putString("proxy_password", "s3cr3t!")
                putString("user_access_token", "tok_live_987")
            }
            assertEquals("alice", secure.getString("proxy_username", null))
            assertEquals("s3cr3t!", secure.getString("proxy_password", null))
            assertEquals("tok_live_987", secure.getString("user_access_token", null))

            secure.edit(commit = true) { remove("proxy_password") }
            assertEquals(null, secure.getString("proxy_password", null))
            assertEquals("alice", secure.getString("proxy_username", null))

            secure.edit(commit = true) { clear() }
            assertEquals(null, secure.getString("proxy_username", null))
            assertEquals(null, secure.getString("user_access_token", null))
        } finally {
            secure.edit(commit = true) { clear() }
        }
    }

    @Test
    fun sqliteNestedSavepointsConcurrencyShrinkMemoryAndPostCloseThrow(): Unit = runBlocking<Unit> {
        val fs = PlatformFs.fileSystem
        val root = PlatformFs.createTempDir("meta_ios_sqlite_conc")
        val dbPath = root / "Entries.db"
        val db = MetaSqliteDriver.open(dbPath)
        try {
            db.exec("CREATE TABLE IF NOT EXISTS Kv (id INTEGER PRIMARY KEY, val TEXT)")
            db.transaction { outer ->
                outer.exec("INSERT INTO Kv (id, val) VALUES (?, ?)", listOf(1, "outer"))
                runCatching {
                    outer.transaction { inner ->
                        inner.exec("INSERT INTO Kv (id, val) VALUES (?, ?)", listOf(2, "rolled_back"))
                        error("force_inner_rollback")
                    }
                }
            }
            assertEquals("outer", db.querySingleString("SELECT val FROM Kv WHERE id = 1"))
            assertEquals(null, db.querySingleString("SELECT val FROM Kv WHERE id = 2"))

            val writers = (0 until 4).map { w ->
                async(Dispatchers.Default) {
                    repeat(25) { i ->
                        val key = 100 + w * 100 + i
                        db.transaction { tx ->
                            tx.exec("INSERT OR REPLACE INTO Kv (id, val) VALUES (?, ?)", listOf(key, "w$w-$i"))
                        }
                    }
                }
            }
            val readers = (0 until 4).map {
                async(Dispatchers.Default) {
                    repeat(25) {
                        val c = db.querySingleInt("SELECT COUNT(*) FROM Kv") ?: 0
                        assertTrue(c >= 1)
                    }
                }
            }
            (writers + readers).awaitAll()
            assertEquals(101, db.querySingleInt("SELECT COUNT(*) FROM Kv"))

            db.shrinkMemory()
            db.close()
            assertFailsWith<Throwable> {
                db.querySingleInt("SELECT COUNT(*) FROM Kv")
            }
        } finally {
            runCatching { db.close() }
            runCatching { fs.deleteRecursively(root) }
        }
    }

    private fun readExcludedFromBackupFlag(path: String): Boolean? {
        val backupKey = NSURLIsExcludedFromBackupKey ?: "NSURLIsExcludedFromBackupKey"
        val url = NSURL.fileURLWithPath(path)
        val values = url.resourceValuesForKeys(listOf(backupKey), error = null) ?: return null
        val raw = values[backupKey] ?: return null
        return when (raw) {
            is Boolean -> raw
            is NSNumber -> raw.boolValue
            else -> null
        }
    }
}
