package com.kana.meta.core.policy

import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.SpecialTagIds
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagType
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class WorkRelationKind {
    SAME_WORK_EDITION,
    SERIES_SIBLING,
    DISTINCT_WORK
}

data class WorkClassification(
    val kind: WorkRelationKind,
    val confidence: Double,
    val resolvedAnchorPart: Int?,
    val resolvedCandidatePart: Int?,
    val seriesStemKey: String = ""
)

data class ClassifiedPoolItem<T>(
    val item: T,
    val summary: GallerySummary,
    val classification: WorkClassification
)

data class PoolClassificationResult<T>(
    val clusterHasThreePartSignal: Boolean,
    val resolvedAnchorPart: Int?,
    val sameWorkEditions: List<ClassifiedPoolItem<T>>,
    val seriesSiblings: List<ClassifiedPoolItem<T>>,
    val distinctWorks: List<ClassifiedPoolItem<T>>
)

object WorkRelationClassifier {
    private const val MEGA_TAG_COUNT_THRESHOLD: Int = 45_000

    private val EDITION_IGNORED_TAGS: Set<String> = hashSetOf(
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
        "replaced",
        "full color",
        "multi-work series",
        "story arc",
        "doujinshi",
        "manga",
        "artistcg",
        "gamecg",
        "imageset",
        "western",
        "misc",
        "non-h"
    )

    private val IGNORED_RAW_TAG_IDS: Set<Int> = hashSetOf(
        SpecialTagIds.LANGUAGE_ENGLISH,
        SpecialTagIds.LANGUAGE_JAPANESE,
        SpecialTagIds.LANGUAGE_CHINESE,
        17249,
        33172,
        33173
    )

    data class WorkProfile(
        val id: Int,
        val localFolderPath: String?,
        val language: Language,
        val pageCount: Int,
        val jpVersion: VersionKey,
        val enVersion: VersionKey,
        val jpSeries: ParsedSeriesTitle?,
        val enSeries: ParsedSeriesTitle?,
        val bestPartParsed: ParsedSeriesTitle?,
        val creators: Set<String>,
        val nonOriginalParodies: Set<String>,
        val characters: Set<String>,
        val specificContentTags: Set<String>,
        val specificRawTagIds: Set<Int>,
        val hasMultiWorkTag: Boolean,
        val isUncensored: Boolean,
        val isColorized: Boolean,
        val isDigital: Boolean,
        val latinVersions: List<VersionKey> = emptyList(),
        val latinSeries: List<ParsedSeriesTitle> = emptyList()
    ) {
        fun resolvedPart(clusterHasThreePartSignal: Boolean): Int? {
            return bestPartParsed?.resolvePartNumber(clusterHasThreePartSignal)
        }

        fun contributesThreePartSignal(): Boolean {
            if (jpSeries?.isMiddleKanjiMarker == true || enSeries?.isMiddleKanjiMarker == true) {
                return true
            }
            if (jpSeries?.partKind == PartResolutionKind.EXPLICIT_NUMBER) {
                val n = jpSeries.partNumber
                if (n != null && n in 3..90) return true
            }
            if (enSeries?.partKind == PartResolutionKind.EXPLICIT_NUMBER) {
                val n = enSeries.partNumber
                if (n != null && n in 3..90) return true
            }
            for (ser in latinSeries) {
                if (ser.isMiddleKanjiMarker) return true
                if (ser.partKind == PartResolutionKind.EXPLICIT_NUMBER) {
                    val n = ser.partNumber
                    if (n != null && n in 3..90) return true
                }
            }
            return false
        }

        fun hasDistinctEditionFlagFrom(other: WorkProfile): Boolean {
            return isUncensored != other.isUncensored ||
                isColorized != other.isColorized ||
                isDigital != other.isDigital
        }
    }

    fun buildProfile(
        detail: GalleryDetail,
        globalCountLookup: (TagType, String) -> Int = { _, _ -> 0 }
    ): WorkProfile {
        return buildProfileInternal(
            id = detail.id,
            localFolderPath = detail.localFolderPath,
            language = detail.language,
            pageCount = detail.pageCount.coerceAtLeast(detail.pages.size),
            titleJapanese = detail.titleJapanese,
            titlePretty = detail.titlePretty,
            titleEnglish = detail.titleEnglish,
            fallbackTitle = detail.displayTitle(),
            tags = detail.tags.allTags,
            rawTagIds = emptySet(),
            globalCountLookup = globalCountLookup
        )
    }

    fun buildProfile(
        summary: GallerySummary,
        globalCountLookup: (TagType, String) -> Int = { _, _ -> 0 }
    ): WorkProfile {
        return buildProfileInternal(
            id = summary.id,
            localFolderPath = summary.localFolderPath,
            language = summary.language,
            pageCount = summary.pageCount,
            titleJapanese = summary.titleJapanese,
            titlePretty = summary.titlePretty,
            titleEnglish = summary.titleEnglish,
            fallbackTitle = summary.title,
            tags = summary.tags.allTags,
            rawTagIds = summary.rawTagIds,
            globalCountLookup = globalCountLookup
        )
    }

