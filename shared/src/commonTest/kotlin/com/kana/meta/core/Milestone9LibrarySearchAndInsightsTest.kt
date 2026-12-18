package com.kana.meta.core

import com.kana.meta.core.model.Language
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.Page
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagType
import com.kana.meta.core.policy.GalleryCodeJumpPolicy
import com.kana.meta.core.policy.GalleryCodeJumpTarget
import com.kana.meta.core.policy.LibraryFilterState
import com.kana.meta.core.policy.LibraryGroupBy
import com.kana.meta.core.policy.LibraryLengthBucket
import com.kana.meta.core.policy.LibraryProgressBucket
import com.kana.meta.core.policy.LibraryShelfPolicy
import com.kana.meta.core.policy.OnlineQueryCompiler
import com.kana.meta.core.policy.SmartShelfPreset
import com.kana.meta.core.policy.TriStateFilterChipState
import com.kana.meta.core.util.CivilDate
import com.kana.meta.data.archive.LocalContainerFormat
import com.kana.meta.data.db.EntriesDatabaseHelper
import com.kana.meta.data.db.MetaDatabase
import com.kana.meta.data.network.CloudflareChallengeBridge
import com.kana.meta.data.network.HttpClientProvider
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.data.prefs.GalleryNotesAndBookmarksStore
import com.kana.meta.data.prefs.MetaAuthStore
import com.kana.meta.data.prefs.ReadingAnalyticsStore
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.data.sync.FavoriteSyncEngine
import com.kana.meta.data.sync.SingleFavoriteSyncOutcome
import com.kana.meta.platform.InMemoryKeyValueStore
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformLocalDate
import com.kana.meta.platform.PlatformPaths
import com.kana.meta.platform.PlatformTime
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okio.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Milestone9LibrarySearchAndInsightsTest {

    private fun makeLocalItem(
        id: Int,
        folderPath: String,
        pages: Int,
        format: LocalContainerFormat = LocalContainerFormat.FOLDER,
        language: Language = Language.ENGLISH,
        artists: List<String> = emptyList(),
        modifiedMillis: Long = 1_000L
    ): LocalGalleryItem {
        val artistTags = artists.mapIndexed { idx, name ->
            Tag(id = 1000 + idx, count = 10, name = name, type = TagType.ARTIST)
        }
        val pageList = List(pages) { p ->
            Page(index = p, imageUrl = "$folderPath/${p + 1}.jpg")
        }
        return LocalGalleryItem(
            id = id,
            folderPath = folderPath,
            folderName = folderPath.substringAfterLast('/'),
            title = "Title $id",
            coverFilePath = "$folderPath/1.jpg",
            pageFiles = pageList,
            uploadDateMillis = 500L,
            lastModifiedMillis = modifiedMillis,
            favoriteCount = 0,
            tags = TagList.fromFlatList(artistTags),
            language = language,
            hasNomediaMetadata = true,
            detail = null,
            sortTitle = "Title $id",
            sortDateMillis = modifiedMillis,
            sortPageCount = pages,
            sortArtist = artists.firstOrNull().orEmpty(),
            sortGroup = "",
            totalSizeBytes = pages * 1024L,
            containerFormat = format
        )
    }

    @Test
    fun libraryShelfPolicySmartPresetsTriStateRandomAndGrouping() {
        val folderShortUnread = makeLocalItem(
            id = 101,
            folderPath = "/shelfA/item101",
            pages = 16,
            format = LocalContainerFormat.FOLDER,
            language = Language.ENGLISH,
            artists = listOf("Hatsune Miku"),
            modifiedMillis = 100L
        )
        val cbzInProgressLong = makeLocalItem(
            id = 102,
            folderPath = "/shelfA/item102.cbz",
            pages = 120,
            format = LocalContainerFormat.CBZ,
            language = Language.JAPANESE,
            artists = listOf("miku hatsune"),
            modifiedMillis = 500L
        )
        val pdfCompleted = makeLocalItem(
            id = -1,
            folderPath = "/shelfB/itemPdf.pdf",
            pages = 40,
            format = LocalContainerFormat.PDF,
            language = Language.CHINESE,
            artists = emptyList(),
            modifiedMillis = 300L
        )
        val all = listOf(folderShortUnread, cbzInProgressLong, pdfCompleted)
        val resumeById = mapOf(102 to 24)
        val archiveByPath = mapOf("/shelfB/itemPdf.pdf" to 40)
        val favs = setOf(101)

        val unreadShort = LibraryFilterState.fromPreset(SmartShelfPreset.UNREAD_SHORT)
        assertEquals(
            listOf(101),
            all.filter {
                LibraryShelfPolicy.matchesFilter(
                    it,
                    unreadShort,
                    LibraryShelfPolicy.resolveResumePageForLocalItem(it, resumeById, archiveByPath),
                    favs
                )
            }.map { it.id }
        )

        val archivesOnly = LibraryFilterState.fromPreset(SmartShelfPreset.ARCHIVES_ONLY)
        assertEquals(
            listOf(102, -1),
            all.filter {
                LibraryShelfPolicy.matchesFilter(
                    it,
                    archivesOnly,
                    LibraryShelfPolicy.resolveResumePageForLocalItem(it, resumeById, archiveByPath),
                    favs
                )
            }.map { it.id }
        )

        val excludeJapaneseAndShort = LibraryFilterState.EMPTY
            .withLanguage(Language.JAPANESE, TriStateFilterChipState.EXCLUDE)
            .withLength(LibraryLengthBucket.SHORT, TriStateFilterChipState.EXCLUDE)
            .withProgress(LibraryProgressBucket.COMPLETED, TriStateFilterChipState.INCLUDE)
        assertEquals(
            listOf(-1),
            all.filter {
                LibraryShelfPolicy.matchesFilter(
                    it,
                    excludeJapaneseAndShort,
                    LibraryShelfPolicy.resolveResumePageForLocalItem(it, resumeById, archiveByPath),
                    favs
                )
            }.map { it.id }
        )

        val seeded1 = LibraryShelfPolicy.sortDeterministicRandom(all, seed = 424242L).map { it.folderPath }
        val seeded2 = LibraryShelfPolicy.sortDeterministicRandom(all, seed = 424242L).map { it.folderPath }
        val seeded3 = LibraryShelfPolicy.sortDeterministicRandom(all, seed = 999999L).map { it.folderPath }
        assertEquals(seeded1, seeded2)
        assertTrue(seeded1.toSet() == seeded3.toSet())

        val artistSections = LibraryShelfPolicy.buildGroupedSections(
            items = all,
            groupBy = LibraryGroupBy.ARTIST,
            collapsedKeys = setOf("${LibraryGroupBy.ARTIST.storageKey}:__unspecified__")
        )
        assertEquals(2, artistSections.size)
        val mergedArtistSection = artistSections[0]
        assertEquals(2, mergedArtistSection.totalCount)
        assertFalse(mergedArtistSection.collapsed)
        val unspecSection = artistSections[1]
        assertEquals("Unspecified", unspecSection.title)
        assertEquals(1, unspecSection.totalCount)
        assertTrue(unspecSection.collapsed)
        assertTrue(unspecSection.items.isEmpty())

        val rail = LibraryShelfPolicy.buildContinueReadingRail(all, resumeById, archiveByPath)
        assertEquals(1, rail.size)
        assertEquals(102, rail[0].first.id)
        assertEquals(24, rail[0].second)
    }

    @Test
    fun galleryCodeJumpPolicyParsesUrlsPrefixesAndRejectsBareYears() {
        assertEquals(GalleryCodeJumpTarget(177013, null), GalleryCodeJumpPolicy.parseJumpTarget("177013"))
        assertEquals(GalleryCodeJumpTarget(177013, 42), GalleryCodeJumpPolicy.parseJumpTarget("https://nhentai.net/g/177013/42/"))
        assertEquals(GalleryCodeJumpTarget(384192, null), GalleryCodeJumpPolicy.parseJumpTarget("sauce: 384192"))
        assertEquals(GalleryCodeJumpTarget(265918, null), GalleryCodeJumpPolicy.parseJumpTarget("g/265918"))

        assertNull(GalleryCodeJumpPolicy.parseJumpTarget("1999"))
        assertNull(GalleryCodeJumpPolicy.parseJumpTarget("2025"))
        assertEquals(GalleryCodeJumpTarget(2025, null), GalleryCodeJumpPolicy.parseJumpTarget("#2025"))

        val clip = GalleryCodeJumpPolicy.extractClipboardJumpTarget("Check out https://nhentai.net/g/512345/7/")
        assertEquals(GalleryCodeJumpTarget(512345, 7), clip)

        val spans = GalleryCodeJumpPolicy.findInlineJumpSpans("Read #177013 and sauce:265918 (from 2024)")
        assertEquals(2, spans.size)
        assertEquals(177013, spans[0].target.galleryId)
        assertEquals(265918, spans[1].target.galleryId)

        assertNotNull(GalleryCodeJumpPolicy.shouldAutoOpenTargetOnSubmit("177013", hasActiveAdvancedFilters = false))
        assertNull(GalleryCodeJumpPolicy.shouldAutoOpenTargetOnSubmit("177013", hasActiveAdvancedFilters = true))
    }

    @Test
    fun onlineQueryCompilerHandlesLanguagePrecedenceExemptionsAndRemovableClauses() {
        assertEquals(
            Language.ALL,
            OnlineQueryCompiler.resolveEffectiveFeedLanguage(
                rawQuery = "artist:michiking language:japanese",
                configuredFeedLanguage = Language.ENGLISH,
                applyGlobalFeedLanguage = true
            )
        )
        assertEquals(
            Language.ENGLISH,
            OnlineQueryCompiler.resolveEffectiveFeedLanguage(
                rawQuery = "artist:michiking",
                configuredFeedLanguage = Language.ENGLISH,
                applyGlobalFeedLanguage = true
            )
        )

        val positive = OnlineQueryCompiler.extractPositiveExplicitTagNames(
            """artist:michiking tag:"full color" -loli pages:>=20"""
        )
        assertTrue("michiking" in positive)
        assertTrue("full color" in positive)
        assertFalse("loli" in positive)

        val removable = OnlineQueryCompiler.splitRemovableQueryClauses(
            """artist:michiking -tag:yaoi pages:>=20"""
        )
        assertEquals(3, removable.size)
        assertEquals("Artist: michiking", removable[0].displayLabel)
        assertEquals("-tag:yaoi pages:>=20", removable[0].remainingQuery)
        assertEquals("−Tag: yaoi", removable[1].displayLabel)
        assertEquals("pages:>=20", removable[2].displayLabel)

        assertEquals(
            "artist:\"michiking_\" pages:>=20",
            OnlineQueryCompiler.normalizeExplicitQualifiers("""a:"michiking_" pages:>=20""")
        )
    }

    @Test
    fun notesAndBookmarksStoreSupportsOnlineAndArchiveKeysAndMergeImport() = runBlocking {
        val fs = PlatformFs.fileSystem
        val root = PlatformPaths.cacheDir / "m9_notes_${PlatformTime.currentTimeMillis()}"
        fs.createDirectories(root)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val file = root / "meta_gallery_notes.json"
            val store = GalleryNotesAndBookmarksStore(file = file, fs = fs, scope = scope)
            assertEquals("id:177013", GalleryNotesAndBookmarksStore.canonicalKey(177013, "/x"))
            assertEquals("path:/shelf/book.cbz", GalleryNotesAndBookmarksStore.canonicalKey(-1, "/shelf/book.cbz"))

            store.updateRating(177013, null, 5)
            store.updateNote(177013, null, "Great shading")
            store.upsertBookmark(177013, null, 12, "Climax")
            store.upsertBookmark(177013, null, 3, "Intro")

            val ann = store.getForGallery(177013)
            assertNotNull(ann)
            assertEquals(5, ann.rating)
            assertEquals("Great shading", ann.note)
            assertEquals(listOf(3, 12), ann.bookmarks.map { it.pageOneBased })

            val exported = store.exportRawJson()
            assertTrue(exported.contains("Great shading"))

            store.removeBookmark(177013, null, 3)
            assertEquals(listOf(12), store.getForGallery(177013)?.bookmarks?.map { it.pageOneBased })

            delay(150L)
            store.reloadFromDisk()
            assertEquals(5, store.getForGallery(177013)?.rating)

            val other = GalleryNotesAndBookmarksStore(file = root / "other.json", fs = fs, scope = scope)
            other.updateNote(-1, "/shelf/local.zip", "Local archive note")
            other.upsertBookmark(177013, null, 19, "Epilogue")
            val mergedInput = other.exportRawJson()

            store.importRawJson(mergedInput, merge = true)
            assertEquals(listOf(12, 19), store.getForGallery(177013)?.bookmarks?.map { it.pageOneBased })
            assertEquals("Local archive note", store.getForGallery(-1, "/shelf/local.zip")?.note)
        } finally {
            scope.coroutineContext[Job]?.cancelAndJoin()
            fs.deleteRecursively(root)
        }
    }

    @Test
    fun readingAnalyticsStoreTracksStreaksReloadsAndIgnoresIncognito() = runBlocking {
        val fs = PlatformFs.fileSystem
        val root = PlatformPaths.cacheDir / "m9_analytics_${PlatformTime.currentTimeMillis()}"
        fs.createDirectories(root)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val file = root / "meta_reading_analytics.json"
            var simulatedToday = CivilDate.fromPlatformDate(PlatformLocalDate(2026, 12, 16))
            val store = ReadingAnalyticsStore(
                file = file,
                fs = fs,
                scope = scope,
                dateProvider = { simulatedToday }
            )

            store.recordSessionOpened(incognito = false)
            store.recordActiveDelta(deltaSeconds = 90L, deltaPagesTurned = 15, completedGalleryId = 1001, incognito = false)

            simulatedToday = simulatedToday.plusDays(1L)
            store.recordSessionOpened(incognito = false)
            store.recordActiveDelta(deltaSeconds = 60L, deltaPagesTurned = 20, completedGalleryId = 1002, incognito = false)

            store.recordSessionOpened(incognito = true)
            store.recordActiveDelta(deltaSeconds = 300L, deltaPagesTurned = 100, completedGalleryId = 9999, incognito = true)

            val snap = store.snapshot.value
            assertEquals(150L, snap.totalActiveSeconds)
            assertEquals(35, snap.totalPagesTurned)
            assertEquals(2, snap.totalSessions)
            assertEquals(2, snap.completedGalleriesCount)
            assertEquals(2, snap.currentStreakDays)
            assertEquals(2, snap.longestStreakDays)

            delay(150L)
            store.reloadFromDisk()
            assertEquals(35, store.snapshot.value.totalPagesTurned)
            assertEquals(2, store.snapshot.value.completedGalleriesCount)

            val backup = store.exportRawJson()
            store.clearAll()
            assertEquals(0, store.snapshot.value.totalSessions)
            store.importRawJson(backup, merge = true)
            assertEquals(35, store.snapshot.value.totalPagesTurned)
        } finally {
            scope.coroutineContext[Job]?.cancelAndJoin()
            fs.deleteRecursively(root)
        }
    }

    @Test
    fun favoriteSyncEnginePersistsOfflineQueueAcrossReloadAndReplaysOnline() = runBlocking {
        val fs = PlatformFs.fileSystem
        val root = PlatformPaths.cacheDir / "m9_favqueue_${PlatformTime.currentTimeMillis()}"
        fs.createDirectories(root)
        try {
            val dbHelper = EntriesDatabaseHelper(root / "Entries.db")
            val database = MetaDatabase(dbHelper)
            val settingsStore = SettingsStore(InMemoryKeyValueStore(), proxyAuthPrefs = InMemoryKeyValueStore())
            val authStore = MetaAuthStore(InMemoryKeyValueStore(), InMemoryKeyValueStore()).apply {
                saveUserSession("test_access", "test_refresh")
            }

            val hitPaths = ArrayList<Pair<HttpMethod, String>>()
            val mockEngine = MockEngine { request ->
                hitPaths.add(request.method to request.url.encodedPath)
                val body = if (request.method == HttpMethod.Delete) {
                    """{"favorited":false}"""
                } else {
                    """{"favorited":true}"""
                }
                respond(
                    content = body,
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/json")
                )
            }
            val httpProvider = HttpClientProvider(
                authStore = authStore,
                cloudflareBridge = CloudflareChallengeBridge(),
                apiEngine = mockEngine
            )
            val api = NhentaiApi(httpProvider)

            var isOnline = false
            val engineOffline = FavoriteSyncEngine(
                database = database,
                api = api,
                settingsStore = settingsStore,
                pendingQueueDir = root,
                fs = fs,
                canSyncProvider = { true },
                isOnlineProvider = { isOnline }
            )

            val firstReport = engineOffline.syncOrQueueSingleFavorite(177013, favorite = true)
            assertEquals(SingleFavoriteSyncOutcome.QUEUED_OFFLINE, firstReport.outcome)
            assertEquals(1, engineOffline.state.value.pendingCount)
            assertTrue(fs.exists(root / "meta_favorite_pending_ops.json"))

            engineOffline.enqueueBatchFavoriteIntents(listOf(265918, 265918, 384192), favorite = false)
            assertEquals(3, engineOffline.state.value.pendingCount)

            isOnline = true
            val reloadedEngine = FavoriteSyncEngine(
                database = database,
                api = api,
                settingsStore = settingsStore,
                pendingQueueDir = root,
                fs = fs,
                canSyncProvider = { true },
                isOnlineProvider = { isOnline }
            )
            delay(150L)
            assertEquals(3, reloadedEngine.state.value.pendingCount)

            val drained = reloadedEngine.drainPendingQueueForTest()
            assertEquals(3, drained)
            assertEquals(0, reloadedEngine.state.value.pendingCount)
            assertTrue(hitPaths.isNotEmpty())
            assertNotEquals(0, hitPaths.count { it.first == HttpMethod.Post || it.first == HttpMethod.Delete })
        } finally {
            fs.deleteRecursively(root)
        }
    }
}
