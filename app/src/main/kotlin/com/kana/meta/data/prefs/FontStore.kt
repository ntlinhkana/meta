package com.kana.meta.data.prefs

import android.content.Context
import android.database.Cursor
import android.graphics.Typeface as AndroidTypeface
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.Typeface
import androidx.core.content.edit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale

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
)

class FontStore(private val appContext: Context) {
    private val prefs = appContext.getSharedPreferences(SettingsStore.PREFS_NAME, Context.MODE_PRIVATE)
    private val fontsDir = File(appContext.filesDir, CUSTOM_FONTS_DIR_NAME)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cacheLock = Any()
    private val diskMutex = Mutex()

    @Volatile
    private var cachedCustomPath: String = ""

    @Volatile
    private var cachedCustomFamily: FontFamily? = null

    private val _state = MutableStateFlow(loadInitialState())
    val state: StateFlow<ActiveFontState> = _state.asStateFlow()

    init {
        val initial = _state.value
        if (initial.choice == AppFontChoice.CUSTOM && initial.customFontPath.isNotBlank()) {
            loadCustomFontAsync(File(initial.customFontPath))
        }
    }

    private fun loadInitialState(): ActiveFontState {
        val savedChoice = AppFontChoice.fromPrefKey(
            try {
                prefs.getString(KEY_APP_FONT_CHOICE, AppFontChoice.DEFAULT.prefKey)
            } catch (_: ClassCastException) {
                AppFontChoice.DEFAULT.prefKey
            }
        )
        val savedCustomName = try {
            prefs.getString(KEY_CUSTOM_FONT_NAME, null).orEmpty()
        } catch (_: ClassCastException) {
            ""
        }
        val savedCustomFile = try {
            prefs.getString(KEY_CUSTOM_FONT_FILE, null).orEmpty()
        } catch (_: ClassCastException) {
            ""
        }
        val safeCustomFileName = savedCustomFile.trim()
            .takeIf { it.isNotEmpty() && !it.contains('/') && !it.contains('\\') && !it.contains("..") }
            ?.let { File(it).name }
            ?.takeIf { it.isNotEmpty() && it != "." && it != ".." }
            .orEmpty()
        val candidatePath = if (safeCustomFileName.isNotEmpty()) {
            File(fontsDir, safeCustomFileName).absolutePath
        } else {
            ""
        }
        val effectiveChoice = if (savedChoice == AppFontChoice.CUSTOM && candidatePath.isEmpty()) {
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
            customFontName = if (candidatePath.isNotEmpty()) savedCustomName.ifBlank { "Custom Font" } else "",
            customFontPath = candidatePath,
            fontFamily = resolvedFamily
        )
    }