    private fun buildProfileInternal(
        id: Int,
        localFolderPath: String?,
        language: Language,
        pageCount: Int,
        titleJapanese: String,
        titlePretty: String,
        titleEnglish: String,
        fallbackTitle: String,
        tags: Collection<Tag>,
        rawTagIds: Set<Int>,
        globalCountLookup: (TagType, String) -> Int
    ): WorkProfile {
        val jpVer = SeriesStemPolicy.extractVersionKey(titleJapanese)
        val jpSer = if (titleJapanese.isNotBlank()) SeriesStemPolicy.extractSeriesStemAndPart(titleJapanese) else null

        val latinCandidates = SeriesStemPolicy.extractLatinTitleCandidates(
            titlePretty = titlePretty,
            titleEnglish = titleEnglish,
            fallbackTitle = fallbackTitle
        )
        val latinVersions = ArrayList<VersionKey>(latinCandidates.size)
        val latinSeries = ArrayList<ParsedSeriesTitle>(latinCandidates.size)
        for (cand in latinCandidates) {
            latinVersions.add(SeriesStemPolicy.extractVersionKey(cand))
            latinSeries.add(SeriesStemPolicy.extractSeriesStemAndPart(cand))
        }
        val enFallbackSrc = titleEnglish.ifBlank { titlePretty.ifBlank { fallbackTitle } }
        val enVer = latinVersions.firstOrNull() ?: SeriesStemPolicy.extractVersionKey(enFallbackSrc)
        val enSer = latinSeries.firstOrNull()
        val bestPart = selectBestPartParsed(jpSer, latinSeries)

        val creators = HashSet<String>(4)
        val parodies = HashSet<String>(4)
        val characters = HashSet<String>(6)
        val specificTags = HashSet<String>(16)
        val specificIds = HashSet<Int>(tags.size + rawTagIds.size)
        var hasMultiWork = false
        var isUncensored = false
        var isColorized = false
        var isDigital = false

        val creatorIds = HashSet<Int>(4)
        for (t in tags) {
            val low = t.name.trim().lowercase(Locale.ROOT)
            if (low.isEmpty()) continue
            when (t.type) {
                TagType.ARTIST, TagType.GROUP -> {
                    creators.add(low)
                    if (t.id > 0) creatorIds.add(t.id)
                }
                TagType.PARODY -> {
                    if (low != "original") {
                        parodies.add(low)
                        specificTags.add("p:$low")
                        if (t.id > 0) specificIds.add(t.id)
                    }
                }
                TagType.CHARACTER -> {
                    characters.add(low)
                    specificTags.add("c:$low")
                    if (t.id > 0) specificIds.add(t.id)
                }
                TagType.TAG -> {
                    if (low == "multi-work series" || low == "story arc") {
                        hasMultiWork = true
                    }
                    if (low == "uncensored" || low == "decensored") {
                        isUncensored = true
                    }
                    if (low == "full color") {
                        isColorized = true
                    }
                    if (low == "digital") {
                        isDigital = true
                    }
                    if (low !in EDITION_IGNORED_TAGS &&
                        low !in RelatedQueryPlanner.MEGA_GENERIC_TAGS &&
                        !RelatedQueryPlanner.isBoilerplateName(low)
                    ) {
                        val gCount = if (t.count > 0) t.count else globalCountLookup(TagType.TAG, low)
                        if (gCount <= 0 || gCount < MEGA_TAG_COUNT_THRESHOLD) {
                            specificTags.add("t:$low")
                            if (t.id > 0) specificIds.add(t.id)
                        }
                    }
                }
                else -> Unit
            }
        }
        for (tid in rawTagIds) {
            if (tid > 0 && tid !in IGNORED_RAW_TAG_IDS && tid !in creatorIds) {
                specificIds.add(tid)
            }
        }

        val combinedTitles = "$titleJapanese $titleEnglish $titlePretty $fallbackTitle".lowercase(Locale.ROOT)
        if (!isUncensored && (
                combinedTitles.contains("無修正") ||
                    combinedTitles.contains("无修正") ||
                    combinedTitles.contains("無修") ||
                    combinedTitles.contains("无修") ||
                    combinedTitles.contains("uncensored") ||
                    combinedTitles.contains("decensored")
                )
        ) {
            isUncensored = true
        }
        if (!isColorized && (
                combinedTitles.contains("full color") ||
                    combinedTitles.contains("colorized") ||
                    combinedTitles.contains("フルカラー") ||
                    combinedTitles.contains("カラー版")
                )
        ) {
            isColorized = true
        }
        if (!isDigital && (
                combinedTitles.contains("digital") ||
                    combinedTitles.contains("デジタル") ||
                    combinedTitles.contains("dl版") ||
                    combinedTitles.contains("電子版")
                )
        ) {
            isDigital = true
        }

        return WorkProfile(
            id = id,
            localFolderPath = localFolderPath?.takeIf { it.isNotBlank() },
            language = language,
            pageCount = pageCount,
            jpVersion = jpVer,
            enVersion = enVer,
            jpSeries = jpSer,
            enSeries = enSer,
            bestPartParsed = bestPart,
            creators = creators,
            nonOriginalParodies = parodies,
            characters = characters,
            specificContentTags = specificTags,
            specificRawTagIds = specificIds,
            hasMultiWorkTag = hasMultiWork,
            isUncensored = isUncensored,
            isColorized = isColorized,
            isDigital = isDigital,
            latinVersions = latinVersions,
            latinSeries = latinSeries
        )
    }

