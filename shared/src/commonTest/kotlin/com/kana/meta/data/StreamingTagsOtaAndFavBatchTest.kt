package com.kana.meta.data

import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.OtaManifest
import com.kana.meta.core.policy.OtaReleaseInfo
import com.kana.meta.core.policy.OtaUpdatePolicy
import com.kana.meta.core.util.UrlUtils
import com.kana.meta.data.db.EntriesDatabaseHelper
import com.kana.meta.data.db.MetaDatabase
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.data.sync.TagsJsonStreamParser
import com.kana.meta.data.update.AppBuildInfo
import com.kana.meta.data.update.AppUpdateManager
import com.kana.meta.data.update.OtaPhase
import com.kana.meta.platform.InMemoryKeyValueStore
import com.kana.meta.platform.PlatformCrypto
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformPaths
import com.kana.meta.platform.PlatformTime
import com.kana.meta.platform.sha256FileHex
import com.kana.meta.platform.sha256Hex
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okio.Buffer
import okio.buffer
import okio.use
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StreamingTagsOtaAndFavBatchTest {

    @Test
    fun streamingTagsParserHandlesEscapesCommasUtf8AndLargeDatasets() = runTest {
        val sb = StringBuilder(512 * 1024)
        sb.append("[\n")
        sb.append("""  [101, "alpha \"quoted\", beta\\gamma", 420, ${TagType.TAG.id}],""").append('\n')
        sb.append("""  [102, "\u65E5\u672C\u8A9E / テスト", 88, ${TagType.LANGUAGE.id}],""").append('\n')
        val totalLarge = 10_500
        for (i in 1..totalLarge) {
            sb.append('[')
            sb.append(1000 + i)
            sb.append(",\"tag_")
            sb.append(i)
            sb.append("\",")
            sb.append(i % 500)
            sb.append(',')
            sb.append(i % 7)
            sb.append(']')
            if (i < totalLarge) sb.append(',')
        }
        sb.append("\n]")

        val source = Buffer().writeUtf8(sb.toString())
        val batches = mutableListOf<Int>()
        val firstTags = mutableListOf<Tag>()

        val count = TagsJsonStreamParser.parseBatches(source = source, batchSize = 5_000) { batch ->
            batches.add(batch.size)
            if (firstTags.isEmpty()) {
                firstTags.add(batch[0])
                firstTags.add(batch[1])
            }
        }

        assertEquals(totalLarge + 2, count)
        assertEquals(listOf(5_000, 5_000, 502), batches)
        assertEquals(101, firstTags[0].id)
        assertEquals("alpha \"quoted\", beta\\gamma", firstTags[0].name)
        assertEquals(420, firstTags[0].count)
        assertEquals(TagType.TAG, firstTags[0].type)
        assertEquals(102, firstTags[1].id)
        assertEquals("日本語 / テスト", firstTags[1].name)
        assertEquals(88, firstTags[1].count)
        assertEquals(TagType.LANGUAGE, firstTags[1].type)
    }

    @Test
    fun streamingSha256FileMatchesInMemorySha256AcrossMultiChunkBoundary() {
        val tempDir = PlatformPaths.cacheDir / "sha256_test_${PlatformTime.currentTimeMillis()}"
        PlatformFs.fileSystem.createDirectories(tempDir)
        val filePath = tempDir / "payload.bin"
        try {
            val payload = ByteArray(150_000) { idx -> ((idx * 31 + 7) and 0xFF).toByte() }
            PlatformFs.fileSystem.sink(filePath).buffer().use { sink ->
                sink.write(payload)
            }
            val expectedBytes = PlatformCrypto.sha256(payload)
            val streamedBytes = PlatformCrypto.sha256File(filePath)
            assertContentEquals(expectedBytes, streamedBytes)
            assertEquals(PlatformCrypto.sha256Hex(payload), PlatformCrypto.sha256FileHex(filePath))
        } finally {
            runCatching { PlatformFs.fileSystem.deleteRecursively(tempDir) }
        }
    }

    @Test
    fun dynamicAppBuildInfoPreventsSelfUpdateLoopAndEncodesSideStoreSourceUrl() = runTest {
        assertFalse(SettingsStore.DEFAULT_RECEIVE_BETA_UPDATES)
        val freshSettings = SettingsStore(InMemoryKeyValueStore())
        assertFalse(freshSettings.current.receiveBetaUpdates)

        assertEquals(
            OtaUpdatePolicy.versionCodeForBuild(PlatformPaths.appBuildNumber, PlatformPaths.appVersionName),
            AppBuildInfo.VERSION_CODE
        )
        assertEquals(PlatformPaths.appVersionName, AppBuildInfo.VERSION_NAME)
        assertTrue(AppBuildInfo.GIT_COMMIT_SHA.isNotBlank())

        val currentCode = AppBuildInfo.VERSION_CODE
        val sameBuildRelease = OtaReleaseInfo(
            versionName = AppBuildInfo.VERSION_NAME,
            versionCode = currentCode,
            displayVersion = OtaUpdatePolicy.formatDisplayVersion(AppBuildInfo.VERSION_NAME, currentCode),
            channel = "beta",
            apkUrl = "",
            sha256 = "",
            sizeBytes = 20_000_000L,
            publishedAt = "2026-12-13T00:00:00Z",
            changelog = "Current build",
            ipaUrl = "https://github.com/ntlinhkana/meta/releases/download/ios/Meta.ipa",
            altStoreSourceUrl = "https://raw.githubusercontent.com/ntlinhkana/meta/ios/altstore.json?v=1&ch=beta"
        )
        val manifestSame = OtaManifest(
            schemaVersion = 1,
            applicationId = AppBuildInfo.APPLICATION_ID,
            minSdk = 0,
            beta = sameBuildRelease,
            stable = null
        )
        assertFalse(
            OtaUpdatePolicy.isUpdateAvailable(
                currentVersionCode = currentCode,
                deviceSdkInt = 35,
                manifest = manifestSame,
                candidate = sameBuildRelease,
                currentCommitSha = AppBuildInfo.GIT_COMMIT_SHA
            )
        )

        val newerRelease = sameBuildRelease.copy(versionCode = currentCode + 1, commitSha = "deadbee")
        assertTrue(
            OtaUpdatePolicy.isUpdateAvailable(
                currentVersionCode = currentCode,
                deviceSdkInt = 35,
                manifest = manifestSame.copy(beta = newerRelease),
                candidate = newerRelease,
                currentCommitSha = AppBuildInfo.GIT_COMMIT_SHA
            )
        )

        val htmlDownloadClient = HttpClient(MockEngine { request ->
            val url = request.url.toString()
            if (url.contains("update-ios.json")) {
                respond(
                    content = """
                        {
                          "schemaVersion": 1,
                          "applicationId": "com.kana.meta",
                          "minIosVersion": "16.0",
                          "stable": {
                            "versionName": "${AppBuildInfo.VERSION_NAME}",
                            "versionCode": ${currentCode + 1},
                            "displayVersion": "1.1(1)",
                            "channel": "stable",
                            "commitSha": "deadbee",
                            "ipaUrl": "https://github.com/ntlinhkana/meta/releases/download/ios-v1.1/Meta_iOS_1.1.ipa",
                            "altStoreSourceUrl": "${newerRelease.altStoreSourceUrl}",
                            "sizeBytes": 20000000
                          }
                        }
                    """.trimIndent(),
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                )
            } else {
                respond(
                    content = "<html><body>404 HTML page</body></html>",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Text.Html.toString())
                )
            }
        })
        val tempCache = PlatformFs.createTempDir("ota_html_reject_test")
        try {
            val manager = AppUpdateManager(
                settingsStore = freshSettings,
                manifestUrl = "https://raw.githubusercontent.com/ntlinhkana/meta/ios/update-ios.json",
                httpClient = htmlDownloadClient,
                cacheDir = tempCache
            )
            val urls = manager.buildSideStoreFallbackUrls(newerRelease)
            val expectedEncoded = UrlUtils.encodeQueryParam(newerRelease.altStoreSourceUrl)
            assertEquals(
                listOf(
                    "sidestore://source?url=$expectedEncoded",
                    "altstore://source?url=$expectedEncoded",
                    newerRelease.ipaUrl
                ),
                urls
            )
            assertFalse(urls[0].contains("&ch="), "Source query params must be percent-encoded")

            withContext(Dispatchers.Default) {
                manager.checkForUpdates(userInitiated = true)
                val readyState = withTimeout(5_000L) {
                    manager.state.first { it.phase == OtaPhase.AVAILABLE || it.phase == OtaPhase.ERROR || it.phase == OtaPhase.UP_TO_DATE }
                }
                assertEquals(OtaPhase.AVAILABLE, readyState.phase, "checkForUpdates error=${readyState.errorMessage}")

                manager.startDownload()
                val errState = withTimeout(5_000L) {
                    manager.state.first { it.phase == OtaPhase.ERROR || it.phase == OtaPhase.READY_TO_INSTALL }
                }
                assertEquals(OtaPhase.ERROR, errState.phase)
                assertTrue(
                    errState.errorMessage?.contains("Unexpected response type") == true ||
                        errState.errorMessage?.contains("not a valid IPA package") == true
                )
            }
        } finally {
            htmlDownloadClient.close()
            PlatformFs.deleteRecursively(tempCache)
        }
    }

    @Test
    fun favoriteSummaryBatchUpsertCommitsAtomicallyAndPreservesSortTime() = runTest {
        val tempDir = PlatformPaths.cacheDir / "fav_batch_test_${PlatformTime.currentTimeMillis()}"
        PlatformFs.fileSystem.createDirectories(tempDir)
        val helper = EntriesDatabaseHelper(tempDir / "Entries.db")
        val db = MetaDatabase(helper)
        try {
            val baseTime = 1_700_000_000_000L
            val initialBatch = ArrayList<Triple<JsonObject, Long?, Boolean>>(250)
            for (i in 1..250) {
                val obj = buildJsonObject {
                    put("id", 700_000 + i)
                    put("media_id", 800_000 + i)
                    put("english_title", "Batch Fav #$i")
                    put("japanese_title", "")
                    put("thumbnail", "galleries/${800_000 + i}/thumb.jpg")
                    put("num_pages", 24)
                    put("num_favorites", i * 3)
                    put("upload_date", 1_700_000_000L + i)
                    put("tag_ids", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(12227)) })
                }
                initialBatch.add(Triple(obj, baseTime + i, false))
            }
            db.upsertFavoriteSummaryBatch(initialBatch)

            assertEquals(250, db.getFavoriteCount())
            val firstPage = db.getFavoritesPage(
                query = "",
                sortByTitle = false,
                titleType = TitleType.ENGLISH,
                limit = 5,
                offset = 0
            )
            assertEquals(5, firstPage.size)
            assertEquals(700_250, firstPage[0].id)
            assertEquals("Batch Fav #250", firstPage[0].title)

            val preserveUpdate = buildJsonObject {
                put("id", 700_001)
                put("media_id", 800_001)
                put("english_title", "Batch Fav #1 Updated")
                put("japanese_title", "")
                put("thumbnail", "galleries/800001/thumb.jpg")
                put("num_pages", 24)
                put("num_favorites", 999)
                put("upload_date", 1_700_000_001L)
            }
            db.upsertFavoriteSummaryBatch(listOf(Triple(preserveUpdate, baseTime + 999_999L, true)))
            val oldestFirst = db.getFavoriteIdsOldestFirst()
            assertEquals(700_001, oldestFirst.first(), "preserveSortTime=true must keep original Favorite.time")
        } finally {
            helper.close()
            runCatching { PlatformFs.fileSystem.deleteRecursively(tempDir) }
        }
    }
}
