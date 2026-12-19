package com.kana.meta.data.prefs

import androidx.compose.runtime.Immutable
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.util.MetaJson
import com.kana.meta.core.util.optInt
import com.kana.meta.core.util.optLong
import com.kana.meta.core.util.optObject
import com.kana.meta.core.util.optString
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.PlatformPaths
import com.kana.meta.platform.PlatformTime
import com.kana.meta.platform.withLock
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okio.Path

@Immutable
data class RandomHistoryItem(
    val id: Int,
    val mediaId: Int,
    val title: String,
    val coverUrl: String,
    val pageCount: Int,
    val language: Language,
    val author: String?,
    val parody: String?,
    val rolledAtMs: Long
) {
    fun toGallerySummary(): GallerySummary {
        val syntheticTags = buildList {
            if (!author.isNullOrBlank()) {
                add(Tag(id = -1, name = author, count = 0, type = TagType.ARTIST))
            }
            if (!parody.isNullOrBlank()) {
                add(Tag(id = -2, name = parody, count = 0, type = TagType.PARODY))
            }
        }
        return GallerySummary(
            id = id,
            mediaId = mediaId,
            title = title,
            thumbnailUrl = coverUrl,
            pageCount = pageCount,
            language = language,
            tags = TagList.fromFlatList(syntheticTags),
            isLocal = false
        )
    }
}

object RandomHistoryCodec {
    const val MAX_ITEMS: Int = 200

    fun record(
        existing: List<RandomHistoryItem>,
        incoming: RandomHistoryItem,
        maxItems: Int = MAX_ITEMS
    ): List<RandomHistoryItem> {
        if (incoming.id <= 0) return existing
        val cap = maxItems.coerceAtLeast(1)
        val out = ArrayList<RandomHistoryItem>(minOf(existing.size + 1, cap))
        out.add(incoming)
        for (item in existing) {
            if (item.id != incoming.id) {
                out.add(item)
                if (out.size >= cap) break
            }
        }
        return out
    }

    fun removeById(existing: List<RandomHistoryItem>, id: Int): List<RandomHistoryItem> {
        return existing.filterNot { it.id == id }
    }

    fun encodeJson(items: List<RandomHistoryItem>): String {
        val sb = StringBuilder(items.size * 128 + 16)
        sb.append('[')
        for (i in items.indices) {
            if (i > 0) sb.append(',')
            val item = items[i]
            sb.append('{')
            sb.append("\"id\":").append(item.id)
            sb.append(",\"mediaId\":").append(item.mediaId)
            sb.append(",\"title\":\"").append(escapeJson(item.title)).append('"')
            sb.append(",\"coverUrl\":\"").append(escapeJson(item.coverUrl)).append('"')
            sb.append(",\"pageCount\":").append(item.pageCount)
            sb.append(",\"language\":\"").append(escapeJson(item.language.name)).append('"')
            if (item.author != null) {
                sb.append(",\"author\":\"").append(escapeJson(item.author)).append('"')
            }
            if (item.parody != null) {
                sb.append(",\"parody\":\"").append(escapeJson(item.parody)).append('"')
            }
            sb.append(",\"rolledAtMs\":").append(item.rolledAtMs)
            sb.append('}')
        }
        sb.append(']')
        return sb.toString()
    }