    private fun selectBestPartParsed(
        jpSeries: ParsedSeriesTitle?,
        latinSeries: List<ParsedSeriesTitle>
    ): ParsedSeriesTitle? {
        var secondOrThirdFallback: ParsedSeriesTitle? = null
        if (jpSeries != null) {
            if (jpSeries.partKind == PartResolutionKind.EXPLICIT_NUMBER && jpSeries.partNumber != null) {
                return jpSeries
            }
            if (jpSeries.partKind == PartResolutionKind.SECOND_OR_THIRD) {
                secondOrThirdFallback = jpSeries
            }
        }
        for (ser in latinSeries) {
            if (ser.partKind == PartResolutionKind.EXPLICIT_NUMBER && ser.partNumber != null) {
                return ser
            }
            if (ser.partKind == PartResolutionKind.SECOND_OR_THIRD && secondOrThirdFallback == null) {
                secondOrThirdFallback = ser
            }
        }
        return secondOrThirdFallback
    }

    fun isSameIdentity(a: WorkProfile, b: WorkProfile): Boolean {
        if (a.id > 0 && b.id > 0 && a.id == b.id) return true
        if (a.localFolderPath != null && b.localFolderPath != null && a.localFolderPath == b.localFolderPath) {
            return true
        }
        return false
    }

    fun <T> classifyPool(
        anchor: GalleryDetail,
        candidates: List<T>,
        summaryOf: (T) -> GallerySummary,
        globalCountLookup: (TagType, String) -> Int = { _, _ -> 0 }
    ): PoolClassificationResult<T> {
        val anchorProfile = buildProfile(anchor, globalCountLookup)
        if (candidates.isEmpty()) {
            return PoolClassificationResult(
                clusterHasThreePartSignal = anchorProfile.contributesThreePartSignal(),
                resolvedAnchorPart = anchorProfile.resolvedPart(anchorProfile.contributesThreePartSignal()),
                sameWorkEditions = emptyList(),
                seriesSiblings = emptyList(),
                distinctWorks = emptyList()
            )
        }

        val summaries = ArrayList<GallerySummary>(candidates.size)
        val profiles = ArrayList<WorkProfile>(candidates.size)
        for (item in candidates) {
            val s = summaryOf(item)
            summaries.add(s)
            profiles.add(buildProfile(s, globalCountLookup))
        }

        var threePartSignal = anchorProfile.contributesThreePartSignal()
        if (!threePartSignal) {
            for (cand in profiles) {
                if (isSameIdentity(anchorProfile, cand)) continue
                if (cand.contributesThreePartSignal() && belongsToAnchorSeriesCluster(anchorProfile, cand)) {
                    threePartSignal = true
                    break
                }
            }
        }

        val resolvedAnchorPart = anchorProfile.resolvedPart(threePartSignal)
        val editions = ArrayList<ClassifiedPoolItem<T>>()
        val siblings = ArrayList<ClassifiedPoolItem<T>>()
        val distinct = ArrayList<ClassifiedPoolItem<T>>()

        for (i in candidates.indices) {
            val cand = profiles[i]
            if (isSameIdentity(anchorProfile, cand)) continue
            val cls = classifyPair(
                anchor = anchorProfile,
                candidate = cand,
                clusterHasThreePartSignal = threePartSignal
            )
            val entry = ClassifiedPoolItem(
                item = candidates[i],
                summary = summaries[i],
                classification = cls
            )
            when (cls.kind) {
                WorkRelationKind.SAME_WORK_EDITION -> editions.add(entry)
                WorkRelationKind.SERIES_SIBLING -> siblings.add(entry)
                WorkRelationKind.DISTINCT_WORK -> distinct.add(entry)
            }
        }

        return PoolClassificationResult(
            clusterHasThreePartSignal = threePartSignal,
            resolvedAnchorPart = resolvedAnchorPart,
            sameWorkEditions = editions,
            seriesSiblings = siblings,
            distinctWorks = distinct
        )
    }

