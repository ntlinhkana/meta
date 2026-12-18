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
import java.util.concurrent.atomic.AtomicLong

@Immutable
data class PageBookmarkEntry(
    val pageOneBased: Int,
    val label: String = "",
    val createdAtMs: Long = 0L
)

@Immutable
data class GalleryAnnotation(
    val key: String,
    val galleryId: Int = 0,
    val note: String = "",
    val bookmarks: List<PageBookmarkEntry> = emptyList(),
    val updatedAtMs: Long = 0L
) {
    val isEmpty: Boolean
        get() = note.isBlank() && bookmarks.isEmpty()
}

class GalleryNotesAndBookmarksStore(
    private val file: File,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    constructor(appContext: Context, scope: CoroutineScope) :
        this(File(appContext.filesDir, FILE_NAME), scope)

    private val stateLock = Any()
    private val writeMutex = Mutex()
    private val saveGeneration = AtomicLong(0L)
    private val _annotationsByKey = MutableStateFlow<Map<String, GalleryAnnotation>>(loadSync())
    val annotationsByKey: StateFlow<Map<String, GalleryAnnotation>> = _annotationsByKey.asStateFlow()

    fun getForGallery(galleryId: Int, localPath: String? = null): GalleryAnnotation? {
        val key = canonicalKey(galleryId, localPath) ?: return null
        return _annotationsByKey.value[key]
    }

    fun reloadFromDisk() {
        saveGeneration.incrementAndGet()
        runBlocking {
            writeMutex.withLock {
                val loaded = loadSync()
                synchronized(stateLock) {
                    saveGeneration.incrementAndGet()
                    _annotationsByKey.value = loaded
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

    fun updateNote(galleryId: Int, localPath: String? = null, noteText: String) {
        val key = canonicalKey(galleryId, localPath) ?: return
        val cleaned = noteText.trim()
        val now = System.currentTimeMillis()
        val gen = synchronized(stateLock) {
            val cur = LinkedHashMap(_annotationsByKey.value)
            val existing = cur[key]
            val updated = GalleryAnnotation(
                key = key,
                galleryId = galleryId.coerceAtLeast(0),
                note = cleaned,
                bookmarks = existing?.bookmarks.orEmpty(),
                updatedAtMs = now
            )
            if (updated.isEmpty) {
                cur.remove(key)
            } else {
                cur[key] = updated
            }
            _annotationsByKey.value = cur
            saveGeneration.incrementAndGet()
        }
        persistAsync(gen)
    }

    fun upsertBookmark(
        galleryId: Int,
        localPath: String? = null,
        pageOneBased: Int,
        label: String
    ) {
        if (pageOneBased <= 0) return
        val key = canonicalKey(galleryId, localPath) ?: return
        val cleanLabel = label.trim()
        val now = System.currentTimeMillis()
        val gen = synchronized(stateLock) {
            val cur = LinkedHashMap(_annotationsByKey.value)
            val existing = cur[key]
            val nextList = ArrayList<PageBookmarkEntry>((existing?.bookmarks?.size ?: 0) + 1)
            if (existing != null) {
                for (bm in existing.bookmarks) {
                    if (bm.pageOneBased != pageOneBased) {
                        nextList.add(bm)
                    }
                }
            }
            nextList.add(
                PageBookmarkEntry(
                    pageOneBased = pageOneBased,
                    label = cleanLabel,
                    createdAtMs = now
                )
            )
            nextList.sortBy { it.pageOneBased }
            cur[key] = GalleryAnnotation(
                key = key,
                galleryId = galleryId.coerceAtLeast(0),
                note = existing?.note.orEmpty(),
                bookmarks = nextList,
                updatedAtMs = now
            )
            _annotationsByKey.value = cur
            saveGeneration.incrementAndGet()
        }
        persistAsync(gen)
    }

    fun removeBookmark(galleryId: Int, localPath: String? = null, pageOneBased: Int) {
        val key = canonicalKey(galleryId, localPath) ?: return
        val now = System.currentTimeMillis()
        val gen = synchronized(stateLock) {
            val cur = LinkedHashMap(_annotationsByKey.value)
            val existing = cur[key] ?: return
            val nextList = existing.bookmarks.filterNot { it.pageOneBased == pageOneBased }
            val updated = existing.copy(bookmarks = nextList, updatedAtMs = now)
            if (updated.isEmpty) {
                cur.remove(key)
            } else {
                cur[key] = updated
            }
            _annotationsByKey.value = cur
            saveGeneration.incrementAndGet()
        }
        persistAsync(gen)
    }

    fun exportRawJson(): String {
        return encodeMapToJson(_annotationsByKey.value)
    }

    fun importRawJson(rawJson: String, merge: Boolean) {
        val parsed = decodeMapFromJson(rawJson)
        val gen = synchronized(stateLock) {
            val next = if (merge) {
                val combined = LinkedHashMap(_annotationsByKey.value)
                for ((k, incoming) in parsed) {
                    val prev = combined[k]
                    if (prev == null) {
                        combined[k] = incoming
                    } else {
                        val mergedBookmarks = LinkedHashMap<Int, PageBookmarkEntry>()
                        for (b in prev.bookmarks) mergedBookmarks[b.pageOneBased] = b
                        for (b in incoming.bookmarks) {
                            val oldB = mergedBookmarks[b.pageOneBased]
                            if (oldB == null || incoming.updatedAtMs >= prev.updatedAtMs || oldB.label.isBlank()) {
                                mergedBookmarks[b.pageOneBased] = b
                            }
                        }
                        val sortedBm = mergedBookmarks.values.sortedBy { it.pageOneBased }
                        val bestNote = when {
                            incoming.note.isNotBlank() && (prev.note.isBlank() || incoming.updatedAtMs >= prev.updatedAtMs) -> incoming.note
                            else -> prev.note
                        }
                        combined[k] = GalleryAnnotation(
                            key = k,
                            galleryId = if (incoming.galleryId > 0) incoming.galleryId else prev.galleryId,
                            note = bestNote,
                            bookmarks = sortedBm,
                            updatedAtMs = maxOf(prev.updatedAtMs, incoming.updatedAtMs)
                        )
                    }
                }
                combined
            } else {
                LinkedHashMap(parsed)
            }
            _annotationsByKey.value = next
            saveGeneration.incrementAndGet()
        }
        persistAsync(gen)
    }

    private fun persistAsync(gen: Long) {
        scope.launch {
            writeMutex.withLock {
                if (gen < saveGeneration.get()) return@withLock
                val latest = synchronized(stateLock) {
                    LinkedHashMap(_annotationsByKey.value)
                }
                saveSync(latest)
            }
        }
    }

    private fun loadSync(): Map<String, GalleryAnnotation> {
        if (!file.isFile || file.length() <= 2L) return emptyMap()
        return try {
            decodeMapFromJson(file.readText(StandardCharsets.UTF_8))
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            emptyMap()
        }
    }

    private fun saveSync(snapshot: Map<String, GalleryAnnotation>) {
        val parent = file.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        try {
            val encoded = encodeMapToJson(snapshot)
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

    companion object {
        const val FILE_NAME: String = "meta_gallery_notes.json"

        fun canonicalKey(galleryId: Int, localPath: String? = null): String? {
            return when {
                galleryId > 0 -> "id:$galleryId"
                !localPath.isNullOrBlank() -> "path:${localPath.trim()}"
                else -> null
            }
        }

        fun encodeMapToJson(snapshot: Map<String, GalleryAnnotation>): String {
            val itemsArr = JSONArray()
            for (ann in snapshot.values) {
                if (ann.isEmpty) continue
                val bmArr = JSONArray()
                for (bm in ann.bookmarks) {
                    bmArr.put(
                        JSONObject()
                            .put("page", bm.pageOneBased)
                            .put("label", bm.label)
                            .put("createdAtMs", bm.createdAtMs)
                    )
                }
                itemsArr.put(
                    JSONObject()
                        .put("key", ann.key)
                        .put("galleryId", ann.galleryId)
                        .put("note", ann.note)
                        .put("updatedAtMs", ann.updatedAtMs)
                        .put("bookmarks", bmArr)
                )
            }
            return JSONObject()
                .put("version", 1)
                .put("items", itemsArr)
                .toString()
        }

        fun decodeMapFromJson(raw: String): Map<String, GalleryAnnotation> {
            if (raw.isBlank()) return emptyMap()
            val root = JSONObject(raw)
            val arr = root.optJSONArray("items") ?: return emptyMap()
            val out = LinkedHashMap<String, GalleryAnnotation>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val key = obj.optString("key").trim()
                if (key.isEmpty()) continue
                val gid = obj.optInt("galleryId", 0)
                val note = obj.optString("note").trim()
                val updated = obj.optLong("updatedAtMs", 0L)
                val bmArr = obj.optJSONArray("bookmarks")
                val bookmarks = ArrayList<PageBookmarkEntry>(bmArr?.length() ?: 0)
                if (bmArr != null) {
                    for (j in 0 until bmArr.length()) {
                        val bObj = bmArr.optJSONObject(j) ?: continue
                        val pg = bObj.optInt("page", 0)
                        if (pg > 0) {
                            bookmarks.add(
                                PageBookmarkEntry(
                                    pageOneBased = pg,
                                    label = bObj.optString("label").trim(),
                                    createdAtMs = bObj.optLong("createdAtMs", 0L)
                                )
                            )
                        }
                    }
                }
                bookmarks.sortBy { it.pageOneBased }
                val ann = GalleryAnnotation(
                    key = key,
                    galleryId = gid,
                    note = note,
                    bookmarks = bookmarks,
                    updatedAtMs = updated
                )
                if (!ann.isEmpty) {
                    out[key] = ann
                }
            }
            return out
        }
    }
}
