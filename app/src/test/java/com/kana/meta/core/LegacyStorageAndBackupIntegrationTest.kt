package com.kana.meta.core

import com.kana.meta.core.model.Language
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.data.storage.LocalLibraryScanner
import com.kana.meta.data.storage.StorageTree
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.charset.StandardCharsets

class LegacyStorageAndBackupIntegrationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun resolveDownloadDirsAndScan_loads6Digit7DigitNomediaAndBareFoldersAcrossDefaultAndSharedPaths() = runBlocking {
        val fakeExternalRoot = tempFolder.newFolder("Android", "data", "com.kana.meta.debug", "files")
        val fakeSharedRoot = tempFolder.newFolder("storage", "emulated", "0")
        val fakeDirectNClientRoot = File(fakeSharedRoot, "NClientV3")

        val appDownloadDir = StorageTree.downloadDirForRoot(fakeExternalRoot).apply { mkdirs() }
        val sharedDownloadDir = StorageTree.downloadDirForRoot(fakeSharedRoot).apply { mkdirs() }

        val resolved = StorageTree.resolveDownloadDirsForRoots(
            listOf(fakeExternalRoot, fakeSharedRoot, fakeDirectNClientRoot)
        )
        assertEquals(2, resolved.size)
        assertEquals(appDownloadDir.absolutePath, resolved[0].absolutePath)
        assertEquals(sharedDownloadDir.absolutePath, resolved[1].absolutePath)

        val g6Dir = File(appDownloadDir, "Sample_Six_Digit_Doujin").apply { mkdirs() }
        File(g6Dir, ".674013").writeText("")
        File(g6Dir, ".nomedia").writeText(
            """
            {
              "id": 674013,
              "media_id": "3401122",
              "upload_date": 1700000000,
              "num_favorites": 9821,
              "num_pages": 3,
              "title": {
                "pretty": "Six Digit Pretty",
                "english": "[Artist Six] Six Digit English",
                "japanese": "六桁タイトル"
              },
              "tags": [
                {"id": 12227, "name": "english", "type": "language", "count": 500000},
                {"id": 9001, "name": "artist six", "type": "artist", "count": 120},
                {"id": 8001, "name": "original", "type": "parody", "count": 90000}
              ]
            }
            """.trimIndent(),
            StandardCharsets.UTF_8
        )
        File(g6Dir, "001.jpg").writeBytes(byteArrayOf(1, 2, 3))
        File(g6Dir, "002.webp").writeBytes(byteArrayOf(4, 5, 6))
        File(g6Dir, "003.png").writeBytes(byteArrayOf(7, 8, 9))
        File(g6Dir, "004.jpg").writeBytes(byteArrayOf())

        val g7Dir = File(sharedDownloadDir, "Seven_Digit_Work.DUP1").apply { mkdirs() }
        File(g7Dir, ".1234567").writeText("")
        File(g7Dir, ".nomedia").writeText(
            """
            {
              "id": 1234567,
              "media_id": "4500099",
              "upload_date": 1710000000,
              "num_favorites": 412,
              "num_pages": 5,
              "title": {
                "pretty": "Seven Digit Work",
                "english": "[Group Seven] Seven Digit Work",
                "japanese": "七桁作品"
              },
              "tags": [
                {"id": 6346, "name": "japanese", "type": "language", "count": 400000},
                {"id": 777, "name": "group seven", "type": "group", "count": 45},
                {"id": 888, "name": "blue archive", "type": "parody", "count": 4500}
              ]
            }
            """.trimIndent(),
            StandardCharsets.UTF_8
        )
        for (i in 1..5) {
            File(g7Dir, "%03d.webp".format(i)).writeBytes(byteArrayOf(i.toByte(), 10, 20))
        }

        val bareDir = File(sharedDownloadDir, "Legacy_Bare_Folder_Without_Nomedia").apply { mkdirs() }
        File(bareDir, ".512345").writeText("")
        File(bareDir, "001.jpg").writeBytes(byteArrayOf(9, 8, 7))
        File(bareDir, "002.jpg").writeBytes(byteArrayOf(6, 5, 4))

        val scanner = LocalLibraryScanner(storageTree = null)
        val scanned = scanner.scanDirectories(resolved, preferredTitle = TitleType.PRETTY)

