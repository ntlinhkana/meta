package com.kana.meta.data.prefs

import android.content.Context
import androidx.compose.runtime.Immutable
import com.kana.meta.core.model.ReadingMode
import com.kana.meta.core.policy.ReaderBackgroundMode
import com.kana.meta.core.policy.ReaderColorPreset
import com.kana.meta.core.policy.ReaderSpreadMode
import com.kana.meta.core.policy.ReaderVisualPolicy
import com.kana.meta.core.util.MetaLog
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
data class GalleryReaderOverride(
    val galleryId: Int,
    val readingMode: ReadingMode? = null,
    val useRtl: Boolean? = null,
    val autoCropBorders: Boolean? = null,
    val spreadMode: ReaderSpreadMode? = null,
    val coverSingleInSpread: Boolean? = null,
    val colorPreset: ReaderColorPreset? = null,
    val customFilterArgb: Int? = null,
    val brightnessLevel: Int? = null,
    val contrast: Int? = null,
    val saturation: Int? = null,
    val warmth: Int? = null,
    val backgroundMode: ReaderBackgroundMode? = null
) {
    val hasLayoutOverride: Boolean
        get() = readingMode != null ||
            useRtl != null ||
            autoCropBorders != null ||
            spreadMode != null ||
            coverSingleInSpread != null

    val hasVisualOverride: Boolean
        get() = colorPreset != null ||
            customFilterArgb != null ||
            brightnessLevel != null ||
            contrast != null ||
            saturation != null ||
            warmth != null ||
            backgroundMode != null

    val isEmpty: Boolean
        get() = !hasLayoutOverride && !hasVisualOverride

    fun withoutLayoutOverrides(): GalleryReaderOverride = copy(
        readingMode = null,
        useRtl = null,
        autoCropBorders = null,
        spreadMode = null,
        coverSingleInSpread = null
    )

    fun withoutVisualOverrides(): GalleryReaderOverride = copy(
        colorPreset = null,
        customFilterArgb = null,
        brightnessLevel = null,
        contrast = null,
        saturation = null,
        warmth = null,
        backgroundMode = null
    )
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
        saveGeneration.incrementAndGet()
        runBlocking {
            writeMutex.withLock {
                val loaded = loadSync()
                synchronized(stateLock) {
                    _overrides.value = loaded
                }
            }
        }
    }

    fun upsert(override: GalleryReaderOverride) {
        if (override.galleryId <= 0) return
        val normalized = normalize(override)
        synchronized(stateLock) {
            val next = LinkedHashMap(_overrides.value)
            if (normalized.isEmpty) {
                next.remove(normalized.galleryId)
            } else {
                next[normalized.galleryId] = normalized
                while (next.size > MAX_STORED_OVERRIDES) {
                    val eldestKey = next.keys.firstOrNull() ?: break
                    next.remove(eldestKey)
                }
            }
            _overrides.value = next
        }
        persistAsync()
    }

    private fun normalize(override: GalleryReaderOverride): GalleryReaderOverride = override.copy(
        brightnessLevel = override.brightnessLevel?.coerceIn(
            ReaderVisualPolicy.MIN_BRIGHTNESS,
            ReaderVisualPolicy.MAX_BRIGHTNESS
        ),
        contrast = override.contrast?.coerceIn(
            ReaderVisualPolicy.MIN_CONTRAST,
            ReaderVisualPolicy.MAX_CONTRAST
        ),
        saturation = override.saturation?.coerceIn(
            ReaderVisualPolicy.MIN_SATURATION,
            ReaderVisualPolicy.MAX_SATURATION
        ),
        warmth = override.warmth?.coerceIn(
            ReaderVisualPolicy.MIN_WARMTH,
            ReaderVisualPolicy.MAX_WARMTH
        )
    )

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
                val rm = if (obj.has("readingMode") && !obj.isNull("readingMode")) ReadingMode.fromPrefValue(obj.optInt("readingMode")) else null
                val rtl = if (obj.has("useRtl") && !obj.isNull("useRtl")) obj.optBoolean("useRtl") else null
                val crop = if (obj.has("autoCrop") && !obj.isNull("autoCrop")) obj.optBoolean("autoCrop") else null
                val spread = if (obj.has("spreadMode") && !obj.isNull("spreadMode")) ReaderSpreadMode.fromStorageKey(obj.optInt("spreadMode")) else null
                val coverSingle = if (obj.has("coverSingle") && !obj.isNull("coverSingle")) obj.optBoolean("coverSingle") else null
                val preset = if (obj.has("colorPreset") && !obj.isNull("colorPreset")) ReaderColorPreset.fromStorageKey(obj.optInt("colorPreset")) else null
                val customFilterArgb = if (obj.has("customFilterArgb") && !obj.isNull("customFilterArgb")) obj.optInt("customFilterArgb") else null
                val brightnessLevel = if (obj.has("brightnessLevel") && !obj.isNull("brightnessLevel")) {
                    obj.optInt("brightnessLevel").coerceIn(ReaderVisualPolicy.MIN_BRIGHTNESS, ReaderVisualPolicy.MAX_BRIGHTNESS)
                } else {
                    null
                }
                val contrast = if (obj.has("contrast") && !obj.isNull("contrast")) {
                    obj.optInt("contrast").coerceIn(ReaderVisualPolicy.MIN_CONTRAST, ReaderVisualPolicy.MAX_CONTRAST)
                } else {
                    null
                }
                val saturation = if (obj.has("saturation") && !obj.isNull("saturation")) {
                    obj.optInt("saturation").coerceIn(ReaderVisualPolicy.MIN_SATURATION, ReaderVisualPolicy.MAX_SATURATION)
                } else {
                    null
                }
                val warmth = if (obj.has("warmth") && !obj.isNull("warmth")) {
                    obj.optInt("warmth").coerceIn(ReaderVisualPolicy.MIN_WARMTH, ReaderVisualPolicy.MAX_WARMTH)
                } else {
                    null
                }
                val backgroundMode = if (obj.has("backgroundMode") && !obj.isNull("backgroundMode")) {
                    ReaderBackgroundMode.fromStorageKey(obj.optInt("backgroundMode"))
                } else {
                    null
                }
                val entry = GalleryReaderOverride(
                    galleryId = id,
                    readingMode = rm,
                    useRtl = rtl,
                    autoCropBorders = crop,
                    spreadMode = spread,
                    coverSingleInSpread = coverSingle,
                    colorPreset = preset,
                    customFilterArgb = customFilterArgb,
                    brightnessLevel = brightnessLevel,
                    contrast = contrast,
                    saturation = saturation,
                    warmth = warmth,
                    backgroundMode = backgroundMode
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
                        entry.customFilterArgb?.let { put("customFilterArgb", it) }
                        entry.brightnessLevel?.let {
                            put("brightnessLevel", it.coerceIn(ReaderVisualPolicy.MIN_BRIGHTNESS, ReaderVisualPolicy.MAX_BRIGHTNESS))
                        }
                        entry.contrast?.let {
                            put("contrast", it.coerceIn(ReaderVisualPolicy.MIN_CONTRAST, ReaderVisualPolicy.MAX_CONTRAST))
                        }
                        entry.saturation?.let {
                            put("saturation", it.coerceIn(ReaderVisualPolicy.MIN_SATURATION, ReaderVisualPolicy.MAX_SATURATION))
                        }
                        entry.warmth?.let {
                            put("warmth", it.coerceIn(ReaderVisualPolicy.MIN_WARMTH, ReaderVisualPolicy.MAX_WARMTH))
                        }
                        entry.backgroundMode?.let { put("backgroundMode", it.storageKey) }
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
