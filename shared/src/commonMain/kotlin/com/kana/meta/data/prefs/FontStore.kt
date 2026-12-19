package com.kana.meta.data.prefs

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.font.FontFamily
import com.kana.meta.core.util.runSuspendCatching
import com.kana.meta.platform.KeyValueStore
import com.kana.meta.platform.KeyValueStoreFactory
import com.kana.meta.platform.PlatformCustomFontLoader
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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path
import okio.use
import kotlin.concurrent.Volatile

enum class AppFontChoice(val prefKey: String, val displayLabel: String) {
    DEFAULT("default", "Default Sans"),
    SERIF("serif", "Editorial Serif"),
    MONOSPACE("monospace", "Monospace"),
    CUSTOM("custom", "Custom Font");

    companion object {
        fun fromPrefKey(raw: String?): AppFontChoice {
            if (raw.isNullOrBlank()) return DEFAULT
            return entries.firstOrNull { it.prefKey.equals(raw.trim(), ignoreCase = true) } ?: DEFAULT
        }
    }
}

@Immutable
data class ActiveFontState(
    val choice: AppFontChoice = AppFontChoice.DEFAULT,
    val customFontName: String = "",
    val customFontPath: String = "",
    val fontFamily: FontFamily = FontFamily.SansSerif
) {
    val hasCustomFile: Boolean
        get() = customFontPath.isNotBlank()
}

