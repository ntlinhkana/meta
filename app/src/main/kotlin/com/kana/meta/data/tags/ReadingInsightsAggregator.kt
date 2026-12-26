package com.kana.meta.data.tags

import androidx.compose.runtime.Immutable
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagType
import com.kana.meta.data.prefs.DailyReadingBucket
import com.kana.meta.data.prefs.ReadGalleryEntitySnapshot
import com.kana.meta.data.prefs.ReadingAnalyticsStore
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong

enum class TopBreakdownScope(val label: String) {
    ALL("All"),
    ONLINE("Online"),
    OFFLINE("Offline")
}

@Immutable
data class CompletedBreakdown(
    val totalUnique: Int = 0,
    val onlineCount: Int = 0,
    val offlineCount: Int = 0
)

@Immutable
data class ActivityDerivedMetrics(
    val totalSeconds: Long = 0L,
    val totalPages: Int = 0,
    val totalSessions: Int = 0,
    val activeDaysCount: Int = 0,
    val avgSecondsPerActiveDay: Long = 0L,
    val avgPagesPerActiveDay: Double = 0.0,
    val avgSecondsPerSession: Long = 0L,
    val readingPacePagesPerMinute: Double = 0.0,
    val peakTimeBucket: DailyReadingBucket? = null,
    val peakPagesBucket: DailyReadingBucket? = null,
    val deltaVsPriorTimePct: Int? = null,
    val deltaVsPriorPagesPct: Int? = null
)

@Immutable
data class GalleryEntityRecord(
    val canonicalKey: String,
    val artists: List<String>,
    val parodies: List<String>,
    val characters: List<String>,
    val groups: List<String>,
    val tags: List<String>
) {
    fun valuesForField(fieldIdx: Int): List<String> = when (fieldIdx) {
        CompactGalleryCorpus.FIELD_ARTIST -> artists
        CompactGalleryCorpus.FIELD_PARODY -> parodies
        CompactGalleryCorpus.FIELD_CHARACTER -> characters
        CompactGalleryCorpus.FIELD_GROUP -> groups
        CompactGalleryCorpus.FIELD_TAG -> tags
        else -> emptyList()
    }
}

@Immutable
data class ScopedBreakdownResult(
    val histogramsByScopeAndField: Map<TopBreakdownScope, Map<Int, List<EntityHistogramEntry>>> = emptyMap(),
    val galleryCountByScope: Map<TopBreakdownScope, Int> = emptyMap()
)

object ReadingInsightsAggregator {
    private val BreakdownFieldIds = intArrayOf(
        CompactGalleryCorpus.FIELD_ARTIST,
        CompactGalleryCorpus.FIELD_PARODY,
        CompactGalleryCorpus.FIELD_CHARACTER,
        CompactGalleryCorpus.FIELD_GROUP,
        CompactGalleryCorpus.FIELD_TAG
    )

    fun computeCompletedBreakdown(
        statusAndResumeCompletedIds: Set<Int>,
        archiveResumePagesByPath: Map<String, Int>,
        analyticsCompletedKeys: Set<String>,
        offlineItems: List<LocalGalleryItem>
    ): CompletedBreakdown {
        val offlineIdSet = HashSet<Int>(offlineItems.size + 4)
        val offlinePathSet = HashSet<String>(offlineItems.size + 4)
        val completedKeys = LinkedHashSet<String>()

        for (item in offlineItems) {
            if (item.id > 0) offlineIdSet.add(item.id)
            val normPath = item.folderPath.trim()
            if (normPath.isNotEmpty()) {
                offlinePathSet.add(normPath)
                val archiveResume = archiveResumePagesByPath[normPath] ?: 0
                val totalPages = item.sortPageCount.coerceAtLeast(item.pageFiles.size)
                if (totalPages > 0 && archiveResume >= totalPages) {
                    val key = ReadingAnalyticsStore.canonicalGalleryKey(item.id, normPath)
                    if (key.isNotEmpty()) completedKeys.add(key)
                }
            }
        }

        for (gid in statusAndResumeCompletedIds) {
            if (gid > 0) completedKeys.add("id:$gid")
        }
        for (rawKey in analyticsCompletedKeys) {
            val k = rawKey.trim()
            if (k.isNotEmpty()) completedKeys.add(k)
        }

        var offlineCount = 0
        var onlineCount = 0
        for (key in completedKeys) {
            val isOffline = when {
                key.startsWith("id:") -> {
                    val gid = key.substring(3).toIntOrNull() ?: 0
                    gid > 0 && gid in offlineIdSet
                }
                key.startsWith("path:") -> true
                else -> key in offlinePathSet
            }
            if (isOffline) offlineCount += 1 else onlineCount += 1
        }

        return CompletedBreakdown(
            totalUnique = offlineCount + onlineCount,
            onlineCount = onlineCount,
            offlineCount = offlineCount
        )
    }

