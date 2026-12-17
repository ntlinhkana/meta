package com.kana.meta.data.prefs

import android.content.Context
import androidx.compose.runtime.Immutable
import com.kana.meta.core.model.ReadingMode
import com.kana.meta.core.policy.ReaderColorPreset
import com.kana.meta.core.policy.ReaderSpreadMode
import com.kana.meta.core.util.MetaLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicLong

@Immutable
data class GalleryReaderOverride(
    val galleryId: Int,
    val readingMode: ReadingMode? = null,
    val useRtl: Boolean? = null,
    val autoCropBorders: Boolean? = null,
    val spreadMode: ReaderSpreadMode? = null,
    val coverSingleInSpread: Boolean? = null,
    val colorPreset: ReaderColorPreset? = null
) {
    val isEmpty: Boolean
        get() = readingMode == null &&
            useRtl == null &&
            autoCropBorders == null &&
            spreadMode == null &&
            coverSingleInSpread == null &&
            colorPreset == null
}

class ReaderOverridesStore(
    private val file: File,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    constructor(appContext: Context) : this(File(appContext.filesDir, FILE_NAME))

    private val stateLock = Any()
    private val writeMutex = Mutex()
    private val saveGeneration = AtomicLong(0L)
    private val _overrides = MutableStateFlow<Map<Int, GalleryReaderOverride>>(loadSync())
    val overrides: StateFlow<Map<Int, GalleryReaderOverride>> = _overrides.asStateFlow()

    fun getForGallery(galleryId: Int): GalleryReaderOverride? {
        if (galleryId <= 0) return null
        return _overrides.value[galleryId]
    }

    fun reloadFromDisk() {
        val loaded = loadSync()
        synchronized(stateLock) {
            saveGeneration.incrementAndGet()
            _overrides.value = loaded
        }
    }

    fun upsert(override: GalleryReaderOverride) {
        if (override.galleryId <= 0) return
        synchronized(stateLock) {
            val next = LinkedHashMap(_overrides.value)
            if (override.isEmpty) {
                next.remove(override.galleryId)
            } else {
                next[override.galleryId] = override
                while (next.size > MAX_STORED_OVERRIDES) {
                    val eldestKey = next.keys.firstOrNull() ?: break
                    next.remove(eldestKey)
                }
            }
            _overrides.value = next
        }
        persistAsync()
    }

    fun clearForGallery(galleryId: Int) {
        if (galleryId <= 0) return
        synchronized(stateLock) {
            if (!_overrides.value.containsKey(galleryId)) return
            val next = LinkedHashMap(_overrides.value)
            next.remove(galleryId)
            _overrides.value = next
        }
        persistAsync()
    }

    private fun persistAsync() {
        val gen = saveGeneration.incrementAndGet()
        scope.launch {
            writeMutex.withLock {
                if (gen < saveGeneration.get()) return@withLock
                val latest = synchronized(stateLock) {
                    _overrides.value.values.toList()
                }
                saveSync(latest)
            }
        }
    }

    private fun loadSync(): Map<Int, GalleryReaderOverride> {
        if (!file.isFile || file.length() <= 2L) return emptyMap()
        return try {
            val raw = file.readText(StandardCharsets.UTF_8)
            val root = JSONObject(raw)
            val arr = root.optJSONArray("items") ?: return emptyMap()
            val out = LinkedHashMap<Int, GalleryReaderOverride>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optInt("id", -1)
                if (id <= 0) continue
                val rm = if (obj.has("readingMode")) ReadingMode.fromPrefValue(obj.optInt("readingMode")) else null
                val rtl = if (obj.has("useRtl")) obj.optBoolean("useRtl") else null
                val crop = if (obj.has("autoCrop")) obj.optBoolean("autoCrop") else null
                val spread = if (obj.has("spreadMode")) ReaderSpreadMode.fromStorageKey(obj.optInt("spreadMode")) else null
                val coverSingle = if (obj.has("coverSingle")) obj.optBoolean("coverSingle") else null
                val preset = if (obj.has("colorPreset")) ReaderColorPreset.fromStorageKey(obj.optInt("colorPreset")) else null
                val entry = GalleryReaderOverride(
                    galleryId = id,
                    readingMode = rm,
                    useRtl = rtl,
                    autoCropBorders = crop,
                    spreadMode = spread,
                    coverSingleInSpread = coverSingle,
                    colorPreset = preset
                )
                if (!entry.isEmpty) {
                    out[id] = entry
                }
            }
            out
        } catch (t: Throwable) {
            MetaLog.w("Discarding corrupt reader overrides store", t)
            emptyMap()
        }
    }

    private fun saveSync(entries: List<GalleryReaderOverride>) {
        val parent = file.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        try {
            val arr = JSONArray()
            for (entry in entries) {
                if (entry.isEmpty) continue
                arr.put(
                    JSONObject().apply {
                        put("id", entry.galleryId)
                        entry.readingMode?.let { put("readingMode", it.prefValue) }
                        entry.useRtl?.let { put("useRtl", it) }
                        entry.autoCropBorders?.let { put("autoCrop", it) }
                        entry.spreadMode?.let { put("spreadMode", it.storageKey) }
                        entry.coverSingleInSpread?.let { put("coverSingle", it) }
                        entry.colorPreset?.let { put("colorPreset", it.storageKey) }
                    }
                )
            }
            val root = JSONObject().apply {
                put("version", 1)
                put("items", arr)
            }
            tmp.writeText(root.toString(), StandardCharsets.UTF_8)
            if (!tmp.renameTo(file)) {
                if (file.exists()) file.delete()
                if (!tmp.renameTo(file)) {
                    tmp.copyTo(file, overwrite = true)
                    tmp.delete()
                }
            }
        } catch (t: Throwable) {
            MetaLog.w("Failed saving reader overrides store", t)
            runCatching { tmp.delete() }
        }
    }

    companion object {
        const val FILE_NAME: String = "meta_reader_overrides.json"
        private const val MAX_STORED_OVERRIDES: Int = 2048
    }
}
