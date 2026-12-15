package com.kana.meta.data.prefs

import android.content.Context
import androidx.compose.runtime.Immutable
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.HistoryPruningPolicy
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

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
            sb.append("{\"id\":").append(item.id)
            sb.append(",\"mediaId\":").append(item.mediaId)
            sb.append(",\"title\":\"")
            appendEscapedJson(sb, item.title)
            sb.append("\",\"coverUrl\":\"")
            appendEscapedJson(sb, item.coverUrl)
            sb.append("\",\"pageCount\":").append(item.pageCount)
            sb.append(",\"language\":\"").append(item.language.name).append('"')
            if (item.author != null) {
                sb.append(",\"author\":\"")
                appendEscapedJson(sb, item.author)
                sb.append('"')
            }
            if (item.parody != null) {
                sb.append(",\"parody\":\"")
                appendEscapedJson(sb, item.parody)
                sb.append('"')
            }
            sb.append(",\"rolledAtMs\":").append(item.rolledAtMs)
            sb.append('}')
        }
        sb.append(']')
        return sb.toString()
    }

    fun decodeJson(raw: String): List<RandomHistoryItem> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val out = ArrayList<RandomHistoryItem>(arr.length())
            val seen = HashSet<Int>(arr.length())
            for (i in 0 until arr.length()) {
                val o: JSONObject = arr.optJSONObject(i) ?: continue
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
                        rolledAtMs = HistoryPruningPolicy.normalizeEpochMillis(o.optLong("rolledAtMs", 0L))
                    )
                )
                if (out.size >= MAX_ITEMS) break
            }
            out
        }.getOrDefault(emptyList())
    }

    private fun appendEscapedJson(sb: StringBuilder, value: String) {
        for (i in value.indices) {
            val c = value[i]
            when (c) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c.code < 0x20) {
                    val code = c.code
                    sb.append("\\u00")
                    sb.append(HEX[(code ushr 4) and 0xF])
                    sb.append(HEX[code and 0xF])
                } else {
                    sb.append(c)
                }
            }
        }
    }

    private const val HEX = "0123456789abcdef"
}

