package com.kana.meta.ui.screens.shell

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.StatFs
import android.os.SystemClock
import android.provider.Settings
import androidx.core.net.toUri
import java.io.File
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.os.LocaleListCompat
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.kana.meta.BuildConfig
import com.kana.meta.R
import com.kana.meta.core.model.DataUsageType
import com.kana.meta.core.model.ImageCacheTtlOption
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.MaxImageCacheSizeOption
import com.kana.meta.core.model.ReadingMode
import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.ThemeMode
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.CustomProxyType
import com.kana.meta.core.policy.CustomUpstreamProxyConfig
import com.kana.meta.core.policy.CustomShortcutCropShape
import com.kana.meta.core.policy.DisplayAdjustmentParams
import com.kana.meta.core.policy.DohProvider
import com.kana.meta.core.policy.IspBypassMode
import com.kana.meta.core.policy.LauncherIconController
import com.kana.meta.core.policy.LauncherIconPreset
import com.kana.meta.core.policy.OtaUpdatePolicy
import com.kana.meta.core.policy.ReaderBackgroundMode
import com.kana.meta.core.policy.ReaderColorPreset
import com.kana.meta.core.policy.ReaderSpreadMode
import com.kana.meta.core.policy.ReaderTapZoneLayout
import com.kana.meta.core.policy.ReaderVisualPolicy
import com.kana.meta.core.policy.SavedImageConfig
import com.kana.meta.core.policy.ScrollFabVisibilityController
import com.kana.meta.core.policy.ScrollTopDispatchMode
import com.kana.meta.core.policy.SettingsSearchIndex
import com.kana.meta.core.util.FormattingUtils
import com.kana.meta.data.archive.GalleryDownloadFormat
import com.kana.meta.data.prefs.AppFontChoice
import com.kana.meta.data.prefs.PinLockGracePeriod
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.data.storage.BackupDiffPreview
import com.kana.meta.data.storage.BackupManager
import com.kana.meta.data.storage.BackupRestoreMode
import com.kana.meta.data.storage.DownloadRootStatus
import com.kana.meta.data.storage.LocalBackupEntry
import com.kana.meta.data.storage.StorageBreakdownSnapshot
import com.kana.meta.data.sync.MetaScrapeTagsWorker
import com.kana.meta.data.update.OtaPhase
import com.kana.meta.ui.components.BackupMigrationSheet
import com.kana.meta.ui.components.BackupRestoreDiffPreviewSheet
import com.kana.meta.ui.components.BeforeAfterMangaPreviewCard
import com.kana.meta.ui.components.ConfirmActionSheet
import com.kana.meta.ui.components.DirectionalContentTransition
import com.kana.meta.ui.components.FluentCard
import com.kana.meta.ui.components.FluentChip
import com.kana.meta.ui.components.FluentExpandableSection
import com.kana.meta.ui.components.FluentModalBottomSheet
import com.kana.meta.ui.components.FluentSegmentedTabPill
import com.kana.meta.ui.components.FluentSheetDragHandle
import com.kana.meta.ui.components.FluentSlider
import com.kana.meta.ui.components.FluentSwitch
import com.kana.meta.ui.components.FluentTabSegment
import com.kana.meta.ui.components.LiveTypographyPreviewCard
import com.kana.meta.ui.components.LocalShellOverlayBridge
import com.kana.meta.ui.components.MainShellTab
import com.kana.meta.ui.components.LocalThemeRevealController
import com.kana.meta.ui.components.LucianAccountHeaderCard
import com.kana.meta.ui.components.LucianDisplayStudioRulerGroup
import com.kana.meta.ui.components.LucianSettingsCategory
import com.kana.meta.ui.components.LucianSettingsPushStack
import com.kana.meta.ui.components.LucianStorageMeterCard
import com.kana.meta.ui.components.chromeTapToDismissIfActive
import com.kana.meta.ui.components.inlineSearchContentDismiss
import com.kana.meta.ui.components.lucianAnimateItem
import com.kana.meta.ui.components.recordAndSoftenContentBackdrop
import com.kana.meta.ui.components.registerFocusedTextFieldBounds
import com.kana.meta.ui.components.rememberContentBackdropState
import com.kana.meta.ui.components.rememberMainShellBottomPadding
import com.kana.meta.ui.components.tactilePressScale
import com.kana.meta.ui.screens.pin.launchDeviceSecurityVerification
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LocalSessionLocked
import com.kana.meta.ui.theme.LocalTabActive
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private val AppearanceOptions = listOf(
    ThemeMode.LIGHT to "Light",
    ThemeMode.DARK to "Dark",
    ThemeMode.AMOLED to "OLED Black"
)
private val PreviewColChoices = listOf(1, 2, 3, 4)

private val AppLocaleChoices = listOf(
    "" to "System Default",
    "en" to "English",
    "ja" to "Japanese",
    "zh-CN" to "Chinese (Simplified)",
    "zh-TW" to "Chinese (Traditional)",
    "ko" to "Korean",
    "vi" to "Vietnamese",
    "es" to "Spanish",
    "fr" to "French",
    "de" to "German",
    "ru" to "Russian",
    "pt-BR" to "Portuguese (Brazil)"
)

private val CategoryTileColorAppearance = Color(0xFF6366F1)
private val CategoryTileColorBrowsing = Color(0xFF2563EB)
private val CategoryTileColorReader = Color(0xFF0D9488)
private val CategoryTileColorNetwork = Color(0xFF16A34A)
private val CategoryTileColorStorage = Color(0xFFEA580C)
private val CategoryTileColorPrivacy = Color(0xFFDC2626)
private val CategoryTileColorSystemRoot = Color(0xFF7C3AED)
private val CategoryTileColorBackupAbout = Color(0xFF64748B)

private fun SettingsSearchIndex.SettingsCategory.toLucianCategory(): LucianSettingsCategory? = when (this) {
    SettingsSearchIndex.SettingsCategory.ACCOUNT_ROOT -> null
    SettingsSearchIndex.SettingsCategory.LIBRARY_SHORTCUTS -> null
    SettingsSearchIndex.SettingsCategory.APPEARANCE -> LucianSettingsCategory.APPEARANCE
    SettingsSearchIndex.SettingsCategory.BROWSING -> LucianSettingsCategory.BROWSING
    SettingsSearchIndex.SettingsCategory.READER -> LucianSettingsCategory.READER
    SettingsSearchIndex.SettingsCategory.NETWORK -> LucianSettingsCategory.NETWORK
    SettingsSearchIndex.SettingsCategory.STORAGE -> LucianSettingsCategory.STORAGE
    SettingsSearchIndex.SettingsCategory.PRIVACY -> LucianSettingsCategory.PRIVACY
    SettingsSearchIndex.SettingsCategory.SYSTEM_ROOT -> LucianSettingsCategory.SYSTEM_ROOT
    SettingsSearchIndex.SettingsCategory.BACKUP_ABOUT -> LucianSettingsCategory.BACKUP_ABOUT
}

private fun LucianSettingsCategory.tileColor(): Color = when (this) {
    LucianSettingsCategory.APPEARANCE -> CategoryTileColorAppearance
    LucianSettingsCategory.BROWSING -> CategoryTileColorBrowsing
    LucianSettingsCategory.READER -> CategoryTileColorReader
    LucianSettingsCategory.NETWORK -> CategoryTileColorNetwork
    LucianSettingsCategory.STORAGE -> CategoryTileColorStorage
    LucianSettingsCategory.PRIVACY -> CategoryTileColorPrivacy
    LucianSettingsCategory.SYSTEM_ROOT -> CategoryTileColorSystemRoot
    LucianSettingsCategory.BACKUP_ABOUT -> CategoryTileColorBackupAbout
}

private fun LucianSettingsCategory.iconRes(): Int = when (this) {
    LucianSettingsCategory.APPEARANCE -> R.drawable.ic_meta_eye
    LucianSettingsCategory.BROWSING -> R.drawable.ic_view_2
    LucianSettingsCategory.READER -> R.drawable.ic_meta_eye
    LucianSettingsCategory.NETWORK -> R.drawable.ic_world
    LucianSettingsCategory.STORAGE -> R.drawable.ic_folder
    LucianSettingsCategory.PRIVACY -> R.drawable.ic_meta_eye_off
    LucianSettingsCategory.SYSTEM_ROOT -> R.drawable.ic_settings
    LucianSettingsCategory.BACKUP_ABOUT -> R.drawable.ic_archive
}

private val SettingsSmoothBackToTopEasing = CubicBezierEasing(0.22f, 1.0f, 0.36f, 1.0f)

private data class SettingsScrollSnapshot(
    val index: Int,
    val offset: Int,
    val totalItems: Int,
    val visibleItems: Int,
    val firstItemSizePx: Int,
    val averageItemSizePx: Int,
    val viewportSizePx: Int,
    val canScrollForward: Boolean,
    val beforeContentPaddingPx: Int,
    val afterContentPaddingPx: Int,
    val isScrollInProgress: Boolean
)

private fun firstSettingsListItemSizePx(info: LazyListLayoutInfo): Int {
    val first = info.visibleItemsInfo.firstOrNull() ?: return 0
    return (first.size + info.mainAxisItemSpacing.coerceAtLeast(0)).coerceAtLeast(1)
}

private fun averageSettingsListItemSizePx(info: LazyListLayoutInfo): Int {
    val visible = info.visibleItemsInfo
    if (visible.isEmpty()) return 0
    val spacing = info.mainAxisItemSpacing.coerceAtLeast(0)
    var total = 0L
    for (item in visible) {
        total += (item.size + spacing).coerceAtLeast(1)
    }
    return (total / visible.size).toInt().coerceAtLeast(1)
}

private suspend fun settleSettingsListExactTop(listState: LazyListState) {
    val idx = listState.firstVisibleItemIndex
    val off = listState.firstVisibleItemScrollOffset
    if (idx == 0 && off == 0) return
    if (idx == 0 && off < 12) {
        listState.scrollToItem(0, 0)
    } else if (idx == 0) {
        listState.animateScrollBy(
            value = -off.toFloat(),
            animationSpec = tween(durationMillis = 220, easing = SettingsSmoothBackToTopEasing)
        )
        if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) {
            listState.scrollToItem(0, 0)
        }
    } else {
        listState.animateScrollToItem(0, 0)
    }
}

private suspend fun animateSettingsListToTopSmoothly(listState: LazyListState) {
    val info = listState.layoutInfo
    val viewportHeightPx = info.viewportSize.height.coerceAtLeast(1).toFloat()
    val avgItemPx = averageSettingsListItemSizePx(info).let { measured ->
        if (measured > 0) measured.toFloat() else (viewportHeightPx * 0.25f).coerceAtLeast(120f)
    }
    val startIndex = listState.firstVisibleItemIndex
    val startOffset = listState.firstVisibleItemScrollOffset
    val remainingPx = (startIndex.toFloat() * avgItemPx + startOffset.toFloat()).coerceAtLeast(0f)

    if (startIndex <= 18 || remainingPx <= viewportHeightPx * 3.5f) {
        val pagesAway = (remainingPx / viewportHeightPx).coerceIn(0f, 3.5f)
        val scaledMs = (650 + (pagesAway * 125f).roundToInt()).coerceIn(650, 1100)
        if (remainingPx > 1f) {
            listState.animateScrollBy(
                value = -remainingPx,
                animationSpec = tween(
                    durationMillis = scaledMs,
                    easing = SettingsSmoothBackToTopEasing
                )
            )
        }
        settleSettingsListExactTop(listState)
    } else {
        listState.animateScrollBy(
            value = -(viewportHeightPx * 0.45f),
            animationSpec = tween(
                durationMillis = 150,
                easing = FastOutLinearInEasing
            )
        )
        if (listState.firstVisibleItemIndex > 12) {
            listState.scrollToItem(12, 0)
        }
        val postInfo = listState.layoutInfo
        val postAvgPx = averageSettingsListItemSizePx(postInfo).let { measured ->
            if (measured > 0) measured.toFloat() else avgItemPx
        }
        val stagedRemainingPx = (
            listState.firstVisibleItemIndex.toFloat() * postAvgPx +
                listState.firstVisibleItemScrollOffset.toFloat()
            ).coerceAtLeast(0f)
        if (stagedRemainingPx > 1f) {
            listState.animateScrollBy(
                value = -stagedRemainingPx,
                animationSpec = tween(
                    durationMillis = 850,
                    easing = SettingsSmoothBackToTopEasing
                )
            )
        }
        settleSettingsListExactTop(listState)
    }
}

private fun resolveSearchTargetCardKey(entryKey: String): String = when (entryKey) {
    "theme_select", "meta_reduce_motion" -> "app_theme"
    "meta_app_font_choice" -> "app_fonts"
    "meta_launcher_icon_preset" -> "app_icons"
    "title_type_str", "key_language" -> "app_titles_lang"
    "default_sort_type", "meta_feed_language", "col_screen",
    "column_port_main", "column_port_down", "column_port_favo",
    "column_port_hist", "column_port_stat", "key_infinite_scroll",
    "show_titles", "meta_remember_last_tab" -> "browsing_feed"
    "keep_history", "precise_tag", "remove_ignored",
    "ignore_tags", "use_account_tags", "favorite_limit" -> "browsing_search_tags"
    "meta_record_detail_in_history", "max_history_size" -> "browsing_history"
    "meta_reader_color_preset" -> "reader_display_studio"
    "meta_zoom_scroll_type", "use_rtl", "column_count",
    "meta_reader_spread_mode", "default_zoom", "offscreen_limit",
    "meta_reader_auto_crop", "meta_reader_auto_webtoon",
    "meta_reader_tap_zone_layout", "change_page_buttons",
    "meta_reader_enable_zoom", "meta_reader_center_tap_hud" -> "reader_layout"
    "volume_override", "meta_volume_yield_media",
    "meta_reader_left_handed", "meta_reader_confirm_exit_back", "disable_lock" -> "reader_controls"
    "meta_isp_bypass" -> "network_isp_bypass"
    "meta_custom_proxy" -> "network_custom_proxy"
    "wifi_usage", "mobile_usage", "meta_preload_full_cellular",
    "maximum_notification", "meta_refresh_tags" -> "network_quality_tags"
    "cache", "save_path" -> "storage_meter"
    "meta_image_cache_ttl", "meta_max_image_cache_size" -> "storage_cache_hygiene"
    "meta_download_format" -> "storage_download_format"
    "meta_external_archives_path" -> "storage_external_archives"
    "meta_saved_image_folder" -> "storage_saved_images"
    "has_credentials", "meta_pin_lock_grace_period", "meta_slide_to_unlock" -> "privacy_lock"
    "fake_icon", "hide_multitasking", "meta_incognito_session" -> "privacy_stealth"
    "meta_root_master_enabled" -> "root_status"
    "meta_root_nfqueue" -> "root_network"
    "meta_root_art" -> "root_performance"
    "meta_root_legacy_import" -> "root_updates_migration"
    "export", "import" -> "backup_zip"
    "meta_ota_updates" -> "about_ota"
    "meta_run_onboarding",
    "meta_diagnostics_sheet", "copy_settings", "key_copy_logs" -> "about_tools"
    else -> ""
}

