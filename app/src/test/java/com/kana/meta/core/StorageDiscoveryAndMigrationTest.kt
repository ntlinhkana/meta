package com.kana.meta.core

import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.OnboardingDefaults
import com.kana.meta.data.storage.LocalLibraryScanner
import com.kana.meta.data.storage.StorageTree
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.charset.StandardCharsets

class StorageDiscoveryAndMigrationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun resolveDownloadDirsForRoots_discoversCanonicalFlatSiblingAndDirectDownloadFolders() = runBlocking {
        val pkgDir = tempFolder.newFolder("Android", "data", "com.kana.meta")
        val filesRoot = File(pkgDir, "files").apply { mkdirs() }
        val canonicalDir = StorageTree.downloadDirForRoot(filesRoot).apply { mkdirs() }
        val flatFilesDownloadDir = File(filesRoot, "Download").apply { mkdirs() }
        val siblingNclientDownloadDir = File(File(pkgDir, StorageTree.MAIN_FOLDER_NAME), "Download").apply { mkdirs() }
        val directDownloadRoot = tempFolder.newFolder("CustomTransfer", "Download")

        createTinyGallery(canonicalDir, "Gallery_Canonical", 701001, pageCount = 2)
        createTinyGallery(flatFilesDownloadDir, "Gallery_Flat", 701002, pageCount = 3)
        createTinyGallery(siblingNclientDownloadDir, "Gallery_Sibling", 701003, pageCount = 4)
        createTinyGallery(directDownloadRoot, "Gallery_Direct", 701004, pageCount = 1)

        val resolved = StorageTree.resolveDownloadDirsForRoots(
            listOf(filesRoot, directDownloadRoot)
        )
        val canonicalPaths = resolved.map { it.canonicalPath }.toSet()

        assertTrue("Must include canonical files/NClientV3/Download", canonicalDir.canonicalPath in canonicalPaths)
        assertTrue("Must include flat files/Download", flatFilesDownloadDir.canonicalPath in canonicalPaths)
        assertTrue("Must include sibling <pkg>/NClientV3/Download", siblingNclientDownloadDir.canonicalPath in canonicalPaths)
        assertTrue("Must include direct Download root", directDownloadRoot.canonicalPath in canonicalPaths)
        assertEquals(canonicalDir.canonicalPath, resolved.first().canonicalPath)

        val scanner = LocalLibraryScanner(storageTree = null)
        val scanned = scanner.scanDirectories(resolved, TitleType.PRETTY)
        val scannedIds = scanned.map { it.id }.toSet()
        assertEquals(setOf(701001, 701002, 701003, 701004), scannedIds)
    }

    @Test
    fun scanDirectories_deduplicatesSameGalleryAcrossMultipleRootsKeepingRicherCopy() = runBlocking {
        val rootA = tempFolder.newFolder("RootA")
        val rootB = tempFolder.newFolder("RootB")
        val dirA = StorageTree.downloadDirForRoot(rootA).apply { mkdirs() }
        val dirB = StorageTree.downloadDirForRoot(rootB).apply { mkdirs() }

        createTinyGallery(dirA, "Duplicate_Manga_Partial", 702001, pageCount = 2)
        createTinyGallery(dirB, "Duplicate_Manga_Complete", 702001, pageCount = 5)

        val dirs = StorageTree.resolveDownloadDirsForRoots(listOf(rootA, rootB))
        val scanner = LocalLibraryScanner(storageTree = null)
        val scanned = scanner.scanDirectories(dirs, TitleType.PRETTY)

        assertEquals(1, scanned.size)
        assertEquals(702001, scanned.first().id)
        assertEquals(5, scanned.first().pageFiles.size)
        assertTrue(scanned.first().folderPath.contains("Duplicate_Manga_Complete"))
    }

    @Test
    fun canonicalWritePathRemainsFrozenAtNClientV3DownloadAndRemapsForeignLegacySavePath() {
        val releaseFiles = File("/storage/emulated/0/Android/data/com.kana.meta/files")
        val debugFiles = File("/storage/emulated/0/Android/data/com.kana.meta.debug/files")

        assertEquals(
            File("/storage/emulated/0/Android/data/com.kana.meta/files/NClientV3/Download").path,
            StorageTree.downloadDirForRoot(releaseFiles).path
        )
        assertEquals(
            File("/storage/emulated/0/Android/data/com.kana.meta.debug/files/NClientV3/Download").path,
            StorageTree.downloadDirForRoot(debugFiles).path
        )

        val remappedRelease = OnboardingDefaults.resolveSafeSavePath(
            savedPath = "/storage/emulated/0/Android/data/com.IlFforever.nclientv3/files",
            currentPackageName = "com.kana.meta",
            defaultPackageRoot = releaseFiles.path,
            isSavedPathReadable = false
        )
        assertEquals(releaseFiles.path, remappedRelease)

        val remappedDebug = OnboardingDefaults.resolveSafeSavePath(
            savedPath = "/storage/emulated/0/Android/data/com.kana.meta/files",
            currentPackageName = "com.kana.meta.debug",
            defaultPackageRoot = debugFiles.path,
            isSavedPathReadable = false
        )
        assertEquals(debugFiles.path, remappedDebug)

        val nonexistentRoot = File(tempFolder.root, "does_not_exist_root")
        val resolved = StorageTree.resolveDownloadDirsForRoots(listOf(nonexistentRoot))
        assertEquals(1, resolved.size)
        assertFalse(resolved.first().exists())
    }

    private fun createTinyGallery(parent: File, name: String, id: Int, pageCount: Int): File {
        val dir = File(parent, name).apply { mkdirs() }
        File(dir, ".$id").writeText("")
        val nomedia = """{"id":$id,"media_id":"$id","num_pages":$pageCount,"title":{"pretty":"$name","english":"$name","japanese":""},"tags":[]}"""
        File(dir, ".nomedia").writeText(nomedia, StandardCharsets.UTF_8)
        for (p in 1..pageCount) {
            File(dir, String.format("%03d.jpg", p)).writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()))
        }
        return dir
    }
}