    fun classifySingle(
        anchor: GalleryDetail,
        candidate: GallerySummary,
        clusterHasThreePartSignal: Boolean = false,
        globalCountLookup: (TagType, String) -> Int = { _, _ -> 0 }
    ): WorkClassification {
        val anchorProfile = buildProfile(anchor, globalCountLookup)
        val candProfile = buildProfile(candidate, globalCountLookup)
        val effectiveThreePart = clusterHasThreePartSignal ||
            anchorProfile.contributesThreePartSignal() ||
            (candProfile.contributesThreePartSignal() && belongsToAnchorSeriesCluster(anchorProfile, candProfile))
        return classifyPair(anchorProfile, candProfile, effectiveThreePart)
    }

    fun areSameEdition(
        a: GallerySummary,
        b: GallerySummary,
        clusterHasThreePartSignal: Boolean = false,
        globalCountLookup: (TagType, String) -> Int = { _, _ -> 0 }
    ): Boolean {
        val pa = buildProfile(a, globalCountLookup)
        val pb = buildProfile(b, globalCountLookup)
        if (isSameIdentity(pa, pb)) return true
        val effectiveThreePart = clusterHasThreePartSignal ||
            pa.contributesThreePartSignal() ||
            pb.contributesThreePartSignal()
        return classifyPair(pa, pb, effectiveThreePart).kind == WorkRelationKind.SAME_WORK_EDITION
    }

    fun classifyPair(
        anchor: WorkProfile,
        candidate: WorkProfile,
        clusterHasThreePartSignal: Boolean
    ): WorkClassification {
        val anchorPart = anchor.resolvedPart(clusterHasThreePartSignal)
        val candPart = candidate.resolvedPart(clusterHasThreePartSignal)

        if (isSameIdentity(anchor, candidate)) {
            return WorkClassification(
                kind = WorkRelationKind.DISTINCT_WORK,
                confidence = 0.0,
                resolvedAnchorPart = anchorPart,
                resolvedCandidatePart = candPart
            )
        }

        val sameCreator = anchor.creators.isNotEmpty() && candidate.creators.any { it in anchor.creators }
        val sameParody = anchor.nonOriginalParodies.isNotEmpty() &&
            candidate.nonOriginalParodies.any { it in anchor.nonOriginalParodies }
        val sameCharacter = anchor.characters.isNotEmpty() &&
            candidate.characters.any { it in anchor.characters }

        val parodyConflict = anchor.nonOriginalParodies.isNotEmpty() &&
            candidate.nonOriginalParodies.isNotEmpty() &&
            !sameParody
        val characterConflict = anchor.characters.isNotEmpty() &&
            candidate.characters.isNotEmpty() &&
            !sameCharacter

        val aPages = anchor.pageCount
        val cPages = candidate.pageCount
        val bothHavePages = aPages > 0 && cPages > 0
        val pageDelta = if (bothHavePages) abs(cPages - aPages) else 0
        val refPages = max(aPages, cPages)

        val jpValid = hasUsableJpStem(anchor.jpVersion) && hasUsableJpStem(candidate.jpVersion)
        val aJpFull = anchor.jpVersion.normalizedKey
        val cJpFull = candidate.jpVersion.normalizedKey
        val aJpStem = anchor.jpVersion.stemWithoutPart.ifEmpty { aJpFull }
        val cJpStem = candidate.jpVersion.stemWithoutPart.ifEmpty { cJpFull }

        val jpFullExact = jpValid && aJpFull == cJpFull
        val jpStemExact = jpValid && aJpStem.isNotEmpty() && aJpStem == cJpStem &&
            (min(anchor.jpVersion.cjkCount, candidate.jpVersion.cjkCount) >= 2 ||
                min(anchor.jpVersion.alnumCount, candidate.jpVersion.alnumCount) >= 4)
        val jpStemSim = if (jpStemExact) {
            1.0
        } else if (jpValid && aJpStem.isNotEmpty() && cJpStem.isNotEmpty()) {
            SeriesStemPolicy.osaSimilarity(aJpStem, cJpStem)
        } else {
            0.0
        }
        val jpPrefixContains = jpValid && isStrongCjkPrefixContainment(aJpStem, cJpStem)

        val aLatinVersions = effectiveLatinVersions(anchor)
        val cLatinVersions = effectiveLatinVersions(candidate)
        val latinMatch = compareLatinVersions(aLatinVersions, cLatinVersions)
        val aEnStem = anchor.enVersion.stemWithoutPart.ifEmpty { anchor.enVersion.normalizedKey }

        val resolvedPartConflict = anchorPart != null && candPart != null && anchorPart != candPart
        val oneSidedPartConflict =
            (anchorPart != null && (anchorPart >= 2 || anchorPart == 0) && candPart == null) ||
                (candPart != null && (candPart >= 2 || candPart == 0) && anchorPart == null)

        val editionConfidence = evaluateSameWorkEdition(
            anchor = anchor,
            candidate = candidate,
            sameCreator = sameCreator,
            sameParody = sameParody,
            sameCharacter = sameCharacter,
            parodyConflict = parodyConflict,
            characterConflict = characterConflict,
            bothHavePages = bothHavePages,
            pageDelta = pageDelta,
            refPages = refPages,
            resolvedPartConflict = resolvedPartConflict,
            oneSidedPartConflict = oneSidedPartConflict,
            anchorPart = anchorPart,
            candPart = candPart,
            jpValid = jpValid,
            jpFullExact = jpFullExact,
            jpStemExact = jpStemExact,
            jpStemSim = jpStemSim,
            jpPrefixContains = jpPrefixContains,
            latinMatch = latinMatch
        )

        if (editionConfidence > 0.0) {
            return WorkClassification(
                kind = WorkRelationKind.SAME_WORK_EDITION,
                confidence = editionConfidence,
                resolvedAnchorPart = anchorPart,
                resolvedCandidatePart = candPart,
                seriesStemKey = aJpStem.ifEmpty { aEnStem }
            )
        }

        val jpSeriesScore = SeriesStemPolicy.scoreSeriesStemPair(anchor.jpSeries, candidate.jpSeries, sameCreator, sameParody)
        val aLatinSeries = effectiveLatinSeries(anchor)
        val cLatinSeries = effectiveLatinSeries(candidate)
        var enSeriesScore = 0.0
        for (aSer in aLatinSeries) {
            for (cSer in cLatinSeries) {
                val sc = SeriesStemPolicy.scoreSeriesStemPair(aSer, cSer, sameCreator, sameParody)
                if (sc > enSeriesScore) enSeriesScore = sc
            }
        }
        val bestSeriesStemScore = max(jpSeriesScore, enSeriesScore)
        if (bestSeriesStemScore > 0.0 && !parodyConflict) {
            val differentParts = resolvedPartConflict ||
                (anchorPart == null && candPart != null) ||
                (anchorPart != null && candPart == null)
            val distinctPageCount = bothHavePages && pageDelta > max(3, (refPages * 8) / 100)
            val distinctSubtitles = (jpValid && aJpFull != cJpFull && jpStemExact) ||
                latinMatch.anyDistinctSubtitleSameStem
            val samePartBoth = anchorPart != null && candPart != null && anchorPart == candPart
            if (!samePartBoth && (differentParts || distinctPageCount || distinctSubtitles)) {
                val partBonus = if (differentParts) 0.12 else 0.0
                val seriesKey = anchor.jpSeries?.seriesStem?.takeIf { it.isNotEmpty() }
                    ?: anchor.enSeries?.seriesStem.orEmpty()
                return WorkClassification(
                    kind = WorkRelationKind.SERIES_SIBLING,
                    confidence = (bestSeriesStemScore + partBonus).coerceAtMost(1.0),
                    resolvedAnchorPart = anchorPart,
                    resolvedCandidatePart = candPart,
                    seriesStemKey = seriesKey
                )
            }
        }

        return WorkClassification(
            kind = WorkRelationKind.DISTINCT_WORK,
            confidence = 0.0,
            resolvedAnchorPart = anchorPart,
            resolvedCandidatePart = candPart
        )
    }