private fun categoryCardKeys(category: LucianSettingsCategory): List<String> = when (category) {
    LucianSettingsCategory.APPEARANCE -> listOf("app_theme", "app_fonts", "app_icons", "app_titles_lang")
    LucianSettingsCategory.BROWSING -> listOf("browsing_feed", "browsing_search_tags", "browsing_history")
    LucianSettingsCategory.READER -> listOf("reader_display_studio", "reader_layout", "reader_controls")
    LucianSettingsCategory.NETWORK -> listOf("network_isp_bypass", "network_custom_proxy", "network_quality_tags")
    LucianSettingsCategory.STORAGE -> listOf(
        "storage_meter",
        "storage_cache_hygiene",
        "storage_download_format",
        "storage_external_archives",
        "storage_saved_images"
    )
    LucianSettingsCategory.PRIVACY -> listOf("privacy_lock", "privacy_stealth")
    LucianSettingsCategory.SYSTEM_ROOT -> listOf(
        "root_status",
        "root_storage",
        "root_performance",
        "root_network",
        "root_updates_migration",
        "root_display"
    )
    LucianSettingsCategory.BACKUP_ABOUT -> listOf("backup_zip", "about_ota", "about_tools")
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun SettingsTab(
    viewModel: MainShellViewModel,
    searchOpen: Boolean,
    onCloseSearch: () -> Unit,
    onOpenLogin: () -> Unit,
    onOpenRegister: () -> Unit = onOpenLogin,
    onOpenApiKey: () -> Unit,
    onOpenUserProfile: (Int, String, String) -> Unit,
    onOpenManageTags: () -> Unit,
    onOpenStatusViewer: () -> Unit,
    onOpenStatusManager: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenReadingInsights: () -> Unit,
    onOpenOnboarding: () -> Unit,
    onOpenSearch: () -> Unit = {}
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val themeRevealController = LocalThemeRevealController.current
    val container = viewModel.container
    val settings by container.settingsStore.state.collectAsState()
    val fontState by container.fontStore.state.collectAsState()
    val incognitoActive by container.incognitoActive.collectAsState()
    val account by container.loginManager.accountState.collectAsState()
    val offlineGalleryIds by container.localLibraryIndex.downloadedIds.collectAsState()
    val indexedLocalItems by container.localLibraryIndex.items.collectAsState()
    val libDiagnostics by container.localLibraryIndex.diagnostics.collectAsState()
    val cacheHygieneRevision by container.cacheHygieneRevision.collectAsState()
    val currentDisplayVersion = remember {
        OtaUpdatePolicy.formatInstalledVersionLabel(
            BuildConfig.VERSION_NAME,
            BuildConfig.VERSION_CODE,
            BuildConfig.IS_CELEBI
        )
    }
    val nativeDiagnosticSummary = remember {
        com.kana.meta.data.nativebridge.PascalEngine.diagnosticSummary()
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val searchQuery by viewModel.settingsSearchQuery.collectAsState()
    val activeCategoryId by viewModel.settingsActiveCategoryId.collectAsState()
    val activeCategory = remember(activeCategoryId) {
        LucianSettingsCategory.entries.firstOrNull { it.id == activeCategoryId }
    }
    val pushSequence by viewModel.settingsPushSequence.collectAsState()
    val instantResetNonce by viewModel.settingsInstantResetNonce.collectAsState()
    var pendingHighlightCardKey by remember { mutableStateOf<String?>(null) }
    var activeHighlightCardKey by remember { mutableStateOf<String?>(null) }
    var showColumnsEditor by rememberSaveable { mutableStateOf(false) }
    var storageFoldersOverride by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var customStoragePathEditorOpen by rememberSaveable { mutableStateOf(false) }
    var securityAuthInFlight by remember { mutableStateOf(false) }
    var securityVerifiedUntilElapsedMs by remember { mutableLongStateOf(0L) }
    var showEnrollDeviceLockDialog by remember { mutableStateOf(false) }
    val isSessionLocked = LocalSessionLocked.current
    var customProxyExpanded by rememberSaveable {
        mutableStateOf(settings.customProxyType != CustomProxyType.NONE)
    }
    var showDiagnosticsSheet by remember { mutableStateOf(false) }
    var showBackupSheet by remember { mutableStateOf(false) }
    var showCustomIconShortcutSheet by remember { mutableStateOf(false) }
    var customIconSourceBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var backupRestoreMode by remember { mutableStateOf(BackupRestoreMode.MERGE) }
    var pendingBackupPreview by remember { mutableStateOf<BackupDiffPreview?>(null) }
    var backupRestoreBusy by remember { mutableStateOf(false) }
    var showFreeUpSpaceSheet by remember { mutableStateOf(false) }
    var localBackupEntries by remember { mutableStateOf<List<LocalBackupEntry>>(emptyList()) }
    var localBackupRefreshNonce by remember { mutableIntStateOf(0) }
    var showClearCacheConfirm by remember { mutableStateOf(false) }
    var showLogoutConfirm by remember { mutableStateOf(false) }
    var customPathInput by remember(settings.savePath) { mutableStateOf(settings.savePath) }
    var externalArchivesInput by remember(settings.externalArchivesPath) { mutableStateOf(settings.externalArchivesPath) }
    var allFilesGranted by remember { mutableStateOf(container.storageTree.isExternalStorageManager()) }
    var cacheSizeBytes by remember { mutableLongStateOf(0L) }
    var deviceFreeBytes by remember { mutableLongStateOf(0L) }
    var deviceTotalBytes by remember { mutableLongStateOf(0L) }
    var storageBreakdown by remember { mutableStateOf(StorageBreakdownSnapshot()) }
    var breakdownRefreshNonce by remember { mutableIntStateOf(0) }

    val fontImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val res = container.fontStore.importCustomFontFromUri(uri)
                res.onSuccess { name ->
                    viewModel.showToast("Applied custom font: $name")
                }.onFailure { err ->
                    viewModel.showToast(err.message ?: "Could not load custom font file")
                }
            }
        }
    }

    val customIconImageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val res = LauncherIconController.decodeShortcutBitmapFromUri(context, uri)
                res.onSuccess { bmp ->
                    customIconSourceBitmap = bmp
                    showCustomIconShortcutSheet = true
                }.onFailure { err ->
                    viewModel.showToast(err.message ?: "Could not load selected image")
                }
            }
        }
    }

    val allFilesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        allFilesGranted = container.storageTree.isExternalStorageManager()
        scope.launch {
            container.settingsStore.reconcileStorageRootAsync(maxAttempts = 3)
            container.localLibraryIndex.onSavePathChanged()
            viewModel.loadDownloaded(forceRescan = true)
        }
    }

    LaunchedEffect(indexedLocalItems.size, breakdownRefreshNonce, cacheHygieneRevision, settings.savePath) {
        cacheSizeBytes = container.storageTree.calculateCacheSizeBytes()
        storageBreakdown = container.cacheHygieneManager.computeBreakdown()
        val (freeB, totalB) = withContext(Dispatchers.IO) {
            try {
                val probe = container.storageTree.downloadFolder.let { dir ->
                    if (dir.exists()) dir else context.filesDir
                }
                val stat = StatFs(probe.absolutePath)
                stat.availableBytes.coerceAtLeast(0L) to stat.totalBytes.coerceAtLeast(0L)
            } catch (_: Throwable) {
                0L to 0L
            }
        }
        deviceFreeBytes = freeB
        deviceTotalBytes = totalB
    }

    val searchMatches: List<SettingsSearchIndex.Entry> = remember(searchQuery) {
        if (searchQuery.isBlank()) {
            emptyList()
        } else {
            SettingsSearchIndex.search(searchQuery)
        }
    }

    LaunchedEffect(showBackupSheet, localBackupRefreshNonce, settings.savePath) {
        if (showBackupSheet) {
            localBackupEntries = withContext(Dispatchers.IO) {
                container.backupManager.listLocalBackups()
            }
        }
    }

    val exportZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val res = container.backupManager.exportToUri(uri)
                viewModel.showToast(res.message)
            }
        }
    }

    val importZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val inspected = container.backupManager.inspectFromUri(uri)
                inspected.onSuccess { preview ->
                    container.backupManager.discardPreview(pendingBackupPreview)
                    pendingBackupPreview = preview
                }.onFailure { err ->
                    viewModel.showToast(err.message ?: "Invalid or corrupted backup ZIP")
                }
            }
        }
    }

    val safSavedFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            val label = DocumentFile.fromTreeUri(context, uri)?.name ?: "Custom Folder"
            container.settingsStore.setSavedImageCustomTree(uri.toString(), label)
            viewModel.showToast("Saved image folder set to $label")
        }
    }

    val usableRoots = remember(settings.savePath, allFilesGranted) {
        container.storageTree.getUsableStorageRoots().map { it.absolutePath }
    }

    val isTabActive = LocalTabActive.current
    LaunchedEffect(activeCategory, isTabActive, isSessionLocked) {
        if ((activeCategory != LucianSettingsCategory.PRIVACY &&
                activeCategory != LucianSettingsCategory.SYSTEM_ROOT) ||
            !isTabActive || isSessionLocked
        ) {
            securityVerifiedUntilElapsedMs = 0L
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        securityVerifiedUntilElapsedMs = 0L
    }

    fun runWithSecurityVerification(
        title: String,
        subtitle: String,
        requireFreshPrompt: Boolean = false,
        onVerified: () -> Unit
    ) {
        val nowElapsed = SystemClock.elapsedRealtime()
        if (!requireFreshPrompt && nowElapsed < securityVerifiedUntilElapsedMs) {
            onVerified()
            return
        }
        if (securityAuthInFlight) return
        securityAuthInFlight = true
        launchDeviceSecurityVerification(
            context = context,
            title = title,
            subtitle = subtitle,
            onVerified = {
                securityAuthInFlight = false
                securityVerifiedUntilElapsedMs = SystemClock.elapsedRealtime() + 30_000L
                onVerified()
            },
            onCancelledOrFailed = { err ->
                securityAuthInFlight = false
                if (!err.isNullOrBlank()) {
                    viewModel.showToast(err, 2200L)
                }
            },
            onNoDeviceLock = {
                securityAuthInFlight = false
                showEnrollDeviceLockDialog = true
            }
        )
    }

    val shellBridge = LocalShellOverlayBridge.current
    val fallbackBackdropState = rememberContentBackdropState()
    val shellFabMenuOnThisTab = isTabActive && shellBridge?.searchFabMenuActive == true
    val bottomPadding = rememberMainShellBottomPadding(extra = 132.dp)

    val rootListState = rememberLazyListState(
        initialFirstVisibleItemIndex = viewModel.settingsScrollTracker.currentIndex,
        initialFirstVisibleItemScrollOffset = viewModel.settingsScrollTracker.currentOffset
    )
    val categoryListStates = remember(viewModel) {
        LucianSettingsCategory.entries.associateWith { cat ->
            val tracker = viewModel.settingsCategoryScrollTracker(cat.id)
            LazyListState(
                firstVisibleItemIndex = tracker.currentIndex,
                firstVisibleItemScrollOffset = tracker.currentOffset
            )
        }
    }
    val activeListState = activeCategory?.let { categoryListStates[it] } ?: rootListState

    val settingsScrollCommand by viewModel.settingsScrollCommand.collectAsState()
    val settingsPopToRootNonce by viewModel.settingsPopToRootNonce.collectAsState()
    var lastConsumedPopToRootNonce by remember { mutableLongStateOf(settingsPopToRootNonce) }
    var lastConsumedInstantResetNonce by remember { mutableIntStateOf(instantResetNonce) }

    LaunchedEffect(instantResetNonce) {
        if (instantResetNonce > lastConsumedInstantResetNonce) {
            lastConsumedInstantResetNonce = instantResetNonce
            pendingHighlightCardKey = null
            activeHighlightCardKey = null
            rootListState.stopScroll(MutatePriority.UserInput)
            rootListState.scrollToItem(0, 0)
            categoryListStates.values.forEach { state ->
                state.stopScroll(MutatePriority.UserInput)
                state.scrollToItem(0, 0)
            }
        }
    }

    LaunchedEffect(settingsPopToRootNonce) {
        if (settingsPopToRootNonce > lastConsumedPopToRootNonce) {
            lastConsumedPopToRootNonce = settingsPopToRootNonce
            if (activeCategoryId != null) {
                viewModel.popSettingsCategory()
            } else if (
                rootListState.firstVisibleItemIndex > 0 ||
                rootListState.firstVisibleItemScrollOffset > 0 ||
                !viewModel.settingsScrollTracker.isAtTop
            ) {
                viewModel.requestSettingsScrollToTop(ScrollTopDispatchMode.ANIMATE)
            }
        }
    }

    var lastSettingsSearchQuery by remember { mutableStateOf(searchQuery) }
    LaunchedEffect(searchQuery) {
        if (searchQuery != lastSettingsSearchQuery) {
            lastSettingsSearchQuery = searchQuery
            if (searchQuery.isNotBlank()) {
                if (activeCategoryId != null) {
                    viewModel.popSettingsCategory()
                }
                rootListState.scrollToItem(0, 0)
            } else if (activeCategoryId == null) {
                rootListState.scrollToItem(0, 0)
            }
        }
    }

    LaunchedEffect(activeCategory, pushSequence) {
        val cat = activeCategory ?: run {
            activeHighlightCardKey = null
            return@LaunchedEffect
        }
        val catListState = categoryListStates[cat] ?: return@LaunchedEffect
        val highlightKey = pendingHighlightCardKey
        pendingHighlightCardKey = null
        if (!highlightKey.isNullOrBlank()) {
            viewModel.consumeSettingsPushResetIfNew(pushSequence)
            val targetIdx = categoryCardKeys(cat).indexOf(highlightKey).coerceAtLeast(0)
            catListState.scrollToItem(targetIdx)
            activeHighlightCardKey = highlightKey
            delay(1600L)
            if (activeHighlightCardKey == highlightKey) {
                activeHighlightCardKey = null
            }
        } else if (viewModel.consumeSettingsPushResetIfNew(pushSequence)) {
            activeHighlightCardKey = null
            catListState.scrollToItem(0, 0)
            viewModel.settingsCategoryScrollTracker(cat.id).updatePosition(0, 0)
        } else {
            activeHighlightCardKey = null
        }
    }

    LaunchedEffect(rootListState, isTabActive) {
        if (!isTabActive) return@LaunchedEffect
        snapshotFlow {
            val info = rootListState.layoutInfo
            SettingsScrollSnapshot(
                index = rootListState.firstVisibleItemIndex,
                offset = rootListState.firstVisibleItemScrollOffset,
                totalItems = info.totalItemsCount,
                visibleItems = info.visibleItemsInfo.size,
                firstItemSizePx = firstSettingsListItemSizePx(info),
                averageItemSizePx = averageSettingsListItemSizePx(info),
                viewportSizePx = info.viewportSize.height,
                canScrollForward = rootListState.canScrollForward,
                beforeContentPaddingPx = info.beforeContentPadding,
                afterContentPaddingPx = info.afterContentPadding,
                isScrollInProgress = rootListState.isScrollInProgress
            )
        }.distinctUntilChanged().collect { snap ->
            if (viewModel.isSettingsTabActive) {
                viewModel.settingsScrollTracker.updatePosition(
                    index = snap.index,
                    offset = snap.offset,
                    totalItems = snap.totalItems,
                    visibleItems = snap.visibleItems,
                    firstItemSizePx = snap.firstItemSizePx,
                    averageItemSizePx = snap.averageItemSizePx,
                    viewportSizePx = snap.viewportSizePx,
                    itemsPerRow = 1,
                    canScrollForward = snap.canScrollForward,
                    beforeContentPaddingPx = snap.beforeContentPaddingPx,
                    afterContentPaddingPx = snap.afterContentPaddingPx,
                    isScrollInProgress = snap.isScrollInProgress
                )
            }
        }
    }

    DisposableEffect(rootListState, isTabActive) {
        onDispose {
            if (!isTabActive || !viewModel.isSettingsTabActive) return@onDispose
            val info = rootListState.layoutInfo
            viewModel.settingsScrollTracker.updatePosition(
                index = rootListState.firstVisibleItemIndex,
                offset = rootListState.firstVisibleItemScrollOffset,
                totalItems = info.totalItemsCount,
                visibleItems = info.visibleItemsInfo.size,
                firstItemSizePx = firstSettingsListItemSizePx(info),
                averageItemSizePx = averageSettingsListItemSizePx(info),
                viewportSizePx = info.viewportSize.height,
                itemsPerRow = 1,
                canScrollForward = rootListState.canScrollForward,
                beforeContentPaddingPx = info.beforeContentPadding,
                afterContentPaddingPx = info.afterContentPadding,
                isScrollInProgress = false
            )
        }
    }

    LaunchedEffect(activeCategory, isTabActive) {
        val cat = activeCategory ?: return@LaunchedEffect
        if (!isTabActive) return@LaunchedEffect
        val catListState = categoryListStates[cat] ?: return@LaunchedEffect
        val tracker = viewModel.settingsCategoryScrollTracker(cat.id)
        snapshotFlow {
            val info = catListState.layoutInfo
            SettingsScrollSnapshot(
                index = catListState.firstVisibleItemIndex,
                offset = catListState.firstVisibleItemScrollOffset,
                totalItems = info.totalItemsCount,
                visibleItems = info.visibleItemsInfo.size,
                firstItemSizePx = firstSettingsListItemSizePx(info),
                averageItemSizePx = averageSettingsListItemSizePx(info),
                viewportSizePx = info.viewportSize.height,
                canScrollForward = catListState.canScrollForward,
                beforeContentPaddingPx = info.beforeContentPadding,
                afterContentPaddingPx = info.afterContentPadding,
                isScrollInProgress = catListState.isScrollInProgress
            )
        }.distinctUntilChanged().collect { snap ->
            if (viewModel.isSettingsTabActive) {
                tracker.updatePosition(
                    index = snap.index,
                    offset = snap.offset,
                    totalItems = snap.totalItems,
                    visibleItems = snap.visibleItems,
                    firstItemSizePx = snap.firstItemSizePx,
                    averageItemSizePx = snap.averageItemSizePx,
                    viewportSizePx = snap.viewportSizePx,
                    itemsPerRow = 1,
                    canScrollForward = snap.canScrollForward,
                    beforeContentPaddingPx = snap.beforeContentPaddingPx,
                    afterContentPaddingPx = snap.afterContentPaddingPx,
                    isScrollInProgress = snap.isScrollInProgress
                )
            }
        }
    }

    DisposableEffect(activeCategory, isTabActive) {
        onDispose {
            val cat = activeCategory ?: return@onDispose
            if (!isTabActive || !viewModel.isSettingsTabActive) return@onDispose
            val catListState = categoryListStates[cat] ?: return@onDispose
            val info = catListState.layoutInfo
            viewModel.settingsCategoryScrollTracker(cat.id).updatePosition(
                index = catListState.firstVisibleItemIndex,
                offset = catListState.firstVisibleItemScrollOffset,
                totalItems = info.totalItemsCount,
                visibleItems = info.visibleItemsInfo.size,
                firstItemSizePx = firstSettingsListItemSizePx(info),
                averageItemSizePx = averageSettingsListItemSizePx(info),
                viewportSizePx = info.viewportSize.height,
                itemsPerRow = 1,
                canScrollForward = catListState.canScrollForward,
                beforeContentPaddingPx = info.beforeContentPadding,
                afterContentPaddingPx = info.afterContentPadding,
                isScrollInProgress = false
            )
        }
    }

    LaunchedEffect(activeListState, isTabActive) {
        if (!isTabActive) return@LaunchedEffect
        val controller = ScrollFabVisibilityController(thresholdPx = 28)
        viewModel.setSearchFabVisible(true)
        var prevIndex = activeListState.firstVisibleItemIndex
        var prevOffset = activeListState.firstVisibleItemScrollOffset
        snapshotFlow {
            (activeListState.firstVisibleItemIndex.toLong() shl 32) or
                (activeListState.firstVisibleItemScrollOffset.toLong() and 0xFFFF_FFFFL)
        }
            .distinctUntilChanged()
            .collect { packed ->
                val idx = (packed ushr 32).toInt()
                val off = (packed and 0xFFFF_FFFFL).toInt()
                if (idx == 0 && off == 0) {
                    controller.forceVisible()
                } else {
                    val dy = if (idx == prevIndex) off - prevOffset else (idx - prevIndex) * 140
                    controller.onScrolled(dy)
                }
                prevIndex = idx
                prevOffset = off
                viewModel.setSearchFabVisible(controller.isVisible)
            }
    }

    LaunchedEffect(activeListState, activeCategory, settingsScrollCommand.nonce, reduceMotion) {
        if (!viewModel.settingsScrollTracker.isPending(settingsScrollCommand)) return@LaunchedEffect
        val targetListState = if (settingsScrollCommand.mode == ScrollTopDispatchMode.SNAP && activeCategory == null) {
            rootListState
        } else {
            activeListState
        }
        val targetTracker = activeCategory?.let { viewModel.settingsCategoryScrollTracker(it.id) }
            ?: viewModel.settingsScrollTracker
        targetListState.stopScroll(MutatePriority.UserInput)
        val total = targetListState.layoutInfo.totalItemsCount
        val alreadyAtTop = targetListState.firstVisibleItemIndex == 0 &&
            targetListState.firstVisibleItemScrollOffset == 0
        if (settingsScrollCommand.mode == ScrollTopDispatchMode.SNAP || reduceMotion || total == 0 || alreadyAtTop) {
            targetListState.scrollToItem(0, 0)
            val updated = targetListState.layoutInfo
            targetTracker.updatePosition(
                index = 0,
                offset = 0,
                totalItems = updated.totalItemsCount,
                visibleItems = updated.visibleItemsInfo.size,
                firstItemSizePx = firstSettingsListItemSizePx(updated),
                averageItemSizePx = averageSettingsListItemSizePx(updated),
                viewportSizePx = updated.viewportSize.height,
                itemsPerRow = 1,
                canScrollForward = targetListState.canScrollForward,
                beforeContentPaddingPx = updated.beforeContentPadding,
                afterContentPaddingPx = updated.afterContentPadding,
                isScrollInProgress = false
            )
            viewModel.settingsScrollTracker.markConsumed(settingsScrollCommand.nonce)
        } else {
            viewModel.settingsScrollTracker.markConsumed(settingsScrollCommand.nonce)
            animateSettingsListToTopSmoothly(targetListState)
            val updated = targetListState.layoutInfo
            targetTracker.updatePosition(
                index = targetListState.firstVisibleItemIndex,
                offset = targetListState.firstVisibleItemScrollOffset,
                totalItems = updated.totalItemsCount,
                visibleItems = updated.visibleItemsInfo.size,
                firstItemSizePx = firstSettingsListItemSizePx(updated),
                averageItemSizePx = averageSettingsListItemSizePx(updated),
                viewportSizePx = updated.viewportSize.height,
                itemsPerRow = 1,
                canScrollForward = targetListState.canScrollForward,
                beforeContentPaddingPx = updated.beforeContentPadding,
                afterContentPaddingPx = updated.afterContentPadding,
                isScrollInProgress = false
            )
        }
    }

    val downloadedCount = indexedLocalItems.size.coerceAtLeast(offlineGalleryIds.size)
    val clearableCacheBytes = storageBreakdown.totalManagedCacheBytes.coerceAtLeast(cacheSizeBytes)
    val appearanceSummary = remember(settings.themeMode) {
        val modeLabel = when (settings.themeMode) {
            ThemeMode.LIGHT -> "Light"
            ThemeMode.DARK -> "Dark"
            ThemeMode.AMOLED -> "OLED Black"
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) "$modeLabel · Monet" else modeLabel
    }
    val browsingSummary = remember(settings.defaultSortType, settings.colPortMain) {
        "${settings.defaultSortType.displayLabel.removeSuffix(" Popular")} · ${settings.colPortMain} col"
    }
    val readerSummary = remember(settings.readingMode, settings.readerAutoCropBorders, settings.useRtl) {
        buildList {
            add(settings.readingMode.displayLabel)
            if (settings.readerAutoCropBorders) {
                add("Auto-Crop")
            } else if (settings.useRtl && settings.readingMode == ReadingMode.PAGED) {
                add("RTL")
            }
        }.joinToString(" · ")
    }
    val networkSummary = remember(settings.customProxyType, settings.ispBypassEnabled, settings.wifiUsage) {
        when {
            settings.customProxyType != CustomProxyType.NONE -> "Proxy ${settings.customProxyType.displayLabel}"
            settings.ispBypassEnabled -> "ISP Bypass On"
            else -> "Direct · ${settings.wifiUsage.displayLabel}"
        }
    }
    val storageSummary = remember(storageBreakdown.grandTotalBytes, cacheSizeBytes, downloadedCount) {
        val totalBytes = storageBreakdown.grandTotalBytes.coerceAtLeast(cacheSizeBytes)
        val itemWord = if (downloadedCount == 1) "item" else "items"
        "${FormattingUtils.formatByteSize(totalBytes)} · $downloadedCount $itemWord"
    }
    val privacySummary = remember(
        incognitoActive,
        settings.hasCredentialsLock,
        settings.isCalculatorDisguiseActive,
        settings.hideMultitasking
    ) {
        when {
            incognitoActive -> "Incognito Active"
            settings.hasCredentialsLock && settings.isCalculatorDisguiseActive -> "PIN · Disguise"
            settings.hasCredentialsLock -> "PIN + Biometric"
            settings.isCalculatorDisguiseActive -> "Calculator Disguise"
            settings.hideMultitasking -> "FLAG_SECURE"
            else -> "Standard"
        }
    }
    val backupAboutSummary = currentDisplayVersion
    val rootPowerSettings by container.rootManager.settings.collectAsState()
    val rootPowerStatus by container.rootManager.status.collectAsState()
    val systemRootSummary = when {
        rootPowerStatus.enabled -> "${rootPowerStatus.backend.label} · ${rootPowerStatus.supportedCount}/${com.kana.meta.data.root.RootCapability.TOTAL_CAPABILITY_COUNT} caps"
        rootPowerSettings.masterEnabled -> "Starting..."
        else -> "Off (Standard)"
    }

    fun categorySummaryFor(category: LucianSettingsCategory): String = when (category) {
        LucianSettingsCategory.APPEARANCE -> appearanceSummary
        LucianSettingsCategory.BROWSING -> browsingSummary
        LucianSettingsCategory.READER -> readerSummary
        LucianSettingsCategory.NETWORK -> networkSummary
        LucianSettingsCategory.STORAGE -> storageSummary
        LucianSettingsCategory.PRIVACY -> privacySummary
        LucianSettingsCategory.SYSTEM_ROOT -> systemRootSummary
        LucianSettingsCategory.BACKUP_ABOUT -> backupAboutSummary
    }

    fun handleSearchEntryClick(entry: SettingsSearchIndex.Entry) {
        onCloseSearch()
        viewModel.updateSettingsSearchQuery("")
        if (entry.category == SettingsSearchIndex.SettingsCategory.LIBRARY_SHORTCUTS) {
            when (entry.key) {
                "meta_hub_tags" -> onOpenManageTags()
                "meta_hub_history" -> onOpenHistory()
                "meta_hub_status_viewer" -> onOpenStatusViewer()
                "status_screen" -> onOpenStatusManager()
                "meta_reading_insights" -> onOpenReadingInsights()
            }
            return
        }
        when (entry.target) {
            SettingsSearchIndex.TargetSection.ACCOUNT_LOGIN -> {
                onOpenLogin()
                return
            }
            SettingsSearchIndex.TargetSection.ACCOUNT_API_KEY -> {
                onOpenApiKey()
                return
            }
            SettingsSearchIndex.TargetSection.COLUMNS_SHEET -> {
                showColumnsEditor = true
                pendingHighlightCardKey = resolveSearchTargetCardKey(entry.key)
                viewModel.pushSettingsCategory(LucianSettingsCategory.BROWSING.id)
                return
            }
            SettingsSearchIndex.TargetSection.MAIN_SETTING -> {
                if (entry.key == "save_path") {
                    storageFoldersOverride = true
                }
                if (entry.key == "meta_custom_proxy") {
                    customProxyExpanded = true
                }
                if (entry.key == "copy_settings" || entry.key == "key_copy_logs") {
                    showDiagnosticsSheet = true
                }
                val targetCategory = entry.category.toLucianCategory()
                if (targetCategory != null) {
                    pendingHighlightCardKey = resolveSearchTargetCardKey(entry.key)
                    viewModel.pushSettingsCategory(targetCategory.id)
                }
            }
        }
    }

    LucianSettingsPushStack(
        activeCategory = activeCategory,
        onPopCategory = { viewModel.popSettingsCategory() },
        isTabActive = isTabActive,
        enableBackHandler = isTabActive && !searchOpen,
        instantResetNonce = instantResetNonce,
        modifier = Modifier
            .fillMaxSize()
            .recordAndSoftenContentBackdrop(
                backdropState = shellBridge?.backdropForTab(MainShellTab.SETTINGS.ordinal) ?: fallbackBackdropState,
                active = shellFabMenuOnThisTab,
                blurRadius = 5.dp,
                canvasColor = fluent.canvas,
                isTabActive = isTabActive,
                onBoundsInRootChanged = { rect ->
                    if (isTabActive) {
                        shellBridge?.reportTabContentBounds(MainShellTab.SETTINGS.ordinal, rect)
                    }
                }
            )
            .inlineSearchContentDismiss(
                searchOpen = searchOpen,
                queryIsBlank = searchQuery.isBlank(),
                onCollapseBlankSearch = onCloseSearch
            ),
        rootContent = {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(fluent.canvas)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .chromeTapToDismissIfActive(
                            active = shellFabMenuOnThisTab,
                            onDismiss = { shellBridge?.onDismissSearchFabMenu?.invoke() }
                        )
                ) {
                    Text(
                        text = "Settings",
                        style = MaterialTheme.typography.headlineLarge.copy(
                            fontSize = 30.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = (-0.8).sp
                        ),
                        color = fluent.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 8.dp)
                    )

                    FluentExpandableSection(visible = !searchOpen && searchQuery.isNotBlank()) {
                        val activeQueryLabel = searchQuery.trim()
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 4.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(role = Role.Button, onClick = onOpenSearch),
                            shape = RoundedCornerShape(12.dp),
                            color = fluent.accentContainer.copy(alpha = 0.60f),
                            border = BorderStroke(1.dp, fluent.accent.copy(alpha = 0.45f))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 12.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_search),
                                    contentDescription = null,
                                    tint = fluent.accent,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Filter: \"$activeQueryLabel\"",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = fluent.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Box(
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .clickable(role = Role.Button) {
                                            viewModel.updateSettingsSearchQuery("")
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_close),
                                        contentDescription = "Clear search filter",
                                        tint = fluent.accent,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                LazyColumn(
                    state = rootListState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .imePadding(),
                    contentPadding = PaddingValues(
                        start = 14.dp,
                        end = 14.dp,
                        top = 6.dp,
                        bottom = bottomPadding
                    ),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    if (searchQuery.isBlank()) {
                        item(key = "root_account") {
                            FluentCard(
                                contentPadding = PaddingValues(14.dp),
                                shape = RoundedCornerShape(16.dp)
                            ) {
                                LucianAccountHeaderCard(
                                    isSignedIn = account.isSignedIn,
                                    hasValidApiKey = account.hasValidApiKey,
                                    username = account.identity?.username,
                                    avatarUrl = account.identity?.avatarUrl,
                                    onOpenProfile = {
                                        val identity = account.identity
                                        if (identity != null && identity.id > 0 && identity.slug.isNotBlank()) {
                                            onOpenUserProfile(identity.id, identity.slug, identity.username)
                                        } else {
                                            onOpenLogin()
                                        }
                                    },
                                    onSyncFavorites = { viewModel.triggerFavoriteTwoWaySync() },
                                    onOpenApiKey = onOpenApiKey,
                                    onSignOut = { showLogoutConfirm = true },
                                    onOpenLogin = onOpenLogin,
                                    onOpenRegister = onOpenRegister,
                                    isHostInteractive = activeCategory == null && !searchOpen
                                )
                            }
                        }

                        item(key = "root_library_shortcuts") {
                            SettingsLibraryShortcutsCard(
                                onOpenManageTags = onOpenManageTags,
                                onOpenHistory = onOpenHistory,
                                onOpenStatusViewer = onOpenStatusViewer,
                                onOpenStatusManager = onOpenStatusManager,
                                onOpenReadingInsights = onOpenReadingInsights
                            )
                        }

                        item(key = "root_categories") {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp),
                                color = fluent.surface,
                                border = BorderStroke(1.dp, fluent.border)
                            ) {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    val categories = LucianSettingsCategory.entries
                                    categories.forEachIndexed { idx, cat ->
                                        SettingsRootCategoryRow(
                                            category = cat,
                                            summaryValue = categorySummaryFor(cat),
                                            onClick = {
                                                pendingHighlightCardKey = null
                                                viewModel.pushSettingsCategory(cat.id)
                                            }
                                        )
                                        if (idx < categories.lastIndex) {
                                            HorizontalDivider(
                                                color = fluent.border,
                                                thickness = 0.75.dp,
                                                modifier = Modifier.padding(start = 54.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } else if (searchMatches.isEmpty()) {
                        item(key = "sec_search_empty") {
                            FluentCard(
                                modifier = Modifier.fillMaxWidth(),
                                backgroundColor = fluent.surfaceElevated
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 12.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "No matching settings",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = fluent.textPrimary
                                    )
                                    Text(
                                        text = "No settings matched \"${searchQuery.trim()}\".",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = fluent.textSecondary
                                    )
                                    TextButton(
                                        onClick = { viewModel.updateSettingsSearchQuery("") }
                                    ) {
                                        Text("Clear Filter", color = fluent.accent)
                                    }
                                }
                            }
                        }
                    } else {
                        item(key = "sec_search_results") {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp),
                                color = fluent.surface,
                                border = BorderStroke(1.dp, fluent.border)
                            ) {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    searchMatches.forEachIndexed { idx, entry ->
                                        SettingsSearchResultRow(
                                            entry = entry,
                                            onClick = { handleSearchEntryClick(entry) }
                                        )
                                        if (idx < searchMatches.lastIndex) {
                                            HorizontalDivider(
                                                color = fluent.border,
                                                thickness = 0.75.dp,
                                                modifier = Modifier.padding(start = 54.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    ) { category ->
        val subListState = categoryListStates.getValue(category)
        when (category) {
            LucianSettingsCategory.APPEARANCE -> {
                LazyColumn(
                    state = subListState,
                    modifier = Modifier
                        .fillMaxSize()
                        .imePadding(),
                    contentPadding = PaddingValues(
                        start = 14.dp,
                        end = 14.dp,
                        top = 12.dp,
                        bottom = bottomPadding
                    ),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    item(key = "app_theme") {
                        SettingsSectionCard(
                            title = "Theme & Motion",
                            highlighted = activeHighlightCardKey == "app_theme"
                        ) {
                            SettingsSubheading("Appearance")
                            val appearanceSegments = remember {
                                AppearanceOptions.map { (mode, label) ->
                                    FluentTabSegment(key = mode.prefValue, label = label)
                                }
                            }
                            FluentSegmentedTabPill(
                                segments = appearanceSegments,
                                selectedIndex = AppearanceOptions.indexOfFirst { it.first == settings.themeMode }.coerceAtLeast(0),
                                onSelectIndex = {},
                                onSegmentSelectedWithCenterInRoot = { idx, centerInRoot ->
                                    val mode = AppearanceOptions[idx].first
                                    themeRevealController?.requestThemeChange(mode, centerInRoot)
                                        ?: container.settingsStore.setThemeMode(mode)
                                }
                            )
                            SettingsDivider()
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Monet Dynamic Color",
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = fluent.textPrimary
                                    )
                                    Text(
                                        text = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                            "Active · Adapts accent surfaces to your Android wallpaper palette"
                                        } else {
                                            "Using Meta Cobalt palette (Android 12+ required for wallpaper Monet)"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = fluent.textSecondary
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Box(
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clip(CircleShape)
                                            .background(fluent.accent)
                                    )
                                    Box(
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clip(CircleShape)
                                            .background(fluent.accentSecondary)
                                    )
                                    Box(
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clip(CircleShape)
                                            .background(fluent.accentContainer)
                                    )
                                }
                            }
                            SettingsDivider()
                            SettingsToggleRow(
                                title = "Reduce Motion",
                                subtitle = "Disable 3D page-turn tilt, random roll spin, and zoom transitions for instant zero-animation snappiness",
                                checked = settings.reduceMotion,
                                onCheckedChange = { container.settingsStore.setReduceMotion(it) }
                            )
                        }
                    }

                    item(key = "app_fonts") {
                        SettingsSectionCard(
                            title = "App Font & Typography",
                            highlighted = activeHighlightCardKey == "app_fonts"
                        ) {
                            val activeFontLabel = if (fontState.choice == AppFontChoice.CUSTOM && fontState.customFontName.isNotBlank()) {
                                "Custom: ${fontState.customFontName}"
                            } else {
                                fontState.choice.displayLabel
                            }
                            LiveTypographyPreviewCard(activeFontLabel = activeFontLabel)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                listOf(AppFontChoice.DEFAULT, AppFontChoice.SERIF, AppFontChoice.MONOSPACE).forEach { choice ->
                                    FluentChip(
                                        label = choice.displayLabel,
                                        selected = fontState.choice == choice,
                                        onClick = { container.fontStore.selectChoice(choice) }
                                    )
                                }
                                if (fontState.customFontPath.isNotBlank()) {
                                    FluentChip(
                                        label = "Custom: ${fontState.customFontName}",
                                        selected = fontState.choice == AppFontChoice.CUSTOM,
                                        onClick = { container.fontStore.selectChoice(AppFontChoice.CUSTOM) }
                                    )
                                }
                                FluentChip(
                                    label = if (fontState.customFontPath.isNotBlank()) "Import Another .ttf/.otf" else "Import .ttf / .otf",
                                    selected = false,
                                    onClick = {
                                        try {
                                            fontImportLauncher.launch(
                                                arrayOf(
                                                    "font/ttf",
                                                    "font/otf",
                                                    "application/x-font-ttf",
                                                    "application/x-font-opentype",
                                                    "*/*"
                                                )
                                            )
                                        } catch (_: ActivityNotFoundException) {
                                            viewModel.showToast("No file picker app available on device")
                                        }
                                    }
                                )
                                if (fontState.customFontPath.isNotBlank() || fontState.choice != AppFontChoice.DEFAULT) {
                                    TextButton(
                                        onClick = {
                                            scope.launch {
                                                container.fontStore.resetToDefault()
                                                viewModel.showToast("Restored default app font")
                                            }
                                        }
                                    ) {
                                        Text("Reset Font")
                                    }
                                }
                            }
                        }
                    }

                    item(key = "app_icons") {
                        SettingsSectionCard(
                            title = "App Icon & Home-Screen Shortcut",
                            highlighted = activeHighlightCardKey == "app_icons"
                        ) {
                            Text(
                                text = "Choose a launcher icon preset (applies safely when Meta minimizes) or pin any custom photo as a home-screen shortcut.",
                                style = MaterialTheme.typography.bodySmall,
                                color = fluent.textSecondary
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                LauncherIconPreset.entries.forEach { preset ->
                                    LauncherIconPresetChip(
                                        preset = preset,
                                        selected = settings.launcherIconPreset == preset,
                                        onClick = {
                                            if (settings.launcherIconPreset != preset) {
                                                container.settingsStore.setLauncherIconPreset(preset)
                                                viewModel.showToast("New icon (${preset.displayLabel}) applies when Meta minimizes")
                                            }
                                        }
                                    )
                                }
                                FluentChip(
                                    label = "Custom Image Shortcut...",
                                    selected = false,
                                    onClick = { showCustomIconShortcutSheet = true }
                                )
                            }
                        }
                    }

                    item(key = "app_titles_lang") {
                        SettingsSectionCard(
                            title = "Titles & Language",
                            highlighted = activeHighlightCardKey == "app_titles_lang"
                        ) {
                            SettingsSubheading("Preferred Title Type")
                            val titleSegments = remember {
                                TitleType.entries.map { tt ->
                                    FluentTabSegment(key = tt.prefValue, label = tt.displayLabel)
                                }
                            }
                            FluentSegmentedTabPill(
                                segments = titleSegments,
                                selectedIndex = TitleType.entries.indexOf(settings.titleType).coerceAtLeast(0),
                                onSelectIndex = { idx ->
                                    container.settingsStore.setTitleType(TitleType.entries[idx])
                                }
                            )
                            SettingsDivider()
                            SettingsSubheading("App Language")
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                AppLocaleChoices.forEach { (tag, label) ->
                                    FluentChip(
                                        label = label,
                                        selected = settings.appLanguageTag == tag,
                                        onClick = {
                                            container.settingsStore.setAppLanguageTag(tag)
                                            val list = if (tag.isBlank()) {
                                                LocaleListCompat.getEmptyLocaleList()
                                            } else {
                                                LocaleListCompat.forLanguageTags(tag)
                                            }
                                            AppCompatDelegate.setApplicationLocales(list)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            LucianSettingsCategory.BROWSING -> {
                val columnsChevronRotation by animateFloatAsState(
                    targetValue = if (showColumnsEditor) 90f else 0f,
                    animationSpec = LucianMotionTokens.tweenOrInstant(
                        durationMillis = 220,
                        easing = LucianMotionTokens.Ease,
                        reduceMotion = reduceMotion
                    ),
                    label = "columnsChevronRotation"
                )
                LazyColumn(
                    state = subListState,
                    modifier = Modifier
                        .fillMaxSize()
                        .imePadding(),
                    contentPadding = PaddingValues(
                        start = 14.dp,
                        end = 14.dp,
                        top = 12.dp,
                        bottom = bottomPadding
                    ),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    item(key = "browsing_feed") {
                        SettingsSectionCard(
                            title = "Feed & Grid Layout",
                            highlighted = activeHighlightCardKey == "browsing_feed"
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { showColumnsEditor = !showColumnsEditor }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_view_2),
                                    contentDescription = null,
                                    tint = fluent.accent,
                                    modifier = Modifier.size(22.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Grid Column Counts",
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = fluent.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "Home ${settings.colPortMain}/${settings.colLandMain} · Fav ${settings.colPortFavorite}/${settings.colLandFavorite} · Down ${settings.colPortDownload}/${settings.colLandDownload}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = fluent.textSecondary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Icon(
                                    painter = painterResource(R.drawable.ic_keyboard_arrow_right),
                                    contentDescription = if (showColumnsEditor) "Collapse Grid Column Counts" else "Expand Grid Column Counts",
                                    tint = fluent.textTertiary,
                                    modifier = Modifier
                                        .size(20.dp)
                                        .graphicsLayer { rotationZ = columnsChevronRotation }
                                )
                            }
                            FluentExpandableSection(visible = showColumnsEditor) {
                                Column(
                                    modifier = Modifier.padding(top = 6.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    ColumnSliderRow("Home (Portrait)", settings.colPortMain, SettingsStore.KEY_COL_PORT_MAIN, container.settingsStore)
                                    ColumnSliderRow("Home (Landscape)", settings.colLandMain, SettingsStore.KEY_COL_LAND_MAIN, container.settingsStore)
                                    ColumnSliderRow("Favorites (Portrait)", settings.colPortFavorite, SettingsStore.KEY_COL_PORT_FAVO, container.settingsStore)
                                    ColumnSliderRow("Favorites (Landscape)", settings.colLandFavorite, SettingsStore.KEY_COL_LAND_FAVO, container.settingsStore)
                                    ColumnSliderRow("Downloaded (Portrait)", settings.colPortDownload, SettingsStore.KEY_COL_PORT_DOWN, container.settingsStore)
                                    ColumnSliderRow("Downloaded (Landscape)", settings.colLandDownload, SettingsStore.KEY_COL_LAND_DOWN, container.settingsStore)
                                    ColumnSliderRow("History (Portrait)", settings.colPortHistory, SettingsStore.KEY_COL_PORT_HIST, container.settingsStore)
                                    ColumnSliderRow("History (Landscape)", settings.colLandHistory, SettingsStore.KEY_COL_LAND_HIST, container.settingsStore)
                                    ColumnSliderRow("Status (Portrait)", settings.colPortStatus, SettingsStore.KEY_COL_PORT_STAT, container.settingsStore)
                                    ColumnSliderRow("Status (Landscape)", settings.colLandStatus, SettingsStore.KEY_COL_LAND_STAT, container.settingsStore)
                                }
                            }
                            SettingsDivider()
                            SettingsSubheading("Default Home Feed Sort")
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                SortType.entries.forEach { sort ->
                                    FluentChip(
                                        label = sort.displayLabel,
                                        selected = settings.defaultSortType == sort,
                                        onClick = { container.settingsStore.setDefaultSortType(sort) }
                                    )
                                }
                            }
                            SettingsDivider()
                            SettingsSubheading("Feed Language Filter")
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Language.selectable.forEach { lang ->
                                    FluentChip(
                                        label = lang.displayName,
                                        selected = settings.feedLanguage == lang,
                                        onClick = { container.settingsStore.setFeedLanguage(lang) }
                                    )
                                }
                            }
                            SettingsDivider()
                            SettingsToggleRow(
                                title = "Infinite Scroll (Home)",
                                subtitle = "Automatically append next pages as you scroll",
                                checked = settings.infiniteScrollHome,
                                onCheckedChange = { container.settingsStore.setInfiniteScrollHome(it) }
                            )
                            SettingsDivider()
                            SettingsToggleRow(
                                title = "Infinite Scroll (Favorites)",
                                subtitle = "Continuously load favorites without paging",
                                checked = settings.infiniteScrollFavorite,
                                onCheckedChange = { container.settingsStore.setInfiniteScrollFavorite(it) }
                            )
                            SettingsDivider()
                            SettingsToggleRow(
                                title = "Show Card Titles",
                                subtitle = "Display author, title, flag, and parody below covers",
                                checked = settings.showTitles,
                                onCheckedChange = { container.settingsStore.setShowTitles(it) }
                            )
                            SettingsDivider()
                            SettingsToggleRow(
                                title = "Remember Last Active Tab on Launch",
                                subtitle = "Reopen your last viewed bottom tab instead of always starting on Home (long-press Downloaded tab anytime to resume last read)",
                                checked = settings.rememberLastTabOnLaunch,
                                onCheckedChange = { container.settingsStore.setRememberLastTabOnLaunch(it) }
                            )
                        }
                    }

                    item(key = "browsing_search_tags") {
                        SettingsSectionCard(
                            title = "Search & Tag Filtering",
                            highlighted = activeHighlightCardKey == "browsing_search_tags"
                        ) {
                            SettingsToggleRow(
                                title = "Keep Search History",
                                subtitle = "Remember recent searches on the Search screen",
                                checked = settings.keepSearchHistory,
                                onCheckedChange = { container.settingsStore.setKeepSearchHistory(it) }
                            )
                            SettingsDivider()
                            SettingsToggleRow(
                                title = "Exact Tag Match",
                                subtitle = "Match tag names precisely during autocomplete",
                                checked = settings.exactTagMatch,
                                onCheckedChange = { container.settingsStore.setExactTagMatch(it) }
                            )
                            SettingsDivider()
                            SettingsToggleRow(
                                title = "Hide Avoided Galleries",
                                subtitle = "Exclude galleries containing avoided tags instead of dimming",
                                checked = settings.removeAvoidedGalleries,
                                onCheckedChange = { container.settingsStore.setRemoveAvoidedGalleries(it) }
                            )
                            SettingsDivider()
                            SettingsToggleRow(
                                title = "Ignore Global Tags on Tag Click",
                                subtitle = "When tapping a tag inside Gallery Detail, search only that tag",
                                checked = settings.ignoreOtherTagsOnClick,
                                onCheckedChange = { container.settingsStore.setIgnoreOtherTagsOnClick(it) }
                            )
                            SettingsDivider()
                            SettingsToggleRow(
                                title = "Use Account Blacklist",
                                subtitle = "Apply avoided tags synced from your nhentai account",
                                checked = settings.useAccountTags,
                                onCheckedChange = { enabled ->
                                    container.settingsStore.setUseAccountTags(enabled)
                                    viewModel.refreshAvoidedTagCache()
                                }
                            )
                            SettingsDivider()
                            SettingsSubheading("Suggested Tag Limit")
                            FluentSlider(
                                value = settings.favoriteTagLimit.toFloat(),
                                onValueChange = { container.settingsStore.setFavoriteTagLimit(it.roundToInt()) },
                                valueRange = 0f..30f,
                                valueLabel = if (settings.favoriteTagLimit == 0) "Off" else "${settings.favoriteTagLimit}"
                            )
                        }
                    }

                    item(key = "browsing_history") {
                        SettingsSectionCard(
                            title = "Reading History Behavior",
                            highlighted = activeHighlightCardKey == "browsing_history"
                        ) {
                            SettingsToggleRow(
                                title = "Record Gallery Detail Views in History",
                                subtitle = "Log galleries when opening Gallery Detail (when off, only galleries opened in the Reader are added to Reading History)",
                                checked = settings.recordDetailViewsInHistory,
                                onCheckedChange = { enabled ->
                                    container.settingsStore.setRecordDetailViewsInHistory(enabled)
                                }
                            )
                            SettingsDivider()
                            SettingsToggleRow(
                                title = "Unlimited Reading History",
                                subtitle = "Keep all history without automatic pruning",
                                checked = settings.historyUnlimited,
                                onCheckedChange = { unlimited ->
                                    container.settingsStore.setHistoryUnlimited(unlimited)
                                }
                            )
                            FluentExpandableSection(visible = !settings.historyUnlimited) {
                                Column(
                                    modifier = Modifier.padding(top = 6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    SettingsSubheading("Reading History Cap (1–1000)")
                                    FluentSlider(
                                        value = settings.maxHistorySize.coerceIn(1, 1000).toFloat(),
                                        onValueChange = { cap ->
                                            container.settingsStore.setMaxHistorySize(cap.roundToInt())
                                        },
                                        onValueChangeFinished = {
                                            scope.launch {
                                                container.database.pruneHistoryToCap(settings.effectiveHistoryCap)
                                            }
                                        },
                                        valueRange = 1f..1000f,
                                        valueLabel = "${settings.maxHistorySize}"
                                    )
                                }
                            }
                        }
                    }
                }
            }

            LucianSettingsCategory.READER -> {
                LazyColumn(
                    state = subListState,
                    modifier = Modifier
                        .fillMaxSize()
                        .imePadding(),
                    contentPadding = PaddingValues(
                        start = 14.dp,
                        end = 14.dp,
                        top = 12.dp,
                        bottom = bottomPadding
                    ),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    item(key = "reader_display_studio") {
                        SettingsSectionCard(
                            title = "Display Studio",
                            highlighted = activeHighlightCardKey == "reader_display_studio"
                        ) {
                            ReaderDisplayStudioSection(
                                committedDisplay = settings.readerDisplayParams,
                                isAmoledTheme = settings.themeMode == ThemeMode.AMOLED,
                                onApplyDisplayParams = { nextParams ->
                                    container.settingsStore.applyReaderDisplayStudio(nextParams)
                                    container.statusFeedback.show("Saved reader display settings")
                                }
                            )
                        }
                    }

                    item(key = "reader_layout") {
                        SettingsSectionCard(
                            title = "Reading Mode & Layout",
                            highlighted = activeHighlightCardKey == "reader_layout"
                        ) {
                            SettingsSubheading("Reading Mode")
                            val readingModeSegments = remember {
                                ReadingMode.entries.map { mode ->
                                    FluentTabSegment(key = mode.name, label = mode.displayLabel)
                                }
                            }
                            FluentSegmentedTabPill(
                                segments = readingModeSegments,
                                selectedIndex = ReadingMode.entries.indexOf(settings.readingMode).coerceAtLeast(0),
                                onSelectIndex = { idx ->
                                    container.settingsStore.setReadingMode(ReadingMode.entries[idx])
                                }
                            )
                            FluentExpandableSection(visible = settings.readingMode == ReadingMode.PAGED) {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    SettingsDivider()
                                    SettingsSubheading("Tap Zone Layout (Paged)")
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        ReaderTapZoneLayout.entries.forEach { layout ->
                                            FluentChip(
                                                label = layout.displayLabel,
                                                selected = settings.readerTapZoneLayout == layout,
                                                onClick = { container.settingsStore.setReaderTapZoneLayout(layout) }
                                            )
                                        }
                                    }
                                    FluentExpandableSection(visible = settings.readerTapZoneLayout == ReaderTapZoneLayout.CUSTOM) {
                                        com.kana.meta.ui.screens.reader.TapZoneCustomizerPanel(
                                            config = settings.readerCustomTapZoneConfig,
                                            useRtl = settings.useRtl,
                                            invertMode = settings.readerTapInvertMode,
                                            onChange = { container.settingsStore.setReaderCustomTapZoneConfig(it) },
                                            onToggleInvert = {
                                                val nextInv = when (settings.readerTapInvertMode) {
                                                    com.kana.meta.core.policy.ReaderTapInvertMode.NONE ->
                                                        com.kana.meta.core.policy.ReaderTapInvertMode.HORIZONTAL
                                                    com.kana.meta.core.policy.ReaderTapInvertMode.HORIZONTAL ->
                                                        com.kana.meta.core.policy.ReaderTapInvertMode.NONE
                                                    com.kana.meta.core.policy.ReaderTapInvertMode.VERTICAL ->
                                                        com.kana.meta.core.policy.ReaderTapInvertMode.BOTH
                                                    com.kana.meta.core.policy.ReaderTapInvertMode.BOTH ->
                                                        com.kana.meta.core.policy.ReaderTapInvertMode.VERTICAL
                                                }
                                                container.settingsStore.setReaderTapInvertMode(nextInv)
                                            },
                                            onReset = { container.settingsStore.resetReaderCustomTapZoneConfig() }
                                        )
                                    }
                                    FluentExpandableSection(visible = settings.readerTapZoneLayout != ReaderTapZoneLayout.DISABLED) {
                                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            SettingsSubheading("Invert Tap Zones")
                                            FlowRow(
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                com.kana.meta.core.policy.ReaderTapInvertMode.entries.forEach { inv ->
                                                    FluentChip(
                                                        label = inv.displayLabel,
                                                        selected = settings.readerTapInvertMode == inv,
                                                        onClick = { container.settingsStore.setReaderTapInvertMode(inv) }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            if (settings.readingMode != ReadingMode.PAGED) {
                                Text(
                                    text = "Tap-to-turn zones apply to Paged mode only",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = fluent.textTertiary
                                )
                            }
                            SettingsDivider()
                            SettingsToggleRow(
                                title = "Enable Image Zoom",
                                subtitle = "Allow pinch and double-tap zoom while reading (off by default for faster page taps)",
                                checked = settings.readerEnableZoom,
                                onCheckedChange = { container.settingsStore.setReaderEnableZoom(it) }
                            )
                            SettingsDivider()
                            SettingsToggleRow(
                                title = "Center-Tap to Show Controls",
                                subtitle = "Tap the center of the page to open top and bottom bars. When off, tap the corner page pill or long-press a page to open controls.",
                                checked = settings.readerCenterTapHudToggle,
                                onCheckedChange = { container.settingsStore.setReaderCenterTapHudToggle(it) }
                            )
                            SettingsDivider()
                            SettingsToggleRow(
                                title = "Right-to-Left (RTL) Paged Mode",
                                subtitle = "Standard Japanese manga reading direction in Paged mode",
                                checked = settings.useRtl,
                                onCheckedChange = { container.settingsStore.setUseRtl(it) }
                            )
                            SettingsDivider()
                            SettingsSubheading("Gallery Detail Preview Columns")
                            val previewColSegments = remember {
                                PreviewColChoices.map { cols ->
                                    FluentTabSegment(key = "col_$cols", label = "$cols col")
                                }
                            }
                            FluentSegmentedTabPill(
                                segments = previewColSegments,
                                selectedIndex = PreviewColChoices.indexOf(settings.detailPreviewColumns).coerceAtLeast(0),
                                onSelectIndex = { idx ->
                                    container.settingsStore.setDetailPreviewColumns(PreviewColChoices[idx])
                                }
                            )
                            SettingsDivider()
                            SettingsSubheading("Paged Spread Mode")
                            val spreadSegments = remember {
                                ReaderSpreadMode.entries.map { sm ->
                                    FluentTabSegment(key = sm.name, label = sm.displayLabel)
                                }
                            }
                            FluentSegmentedTabPill(
                                segments = spreadSegments,
                                selectedIndex = ReaderSpreadMode.entries.indexOf(settings.readerSpreadMode).coerceAtLeast(0),
                                onSelectIndex = { idx ->
                                    container.settingsStore.setReaderSpreadMode(ReaderSpreadMode.entries[idx])
                                },
                                scrollable = true,
                                compact = true
                            )
                            SettingsDivider()
                            SettingsSubheading("Default Zoom")
                            FluentSlider(
                                value = settings.defaultZoomPercent.toFloat(),
                                onValueChange = { container.settingsStore.setDefaultZoomPercent(it.roundToInt()) },
                                valueRange = 100f..400f,
                                valueLabel = "${settings.defaultZoomPercent}%"
                            )
                            SettingsDivider()
                            SettingsSubheading("Offscreen Preload Pages")
                            FluentSlider(
                                value = settings.offscreenLimit.toFloat(),
                                onValueChange = { container.settingsStore.setOffscreenLimit(it.roundToInt()) },
                                valueRange = 1f..20f,
                                valueLabel = "${settings.offscreenLimit}"
                            )
                            SettingsDivider()
                            SettingsToggleRow(
                                title = "Auto-Crop Page Margins",
                                subtitle = "Trim surrounding blank scan borders automatically in reader",
                                checked = settings.readerAutoCropBorders,
                                onCheckedChange = { container.settingsStore.setReaderAutoCropBorders(it) }
                            )
                            SettingsDivider()
                            SettingsToggleRow(
                                title = "Auto-Detect Long-Strip Webtoons",
                                subtitle = "Automatically open tall vertical strip chapters in Webtoon mode",
                                checked = settings.readerAutoWebtoonDetect,
                                onCheckedChange = { container.settingsStore.setReaderAutoWebtoonDetect(it) }
                            )
                        }
                    }

                    item(key = "reader_controls") {
                        SettingsSectionCard(
                            title = "Controls & Hardware Keys",
                            highlighted = activeHighlightCardKey == "reader_controls"
                        ) {
                            if (settings.readerEnableZoom) {
                                SettingsToggleRow(
                                    title = "Pan Across Zoomed Spreads on Tap",
                                    subtitle = "Pan across zoomed-in wide pages before turning to the next page",
                                    checked = settings.readerNavigateToPan,
                                    onCheckedChange = { container.settingsStore.setReaderNavigateToPan(it) }
                                )
                                SettingsDivider()
                            }
                            SettingsToggleRow(
                                title = "Volume Key Page Turn",
                                subtitle = "Use hardware volume buttons to navigate pages",
                                checked = settings.volumeOverride,
                                onCheckedChange = { container.settingsStore.setVolumeOverride(it) }
                            )
                            FluentExpandableSection(visible = settings.volumeOverride) {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    SettingsDivider()
                                    SettingsToggleRow(
                                        title = "Allow Volume Keys for Playing Media",
                                        subtitle = "Let volume buttons adjust headphone/music volume whenever background audio is playing or the Reader HUD is open",
                                        checked = settings.volumeYieldToPlayingMedia,
                                        onCheckedChange = { container.settingsStore.setVolumeYieldToPlayingMedia(it) }
                                    )
                                    SettingsDivider()
                                    SettingsToggleRow(
                                        title = "Invert Volume Keys",
                                        subtitle = if (settings.volumeSide) "Volume Up = Next page" else "Volume Down = Next page",
                                        checked = settings.volumeSide,
                                        onCheckedChange = { container.settingsStore.flipVolumeSide() }
                                    )
                                }
                            }
                            SettingsDivider()
                            SettingsToggleRow(
                                title = "Left-Handed Reader Controls",
                                subtitle = "Mirror the floating reader dock and quick actions to the bottom-left for left-thumb reach",
                                checked = settings.readerLeftHandedControls,
                                onCheckedChange = { container.settingsStore.setReaderLeftHandedControls(it) }
                            )
                            SettingsDivider()
                            SettingsToggleRow(
                                title = "Confirm Exit on Back",
                                subtitle = "Require a second Back swipe within 1.8s before exiting the Reader",
                                checked = settings.readerConfirmExitOnBack,
                                onCheckedChange = { container.settingsStore.setReaderConfirmExitOnBack(it) }
                            )
                            SettingsDivider()
                            SettingsToggleRow(
                                title = "Keep Screen On in Reader",
                                subtitle = "Prevent device display sleep while reading",
                                checked = settings.disableLock,
                                onCheckedChange = { container.settingsStore.setDisableLock(it) }
                            )
                        }
                    }
                }
            }

            LucianSettingsCategory.NETWORK -> {
                val ispRuntime by container.dpiBypassManager.runtimeStatus.collectAsState()
                val isVpnActive by container.networkMonitor.isVpnActive.collectAsState()
                val vpnPaused = settings.ispBypassEnabled && (ispRuntime.vpnPassthroughActive || isVpnActive)
                val activeCellular = ispRuntime.activeProfileCellular
                var editingCellularProfile by remember(activeCellular) { mutableStateOf(activeCellular) }
                val effectiveActiveMode = settings.effectiveBypassModeFor(activeCellular)
                val activeProfileName = if (activeCellular) "Cellular" else "Wi-Fi"
                var draftProxyType by remember(settings.customProxyType) { mutableStateOf(settings.customProxyType) }
                var draftProxyHost by remember(settings.customProxyHost) { mutableStateOf(settings.customProxyHost) }
                var draftProxyPort by remember(settings.customProxyPort) {
                    mutableStateOf(if (settings.customProxyPort > 0) settings.customProxyPort.toString() else "")
                }
                var draftProxyUser by remember(settings.customProxyUsername) { mutableStateOf(settings.customProxyUsername) }
                var draftProxyPass by remember(settings.customProxyPassword) { mutableStateOf(settings.customProxyPassword) }
                var customProxyStatusMsg by remember { mutableStateOf<String?>(null) }
                val proxyChevronRotation by animateFloatAsState(
                    targetValue = if (customProxyExpanded) 90f else 0f,
                    animationSpec = LucianMotionTokens.tweenOrInstant(
                        durationMillis = 220,
                        easing = LucianMotionTokens.Ease,
                        reduceMotion = reduceMotion
                    ),
                    label = "customProxyChevronRotation"
                )

                LazyColumn(
                    state = subListState,
                    modifier = Modifier
                        .fillMaxSize()
                        .imePadding(),
                    contentPadding = PaddingValues(
                        start = 14.dp,
                        end = 14.dp,
                        top = 12.dp,
                        bottom = bottomPadding
                    ),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    item(key = "network_isp_bypass") {
                        SettingsSectionCard(
                            title = "Built-in ISP Bypass",
                            highlighted = activeHighlightCardKey == "network_isp_bypass"
                        ) {
                            SettingsToggleRow(
                                title = "Built-in ISP Bypass (DoH + DPI)",
                                subtitle = when {
                                    vpnPaused -> "Paused while external VPN is active · Auto-resumes when VPN disconnects"
                                    settings.ispBypassEnabled -> {
                                        val configuredActive = settings.configuredBypassModeFor(activeCellular)
                                        val modeText = if (configuredActive == IspBypassMode.AUTO) {
                                            "Auto (${effectiveActiveMode.displayLabel})"
                                        } else {
                                            effectiveActiveMode.displayLabel
                                        }
                                        "Active ($activeProfileName) · $modeText · ${settings.dohProvider.displayLabel}"
                                    }
                                    else -> "Bypass ISP DNS poisoning & SNI blocks without a VPN (routes nhentai & challenge hosts only)"
                                },
                                checked = settings.ispBypassEnabled,
                                onCheckedChange = { enabled ->
                                    container.settingsStore.setIspBypassUserExplicitOptOut(!enabled)
                                    container.settingsStore.setIspBypassEnabled(enabled)
                                    container.dpiBypassManager.applyCurrentSettingsAsync()
                                    viewModel.showToast(
                                        when {
                                            enabled && isVpnActive -> "ISP Bypass enabled (will auto-activate when VPN disconnects)"
                                            enabled -> "Built-in ISP Bypass enabled ($activeProfileName · ${effectiveActiveMode.shortLabel})"
                                            else -> "Built-in ISP Bypass disabled"
                                        }
                                    )
                                }
                            )
                            FluentExpandableSection(visible = settings.ispBypassEnabled || ispRuntime.isTesting) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 6.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    SettingsSubheading("Network Profile")
                                    val profileSegments = remember(activeCellular, fluent.success) {
                                        listOf(
                                            FluentTabSegment(
                                                key = "wifi",
                                                label = "Wi-Fi",
                                                accentDotColor = if (!activeCellular) fluent.success else null
                                            ),
                                            FluentTabSegment(
                                                key = "cellular",
                                                label = "Cellular",
                                                accentDotColor = if (activeCellular) fluent.success else null
                                            )
                                        )
                                    }
                                    FluentSegmentedTabPill(
                                        segments = profileSegments,
                                        selectedIndex = if (editingCellularProfile) 1 else 0,
                                        onSelectIndex = { idx ->
                                            editingCellularProfile = idx == 1
                                        }
                                    )
                                    DirectionalContentTransition(
                                        targetState = editingCellularProfile,
                                        orderSelector = { isCell -> if (isCell) 1 else 0 },
                                        label = "ispBypassProfileTransition"
                                    ) { isCellProfile ->
                                        val modeForProfile = settings.configuredBypassModeFor(isCellProfile)
                                        Column(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            SettingsSubheading(
                                                if (isCellProfile) "Cellular Desync Strategy" else "Wi-Fi Desync Strategy"
                                            )
                                            FlowRow(
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                IspBypassMode.entries.forEach { mode ->
                                                    FluentChip(
                                                        label = mode.displayLabel,
                                                        selected = modeForProfile == mode,
                                                        onClick = {
                                                            container.settingsStore.setIspBypassModeForProfile(isCellProfile, mode)
                                                            container.dpiBypassManager.applyCurrentSettingsAsync()
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    SettingsSubheading("Encrypted DNS (DoH)")
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        DohProvider.entries.forEach { provider ->
                                            FluentChip(
                                                label = provider.displayLabel,
                                                selected = settings.dohProvider == provider,
                                                onClick = {
                                                    container.settingsStore.setDohProvider(provider)
                                                    container.dpiBypassManager.onDohProviderChangedAsync()
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        if (ispRuntime.isTesting || isVpnActive || ispRuntime.vpnPassthroughActive) return@OutlinedButton
                                        container.dpiBypassManager.launchTestAndAutoSelect(
                                            userAgent = container.httpProvider.userAgent,
                                            targetCellular = editingCellularProfile
                                        ) { result ->
                                            container.statusFeedback.show(result.summary)
                                        }
                                    },
                                    enabled = !ispRuntime.isTesting && !isVpnActive && !ispRuntime.vpnPassthroughActive,
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text(if (ispRuntime.isTesting) "Testing..." else "Test & Auto-Select")
                                }
                                val statusLine = when {
                                    ispRuntime.isTesting -> ispRuntime.probeStageLabel ?: "Testing DoH -> API -> CDN -> Burst..."
                                    isVpnActive || ispRuntime.vpnPassthroughActive ->
                                        "External VPN active — routing directly through VPN. Disconnect VPN to benchmark."
                                    ispRuntime.kernelNfqueueActive ->
                                        "Kernel NFQUEUE active (zero-loopback · DoH enabled)"
                                    ispRuntime.lastProbeSummary != null -> ispRuntime.lastProbeSummary.orEmpty()
                                    ispRuntime.proxyPort > 0 ->
                                        "Bypass active · WebView ${if (ispRuntime.webViewProxyApplied) "protected" else "direct"}"
                                    else -> "Benchmarks API + CDN + warm connection burst"
                                }
                                Text(
                                    text = statusLine,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = fluent.textSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            if (rootPowerStatus.enabled &&
                                rootPowerStatus.daemonRunning &&
                                rootPowerStatus.supports(com.kana.meta.data.root.RootCapability.NFQUEUE_DPI)
                            ) {
                                SettingsDivider()
                                SettingsToggleRow(
                                    title = "Use Kernel NFQUEUE Engine (Zero-Loopback)",
                                    subtitle = if (isVpnActive) {
                                        "Paused while external VPN is active"
                                    } else {
                                        "Desync TLS ClientHello in kernel via META_DPI_OUT without loopback proxy"
                                    },
                                    checked = rootPowerSettings.nfqueueDpiEnabled,
                                    enabled = !isVpnActive,
                                    onCheckedChange = { enabled ->
                                        container.rootManager.updatePowerSettings { it.copy(nfqueueDpiEnabled = enabled) }
                                        container.dpiBypassManager.applyCurrentSettingsAsync()
                                    }
                                )
                            }
                        }
                    }

                    item(key = "network_custom_proxy") {
                        SettingsSectionCard(
                            title = "Advanced Custom Proxy",
                            highlighted = activeHighlightCardKey == "network_custom_proxy"
                        ) {
                            val customProxySummarySubtitle = if (settings.customProxyType == CustomProxyType.NONE) {
                                "Off"
                            } else if (settings.customProxyHost.isNotBlank() && settings.customProxyPort > 0) {
                                "${settings.customProxyType.displayLabel} · ${settings.customProxyHost}:${settings.customProxyPort}"
                            } else {
                                settings.customProxyType.displayLabel
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { customProxyExpanded = !customProxyExpanded }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Custom Proxy (HTTP / SOCKS5)",
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = fluent.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = customProxySummarySubtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (settings.customProxyType != CustomProxyType.NONE) fluent.accent else fluent.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Icon(
                                    painter = painterResource(R.drawable.ic_keyboard_arrow_right),
                                    contentDescription = if (customProxyExpanded) "Collapse Custom Proxy" else "Expand Custom Proxy",
                                    tint = fluent.textTertiary,
                                    modifier = Modifier
                                        .size(20.dp)
                                        .graphicsLayer { rotationZ = proxyChevronRotation }
                                )
                            }
                            FluentExpandableSection(visible = customProxyExpanded) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 6.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Text(
                                        text = "Optional upstream proxy for nhentai & challenge hosts (disables DPI desync on proxy leg; SOCKS5 resolves DNS remotely).",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = fluent.textSecondary
                                    )
                                    val proxyTypeSegments = remember {
                                        CustomProxyType.entries.map { pType ->
                                            FluentTabSegment(key = pType.name, label = pType.displayLabel)
                                        }
                                    }
                                    FluentSegmentedTabPill(
                                        segments = proxyTypeSegments,
                                        selectedIndex = CustomProxyType.entries.indexOf(draftProxyType).coerceAtLeast(0),
                                        onSelectIndex = { idx ->
                                            val pType = CustomProxyType.entries[idx]
                                            draftProxyType = pType
                                            if (pType == CustomProxyType.NONE) {
                                                customProxyStatusMsg = null
                                                container.settingsStore.setCustomProxy(
                                                    settings.customProxyConfig.copy(type = CustomProxyType.NONE)
                                                )
                                                container.dpiBypassManager.applyCurrentSettingsAsync()
                                                viewModel.showToast("Custom proxy disabled")
                                            }
                                        }
                                    )
                                    FluentExpandableSection(visible = draftProxyType != CustomProxyType.NONE) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(top = 6.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                OutlinedTextField(
                                                    value = draftProxyHost,
                                                    onValueChange = { draftProxyHost = it },
                                                    label = { Text("Host / IP") },
                                                    placeholder = { Text("127.0.0.1") },
                                                    singleLine = true,
                                                    modifier = Modifier
                                                        .weight(1.7f)
                                                        .registerFocusedTextFieldBounds()
                                                )
                                                OutlinedTextField(
                                                    value = draftProxyPort,
                                                    onValueChange = { next ->
                                                        draftProxyPort = next.filter { it.isDigit() }.take(5)
                                                    },
                                                    label = { Text("Port") },
                                                    placeholder = { Text(if (draftProxyType == CustomProxyType.SOCKS5) "1080" else "8080") },
                                                    singleLine = true,
                                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .registerFocusedTextFieldBounds()
                                                )
                                            }
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                OutlinedTextField(
                                                    value = draftProxyUser,
                                                    onValueChange = { draftProxyUser = it },
                                                    label = { Text("Username (optional)") },
                                                    singleLine = true,
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .registerFocusedTextFieldBounds()
                                                )
                                                OutlinedTextField(
                                                    value = draftProxyPass,
                                                    onValueChange = { draftProxyPass = it },
                                                    label = { Text("Password (optional)") },
                                                    singleLine = true,
                                                    visualTransformation = PasswordVisualTransformation(),
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .registerFocusedTextFieldBounds()
                                                )
                                            }
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                OutlinedButton(
                                                    onClick = {
                                                        if (ispRuntime.isTestingCustomProxy) return@OutlinedButton
                                                        val candidate = CustomUpstreamProxyConfig(
                                                            type = draftProxyType,
                                                            host = draftProxyHost.trim(),
                                                            port = draftProxyPort.trim().toIntOrNull() ?: 0,
                                                            username = draftProxyUser,
                                                            password = draftProxyPass
                                                        )
                                                        val err = candidate.validationError(ispRuntime.proxyPort)
                                                        if (err != null) {
                                                            customProxyStatusMsg = err
                                                            viewModel.showToast(err)
                                                            return@OutlinedButton
                                                        }
                                                        container.settingsStore.setCustomProxy(candidate)
                                                        container.dpiBypassManager.applyCurrentSettingsAsync()
                                                        customProxyStatusMsg = "Testing ${candidate.redactedSummary()}..."
                                                        container.dpiBypassManager.launchTestCustomProxy(
                                                            config = candidate,
                                                            userAgent = container.httpProvider.userAgent
                                                        ) { _, msg ->
                                                            customProxyStatusMsg = msg
                                                            container.statusFeedback.show(msg)
                                                        }
                                                    },
                                                    enabled = !ispRuntime.isTestingCustomProxy,
                                                    shape = RoundedCornerShape(12.dp)
                                                ) {
                                                    Text(if (ispRuntime.isTestingCustomProxy) "Testing..." else "Apply & Test Proxy")
                                                }
                                                val proxyHint = customProxyStatusMsg ?: if (ispRuntime.customProxyActive) {
                                                    "Active · ${ispRuntime.customProxySummary}"
                                                } else {
                                                    "Enter host & port, then tap Apply & Test"
                                                }
                                                Text(
                                                    text = proxyHint,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = fluent.textSecondary,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    item(key = "network_quality_tags") {
                        SettingsSectionCard(
                            title = "Data Usage & Sync",
                            highlighted = activeHighlightCardKey == "network_quality_tags"
                        ) {
                            val dataUsageSegments = remember {
                                DataUsageType.entries.map { usage ->
                                    FluentTabSegment(key = usage.name, label = usage.displayLabel)
                                }
                            }
                            SettingsSubheading("Wi-Fi Image Quality")
                            FluentSegmentedTabPill(
                                segments = dataUsageSegments,
                                selectedIndex = DataUsageType.entries.indexOf(settings.wifiUsage).coerceAtLeast(0),
                                onSelectIndex = { idx ->
                                    container.settingsStore.setWifiUsage(DataUsageType.entries[idx])
                                }
                            )
                            SettingsDivider()
                            SettingsSubheading("Cellular Image Quality")
                            FluentSegmentedTabPill(
                                segments = dataUsageSegments,
                                selectedIndex = DataUsageType.entries.indexOf(settings.mobileUsage).coerceAtLeast(0),
                                onSelectIndex = { idx ->
                                    container.settingsStore.setMobileUsage(DataUsageType.entries[idx])
                                }
                            )
                            SettingsDivider()
                            SettingsToggleRow(
                                title = "Preload Full Chapter on Mobile Data",
                                subtitle = "Automatically cache all pages on 4G/5G while viewing Gallery Detail (otherwise caps detail preload to cover + first 3 pages until Reader opens)",
                                checked = settings.preloadFullChapterOnCellular,
                                onCheckedChange = { enabled ->
                                    container.settingsStore.setPreloadFullChapterOnCellular(enabled)
                                }
                            )
                            SettingsDivider()
                            SettingsSubheading("Max Concurrent Notifications")
                            FluentSlider(
                                value = settings.maxNotifications.coerceIn(1, 50).toFloat(),
                                onValueChange = { container.settingsStore.setMaxNotifications(it.roundToInt()) },
                                valueRange = 1f..50f,
                                valueLabel = "${settings.maxNotifications}"
                            )
                            SettingsDivider()
                            SettingsActionRow(
                                iconRes = R.drawable.ic_sync,
                                title = "Refresh Tag Database",
                                subtitle = "Sync latest tags index (v${settings.lastTagsVersion})",
                                onClick = {
                                    MetaScrapeTagsWorker.schedule(context, force = true)
                                    viewModel.showToast("Tag database refresh scheduled")
                                }
                            )
                        }
                    }
                }
            }

            LucianSettingsCategory.STORAGE -> {
                val foldersExpanded = storageFoldersOverride ?: !libDiagnostics.warningMessage.isNullOrBlank()
                LazyColumn(
                    state = subListState,
                    modifier = Modifier
                        .fillMaxSize()
                        .imePadding(),
                    contentPadding = PaddingValues(
                        start = 14.dp,
                        end = 14.dp,
                        top = 12.dp,
                        bottom = bottomPadding
                    ),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    item(key = "storage_meter") {
                        SettingsSectionCard(
                            title = "Storage & Downloads",
                            highlighted = activeHighlightCardKey == "storage_meter"
                        ) {
                            HumanStorageSummaryCard(
                                storageBreakdown = storageBreakdown,
                                downloadedGalleryCount = downloadedCount,
                                clearableCacheBytes = clearableCacheBytes,
                                deviceFreeBytes = deviceFreeBytes,
                                deviceTotalBytes = deviceTotalBytes,
                                storageFoldersExpanded = foldersExpanded,
                                onClearCache = { showClearCacheConfirm = true },
                                onFreeUpSpace = { showFreeUpSpaceSheet = true },
                                onToggleStorageFolders = { storageFoldersOverride = !foldersExpanded },
                                storageFoldersDropdownContent = {
                                    Text(
                                        text = "Download Storage Root",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = fluent.textSecondary
                                    )
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        usableRoots.forEachIndexed { idx, path ->
                                            StorageDropdownStaggeredRow(
                                                index = idx,
                                                visible = foldersExpanded,
                                                reduceMotion = reduceMotion
                                            ) {
                                                StorageRootChoiceCard(
                                                    path = path,
                                                    selected = settings.savePath == path,
                                                    onClick = {
                                                        container.settingsStore.setSavePath(path)
                                                        container.storageTree.ensureDirectories()
                                                        container.localLibraryIndex.onSavePathChanged()
                                                        viewModel.loadDownloaded(forceRescan = true)
                                                        viewModel.showToast("Download storage root updated")
                                                    }
                                                )
                                            }
                                        }
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !allFilesGranted) {
                                            OutlinedButton(
                                                onClick = {
                                                    val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                                                        data = "package:${context.packageName}".toUri()
                                                    }
                                                    try {
                                                        allFilesLauncher.launch(intent)
                                                    } catch (_: Throwable) {
                                                        try {
                                                            allFilesLauncher.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                                                        } catch (_: ActivityNotFoundException) {
                                                            viewModel.showToast("Could not open system All Files Access screen")
                                                        }
                                                    }
                                                },
                                                modifier = Modifier.fillMaxWidth(),
                                                shape = RoundedCornerShape(10.dp)
                                            ) {
                                                Text("Grant All Files Access (shared NClientV3 folders)")
                                            }
                                        }
                                        OutlinedButton(
                                            onClick = { customStoragePathEditorOpen = !customStoragePathEditorOpen },
                                            modifier = Modifier.fillMaxWidth(),
                                            shape = RoundedCornerShape(10.dp)
                                        ) {
                                            Text(
                                                if (customStoragePathEditorOpen) {
                                                    "Hide Custom Folder Path"
                                                } else {
                                                    "Choose Custom Folder..."
                                                }
                                            )
                                        }
                                        FluentExpandableSection(visible = customStoragePathEditorOpen) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(top = 4.dp),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                OutlinedTextField(
                                                    value = customPathInput,
                                                    onValueChange = { customPathInput = it },
                                                    singleLine = true,
                                                    label = { Text("Custom Storage Root") },
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .registerFocusedTextFieldBounds(),
                                                    shape = RoundedCornerShape(10.dp)
                                                )
                                                Button(
                                                    onClick = {
                                                        val trimmed = customPathInput.trim()
                                                        if (trimmed.isNotEmpty()) {
                                                            val target = File(trimmed)
                                                            if (target.exists() && target.canRead()) {
                                                                container.settingsStore.setSavePath(trimmed)
                                                                container.storageTree.ensureDirectories()
                                                                container.localLibraryIndex.onSavePathChanged()
                                                                viewModel.loadDownloaded(forceRescan = true)
                                                                viewModel.showToast("Storage root updated")
                                                            } else {
                                                                viewModel.showToast("Folder not readable. Grant All Files Access or check path.")
                                                            }
                                                        }
                                                    },
                                                    shape = RoundedCornerShape(10.dp),
                                                    colors = ButtonDefaults.buttonColors(
                                                        containerColor = fluent.accent,
                                                        contentColor = fluent.onAccent
                                                    )
                                                ) {
                                                    Text("Apply")
                                                }
                                            }
                                        }
                                    }
                                }
                            )
                        }
                    }

                    item(key = "storage_cache_hygiene") {
                        SettingsSectionCard(
                            title = "Automatic Cache Hygiene",
                            highlighted = activeHighlightCardKey == "storage_cache_hygiene",
                            modifier = lucianAnimateItem()
                        ) {
                            val fontScale = LocalDensity.current.fontScale
                            val ttlSegments = remember {
                                ImageCacheTtlOption.entries.map { option ->
                                    FluentTabSegment(key = option.name, label = option.displayLabel)
                                }
                            }
                            SettingsSubheading("Auto-Clear Image Cache After")
                            FluentSegmentedTabPill(
                                segments = ttlSegments,
                                selectedIndex = ImageCacheTtlOption.entries.indexOf(settings.imageCacheTtl).coerceAtLeast(0),
                                onSelectIndex = { idx ->
                                    val option = ImageCacheTtlOption.entries[idx]
                                    container.settingsStore.setImageCacheTtl(option)
                                    container.syncCacheHygieneSchedule()
                                    viewModel.showToast("Image cache auto-clear: ${option.displayLabel}")
                                },
                                scrollable = true
                            )
                            SettingsDivider()
                            val maxSizeSegments = remember {
                                MaxImageCacheSizeOption.entries.map { option ->
                                    FluentTabSegment(key = option.name, label = option.displayLabel)
                                }
                            }
                            SettingsSubheading("Max Image Cache Size")
                            FluentSegmentedTabPill(
                                segments = maxSizeSegments,
                                selectedIndex = MaxImageCacheSizeOption.entries.indexOf(settings.maxImageCacheSize).coerceAtLeast(0),
                                onSelectIndex = { idx ->
                                    val option = MaxImageCacheSizeOption.entries[idx]
                                    container.settingsStore.setMaxImageCacheSize(option)
                                    container.sweepExpiredCachesAsync(force = true)
                                    viewModel.showToast("Max image cache: ${option.displayLabel}")
                                },
                                scrollable = fontScale >= 1.3f
                            )
                            Text(
                                text = "Keeps active reading chapters warm while safely clearing idle preloaded pages on startup, resume, and every 2 hours.",
                                style = MaterialTheme.typography.labelSmall,
                                color = fluent.textTertiary
                            )
                        }
                    }

                    item(key = "storage_download_format") {
                        SettingsSectionCard(
                            title = "Download Container Format",
                            highlighted = activeHighlightCardKey == "storage_download_format",
                            modifier = lucianAnimateItem()
                        ) {
                            val formatSegments = remember {
                                listOf(
                                    FluentTabSegment(key = GalleryDownloadFormat.FOLDER.name, label = "Folder"),
                                    FluentTabSegment(key = GalleryDownloadFormat.CBZ.name, label = "CBZ"),
                                    FluentTabSegment(key = GalleryDownloadFormat.ZIP.name, label = "ZIP")
                                )
                            }
                            FluentSegmentedTabPill(
                                segments = formatSegments,
                                selectedIndex = GalleryDownloadFormat.entries.indexOf(settings.downloadFormat).coerceAtLeast(0),
                                onSelectIndex = { idx ->
                                    val fmt = GalleryDownloadFormat.entries[idx]
                                    container.settingsStore.setDownloadFormat(fmt)
                                    viewModel.showToast("Download format: ${fmt.displayLabel}")
                                }
                            )
                            Text(
                                text = "Folder keeps 100% NClientV3 directory compatibility. CBZ and ZIP stream official pre-built archives when signed in, falling back to zero-recompression stored archives with ComicInfo.xml.",
                                style = MaterialTheme.typography.labelSmall,
                                color = fluent.textTertiary
                            )
                        }
                    }

                    item(key = "storage_external_archives") {
                        SettingsSectionCard(
                            title = "External Local Archives (.cbz / .zip / .pdf)",
                            highlighted = activeHighlightCardKey == "storage_external_archives",
                            modifier = lucianAnimateItem()
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = externalArchivesInput,
                                    onValueChange = { externalArchivesInput = it },
                                    singleLine = true,
                                    label = { Text("Optional .cbz / .zip / .pdf directory") },
                                    modifier = Modifier
                                        .weight(1f)
                                        .registerFocusedTextFieldBounds(),
                                    shape = RoundedCornerShape(10.dp)
                                )
                                Button(
                                    onClick = {
                                        val trimmed = externalArchivesInput.trim()
                                        if (trimmed.isEmpty()) {
                                            container.settingsStore.setExternalArchivesPath("")
                                            container.localLibraryIndex.onSavePathChanged()
                                            viewModel.loadDownloaded(forceRescan = true)
                                            viewModel.showToast("External archives folder cleared")
                                        } else {
                                            val dir = File(trimmed)
                                            if (dir.isDirectory && dir.canRead()) {
                                                container.settingsStore.setExternalArchivesPath(trimmed)
                                                container.localLibraryIndex.onSavePathChanged()
                                                viewModel.loadDownloaded(forceRescan = true)
                                                viewModel.showToast("External archives folder linked")
                                            } else {
                                                viewModel.showToast("Folder not readable. Grant All Files Access or check path.")
                                            }
                                        }
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = fluent.accent,
                                        contentColor = fluent.onAccent
                                    )
                                ) {
                                    Text(if (externalArchivesInput.trim().isEmpty()) "Clear" else "Apply")
                                }
                            }
                        }
                    }

                    item(key = "storage_saved_images") {
                        SettingsSectionCard(
                            title = "Saved Page Image Folder",
                            highlighted = activeHighlightCardKey == "storage_saved_images",
                            modifier = lucianAnimateItem()
                        ) {
                            val savedImageSegments = remember {
                                listOf(
                                    FluentTabSegment(key = SavedImageConfig.Destination.PUBLIC_GALLERY.name, label = "Public Gallery"),
                                    FluentTabSegment(key = SavedImageConfig.Destination.CUSTOM_SAF.name, label = "Custom SAF"),
                                    FluentTabSegment(key = SavedImageConfig.Destination.APP_PRIVATE.name, label = "App-Private")
                                )
                            }
                            FluentSegmentedTabPill(
                                segments = savedImageSegments,
                                selectedIndex = SavedImageConfig.Destination.entries.indexOf(settings.savedImageMode).coerceAtLeast(0),
                                onSelectIndex = { idx ->
                                    when (SavedImageConfig.Destination.entries[idx]) {
                                        SavedImageConfig.Destination.PUBLIC_GALLERY -> {
                                            container.settingsStore.setSavedImageDestination(
                                                SavedImageConfig.Destination.PUBLIC_GALLERY
                                            )
                                        }
                                        SavedImageConfig.Destination.CUSTOM_SAF -> {
                                            try {
                                                safSavedFolderLauncher.launch(null)
                                            } catch (_: ActivityNotFoundException) {
                                                viewModel.showToast("No folder picker available on device")
                                            }
                                        }
                                        SavedImageConfig.Destination.APP_PRIVATE -> {
                                            container.settingsStore.setSavedImageDestination(
                                                SavedImageConfig.Destination.APP_PRIVATE
                                            )
                                        }
                                    }
                                },
                                compact = true
                            )
                            var lastCustomFolderLabel by remember { mutableStateOf(settings.savedImageTreeLabel) }
                            if (settings.savedImageTreeLabel.isNotBlank()) {
                                lastCustomFolderLabel = settings.savedImageTreeLabel
                            }
                            val showCustomFolderLabel =
                                settings.savedImageMode == SavedImageConfig.Destination.CUSTOM_SAF &&
                                    settings.savedImageTreeLabel.isNotBlank()
                            FluentExpandableSection(visible = showCustomFolderLabel) {
                                val shownLabel = settings.savedImageTreeLabel.ifBlank { lastCustomFolderLabel }
                                Text(
                                    text = "Active custom folder: $shownLabel (tap Custom SAF to pick another)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = fluent.textSecondary
                                )
                            }
                        }
                    }
                }
            }

            LucianSettingsCategory.PRIVACY -> {
                LazyColumn(
                    state = subListState,
                    modifier = Modifier
                        .fillMaxSize()
                        .imePadding(),
                    contentPadding = PaddingValues(
                        start = 14.dp,
                        end = 14.dp,
                        top = 12.dp,
                        bottom = bottomPadding
                    ),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    item(key = "privacy_lock") {
                        SettingsSectionCard(
                            title = "App Lock",
                            highlighted = activeHighlightCardKey == "privacy_lock"
                        ) {
                            SettingsToggleRow(
                                title = "Screen Lock / Biometric",
                                subtitle = "Require your device fingerprint, face, PIN, or pattern whenever Meta opens",
                                checked = settings.hasCredentialsLock,
                                onCheckedChange = { enableLock ->
                                    runWithSecurityVerification(
                                        title = if (enableLock) "Enable App Lock" else "Disable App Lock",
                                        subtitle = if (enableLock) {
                                            "Verify your device screen lock or biometric to enable App Lock"
                                        } else {
                                            "Verify your device screen lock or biometric to turn off App Lock"
                                        },
                                        requireFreshPrompt = true,
                                        onVerified = {
                                            container.settingsStore.setHasCredentialsLock(enableLock)
                                            viewModel.showToast(
                                                if (enableLock) "App Lock enabled" else "App Lock disabled"
                                            )
                                        }
                                    )
                                }
                            )
                            FluentExpandableSection(visible = settings.hasCredentialsLock) {
                                Column(
                                    modifier = Modifier.padding(top = 6.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    SettingsSubheading("Lock Grace Period")
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        PinLockGracePeriod.entries.forEach { grace ->
                                            FluentChip(
                                                label = grace.displayLabel,
                                                selected = settings.pinLockGracePeriod == grace,
                                                onClick = {
                                                    if (grace == settings.pinLockGracePeriod) return@FluentChip
                                                    val weakening = grace.ordinal > settings.pinLockGracePeriod.ordinal ||
                                                        grace == PinLockGracePeriod.ON_SCREEN_OFF
                                                    if (weakening) {
                                                        runWithSecurityVerification(
                                                            title = "Change Lock Grace Period",
                                                            subtitle = "Verify your identity before extending lock grace period",
                                                            onVerified = {
                                                                container.settingsStore.setPinLockGracePeriod(grace)
                                                            }
                                                        )
                                                    } else {
                                                        container.settingsStore.setPinLockGracePeriod(grace)
                                                    }
                                                }
                                            )
                                        }
                                    }
                                    SettingsDivider()
                                    SettingsToggleRow(
                                        title = "Slide to Unlock",
                                        subtitle = "Swipe an interactive unlock track before triggering Screen Lock / Biometric verification",
                                        checked = settings.slideToUnlockEnabled,
                                        onCheckedChange = { enabled ->
                                            if (!enabled) {
                                                runWithSecurityVerification(
                                                    title = "Disable Slide to Unlock",
                                                    subtitle = "Verify your identity before changing lock screen behavior",
                                                    onVerified = {
                                                        container.settingsStore.setSlideToUnlockEnabled(false)
                                                    }
                                                )
                                            } else {
                                                container.settingsStore.setSlideToUnlockEnabled(true)
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }

                    item(key = "privacy_stealth") {
                        SettingsSectionCard(
                            title = "Stealth & Incognito",
                            highlighted = activeHighlightCardKey == "privacy_stealth"
                        ) {
                            SettingsToggleRow(
                                title = "Calculator Launcher Disguise",
                                subtitle = "Replace app launcher icon and label with Calculator when Meta minimizes",
                                checked = settings.fakeCalculatorIcon,
                                onCheckedChange = { enabled ->
                                    val applyDisguise = {
                                        container.settingsStore.setFakeCalculatorIcon(enabled)
                                        viewModel.showToast(
                                            if (enabled) {
                                                "Calculator disguise applies when Meta minimizes"
                                            } else {
                                                "Meta icon restores when Meta minimizes"
                                            }
                                        )
                                    }
                                    if (!enabled && settings.hasCredentialsLock) {
                                        runWithSecurityVerification(
                                            title = "Disable Calculator Disguise",
                                            subtitle = "Verify your identity before disabling stealth icon disguise",
                                            onVerified = applyDisguise
                                        )
                                    } else {
                                        applyDisguise()
                                    }
                                }
                            )
                            SettingsDivider()
                            SettingsToggleRow(
                                title = "Hide in Recents & Block Screenshots",
                                subtitle = if (settings.isCalculatorDisguiseActive) {
                                    "Automatically enforced while Calculator Launcher Disguise is active"
                                } else {
                                    "Attaches FLAG_SECURE to hide app preview and block screenshots"
                                },
                                checked = settings.hideMultitasking || settings.isCalculatorDisguiseActive,
                                enabled = !settings.isCalculatorDisguiseActive,
                                onCheckedChange = { enabled ->
                                    if (settings.isCalculatorDisguiseActive) return@SettingsToggleRow
                                    if (!enabled && settings.hasCredentialsLock) {
                                        runWithSecurityVerification(
                                            title = "Allow Screenshots & Recents",
                                            subtitle = "Verify your identity before disabling screenshot protection",
                                            onVerified = {
                                                container.settingsStore.setHideMultitasking(false)
                                            }
                                        )
                                    } else {
                                        container.settingsStore.setHideMultitasking(enabled)
                                    }
                                }
                            )
                            SettingsDivider()
                            SettingsToggleRow(
                                title = "Incognito Session (RAM-Only)",
                                subtitle = "Pause reading history, search history, random history, and analytics until turned off or app restarts",
                                checked = incognitoActive,
                                onCheckedChange = { enabled ->
                                    container.setIncognitoActive(enabled)
                                    viewModel.showToast(
                                        if (enabled) "Incognito active · zero history recorded" else "Incognito off"
                                    )
                                }
                            )
                        }
                    }
                }
            }

            LucianSettingsCategory.BACKUP_ABOUT -> {
                LazyColumn(
                    state = subListState,
                    modifier = Modifier
                        .fillMaxSize()
                        .imePadding(),
                    contentPadding = PaddingValues(
                        start = 14.dp,
                        end = 14.dp,
                        top = 12.dp,
                        bottom = bottomPadding
                    ),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    item(key = "backup_zip") {
                        SettingsSectionCard(
                            title = "Backup & Restore",
                            highlighted = activeHighlightCardKey == "backup_zip"
                        ) {
                            SettingsActionRow(
                                iconRes = R.drawable.ic_archive,
                                title = "Backup & Restore (ZIP)",
                                subtitle = "Export or import Merge/Replace backups & configure rolling auto-backups",
                                onClick = { showBackupSheet = true }
                            )
                        }
                    }

                    item(key = "about_ota") {
                        SettingsSectionCard(
                            title = "OTA Updates & Channel",
                            highlighted = activeHighlightCardKey == "about_ota"
                        ) {
                            OtaUpdateSettingsRow(
                                container = container,
                                currentDisplayVersion = currentDisplayVersion,
                                receiveBetaUpdates = settings.receiveBetaUpdates,
                                onToast = { msg -> viewModel.showToast(msg) }
                            )
                            SettingsDivider()
                            SettingsToggleRow(
                                title = "Check for Updates on Startup",
                                subtitle = "Automatically check update.json when Meta opens",
                                checked = settings.checkUpdateOnStartup,
                                onCheckedChange = { container.settingsStore.setCheckUpdateOnStartup(it) }
                            )
                            SettingsDivider()
                            SettingsToggleRow(
                                title = "Beta Updates (Commit Builds)",
                                subtitle = "OFF: official stable releases only. ON: automatically receive every commit pushed to main with its commit changelog.",
                                checked = settings.receiveBetaUpdates,
                                onCheckedChange = { container.settingsStore.setReceiveBetaUpdates(it) }
                            )
                        }
                    }

                    item(key = "about_tools") {
                        SettingsSectionCard(
                            title = "Diagnostics & About",
                            highlighted = activeHighlightCardKey == "about_tools"
                        ) {
                            SettingsActionRow(
                                iconRes = R.drawable.ic_help,
                                title = "Re-run Setup Wizard",
                                subtitle = "Configure login, sort, language, tags, and reader defaults",
                                onClick = onOpenOnboarding
                            )
                            SettingsDivider()
                            SettingsActionRow(
                                iconRes = R.drawable.ic_settings,
                                title = "Diagnostics & Debug Info",
                                subtitle = "Storage paths, detailed cache breakdown, native engine, crash log, and debug report",
                                onClick = { showDiagnosticsSheet = true }
                            )
                            SettingsDivider()
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Meta Version",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = fluent.textSecondary
                                )
                                Text(
                                    text = if (BuildConfig.GIT_COMMIT_SHA.isNotBlank() && BuildConfig.GIT_COMMIT_SHA != "local") {
                                        "$currentDisplayVersion · ${BuildConfig.GIT_COMMIT_SHA}"
                                    } else {
                                        currentDisplayVersion
                                    },
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = fluent.textPrimary
                                )
                            }
                        }
                    }
                }
            }

            LucianSettingsCategory.SYSTEM_ROOT -> {
                val isVpnActiveRoot by container.networkMonitor.isVpnActive.collectAsState()
                LazyColumn(
                    state = subListState,
                    modifier = Modifier
                        .fillMaxSize()
                        .imePadding(),
                    contentPadding = PaddingValues(
                        start = 14.dp,
                        end = 14.dp,
                        top = 12.dp,
                        bottom = bottomPadding
                    ),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    rootPowerSettingsItems(
                        container = container,
                        rootSettings = rootPowerSettings,
                        rootStatus = rootPowerStatus,
                        isVpnActive = isVpnActiveRoot,
                        hasCredentialsLock = settings.hasCredentialsLock,
                        activeHighlightCardKey = activeHighlightCardKey.orEmpty(),
                        scope = scope,
                        onRequestBiometricGate = { title, subtitle, onVerified ->
                            runWithSecurityVerification(
                                title = title,
                                subtitle = subtitle,
                                requireFreshPrompt = true,
                                onVerified = onVerified
                            )
                        },
                        onOpenLegacyMigrationPreview = {
                            scope.launch {
                                val res = container.stageLegacyNclientMigrationPreview()
                                res.onSuccess { preview ->
                                    container.backupManager.discardPreview(pendingBackupPreview)
                                    pendingBackupPreview = preview
                                }.onFailure { err ->
                                    viewModel.showToast(err.message ?: "Legacy NClientV3 migration failed")
                                }
                            }
                        },
                        onToast = { msg -> viewModel.showToast(msg) }
                    )
                }
            }
        }
    }

    if (showBackupSheet) {
        BackupMigrationSheet(
            onDismiss = { showBackupSheet = false },
            onExportZip = {
                val launchExport = {
                    try {
                        exportZipLauncher.launch("Meta_Backup_${BuildConfig.VERSION_NAME}.zip")
                    } catch (_: ActivityNotFoundException) {
                        viewModel.showToast("No file manager available to save ZIP backup")
                    }
                }
                if (settings.hasCredentialsLock) {
                    runWithSecurityVerification(
                        title = "Export Backup ZIP",
                        subtitle = "Verify your identity before exporting unencrypted library data",
                        onVerified = launchExport
                    )
                } else {
                    launchExport()
                }
            },
            onImportZip = { chosenMode ->
                backupRestoreMode = chosenMode
                try {
                    importZipLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                } catch (_: ActivityNotFoundException) {
                    viewModel.showToast("No file picker available to open ZIP backup")
                }
            },
            restoreMode = backupRestoreMode,
            onRestoreModeChange = { backupRestoreMode = it },
            autoBackupFrequency = settings.autoBackupFrequency,
            lastAutoBackupMillis = settings.lastAutoBackupMillis,
            onUpdateAutoBackupFrequency = { freq ->
                container.settingsStore.setAutoBackupFrequency(freq)
                BackupManager.syncAutoBackupSchedule(context, freq)
                viewModel.showToast(
                    if (freq.intervalHours > 0L) "Auto-backup set to ${freq.label}" else "Auto-backup turned off"
                )
            },
            onCreateLocalAutoBackupNow = {
                val createSnapshot = {
                    scope.launch {
                        val res = container.backupManager.exportAutoBackupNow(isPreRestoreSnapshot = false)
                        localBackupRefreshNonce++
                        viewModel.showToast(res.message)
                    }
                    Unit
                }
                if (settings.hasCredentialsLock) {
                    runWithSecurityVerification(
                        title = "Save Local Snapshot",
                        subtitle = "Verify your identity before saving an unencrypted backup snapshot",
                        onVerified = createSnapshot
                    )
                } else {
                    createSnapshot()
                }
            },
            localBackups = localBackupEntries,
            onRestoreLocalBackup = { entry, chosenMode ->
                backupRestoreMode = chosenMode
                scope.launch {
                    val inspected = container.backupManager.inspectFromFile(entry.file)
                    inspected.onSuccess { preview ->
                        container.backupManager.discardPreview(pendingBackupPreview)
                        pendingBackupPreview = preview
                    }.onFailure { err ->
                        viewModel.showToast(err.message ?: "Invalid or corrupted local backup ZIP")
                    }
                }
            }
        )
    }

    pendingBackupPreview?.let { activePreview ->
        BackupRestoreDiffPreviewSheet(
            preview = activePreview,
            selectedMode = backupRestoreMode,
            onSelectMode = { backupRestoreMode = it },
            restoring = backupRestoreBusy,
            onDismiss = {
                if (!backupRestoreBusy) {
                    container.backupManager.discardPreview(activePreview)
                    pendingBackupPreview = null
                }
            },
            onConfirmRestore = { chosenMode ->
                if (!backupRestoreBusy) {
                    val executeRestore = {
                        backupRestoreBusy = true
                        scope.launch {
                            try {
                                val res = container.backupManager.executeConfirmedRestore(activePreview, chosenMode)
                                pendingBackupPreview = null
                                localBackupRefreshNonce++
                                breakdownRefreshNonce++
                                viewModel.showToast(res.message)
                                if (res.success) {
                                    viewModel.loadFavorites(page = 1)
                                    viewModel.loadDownloaded(forceRescan = true)
                                }
                            } finally {
                                backupRestoreBusy = false
                            }
                        }
                        Unit
                    }
                    if (settings.hasCredentialsLock && chosenMode == BackupRestoreMode.REPLACE) {
                        runWithSecurityVerification(
                            title = "Replace All Data",
                            subtitle = "Verify your identity before overwriting all Meta data with this backup",
                            requireFreshPrompt = true,
                            onVerified = executeRestore
                        )
                    } else {
                        executeRestore()
                    }
                }
            }
        )
    }

    if (showFreeUpSpaceSheet) {
        FreeUpSpaceSheet(
            container = container,
            localItems = indexedLocalItems,
            onDismiss = { showFreeUpSpaceSheet = false },
            onDeleteTargets = { selectedTargets ->
                val (deletedCount, freedBytes) = viewModel.deleteLocalDownloadedItems(selectedTargets)
                cacheSizeBytes = container.storageTree.calculateCacheSizeBytes()
                breakdownRefreshNonce++
                showFreeUpSpaceSheet = false
                if (deletedCount > 0) {
                    viewModel.showToast(
                        "Freed ${FormattingUtils.formatByteSize(freedBytes)} across $deletedCount ${if (deletedCount == 1) "gallery" else "galleries"} · library metadata preserved"
                    )
                } else {
                    viewModel.showToast("Could not delete selected local files")
                }
            }
        )
    }

    if (showClearCacheConfirm) {
        val clearableBytes = storageBreakdown.totalManagedCacheBytes.coerceAtLeast(cacheSizeBytes)
        ConfirmActionSheet(
            title = "Clear App Cache",
            message = "Remove ${FormattingUtils.formatByteSize(clearableBytes)} of cached thumbnails, API metadata, and temporary files? Downloaded manga and reading history are untouched.",
            confirmLabel = "Clear Cache",
            destructive = true,
            onDismiss = { showClearCacheConfirm = false },
            onConfirm = {
                scope.launch {
                    container.clearAllManagedCaches()
                    cacheSizeBytes = container.storageTree.calculateCacheSizeBytes()
                    breakdownRefreshNonce++
                    viewModel.showToast("Cache cleared")
                }
            }
        )
    }

    if (showCustomIconShortcutSheet) {
        CustomHomeIconShortcutSheet(
            sourceBitmap = customIconSourceBitmap,
            onDismiss = { showCustomIconShortcutSheet = false },
            onPickImage = {
                try {
                    customIconImageLauncher.launch(arrayOf("image/*"))
                } catch (_: ActivityNotFoundException) {
                    viewModel.showToast("No image picker app available on device")
                }
            },
            onPinShortcut = { bmp, cropShape, label ->
                val res = LauncherIconController.requestPinCustomHomeIcon(
                    context = context,
                    squareSource = bmp,
                    shape = cropShape,
                    rawLabel = label
                )
                res.onSuccess {
                    showCustomIconShortcutSheet = false
                    viewModel.showToast("Home-screen shortcut pin requested")
                }.onFailure { err ->
                    viewModel.showToast(err.message ?: "Unable to pin shortcut")
                }
            }
        )
    }

    if (showDiagnosticsSheet) {
        DeveloperDiagnosticsSheet(
            container = container,
            settings = settings,
            libDiagnostics = libDiagnostics,
            indexedLocalItems = indexedLocalItems,
            offlineCount = offlineGalleryIds.size,
            allFilesGranted = allFilesGranted,
            storageBreakdown = storageBreakdown,
            cacheSizeBytes = cacheSizeBytes,
            accountSignedIn = account.isSignedIn,
            accountHasApiKey = account.hasValidApiKey,
            currentDisplayVersion = currentDisplayVersion,
            nativeDiagnosticSummary = nativeDiagnosticSummary,
            onDismiss = { showDiagnosticsSheet = false },
            onSweepTemp = {
                scope.launch {
                    val report = container.cacheHygieneManager.sweepAllTempAndOrphansNow()
                    cacheSizeBytes = container.storageTree.calculateCacheSizeBytes()
                    breakdownRefreshNonce++
                    if (report.deletedFileCount > 0) {
                        viewModel.showToast(
                            "Cleaned ${report.deletedFileCount} temp file(s) (${FormattingUtils.formatByteSize(report.reclaimedBytes)})"
                        )
                    } else {
                        viewModel.showToast("No temporary or orphan files to clean")
                    }
                }
            },
            onClearApiCacheOnly = {
                scope.launch {
                    withContext(Dispatchers.IO) {
                        container.apiCache.clearAll()
                    }
                    cacheSizeBytes = container.storageTree.calculateCacheSizeBytes()
                    breakdownRefreshNonce++
                    viewModel.showToast("API metadata cache cleared")
                }
            },
            onToast = { msg -> viewModel.showToast(msg) }
        )
    }

    if (showLogoutConfirm) {
        ConfirmActionSheet(
            title = "Sign Out",
            message = "Clear your nhentai session cookies and API key from Meta?",
            confirmLabel = "Sign Out",
            destructive = true,
            onDismiss = { showLogoutConfirm = false },
            onConfirm = {
                scope.launch {
                    container.loginManager.logout()
                    viewModel.showToast("Signed out")
                }
            }
        )
    }

    if (showEnrollDeviceLockDialog && !isSessionLocked) {
        AlertDialog(
            onDismissRequest = { showEnrollDeviceLockDialog = false },
            containerColor = fluent.surfaceElevated,
            titleContentColor = fluent.textPrimary,
            textContentColor = fluent.textSecondary,
            shape = RoundedCornerShape(20.dp),
            title = { Text("Set Up Device Screen Lock") },
            text = {
                Text(
                    "App Lock uses Android's system screen lock or biometric authentication. Set a device PIN, pattern, password, or fingerprint in Android Security Settings first."
                )
            },
            dismissButton = {
                TextButton(onClick = { showEnrollDeviceLockDialog = false }) {
                    Text("Cancel")
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showEnrollDeviceLockDialog = false
                        try {
                            context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
                        } catch (_: Throwable) {
                            viewModel.showToast("Open Android Settings -> Security to set a screen lock")
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = fluent.accent,
                        contentColor = fluent.onAccent
                    )
                ) {
                    Text("Open Security Settings")
                }
            }
        )
    }
}

@Composable
private fun OtaUpdateSettingsRow(
    container: com.kana.meta.data.MetaContainer,
    currentDisplayVersion: String,
    receiveBetaUpdates: Boolean,
    onToast: (String) -> Unit
) {
    val fluent = LocalFluentColors.current
    val updateState by container.appUpdateManager.state.collectAsState()
    val channelLabel = if (receiveBetaUpdates) "Beta" else "Stable"
    val hasPendingUpdate = updateState.phase == OtaPhase.AVAILABLE ||
        updateState.phase == OtaPhase.PAUSED ||
        updateState.phase == OtaPhase.READY_TO_INSTALL
    val candidateDisplayLabel = updateState.candidate?.displayVersion.orEmpty().let { ver ->
        if (ver.isNotEmpty() && BuildConfig.IS_CELEBI) "$ver · Celebi" else ver
    }
    val updateSubtitle = when (updateState.phase) {
        OtaPhase.CHECKING -> "Checking for updates..."
        OtaPhase.AVAILABLE -> "Update ready: $candidateDisplayLabel — tap to install"
        OtaPhase.DOWNLOADING -> "Downloading ${(updateState.progressFraction * 100f).toInt()}%..."
        OtaPhase.PAUSED -> "Download paused (${(updateState.progressFraction * 100f).toInt()}%) — tap to resume"
        OtaPhase.READY_TO_INSTALL -> "Downloaded $candidateDisplayLabel — tap to install"
        OtaPhase.UP_TO_DATE -> "Up to date ($currentDisplayVersion) · Update channel: $channelLabel"
        OtaPhase.ERROR -> updateState.errorMessage ?: "Check failed — tap to retry"
        OtaPhase.IDLE -> "Current version: $currentDisplayVersion · Update channel: $channelLabel"
    }
    SettingsActionRow(
        iconRes = R.drawable.ic_refresh,
        title = "Check for Updates (OTA)",
        subtitle = updateSubtitle,
        onClick = {
            if (updateState.phase == OtaPhase.AVAILABLE ||
                updateState.phase == OtaPhase.DOWNLOADING ||
                updateState.phase == OtaPhase.PAUSED ||
                updateState.phase == OtaPhase.READY_TO_INSTALL
            ) {
                container.appUpdateManager.openUpdateSheetIfAvailable()
            } else {
                container.appUpdateManager.checkForUpdates(
                    userInitiated = true,
                    onStatusMessage = onToast
                )
            }
        },
        trailingBadge = if (hasPendingUpdate) {
            {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = fluent.accentContainer,
                    border = BorderStroke(1.dp, fluent.accent)
                ) {
                    Text(
                        text = "NEW",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = fluent.accent,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
            }
        } else {
            null
        }
    )
}

@Composable
private fun HumanStorageSummaryCard(
    storageBreakdown: StorageBreakdownSnapshot,
    downloadedGalleryCount: Int,
    clearableCacheBytes: Long,
    deviceFreeBytes: Long,
    deviceTotalBytes: Long,
    storageFoldersExpanded: Boolean,
    onClearCache: () -> Unit,
    onFreeUpSpace: () -> Unit,
    onToggleStorageFolders: () -> Unit,
    modifier: Modifier = Modifier,
    storageFoldersDropdownContent: (@Composable () -> Unit)? = null
) {
    LucianStorageMeterCard(
        breakdown = storageBreakdown,
        downloadedGalleryCount = downloadedGalleryCount,
        storageFoldersExpanded = storageFoldersExpanded,
        onClearCache = onClearCache,
        onFreeUpSpace = onFreeUpSpace,
        onToggleStorageFolders = onToggleStorageFolders,
        modifier = modifier,
        deviceFreeBytes = deviceFreeBytes,
        deviceTotalBytes = deviceTotalBytes,
        clearableCacheBytes = clearableCacheBytes,
        storageFoldersDropdownContent = storageFoldersDropdownContent
    )
}

@Composable
private fun StorageDropdownStaggeredRow(
    index: Int,
    visible: Boolean,
    reduceMotion: Boolean,
    content: @Composable () -> Unit
) {
    val density = LocalDensity.current
    var revealed by remember { mutableStateOf(reduceMotion) }
    LaunchedEffect(visible, index, reduceMotion) {
        if (!visible) {
            revealed = false
            return@LaunchedEffect
        }
        if (reduceMotion) {
            revealed = true
            return@LaunchedEffect
        }
        revealed = false
        delay(40L + (index.coerceAtMost(8) * 30L))
        revealed = true
    }
    val progress by animateFloatAsState(
        targetValue = if (revealed) 1f else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 220,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "storageDropdownRowProgress"
    )
    Box(
        modifier = Modifier.graphicsLayer {
            val clamped = progress.coerceIn(0f, 1f)
            alpha = clamped
            translationY = if (reduceMotion) 0f else (1f - clamped) * with(density) { (-4).dp.toPx() }
        }
    ) {
        content()
    }
}

private data class ReclaimCandidateRow(
    val item: LocalGalleryItem,
    val isCompleted: Boolean,
    val statusLabel: String?
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun FreeUpSpaceSheet(
    container: com.kana.meta.data.MetaContainer,
    localItems: List<LocalGalleryItem>,
    onDismiss: () -> Unit,
    onDeleteTargets: suspend (List<LocalGalleryItem>) -> Unit
) {
    val fluent = LocalFluentColors.current
    val scope = rememberCoroutineScope()
    val resumePagesById by container.resumePagesById.collectAsState()
    var statusNamesById by remember { mutableStateOf<Map<Int, String>>(emptyMap()) }
    var selectedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showConfirmDelete by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }

    LaunchedEffect(localItems) {
        val ids = localItems.mapNotNull { it.id.takeIf { gid -> gid > 0 } }
        statusNamesById = if (ids.isEmpty()) {
            emptyMap()
        } else {
            try {
                container.database.getStatusesForGalleries(ids).mapValues { it.value.name }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (_: Exception) {
                emptyMap()
            }
        }
    }

    val candidates = remember(localItems, statusNamesById, resumePagesById) {
        localItems.map { item ->
            val stName = if (item.id > 0) statusNamesById[item.id] else null
            val resumePage = if (item.id > 0) {
                resumePagesById[item.id] ?: 0
            } else {
                container.archiveResumeStore.getResumePage(item.folderPath)
            }
            val totalPages = item.sortPageCount.coerceAtLeast(item.pageFiles.size)
            val completedByStatus = stName?.equals("Completed", ignoreCase = true) == true
            val completedByProgress = totalPages > 0 && resumePage >= totalPages
            val isCompleted = completedByStatus || completedByProgress
            ReclaimCandidateRow(
                item = item,
                isCompleted = isCompleted,
                statusLabel = when {
                    isCompleted -> "Completed"
                    !stName.isNullOrBlank() -> stName
                    resumePage > 1 -> "P.$resumePage/$totalPages"
                    else -> null
                }
            )
        }.sortedWith(
            compareByDescending<ReclaimCandidateRow> { it.isCompleted }
                .thenByDescending { it.item.totalSizeBytes }
                .thenBy { it.item.title.lowercase() }
        )
    }

    LaunchedEffect(candidates.size) {
        if (selectedPaths.isEmpty() && candidates.isNotEmpty()) {
            val completedDefaults = candidates.filter { it.isCompleted }.mapTo(LinkedHashSet()) { it.item.folderPath }
            if (completedDefaults.isNotEmpty()) {
                selectedPaths = completedDefaults
            }
        }
    }

    val completedPaths = remember(candidates) {
        candidates.filter { it.isCompleted }.mapTo(LinkedHashSet()) { it.item.folderPath }
    }
    val selectedItems = remember(candidates, selectedPaths) {
        candidates.mapNotNull { row -> row.item.takeIf { it.folderPath in selectedPaths } }
    }
    val selectedBytes = remember(selectedItems) {
        selectedItems.sumOf { it.totalSizeBytes.coerceAtLeast(0L) }
    }

    FluentModalBottomSheet(
        onDismissRequest = { if (!deleting) onDismiss() },
        dismissEnabled = !deleting,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = fluent.surfaceElevated,
        contentColor = fluent.textPrimary,
        dragHandle = { FluentSheetDragHandle() },
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Free Up Space",
                style = MaterialTheme.typography.titleLarge,
                color = fluent.textPrimary
            )
            Text(
                text = "Sorted by Completed & Largest first. Deletes local download files only — Favorites, Reading Status, History, bookmarks, and personal notes are preserved.",
                style = MaterialTheme.typography.bodySmall,
                color = fluent.textSecondary
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (completedPaths.isNotEmpty()) {
                    FluentChip(
                        label = "Select Completed (${completedPaths.size})",
                        selected = selectedPaths.size == completedPaths.size && selectedPaths.containsAll(completedPaths),
                        onClick = { selectedPaths = completedPaths }
                    )
                }
                FluentChip(
                    label = "Select All (${candidates.size})",
                    selected = candidates.isNotEmpty() && selectedPaths.size == candidates.size,
                    onClick = { selectedPaths = candidates.mapTo(LinkedHashSet()) { it.item.folderPath } }
                )
                if (selectedPaths.isNotEmpty()) {
                    FluentChip(
                        label = "Clear",
                        selected = false,
                        onClick = { selectedPaths = emptySet() }
                    )
                }
            }

            if (candidates.isEmpty()) {
                Text(
                    text = "No local downloaded galleries found.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = fluent.textSecondary,
                    modifier = Modifier.padding(vertical = 16.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(candidates, key = { it.item.folderPath }) { row ->
                        val checked = row.item.folderPath in selectedPaths
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(11.dp))
                                .clickable(enabled = !deleting) {
                                    selectedPaths = if (checked) {
                                        selectedPaths - row.item.folderPath
                                    } else {
                                        selectedPaths + row.item.folderPath
                                    }
                                },
                            shape = RoundedCornerShape(11.dp),
                            color = if (checked) fluent.accentContainer.copy(alpha = 0.55f) else fluent.surface,
                            border = BorderStroke(1.dp, if (checked) fluent.accent else fluent.border)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = null
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = row.item.title,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Medium,
                                        color = fluent.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val metaParts = buildList {
                                        if (row.item.id > 0) add("#${row.item.id}")
                                        add("${row.item.sortPageCount.coerceAtLeast(row.item.pageFiles.size)}P")
                                        row.statusLabel?.let { add(it) }
                                    }
                                    Text(
                                        text = metaParts.joinToString(" · "),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (row.isCompleted) fluent.success else fluent.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = FormattingUtils.formatByteSize(row.item.totalSizeBytes),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = fluent.textPrimary,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    enabled = !deleting,
                    modifier = Modifier.weight(0.85f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Close", maxLines = 1)
                }
                Button(
                    onClick = { showConfirmDelete = true },
                    enabled = selectedItems.isNotEmpty() && !deleting,
                    modifier = Modifier.weight(1.35f),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = fluent.danger,
                        contentColor = fluent.onAccent
                    )
                ) {
                    val label = if (selectedItems.isEmpty()) {
                        "Select Galleries"
                    } else {
                        "Free ${FormattingUtils.formatByteSize(selectedBytes)} (${selectedItems.size})"
                    }
                    Text(
                        text = label,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }

    if (showConfirmDelete && selectedItems.isNotEmpty()) {
        ConfirmActionSheet(
            title = "Free ${FormattingUtils.formatByteSize(selectedBytes)}?",
            message = "Delete local offline files for ${selectedItems.size} ${if (selectedItems.size == 1) "gallery" else "galleries"}? Your Favorites, Reading Status, History, bookmarks, and personal notes stay intact.",
            confirmLabel = "Free ${FormattingUtils.formatByteSize(selectedBytes)}",
            destructive = true,
            onDismiss = { showConfirmDelete = false },
            onConfirm = {
                showConfirmDelete = false
                deleting = true
                scope.launch {
                    try {
                        onDeleteTargets(selectedItems)
                    } finally {
                        deleting = false
                    }
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DeveloperDiagnosticsSheet(
    container: com.kana.meta.data.MetaContainer,
    settings: com.kana.meta.data.prefs.MetaSettingsSnapshot,
    libDiagnostics: com.kana.meta.data.storage.LocalLibraryDiagnostics,
    indexedLocalItems: List<com.kana.meta.core.model.LocalGalleryItem>,
    offlineCount: Int,
    allFilesGranted: Boolean,
    storageBreakdown: StorageBreakdownSnapshot,
    cacheSizeBytes: Long,
    accountSignedIn: Boolean,
    accountHasApiKey: Boolean,
    currentDisplayVersion: String,
    nativeDiagnosticSummary: String,
    onDismiss: () -> Unit,
    onSweepTemp: () -> Unit,
    onClearApiCacheOnly: () -> Unit,
    onToast: (String) -> Unit
) {
    val fluent = LocalFluentColors.current
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var rootBytesByPath by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var lastCrashLog by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        lastCrashLog = withContext(Dispatchers.IO) {
            com.kana.meta.core.util.CrashCaptureHandler.readLastCrashLog(context)
        }
    }

    LaunchedEffect(libDiagnostics.lastScanEpochMillis, libDiagnostics.roots, indexedLocalItems) {
        val populatedPaths = libDiagnostics.roots
            .filter { it.status == DownloadRootStatus.OK_WITH_ENTRIES }
            .map { it.path.trimEnd('/', '\\') }
        if (populatedPaths.isEmpty()) {
            rootBytesByPath = emptyMap()
        } else {
            rootBytesByPath = withContext(Dispatchers.IO) {
                val summedByParent = HashMap<String, Long>(populatedPaths.size * 2)
                for (item in indexedLocalItems) {
                    if (item.totalSizeBytes > 0L) {
                        val parent = File(item.folderPath).parent?.trimEnd('/', '\\') ?: continue
                        summedByParent[parent] = (summedByParent[parent] ?: 0L) + item.totalSizeBytes
                    }
                }
                val computed = HashMap<String, Long>(populatedPaths.size * 2)
                for (path in populatedPaths) {
                    val fastSum = summedByParent[path] ?: 0L
                    computed[path] = if (fastSum > 0L) {
                        fastSum
                    } else {
                        container.storageTree.recursiveSize(File(path))
                    }
                }
                computed
            }
        }
    }

    val fallbackProbeDirs = remember(settings.savePath, allFilesGranted) {
        container.storageTree.resolveDownloadDirs().map { it.absolutePath }
    }
    val rawConfiguredPath = remember(settings.savePath) {
        container.settingsStore.rawConfiguredSavePath()
    }

    FluentModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = fluent.surfaceElevated,
        contentColor = fluent.textPrimary,
        dragHandle = { FluentSheetDragHandle() },
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Diagnostics & Debug Info",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.textPrimary
                )
                Button(
                    onClick = {
                        val report = buildString {
                            appendLine("Meta $currentDisplayVersion [${BuildConfig.APPLICATION_ID}]")
                            appendLine("Commit: ${BuildConfig.GIT_COMMIT_SHA} (${BuildConfig.GIT_COMMIT_FULL_SHA})")
                            appendLine("UpdateChannel: ${if (settings.receiveBetaUpdates) "beta" else "stable"}")
                            appendLine("Android SDK: ${Build.VERSION.SDK_INT} (${Build.MANUFACTURER} ${Build.MODEL})")
                            appendLine("Theme: ${settings.themeMode.name}, ReadingMode: ${settings.readingMode.name}, RTL: ${settings.useRtl}")
                            appendLine("DefaultSort: ${settings.defaultSortType.prefValue}, FeedLang: ${settings.feedLanguage.name}")
                            appendLine("StorageRoot: ${settings.savePath}")
                            appendLine("WriteDownloadDir: ${container.storageTree.downloadFolder.absolutePath}")
                            appendLine("OfflineGalleriesIndexed: $offlineCount")
                            appendLine("ScannedDownloadDirs: ${container.storageTree.resolveDownloadDirs().joinToString(" | ") { it.absolutePath }}")
                            appendLine("CacheSize: ${FormattingUtils.formatByteSize(cacheSizeBytes)}")
                            appendLine("Auth: signedIn=$accountSignedIn, apiKeyValid=$accountHasApiKey")
                            appendLine("CustomProxy: ${settings.customProxyConfig.redactedSummary()}")
                            appendLine("NativeEngine: $nativeDiagnosticSummary")
                            appendLine("RootPower: ${container.rootManager.formatRedactedDiagnosticSummary()}")
                            if (!lastCrashLog.isNullOrBlank()) {
                                appendLine()
                                appendLine(lastCrashLog)
                            }
                        }
                        try {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("Meta Diagnostics", report))
                            onToast("Diagnostic info copied to clipboard")
                        } catch (_: Throwable) {
                            onToast("Could not access system clipboard")
                        }
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = fluent.accent,
                        contentColor = fluent.onAccent
                    )
                ) {
                    Text("Copy Report")
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                color = fluent.sunken,
                border = BorderStroke(1.dp, fluent.border)
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    val accessLabel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        if (allFilesGranted) "Granted" else "Not granted"
                    } else {
                        "Legacy SDK"
                    }
                    Text(
                        text = "App ID: ${BuildConfig.APPLICATION_ID} · SDK ${Build.VERSION.SDK_INT} · All Files Access: $accessLabel",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = fluent.textPrimary
                    )
                    Text(
                        text = "Native Engine: $nativeDiagnosticSummary",
                        style = MaterialTheme.typography.bodySmall,
                        color = fluent.textPrimary
                    )
                    Text(
                        text = "Root Power: ${container.rootManager.formatRedactedDiagnosticSummary()}",
                        style = MaterialTheme.typography.bodySmall,
                        color = fluent.textPrimary
                    )
                    Text(
                        text = "Custom Proxy: ${settings.customProxyConfig.redactedSummary()}",
                        style = MaterialTheme.typography.bodySmall,
                        color = fluent.textPrimary
                    )
                    Text(
                        text = "Indexed: $offlineCount offline · Snapshot: ${libDiagnostics.snapshotEntryCount} records (${FormattingUtils.formatByteSize(libDiagnostics.snapshotFileBytes)})${if (libDiagnostics.snapshotWipePrevented) " · Wipe Guard Active" else ""}",
                        style = MaterialTheme.typography.bodySmall,
                        color = fluent.textPrimary
                    )
                    if (!libDiagnostics.warningMessage.isNullOrBlank()) {
                        Text(
                            text = libDiagnostics.warningMessage.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = fluent.warning
                        )
                    }
                    Text(
                        text = "Active write folder: ${container.storageTree.downloadFolder.absolutePath}",
                        style = MaterialTheme.typography.bodySmall,
                        color = fluent.textSecondary
                    )
                    if (!rawConfiguredPath.isNullOrBlank() && rawConfiguredPath != settings.savePath) {
                        Text(
                            text = "Configured save_path (fallback active): $rawConfiguredPath",
                            style = MaterialTheme.typography.bodySmall,
                            color = fluent.warning
                        )
                    }
                    if (libDiagnostics.roots.isNotEmpty()) {
                        Text(
                            text = "Candidate download roots:",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = fluent.textSecondary
                        )
                        libDiagnostics.roots.forEach { root ->
                            val sizeSuffix = rootBytesByPath[root.path]
                                ?.takeIf { it > 0L }
                                ?.let { " · ${FormattingUtils.formatByteSize(it)}" }
                                .orEmpty()
                            val primaryTag = if (root.isPrimaryWriteTarget) " [write]" else ""
                            val statusColor = when (root.status) {
                                DownloadRootStatus.ACCESS_DENIED -> fluent.danger
                                DownloadRootStatus.OK_WITH_ENTRIES -> fluent.accent
                                else -> fluent.textTertiary
                            }
                            Text(
                                text = "${root.path}$primaryTag\n  -> ${root.statusSummary()}$sizeSuffix",
                                style = MaterialTheme.typography.bodySmall,
                                color = statusColor
                            )
                        }
                    } else {
                        Text(
                            text = "Candidate download roots:\n${fallbackProbeDirs.joinToString("\n")}",
                            style = MaterialTheme.typography.bodySmall,
                            color = fluent.textTertiary
                        )
                    }
                    Text(
                        text = "Android App Info only bills /data/data/${BuildConfig.APPLICATION_ID} and app-UID files inside /Android/data/${BuildConfig.APPLICATION_ID}; shared /storage/emulated/0/NClientV3/Download folders are excluded by OS design.",
                        style = MaterialTheme.typography.labelSmall,
                        color = fluent.textTertiary
                    )
                }
            }

            StorageBreakdownCard(
                breakdown = storageBreakdown,
                onSweepTempAndOrphans = onSweepTemp,
                onClearApiCacheOnly = onClearApiCacheOnly
            )

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                color = fluent.sunken,
                border = BorderStroke(1.dp, if (!lastCrashLog.isNullOrBlank()) fluent.danger else fluent.border)
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Last Crash Log",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (!lastCrashLog.isNullOrBlank()) fluent.danger else fluent.textPrimary
                        )
                        Text(
                            text = if (!lastCrashLog.isNullOrBlank()) "Captured" else "None",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (!lastCrashLog.isNullOrBlank()) fluent.danger else fluent.textTertiary
                        )
                    }
                    val capturedLog = lastCrashLog
                    if (capturedLog.isNullOrBlank()) {
                        Text(
                            text = "No uncaught crash recorded in meta_last_crash.txt.",
                            style = MaterialTheme.typography.bodySmall,
                            color = fluent.textSecondary
                        )
                    } else {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 180.dp),
                            shape = RoundedCornerShape(8.dp),
                            color = fluent.surface,
                            border = BorderStroke(1.dp, fluent.border)
                        ) {
                            Text(
                                text = capturedLog,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                color = fluent.textPrimary,
                                modifier = Modifier
                                    .verticalScroll(rememberScrollState())
                                    .padding(8.dp)
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    try {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("Meta Crash Log", capturedLog))
                                        onToast("Crash log copied to clipboard")
                                    } catch (_: Throwable) {
                                        onToast("Could not access system clipboard")
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = fluent.accent,
                                    contentColor = fluent.onAccent
                                )
                            ) {
                                Text("Copy Crash Log", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = {
                                    lastCrashLog = null
                                    scope.launch(Dispatchers.IO) {
                                        com.kana.meta.core.util.CrashCaptureHandler.clearLastCrashLog(context)
                                    }
                                    onToast("Cleared saved crash log")
                                },
                                modifier = Modifier.weight(0.7f),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text("Clear", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun StorageBreakdownCard(
    breakdown: StorageBreakdownSnapshot,
    onSweepTempAndOrphans: () -> Unit,
    onClearApiCacheOnly: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val total = breakdown.grandTotalBytes.coerceAtLeast(1L).toFloat()
    val offlineFrac = (breakdown.offlineLibraryBytes / total).coerceIn(0f, 1f)
    val imageFrac = (breakdown.coilImageCacheBytes / total).coerceIn(0f, 1f)
    val apiFrac = (breakdown.apiMetadataCacheBytes / total).coerceIn(0f, 1f)
    val archiveFrac = (breakdown.archiveCacheBytes / total).coerceIn(0f, 1f)
    val dbFrac = (breakdown.databaseAndStateBytes / total).coerceIn(0f, 1f)
    val tempFrac = (breakdown.tempAndOrphanBytes / total).coerceIn(0f, 1f)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = fluent.sunken,
        border = BorderStroke(1.dp, fluent.border)
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Managed Footprint",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.textPrimary
                )
                Text(
                    text = FormattingUtils.formatByteSize(breakdown.grandTotalBytes),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = fluent.accent
                )
            }

            if (breakdown.grandTotalBytes > 0L) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(fluent.border)
                ) {
                    if (offlineFrac > 0.005f) {
                        Box(
                            modifier = Modifier
                                .weight(offlineFrac)
                                .height(8.dp)
                                .background(fluent.accent)
                        )
                    }
                    if (imageFrac > 0.005f) {
                        Box(
                            modifier = Modifier
                                .weight(imageFrac)
                                .height(8.dp)
                                .background(fluent.success)
                        )
                    }
                    if (apiFrac + archiveFrac > 0.005f) {
                        Box(
                            modifier = Modifier
                                .weight((apiFrac + archiveFrac).coerceAtLeast(0.005f))
                                .height(8.dp)
                                .background(fluent.warning)
                        )
                    }
                    if (dbFrac + tempFrac > 0.005f) {
                        Box(
                            modifier = Modifier
                                .weight((dbFrac + tempFrac).coerceAtLeast(0.005f))
                                .height(8.dp)
                                .background(fluent.textTertiary)
                        )
                    }
                }
            }

            StorageBreakdownRow("Offline Library", breakdown.offlineLibraryBytes, fluent.accent)
            StorageBreakdownRow("Reader & Cover Image Cache", breakdown.coilImageCacheBytes, fluent.success)
            StorageBreakdownRow("Compressed API Metadata (LZ4)", breakdown.apiMetadataCacheBytes, fluent.warning)
            StorageBreakdownRow("Archive Covers & Pages", breakdown.archiveCacheBytes, fluent.warning)
            StorageBreakdownRow("Database & Library Snapshot (LZ4)", breakdown.databaseAndStateBytes, fluent.textSecondary)
            StorageBreakdownRow("Temp Shares, Orphan Parts & OTA", breakdown.tempAndOrphanBytes, fluent.textTertiary)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onSweepTempAndOrphans,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(
                        text = "Sweep Temp",
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1
                    )
                }
                OutlinedButton(
                    onClick = onClearApiCacheOnly,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(
                        text = "Clear API Cache",
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun StorageBreakdownRow(
    label: String,
    bytes: Long,
    dotColor: androidx.compose.ui.graphics.Color
) {
    val fluent = LocalFluentColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.weight(1f)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(RoundedCornerShape(3.5.dp))
                    .background(dotColor)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = fluent.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = FormattingUtils.formatByteSize(bytes),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = fluent.textPrimary
        )
    }
}

@Composable
internal fun SettingsSectionCard(
    title: String,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    content: @Composable () -> Unit
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val borderColor by animateColorAsState(
        targetValue = if (highlighted) fluent.accent else fluent.border,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 240,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "settingsCardHighlightBorder"
    )
    val bgColor by animateColorAsState(
        targetValue = if (highlighted) {
            fluent.accentContainer.copy(alpha = if (fluent.isDark) 0.24f else 0.36f)
        } else {
            fluent.surface
        },
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 240,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "settingsCardHighlightBg"
    )
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = fluent.accent,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        FluentCard(
            backgroundColor = bgColor,
            borderColor = borderColor,
            borderWidth = if (highlighted) 1.5.dp else 1.dp,
            contentPadding = PaddingValues(14.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                content()
            }
        }
    }
}

@Composable
private fun SettingsLibraryShortcutsCard(
    onOpenManageTags: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenStatusViewer: () -> Unit,
    onOpenStatusManager: () -> Unit,
    onOpenReadingInsights: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val fontScale = LocalDensity.current.fontScale
    FluentCard(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        contentPadding = PaddingValues(12.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Library & Shortcuts",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = fluent.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 2.dp)
            )
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val singleColumn = fontScale >= 1.35f && maxWidth < 340.dp
                if (singleColumn) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SettingsShortcutTile(
                            title = "Manage Tags",
                            subtitle = "Filters & blacklist",
                            iconRes = R.drawable.ic_hashtag,
                            onClick = onOpenManageTags,
                            modifier = Modifier.fillMaxWidth()
                        )
                        SettingsShortcutTile(
                            title = "Reading History",
                            subtitle = "Recent & random",
                            iconRes = R.drawable.ic_access_time,
                            onClick = onOpenHistory,
                            modifier = Modifier.fillMaxWidth()
                        )
                        SettingsShortcutTile(
                            title = "Statuses",
                            subtitle = "Shelves",
                            iconRes = R.drawable.ic_meta_status_shelf,
                            onClick = onOpenStatusViewer,
                            trailingActionIconRes = R.drawable.ic_mode_edit,
                            trailingActionDescription = "Manage Statuses",
                            onTrailingActionClick = onOpenStatusManager,
                            modifier = Modifier.fillMaxWidth()
                        )
                        SettingsShortcutTile(
                            title = "Reading Insights",
                            subtitle = "Stats & streaks",
                            iconRes = R.drawable.ic_view_3,
                            onClick = onOpenReadingInsights,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SettingsShortcutTile(
                                title = "Manage Tags",
                                subtitle = "Filters & blacklist",
                                iconRes = R.drawable.ic_hashtag,
                                onClick = onOpenManageTags,
                                modifier = Modifier.weight(1f)
                            )
                            SettingsShortcutTile(
                                title = "Reading History",
                                subtitle = "Recent & random",
                                iconRes = R.drawable.ic_access_time,
                                onClick = onOpenHistory,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SettingsShortcutTile(
                                title = "Statuses",
                                subtitle = "Shelves",
                                iconRes = R.drawable.ic_meta_status_shelf,
                                onClick = onOpenStatusViewer,
                                trailingActionIconRes = R.drawable.ic_mode_edit,
                                trailingActionDescription = "Manage Statuses",
                                onTrailingActionClick = onOpenStatusManager,
                                modifier = Modifier.weight(1f)
                            )
                            SettingsShortcutTile(
                                title = "Reading Insights",
                                subtitle = "Stats & streaks",
                                iconRes = R.drawable.ic_view_3,
                                onClick = onOpenReadingInsights,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsShortcutTile(
    title: String,
    subtitle: String,
    iconRes: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailingActionIconRes: Int? = null,
    trailingActionDescription: String? = null,
    onTrailingActionClick: (() -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val tileShape = RoundedCornerShape(12.dp)
    Surface(
        modifier = modifier
            .tactilePressScale(interactionSource, 0.97f)
            .clip(tileShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick
            ),
        shape = tileShape,
        color = fluent.surfaceElevated,
        border = BorderStroke(1.dp, fluent.border)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(32.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(fluent.accentContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(iconRes),
                        contentDescription = null,
                        tint = fluent.accent,
                        modifier = Modifier.size(16.dp)
                    )
                }
                if (trailingActionIconRes != null && onTrailingActionClick != null) {
                    Surface(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .clickable(
                                role = Role.Button,
                                onClick = onTrailingActionClick
                            ),
                        shape = CircleShape,
                        color = fluent.surface,
                        border = BorderStroke(1.dp, fluent.border)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                painter = painterResource(trailingActionIconRes),
                                contentDescription = trailingActionDescription,
                                tint = fluent.textSecondary,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                }
            }
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = fluent.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun SettingsCategoryIconTile(
    iconRes: Int,
    tileColor: Color,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(28.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(tileColor),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(16.dp)
        )
    }
}

@Composable
private fun SettingsRootCategoryRow(
    category: LucianSettingsCategory,
    summaryValue: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val stackSummary = LocalDensity.current.fontScale >= 1.15f
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SettingsCategoryIconTile(
            iconRes = category.iconRes(),
            tileColor = category.tileColor()
        )
        if (stackSummary) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = category.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (summaryValue.isNotBlank()) {
                    Text(
                        text = summaryValue,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                        color = fluent.textTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        } else {
            Text(
                text = category.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = fluent.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (summaryValue.isNotBlank()) {
                Text(
                    text = summaryValue,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                    color = fluent.textTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 128.dp)
                )
            }
        }
        Icon(
            painter = painterResource(R.drawable.ic_keyboard_arrow_right),
            contentDescription = null,
            tint = fluent.textTertiary,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun SettingsSearchResultRow(
    entry: SettingsSearchIndex.Entry,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val stacked = LocalDensity.current.fontScale >= 1.15f
    val mappedCategory = entry.category.toLucianCategory()
    val tileColor = mappedCategory?.tileColor() ?: fluent.accent
    val iconRes = when {
        entry.category == SettingsSearchIndex.SettingsCategory.LIBRARY_SHORTCUTS -> when (entry.key) {
            "meta_hub_tags" -> R.drawable.ic_hashtag
            "meta_hub_history" -> R.drawable.ic_access_time
            "meta_hub_status_viewer" -> R.drawable.ic_meta_status_shelf
            "status_screen" -> R.drawable.ic_mode_edit
            "meta_reading_insights" -> R.drawable.ic_view_3
            else -> R.drawable.ic_view_3
        }
        mappedCategory != null -> mappedCategory.iconRes()
        else -> R.drawable.ic_person
    }
    val badgeLabel = when {
        entry.category == SettingsSearchIndex.SettingsCategory.LIBRARY_SHORTCUTS -> "Shortcuts"
        mappedCategory != null -> mappedCategory.title
        else -> "Account"
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SettingsCategoryIconTile(
            iconRes = iconRes,
            tileColor = tileColor
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            if (stacked) {
                Text(
                    text = entry.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = tileColor.copy(alpha = if (fluent.isDark) 0.22f else 0.13f)
                ) {
                    Text(
                        text = badgeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (fluent.isDark) fluent.textPrimary else tileColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = entry.title,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = fluent.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = tileColor.copy(alpha = if (fluent.isDark) 0.22f else 0.13f)
                    ) {
                        Text(
                            text = badgeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (fluent.isDark) fluent.textPrimary else tileColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
            Text(
                text = entry.summary,
                style = MaterialTheme.typography.bodySmall,
                color = fluent.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            painter = painterResource(R.drawable.ic_keyboard_arrow_right),
            contentDescription = null,
            tint = fluent.textTertiary,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun LauncherIconPresetChip(
    preset: LauncherIconPreset,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val bgColor by animateColorAsState(
        targetValue = if (selected) fluent.accentContainer else fluent.surfaceElevated,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 220,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "launcherPresetBg_${preset.name}"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) fluent.accent else fluent.border,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 220,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "launcherPresetBorder_${preset.name}"
    )
    val labelColor by animateColorAsState(
        targetValue = if (selected) fluent.accent else fluent.textPrimary,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 200,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "launcherPresetText_${preset.name}"
    )
    val borderWidthProgress by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 260,
            easing = LucianMotionTokens.Spring,
            reduceMotion = reduceMotion
        ),
        label = "launcherPresetBorderWidth_${preset.name}"
    )
    val clampedProgress = LucianMotionTokens.clampUnit(borderWidthProgress)

    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = bgColor,
        border = BorderStroke((1.dp + 0.8.dp * clampedProgress), borderColor)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(preset.bgColorArgb)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(
                        if (preset == LauncherIconPreset.CALCULATOR) {
                            R.drawable.ic_launcher_calculator_foreground
                        } else {
                            R.drawable.ic_launcher_monochrome
                        }
                    ),
                    contentDescription = null,
                    tint = Color(preset.fgColorArgb),
                    modifier = Modifier.size(16.dp)
                )
            }
            Text(
                text = preset.displayLabel,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = labelColor
            )
        }
    }
}

@Composable
private fun StorageRootChoiceCard(
    path: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val bgColor by animateColorAsState(
        targetValue = if (selected) fluent.accentContainer else fluent.surfaceElevated,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 220,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "storageRootBg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) fluent.accent else fluent.border,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 220,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "storageRootBorder"
    )
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.RadioButton, onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = bgColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(if (selected) fluent.accent else Color.Transparent)
                    .border(
                        width = if (selected) 0.dp else 1.5.dp,
                        color = if (selected) Color.Transparent else fluent.textTertiary.copy(alpha = 0.7f),
                        shape = CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (selected) {
                    Icon(
                        painter = painterResource(R.drawable.ic_check),
                        contentDescription = null,
                        tint = fluent.onAccent,
                        modifier = Modifier.size(12.dp)
                    )
                }
            }
            Text(
                text = path,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                color = fluent.textPrimary,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun SettingsSubheading(text: String) {
    val fluent = LocalFluentColors.current
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = fluent.textPrimary
    )
}

@Composable
internal fun SettingsDivider() {
    HorizontalDivider(color = LocalFluentColors.current.border, thickness = 0.75.dp)
}

@Composable
internal fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true
) {
    val fluent = LocalFluentColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { alpha = if (enabled) 1f else 0.62f }
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = fluent.textPrimary
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = fluent.textSecondary
            )
        }
        FluentSwitch(
            checked = checked,
            onCheckedChange = { next -> if (enabled) onCheckedChange(next) }
        )
    }
}

@Composable
private fun SettingsActionRow(
    iconRes: Int,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    trailingBadge: (@Composable () -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = fluent.accent,
            modifier = Modifier.size(22.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = fluent.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = fluent.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        trailingBadge?.invoke()
        Icon(
            painter = painterResource(R.drawable.ic_keyboard_arrow_right),
            contentDescription = null,
            tint = fluent.textTertiary,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
private fun ColumnSliderRow(
    label: String,
    currentValue: Int,
    prefKey: String,
    store: SettingsStore
) {
    val fluent = LocalFluentColors.current
    val isLandscapeKey = prefKey.contains("_land_")
    val maxColumns = if (isLandscapeKey) 8 else 6
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = fluent.textSecondary
        )
        FluentSlider(
            value = currentValue.coerceIn(1, maxColumns).toFloat(),
            onValueChange = { store.setGridColumn(prefKey, it.roundToInt()) },
            valueRange = 1f..maxColumns.toFloat(),
            steps = maxColumns - 2,
            valueLabel = "$currentValue"
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReaderDisplayStudioSection(
    committedDisplay: DisplayAdjustmentParams,
    isAmoledTheme: Boolean,
    onApplyDisplayParams: (DisplayAdjustmentParams) -> Unit
) {
    val fluent = LocalFluentColors.current
    var displayDraft by rememberSaveable(
        committedDisplay,
        stateSaver = Saver<DisplayAdjustmentParams, List<Int>>(
            save = { ArrayList(it.toSaveableIntList()) },
            restore = { DisplayAdjustmentParams.fromSaveableIntList(it) }
        )
    ) { mutableStateOf(committedDisplay) }
    val hasPendingDisplayChanges = displayDraft != committedDisplay

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        SettingsSubheading("Display Studio (Before · After Preview)")
        BeforeAfterMangaPreviewCard(
            draftParams = displayDraft,
            isAmoledTheme = isAmoledTheme,
            livePageUrlOrPath = null,
            compactOverlayMode = false
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ReaderColorPreset.entries.forEach { preset ->
                FluentChip(
                    label = preset.displayLabel,
                    selected = displayDraft.colorPreset == preset,
                    onClick = { displayDraft = displayDraft.copy(colorPreset = preset) }
                )
            }
        }
        Text(
            text = displayDraft.colorPreset.subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = fluent.textSecondary
        )
        FluentExpandableSection(visible = displayDraft.colorPreset == ReaderColorPreset.CUSTOM) {
            val curA = (displayDraft.customFilterArgb ushr 24) and 0xFF
            val curR = (displayDraft.customFilterArgb ushr 16) and 0xFF
            val curG = (displayDraft.customFilterArgb ushr 8) and 0xFF
            val curB = displayDraft.customFilterArgb and 0xFF
            fun updateCustomArgb(a: Int = curA, r: Int = curR, g: Int = curG, b: Int = curB) {
                displayDraft = displayDraft.copy(
                    customFilterArgb = ((a and 0xFF) shl 24) or
                        ((r and 0xFF) shl 16) or
                        ((g and 0xFF) shl 8) or
                        (b and 0xFF)
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Custom RGB Tint",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = fluent.textPrimary
                    )
                    TextButton(
                        onClick = {
                            displayDraft = displayDraft.copy(
                                customFilterArgb = ReaderVisualPolicy.DEFAULT_CUSTOM_FILTER_ARGB
                            )
                        },
                        enabled = displayDraft.customFilterArgb != ReaderVisualPolicy.DEFAULT_CUSTOM_FILTER_ARGB,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                    ) {
                        Text("Reset")
                    }
                }
                Text(
                    text = "Tint Strength",
                    style = MaterialTheme.typography.labelSmall,
                    color = fluent.textSecondary
                )
                FluentSlider(
                    value = curA.coerceIn(0, 220).toFloat(),
                    onValueChange = { next ->
                        updateCustomArgb(a = next.roundToInt().coerceIn(0, 220))
                    },
                    valueRange = 0f..220f,
                    valueLabel = "$curA"
                )
                Text(
                    text = "RGB Tint Channels",
                    style = MaterialTheme.typography.labelSmall,
                    color = fluent.textSecondary
                )
                FluentSlider(
                    value = curR.toFloat(),
                    onValueChange = { next ->
                        updateCustomArgb(r = next.roundToInt().coerceIn(0, 255))
                    },
                    valueRange = 0f..255f,
                    valueLabel = "R $curR"
                )
                FluentSlider(
                    value = curG.toFloat(),
                    onValueChange = { next ->
                        updateCustomArgb(g = next.roundToInt().coerceIn(0, 255))
                    },
                    valueRange = 0f..255f,
                    valueLabel = "G $curG"
                )
                FluentSlider(
                    value = curB.toFloat(),
                    onValueChange = { next ->
                        updateCustomArgb(b = next.roundToInt().coerceIn(0, 255))
                    },
                    valueRange = 0f..255f,
                    valueLabel = "B $curB"
                )
            }
        }
        LucianDisplayStudioRulerGroup(
            draft = displayDraft,
            onDraftChange = { displayDraft = it },
            compact = false
        )
        Text(
            text = "Canvas Background",
            style = MaterialTheme.typography.bodySmall,
            color = fluent.textSecondary
        )
        val backgroundSegments = remember {
            ReaderBackgroundMode.entries.map { mode ->
                FluentTabSegment(key = mode.name, label = mode.displayLabel)
            }
        }
        FluentSegmentedTabPill(
            segments = backgroundSegments,
            selectedIndex = ReaderBackgroundMode.entries.indexOf(displayDraft.backgroundMode).coerceAtLeast(0),
            onSelectIndex = { idx ->
                displayDraft = displayDraft.copy(backgroundMode = ReaderBackgroundMode.entries[idx])
            },
            scrollable = true,
            compact = true
        )
        Text(
            text = if (hasPendingDisplayChanges) {
                "Previewing unsaved changes — tap Apply to save or Discard to revert."
            } else {
                "Drag sliders or switch presets to preview live, then tap Apply to save."
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (hasPendingDisplayChanges) fluent.accent else fluent.textSecondary
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = { displayDraft = DisplayAdjustmentParams() },
                enabled = !displayDraft.isDefaultVisuals,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Text(
                    text = "Reset",
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
            OutlinedButton(
                onClick = { displayDraft = committedDisplay },
                enabled = hasPendingDisplayChanges,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Text(
                    text = "Discard",
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Button(
                onClick = { onApplyDisplayParams(displayDraft) },
                enabled = hasPendingDisplayChanges,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = fluent.accent,
                    contentColor = fluent.onAccent
                )
            ) {
                Text(
                    text = "Apply",
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CustomHomeIconShortcutSheet(
    sourceBitmap: Bitmap?,
    onDismiss: () -> Unit,
    onPickImage: () -> Unit,
    onPinShortcut: (Bitmap, CustomShortcutCropShape, String) -> Unit
) {
    val fluent = LocalFluentColors.current
    var cropShape by remember { mutableStateOf(CustomShortcutCropShape.SQUIRCLE) }
    var shortcutLabel by remember { mutableStateOf("Meta") }
    val previewBitmap = remember(sourceBitmap, cropShape) {
        sourceBitmap?.let { LauncherIconController.renderShapedShortcutBitmap(it, cropShape) }
    }

    FluentModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = fluent.surfaceElevated,
        contentColor = fluent.textPrimary,
        dragHandle = { FluentSheetDragHandle() },
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
    ) {
        com.kana.meta.ui.components.GlobalImeDismissHost(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Custom Image Home-Screen Icon",
                    style = MaterialTheme.typography.titleLarge,
                    color = fluent.textPrimary
                )
                Text(
                    text = "Pick any image from your device, preview its squircle or circular framing, and pin a custom Meta shortcut directly onto your home screen.",
                    style = MaterialTheme.typography.bodySmall,
                    color = fluent.textSecondary
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(72.dp)
                            .clip(if (cropShape == CustomShortcutCropShape.CIRCLE) CircleShape else RoundedCornerShape(18.dp))
                            .background(fluent.surface)
                            .clickable(onClick = onPickImage),
                        contentAlignment = Alignment.Center
                    ) {
                        if (previewBitmap != null) {
                            Image(
                                bitmap = previewBitmap.asImageBitmap(),
                                contentDescription = "Custom shortcut icon preview",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(
                                painter = painterResource(R.drawable.ic_launcher_monochrome),
                                contentDescription = null,
                                tint = fluent.accent,
                                modifier = Modifier.size(38.dp)
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onPickImage,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(if (sourceBitmap == null) "Choose Image..." else "Choose Another Image...")
                        }
                        val cropSegments = remember {
                            CustomShortcutCropShape.entries.map { shape ->
                                FluentTabSegment(key = shape.name, label = shape.label)
                            }
                        }
                        FluentSegmentedTabPill(
                            segments = cropSegments,
                            selectedIndex = CustomShortcutCropShape.entries.indexOf(cropShape).coerceAtLeast(0),
                            onSelectIndex = { idx ->
                                cropShape = CustomShortcutCropShape.entries[idx]
                            },
                            compact = true
                        )
                    }
                }

                OutlinedTextField(
                    value = shortcutLabel,
                    onValueChange = { shortcutLabel = it.take(28) },
                    label = { Text("Home-Screen Label") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .registerFocusedTextFieldBounds()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Cancel")
                    }
                    Button(
                        onClick = {
                            if (sourceBitmap != null) {
                                onPinShortcut(sourceBitmap, cropShape, shortcutLabel)
                            } else {
                                onPickImage()
                            }
                        },
                        modifier = Modifier.weight(1.4f),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = fluent.accent,
                            contentColor = fluent.onAccent
                        )
                    ) {
                        Text(if (sourceBitmap != null) "Pin to Home Screen" else "Pick Image First")
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
        }
    }
}
