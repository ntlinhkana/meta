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
import android.provider.Settings
import androidx.core.net.toUri
import java.io.File
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import androidx.documentfile.provider.DocumentFile
import com.kana.meta.BuildConfig
import com.kana.meta.R
import com.kana.meta.core.model.DataUsageType
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.LocalGalleryItem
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
import com.kana.meta.core.policy.SettingsSearchIndex
import com.kana.meta.core.util.FormattingUtils
import com.kana.meta.data.archive.GalleryDownloadFormat
import com.kana.meta.data.prefs.AppFontChoice
import com.kana.meta.data.prefs.PinLockGracePeriod
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.data.storage.DownloadRootStatus
import com.kana.meta.data.storage.StorageBreakdownSnapshot
import com.kana.meta.data.sync.MetaScrapeTagsWorker
import com.kana.meta.data.update.OtaPhase
import com.kana.meta.ui.components.BackupMigrationSheet
import com.kana.meta.ui.components.BackupRestoreDiffPreviewSheet
import com.kana.meta.ui.components.BeforeAfterMangaPreviewCard
import com.kana.meta.ui.components.ConfirmActionSheet
import com.kana.meta.ui.components.FluentCard
import com.kana.meta.ui.components.FluentChip
import com.kana.meta.ui.components.FluentSheetDragHandle
import com.kana.meta.ui.components.FluentSlider
import com.kana.meta.ui.components.FluentSwitch
import com.kana.meta.ui.components.FluentTopBar
import com.kana.meta.ui.components.LiveTypographyPreviewCard
import com.kana.meta.ui.components.LocalShellOverlayBridge
import com.kana.meta.ui.components.LocalThemeRevealController
import com.kana.meta.ui.components.LucianAccountHeaderCard
import com.kana.meta.data.storage.BackupDiffPreview
import com.kana.meta.data.storage.BackupManager
import com.kana.meta.data.storage.BackupRestoreMode
import com.kana.meta.data.storage.LocalBackupEntry
import com.kana.meta.ui.components.chromeTapToDismissIfActive
import com.kana.meta.ui.components.inlineSearchContentDismiss
import com.kana.meta.ui.components.recordAndSoftenContentBackdrop
import com.kana.meta.ui.components.registerFocusedTextFieldBounds
import com.kana.meta.ui.components.rememberContentBackdropState
import com.kana.meta.ui.components.rememberDeterministicListState
import com.kana.meta.ui.components.FloatingPagerListClearance
import com.kana.meta.ui.components.rememberMainShellBottomPadding
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LocalTabActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

