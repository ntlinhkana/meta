package com.kana.meta.data.sync

import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.RelatedQueryPlanner
import com.kana.meta.core.util.MetaJson
import com.kana.meta.core.util.MetaLog
import com.kana.meta.core.util.optInt
import com.kana.meta.core.util.optString
import com.kana.meta.data.db.MetaDatabase
import com.kana.meta.data.network.HttpClientProvider
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.data.tags.PascalTagSearchIndex
import com.kana.meta.platform.PlatformTime
import io.ktor.http.HttpMethod
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlin.concurrent.Volatile

class RandomGalleryPool(
    private val api: NhentaiApi
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val buffer = ArrayDeque<GalleryDetail>()
    private val mutex = Mutex()

    @Volatile
    private var circuitOpen: Boolean = false

    @Volatile
    private var refilling: Boolean = false

    fun warmUp() {
        if (circuitOpen || refilling) return
        scope.launch { refillIfNeeded() }
    }

    suspend fun nextRandomGallery(): GalleryDetail {
        circuitOpen = false
        val buffered = mutex.withLock {
            if (buffer.isNotEmpty()) buffer.removeFirst() else null
        }
        if (buffered != null) {
            warmUp()
            return buffered
        }
        val fetched = fetchWithBoundedRetry()
        warmUp()
        return fetched
    }

    private suspend fun refillIfNeeded() {
        if (refilling) return
        refilling = true
        try {
            while (!circuitOpen) {
                val size = mutex.withLock { buffer.size }
                if (size >= TARGET_BUFFER_SIZE) break
                val item = runCatching { fetchWithBoundedRetry() }.getOrNull()
                if (item == null) {
                    circuitOpen = true
                    break
                }
                mutex.withLock {
                    if (buffer.none { it.id == item.id }) {
                        buffer.addLast(item)
                    }
                }
            }
        } finally {
            refilling = false
        }
    }

    private suspend fun fetchWithBoundedRetry(): GalleryDetail {
        var lastErr: Throwable? = null
        for (attempt in 0..MAX_RETRIES) {
            try {
                return api.fetchRandomGallery()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                lastErr = e
                if (attempt < MAX_RETRIES) {
                    delay(400L * (1L shl attempt))
                }
            }
        }
        throw lastErr ?: IllegalStateException("Unable to load random gallery")
    }

    companion object {
        private const val TARGET_BUFFER_SIZE: Int = 3
        private const val MAX_RETRIES: Int = 2
    }
}

class RelatedGalleryPager(
    private val api: NhentaiApi,
    private val sourceGalleryId: Int,
    initialSeeds: List<GallerySummary>,
    initialSourceTags: List<Tag>,
    private val sourceLanguage: Language,
    private val userOnlyLanguage: Language,
    private val globalAvoidedTags: List<Tag>,
    private val removeAvoided: Boolean,
    private val titleType: TitleType
) {
    private val mutex = Mutex()
    private val seenIds = HashSet<Int>()
    private var plan: RelatedQueryPlanner.Plan = RelatedQueryPlanner.buildPlan(
        sourceGalleryId, initialSourceTags, sourceLanguage, userOnlyLanguage, globalAvoidedTags
    )
    private var seedQueue = ArrayDeque(initialSeeds)
    private var hydratedOnline: Boolean = initialSeeds.isNotEmpty() && initialSourceTags.isNotEmpty()
    private var tierIndex: Int = 0
    private var tierPage: Int = 1
    var hasMore: Boolean = true
        private set

    suspend fun loadNextPage(): List<GallerySummary> = mutex.withLock {
        if (!hasMore) return emptyList()
        val batch = mutableListOf<GallerySummary>()

        if (!hydratedOnline && sourceGalleryId > 0) {
            hydratedOnline = true
            runCatching { api.fetchGalleryDetail(sourceGalleryId, includeRelatedAndFav = true) }.getOrNull()?.let { online ->
                if (online.related.isNotEmpty()) {
                    for (r in online.related) seedQueue.addLast(r)
                }
                if (plan.tiers.isEmpty() && !online.tags.isEmpty()) {
                    plan = RelatedQueryPlanner.buildPlan(
                        sourceGalleryId,
                        online.tags.allTags,
                        online.language,
                        userOnlyLanguage,
                        globalAvoidedTags
                    )
                }
            }
        }

        if (seedQueue.isNotEmpty()) {
            val rawSeeds = mutableListOf<GallerySummary>()
            while (seedQueue.isNotEmpty()) rawSeeds.add(seedQueue.removeFirst())
            val ranked = RelatedQueryPlanner.filterAndRankCandidates(
                plan = plan,
                candidates = rawSeeds,
                seenIds = seenIds,
                removeAvoided = removeAvoided,
                idOf = { it.id },
                languageOf = { it.language },
                tagsOf = { it.tags.allTags }
            )
            batch.addAll(ranked)
        }

        var requestsMade = 0
        while (batch.size < 20 && tierIndex < plan.tiers.size && requestsMade < 2) {
            val tier = plan.tiers[tierIndex]
            if (tierPage > tier.maxPages) {
                tierIndex++
                tierPage = 1
                continue
            }
            if (requestsMade > 0) delay(RELATED_QUERY_SPACING_MS)
            requestsMade++
            val feed = api.searchGalleries(
                rawQuery = tier.query,
                page = tierPage,
                sort = SortType.POPULAR_ALL_TIME,
                titleType = titleType
            )
            val ranked = RelatedQueryPlanner.filterAndRankCandidates(
                plan = plan,
                candidates = feed.galleries,
                seenIds = seenIds,
                removeAvoided = removeAvoided,
                idOf = { it.id },
                languageOf = { it.language },
                tagsOf = { it.tags.allTags }
            )
            batch.addAll(ranked)
            if (tierPage >= feed.totalPages || feed.galleries.isEmpty()) {
                tierIndex++
                tierPage = 1
            } else {
                tierPage++
            }
        }

        if (tierIndex >= plan.tiers.size && seedQueue.isEmpty()) {
            hasMore = false
        }
        batch
    }

    companion object {
        const val RELATED_QUERY_SPACING_MS: Long = 150L
    }
}

