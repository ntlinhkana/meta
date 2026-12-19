package com.kana.meta.data.prefs

import androidx.compose.runtime.Immutable
import com.kana.meta.core.model.AutoBackupFrequency
import com.kana.meta.core.model.DataUsageType
import com.kana.meta.core.model.GalleryDownloadFormat
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.LocalSortConfig
import com.kana.meta.core.model.ReadingMode
import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.ThemeMode
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.CustomProxyType
import com.kana.meta.core.policy.CustomUpstreamProxyConfig
import com.kana.meta.core.policy.DisplayAdjustmentParams
import com.kana.meta.core.policy.DohProvider
import com.kana.meta.core.policy.IspBypassMode
import com.kana.meta.core.policy.IspBypassPolicy
import com.kana.meta.core.policy.LauncherIconPreset
import com.kana.meta.core.policy.LibraryDisplayMode
import com.kana.meta.core.policy.LibraryGroupBy
import com.kana.meta.core.policy.OnboardingDefaults
import com.kana.meta.core.policy.PinLockGracePeriod
import com.kana.meta.core.policy.ReaderBackgroundMode
import com.kana.meta.core.policy.ReaderColorPreset
import com.kana.meta.core.policy.ReaderSpreadMode
import com.kana.meta.core.policy.ReaderTapInvertMode
import com.kana.meta.core.policy.ReaderTapZoneLayout
import com.kana.meta.core.policy.ReaderVisualPolicy
import com.kana.meta.core.policy.SavedImageConfig
import com.kana.meta.core.policy.ThemePolicy
import com.kana.meta.core.util.UrlUtils
import com.kana.meta.platform.KeyValueStore
import com.kana.meta.platform.KeyValueStoreFactory
import com.kana.meta.platform.MetaPlatformPaths
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformPaths
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ImageCacheTtlOption(val hours: Int, val label: String) {
    ONE_HOUR(1, "1 Hour"),
    TWO_HOURS(2, "2 Hours"),
    SIX_HOURS(6, "6 Hours"),
    TWENTY_FOUR_HOURS(24, "24 Hours"),
    NEVER(0, "Never");

    val ttlMillis: Long
        get() = if (hours <= 0) 0L else hours.toLong() * 3_600_000L

    companion object {
        fun fromHours(hours: Int): ImageCacheTtlOption =
            entries.firstOrNull { it.hours == hours } ?: TWO_HOURS
    }
}

enum class MaxImageCacheSizeOption(val megabytes: Int, val label: String) {
    MB_200(200, "200 MB"),
    MB_400(400, "400 MB"),
    MB_640(640, "640 MB"),
    GB_1(1024, "1 GB");

    val maxBytes: Long
        get() = megabytes.toLong() * 1024L * 1024L

    companion object {
        fun fromMegabytes(mb: Int): MaxImageCacheSizeOption =
            entries.firstOrNull { it.megabytes == mb } ?: MB_640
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
    val externalArchivesPath: String = "",
    val externalArchivesBookmarkBase64: String = "",
    val downloadFormat: GalleryDownloadFormat = GalleryDownloadFormat.FOLDER,
    val autoBackupFrequency: AutoBackupFrequency = AutoBackupFrequency.OFF,
    val lastAutoBackupMillis: Long = 0L,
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
    val readerTapZoneLayout: ReaderTapZoneLayout = ReaderTapZoneLayout.RIGHT_AND_LEFT,
    val readerTapInvertMode: ReaderTapInvertMode = ReaderTapInvertMode.NONE,
    val readerNavigateToPan: Boolean = true,
    val readerConfirmExitOnBack: Boolean = true,
    val readerLeftHandedControls: Boolean = false,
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
    val readerAutoScrollSpeedDp: Int = 90,
    val volumeYieldToPlayingMedia: Boolean = true,
    val rememberLastTabOnLaunch: Boolean = false,
    val lastActiveTabName: String = "HOME",
    val libraryDisplayMode: LibraryDisplayMode = LibraryDisplayMode.COMFORTABLE,
    val libraryGroupBy: LibraryGroupBy = LibraryGroupBy.NONE,
    val collapsedLibraryGroupKeys: Set<String> = emptySet(),
    val lastReadGalleryId: Int = 0,
    val lastReadLocalPath: String = "",
    val recordDetailViewsInHistory: Boolean = true,
    val launcherIconPreset: LauncherIconPreset = LauncherIconPreset.DEFAULT,
    val pinLockGracePeriod: PinLockGracePeriod = PinLockGracePeriod.IMMEDIATELY,
    val reduceMotion: Boolean = false,
    val slideToUnlockEnabled: Boolean = true,
    val imageCacheTtlOption: ImageCacheTtlOption = ImageCacheTtlOption.TWO_HOURS,
    val maxImageCacheSizeOption: MaxImageCacheSizeOption = MaxImageCacheSizeOption.MB_640,
    val dismissedOtaVersionCode: Int = 0,
    val dismissedOtaCommitSha: String = ""
) {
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

    val effectiveHistoryCap: Int
        get() = if (historyUnlimited) 0 else maxHistorySize.coerceAtLeast(1)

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
        return IspBypassPolicy.resolveEffectiveMode(
            configuredMode = configuredBypassModeFor(isCellular),
            autoResolvedMode = autoResolvedBypassModeFor(isCellular)
        )
    }
}