    fun decodeJson(raw: String): List<RandomHistoryItem> {
        if (raw.isBlank()) return emptyList()
        val arr = MetaJson.parseArrayOrNull(raw) ?: return emptyList()
        val out = ArrayList<RandomHistoryItem>(arr.size)
        val seen = HashSet<Int>(arr.size)
        for (i in arr.indices) {
            val o = arr.optObject(i) ?: continue
            val id = o.optInt("id", 0)
            if (id <= 0 || !seen.add(id)) continue
            val langName = o.optString("language", Language.UNKNOWN.name)
            val lang = Language.entries.firstOrNull { it.name == langName } ?: Language.UNKNOWN
            out.add(
                RandomHistoryItem(
                    id = id,
                    mediaId = o.optInt("mediaId", 0),
                    title = o.optString("title", "#$id"),
                    coverUrl = o.optString("coverUrl", ""),
                    pageCount = o.optInt("pageCount", 0),
                    language = lang,
                    author = o.optString("author", "").ifBlank { null },
                    parody = o.optString("parody", "").ifBlank { null },
                    rolledAtMs = com.kana.meta.core.policy.HistoryPruningPolicy.normalizeEpochMillis(
                        o.optLong("rolledAtMs", 0L)
                    )
                )
            )
            if (out.size >= MAX_ITEMS) break
        }
        return out
    }

    private fun escapeJson(value: String): String {
        val sb = StringBuilder(value.length + 8)
        for (c in value) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c.code < 0x20) {
                    sb.append("\\u").append(c.code.toString(16).padStart(4, '0'))
                } else {
                    sb.append(c)
                }
            }
        }
        return sb.toString()
    }
}

