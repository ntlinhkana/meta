package com.kana.meta.ui

import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.Page
import com.kana.meta.core.model.TagList
import com.kana.meta.core.policy.GalleryDownloadTileState
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.cache.CachedGallerySnapshot
import com.kana.meta.data.network.CloudflareChallengeBridge
import com.kana.meta.data.network.HostFilteredCookieJar
import com.kana.meta.data.network.HttpClientProvider
import com.kana.meta.data.prefs.MetaAuthStore
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.platform.InMemoryKeyValueStore
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.PlatformPaths
import com.kana.meta.platform.PlatformTime
import com.kana.meta.platform.withLock
import com.kana.meta.ui.screens.gallery.GalleryDetailViewModel
import com.kana.meta.ui.screens.shell.MainShellViewModel
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okio.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ViewModelPagingAndSyncTest {

    private fun createTempRoot(label: String): Path {
        val dir = PlatformPaths.cacheDir / "vm_test_${label}_${PlatformTime.currentTimeMillis()}"
        PlatformFs.fileSystem.createDirectories(dir)
        return dir
    }

    private fun sampleDetail(id: Int, onlineFavorite: Boolean = false): GalleryDetail {
        val pages = listOf(
            Page(index = 1, imageUrl = "https://i.nhentai.net/galleries/$id/1.jpg", width = 800, height = 1200),
            Page(index = 2, imageUrl = "https://i.nhentai.net/galleries/$id/2.jpg", width = 800, height = 1200)
        )
        return GalleryDetail(
            id = id,
            mediaId = id + 1000,
            titlePretty = "Gallery_$id",
            titleEnglish = "Gallery $id",
            titleJapanese = "",
            favoriteCount = 10,
            uploadDateMillis = 1_700_000_000_000L,
            pageCount = pages.size,
            coverUrl = "https://t.nhentai.net/galleries/$id/cover.jpg",
            thumbnailUrl = "https://t.nhentai.net/galleries/$id/thumb.jpg",
            pages = pages,
            tags = TagList(),
            language = Language.ENGLISH,
            onlineFavorite = onlineFavorite
        )
    }

    private suspend fun awaitCondition(timeoutMs: Long = 3000L, condition: () -> Boolean) {
        val deadline = PlatformTime.currentTimeMillis() + timeoutMs
        while (!condition() && PlatformTime.currentTimeMillis() < deadline) {
            delay(15L)
        }
        assertTrue(condition(), "Condition was not met within ${timeoutMs}ms")
    }

    @Test
    fun detailViewModelUnfavoritePersistsAcrossResumeAndDownloadCompletionFlipsToSaved() = runBlocking {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val tempRoot = createTempRoot("detail_sync")
        val prefs = InMemoryKeyValueStore()
        prefs.edit { putString("save_path", tempRoot.toString()) }
        val settingsStore = SettingsStore(prefs = prefs)
        val authStore = MetaAuthStore(InMemoryKeyValueStore(), InMemoryKeyValueStore())
        val mockEngine = MockEngine {
            respond(
                content = """{"result":[],"num_pages":1,"per_page":25}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            )
        }
        val httpProvider = HttpClientProvider(
            authStore = authStore,
            cloudflareBridge = CloudflareChallengeBridge(),
            cookieJar = HostFilteredCookieJar(InMemoryKeyValueStore()),
            apiEngine = mockEngine,
            authEngine = mockEngine,
            imageEngine = mockEngine
        )
        val container = MetaContainer(
            runStartupTasks = false,
            databasePath = tempRoot / "Entries.db",
            cacheDir = tempRoot / "cache",
            settingsStore = settingsStore,
            authStore = authStore,
            httpProviderOverride = httpProvider
        )
        try {
            val detail = sampleDetail(id = 424242, onlineFavorite = true)
            container.database.upsertGallery(detail)
            container.database.addFavorite(detail)
            container.database.addPendingDownload(detail, 1, detail.pageCount)
            container.galleryDetailCache.put(
                CachedGallerySnapshot(
                    detail = detail,
                    isFavorite = true,
                    hasPendingDbDownload = true,
                    onDiskPageCount = 0
                )
            )

            val vm = GalleryDetailViewModel(
                container = container,
                initialGalleryId = detail.id,
                initialLocalPath = null,
                randomMode = ""
            )
            awaitCondition { vm.uiState.value.detail?.id == detail.id && vm.uiState.value.isFavorite }

            val revBefore = container.favoritesRevision.value
            vm.toggleFavorite {}
            awaitCondition { container.favoritesRevision.value > revBefore }
            assertFalse(vm.uiState.value.isFavorite)
            assertFalse(vm.uiState.value.detail?.onlineFavorite ?: true)
            assertFalse(container.database.isFavorite(detail.id))

            vm.refreshBadgesOnResume()
            delay(80L)
            assertFalse(vm.uiState.value.isFavorite, "refreshBadgesOnResume must not revert an unfavorited gallery")

            val folder = container.storageTree.allocateDownloadFolder(detail.titlePretty, detail.id)
            PlatformFs.fileSystem.createDirectories(folder)
            PlatformFs.fileSystem.write(folder / ".${detail.id}") { writeUtf8("${detail.id}") }
            PlatformFs.fileSystem.write(folder / "001.jpg") { write(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())) }
            PlatformFs.fileSystem.write(folder / "002.jpg") { write(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())) }
            container.database.removePendingDownload(detail.id)
            container.storageTree.invalidateDirectoryCache()
            container.downloadRepository.notifyLibraryCompletedForTest()

            awaitCondition {
                val s = vm.uiState.value
                !s.hasPendingDbDownload && s.onDiskPageCount == 2
            }
            val tile = GalleryDownloadTileState.resolve(
                isLocalGallery = false,
                activeQueueStatus = null,
                activeDownloadedPages = 0,
                activeTotalPages = 0,
                hasPendingDbDownload = vm.uiState.value.hasPendingDbDownload,
                onDiskPageCount = vm.uiState.value.onDiskPageCount,
                expectedPageCount = detail.pageCount
            )
            assertEquals(GalleryDownloadTileState.Phase.SAVED, tile.phase)
        } finally {
            container.closeForTest()
            httpProvider.close()
            runCatching { PlatformFs.fileSystem.deleteRecursively(tempRoot) }
            Dispatchers.resetMain()
        }
    }

    @Test
    fun mainShellViewModelPreventsDuplicateHomeAppendAndSupportsFavoriteInfiniteScroll() = runBlocking {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val tempRoot = createTempRoot("shell_paging")
        val prefs = InMemoryKeyValueStore()
        prefs.edit {
            putBoolean("onboarding_completed", false)
            putString("save_path", tempRoot.toString())
        }
        val settingsStore = SettingsStore(prefs = prefs)
        val authStore = MetaAuthStore(InMemoryKeyValueStore(), InMemoryKeyValueStore())
        val countLock = PlatformLock()
        var page2Calls = 0
        val releasePage2 = CompletableDeferred<Unit>()
        val page2Started = CompletableDeferred<Unit>()

        val mockEngine = MockEngine { req ->
            val pageParam = req.url.parameters["page"]?.toIntOrNull() ?: 1
            if (pageParam == 2) {
                countLock.withLock { page2Calls += 1 }
                page2Started.complete(Unit)
                releasePage2.await()
            }
            val startId = (pageParam - 1) * 2 + 100
            val json = """
                {
                  "result": [
                    {
                      "id": $startId,
                      "media_id": "m$startId",
                      "english_title": "Home $startId",
                      "japanese_title": "",
                      "thumbnail": "galleries/$startId/thumb.jpg",
                      "thumbnail_width": 250,
                      "thumbnail_height": 350,
                      "num_pages": 10,
                      "tag_ids": [12227]
                    },
                    {
                      "id": ${startId + 1},
                      "media_id": "m${startId + 1}",
                      "english_title": "Home ${startId + 1}",
                      "japanese_title": "",
                      "thumbnail": "galleries/${startId + 1}/thumb.jpg",
                      "thumbnail_width": 250,
                      "thumbnail_height": 350,
                      "num_pages": 12,
                      "tag_ids": [12227]
                    }
                  ],
                  "num_pages": 3,
                  "per_page": 2
                }
            """.trimIndent()
            respond(
                content = json,
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            )
        }
        val httpProvider = HttpClientProvider(
            authStore = authStore,
            cloudflareBridge = CloudflareChallengeBridge(),
            cookieJar = HostFilteredCookieJar(InMemoryKeyValueStore()),
            apiEngine = mockEngine,
            authEngine = mockEngine,
            imageEngine = mockEngine
        )
        val container = MetaContainer(
            runStartupTasks = false,
            databasePath = tempRoot / "Entries.db",
            cacheDir = tempRoot / "cache",
            settingsStore = settingsStore,
            authStore = authStore,
            httpProviderOverride = httpProvider
        )
        try {
            for (i in 1..30) {
                container.database.addFavorite(sampleDetail(id = 5000 + i))
            }

            val vm = MainShellViewModel(container)
            vm.loadHome(page = 1, forceNetwork = true)
            awaitCondition { vm.homeState.value.loadedOnce && vm.homeState.value.galleries.size == 2 }

            vm.loadHome(page = 2, forceNetwork = false, append = true)
            assertTrue(vm.homeState.value.appendingNextPage)
            page2Started.await()

            vm.loadHome(page = 2, forceNetwork = false, append = true)
            vm.loadHome(page = 2, forceNetwork = false, append = true)
            assertEquals(1, countLock.withLock { page2Calls }, "Concurrent append calls must not cancel and restart page 2")

            releasePage2.complete(Unit)
            awaitCondition { !vm.homeState.value.appendingNextPage && vm.homeState.value.galleries.size == 4 }
            assertEquals(2, vm.homeState.value.page)

            vm.loadFavorites(page = 1, query = "", append = false)
            awaitCondition { vm.favoriteState.value.loadedOnce && vm.favoriteState.value.galleries.size == 25 }
            assertEquals(2, vm.favoriteState.value.totalPages)

            vm.loadFavorites(page = 2, query = "", append = true, scrollToTop = false)
            awaitCondition { !vm.favoriteState.value.appendingNextPage && vm.favoriteState.value.galleries.size == 30 }
            assertEquals(2, vm.favoriteState.value.page)
            assertEquals(30, vm.favoriteState.value.totalCount)

            vm.removeFavoriteInMemory(5001)
            assertFalse(vm.favoriteState.value.galleries.any { it.id == 5001 })
            assertEquals(29, vm.favoriteState.value.galleries.size)
        } finally {
            container.closeForTest()
            httpProvider.close()
            runCatching { PlatformFs.fileSystem.deleteRecursively(tempRoot) }
            Dispatchers.resetMain()
        }
    }
}