class TagsRefreshScheduler(
    private val httpProvider: HttpClientProvider,
    private val database: MetaDatabase,
    private val settingsStore: SettingsStore,
    private val tagSearchIndex: PascalTagSearchIndex
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val runMutex = Mutex()

    @Volatile
    private var activeJob: Job? = null

    fun schedule(force: Boolean = false) {
        if (!force && activeJob?.isActive == true) return
        activeJob = scope.launch {
            runRefresh(force)
        }
    }

    fun isSyncDue(): Boolean {
        val settings = settingsStore.current
        val now = PlatformTime.currentTimeMillis()
        return settings.lastSyncMillis <= 0L || (now - settings.lastSyncMillis) >= SEVEN_DAYS_MS
    }

    fun runBackgroundRefresh(onComplete: (Boolean) -> Unit) {
        activeJob?.cancel()
        activeJob = scope.launch {
            var ok = false
            try {
                ok = runRefresh(force = false)
            } catch (e: CancellationException) {
                ok = false
            } finally {
                onComplete(ok)
            }
        }
    }

    fun cancelBackgroundRefresh() {
        activeJob?.cancel()
        activeJob = null
    }

    suspend fun runRefresh(force: Boolean = false): Boolean = runMutex.withLock {
        val settings = settingsStore.current
        val now = PlatformTime.currentTimeMillis()
        if (!force && settings.lastSyncMillis > 0L && (now - settings.lastSyncMillis) < SEVEN_DAYS_MS) {
            return@withLock true
        }
        try {
            val verResp = httpProvider.executeApiRequest(method = HttpMethod.Get, url = VERSION_URL)
            if (verResp.statusCode !in 200..299) return@withLock false
            val remoteVersion = verResp.bodyText.trim().toIntOrNull() ?: -1
            if (!force && settings.lastTagsVersion >= remoteVersion && remoteVersion > 0) {
                settingsStore.updateTagsSyncState(now, remoteVersion)
                return@withLock true
            }

            val tagsResp = httpProvider.executeApiRequest(method = HttpMethod.Get, url = TAGS_URL)
            if (tagsResp.statusCode !in 200..299) return@withLock false
            val jsonText = tagsResp.bodyText
            val arr = MetaJson.parseArrayOrNull(jsonText) ?: return@withLock false
            val parsed = ArrayList<Tag>(arr.size)
            for (elem in arr) {
                val entry = elem as? JsonArray ?: continue
                if (entry.size < 4) continue
                val id = entry.optInt(0, -1)
                val name = entry.optString(1).trim()
                val count = entry.optInt(2, 0)
                val typeId = entry.optInt(3, 0)
                if (id > 0 && name.isNotEmpty()) {
                    parsed.add(Tag(id = id, name = name, count = count, type = TagType.fromId(typeId)))
                }
            }
            if (parsed.isNotEmpty()) {
                database.bulkUpsertScrapedTags(parsed)
                tagSearchIndex.invalidate()
                settingsStore.updateTagsSyncState(now, remoteVersion.coerceAtLeast(1))
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            MetaLog.w("Tag refresh failed", e)
            false
        }
    }

    companion object {
        private const val SEVEN_DAYS_MS: Long = 7L * 24L * 60L * 60L * 1000L
        private const val DATA_BASE: String = "https://raw.githubusercontent.com/maxwai/NClientV3/main/data/"
        private const val VERSION_URL: String = "${DATA_BASE}tagsVersion"
        private const val TAGS_URL: String = "${DATA_BASE}tags.json"
    }
}