    fun computeActivityDerivedMetrics(
        buckets: List<DailyReadingBucket>,
        previous14DaysSeconds: Long,
        previous14DaysPages: Int
    ): ActivityDerivedMetrics {
        if (buckets.isEmpty()) return ActivityDerivedMetrics()
        var totalSec = 0L
        var totalPages = 0
        var totalSessions = 0
        var activeDays = 0
        var peakTime: DailyReadingBucket? = null
        var peakPages: DailyReadingBucket? = null

        for (b in buckets) {
            val sec = b.activeSeconds.coerceAtLeast(0L)
            val pgs = b.pagesTurned.coerceAtLeast(0)
            val sess = b.sessionsCount.coerceAtLeast(0)
            totalSec += sec
            totalPages += pgs
            totalSessions += sess
            if (sec > 0L || pgs > 0) {
                activeDays += 1
            }
            if (sec > 0L && (peakTime == null || sec >= peakTime.activeSeconds)) {
                peakTime = b
            }
            if (pgs > 0 && (peakPages == null || pgs >= peakPages.pagesTurned)) {
                peakPages = b
            }
        }

        val avgSecPerDay = if (activeDays > 0) (totalSec.toDouble() / activeDays).roundToLong() else 0L
        val avgPagesPerDay = if (activeDays > 0) totalPages.toDouble() / activeDays else 0.0
        val avgSecPerSession = if (totalSessions > 0 && totalSec > 0L) {
            (totalSec.toDouble() / totalSessions).roundToLong()
        } else {
            0L
        }
        val pacePpm = if (totalSec > 0L && totalPages > 0) {
            (totalPages.toDouble() * 60.0) / totalSec.toDouble()
        } else {
            0.0
        }
        val deltaTimePct = if (previous14DaysSeconds > 0L) {
            (((totalSec - previous14DaysSeconds).toDouble() / previous14DaysSeconds.toDouble()) * 100.0).roundToInt()
        } else {
            null
        }
        val deltaPagesPct = if (previous14DaysPages > 0) {
            (((totalPages - previous14DaysPages).toDouble() / previous14DaysPages.toDouble()) * 100.0).roundToInt()
        } else {
            null
        }

        return ActivityDerivedMetrics(
            totalSeconds = totalSec,
            totalPages = totalPages,
            totalSessions = totalSessions,
            activeDaysCount = activeDays,
            avgSecondsPerActiveDay = avgSecPerDay,
            avgPagesPerActiveDay = avgPagesPerDay,
            avgSecondsPerSession = avgSecPerSession,
            readingPacePagesPerMinute = pacePpm,
            peakTimeBucket = peakTime,
            peakPagesBucket = peakPages,
            deltaVsPriorTimePct = deltaTimePct,
            deltaVsPriorPagesPct = deltaPagesPct
        )
    }

    fun formatPercentDelta(deltaPct: Int): String {
        return when {
            deltaPct > 0 -> "+$deltaPct%"
            deltaPct < 0 -> "\u2212${-deltaPct}%"
            else -> "0%"
        }
    }

    fun computePercentVsAverage(value: Double, average: Double): Int? {
        if (average <= 0.0001 || value < 0.0) return null
        return (((value - average) / average) * 100.0).roundToInt()
    }

    fun formatOneDecimal(value: Double): String {
        if (!value.isFinite() || value <= 0.0) return "—"
        return String.format(Locale.US, "%.1f", value)
    }

    fun recordFromLocalItem(item: LocalGalleryItem): GalleryEntityRecord {
        val key = ReadingAnalyticsStore.canonicalGalleryKey(item.id, item.folderPath)
        val artistTags = item.tags.forType(TagType.ARTIST).map { it.name }
        val fallbackArtist = item.sortArtist.trim()
        val artists = if (fallbackArtist.isNotEmpty()) artistTags + fallbackArtist else artistTags
        val groupTags = item.tags.forType(TagType.GROUP).map { it.name }
        val fallbackGroup = item.sortGroup.trim()
        val groups = if (fallbackGroup.isNotEmpty()) groupTags + fallbackGroup else groupTags
        return GalleryEntityRecord(
            canonicalKey = key,
            artists = artists,
            parodies = item.tags.forType(TagType.PARODY).map { it.name },
            characters = item.tags.forType(TagType.CHARACTER).map { it.name },
            groups = groups,
            tags = item.tags.forType(TagType.TAG).map { it.name }
        )
    }

    fun recordFromTagList(galleryId: Int, tags: TagList): GalleryEntityRecord {
        return GalleryEntityRecord(
            canonicalKey = "id:$galleryId",
            artists = tags.forType(TagType.ARTIST).map { it.name },
            parodies = tags.forType(TagType.PARODY).map { it.name },
            characters = tags.forType(TagType.CHARACTER).map { it.name },
            groups = tags.forType(TagType.GROUP).map { it.name },
            tags = tags.forType(TagType.TAG).map { it.name }
        )
    }