    private fun loadCustomFontAsync(candidate: File) {
        val targetPath = candidate.absolutePath
        ioScope.launch {
            val loaded = diskMutex.withLock {
                if (candidate.isFile && candidate.length() in MIN_FONT_BYTES..MAX_FONT_BYTES) {
                    tryLoadFontFamily(candidate)
                } else {
                    null
                }
            }
            if (loaded != null) {
                synchronized(cacheLock) {
                    cachedCustomPath = targetPath
                    cachedCustomFamily = loaded
                }
                _state.update { current ->
                    if (current.choice == AppFontChoice.CUSTOM && current.customFontPath == targetPath) {
                        current.copy(fontFamily = loaded)
                    } else {
                        current
                    }
                }
            } else {
                synchronized(cacheLock) {
                    if (cachedCustomPath == targetPath) {
                        cachedCustomPath = ""
                        cachedCustomFamily = null
                    }
                }
                var shouldResetChoicePref = false
                _state.update { current ->
                    if (current.customFontPath == targetPath) {
                        shouldResetChoicePref = current.choice == AppFontChoice.CUSTOM
                        current.copy(
                            choice = if (current.choice == AppFontChoice.CUSTOM) AppFontChoice.DEFAULT else current.choice,
                            customFontName = "",
                            customFontPath = "",
                            fontFamily = if (current.choice == AppFontChoice.CUSTOM) FontFamily.SansSerif else current.fontFamily
                        )
                    } else {
                        shouldResetChoicePref = false
                        current
                    }
                }
                if (shouldResetChoicePref) {
                    prefs.edit { putString(KEY_APP_FONT_CHOICE, AppFontChoice.DEFAULT.prefKey) }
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

    private fun tryLoadFontFamily(file: File): FontFamily? {
        return try {
            if (!hasValidFontMagicHeader(file)) return null
            val tf = AndroidTypeface.createFromFile(file) ?: return null
            FontFamily(Typeface(tf))
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            null
        }
    }

    fun selectChoice(choice: AppFontChoice): Boolean {
        if (choice == AppFontChoice.CUSTOM) {
            var applied = false
            var pathToLoad: String? = null
            _state.update { current ->
                if (current.customFontPath.isBlank()) {
                    applied = false
                    pathToLoad = null
                    current
                } else {
                    applied = true
                    val cached = synchronized(cacheLock) {
                        if (cachedCustomPath == current.customFontPath) cachedCustomFamily else null
                    }
                    if (cached != null) {
                        pathToLoad = null
                        current.copy(
                            choice = choice,
                            fontFamily = cached
                        )
                    } else {
                        pathToLoad = current.customFontPath
                        current.copy(choice = choice)
                    }
                }
            }
            if (!applied) return false
            prefs.edit { putString(KEY_APP_FONT_CHOICE, choice.prefKey) }
            pathToLoad?.let { loadCustomFontAsync(File(it)) }
            return true
        }
        val family = resolveFamilyForChoice(choice, null)
        prefs.edit { putString(KEY_APP_FONT_CHOICE, choice.prefKey) }
        _state.update { current ->
            current.copy(
                choice = choice,
                fontFamily = family
            )
        }
        return true
    }

    suspend fun importCustomFontFromUri(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        diskMutex.withLock {
            try {
                if (!fontsDir.exists() && !fontsDir.mkdirs()) {
                    return@withLock Result.failure(IOException("Could not create internal font folder."))
                }

                val displayName = resolveDisplayName(uri)
                val lowerName = displayName.lowercase(Locale.ROOT)
                val ext = when {
                    lowerName.endsWith(".otf") -> "otf"
                    lowerName.endsWith(".ttc") -> "ttc"
                    else -> "ttf"
                }

                val stamp = System.currentTimeMillis()
                val tmpFile = File(fontsDir, "import_$stamp.tmp")
                val finalFileName = "custom_font_$stamp.$ext"
                val finalFile = File(fontsDir, finalFileName)

                val parsedFamily = try {
                    var totalWritten = 0L
                    val input = appContext.contentResolver.openInputStream(uri)
                        ?: return@withLock Result.failure(IOException("Selected font file could not be opened."))

                    input.use { stream ->
                        FileOutputStream(tmpFile).use { out ->
                            val buffer = ByteArray(16 * 1024)
                            while (true) {
                                ensureActive()
                                val read = stream.read(buffer)
                                if (read < 0) break
                                totalWritten += read
                                if (totalWritten > MAX_FONT_BYTES) {
                                    out.close()
                                    runCatching { tmpFile.delete() }
                                    return@withLock Result.failure(
                                        IllegalArgumentException("Font file exceeds the 32 MB safety limit.")
                                    )
                                }
                                out.write(buffer, 0, read)
                            }
                            out.fd.sync()
                        }
                    }

                    if (totalWritten < MIN_FONT_BYTES || !hasValidFontMagicHeader(tmpFile)) {
                        runCatching { tmpFile.delete() }
                        return@withLock Result.failure(
                            IllegalArgumentException("Not a valid .ttf or .otf TrueType/OpenType font file.")
                        )
                    }

                    if (!tmpFile.renameTo(finalFile)) {
                        try {
                            tmpFile.copyTo(finalFile, overwrite = true)
                        } catch (t: Throwable) {
                            runCatching { finalFile.delete() }
                            throw t
                        } finally {
                            runCatching { tmpFile.delete() }
                        }
                    }

                    val family = tryLoadFontFamily(finalFile)
                    if (family == null) {
                        runCatching { finalFile.delete() }
                        return@withLock Result.failure(
                            IllegalArgumentException("Android could not decode this font file.")
                        )
                    }
                    family
                } catch (t: Throwable) {
                    runCatching { tmpFile.delete() }
                    runCatching { finalFile.delete() }
                    throw t
                }

                val cleanLabel = displayName
                    .substringBeforeLast('.')
                    .trim()
                    .ifBlank { "Custom Font" }

                fontsDir.listFiles()?.forEach { old ->
                    if (old.isFile && old.name != finalFileName) {
                        old.delete()
                    }
                }

                prefs.edit {
                    putString(KEY_APP_FONT_CHOICE, AppFontChoice.CUSTOM.prefKey)
                    putString(KEY_CUSTOM_FONT_NAME, cleanLabel)
                    putString(KEY_CUSTOM_FONT_FILE, finalFileName)
                }

                synchronized(cacheLock) {
                    cachedCustomPath = finalFile.absolutePath
                    cachedCustomFamily = parsedFamily
                }

                _state.update {
                    ActiveFontState(
                        choice = AppFontChoice.CUSTOM,
                        customFontName = cleanLabel,
                        customFontPath = finalFile.absolutePath,
                        fontFamily = parsedFamily
                    )
                }
                Result.success(cleanLabel)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: SecurityException) {
                Result.failure(SecurityException("Storage permission denied while reading font file."))
            } catch (t: Throwable) {
                Result.failure(t)
            }
        }
    }

    suspend fun resetToDefault() = withContext(Dispatchers.IO) {
        diskMutex.withLock {
            try {
                fontsDir.listFiles()?.forEach { it.delete() }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
            }
            prefs.edit {
                putString(KEY_APP_FONT_CHOICE, AppFontChoice.DEFAULT.prefKey)
                remove(KEY_CUSTOM_FONT_NAME)
                remove(KEY_CUSTOM_FONT_FILE)
            }
            synchronized(cacheLock) {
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

    private fun resolveDisplayName(uri: Uri): String {
        var cursor: Cursor? = null
        try {
            cursor = appContext.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )
            if (cursor != null && cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    val name = cursor.getString(idx)
                    if (!name.isNullOrBlank()) return name
                }
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
        } finally {
            try {
                cursor?.close()
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "CustomFont.ttf"
    }

    companion object {
        private const val CUSTOM_FONTS_DIR_NAME = "meta_custom_fonts"
        const val KEY_APP_FONT_CHOICE = "meta_app_font_choice"
        const val KEY_CUSTOM_FONT_NAME = "meta_custom_font_name"
        const val KEY_CUSTOM_FONT_FILE = "meta_custom_font_file"
        private const val MIN_FONT_BYTES = 64L
        private const val MAX_FONT_BYTES = 32L * 1024L * 1024L

        fun hasValidFontMagicHeader(file: File): Boolean {
            if (!file.isFile || file.length() < 12L) return false
            val header = ByteArray(4)
            val readCount = try {
                file.inputStream().use { it.read(header) }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                -1
            }
            if (readCount < 4) return false
            val b0 = header[0].toInt() and 0xFF
            val b1 = header[1].toInt() and 0xFF
            val b2 = header[2].toInt() and 0xFF
            val b3 = header[3].toInt() and 0xFF
            val magic = (b0 shl 24) or (b1 shl 16) or (b2 shl 8) or b3
            return magic == 0x00010000 ||
                magic == 0x4F54544F ||
                magic == 0x74727565 ||
                magic == 0x74746366
        }
    }
}