class RandomHistoryStore(
    private val storageFile: File,
    private val asyncScope: CoroutineScope? = null
) {
    constructor(appContext: Context, asyncScope: CoroutineScope? = null) :
        this(File(appContext.filesDir, FILE_NAME), asyncScope)

    private val lock = Any()
    private val diskLock = Any()
    private val pendingWrite = AtomicReference<List<RandomHistoryItem>?>(null)
    private val writerRunning = AtomicBoolean(false)
    private var mutatedBeforeInitialLoad: Boolean = false

    private val _items = MutableStateFlow<ImmutableList<RandomHistoryItem>>(
        if (asyncScope == null) loadFromDisk().toImmutableList() else persistentListOf()
    )
    val items: StateFlow<ImmutableList<RandomHistoryItem>> = _items.asStateFlow()

    init {
        if (asyncScope != null) {
            asyncScope.launch(Dispatchers.IO) {
                val loaded = loadFromDisk()
                if (loaded.isEmpty()) return@launch
                synchronized(lock) {
                    if (!mutatedBeforeInitialLoad) {
                        _items.value = loaded.toImmutableList()
                    } else {
                        val merged = ArrayList<RandomHistoryItem>(RandomHistoryCodec.MAX_ITEMS)
                        val seen = HashSet<Int>()
                        for (item in _items.value) {
                            if (seen.add(item.id)) merged.add(item)
                        }
                        for (item in loaded) {
                            if (merged.size >= RandomHistoryCodec.MAX_ITEMS) break
                            if (seen.add(item.id)) merged.add(item)
                        }
                        val next = merged.toImmutableList()
                        _items.value = next
                        schedulePersist(next)
                    }
                }
            }
        }
    }

    fun reloadFromDisk() {
        val loaded = loadFromDisk()
        synchronized(lock) {
            mutatedBeforeInitialLoad = true
            _items.value = loaded.toImmutableList()
        }
    }

    fun record(detail: GalleryDetail, titleType: TitleType, rolledAtMs: Long = System.currentTimeMillis()) {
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
        synchronized(lock) {
            mutatedBeforeInitialLoad = true
            val next = RandomHistoryCodec.record(_items.value, item).toImmutableList()
            _items.value = next
            schedulePersist(next)
        }
    }

    fun remove(id: Int) {
        synchronized(lock) {
            mutatedBeforeInitialLoad = true
            val next = RandomHistoryCodec.removeById(_items.value, id).toImmutableList()
            _items.value = next
            schedulePersist(next)
        }
    }

    fun removeBatch(ids: Set<Int>) {
        if (ids.isEmpty()) return
        synchronized(lock) {
            mutatedBeforeInitialLoad = true
            val next = _items.value.filterNot { it.id in ids }.toImmutableList()
            _items.value = next
            schedulePersist(next)
        }
    }

    fun exportRawJson(): String {
        return synchronized(lock) { RandomHistoryCodec.encodeJson(_items.value) }
    }

    fun importRawJson(rawJson: String, merge: Boolean) {
        val incoming = RandomHistoryCodec.decodeJson(rawJson)
        synchronized(lock) {
            mutatedBeforeInitialLoad = true
            val next = if (merge) {
                val combined = ArrayList<RandomHistoryItem>(RandomHistoryCodec.MAX_ITEMS)
                val seen = HashSet<Int>()
                for (item in (_items.value + incoming).sortedByDescending { it.rolledAtMs }) {
                    if (seen.add(item.id)) {
                        combined.add(item)
                        if (combined.size >= RandomHistoryCodec.MAX_ITEMS) break
                    }
                }
                combined.toImmutableList()
            } else {
                incoming.toImmutableList()
            }
            _items.value = next
            schedulePersist(next)
        }
    }

    fun clearAll() {
        synchronized(lock) {
            mutatedBeforeInitialLoad = true
            _items.value = persistentListOf()
            schedulePersist(emptyList())
        }
    }

    private fun schedulePersist(list: List<RandomHistoryItem>) {
        val scope = asyncScope
        if (scope == null) {
            persistToDisk(list)
            return
        }
        pendingWrite.set(list)
        if (writerRunning.compareAndSet(false, true)) {
            scope.launch(Dispatchers.IO) {
                try {
                    while (true) {
                        val batch = pendingWrite.getAndSet(null) ?: break
                        persistToDisk(batch)
                    }
                } finally {
                    writerRunning.set(false)
                    if (pendingWrite.get() != null && writerRunning.compareAndSet(false, true)) {
                        scope.launch(Dispatchers.IO) {
                            try {
                                while (true) {
                                    val batch = pendingWrite.getAndSet(null) ?: break
                                    persistToDisk(batch)
                                }
                            } finally {
                                writerRunning.set(false)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun loadFromDisk(): List<RandomHistoryItem> {
        synchronized(diskLock) {
            if (!storageFile.isFile) return emptyList()
            val raw = runCatching { storageFile.readText(Charsets.UTF_8) }.getOrDefault("")
            return RandomHistoryCodec.decodeJson(raw)
        }
    }

    private fun persistToDisk(list: List<RandomHistoryItem>) {
        val encoded = RandomHistoryCodec.encodeJson(list)
        synchronized(diskLock) {
            runCatching {
                storageFile.parentFile?.mkdirs()
                val tmp = File(storageFile.parentFile, "${storageFile.name}.tmp")
                tmp.writeText(encoded, Charsets.UTF_8)
                if (!tmp.renameTo(storageFile)) {
                    if (storageFile.exists()) storageFile.delete()
                    if (!tmp.renameTo(storageFile)) {
                        storageFile.writeText(encoded, Charsets.UTF_8)
                        tmp.delete()
                    }
                }
            }
        }
    }

    companion object {
        const val FILE_NAME: String = "meta_random_history.json"
    }
}