    private data class LatinMatchStats(
        val anyComparable: Boolean,
        val anyFullExact: Boolean,
        val anyStemExact: Boolean,
        val bestStemSim: Double,
        val bestFullExactMinAlnum: Int,
        val bestStemExactMinAlnum: Int,
        val anyDistinctSubtitleSameStem: Boolean
    )

    private fun effectiveLatinVersions(profile: WorkProfile): List<VersionKey> {
        if (profile.latinVersions.isNotEmpty()) return profile.latinVersions
        return if (profile.enVersion.normalizedKey.isNotEmpty()) listOf(profile.enVersion) else emptyList()
    }

    private fun effectiveLatinSeries(profile: WorkProfile): List<ParsedSeriesTitle> {
        if (profile.latinSeries.isNotEmpty()) return profile.latinSeries
        return if (profile.enSeries != null) listOf(profile.enSeries) else emptyList()
    }

    private fun compareLatinVersions(
        aVersions: List<VersionKey>,
        cVersions: List<VersionKey>
    ): LatinMatchStats {
        var anyComparable = false
        var anyFullExact = false
        var anyStemExact = false
        var bestStemSim = 0.0
        var bestFullExactMinAlnum = 0
        var bestStemExactMinAlnum = 0
        var anyDistinctSubtitleSameStem = false

        for (aVer in aVersions) {
            if (!hasUsableEnStem(aVer)) continue
            val aFull = aVer.normalizedKey
            val aStem = aVer.stemWithoutPart.ifEmpty { aFull }
            for (cVer in cVersions) {
                if (!hasUsableEnStem(cVer)) continue
                anyComparable = true
                val cFull = cVer.normalizedKey
                val cStem = cVer.stemWithoutPart.ifEmpty { cFull }
                val pairMinAlnum = min(aVer.alnumCount, cVer.alnumCount)
                val pairMinCjk = min(aVer.cjkCount, cVer.cjkCount)

                val fullExact = aFull == cFull
                if (fullExact) {
                    anyFullExact = true
                    if (pairMinAlnum > bestFullExactMinAlnum) {
                        bestFullExactMinAlnum = pairMinAlnum
                    }
                }

                val stemExact = aStem.isNotEmpty() && aStem == cStem && (pairMinAlnum >= 5 || pairMinCjk >= 2)
                if (stemExact) {
                    anyStemExact = true
                    if (pairMinAlnum > bestStemExactMinAlnum) {
                        bestStemExactMinAlnum = pairMinAlnum
                    }
                    if (aFull != cFull) {
                        anyDistinctSubtitleSameStem = true
                    }
                }

                val sim = if (fullExact || stemExact) {
                    1.0
                } else if (aStem.isNotEmpty() && cStem.isNotEmpty()) {
                    SeriesStemPolicy.osaSimilarity(aStem, cStem)
                } else {
                    0.0
                }
                if (sim > bestStemSim) {
                    bestStemSim = sim
                }
            }
        }

        return LatinMatchStats(
            anyComparable = anyComparable,
            anyFullExact = anyFullExact,
            anyStemExact = anyStemExact,
            bestStemSim = bestStemSim,
            bestFullExactMinAlnum = bestFullExactMinAlnum,
            bestStemExactMinAlnum = bestStemExactMinAlnum,
            anyDistinctSubtitleSameStem = anyDistinctSubtitleSameStem
        )
    }

