package com.kana.meta.data.sync

import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.ClassifiedPoolItem
import com.kana.meta.core.policy.SeriesStemPolicy
import com.kana.meta.core.policy.WorkRelationClassifier
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

object OtherVersionsCoreEngine {
    const val MIN_CONFIDENCE_FLOOR: Double = 0.55

    private val CORE_LANGUAGES: Set<Language> = setOf(
        Language.JAPANESE,
        Language.ENGLISH,
        Language.CHINESE
    )

    fun hasAllCoreLanguages(
        anchorLanguage: Language,
        versions: List<VerifiedOtherVersion>
    ): Boolean {
        val foundLanguages = versions.mapTo(HashSet<Language>(versions.size + 1)) { it.summary.language }
        foundLanguages.add(anchorLanguage)
        return CORE_LANGUAGES.all { it in foundLanguages }
    }

    fun classifyOfflineCandidatesOnce(
        anchor: GalleryDetail,
        offlineCandidates: List<GallerySummary>,
        extraOnlineSeeds: List<GallerySummary>,
        localById: Map<Int, LocalGalleryItem>,
        titleType: TitleType,
        globalCountLookup: (TagType, String) -> Int = { _, _ -> 0 }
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

    fun deduplicateAndEnrichCandidates(
        anchor: GalleryDetail,
        candidates: List<GallerySummary>,
        localById: Map<Int, LocalGalleryItem>
    ): List<GallerySummary> {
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

    fun rankSameWorkEditions(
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

    fun buildVersionBadges(summary: GallerySummary, isLocal: Boolean): List<String> {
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
