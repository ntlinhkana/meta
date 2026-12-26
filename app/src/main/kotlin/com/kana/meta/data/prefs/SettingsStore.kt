package com.kana.meta.data.prefs

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import java.util.Locale
import androidx.compose.runtime.Immutable
import androidx.core.content.edit
import com.kana.meta.core.model.DataUsageType
import com.kana.meta.core.model.ImageCacheTtlOption
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.LocalSortConfig
import com.kana.meta.core.model.MaxImageCacheSizeOption
import com.kana.meta.core.model.ReadingMode
import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.ThemeMode
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.CustomProxyType
import com.kana.meta.core.policy.CustomTapZoneAction
import com.kana.meta.core.policy.CustomTapZoneConfig
import com.kana.meta.core.policy.CustomUpstreamProxyConfig
import com.kana.meta.core.policy.DisplayAdjustmentParams
import com.kana.meta.core.policy.DohProvider
import com.kana.meta.core.policy.IspBypassMode
import com.kana.meta.core.policy.LibraryDisplayMode
import com.kana.meta.core.policy.LibraryGroupBy
import com.kana.meta.core.policy.LauncherIconPreset
import com.kana.meta.core.policy.OnboardingDefaults
import com.kana.meta.core.policy.ReaderBackgroundMode
import com.kana.meta.core.policy.ReaderColorPreset
import com.kana.meta.core.policy.ReaderSpreadMode
import com.kana.meta.core.policy.ReaderTapInvertMode
import com.kana.meta.core.policy.ReaderTapZoneLayout
import com.kana.meta.core.policy.ReaderVisualPolicy
import com.kana.meta.core.policy.SavedImageConfig
import com.kana.meta.core.policy.ThemePolicy
import com.kana.meta.core.util.UrlUtils
import com.kana.meta.data.archive.GalleryDownloadFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File

enum class AutoBackupFrequency(val storageKey: Int, val label: String, val intervalHours: Long) {
    OFF(0, "Off", 0L),
    DAILY(1, "Daily", 24L),
    WEEKLY(2, "Weekly", 168L);

    companion object {
        fun fromStorageKey(key: Int): AutoBackupFrequency {
            return entries.firstOrNull { it.storageKey == key } ?: OFF
        }
    }
}

enum class PinLockGracePeriod(val storageKey: Int, val displayLabel: String, val durationMs: Long) {
    IMMEDIATELY(0, "Immediately", 0L),
    SECONDS_30(1, "30 seconds", 30_000L),
    MINUTE_1(2, "1 minute", 60_000L),
    MINUTES_5(3, "5 minutes", 300_000L),
    ON_SCREEN_OFF(4, "On screen off", -1L);

    companion object {
        fun fromStorageKey(key: Int): PinLockGracePeriod {
            return entries.firstOrNull { it.storageKey == key } ?: SECONDS_30
        }
    }
}

@Immutable
data class MetaSettingsSnapshot(
    val themeMode: ThemeMode,
    val lastDarkThemePref: String,
    val onboardingCompleted: Boolean,
    val defaultSortType: SortType,
    val feedLanguage: Language,
    val titleType: TitleType,
    val readingMode: ReadingMode,
    val useRtl: Boolean,
    val detailPreviewColumns: Int,
    val defaultZoomPercent: Int,
    val offscreenLimit: Int,
    val zoomOneColumn: Boolean,
    val volumeOverride: Boolean,
    val volumeSide: Boolean,
    val disableLock: Boolean,
    val edgeTapZones: Boolean,
    val showTitles: Boolean,
    val keepSearchHistory: Boolean,
    val exactTagMatch: Boolean,
    val removeAvoidedGalleries: Boolean,
    val ignoreOtherTagsOnClick: Boolean,
    val useAccountTags: Boolean,
    val favoriteTagLimit: Int,
    val maxHistorySize: Int,
    val historyUnlimited: Boolean,
    val infiniteScrollHome: Boolean,
    val infiniteScrollFavorite: Boolean,
    val colPortMain: Int,
    val colLandMain: Int,
    val colPortDownload: Int,
    val colLandDownload: Int,
    val colPortFavorite: Int,
    val colLandFavorite: Int,
    val colPortHistory: Int,
    val colLandHistory: Int,
    val colPortStatus: Int,
    val colLandStatus: Int,
    val wifiUsage: DataUsageType,
    val mobileUsage: DataUsageType,
    val maxNotifications: Int,
    val hideMultitasking: Boolean,
    val hasCredentialsLock: Boolean,
    val fakeCalculatorIcon: Boolean,
    val appLanguageTag: String,
    val savePath: String,
    val savedImageMode: SavedImageConfig.Destination,
    val savedImageTreeUri: String?,
    val savedImageTreeLabel: String,
    val localSortConfig: LocalSortConfig,
    val favoriteSyncBaselineReady: Boolean,
    val siteMirror: String,
    val lastVersion: String,
    val lastSyncMillis: Long,
    val lastTagsVersion: Int,
    val maxKnownId: Int,
    val checkUpdateOnStartup: Boolean,
    val receiveBetaUpdates: Boolean,
    val readerTapZoneLayout: ReaderTapZoneLayout = ReaderTapZoneLayout.RIGHT_AND_LEFT,
    val readerTapInvertMode: ReaderTapInvertMode = ReaderTapInvertMode.NONE,
    val readerNavigateToPan: Boolean = true,
    val readerAutoCropBorders: Boolean = false,
    val readerSpreadMode: ReaderSpreadMode = ReaderSpreadMode.SINGLE,
    val readerSpreadCoverSingle: Boolean = true,
    val readerBackgroundMode: ReaderBackgroundMode = ReaderBackgroundMode.THEME,
    val readerColorPreset: ReaderColorPreset = ReaderColorPreset.OFF,
    val readerCustomFilterArgb: Int = ReaderVisualPolicy.DEFAULT_CUSTOM_FILTER_ARGB,
    val readerBrightnessLevel: Int = 0,
    val readerContrast: Int = 0,
    val readerSaturation: Int = 0,
    val readerWarmth: Int = 0,
    val readerBleedCutout: Boolean = true,
    val readerAutoWebtoonDetect: Boolean = true,
    val readerAutoScrollSpeedDp: Int = 95,
    val downloadFormat: GalleryDownloadFormat = GalleryDownloadFormat.FOLDER,
    val externalArchivesPath: String = "",
    val rememberLastTabOnLaunch: Boolean = false,
    val lastActiveTabOrdinal: Int = 0,
    val continueRailCollapsed: Boolean = false,
    val libraryDisplayMode: LibraryDisplayMode = LibraryDisplayMode.COMFORTABLE,
    val libraryGroupBy: LibraryGroupBy = LibraryGroupBy.NONE,
    val lastReadGalleryId: Int = 0,
    val lastReadLocalPath: String = "",
    val collapsedLibraryGroupKeys: Set<String> = emptySet(),
    val autoBackupFrequency: AutoBackupFrequency = AutoBackupFrequency.OFF,
    val lastAutoBackupMillis: Long = 0L,
    val launcherIconPreset: LauncherIconPreset = LauncherIconPreset.DEFAULT,
    val preloadFullChapterOnCellular: Boolean = false,
    val recordDetailViewsInHistory: Boolean = true,
    val readerConfirmExitOnBack: Boolean = true,
    val volumeYieldToPlayingMedia: Boolean = true,
    val readerLeftHandedControls: Boolean = false,
    val pinLockGracePeriod: PinLockGracePeriod = PinLockGracePeriod.SECONDS_30,
    val slideToUnlockEnabled: Boolean = true,
    val reduceMotion: Boolean = false,
    val dismissedOtaVersionCode: Int = -1,
    val dismissedOtaCommitSha: String = "",
    val ispBypassEnabled: Boolean = false,
    val ispBypassUserExplicitOptOut: Boolean = false,
    val ispBypassMode: IspBypassMode = IspBypassMode.AUTO,
    val ispBypassAutoResolvedMode: IspBypassMode = IspBypassMode.TLS_RECORD_SPLIT,
    val ispBypassWifiMode: IspBypassMode = IspBypassMode.AUTO,
    val ispBypassWifiAutoResolvedMode: IspBypassMode = IspBypassMode.TLS_RECORD_SPLIT,
    val ispBypassCellularMode: IspBypassMode = IspBypassMode.AUTO,
    val ispBypassCellularAutoResolvedMode: IspBypassMode = IspBypassMode.TLS_RECORD_SPLIT,
    val dohProvider: DohProvider = DohProvider.CLOUDFLARE,
    val customProxyType: CustomProxyType = CustomProxyType.NONE,
    val customProxyHost: String = "",
    val customProxyPort: Int = 0,
    val customProxyUsername: String = "",
    val customProxyPassword: String = "",
    val imageCacheTtl: ImageCacheTtlOption = ImageCacheTtlOption.TWO_HOURS,
    val maxImageCacheSize: MaxImageCacheSizeOption = MaxImageCacheSizeOption.MB_640,
    val readerEnableZoom: Boolean = SettingsStore.DEFAULT_ENABLE_READER_ZOOM,
    val readerCenterTapHudToggle: Boolean = SettingsStore.DEFAULT_ENABLE_CENTER_TAP_HUD_TOGGLE,
    val readerSeenHudPillHint: Boolean = false,
    val readerCustomTapZoneConfig: CustomTapZoneConfig = CustomTapZoneConfig.DEFAULT
) {
    val customProxyConfig: CustomUpstreamProxyConfig
        get() = CustomUpstreamProxyConfig(
            type = customProxyType,
            host = customProxyHost,
            port = customProxyPort,
            username = customProxyUsername,
            password = customProxyPassword
        )
    fun configuredBypassModeFor(isCellular: Boolean): IspBypassMode {
        return if (isCellular) ispBypassCellularMode else ispBypassWifiMode
    }

    fun autoResolvedBypassModeFor(isCellular: Boolean): IspBypassMode {
        return if (isCellular) ispBypassCellularAutoResolvedMode else ispBypassWifiAutoResolvedMode
    }

    fun effectiveBypassModeFor(isCellular: Boolean): IspBypassMode {
        return com.kana.meta.core.policy.IspBypassPolicy.resolveEffectiveMode(
            configuredMode = configuredBypassModeFor(isCellular),
            autoResolvedMode = autoResolvedBypassModeFor(isCellular)
        )
    }
    val effectiveHistoryCap: Int
        get() = if (historyUnlimited) 0 else maxHistorySize.coerceAtLeast(1)

    val isCalculatorDisguiseActive: Boolean
        get() = fakeCalculatorIcon || launcherIconPreset == LauncherIconPreset.CALCULATOR

    val readerDisplayParams: DisplayAdjustmentParams
        get() = DisplayAdjustmentParams(
            colorPreset = readerColorPreset,
            customFilterArgb = readerCustomFilterArgb,
            brightnessLevel = readerBrightnessLevel,
            contrast = readerContrast,
            saturation = readerSaturation,
            warmth = readerWarmth,
            backgroundMode = readerBackgroundMode
        )
}

class SettingsStore(private val appContext: Context) {
    val prefs: SharedPreferences = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val proxyAuthPrefs: SharedPreferences = appContext.getSharedPreferences("Auth", Context.MODE_PRIVATE)