    private fun evaluateSameWorkEdition(
        anchor: WorkProfile,
        candidate: WorkProfile,
        sameCreator: Boolean,
        sameParody: Boolean,
        sameCharacter: Boolean,
        parodyConflict: Boolean,
        characterConflict: Boolean,
        bothHavePages: Boolean,
        pageDelta: Int,
        refPages: Int,
        resolvedPartConflict: Boolean,
        oneSidedPartConflict: Boolean,
        anchorPart: Int?,
        candPart: Int?,
        jpValid: Boolean,
        jpFullExact: Boolean,
        jpStemExact: Boolean,
        jpStemSim: Double,
        jpPrefixContains: Boolean,
        latinMatch: LatinMatchStats
    ): Double {
        if (resolvedPartConflict) return 0.0
        if (parodyConflict) return 0.0
        if (oneSidedPartConflict) return 0.0

        val jpExactEdition = jpFullExact || (jpStemExact && anchorPart == candPart)
        val enExactEdition = latinMatch.anyFullExact || (latinMatch.anyStemExact && anchorPart == candPart)
        val strongTitleProof = jpExactEdition ||
            enExactEdition ||
            (jpValid && jpStemSim >= 0.86) ||
            latinMatch.bestStemSim >= 0.88

        if (bothHavePages) {
            val hardMaxDelta = if (strongTitleProof) {
                max(8, (refPages * 20) / 100)
            } else {
                max(5, (refPages * 15) / 100)
            }
            if (pageDelta > hardMaxDelta) return 0.0
        }
        if (characterConflict && !jpExactEdition) return 0.0

        val hasStrongLatinMatch = enExactEdition || latinMatch.bestStemSim >= 0.88
        val jpTitleVeto = !hasStrongLatinMatch &&
            jpValid &&
            (anchor.jpVersion.cjkCount >= 3 || anchor.jpVersion.alnumCount >= 5) &&
            (candidate.jpVersion.cjkCount >= 3 || candidate.jpVersion.alnumCount >= 5) &&
            jpStemSim < 0.45 &&
            !jpPrefixContains
        if (jpTitleVeto) return 0.0

        val knownSameLanguage = anchor.language != Language.UNKNOWN &&
            anchor.language != Language.ALL &&
            anchor.language == candidate.language
        if (knownSameLanguage && !anchor.hasDistinctEditionFlagFrom(candidate)) {
            val sameLangSim = when (anchor.language) {
                Language.JAPANESE -> if (jpValid) jpStemSim else latinMatch.bestStemSim
                Language.CHINESE -> max(jpStemSim, latinMatch.bestStemSim)
                else -> if (latinMatch.anyComparable) latinMatch.bestStemSim else jpStemSim
            }
            val sameLangComparable = when (anchor.language) {
                Language.JAPANESE -> jpValid || latinMatch.anyComparable
                Language.CHINESE -> jpValid || latinMatch.anyComparable
                else -> latinMatch.anyComparable || jpValid
            }
            if (sameLangComparable && sameLangSim < 0.50 && !jpPrefixContains) {
                return 0.0
            }
        }

        val pageScore = if (bothHavePages) {
            when {
                pageDelta == 0 -> 0.20
                pageDelta <= 2 -> 0.14
                pageDelta <= 4 -> 0.08
                else -> 0.0
            }
        } else {
            0.05
        }
        val creatorBonus = if (sameCreator) 0.14 else 0.0
        val contextBonus = (if (sameParody) 0.06 else 0.0) + (if (sameCharacter) 0.06 else 0.0)

        val minJpCjk = min(anchor.jpVersion.cjkCount, candidate.jpVersion.cjkCount)
        val minJpAlnum = min(anchor.jpVersion.alnumCount, candidate.jpVersion.alnumCount)
        val proofAExact = jpExactEdition && (sameCreator || minJpCjk >= 4 || minJpAlnum >= 8)
        val proofAFuzzy = jpValid && sameCreator && jpStemSim >= 0.80 && anchorPart == candPart
        val proofACjkNumberedCrossLang = jpValid &&
            sameCreator &&
            anchorPart != null &&
            anchorPart == candPart &&
            anchor.language != Language.UNKNOWN &&
            candidate.language != Language.UNKNOWN &&
            anchor.language != candidate.language &&
            (!bothHavePages || pageDelta <= max(8, (refPages * 20) / 100)) &&
            anchor.jpVersion.cjkCount >= 3 &&
            candidate.jpVersion.cjkCount >= 3 &&
            jpStemSim >= 0.62
        if (proofAExact || proofAFuzzy || proofACjkNumberedCrossLang) {
            val base = when {
                proofAExact -> 0.72
                proofAFuzzy -> 0.60
                else -> 0.58
            }
            return (base + pageScore + creatorBonus + contextBonus).coerceAtMost(1.0)
        }

        val enExactMinAlnum = max(
            latinMatch.bestFullExactMinAlnum,
            if (anchorPart == candPart) latinMatch.bestStemExactMinAlnum else 0
        )
        val proofBExact = enExactEdition && (sameCreator || (enExactMinAlnum >= 14 && (sameParody || sameCharacter)))
        val proofBFuzzy = latinMatch.anyComparable && sameCreator && latinMatch.bestStemSim >= 0.84 && anchorPart == candPart
        if (proofBExact || proofBFuzzy) {
            val base = if (proofBExact) 0.66 else 0.56
            return (base + pageScore + creatorBonus + contextBonus).coerceAtMost(1.0)
        }

        val diffLangOrEdition = (anchor.language != Language.UNKNOWN &&
            candidate.language != Language.UNKNOWN &&
            anchor.language != candidate.language) ||
            anchor.hasDistinctEditionFlagFrom(candidate)
        val tightPageMatch = bothHavePages && pageDelta <= max(5, (refPages * 15) / 100)
        if (sameCreator && diffLangOrEdition && tightPageMatch && !parodyConflict && !characterConflict && !jpTitleVeto) {
            val (sharedCount, jaccard, overlapCoeff, minSize) = computeSpecificTagJaccard(anchor, candidate)
            val passesProofC = (sharedCount >= 4 && jaccard >= 0.60) ||
                (sharedCount >= 4 && minSize >= 4 && overlapCoeff >= 0.80) ||
                (sharedCount in 2..3 && minSize <= 4 && jaccard >= 0.78)
            if (passesProofC) {
                return (0.56 + 0.24 * jaccard + pageScore * 0.6 + contextBonus).coerceAtMost(0.94)
            }
        }

        return 0.0
    }

