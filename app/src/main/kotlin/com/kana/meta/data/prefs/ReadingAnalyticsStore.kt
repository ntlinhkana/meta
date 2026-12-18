package com.kana.meta.data.prefs

import android.content.Context
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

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
    val last14Days: List<DailyReadingBucket> = emptyList()
)

class ReadingAnalyticsStore(
    private val file: File,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    constructor(appContext: Context, scope: CoroutineScope) :
        this(File(appContext.filesDir, FILE_NAME), scope)

    private class MutableDay(
        var activeSeconds: Long = 0L,
        var pagesTurned: Int = 0,
        var sessionsCount: Int = 0
    )

    private class ParsedAnalytics(
        val days: LinkedHashMap<String, MutableDay>,
        val completedIds: LinkedHashSet<Int>
    )

    private val stateLock = Any()
    private val writeMutex = Mutex()
    private val saveGeneration = AtomicLong(0L)
    private val daysByIso = LinkedHashMap<String, MutableDay>()
    private val completedIds = LinkedHashSet<Int>()

    private val _snapshot = MutableStateFlow(ReadingAnalyticsSnapshot())
    val snapshot: StateFlow<ReadingAnalyticsSnapshot> = _snapshot.asStateFlow()

    init {
        val loaded = loadSync()
        synchronized(stateLock) {
            daysByIso.putAll(loaded.days)
            completedIds.addAll(loaded.completedIds)
            trimCompletedIdsLocked()
            pruneOldDaysLocked()
            _snapshot.value = buildSnapshotLocked()
        }
    }

    fun reloadFromDisk() {
        saveGeneration.incrementAndGet()
        runBlocking {
            writeMutex.withLock {
                val loaded = loadSync()
                synchronized(stateLock) {
                    saveGeneration.incrementAndGet()
                    daysByIso.clear()
                    completedIds.clear()
                    daysByIso.putAll(loaded.days)
                    completedIds.addAll(loaded.completedIds)
                    trimCompletedIdsLocked()
                    pruneOldDaysLocked()
                    _snapshot.value = buildSnapshotLocked()
                }
            }
        }
    }

    fun <T> withWriteLock(block: () -> T): T = runBlocking {
        saveGeneration.incrementAndGet()
        writeMutex.withLock {
            saveGeneration.incrementAndGet()
            block()
        }
    }

    fun recordSessionOpened(incognito: Boolean) {
        if (incognito) return
        val gen = synchronized(stateLock) {
            val today = todayIso()
            val day = daysByIso.getOrPut(today) { MutableDay() }
            day.sessionsCount += 1
            pruneOldDaysLocked()
            _snapshot.value = buildSnapshotLocked()
            saveGeneration.incrementAndGet()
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
        val gen = synchronized(stateLock) {
            if (safeSec > 0L || safePages > 0) {
                val today = todayIso()
                val day = daysByIso.getOrPut(today) { MutableDay() }
                day.activeSeconds += safeSec
                day.pagesTurned += safePages
            }
            if (completedGalleryId > 0) {
                completedIds.add(completedGalleryId)
                trimCompletedIdsLocked()
            }
            pruneOldDaysLocked()
            _snapshot.value = buildSnapshotLocked()
            saveGeneration.incrementAndGet()
        }
        persistAsync(gen)
    }

    fun clearAll() {
        val gen = synchronized(stateLock) {
            daysByIso.clear()
            completedIds.clear()
            _snapshot.value = buildSnapshotLocked()
            saveGeneration.incrementAndGet()
        }
        persistAsync(gen)
    }

    fun exportRawJson(): String = synchronized(stateLock) { encodeJsonLocked() }

    fun importRawJson(rawJson: String, merge: Boolean) {
        if (rawJson.isBlank()) return
        val parsed = try {
            parseAnalyticsJson(rawJson)
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            return
        }
        val gen = synchronized(stateLock) {
            if (!merge) {
                daysByIso.clear()
                completedIds.clear()
            }
            for ((dateIso, incomingDay) in parsed.days) {
                val existing = daysByIso[dateIso]
                if (existing != null && merge) {
                    existing.activeSeconds = maxOf(existing.activeSeconds, incomingDay.activeSeconds)
                    existing.pagesTurned = maxOf(existing.pagesTurned, incomingDay.pagesTurned)
                    existing.sessionsCount = maxOf(existing.sessionsCount, incomingDay.sessionsCount)
                } else {
                    daysByIso[dateIso] = MutableDay(
                        activeSeconds = incomingDay.activeSeconds,
                        pagesTurned = incomingDay.pagesTurned,
                        sessionsCount = incomingDay.sessionsCount
                    )
                }
            }
            for (id in parsed.completedIds) {
                completedIds.add(id)
            }
            trimCompletedIdsLocked()
            pruneOldDaysLocked()
            _snapshot.value = buildSnapshotLocked()
            saveGeneration.incrementAndGet()
        }
        persistAsync(gen)
    }

    private fun trimCompletedIdsLocked() {
        while (completedIds.size > MAX_COMPLETED_IDS) {
            val first = completedIds.firstOrNull() ?: break
            completedIds.remove(first)
        }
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

        val today = LocalDate.now(ZoneId.systemDefault())
        val activeDates = HashSet<LocalDate>(daysByIso.size)
        for ((iso, d) in daysByIso) {
            if (d.activeSeconds >= 10L || d.pagesTurned >= 1) {
                runCatching { LocalDate.parse(iso) }.getOrNull()?.let(activeDates::add)
            }
        }

        var currentStreak = 0
        var cursor = if (today in activeDates) today else today.minusDays(1)
        if (cursor in activeDates) {
            while (cursor in activeDates) {
                currentStreak += 1
                cursor = cursor.minusDays(1)
            }
        }

        var bestStreak = 0
        if (activeDates.isNotEmpty()) {
            val sortedDates = activeDates.sorted()
            var runLen = 1
            bestStreak = 1
            for (i in 1 until sortedDates.size) {
                if (sortedDates[i] == sortedDates[i - 1].plusDays(1)) {
                    runLen += 1
                    if (runLen > bestStreak) bestStreak = runLen
                } else {
                    runLen = 1
                }
            }
        }

        val series = ArrayList<DailyReadingBucket>(14)
        for (offset in 13 downTo 0) {
            val date = today.minusDays(offset.toLong())
            val iso = date.toString()
            val stored = daysByIso[iso]
            series.add(
                DailyReadingBucket(
                    dateIso = iso,
                    shortLabel = date.format(SHORT_DAY_FMT),
                    activeSeconds = stored?.activeSeconds ?: 0L,
                    pagesTurned = stored?.pagesTurned ?: 0,
                    sessionsCount = stored?.sessionsCount ?: 0
                )
            )
        }

        return ReadingAnalyticsSnapshot(
            totalActiveSeconds = totalSec,
            totalPagesTurned = totalPages,
            totalSessions = totalSess,
            currentStreakDays = currentStreak,
            longestStreakDays = bestStreak,
            completedGalleriesCount = completedIds.size,
            last14Days = series
        )
    }

    private fun loadSync(): ParsedAnalytics {
        if (!file.isFile || file.length() <= 2L) {
            return ParsedAnalytics(LinkedHashMap(), LinkedHashSet())
        }
        return try {
            parseAnalyticsJson(file.readText(StandardCharsets.UTF_8))
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            ParsedAnalytics(LinkedHashMap(), LinkedHashSet())
        }
    }

    private fun parseAnalyticsJson(raw: String): ParsedAnalytics {
        val root = JSONObject(raw)
        val parsedDays = LinkedHashMap<String, MutableDay>()
        val daysArr = root.optJSONArray("days")
        if (daysArr != null) {
            for (i in 0 until daysArr.length()) {
                val o = daysArr.optJSONObject(i) ?: continue
                val dateIso = o.optString("date").trim()
                if (dateIso.isEmpty()) continue
                val sec = o.optLong("activeSeconds", 0L).coerceAtLeast(0L)
                val pgs = o.optInt("pagesTurned", 0).coerceAtLeast(0)
                val sess = o.optInt("sessionsCount", 0).coerceAtLeast(0)
                val existing = parsedDays[dateIso]
                if (existing != null) {
                    existing.activeSeconds = maxOf(existing.activeSeconds, sec)
                    existing.pagesTurned = maxOf(existing.pagesTurned, pgs)
                    existing.sessionsCount = maxOf(existing.sessionsCount, sess)
                } else {
                    parsedDays[dateIso] = MutableDay(sec, pgs, sess)
                }
            }
        }
        val parsedCompleted = LinkedHashSet<Int>()
        val compArr = root.optJSONArray("completedIds")
        if (compArr != null) {
            for (i in 0 until compArr.length()) {
                val id = compArr.optInt(i, 0)
                if (id > 0) parsedCompleted.add(id)
            }
        }
        return ParsedAnalytics(parsedDays, parsedCompleted)
    }

    private fun encodeJsonLocked(): String {
        val daysArr = JSONArray()
        for ((iso, d) in daysByIso) {
            daysArr.put(
                JSONObject()
                    .put("date", iso)
                    .put("activeSeconds", d.activeSeconds)
                    .put("pagesTurned", d.pagesTurned)
                    .put("sessionsCount", d.sessionsCount)
            )
        }
        val compArr = JSONArray()
        for (id in completedIds) compArr.put(id)
        return JSONObject()
            .put("version", 1)
            .put("days", daysArr)
            .put("completedIds", compArr)
            .toString()
    }

    private fun persistAsync(gen: Long) {
        scope.launch {
            writeMutex.withLock {
                if (gen < saveGeneration.get()) return@withLock
                val encoded = synchronized(stateLock) {
                    encodeJsonLocked()
                }
                val parent = file.parentFile
                if (parent != null && !parent.exists()) parent.mkdirs()
                val tmp = File(file.parentFile, "${file.name}.tmp")
                try {
                    tmp.writeText(encoded, StandardCharsets.UTF_8)
                    if (!tmp.renameTo(file)) {
                        if (file.exists()) file.delete()
                        if (!tmp.renameTo(file)) {
                            tmp.copyTo(file, overwrite = true)
                            tmp.delete()
                        }
                    }
                } catch (t: Throwable) {
                    runCatching { tmp.delete() }
                    if (t is CancellationException) throw t
                }
            }
        }
    }

    private fun todayIso(): String = LocalDate.now(ZoneId.systemDefault()).toString()

    companion object {
        const val FILE_NAME: String = "meta_reading_stats.json"
        private const val MAX_STORED_DAYS = 730
        private const val MAX_COMPLETED_IDS = 8192
        private val SHORT_DAY_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("d", Locale.US)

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
