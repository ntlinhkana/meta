package com.kana.meta.data.sync

import androidx.compose.runtime.Immutable
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.MetaApiError
import com.kana.meta.core.model.MetaApiException
import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.ApiRequestPriority
import com.kana.meta.core.policy.ClassifiedPoolItem
import com.kana.meta.core.policy.SeriesStemPolicy
import com.kana.meta.core.policy.WorkRelationClassifier
import com.kana.meta.core.util.runSuspendCatching
import com.kana.meta.data.network.NetworkMonitor
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.data.storage.LocalLibraryIndex
import com.kana.meta.data.tags.PascalTagSearchIndex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.max

@Immutable
data class VerifiedOtherVersion(
    val summary: GallerySummary,
    val confidence: Double,
    val badges: List<String>,
    val isInLocalLibrary: Boolean,
    val localFolderPath: String?,
    val localCoverPath: String? = null,
    val pageDelta: Int
)

@Immutable
data class OtherVersionsResult(
    val anchorId: Int,
    val versions: List<VerifiedOtherVersion> = emptyList(),
    val loadingOnline: Boolean = false,
    val onlineError: String? = null,
    val fallbackQuery: String? = null,
    val fallbackLabel: String? = null
)

class OtherVersionsRepository(
    private val api: NhentaiApi,
    private val localLibraryIndex: LocalLibraryIndex,
    private val tagSearchIndex: PascalTagSearchIndex,
    private val networkMonitor: NetworkMonitor,
    private val artistCatalogRepository: ArtistCatalogRepository
) {
    private val sessionCache = ConcurrentHashMap<String, List<VerifiedOtherVersion>>()
    private val passivePoolByAnchor = ConcurrentHashMap<String, List<GallerySummary>>()

    fun clearMemory() {
        sessionCache.clear()
        passivePoolByAnchor.clear()
    }

    fun seedPassiveCandidates(anchor: GalleryDetail, candidates: List<GallerySummary>) {
        if (candidates.isEmpty()) return
        val anchorKey = if (anchor.id > 0) "id:${anchor.id}" else "p:${anchor.localFolderPath.orEmpty()}"
        if (anchorKey == "p:") return
        passivePoolByAnchor.compute(anchorKey) { _, existing ->
            val merged = LinkedHashMap<String, GallerySummary>((existing?.size ?: 0) + candidates.size)
            if (existing != null) {
                for (item in existing) {
                    val k = if (item.id > 0) "id:${item.id}" else "p:${item.localFolderPath.orEmpty()}"
                    if (k != "p:") merged[k] = item
                }
            }
            for (item in candidates) {
                if (anchor.id > 0 && item.id == anchor.id) continue
                val k = if (item.id > 0) "id:${item.id}" else "p:${item.localFolderPath.orEmpty()}"
                if (k != "p:") merged[k] = item
            }
            ArrayList(merged.values)
        }
    }

    fun observeOtherVersions(
        anchor: GalleryDetail,
        titleType: TitleType,
        forceRefresh: Boolean = false
    ): Flow<OtherVersionsResult> = flow {
        val anchorKey = if (anchor.id > 0) "id:${anchor.id}" else "p:${anchor.localFolderPath.orEmpty()}"
        val cacheKey = "$anchorKey|${titleType.name}"
        val (fallbackQuery, fallbackLabel) = buildFallbackCreatorSearch(anchor)
        val localItems = localLibraryIndex.items.value
        val localById = HashMap<Int, LocalGalleryItem>(localItems.size)
        for (loc in localItems) {
            if (loc.id > 0) localById[loc.id] = loc
        }

        if (!forceRefresh) {
            val cached = sessionCache[cacheKey]
            if (cached != null) {
                val refreshed = cached.map { entry ->
                    val locMatch = if (entry.summary.id > 0) localById[entry.summary.id] else null
                    val nowLocal = entry.summary.isLocal || locMatch != null
                    val nextPath = locMatch?.folderPath ?: entry.localFolderPath?.takeIf { nowLocal }
                    val nextCover = locMatch?.coverFilePath?.takeIf { it.isNotBlank() } ?: entry.localCoverPath?.takeIf { nowLocal }
                    val nextBadges = buildList {
                        for (b in entry.badges) {
                            if (b != "In Library") add(b)
                        }
                        if (nowLocal) add("In Library")
                    }
                    entry.copy(
                        isInLocalLibrary = nowLocal,
                        localFolderPath = nextPath,
                        localCoverPath = nextCover,
                        badges = nextBadges
                    )
                }
                emit(
                    OtherVersionsResult(
                        anchorId = anchor.id,
                        versions = refreshed,
                        loadingOnline = false,
                        fallbackQuery = fallbackQuery,
                        fallbackLabel = fallbackLabel
                    )
                )
                return@flow
            }
        }

        val passiveSeeded = passivePoolByAnchor[anchorKey].orEmpty()
        val offlineCandidates = ArrayList<GallerySummary>(localItems.size)
        for (loc in localItems) {
            offlineCandidates.add(loc.toSummary())
        }
        val onlinePossible = networkMonitor.isOnline
        var tagIndexLoaded = false
        suspend fun ensureTagIndexLoadedOnce() {
            if (!tagIndexLoaded) {
                tagIndexLoaded = true
                runSuspendCatching { tagSearchIndex.ensureLoaded() }
            }
        }

        observeOtherVersionsWithProviders(
            anchor = anchor,
            titleType = titleType,
            isOnline = onlinePossible,
            offlineCandidates = offlineCandidates,
            passiveSeeded = passiveSeeded,
            localById = localById,
            globalCountLookup = tagSearchIndex::lookupGlobalCount,
            fetchCreatorCatalog = {
                ensureTagIndexLoadedOnce()
                artistCatalogRepository.fetchForAnchorWithMeta(
                    anchor = anchor,
                    titleType = titleType,
                    forceForOtherVersions = true,
                    allowInteractiveChallenge = true,
                    priority = ApiRequestPriority.FOREGROUND
                )
            },
            searchFallbackQuery = { query ->
                ensureTagIndexLoadedOnce()
                api.searchGalleries(
                    rawQuery = query,
                    page = 1,
                    sort = SortType.RECENT_ALL_TIME,
                    titleType = titleType,
                    allowInteractiveChallenge = true,
                    priority = ApiRequestPriority.FOREGROUND
                ).galleries
            }
        ).collect { result ->
            if (onlinePossible && !result.loadingOnline && result.onlineError == null) {
                sessionCache[cacheKey] = result.versions
            }
            emit(result)
        }
    }.flowOn(Dispatchers.Default)

    internal fun buildDualAnchorQueries(anchor: GalleryDetail): List<String> =
        Companion.buildDualAnchorQueries(anchor, tagSearchIndex::lookupGlobalCount)

    internal fun buildFallbackCreatorSearch(anchor: GalleryDetail): Pair<String?, String?> =
        Companion.buildFallbackCreatorSearch(anchor)

    internal fun verifyAndRankCandidates(
        anchor: GalleryDetail,
        candidates: List<GallerySummary>,
        localById: Map<Int, LocalGalleryItem>,
        titleType: TitleType
    ): List<VerifiedOtherVersion> =
        Companion.verifyAndRankCandidates(
            anchor = anchor,
            candidates = candidates,
            localById = localById,
            titleType = titleType,
            globalCountLookup = tagSearchIndex::lookupGlobalCount
        )

    companion object {
        const val MIN_CONFIDENCE_FLOOR: Double = 0.55
        private val CORE_LANGUAGES: Set<Language> = setOf(
            Language.JAPANESE,
            Language.ENGLISH,
            Language.CHINESE
        )

        private data class OfflinePreclassification(
            val verified: List<VerifiedOtherVersion>,
            val retainedCandidates: List<GallerySummary>
        )

        private fun isRateLimitThrowable(t: Throwable): Boolean {
            return when (t) {
                is MetaApiException -> t.statusCode == 429 || t.apiError is MetaApiError.RateLimited
                is NhentaiApi.HttpStatusException -> t.code == 429
                else -> false
            }
        }

        private fun hasAllCoreLanguages(
            anchorLanguage: Language,
            versions: List<VerifiedOtherVersion>
        ): Boolean {
            val foundLanguages = versions.mapTo(HashSet<Language>(versions.size + 1)) { it.summary.language }
            foundLanguages.add(anchorLanguage)
            return CORE_LANGUAGES.all { it in foundLanguages }
        }

        private fun versionKeyOf(ver: VerifiedOtherVersion): String {
            return if (ver.summary.id > 0) "id:${ver.summary.id}" else "p:${ver.localFolderPath.orEmpty()}"
        }

        fun observeOtherVersionsWithProviders(
            anchor: GalleryDetail,
            titleType: TitleType,
            isOnline: Boolean,
            offlineCandidates: List<GallerySummary>,
            passiveSeeded: List<GallerySummary>,
            localById: Map<Int, LocalGalleryItem>,
            globalCountLookup: (TagType, String) -> Int,
            fetchCreatorCatalog: suspend () -> CreatorCatalogFetchResult,
            searchFallbackQuery: suspend (String) -> List<GallerySummary>
        ): Flow<OtherVersionsResult> = flow {
            val (fallbackQuery, fallbackLabel) = buildFallbackCreatorSearch(anchor)
            val combinedOffline = ArrayList<GallerySummary>(
                offlineCandidates.size + anchor.related.size + passiveSeeded.size
            )
            combinedOffline.addAll(offlineCandidates)
            if (anchor.related.isNotEmpty()) {
                combinedOffline.addAll(anchor.related)
            }
            if (passiveSeeded.isNotEmpty()) {
                combinedOffline.addAll(passiveSeeded)
            }
            val extraOnlineSeeds = when {
                anchor.related.isEmpty() -> passiveSeeded
                passiveSeeded.isEmpty() -> anchor.related
                else -> ArrayList<GallerySummary>(anchor.related.size + passiveSeeded.size).apply {
                    addAll(anchor.related)
                    addAll(passiveSeeded)
                }
            }

            val offlinePreclassified = classifyOfflineCandidatesOnce(
                anchor = anchor,
                offlineCandidates = combinedOffline,
                extraOnlineSeeds = extraOnlineSeeds,
                localById = localById,
                titleType = titleType,
                globalCountLookup = globalCountLookup
            )
            val offlineVerified = offlinePreclassified.verified
            val retainedOfflineCandidates = offlinePreclassified.retainedCandidates

            val offlineNotice = if (!isOnline) {
                if (offlineVerified.isNotEmpty()) {
                    "Offline · Showing saved versions"
                } else {
                    "Offline · Connect to check online editions"
                }
            } else {
                null
            }
            emit(
                OtherVersionsResult(
                    anchorId = anchor.id,
                    versions = offlineVerified,
                    loadingOnline = isOnline,
                    onlineError = offlineNotice,
                    fallbackQuery = fallbackQuery,
                    fallbackLabel = fallbackLabel
                )
            )

            if (!isOnline) return@flow

            var errorMsg: String? = null
            var hitRateLimit = false
            val onlinePool = ArrayList<GallerySummary>(104)

            val catalogResult = try {
                fetchCreatorCatalog()
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                if (isRateLimitThrowable(t)) hitRateLimit = true
                errorMsg = NhentaiApi.friendlyErrorMessage(t, "Unable to query nhentai right now")
                CreatorCatalogFetchResult()
            }
            if (catalogResult.items.isNotEmpty()) {
                onlinePool.addAll(catalogResult.items)
            }

            val postCatalogVerified = if (onlinePool.isNotEmpty()) {
                val postCatalogRaw = ArrayList<GallerySummary>(retainedOfflineCandidates.size + onlinePool.size)
                postCatalogRaw.addAll(retainedOfflineCandidates)
                postCatalogRaw.addAll(onlinePool)
                verifyAndRankCandidates(
                    anchor = anchor,
                    candidates = postCatalogRaw,
                    localById = localById,
                    titleType = titleType,
                    globalCountLookup = globalCountLookup
                )
            } else {
                offlineVerified
            }

            val allCoreLanguagesFound = hasAllCoreLanguages(anchor.language, postCatalogVerified)
            val catalogExhausted = catalogResult.hasCreator && catalogResult.isCompleteCatalog
            val fallbackQueries = if (!hitRateLimit && !catalogExhausted && !allCoreLanguagesFound) {
                buildDualAnchorQueries(anchor, globalCountLookup)
            } else {
                emptyList()
            }
            val needsFallbackSearch = fallbackQueries.isNotEmpty()

            var currentVerified = postCatalogVerified
            if (needsFallbackSearch) {
                emit(
                    OtherVersionsResult(
                        anchorId = anchor.id,
                        versions = currentVerified,
                        loadingOnline = true,
                        onlineError = null,
                        fallbackQuery = fallbackQuery,
                        fallbackLabel = fallbackLabel
                    )
                )

                for (qIndex in fallbackQueries.indices) {
                    if (hitRateLimit || hasAllCoreLanguages(anchor.language, currentVerified)) {
                        break
                    }
                    val query = fallbackQueries[qIndex]
                    val searchItems = try {
                        searchFallbackQuery(query)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        val is429 = isRateLimitThrowable(t)
                        if (is429) hitRateLimit = true
                        if (errorMsg == null || is429) {
                            errorMsg = NhentaiApi.friendlyErrorMessage(t, "Unable to query nhentai right now")
                        }
                        emptyList()
                    }
                    if (searchItems.isNotEmpty()) {
                        val prevKeys = currentVerified.mapTo(HashSet<String>(currentVerified.size)) { versionKeyOf(it) }
                        onlinePool.addAll(searchItems)
                        val mergedRaw = ArrayList<GallerySummary>(retainedOfflineCandidates.size + onlinePool.size)
                        mergedRaw.addAll(retainedOfflineCandidates)
                        mergedRaw.addAll(onlinePool)
                        val nextVerified = verifyAndRankCandidates(
                            anchor = anchor,
                            candidates = mergedRaw,
                            localById = localById,
                            titleType = titleType,
                            globalCountLookup = globalCountLookup
                        )
                        val addedNewEdition = nextVerified.size > prevKeys.size ||
                            nextVerified.any { versionKeyOf(it) !in prevKeys }
                        currentVerified = nextVerified
                        val willRunNextQuery = qIndex + 1 < fallbackQueries.size &&
                            !hitRateLimit &&
                            !hasAllCoreLanguages(anchor.language, currentVerified)
                        if (addedNewEdition && willRunNextQuery) {
                            emit(
                                OtherVersionsResult(
                                    anchorId = anchor.id,
                                    versions = currentVerified,
                                    loadingOnline = true,
                                    onlineError = null,
                                    fallbackQuery = fallbackQuery,
                                    fallbackLabel = fallbackLabel
                                )
                            )
                        }
                    }
                }
            }

            val surfacedError = when {
                hitRateLimit && currentVerified.isNotEmpty() -> "Rate limited · Showing partial matches"
                errorMsg == null -> null
                currentVerified.isNotEmpty() -> "Offline or unreachable · Showing saved versions"
                else -> errorMsg
            }
            emit(
                OtherVersionsResult(
                    anchorId = anchor.id,
                    versions = currentVerified,
                    loadingOnline = false,
                    onlineError = surfacedError,
                    fallbackQuery = fallbackQuery,
                    fallbackLabel = fallbackLabel
                )
            )
        }

        private fun classifyOfflineCandidatesOnce(
            anchor: GalleryDetail,
            offlineCandidates: List<GallerySummary>,
            extraOnlineSeeds: List<GallerySummary>,
            localById: Map<Int, LocalGalleryItem>,
            titleType: TitleType,
            globalCountLookup: (TagType, String) -> Int
        ): OfflinePreclassification {
            val poolList = deduplicateAndEnrichCandidates(anchor, offlineCandidates, localById)
            if (poolList.isEmpty()) {
                return OfflinePreclassification(emptyList(), extraOnlineSeeds)
            }
            val classified = WorkRelationClassifier.classifyPool(
                anchor = anchor,
                candidates = poolList,
                summaryOf = { it },
                globalCountLookup = globalCountLookup
            )
            val verified = rankSameWorkEditions(
                anchor = anchor,
                sameWorkEditions = classified.sameWorkEditions,
                localById = localById,
                titleType = titleType
            )
            val retainedByKey = LinkedHashMap<String, GallerySummary>(
                classified.sameWorkEditions.size + classified.seriesSiblings.size + extraOnlineSeeds.size + 4
            )
            fun retain(summary: GallerySummary) {
                val k = if (summary.id > 0) "id:${summary.id}" else "p:${summary.localFolderPath.orEmpty()}"
                if (k != "p:" && k !in retainedByKey) {
                    retainedByKey[k] = summary
                }
            }
            for (entry in classified.sameWorkEditions) {
                retain(entry.summary)
            }
            for (entry in classified.seriesSiblings) {
                retain(entry.summary)
            }
            if (!classified.clusterHasThreePartSignal) {
                val anchorCreators = HashSet<String>(4)
                for (t in anchor.tags.allTags) {
                    if (t.type == TagType.ARTIST || t.type == TagType.GROUP) {
                        val low = t.name.trim().lowercase(Locale.ROOT)
                        if (low.isNotEmpty()) anchorCreators.add(low)
                    }
                }
                if (anchorCreators.isNotEmpty()) {
                    for (entry in classified.distinctWorks) {
                        val s = entry.summary
                        val sharesCreator = s.tags.allTags.any { t ->
                            (t.type == TagType.ARTIST || t.type == TagType.GROUP) &&
                                t.name.trim().lowercase(Locale.ROOT) in anchorCreators
                        }
                        if (sharesCreator) {
                            retain(s)
                        }
                    }
                }
            }
            for (seed in extraOnlineSeeds) {
                retain(seed)
            }
            return OfflinePreclassification(
                verified = verified,
                retainedCandidates = ArrayList(retainedByKey.values)
            )
        }

        fun buildDualAnchorQueries(
            anchor: GalleryDetail,
            creatorGlobalCountLookup: (TagType, String) -> Int = { _, _ -> 0 }
        ): List<String> {
            val queries = LinkedHashSet<String>(3)
            val primaryArtist = anchor.tags.forType(TagType.ARTIST).firstOrNull { it.name.isNotBlank() }
            val primaryGroup = anchor.tags.forType(TagType.GROUP).firstOrNull { it.name.isNotBlank() }
            val primaryCreator = primaryArtist ?: primaryGroup
            val creatorClause = primaryCreator?.toQueryTag(TagStatus.ACCEPTED)

            val pageCount = anchor.pageCount.coerceAtLeast(anchor.pages.size)
            val pageBandClause = if (pageCount > 0) {
                val tol = max(8, (pageCount * 20) / 100)
                val lo = (pageCount - tol).coerceAtLeast(1)
                val hi = pageCount + tol
                "pages:>=$lo pages:<=$hi"
            } else {
                null
            }

            fun formatQuotedStemQuery(rawStem: String): String? {
                val cleaned = rawStem.replace("\"", " ").trim()
                if (cleaned.isEmpty()) return null
                val quoted = "\"$cleaned\""
                return when {
                    creatorClause != null -> "$quoted $creatorClause"
                    pageBandClause != null -> "$quoted $pageBandClause"
                    else -> quoted
                }
            }

            val jpSeries = if (anchor.titleJapanese.isNotBlank()) {
                SeriesStemPolicy.extractSeriesStemAndPart(anchor.titleJapanese)
            } else null
            val jpVersion = if (anchor.titleJapanese.isNotBlank()) {
                SeriesStemPolicy.extractVersionKey(anchor.titleJapanese)
            } else null
            val jpStemForQuery = when {
                jpSeries != null && (jpSeries.cjkCount >= 2 || jpSeries.alnumCount >= 4) -> jpSeries.queryStem
                jpVersion != null && (jpVersion.cjkCount >= 2 || jpVersion.alnumCount >= 4) -> jpVersion.queryStem
                else -> ""
            }.trim()

            if (jpStemForQuery.isNotBlank()) {
                formatQuotedStemQuery(jpStemForQuery)?.let(queries::add)
            }

            val romajiStemForQuery = SeriesStemPolicy.extractPreferredRomajiQueryStem(
                anchor.titleEnglish,
                anchor.titlePretty
            ).trim()
            if (romajiStemForQuery.isNotBlank() && !romajiStemForQuery.equals(jpStemForQuery, ignoreCase = true)) {
                formatQuotedStemQuery(romajiStemForQuery)?.let(queries::add)
            }

            if (queries.size < 2 && primaryCreator != null && pageBandClause != null) {
                val creatorTag = primaryCreator.toQueryTag(TagStatus.ACCEPTED)
                val creatorGlobalCount = creatorGlobalCountLookup(primaryCreator.type, primaryCreator.name)
                val nonOriginalParody = anchor.tags.forType(TagType.PARODY)
                    .firstOrNull { !it.name.equals("original", ignoreCase = true) }
                val structuralQuery = if (creatorGlobalCount >= 140 && nonOriginalParody != null) {
                    "$creatorTag ${nonOriginalParody.toQueryTag(TagStatus.ACCEPTED)} $pageBandClause"
                } else {
                    "$creatorTag $pageBandClause"
                }
                queries.add(structuralQuery)
            }

            return queries.take(2)
        }

        fun buildFallbackCreatorSearch(anchor: GalleryDetail): Pair<String?, String?> {
            val primaryCreator = anchor.tags.forType(TagType.ARTIST).firstOrNull { it.name.isNotBlank() }
                ?: anchor.tags.forType(TagType.GROUP).firstOrNull { it.name.isNotBlank() }
            if (primaryCreator != null) {
                return primaryCreator.toQueryTag(TagStatus.ACCEPTED) to "Search all by ${primaryCreator.name}"
            }
            val romajiStem = SeriesStemPolicy.extractPreferredRomajiQueryStem(
                anchor.titleEnglish,
                anchor.titlePretty
            ).replace("\"", " ").trim()
            if (romajiStem.length >= 3) {
                return "\"$romajiStem\"" to "Search title on nhentai"
            }
            val jpStem = SeriesStemPolicy.extractVersionKey(
                anchor.titleJapanese.ifBlank { anchor.titlePretty.ifBlank { anchor.titleEnglish } }
            ).queryStem.replace("\"", " ").trim()
            if (jpStem.length >= 3) {
                return "\"$jpStem\"" to "Search title on nhentai"
            }
            return null to null
        }

        private fun deduplicateAndEnrichCandidates(
            anchor: GalleryDetail,
            candidates: List<GallerySummary>,
            localById: Map<Int, LocalGalleryItem>
        ): ArrayList<GallerySummary> {
            val dedupedInput = LinkedHashMap<String, GallerySummary>(candidates.size)
            for (rawCand in candidates) {
                if (anchor.id > 0 && rawCand.id == anchor.id) continue
                if (!anchor.localFolderPath.isNullOrBlank() && rawCand.localFolderPath == anchor.localFolderPath) continue
                val dedupKey = if (rawCand.id > 0) "id:${rawCand.id}" else "p:${rawCand.localFolderPath.orEmpty()}"
                if (dedupKey == "p:") continue
                val localMatch = if (rawCand.id > 0) localById[rawCand.id] else null
                val mergedCand = if (localMatch?.detail != null &&
                    (rawCand.tags.isEmpty() || rawCand.titleJapanese.isBlank() || rawCand.titlePretty.isBlank())
                ) {
                    rawCand.copy(
                        tags = if (rawCand.tags.isEmpty()) localMatch.detail.tags else rawCand.tags,
                        titleJapanese = rawCand.titleJapanese.ifBlank { localMatch.detail.titleJapanese },
                        titleEnglish = rawCand.titleEnglish.ifBlank { localMatch.detail.titleEnglish },
                        titlePretty = rawCand.titlePretty.ifBlank { localMatch.detail.titlePretty }
                    )
                } else {
                    rawCand
                }
                val prev = dedupedInput[dedupKey]
                if (prev == null || (mergedCand.tags.allTags.size > prev.tags.allTags.size) || (mergedCand.isLocal && !prev.isLocal)) {
                    dedupedInput[dedupKey] = mergedCand
                }
            }
            return ArrayList(dedupedInput.values)
        }

        private fun rankSameWorkEditions(
            anchor: GalleryDetail,
            sameWorkEditions: List<ClassifiedPoolItem<GallerySummary>>,
            localById: Map<Int, LocalGalleryItem>,
            titleType: TitleType
        ): List<VerifiedOtherVersion> {
            val anchorPages = anchor.pageCount.coerceAtLeast(anchor.pages.size)
            val bestById = LinkedHashMap<String, VerifiedOtherVersion>(sameWorkEditions.size.coerceAtLeast(4))
            for (entry in sameWorkEditions) {
                val mergedCand = entry.summary
                val confidence = entry.classification.confidence
                if (confidence < MIN_CONFIDENCE_FLOOR) continue

                val dedupKey = if (mergedCand.id > 0) "id:${mergedCand.id}" else "p:${mergedCand.localFolderPath.orEmpty()}"
                val localMatch = if (mergedCand.id > 0) localById[mergedCand.id] else null
                val isLocal = mergedCand.isLocal || localMatch != null
                val effectiveFolder = mergedCand.localFolderPath ?: localMatch?.folderPath
                val candPages = mergedCand.pageCount
                val pageDelta = if (anchorPages > 0 && candPages > 0) abs(candPages - anchorPages) else 0

                val normalizedSummary = mergedCand.withPreferredTitle(titleType).let { s ->
                    if (isLocal && !s.isLocal && effectiveFolder != null) {
                        s.copy(
                            localFolderPath = effectiveFolder,
                            thumbnailUrl = localMatch?.coverFilePath?.takeIf { it.isNotBlank() } ?: s.thumbnailUrl
                        )
                    } else {
                        s
                    }
                }

                val resolvedLocalCover = localMatch?.coverFilePath?.takeIf { it.isNotBlank() }
                    ?: mergedCand.thumbnailUrl.takeIf { mergedCand.isLocal && it.isNotBlank() }
                val badges = buildVersionBadges(normalizedSummary, isLocal)
                val verified = VerifiedOtherVersion(
                    summary = normalizedSummary,
                    confidence = confidence,
                    badges = badges,
                    isInLocalLibrary = isLocal,
                    localFolderPath = effectiveFolder,
                    localCoverPath = resolvedLocalCover,
                    pageDelta = pageDelta
                )

                val prev = bestById[dedupKey]
                if (prev == null || verified.confidence > prev.confidence || (verified.isInLocalLibrary && !prev.isInLocalLibrary)) {
                    bestById[dedupKey] = verified
                }
            }

            return bestById.values.sortedWith(
                compareByDescending<VerifiedOtherVersion> { it.confidence + (if (it.isInLocalLibrary) 0.04 else 0.0) }
                    .thenBy { it.pageDelta }
                    .thenByDescending { it.summary.id }
            )
        }

        fun verifyAndRankCandidates(
            anchor: GalleryDetail,
            candidates: List<GallerySummary>,
            localById: Map<Int, LocalGalleryItem>,
            titleType: TitleType,
            globalCountLookup: (TagType, String) -> Int = { _, _ -> 0 }
        ): List<VerifiedOtherVersion> {
            val poolList = deduplicateAndEnrichCandidates(anchor, candidates, localById)
            if (poolList.isEmpty()) return emptyList()

            val classified = WorkRelationClassifier.classifyPool(
                anchor = anchor,
                candidates = poolList,
                summaryOf = { it },
                globalCountLookup = globalCountLookup
            )

            return rankSameWorkEditions(
                anchor = anchor,
                sameWorkEditions = classified.sameWorkEditions,
                localById = localById,
                titleType = titleType
            )
        }

        private fun buildVersionBadges(summary: GallerySummary, isLocal: Boolean): List<String> {
            val out = ArrayList<String>(5)
            val isTranslated = summary.tags.forType(TagType.LANGUAGE)
                .any { it.name.equals("translated", ignoreCase = true) }
            val langLabel = when (summary.language) {
                Language.JAPANESE -> if (!isTranslated) "Japanese Raw" else "Japanese"
                Language.CHINESE -> "Chinese"
                Language.ENGLISH -> "English"
                else -> null
            }
            if (langLabel != null) out.add(langLabel)
            if (SeriesStemPolicy.hasUncensoredMarker(summary)) {
                out.add("Uncensored")
            }
            if (SeriesStemPolicy.hasColorizedMarker(summary)) {
                out.add("Full Color")
            }
            if (isLocal) {
                out.add("In Library")
            }
            return out
        }
    }
}