    private data class TagOverlapStats(
        val shared: Int,
        val jaccard: Double,
        val overlapCoeff: Double,
        val minSize: Int
    )

    private fun computeSpecificTagJaccard(a: WorkProfile, b: WorkProfile): TagOverlapStats {
        if (a.specificContentTags.isNotEmpty() && b.specificContentTags.isNotEmpty()) {
            var shared = 0
            val smaller = if (a.specificContentTags.size <= b.specificContentTags.size) {
                a.specificContentTags
            } else {
                b.specificContentTags
            }
            val larger = if (smaller === a.specificContentTags) b.specificContentTags else a.specificContentTags
            for (k in smaller) {
                if (k in larger) shared++
            }
            val union = a.specificContentTags.size + b.specificContentTags.size - shared
            val minSize = smaller.size
            val jaccard = if (union > 0) shared.toDouble() / union.toDouble() else 0.0
            val overlapCoeff = if (minSize > 0) shared.toDouble() / minSize.toDouble() else 0.0
            return TagOverlapStats(shared, jaccard, overlapCoeff, minSize)
        }
        if (a.specificRawTagIds.isNotEmpty() && b.specificRawTagIds.isNotEmpty()) {
            var shared = 0
            val smaller = if (a.specificRawTagIds.size <= b.specificRawTagIds.size) {
                a.specificRawTagIds
            } else {
                b.specificRawTagIds
            }
            val larger = if (smaller === a.specificRawTagIds) b.specificRawTagIds else a.specificRawTagIds
            for (tid in smaller) {
                if (tid in larger) shared++
            }
            val union = a.specificRawTagIds.size + b.specificRawTagIds.size - shared
            val minSize = smaller.size
            val jaccard = if (union > 0) shared.toDouble() / union.toDouble() else 0.0
            val overlapCoeff = if (minSize > 0) shared.toDouble() / minSize.toDouble() else 0.0
            return TagOverlapStats(shared, jaccard, overlapCoeff, minSize)
        }
        return TagOverlapStats(0, 0.0, 0.0, 0)
    }

