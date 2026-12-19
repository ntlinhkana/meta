package com.kana.meta.data.prefs

import androidx.compose.runtime.Immutable
import com.kana.meta.core.model.ReadingMode
import com.kana.meta.core.policy.ReaderBackgroundMode
import com.kana.meta.core.policy.ReaderColorPreset
import com.kana.meta.core.policy.ReaderSpreadMode
import com.kana.meta.core.policy.ReaderVisualPolicy
import com.kana.meta.core.util.MetaJson
import com.kana.meta.core.util.MetaLog
import com.kana.meta.core.util.optArray
import com.kana.meta.core.util.optBoolean
import com.kana.meta.core.util.optInt
import com.kana.meta.core.util.optObject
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
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okio.FileSystem
import okio.Path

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
    private val file: Path = PlatformPaths.appSupportDir / FILE_NAME,
    private val fs: FileSystem = PlatformFs.fileSystem,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    private val stateLock = PlatformLock()
    private val writeMutex = Mutex()
    private val genLock = PlatformLock()
    private var saveGeneration: Long = 0L
    private val _overrides = MutableStateFlow<Map<Int, GalleryReaderOverride>>(loadSync())
    val overrides: StateFlow<Map<Int, GalleryReaderOverride>> = _overrides.asStateFlow()

    fun getForGallery(galleryId: Int): GalleryReaderOverride? {
        if (galleryId <= 0) return null
        return _overrides.value[galleryId]
    }

    fun reloadFromDisk() {
        genLock.withLock { saveGeneration += 1L }
        runBlocking {
            writeMutex.withLock {
                val loaded = loadSync()
                stateLock.withLock {
                    _overrides.value = loaded
                }
            }
        }
    }

    fun <T> withWriteLock(block: () -> T): T = runBlocking {
        writeMutex.withLock {
            block()
        }
    }

    fun upsert(override: GalleryReaderOverride) {
        if (override.galleryId <= 0) return
        val normalized = normalize(override)
        val gen = stateLock.withLock {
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
            genLock.withLock {
                saveGeneration += 1L
                saveGeneration
            }
        }
        persistAsync(gen)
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
        val gen = stateLock.withLock {
            if (!_overrides.value.containsKey(galleryId)) return
            val next = LinkedHashMap(_overrides.value)
            next.remove(galleryId)
            _overrides.value = next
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
                val latest = stateLock.withLock {
                    _overrides.value.values.toList()
                }
                saveSync(latest)
            }
        }
    }

    private fun JsonObject.hasNonNull(key: String): Boolean {
        val el = this[key] ?: return false
        return el !is JsonNull
    }

    private fun loadSync(): Map<Int, GalleryReaderOverride> {
        val meta = runCatching { fs.metadataOrNull(file) }.getOrNull() ?: return emptyMap()
        if (!meta.isRegularFile || (meta.size ?: 0L) <= 2L) return emptyMap()
        return try {
            val raw = fs.read(file) { readUtf8() }
            val root = MetaJson.parseObjectOrNull(raw) ?: return emptyMap()
            val arr = root.optArray("items") ?: return emptyMap()
            val out = LinkedHashMap<Int, GalleryReaderOverride>(arr.size)
            for (i in arr.indices) {
                val obj = arr.optObject(i) ?: continue
                val id = obj.optInt("id", -1)
                if (id <= 0) continue
                val rm = if (obj.hasNonNull("readingMode")) ReadingMode.fromPrefValue(obj.optInt("readingMode")) else null
                val rtl = if (obj.hasNonNull("useRtl")) obj.optBoolean("useRtl") else null
                val crop = if (obj.hasNonNull("autoCrop")) obj.optBoolean("autoCrop") else null
                val spread = if (obj.hasNonNull("spreadMode")) ReaderSpreadMode.fromStorageKey(obj.optInt("spreadMode")) else null
                val coverSingle = if (obj.hasNonNull("coverSingle")) obj.optBoolean("coverSingle") else null
                val preset = if (obj.hasNonNull("colorPreset")) ReaderColorPreset.fromStorageKey(obj.optInt("colorPreset")) else null
                val customFilterArgb = if (obj.hasNonNull("customFilterArgb")) obj.optInt("customFilterArgb") else null
                val brightnessLevel = if (obj.hasNonNull("brightnessLevel")) {
                    obj.optInt("brightnessLevel").coerceIn(ReaderVisualPolicy.MIN_BRIGHTNESS, ReaderVisualPolicy.MAX_BRIGHTNESS)
                } else {
                    null
                }
                val contrast = if (obj.hasNonNull("contrast")) {
                    obj.optInt("contrast").coerceIn(ReaderVisualPolicy.MIN_CONTRAST, ReaderVisualPolicy.MAX_CONTRAST)
                } else {
                    null
                }
                val saturation = if (obj.hasNonNull("saturation")) {
                    obj.optInt("saturation").coerceIn(ReaderVisualPolicy.MIN_SATURATION, ReaderVisualPolicy.MAX_SATURATION)
                } else {
                    null
                }
                val warmth = if (obj.hasNonNull("warmth")) {
                    obj.optInt("warmth").coerceIn(ReaderVisualPolicy.MIN_WARMTH, ReaderVisualPolicy.MAX_WARMTH)
                } else {
                    null
                }
                val backgroundMode = if (obj.hasNonNull("backgroundMode")) {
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
        try {
            val root = buildJsonObject {
                put("version", 1)
                put(
                    "items",
                    buildJsonArray {
                        for (entry in entries) {
                            if (entry.isEmpty) continue
                            add(
                                buildJsonObject {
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
                    }
                )
            }
            PlatformFs.atomicWriteBytes(file, root.toString().encodeToByteArray())
        } catch (t: Throwable) {
            MetaLog.w("Failed saving reader overrides store", t)
        }
    }

    companion object {
        const val FILE_NAME: String = "meta_reader_overrides.json"
        private const val MAX_STORED_OVERRIDES: Int = 2048
    }
}
