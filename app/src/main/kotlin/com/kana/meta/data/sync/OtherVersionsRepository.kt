package com.kana.meta.data.sync

import androidx.compose.runtime.Immutable
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.MetaApiError
import com.kana.meta.core.model.MetaApiException
import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.ApiRequestPriority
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
import java.util.concurrent.ConcurrentHashMap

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

data class OfflinePreclassification(
    val verified: List<VerifiedOtherVersion>,
    val retainedCandidates: List<GallerySummary>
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

    private fun <V> trimMapIfOversized(map: ConcurrentHashMap<String, V>, maxSize: Int = 64) {
        if (map.size <= maxSize) return
        val iter = map.keys.iterator()
        var toDrop = map.size - maxSize
        while (toDrop > 0 && iter.hasNext()) {
            iter.next()
            iter.remove()
            toDrop--
        }
    }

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
        trimMapIfOversized(passivePoolByAnchor, 64)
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
        val localByPath = HashMap<String, LocalGalleryItem>(localItems.size)
        for (loc in localItems) {
            if (loc.id > 0) localById[loc.id] = loc
            if (loc.folderPath.isNotBlank()) localByPath[loc.folderPath] = loc
        }

        if (!forceRefresh) {
            val cached = sessionCache[cacheKey]
            if (cached != null) {
                val refreshed = cached.mapNotNull { entry ->
                    val locMatch = (if (entry.summary.id > 0) localById[entry.summary.id] else null)
                        ?: entry.localFolderPath?.let { localByPath[it] }
                    val nowLocal = locMatch != null
                    if (!nowLocal && entry.summary.id <= 0) return@mapNotNull null
                    val nextPath = locMatch?.folderPath
                    val nextCover = locMatch?.coverFilePath?.takeIf { it.isNotBlank() }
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
        OtherVersionsCoreEngine.buildDualAnchorQueries(anchor, tagSearchIndex::lookupGlobalCount)

    internal fun buildFallbackCreatorSearch(anchor: GalleryDetail): Pair<String?, String?> =
        OtherVersionsCoreEngine.buildFallbackCreatorSearch(anchor)

    internal fun verifyAndRankCandidates(
        anchor: GalleryDetail,
        candidates: List<GallerySummary>,
        localById: Map<Int, LocalGalleryItem>,
        titleType: TitleType
    ): List<VerifiedOtherVersion> =
        OtherVersionsCoreEngine.verifyAndRankCandidates(
            anchor = anchor,
            candidates = candidates,
            localById = localById,
            titleType = titleType,
            globalCountLookup = tagSearchIndex::lookupGlobalCount
        )

    companion object {
        const val MIN_CONFIDENCE_FLOOR: Double = OtherVersionsCoreEngine.MIN_CONFIDENCE_FLOOR

        private fun isRateLimitThrowable(t: Throwable): Boolean {
            return when (t) {
                is MetaApiException -> t.statusCode == 429 || t.apiError is MetaApiError.RateLimited
                is NhentaiApi.HttpStatusException -> t.code == 429
                else -> false
            }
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
            val (fallbackQuery, fallbackLabel) = OtherVersionsCoreEngine.buildFallbackCreatorSearch(anchor)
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

            val offlinePreclassified = OtherVersionsCoreEngine.classifyOfflineCandidatesOnce(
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
                OtherVersionsCoreEngine.verifyAndRankCandidates(
                    anchor = anchor,
                    candidates = postCatalogRaw,
                    localById = localById,
                    titleType = titleType,
                    globalCountLookup = globalCountLookup
                )
            } else {
                offlineVerified
            }

            val allCoreLanguagesFound = OtherVersionsCoreEngine.hasAllCoreLanguages(anchor.language, postCatalogVerified)
            val catalogExhausted = catalogResult.hasCreator && catalogResult.isCompleteCatalog
            val fallbackQueries = if (!hitRateLimit && !catalogExhausted && !allCoreLanguagesFound) {
                OtherVersionsCoreEngine.buildDualAnchorQueries(anchor, globalCountLookup)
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
                    if (hitRateLimit || OtherVersionsCoreEngine.hasAllCoreLanguages(anchor.language, currentVerified)) {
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
                        val nextVerified = OtherVersionsCoreEngine.verifyAndRankCandidates(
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
                            !OtherVersionsCoreEngine.hasAllCoreLanguages(anchor.language, currentVerified)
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

        fun buildDualAnchorQueries(
            anchor: GalleryDetail,
            creatorGlobalCountLookup: (TagType, String) -> Int = { _, _ -> 0 }
        ): List<String> = OtherVersionsCoreEngine.buildDualAnchorQueries(anchor, creatorGlobalCountLookup)

        fun buildFallbackCreatorSearch(anchor: GalleryDetail): Pair<String?, String?> =
            OtherVersionsCoreEngine.buildFallbackCreatorSearch(anchor)

        fun verifyAndRankCandidates(
            anchor: GalleryDetail,
            candidates: List<GallerySummary>,
            localById: Map<Int, LocalGalleryItem>,
            titleType: TitleType,
            globalCountLookup: (TagType, String) -> Int = { _, _ -> 0 }
        ): List<VerifiedOtherVersion> = OtherVersionsCoreEngine.verifyAndRankCandidates(
            anchor = anchor,
            candidates = candidates,
            localById = localById,
            titleType = titleType,
            globalCountLookup = globalCountLookup
        )
    }
}
