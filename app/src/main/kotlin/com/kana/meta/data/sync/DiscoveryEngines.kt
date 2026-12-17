package com.kana.meta.data.sync

import android.content.Context
import android.util.JsonReader
import android.util.JsonToken
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.MetaApiException
import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.ApiRequestPriority
import com.kana.meta.core.policy.RateLimitBucket
import com.kana.meta.core.policy.RelatedQueryPlanner
import com.kana.meta.core.policy.WorkRelationClassifier
import com.kana.meta.core.util.MetaLog
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.network.InteractiveChallengePolicy
import com.kana.meta.data.network.NhentaiApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.BufferedReader
import java.util.ArrayDeque
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class RandomGalleryPool(
    private val api: NhentaiApi
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val buffer = ArrayDeque<GalleryDetail>()
    private val mutex = Mutex()
    private val refilling = AtomicBoolean(false)

    @Volatile
    private var circuitOpen: Boolean = false

    private fun hasSpeculativeRandomHeadroom(): Boolean {
        return api.hasSpeculativeHeadroom(RateLimitBucket.GALLERY_RANDOM) &&
            api.hasSpeculativeHeadroom(RateLimitBucket.GALLERY_DETAIL)
    }

    fun warmUp() {
        if (circuitOpen || refilling.get() || !hasSpeculativeRandomHeadroom()) return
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
        val fetched = fetchWithBoundedRetry(
            allowInteractiveChallenge = true,
            priority = ApiRequestPriority.FOREGROUND
        )
        warmUp()
        return fetched
    }

    private suspend fun refillIfNeeded() {
        if (!refilling.compareAndSet(false, true)) return
        try {
            while (!circuitOpen) {
                val size = mutex.withLock { buffer.size }
                if (size >= TARGET_BUFFER_SIZE) break
                if (!hasSpeculativeRandomHeadroom()) break
                val item = try {
                    fetchWithBoundedRetry(
                        allowInteractiveChallenge = false,
                        priority = ApiRequestPriority.BACKGROUND_SPECULATIVE
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    null
                }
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
            refilling.set(false)
        }
    }

    private suspend fun fetchWithBoundedRetry(
        allowInteractiveChallenge: Boolean,
        priority: ApiRequestPriority = ApiRequestPriority.FOREGROUND
    ): GalleryDetail {
        val retryCap = if (priority == ApiRequestPriority.BACKGROUND_SPECULATIVE) 0 else MAX_RETRIES
        var lastErr: Throwable? = null
        for (attempt in 0..retryCap) {
            try {
                return api.fetchRandomGallery(
                    allowInteractiveChallenge = allowInteractiveChallenge,
                    priority = priority
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val statusCode = when (e) {
                    is MetaApiException -> e.statusCode
                    is NhentaiApi.HttpStatusException -> e.code
                    else -> 0
                }
                if (statusCode == 429 || statusCode == 401 || statusCode == 403 || statusCode == 404) {
                    throw e
                }
                lastErr = e
                if (attempt < retryCap) {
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
    private val titleType: TitleType,
    private val globalCountLookup: (com.kana.meta.core.model.TagType, String) -> Int = { _, _ -> 0 },
    private val allowInteractiveChallenge: Boolean = true,
    private val anchorDetail: GalleryDetail? = null,
    private val artistCatalogRepository: ArtistCatalogRepository? = null,
    initialHydratedOnline: Boolean = initialSeeds.isNotEmpty() && initialSourceTags.isNotEmpty()
) {
    private val mutex = Mutex()
    private val seenIds = HashSet<Int>()
    private val behavioralSeedIds = HashSet<Int>(initialSeeds.mapNotNull { it.id.takeIf { id -> id > 0 } })
    private var resolvedAnchor: GalleryDetail? = anchorDetail
    private var artistCatalogConsumed: Boolean = false
    private var creatorCatalogComplete: Boolean = false
    private var validEmittedCount: Int = 0
    private var totalCrossArtistEmitted: Int = 0
    var plan: RelatedQueryPlanner.Plan = RelatedQueryPlanner.buildPlan(
        sourceGalleryId = sourceGalleryId,
        sourceTags = initialSourceTags,
        sourceLanguage = sourceLanguage,
        userOnlyLanguage = userOnlyLanguage,
        globalAvoidedTags = globalAvoidedTags,
        globalCountLookup = globalCountLookup,
        anchorTitleJapanese = anchorDetail?.titleJapanese.orEmpty(),
        anchorTitlePretty = anchorDetail?.titlePretty.orEmpty(),
        anchorTitleEnglish = anchorDetail?.titleEnglish.orEmpty(),
        includeSeriesTierZero = true
    )
        private set
    private var seedQueue = ArrayDeque(initialSeeds)
    private var hydratedOnline: Boolean = initialHydratedOnline
    private var tierIndex: Int = 0
    private var tierPage: Int = 1
    var hasMore: Boolean = true
        private set

    fun seedAlreadyShown(ids: Collection<Int>) {
        for (id in ids) {
            if (id > 0) seenIds.add(id)
        }
    }

    private fun filterBatch(candidates: List<GallerySummary>): List<GallerySummary> {
        val anchor = resolvedAnchor
        val seriesIds: Set<Int>
        val cleaned = if (anchor != null) {
            val classified = WorkRelationClassifier.classifyPool(
                anchor = anchor,
                candidates = candidates,
                summaryOf = { it },
                globalCountLookup = globalCountLookup
            )
            seriesIds = classified.seriesSiblings.mapNotNullTo(HashSet()) { it.summary.id.takeIf { id -> id > 0 } }
            val out = ArrayList<GallerySummary>(classified.seriesSiblings.size + classified.distinctWorks.size)
            for (s in classified.seriesSiblings) out.add(s.summary)
            for (d in classified.distinctWorks) out.add(d.summary)
            out
        } else {
            seriesIds = emptySet()
            candidates
        }
        return RelatedQueryPlanner.filterAndRankCandidates(
            plan = plan,
            candidates = cleaned,
            seenIds = seenIds,
            removeAvoided = removeAvoided,
            idOf = { it.id },
            languageOf = { it.language },
            tagsOf = { it.tags.allTags },
            enforceRelevanceGate = true,
            isSeriesOf = { cand -> cand.id > 0 && cand.id in seriesIds },
            isBehavioralSeedOf = { cand -> cand.id > 0 && cand.id in behavioralSeedIds }
        )
    }

    private fun countCrossArtistInList(items: List<GallerySummary>): Int {
        var count = 0
        for (item in items) {
            if (!RelatedQueryPlanner.isAnchorCreator(plan, item.tags.allTags)) {
                count++
            }
        }
        return count
    }

    suspend fun loadNextPage(maxRequests: Int = 2): List<GallerySummary> = mutex.withLock {
        if (!hasMore) return emptyList()
        val batch = mutableListOf<GallerySummary>()

        if (!hydratedOnline && sourceGalleryId > 0) {
            hydratedOnline = true
            val online = try {
                api.fetchGalleryDetail(
                    id = sourceGalleryId,
                    includeRelatedAndFav = true,
                    allowInteractiveChallenge = allowInteractiveChallenge
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
            online?.let {
                if (resolvedAnchor == null) {
                    resolvedAnchor = it
                }
                if (it.related.isNotEmpty()) {
                    for (r in it.related) {
                        if (r.id > 0) behavioralSeedIds.add(r.id)
                        seedQueue.addLast(r)
                    }
                }
                if (plan.tiers.isEmpty() && !it.tags.isEmpty()) {
                    plan = RelatedQueryPlanner.buildPlan(
                        sourceGalleryId = sourceGalleryId,
                        sourceTags = it.tags.allTags,
                        sourceLanguage = it.language,
                        userOnlyLanguage = userOnlyLanguage,
                        globalAvoidedTags = globalAvoidedTags,
                        globalCountLookup = globalCountLookup,
                        anchorTitleJapanese = it.titleJapanese,
                        anchorTitlePretty = it.titlePretty,
                        anchorTitleEnglish = it.titleEnglish,
                        includeSeriesTierZero = true
                    )
                }
            }
        }

        if (seedQueue.isNotEmpty()) {
            val rawSeeds = mutableListOf<GallerySummary>()
            while (seedQueue.isNotEmpty()) rawSeeds.add(seedQueue.removeFirst())
            val ranked = filterBatch(rawSeeds)
            batch.addAll(ranked)
            validEmittedCount += ranked.size
        }

        if (!artistCatalogConsumed && artistCatalogRepository != null) {
            val anchor = resolvedAnchor
            if (anchor != null) {
                artistCatalogConsumed = true
                val (catalogResult, crossArtistPools) = coroutineScope {
                    val artistDeferred = async {
                        try {
                            artistCatalogRepository.fetchForAnchorWithMeta(
                                anchor = anchor,
                                titleType = titleType,
                                forceForOtherVersions = false,
                                allowInteractiveChallenge = allowInteractiveChallenge
                            )
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Throwable) {
                            CreatorCatalogFetchResult()
                        }
                    }
                    val crossDeferred = async {
                        try {
                            artistCatalogRepository.fetchCrossArtistPoolsForAnchor(
                                anchor = anchor,
                                plan = plan,
                                titleType = titleType,
                                allowInteractiveChallenge = allowInteractiveChallenge
                            )
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Throwable) {
                            emptyList()
                        }
                    }
                    artistDeferred.await() to crossDeferred.await()
                }
                creatorCatalogComplete = catalogResult.isCompleteCatalog
                val partitioned = ArtistCatalogRepository.partitionCreatorCatalogForRelated(
                    anchor = anchor,
                    catalog = catalogResult.items,
                    plan = plan,
                    globalCountLookup = globalCountLookup
                )
                val multiChannelRaw = ArrayList<GallerySummary>(
                    partitioned.seriesSiblings.size +
                        partitioned.topThematicNonSeries.size +
                        crossArtistPools.size
                )
                multiChannelRaw.addAll(partitioned.seriesSiblings)
                multiChannelRaw.addAll(partitioned.topThematicNonSeries)
                multiChannelRaw.addAll(crossArtistPools)
                if (multiChannelRaw.isNotEmpty()) {
                    val ranked = filterBatch(multiChannelRaw)
                    batch.addAll(ranked)
                    validEmittedCount += ranked.size
                }
            }
        }

        var batchCrossArtistCount = countCrossArtistInList(batch)
        var requestsMade = 0
        val effectiveMaxReq = maxRequests.coerceIn(1, 3)
        while ((batch.size < 20 || (totalCrossArtistEmitted + batchCrossArtistCount) < 12) &&
            tierIndex < plan.tiers.size &&
            requestsMade < effectiveMaxReq
        ) {
            val tier = plan.tiers[tierIndex]
            if (tier.isSeriesTier && tier.isUnnumberedSeriesProbe && creatorCatalogComplete) {
                tierIndex++
                tierPage = 1
                continue
            }
            if (tier.tierNumber >= 4 && validEmittedCount >= 10 && (totalCrossArtistEmitted + batchCrossArtistCount) >= 10) {
                tierIndex++
                tierPage = 1
                continue
            }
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
                sort = tier.sort,
                titleType = titleType,
                allowInteractiveChallenge = allowInteractiveChallenge
            )
            val ranked = filterBatch(feed.galleries)
            batch.addAll(ranked)
            validEmittedCount += ranked.size
            batchCrossArtistCount += countCrossArtistInList(ranked)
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
        val anchorForMmr = resolvedAnchor
        val finalBatch = if (batch.size > 1) {
            val seriesIds = if (anchorForMmr != null) {
                WorkRelationClassifier.classifyPool(
                    anchor = anchorForMmr,
                    candidates = batch,
                    summaryOf = { it },
                    globalCountLookup = globalCountLookup
                ).seriesSiblings.mapNotNullTo(HashSet()) { it.summary.id.takeIf { id -> id > 0 } }
            } else {
                emptySet()
            }
            RelatedQueryPlanner.rerankWithMmr(
                plan = plan,
                candidates = batch,
                seriesPredicate = { it.id > 0 && it.id in seriesIds },
                lambda = RelatedQueryPlanner.ONLINE_MMR_LAMBDA,
                mmrWindow = 96,
                languageOf = { it.language },
                tagsOf = { it.tags.allTags },
                isBehavioralSeedOf = { it.id > 0 && it.id in behavioralSeedIds }
            )
        } else {
            batch
        }
        totalCrossArtistEmitted += countCrossArtistInList(finalBatch)
        finalBatch
    }
}

class MetaScrapeTagsWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val container = MetaContainer.get(applicationContext)
        val settings = container.settingsStore.current
        val now = System.currentTimeMillis()
        val sevenDaysMs = TimeUnit.DAYS.toMillis(7)
        val force = inputData.getBoolean(KEY_FORCE, false)
        if (!force && settings.lastSyncMillis > 0L && (now - settings.lastSyncMillis) < sevenDaysMs) {
            return@withContext Result.success()
        }

        try {
            val verReq = Request.Builder()
                .url(VERSION_URL)
                .tag(InteractiveChallengePolicy::class.java, InteractiveChallengePolicy.BACKGROUND_SILENT)
                .get()
                .build()
            val remoteVersion = container.httpProvider.apiClient.newCall(verReq).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext Result.failure()
                resp.body.string().trim().toIntOrNull() ?: -1
            }
            if (!force && settings.lastTagsVersion >= remoteVersion && remoteVersion > 0) {
                container.settingsStore.updateTagsSyncState(now, remoteVersion)
                return@withContext Result.success()
            }

            val preserved = container.database.loadPreservedTagFlags()
            var totalInserted = 0
            val batch = ArrayList<Tag>(STREAM_BATCH_SIZE)

            val tagsReq = Request.Builder()
                .url(TAGS_URL)
                .tag(InteractiveChallengePolicy::class.java, InteractiveChallengePolicy.BACKGROUND_SILENT)
                .get()
                .build()
            container.httpProvider.apiClient.newCall(tagsReq).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext Result.failure()
                val reader = JsonReader(BufferedReader(resp.body.charStream(), STREAM_BUFFER_BYTES))
                reader.use { jr ->
                    jr.beginArray()
                    while (jr.hasNext()) {
                        if (jr.peek() != JsonToken.BEGIN_ARRAY) {
                            jr.skipValue()
                            continue
                        }
                        jr.beginArray()
                        var id = -1
                        var name = ""
                        var count = 0
                        var typeId = 0
                        var fieldIdx = 0
                        while (jr.hasNext()) {
                            when (fieldIdx) {
                                0 -> id = readIntOrSkip(jr, -1)
                                1 -> name = readStringOrSkip(jr).trim()
                                2 -> count = readIntOrSkip(jr, 0)
                                3 -> typeId = readIntOrSkip(jr, 0)
                                else -> jr.skipValue()
                            }
                            fieldIdx++
                        }
                        jr.endArray()
                        if (fieldIdx >= 4 && id > 0 && name.isNotEmpty()) {
                            batch.add(Tag(id = id, name = name, count = count, type = TagType.fromId(typeId)))
                            if (batch.size >= STREAM_BATCH_SIZE) {
                                container.database.bulkUpsertScrapedTagsChunk(batch, preserved)
                                totalInserted += batch.size
                                batch.clear()
                            }
                        }
                    }
                    jr.endArray()
                }
            }
            if (batch.isNotEmpty()) {
                container.database.bulkUpsertScrapedTagsChunk(batch, preserved)
                totalInserted += batch.size
                batch.clear()
            }
            if (totalInserted > 0) {
                container.tagSearchIndex.invalidate()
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

    private fun readIntOrSkip(reader: JsonReader, fallback: Int): Int {
        return when (reader.peek()) {
            JsonToken.NUMBER -> runCatching { reader.nextInt() }.getOrDefault(fallback)
            JsonToken.STRING -> reader.nextString().trim().toIntOrNull() ?: fallback
            else -> {
                reader.skipValue()
                fallback
            }
        }
    }

    private fun readStringOrSkip(reader: JsonReader): String {
        return when (reader.peek()) {
            JsonToken.STRING -> reader.nextString()
            JsonToken.NUMBER -> reader.nextString()
            else -> {
                reader.skipValue()
                ""
            }
        }
    }

    companion object {
        const val KEY_FORCE: String = "force"
        private const val STREAM_BATCH_SIZE: Int = 5000
        private const val STREAM_BUFFER_BYTES: Int = 32 * 1024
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