    internal fun belongsToAnchorSeriesCluster(anchor: WorkProfile, cand: WorkProfile): Boolean {
        val sameCreator = anchor.creators.isNotEmpty() && cand.creators.any { it in anchor.creators }
        val sameParody = anchor.nonOriginalParodies.isNotEmpty() &&
            cand.nonOriginalParodies.any { it in anchor.nonOriginalParodies }
        val jpScore = SeriesStemPolicy.scoreSeriesStemPair(anchor.jpSeries, cand.jpSeries, sameCreator, sameParody)
        if (jpScore > 0.0) return true
        val aLatinSeries = effectiveLatinSeries(anchor)
        val cLatinSeries = effectiveLatinSeries(cand)
        for (aSer in aLatinSeries) {
            for (cSer in cLatinSeries) {
                if (SeriesStemPolicy.scoreSeriesStemPair(aSer, cSer, sameCreator, sameParody) > 0.0) {
                    return true
                }
            }
        }
        return false
    }

    private fun hasUsableJpStem(key: VersionKey): Boolean {
        return key.normalizedKey.isNotEmpty() && (key.cjkCount >= 2 || key.alnumCount >= 4)
    }

    private fun hasUsableEnStem(key: VersionKey): Boolean {
        return key.normalizedKey.isNotEmpty() && (key.alnumCount >= 4 || key.cjkCount >= 2)
    }

    private fun isStrongCjkPrefixContainment(a: String, b: String): Boolean {
        val shorter = if (a.length <= b.length) a else b
        val longer = if (a.length <= b.length) b else a
        var cjk = 0
        for (i in shorter.indices) {
            if (SeriesStemPolicy.isCjkOrKana(shorter[i])) cjk++
        }
        if (cjk < 4) return false
        return longer.startsWith(shorter) && (longer.length - shorter.length) <= 18
    }

    fun deduplicateRelatedEditions(
        candidates: List<GallerySummary>,
        preferredLanguage: Language,
        offlineIds: Set<Int>,
        globalCountLookup: (TagType, String) -> Int = { _, _ -> 0 }
    ): List<GallerySummary> {
        if (candidates.size <= 1) return candidates
        val profiles = candidates.map { buildProfile(it, globalCountLookup) }
        val clusters = ArrayList<MutableList<Int>>(candidates.size)
        for (i in candidates.indices) {
            val p = profiles[i]
            var matchedClusterIdx = -1
            for (cIdx in clusters.indices) {
                val repIdx = clusters[cIdx][0]
                val rep = profiles[repIdx]
                val threePart = p.contributesThreePartSignal() || rep.contributesThreePartSignal()
                if (classifyPair(rep, p, threePart).kind == WorkRelationKind.SAME_WORK_EDITION) {
                    matchedClusterIdx = cIdx
                    break
                }
            }
            if (matchedClusterIdx >= 0) {
                clusters[matchedClusterIdx].add(i)
            } else {
                clusters.add(mutableListOf(i))
            }
        }
        val out = ArrayList<GallerySummary>(clusters.size)
        val prefLang = preferredLanguage.takeIf { it != Language.ALL && it != Language.UNKNOWN }
        for (group in clusters) {
            if (group.size == 1) {
                out.add(candidates[group[0]])
                continue
            }
            var bestIdx = group[0]
            var bestScore = editionPreferenceScore(candidates[bestIdx], prefLang, offlineIds)
            for (k in 1 until group.size) {
                val idx = group[k]
                val sc = editionPreferenceScore(candidates[idx], prefLang, offlineIds)
                if (sc > bestScore) {
                    bestScore = sc
                    bestIdx = idx
                }
            }
            out.add(candidates[bestIdx])
        }
        return out
    }

    private fun editionPreferenceScore(
        summary: GallerySummary,
        preferredLanguage: Language?,
        offlineIds: Set<Int>
    ): Int {
        var score = 0
        if (preferredLanguage != null && summary.language == preferredLanguage) score += 8
        if (summary.isLocal || (summary.id > 0 && summary.id in offlineIds)) score += 4
        if (SeriesStemPolicy.hasUncensoredMarker(summary)) score += 1
        return score
    }
}
