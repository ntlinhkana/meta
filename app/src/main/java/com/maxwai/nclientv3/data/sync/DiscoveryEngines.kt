package com.maxwai.nclientv3.data.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.maxwai.nclientv3.core.model.GalleryDetail
import com.maxwai.nclientv3.core.model.GallerySummary
import com.maxwai.nclientv3.core.model.Language
import com.maxwai.nclientv3.core.model.SortType
import com.maxwai.nclientv3.core.model.Tag
import com.maxwai.nclientv3.core.model.TagType
import com.maxwai.nclientv3.core.model.TitleType
import com.maxwai.nclientv3.core.policy.RelatedQueryPlanner
import com.maxwai.nclientv3.core.util.MetaLog
import com.maxwai.nclientv3.data.MetaContainer
import com.maxwai.nclientv3.data.network.NhentaiApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Request
import org.json.JSONArray
import java.util.ArrayDeque
import java.util.concurrent.TimeUnit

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
            if (requestsMade > 0) delay(150L)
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
}

class MetaScrapeTagsWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val container = MetaContainer.get(applicationContext)
        val settings = container.settingsStore.current
        val now = System.currentTimeMillis()
        val sevenDaysMs = TimeUnit.DAYS.toMillis(7)
        val force = inputData.getBoolean(KEY_FORCE, false)
        if (!force && settings.lastSyncMillis > 0L && (now - settings.lastSyncMillis) < sevenDaysMs) {
            return Result.success()
        }

        return try {
            val verReq = Request.Builder().url(VERSION_URL).get().build()
            val remoteVersion = container.httpProvider.apiClient.newCall(verReq).execute().use { resp ->
                if (!resp.isSuccessful) return Result.failure()
                resp.body?.string()?.trim()?.toIntOrNull() ?: -1
            }
            if (!force && settings.lastTagsVersion >= remoteVersion && remoteVersion > 0) {
                container.settingsStore.updateTagsSyncState(now, remoteVersion)
                return Result.success()
            }

            val tagsReq = Request.Builder().url(TAGS_URL).get().build()
            val jsonText = container.httpProvider.apiClient.newCall(tagsReq).execute().use { resp ->
                if (!resp.isSuccessful) return Result.failure()
                resp.body?.string().orEmpty()
            }
            val arr = JSONArray(jsonText)
            val parsed = ArrayList<Tag>(arr.length())
            for (i in 0 until arr.length()) {
                val entry = arr.optJSONArray(i) ?: continue
                if (entry.length() < 4) continue
                val id = entry.optInt(0, -1)
                val name = entry.optString(1).trim()
                val count = entry.optInt(2, 0)
                val typeId = entry.optInt(3, 0)
                if (id > 0 && name.isNotEmpty()) {
                    parsed.add(Tag(id = id, name = name, count = count, type = TagType.fromId(typeId)))
                }
            }
            if (parsed.isNotEmpty()) {
                container.database.bulkUpsertScrapedTags(parsed)
                container.settingsStore.updateTagsSyncState(now, remoteVersion.coerceAtLeast(1))
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MetaLog.w("Tag scrape failed", e)
            Result.failure()
        }
    }

    companion object {
        const val KEY_FORCE: String = "force"
        private const val DATA_BASE: String = "https://raw.githubusercontent.com/maxwai/NClientV3/main/data/"
        private const val VERSION_URL: String = "${DATA_BASE}tagsVersion"
        private const val TAGS_URL: String = "${DATA_BASE}tags.json"

        fun schedule(context: Context, force: Boolean = false) {
            val req = OneTimeWorkRequestBuilder<MetaScrapeTagsWorker>()
                .setInputData(androidx.work.Data.Builder().putBoolean(KEY_FORCE, force).build())
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork(
                    "meta_scrape_tags",
                    if (force) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
                    req
                )
        }
    }
}