class SettingsStore(
    val prefs: KeyValueStore = KeyValueStoreFactory.open(PREFS_NAME, secure = false),
    private val paths: MetaPlatformPaths = PlatformPaths,
    private val proxyAuthPrefs: KeyValueStore = KeyValueStoreFactory.open(PROXY_AUTH_PREFS_NAME, secure = true)
) {
    private val _state = MutableStateFlow(readSnapshot())
    val state: StateFlow<MetaSettingsSnapshot> = _state.asStateFlow()

    val current: MetaSettingsSnapshot
        get() = _state.value

    init {
        UrlUtils.configuredMirror = _state.value.siteMirror
    }

    fun refresh() {
        val snap = readSnapshot()
        UrlUtils.configuredMirror = snap.siteMirror
        _state.value = snap
    }

    fun hasExplicitOnboardingKey(): Boolean = prefs.contains(KEY_ONBOARDING_COMPLETED)

    fun hasLastVersion(): Boolean = prefs.contains(KEY_LAST_VERSION)

    fun setThemeMode(mode: ThemeMode) {
        val nextLastDark = ThemePolicy.resolveNextLastDarkPref(mode, current.lastDarkThemePref)
        prefs.edit {
            putString(KEY_THEME_SELECT, mode.prefValue)
            putBoolean(KEY_BLACK_THEME, ThemePolicy.toBlackThemeFlag(mode))
            putString(KEY_LAST_DARK_THEME, nextLastDark)
        }
        _state.value = _state.value.copy(themeMode = mode, lastDarkThemePref = nextLastDark)
    }

    fun toggleDarkLightMode(): ThemeMode {
        val target = ThemePolicy.resolveCycleNextMode(current.themeMode)
        setThemeMode(target)
        return target
    }

    fun setOnboardingCompleted(completed: Boolean) {
        prefs.edit { putBoolean(KEY_ONBOARDING_COMPLETED, completed) }
        _state.value = _state.value.copy(onboardingCompleted = completed)
    }

    fun setDefaultSortType(sort: SortType) {
        prefs.edit {
            putString(KEY_DEFAULT_SORT_TYPE, sort.prefValue)
            putInt(KEY_IS_BY_POPULAR, sort.ordinal)
        }
        _state.value = _state.value.copy(defaultSortType = sort)
    }

    fun setFeedLanguage(language: Language) {
        val normalized = if (language == Language.UNKNOWN) Language.ALL else language
        prefs.edit {
            putString(KEY_FEED_LANGUAGE, normalized.name)
            putInt(KEY_ONLY_LANGUAGE, normalized.ordinal)
        }
        _state.value = _state.value.copy(feedLanguage = normalized)
    }

    fun setTitleType(titleType: TitleType) {
        prefs.edit { putString(KEY_TITLE_TYPE, titleType.prefValue) }
        _state.value = _state.value.copy(titleType = titleType)
    }

    fun setReadingMode(mode: ReadingMode) {
        prefs.edit { putInt(KEY_ZOOM_SCROLL_TYPE, mode.prefValue) }
        _state.value = _state.value.copy(readingMode = mode)
    }

    fun setUseRtl(rtl: Boolean) {
        prefs.edit { putBoolean(KEY_USE_RTL, rtl) }
        _state.value = _state.value.copy(useRtl = rtl)
    }

    fun setDetailPreviewColumns(columns: Int) {
        val clamped = OnboardingDefaults.clampColumnCount(columns)
        prefs.edit { putInt(KEY_COLUMN_COUNT, clamped) }
        _state.value = _state.value.copy(detailPreviewColumns = clamped)
    }

    fun setDefaultZoomPercent(percent: Int) {
        val clamped = percent.coerceIn(100, 400)
        prefs.edit { putInt(KEY_DEFAULT_ZOOM, clamped) }
        _state.value = _state.value.copy(defaultZoomPercent = clamped)
    }

    fun setOffscreenLimit(limit: Int) {
        val clamped = limit.coerceIn(1, 20)
        prefs.edit { putInt(KEY_OFFSCREEN_LIMIT, clamped) }
        _state.value = _state.value.copy(offscreenLimit = clamped)
    }

    fun setZoomOneColumn(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_ZOOM_ONE_COLUMN, enabled) }
        _state.value = _state.value.copy(zoomOneColumn = enabled)
    }

    fun setVolumeOverride(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_VOLUME_OVERRIDE, enabled) }
        _state.value = _state.value.copy(volumeOverride = enabled)
    }

    fun flipVolumeSide(): Boolean {
        val next = !current.volumeSide
        prefs.edit { putBoolean(KEY_VOLUME_SIDE, next) }
        _state.value = _state.value.copy(volumeSide = next)
        return next
    }

    fun setDisableLock(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_DISABLE_LOCK, enabled) }
        _state.value = _state.value.copy(disableLock = enabled)
    }

    fun setEdgeTapZones(enabled: Boolean) {
        val nextLayout = if (enabled) ReaderTapZoneLayout.RIGHT_AND_LEFT else ReaderTapZoneLayout.DISABLED
        prefs.edit {
            putBoolean(KEY_CHANGE_PAGE_BUTTONS, enabled)
            putInt(KEY_READER_TAP_ZONE_LAYOUT, nextLayout.storageKey)
        }
        _state.value = _state.value.copy(
            edgeTapZones = enabled,
            readerTapZoneLayout = nextLayout
        )
    }

    fun setReaderTapZoneLayout(layout: ReaderTapZoneLayout) {
        val edgeEnabled = layout != ReaderTapZoneLayout.DISABLED
        prefs.edit {
            putInt(KEY_READER_TAP_ZONE_LAYOUT, layout.storageKey)
            putBoolean(KEY_CHANGE_PAGE_BUTTONS, edgeEnabled)
        }
        _state.value = _state.value.copy(
            readerTapZoneLayout = layout,
            edgeTapZones = edgeEnabled
        )
    }

    fun setReaderTapInvertMode(mode: ReaderTapInvertMode) {
        prefs.edit { putInt(KEY_READER_TAP_INVERT, mode.storageKey) }
        _state.value = _state.value.copy(readerTapInvertMode = mode)
    }

    fun setReaderNavigateToPan(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_READER_NAVIGATE_TO_PAN, enabled) }
        _state.value = _state.value.copy(readerNavigateToPan = enabled)
    }

    fun setReaderConfirmExitOnBack(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_READER_CONFIRM_EXIT_BACK, enabled) }
        _state.value = _state.value.copy(readerConfirmExitOnBack = enabled)
    }

    fun setReaderLeftHandedControls(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_READER_LEFT_HANDED, enabled) }
        _state.value = _state.value.copy(readerLeftHandedControls = enabled)
    }

    fun setReaderAutoCropBorders(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_READER_AUTO_CROP, enabled) }
        _state.value = _state.value.copy(readerAutoCropBorders = enabled)
    }

    fun setReaderSpreadMode(mode: ReaderSpreadMode) {
        prefs.edit { putInt(KEY_READER_SPREAD_MODE, mode.storageKey) }
        _state.value = _state.value.copy(readerSpreadMode = mode)
    }

    fun setReaderSpreadCoverSingle(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_READER_SPREAD_COVER_SINGLE, enabled) }
        _state.value = _state.value.copy(readerSpreadCoverSingle = enabled)
    }

    fun setReaderBackgroundMode(mode: ReaderBackgroundMode) {
        prefs.edit { putInt(KEY_READER_BG_MODE, mode.storageKey) }
        _state.value = _state.value.copy(readerBackgroundMode = mode)
    }

    fun setReaderColorPreset(preset: ReaderColorPreset) {
        prefs.edit { putInt(KEY_READER_COLOR_PRESET, preset.storageKey) }
        _state.value = _state.value.copy(readerColorPreset = preset)
    }

    fun setReaderCustomFilterArgb(argb: Int) {
        prefs.edit { putInt(KEY_READER_CUSTOM_FILTER_ARGB, argb) }
        _state.value = _state.value.copy(readerCustomFilterArgb = argb)
    }

    fun setReaderBrightnessLevel(level: Int) {
        val clamped = level.coerceIn(ReaderVisualPolicy.MIN_BRIGHTNESS, ReaderVisualPolicy.MAX_BRIGHTNESS)
        if (current.readerBrightnessLevel == clamped) return
        prefs.edit { putInt(KEY_READER_BRIGHTNESS_LEVEL, clamped) }
        _state.value = _state.value.copy(readerBrightnessLevel = clamped)
    }

    fun setReaderContrast(value: Int) {
        val clamped = value.coerceIn(ReaderVisualPolicy.MIN_CONTRAST, ReaderVisualPolicy.MAX_CONTRAST)
        if (current.readerContrast == clamped) return
        prefs.edit { putInt(KEY_READER_CONTRAST, clamped) }
        _state.value = _state.value.copy(readerContrast = clamped)
    }

    fun setReaderSaturation(value: Int) {
        val clamped = value.coerceIn(ReaderVisualPolicy.MIN_SATURATION, ReaderVisualPolicy.MAX_SATURATION)
        if (current.readerSaturation == clamped) return
        prefs.edit { putInt(KEY_READER_SATURATION, clamped) }
        _state.value = _state.value.copy(readerSaturation = clamped)
    }

    fun setReaderWarmth(value: Int) {
        val clamped = value.coerceIn(ReaderVisualPolicy.MIN_WARMTH, ReaderVisualPolicy.MAX_WARMTH)
        if (current.readerWarmth == clamped) return
        prefs.edit { putInt(KEY_READER_WARMTH, clamped) }
        _state.value = _state.value.copy(readerWarmth = clamped)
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
        _state.value = _state.value.copy(
            readerColorPreset = params.colorPreset,
            readerCustomFilterArgb = params.customFilterArgb,
            readerBrightnessLevel = clampedBrightness,
            readerContrast = clampedContrast,
            readerSaturation = clampedSaturation,
            readerWarmth = clampedWarmth,
            readerBackgroundMode = params.backgroundMode
        )
    }

    fun setReaderBleedCutout(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_READER_BLEED_CUTOUT, enabled) }
        _state.value = _state.value.copy(readerBleedCutout = enabled)
    }

    fun setReaderAutoWebtoonDetect(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_READER_AUTO_WEBTOON, enabled) }
        _state.value = _state.value.copy(readerAutoWebtoonDetect = enabled)
    }

    fun setReaderAutoScrollSpeedDp(speedDp: Int) {
        val clamped = speedDp.coerceIn(30, 360)
        prefs.edit { putInt(KEY_READER_AUTOSCROLL_SPEED, clamped) }
        _state.value = _state.value.copy(readerAutoScrollSpeedDp = clamped)
    }

    fun setVolumeYieldToPlayingMedia(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_VOLUME_YIELD_MEDIA, enabled) }
        _state.value = _state.value.copy(volumeYieldToPlayingMedia = enabled)
    }

    fun setRememberLastTabOnLaunch(enabled: Boolean) {
        if (current.rememberLastTabOnLaunch == enabled) return
        prefs.edit { putBoolean(KEY_REMEMBER_LAST_TAB, enabled) }
        _state.value = _state.value.copy(rememberLastTabOnLaunch = enabled)
    }

    fun setLastActiveTabName(tabName: String) {
        val cleaned = tabName.trim().uppercase().ifEmpty { "HOME" }
        if (current.lastActiveTabName == cleaned) return
        prefs.edit { putString(KEY_LAST_ACTIVE_TAB, cleaned) }
        _state.value = _state.value.copy(lastActiveTabName = cleaned)
    }

    fun setLibraryDisplayMode(mode: LibraryDisplayMode) {
        if (current.libraryDisplayMode == mode) return
        prefs.edit { putInt(KEY_LIBRARY_DISPLAY_MODE, mode.storageKey) }
        _state.value = _state.value.copy(libraryDisplayMode = mode)
    }

    fun setLibraryGroupBy(groupBy: LibraryGroupBy) {
        if (current.libraryGroupBy == groupBy) return
        prefs.edit { putInt(KEY_LIBRARY_GROUP_BY, groupBy.storageKey) }
        _state.value = _state.value.copy(libraryGroupBy = groupBy)
    }

    fun toggleCollapsedLibraryGroupKey(groupKey: String) {
        if (groupKey.isBlank()) return
        val next = LinkedHashSet(current.collapsedLibraryGroupKeys)
        if (!next.add(groupKey)) {
            next.remove(groupKey)
        }
        prefs.edit { putStringSet(KEY_COLLAPSED_LIBRARY_GROUPS, next) }
        _state.value = _state.value.copy(collapsedLibraryGroupKeys = next)
    }

    fun expandAllLibraryGroups() {
        if (current.collapsedLibraryGroupKeys.isEmpty()) return
        prefs.edit { remove(KEY_COLLAPSED_LIBRARY_GROUPS) }
        _state.value = _state.value.copy(collapsedLibraryGroupKeys = emptySet())
    }

    fun setLastReadTarget(galleryId: Int, localPath: String?) {
        val safeId = galleryId.coerceAtLeast(0)
        val safePath = localPath?.trim().orEmpty()
        if (current.lastReadGalleryId == safeId && current.lastReadLocalPath == safePath) return
        prefs.edit {
            putInt(KEY_LAST_READ_GALLERY_ID, safeId)
            putString(KEY_LAST_READ_LOCAL_PATH, safePath)
        }
        _state.value = _state.value.copy(lastReadGalleryId = safeId, lastReadLocalPath = safePath)
    }

    fun setShowTitles(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_SHOW_TITLES, enabled) }
        _state.value = _state.value.copy(showTitles = enabled)
    }

    fun setKeepSearchHistory(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_KEEP_HISTORY, enabled) }
        _state.value = _state.value.copy(keepSearchHistory = enabled)
    }

    fun setRecordDetailViewsInHistory(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_RECORD_DETAIL_IN_HISTORY, enabled) }
        _state.value = _state.value.copy(recordDetailViewsInHistory = enabled)
    }

    fun setExactTagMatch(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_PRECISE_TAG, enabled) }
        _state.value = _state.value.copy(exactTagMatch = enabled)
    }

    fun setRemoveAvoidedGalleries(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_REMOVE_IGNORED, enabled) }
        _state.value = _state.value.copy(removeAvoidedGalleries = enabled)
    }

    fun setIgnoreOtherTagsOnClick(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_IGNORE_TAGS, enabled) }
        _state.value = _state.value.copy(ignoreOtherTagsOnClick = enabled)
    }

    fun setUseAccountTags(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_USE_ACCOUNT_TAGS, enabled) }
        _state.value = _state.value.copy(useAccountTags = enabled)
    }

    fun setFavoriteTagLimit(limit: Int) {
        val clamped = limit.coerceIn(0, 30)
        prefs.edit { putInt(KEY_FAVORITE_LIMIT, clamped) }
        _state.value = _state.value.copy(favoriteTagLimit = clamped)
    }

    fun setMaxHistorySize(cap: Int) {
        val safePositive = cap.coerceIn(1, 1000)
        prefs.edit {
            putInt(KEY_MAX_HISTORY_SIZE, safePositive)
            putBoolean(KEY_HISTORY_UNLIMITED, false)
        }
        _state.value = _state.value.copy(maxHistorySize = safePositive, historyUnlimited = false)
    }

    fun setHistoryUnlimited(unlimited: Boolean) {
        val nextCap = if (unlimited) {
            maxOf(current.maxHistorySize, 1000).coerceIn(1, 1000)
        } else if (current.maxHistorySize <= 0) {
            1000
        } else {
            current.maxHistorySize
        }
        prefs.edit {
            putBoolean(KEY_HISTORY_UNLIMITED, unlimited)
            putInt(KEY_MAX_HISTORY_SIZE, nextCap)
        }
        _state.value = _state.value.copy(historyUnlimited = unlimited, maxHistorySize = nextCap)
    }

    fun setInfiniteScrollHome(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_INFINITE_SCROLL_MAIN, enabled) }
        _state.value = _state.value.copy(infiniteScrollHome = enabled)
    }

    fun setInfiniteScrollFavorite(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_INFINITE_SCROLL_FAVO, enabled) }
        _state.value = _state.value.copy(infiniteScrollFavorite = enabled)
    }

    fun setGridColumn(key: String, count: Int) {
        val clamped = count.coerceIn(1, 8)
        prefs.edit { putInt(key, clamped) }
        val s = _state.value
        _state.value = when (key) {
            KEY_COL_PORT_MAIN -> s.copy(colPortMain = clamped.coerceIn(1, 6))
            KEY_COL_LAND_MAIN -> s.copy(colLandMain = clamped)
            KEY_COL_PORT_DOWN -> s.copy(colPortDownload = clamped.coerceIn(1, 6))
            KEY_COL_LAND_DOWN -> s.copy(colLandDownload = clamped)
            KEY_COL_PORT_FAVO -> s.copy(colPortFavorite = clamped.coerceIn(1, 6))
            KEY_COL_LAND_FAVO -> s.copy(colLandFavorite = clamped)
            KEY_COL_PORT_HIST -> s.copy(colPortHistory = clamped.coerceIn(1, 6))
            KEY_COL_LAND_HIST -> s.copy(colLandHistory = clamped)
            KEY_COL_PORT_STAT -> s.copy(colPortStatus = clamped.coerceIn(1, 6))
            KEY_COL_LAND_STAT -> s.copy(colLandStatus = clamped)
            else -> s
        }
    }

    fun setWifiUsage(usage: DataUsageType) {
        prefs.edit { putInt(KEY_WIFI_USAGE, usage.ordinal) }
        _state.value = _state.value.copy(wifiUsage = usage)
    }

    fun setMobileUsage(usage: DataUsageType) {
        prefs.edit { putInt(KEY_MOBILE_USAGE, usage.ordinal) }
        _state.value = _state.value.copy(mobileUsage = usage)
    }

    fun setMaxNotifications(count: Int) {
        val clamped = count.coerceIn(1, 50)
        prefs.edit { putInt(KEY_MAX_NOTIFICATION, clamped) }
        _state.value = _state.value.copy(maxNotifications = clamped)
    }

    fun setHideMultitasking(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_HIDE_MULTITASKING, enabled) }
        _state.value = _state.value.copy(hideMultitasking = enabled)
    }

    fun setHasCredentialsLock(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_HAS_CREDENTIALS, enabled) }
        _state.value = _state.value.copy(hasCredentialsLock = enabled)
    }

    fun setFakeCalculatorIcon(enabled: Boolean) {
        val nextPreset = if (enabled) {
            LauncherIconPreset.CALCULATOR
        } else if (current.launcherIconPreset == LauncherIconPreset.CALCULATOR) {
            LauncherIconPreset.DEFAULT
        } else {
            current.launcherIconPreset
        }
        prefs.edit {
            putBoolean(KEY_FAKE_ICON, enabled)
            putString(KEY_LAUNCHER_ICON_PRESET, nextPreset.storageKey)
        }
        _state.value = _state.value.copy(
            fakeCalculatorIcon = enabled,
            launcherIconPreset = nextPreset
        )
    }

    fun setLauncherIconPreset(preset: LauncherIconPreset) {
        val disguised = preset == LauncherIconPreset.CALCULATOR
        prefs.edit {
            putString(KEY_LAUNCHER_ICON_PRESET, preset.storageKey)
            putBoolean(KEY_FAKE_ICON, disguised)
        }
        _state.value = _state.value.copy(
            launcherIconPreset = preset,
            fakeCalculatorIcon = disguised
        )
    }

    fun setPinLockGracePeriod(gracePeriod: PinLockGracePeriod) {
        prefs.edit { putInt(KEY_PIN_LOCK_GRACE, gracePeriod.storageKey) }
        _state.value = _state.value.copy(pinLockGracePeriod = gracePeriod)
    }

    fun setReduceMotion(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_REDUCE_MOTION, enabled) }
        _state.value = _state.value.copy(reduceMotion = enabled)
    }

    fun setSlideToUnlockEnabled(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_SLIDE_TO_UNLOCK, enabled) }
        _state.value = _state.value.copy(slideToUnlockEnabled = enabled)
    }

    fun setDismissedOtaCandidate(versionCode: Int, commitSha: String) {
        val cleanSha = commitSha.trim()
        prefs.edit {
            putInt(KEY_DISMISSED_OTA_VERSION_CODE, versionCode.coerceAtLeast(0))
            putString(KEY_DISMISSED_OTA_COMMIT_SHA, cleanSha)
        }
        _state.value = _state.value.copy(
            dismissedOtaVersionCode = versionCode.coerceAtLeast(0),
            dismissedOtaCommitSha = cleanSha
        )
    }

    fun setAppLanguageTag(tag: String) {
        prefs.edit { putString(KEY_LANGUAGE, tag) }
        _state.value = _state.value.copy(appLanguageTag = tag)
    }

    fun setSavePath(path: String) {
        prefs.edit { putString(KEY_SAVE_PATH, path) }
        _state.value = _state.value.copy(savePath = path)
    }

    fun setSavedImageDestination(dest: SavedImageConfig.Destination) {
        prefs.edit { putString(SavedImageConfig.PREF_KEY_MODE, dest.prefValue) }
        _state.value = _state.value.copy(savedImageMode = dest)
    }

    fun setSavedImageCustomTree(uriString: String, label: String) {
        prefs.edit {
            putString(SavedImageConfig.PREF_KEY_MODE, SavedImageConfig.Destination.CUSTOM_SAF.prefValue)
            putString(SavedImageConfig.PREF_KEY_TREE_URI, uriString)
            putString(SavedImageConfig.PREF_KEY_TREE_LABEL, label)
        }
        _state.value = _state.value.copy(
            savedImageMode = SavedImageConfig.Destination.CUSTOM_SAF,
            savedImageTreeUri = uriString,
            savedImageTreeLabel = label
        )
    }

    fun setLocalSortConfig(config: LocalSortConfig) {
        prefs.edit { putInt(KEY_LOCAL_SORT_TYPE, config.encode()) }
        _state.value = _state.value.copy(localSortConfig = config)
    }

    fun setFavoriteSyncBaselineReady(ready: Boolean) {
        prefs.edit { putBoolean(KEY_FAVORITE_SYNC_BASELINE_READY, ready) }
        _state.value = _state.value.copy(favoriteSyncBaselineReady = ready)
    }

    fun setSiteMirror(mirror: String) {
        val cleaned = mirror.trim().ifEmpty { UrlUtils.ORIGINAL_HOST }
        prefs.edit { putString(KEY_SITE_MIRROR, cleaned) }
        UrlUtils.configuredMirror = cleaned
        _state.value = _state.value.copy(siteMirror = cleaned)
    }

    fun setLastVersion(versionName: String) {
        prefs.edit { putString(KEY_LAST_VERSION, versionName) }
        _state.value = _state.value.copy(lastVersion = versionName)
    }

    fun updateTagsSyncState(syncTimeMillis: Long, tagsVersion: Int) {
        prefs.edit {
            putLong(KEY_LAST_SYNC, syncTimeMillis)
            putInt(KEY_LAST_TAGS_VERSION, tagsVersion)
        }
        _state.value = _state.value.copy(lastSyncMillis = syncTimeMillis, lastTagsVersion = tagsVersion)
    }

    fun setMaxKnownId(id: Int) {
        if (id > current.maxKnownId) {
            prefs.edit { putInt(KEY_MAX_ID, id) }
            _state.value = _state.value.copy(maxKnownId = id)
        }
    }

    fun setCheckUpdateOnStartup(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_CHECK_UPDATE, enabled) }
        _state.value = _state.value.copy(checkUpdateOnStartup = enabled)
    }

    fun setReceiveBetaUpdates(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_BETA_UPDATES, enabled) }
        _state.value = _state.value.copy(receiveBetaUpdates = enabled)
    }

    fun setExternalArchivesPath(path: String) {
        val cleaned = path.trim()
        prefs.edit {
            putString(KEY_EXTERNAL_ARCHIVES_PATH, cleaned)
            if (cleaned.isEmpty()) {
                putString(KEY_EXTERNAL_ARCHIVES_BOOKMARK, "")
            }
        }
        _state.value = _state.value.copy(
            externalArchivesPath = cleaned,
            externalArchivesBookmarkBase64 = if (cleaned.isEmpty()) "" else _state.value.externalArchivesBookmarkBase64
        )
    }

    fun setExternalArchivesFolder(path: String, bookmarkBase64: String) {
        val cleanedPath = path.trim()
        val cleanedBookmark = if (cleanedPath.isEmpty()) "" else bookmarkBase64.trim()
        prefs.edit {
            putString(KEY_EXTERNAL_ARCHIVES_PATH, cleanedPath)
            putString(KEY_EXTERNAL_ARCHIVES_BOOKMARK, cleanedBookmark)
        }
        _state.value = _state.value.copy(
            externalArchivesPath = cleanedPath,
            externalArchivesBookmarkBase64 = cleanedBookmark
        )
    }

    fun setDownloadFormat(format: GalleryDownloadFormat) {
        prefs.edit { putString(KEY_DOWNLOAD_FORMAT, format.prefValue) }
        _state.value = _state.value.copy(downloadFormat = format)
    }

    fun setAutoBackupFrequency(frequency: AutoBackupFrequency) {
        prefs.edit { putString(KEY_AUTO_BACKUP_FREQ, frequency.prefValue) }
        _state.value = _state.value.copy(autoBackupFrequency = frequency)
    }

    fun setLastAutoBackupMillis(millis: Long) {
        val safe = millis.coerceAtLeast(0L)
        prefs.edit { putLong(KEY_LAST_AUTO_BACKUP_MS, safe) }
        _state.value = _state.value.copy(lastAutoBackupMillis = safe)
    }

    fun setIspBypassEnabled(enabled: Boolean) {
        if (current.ispBypassEnabled == enabled && prefs.contains(KEY_ISP_BYPASS_ENABLED)) return
        prefs.edit { putBoolean(KEY_ISP_BYPASS_ENABLED, enabled) }
        _state.value = _state.value.copy(ispBypassEnabled = enabled)
    }

    fun setIspBypassUserExplicitOptOut(optOut: Boolean) {
        prefs.edit { putBoolean(KEY_ISP_BYPASS_USER_OPT_OUT, optOut) }
        _state.value = _state.value.copy(ispBypassUserExplicitOptOut = optOut)
    }

    fun setIspBypassMode(mode: IspBypassMode) {
        prefs.edit {
            putInt(KEY_ISP_BYPASS_MODE, mode.storageKey)
            putInt(KEY_ISP_BYPASS_WIFI_MODE, mode.storageKey)
            putInt(KEY_ISP_BYPASS_CELLULAR_MODE, mode.storageKey)
        }
        _state.value = _state.value.copy(
            ispBypassMode = mode,
            ispBypassWifiMode = mode,
            ispBypassCellularMode = mode
        )
    }

    fun setIspBypassModeForProfile(isCellular: Boolean, mode: IspBypassMode) {
        val key = if (isCellular) KEY_ISP_BYPASS_CELLULAR_MODE else KEY_ISP_BYPASS_WIFI_MODE
        prefs.edit {
            putInt(key, mode.storageKey)
            putInt(KEY_ISP_BYPASS_MODE, mode.storageKey)
        }
        _state.value = if (isCellular) {
            _state.value.copy(ispBypassMode = mode, ispBypassCellularMode = mode)
        } else {
            _state.value.copy(ispBypassMode = mode, ispBypassWifiMode = mode)
        }
    }

    fun setIspBypassAutoResolvedMode(mode: IspBypassMode) {
        val concrete = if (mode == IspBypassMode.AUTO) IspBypassMode.TLS_RECORD_SPLIT else mode
        prefs.edit {
            putInt(KEY_ISP_BYPASS_AUTO_RESOLVED_MODE, concrete.storageKey)
            putInt(KEY_ISP_BYPASS_WIFI_AUTO_MODE, concrete.storageKey)
            putInt(KEY_ISP_BYPASS_CELLULAR_AUTO_MODE, concrete.storageKey)
        }
        _state.value = _state.value.copy(
            ispBypassAutoResolvedMode = concrete,
            ispBypassWifiAutoResolvedMode = concrete,
            ispBypassCellularAutoResolvedMode = concrete
        )
    }

    fun setIspBypassAutoResolvedModeForProfile(isCellular: Boolean, mode: IspBypassMode) {
        val concrete = if (mode == IspBypassMode.AUTO) IspBypassMode.TLS_RECORD_SPLIT else mode
        val key = if (isCellular) KEY_ISP_BYPASS_CELLULAR_AUTO_MODE else KEY_ISP_BYPASS_WIFI_AUTO_MODE
        prefs.edit {
            putInt(key, concrete.storageKey)
            putInt(KEY_ISP_BYPASS_AUTO_RESOLVED_MODE, concrete.storageKey)
        }
        _state.value = if (isCellular) {
            _state.value.copy(ispBypassAutoResolvedMode = concrete, ispBypassCellularAutoResolvedMode = concrete)
        } else {
            _state.value.copy(ispBypassAutoResolvedMode = concrete, ispBypassWifiAutoResolvedMode = concrete)
        }
    }

    fun setDohProvider(provider: DohProvider) {
        if (current.dohProvider == provider && prefs.contains(KEY_DOH_PROVIDER)) return
        prefs.edit { putInt(KEY_DOH_PROVIDER, provider.storageKey) }
        _state.value = _state.value.copy(dohProvider = provider)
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
        _state.value = _state.value.copy(
            customProxyType = config.type,
            customProxyHost = cleanHost,
            customProxyPort = safePort,
            customProxyUsername = config.username,
            customProxyPassword = config.password
        )
    }

    fun defaultStorageRoot(): String = paths.documentsDir.toString()

    private fun readSnapshot(): MetaSettingsSnapshot {
        val defaultRoot = defaultStorageRoot()
        val rawSavePath = getStringSafe(KEY_SAVE_PATH, null)
        val readable = rawSavePath != null && PlatformFs.isReadableDirectory(rawSavePath)
        val effectiveSavePath = OnboardingDefaults.resolveSafeSavePath(
            savedPath = rawSavePath,
            currentPackageName = paths.bundleId,
            defaultPackageRoot = defaultRoot,
            isSavedPathReadable = readable,
            isIos = paths.isIos
        )
        val themeStr = getStringSafe(KEY_THEME_SELECT, null)
        val blackFlag = getBooleanSafe(KEY_BLACK_THEME, false)
        val themeMode = ThemePolicy.resolveStartupMode(themeStr, blackFlag)
        val lastDark = getStringSafe(KEY_LAST_DARK_THEME, if (themeMode == ThemeMode.AMOLED) "black" else "dark")
            ?: "dark"

        val defaultSortPref = getStringSafe(KEY_DEFAULT_SORT_TYPE, null)
        val defaultSort = if (!defaultSortPref.isNullOrBlank()) {
            SortType.fromPreferenceValue(defaultSortPref)
        } else {
            SortType.fromLegacyOrdinal(getIntSafe(KEY_IS_BY_POPULAR, 0))
        }

        val feedLangStr = getStringSafe(KEY_FEED_LANGUAGE, null)
        val feedLang = if (!feedLangStr.isNullOrBlank()) {
            Language.fromPrefName(feedLangStr)
        } else {
            Language.fromOrdinal(getIntSafe(KEY_ONLY_LANGUAGE, Language.ALL.ordinal))
        }

        val rawSavedImgMode = SavedImageConfig.parseDestination(
            getStringSafe(SavedImageConfig.PREF_KEY_MODE, null),
            paths.osApiLevel
        )
        val savedImgTree = getStringSafe(SavedImageConfig.PREF_KEY_TREE_URI, null)
        val effectiveSavedImgMode = SavedImageConfig.resolveEffectiveDestination(
            rawSavedImgMode,
            savedImgTree,
            paths.osApiLevel
        )
        val savedImgLabel = getStringSafe(SavedImageConfig.PREF_KEY_TREE_LABEL, null)
            ?.takeIf { it.isNotBlank() }
            ?: SavedImageConfig.extractDisplayLabelFromTreeUri(savedImgTree)

        val rawHistoryCap = getIntSafe(KEY_MAX_HISTORY_SIZE, 25)
        val hasExplicitUnlimited = prefs.contains(KEY_HISTORY_UNLIMITED)
        val historyUnlimited = if (hasExplicitUnlimited) {
            getBooleanSafe(KEY_HISTORY_UNLIMITED, false)
        } else {
            rawHistoryCap <= 0
        }
        val safeHistoryCap = if (rawHistoryCap <= 0) 1000 else rawHistoryCap.coerceIn(1, 1000)

        val baseBypassMode = IspBypassMode.fromStorageKey(
            getIntSafe(KEY_ISP_BYPASS_MODE, IspBypassMode.AUTO.storageKey)
        )
        val baseAutoMode = IspBypassMode.fromStorageKey(
            getIntSafe(KEY_ISP_BYPASS_AUTO_RESOLVED_MODE, IspBypassMode.TLS_RECORD_SPLIT.storageKey)
        ).let { if (it == IspBypassMode.AUTO) IspBypassMode.TLS_RECORD_SPLIT else it }
        val wifiMode = IspBypassMode.fromStorageKey(
            getIntSafe(KEY_ISP_BYPASS_WIFI_MODE, baseBypassMode.storageKey)
        )
        val wifiAutoMode = IspBypassMode.fromStorageKey(
            getIntSafe(KEY_ISP_BYPASS_WIFI_AUTO_MODE, baseAutoMode.storageKey)
        ).let { if (it == IspBypassMode.AUTO) IspBypassMode.TLS_RECORD_SPLIT else it }
        val cellMode = IspBypassMode.fromStorageKey(
            getIntSafe(KEY_ISP_BYPASS_CELLULAR_MODE, baseBypassMode.storageKey)
        )
        val cellAutoMode = IspBypassMode.fromStorageKey(
            getIntSafe(KEY_ISP_BYPASS_CELLULAR_AUTO_MODE, baseAutoMode.storageKey)
        ).let { if (it == IspBypassMode.AUTO) IspBypassMode.TLS_RECORD_SPLIT else it }
        val proxyUser = proxyAuthPrefs.getString(KEY_CUSTOM_PROXY_USERNAME, null)
            ?: getStringSafe(KEY_CUSTOM_PROXY_USERNAME, "").orEmpty()
        val proxyPass = proxyAuthPrefs.getString(KEY_CUSTOM_PROXY_PASSWORD, null)
            ?: getStringSafe(KEY_CUSTOM_PROXY_PASSWORD, "").orEmpty()

        val legacyEdgeTap = getBooleanSafe(KEY_CHANGE_PAGE_BUTTONS, true)
        val rawTapZoneOrdinal = getIntSafe(KEY_READER_TAP_ZONE_LAYOUT, -1)
        val readerTapZoneLayout = if (rawTapZoneOrdinal >= 0) {
            ReaderTapZoneLayout.fromStorageKey(rawTapZoneOrdinal)
        } else if (legacyEdgeTap) {
            ReaderTapZoneLayout.RIGHT_AND_LEFT
        } else {
            ReaderTapZoneLayout.DISABLED
        }
        val rawInvertOrdinal = getIntSafe(KEY_READER_TAP_INVERT, -1).let {
            if (it >= 0) it else getIntSafe(KEY_READER_TAP_INVERT_MODE_LEGACY, 0)
        }
        val readerTapInvertMode = ReaderTapInvertMode.fromStorageKey(rawInvertOrdinal)
        val confirmExit = if (prefs.contains(KEY_READER_CONFIRM_EXIT_BACK)) {
            getBooleanSafe(KEY_READER_CONFIRM_EXIT_BACK, true)
        } else {
            getBooleanSafe(KEY_READER_CONFIRM_EXIT_ON_BACK_LEGACY, true)
        }
        val leftHanded = if (prefs.contains(KEY_READER_LEFT_HANDED)) {
            getBooleanSafe(KEY_READER_LEFT_HANDED, false)
        } else {
            getBooleanSafe(KEY_READER_LEFT_HANDED_CONTROLS_LEGACY, false)
        }

        return MetaSettingsSnapshot(
            themeMode = themeMode,
            lastDarkThemePref = lastDark,
            onboardingCompleted = getBooleanSafe(KEY_ONBOARDING_COMPLETED, false),
            defaultSortType = defaultSort,
            feedLanguage = feedLang,
            titleType = TitleType.fromPrefValue(getStringSafe(KEY_TITLE_TYPE, "pretty")),
            readingMode = ReadingMode.fromPrefValue(getIntSafe(KEY_ZOOM_SCROLL_TYPE, 0)),
            useRtl = getBooleanSafe(KEY_USE_RTL, false),
            detailPreviewColumns = OnboardingDefaults.clampColumnCount(getIntSafe(KEY_COLUMN_COUNT, 2)),
            defaultZoomPercent = getIntSafe(KEY_DEFAULT_ZOOM, 100).coerceIn(100, 400),
            offscreenLimit = getIntSafe(KEY_OFFSCREEN_LIMIT, 5).coerceIn(1, 20),
            zoomOneColumn = getBooleanSafe(KEY_ZOOM_ONE_COLUMN, false),
            volumeOverride = getBooleanSafe(KEY_VOLUME_OVERRIDE, false),
            volumeSide = getBooleanSafe(KEY_VOLUME_SIDE, true),
            disableLock = getBooleanSafe(KEY_DISABLE_LOCK, false),
            edgeTapZones = getBooleanSafe(KEY_CHANGE_PAGE_BUTTONS, true),
            showTitles = getBooleanSafe(KEY_SHOW_TITLES, true),
            keepSearchHistory = getBooleanSafe(KEY_KEEP_HISTORY, true),
            exactTagMatch = getBooleanSafe(KEY_PRECISE_TAG, false),
            removeAvoidedGalleries = getBooleanSafe(KEY_REMOVE_IGNORED, true),
            ignoreOtherTagsOnClick = getBooleanSafe(KEY_IGNORE_TAGS, true),
            useAccountTags = getBooleanSafe(KEY_USE_ACCOUNT_TAGS, false),
            favoriteTagLimit = getIntSafe(KEY_FAVORITE_LIMIT, 10).coerceIn(0, 30),
            maxHistorySize = safeHistoryCap,
            historyUnlimited = historyUnlimited,
            infiniteScrollHome = getBooleanSafe(KEY_INFINITE_SCROLL_MAIN, false),
            infiniteScrollFavorite = getBooleanSafe(KEY_INFINITE_SCROLL_FAVO, false),
            colPortMain = getIntSafe(KEY_COL_PORT_MAIN, 2).coerceIn(1, 6),
            colLandMain = getIntSafe(KEY_COL_LAND_MAIN, 4).coerceIn(1, 8),
            colPortDownload = getIntSafe(KEY_COL_PORT_DOWN, 2).coerceIn(1, 6),
            colLandDownload = getIntSafe(KEY_COL_LAND_DOWN, 4).coerceIn(1, 8),
            colPortFavorite = getIntSafe(KEY_COL_PORT_FAVO, 2).coerceIn(1, 6),
            colLandFavorite = getIntSafe(KEY_COL_LAND_FAVO, 4).coerceIn(1, 8),
            colPortHistory = getIntSafe(KEY_COL_PORT_HIST, 2).coerceIn(1, 6),
            colLandHistory = getIntSafe(KEY_COL_LAND_HIST, 4).coerceIn(1, 8),
            colPortStatus = getIntSafe(KEY_COL_PORT_STAT, 2).coerceIn(1, 6),
            colLandStatus = getIntSafe(KEY_COL_LAND_STAT, 4).coerceIn(1, 8),
            wifiUsage = DataUsageType.fromOrdinal(getIntSafe(KEY_WIFI_USAGE, DataUsageType.FULL.ordinal)),
            mobileUsage = DataUsageType.fromOrdinal(getIntSafe(KEY_MOBILE_USAGE, DataUsageType.FULL.ordinal)),
            maxNotifications = getIntSafe(KEY_MAX_NOTIFICATION, 25).coerceIn(1, 50),
            hideMultitasking = getBooleanSafe(KEY_HIDE_MULTITASKING, false),
            hasCredentialsLock = getBooleanSafe(KEY_HAS_CREDENTIALS, false),
            fakeCalculatorIcon = getBooleanSafe(KEY_FAKE_ICON, false),
            appLanguageTag = getStringSafe(KEY_LANGUAGE, "default_value") ?: "default_value",
            savePath = effectiveSavePath,
            savedImageMode = effectiveSavedImgMode,
            savedImageTreeUri = savedImgTree,
            savedImageTreeLabel = savedImgLabel,
            localSortConfig = LocalSortConfig.decode(getIntSafe(KEY_LOCAL_SORT_TYPE, LocalSortConfig().encode())),
            favoriteSyncBaselineReady = getBooleanSafe(KEY_FAVORITE_SYNC_BASELINE_READY, false),
            siteMirror = getStringSafe(KEY_SITE_MIRROR, UrlUtils.ORIGINAL_HOST) ?: UrlUtils.ORIGINAL_HOST,
            lastVersion = getStringSafe(KEY_LAST_VERSION, "0.0.0") ?: "0.0.0",
            lastSyncMillis = getLongSafe(KEY_LAST_SYNC, 0L),
            lastTagsVersion = getIntSafe(KEY_LAST_TAGS_VERSION, -1),
            maxKnownId = getIntSafe(KEY_MAX_ID, 300000),
            checkUpdateOnStartup = getBooleanSafe(KEY_CHECK_UPDATE, true),
            receiveBetaUpdates = getBooleanSafe(KEY_BETA_UPDATES, DEFAULT_RECEIVE_BETA_UPDATES),
            externalArchivesPath = getStringSafe(KEY_EXTERNAL_ARCHIVES_PATH, "") ?: "",
            externalArchivesBookmarkBase64 = getStringSafe(KEY_EXTERNAL_ARCHIVES_BOOKMARK, "") ?: "",
            downloadFormat = GalleryDownloadFormat.fromPrefValue(getStringSafe(KEY_DOWNLOAD_FORMAT, null)),
            autoBackupFrequency = AutoBackupFrequency.fromPrefValue(getStringSafe(KEY_AUTO_BACKUP_FREQ, null)),
            lastAutoBackupMillis = getLongSafe(KEY_LAST_AUTO_BACKUP_MS, 0L),
            ispBypassEnabled = getBooleanSafe(KEY_ISP_BYPASS_ENABLED, false),
            ispBypassUserExplicitOptOut = getBooleanSafe(KEY_ISP_BYPASS_USER_OPT_OUT, false),
            ispBypassMode = baseBypassMode,
            ispBypassAutoResolvedMode = baseAutoMode,
            ispBypassWifiMode = wifiMode,
            ispBypassWifiAutoResolvedMode = wifiAutoMode,
            ispBypassCellularMode = cellMode,
            ispBypassCellularAutoResolvedMode = cellAutoMode,
            dohProvider = DohProvider.fromStorageKey(getIntSafe(KEY_DOH_PROVIDER, DohProvider.CLOUDFLARE.storageKey)),
            customProxyType = CustomProxyType.fromStorageKey(
                getIntSafe(KEY_CUSTOM_PROXY_TYPE, CustomProxyType.NONE.storageKey)
            ),
            customProxyHost = getStringSafe(KEY_CUSTOM_PROXY_HOST, "")?.trim().orEmpty(),
            customProxyPort = getIntSafe(KEY_CUSTOM_PROXY_PORT, 0).coerceIn(0, 65535),
            customProxyUsername = proxyUser,
            customProxyPassword = proxyPass,
            readerTapZoneLayout = readerTapZoneLayout,
            readerTapInvertMode = readerTapInvertMode,
            readerNavigateToPan = getBooleanSafe(KEY_READER_NAVIGATE_TO_PAN, true),
            readerConfirmExitOnBack = confirmExit,
            readerLeftHandedControls = leftHanded,
            readerAutoCropBorders = getBooleanSafe(KEY_READER_AUTO_CROP, false),
            readerSpreadMode = ReaderSpreadMode.fromStorageKey(
                getIntSafe(KEY_READER_SPREAD_MODE, ReaderSpreadMode.SINGLE.storageKey)
            ),
            readerSpreadCoverSingle = getBooleanSafe(KEY_READER_SPREAD_COVER_SINGLE, true),
            readerBackgroundMode = ReaderBackgroundMode.fromStorageKey(
                getIntSafe(KEY_READER_BG_MODE, ReaderBackgroundMode.THEME.storageKey)
            ),
            readerColorPreset = ReaderColorPreset.fromStorageKey(
                getIntSafe(KEY_READER_COLOR_PRESET, ReaderColorPreset.OFF.storageKey)
            ),
            readerCustomFilterArgb = getIntSafe(KEY_READER_CUSTOM_FILTER_ARGB, ReaderVisualPolicy.DEFAULT_CUSTOM_FILTER_ARGB),
            readerBrightnessLevel = getIntSafe(KEY_READER_BRIGHTNESS_LEVEL, 0).coerceIn(
                ReaderVisualPolicy.MIN_BRIGHTNESS,
                ReaderVisualPolicy.MAX_BRIGHTNESS
            ),
            readerContrast = getIntSafe(KEY_READER_CONTRAST, 0).coerceIn(
                ReaderVisualPolicy.MIN_CONTRAST,
                ReaderVisualPolicy.MAX_CONTRAST
            ),
            readerSaturation = getIntSafe(KEY_READER_SATURATION, 0).coerceIn(
                ReaderVisualPolicy.MIN_SATURATION,
                ReaderVisualPolicy.MAX_SATURATION
            ),
            readerWarmth = getIntSafe(KEY_READER_WARMTH, 0).coerceIn(
                ReaderVisualPolicy.MIN_WARMTH,
                ReaderVisualPolicy.MAX_WARMTH
            ),
            readerBleedCutout = getBooleanSafe(KEY_READER_BLEED_CUTOUT, true),
            readerAutoWebtoonDetect = getBooleanSafe(KEY_READER_AUTO_WEBTOON, true),
            readerAutoScrollSpeedDp = getIntSafe(KEY_READER_AUTOSCROLL_SPEED, 90).coerceIn(30, 360),
            volumeYieldToPlayingMedia = getBooleanSafe(KEY_VOLUME_YIELD_MEDIA, true),
            rememberLastTabOnLaunch = getBooleanSafe(KEY_REMEMBER_LAST_TAB, false),
            lastActiveTabName = getStringSafe(KEY_LAST_ACTIVE_TAB, "HOME") ?: "HOME",
            libraryDisplayMode = LibraryDisplayMode.fromStorageKey(
                getIntSafe(KEY_LIBRARY_DISPLAY_MODE, LibraryDisplayMode.COMFORTABLE.storageKey)
            ),
            libraryGroupBy = LibraryGroupBy.fromStorageKey(
                getIntSafe(KEY_LIBRARY_GROUP_BY, LibraryGroupBy.NONE.storageKey)
            ),
            collapsedLibraryGroupKeys = prefs.getStringSet(KEY_COLLAPSED_LIBRARY_GROUPS, emptySet()).toSet(),
            lastReadGalleryId = getIntSafe(KEY_LAST_READ_GALLERY_ID, 0).coerceAtLeast(0),
            lastReadLocalPath = getStringSafe(KEY_LAST_READ_LOCAL_PATH, "")?.trim().orEmpty(),
            recordDetailViewsInHistory = getBooleanSafe(KEY_RECORD_DETAIL_IN_HISTORY, true),
            launcherIconPreset = LauncherIconPreset.fromStorageKey(
                getStringSafe(KEY_LAUNCHER_ICON_PRESET, null),
                legacyFakeCalculator = getBooleanSafe(KEY_FAKE_ICON, false)
            ),
            pinLockGracePeriod = PinLockGracePeriod.fromStorageKey(
                getIntSafe(KEY_PIN_LOCK_GRACE, PinLockGracePeriod.IMMEDIATELY.storageKey)
            ),
            reduceMotion = getBooleanSafe(KEY_REDUCE_MOTION, false),
            slideToUnlockEnabled = getBooleanSafe(KEY_SLIDE_TO_UNLOCK, true),
            imageCacheTtlOption = ImageCacheTtlOption.fromHours(
                getIntSafe(KEY_IMAGE_CACHE_TTL_HOURS, ImageCacheTtlOption.TWO_HOURS.hours)
            ),
            maxImageCacheSizeOption = MaxImageCacheSizeOption.fromMegabytes(
                getIntSafe(KEY_MAX_IMAGE_CACHE_MB, MaxImageCacheSizeOption.MB_640.megabytes)
            ),
            dismissedOtaVersionCode = getIntSafe(KEY_DISMISSED_OTA_VERSION_CODE, 0).coerceAtLeast(0),
            dismissedOtaCommitSha = getStringSafe(KEY_DISMISSED_OTA_COMMIT_SHA, "")?.trim().orEmpty()
        )
    }

    fun getIntSafe(key: String, default: Int): Int = prefs.getInt(key, default)
    fun getLongSafe(key: String, default: Long): Long = prefs.getLong(key, default)
    fun getBooleanSafe(key: String, default: Boolean): Boolean = prefs.getBoolean(key, default)
    fun getStringSafe(key: String, default: String?): String? = prefs.getString(key, default)

    fun setImageCacheTtlOption(option: ImageCacheTtlOption) {
        if (current.imageCacheTtlOption == option && prefs.contains(KEY_IMAGE_CACHE_TTL_HOURS)) return
        prefs.edit { putInt(KEY_IMAGE_CACHE_TTL_HOURS, option.hours) }
        _state.value = _state.value.copy(imageCacheTtlOption = option)
    }

    fun setMaxImageCacheSizeOption(option: MaxImageCacheSizeOption) {
        if (current.maxImageCacheSizeOption == option && prefs.contains(KEY_MAX_IMAGE_CACHE_MB)) return
        prefs.edit { putInt(KEY_MAX_IMAGE_CACHE_MB, option.megabytes) }
        _state.value = _state.value.copy(maxImageCacheSizeOption = option)
    }

    companion object {
        const val PREFS_NAME: String = "Settings"
        const val PROXY_AUTH_PREFS_NAME: String = "ProxyAuth"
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
        const val DEFAULT_RECEIVE_BETA_UPDATES: Boolean = false
        const val KEY_EXTERNAL_ARCHIVES_PATH: String = "meta_external_archives_path"
        const val KEY_EXTERNAL_ARCHIVES_BOOKMARK: String = "meta_external_archives_bookmark"
        const val KEY_DOWNLOAD_FORMAT: String = "meta_download_format"
        const val KEY_AUTO_BACKUP_FREQ: String = "meta_auto_backup_freq"
        const val KEY_LAST_AUTO_BACKUP_MS: String = "meta_last_auto_backup_ms"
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
        const val KEY_READER_TAP_ZONE_LAYOUT: String = "meta_reader_tap_zone_layout"
        const val KEY_READER_TAP_INVERT: String = "meta_reader_tap_invert"
        const val KEY_READER_TAP_INVERT_MODE_LEGACY: String = "meta_reader_tap_invert_mode"
        const val KEY_READER_NAVIGATE_TO_PAN: String = "meta_reader_navigate_to_pan"
        const val KEY_READER_CONFIRM_EXIT_BACK: String = "meta_reader_confirm_exit_back"
        const val KEY_READER_CONFIRM_EXIT_ON_BACK_LEGACY: String = "meta_reader_confirm_exit_on_back"
        const val KEY_READER_LEFT_HANDED: String = "meta_reader_left_handed"
        const val KEY_READER_LEFT_HANDED_CONTROLS_LEGACY: String = "meta_reader_left_handed_controls"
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
        const val KEY_VOLUME_YIELD_MEDIA: String = "meta_volume_yield_media"
        const val KEY_REMEMBER_LAST_TAB: String = "meta_remember_last_tab_on_launch"
        const val KEY_LAST_ACTIVE_TAB: String = "meta_last_active_tab"
        const val KEY_LIBRARY_DISPLAY_MODE: String = "meta_library_display_mode"
        const val KEY_LIBRARY_GROUP_BY: String = "meta_library_group_by"
        const val KEY_COLLAPSED_LIBRARY_GROUPS: String = "meta_collapsed_library_groups"
        const val KEY_LAST_READ_GALLERY_ID: String = "meta_last_read_gallery_id"
        const val KEY_LAST_READ_LOCAL_PATH: String = "meta_last_read_local_path"
        const val KEY_RECORD_DETAIL_IN_HISTORY: String = "meta_record_detail_in_history"
        const val KEY_LAUNCHER_ICON_PRESET: String = "meta_launcher_icon_preset"
        const val KEY_PIN_LOCK_GRACE: String = "meta_pin_lock_grace_period"
        const val KEY_REDUCE_MOTION: String = "meta_reduce_motion"
        const val KEY_SLIDE_TO_UNLOCK: String = "meta_slide_to_unlock"
        const val KEY_IMAGE_CACHE_TTL_HOURS: String = "meta_image_cache_ttl_hours"
        const val KEY_MAX_IMAGE_CACHE_MB: String = "meta_max_image_cache_mb"
        const val KEY_DISMISSED_OTA_VERSION_CODE: String = "meta_dismissed_ota_version_code"
        const val KEY_DISMISSED_OTA_COMMIT_SHA: String = "meta_dismissed_ota_commit_sha"
    }
}