class FontStore(
    private val prefs: KeyValueStore = KeyValueStoreFactory.open(SettingsStore.PREFS_NAME, secure = false),
    appSupportDir: Path = PlatformPaths.appSupportDir,
    private val fs: FileSystem = PlatformFs.fileSystem,
    loadInitialAsync: Boolean = true
) {
    private val fontsDir: Path = appSupportDir / CUSTOM_FONTS_DIR_NAME
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cacheLock = PlatformLock()
    private val diskMutex = Mutex()

    @Volatile
    private var cachedCustomPath: String = ""

    @Volatile
    private var cachedCustomFamily: FontFamily? = null

    private val _state = MutableStateFlow(loadInitialState())
    val state: StateFlow<ActiveFontState> = _state.asStateFlow()

    init {
        if (loadInitialAsync) {
            val initial = _state.value
            if (initial.choice == AppFontChoice.CUSTOM && initial.customFontPath.isNotBlank()) {
                loadCustomFontAsync(initial.customFontPath)
            }
        }
    }

    private fun loadInitialState(): ActiveFontState {
        val savedChoice = AppFontChoice.fromPrefKey(prefs.getString(KEY_APP_FONT_CHOICE, AppFontChoice.DEFAULT.prefKey))
        val savedCustomName = prefs.getString(KEY_CUSTOM_FONT_NAME, null).orEmpty()
        val savedCustomFile = prefs.getString(KEY_CUSTOM_FONT_FILE, null).orEmpty()
        val resolvedPath = if (savedCustomFile.isNotBlank()) {
            val path = fontsDir / savedCustomFile
            val exists = runCatching { fs.metadataOrNull(path)?.isRegularFile == true }.getOrDefault(false)
            if (exists) path.toString() else ""
        } else {
            ""
        }
        val effectiveChoice = if (savedChoice == AppFontChoice.CUSTOM && resolvedPath.isEmpty()) {
            prefs.edit {
                putString(KEY_APP_FONT_CHOICE, AppFontChoice.DEFAULT.prefKey)
                remove(KEY_CUSTOM_FONT_NAME)
                remove(KEY_CUSTOM_FONT_FILE)
            }
            AppFontChoice.DEFAULT
        } else {
            savedChoice
        }
        val resolvedFamily = if (effectiveChoice == AppFontChoice.CUSTOM) {
            FontFamily.SansSerif
        } else {
            resolveFamilyForChoice(effectiveChoice, null)
        }
        return ActiveFontState(
            choice = effectiveChoice,
            customFontName = if (resolvedPath.isNotEmpty()) savedCustomName.ifBlank { "Custom Font" } else "",
            customFontPath = resolvedPath,
            fontFamily = resolvedFamily
        )
    }

    private fun loadCustomFontAsync(targetPathStr: String) {
        val candidate = fontsDir / targetPathStr.substringAfterLast('/').substringAfterLast('\\')
        val resolvedPathStr = candidate.toString()
        ioScope.launch {
            diskMutex.withLock {
                currentCoroutineContext().ensureActive()
                val meta = runCatching { fs.metadataOrNull(candidate) }.getOrNull()
                val loaded = if (meta != null && meta.isRegularFile && (meta.size ?: 0L) in MIN_FONT_BYTES..MAX_FONT_BYTES) {
                    tryLoadFontFamily(candidate)
                } else {
                    null
                }
                if (loaded != null) {
                    cacheLock.withLock {
                        cachedCustomPath = resolvedPathStr
                        cachedCustomFamily = loaded
                    }
                    _state.update { current ->
                        if (current.choice == AppFontChoice.CUSTOM && current.customFontPath == resolvedPathStr) {
                            current.copy(fontFamily = loaded)
                        } else {
                            current
                        }
                    }
                } else {
                    cacheLock.withLock {
                        if (cachedCustomPath == resolvedPathStr) {
                            cachedCustomPath = ""
                            cachedCustomFamily = null
                        }
                    }
                    var resetChoicePref = false
                    _state.update { current ->
                        resetChoicePref = false
                        if (current.customFontPath == resolvedPathStr) {
                            if (current.choice == AppFontChoice.CUSTOM) {
                                resetChoicePref = true
                            }
                            current.copy(
                                choice = if (current.choice == AppFontChoice.CUSTOM) AppFontChoice.DEFAULT else current.choice,
                                customFontName = "",
                                customFontPath = "",
                                fontFamily = if (current.choice == AppFontChoice.CUSTOM) FontFamily.SansSerif else current.fontFamily
                            )
                        } else {
                            current
                        }
                    }
                    if (resetChoicePref) {
                        prefs.edit {
                            putString(KEY_APP_FONT_CHOICE, AppFontChoice.DEFAULT.prefKey)
                            remove(KEY_CUSTOM_FONT_NAME)
                            remove(KEY_CUSTOM_FONT_FILE)
                        }
                    }
                }
            }
        }
    }

    private fun resolveFamilyForChoice(choice: AppFontChoice, customFamily: FontFamily?): FontFamily {
        return when (choice) {
            AppFontChoice.DEFAULT -> FontFamily.SansSerif
            AppFontChoice.SERIF -> FontFamily.Serif
            AppFontChoice.MONOSPACE -> FontFamily.Monospace
            AppFontChoice.CUSTOM -> customFamily ?: FontFamily.SansSerif
        }
    }

    private fun tryLoadFontFamily(path: Path): FontFamily? {
        return try {
            val meta = fs.metadataOrNull(path) ?: return null
            val size = meta.size ?: return null
            if (!meta.isRegularFile || size !in MIN_FONT_BYTES..MAX_FONT_BYTES) return null
            if (!hasValidFontMagicHeader(fs, path)) return null
            val bytes = fs.read(path) { readByteArray() }
            PlatformCustomFontLoader.loadFontFamilyFromBytes(path.name, bytes)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
    }

    fun refresh() {
        val reloaded = loadInitialState()
        _state.value = reloaded
        if (reloaded.choice == AppFontChoice.CUSTOM && reloaded.customFontPath.isNotBlank()) {
            loadCustomFontAsync(reloaded.customFontPath)
        }
    }

    fun selectChoice(choice: AppFontChoice): Boolean {
        if (choice == AppFontChoice.CUSTOM) {
            val customPath = _state.value.customFontPath
            if (customPath.isBlank()) return false
            val cached = cacheLock.withLock {
                if (cachedCustomPath == customPath) cachedCustomFamily else null
            }
            prefs.edit { putString(KEY_APP_FONT_CHOICE, choice.prefKey) }
            if (cached != null) {
                _state.update { current ->
                    if (current.customFontPath.isBlank()) current else current.copy(choice = choice, fontFamily = cached)
                }
            } else {
                _state.update { current ->
                    if (current.customFontPath.isBlank()) current else current.copy(choice = choice)
                }
                loadCustomFontAsync(customPath)
            }
            return true
        }
        val family = resolveFamilyForChoice(choice, null)
        prefs.edit { putString(KEY_APP_FONT_CHOICE, choice.prefKey) }
        _state.update { current ->
            current.copy(choice = choice, fontFamily = family)
        }
        return true
    }

    suspend fun importCustomFontFromPath(
        sourcePath: Path,
        displayNameHint: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        diskMutex.withLock {
            try {
                currentCoroutineContext().ensureActive()
                if (!fs.exists(fontsDir)) {
                    fs.createDirectories(fontsDir)
                }
                val meta = fs.metadataOrNull(sourcePath)
                    ?: return@withLock Result.failure(IllegalArgumentException("Selected font file could not be opened."))
                if (!meta.isRegularFile) {
                    return@withLock Result.failure(IllegalArgumentException("Selected path is not a readable font file."))
                }
                val fileSize = meta.size ?: 0L
                if (fileSize > MAX_FONT_BYTES) {
                    return@withLock Result.failure(IllegalArgumentException("Font file exceeds the 32 MB safety limit."))
                }
                if (fileSize < MIN_FONT_BYTES || !hasValidFontMagicHeader(fs, sourcePath)) {
                    return@withLock Result.failure(IllegalArgumentException("Not a valid .ttf or .otf TrueType/OpenType font file."))
                }
                val bytes = fs.read(sourcePath) { readByteArray() }
                currentCoroutineContext().ensureActive()
                if (bytes.size.toLong() !in MIN_FONT_BYTES..MAX_FONT_BYTES || !hasValidFontMagicHeader(bytes)) {
                    return@withLock Result.failure(IllegalArgumentException("Not a valid .ttf or .otf TrueType/OpenType font file."))
                }

                val rawName = displayNameHint?.trim()?.takeIf { it.isNotBlank() } ?: sourcePath.name
                val lowerName = rawName.lowercase()
                val ext = when {
                    lowerName.endsWith(".otf") -> "otf"
                    lowerName.endsWith(".ttc") -> "ttc"
                    else -> "ttf"
                }
                val stamp = PlatformTime.currentTimeMillis()
                val finalFileName = "custom_font_$stamp.$ext"
                val finalPath = fontsDir / finalFileName
                val parsedFamily = PlatformCustomFontLoader.loadFontFamilyFromBytes(finalFileName, bytes)
                    ?: return@withLock Result.failure(IllegalArgumentException("Skia could not decode this font file."))

                currentCoroutineContext().ensureActive()
                try {
                    PlatformFs.atomicWriteBytes(finalPath, bytes)
                } catch (ce: CancellationException) {
                    runCatching { fs.delete(finalPath, mustExist = false) }
                    throw ce
                }

                val cleanLabel = rawName.substringBeforeLast('.').trim().ifBlank { "Custom Font" }
                fs.listOrNull(fontsDir).orEmpty().forEach { old ->
                    if (old.name != finalFileName) {
                        runCatching { fs.delete(old, mustExist = false) }
                    }
                }

                prefs.edit {
                    putString(KEY_APP_FONT_CHOICE, AppFontChoice.CUSTOM.prefKey)
                    putString(KEY_CUSTOM_FONT_NAME, cleanLabel)
                    putString(KEY_CUSTOM_FONT_FILE, finalFileName)
                }

                val finalPathStr = finalPath.toString()
                cacheLock.withLock {
                    cachedCustomPath = finalPathStr
                    cachedCustomFamily = parsedFamily
                }
                _state.update {
                    ActiveFontState(
                        choice = AppFontChoice.CUSTOM,
                        customFontName = cleanLabel,
                        customFontPath = finalPathStr,
                        fontFamily = parsedFamily
                    )
                }
                Result.success(cleanLabel)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Result.failure(t)
            }
        }
    }

    suspend fun resetToDefault() = withContext(Dispatchers.IO) {
        diskMutex.withLock {
            runSuspendCatching {
                fs.listOrNull(fontsDir).orEmpty().forEach { old ->
                    runCatching { fs.delete(old, mustExist = false) }
                }
            }
            prefs.edit {
                putString(KEY_APP_FONT_CHOICE, AppFontChoice.DEFAULT.prefKey)
                remove(KEY_CUSTOM_FONT_NAME)
                remove(KEY_CUSTOM_FONT_FILE)
            }
            cacheLock.withLock {
                cachedCustomPath = ""
                cachedCustomFamily = null
            }
            _state.update {
                ActiveFontState(
                    choice = AppFontChoice.DEFAULT,
                    customFontName = "",
                    customFontPath = "",
                    fontFamily = FontFamily.SansSerif
                )
            }
        }
    }

    companion object {
        private const val CUSTOM_FONTS_DIR_NAME = "meta_custom_fonts"
        const val KEY_APP_FONT_CHOICE = "meta_app_font_choice"
        const val KEY_CUSTOM_FONT_NAME = "meta_custom_font_name"
        const val KEY_CUSTOM_FONT_FILE = "meta_custom_font_file"
        private const val MIN_FONT_BYTES = 64L
        private const val MAX_FONT_BYTES = 32L * 1024L * 1024L

        fun hasValidFontMagicHeader(bytes: ByteArray): Boolean {
            if (bytes.size < 12) return false
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            val b2 = bytes[2].toInt() and 0xFF
            val b3 = bytes[3].toInt() and 0xFF
            val magic = (b0 shl 24) or (b1 shl 16) or (b2 shl 8) or b3
            return magic == 0x00010000 ||
                magic == 0x4F54544F ||
                magic == 0x74727565 ||
                magic == 0x74746366
        }

        fun hasValidFontMagicHeader(fs: FileSystem, path: Path): Boolean {
            return try {
                val meta = fs.metadataOrNull(path) ?: return false
                if (!meta.isRegularFile || (meta.size ?: 0L) < 12L) return false
                val header = ByteArray(12)
                val readCount = fs.openReadOnly(path).use { handle ->
                    handle.read(0L, header, 0, 12)
                }
                if (readCount < 12) return false
                hasValidFontMagicHeader(header)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                false
            }
        }
    }
}
