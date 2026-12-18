package com.kana.meta.data.prefs

import androidx.compose.runtime.Immutable
import com.kana.meta.core.util.CivilDate
import com.kana.meta.core.util.MetaJson
import com.kana.meta.core.util.MetaLog
import com.kana.meta.core.util.optArray
import com.kana.meta.core.util.optInt
import com.kana.meta.core.util.optLong
import com.kana.meta.core.util.optObject
import com.kana.meta.core.util.optString
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.PlatformPaths
import com.kana.meta.platform.withLock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okio.FileSystem
import okio.Path

@Immutable
data class DailyReadingBucket(
    val dateIso: String,
    val shortLabel: String,
    val activeSeconds: Long,
    val pagesTurned: Int,
    val sessionsCount: Int
)

@Immutable
data class ReadingAnalyticsSnapshot(
    val totalActiveSeconds: Long = 0L,
    val totalPagesTurned: Int = 0,
    val totalSessions: Int = 0,
    val currentStreakDays: Int = 0,
    val longestStreakDays: Int = 0,
    val completedGalleriesCount: Int = 0,
    val last14Days: List<DailyReadingBucket> = emptyList(),
    val last30Days: List<DailyReadingBucket> = emptyList()
)

class ReadingAnalyticsStore(
    private val file: Path = PlatformPaths.appSupportDir / FILE_NAME,
    private val fs: FileSystem = PlatformFs.fileSystem,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val dateProvider: () -> CivilDate = { CivilDate.today() }
) {
    private class MutableDay(
        var activeSeconds: Long = 0L,
        var pagesTurned: Int = 0,
        var sessionsCount: Int = 0
    )

    private val lock = PlatformLock()
    private val writeMutex = Mutex()
    private val genLock = PlatformLock()
    private var saveGeneration: Long = 0L
    private val daysByIso = LinkedHashMap<String, MutableDay>()
    private val completedIds = LinkedHashSet<Int>()

    private val _snapshot = MutableStateFlow(ReadingAnalyticsSnapshot())
    val snapshot: StateFlow<ReadingAnalyticsSnapshot> = _snapshot.asStateFlow()

    init {
        loadSync()
        _snapshot.value = lock.withLock { buildSnapshotLocked() }
    }

    fun reloadFromDisk() {
        val gen = lock.withLock {
            daysByIso.clear()
            completedIds.clear()
            loadSyncInternal()
            _snapshot.value = buildSnapshotLocked()
            genLock.withLock {
                saveGeneration += 1L
                saveGeneration
            }
        }
        if (gen < 0L) return
    }

    fun recordSessionOpened(incognito: Boolean) {
        if (incognito) return
        val gen = lock.withLock {
            val today = dateProvider().toIsoString()
            val day = daysByIso.getOrPut(today) { MutableDay() }
            day.sessionsCount += 1
            pruneOldDaysLocked()
            _snapshot.value = buildSnapshotLocked()
            genLock.withLock {
                saveGeneration += 1L
                saveGeneration
            }
        }
        persistAsync(gen)
    }

    fun recordActiveDelta(
        deltaSeconds: Long,
        deltaPagesTurned: Int,
        completedGalleryId: Int = 0,
        incognito: Boolean = false
    ) {
        if (incognito) return
        val safeSec = deltaSeconds.coerceIn(0L, 600L)
        val safePages = deltaPagesTurned.coerceIn(0, 500)
        if (safeSec == 0L && safePages == 0 && completedGalleryId <= 0) return
        val gen = lock.withLock {
            if (safeSec > 0L || safePages > 0) {
                val today = dateProvider().toIsoString()
                val day = daysByIso.getOrPut(today) { MutableDay() }
                day.activeSeconds += safeSec
                day.pagesTurned += safePages
            }
            if (completedGalleryId > 0) {
                completedIds.add(completedGalleryId)
                while (completedIds.size > MAX_COMPLETED_IDS) {
                    val first = completedIds.firstOrNull() ?: break
                    completedIds.remove(first)
                }
            }
            pruneOldDaysLocked()
            _snapshot.value = buildSnapshotLocked()
            genLock.withLock {
                saveGeneration += 1L
                saveGeneration
            }
        }
        persistAsync(gen)
    }

    fun clearAll() {
        val gen = lock.withLock {
            daysByIso.clear()
            completedIds.clear()
            _snapshot.value = buildSnapshotLocked()
            genLock.withLock {
                saveGeneration += 1L
                saveGeneration
            }
        }
        persistAsync(gen)
    }

    fun exportRawJson(): String = lock.withLock { encodeJsonLocked() }

    fun importRawJson(rawJson: String, merge: Boolean) {
        if (rawJson.isBlank()) return
        val gen = lock.withLock {
            if (!merge) {
                daysByIso.clear()
                completedIds.clear()
            }
            runCatching { applyDecodedJsonLocked(rawJson, merge = merge) }
            pruneOldDaysLocked()
            _snapshot.value = buildSnapshotLocked()
            genLock.withLock {
                saveGeneration += 1L
                saveGeneration
            }
        }
        persistAsync(gen)
    }

    private fun pruneOldDaysLocked() {
        while (daysByIso.size > MAX_STORED_DAYS) {
            val oldest = daysByIso.keys.minOrNull() ?: break
            daysByIso.remove(oldest)
        }
    }

    private fun buildSnapshotLocked(): ReadingAnalyticsSnapshot {
        var totalSec = 0L
        var totalPages = 0
        var totalSess = 0
        for (d in daysByIso.values) {
            totalSec += d.activeSeconds
            totalPages += d.pagesTurned
            totalSess += d.sessionsCount
        }

        val today = dateProvider()
        val activeDates = HashSet<CivilDate>(daysByIso.size * 2)
        for ((iso, d) in daysByIso) {
            if (d.activeSeconds >= 10L || d.pagesTurned >= 1) {
                CivilDate.fromIsoOrNull(iso)?.let(activeDates::add)
            }
        }

        var currentStreak = 0
        var cursor = if (today in activeDates) today else today.minusDays(1L)
        if (cursor in activeDates) {
            while (cursor in activeDates) {
                currentStreak += 1
                cursor = cursor.minusDays(1L)
            }
        }

        var bestStreak = 0
        if (activeDates.isNotEmpty()) {
            val sortedDates = activeDates.sorted()
            var runLen = 1
            bestStreak = 1
            for (i in 1 until sortedDates.size) {
                if (sortedDates[i].epochDay == sortedDates[i - 1].epochDay + 1L) {
                    runLen += 1
                    if (runLen > bestStreak) bestStreak = runLen
                } else {
                    runLen = 1
                }
            }
        }

        val series30 = ArrayList<DailyReadingBucket>(30)
        for (offset in 29 downTo 0) {
            val date = today.minusDays(offset.toLong())
            val iso = date.toIsoString()
            val stored = daysByIso[iso]
            series30.add(
                DailyReadingBucket(
                    dateIso = iso,
                    shortLabel = date.day.toString(),
                    activeSeconds = stored?.activeSeconds ?: 0L,
                    pagesTurned = stored?.pagesTurned ?: 0,
                    sessionsCount = stored?.sessionsCount ?: 0
                )
            )
        }
        val series14 = series30.subList(16, 30).toList()

        return ReadingAnalyticsSnapshot(
            totalActiveSeconds = totalSec,
            totalPagesTurned = totalPages,
            totalSessions = totalSess,
            currentStreakDays = currentStreak,
            longestStreakDays = bestStreak,
            completedGalleriesCount = completedIds.size,
            last14Days = series14,
            last30Days = series30
        )
    }

    private fun loadSync() {
        lock.withLock {
            loadSyncInternal()
        }
    }

    private fun loadSyncInternal() {
        val meta = runCatching { fs.metadataOrNull(file) }.getOrNull() ?: return
        if (!meta.isRegularFile || (meta.size ?: 0L) <= 2L) return
        runCatching {
            val raw = fs.read(file) { readUtf8() }
            applyDecodedJsonLocked(raw, merge = false)
        }
    }

    private fun applyDecodedJsonLocked(raw: String, merge: Boolean) {
        val root = MetaJson.parseObjectOrNull(raw) ?: return
        val daysArr = root.optArray("days")
        if (daysArr != null) {
            for (i in daysArr.indices) {
                val o = daysArr.optObject(i) ?: continue
                val dateIso = o.optString("date").trim()
                if (dateIso.isEmpty()) continue
                val sec = o.optLong("activeSeconds", 0L).coerceAtLeast(0L)
                val pgs = o.optInt("pagesTurned", 0).coerceAtLeast(0)
                val sess = o.optInt("sessionsCount", 0).coerceAtLeast(0)
                val existing = daysByIso[dateIso]
                if (existing != null && merge) {
                    existing.activeSeconds = maxOf(existing.activeSeconds, sec)
                    existing.pagesTurned = maxOf(existing.pagesTurned, pgs)
                    existing.sessionsCount = maxOf(existing.sessionsCount, sess)
                } else {
                    daysByIso[dateIso] = MutableDay(sec, pgs, sess)
                }
            }
        }
        val compArr = root.optArray("completedIds")
        if (compArr != null) {
            for (i in compArr.indices) {
                val id = compArr.optInt(i, 0)
                if (id > 0) completedIds.add(id)
            }
        }
    }

    private fun encodeJsonLocked(): String {
        return buildJsonObject {
            put("version", 1)
            put(
                "days",
                buildJsonArray {
                    for ((iso, d) in daysByIso) {
                        add(
                            buildJsonObject {
                                put("date", iso)
                                put("activeSeconds", d.activeSeconds)
                                put("pagesTurned", d.pagesTurned)
                                put("sessionsCount", d.sessionsCount)
                            }
                        )
                    }
                }
            )
            put(
                "completedIds",
                buildJsonArray {
                    for (id in completedIds) add(JsonPrimitive(id))
                }
            )
        }.toString()
    }

    private fun persistAsync(gen: Long) {
        scope.launch {
            writeMutex.withLock {
                val latestGen = genLock.withLock { saveGeneration }
                if (gen < latestGen) return@withLock
                val encoded = lock.withLock { encodeJsonLocked() }
                try {
                    PlatformFs.atomicWriteBytes(file, encoded.encodeToByteArray())
                } catch (t: Throwable) {
                    MetaLog.w("Failed writing reading analytics store", t)
                }
            }
        }
    }

    companion object {
        const val FILE_NAME: String = "meta_reading_analytics.json"
        private const val MAX_STORED_DAYS = 730
        private const val MAX_COMPLETED_IDS = 8192

        fun formatDurationShort(totalSeconds: Long): String {
            if (totalSeconds <= 0L) return "0m"
            val hours = totalSeconds / 3600L
            val mins = (totalSeconds % 3600L) / 60L
            return when {
                hours > 0L -> "${hours}h ${mins}m"
                mins > 0L -> "${mins}m"
                else -> "${totalSeconds}s"
            }
        }
    }
}
