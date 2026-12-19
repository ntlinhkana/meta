package com.kana.meta.data.prefs

import androidx.compose.runtime.Immutable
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
import com.kana.meta.platform.PlatformTime
import com.kana.meta.platform.withLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okio.FileSystem
import okio.Path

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
    val rating: Int = 0,
    val note: String = "",
    val bookmarks: List<PageBookmarkEntry> = emptyList(),
    val updatedAtMs: Long = 0L
) {
    val isEmpty: Boolean
        get() = rating <= 0 && note.isBlank() && bookmarks.isEmpty()
}

class GalleryNotesAndBookmarksStore(
    private val file: Path = PlatformPaths.appSupportDir / FILE_NAME,
    private val fs: FileSystem = PlatformFs.fileSystem,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    private val lock = PlatformLock()
    private val writeMutex = Mutex()
    private val genLock = PlatformLock()
    private var saveGeneration: Long = 0L
    private val _annotationsByKey = MutableStateFlow<Map<String, GalleryAnnotation>>(loadSync())
    val annotationsByKey: StateFlow<Map<String, GalleryAnnotation>> = _annotationsByKey.asStateFlow()

    fun getForGallery(galleryId: Int, localPath: String? = null): GalleryAnnotation? {
        val key = canonicalKey(galleryId, localPath) ?: return null
        return _annotationsByKey.value[key]
    }

    fun <T> withWriteLock(block: () -> T): T {
        genLock.withLock { saveGeneration += 1L }
        return runBlocking {
            writeMutex.withLock {
                block()
            }
        }
    }

    fun reloadFromDisk() {
        genLock.withLock { saveGeneration += 1L }
        runBlocking {
            writeMutex.withLock {
                val loaded = loadSync()
                lock.withLock {
                    _annotationsByKey.value = loaded
                }
            }
        }
    }

    fun updateRating(galleryId: Int, localPath: String? = null, rating: Int) {
        val key = canonicalKey(galleryId, localPath) ?: return
        val clamped = rating.coerceIn(0, 5)
        val now = PlatformTime.currentTimeMillis()
        val gen = lock.withLock {
            val cur = LinkedHashMap(_annotationsByKey.value)
            val existing = cur[key]
            val updated = GalleryAnnotation(
                key = key,
                galleryId = galleryId.coerceAtLeast(0),
                rating = clamped,
                note = existing?.note.orEmpty(),
                bookmarks = existing?.bookmarks.orEmpty(),
                updatedAtMs = now
            )
            if (updated.isEmpty) {
                cur.remove(key)
            } else {
                cur[key] = updated
            }
            _annotationsByKey.value = cur
            genLock.withLock {
                saveGeneration += 1L
                saveGeneration
            }
        }
        persistAsync(gen)
    }

    fun updateNote(galleryId: Int, localPath: String? = null, noteText: String) {
        val key = canonicalKey(galleryId, localPath) ?: return
        val cleaned = noteText.trim()
        val now = PlatformTime.currentTimeMillis()
        val gen = lock.withLock {
            val cur = LinkedHashMap(_annotationsByKey.value)
            val existing = cur[key]
            val updated = GalleryAnnotation(
                key = key,
                galleryId = galleryId.coerceAtLeast(0),
                rating = existing?.rating ?: 0,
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
            genLock.withLock {
                saveGeneration += 1L
                saveGeneration
            }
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
        val now = PlatformTime.currentTimeMillis()
        val gen = lock.withLock {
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
                rating = existing?.rating ?: 0,
                note = existing?.note.orEmpty(),
                bookmarks = nextList,
                updatedAtMs = now
            )
            _annotationsByKey.value = cur
            genLock.withLock {
                saveGeneration += 1L
                saveGeneration
            }
        }
        persistAsync(gen)
    }

    fun removeBookmark(galleryId: Int, localPath: String? = null, pageOneBased: Int) {
        val key = canonicalKey(galleryId, localPath) ?: return
        val now = PlatformTime.currentTimeMillis()
        val gen = lock.withLock {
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
            genLock.withLock {
                saveGeneration += 1L
                saveGeneration
            }
        }
        persistAsync(gen)
    }

    fun exportRawJson(): String {
        return encodeMapToJson(_annotationsByKey.value)
    }

    fun importRawJson(rawJson: String, merge: Boolean) {
        val parsed = decodeMapFromJson(rawJson)
        val gen = lock.withLock {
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
                        val bestRating = when {
                            incoming.rating > 0 && (prev.rating <= 0 || incoming.updatedAtMs >= prev.updatedAtMs) -> incoming.rating
                            else -> prev.rating
                        }
                        combined[k] = GalleryAnnotation(
                            key = k,
                            galleryId = if (incoming.galleryId > 0) incoming.galleryId else prev.galleryId,
                            rating = bestRating,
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
            genLock.withLock {
                saveGeneration += 1L
                saveGeneration
            }
        }
        persistAsync(gen)
    }

    private fun persistAsync(gen: Long) {
        scope.launch {
            writeMutex.withLock {
                val latestGen = genLock.withLock { saveGeneration }
                if (gen < latestGen) return@withLock
                val latest = lock.withLock {
                    LinkedHashMap(_annotationsByKey.value)
                }
                saveSync(latest)
            }
        }
    }

    private fun loadSync(): Map<String, GalleryAnnotation> {
        val meta = runCatching { fs.metadataOrNull(file) }.getOrNull() ?: return emptyMap()
        if (!meta.isRegularFile || (meta.size ?: 0L) <= 2L) return emptyMap()
        return try {
            val raw = fs.read(file) { readUtf8() }
            decodeMapFromJson(raw)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            emptyMap()
        }
    }

    private fun saveSync(snapshot: Map<String, GalleryAnnotation>) {
        try {
            val encoded = encodeMapToJson(snapshot)
            PlatformFs.atomicWriteBytes(file, encoded.encodeToByteArray())
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            MetaLog.w("Failed saving gallery notes and bookmarks", t)
        }
    }

    companion object {
        const val FILE_NAME: String = "meta_gallery_notes_bookmarks.json"

        fun canonicalKey(galleryId: Int, localPath: String? = null): String? {
            return when {
                galleryId > 0 -> "id:$galleryId"
                !localPath.isNullOrBlank() -> "path:${localPath.trim()}"
                else -> null
            }
        }

        fun encodeMapToJson(snapshot: Map<String, GalleryAnnotation>): String {
            return buildJsonObject {
                put("version", 1)
                put(
                    "items",
                    buildJsonArray {
                        for (ann in snapshot.values) {
                            if (ann.isEmpty) continue
                            add(
                                buildJsonObject {
                                    put("key", ann.key)
                                    put("galleryId", ann.galleryId)
                                    if (ann.rating > 0) put("rating", ann.rating)
                                    put("note", ann.note)
                                    put("updatedAtMs", ann.updatedAtMs)
                                    put(
                                        "bookmarks",
                                        buildJsonArray {
                                            for (bm in ann.bookmarks) {
                                                add(
                                                    buildJsonObject {
                                                        put("page", bm.pageOneBased)
                                                        put("label", bm.label)
                                                        put("createdAtMs", bm.createdAtMs)
                                                    }
                                                )
                                            }
                                        }
                                    )
                                }
                            )
                        }
                    }
                )
            }.toString()
        }

        fun decodeMapFromJson(raw: String): Map<String, GalleryAnnotation> {
            if (raw.isBlank()) return emptyMap()
            val root = MetaJson.parseObjectOrNull(raw) ?: return emptyMap()
            val arr = root.optArray("items") ?: return emptyMap()
            val out = LinkedHashMap<String, GalleryAnnotation>(arr.size)
            for (i in arr.indices) {
                val obj = arr.optObject(i) ?: continue
                val key = obj.optString("key").trim()
                if (key.isEmpty()) continue
                val gid = obj.optInt("galleryId", 0)
                val rating = obj.optInt("rating", 0).coerceIn(0, 5)
                val note = obj.optString("note").trim()
                val updated = maxOf(obj.optLong("updatedAtMs", 0L), obj.optLong("updatedAt", 0L))
                val bmArr = obj.optArray("bookmarks")
                val bookmarks = ArrayList<PageBookmarkEntry>(bmArr?.size ?: 0)
                if (bmArr != null) {
                    for (j in bmArr.indices) {
                        val bObj = bmArr.optObject(j) ?: continue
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
                    rating = rating,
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