    @Volatile
    private var cachedExternalFilesRoot: String? = null

    init {
        migrateLegacyProxyCredentialsIfNeeded()
    }

    private val _state = MutableStateFlow(readSnapshot(probeDisk = false))
    val state: StateFlow<MetaSettingsSnapshot> = _state.asStateFlow()

    val current: MetaSettingsSnapshot
        get() = _state.value

    init {
        UrlUtils.configuredMirror = sanitizeSiteMirror(_state.value.siteMirror)
    }

    private fun migrateLegacyProxyCredentialsIfNeeded() {
        val legacyUser = getStringSafe(KEY_CUSTOM_PROXY_USERNAME, null)
        val legacyPass = getStringSafe(KEY_CUSTOM_PROXY_PASSWORD, null)
        if (legacyUser != null || legacyPass != null) {
            proxyAuthPrefs.edit {
                if (!legacyUser.isNullOrEmpty() && proxyAuthPrefs.getString(KEY_CUSTOM_PROXY_USERNAME, null).isNullOrEmpty()) {
                    putString(KEY_CUSTOM_PROXY_USERNAME, legacyUser)
                }
                if (!legacyPass.isNullOrEmpty() && proxyAuthPrefs.getString(KEY_CUSTOM_PROXY_PASSWORD, null).isNullOrEmpty()) {
                    putString(KEY_CUSTOM_PROXY_PASSWORD, legacyPass)
                }
            }
            prefs.edit {
                remove(KEY_CUSTOM_PROXY_USERNAME)
                remove(KEY_CUSTOM_PROXY_PASSWORD)
            }
        }
    }

