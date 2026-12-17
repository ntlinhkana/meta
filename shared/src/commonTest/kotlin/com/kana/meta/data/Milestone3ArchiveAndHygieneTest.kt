package com.kana.meta.data

import coil3.request.CachePolicy
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.Page
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.SavedImageConfig
import com.kana.meta.data.archive.ArchiveDocumentEngine
import com.kana.meta.data.archive.ArchivePageUri
import com.kana.meta.data.archive.ArchiveResumeStore
import com.kana.meta.data.archive.ComicInfoXmlCodec
import com.kana.meta.data.archive.LocalContainerFormat
import com.kana.meta.data.archive.NaturalPathComparator
import com.kana.meta.data.archive.ParsedArchiveUri
import com.kana.meta.data.archive.PooledZipArchiveReader
import com.kana.meta.data.cache.CoverImageRequestFactory
import com.kana.meta.data.storage.CacheHygieneManager
import com.kana.meta.data.storage.LocalLibraryIndex
import com.kana.meta.data.storage.LocalLibraryScanner
import com.kana.meta.data.storage.LocalLibrarySnapshotStore
import com.kana.meta.data.storage.StorageTree
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.platform.KeyValueStoreFactory
import com.kana.meta.platform.PlatformCoilSupport
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformPaths
import com.kana.meta.platform.PlatformPdfEngine
import com.kana.meta.platform.PlatformTime
import com.kana.meta.platform.PlatformZip
import com.kana.meta.platform.ZipCompression
import com.kana.meta.ui.screens.reader.ReaderImageRequestFactory
import kotlinx.coroutines.test.runTest
import okio.Path
import okio.Path.Companion.toPath
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Milestone3ArchiveAndHygieneTest {

    @Test
    fun archiveUriRoundTripsUtf8SpacesPlusAndSpecialChars() {
        val rawPath = "/var/mobile/Containers/Data/On My iPhone/Manga [100% + Vol #2]/日本語?.cbz"
        val rawEntry = "ch 01/002+bonus#1&a=b.png"
        val zipUri = ArchivePageUri.forZipEntry(rawPath, rawEntry)
        assertTrue(ArchivePageUri.isArchiveUri(zipUri))
        val parsedZip = ArchivePageUri.parse(zipUri) as? ParsedArchiveUri.ZipEntryRef
        assertNotNull(parsedZip)
        assertEquals(rawPath, parsedZip.filePath)
        assertEquals(rawEntry, parsedZip.entryName)

        val pdfUri = ArchivePageUri.forPdfPage("/tmp/Book [424242].pdf", 7)
        val parsedPdf = ArchivePageUri.parse(pdfUri) as? ParsedArchiveUri.PdfPageRef
        assertNotNull(parsedPdf)
        assertEquals("/tmp/Book [424242].pdf", parsedPdf.filePath)
        assertEquals(7, parsedPdf.pageZeroBased)

        assertTrue(CoverImageRequestFactory.resolveDataModel(zipUri) is String)
        assertEquals(zipUri, CoverImageRequestFactory.resolveDataModel(zipUri))
        val readerReq = ReaderImageRequestFactory.buildRequest(
            context = PlatformCoilSupport.platformContext(),
            galleryId = 424242,
            page = Page(0, zipUri, zipUri, localPath = zipUri)
        )
        assertEquals(CachePolicy.DISABLED, readerReq.diskCachePolicy)
        assertEquals(zipUri, readerReq.data.toString())
    }

    @Test
    fun naturalPathComparatorOrdersNumericRunsCorrectly() {
        val input = listOf(
            "ch2/10.jpg",
            "ch10/1.jpg",
            "ch2/2.jpg",
            "ch2/001.jpg",
            "ch1/20.jpg"
        )
        val sorted = input.sortedWith(NaturalPathComparator)
        assertEquals(
            listOf(
                "ch1/20.jpg",
                "ch2/001.jpg",
                "ch2/2.jpg",
                "ch2/10.jpg",
                "ch10/1.jpg"
            ),
            sorted
        )
    }

    @Test
    fun comicInfoCodecRoundTripsAndUnescapesEntities() {
        val detail = GalleryDetail(
            id = 512345,
            mediaId = 9988,
            titlePretty = "Tom & Jerry <Special>",
            titleEnglish = "Tom & Jerry <Special>",
            titleJapanese = "",
            favoriteCount = 10,
            uploadDateMillis = 1_700_000_000_000L,
            pageCount = 18,
            coverUrl = "",
            thumbnailUrl = "",
            pages = emptyList(),
            tags = TagList.fromFlatList(
                listOf(
                    Tag(1, "artist_one", 10, TagType.ARTIST),
                    Tag(2, "circle_alpha", 5, TagType.GROUP),
                    Tag(3, "full color", 99, TagType.TAG)
                )
            ),
            language = Language.ENGLISH
        )
        val encoded = ComicInfoXmlCodec.encode(detail, TitleType.PRETTY)
        val decoded = ComicInfoXmlCodec.parse(encoded)
        assertNotNull(decoded)
        assertEquals(512345, decoded.galleryId)
        assertEquals("Tom & Jerry <Special>", decoded.title)
        assertEquals(Language.ENGLISH, decoded.language)
        assertEquals(18, decoded.pageCount)
        assertTrue(decoded.tags.forType(TagType.ARTIST).any { it.name == "artist_one" })
        assertTrue(decoded.tags.forType(TagType.GROUP).any { it.name == "circle_alpha" })
        assertTrue(decoded.tags.forType(TagType.TAG).any { it.name == "full color" })
    }

    @Test
    fun pooledZipAndScannerScanCbzEnforceLimitsAndPersistSnapshot() = runTest {
        val fs = PlatformFs.fileSystem
        val root = PlatformFs.createTempDir("m3_cbz_test")
        try {
            val dlDir = root / "NClientV3" / "Download"
            val zipDir = root / "NClientV3" / "ZIP"
            val coverRoot = root / "app_support"
            fs.createDirectories(dlDir)
            fs.createDirectories(zipDir)
            fs.createDirectories(coverRoot)

            val cbzPath = zipDir / "Test Manga [333444].cbz"
            val pngBytes = buildMinimalPng(16, 16)
            val comicInfo = """
                <?xml version="1.0" encoding="utf-8"?>
                <ComicInfo>
                  <Title>Decoded Archive Title &amp; More</Title>
                  <Writer>Artist X</Writer>
                  <Web>https://nhentai.net/g/333444/</Web>
                </ComicInfo>
            """.trimIndent().encodeToByteArray()

            PlatformZip.writeZip(cbzPath) { w ->
                w.writeEntryBytes("10.png", pngBytes, ZipCompression.DEFLATE)
                w.writeEntryBytes("2.png", pngBytes, ZipCompression.STORE)
                w.writeEntryBytes("ComicInfo.xml", comicInfo, ZipCompression.DEFLATE)
                w.writeEntryBytes("__MACOSX/._2.png", byteArrayOf(1, 2, 3), ZipCompression.STORE)
                w.writeEntryBytes("../evil.png", pngBytes, ZipCompression.STORE)
            }

            val entries = PooledZipArchiveReader.listEntries(cbzPath, fs)
            assertNotNull(entries)
            assertFalse(entries.any { it.name.contains("..") })

            val (overRes, foundOver) = PooledZipArchiveReader.readEntryBounded(
                archivePath = cbzPath,
                entryName = "10.png",
                maxInMemoryBytes = 10L,
                fs = fs
            )
            assertTrue(foundOver)
            assertTrue(overRes.exceededLimit)
            assertNull(overRes.bytes)

            val scanner = LocalLibraryScanner(
                storageTree = null,
                fs = fs,
                archiveCoverRootDirProvider = { coverRoot }
            )
            val snapshotPath = coverRoot / LocalLibrarySnapshotStore.SNAPSHOT_FILE_NAME
            val snapshotStore = LocalLibrarySnapshotStore(snapshotPath, fs)
            val index = LocalLibraryIndex(
                downloadDirsProvider = { listOf(dlDir) },
                primaryWriteDirProvider = { dlDir },
                findFolderById = { null },
                scanner = scanner,
                titleTypeProvider = { TitleType.PRETTY },
                snapshotStore = snapshotStore,
                fs = fs,
                archiveDirsProvider = { listOf(zipDir) },
                archiveCoverRootDirProvider = { coverRoot }
            )

            val records = index.rescanNow(forceFullVerify = true, userInitiated = true)
            val rec = records[333444]
            assertNotNull(rec)
            assertEquals(2, rec.archivePageUrisByNumber.size)
            val firstUri = rec.archivePageUrisByNumber[1]
            val secondUri = rec.archivePageUrisByNumber[2]
            assertNotNull(firstUri)
            assertNotNull(secondUri)
            assertTrue(firstUri.contains("entry=2.png"))
            assertTrue(secondUri.contains("entry=10.png"))
            assertNotNull(rec.coverFile)
            assertTrue(fs.exists(rec.coverFile!!))

            val item = rec.localGalleryItem
            assertNotNull(item)
            assertEquals(LocalContainerFormat.CBZ, item.containerFormat)
            assertEquals("CBZ", item.toSummary().formatBadge)
            assertEquals("Decoded Archive Title & More", item.title)

            val pageBytes = ArchiveDocumentEngine.readArchivePageBytes(firstUri, fs = fs)
            assertNotNull(pageBytes)
            assertTrue(pageBytes.contentEquals(pngBytes))

            val coldEntries = snapshotStore.loadEntries()
            assertEquals(1, coldEntries.size)
            val rebuiltItem = coldEntries[0].toLocalGalleryItem(TitleType.PRETTY)
            assertEquals(LocalContainerFormat.CBZ, rebuiltItem.containerFormat)
            assertTrue(ArchivePageUri.isArchiveUri(rebuiltItem.pageFiles[0].imageUrl))
        } finally {
            ArchiveDocumentEngine.closeAllSessions()
            PlatformFs.deleteRecursively(root)
        }
    }

    @Test
    fun pdfArchiveScanCoverAndResumePersistenceWork() = runTest {
        val fs = PlatformFs.fileSystem
        val root = PlatformFs.createTempDir("m3_pdf_test")
        try {
            val coverRoot = root / "app_support"
            fs.createDirectories(coverRoot)
            val pdfPath = root / "Sample Book [654321].pdf"
            PlatformFs.atomicWriteBytes(pdfPath, buildMinimalTwoPagePdfBytes())

            val scanned = ArchiveDocumentEngine.scanArchiveFile(
                archivePath = pdfPath,
                coverRootDir = coverRoot,
                preferredTitle = TitleType.PRETTY,
                fs = fs
            )
            assertNotNull(scanned)
            val (item, snap) = scanned
            assertEquals(LocalContainerFormat.PDF, item.containerFormat)
            assertEquals(654321, item.id)
            assertEquals(2, item.pageFiles.size)
            assertEquals(2, snap.pageWidths.size)
            assertTrue(item.coverFilePath.isNotBlank())
            assertTrue(fs.exists(item.coverFilePath.toPath()))

            val renderedJpg = PlatformPdfEngine.renderPageEncodedJpeg(pdfPath, 0, 200, 400, 80)
            assertNotNull(renderedJpg)
            assertTrue(renderedJpg.size > 16)

            val resumeFile = coverRoot / ArchiveResumeStore.FILE_NAME
            val resumeStore = ArchiveResumeStore(resumeFile, fs)
            resumeStore.setResumePage(pdfPath.toString(), 2)
            assertEquals(2, resumeStore.getResumePage(pdfPath.toString()))
        } finally {
            ArchiveDocumentEngine.closeAllSessions()
            PlatformFs.deleteRecursively(root)
        }
    }

    @Test
    fun cacheHygieneComputesBreakdownAndSweepsTempAndOrphanCovers() = runTest {
        val fs = PlatformFs.fileSystem
        val root = PlatformFs.createTempDir("m3_hygiene_test")
        try {
            val docs = root / "docs"
            val appSupport = root / "support"
            val cache = root / "cache"
            fs.createDirectories(docs)
            fs.createDirectories(appSupport)
            fs.createDirectories(cache)

            val kv = KeyValueStoreFactory.open("test_hygiene_${PlatformTime.currentTimeMillis()}", secure = false)
            val settingsStore = SettingsStore(prefs = kv)
            settingsStore.setSavePath(docs.toString())
            val storageTree = StorageTree(settingsStore = settingsStore, fs = fs)
            storageTree.ensureDirectories()

            val coversDir = appSupport / ArchiveDocumentEngine.COVER_DIR_NAME
            fs.createDirectories(coversDir)
            val activeCover = coversDir / "live_cover.jpg"
            val orphanCover = coversDir / "orphan_cover.jpg"
            val sharedDir = cache / "shared_pages"
            val tempPagesDir = cache / ArchiveDocumentEngine.TEMP_PAGES_DIR_NAME
            val apiCacheDir = cache / "meta_api_cache"
            val coilDir = cache / "coil_image_cache"
            val orphanPart = storageTree.downloadFolder / "ghost [999].cbz.part"
            fs.createDirectories(sharedDir)
            fs.createDirectories(tempPagesDir)
            fs.createDirectories(apiCacheDir)
            fs.createDirectories(coilDir)

            PlatformFs.atomicWriteBytes(activeCover, ByteArray(256) { 1 })
            PlatformFs.atomicWriteBytes(orphanCover, ByteArray(512) { 2 })
            PlatformFs.atomicWriteBytes(sharedDir / "share_1.jpg", ByteArray(300) { 3 })
            PlatformFs.atomicWriteBytes(tempPagesDir / "temp_1.jpg", ByteArray(400) { 4 })
            PlatformFs.atomicWriteBytes(apiCacheDir / "entry.lz4", ByteArray(1024) { 5 })
            PlatformFs.atomicWriteBytes(coilDir / "img.0", ByteArray(2048) { 6 })
            PlatformFs.atomicWriteBytes(orphanPart, ByteArray(128) { 7 })

            val hygiene = CacheHygieneManager(
                storageTree = storageTree,
                databasePath = appSupport / "Entries.db",
                appSupportDir = appSupport,
                cacheDir = cache,
                offlineLibraryBytesProvider = { 10_000L },
                protectedDownloadIdsProvider = { setOf(111) },
                liveArchiveCoverPathsProvider = { setOf(activeCover.toString()) },
                fs = fs
            )

            val snap = hygiene.computeBreakdown()
            assertEquals(10_000L, snap.offlineLibraryBytes)
            assertEquals(2048L, snap.coilImageCacheBytes)
            assertEquals(1024L, snap.apiMetadataCacheBytes)
            assertTrue(snap.archiveCacheBytes >= 256L + 512L + 400L)
            assertTrue(snap.tempAndOrphanBytes >= 300L + 128L)

            val report = hygiene.sweepAllTempAndOrphansNow()
            assertTrue(report.deletedFileCount >= 3)
            assertTrue(fs.exists(activeCover))
            assertFalse(fs.exists(orphanCover))
            assertFalse(fs.exists(sharedDir / "share_1.jpg"))
            assertFalse(fs.exists(tempPagesDir / "temp_1.jpg"))
        } finally {
            PlatformFs.deleteRecursively(root)
        }
    }

    private fun buildMinimalPng(width: Int, height: Int): ByteArray {
        val rowBytes = 1 + width * 3
        val raw = ByteArray(rowBytes * height)
        for (y in 0 until height) {
            val rowStart = y * rowBytes
            raw[rowStart] = 0
            for (x in 0 until width) {
                raw[rowStart + 1 + x * 3] = 220.toByte()
                raw[rowStart + 2 + x * 3] = 80.toByte()
                raw[rowStart + 3 + x * 3] = 40.toByte()
            }
        }
        val adler = computeAdler32(raw)
        val zlibBlock = ByteArray(2 + 5 + raw.size + 4)
        zlibBlock[0] = 0x78
        zlibBlock[1] = 0x01
        zlibBlock[2] = 0x01
        val len = raw.size
        val nlen = len xor 0xFFFF
        zlibBlock[3] = (len and 0xFF).toByte()
        zlibBlock[4] = ((len ushr 8) and 0xFF).toByte()
        zlibBlock[5] = (nlen and 0xFF).toByte()
        zlibBlock[6] = ((nlen ushr 8) and 0xFF).toByte()
        raw.copyInto(zlibBlock, destinationOffset = 7)
        val adlerPos = 7 + raw.size
        zlibBlock[adlerPos] = ((adler ushr 24) and 0xFF).toByte()
        zlibBlock[adlerPos + 1] = ((adler ushr 16) and 0xFF).toByte()
        zlibBlock[adlerPos + 2] = ((adler ushr 8) and 0xFF).toByte()
        zlibBlock[adlerPos + 3] = (adler and 0xFF).toByte()

        val ihdr = ByteArray(13)
        writeIntBe(ihdr, 0, width)
        writeIntBe(ihdr, 4, height)
        ihdr[8] = 8
        ihdr[9] = 2
        ihdr[10] = 0
        ihdr[11] = 0
        ihdr[12] = 0

        val out = ArrayList<Byte>()
        val sig = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        sig.forEach { out.add(it) }
        appendPngChunk(out, "IHDR", ihdr)
        appendPngChunk(out, "IDAT", zlibBlock)
        appendPngChunk(out, "IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun appendPngChunk(dst: MutableList<Byte>, type: String, data: ByteArray) {
        val header = ByteArray(4)
        writeIntBe(header, 0, data.size)
        header.forEach { dst.add(it) }
        val typeBytes = type.encodeToByteArray()
        typeBytes.forEach { dst.add(it) }
        data.forEach { dst.add(it) }
        val crcInput = ByteArray(typeBytes.size + data.size)
        typeBytes.copyInto(crcInput, 0)
        data.copyInto(crcInput, typeBytes.size)
        val crc = computeCrc32(crcInput)
        val crcBytes = ByteArray(4)
        writeIntBe(crcBytes, 0, crc)
        crcBytes.forEach { dst.add(it) }
    }

    private fun writeIntBe(dst: ByteArray, off: Int, v: Int) {
        dst[off] = ((v ushr 24) and 0xFF).toByte()
        dst[off + 1] = ((v ushr 16) and 0xFF).toByte()
        dst[off + 2] = ((v ushr 8) and 0xFF).toByte()
        dst[off + 3] = (v and 0xFF).toByte()
    }

    private fun computeAdler32(data: ByteArray): Int {
        var s1 = 1
        var s2 = 0
        for (b in data) {
            s1 = (s1 + (b.toInt() and 0xFF)) % 65521
            s2 = (s2 + s1) % 65521
        }
        return (s2 shl 16) or s1
    }

    private fun computeCrc32(data: ByteArray): Int {
        var crc = 0xFFFFFFFF.toInt()
        for (b in data) {
            crc = crc xor (b.toInt() and 0xFF)
            repeat(8) {
                crc = if ((crc and 1) != 0) {
                    (crc ushr 1) xor 0xEDB88320.toInt()
                } else {
                    crc ushr 1
                }
            }
        }
        return crc xor 0xFFFFFFFF.toInt()
    }

    private fun buildMinimalTwoPagePdfBytes(): ByteArray {
        val sb = StringBuilder()
        sb.append("%PDF-1.4\n")
        val offsets = ArrayList<Int>()

        fun addObj(body: String) {
            offsets.add(sb.length)
            sb.append("${offsets.size} 0 obj\n")
            sb.append(body)
            sb.append("\nendobj\n")
        }

        addObj("<< /Type /Catalog /Pages 2 0 R >>")
        addObj("<< /Type /Pages /Kids [3 0 R 4 0 R] /Count 2 >>")
        addObj("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 200 400] /Resources << >> /Contents 5 0 R >>")
        addObj("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 400 200] /Resources << >> /Contents 6 0 R >>")
        val stream1 = "1 0 0 rg 0 0 200 400 re f"
        val stream2 = "0 0 1 rg 0 0 400 200 re f"
        addObj("<< /Length ${stream1.length} >>\nstream\n$stream1\nendstream")
        addObj("<< /Length ${stream2.length} >>\nstream\n$stream2\nendstream")

        val xrefOffset = sb.length
        sb.append("xref\n0 ${offsets.size + 1}\n")
        sb.append("0000000000 65535 f \n")
        for (off in offsets) {
            val padded = off.toString().padStart(10, '0')
            sb.append("$padded 00000 n \n")
        }
        sb.append("trailer\n<< /Size ${offsets.size + 1} /Root 1 0 R >>\n")
        sb.append("startxref\n$xrefOffset\n%%EOF\n")
        return sb.toString().encodeToByteArray()
    }
}
