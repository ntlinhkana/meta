package com.kana.meta.data.prefs

import android.content.Context
import android.os.SystemClock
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
data class ReadGalleryEntitySnapshot(
    val galleryKey: String,
    val galleryId: Int,
    val isOffline: Boolean,
    val artists: List<String> = emptyList(),
    val parodies: List<String> = emptyList(),
    val characters: List<String> = emptyList(),
    val groups: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val updatedAtMs: Long = 0L
)

@Immutable
data class ReadingAnalyticsSnapshot(
    val totalActiveSeconds: Long = 0L,
    val totalPagesTurned: Int = 0,
    val totalSessions: Int = 0,
    val currentStreakDays: Int = 0,
    val longestStreakDays: Int = 0,
    val completedGalleriesCount: Int = 0,
    val completedGalleryKeys: Set<String> = emptySet(),
    val readGallerySnapshots: List<ReadGalleryEntitySnapshot> = emptyList(),
    val last14Days: List<DailyReadingBucket> = emptyList(),
    val previous14DaysSeconds: Long = 0L,
    val previous14DaysPages: Int = 0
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
        val completedKeys: LinkedHashSet<String>,
        val snapshots: LinkedHashMap<String, ReadGalleryEntitySnapshot>
    )

    private val stateLock = Any()
    private val writeMutex = Mutex()
    private val saveGeneration = AtomicLong(0L)
    private val daysByIso = LinkedHashMap<String, MutableDay>()
    private val completedKeys = LinkedHashSet<String>()
    private val snapshotsByKey = LinkedHashMap<String, ReadGalleryEntitySnapshot>()
    private var lastSessionGalleryKey: String? = null
    private var lastSessionElapsedMs: Long = 0L

    private val _snapshot = MutableStateFlow(ReadingAnalyticsSnapshot())
    val snapshot: StateFlow<ReadingAnalyticsSnapshot> = _snapshot.asStateFlow()

    init {
        val loaded = loadSync()
        synchronized(stateLock) {
            daysByIso.putAll(loaded.days)
            completedKeys.addAll(loaded.completedKeys)
            snapshotsByKey.putAll(loaded.snapshots)
            trimCompletedKeysLocked()
            trimSnapshotsLocked()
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
                    completedKeys.clear()
                    snapshotsByKey.clear()
                    daysByIso.putAll(loaded.days)
                    completedKeys.addAll(loaded.completedKeys)
                    snapshotsByKey.putAll(loaded.snapshots)
                    trimCompletedKeysLocked()
                    trimSnapshotsLocked()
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
        recordSessionOpened(galleryKey = null, incognito = incognito)
    }

    fun recordSessionOpened(galleryKey: String?, incognito: Boolean) {
        if (incognito) return
        val normalizedKey = galleryKey?.trim()?.takeIf { it.isNotEmpty() }
        val nowElapsed = try {
            SystemClock.elapsedRealtime()
        } catch (_: Throwable) {
            System.currentTimeMillis()
        }
        val gen = synchronized(stateLock) {
            if (normalizedKey != null &&
                normalizedKey == lastSessionGalleryKey &&
                nowElapsed >= lastSessionElapsedMs &&
                nowElapsed - lastSessionElapsedMs < SESSION_MERGE_WINDOW_MS
            ) {
                return
            }
            lastSessionGalleryKey = normalizedKey
            lastSessionElapsedMs = nowElapsed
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
        completedGalleryKey: String? = null,
        incognito: Boolean = false
    ) {
        if (incognito) return
        val safeSec = deltaSeconds.coerceIn(0L, 300L)
        val safePages = deltaPagesTurned.coerceIn(0, 500)
        val resolvedCompKey = resolveCompletedKey(completedGalleryId, completedGalleryKey)
        if (safeSec == 0L && safePages == 0 && resolvedCompKey == null) return
        val gen = synchronized(stateLock) {
            if (safeSec > 0L || safePages > 0) {
                val today = todayIso()
                val day = daysByIso.getOrPut(today) { MutableDay() }
                day.activeSeconds += safeSec
                day.pagesTurned += safePages
            }
            if (resolvedCompKey != null) {
                completedKeys.add(resolvedCompKey)
                trimCompletedKeysLocked()
            }
            pruneOldDaysLocked()
            _snapshot.value = buildSnapshotLocked()
            saveGeneration.incrementAndGet()
        }
        persistAsync(gen)
    }

    fun recordGalleryCompleted(
        galleryId: Int = 0,
        localPath: String? = null,
        incognito: Boolean = false
    ) {
        if (incognito) return
        val key = canonicalGalleryKey(galleryId, localPath)
        if (key.isEmpty()) return
        val gen = synchronized(stateLock) {
            if (!completedKeys.add(key)) return
            trimCompletedKeysLocked()
            _snapshot.value = buildSnapshotLocked()
            saveGeneration.incrementAndGet()
        }
        persistAsync(gen)
    }

    fun removeGalleryCompleted(
        galleryId: Int = 0,
        localPath: String? = null
    ) {
        val key = canonicalGalleryKey(galleryId, localPath)
        if (key.isEmpty()) return
        val gen = synchronized(stateLock) {
            if (!completedKeys.remove(key)) return
            _snapshot.value = buildSnapshotLocked()
            saveGeneration.incrementAndGet()
        }
        persistAsync(gen)
    }

    fun recordGallerySnapshot(
        snapshot: ReadGalleryEntitySnapshot,
        incognito: Boolean = false
    ) {
        if (incognito) return
        val key = snapshot.galleryKey.trim()
        if (key.isEmpty()) return
        val hasMetadata = snapshot.artists.isNotEmpty() ||
            snapshot.parodies.isNotEmpty() ||
            snapshot.characters.isNotEmpty() ||
            snapshot.groups.isNotEmpty() ||
            snapshot.tags.isNotEmpty()
        val gen = synchronized(stateLock) {
            val existing = snapshotsByKey[key]
            if (!hasMetadata && existing != null) {
                return
            }
            val cleaned = ReadGalleryEntitySnapshot(
                galleryKey = key,
                galleryId = snapshot.galleryId.coerceAtLeast(0),
                isOffline = snapshot.isOffline,
                artists = sanitizeEntityList(snapshot.artists, MAX_ENTITIES_PER_FIELD),
                parodies = sanitizeEntityList(snapshot.parodies, MAX_ENTITIES_PER_FIELD),
                characters = sanitizeEntityList(snapshot.characters, MAX_ENTITIES_PER_FIELD),
                groups = sanitizeEntityList(snapshot.groups, MAX_ENTITIES_PER_FIELD),
                tags = sanitizeEntityList(snapshot.tags, MAX_TAGS_PER_SNAPSHOT),
                updatedAtMs = if (snapshot.updatedAtMs > 0L) snapshot.updatedAtMs else System.currentTimeMillis()
            )
            if (existing != null &&
                existing.isOffline == cleaned.isOffline &&
                existing.artists == cleaned.artists &&
                existing.parodies == cleaned.parodies &&
                existing.characters == cleaned.characters &&
                existing.groups == cleaned.groups &&
                existing.tags == cleaned.tags
            ) {
                return
            }
            snapshotsByKey.remove(key)
            snapshotsByKey[key] = cleaned
            trimSnapshotsLocked()
            _snapshot.value = buildSnapshotLocked()
            saveGeneration.incrementAndGet()
        }
        persistAsync(gen)
    }

    fun clearAll() {
        val gen = synchronized(stateLock) {
            daysByIso.clear()
            completedKeys.clear()
            snapshotsByKey.clear()
            lastSessionGalleryKey = null
            lastSessionElapsedMs = 0L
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
                completedKeys.clear()
                snapshotsByKey.clear()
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
            for (k in parsed.completedKeys) {
                completedKeys.add(k)
            }
            for ((k, incomingSnap) in parsed.snapshots) {
                val existing = snapshotsByKey[k]
                if (existing == null || incomingSnap.updatedAtMs >= existing.updatedAtMs) {
                    snapshotsByKey.remove(k)
                    snapshotsByKey[k] = incomingSnap
                }
            }
            trimCompletedKeysLocked()
            trimSnapshotsLocked()
            pruneOldDaysLocked()
            _snapshot.value = buildSnapshotLocked()
            saveGeneration.incrementAndGet()
        }
        persistAsync(gen)
    }

    private fun resolveCompletedKey(galleryId: Int, explicitKey: String?): String? {
        val trimmed = explicitKey?.trim()
        if (!trimmed.isNullOrEmpty()) return trimmed
        return if (galleryId > 0) "id:$galleryId" else null
    }

    private fun sanitizeEntityList(raw: List<String>, maxItems: Int): List<String> {
        if (raw.isEmpty()) return emptyList()
        val seen = LinkedHashSet<String>(raw.size.coerceAtMost(maxItems))
        val out = ArrayList<String>(raw.size.coerceAtMost(maxItems))
        for (entry in raw) {
            val clean = entry.trim()
            if (clean.isEmpty()) continue
            val low = clean.lowercase(Locale.ROOT)
            if (seen.add(low)) {
                out.add(clean)
                if (out.size >= maxItems) break
            }
        }
        return out
    }

    private fun trimCompletedKeysLocked() {
        while (completedKeys.size > MAX_COMPLETED_IDS) {
            val first = completedKeys.firstOrNull() ?: break
            completedKeys.remove(first)
        }
    }

    private fun trimSnapshotsLocked() {
        while (snapshotsByKey.size > MAX_READ_SNAPSHOTS) {
            val oldestKey = snapshotsByKey.keys.firstOrNull() ?: break
            snapshotsByKey.remove(oldestKey)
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

        var prev14Sec = 0L
        var prev14Pages = 0
        for (offset in 27 downTo 14) {
            val iso = today.minusDays(offset.toLong()).toString()
            val stored = daysByIso[iso]
            if (stored != null) {
                prev14Sec += stored.activeSeconds
                prev14Pages += stored.pagesTurned
            }
        }

        return ReadingAnalyticsSnapshot(
            totalActiveSeconds = totalSec,
            totalPagesTurned = totalPages,
            totalSessions = totalSess,
            currentStreakDays = currentStreak,
            longestStreakDays = bestStreak,
            completedGalleriesCount = completedKeys.size,
            completedGalleryKeys = LinkedHashSet(completedKeys),
            readGallerySnapshots = ArrayList(snapshotsByKey.values),
            last14Days = series,
            previous14DaysSeconds = prev14Sec,
            previous14DaysPages = prev14Pages
        )
    }

    private fun loadSync(): ParsedAnalytics {
        if (!file.isFile || file.length() <= 2L) {
            return ParsedAnalytics(LinkedHashMap(), LinkedHashSet(), LinkedHashMap())
        }
        return try {
            parseAnalyticsJson(file.readText(StandardCharsets.UTF_8))
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            ParsedAnalytics(LinkedHashMap(), LinkedHashSet(), LinkedHashMap())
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
        val parsedCompletedKeys = LinkedHashSet<String>()
        val compArr = root.optJSONArray("completedIds")
        if (compArr != null) {
            for (i in 0 until compArr.length()) {
                val id = compArr.optInt(i, 0)
                if (id > 0) parsedCompletedKeys.add("id:$id")
            }
        }
        val compKeysArr = root.optJSONArray("completedKeys")
        if (compKeysArr != null) {
            for (i in 0 until compKeysArr.length()) {
                val k = compKeysArr.optString(i).trim()
                if (k.isNotEmpty()) parsedCompletedKeys.add(k)
            }
        }
        val parsedSnapshots = LinkedHashMap<String, ReadGalleryEntitySnapshot>()
        val snapsArr = root.optJSONArray("readSnapshots")
        if (snapsArr != null) {
            for (i in 0 until snapsArr.length()) {
                val o = snapsArr.optJSONObject(i) ?: continue
                val key = o.optString("key").trim()
                if (key.isEmpty()) continue
                val gid = o.optInt("id", 0).coerceAtLeast(0)
                val offline = o.optBoolean("offline", false)
                val updatedAt = o.optLong("updatedAt", 0L).coerceAtLeast(0L)
                val snap = ReadGalleryEntitySnapshot(
                    galleryKey = key,
                    galleryId = gid,
                    isOffline = offline,
                    artists = readJsonStringArray(o.optJSONArray("artists")),
                    parodies = readJsonStringArray(o.optJSONArray("parodies")),
                    characters = readJsonStringArray(o.optJSONArray("characters")),
                    groups = readJsonStringArray(o.optJSONArray("groups")),
                    tags = readJsonStringArray(o.optJSONArray("tags")),
                    updatedAtMs = updatedAt
                )
                parsedSnapshots[key] = snap
            }
        }
        return ParsedAnalytics(parsedDays, parsedCompletedKeys, parsedSnapshots)
    }

    private fun readJsonStringArray(arr: JSONArray?): List<String> {
        if (arr == null || arr.length() == 0) return emptyList()
        val out = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) {
            val s = arr.optString(i).trim()
            if (s.isNotEmpty()) out.add(s)
        }
        return out
    }

    private fun writeJsonStringArray(list: List<String>): JSONArray {
        val arr = JSONArray()
        for (s in list) arr.put(s)
        return arr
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
        val compIdsArr = JSONArray()
        val compKeysArr = JSONArray()
        for (k in completedKeys) {
            compKeysArr.put(k)
            if (k.startsWith("id:")) {
                val id = k.substring(3).toIntOrNull()
                if (id != null && id > 0) compIdsArr.put(id)
            }
        }
        val snapsArr = JSONArray()
        for (s in snapshotsByKey.values) {
            snapsArr.put(
                JSONObject()
                    .put("key", s.galleryKey)
                    .put("id", s.galleryId)
                    .put("offline", s.isOffline)
                    .put("updatedAt", s.updatedAtMs)
                    .put("artists", writeJsonStringArray(s.artists))
                    .put("parodies", writeJsonStringArray(s.parodies))
                    .put("characters", writeJsonStringArray(s.characters))
                    .put("groups", writeJsonStringArray(s.groups))
                    .put("tags", writeJsonStringArray(s.tags))
            )
        }
        return JSONObject()
            .put("version", SCHEMA_VERSION)
            .put("days", daysArr)
            .put("completedIds", compIdsArr)
            .put("completedKeys", compKeysArr)
            .put("readSnapshots", snapsArr)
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
        private const val SCHEMA_VERSION = 2
        private const val MAX_STORED_DAYS = 730
        private const val MAX_COMPLETED_IDS = 8192
        const val MAX_READ_SNAPSHOTS: Int = 2000
        private const val MAX_ENTITIES_PER_FIELD = 24
        private const val MAX_TAGS_PER_SNAPSHOT = 48
        private const val SESSION_MERGE_WINDOW_MS = 60_000L
        private val SHORT_DAY_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("d", Locale.US)

        fun canonicalGalleryKey(galleryId: Int, localPath: String?): String {
            if (galleryId > 0) return "id:$galleryId"
            val trimmed = localPath?.trim().orEmpty()
            return if (trimmed.isNotEmpty()) "path:$trimmed" else ""
        }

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

        fun formatDurationDetailed(totalSeconds: Long): String {
            if (totalSeconds <= 0L) return "0s"
            val hours = totalSeconds / 3600L
            val mins = (totalSeconds % 3600L) / 60L
            val secs = totalSeconds % 60L
            return when {
                hours > 0L && mins > 0L -> "${hours}h ${mins}m"
                hours > 0L -> "${hours}h"
                mins > 0L && secs > 0L -> "${mins}m ${secs}s"
                mins > 0L -> "${mins}m"
                else -> "${secs}s"
            }
        }

        fun formatAxisTime(totalSeconds: Long): String {
            if (totalSeconds <= 0L) return "0m"
            if (totalSeconds >= 3600L) {
                val hours = totalSeconds / 3600.0
                return if (hours >= 10.0) {
                    "${hours.toInt()}h"
                } else {
                    String.format(Locale.US, "%.1fh", hours)
                }
            }
            if (totalSeconds >= 60L) {
                val mins = ((totalSeconds + 30L) / 60L).coerceAtLeast(1L)
                return "${mins}m"
            }
            return "${totalSeconds}s"
        }

        fun formatAxisPages(pages: Int): String {
            if (pages <= 0) return "0p"
            if (pages >= 1000) {
                val k = pages / 1000.0
                return if (k >= 10.0) {
                    "${k.toInt()}k"
                } else {
                    String.format(Locale.US, "%.1fk", k)
                }
            }
            return "${pages}p"
        }
    }
}