private val AppearanceOptions = listOf(
    ThemeMode.LIGHT to "Light",
    ThemeMode.DARK to "Dark",
    ThemeMode.AMOLED to "True OLED Black"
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

private const val TWO_GIB_BYTES: Long = 2L * 1024L * 1024L * 1024L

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
    val currentDisplayVersion = remember {
        OtaUpdatePolicy.formatDisplayVersion(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
    }
    val nativeDiagnosticSummary = remember {
        com.kana.meta.data.nativebridge.PascalEngine.diagnosticSummary()
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val searchQuery by viewModel.settingsSearchQuery.collectAsState()
    var showColumnsEditor by remember { mutableStateOf(false) }
    var showStorageFoldersEditor by remember { mutableStateOf(false) }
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

    LaunchedEffect(Unit) {
        cacheSizeBytes = container.storageTree.calculateCacheSizeBytes()
    }

    LaunchedEffect(indexedLocalItems.size, cacheSizeBytes, breakdownRefreshNonce, settings.savePath) {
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

    val matchedSections: Set<String>? = remember(searchQuery) {
        if (searchQuery.isBlank()) {
            null
        } else {
            SettingsSearchIndex.search(searchQuery).map { it.section.lowercase() }.toSet()
        }
    }

    fun sectionMatches(sectionPrefix: String): Boolean {
        val filter = matchedSections ?: return true
        val lower = sectionPrefix.lowercase()
        return filter.any { it.startsWith(lower) || it.contains(lower) }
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
    val shellBridge = LocalShellOverlayBridge.current
    val fallbackBackdropState = rememberContentBackdropState()
    val shellFabMenuOnThisTab = isTabActive && shellBridge?.searchFabMenuActive == true

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .chromeTapToDismissIfActive(
                    active = shellFabMenuOnThisTab,
                    onDismiss = { shellBridge?.onDismissSearchFabMenu?.invoke() }
                )
        ) {
            FluentTopBar(title = "Settings")

            AnimatedVisibility(
                visible = !searchOpen && searchQuery.isNotBlank(),
                enter = if (reduceMotion) {
                    fadeIn(tween(1))
                } else {
                    fadeIn(tween(160)) + expandVertically(tween(200))
                },
                exit = if (reduceMotion) {
                    fadeOut(tween(1))
                } else {
                    fadeOut(tween(120)) + shrinkVertically(tween(160))
                }
            ) {
                val activeQueryLabel = searchQuery.trim()
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(role = Role.Button, onClick = onOpenSearch),
                    shape = RoundedCornerShape(10.dp),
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

        val bottomPadding = rememberMainShellBottomPadding(extra = FloatingPagerListClearance)
        val settingsScrollCommand by viewModel.settingsScrollCommand.collectAsState()
        val settingsListState = rememberDeterministicListState(
            tracker = viewModel.settingsScrollTracker,
            command = settingsScrollCommand,
            datasetVersion = searchQuery
        )

        var lastSettingsSearchQuery by remember { mutableStateOf(searchQuery) }
        LaunchedEffect(searchQuery) {
            if (searchQuery != lastSettingsSearchQuery) {
                lastSettingsSearchQuery = searchQuery
                viewModel.requestSettingsScrollToTop(com.kana.meta.core.policy.ScrollTopDispatchMode.SNAP)
            }
        }

        LazyColumn(
            state = settingsListState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .imePadding()
                .recordAndSoftenContentBackdrop(
                    backdropState = shellBridge?.searchFabBackdropState ?: fallbackBackdropState,
                    active = shellFabMenuOnThisTab,
                    blurRadius = 5.dp,
                    canvasColor = fluent.canvas,
                    onBoundsInRootChanged = { rect ->
                        if (isTabActive) {
                            shellBridge?.activeTabContentBoundsInRoot = rect
                        }
                    }
                )
                .inlineSearchContentDismiss(
                    searchOpen = searchOpen,
                    queryIsBlank = searchQuery.isBlank(),
                    onCollapseBlankSearch = onCloseSearch
                ),
            contentPadding = PaddingValues(
                start = 14.dp,
                end = 14.dp,
                top = 8.dp,
                bottom = bottomPadding
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (sectionMatches("Account")) {
                item(key = "sec_account") {
                    SettingsSectionCard(title = "Account & Sync") {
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
                            onOpenRegister = onOpenRegister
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
                    }
                }
            }

            if (sectionMatches("Library")) {
                item(key = "sec_library") {
                    SettingsSectionCard(title = "Library & Discovery") {
                        SettingsActionRow(
                            iconRes = R.drawable.ic_hashtag,
                            title = "Manage Tags",
                            subtitle = "Include, avoid, and inspect all tag categories",
                            onClick = onOpenManageTags
                        )
                        SettingsDivider()
                        SettingsActionRow(
                            iconRes = R.drawable.ic_bookmark,
                            title = "Status Viewer",
                            subtitle = "Browse galleries grouped by reading status",
                            onClick = onOpenStatusViewer
                        )
                        SettingsDivider()
                        SettingsActionRow(
                            iconRes = R.drawable.ic_mode_edit,
                            title = "Manage Statuses",
                            subtitle = "Create, recolor, rename, or remove reading statuses",
                            onClick = onOpenStatusManager
                        )
                        SettingsDivider()
                        SettingsActionRow(
                            iconRes = R.drawable.ic_access_time,
                            title = "Reading History",
                            subtitle = "View chronological reading & random roll history",
                            onClick = onOpenHistory
                        )
                        SettingsDivider()
                        SettingsActionRow(
                            iconRes = R.drawable.ic_view_3,
                            title = "Reading Insights & Library Stats",
                            subtitle = "Daily streak, active reading time, and top artists/parodies/tags",
                            onClick = onOpenReadingInsights
                        )
                    }
                }
            }

            if (sectionMatches("Browsing")) {
                item(key = "sec_browsing") {
                    SettingsSectionCard(title = "Browsing & Feed") {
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
                        SettingsSubheading("Preferred Title Type")
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            TitleType.entries.forEach { tt ->
                                FluentChip(
                                    label = tt.displayLabel,
                                    selected = settings.titleType == tt,
                                    onClick = { container.settingsStore.setTitleType(tt) }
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
                        SettingsDivider()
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
                        SettingsSubheading("Suggested Tag Limit")
                        FluentSlider(
                            value = settings.favoriteTagLimit.toFloat(),
                            onValueChange = { container.settingsStore.setFavoriteTagLimit(it.roundToInt()) },
                            valueRange = 0f..30f,
                            valueLabel = if (settings.favoriteTagLimit == 0) "Off" else "${settings.favoriteTagLimit}"
                        )
                        SettingsDivider()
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
                            subtitle = "Keep all history without automatic pruning (legacy safe)",
                            checked = settings.historyUnlimited,
                            onCheckedChange = { unlimited ->
                                container.settingsStore.setHistoryUnlimited(unlimited)
                            }
                        )
                        if (!settings.historyUnlimited) {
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
                        SettingsDivider()
                        SettingsActionRow(
                            iconRes = R.drawable.ic_view_2,
                            title = "Grid Column Counts",
                            subtitle = "Home ${settings.colPortMain}/${settings.colLandMain} · Fav ${settings.colPortFavorite}/${settings.colLandFavorite} · Down ${settings.colPortDownload}/${settings.colLandDownload}",
                            onClick = { showColumnsEditor = !showColumnsEditor }
                        )
                        AnimatedVisibility(
                            visible = showColumnsEditor,
                            enter = fadeIn() + expandVertically(),
                            exit = fadeOut() + shrinkVertically()
                        ) {
                            Column(
                                modifier = Modifier.padding(top = 8.dp),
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
                    }
                }
            }

            if (sectionMatches("Reader")) {
                item(key = "sec_reader") {
                    SettingsSectionCard(title = "Reader & Display") {
                        SettingsSubheading("Appearance")
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AppearanceOptions.forEach { (mode, label) ->
                                var chipCenter by remember(mode) { mutableStateOf(Offset.Zero) }
                                FluentChip(
                                    label = label,
                                    selected = settings.themeMode == mode,
                                    onClick = {
                                        themeRevealController?.requestThemeChange(mode, chipCenter)
                                            ?: container.settingsStore.setThemeMode(mode)
                                    },
                                    modifier = Modifier.onGloballyPositioned { coords ->
                                        if (coords.isAttached) {
                                            chipCenter = coords.boundsInRoot().center
                                        }
                                    }
                                )
                            }
                        }
                        SettingsToggleRow(
                            title = "Reduce Motion",
                            subtitle = "Disable 3D page-turn tilt, random splash wave, and zoom transitions for instant zero-animation snappiness",
                            checked = settings.reduceMotion,
                            onCheckedChange = { container.settingsStore.setReduceMotion(it) }
                        )
                        SettingsDivider()
                        SettingsSubheading("App Font & Typography")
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
                        SettingsDivider()
                        SettingsSubheading("App Icon & Home-Screen Shortcut")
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
                                val selected = settings.launcherIconPreset == preset
                                Surface(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable {
                                            if (settings.launcherIconPreset != preset) {
                                                container.settingsStore.setLauncherIconPreset(preset)
                                                viewModel.showToast("New icon (${preset.displayLabel}) applies when Meta minimizes")
                                            }
                                        },
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (selected) fluent.accentContainer else fluent.surfaceElevated,
                                    border = BorderStroke(1.2.dp, if (selected) fluent.accent else fluent.border)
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
                                            color = if (selected) fluent.accent else fluent.textPrimary
                                        )
                                    }
                                }
                            }
                            FluentChip(
                                label = "Custom Image Shortcut...",
                                selected = false,
                                onClick = { showCustomIconShortcutSheet = true }
                            )
                        }
                        SettingsDivider()
                        SettingsSubheading("Reading Mode")
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ReadingMode.entries.forEach { mode ->
                                FluentChip(
                                    label = mode.displayLabel,
                                    selected = settings.readingMode == mode,
                                    onClick = { container.settingsStore.setReadingMode(mode) }
                                )
                            }
                        }
                        SettingsDivider()
                        SettingsToggleRow(
                            title = "Right-to-Left (RTL) Paged Mode",
                            subtitle = "Standard Japanese manga reading direction in Paged mode",
                            checked = settings.useRtl,
                            onCheckedChange = { container.settingsStore.setUseRtl(it) }
                        )
                        SettingsDivider()
                        SettingsSubheading("Gallery Detail Preview Columns")
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PreviewColChoices.forEach { cols ->
                                FluentChip(
                                    label = "$cols col",
                                    selected = settings.detailPreviewColumns == cols,
                                    onClick = { container.settingsStore.setDetailPreviewColumns(cols) }
                                )
                            }
                        }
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
                        SettingsSubheading("Tap Zone Layout")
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
                        SettingsDivider()
                        SettingsToggleRow(
                            title = "Pan Across Zoomed Spreads on Tap",
                            subtitle = "Pan across zoomed-in wide pages before turning to the next page",
                            checked = settings.readerNavigateToPan,
                            onCheckedChange = { container.settingsStore.setReaderNavigateToPan(it) }
                        )
                        SettingsDivider()
                        SettingsSubheading("Paged Spread Mode")
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ReaderSpreadMode.entries.forEach { sm ->
                                FluentChip(
                                    label = sm.displayLabel,
                                    selected = settings.readerSpreadMode == sm,
                                    onClick = { container.settingsStore.setReaderSpreadMode(sm) }
                                )
                            }
                        }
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
                        SettingsDivider()
                        ReaderDisplayStudioSection(
                            committedDisplay = settings.readerDisplayParams,
                            isAmoledTheme = settings.themeMode == ThemeMode.AMOLED,
                            onApplyDisplayParams = { nextParams ->
                                container.settingsStore.applyReaderDisplayStudio(nextParams)
                                container.statusFeedback.show("Saved reader display settings")
                            }
                        )
                        SettingsDivider()
                        SettingsToggleRow(
                            title = "Volume Key Page Turn",
                            subtitle = "Use hardware volume buttons to navigate pages",
                            checked = settings.volumeOverride,
                            onCheckedChange = { container.settingsStore.setVolumeOverride(it) }
                        )
                        if (settings.volumeOverride) {
                            SettingsDivider()
                            SettingsToggleRow(
                                title = "Allow Volume Keys for Playing Media",
                                subtitle = "Let volume buttons adjust headphone/music volume whenever background audio is playing or the Reader HUD is open",
                                checked = settings.volumeYieldToPlayingMedia,
                                onCheckedChange = { container.settingsStore.setVolumeYieldToPlayingMedia(it) }
                            )
                        }
                        SettingsDivider()
                        SettingsToggleRow(
                            title = "Invert Volume Keys",
                            subtitle = if (settings.volumeSide) "Volume Up = Next page" else "Volume Down = Next page",
                            checked = settings.volumeSide,
                            onCheckedChange = { container.settingsStore.flipVolumeSide() }
                        )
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

            if (sectionMatches("Storage")) {
                item(key = "sec_storage") {
                    SettingsSectionCard(title = "Storage & Downloads") {
                        val clearableCacheBytes = storageBreakdown.totalManagedCacheBytes.coerceAtLeast(cacheSizeBytes)
                        val appCacheAndDataBytes = storageBreakdown.totalManagedCacheBytes + storageBreakdown.databaseAndStateBytes
                        val foldersExpanded = showStorageFoldersEditor ||
                            searchQuery.isNotBlank() ||
                            !libDiagnostics.warningMessage.isNullOrBlank()

                        HumanStorageSummaryCard(
                            metaTotalBytes = storageBreakdown.grandTotalBytes,
                            downloadedMangaBytes = storageBreakdown.offlineLibraryBytes,
                            downloadedGalleryCount = indexedLocalItems.size.coerceAtLeast(offlineGalleryIds.size),
                            appCacheAndDataBytes = appCacheAndDataBytes,
                            clearableCacheBytes = clearableCacheBytes,
                            deviceFreeBytes = deviceFreeBytes,
                            deviceTotalBytes = deviceTotalBytes,
                            storageFoldersExpanded = foldersExpanded,
                            onClearCache = { showClearCacheConfirm = true },
                            onFreeUpSpace = { showFreeUpSpaceSheet = true },
                            onToggleStorageFolders = { showStorageFoldersEditor = !foldersExpanded }
                        )

                        AnimatedVisibility(
                            visible = foldersExpanded,
                            enter = fadeIn() + expandVertically(),
                            exit = fadeOut() + shrinkVertically()
                        ) {
                            Column(
                                modifier = Modifier.padding(top = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                SettingsDivider()
                                SettingsSubheading("Download Storage Root")
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    usableRoots.forEach { path ->
                                        val selected = settings.savePath == path
                                        Surface(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable {
                                                    container.settingsStore.setSavePath(path)
                                                    container.storageTree.ensureDirectories()
                                                    container.localLibraryIndex.onSavePathChanged()
                                                    viewModel.loadDownloaded(forceRescan = true)
                                                },
                                            shape = RoundedCornerShape(10.dp),
                                            color = if (selected) fluent.accentContainer else fluent.surfaceElevated,
                                            border = BorderStroke(1.dp, if (selected) fluent.accent else fluent.border)
                                        ) {
                                            Text(
                                                text = path,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = fluent.textPrimary,
                                                modifier = Modifier.padding(10.dp)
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
                                            Text("Grant All Files Access (for shared NClientV3 folders)")
                                        }
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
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
                                SettingsDivider()
                                SettingsSubheading("Download Container Format")
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    GalleryDownloadFormat.entries.forEach { fmt ->
                                        FluentChip(
                                            label = fmt.displayLabel,
                                            selected = settings.downloadFormat == fmt,
                                            onClick = {
                                                container.settingsStore.setDownloadFormat(fmt)
                                                viewModel.showToast("Download format: ${fmt.displayLabel}")
                                            }
                                        )
                                    }
                                }
                                Text(
                                    text = "Folder keeps 100% NClientV3 directory compatibility. CBZ and ZIP stream official pre-built archives when signed in, falling back to zero-recompression stored archives with ComicInfo.xml.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = fluent.textTertiary
                                )
                                SettingsDivider()
                                SettingsSubheading("External Local Archives Folder (.cbz / .zip / .pdf)")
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
                                SettingsDivider()
                                SettingsSubheading("Saved Page Image Folder")
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    FluentChip(
                                        label = "Public Gallery",
                                        selected = settings.savedImageMode == SavedImageConfig.Destination.PUBLIC_GALLERY,
                                        onClick = {
                                            container.settingsStore.setSavedImageDestination(
                                                SavedImageConfig.Destination.PUBLIC_GALLERY
                                            )
                                        }
                                    )
                                    FluentChip(
                                        label = if (settings.savedImageTreeLabel.isNotBlank()) {
                                            "Custom: ${settings.savedImageTreeLabel}"
                                        } else {
                                            "Custom Folder (SAF)"
                                        },
                                        selected = settings.savedImageMode == SavedImageConfig.Destination.CUSTOM_SAF,
                                        onClick = {
                                            try {
                                                safSavedFolderLauncher.launch(null)
                                            } catch (_: ActivityNotFoundException) {
                                                viewModel.showToast("No folder picker available on device")
                                            }
                                        }
                                    )
                                    FluentChip(
                                        label = "App-Private",
                                        selected = settings.savedImageMode == SavedImageConfig.Destination.APP_PRIVATE,
                                        onClick = {
                                            container.settingsStore.setSavedImageDestination(
                                                SavedImageConfig.Destination.APP_PRIVATE
                                            )
                                        }
                                    )
                                }
                            }
                        }

                        SettingsDivider()
                        SettingsActionRow(
                            iconRes = R.drawable.ic_archive,
                            title = "Backup & Restore (ZIP)",
                            subtitle = "Export or import legacy NClientV3-compatible ZIP backup",
                            onClick = { showBackupSheet = true }
                        )
                    }
                }
            }

            if (sectionMatches("Data Usage") || sectionMatches("Network")) {
                item(key = "sec_network") {
                    val ispRuntime by container.dpiBypassManager.runtimeStatus.collectAsState()
                    val isVpnActive by container.networkMonitor.isVpnActive.collectAsState()
                    val vpnPaused = settings.ispBypassEnabled && (ispRuntime.vpnPassthroughActive || isVpnActive)
                    val activeCellular = ispRuntime.activeProfileCellular
                    var editingCellularProfile by remember(activeCellular) { mutableStateOf(activeCellular) }
                    val configuredProfileMode = settings.configuredBypassModeFor(editingCellularProfile)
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
                    var customProxyExpanded by rememberSaveable {
                        mutableStateOf(settings.customProxyType != CustomProxyType.NONE)
                    }
                    SettingsSectionCard(title = "Data Usage & Network") {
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
                        AnimatedVisibility(
                            visible = settings.ispBypassEnabled || ispRuntime.isTesting,
                            enter = fadeIn() + expandVertically(),
                            exit = fadeOut() + shrinkVertically()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                SettingsSubheading("Network Profile")
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    FluentChip(
                                        label = if (!activeCellular) "Wi-Fi (Active)" else "Wi-Fi",
                                        selected = !editingCellularProfile,
                                        onClick = { editingCellularProfile = false }
                                    )
                                    FluentChip(
                                        label = if (activeCellular) "Cellular (Active)" else "Cellular",
                                        selected = editingCellularProfile,
                                        onClick = { editingCellularProfile = true }
                                    )
                                }
                                SettingsSubheading(
                                    if (editingCellularProfile) "Cellular Desync Strategy" else "Wi-Fi Desync Strategy"
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    IspBypassMode.entries.forEach { mode ->
                                        FluentChip(
                                            label = mode.displayLabel,
                                            selected = configuredProfileMode == mode,
                                            onClick = {
                                                container.settingsStore.setIspBypassModeForProfile(editingCellularProfile, mode)
                                                container.dpiBypassManager.applyCurrentSettingsAsync()
                                            }
                                        )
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
                        SettingsDivider()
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
                                    text = "Advanced: Custom Proxy (HTTP / SOCKS5)",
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
                                    .graphicsLayer { rotationZ = if (customProxyExpanded) 90f else 0f }
                            )
                        }
                        AnimatedVisibility(
                            visible = customProxyExpanded,
                            enter = fadeIn() + expandVertically(),
                            exit = fadeOut() + shrinkVertically()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = "Optional upstream proxy for nhentai & challenge hosts (disables DPI desync on proxy leg; SOCKS5 resolves DNS remotely).",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = fluent.textSecondary
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    CustomProxyType.entries.forEach { pType ->
                                        FluentChip(
                                            label = pType.displayLabel,
                                            selected = draftProxyType == pType,
                                            onClick = {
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
                                    }
                                }
                                AnimatedVisibility(
                                    visible = draftProxyType != CustomProxyType.NONE,
                                    enter = fadeIn() + expandVertically(),
                                    exit = fadeOut() + shrinkVertically()
                                ) {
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
                        SettingsDivider()
                        SettingsSubheading("Wi-Fi Image Quality")
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DataUsageType.entries.forEach { usage ->
                                FluentChip(
                                    label = usage.displayLabel,
                                    selected = settings.wifiUsage == usage,
                                    onClick = { container.settingsStore.setWifiUsage(usage) }
                                )
                            }
                        }
                        SettingsDivider()
                        SettingsSubheading("Cellular Image Quality")
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DataUsageType.entries.forEach { usage ->
                                FluentChip(
                                    label = usage.displayLabel,
                                    selected = settings.mobileUsage == usage,
                                    onClick = { container.settingsStore.setMobileUsage(usage) }
                                )
                            }
                        }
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

            if (sectionMatches("Security")) {
                item(key = "sec_security") {
                    SettingsSectionCard(title = "Security & Privacy") {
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
                        SettingsDivider()
                        SettingsToggleRow(
                            title = "Biometric / PIN Lock",
                            subtitle = "Require device authentication whenever Meta opens",
                            checked = settings.hasCredentialsLock,
                            onCheckedChange = { container.settingsStore.setHasCredentialsLock(it) }
                        )
                        AnimatedVisibility(
                            visible = settings.hasCredentialsLock,
                            enter = fadeIn() + expandVertically(),
                            exit = fadeOut() + shrinkVertically()
                        ) {
                            Column(
                                modifier = Modifier.padding(top = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                SettingsSubheading("PIN Lock Grace Period")
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    PinLockGracePeriod.entries.forEach { grace ->
                                        FluentChip(
                                            label = grace.displayLabel,
                                            selected = settings.pinLockGracePeriod == grace,
                                            onClick = { container.settingsStore.setPinLockGracePeriod(grace) }
                                        )
                                    }
                                }
                                SettingsDivider()
                                SettingsToggleRow(
                                    title = "Slide to Unlock",
                                    subtitle = "Swipe an interactive unlock track before triggering Biometric or PIN verification",
                                    checked = settings.slideToUnlockEnabled,
                                    onCheckedChange = { container.settingsStore.setSlideToUnlockEnabled(it) }
                                )
                            }
                        }
                        SettingsDivider()
                        SettingsToggleRow(
                            title = "Hide in Recents & Block Screenshots",
                            subtitle = if (settings.isCalculatorDisguiseActive) {
                                "Automatically enforced while Calculator Launcher Disguise is active"
                            } else {
                                "Attaches FLAG_SECURE to hide app preview and block screenshots"
                            },
                            checked = settings.hideMultitasking || settings.isCalculatorDisguiseActive,
                            onCheckedChange = {
                                if (!settings.isCalculatorDisguiseActive) {
                                    container.settingsStore.setHideMultitasking(it)
                                }
                            }
                        )
                        SettingsDivider()
                        SettingsToggleRow(
                            title = "Calculator Launcher Disguise",
                            subtitle = "Replace app launcher icon and label with Calculator when Meta minimizes",
                            checked = settings.fakeCalculatorIcon,
                            onCheckedChange = { enabled ->
                                container.settingsStore.setFakeCalculatorIcon(enabled)
                                viewModel.showToast(
                                    if (enabled) {
                                        "Calculator disguise applies when Meta minimizes"
                                    } else {
                                        "Meta icon restores when Meta minimizes"
                                    }
                                )
                            }
                        )
                    }
                }
            }

            if (sectionMatches("App")) {
                item(key = "sec_about") {
                    SettingsSectionCard(title = "App & About") {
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
                        SettingsDivider()
                        OtaUpdateSettingsRow(
                            container = container,
                            currentDisplayVersion = currentDisplayVersion,
                            onToast = { msg -> viewModel.showToast(msg) }
                        )
                        SettingsToggleRow(
                            title = "Check for Updates on Startup",
                            subtitle = "Automatically check update.json when Meta opens",
                            checked = settings.checkUpdateOnStartup,
                            onCheckedChange = { container.settingsStore.setCheckUpdateOnStartup(it) }
                        )
                        SettingsToggleRow(
                            title = "Beta Updates (Commit Builds)",
                            subtitle = "OFF: official stable releases only. ON: automatically receive every commit pushed to main with its commit changelog.",
                            checked = settings.receiveBetaUpdates,
                            onCheckedChange = { container.settingsStore.setReceiveBetaUpdates(it) }
                        )
                        SettingsDivider()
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
                            subtitle = "Storage paths, detailed cache breakdown, native engine, and debug report",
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

            if (matchedSections != null && matchedSections.isEmpty()) {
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
            }
        }
    }

    if (showBackupSheet) {
        BackupMigrationSheet(
            onDismiss = { showBackupSheet = false },
            onExportZip = {
                try {
                    exportZipLauncher.launch("Meta_Backup_${BuildConfig.VERSION_NAME}.zip")
                } catch (_: ActivityNotFoundException) {
                    viewModel.showToast("No file manager available to save ZIP backup")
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
                scope.launch {
                    val res = container.backupManager.exportAutoBackupNow(isPreRestoreSnapshot = false)
                    localBackupRefreshNonce++
                    viewModel.showToast(res.message)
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
}

@Composable
private fun OtaUpdateSettingsRow(
    container: com.kana.meta.data.MetaContainer,
    currentDisplayVersion: String,
    onToast: (String) -> Unit
) {
    val fluent = LocalFluentColors.current
    val updateState by container.appUpdateManager.state.collectAsState()
    val hasPendingUpdate = updateState.phase == OtaPhase.AVAILABLE || updateState.phase == OtaPhase.READY_TO_INSTALL
    val updateSubtitle = when (updateState.phase) {
        OtaPhase.CHECKING -> "Checking for updates..."
        OtaPhase.AVAILABLE -> "Update ready: ${updateState.candidate?.displayVersion.orEmpty()} — tap to install"
        OtaPhase.DOWNLOADING -> "Downloading ${(updateState.progressFraction * 100f).toInt()}%..."
        OtaPhase.READY_TO_INSTALL -> "Downloaded ${updateState.candidate?.displayVersion.orEmpty()} — tap to install"
        OtaPhase.UP_TO_DATE -> "Up to date ($currentDisplayVersion)"
        OtaPhase.ERROR -> updateState.errorMessage ?: "Check failed — tap to retry"
        OtaPhase.IDLE -> "Current version: $currentDisplayVersion"
    }
    Box(modifier = Modifier.fillMaxWidth()) {
        SettingsActionRow(
            iconRes = R.drawable.ic_refresh,
            title = "Check for Updates (OTA)",
            subtitle = updateSubtitle,
            onClick = {
                if (updateState.phase == OtaPhase.AVAILABLE ||
                    updateState.phase == OtaPhase.DOWNLOADING ||
                    updateState.phase == OtaPhase.READY_TO_INSTALL
                ) {
                    container.appUpdateManager.openUpdateSheetIfAvailable()
                } else {
                    container.appUpdateManager.checkForUpdates(
                        userInitiated = true,
                        onStatusMessage = onToast
                    )
                }
            }
        )
        if (hasPendingUpdate) {
            Surface(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 6.dp, end = 4.dp),
                shape = RoundedCornerShape(8.dp),
                color = fluent.accentContainer,
                border = BorderStroke(1.dp, fluent.accent)
            ) {
                Text(
                    text = "NEW",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = fluent.accent,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                )
            }
        }
    }
}

@Composable
private fun HumanStorageSummaryCard(
    metaTotalBytes: Long,
    downloadedMangaBytes: Long,
    downloadedGalleryCount: Int,
    appCacheAndDataBytes: Long,
    clearableCacheBytes: Long,
    deviceFreeBytes: Long,
    deviceTotalBytes: Long,
    storageFoldersExpanded: Boolean,
    onClearCache: () -> Unit,
    onFreeUpSpace: () -> Unit,
    onToggleStorageFolders: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val isLowSpace = deviceFreeBytes in 1L until TWO_GIB_BYTES
    val barTotal = (metaTotalBytes + deviceFreeBytes).coerceAtLeast(1L).toFloat()
    val dlFrac = (downloadedMangaBytes / barTotal).coerceIn(0f, 1f)
    val cacheFrac = (appCacheAndDataBytes / barTotal).coerceIn(0f, 1f)
    val freeFrac = (deviceFreeBytes / barTotal).coerceIn(0f, 1f)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = fluent.sunken,
        border = BorderStroke(1.dp, if (isLowSpace) fluent.warning else fluent.border)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Meta Total",
                        style = MaterialTheme.typography.labelMedium,
                        color = fluent.textSecondary
                    )
                    Text(
                        text = FormattingUtils.formatByteSize(metaTotalBytes),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = fluent.textPrimary
                    )
                }
                if (deviceFreeBytes > 0L) {
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = "Device Free Space",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isLowSpace) fluent.warning else fluent.textSecondary
                        )
                        Text(
                            text = "${FormattingUtils.formatByteSize(deviceFreeBytes)} free",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isLowSpace) fluent.warning else fluent.success
                        )
                    }
                }
            }

            if (isLowSpace) {
                Text(
                    text = "Low device storage (< 2 GB free). Clear cache or free space before starting large downloads.",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = fluent.warning
                )
            }

            if (metaTotalBytes > 0L || deviceFreeBytes > 0L) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(fluent.border)
                ) {
                    if (dlFrac > 0.006f) {
                        Box(
                            modifier = Modifier
                                .weight(dlFrac)
                                .height(8.dp)
                                .background(fluent.accent)
                        )
                    }
                    if (cacheFrac > 0.006f) {
                        Box(
                            modifier = Modifier
                                .weight(cacheFrac)
                                .height(8.dp)
                                .background(fluent.warning)
                        )
                    }
                    if (freeFrac > 0.006f) {
                        Box(
                            modifier = Modifier
                                .weight(freeFrac)
                                .height(8.dp)
                                .background(fluent.border.copy(alpha = 0.45f))
                        )
                    }
                }
            }

            StorageBreakdownRow(
                label = "Downloaded Manga ($downloadedGalleryCount)",
                bytes = downloadedMangaBytes,
                dotColor = fluent.accent
            )
            StorageBreakdownRow(
                label = "App Cache & Data",
                bytes = appCacheAndDataBytes,
                dotColor = fluent.warning
            )
            if (deviceTotalBytes > 0L) {
                Text(
                    text = "Volume capacity: ${FormattingUtils.formatByteSize(deviceTotalBytes)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = fluent.textTertiary
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onClearCache,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = fluent.accent,
                        contentColor = fluent.onAccent
                    )
                ) {
                    Text(
                        text = "Clear Cache (${FormattingUtils.formatByteSize(clearableCacheBytes)})",
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                OutlinedButton(
                    onClick = onToggleStorageFolders,
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(
                        text = if (storageFoldersExpanded) "Hide Folders" else "Storage Folder",
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1
                    )
                }
            }
            if (downloadedGalleryCount > 0) {
                OutlinedButton(
                    onClick = onFreeUpSpace,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(
                        text = "Free Up Space (Completed & Largest)",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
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

    ModalBottomSheet(
        onDismissRequest = { if (!deleting) onDismiss() },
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

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = fluent.surfaceElevated
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .heightIn(max = 560.dp)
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
private fun SettingsSectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    val fluent = LocalFluentColors.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = fluent.accent,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        FluentCard(contentPadding = PaddingValues(14.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                content()
            }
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
private fun SettingsDivider() {
    HorizontalDivider(color = LocalFluentColors.current.border, thickness = 0.75.dp)
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val fluent = LocalFluentColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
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
        FluentSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SettingsActionRow(
    iconRes: Int,
    title: String,
    subtitle: String,
    onClick: () -> Unit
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
        if (displayDraft.colorPreset == ReaderColorPreset.CUSTOM) {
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
                    text = "Tint Strength ($curA)",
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
                    text = "Red ($curR) · Green ($curG) · Blue ($curB)",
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
        DisplayStudioDetentSlider(
            title = "Brightness / Sub-Zero OLED Dim",
            value = displayDraft.brightnessLevel,
            minValue = ReaderVisualPolicy.MIN_BRIGHTNESS,
            maxValue = ReaderVisualPolicy.MAX_BRIGHTNESS,
            detentRadius = 4,
            valueLabel = when {
                displayDraft.brightnessLevel < 0 -> "OLED Dim ${displayDraft.brightnessLevel}%"
                displayDraft.brightnessLevel > 0 -> "Screen Brightness: ${displayDraft.brightnessLevel}%"
                else -> "System"
            },
            onValueChange = { next ->
                displayDraft = displayDraft.copy(brightnessLevel = next)
            }
        )
        DisplayStudioDetentSlider(
            title = "Contrast",
            value = displayDraft.contrast,
            minValue = ReaderVisualPolicy.MIN_CONTRAST,
            maxValue = ReaderVisualPolicy.MAX_CONTRAST,
            detentRadius = 3,
            valueLabel = "${if (displayDraft.contrast > 0) "+" else ""}${displayDraft.contrast}%",
            onValueChange = { next ->
                displayDraft = displayDraft.copy(contrast = next)
            }
        )
        DisplayStudioDetentSlider(
            title = "Saturation",
            value = displayDraft.saturation,
            minValue = ReaderVisualPolicy.MIN_SATURATION,
            maxValue = ReaderVisualPolicy.MAX_SATURATION,
            detentRadius = 3,
            valueLabel = "${if (displayDraft.saturation > 0) "+" else ""}${displayDraft.saturation}%",
            onValueChange = { next ->
                displayDraft = displayDraft.copy(saturation = next)
            }
        )
        DisplayStudioDetentSlider(
            title = "Warmth",
            value = displayDraft.warmth,
            minValue = ReaderVisualPolicy.MIN_WARMTH,
            maxValue = ReaderVisualPolicy.MAX_WARMTH,
            detentRadius = 3,
            valueLabel = "${if (displayDraft.warmth > 0) "+" else ""}${displayDraft.warmth}%",
            onValueChange = { next ->
                displayDraft = displayDraft.copy(warmth = next)
            }
        )
        Text(
            text = "Canvas Background",
            style = MaterialTheme.typography.bodySmall,
            color = fluent.textSecondary
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ReaderBackgroundMode.entries.forEach { bgMode ->
                FluentChip(
                    label = bgMode.displayLabel,
                    selected = displayDraft.backgroundMode == bgMode,
                    onClick = { displayDraft = displayDraft.copy(backgroundMode = bgMode) }
                )
            }
        }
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

@Composable
private fun DisplayStudioDetentSlider(
    title: String,
    value: Int,
    minValue: Int,
    maxValue: Int,
    detentRadius: Int,
    valueLabel: String,
    onValueChange: (Int) -> Unit
) {
    val fluent = LocalFluentColors.current
    val haptic = LocalHapticFeedback.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodySmall,
                color = fluent.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = fluent.accentContainer,
                border = BorderStroke(1.dp, fluent.accent.copy(alpha = 0.25f))
            ) {
                Text(
                    text = valueLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.textPrimary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
            if (value != 0) {
                Text(
                    text = "Reset",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = fluent.accent,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onValueChange(0)
                        }
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }
        Slider(
            value = value.coerceIn(minValue, maxValue).toFloat(),
            onValueChange = { raw ->
                val rounded = raw.roundToInt().coerceIn(minValue, maxValue)
                val snapped = if (abs(rounded) <= detentRadius) 0 else rounded
                if (snapped == 0 && value != 0) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
                if (snapped != value) {
                    onValueChange(snapped)
                }
            },
            valueRange = minValue.toFloat()..maxValue.toFloat(),
            modifier = Modifier.fillMaxWidth(),
            colors = SliderDefaults.colors(
                thumbColor = fluent.accent,
                activeTrackColor = fluent.accent,
                inactiveTrackColor = fluent.borderStrong
            )
        )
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

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = fluent.surfaceElevated,
        contentColor = fluent.textPrimary,
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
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
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CustomShortcutCropShape.entries.forEach { shape ->
                            FluentChip(
                                label = shape.label,
                                selected = cropShape == shape,
                                onClick = { cropShape = shape }
                            )
                        }
                    }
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