class RandomHistoryStore(
    private val storageFile: Path = PlatformPaths.appSupportDir / FILE_NAME,
    private val asyncScope: CoroutineScope? = null
) {
    private val lock = PlatformLock()
    private val genLock = PlatformLock()
    private val writeMutex = Mutex()
    private var saveGeneration: Long = 0L
    private val _items = MutableStateFlow<ImmutableList<RandomHistoryItem>>(loadFromDisk().toImmutableList())
    val items: StateFlow<ImmutableList<RandomHistoryItem>> = _items.asStateFlow()

    fun <T> withWriteLock(block: () -> T): T = runBlocking {
        writeMutex.withLock {
            block()
        }
    }

    fun record(
        detail: GalleryDetail,
        titleType: TitleType,
        rolledAtMs: Long = PlatformTime.currentTimeMillis()
    ) {
        if (detail.id <= 0) return
        val summary = detail.toSummary(titleType)
        recordItem(
            RandomHistoryItem(
                id = detail.id,
                mediaId = detail.mediaId,
                title = summary.title,
                coverUrl = detail.thumbnailUrl.ifBlank { detail.coverUrl },
                pageCount = detail.pageCount,
                language = detail.language,
                author = summary.authorDisplay,
                parody = summary.parodyDisplay,
                rolledAtMs = rolledAtMs
            )
        )
    }

    fun recordItem(item: RandomHistoryItem) {
        val (gen, snapshot) = lock.withLock {
            val next = RandomHistoryCodec.record(_items.value, item).toImmutableList()
            _items.value = next
            val nextGen = genLock.withLock {
                saveGeneration += 1L
                saveGeneration
            }
            nextGen to next
        }
        persistWithBarrier(gen, snapshot)
    }

    fun remove(id: Int) {
        val (gen, snapshot) = lock.withLock {
            val next = RandomHistoryCodec.removeById(_items.value, id).toImmutableList()
            _items.value = next
            val nextGen = genLock.withLock {
                saveGeneration += 1L
                saveGeneration
            }
            nextGen to next
        }
        persistWithBarrier(gen, snapshot)
    }

    fun removeBatch(ids: Collection<Int>) {
        if (ids.isEmpty()) return
        val targetSet = ids.toHashSet()
        val (gen, snapshot) = lock.withLock {
            val next = _items.value.filterNot { it.id in targetSet }.toImmutableList()
            _items.value = next
            val nextGen = genLock.withLock {
                saveGeneration += 1L
                saveGeneration
            }
            nextGen to next
        }
        persistWithBarrier(gen, snapshot)
    }

    fun clearAll() {
        val (gen, snapshot) = lock.withLock {
            val empty = persistentListOf<RandomHistoryItem>()
            _items.value = empty
            val nextGen = genLock.withLock {
                saveGeneration += 1L
                saveGeneration
            }
            nextGen to empty
        }
        persistWithBarrier(gen, snapshot)
    }

    fun exportItems(): List<RandomHistoryItem> = _items.value

    fun exportRawJson(): String = RandomHistoryCodec.encodeJson(_items.value)

    fun importRawJson(rawJson: String, merge: Boolean) {
        val decoded = RandomHistoryCodec.decodeJson(rawJson)
        if (merge) mergeAll(decoded) else replaceAll(decoded)
    }

    fun withWriteLock(block: () -> Unit) {
        genLock.withLock { saveGeneration += 1L }
        runBlocking {
            writeMutex.withLock {
                block()
            }
        }
    }

    fun replaceAll(items: List<RandomHistoryItem>, syncDisk: Boolean = false) {
        val cleaned = items.filter { it.id > 0 }
            .distinctBy { it.id }
            .take(RandomHistoryCodec.MAX_ITEMS)
        val (gen, snapshot) = lock.withLock {
            val next = cleaned.toImmutableList()
            _items.value = next
            val nextGen = genLock.withLock {
                saveGeneration += 1L
                saveGeneration
            }
            nextGen to next
        }
        persistWithBarrier(gen, snapshot, syncDisk)
    }

    fun mergeAll(incoming: List<RandomHistoryItem>, syncDisk: Boolean = false) {
        if (incoming.isEmpty()) return
        val (gen, snapshot) = lock.withLock {
            val bestById = LinkedHashMap<Int, RandomHistoryItem>()
            for (item in _items.value) {
                if (item.id > 0) bestById[item.id] = item
            }
            for (item in incoming) {
                if (item.id <= 0) continue
                val existing = bestById[item.id]
                if (existing == null || item.rolledAtMs > existing.rolledAtMs) {
                    bestById[item.id] = item
                }
            }
            val merged = bestById.values
                .sortedByDescending { it.rolledAtMs }
                .take(RandomHistoryCodec.MAX_ITEMS)
            val next = merged.toImmutableList()
            _items.value = next
            val nextGen = genLock.withLock {
                saveGeneration += 1L
                saveGeneration
            }
            nextGen to next
        }
        persistWithBarrier(gen, snapshot, syncDisk)
    }

    fun reloadFromDisk() {
        genLock.withLock { saveGeneration += 1L }
        runBlocking {
            writeMutex.withLock {
                val loaded = loadFromDisk().toImmutableList()
                lock.withLock {
                    _items.value = loaded
                }
            }
        }
    }

    private fun loadFromDisk(): List<RandomHistoryItem> {
        val fs = PlatformFs.fileSystem
        if (!fs.exists(storageFile)) return emptyList()
        val raw = try {
            fs.read(storageFile) { readUtf8() }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            ""
        }
        return RandomHistoryCodec.decodeJson(raw)
    }

    private fun persistWithBarrier(gen: Long, list: List<RandomHistoryItem>, syncDisk: Boolean = false) {
        val scope = asyncScope
        if (!syncDisk && scope != null) {
            scope.launch(Dispatchers.IO) {
                writeMutex.withLock {
                    val latestGen = genLock.withLock { saveGeneration }
                    if (gen < latestGen) return@withLock
                    val latest = lock.withLock { _items.value }
                    persistToDisk(latest)
                }
            }
        } else {
            runBlocking {
                writeMutex.withLock {
                    val latestGen = genLock.withLock { saveGeneration }
                    if (gen < latestGen) return@withLock
                    val latest = lock.withLock { _items.value }
                    persistToDisk(latest)
                }
            }
        }
    }

    private fun persistToDisk(list: List<RandomHistoryItem>) {
        try {
            val encoded = RandomHistoryCodec.encodeJson(list).encodeToByteArray()
            PlatformFs.atomicWriteBytes(storageFile, encoded)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
        }
    }

    companion object {
        const val FILE_NAME: String = "meta_random_history.json"
    }
}
