package com.kana.meta.data.sync

import androidx.compose.runtime.Immutable
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.SeriesStemPolicy
import com.kana.meta.core.util.runSuspendCatching
import com.kana.meta.data.network.NetworkMonitor
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.data.storage.LocalLibraryIndex
import com.kana.meta.data.tags.PascalTagSearchIndex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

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
    private val networkMonitor: NetworkMonitor
) {
    private val sessionCache = ConcurrentHashMap<String, List<VerifiedOtherVersion>>()

    fun clearMemory() {
        sessionCache.clear()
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

        val offlineCandidates = ArrayList<GallerySummary>(localItems.size)
        for (loc in localItems) {
            offlineCandidates.add(loc.toSummary())
        }
        val offlineVerified = verifyAndRankCandidates(
            anchor = anchor,
            candidates = offlineCandidates,
            localById = localById,
            titleType = titleType
        )

        val onlinePossible = networkMonitor.isOnline
        val offlineNotice = if (!onlinePossible) {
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
                loadingOnline = onlinePossible,
                onlineError = offlineNotice,
                fallbackQuery = fallbackQuery,
                fallbackLabel = fallbackLabel
            )
        )

        if (!onlinePossible) return@flow

        runSuspendCatching { tagSearchIndex.ensureLoaded() }
        val queries = buildDualAnchorQueries(anchor, tagSearchIndex::lookupGlobalCount)
        if (queries.isEmpty()) {
            sessionCache[cacheKey] = offlineVerified
            emit(
                OtherVersionsResult(
                    anchorId = anchor.id,
                    versions = offlineVerified,
                    loadingOnline = false,
                    fallbackQuery = fallbackQuery,
                    fallbackLabel = fallbackLabel
                )
            )
            return@flow
        }

        val errorMsgRef = AtomicReference<String?>(null)
        val onlinePool = ArrayList<GallerySummary>(48)
        try {
            coroutineScope {
                val jobs = queries.map { q ->
                    async(Dispatchers.IO) {
                        try {
                            api.searchGalleries(
                                rawQuery = q,
                                page = 1,
                                sort = SortType.RECENT_ALL_TIME,
                                titleType = titleType,
                                allowInteractiveChallenge = true
                            ).galleries
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (t: Throwable) {
                            errorMsgRef.compareAndSet(
                                null,
                                NhentaiApi.friendlyErrorMessage(t, "Unable to query nhentai right now")
                            )
                            emptyList()
                        }
                    }
                }
                for (j in jobs) {
                    onlinePool.addAll(j.await())
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        }

        val mergedRaw = ArrayList<GallerySummary>(offlineCandidates.size + onlinePool.size)
        mergedRaw.addAll(offlineCandidates)
        mergedRaw.addAll(onlinePool)

        val verified = verifyAndRankCandidates(
            anchor = anchor,
            candidates = mergedRaw,
            localById = localById,
            titleType = titleType
        )
        val errorMsg = errorMsgRef.get()
        if (errorMsg == null) {
            sessionCache[cacheKey] = verified
        }
        val surfacedError = when {
            errorMsg == null -> null
            verified.isNotEmpty() -> "Offline or unreachable · Showing saved versions"
            else -> errorMsg
        }
        emit(
            OtherVersionsResult(
                anchorId = anchor.id,
                versions = verified,
                loadingOnline = false,
                onlineError = surfacedError,
                fallbackQuery = fallbackQuery,
                fallbackLabel = fallbackLabel
            )
        )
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
        Companion.verifyAndRankCandidates(anchor, candidates, localById, titleType)

    companion object {
        const val MIN_CONFIDENCE_FLOOR: Double = 0.55

        fun buildDualAnchorQueries(
            anchor: GalleryDetail,
            creatorGlobalCountLookup: (TagType, String) -> Int = { _, _ -> 0 }
        ): List<String> {
            val queries = LinkedHashSet<String>(3)
            val primaryArtist = anchor.tags.forType(TagType.ARTIST).firstOrNull()
            val primaryGroup = anchor.tags.forType(TagType.GROUP).firstOrNull()
            val primaryCreator = primaryArtist ?: primaryGroup
            val creatorClause = primaryCreator?.toQueryTag(TagStatus.ACCEPTED)

            val pageCount = anchor.pageCount.coerceAtLeast(anchor.pages.size)
            val pageBandClause = if (pageCount > 0) {
                val tol = max(3, (pageCount * 6) / 100)
                val lo = (pageCount - tol).coerceAtLeast(1)
                val hi = pageCount + tol
                "pages:>=$lo pages:<=$hi"
            } else {
                null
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
            }

            if (jpStemForQuery.isNotBlank()) {
                val quoted = "\"${jpStemForQuery.replace("\"", " ").trim()}\""
                if (creatorClause != null) {
                    queries.add("$quoted $creatorClause")
                } else if (pageBandClause != null) {
                    queries.add("$quoted $pageBandClause")
                } else {
                    queries.add(quoted)
                }
            } else {
                val enSrc = anchor.titlePretty.ifBlank { anchor.titleEnglish }
                val enSeries = SeriesStemPolicy.extractSeriesStemAndPart(enSrc)
                val enVer = SeriesStemPolicy.extractVersionKey(enSrc)
                val enStem = when {
                    enSeries.alnumCount >= 4 -> enSeries.queryStem
                    enVer.alnumCount >= 4 -> enVer.queryStem
                    else -> ""
                }
                if (enStem.isNotBlank()) {
                    val quoted = "\"${enStem.replace("\"", " ").trim()}\""
                    if (creatorClause != null) {
                        queries.add("$quoted $creatorClause")
                    } else if (pageBandClause != null) {
                        queries.add("$quoted $pageBandClause")
                    } else {
                        queries.add(quoted)
                    }
                }
            }

            if (primaryCreator != null && pageBandClause != null) {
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

            return queries.toList()
        }

        fun buildFallbackCreatorSearch(anchor: GalleryDetail): Pair<String?, String?> {
            val primaryCreator = anchor.tags.forType(TagType.ARTIST).firstOrNull()
                ?: anchor.tags.forType(TagType.GROUP).firstOrNull()
            if (primaryCreator != null) {
                return primaryCreator.toQueryTag(TagStatus.ACCEPTED) to "Search all by ${primaryCreator.name}"
            }
            val enStem = SeriesStemPolicy.extractVersionKey(
                anchor.titlePretty.ifBlank { anchor.titleEnglish.ifBlank { anchor.titleJapanese } }
            ).queryStem
            if (enStem.length >= 3) {
                return "\"$enStem\"" to "Search title on nhentai"
            }
            return null to null
        }

        fun verifyAndRankCandidates(
            anchor: GalleryDetail,
            candidates: List<GallerySummary>,
            localById: Map<Int, LocalGalleryItem>,
            titleType: TitleType
        ): List<VerifiedOtherVersion> {
            val anchorPages = anchor.pageCount.coerceAtLeast(anchor.pages.size)
            val anchorJpVer = SeriesStemPolicy.extractVersionKey(anchor.titleJapanese)
            val anchorEnVer = SeriesStemPolicy.extractVersionKey(anchor.titlePretty.ifBlank { anchor.titleEnglish })
            val anchorPart = SeriesStemPolicy.extractBestPartNumber(
                titleJapanese = anchor.titleJapanese,
                titlePretty = anchor.titlePretty,
                titleEnglish = anchor.titleEnglish
            )
            val anchorTagWeights = buildContentTagWeights(anchor.tags.allTags)
            val anchorNorm = computeNorm(anchorTagWeights)
            val anchorCreators = extractNormalizedNames(anchor.tags.allTags, TagType.ARTIST, TagType.GROUP)
            val anchorParodiesAndChars = extractNormalizedNames(anchor.tags.allTags, TagType.PARODY, TagType.CHARACTER)

            val bestById = LinkedHashMap<String, VerifiedOtherVersion>(16)

            for (rawCand in candidates) {
                if (anchor.id > 0 && rawCand.id == anchor.id) continue
                if (!anchor.localFolderPath.isNullOrBlank() && rawCand.localFolderPath == anchor.localFolderPath) continue

                val dedupKey = if (rawCand.id > 0) "id:${rawCand.id}" else "p:${rawCand.localFolderPath.orEmpty()}"
                if (dedupKey == "p:") continue

                val localMatch = if (rawCand.id > 0) localById[rawCand.id] else null
                val isLocal = rawCand.isLocal || localMatch != null
                val effectiveFolder = rawCand.localFolderPath ?: localMatch?.folderPath
                val mergedCand = if (rawCand.tags.isEmpty() && localMatch?.detail != null) {
                    rawCand.copy(
                        tags = localMatch.detail.tags,
                        titleJapanese = rawCand.titleJapanese.ifBlank { localMatch.detail.titleJapanese },
                        titleEnglish = rawCand.titleEnglish.ifBlank { localMatch.detail.titleEnglish },
                        titlePretty = rawCand.titlePretty.ifBlank { localMatch.detail.titlePretty }
                    )
                } else {
                    rawCand
                }

                val candPart = SeriesStemPolicy.extractBestPartNumber(
                    titleJapanese = mergedCand.titleJapanese,
                    titlePretty = mergedCand.titlePretty,
                    titleEnglish = mergedCand.titleEnglish,
                    fallbackTitle = mergedCand.title
                )
                if (anchorPart != null && candPart != null && candPart != anchorPart) {
                    continue
                }

                val candJpVer = SeriesStemPolicy.extractVersionKey(mergedCand.titleJapanese)
                val candEnVer = SeriesStemPolicy.extractVersionKey(
                    mergedCand.titlePretty.ifBlank { mergedCand.titleEnglish.ifBlank { mergedCand.title } }
                )

                val jpExact = anchorJpVer.normalizedKey.isNotEmpty() &&
                    anchorJpVer.normalizedKey == candJpVer.normalizedKey &&
                    (anchorJpVer.cjkCount >= 2 || anchorJpVer.alnumCount >= 4)
                val jpOsa = if (!jpExact && anchorJpVer.normalizedKey.isNotEmpty() && candJpVer.normalizedKey.isNotEmpty() &&
                    (anchorJpVer.cjkCount >= 2 || anchorJpVer.alnumCount >= 4)
                ) {
                    SeriesStemPolicy.osaSimilarity(anchorJpVer.normalizedKey, candJpVer.normalizedKey)
                } else 0.0
                val jpScore = when {
                    jpExact -> 0.60
                    jpOsa >= 0.80 -> 0.45
                    else -> 0.0
                }

                val enExact = anchorEnVer.normalizedKey.isNotEmpty() &&
                    anchorEnVer.normalizedKey == candEnVer.normalizedKey &&
                    anchorEnVer.alnumCount >= 4
                val enOsa = if (!enExact && anchorEnVer.normalizedKey.isNotEmpty() && candEnVer.normalizedKey.isNotEmpty() &&
                    anchorEnVer.alnumCount >= 4
                ) {
                    SeriesStemPolicy.osaSimilarity(anchorEnVer.normalizedKey, candEnVer.normalizedKey)
                } else 0.0
                val enScore = if (enExact || enOsa >= 0.82) 0.35 else 0.0

                val candPages = mergedCand.pageCount
                val pageDelta = if (anchorPages > 0 && candPages > 0) abs(candPages - anchorPages) else 0
                if (anchorPages > 0 && candPages > 0) {
                    val hardMaxDelta = max(6, (anchorPages * 18) / 100)
                    if (pageDelta > hardMaxDelta && !jpExact) {
                        continue
                    }
                    if (((anchorPart != null && anchorPart >= 2 && candPart == null) ||
                            (candPart != null && candPart >= 2 && anchorPart == null)) &&
                        pageDelta > 3 && !jpExact
                    ) {
                        continue
                    }
                }
                val pageScore = if (anchorPages > 0 && candPages > 0) {
                    when {
                        pageDelta == 0 -> 0.30
                        pageDelta <= 2 -> 0.22
                        pageDelta <= 4 -> 0.10
                        else -> 0.0
                    }
                } else 0.0

                val candCreators = extractNormalizedNames(mergedCand.tags.allTags, TagType.ARTIST, TagType.GROUP)
                val sameCreator = anchorCreators.isNotEmpty() && candCreators.any { it in anchorCreators }
                val candParodiesAndChars = extractNormalizedNames(mergedCand.tags.allTags, TagType.PARODY, TagType.CHARACTER)
                val sameParodyOrChar = anchorParodiesAndChars.isNotEmpty() && candParodiesAndChars.any { it in anchorParodiesAndChars }

                val candTagWeights = buildContentTagWeights(mergedCand.tags.allTags)
                val tagOverlap = computeWeightedCosine(anchorTagWeights, anchorNorm, candTagWeights)
                val tagScore = 0.45 * tagOverlap

                val creatorBonus = if (sameCreator) 0.20 else 0.0
                val parodyCharBonus = if (sameParodyOrChar) 0.10 else 0.0

                val confidence = jpScore + enScore + pageScore + tagScore + creatorBonus + parodyCharBonus

                if (confidence < MIN_CONFIDENCE_FLOOR) continue
                if (!sameCreator && !jpExact) continue
                if (jpScore == 0.0 && enScore == 0.0) {
                    if (!sameCreator || pageScore < 0.22 || tagOverlap < 0.35) continue
                }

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
                    ?: rawCand.thumbnailUrl.takeIf { rawCand.isLocal && it.isNotBlank() }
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

        private fun buildVersionBadges(summary: GallerySummary, isLocal: Boolean): List<String> {
            val out = ArrayList<String>(4)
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
            if (isLocal) {
                out.add("In Library")
            }
            return out
        }

        private fun extractNormalizedNames(tags: Collection<Tag>, typeA: TagType, typeB: TagType): Set<String> {
            val out = HashSet<String>(4)
            for (t in tags) {
                if (t.type != typeA && t.type != typeB) continue
                val low = t.name.trim().lowercase(Locale.ROOT)
                if (low.isEmpty()) continue
                if (t.type == TagType.PARODY && low == "original") continue
                out.add(low)
            }
            return out
        }

        private fun buildContentTagWeights(tags: Collection<Tag>): Map<String, Double> {
            val map = HashMap<String, Double>(tags.size)
            for (t in tags) {
                if (t.type == TagType.LANGUAGE || t.type == TagType.CATEGORY || t.type == TagType.UNKNOWN) continue
                val low = t.name.trim().lowercase(Locale.ROOT)
                if (low.isEmpty() || low in VERSION_IGNORED_TAGS) continue
                if (t.type == TagType.PARODY && low == "original") continue
                val w = when (t.type) {
                    TagType.ARTIST, TagType.GROUP -> 2.8
                    TagType.PARODY, TagType.CHARACTER -> 2.4
                    TagType.TAG -> 1.0
                    else -> 0.0
                }
                if (w > 0.0) {
                    map["${t.type.single}:$low"] = w
                }
            }
            return map
        }

        private fun computeNorm(weights: Map<String, Double>): Double {
            var sumSq = 0.0
            for (w in weights.values) sumSq += w * w
            return if (sumSq > 0.0) sqrt(sumSq) else 0.0
        }

        private fun computeWeightedCosine(
            aWeights: Map<String, Double>,
            aNorm: Double,
            bWeights: Map<String, Double>
        ): Double {
            if (aNorm <= 1e-6 || bWeights.isEmpty()) return 0.0
            var dot = 0.0
            var bNormSq = 0.0
            for ((k, bw) in bWeights) {
                bNormSq += bw * bw
                val aw = aWeights[k]
                if (aw != null) dot += aw * bw
            }
            val bNorm = if (bNormSq > 0.0) sqrt(bNormSq) else 0.0
            if (bNorm <= 1e-6) return 0.0
            return (dot / (aNorm * bNorm)).coerceIn(0.0, 1.0)
        }

        private val VERSION_IGNORED_TAGS: Set<String> = hashSetOf(
            "translated",
            "english",
            "japanese",
            "chinese",
            "korean",
            "uncensored",
            "decensored",
            "mosaic censorship",
            "full censorship",
            "rewrite",
            "digital",
            "tankoubon",
            "incomplete",
            "sample",
            "replaced"
        )
    }
}
