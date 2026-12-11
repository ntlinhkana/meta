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
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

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
                        rolledAtMs = o.optLong("rolledAtMs", 0L)
                    )
                )
                if (out.size >= MAX_ITEMS) break
            }
            out
        }.getOrDefault(emptyList())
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
                    sb.append(String.format("\\u%04x", c.code))
                } else {
                    sb.append(c)
                }
            }
        }
        return sb.toString()
    }
}

class RandomHistoryStore(private val storageFile: File) {
    constructor(appContext: Context) : this(File(appContext.filesDir, FILE_NAME))

    private val lock = Any()
    private val _items = MutableStateFlow<ImmutableList<RandomHistoryItem>>(loadFromDisk().toImmutableList())
    val items: StateFlow<ImmutableList<RandomHistoryItem>> = _items.asStateFlow()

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
            val next = RandomHistoryCodec.record(_items.value, item).toImmutableList()
            _items.value = next
            persistToDisk(next)
        }
    }

    fun remove(id: Int) {
        synchronized(lock) {
            val next = RandomHistoryCodec.removeById(_items.value, id).toImmutableList()
            _items.value = next
            persistToDisk(next)
        }
    }

    fun clearAll() {
        synchronized(lock) {
            _items.value = persistentListOf()
            persistToDisk(emptyList())
        }
    }

    private fun loadFromDisk(): List<RandomHistoryItem> {
        if (!storageFile.isFile) return emptyList()
        val raw = runCatching { storageFile.readText(Charsets.UTF_8) }.getOrDefault("")
        return RandomHistoryCodec.decodeJson(raw)
    }

    private fun persistToDisk(list: List<RandomHistoryItem>) {
        runCatching {
            storageFile.parentFile?.mkdirs()
            val tmp = File(storageFile.parentFile, "${storageFile.name}.tmp")
            tmp.writeText(RandomHistoryCodec.encodeJson(list), Charsets.UTF_8)
            if (storageFile.exists()) storageFile.delete()
            if (!tmp.renameTo(storageFile)) {
                storageFile.writeText(RandomHistoryCodec.encodeJson(list), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    companion object {
        const val FILE_NAME: String = "meta_random_history.json"
    }
}
