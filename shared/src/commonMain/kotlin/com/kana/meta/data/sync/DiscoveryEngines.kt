package com.kana.meta.data.sync

import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.RelatedQueryPlanner
import com.kana.meta.core.util.MetaLog
import com.kana.meta.data.db.MetaDatabase
import com.kana.meta.data.network.HttpClientProvider
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.data.tags.PascalTagSearchIndex
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformPaths
import com.kana.meta.platform.PlatformTime
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpMethod
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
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
import okio.BufferedSource
import okio.buffer
import okio.use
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

            val fs = PlatformFs.fileSystem
            val tmpPath = PlatformPaths.cacheDir / "tags_refresh_${PlatformTime.currentTimeMillis()}.json.tmp"
            var totalUpserted = 0
            try {
                val downloaded = httpProvider.apiClient.prepareGet(TAGS_URL).execute { resp ->
                    if (!resp.status.isSuccess()) return@execute false
                    val channel = resp.bodyAsChannel()
                    val buf = ByteArray(64 * 1024)
                    fs.sink(tmpPath).buffer().use { sink ->
                        while (true) {
                            val read = channel.readAvailable(buf, 0, buf.size)
                            if (read < 0) break
                            if (read > 0) sink.write(buf, 0, read)
                        }
                        sink.flush()
                    }
                    true
                }
                if (!downloaded) return@withLock false

                val preservedStatuses = database.getPreservedTagStatusMap()
                fs.source(tmpPath).buffer().use { source ->
                    totalUpserted = TagsJsonStreamParser.parseBatches(
                        source = source,
                        batchSize = STREAM_UPSERT_BATCH_SIZE
                    ) { batch ->
                        database.bulkUpsertScrapedTags(batch, preservedStatuses)
                    }
                }
            } finally {
                runCatching {
                    if (fs.exists(tmpPath)) fs.delete(tmpPath)
                }
            }

            if (totalUpserted > 0) {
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
        private const val STREAM_UPSERT_BATCH_SIZE: Int = 5_000
        private const val DATA_BASE: String = "https://raw.githubusercontent.com/maxwai/NClientV3/main/data/"
        private const val VERSION_URL: String = "${DATA_BASE}tagsVersion"
        private const val TAGS_URL: String = "${DATA_BASE}tags.json"
    }
}

object TagsJsonStreamParser {
    suspend fun parseBatches(
        source: BufferedSource,
        batchSize: Int = 5_000,
        onBatch: suspend (List<Tag>) -> Unit
    ): Int {
        val reader = StreamCharReader(source)
        val safeBatchSize = batchSize.coerceAtLeast(1)
        val batch = ArrayList<Tag>(safeBatchSize)
        var total = 0

        if (reader.skipWhitespaceAndPeek() != '['.code) return 0
        reader.nextChar()

        while (true) {
            val ch = reader.skipWhitespaceAndPeek()
            if (ch < 0 || ch == ']'.code) break
            if (ch == ','.code) {
                reader.nextChar()
                continue
            }
            if (ch != '['.code) {
                reader.skipJsonValue()
                continue
            }
            reader.nextChar()
            val id = reader.readIntOrNull()
            if (reader.skipWhitespaceAndPeek() == ','.code) reader.nextChar()
            val rawName = reader.readStringOrNull()
            if (reader.skipWhitespaceAndPeek() == ','.code) reader.nextChar()
            val count = reader.readIntOrNull()
            if (reader.skipWhitespaceAndPeek() == ','.code) reader.nextChar()
            val typeId = reader.readIntOrNull()

            while (true) {
                val tail = reader.skipWhitespaceAndPeek()
                if (tail < 0) break
                if (tail == ']'.code) {
                    reader.nextChar()
                    break
                }
                if (tail == ','.code) {
                    reader.nextChar()
                    continue
                }
                reader.skipJsonValue()
            }

            val trimmedName = rawName?.trim().orEmpty()
            if (id != null && id > 0 && trimmedName.isNotEmpty() && count != null && typeId != null) {
                batch.add(
                    Tag(
                        id = id,
                        name = trimmedName,
                        count = count,
                        type = TagType.fromId(typeId)
                    )
                )
                total++
                if (batch.size >= safeBatchSize) {
                    onBatch(batch.toList())
                    batch.clear()
                }
            }
        }
        if (batch.isNotEmpty()) {
            onBatch(batch.toList())
            batch.clear()
        }
        return total
    }

    private class StreamCharReader(private val source: BufferedSource) {
        private var hasPushedBack: Boolean = false
        private var pushedChar: Int = -1

        fun nextChar(): Int {
            if (hasPushedBack) {
                hasPushedBack = false
                return pushedChar
            }
            if (source.exhausted()) return -1
            return source.readUtf8CodePoint()
        }