    fun recordFromSnapshot(snap: ReadGalleryEntitySnapshot): GalleryEntityRecord {
        return GalleryEntityRecord(
            canonicalKey = snap.galleryKey,
            artists = snap.artists,
            parodies = snap.parodies,
            characters = snap.characters,
            groups = snap.groups,
            tags = snap.tags
        )
    }

    private fun mergeRecords(base: GalleryEntityRecord, extra: GalleryEntityRecord): GalleryEntityRecord {
        return GalleryEntityRecord(
            canonicalKey = base.canonicalKey,
            artists = if (base.artists.isNotEmpty()) base.artists else extra.artists,
            parodies = if (base.parodies.isNotEmpty()) base.parodies else extra.parodies,
            characters = if (base.characters.isNotEmpty()) base.characters else extra.characters,
            groups = if (base.groups.isNotEmpty()) base.groups else extra.groups,
            tags = if (base.tags.isNotEmpty()) base.tags else extra.tags
        )
    }

    fun computeScopedBreakdowns(
        offlineItems: List<LocalGalleryItem>,
        onlineDbTagsById: Map<Int, TagList>,
        analyticsSnapshots: List<ReadGalleryEntitySnapshot>,
        nativeOfflineHistograms: Map<Int, List<EntityHistogramEntry>>? = null,
        topK: Int = 25
    ): ScopedBreakdownResult {
        val offlineMap = LinkedHashMap<String, GalleryEntityRecord>(offlineItems.size + 4)
        for (item in offlineItems) {
            val rec = recordFromLocalItem(item)
            if (rec.canonicalKey.isEmpty()) continue
            val prev = offlineMap[rec.canonicalKey]
            offlineMap[rec.canonicalKey] = if (prev == null) rec else mergeRecords(prev, rec)
        }

        val onlineMap = LinkedHashMap<String, GalleryEntityRecord>(onlineDbTagsById.size + analyticsSnapshots.size + 4)
        for ((gid, tagList) in onlineDbTagsById) {
            if (gid <= 0) continue
            val rec = recordFromTagList(gid, tagList)
            onlineMap[rec.canonicalKey] = rec
        }
        for (snap in analyticsSnapshots) {
            if (snap.galleryKey.isEmpty()) continue
            val rec = recordFromSnapshot(snap)
            if (!snap.isOffline) {
                val prev = onlineMap[rec.canonicalKey]
                onlineMap[rec.canonicalKey] = if (prev == null) rec else mergeRecords(prev, rec)
            } else {
                val prev = offlineMap[rec.canonicalKey]
                if (prev != null) {
                    offlineMap[rec.canonicalKey] = mergeRecords(prev, rec)
                }
            }
        }

        val allMap = LinkedHashMap<String, GalleryEntityRecord>(offlineMap.size + onlineMap.size + 4)
        for ((k, rec) in offlineMap) {
            allMap[k] = rec
        }
        for ((k, rec) in onlineMap) {
            val prev = allMap[k]
            allMap[k] = if (prev == null) rec else mergeRecords(prev, rec)
        }

        fun computeForMap(
            map: Map<String, GalleryEntityRecord>,
            overrideNative: Map<Int, List<EntityHistogramEntry>>?
        ): Map<Int, List<EntityHistogramEntry>> {
            val out = LinkedHashMap<Int, List<EntityHistogramEntry>>(BreakdownFieldIds.size)
            for (fieldIdx in BreakdownFieldIds) {
                val precomputed = overrideNative?.get(fieldIdx)
                if (precomputed != null) {
                    out[fieldIdx] = precomputed
                } else {
                    val lists = ArrayList<List<String>>(map.size)
                    for (rec in map.values) {
                        val vals = rec.valuesForField(fieldIdx)
                        if (vals.isNotEmpty()) lists.add(vals)
                    }
                    out[fieldIdx] = OfflineSimilarityEngine.computeEntityHistogramFromFieldLists(
                        fieldIdx = fieldIdx,
                        galleryFieldValues = lists,
                        topK = topK,
                        mergeNameSwaps = true
                    )
                }
            }
            return out
        }

        val byScope = LinkedHashMap<TopBreakdownScope, Map<Int, List<EntityHistogramEntry>>>(3)
        byScope[TopBreakdownScope.OFFLINE] = computeForMap(offlineMap, nativeOfflineHistograms)
        byScope[TopBreakdownScope.ONLINE] = computeForMap(onlineMap, null)
        byScope[TopBreakdownScope.ALL] = computeForMap(allMap, null)

        val counts = mapOf(
            TopBreakdownScope.ALL to allMap.size,
            TopBreakdownScope.ONLINE to onlineMap.size,
            TopBreakdownScope.OFFLINE to offlineMap.size
        )
        return ScopedBreakdownResult(
            histogramsByScopeAndField = byScope,
            galleryCountByScope = counts
        )
    }
}
