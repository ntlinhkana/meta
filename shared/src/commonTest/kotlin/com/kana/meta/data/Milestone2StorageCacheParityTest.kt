package com.kana.meta.data

import com.kana.meta.core.model.FeedPage
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.Page
import com.kana.meta.core.model.ReadingStatus
import com.kana.meta.core.model.Size
import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.ApiCachePolicy
import com.kana.meta.core.policy.CacheFreshness
import com.kana.meta.core.policy.GalleryPagesCodec
import com.kana.meta.core.policy.HistoryPruningPolicy
import com.kana.meta.core.util.UrlUtils
import com.kana.meta.core.util.WyHash
import com.kana.meta.data.cache.MetaApiCache
import com.kana.meta.data.cache.MetaLz4Codec
import com.kana.meta.data.db.EntriesDatabaseHelper
import com.kana.meta.data.db.MetaDatabase
import com.kana.meta.data.storage.DownloadRootStatus
import com.kana.meta.data.storage.LocalLibraryIndex
import com.kana.meta.data.storage.LocalLibraryScanner
import com.kana.meta.data.storage.LocalLibrarySnapshotEntry
import com.kana.meta.data.storage.LocalLibrarySnapshotStore
import com.kana.meta.platform.PlatformFs
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okio.Buffer
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Milestone2StorageCacheParityTest {

    @BeforeTest
    fun resetHost() {
        UrlUtils.configuredMirror = UrlUtils.ORIGINAL_HOST
    }

    private fun remoteDetail(id: Int = 424242): GalleryDetail = GalleryDetail(
        id = id,
        mediaId = 778899,
        titlePretty = "Pretty Title $id",
        titleEnglish = "[Artist] English Title $id",
        titleJapanese = "日本語 $id",
        favoriteCount = 1234,
        uploadDateMillis = 1_700_000_000_000L,
        pageCount = 2,
        coverUrl = "https://t.nhentai.net/galleries/778899/cover.webp.webp",
        thumbnailUrl = "https://t.nhentai.net/galleries/778899/thumb.webp",
        pages = listOf(
            Page(0, "https://i.nhentai.net/galleries/778899/1.webp", width = 1280, height = 1800),
            Page(1, "https://i.nhentai.net/galleries/778899/2.jpg", width = 1280, height = 1800)
        ),
        tags = TagList.fromFlatList(
            listOf(
                Tag(12227, "english", 100000, TagType.LANGUAGE),
                Tag(20905, "full color", 82000, TagType.TAG),
                Tag(99001, "testartist", 500, TagType.ARTIST),
                Tag(-1001, "synthetic negative", 1, TagType.GROUP)
            )
        ),
        language = Language.ENGLISH,
        maxSize = Size(1280, 1800),
        minSize = Size(1280, 1800)
    )

    @Test
    fun sqliteV15SevenIndicesPragmasAndOrphanPreservationWork() = runTest {
        val dir = PlatformFs.createTempDir("m2_sqlite_v15")
        try {
            val helper = EntriesDatabaseHelper(dir / "Entries.db")
            val db = MetaDatabase(helper)

            assertEquals(4, EntriesDatabaseHelper.CANONICAL_TAG_INDICES.size)
            assertEquals(7, EntriesDatabaseHelper.CANONICAL_ALL_INDICES.size)
            assertEquals(2, db.db.querySingleInt("PRAGMA temp_store"))
            val cacheSize = db.db.querySingleInt("PRAGMA cache_size") ?: 0
            assertTrue(cacheSize == -4096 || cacheSize == -8192, "Unexpected PRAGMA cache_size: $cacheSize")

            val allIndices = HashSet<String>()
            db.db.query("SELECT name FROM sqlite_master WHERE type='index' AND name NOT LIKE 'sqlite_%'") { row ->
                allIndices.add(row.getString(0).orEmpty())
            }
            assertTrue(
                allIndices.containsAll(EntriesDatabaseHelper.CANONICAL_ALL_INDICES),
                "Missing v15 indices: ${EntriesDatabaseHelper.CANONICAL_ALL_INDICES - allIndices}"
            )

            val historyOnly = remoteDetail(10001)
            val resumeOnly = remoteDetail(10002)
            val orphan = remoteDetail(10003)

            db.upsertGallery(historyOnly)
            db.addHistory(historyOnly.toSummary(), configuredCap = 100)
            db.upsertGallery(resumeOnly)
            db.setResumePage(10002, 5)
            db.upsertGallery(orphan)

            helper.clearOrphanedGalleries(db.db)

            assertNotNull(db.getGalleryById(10001), "History-referenced Gallery must survive clearOrphanedGalleries")
            assertNotNull(db.getGalleryById(10002), "Resume-referenced Gallery must survive clearOrphanedGalleries")
            assertNull(db.getGalleryById(10003), "Unreferenced orphan Gallery must be deleted")
            assertTrue(
                historyOnly.tags.allTags.none { false } && db.getTagsByIds(listOf(-1001)).isEmpty(),
                "Synthetic negative tags must never be written into Tags table"
            )

            db.close()
        } finally {
            PlatformFs.deleteRecursively(dir)
        }
    }

    @Test
    fun metaDatabasePreservesRemotePagesSupportsOfflineStatusStubsAndBucketedQueries() = runTest {
        val dir = PlatformFs.createTempDir("m2_db_integrity")
        try {
            val helper = EntriesDatabaseHelper(dir / "Entries.db")
            val db = MetaDatabase(helper)

            val remote = remoteDetail(20001)
            db.upsertGallery(remote)

            val localOverwriteAttempt = GalleryDetail(
                id = 20001,
                mediaId = 0,
                titlePretty = "",
                titleEnglish = "",
                titleJapanese = "",
                favoriteCount = 0,
                uploadDateMillis = 0L,
                pageCount = 2,
                coverUrl = "/storage/local/cover.jpg",
                thumbnailUrl = "/storage/local/thumb.jpg",
                pages = listOf(
                    Page(0, "file:///storage/local/001.jpg", localPath = "/storage/local/001.jpg"),
                    Page(1, "file:///storage/local/002.jpg", localPath = "/storage/local/002.jpg")
                ),
                tags = TagList(),
                language = Language.ENGLISH,
                isLocal = true
            )
            db.upsertGallery(localOverwriteAttempt)

            val reloaded = db.getGalleryById(20001)
            assertNotNull(reloaded)
            assertEquals(778899, reloaded.mediaId)
            assertEquals(1234, reloaded.favoriteCount)
            assertEquals("Pretty Title 20001", reloaded.titlePretty)
            assertTrue(reloaded.coverUrl.endsWith("/cover.webp.webp"))
            assertTrue(reloaded.pages.first().imageUrl.startsWith("https://i.nhentai.net/galleries/778899/1.webp"))

            db.setGalleryStatusById(998877, ReadingStatus("Reading", 0x7F0000FF), fallbackTitle = "Offline Stub")
            val counts = db.getStatusCounts()
            assertEquals(1, counts["Reading"])
            val readingList = db.getGalleriesForStatus("Reading", TitleType.PRETTY)
            assertEquals(1, readingList.size)
            assertEquals(998877, readingList.first().id)
            assertEquals(1, db.getAssignedStatusMangaCount())
            db.removeGalleryStatusByIds(listOf(998877))
            assertEquals(0, db.getAssignedStatusMangaCount())

            db.db.exec(
                "INSERT INTO History(id, mediaId, title, thumbType, time) VALUES(?, ?, ?, ?, ?)",
                listOf(20001, 778899, "Legacy Secs Title", "0", 1_700_000_000L)
            )
            val hist = db.getHistoryWithTimestamps(100)
            assertEquals(1, hist.size)
            assertEquals(1_700_000_000_000L, hist.first().timestampMillis)
            assertEquals("Pretty Title 20001", hist.first().summary.titlePretty)
            assertTrue(hist.first().summary.rawTagIds.contains(20905))
            assertEquals(20001, db.getMostRecentHistoryGalleryId())

            db.setResumePage(20001, 14)
            assertEquals(mapOf(20001 to 14), db.getAllResumePages())

            db.addPendingDownloadStubsBatch(listOf(501 to "Stub 501", 502 to "Stub 502", -1 to "Invalid"))
            assertEquals(2, db.getAllPendingDownloads().size)

            val bucketSizesToTest = listOf(1, 3, 17, 400, 950)
            for (n in bucketSizesToTest) {
                val sampleTags = (1..n).map { i ->
                    Tag(id = 300_000 + i, name = "btag_${n}_$i", count = i, type = TagType.TAG)
                }
                db.bulkUpsertScrapedTags(sampleTags)
                val queried = db.getTagsByIds(sampleTags.map { it.id })
                assertEquals(n, queried.size)
            }

            db.removeHistoryBatch(listOf(20001))
            assertEquals(0, db.getHistoryCount())
            assertEquals(1000L, HistoryPruningPolicy.normalizeEpochMillis(1L))
            assertEquals(1_700_000_000_000L, HistoryPruningPolicy.normalizeEpochMillis(1_700_000_000_000L))

            db.close()
        } finally {
            PlatformFs.deleteRecursively(dir)
        }
    }

    @Test
    fun galleryPagesCodecStripsLeadingZerosOnNumericStemsAndPreservesDoubleExtensions() {
        val pages = listOf(
            Page(0, "https://i.nhentai.net/galleries/55/001.jpg"),
            Page(1, "https://i.nhentai.net/galleries/55/010.webp"),
            Page(2, "https://i.nhentai.net/galleries/55/000.png"),
            Page(3, "https://i.nhentai.net/galleries/55/cover.webp.webp")
        )
        val encoded = GalleryPagesCodec.encodeV2Relative(
            coverUrl = "https://t.nhentai.net/galleries/55/cover.webp.webp",
            thumbnailUrl = "https://t.nhentai.net/galleries/55/thumb.jpg.webp",
            pages = pages
        )
        assertEquals("4;/cover.webp.webp;/thumb.jpg.webp;/1.jpg;/10.webp;/0.png;/cover.webp.webp;", encoded)

        val pollutedRaw = "3;/cover.webp.webp;/thumb.webp;/001.jpg;/012.png;/000.jpg;"
        val decoded = GalleryPagesCodec.decode(pollutedRaw, mediaId = 55)
        assertEquals("https://i.nhentai.net/galleries/55/1.jpg", decoded.pages[0].imageUrl)
        assertEquals("https://i.nhentai.net/galleries/55/12.png", decoded.pages[1].imageUrl)
        assertEquals("https://i.nhentai.net/galleries/55/0.jpg", decoded.pages[2].imageUrl)
        assertEquals("https://t.nhentai.net/galleries/55/1t.jpg", decoded.pages[0].thumbUrl)
    }

    @Test
    fun wyHashAndMetaApiCacheMlz5MigrationAndSequenceFencingWork() = runTest {
        val samples = listOf("", "a", "abc", "feed:home|q=|s=popular-week", "日本語タイトル🌸★_0123456789abcdef_long_key_exceeding_48_bytes")
        for (s in samples) {
            assertEquals(WyHash.hashString64(s, 0L), WyHash.hashString64(s, 0L))
            val b = s.encodeToByteArray()
            assertEquals(WyHash.hash64(b), WyHash.hash64(b))
        }
        assertNotEquals(WyHash.hashString64("alpha"), WyHash.hashString64("beta"))
        assertTrue(WyHash.diskFileName128("key", prefix = "f", suffix = ".json").matches(Regex("^f_[0-9a-f]{32}\\.json$")))
        assertEquals(
            ApiCachePolicy.buildFeedCacheKey("home", "q", SortType.POPULAR_WEEKLY, Language.ALL, "", TitleType.PRETTY, 1),
            ApiCachePolicy.buildFeedCacheKey("home", "q", SortType.POPULAR_WEEKLY, Language.ALL, "", TitleType.JAPANESE, 1)
        )

        val fs = PlatformFs.fileSystem
        val root = PlatformFs.createTempDir("m2_api_cache_mlz5")
        try {
            var nowMs = 1_700_000_000_000L
            val cache = MetaApiCache(diskDir = root, clockMs = { nowMs }, fs = fs)

            val summary = GallerySummary(
                id = 31337,
                mediaId = 99911,
                title = "Pretty Name",
                thumbnailUrl = "https://t3.nhentai.net/galleries/99911/thumb.jpg",
                pageCount = 12,
                language = Language.ENGLISH,
                titlePretty = "Pretty Name",
                titleEnglish = "English Name",
                titleJapanese = "日本語名",
                rawTagIds = setOf(12227, 20905)
            )
            val feed1 = FeedPage(galleries = listOf(summary), page = 1, totalPages = 5)
            val feed2 = FeedPage(galleries = listOf(summary.copy(id = 31338)), page = 2, totalPages = 5)
            val key1 = ApiCachePolicy.buildFeedCacheKey("home", "", SortType.POPULAR_WEEKLY, Language.ALL, "|ra=0", TitleType.PRETTY, 1)
            val key2 = ApiCachePolicy.buildFeedCacheKey("home", "", SortType.POPULAR_WEEKLY, Language.ALL, "|ra=0", TitleType.PRETTY, 2)

            cache.putFeed(key1, feed1)
            cache.putFeed(key2, feed2)
            cache.putExpandedRelated(31337, Language.ENGLISH, "|ra=0", listOf(summary))
            cache.flushDiskForTest()

            val f1Path = root / ApiCachePolicy.diskFileNameForKey(key1, "f")
            assertTrue(fs.exists(f1Path))
            val rawDiskBytes = fs.read(f1Path) { readByteArray() }
            assertEquals('M'.code.toByte(), rawDiskBytes[0])
            assertEquals('L'.code.toByte(), rawDiskBytes[1])
            assertEquals('Z'.code.toByte(), rawDiskBytes[2])
            assertEquals('5'.code.toByte(), rawDiskBytes[3])

            cache.clearMemoryOnly()
            val diskLookup = cache.getFeed(key1)
            assertNotNull(diskLookup.value)
            assertEquals("English Name", diskLookup.value!!.galleries.first().titleEnglish)
            assertEquals("日本語名", diskLookup.value!!.galleries.first().titleJapanese)
            assertTrue(31337.let { diskLookup.value!!.galleries.first().rawTagIds.contains(20905) })

            cache.invalidateFeedPagesFrom("home", "", SortType.POPULAR_WEEKLY, Language.ALL, "|ra=0", fromPage = 2)
            cache.flushDiskForTest()
            assertNotNull(cache.getFeed(key1).value)
            assertNull(cache.getFeed(key2).value)

            cache.invalidateAllRelated()
            cache.flushDiskForTest()
            assertNull(cache.getExpandedRelated(31337, Language.ENGLISH, "|ra=0").value)

            val legacyCacheDir = root / "legacy_mig"
            fs.createDirectories(legacyCacheDir)
            val migKey = "detail:88888"
            val legacyFile = legacyCacheDir / ApiCachePolicy.legacySha256DiskFileNameForKey(migKey, "d")
            val wyFile = legacyCacheDir / ApiCachePolicy.diskFileNameForKey(migKey, "d")
            val legacyEnv = buildJsonObject {
                put("v", 2)
                put("k", migKey)
                put("t", nowMs)
                put(
                    "p",
                    buildJsonObject {
                        put("id", 88888)
                        put("mediaId", 1234)
                        put("tp", "Migrated")
                        put("te", "Migrated")
                        put("tj", "")
                        put("favs", 1)
                        put("up", 1L)
                        put("pc", 0)
                        put("cover", "")
                        put("thumb", "")
                        put("pages", JsonArray(emptyList()))
                        put("tags", JsonArray(emptyList()))
                        put("lang", Language.UNKNOWN.name)
                        put("related", JsonArray(emptyList()))
                        put("onlineFav", false)
                        put("commentCount", 7)
                        put("isLocal", false)
                        put("maxW", 0)
                        put("maxH", 0)
                        put("minW", 0)
                        put("minH", 0)
                    }
                )
            }
            fs.write(legacyFile) { writeUtf8(legacyEnv.toString()) }
            val activeTmp = legacyCacheDir / "active.json.tmp"
            fs.write(activeTmp) { writeUtf8("partial") }

            val cache2 = MetaApiCache(diskDir = legacyCacheDir, clockMs = { nowMs }, fs = fs)
            val migLoaded = cache2.getDetail(88888)
            assertNotNull(migLoaded.value)
            assertEquals(7, migLoaded.value!!.commentCount)
            assertTrue(fs.exists(wyFile), "Legacy 40-hex file must migrate atomically to 32-hex WyHash file on hit")
            assertFalse(fs.exists(legacyFile))
            assertTrue(fs.exists(activeTmp), "Fresh <60s .tmp file must NOT be deleted")
        } finally {
            PlatformFs.deleteRecursively(root)
        }
    }

    @Test
    fun snapshotV2ReadsV1AndMlz4RoundtripsAndLocalIndexPreventsCatastrophicWipe() = runTest {
        val fs = PlatformFs.fileSystem
        val root = PlatformFs.createTempDir("m2_snap_v2_wipe")
        try {
            val snapPath = root / LocalLibrarySnapshotStore.SNAPSHOT_FILE_NAME
            val store = LocalLibrarySnapshotStore(snapPath, fs)

            val entries = listOf(
                LocalLibrarySnapshotEntry(
                    dirPath = (root / "Download" / "Test_12345").toString(),
                    dirMtimeSec = 1_700_000_500L,
                    nomediaMtimeSec = 1_700_000_400L,
                    galleryId = 12345,
                    mediaId = 9988,
                    uploadDateMillis = 1_700_000_000_000L,
                    favoriteCount = 77,
                    expectedTotalPages = 2,
                    hasNomediaMetadata = true,
                    titlePretty = "V2 Snapshot Pretty",
                    titleEnglish = "V2 Snapshot English",
                    titleJapanese = "V2 日本語 🌸",
                    coverRelativeName = "001.jpg",
                    pageNumbers = intArrayOf(1, 2),
                    pageRelativeNames = listOf("001.jpg", "002.webp"),
                    tags = TagList.fromFlatList(listOf(Tag(20905, "full color", 82000, TagType.TAG))),
                    totalSizeBytes = 1_234_567L,
                    pageWidths = intArrayOf(1280, 1400),
                    pageHeights = intArrayOf(1800, 2000)
                )
            )
            store.saveEntries(entries)
            val savedRaw = fs.read(snapPath) { readByteArray() }
            assertEquals('M'.code.toByte(), savedRaw[0])
            assertEquals('L'.code.toByte(), savedRaw[1])
            assertEquals('Z'.code.toByte(), savedRaw[2])
            assertEquals('4'.code.toByte(), savedRaw[3])

            val loadedV2 = store.loadEntries()
            assertEquals(1, loadedV2.size)
            assertEquals(1_234_567L, loadedV2[0].totalSizeBytes)
            assertEquals(1280, loadedV2[0].pageWidths[0])
            assertEquals(2000, loadedV2[0].pageHeights[1])
            assertTrue(store.snapshotFileSizeBytes() > 0L)

            val v1Buf = Buffer()
            v1Buf.writeInt(0x4D4C5353)
            v1Buf.writeInt(1)
            v1Buf.writeInt(1)
            val dirBytes = (root / "Download" / "V1_Entry").toString().encodeToByteArray()
            v1Buf.writeInt(dirBytes.size).write(dirBytes)
            v1Buf.writeLong(100L).writeLong(90L)
            v1Buf.writeInt(54321).writeInt(111).writeLong(1000L).writeInt(5).writeInt(1).writeByte(0)
            for (s in listOf("V1 Title", "V1 Eng", "", "001.jpg")) {
                val b = s.encodeToByteArray()
                v1Buf.writeInt(b.size).write(b)
            }
            v1Buf.writeInt(1).writeInt(1)
            val p1Bytes = "001.jpg".encodeToByteArray()
            v1Buf.writeInt(p1Bytes.size).write(p1Bytes)
            v1Buf.writeInt(0)
            v1Buf.writeInt(0x4D4C5345)
            PlatformFs.atomicWriteBytes(snapPath, v1Buf.readByteArray())

            val loadedV1 = store.loadEntries()
            assertEquals(1, loadedV1.size)
            assertEquals(54321, loadedV1[0].galleryId)
            assertEquals(0L, loadedV1[0].totalSizeBytes)

            store.saveEntries(entries)
            val missingRoot = root / "MissingMountRoot"
            val scanner = LocalLibraryScanner(storageTree = null, fs = fs)
            val index = LocalLibraryIndex(
                downloadDirsProvider = { listOf(missingRoot) },
                findFolderById = { null },
                scanner = scanner,
                titleTypeProvider = { TitleType.PRETTY },
                snapshotStore = store,
                fs = fs
            )
            index.hydrateSnapshotNowForTest()
            assertNotNull(index.getRecord(12345), "getRecord must be pure memory lookup even if folder unmounted")

            index.rescanNow(forceFullVerify = false, userInitiated = false)
            assertNotNull(index.getRecord(12345), "Wipe guard must preserve hydrated entry on MISSING root")
            assertEquals(1, index.items.value.size)
            assertTrue(index.diagnostics.value.snapshotWipePrevented)
            assertEquals(DownloadRootStatus.MISSING, index.diagnostics.value.roots.firstOrNull()?.status)
        } finally {
            PlatformFs.deleteRecursively(root)
        }
    }

    @Test
    fun metaApiCacheWrittenSeqBarrierSurvivesColdRestartAndBlocksSupersededReads() = runTest {
        val fs = PlatformFs.fileSystem
        val root = PlatformFs.createTempDir("m2_api_cache_seq_barrier")
        try {
            var nowMs = 1_700_000_000_000L
            val summary = GallerySummary(
                id = 90909,
                mediaId = 55501,
                title = "Seq Barrier Gallery",
                thumbnailUrl = "https://t3.nhentai.net/galleries/55501/thumb.jpg",
                pageCount = 8,
                language = Language.ENGLISH
            )
            val feedKey = ApiCachePolicy.buildFeedCacheKey("home", "", SortType.POPULAR_WEEKLY, Language.ALL, "|ra=0", TitleType.PRETTY, 1)
            val feed = FeedPage(galleries = listOf(summary), page = 1, totalPages = 3)

            val writerCache = MetaApiCache(diskDir = root, clockMs = { nowMs }, fs = fs)
            writerCache.putFeed(feedKey, feed)
            writerCache.putExpandedRelated(90909, Language.ENGLISH, "|ra=0", listOf(summary))
            writerCache.flushDiskForTest()

            val coldCache = MetaApiCache(diskDir = root, clockMs = { nowMs }, fs = fs)
            val warmHit = coldCache.getFeed(feedKey)
            assertEquals(CacheFreshness.FRESH, warmHit.freshness, "Cold-hydrated disk entry with writtenSeq == 0 must not be falsely treated as superseded")
            assertNotNull(warmHit.value)

            coldCache.invalidateAllFeeds()
            val afterFeedInv = coldCache.getFeed(feedKey)
            assertEquals(CacheFreshness.MISS, afterFeedInv.freshness, "invalidateAllFeeds must immediately return MISS even before disk delete completes")
            assertNull(afterFeedInv.value)
            assertEquals(CacheFreshness.FRESH, coldCache.getExpandedRelated(90909, Language.ENGLISH, "|ra=0").freshness)

            coldCache.flushDiskForTest()
            coldCache.putFeed(feedKey, feed)
            coldCache.clearAllMemoryAndMarkInvalidated()
            val afterGlobalMark = coldCache.getFeed(feedKey)
            assertEquals(CacheFreshness.MISS, afterGlobalMark.freshness)
            assertNull(afterGlobalMark.value)
        } finally {
            PlatformFs.deleteRecursively(root)
        }
    }
}