        assertEquals(3, scanned.size)

        val item6 = scanned.firstOrNull { it.id == 674013 }
        assertNotNull(item6)
        assertEquals("Six Digit Pretty", item6!!.title)
        assertEquals(3, item6.pageFiles.size)
        assertEquals(0, item6.pageFiles[0].index)
        assertEquals(2, item6.pageFiles[2].index)
        assertTrue(item6.pageFiles[0].localPath!!.endsWith("001.jpg"))
        assertTrue(item6.pageFiles[1].localPath!!.endsWith("002.webp"))
        assertTrue(item6.pageFiles[2].localPath!!.endsWith("003.png"))
        assertEquals(Language.ENGLISH, item6.language)
        assertEquals(9821, item6.favoriteCount)
        assertEquals("Artist Six", item6.tags.primaryArtistOrGroup())
        assertEquals("Original", item6.tags.primaryParody())
        assertTrue(item6.hasNomediaMetadata)

        val item7 = scanned.firstOrNull { it.id == 1234567 }
        assertNotNull(item7)
        assertEquals("Seven Digit Work", item7!!.title)
        assertEquals(5, item7.pageFiles.size)
        assertEquals(Language.JAPANESE, item7.language)
        assertEquals("Group Seven", item7.tags.primaryArtistOrGroup())
        assertEquals("Blue Archive", item7.tags.primaryParody())
        assertTrue(item7.hasNomediaMetadata)

        val itemBare = scanned.firstOrNull { it.id == 512345 }
        assertNotNull(itemBare)
        assertEquals("Legacy_Bare_Folder_Without_Nomedia", itemBare!!.title)
        assertEquals(2, itemBare.pageFiles.size)
        assertEquals(Language.UNKNOWN, itemBare.language)
        assertFalse(itemBare.hasNomediaMetadata)
        assertEquals(2, scanner.countOnDiskPages(bareDir))
        assertEquals(3, scanner.countOnDiskPages(g6Dir))
    }

    @Test
    fun writeNomediaMetadata_roundTripsLosslesslyThroughParseLocalFolder() {
        val dir = tempFolder.newFolder("roundtrip_gallery")
        File(dir, "001.webp").writeBytes(byteArrayOf(11, 22, 33))
        File(dir, "002.webp").writeBytes(byteArrayOf(44, 55, 66))
        File(dir, ".7654321").writeText("")
        File(dir, ".nomedia").writeText(
            """
            {
              "id": 7654321,
              "media_id": "555111",
              "upload_date": 1720000000,
              "num_favorites": 77,
              "num_pages": 2,
              "title": {
                "pretty": "Roundtrip Pretty",
                "english": "Roundtrip English",
                "japanese": "往復テスト"
              },
              "tags": [
                {"id": 29963, "name": "chinese", "type": "language", "count": 100000},
                {"id": 300, "name": "sole female", "type": "tag", "count": 200000}
              ]
            }
            """.trimIndent(),
            StandardCharsets.UTF_8
        )

        val scanner = LocalLibraryScanner(storageTree = null)
        val first = scanner.parseLocalFolder(dir, TitleType.ENGLISH)!!
        assertEquals("Roundtrip English", first.title)
        assertEquals(Language.CHINESE, first.language)

        val rewrittenDir = tempFolder.newFolder("roundtrip_rewritten")
        File(rewrittenDir, "001.webp").writeBytes(byteArrayOf(11, 22, 33))
        File(rewrittenDir, "002.webp").writeBytes(byteArrayOf(44, 55, 66))
        scanner.writeNomediaMetadata(rewrittenDir, first.detail!!)

        assertTrue(File(rewrittenDir, ".7654321").isFile)
        assertTrue(File(rewrittenDir, ".nomedia").isFile)

        val reparsed = scanner.parseLocalFolder(rewrittenDir, TitleType.JAPANESE)!!
        assertEquals(7654321, reparsed.id)
        assertEquals("往復テスト", reparsed.title)
        assertEquals(Language.CHINESE, reparsed.language)
        assertEquals(77, reparsed.favoriteCount)
        assertEquals(1, reparsed.tags.forType(TagType.TAG).size)
        assertEquals("sole female", reparsed.tags.forType(TagType.TAG).first().name)
    }
}