        fun peekChar(): Int {
            if (!hasPushedBack) {
                pushedChar = nextChar()
                hasPushedBack = true
            }
            return pushedChar
        }

        fun skipWhitespaceAndPeek(): Int {
            while (true) {
                val c = peekChar()
                if (c == ' '.code || c == '\n'.code || c == '\r'.code || c == '\t'.code || c == 0xFEFF) {
                    nextChar()
                } else {
                    return c
                }
            }
        }

        fun readIntOrNull(): Int? {
            val first = skipWhitespaceAndPeek()
            if (first < 0) return null
            if (first == '"'.code) {
                return readStringOrNull()?.trim()?.toIntOrNull()
            }
            var negative = false
            var c = first
            if (c == '-'.code) {
                negative = true
                nextChar()
                c = peekChar()
            }
            if (c !in '0'.code..'9'.code) {
                skipJsonValue()
                return null
            }
            var value = 0L
            while (true) {
                val d = peekChar()
                if (d in '0'.code..'9'.code) {
                    nextChar()
                    value = value * 10L + (d - '0'.code)
                } else {
                    break
                }
            }
            if (peekChar() == '.'.code || peekChar() == 'e'.code || peekChar() == 'E'.code) {
                while (true) {
                    val x = peekChar()
                    if (x < 0 || x == ','.code || x == ']'.code || x == '}'.code || x == ' '.code || x == '\n'.code || x == '\r'.code || x == '\t'.code) {
                        break
                    }
                    nextChar()
                }
            }
            val signed = if (negative) -value else value
            return signed.toInt()
        }

        fun readStringOrNull(): String? {
            val first = skipWhitespaceAndPeek()
            if (first != '"'.code) {
                skipJsonValue()
                return null
            }
            nextChar()
            val sb = StringBuilder(32)
            while (true) {
                val c = nextChar()
                if (c < 0 || c == '"'.code) break
                if (c == '\\'.code) {
                    when (val esc = nextChar()) {
                        '"'.code -> sb.append('"')
                        '\\'.code -> sb.append('\\')
                        '/'.code -> sb.append('/')
                        'b'.code -> sb.append('\b')
                        'f'.code -> sb.append('\u000C')
                        'n'.code -> sb.append('\n')
                        'r'.code -> sb.append('\r')
                        't'.code -> sb.append('\t')
                        'u'.code -> {
                            val codeUnit = readHex4()
                            if (codeUnit >= 0) sb.append(codeUnit.toChar())
                        }
                        else -> if (esc >= 0) appendCodePoint(sb, esc)
                    }
                } else {
                    appendCodePoint(sb, c)
                }
            }
            return sb.toString()
        }

        private fun readHex4(): Int {
            var acc = 0
            for (i in 0 until 4) {
                val c = nextChar()
                val digit = when (c) {
                    in '0'.code..'9'.code -> c - '0'.code
                    in 'a'.code..'f'.code -> 10 + (c - 'a'.code)
                    in 'A'.code..'F'.code -> 10 + (c - 'A'.code)
                    else -> return -1
                }
                acc = (acc shl 4) or digit
            }
            return acc
        }

        private fun appendCodePoint(sb: StringBuilder, cp: Int) {
            if (cp <= 0xFFFF) {
                sb.append(cp.toChar())
            } else {
                val adjusted = cp - 0x10000
                sb.append(((adjusted ushr 10) + 0xD800).toChar())
                sb.append(((adjusted and 0x3FF) + 0xDC00).toChar())
            }
        }

        fun skipJsonValue() {
            when (skipWhitespaceAndPeek()) {
                '"'.code -> {
                    readStringOrNull()
                }
                '['.code -> {
                    nextChar()
                    while (true) {
                        val c = skipWhitespaceAndPeek()
                        if (c < 0) return
                        if (c == ']'.code) {
                            nextChar()
                            return
                        }
                        if (c == ','.code) {
                            nextChar()
                            continue
                        }
                        skipJsonValue()
                    }
                }
                '{'.code -> {
                    nextChar()
                    while (true) {
                        val c = skipWhitespaceAndPeek()
                        if (c < 0) return
                        if (c == '}'.code) {
                            nextChar()
                            return
                        }
                        if (c == ','.code || c == ':'.code) {
                            nextChar()
                            continue
                        }
                        skipJsonValue()
                    }
                }
                else -> {
                    while (true) {
                        val c = peekChar()
                        if (c < 0 || c == ','.code || c == ']'.code || c == '}'.code ||
                            c == ' '.code || c == '\n'.code || c == '\r'.code || c == '\t'.code
                        ) {
                            return
                        }
                        nextChar()
                    }
                }
            }
        }
    }
}