    private fun sanitizeSiteMirror(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.equals(UrlUtils.ORIGINAL_HOST, ignoreCase = true)) {
            return UrlUtils.ORIGINAL_HOST
        }
        val valid = trimmed.length <= 253 &&
            !trimmed.startsWith('.') &&
            !trimmed.endsWith('.') &&
            trimmed.all { ch ->
                (ch in 'a'..'z') || (ch in 'A'..'Z') || (ch in '0'..'9') || ch == '.' || ch == '-'
            }
        return if (valid) trimmed.lowercase(Locale.ROOT) else UrlUtils.ORIGINAL_HOST
    }

    fun refresh() {
        migrateLegacyProxyCredentialsIfNeeded()
        val snap = readSnapshot(probeDisk = true)
        UrlUtils.configuredMirror = sanitizeSiteMirror(snap.siteMirror)
        _state.value = snap
    }

    fun rawConfiguredSavePath(): String? {
        return getStringSafe(KEY_SAVE_PATH, null)?.trim()?.takeIf { it.isNotEmpty() }
    }

    suspend fun reconcileStorageRootAsync(maxAttempts: Int = 8): Boolean = withContext(Dispatchers.IO) {
        val attempts = maxAttempts.coerceIn(1, 12)
        var resolvedExt = cachedExternalFilesRoot
        if (resolvedExt.isNullOrBlank()) {
            for (attempt in 0 until attempts) {
                val probed = runCatching { appContext.getExternalFilesDir(null)?.absolutePath }.getOrNull()
                if (!probed.isNullOrBlank()) {
                    resolvedExt = probed
                    cachedExternalFilesRoot = probed
                    break
                }
                if (attempt < attempts - 1) {
                    delay(100L)
                }
            }
        }

        val rawSavePath = rawConfiguredSavePath()
        var rawReadable = false
        if (rawSavePath != null) {
            val checkAttempts = minOf(attempts, 5)
            for (attempt in 0 until checkAttempts) {
                rawReadable = runCatching {
                    File(rawSavePath).let { it.exists() && it.canRead() }
                }.getOrDefault(false)
                if (rawReadable || attempt == checkAttempts - 1) {
                    break
                }
                delay(100L)
            }
        }

        val defaultRoot = resolvedExt ?: appContext.filesDir.absolutePath
        val nextSavePath = OnboardingDefaults.resolveSafeSavePath(
            savedPath = rawSavePath,
            currentPackageName = appContext.packageName,
            defaultPackageRoot = defaultRoot,
            isSavedPathReadable = rawReadable
        )
        val previousSavePath = _state.value.savePath
        if (nextSavePath != previousSavePath) {
            _state.update { it.copy(savePath = nextSavePath) }
            true
        } else {
            false
        }
    }

    fun hasExplicitOnboardingKey(): Boolean = prefs.contains(KEY_ONBOARDING_COMPLETED)

    fun hasLastVersion(): Boolean = prefs.contains(KEY_LAST_VERSION)

    fun setThemeMode(mode: ThemeMode) {
        val nextLastDark = ThemePolicy.resolveNextLastDarkPref(mode, current.lastDarkThemePref)
        if (current.themeMode == mode && current.lastDarkThemePref == nextLastDark) return
        prefs.edit {
            putString(KEY_THEME_SELECT, mode.prefValue)
            putBoolean(KEY_BLACK_THEME, ThemePolicy.toBlackThemeFlag(mode))
            putString(KEY_LAST_DARK_THEME, nextLastDark)
        }
        _state.update { it.copy(themeMode = mode, lastDarkThemePref = nextLastDark) }
    }

    fun toggleDarkLightMode(): ThemeMode {
        val target = ThemePolicy.resolveCycleNextMode(current.themeMode)
        setThemeMode(target)
        return target
    }

    fun setOnboardingCompleted(completed: Boolean) {
        if (current.onboardingCompleted == completed && prefs.contains(KEY_ONBOARDING_COMPLETED)) return
        prefs.edit { putBoolean(KEY_ONBOARDING_COMPLETED, completed) }
        _state.update { it.copy(onboardingCompleted = completed) }
    }

    fun setDefaultSortType(sort: SortType) {
        if (current.defaultSortType == sort) return
        prefs.edit {
            putString(KEY_DEFAULT_SORT_TYPE, sort.prefValue)
            putInt(KEY_IS_BY_POPULAR, sort.ordinal)
        }
        _state.update { it.copy(defaultSortType = sort) }
    }

    fun setFeedLanguage(language: Language) {
        val normalized = if (language == Language.UNKNOWN) Language.ALL else language
        if (current.feedLanguage == normalized) return
        prefs.edit {
            putString(KEY_FEED_LANGUAGE, normalized.name)
            putInt(KEY_ONLY_LANGUAGE, normalized.ordinal)
        }
        _state.update { it.copy(feedLanguage = normalized) }
    }

    fun setTitleType(titleType: TitleType) {
        if (current.titleType == titleType) return
        prefs.edit { putString(KEY_TITLE_TYPE, titleType.prefValue) }
        _state.update { it.copy(titleType = titleType) }
    }

    fun setAutoBackupFrequency(freq: AutoBackupFrequency) {
        if (current.autoBackupFrequency == freq) return
        prefs.edit { putInt(KEY_AUTO_BACKUP_FREQ, freq.storageKey) }
        _state.update { it.copy(autoBackupFrequency = freq) }
    }

    fun setLastAutoBackupMillis(epochMs: Long) {
        if (current.lastAutoBackupMillis == epochMs) return
        prefs.edit { putLong(KEY_LAST_AUTO_BACKUP_MS, epochMs) }
        _state.update { it.copy(lastAutoBackupMillis = epochMs) }
    }

    fun setPreloadFullChapterOnCellular(enabled: Boolean) {
        if (current.preloadFullChapterOnCellular == enabled) return
        prefs.edit { putBoolean(KEY_PRELOAD_FULL_CELLULAR, enabled) }
        _state.update { it.copy(preloadFullChapterOnCellular = enabled) }
    }

    fun setRecordDetailViewsInHistory(enabled: Boolean) {
        if (current.recordDetailViewsInHistory == enabled) return
        prefs.edit { putBoolean(KEY_RECORD_DETAIL_IN_HISTORY, enabled) }
        _state.update { it.copy(recordDetailViewsInHistory = enabled) }
    }

    fun setReaderConfirmExitOnBack(enabled: Boolean) {
        if (current.readerConfirmExitOnBack == enabled) return
        prefs.edit { putBoolean(KEY_READER_CONFIRM_EXIT_BACK, enabled) }
        _state.update { it.copy(readerConfirmExitOnBack = enabled) }
    }

    fun setVolumeYieldToPlayingMedia(enabled: Boolean) {
        if (current.volumeYieldToPlayingMedia == enabled) return
        prefs.edit { putBoolean(KEY_VOLUME_YIELD_MEDIA, enabled) }
        _state.update { it.copy(volumeYieldToPlayingMedia = enabled) }
    }

    fun setReaderLeftHandedControls(enabled: Boolean) {
        if (current.readerLeftHandedControls == enabled) return
        prefs.edit { putBoolean(KEY_READER_LEFT_HANDED, enabled) }
        _state.update { it.copy(readerLeftHandedControls = enabled) }
    }

    fun setReaderEnableZoom(enabled: Boolean) {
        if (current.readerEnableZoom == enabled) return
        prefs.edit { putBoolean(KEY_READER_ENABLE_ZOOM, enabled) }
        _state.update { it.copy(readerEnableZoom = enabled) }
    }

    fun setReaderCenterTapHudToggle(enabled: Boolean) {
        if (current.readerCenterTapHudToggle == enabled) return
        prefs.edit { putBoolean(KEY_READER_CENTER_TAP_HUD, enabled) }
        _state.update { it.copy(readerCenterTapHudToggle = enabled) }
    }

    fun markSeenHudPillHint() {
        if (current.readerSeenHudPillHint) return
        prefs.edit { putBoolean(KEY_SEEN_HUD_PILL_HINT, true) }
        _state.update { it.copy(readerSeenHudPillHint = true) }
    }

    fun setReaderCustomTapZoneConfig(config: CustomTapZoneConfig) {
        val norm = config.normalized()
        if (current.readerCustomTapZoneConfig == norm) return
        prefs.edit {
            putInt(KEY_READER_CUSTOM_TAP_LEFT_PCT, norm.leftPercent)
            putInt(KEY_READER_CUSTOM_TAP_RIGHT_PCT, norm.rightPercent)
            putInt(KEY_READER_CUSTOM_TAP_LEFT_ACT, norm.leftAction.storageKey)
            putInt(KEY_READER_CUSTOM_TAP_CENTER_ACT, norm.centerAction.storageKey)
            putInt(KEY_READER_CUSTOM_TAP_RIGHT_ACT, norm.rightAction.storageKey)
        }
        _state.update { it.copy(readerCustomTapZoneConfig = norm) }
    }

    fun resetReaderCustomTapZoneConfig() {
        setReaderCustomTapZoneConfig(CustomTapZoneConfig.DEFAULT)
    }

    fun setReadingMode(mode: ReadingMode) {
        if (current.readingMode == mode) return
        prefs.edit { putInt(KEY_ZOOM_SCROLL_TYPE, mode.prefValue) }
        _state.update { it.copy(readingMode = mode) }
    }

    fun setUseRtl(rtl: Boolean) {
        if (current.useRtl == rtl) return
        prefs.edit { putBoolean(KEY_USE_RTL, rtl) }
        _state.update { it.copy(useRtl = rtl) }
    }

    fun setDetailPreviewColumns(columns: Int) {
        val clamped = OnboardingDefaults.clampColumnCount(columns)
        if (current.detailPreviewColumns == clamped) return
        prefs.edit { putInt(KEY_COLUMN_COUNT, clamped) }
        _state.update { it.copy(detailPreviewColumns = clamped) }
    }

    fun setDefaultZoomPercent(percent: Int) {
        val clamped = percent.coerceIn(100, 400)
        if (current.defaultZoomPercent == clamped) return
        prefs.edit { putInt(KEY_DEFAULT_ZOOM, clamped) }
        _state.update { it.copy(defaultZoomPercent = clamped) }
    }

    fun setOffscreenLimit(limit: Int) {
        val clamped = limit.coerceIn(1, 20)
        if (current.offscreenLimit == clamped) return
        prefs.edit { putInt(KEY_OFFSCREEN_LIMIT, clamped) }
        _state.update { it.copy(offscreenLimit = clamped) }
    }

    fun setZoomOneColumn(enabled: Boolean) {
        if (current.zoomOneColumn == enabled) return
        prefs.edit { putBoolean(KEY_ZOOM_ONE_COLUMN, enabled) }
        _state.update { it.copy(zoomOneColumn = enabled) }
    }

    fun setVolumeOverride(enabled: Boolean) {
        if (current.volumeOverride == enabled) return
        prefs.edit { putBoolean(KEY_VOLUME_OVERRIDE, enabled) }
        _state.update { it.copy(volumeOverride = enabled) }
    }

    fun flipVolumeSide(): Boolean {
        val next = !current.volumeSide
        prefs.edit { putBoolean(KEY_VOLUME_SIDE, next) }
        _state.update { it.copy(volumeSide = next) }
        return next
    }

    fun setDisableLock(enabled: Boolean) {
        if (current.disableLock == enabled) return
        prefs.edit { putBoolean(KEY_DISABLE_LOCK, enabled) }
        _state.update { it.copy(disableLock = enabled) }
    }

    fun setEdgeTapZones(enabled: Boolean) {
        val nextLayout = if (enabled) {
            if (current.readerTapZoneLayout == ReaderTapZoneLayout.DISABLED) {
                ReaderTapZoneLayout.RIGHT_AND_LEFT
            } else {
                current.readerTapZoneLayout
            }
        } else {
            ReaderTapZoneLayout.DISABLED
        }
        if (current.edgeTapZones == enabled && current.readerTapZoneLayout == nextLayout) return
        prefs.edit {
            putBoolean(KEY_CHANGE_PAGE_BUTTONS, enabled)
            putInt(KEY_READER_TAP_ZONE_LAYOUT, nextLayout.storageKey)
        }
        _state.update { it.copy(edgeTapZones = enabled, readerTapZoneLayout = nextLayout) }
    }

    fun setReaderTapZoneLayout(layout: ReaderTapZoneLayout) {
        val enabled = layout != ReaderTapZoneLayout.DISABLED
        if (current.readerTapZoneLayout == layout && current.edgeTapZones == enabled) return
        prefs.edit {
            putInt(KEY_READER_TAP_ZONE_LAYOUT, layout.storageKey)
            putBoolean(KEY_CHANGE_PAGE_BUTTONS, enabled)
        }
        _state.update { it.copy(readerTapZoneLayout = layout, edgeTapZones = enabled) }
    }

    fun setReaderTapInvertMode(mode: ReaderTapInvertMode) {
        if (current.readerTapInvertMode == mode) return
        prefs.edit { putInt(KEY_READER_TAP_INVERT, mode.storageKey) }
        _state.update { it.copy(readerTapInvertMode = mode) }
    }

    fun setReaderNavigateToPan(enabled: Boolean) {
        if (current.readerNavigateToPan == enabled) return
        prefs.edit { putBoolean(KEY_READER_NAVIGATE_TO_PAN, enabled) }
        _state.update { it.copy(readerNavigateToPan = enabled) }
    }

    fun setReaderAutoCropBorders(enabled: Boolean) {
        if (current.readerAutoCropBorders == enabled) return
        prefs.edit { putBoolean(KEY_READER_AUTO_CROP, enabled) }
        _state.update { it.copy(readerAutoCropBorders = enabled) }
    }

    fun setReaderSpreadMode(mode: ReaderSpreadMode) {
        if (current.readerSpreadMode == mode) return
        prefs.edit { putInt(KEY_READER_SPREAD_MODE, mode.storageKey) }
        _state.update { it.copy(readerSpreadMode = mode) }
    }

    fun setReaderSpreadCoverSingle(single: Boolean) {
        if (current.readerSpreadCoverSingle == single) return
        prefs.edit { putBoolean(KEY_READER_SPREAD_COVER_SINGLE, single) }
        _state.update { it.copy(readerSpreadCoverSingle = single) }
    }

    fun setReaderBackgroundMode(mode: ReaderBackgroundMode) {
        if (current.readerBackgroundMode == mode) return
        prefs.edit { putInt(KEY_READER_BG_MODE, mode.storageKey) }
        _state.update { it.copy(readerBackgroundMode = mode) }
    }

    fun setReaderColorPreset(preset: ReaderColorPreset) {
        if (current.readerColorPreset == preset) return
        prefs.edit { putInt(KEY_READER_COLOR_PRESET, preset.storageKey) }
        _state.update { it.copy(readerColorPreset = preset) }
    }

    fun setReaderCustomFilterArgb(argb: Int) {
        if (current.readerCustomFilterArgb == argb) return
        prefs.edit { putInt(KEY_READER_CUSTOM_FILTER_ARGB, argb) }
        _state.update { it.copy(readerCustomFilterArgb = argb) }
    }

    fun setReaderBrightnessLevel(level: Int) {
        val clamped = level.coerceIn(ReaderVisualPolicy.MIN_BRIGHTNESS, ReaderVisualPolicy.MAX_BRIGHTNESS)
        if (current.readerBrightnessLevel == clamped) return
        prefs.edit { putInt(KEY_READER_BRIGHTNESS_LEVEL, clamped) }
        _state.update { it.copy(readerBrightnessLevel = clamped) }
    }

    fun setReaderContrast(value: Int) {
        val clamped = value.coerceIn(ReaderVisualPolicy.MIN_CONTRAST, ReaderVisualPolicy.MAX_CONTRAST)
        if (current.readerContrast == clamped) return
        prefs.edit { putInt(KEY_READER_CONTRAST, clamped) }
        _state.update { it.copy(readerContrast = clamped) }
    }

    fun setReaderSaturation(value: Int) {
        val clamped = value.coerceIn(ReaderVisualPolicy.MIN_SATURATION, ReaderVisualPolicy.MAX_SATURATION)
        if (current.readerSaturation == clamped) return
        prefs.edit { putInt(KEY_READER_SATURATION, clamped) }
        _state.update { it.copy(readerSaturation = clamped) }
    }

    fun setReaderWarmth(value: Int) {
        val clamped = value.coerceIn(ReaderVisualPolicy.MIN_WARMTH, ReaderVisualPolicy.MAX_WARMTH)
        if (current.readerWarmth == clamped) return
        prefs.edit { putInt(KEY_READER_WARMTH, clamped) }
        _state.update { it.copy(readerWarmth = clamped) }
    }

    fun applyReaderDisplayStudio(params: DisplayAdjustmentParams) {
        val clampedBrightness = params.brightnessLevel.coerceIn(
            ReaderVisualPolicy.MIN_BRIGHTNESS,
            ReaderVisualPolicy.MAX_BRIGHTNESS
        )
        val clampedContrast = params.contrast.coerceIn(
            ReaderVisualPolicy.MIN_CONTRAST,
            ReaderVisualPolicy.MAX_CONTRAST
        )
        val clampedSaturation = params.saturation.coerceIn(
            ReaderVisualPolicy.MIN_SATURATION,
            ReaderVisualPolicy.MAX_SATURATION
        )
        val clampedWarmth = params.warmth.coerceIn(
            ReaderVisualPolicy.MIN_WARMTH,
            ReaderVisualPolicy.MAX_WARMTH
        )
        val cur = current
        if (
            cur.readerColorPreset == params.colorPreset &&
            cur.readerCustomFilterArgb == params.customFilterArgb &&
            cur.readerBrightnessLevel == clampedBrightness &&
            cur.readerContrast == clampedContrast &&
            cur.readerSaturation == clampedSaturation &&
            cur.readerWarmth == clampedWarmth &&
            cur.readerBackgroundMode == params.backgroundMode
        ) {
            return
        }
        prefs.edit {
            putInt(KEY_READER_COLOR_PRESET, params.colorPreset.storageKey)
            putInt(KEY_READER_CUSTOM_FILTER_ARGB, params.customFilterArgb)
            putInt(KEY_READER_BRIGHTNESS_LEVEL, clampedBrightness)
            putInt(KEY_READER_CONTRAST, clampedContrast)
            putInt(KEY_READER_SATURATION, clampedSaturation)
            putInt(KEY_READER_WARMTH, clampedWarmth)
            putInt(KEY_READER_BG_MODE, params.backgroundMode.storageKey)
        }
        _state.update {
            it.copy(
                readerColorPreset = params.colorPreset,
                readerCustomFilterArgb = params.customFilterArgb,
                readerBrightnessLevel = clampedBrightness,
                readerContrast = clampedContrast,
                readerSaturation = clampedSaturation,
                readerWarmth = clampedWarmth,
                readerBackgroundMode = params.backgroundMode
            )
        }
    }

    fun setReaderBleedCutout(enabled: Boolean) {
        if (current.readerBleedCutout == enabled) return
        prefs.edit { putBoolean(KEY_READER_BLEED_CUTOUT, enabled) }
        _state.update { it.copy(readerBleedCutout = enabled) }
    }

    fun setReaderAutoWebtoonDetect(enabled: Boolean) {
        if (current.readerAutoWebtoonDetect == enabled) return
        prefs.edit { putBoolean(KEY_READER_AUTO_WEBTOON, enabled) }
        _state.update { it.copy(readerAutoWebtoonDetect = enabled) }
    }

    fun setReaderAutoScrollSpeedDp(speedDp: Int) {
        val clamped = speedDp.coerceIn(30, 360)
        if (current.readerAutoScrollSpeedDp == clamped) return
        prefs.edit { putInt(KEY_READER_AUTOSCROLL_SPEED, clamped) }
        _state.update { it.copy(readerAutoScrollSpeedDp = clamped) }
    }

    fun setShowTitles(enabled: Boolean) {
        if (current.showTitles == enabled) return
        prefs.edit { putBoolean(KEY_SHOW_TITLES, enabled) }
        _state.update { it.copy(showTitles = enabled) }
    }

    fun setKeepSearchHistory(enabled: Boolean) {
        if (current.keepSearchHistory == enabled) return
        prefs.edit { putBoolean(KEY_KEEP_HISTORY, enabled) }
        _state.update { it.copy(keepSearchHistory = enabled) }
    }

    fun setExactTagMatch(enabled: Boolean) {
        if (current.exactTagMatch == enabled) return
        prefs.edit { putBoolean(KEY_PRECISE_TAG, enabled) }
        _state.update { it.copy(exactTagMatch = enabled) }
    }

    fun setRemoveAvoidedGalleries(enabled: Boolean) {
        if (current.removeAvoidedGalleries == enabled) return
        prefs.edit { putBoolean(KEY_REMOVE_IGNORED, enabled) }
        _state.update { it.copy(removeAvoidedGalleries = enabled) }
    }

    fun setIgnoreOtherTagsOnClick(enabled: Boolean) {
        if (current.ignoreOtherTagsOnClick == enabled) return
        prefs.edit { putBoolean(KEY_IGNORE_TAGS, enabled) }
        _state.update { it.copy(ignoreOtherTagsOnClick = enabled) }
    }

    fun setUseAccountTags(enabled: Boolean) {
        if (current.useAccountTags == enabled) return
        prefs.edit { putBoolean(KEY_USE_ACCOUNT_TAGS, enabled) }
        _state.update { it.copy(useAccountTags = enabled) }
    }

    fun setFavoriteTagLimit(limit: Int) {
        val clamped = limit.coerceIn(0, 30)
        if (current.favoriteTagLimit == clamped) return
        prefs.edit { putInt(KEY_FAVORITE_LIMIT, clamped) }
        _state.update { it.copy(favoriteTagLimit = clamped) }
    }

    fun setMaxHistorySize(cap: Int) {
        val safePositive = cap.coerceIn(1, 1000)
        if (current.maxHistorySize == safePositive && !current.historyUnlimited) return
        prefs.edit {
            putInt(KEY_MAX_HISTORY_SIZE, safePositive)
            putBoolean(KEY_HISTORY_UNLIMITED, false)
        }
        _state.update { it.copy(maxHistorySize = safePositive, historyUnlimited = false) }
    }

    fun setHistoryUnlimited(unlimited: Boolean) {
        val nextCap = when {
            unlimited -> maxOf(current.maxHistorySize, 1000).coerceIn(1, 1000)
            current.maxHistorySize <= 0 -> 1000
            else -> current.maxHistorySize
        }
        if (current.historyUnlimited == unlimited && current.maxHistorySize == nextCap) return
        prefs.edit {
            putBoolean(KEY_HISTORY_UNLIMITED, unlimited)
            if (unlimited || current.maxHistorySize <= 0) {
                putInt(KEY_MAX_HISTORY_SIZE, nextCap)
            }
        }
        _state.update { it.copy(historyUnlimited = unlimited, maxHistorySize = nextCap) }
    }

    fun setInfiniteScrollHome(enabled: Boolean) {
        if (current.infiniteScrollHome == enabled) return
        prefs.edit { putBoolean(KEY_INFINITE_SCROLL_MAIN, enabled) }
        _state.update { it.copy(infiniteScrollHome = enabled) }
    }

    fun setInfiniteScrollFavorite(enabled: Boolean) {
        if (current.infiniteScrollFavorite == enabled) return
        prefs.edit { putBoolean(KEY_INFINITE_SCROLL_FAVO, enabled) }
        _state.update { it.copy(infiniteScrollFavorite = enabled) }
    }

    fun setGridColumn(key: String, count: Int) {
        val clamped = count.coerceIn(1, 8)
        val cur = current
        val unchanged = when (key) {
            KEY_COL_PORT_MAIN -> cur.colPortMain == clamped.coerceIn(1, 6)
            KEY_COL_LAND_MAIN -> cur.colLandMain == clamped
            KEY_COL_PORT_DOWN -> cur.colPortDownload == clamped.coerceIn(1, 6)
            KEY_COL_LAND_DOWN -> cur.colLandDownload == clamped
            KEY_COL_PORT_FAVO -> cur.colPortFavorite == clamped.coerceIn(1, 6)
            KEY_COL_LAND_FAVO -> cur.colLandFavorite == clamped
            KEY_COL_PORT_HIST -> cur.colPortHistory == clamped.coerceIn(1, 6)
            KEY_COL_LAND_HIST -> cur.colLandHistory == clamped
            KEY_COL_PORT_STAT -> cur.colPortStatus == clamped.coerceIn(1, 6)
            KEY_COL_LAND_STAT -> cur.colLandStatus == clamped
            else -> false
        }
        if (unchanged) return
        prefs.edit { putInt(key, clamped) }
        _state.update {
            when (key) {
                KEY_COL_PORT_MAIN -> it.copy(colPortMain = clamped.coerceIn(1, 6))
                KEY_COL_LAND_MAIN -> it.copy(colLandMain = clamped)
                KEY_COL_PORT_DOWN -> it.copy(colPortDownload = clamped.coerceIn(1, 6))
                KEY_COL_LAND_DOWN -> it.copy(colLandDownload = clamped)
                KEY_COL_PORT_FAVO -> it.copy(colPortFavorite = clamped.coerceIn(1, 6))
                KEY_COL_LAND_FAVO -> it.copy(colLandFavorite = clamped)
                KEY_COL_PORT_HIST -> it.copy(colPortHistory = clamped.coerceIn(1, 6))
                KEY_COL_LAND_HIST -> it.copy(colLandHistory = clamped)
                KEY_COL_PORT_STAT -> it.copy(colPortStatus = clamped.coerceIn(1, 6))
                KEY_COL_LAND_STAT -> it.copy(colLandStatus = clamped)
                else -> it
            }
        }
    }

    fun setWifiUsage(usage: DataUsageType) {
        if (current.wifiUsage == usage) return
        prefs.edit { putInt(KEY_WIFI_USAGE, usage.ordinal) }
        _state.update { it.copy(wifiUsage = usage) }
    }

    fun setMobileUsage(usage: DataUsageType) {
        if (current.mobileUsage == usage) return
        prefs.edit { putInt(KEY_MOBILE_USAGE, usage.ordinal) }
        _state.update { it.copy(mobileUsage = usage) }
    }

    fun setMaxNotifications(count: Int) {
        val clamped = count.coerceIn(1, 50)
        if (current.maxNotifications == clamped) return
        prefs.edit { putInt(KEY_MAX_NOTIFICATION, clamped) }
        _state.update { it.copy(maxNotifications = clamped) }
    }

    fun setHideMultitasking(enabled: Boolean) {
        if (current.hideMultitasking == enabled) return
        prefs.edit { putBoolean(KEY_HIDE_MULTITASKING, enabled) }
        _state.update { it.copy(hideMultitasking = enabled) }
    }

    fun setHasCredentialsLock(enabled: Boolean) {
        if (current.hasCredentialsLock == enabled) return
        prefs.edit { putBoolean(KEY_HAS_CREDENTIALS, enabled) }
        _state.update { it.copy(hasCredentialsLock = enabled) }
    }

    fun setFakeCalculatorIcon(enabled: Boolean) {
        val targetPreset = if (enabled) {
            LauncherIconPreset.CALCULATOR
        } else {
            val savedNonCalc = getStringSafe(KEY_LAST_NON_CALC_PRESET, null)
            LauncherIconPreset.fromStorageKey(savedNonCalc, legacyFakeCalculator = false)
                .let { if (it == LauncherIconPreset.CALCULATOR) LauncherIconPreset.DEFAULT else it }
        }
        setLauncherIconPreset(targetPreset)
    }

    fun setLauncherIconPreset(preset: LauncherIconPreset) {
        val isCalc = preset == LauncherIconPreset.CALCULATOR
        if (current.launcherIconPreset == preset && current.fakeCalculatorIcon == isCalc) return
        prefs.edit {
            putString(KEY_LAUNCHER_ICON_PRESET, preset.storageKey)
            putBoolean(KEY_FAKE_ICON, isCalc)
            if (!isCalc) {
                putString(KEY_LAST_NON_CALC_PRESET, preset.storageKey)
            }
        }
        _state.update {
            it.copy(
                launcherIconPreset = preset,
                fakeCalculatorIcon = isCalc
            )
        }
    }

    fun setAppLanguageTag(tag: String) {
        if (current.appLanguageTag == tag) return
        prefs.edit { putString(KEY_LANGUAGE, tag) }
        _state.update { it.copy(appLanguageTag = tag) }
    }

    fun setSavePath(path: String) {
        prefs.edit { putString(KEY_SAVE_PATH, path) }
        val readable = path.isNotBlank() && File(path).let { it.exists() && it.canRead() }
        val effective = OnboardingDefaults.resolveSafeSavePath(
            savedPath = path,
            currentPackageName = appContext.packageName,
            defaultPackageRoot = defaultStorageRoot(),
            isSavedPathReadable = readable
        )
        _state.update { it.copy(savePath = effective) }
    }

    fun setDownloadFormat(format: GalleryDownloadFormat) {
        if (current.downloadFormat == format) return
        prefs.edit { putInt(KEY_DOWNLOAD_FORMAT, format.storageKey) }
        _state.update { it.copy(downloadFormat = format) }
    }

    fun setExternalArchivesPath(path: String) {
        val cleaned = path.trim()
        if (current.externalArchivesPath == cleaned) return
        prefs.edit { putString(KEY_EXTERNAL_ARCHIVES_PATH, cleaned) }
        _state.update { it.copy(externalArchivesPath = cleaned) }
    }

    fun setRememberLastTabOnLaunch(enabled: Boolean) {
        if (current.rememberLastTabOnLaunch == enabled) return
        prefs.edit { putBoolean(KEY_REMEMBER_LAST_TAB, enabled) }
        _state.update { it.copy(rememberLastTabOnLaunch = enabled) }
    }

    fun setLastActiveTabOrdinal(ordinal: Int) {
        val clamped = ordinal.coerceIn(0, 3)
        if (current.lastActiveTabOrdinal == clamped) return
        prefs.edit { putInt(KEY_LAST_ACTIVE_TAB, clamped) }
        _state.update { it.copy(lastActiveTabOrdinal = clamped) }
    }

    fun setContinueRailCollapsed(collapsed: Boolean) {
        if (current.continueRailCollapsed == collapsed) return
        prefs.edit { putBoolean(KEY_CONTINUE_RAIL_COLLAPSED, collapsed) }
        _state.update { it.copy(continueRailCollapsed = collapsed) }
    }

    fun setLibraryDisplayMode(mode: LibraryDisplayMode) {
        if (current.libraryDisplayMode == mode) return
        prefs.edit { putInt(KEY_LIBRARY_DISPLAY_MODE, mode.storageKey) }
        _state.update { it.copy(libraryDisplayMode = mode) }
    }

    fun setLibraryGroupBy(groupBy: LibraryGroupBy) {
        if (current.libraryGroupBy == groupBy) return
        prefs.edit { putInt(KEY_LIBRARY_GROUP_BY, groupBy.storageKey) }
        _state.update { it.copy(libraryGroupBy = groupBy) }
    }

    fun setLastReadTarget(galleryId: Int, localPath: String?) {
        val safeId = galleryId.coerceAtLeast(0)
        val safePath = localPath?.trim().orEmpty()
        if (current.lastReadGalleryId == safeId && current.lastReadLocalPath == safePath) return
        prefs.edit {
            putInt(KEY_LAST_READ_GALLERY_ID, safeId)
            putString(KEY_LAST_READ_LOCAL_PATH, safePath)
        }
        _state.update { it.copy(lastReadGalleryId = safeId, lastReadLocalPath = safePath) }
    }

    fun setCollapsedLibraryGroupKeys(keys: Set<String>) {
        if (current.collapsedLibraryGroupKeys == keys) return
        val encoded = keys.joinToString("\n")
        prefs.edit { putString(KEY_COLLAPSED_GROUP_KEYS, encoded) }
        _state.update { it.copy(collapsedLibraryGroupKeys = keys) }
    }

    fun setSavedImageDestination(dest: SavedImageConfig.Destination) {
        val effective = SavedImageConfig.resolveEffectiveDestination(
            dest,
            current.savedImageTreeUri,
            Build.VERSION.SDK_INT
        )
        if (current.savedImageMode == effective) return
        prefs.edit { putString(SavedImageConfig.PREF_KEY_MODE, dest.prefValue) }
        _state.update { it.copy(savedImageMode = effective) }
    }

    fun setSavedImageCustomTree(uriString: String, label: String) {
        prefs.edit {
            putString(SavedImageConfig.PREF_KEY_MODE, SavedImageConfig.Destination.CUSTOM_SAF.prefValue)
            putString(SavedImageConfig.PREF_KEY_TREE_URI, uriString)
            putString(SavedImageConfig.PREF_KEY_TREE_LABEL, label)
        }
        val effective = SavedImageConfig.resolveEffectiveDestination(
            SavedImageConfig.Destination.CUSTOM_SAF,
            uriString,
            Build.VERSION.SDK_INT
        )
        val effectiveLabel = label.takeIf { it.isNotBlank() }
            ?: SavedImageConfig.extractDisplayLabelFromTreeUri(uriString)
        _state.update {
            it.copy(
                savedImageMode = effective,
                savedImageTreeUri = uriString,
                savedImageTreeLabel = effectiveLabel
            )
        }
    }

    fun setLocalSortConfig(config: LocalSortConfig) {
        if (current.localSortConfig == config) return
        prefs.edit { putInt(KEY_LOCAL_SORT_TYPE, config.encode()) }
        _state.update { it.copy(localSortConfig = config) }
    }

    fun setFavoriteSyncBaselineReady(ready: Boolean) {
        if (current.favoriteSyncBaselineReady == ready) return
        prefs.edit { putBoolean(KEY_FAVORITE_SYNC_BASELINE_READY, ready) }
        _state.update { it.copy(favoriteSyncBaselineReady = ready) }
    }

    fun setLastVersion(versionName: String) {
        if (current.lastVersion == versionName && prefs.contains(KEY_LAST_VERSION)) return
        prefs.edit { putString(KEY_LAST_VERSION, versionName) }
        _state.update { it.copy(lastVersion = versionName) }
    }

    fun updateTagsSyncState(syncTimeMillis: Long, tagsVersion: Int) {
        prefs.edit {
            putLong(KEY_LAST_SYNC, syncTimeMillis)
            putInt(KEY_LAST_TAGS_VERSION, tagsVersion)
        }
        _state.update { it.copy(lastSyncMillis = syncTimeMillis, lastTagsVersion = tagsVersion) }
    }

    fun setMaxKnownId(id: Int) {
        if (id > current.maxKnownId) {
            prefs.edit { putInt(KEY_MAX_ID, id) }
            _state.update { it.copy(maxKnownId = id) }
        }
    }

    fun setCheckUpdateOnStartup(enabled: Boolean) {
        if (current.checkUpdateOnStartup == enabled) return
        prefs.edit { putBoolean(KEY_CHECK_UPDATE, enabled) }
        _state.update { it.copy(checkUpdateOnStartup = enabled) }
    }

    fun setReceiveBetaUpdates(enabled: Boolean) {
        if (current.receiveBetaUpdates == enabled) return
        prefs.edit { putBoolean(KEY_BETA_UPDATES, enabled) }
        _state.update { it.copy(receiveBetaUpdates = enabled) }
    }

    fun setPinLockGracePeriod(period: PinLockGracePeriod) {
        if (current.pinLockGracePeriod == period) return
        prefs.edit { putInt(KEY_PIN_LOCK_GRACE_PERIOD, period.storageKey) }
        _state.update { it.copy(pinLockGracePeriod = period) }
    }

    fun setSlideToUnlockEnabled(enabled: Boolean) {
        if (current.slideToUnlockEnabled == enabled) return
        prefs.edit { putBoolean(KEY_SLIDE_TO_UNLOCK, enabled) }
        _state.update { it.copy(slideToUnlockEnabled = enabled) }
    }

    fun setReduceMotion(enabled: Boolean) {
        if (current.reduceMotion == enabled) return
        prefs.edit { putBoolean(KEY_REDUCE_MOTION, enabled) }
        _state.update { it.copy(reduceMotion = enabled) }
    }

    fun setDismissedOtaCandidate(versionCode: Int, commitSha: String) {
        val cleanedSha = commitSha.trim()
        if (current.dismissedOtaVersionCode == versionCode && current.dismissedOtaCommitSha == cleanedSha) return
        prefs.edit {
            putInt(KEY_DISMISSED_OTA_VERSION_CODE, versionCode)
            putString(KEY_DISMISSED_OTA_COMMIT_SHA, cleanedSha)
        }
        _state.update {
            it.copy(
                dismissedOtaVersionCode = versionCode,
                dismissedOtaCommitSha = cleanedSha
            )
        }
    }

    fun setIspBypassEnabled(enabled: Boolean) {
        if (current.ispBypassEnabled == enabled) return
        prefs.edit { putBoolean(KEY_ISP_BYPASS_ENABLED, enabled) }
        _state.update { it.copy(ispBypassEnabled = enabled) }
    }

    fun setIspBypassUserExplicitOptOut(optOut: Boolean) {
        prefs.edit { putBoolean(KEY_ISP_BYPASS_USER_OPT_OUT, optOut) }
        _state.update { it.copy(ispBypassUserExplicitOptOut = optOut) }
    }

    fun setIspBypassMode(mode: IspBypassMode) {
        prefs.edit {
            putInt(KEY_ISP_BYPASS_MODE, mode.storageKey)
            putInt(KEY_ISP_BYPASS_WIFI_MODE, mode.storageKey)
            putInt(KEY_ISP_BYPASS_CELLULAR_MODE, mode.storageKey)
        }
        _state.update {
            it.copy(
                ispBypassMode = mode,
                ispBypassWifiMode = mode,
                ispBypassCellularMode = mode
            )
        }
    }

    fun setIspBypassModeForProfile(isCellular: Boolean, mode: IspBypassMode) {
        val key = if (isCellular) KEY_ISP_BYPASS_CELLULAR_MODE else KEY_ISP_BYPASS_WIFI_MODE
        prefs.edit {
            putInt(key, mode.storageKey)
            putInt(KEY_ISP_BYPASS_MODE, mode.storageKey)
        }
        _state.update {
            if (isCellular) {
                it.copy(ispBypassMode = mode, ispBypassCellularMode = mode)
            } else {
                it.copy(ispBypassMode = mode, ispBypassWifiMode = mode)
            }
        }
    }

    fun setIspBypassAutoResolvedMode(mode: IspBypassMode) {
        val concrete = if (mode == IspBypassMode.AUTO) IspBypassMode.TLS_RECORD_SPLIT else mode
        prefs.edit {
            putInt(KEY_ISP_BYPASS_AUTO_RESOLVED_MODE, concrete.storageKey)
            putInt(KEY_ISP_BYPASS_WIFI_AUTO_MODE, concrete.storageKey)
            putInt(KEY_ISP_BYPASS_CELLULAR_AUTO_MODE, concrete.storageKey)
        }
        _state.update {
            it.copy(
                ispBypassAutoResolvedMode = concrete,
                ispBypassWifiAutoResolvedMode = concrete,
                ispBypassCellularAutoResolvedMode = concrete
            )
        }
    }

    fun setIspBypassAutoResolvedModeForProfile(isCellular: Boolean, mode: IspBypassMode) {
        val concrete = if (mode == IspBypassMode.AUTO) IspBypassMode.TLS_RECORD_SPLIT else mode
        val key = if (isCellular) KEY_ISP_BYPASS_CELLULAR_AUTO_MODE else KEY_ISP_BYPASS_WIFI_AUTO_MODE
        prefs.edit {
            putInt(key, concrete.storageKey)
            putInt(KEY_ISP_BYPASS_AUTO_RESOLVED_MODE, concrete.storageKey)
        }
        _state.update {
            if (isCellular) {
                it.copy(ispBypassAutoResolvedMode = concrete, ispBypassCellularAutoResolvedMode = concrete)
            } else {
                it.copy(ispBypassAutoResolvedMode = concrete, ispBypassWifiAutoResolvedMode = concrete)
            }
        }
    }

    fun setDohProvider(provider: DohProvider) {
        if (current.dohProvider == provider) return
        prefs.edit { putInt(KEY_DOH_PROVIDER, provider.storageKey) }
        _state.update { it.copy(dohProvider = provider) }
    }

    fun setCustomProxy(config: CustomUpstreamProxyConfig) {
        val cleanHost = config.host.trim()
        val safePort = config.port.coerceIn(0, 65535)
        prefs.edit {
            putInt(KEY_CUSTOM_PROXY_TYPE, config.type.storageKey)
            putString(KEY_CUSTOM_PROXY_HOST, cleanHost)
            putInt(KEY_CUSTOM_PROXY_PORT, safePort)
            remove(KEY_CUSTOM_PROXY_USERNAME)
            remove(KEY_CUSTOM_PROXY_PASSWORD)
        }
        proxyAuthPrefs.edit {
            if (config.username.isEmpty()) remove(KEY_CUSTOM_PROXY_USERNAME) else putString(KEY_CUSTOM_PROXY_USERNAME, config.username)
            if (config.password.isEmpty()) remove(KEY_CUSTOM_PROXY_PASSWORD) else putString(KEY_CUSTOM_PROXY_PASSWORD, config.password)
        }
        _state.update {
            it.copy(
                customProxyType = config.type,
                customProxyHost = cleanHost,
                customProxyPort = safePort,
                customProxyUsername = config.username,
                customProxyPassword = config.password
            )
        }
    }

    fun setImageCacheTtl(option: ImageCacheTtlOption) {
        if (current.imageCacheTtl == option) return
        prefs.edit { putInt(KEY_IMAGE_CACHE_TTL_HOURS, option.hours) }
        _state.update { it.copy(imageCacheTtl = option) }
    }

    fun setMaxImageCacheSize(option: MaxImageCacheSizeOption) {
        if (current.maxImageCacheSize == option) return
        prefs.edit { putInt(KEY_MAX_IMAGE_CACHE_MB, option.megabytes) }
        _state.update { it.copy(maxImageCacheSize = option) }
    }

    fun defaultStorageRoot(): String {
        cachedExternalFilesRoot?.let { return it }
        val probed = runCatching { appContext.getExternalFilesDir(null)?.absolutePath }.getOrNull()
        if (!probed.isNullOrBlank()) {
            cachedExternalFilesRoot = probed
            return probed
        }
        return appContext.filesDir.absolutePath
    }

    private fun defaultStorageRootWithoutDiskProbe(): String {
        return cachedExternalFilesRoot ?: appContext.filesDir.absolutePath
    }

    private fun readSnapshot(probeDisk: Boolean = true): MetaSettingsSnapshot {
        val all: Map<String, *> = prefs.all
        val defaultRoot = if (probeDisk) defaultStorageRoot() else defaultStorageRootWithoutDiskProbe()
        val rawSavePath = readStringFrom(all, KEY_SAVE_PATH, null)
        val readable = if (probeDisk) {
            rawSavePath != null && runCatching {
                File(rawSavePath).let { it.exists() && it.canRead() }
            }.getOrDefault(false)
        } else {
            rawSavePath != null
        }
        val effectiveSavePath = OnboardingDefaults.resolveSafeSavePath(
            savedPath = rawSavePath,
            currentPackageName = appContext.packageName,
            defaultPackageRoot = defaultRoot,
            isSavedPathReadable = readable
        )
        val themeStr = readStringFrom(all, KEY_THEME_SELECT, null)
        val blackFlag = readBooleanFrom(all, KEY_BLACK_THEME, false)
        val themeMode = ThemePolicy.resolveStartupMode(themeStr, blackFlag)
        val lastDark = readStringFrom(all, KEY_LAST_DARK_THEME, if (themeMode == ThemeMode.AMOLED) "black" else "dark")
            ?: "dark"

        val defaultSortPref = readStringFrom(all, KEY_DEFAULT_SORT_TYPE, null)
        val defaultSort = if (!defaultSortPref.isNullOrBlank()) {
            SortType.fromPreferenceValue(defaultSortPref)
        } else {
            SortType.fromLegacyOrdinal(readIntFrom(all, KEY_IS_BY_POPULAR, 0))
        }

        val feedLangStr = readStringFrom(all, KEY_FEED_LANGUAGE, null)
        val feedLang = if (!feedLangStr.isNullOrBlank()) {
            Language.fromPrefName(feedLangStr)
        } else {
            Language.fromOrdinal(readIntFrom(all, KEY_ONLY_LANGUAGE, Language.ALL.ordinal))
        }

        val rawSavedImgMode = SavedImageConfig.parseDestination(
            readStringFrom(all, SavedImageConfig.PREF_KEY_MODE, null),
            Build.VERSION.SDK_INT
        )
        val savedImgTree = readStringFrom(all, SavedImageConfig.PREF_KEY_TREE_URI, null)
        val effectiveSavedImgMode = SavedImageConfig.resolveEffectiveDestination(
            rawSavedImgMode,
            savedImgTree,
            Build.VERSION.SDK_INT
        )
        val savedImgLabel = readStringFrom(all, SavedImageConfig.PREF_KEY_TREE_LABEL, null)
            ?.takeIf { it.isNotBlank() }
            ?: SavedImageConfig.extractDisplayLabelFromTreeUri(savedImgTree)

        val rawHistoryCap = readIntFrom(all, KEY_MAX_HISTORY_SIZE, 25)
        val hasExplicitUnlimited = all.containsKey(KEY_HISTORY_UNLIMITED)
        val historyUnlimited = if (hasExplicitUnlimited) {
            readBooleanFrom(all, KEY_HISTORY_UNLIMITED, false)
        } else {
            rawHistoryCap <= 0
        }
        val safeHistoryCap = if (rawHistoryCap <= 0) 1000 else rawHistoryCap.coerceIn(1, 1000)

        val edgeTapFlag = readBooleanFrom(all, KEY_CHANGE_PAGE_BUTTONS, true)
        val resolvedTapLayout = if (all.containsKey(KEY_READER_TAP_ZONE_LAYOUT)) {
            ReaderTapZoneLayout.fromStorageKey(readIntFrom(all, KEY_READER_TAP_ZONE_LAYOUT, 0))
        } else {
            if (edgeTapFlag) ReaderTapZoneLayout.RIGHT_AND_LEFT else ReaderTapZoneLayout.DISABLED
        }

        return MetaSettingsSnapshot(
            themeMode = themeMode,
            lastDarkThemePref = lastDark,
            onboardingCompleted = readBooleanFrom(all, KEY_ONBOARDING_COMPLETED, false),
            defaultSortType = defaultSort,
            feedLanguage = feedLang,
            titleType = TitleType.fromPrefValue(readStringFrom(all, KEY_TITLE_TYPE, "pretty")),
            readingMode = ReadingMode.fromPrefValue(readIntFrom(all, KEY_ZOOM_SCROLL_TYPE, 0)),
            useRtl = readBooleanFrom(all, KEY_USE_RTL, false),
            detailPreviewColumns = OnboardingDefaults.clampColumnCount(readIntFrom(all, KEY_COLUMN_COUNT, 2)),
            defaultZoomPercent = readIntFrom(all, KEY_DEFAULT_ZOOM, 100).coerceIn(100, 400),
            offscreenLimit = readIntFrom(all, KEY_OFFSCREEN_LIMIT, 5).coerceIn(1, 20),
            zoomOneColumn = readBooleanFrom(all, KEY_ZOOM_ONE_COLUMN, false),
            volumeOverride = readBooleanFrom(all, KEY_VOLUME_OVERRIDE, true),
            volumeSide = readBooleanFrom(all, KEY_VOLUME_SIDE, true),
            disableLock = readBooleanFrom(all, KEY_DISABLE_LOCK, false),
            edgeTapZones = resolvedTapLayout != ReaderTapZoneLayout.DISABLED,
            showTitles = readBooleanFrom(all, KEY_SHOW_TITLES, true),
            keepSearchHistory = readBooleanFrom(all, KEY_KEEP_HISTORY, true),
            exactTagMatch = readBooleanFrom(all, KEY_PRECISE_TAG, false),
            removeAvoidedGalleries = readBooleanFrom(all, KEY_REMOVE_IGNORED, true),
            ignoreOtherTagsOnClick = readBooleanFrom(all, KEY_IGNORE_TAGS, true),
            useAccountTags = readBooleanFrom(all, KEY_USE_ACCOUNT_TAGS, false),
            favoriteTagLimit = readIntFrom(all, KEY_FAVORITE_LIMIT, 10).coerceIn(0, 30),
            maxHistorySize = safeHistoryCap,
            historyUnlimited = historyUnlimited,
            infiniteScrollHome = readBooleanFrom(all, KEY_INFINITE_SCROLL_MAIN, false),
            infiniteScrollFavorite = readBooleanFrom(all, KEY_INFINITE_SCROLL_FAVO, false),
            colPortMain = readIntFrom(all, KEY_COL_PORT_MAIN, 2).coerceIn(1, 6),
            colLandMain = readIntFrom(all, KEY_COL_LAND_MAIN, 4).coerceIn(1, 8),
            colPortDownload = readIntFrom(all, KEY_COL_PORT_DOWN, 2).coerceIn(1, 6),
            colLandDownload = readIntFrom(all, KEY_COL_LAND_DOWN, 4).coerceIn(1, 8),
            colPortFavorite = readIntFrom(all, KEY_COL_PORT_FAVO, 2).coerceIn(1, 6),
            colLandFavorite = readIntFrom(all, KEY_COL_LAND_FAVO, 4).coerceIn(1, 8),
            colPortHistory = readIntFrom(all, KEY_COL_PORT_HIST, 2).coerceIn(1, 6),
            colLandHistory = readIntFrom(all, KEY_COL_LAND_HIST, 4).coerceIn(1, 8),
            colPortStatus = readIntFrom(all, KEY_COL_PORT_STAT, 2).coerceIn(1, 6),
            colLandStatus = readIntFrom(all, KEY_COL_LAND_STAT, 4).coerceIn(1, 8),
            wifiUsage = DataUsageType.fromOrdinal(readIntFrom(all, KEY_WIFI_USAGE, DataUsageType.FULL.ordinal)),
            mobileUsage = DataUsageType.fromOrdinal(readIntFrom(all, KEY_MOBILE_USAGE, DataUsageType.FULL.ordinal)),
            maxNotifications = readIntFrom(all, KEY_MAX_NOTIFICATION, 25).coerceIn(1, 50),
            hideMultitasking = readBooleanFrom(all, KEY_HIDE_MULTITASKING, false),
            hasCredentialsLock = readBooleanFrom(all, KEY_HAS_CREDENTIALS, false),
            fakeCalculatorIcon = readBooleanFrom(all, KEY_FAKE_ICON, false),
            appLanguageTag = readStringFrom(all, KEY_LANGUAGE, "default_value") ?: "default_value",
            savePath = effectiveSavePath,
            savedImageMode = effectiveSavedImgMode,
            savedImageTreeUri = savedImgTree,
            savedImageTreeLabel = savedImgLabel,
            localSortConfig = LocalSortConfig.decode(readIntFrom(all, KEY_LOCAL_SORT_TYPE, LocalSortConfig().encode())),
            favoriteSyncBaselineReady = readBooleanFrom(all, KEY_FAVORITE_SYNC_BASELINE_READY, false),
            siteMirror = sanitizeSiteMirror(readStringFrom(all, KEY_SITE_MIRROR, UrlUtils.ORIGINAL_HOST)),
            lastVersion = readStringFrom(all, KEY_LAST_VERSION, "0.0.0") ?: "0.0.0",
            lastSyncMillis = readLongFrom(all, KEY_LAST_SYNC, 0L),
            lastTagsVersion = readIntFrom(all, KEY_LAST_TAGS_VERSION, -1),
            maxKnownId = readIntFrom(all, KEY_MAX_ID, 300000),
            checkUpdateOnStartup = readBooleanFrom(all, KEY_CHECK_UPDATE, true),
            receiveBetaUpdates = readBooleanFrom(all, KEY_BETA_UPDATES, DEFAULT_RECEIVE_BETA_UPDATES),
            readerTapZoneLayout = resolvedTapLayout,
            readerTapInvertMode = ReaderTapInvertMode.fromStorageKey(readIntFrom(all, KEY_READER_TAP_INVERT, 0)),
            readerNavigateToPan = readBooleanFrom(all, KEY_READER_NAVIGATE_TO_PAN, true),
            readerAutoCropBorders = readBooleanFrom(all, KEY_READER_AUTO_CROP, false),
            readerSpreadMode = ReaderSpreadMode.fromStorageKey(readIntFrom(all, KEY_READER_SPREAD_MODE, 0)),
            readerSpreadCoverSingle = readBooleanFrom(all, KEY_READER_SPREAD_COVER_SINGLE, true),
            readerBackgroundMode = ReaderBackgroundMode.fromStorageKey(readIntFrom(all, KEY_READER_BG_MODE, 0)),
            readerColorPreset = ReaderColorPreset.fromStorageKey(readIntFrom(all, KEY_READER_COLOR_PRESET, 0)),
            readerCustomFilterArgb = readIntFrom(all, KEY_READER_CUSTOM_FILTER_ARGB, ReaderVisualPolicy.DEFAULT_CUSTOM_FILTER_ARGB),
            readerBrightnessLevel = readIntFrom(all, KEY_READER_BRIGHTNESS_LEVEL, 0).coerceIn(
                ReaderVisualPolicy.MIN_BRIGHTNESS,
                ReaderVisualPolicy.MAX_BRIGHTNESS
            ),
            readerContrast = readIntFrom(all, KEY_READER_CONTRAST, 0).coerceIn(
                ReaderVisualPolicy.MIN_CONTRAST,
                ReaderVisualPolicy.MAX_CONTRAST
            ),
            readerSaturation = readIntFrom(all, KEY_READER_SATURATION, 0).coerceIn(
                ReaderVisualPolicy.MIN_SATURATION,
                ReaderVisualPolicy.MAX_SATURATION
            ),
            readerWarmth = readIntFrom(all, KEY_READER_WARMTH, 0).coerceIn(
                ReaderVisualPolicy.MIN_WARMTH,
                ReaderVisualPolicy.MAX_WARMTH
            ),
            readerBleedCutout = readBooleanFrom(all, KEY_READER_BLEED_CUTOUT, true),
            readerAutoWebtoonDetect = readBooleanFrom(all, KEY_READER_AUTO_WEBTOON, true),
            readerAutoScrollSpeedDp = readIntFrom(all, KEY_READER_AUTOSCROLL_SPEED, 95).coerceIn(30, 360),
            downloadFormat = GalleryDownloadFormat.fromStorageKey(readIntFrom(all, KEY_DOWNLOAD_FORMAT, 0)),
            externalArchivesPath = readStringFrom(all, KEY_EXTERNAL_ARCHIVES_PATH, "")?.trim().orEmpty(),
            rememberLastTabOnLaunch = readBooleanFrom(all, KEY_REMEMBER_LAST_TAB, false),
            lastActiveTabOrdinal = readIntFrom(all, KEY_LAST_ACTIVE_TAB, 0).coerceIn(0, 3),
            continueRailCollapsed = readBooleanFrom(all, KEY_CONTINUE_RAIL_COLLAPSED, false),
            libraryDisplayMode = LibraryDisplayMode.fromStorageKey(readIntFrom(all, KEY_LIBRARY_DISPLAY_MODE, 0)),
            libraryGroupBy = LibraryGroupBy.fromStorageKey(readIntFrom(all, KEY_LIBRARY_GROUP_BY, 0)),
            lastReadGalleryId = readIntFrom(all, KEY_LAST_READ_GALLERY_ID, 0).coerceAtLeast(0),
            lastReadLocalPath = readStringFrom(all, KEY_LAST_READ_LOCAL_PATH, "")?.trim().orEmpty(),
            collapsedLibraryGroupKeys = readStringFrom(all, KEY_COLLAPSED_GROUP_KEYS, "")
                ?.lineSequence()
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?.toSet()
                .orEmpty(),
            autoBackupFrequency = AutoBackupFrequency.fromStorageKey(readIntFrom(all, KEY_AUTO_BACKUP_FREQ, 0)),
            lastAutoBackupMillis = readLongFrom(all, KEY_LAST_AUTO_BACKUP_MS, 0L),
            launcherIconPreset = LauncherIconPreset.fromStorageKey(
                raw = readStringFrom(all, KEY_LAUNCHER_ICON_PRESET, null),
                legacyFakeCalculator = readBooleanFrom(all, KEY_FAKE_ICON, false)
            ),
            preloadFullChapterOnCellular = readBooleanFrom(all, KEY_PRELOAD_FULL_CELLULAR, false),
            recordDetailViewsInHistory = readBooleanFrom(all, KEY_RECORD_DETAIL_IN_HISTORY, true),
            readerConfirmExitOnBack = readBooleanFrom(all, KEY_READER_CONFIRM_EXIT_BACK, true),
            volumeYieldToPlayingMedia = readBooleanFrom(all, KEY_VOLUME_YIELD_MEDIA, true),
            readerLeftHandedControls = readBooleanFrom(all, KEY_READER_LEFT_HANDED, false),
            pinLockGracePeriod = PinLockGracePeriod.fromStorageKey(
                readIntFrom(all, KEY_PIN_LOCK_GRACE_PERIOD, PinLockGracePeriod.SECONDS_30.storageKey)
            ),
            slideToUnlockEnabled = readBooleanFrom(all, KEY_SLIDE_TO_UNLOCK, true),
            reduceMotion = readBooleanFrom(all, KEY_REDUCE_MOTION, false),
            dismissedOtaVersionCode = readIntFrom(all, KEY_DISMISSED_OTA_VERSION_CODE, -1),
            dismissedOtaCommitSha = readStringFrom(all, KEY_DISMISSED_OTA_COMMIT_SHA, "")?.trim().orEmpty(),
            ispBypassEnabled = readBooleanFrom(all, KEY_ISP_BYPASS_ENABLED, false),
            ispBypassUserExplicitOptOut = readBooleanFrom(all, KEY_ISP_BYPASS_USER_OPT_OUT, false),
            ispBypassMode = IspBypassMode.fromStorageKey(
                readIntFrom(all, KEY_ISP_BYPASS_MODE, IspBypassMode.AUTO.storageKey)
            ),
            ispBypassAutoResolvedMode = IspBypassMode.fromStorageKey(
                readIntFrom(all, KEY_ISP_BYPASS_AUTO_RESOLVED_MODE, IspBypassMode.TLS_RECORD_SPLIT.storageKey)
            ).let { if (it == IspBypassMode.AUTO) IspBypassMode.TLS_RECORD_SPLIT else it },
            ispBypassWifiMode = IspBypassMode.fromStorageKey(
                readIntFrom(
                    all,
                    KEY_ISP_BYPASS_WIFI_MODE,
                    readIntFrom(all, KEY_ISP_BYPASS_MODE, IspBypassMode.AUTO.storageKey)
                )
            ),
            ispBypassWifiAutoResolvedMode = IspBypassMode.fromStorageKey(
                readIntFrom(
                    all,
                    KEY_ISP_BYPASS_WIFI_AUTO_MODE,
                    readIntFrom(all, KEY_ISP_BYPASS_AUTO_RESOLVED_MODE, IspBypassMode.TLS_RECORD_SPLIT.storageKey)
                )
            ).let { if (it == IspBypassMode.AUTO) IspBypassMode.TLS_RECORD_SPLIT else it },
            ispBypassCellularMode = IspBypassMode.fromStorageKey(
                readIntFrom(
                    all,
                    KEY_ISP_BYPASS_CELLULAR_MODE,
                    readIntFrom(all, KEY_ISP_BYPASS_MODE, IspBypassMode.AUTO.storageKey)
                )
            ),
            ispBypassCellularAutoResolvedMode = IspBypassMode.fromStorageKey(
                readIntFrom(
                    all,
                    KEY_ISP_BYPASS_CELLULAR_AUTO_MODE,
                    readIntFrom(all, KEY_ISP_BYPASS_AUTO_RESOLVED_MODE, IspBypassMode.TLS_RECORD_SPLIT.storageKey)
                )
            ).let { if (it == IspBypassMode.AUTO) IspBypassMode.TLS_RECORD_SPLIT else it },
            dohProvider = DohProvider.fromStorageKey(
                readIntFrom(all, KEY_DOH_PROVIDER, DohProvider.CLOUDFLARE.storageKey)
            ),
            customProxyType = CustomProxyType.fromStorageKey(
                readIntFrom(all, KEY_CUSTOM_PROXY_TYPE, CustomProxyType.NONE.storageKey)
            ),
            customProxyHost = readStringFrom(all, KEY_CUSTOM_PROXY_HOST, "")?.trim().orEmpty(),
            customProxyPort = readIntFrom(all, KEY_CUSTOM_PROXY_PORT, 0).coerceIn(0, 65535),
            customProxyUsername = runCatching { proxyAuthPrefs.getString(KEY_CUSTOM_PROXY_USERNAME, "") }.getOrNull().orEmpty(),
            customProxyPassword = runCatching { proxyAuthPrefs.getString(KEY_CUSTOM_PROXY_PASSWORD, "") }.getOrNull().orEmpty(),
            imageCacheTtl = ImageCacheTtlOption.fromHours(
                readIntFrom(all, KEY_IMAGE_CACHE_TTL_HOURS, ImageCacheTtlOption.TWO_HOURS.hours)
            ),
            maxImageCacheSize = MaxImageCacheSizeOption.fromMegabytes(
                readIntFrom(all, KEY_MAX_IMAGE_CACHE_MB, MaxImageCacheSizeOption.MB_640.megabytes)
            ),
            readerEnableZoom = readBooleanFrom(all, KEY_READER_ENABLE_ZOOM, DEFAULT_ENABLE_READER_ZOOM),
            readerCenterTapHudToggle = readBooleanFrom(all, KEY_READER_CENTER_TAP_HUD, DEFAULT_ENABLE_CENTER_TAP_HUD_TOGGLE),
            readerSeenHudPillHint = readBooleanFrom(all, KEY_SEEN_HUD_PILL_HINT, false),
            readerCustomTapZoneConfig = CustomTapZoneConfig(
                leftPercent = readIntFrom(all, KEY_READER_CUSTOM_TAP_LEFT_PCT, CustomTapZoneConfig.DEFAULT_LEFT_PERCENT),
                rightPercent = readIntFrom(all, KEY_READER_CUSTOM_TAP_RIGHT_PCT, CustomTapZoneConfig.DEFAULT_RIGHT_PERCENT),
                leftAction = CustomTapZoneAction.fromStorageKey(
                    readIntFrom(all, KEY_READER_CUSTOM_TAP_LEFT_ACT, CustomTapZoneAction.PREV.storageKey)
                ),
                centerAction = CustomTapZoneAction.fromStorageKey(
                    readIntFrom(all, KEY_READER_CUSTOM_TAP_CENTER_ACT, CustomTapZoneAction.TOGGLE_HUD.storageKey)
                ),
                rightAction = CustomTapZoneAction.fromStorageKey(
                    readIntFrom(all, KEY_READER_CUSTOM_TAP_RIGHT_ACT, CustomTapZoneAction.NEXT.storageKey)
                )
            ).normalized()
        )
    }

    private fun readIntFrom(map: Map<String, *>, key: String, default: Int): Int {
        val raw = map[key] ?: return default
        return when (raw) {
            is Int -> raw
            is Long -> raw.toInt()
            is String -> raw.toIntOrNull() ?: default
            is Float -> raw.toInt()
            else -> default
        }
    }

    private fun readLongFrom(map: Map<String, *>, key: String, default: Long): Long {
        val raw = map[key] ?: return default
        return when (raw) {
            is Long -> raw
            is Int -> raw.toLong()
            is String -> raw.toLongOrNull() ?: default
            else -> default
        }
    }

    private fun readBooleanFrom(map: Map<String, *>, key: String, default: Boolean): Boolean {
        val raw = map[key] ?: return default
        return when (raw) {
            is Boolean -> raw
            is String -> raw.equals("true", ignoreCase = true)
            is Int -> raw != 0
            else -> default
        }
    }

    private fun readStringFrom(map: Map<String, *>, key: String, default: String?): String? {
        val raw = map[key] ?: return default
        return when (raw) {
            is String -> raw
            else -> raw.toString()
        }
    }

    fun getIntSafe(key: String, default: Int): Int {
        return try {
            prefs.getInt(key, default)
        } catch (_: ClassCastException) {
            readIntFrom(prefs.all, key, default)
        }
    }

    fun getLongSafe(key: String, default: Long): Long {
        return try {
            prefs.getLong(key, default)
        } catch (_: ClassCastException) {
            readLongFrom(prefs.all, key, default)
        }
    }

    fun getBooleanSafe(key: String, default: Boolean): Boolean {
        return try {
            prefs.getBoolean(key, default)
        } catch (_: ClassCastException) {
            readBooleanFrom(prefs.all, key, default)
        }
    }

    fun getStringSafe(key: String, default: String?): String? {
        return try {
            prefs.getString(key, default)
        } catch (_: ClassCastException) {
            readStringFrom(prefs.all, key, default)
        }
    }

    companion object {
        const val PREFS_NAME: String = "Settings"
        const val KEY_ONBOARDING_COMPLETED: String = "onboarding_completed"
        const val KEY_THEME_SELECT: String = "theme_select"
        const val KEY_BLACK_THEME: String = "black_theme"
        const val KEY_LAST_DARK_THEME: String = "meta_last_dark_theme"
        const val KEY_DEFAULT_SORT_TYPE: String = "default_sort_type"
        const val KEY_IS_BY_POPULAR: String = "is_by_popular"
        const val KEY_FEED_LANGUAGE: String = "meta_feed_language"
        const val KEY_ONLY_LANGUAGE: String = "only_language"
        const val KEY_TITLE_TYPE: String = "title_type_str"
        const val KEY_ZOOM_SCROLL_TYPE: String = "zoomScrollType"
        const val KEY_USE_RTL: String = "use_rtl"
        const val KEY_COLUMN_COUNT: String = "column_count"
        const val KEY_DEFAULT_ZOOM: String = "default_zoom"
        const val KEY_OFFSCREEN_LIMIT: String = "offscreen_limit"
        const val KEY_ZOOM_ONE_COLUMN: String = "zoom_one_column"
        const val KEY_VOLUME_OVERRIDE: String = "volume_override"
        const val KEY_VOLUME_SIDE: String = "volumeSide"
        const val KEY_DISABLE_LOCK: String = "disable_lock"
        const val KEY_CHANGE_PAGE_BUTTONS: String = "change_page_buttons"
        const val KEY_SHOW_TITLES: String = "show_titles"
        const val KEY_KEEP_HISTORY: String = "keep_history"
        const val KEY_PRECISE_TAG: String = "precise_tag"
        const val KEY_REMOVE_IGNORED: String = "remove_ignored"
        const val KEY_IGNORE_TAGS: String = "ignore_tags"
        const val KEY_USE_ACCOUNT_TAGS: String = "use_account_tags"
        const val KEY_FAVORITE_LIMIT: String = "favorite_limit"
        const val KEY_MAX_HISTORY_SIZE: String = "max_history_size"
        const val KEY_HISTORY_UNLIMITED: String = "meta_history_unlimited"
        const val KEY_INFINITE_SCROLL_MAIN: String = "key_infinite_scroll"
        const val KEY_INFINITE_SCROLL_FAVO: String = "infinite_scroll_favo"
        const val KEY_COL_PORT_MAIN: String = "column_port_main"
        const val KEY_COL_LAND_MAIN: String = "column_land_main"
        const val KEY_COL_PORT_DOWN: String = "column_port_down"
        const val KEY_COL_LAND_DOWN: String = "column_land_down"
        const val KEY_COL_PORT_FAVO: String = "column_port_favo"
        const val KEY_COL_LAND_FAVO: String = "column_land_favo"
        const val KEY_COL_PORT_HIST: String = "column_port_hist"
        const val KEY_COL_LAND_HIST: String = "column_land_hist"
        const val KEY_COL_PORT_STAT: String = "column_port_stat"
        const val KEY_COL_LAND_STAT: String = "column_land_stat"
        const val KEY_WIFI_USAGE: String = "wifi_usage"
        const val KEY_MOBILE_USAGE: String = "mobile_usage"
        const val KEY_MAX_NOTIFICATION: String = "maximum_notification"
        const val KEY_HIDE_MULTITASKING: String = "hide_multitasking"
        const val KEY_HAS_CREDENTIALS: String = "has_credentials"
        const val KEY_FAKE_ICON: String = "fake_icon"
        const val KEY_LANGUAGE: String = "key_language"
        const val KEY_SAVE_PATH: String = "save_path"
        const val KEY_LOCAL_SORT_TYPE: String = "local_sort_type"
        const val KEY_FAVORITE_SYNC_BASELINE_READY: String = "favorite_sync_baseline_ready"
        const val KEY_SITE_MIRROR: String = "site_mirror"
        const val KEY_LAST_VERSION: String = "last_version"
        const val KEY_LAST_SYNC: String = "lastSync"
        const val KEY_LAST_TAGS_VERSION: String = "lastTagsVersion"
        const val KEY_MAX_ID: String = "max_id"
        const val KEY_CHECK_UPDATE: String = "check_update"
        const val KEY_BETA_UPDATES: String = "meta_beta_updates"
        const val KEY_READER_TAP_ZONE_LAYOUT: String = "meta_reader_tap_zone_layout"
        const val KEY_READER_TAP_INVERT: String = "meta_reader_tap_invert"
        const val KEY_READER_NAVIGATE_TO_PAN: String = "meta_reader_navigate_to_pan"
        const val KEY_READER_AUTO_CROP: String = "meta_reader_auto_crop"
        const val KEY_READER_SPREAD_MODE: String = "meta_reader_spread_mode"
        const val KEY_READER_SPREAD_COVER_SINGLE: String = "meta_reader_spread_cover_single"
        const val KEY_READER_BG_MODE: String = "meta_reader_bg_mode"
        const val KEY_READER_COLOR_PRESET: String = "meta_reader_color_preset"
        const val KEY_READER_CUSTOM_FILTER_ARGB: String = "meta_reader_custom_filter_argb"
        const val KEY_READER_BRIGHTNESS_LEVEL: String = "meta_reader_brightness_level"
        const val KEY_READER_CONTRAST: String = "meta_reader_contrast"
        const val KEY_READER_SATURATION: String = "meta_reader_saturation"
        const val KEY_READER_WARMTH: String = "meta_reader_warmth"
        const val KEY_READER_BLEED_CUTOUT: String = "meta_reader_bleed_cutout"
        const val KEY_READER_AUTO_WEBTOON: String = "meta_reader_auto_webtoon"
        const val KEY_READER_AUTOSCROLL_SPEED: String = "meta_reader_autoscroll_speed"
        const val KEY_DOWNLOAD_FORMAT: String = "meta_download_format"
        const val KEY_EXTERNAL_ARCHIVES_PATH: String = "meta_external_archives_path"
        const val KEY_REMEMBER_LAST_TAB: String = "meta_remember_last_tab"
        const val KEY_LAST_ACTIVE_TAB: String = "meta_last_active_tab"
        const val KEY_CONTINUE_RAIL_COLLAPSED: String = "meta_continue_rail_collapsed"
        const val KEY_LIBRARY_DISPLAY_MODE: String = "meta_library_display_mode"
        const val KEY_LIBRARY_GROUP_BY: String = "meta_library_group_by"
        const val KEY_LAST_READ_GALLERY_ID: String = "meta_last_read_gallery_id"
        const val KEY_LAST_READ_LOCAL_PATH: String = "meta_last_read_local_path"
        const val KEY_COLLAPSED_GROUP_KEYS: String = "meta_collapsed_group_keys"
        const val KEY_AUTO_BACKUP_FREQ: String = "meta_auto_backup_freq"
        const val KEY_LAST_AUTO_BACKUP_MS: String = "meta_last_auto_backup_ms"
        const val KEY_LAUNCHER_ICON_PRESET: String = "meta_launcher_icon_preset"
        const val KEY_LAST_NON_CALC_PRESET: String = "meta_last_non_calc_preset"
        const val KEY_PRELOAD_FULL_CELLULAR: String = "meta_preload_full_cellular"
        const val KEY_RECORD_DETAIL_IN_HISTORY: String = "meta_record_detail_in_history"
        const val KEY_READER_CONFIRM_EXIT_BACK: String = "meta_reader_confirm_exit_back"
        const val KEY_VOLUME_YIELD_MEDIA: String = "meta_volume_yield_media"
        const val KEY_READER_LEFT_HANDED: String = "meta_reader_left_handed"
        const val KEY_PIN_LOCK_GRACE_PERIOD: String = "meta_pin_lock_grace_period"
        const val KEY_SLIDE_TO_UNLOCK: String = "meta_slide_to_unlock"
        const val KEY_REDUCE_MOTION: String = "meta_reduce_motion"
        const val KEY_DISMISSED_OTA_VERSION_CODE: String = "meta_dismissed_ota_version_code"
        const val KEY_DISMISSED_OTA_COMMIT_SHA: String = "meta_dismissed_ota_commit_sha"
        const val KEY_ISP_BYPASS_ENABLED: String = "meta_isp_bypass_enabled"
        const val KEY_ISP_BYPASS_USER_OPT_OUT: String = "meta_isp_bypass_user_opt_out"
        const val KEY_ISP_BYPASS_MODE: String = "meta_isp_bypass_mode"
        const val KEY_ISP_BYPASS_AUTO_RESOLVED_MODE: String = "meta_isp_bypass_auto_resolved_mode"
        const val KEY_ISP_BYPASS_WIFI_MODE: String = "meta_isp_bypass_wifi_mode"
        const val KEY_ISP_BYPASS_WIFI_AUTO_MODE: String = "meta_isp_bypass_wifi_auto_mode"
        const val KEY_ISP_BYPASS_CELLULAR_MODE: String = "meta_isp_bypass_cellular_mode"
        const val KEY_ISP_BYPASS_CELLULAR_AUTO_MODE: String = "meta_isp_bypass_cellular_auto_mode"
        const val KEY_DOH_PROVIDER: String = "meta_doh_provider"
        const val KEY_CUSTOM_PROXY_TYPE: String = "meta_custom_proxy_type"
        const val KEY_CUSTOM_PROXY_HOST: String = "meta_custom_proxy_host"
        const val KEY_CUSTOM_PROXY_PORT: String = "meta_custom_proxy_port"
        const val KEY_CUSTOM_PROXY_USERNAME: String = "meta_custom_proxy_username"
        const val KEY_CUSTOM_PROXY_PASSWORD: String = "meta_custom_proxy_password"
        const val KEY_IMAGE_CACHE_TTL_HOURS: String = "meta_image_cache_ttl_hours"
        const val KEY_MAX_IMAGE_CACHE_MB: String = "meta_max_image_cache_mb"
        const val KEY_READER_ENABLE_ZOOM: String = "meta_reader_enable_zoom"
        const val KEY_READER_CENTER_TAP_HUD: String = "meta_reader_center_tap_hud"
        const val KEY_SEEN_HUD_PILL_HINT: String = "meta_seen_hud_pill_hint"
        const val KEY_READER_CUSTOM_TAP_LEFT_PCT: String = "meta_reader_custom_tap_left_pct"
        const val KEY_READER_CUSTOM_TAP_RIGHT_PCT: String = "meta_reader_custom_tap_right_pct"
        const val KEY_READER_CUSTOM_TAP_LEFT_ACT: String = "meta_reader_custom_tap_left_act"
        const val KEY_READER_CUSTOM_TAP_CENTER_ACT: String = "meta_reader_custom_tap_center_act"
        const val KEY_READER_CUSTOM_TAP_RIGHT_ACT: String = "meta_reader_custom_tap_right_act"
        const val DEFAULT_ENABLE_READER_ZOOM: Boolean = false
        const val DEFAULT_ENABLE_CENTER_TAP_HUD_TOGGLE: Boolean = false
        const val DEFAULT_RECEIVE_BETA_UPDATES: Boolean = false
    }
}
