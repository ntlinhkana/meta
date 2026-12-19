package com.kana.meta.ui.screens.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.kana.meta.core.model.DataUsageType
import com.kana.meta.core.model.GalleryDownloadFormat
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.ReadingMode
import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.ThemeMode
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.CustomProxyType
import com.kana.meta.core.policy.CustomUpstreamProxyConfig
import com.kana.meta.core.policy.DisplayAdjustmentParams
import com.kana.meta.core.policy.DohProvider
import com.kana.meta.core.policy.IspBypassMode
import com.kana.meta.core.policy.LauncherIconPreset
import com.kana.meta.core.policy.OtaUpdatePolicy
import com.kana.meta.core.policy.PinLockGracePeriod
import com.kana.meta.core.policy.ReaderBackgroundMode
import com.kana.meta.core.policy.ReaderColorPreset
import com.kana.meta.core.policy.ReaderSpreadMode
import com.kana.meta.core.policy.ReaderTapInvertMode
import com.kana.meta.core.policy.ReaderTapZoneLayout
import com.kana.meta.core.policy.ReaderVisualPolicy
import com.kana.meta.core.policy.SavedImageConfig
import com.kana.meta.ui.components.BeforeAfterMangaPreviewCard
import com.kana.meta.core.policy.SettingsSearchIndex
import com.kana.meta.core.util.CrashCaptureStore
import com.kana.meta.core.util.FormattingUtils
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.nativebridge.PascalEngine
import com.kana.meta.data.prefs.ActiveFontState
import com.kana.meta.data.prefs.AppFontChoice
import com.kana.meta.data.prefs.ImageCacheTtlOption
import com.kana.meta.data.prefs.MaxImageCacheSizeOption
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.data.storage.BackupDiffPreview
import com.kana.meta.data.storage.BackupRestoreMode
import com.kana.meta.data.storage.LocalBackupEntry
import com.kana.meta.data.storage.StorageBreakdownSnapshot
import com.kana.meta.data.update.AppBuildInfo
import com.kana.meta.data.update.OtaPhase
import com.kana.meta.platform.PlatformAppIconController
import com.kana.meta.platform.PlatformAppLocale
import com.kana.meta.platform.PlatformBiometricAuthenticator
import com.kana.meta.platform.PlatformCoilSupport
import com.kana.meta.platform.PlatformCustomFontLoader
import com.kana.meta.platform.PlatformExternalFolderAccess
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformPaths
import com.kana.meta.platform.PlatformPhotosAndShare
import com.kana.meta.platform.PlatformUserAgent
import com.kana.meta.resources.Res
import com.kana.meta.resources.ic_access_time
import com.kana.meta.resources.ic_archive
import com.kana.meta.resources.ic_content_copy
import com.kana.meta.resources.ic_delete
import com.kana.meta.resources.ic_hashtag
import com.kana.meta.resources.ic_help
import com.kana.meta.resources.ic_keyboard_arrow_right
import com.kana.meta.resources.ic_meta_status_shelf
import com.kana.meta.resources.ic_mode_edit
import com.kana.meta.resources.ic_person
import com.kana.meta.resources.ic_refresh
import com.kana.meta.resources.ic_sync
import com.kana.meta.resources.ic_view_2
import com.kana.meta.resources.ic_view_3
import com.kana.meta.ui.components.BackupMigrationSheet
import com.kana.meta.ui.components.BackupRestoreDiffPreviewSheet
import com.kana.meta.ui.components.ConfirmActionSheet
import com.kana.meta.ui.components.FloatingPagerListClearance
import com.kana.meta.ui.components.FluentCard
import com.kana.meta.ui.components.FluentChip
import com.kana.meta.ui.components.FluentExpandableSection
import com.kana.meta.ui.components.FluentSegmentedTabPill
import com.kana.meta.ui.components.FluentSlider
import com.kana.meta.ui.components.FluentSwitch
import com.kana.meta.ui.components.FluentTabSegment
import com.kana.meta.ui.components.FluentTopBar
import com.kana.meta.ui.components.FreeUpSpaceSheet
import com.kana.meta.ui.components.LocalShellOverlayBridge
import com.kana.meta.ui.components.LocalThemeRevealController
import com.kana.meta.ui.components.LucianAccountHeaderCard
import com.kana.meta.ui.components.LucianDisplayStudioRulerGroup
import com.kana.meta.ui.components.LucianSettingsCategory
import com.kana.meta.ui.components.LucianSettingsPushStack
import com.kana.meta.ui.components.LucianStorageMeterCard
import com.kana.meta.ui.theme.LocalTabActive
import com.kana.meta.ui.components.inlineSearchContentDismiss
import com.kana.meta.ui.components.registerFocusedTextFieldBounds
import com.kana.meta.ui.components.rememberDeterministicListState
import com.kana.meta.ui.components.rememberMainShellBottomPadding
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import kotlin.math.abs
import kotlin.math.roundToInt

private val AppLocaleChoices = listOf(
    "" to "System Default",
    "en" to "English",
    "ja" to "Japanese",
    "zh-CN" to "Chinese (Simplified)",
    "zh-TW" to "Chinese (Traditional)",
    "es" to "Spanish",
    "fr" to "French",
    "de" to "German",
    "it" to "Italian",
    "ru" to "Russian",
    "pt-BR" to "Portuguese (Brazil)",
    "tr" to "Turkish",
    "uk" to "Ukrainian",
    "ar" to "Arabic"
)

@OptIn(ExperimentalLayoutApi::class)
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
    onOpenReadingInsights: () -> Unit = {},
    onOpenOnboarding: () -> Unit,
    onOpenSearch: () -> Unit = {},
    searchFocusNonce: Int = 0
) {
    val fluent = LocalFluentColors.current
    val themeRevealController = LocalThemeRevealController.current
    val container = viewModel.container
    val settings by container.settingsStore.state.collectAsState()
    val fontState by container.fontStore.state.collectAsState()
    val account by container.loginManager.accountState.collectAsState()
    val incognitoActive by container.incognitoActive.collectAsState()
    val cacheHygieneRevision by container.cacheHygieneRevision.collectAsState()
    val offlineGalleryIds by container.localLibraryIndex.downloadedIds.collectAsState()
    val platformContext = remember { PlatformCoilSupport.platformContext() }
    val currentDisplayVersion = remember {
        OtaUpdatePolicy.formatDisplayVersion(AppBuildInfo.VERSION_NAME, AppBuildInfo.VERSION_CODE)
    }
    val currentShortSha = remember {
        OtaUpdatePolicy.shortCommitSha(AppBuildInfo.GIT_COMMIT_SHA)
    }
    val currentVersionLabel = remember(currentDisplayVersion, currentShortSha) {
        if (currentShortSha.isNotEmpty()) "$currentDisplayVersion · $currentShortSha" else currentDisplayVersion
    }
    val scope = rememberCoroutineScope()

    val searchQuery by viewModel.settingsSearchQuery.collectAsState()
    var showColumnsEditor by remember { mutableStateOf(false) }
    var showBackupSheet by remember { mutableStateOf(false) }
    var selectedRestoreMode by remember { mutableStateOf(BackupRestoreMode.MERGE) }
    var pendingBackupPreview by remember { mutableStateOf<BackupDiffPreview?>(null) }
    var restoringBackup by remember { mutableStateOf(false) }
    var localBackups by remember { mutableStateOf<List<LocalBackupEntry>>(emptyList()) }
    var showClearCacheConfirm by remember { mutableStateOf(false) }
    var showFreeUpSpaceSheet by remember { mutableStateOf(false) }
    var showClearCookiesConfirm by remember { mutableStateOf(false) }
    var showLogoutConfirm by remember { mutableStateOf(false) }
    var cacheSizeBytes by remember { mutableLongStateOf(0L) }
    var storageBreakdown by remember { mutableStateOf(StorageBreakdownSnapshot()) }
    var crashLogText by remember { mutableStateOf<String?>(null) }
    var externalArchivesInput by remember(settings.externalArchivesPath) {
        mutableStateOf(settings.externalArchivesPath)
    }

    LaunchedEffect(cacheHygieneRevision) {
        cacheSizeBytes = container.storageTree.calculateCacheSizeBytes()
        storageBreakdown = container.cacheHygieneManager.computeBreakdown()
    }

    LaunchedEffect(Unit) {
        crashLogText = withContext(Dispatchers.IO) {
            CrashCaptureStore.readLastCrashLog(PlatformPaths.appSupportDir)
        }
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

    val isTabActive = LocalTabActive.current
    val shellBridge = LocalShellOverlayBridge.current
    val reduceMotion = LocalReduceMotion.current
    val activeCategory by viewModel.activeSettingsCategory.collectAsState()
    val settingsScrollCommand by viewModel.settingsScrollCommand.collectAsState()
    val settingsPushSequence by viewModel.settingsPushSequence.collectAsState()
    val settingsPopToRootNonce by viewModel.settingsPopToRootNonce.collectAsState()
    val settingsInstantResetNonce by viewModel.settingsInstantResetNonce.collectAsState()
    val rootListState = remember(viewModel) {
        LazyListState(
            firstVisibleItemIndex = viewModel.settingsScrollTracker.currentIndex,
            firstVisibleItemScrollOffset = viewModel.settingsScrollTracker.currentOffset
        )
    }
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
    val activeTracker = activeCategory?.let { viewModel.settingsCategoryScrollTracker(it.id) } ?: viewModel.settingsScrollTracker

    LaunchedEffect(rootListState, viewModel) {
        snapshotFlow {
            val info = rootListState.layoutInfo
            Triple(
                rootListState.firstVisibleItemIndex,
                rootListState.firstVisibleItemScrollOffset,
                rootListState.canScrollForward
            ) to Triple(
                info.totalItemsCount,
                info.visibleItemsInfo.size,
                rootListState.isScrollInProgress
            )
        }.distinctUntilChanged().collect { (pos, meta) ->
            val info = rootListState.layoutInfo
            viewModel.settingsScrollTracker.updatePosition(
                index = pos.first,
                offset = pos.second,
                totalItems = meta.first,
                visibleItems = meta.second,
                firstItemSizePx = info.visibleItemsInfo.firstOrNull()?.size ?: 0,
                averageItemSizePx = if (info.visibleItemsInfo.isNotEmpty()) {
                    info.visibleItemsInfo.sumOf { it.size } / info.visibleItemsInfo.size
                } else 0,
                viewportSizePx = info.viewportSize.height,
                itemsPerRow = 1,
                canScrollForward = pos.third,
                beforeContentPaddingPx = info.beforeContentPadding,
                afterContentPaddingPx = info.afterContentPadding,
                isScrollInProgress = meta.third
            )
        }
    }

    LaunchedEffect(settingsInstantResetNonce) {
        if (settingsInstantResetNonce > 0) {
            rootListState.stopScroll(MutatePriority.UserInput)
            rootListState.scrollToItem(0, 0)
            categoryListStates.values.forEach { st ->
                st.stopScroll(MutatePriority.UserInput)
                st.scrollToItem(0, 0)
            }
        }
    }

    LaunchedEffect(settingsPopToRootNonce) {
        if (settingsPopToRootNonce > 0L) {
            rootListState.stopScroll(MutatePriority.UserInput)
            if (reduceMotion) {
                rootListState.scrollToItem(0, 0)
            } else {
                rootListState.animateScrollToItem(0, 0)
            }
            viewModel.settingsScrollTracker.updatePosition(0, 0)
        }
    }

    LaunchedEffect(settingsPushSequence, activeCategory) {
        val cat = activeCategory ?: return@LaunchedEffect
        if (viewModel.consumeSettingsPushResetIfNew(settingsPushSequence)) {
            val st = categoryListStates[cat] ?: return@LaunchedEffect
            st.stopScroll(MutatePriority.UserInput)
            st.scrollToItem(0, 0)
            viewModel.settingsCategoryScrollTracker(cat.id).updatePosition(0, 0)
        }
    }

    LaunchedEffect(settingsScrollCommand.nonce) {
        if (!activeTracker.isPending(settingsScrollCommand)) return@LaunchedEffect
        activeListState.stopScroll(MutatePriority.UserInput)
        if (settingsScrollCommand.mode == com.kana.meta.core.policy.ScrollTopDispatchMode.SNAP || reduceMotion) {
            activeListState.scrollToItem(0, 0)
        } else {
            activeListState.animateScrollToItem(0, 0)
        }
        activeTracker.updatePosition(0, 0, totalItems = activeListState.layoutInfo.totalItemsCount)
        activeTracker.markConsumed(settingsScrollCommand.nonce)
    }

    val bottomPadding = rememberMainShellBottomPadding(extra = FloatingPagerListClearance)

    @Composable
    fun RenderSettingsSections(filterCategory: LucianSettingsCategory?, isSearchMode: Boolean) {
        fun showSec(cat: LucianSettingsCategory, prefix: String): Boolean {
            return if (isSearchMode) sectionMatches(prefix) else filterCategory == cat
        }
        val listState = if (isSearchMode || filterCategory == null) {
            rootListState
        } else {
            categoryListStates[filterCategory] ?: rootListState
        }
        if (!isSearchMode && filterCategory != null) {
            val catTracker = viewModel.settingsCategoryScrollTracker(filterCategory.id)
            LaunchedEffect(listState, catTracker) {
                snapshotFlow {
                    val info = listState.layoutInfo
                    Triple(
                        listState.firstVisibleItemIndex,
                        listState.firstVisibleItemScrollOffset,
                        listState.canScrollForward
                    ) to Triple(
                        info.totalItemsCount,
                        info.visibleItemsInfo.size,
                        listState.isScrollInProgress
                    )
                }.distinctUntilChanged().collect { (pos, meta) ->
                    val info = listState.layoutInfo
                    catTracker.updatePosition(
                        index = pos.first,
                        offset = pos.second,
                        totalItems = meta.first,
                        visibleItems = meta.second,
                        firstItemSizePx = info.visibleItemsInfo.firstOrNull()?.size ?: 0,
                        averageItemSizePx = if (info.visibleItemsInfo.isNotEmpty()) {
                            info.visibleItemsInfo.sumOf { it.size } / info.visibleItemsInfo.size
                        } else 0,
                        viewportSizePx = info.viewportSize.height,
                        itemsPerRow = 1,
                        canScrollForward = pos.third,
                        beforeContentPaddingPx = info.beforeContentPadding,
                        afterContentPaddingPx = info.afterContentPadding,
                        isScrollInProgress = meta.third
                    )
                }
            }
            DisposableEffect(listState, catTracker) {
                onDispose {
                    catTracker.updatePosition(
                        index = listState.firstVisibleItemIndex,
                        offset = listState.firstVisibleItemScrollOffset,
                        totalItems = listState.layoutInfo.totalItemsCount,
                        isScrollInProgress = false
                    )
                }
            }
        }
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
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
            if (isSearchMode && sectionMatches("Account")) {
                item(key = "sec_account") {
                    SettingsSectionCard(title = "Account & Sync") {
                        LucianAccountHeaderCard(
                            isSignedIn = account.isSignedIn,
                            hasValidApiKey = account.hasValidApiKey,
                            username = account.identity?.username,
                            avatarUrl = account.identity?.avatarUrl,
                            onOpenProfile = {
                                val identity = account.identity
                                if (identity != null && identity.id > 0) {
                                    val slug = identity.slug.ifBlank { identity.username }
                                    onOpenUserProfile(identity.id, slug, identity.username)
                                } else {
                                    onOpenLogin()
                                }
                            },
                            onSyncFavorites = { viewModel.triggerFavoriteTwoWaySync() },
                            onOpenApiKey = onOpenApiKey,
                            onSignOut = { showLogoutConfirm = true },
                            onOpenLogin = onOpenLogin,
                            onOpenRegister = onOpenRegister,
                            isHostInteractive = !searchOpen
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

            if (isSearchMode && sectionMatches("Library")) {
                item(key = "sec_library") {
                    SettingsSectionCard(title = "Library & Discovery") {
                        SettingsActionRow(
                            iconRes = Res.drawable.ic_hashtag,
                            title = "Manage Tags",
                            subtitle = "Include, avoid, and inspect all tag categories",
                            onClick = onOpenManageTags
                        )
                        SettingsDivider()
                        SettingsActionRow(
                            iconRes = Res.drawable.ic_meta_status_shelf,
                            title = "Status Viewer",
                            subtitle = "Browse galleries grouped by reading status",
                            onClick = onOpenStatusViewer
                        )
                        SettingsDivider()
                        SettingsActionRow(
                            iconRes = Res.drawable.ic_mode_edit,
                            title = "Manage Statuses",
                            subtitle = "Create, recolor, rename, or remove reading statuses",
                            onClick = onOpenStatusManager
                        )
                        SettingsDivider()
                        SettingsActionRow(
                            iconRes = Res.drawable.ic_access_time,
                            title = "Reading History",
                            subtitle = "View recently opened galleries and random rolls",
                            onClick = onOpenHistory
                        )
                        SettingsDivider()
                        SettingsActionRow(
                            iconRes = Res.drawable.ic_view_3,
                            title = "Reading Insights",
                            subtitle = "Local streaks, active reading time & top favorite tags",
                            onClick = onOpenReadingInsights
                        )
                    }
                }
            }

            if (showSec(LucianSettingsCategory.BROWSING, "Browsing")) {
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
                            title = "Remember Last Active Tab on Launch",
                            subtitle = "Re-open Home, Favorites, Downloaded, or Settings on launch",
                            checked = settings.rememberLastTabOnLaunch,
                            onCheckedChange = { container.settingsStore.setRememberLastTabOnLaunch(it) }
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
                        SettingsSubheading("Favorite Tag Limit")
                        FluentSlider(
                            value = settings.favoriteTagLimit.toFloat(),
                            onValueChange = { container.settingsStore.setFavoriteTagLimit(it.roundToInt()) },
                            valueRange = 0f..30f,
                            valueLabel = "${settings.favoriteTagLimit}"
                        )
                        SettingsDivider()
                        SettingsToggleRow(
                            title = "Record Gallery Detail Views in History",
                            subtitle = "Log galleries when opening Gallery Detail (when off, only Reader opens are recorded)",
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
                            iconRes = Res.drawable.ic_view_2,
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

            if (showSec(LucianSettingsCategory.APPEARANCE, "Reader")) {
                item(key = "sec_appearance") {
                    SettingsSectionCard(title = "Appearance & Theme") {
                        SettingsSubheading("Appearance")
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(
                                ThemeMode.LIGHT to "Light",
                                ThemeMode.DARK to "Dark",
                                ThemeMode.AMOLED to "True OLED Black"
                            ).forEach { (mode, label) ->
                                FluentChip(
                                    label = label,
                                    selected = settings.themeMode == mode,
                                    onClick = { container.settingsStore.setThemeMode(mode) },
                                    onClickWithCenterInRoot = { center ->
                                        if (themeRevealController != null) {
                                            themeRevealController.requestThemeChange(mode, center)
                                        } else {
                                            container.settingsStore.setThemeMode(mode)
                                        }
                                    }
                                )
                            }
                        }
                        SettingsDivider()
                        SettingsToggleRow(
                            title = "Reduce Motion",
                            subtitle = "Minimize transitions, shared covers, and continuous idle animations",
                            checked = settings.reduceMotion,
                            onCheckedChange = { container.settingsStore.setReduceMotion(it) }
                        )
                        SettingsDivider()
                        SettingsSubheading("App Font & Typography")
                        LiveTypographyPreviewCard(fontState = fontState)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(
                                AppFontChoice.DEFAULT,
                                AppFontChoice.SERIF,
                                AppFontChoice.MONOSPACE
                            ).forEach { choice ->
                                FluentChip(
                                    label = choice.displayLabel,
                                    selected = fontState.choice == choice,
                                    onClick = { container.fontStore.selectChoice(choice) }
                                )
                            }
                            if (fontState.hasCustomFile) {
                                FluentChip(
                                    label = fontState.customFontName.ifBlank { AppFontChoice.CUSTOM.displayLabel },
                                    selected = fontState.choice == AppFontChoice.CUSTOM,
                                    onClick = { container.fontStore.selectChoice(AppFontChoice.CUSTOM) }
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = {
                                    PlatformCustomFontLoader.presentFontImportPicker { picked, originalName ->
                                        if (picked == null) return@presentFontImportPicker
                                        scope.launch {
                                            val result = container.fontStore.importCustomFontFromPath(picked, originalName)
                                            runCatching { PlatformFs.fileSystem.delete(picked, mustExist = false) }
                                            result.onSuccess { label ->
                                                viewModel.showToast("Custom font applied: $label")
                                            }.onFailure { err ->
                                                viewModel.showToast(err.message ?: "Unable to import custom font")
                                            }
                                        }
                                    }
                                },
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text("Import .ttf / .otf")
                            }
                            if (fontState.hasCustomFile) {
                                TextButton(
                                    onClick = {
                                        scope.launch {
                                            container.fontStore.resetToDefault()
                                            viewModel.showToast("Font reset to system default")
                                        }
                                    }
                                ) {
                                    Text("Reset Font", color = fluent.textSecondary)
                                }
                            }
                        }
                    }
                }
            }

            if (showSec(LucianSettingsCategory.READER, "Reader")) {
                item(key = "sec_reader") {
                    SettingsSectionCard(title = "Reader & Display") {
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
                            listOf(1, 2, 3, 4).forEach { cols ->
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
                        SettingsToggleRow(
                            title = "Edge Tap Navigation",
                            subtitle = "Tap edges in reader to turn pages",
                            checked = settings.edgeTapZones,
                            onCheckedChange = { container.settingsStore.setEdgeTapZones(it) }
                        )
                        SettingsDivider()
                        SettingsSubheading("Reader Tap Zone Layout")
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(
                                ReaderTapZoneLayout.RIGHT_AND_LEFT to "Right & Left",
                                ReaderTapZoneLayout.L_SHAPED to "L-Shaped",
                                ReaderTapZoneLayout.KINDLE to "Kindle",
                                ReaderTapZoneLayout.EDGE to "Edges",
                                ReaderTapZoneLayout.DISABLED to "Disabled"
                            ).forEach { (layout, label) ->
                                FluentChip(
                                    label = label,
                                    selected = settings.readerTapZoneLayout == layout,
                                    onClick = { container.settingsStore.setReaderTapZoneLayout(layout) }
                                )
                            }
                        }
                        SettingsDivider()
                        SettingsSubheading("Invert Tap Zones")
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(
                                ReaderTapInvertMode.NONE to "Normal",
                                ReaderTapInvertMode.HORIZONTAL to "Flip X",
                                ReaderTapInvertMode.VERTICAL to "Flip Y",
                                ReaderTapInvertMode.BOTH to "Flip Both"
                            ).forEach { (invert, label) ->
                                FluentChip(
                                    label = label,
                                    selected = settings.readerTapInvertMode == invert,
                                    onClick = { container.settingsStore.setReaderTapInvertMode(invert) }
                                )
                            }
                        }
                        SettingsDivider()
                        SettingsToggleRow(
                            title = "Tap-to-Pan When Zoomed",
                            subtitle = "Tap navigation edges while zoomed in to pan smoothly across the page",
                            checked = settings.readerNavigateToPan,
                            onCheckedChange = { container.settingsStore.setReaderNavigateToPan(it) }
                        )
                        SettingsDivider()
                        SettingsToggleRow(
                            title = "Left-Handed Reader Controls",
                            subtitle = "Anchor reader corner readout pill and page steppers on the left side",
                            checked = settings.readerLeftHandedControls,
                            onCheckedChange = { container.settingsStore.setReaderLeftHandedControls(it) }
                        )
                        SettingsDivider()
                        SettingsToggleRow(
                            title = "Confirm Back Press to Exit",
                            subtitle = "Require a second back gesture within 1.8s before closing the reader",
                            checked = settings.readerConfirmExitOnBack,
                            onCheckedChange = { container.settingsStore.setReaderConfirmExitOnBack(it) }
                        )
                        SettingsDivider()
                        SettingsSubheading("Double Spreads & Wide Gutter Split")
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ReaderSpreadMode.entries.forEach { mode ->
                                FluentChip(
                                    label = mode.displayLabel,
                                    selected = settings.readerSpreadMode == mode,
                                    onClick = { container.settingsStore.setReaderSpreadMode(mode) }
                                )
                            }
                        }
                        if (settings.readerSpreadMode == ReaderSpreadMode.DOUBLE ||
                            settings.readerSpreadMode == ReaderSpreadMode.AUTOMATIC
                        ) {
                            SettingsDivider()
                            SettingsToggleRow(
                                title = "Keep Page 1 Solo (1 | 2-3 Cover Shift)",
                                subtitle = "Display cover page 1 alone before pairing double spreads",
                                checked = settings.readerSpreadCoverSingle,
                                onCheckedChange = { container.settingsStore.setReaderSpreadCoverSingle(it) }
                            )
                        }
                        SettingsDivider()
                        SettingsToggleRow(
                            title = "Auto-Crop Blank Borders",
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
                            imageLoader = container.imageLoader,
                            onApplyDisplayParams = { nextDisplay ->
                                container.settingsStore.applyReaderDisplayStudio(nextDisplay)
                                container.statusFeedback.show("Applied display studio settings")
                            }
                        )
                        SettingsDivider()
                        SettingsToggleRow(
                            title = "Single-Column Gallery Zoom",
                            subtitle = "Allow zooming directly when Gallery Detail uses 1 column",
                            checked = settings.zoomOneColumn,
                            onCheckedChange = { container.settingsStore.setZoomOneColumn(it) }
                        )
                        SettingsDivider()
                        SettingsToggleRow(
                            title = "Keep Screen On in Reader",
                            subtitle = "Disable iOS idle display sleep while reading",
                            checked = settings.disableLock,
                            onCheckedChange = { container.settingsStore.setDisableLock(it) }
                        )
                    }
                }
            }

            if (showSec(LucianSettingsCategory.STORAGE, "Storage")) {
                item(key = "sec_storage") {
                    SettingsSectionCard(title = "Storage, Files & Backups") {
                        SettingsSubheading("iOS Files App Library Location")
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            color = fluent.surfaceElevated,
                            border = BorderStroke(1.dp, fluent.border)
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "On My iPhone → Meta → NClientV3/Download/",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = fluent.textPrimary
                                )
                                Text(
                                    text = "Copy existing Meta Android or NClientV3 folders here via the Apple Files app or Finder with zero re-downloading.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = fluent.textSecondary
                                )
                            }
                        }
                        SettingsDivider()
                        SettingsSubheading("Default Download Format")
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            GalleryDownloadFormat.entries.forEach { fmt ->
                                FluentChip(
                                    label = fmt.label,
                                    selected = settings.downloadFormat == fmt,
                                    onClick = { container.settingsStore.setDownloadFormat(fmt) }
                                )
                            }
                        }
                        SettingsDivider()
                        SettingsSubheading("Saved Page Image Destination")
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FluentChip(
                                label = "Photos Library",
                                selected = settings.savedImageMode == SavedImageConfig.Destination.PUBLIC_GALLERY,
                                onClick = {
                                    container.settingsStore.setSavedImageDestination(
                                        SavedImageConfig.Destination.PUBLIC_GALLERY
                                    )
                                }
                            )
                            FluentChip(
                                label = "Files App (NClientV3/Screen)",
                                selected = settings.savedImageMode != SavedImageConfig.Destination.PUBLIC_GALLERY,
                                onClick = {
                                    container.settingsStore.setSavedImageDestination(
                                        SavedImageConfig.Destination.APP_PRIVATE
                                    )
                                }
                            )
                        }
                        SettingsDivider()
                        SettingsSubheading("Managed Storage Footprint")
                        val freeDiskBytes = remember(storageBreakdown) {
                            PlatformFs.availableDiskSpaceBytes(PlatformPaths.documentsDir)
                        }
                        val totalDiskBytes = remember(storageBreakdown) {
                            PlatformFs.totalDiskSpaceBytes(PlatformPaths.documentsDir)
                        }
                        LucianStorageMeterCard(
                            breakdown = storageBreakdown,
                            freeDeviceBytes = freeDiskBytes,
                            totalDeviceBytes = totalDiskBytes,
                            onOpenFreeUpSpace = { showFreeUpSpaceSheet = true },
                            onClearImageCache = { showClearCacheConfirm = true }
                        )
                        StorageBreakdownCard(
                            breakdown = storageBreakdown,
                            onSweepTempAndOrphans = {
                                scope.launch {
                                    val report = container.cacheHygieneManager.sweepAllTempAndOrphansNow()
                                    cacheSizeBytes = container.storageTree.calculateCacheSizeBytes()
                                    storageBreakdown = container.cacheHygieneManager.computeBreakdown()
                                    viewModel.showToast(
                                        if (report.deletedFileCount > 0) {
                                            "Swept ${report.deletedFileCount} temp files (${FormattingUtils.formatByteSize(report.reclaimedBytes)})"
                                        } else {
                                            "No stale temporary files found"
                                        }
                                    )
                                }
                            },
                            onClearApiCacheOnly = {
                                scope.launch {
                                    container.apiCache.clearAll()
                                    cacheSizeBytes = container.storageTree.calculateCacheSizeBytes()
                                    storageBreakdown = container.cacheHygieneManager.computeBreakdown()
                                    viewModel.showToast("API metadata cache cleared")
                                }
                            }
                        )
                        SettingsDivider()
                        SettingsSubheading("Automatic Cache Hygiene")
                        val fontScale = LocalDensity.current.fontScale
                        val ttlSegments = remember {
                            ImageCacheTtlOption.entries.map { option ->
                                FluentTabSegment(key = option.name, label = option.label)
                            }
                        }
                        Text(
                            text = "Auto-Clear Image Cache After",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = fluent.textSecondary
                        )
                        FluentSegmentedTabPill(
                            segments = ttlSegments,
                            selectedIndex = ImageCacheTtlOption.entries.indexOf(settings.imageCacheTtlOption).coerceAtLeast(0),
                            onSelectIndex = { idx ->
                                val option = ImageCacheTtlOption.entries[idx]
                                container.settingsStore.setImageCacheTtlOption(option)
                                container.syncCacheHygieneSchedule()
                                viewModel.showToast("Image cache auto-clear: ${option.label}")
                            },
                            scrollable = true
                        )
                        val maxSizeSegments = remember {
                            MaxImageCacheSizeOption.entries.map { option ->
                                FluentTabSegment(key = option.name, label = option.label)
                            }
                        }
                        Text(
                            text = "Max Image Cache Size",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = fluent.textSecondary
                        )
                        FluentSegmentedTabPill(
                            segments = maxSizeSegments,
                            selectedIndex = MaxImageCacheSizeOption.entries.indexOf(settings.maxImageCacheSizeOption).coerceAtLeast(0),
                            onSelectIndex = { idx ->
                                val option = MaxImageCacheSizeOption.entries[idx]
                                container.settingsStore.setMaxImageCacheSizeOption(option)
                                container.sweepExpiredCachesAsync(force = true)
                                viewModel.showToast("Max image cache: ${option.label}")
                            },
                            scrollable = true
                        )
                        Text(
                            text = "Keeps active reading chapters warm while safely clearing idle preloaded pages on startup, resume, backgrounding, and every 2 hours.",
                            style = MaterialTheme.typography.labelSmall,
                            color = fluent.textTertiary
                        )
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    val report = container.sweepExpiredCachesNow()
                                    cacheSizeBytes = container.storageTree.calculateCacheSizeBytes()
                                    storageBreakdown = container.cacheHygieneManager.computeBreakdown()
                                    viewModel.showToast(
                                        if (report.deletedFileCount > 0 || report.reclaimedBytes > 0L) {
                                            "Swept ${report.deletedFileCount} expired entries (${FormattingUtils.formatByteSize(report.reclaimedBytes)})"
                                        } else {
                                            "Cache is already clean"
                                        }
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Run Hygiene Sweep Now")
                        }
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
                                        PlatformExternalFolderAccess.releaseActiveFolderAccess()
                                        container.settingsStore.setExternalArchivesPath("")
                                        container.localLibraryIndex.onSavePathChanged()
                                        viewModel.loadDownloaded(forceRescan = true)
                                        viewModel.showToast("External archives folder cleared")
                                    } else if (PlatformFs.isReadableDirectory(trimmed)) {
                                        container.settingsStore.setExternalArchivesPath(trimmed)
                                        container.localLibraryIndex.onSavePathChanged()
                                        viewModel.loadDownloaded(forceRescan = true)
                                        viewModel.showToast("External archives folder linked")
                                    } else {
                                        viewModel.showToast("Folder not readable. Pick via Files or check path.")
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
                        if (PlatformPaths.isIos) {
                            OutlinedButton(
                                onClick = {
                                    PlatformExternalFolderAccess.presentFolderPicker { pickedPath, bookmarkB64 ->
                                        if (!pickedPath.isNullOrBlank()) {
                                            container.settingsStore.setExternalArchivesFolder(
                                                pickedPath,
                                                bookmarkB64.orEmpty()
                                            )
                                            container.localLibraryIndex.onSavePathChanged()
                                            viewModel.loadDownloaded(forceRescan = true)
                                            viewModel.showToast("External archives folder linked")
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text("Choose Folder in Files App (.cbz / .zip / .pdf)")
                            }
                        }
                        SettingsDivider()
                        SettingsSubheading("Offline Library Diagnostics")
                        val scannedDownloadDirs = remember(settings.savePath) {
                            container.storageTree.resolveDownloadDirs().map { it.toString() }
                        }
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            color = fluent.sunken,
                            border = BorderStroke(1.dp, fluent.border)
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "Bundle: ${PlatformPaths.bundleId} · ${offlineGalleryIds.size} offline galleries indexed",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = fluent.textPrimary
                                )
                                Text(
                                    text = "Write folder: ${container.storageTree.downloadFolder}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = fluent.textSecondary
                                )
                                Text(
                                    text = "Scanned download folders:\n${scannedDownloadDirs.joinToString("\n")}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = fluent.textTertiary
                                )
                            }
                        }
                        SettingsActionRow(
                            iconRes = Res.drawable.ic_refresh,
                            title = "Rescan Offline Library",
                            subtitle = "Rebuild global offline index across all iOS Files roots",
                            onClick = {
                                scope.launch {
                                    container.storageTree.invalidateDirectoryCache()
                                    val rebuilt = container.localLibraryIndex.rescanNow()
                                    viewModel.loadDownloaded(forceRescan = true)
                                    viewModel.showToast("Indexed ${rebuilt.size} offline galleries")
                                }
                            }
                        )
                        SettingsDivider()
                        SettingsActionRow(
                            iconRes = Res.drawable.ic_archive,
                            title = "Backup & Restore (ZIP)",
                            subtitle = "100% compatible with Meta Android and NClientV3 backups",
                            onClick = {
                                scope.launch {
                                    localBackups = container.backupManager.listLocalBackups()
                                    showBackupSheet = true
                                }
                            }
                        )
                        SettingsDivider()
                        SettingsActionRow(
                            iconRes = Res.drawable.ic_delete,
                            title = "Clear Image & API Cache",
                            subtitle = "Current cache: ${FormattingUtils.formatByteSize(cacheSizeBytes)} (downloads & updates untouched)",
                            onClick = { showClearCacheConfirm = true }
                        )
                        SettingsDivider()
                        SettingsActionRow(
                            iconRes = Res.drawable.ic_delete,
                            title = "Clear WebView & Session Cookies",
                            subtitle = "Reset Cloudflare clearance and browser cookies",
                            onClick = { showClearCookiesConfirm = true }
                        )
                    }
                }
            }

            if (showSec(LucianSettingsCategory.NETWORK, "Data Usage") || (isSearchMode && sectionMatches("Network"))) {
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
                                        userAgent = PlatformUserAgent.current(),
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
                                painter = painterResource(Res.drawable.ic_keyboard_arrow_right),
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
                                                        userAgent = PlatformUserAgent.current()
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
                        SettingsActionRow(
                            iconRes = Res.drawable.ic_sync,
                            title = "Refresh Tag Database",
                            subtitle = if (settings.lastTagsVersion <= 0) {
                                "Not synced yet"
                            } else {
                                "Sync latest tags index (v${settings.lastTagsVersion})"
                            },
                            onClick = {
                                container.tagsRefreshScheduler.schedule(force = true)
                                viewModel.showToast("Tag database refresh started")
                            }
                        )
                    }
                }
            }

            if (showSec(LucianSettingsCategory.PRIVACY, "Security")) {
                item(key = "sec_security") {
                    SettingsSectionCard(title = "Security & Privacy") {
                        SettingsToggleRow(
                            title = "Incognito Session (RAM-Only)",
                            subtitle = "Pause reading history, search history, random rolls, and insights until app close",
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
                            title = "Face ID / Touch ID / Passcode Lock",
                            subtitle = "Require iOS authentication whenever Meta opens",
                            checked = settings.hasCredentialsLock,
                            onCheckedChange = { enabled ->
                                if (enabled && !PlatformBiometricAuthenticator.isAvailable()) {
                                    viewModel.showToast("Set up Face ID, Touch ID, or an iOS passcode in system Settings first")
                                } else {
                                    container.settingsStore.setHasCredentialsLock(enabled)
                                }
                            }
                        )
                        if (settings.hasCredentialsLock) {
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
                                subtitle = "Require sliding the lock track before prompting Face ID, Touch ID, or device passcode",
                                checked = settings.slideToUnlockEnabled,
                                onCheckedChange = { container.settingsStore.setSlideToUnlockEnabled(it) }
                            )
                        }
                        SettingsDivider()
                        SettingsToggleRow(
                            title = "Hide in App Switcher",
                            subtitle = if (settings.isCalculatorDisguiseActive) {
                                "Automatically active while Calculator disguise is enabled (also masks notifications)"
                            } else {
                                "Cover Meta with an opaque privacy veil in iOS multitasking"
                            },
                            checked = settings.hideMultitasking || settings.isCalculatorDisguiseActive,
                            onCheckedChange = { container.settingsStore.setHideMultitasking(it) }
                        )
                        SettingsDivider()
                        SettingsSubheading("App Icon Theme")
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            LauncherIconPreset.entries.forEach { preset ->
                                val selected = settings.launcherIconPreset == preset
                                val swatchColor = when (preset) {
                                    LauncherIconPreset.DEFAULT -> fluent.accent
                                    LauncherIconPreset.OLED -> Color(0xFF0A0A0D)
                                    LauncherIconPreset.CRIMSON -> Color(0xFFDC2626)
                                    LauncherIconPreset.COBALT -> Color(0xFF2563EB)
                                    LauncherIconPreset.PAPER -> Color(0xFFF5ECE0)
                                    LauncherIconPreset.CALCULATOR -> Color(0xFF23272E)
                                }
                                Surface(
                                    onClick = {
                                        if (!PlatformAppIconController.supportsAlternateIcons()) {
                                            viewModel.showToast("Alternate app icons are not supported on this device")
                                        } else {
                                            PlatformAppIconController.setAppIconPreset(preset) { ok, err ->
                                                if (ok) {
                                                    container.settingsStore.setLauncherIconPreset(preset)
                                                    viewModel.showToast("App icon updated: ${preset.displayLabel}")
                                                } else {
                                                    viewModel.showToast(err ?: "Unable to switch app icon")
                                                }
                                            }
                                        }
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (selected) fluent.accentContainer else fluent.surface,
                                    border = BorderStroke(
                                        width = if (selected) 1.5.dp else 1.dp,
                                        color = if (selected) fluent.accent else fluent.border
                                    )
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(14.dp)
                                                .clip(CircleShape)
                                                .background(swatchColor)
                                                .border(0.75.dp, fluent.borderStrong, CircleShape)
                                        )
                                        Text(
                                            text = preset.displayLabel,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (selected) fluent.accent else fluent.textPrimary
                                        )
                                    }
                                }
                            }
                        }
                        SettingsDivider()
                        SettingsToggleRow(
                            title = "Calculator App Icon Disguise",
                            subtitle = "Switch icon to Calculator and mask multitasking & notifications",
                            checked = settings.isCalculatorDisguiseActive,
                            onCheckedChange = { enabled ->
                                if (!PlatformAppIconController.supportsAlternateIcons()) {
                                    viewModel.showToast("Alternate app icons are not supported on this device")
                                } else {
                                    val target = if (enabled) LauncherIconPreset.CALCULATOR else LauncherIconPreset.DEFAULT
                                    PlatformAppIconController.setAppIconPreset(target) { ok, err ->
                                        if (ok) {
                                            container.settingsStore.setFakeCalculatorIcon(enabled)
                                            viewModel.showToast(
                                                if (enabled) "Calculator disguise enabled" else "Meta icon restored"
                                            )
                                        } else {
                                            viewModel.showToast(err ?: "Unable to switch app icon")
                                        }
                                    }
                                }
                            }
                        )
                    }
                }
            }

            if (showSec(LucianSettingsCategory.BACKUP_ABOUT, "App") || (isSearchMode && sectionMatches("Setup"))) {
                item(key = "sec_about") {
                    SettingsSectionCard(title = "App & About") {
                        SettingsSubheading("App Language")
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val normalizedLocale = settings.appLanguageTag.trim().lowercase()
                            val isSystemDefaultLocale = normalizedLocale.isEmpty() ||
                                normalizedLocale == "default_value" ||
                                normalizedLocale == "system" ||
                                normalizedLocale == "sys"
                            AppLocaleChoices.forEach { (tag, label) ->
                                val selected = if (tag.isEmpty()) {
                                    isSystemDefaultLocale
                                } else {
                                    settings.appLanguageTag.equals(tag, ignoreCase = true)
                                }
                                FluentChip(
                                    label = label,
                                    selected = selected,
                                    onClick = {
                                        container.settingsStore.setAppLanguageTag(tag)
                                        PlatformAppLocale.applyLanguageCode(tag)
                                        viewModel.showToast("Language preference saved (restart app to apply)")
                                    }
                                )
                            }
                        }
                        SettingsDivider()
                        OtaUpdateSettingsRow(
                            container = container,
                            currentDisplayVersion = currentVersionLabel,
                            onStatusMessage = { msg -> viewModel.showToast(msg) }
                        )
                        SettingsToggleRow(
                            title = "Check for Updates on Startup",
                            subtitle = "Automatically check iOS release manifest when Meta opens",
                            checked = settings.checkUpdateOnStartup,
                            onCheckedChange = { container.settingsStore.setCheckUpdateOnStartup(it) }
                        )
                        SettingsToggleRow(
                            title = "Beta Updates (Pre-releases)",
                            subtitle = "Include beta iOS builds published from branch ios",
                            checked = settings.receiveBetaUpdates,
                            onCheckedChange = { container.settingsStore.setReceiveBetaUpdates(it) }
                        )
                        SettingsDivider()
                        SettingsActionRow(
                            iconRes = Res.drawable.ic_help,
                            title = "Re-run Setup Wizard",
                            subtitle = "Configure login, sort, language, tags, theme, and reader defaults",
                            onClick = onOpenOnboarding
                        )
                        SettingsDivider()
                        SettingsActionRow(
                            iconRes = Res.drawable.ic_content_copy,
                            title = "Copy Diagnostic Info",
                            subtitle = "Copy version, theme, storage root, and engine diagnostics",
                            onClick = {
                                val report = buildString {
                                    appendLine("Meta ${AppBuildInfo.PLATFORM_NAME} $currentVersionLabel [${AppBuildInfo.APPLICATION_ID}]")
                                    appendLine("Commit: ${AppBuildInfo.GIT_COMMIT_SHA} (${AppBuildInfo.GIT_COMMIT_FULL_SHA})")
                                    appendLine("Theme: ${settings.themeMode.name}, ReadingMode: ${settings.readingMode.name}, RTL: ${settings.useRtl}")
                                    appendLine("Font: ${fontState.choice.prefKey}, ReduceMotion: ${settings.reduceMotion}")
                                    appendLine("DefaultSort: ${settings.defaultSortType.prefValue}, FeedLang: ${settings.feedLanguage.name}")
                                    appendLine("StorageRoot: ${container.storageTree.mainFolder}")
                                    appendLine("WriteDownloadDir: ${container.storageTree.downloadFolder}")
                                    appendLine("OfflineGalleriesIndexed: ${offlineGalleryIds.size}")
                                    appendLine("ScannedDownloadDirs: ${container.storageTree.resolveDownloadDirs().joinToString(" | ")}")
                                    appendLine("CacheSize: ${FormattingUtils.formatByteSize(cacheSizeBytes)}")
                                    appendLine("Auth: signedIn=${account.isSignedIn}, apiKeyValid=${account.hasValidApiKey}")
                                    appendLine(
                                        "NetworkProtection: ispBypass=${settings.ispBypassEnabled}, " +
                                            "wifiMode=${settings.ispBypassWifiMode.storageKey}, " +
                                            "cellMode=${settings.ispBypassCellularMode.storageKey}, " +
                                            "doh=${settings.dohProvider.storageKey}, " +
                                            "customProxy=${settings.customProxyConfig.redactedSummary()}"
                                    )
                                    appendLine("NativeEngine: ${PascalEngine.engineInfo()}")
                                }
                                PlatformPhotosAndShare.copyToClipboard(report)
                                viewModel.showToast("Diagnostic info copied to clipboard")
                            }
                        )
                        if (!crashLogText.isNullOrBlank()) {
                            SettingsDivider()
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(10.dp),
                                color = fluent.sunken,
                                border = BorderStroke(1.dp, fluent.border)
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "Last Crash Log",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = fluent.textPrimary
                                    )
                                    Text(
                                        text = crashLogText.orEmpty().lineSequence().take(4).joinToString("\n"),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = fluent.textSecondary,
                                        maxLines = 4,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(
                                            onClick = {
                                                PlatformPhotosAndShare.copyToClipboard(crashLogText.orEmpty())
                                                viewModel.showToast("Crash log copied")
                                            },
                                            shape = RoundedCornerShape(10.dp)
                                        ) {
                                            Text("Copy Crash Log")
                                        }
                                        TextButton(
                                            onClick = {
                                                scope.launch(Dispatchers.IO) {
                                                    CrashCaptureStore.clearLastCrashLog(PlatformPaths.appSupportDir)
                                                }
                                                crashLogText = null
                                                viewModel.showToast("Crash log cleared")
                                            }
                                        ) {
                                            Text("Clear", color = fluent.textSecondary)
                                        }
                                    }
                                }
                            }
                        }
                        SettingsDivider()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Native Engine",
                                style = MaterialTheme.typography.bodyMedium,
                                color = fluent.textSecondary
                            )
                            Text(
                                text = PascalEngine.engineInfo(),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                color = fluent.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(start = 12.dp)
                            )
                        }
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
                                text = currentVersionLabel,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.textPrimary
                            )
                        }
                    }
                }
            }
        }
    }

    @Composable
    fun SettingsRootMenu() {
        LazyColumn(
            state = rootListState,
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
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
            item(key = "root_account") {
                SettingsSectionCard(title = "Account & Sync") {
                    LucianAccountHeaderCard(
                        isSignedIn = account.isSignedIn,
                        hasValidApiKey = account.hasValidApiKey,
                        username = account.identity?.username,
                        avatarUrl = account.identity?.avatarUrl,
                        onOpenProfile = {
                            val identity = account.identity
                            if (identity != null && identity.id > 0) {
                                val slug = identity.slug.ifBlank { identity.username }
                                onOpenUserProfile(identity.id, slug, identity.username)
                            } else {
                                onOpenLogin()
                            }
                        },
                        onSyncFavorites = { viewModel.triggerFavoriteTwoWaySync() },
                        onOpenApiKey = onOpenApiKey,
                        onSignOut = { showLogoutConfirm = true },
                        onOpenLogin = onOpenLogin,
                        onOpenRegister = onOpenRegister,
                        isHostInteractive = !searchOpen && activeCategory == null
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

            item(key = "root_library_shortcuts") {
                SettingsSectionCard(title = "Library & Shortcuts") {
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val stackShortcuts = LocalDensity.current.fontScale >= 1.35f && maxWidth < 360.dp
                        if (stackShortcuts) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                SettingsShortcutTile(
                                    iconRes = Res.drawable.ic_hashtag,
                                    label = "Manage Tags",
                                    onClick = onOpenManageTags,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                SettingsShortcutTile(
                                    iconRes = Res.drawable.ic_meta_status_shelf,
                                    label = "Statuses",
                                    onClick = onOpenStatusViewer,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                SettingsShortcutTile(
                                    iconRes = Res.drawable.ic_access_time,
                                    label = "History",
                                    onClick = onOpenHistory,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                SettingsShortcutTile(
                                    iconRes = Res.drawable.ic_view_3,
                                    label = "Insights",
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
                                        iconRes = Res.drawable.ic_hashtag,
                                        label = "Manage Tags",
                                        onClick = onOpenManageTags,
                                        modifier = Modifier.weight(1f)
                                    )
                                    SettingsShortcutTile(
                                        iconRes = Res.drawable.ic_meta_status_shelf,
                                        label = "Statuses",
                                        onClick = onOpenStatusViewer,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    SettingsShortcutTile(
                                        iconRes = Res.drawable.ic_access_time,
                                        label = "History",
                                        onClick = onOpenHistory,
                                        modifier = Modifier.weight(1f)
                                    )
                                    SettingsShortcutTile(
                                        iconRes = Res.drawable.ic_view_3,
                                        label = "Insights",
                                        onClick = onOpenReadingInsights,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                    SettingsDivider()
                    SettingsActionRow(
                        iconRes = Res.drawable.ic_mode_edit,
                        title = "Manage Statuses",
                        subtitle = "Create, recolor, rename, or remove reading statuses",
                        onClick = onOpenStatusManager
                    )
                }
            }

            item(key = "root_categories") {
                SettingsSectionCard(title = "Preferences") {
                    LucianSettingsCategory.entries.forEachIndexed { idx, cat ->
                        if (idx > 0) SettingsDivider()
                        val iconRes = when (cat) {
                            LucianSettingsCategory.APPEARANCE -> Res.drawable.ic_mode_edit
                            LucianSettingsCategory.BROWSING -> Res.drawable.ic_view_2
                            LucianSettingsCategory.READER -> Res.drawable.ic_view_3
                            LucianSettingsCategory.NETWORK -> Res.drawable.ic_sync
                            LucianSettingsCategory.STORAGE -> Res.drawable.ic_archive
                            LucianSettingsCategory.PRIVACY -> Res.drawable.ic_person
                            LucianSettingsCategory.BACKUP_ABOUT -> Res.drawable.ic_help
                        }
                        SettingsActionRow(
                            iconRes = iconRes,
                            title = cat.title,
                            subtitle = cat.subtitleHint,
                            onClick = { viewModel.selectSettingsCategory(cat) }
                        )
                    }
                }
            }
        }
    }

    if (searchQuery.isNotBlank()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(fluent.canvas)
                .onGloballyPositioned { coords ->
                    if (isTabActive && coords.isAttached) {
                        shellBridge?.activeTabContentBoundsInRoot = coords.boundsInRoot()
                    }
                }
        ) {
            FluentTopBar(title = "Settings")
            FluentExpandableSection(visible = !searchOpen && searchQuery.isNotBlank()) {
                ShellActiveFilterPill(
                    query = searchQuery,
                    onEdit = onOpenSearch,
                    onClear = { viewModel.updateSettingsSearchQuery("") }
                )
            }
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                RenderSettingsSections(filterCategory = null, isSearchMode = true)
            }
        }
    } else {
        LucianSettingsPushStack(
            activeCategory = activeCategory,
            onPopCategory = { viewModel.popSettingsCategory() },
            isTabActive = isTabActive,
            modifier = Modifier.onGloballyPositioned { coords ->
                if (isTabActive && coords.isAttached) {
                    shellBridge?.activeTabContentBoundsInRoot = coords.boundsInRoot()
                }
            },
            rootContent = {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(fluent.canvas)
                ) {
                    FluentTopBar(title = "Settings")
                    FluentExpandableSection(visible = !searchOpen && searchQuery.isNotBlank()) {
                        ShellActiveFilterPill(
                            query = searchQuery,
                            onEdit = onOpenSearch,
                            onClear = { viewModel.updateSettingsSearchQuery("") }
                        )
                    }
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        SettingsRootMenu()
                    }
                }
            }
        ) { category ->
            RenderSettingsSections(filterCategory = category, isSearchMode = false)
        }
    }

    if (showBackupSheet) {
        BackupMigrationSheet(
            onDismiss = { showBackupSheet = false },
            restoreMode = selectedRestoreMode,
            onRestoreModeChange = { selectedRestoreMode = it },
            autoBackupFrequency = settings.autoBackupFrequency,
            lastAutoBackupMillis = settings.lastAutoBackupMillis,
            onUpdateAutoBackupFrequency = { freq ->
                container.settingsStore.setAutoBackupFrequency(freq)
            },
            onCreateLocalAutoBackupNow = {
                scope.launch {
                    val res = container.backupManager.createAutoBackupNow()
                    localBackups = container.backupManager.listLocalBackups()
                    viewModel.showToast(res.message)
                }
            },
            localBackups = localBackups,
            onRestoreLocalBackup = { entry, mode ->
                selectedRestoreMode = mode
                scope.launch {
                    val inspected = container.backupManager.inspectFromPath(entry.path, deleteStagedOnClose = false)
                    if (inspected.success && inspected.preview != null) {
                        pendingBackupPreview = inspected.preview
                    } else {
                        viewModel.showToast(inspected.message)
                    }
                }
            },
            onExportZip = {
                scope.launch {
                    container.storageTree.ensureDirectories()
                    val outPath = container.storageTree.backupFolder / "Meta_Backup_${AppBuildInfo.VERSION_NAME}.zip"
                    val res = container.backupManager.exportToPath(outPath)
                    localBackups = container.backupManager.listLocalBackups()
                    if (res.success) {
                        PlatformPhotosAndShare.presentBackupExportPicker(outPath) { ok, msg ->
                            viewModel.showToast(if (ok) msg else "Saved to Files: NClientV3/Backup/${outPath.name}")
                        }
                    } else {
                        viewModel.showToast(res.message)
                    }
                }
            },
            onImportZip = { mode ->
                selectedRestoreMode = mode
                PlatformPhotosAndShare.presentBackupImportPicker { pickedPath ->
                    if (pickedPath != null) {
                        scope.launch {
                            val inspected = container.backupManager.inspectFromPath(pickedPath)
                            if (inspected.success && inspected.preview != null) {
                                pendingBackupPreview = inspected.preview
                            } else {
                                if (pickedPath.name.startsWith("meta_import_") && pickedPath.name.endsWith(".zip")) {
                                    runCatching { PlatformFs.fileSystem.delete(pickedPath, mustExist = false) }
                                }
                                viewModel.showToast(inspected.message)
                            }
                        }
                    }
                }
            }
        )
    }

    val activePreview = pendingBackupPreview
    if (activePreview != null) {
        BackupRestoreDiffPreviewSheet(
            preview = activePreview,
            selectedMode = selectedRestoreMode,
            onSelectMode = { selectedRestoreMode = it },
            restoring = restoringBackup,
            onDismiss = {
                if (!restoringBackup) {
                    container.backupManager.discardPreview(activePreview)
                    pendingBackupPreview = null
                }
            },
            onConfirmRestore = { confirmedMode ->
                restoringBackup = true
                scope.launch {
                    try {
                        val res = container.backupManager.executeConfirmedRestore(activePreview, confirmedMode)
                        viewModel.showToast(res.message)
                        if (res.success) {
                            localBackups = container.backupManager.listLocalBackups()
                            container.tagSearchIndex.invalidate()
                            container.notifyTagFiltersChanged()
                            container.notifyFavoritesChanged()
                            container.notifyStatusChanged()
                            viewModel.refreshAvoidedTagCache()
                            viewModel.syncFromSettingsAndReloadHome()
                            viewModel.loadFavorites(page = 1)
                            viewModel.loadDownloaded(forceRescan = true)
                        }
                    } finally {
                        restoringBackup = false
                        pendingBackupPreview = null
                    }
                }
            }
        )
    }

    FreeUpSpaceSheet(
        visible = showFreeUpSpaceSheet,
        breakdown = storageBreakdown,
        onDismiss = { showFreeUpSpaceSheet = false },
        onClearImageCache = { showClearCacheConfirm = true },
        onRunHygieneSweep = {
            scope.launch {
                val report = container.sweepExpiredCachesNow()
                cacheSizeBytes = container.storageTree.calculateCacheSizeBytes()
                storageBreakdown = container.cacheHygieneManager.computeBreakdown()
                viewModel.showToast(
                    if (report.deletedFileCount > 0 || report.reclaimedBytes > 0L) {
                        "Swept ${report.deletedFileCount} expired items (${FormattingUtils.formatByteSize(report.reclaimedBytes)})"
                    } else {
                        "No stale cache or temporary files found"
                    }
                )
            }
        }
    )

    if (showClearCacheConfirm) {
        ConfirmActionSheet(
            title = "Clear Image & API Cache",
            message = "Remove ${FormattingUtils.formatByteSize(cacheSizeBytes)} of cached thumbnails and reader images? Downloaded galleries are untouched.",
            confirmLabel = "Clear Cache",
            destructive = true,
            onDismiss = { showClearCacheConfirm = false },
            onConfirm = {
                scope.launch {
                    container.clearAllManagedCaches()
                    cacheSizeBytes = container.storageTree.calculateCacheSizeBytes()
                    storageBreakdown = container.cacheHygieneManager.computeBreakdown()
                    viewModel.showToast("Image cache cleared")
                }
            }
        )
    }

    if (showClearCookiesConfirm) {
        ConfirmActionSheet(
            title = "Clear Cookies",
            message = "Clear WebView and HTTP cookies? You may need to pass Cloudflare verification again.",
            confirmLabel = "Clear Cookies",
            destructive = true,
            onDismiss = { showClearCookiesConfirm = false },
            onConfirm = {
                container.httpProvider.cookieJar.clearAll()
                container.httpProvider.clearWebViewCookies()
                viewModel.showToast("Cookies cleared")
            }
        )
    }

    if (showLogoutConfirm) {
        ConfirmActionSheet(
            title = "Sign Out",
            message = "Sign out of your nhentai account session? (Your saved API key, if any, can be managed separately under API Key.)",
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
private fun SettingsShortcutTile(
    iconRes: DrawableResource,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    Surface(
        modifier = modifier
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = fluent.surfaceElevated,
        border = BorderStroke(1.dp, fluent.border)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = fluent.accent,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = fluent.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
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
private fun LiveTypographyPreviewCard(
    fontState: ActiveFontState
) {
    val fluent = LocalFluentColors.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = fluent.sunken,
        border = BorderStroke(1.dp, fluent.border)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Live Typography Preview",
                    style = MaterialTheme.typography.labelSmall,
                    color = fluent.textTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = fontState.choice.displayLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = "After-School Ink & Screentone Vol. 2",
                style = MaterialTheme.typography.titleMedium,
                color = fluent.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "The quick brown fox reads manga at 120Hz with crisp tonal contrast.",
                style = MaterialTheme.typography.bodySmall,
                color = fluent.textSecondary
            )
            Text(
                text = "english · full color · 24 pages",
                style = MaterialTheme.typography.labelSmall,
                color = fluent.accent
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReaderDisplayStudioSection(
    committedDisplay: DisplayAdjustmentParams,
    isAmoledTheme: Boolean,
    imageLoader: coil3.ImageLoader,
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
            imageLoader = imageLoader,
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
        FluentExpandableSection(
            visible = displayDraft.colorPreset == ReaderColorPreset.CUSTOM,
            modifier = Modifier.fillMaxWidth()
        ) {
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
        val bgSegments = remember {
            ReaderBackgroundMode.entries.map { mode ->
                FluentTabSegment(key = mode.name, label = mode.displayLabel)
            }
        }
        val selectedBgIdx = remember(displayDraft.backgroundMode) {
            ReaderBackgroundMode.entries.indexOf(displayDraft.backgroundMode).coerceAtLeast(0)
        }
        FluentSegmentedTabPill(
            segments = bgSegments,
            selectedIndex = selectedBgIdx,
            onSelectIndex = { idx ->
                ReaderBackgroundMode.entries.getOrNull(idx)?.let { bgMode ->
                    displayDraft = displayDraft.copy(backgroundMode = bgMode)
                }
            },
            modifier = Modifier.fillMaxWidth(),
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

@Composable
private fun SettingsActionRow(
    iconRes: DrawableResource,
    title: String,
    subtitle: String,
    badgeText: String? = null,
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
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = fluent.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!badgeText.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = fluent.accent
                    ) {
                        Text(
                            text = badgeText,
                            style = MaterialTheme.typography.labelSmall,
                            color = fluent.onAccent,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = fluent.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            painter = painterResource(Res.drawable.ic_keyboard_arrow_right),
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
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = fluent.textSecondary
        )
        FluentSlider(
            value = currentValue.toFloat(),
            onValueChange = { store.setGridColumn(prefKey, it.roundToInt()) },
            valueRange = 1f..6f,
            steps = 4,
            valueLabel = "$currentValue"
        )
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
            fontWeight = FontWeight.Medium,
            color = fluent.textPrimary
        )
    }
}

@Composable
private fun OtaUpdateSettingsRow(
    container: MetaContainer,
    currentDisplayVersion: String,
    onStatusMessage: (String) -> Unit
) {
    val updateState by container.appUpdateManager.state.collectAsState()
    val updateSubtitle = when (updateState.phase) {
        OtaPhase.CHECKING -> "Checking for iOS updates..."
        OtaPhase.AVAILABLE -> "Update ready: ${updateState.candidate?.displayVersion.orEmpty()} — tap to download .ipa"
        OtaPhase.DOWNLOADING -> "Downloading ${(updateState.progressFraction * 100f).toInt()}%..."
        OtaPhase.PAUSED -> "Paused ${(updateState.progressFraction * 100f).toInt()}% — tap to resume"
        OtaPhase.READY_TO_INSTALL -> "Downloaded ${updateState.candidate?.displayVersion.orEmpty()} — tap to share .ipa"
        OtaPhase.UP_TO_DATE -> "Up to date ($currentDisplayVersion)"
        OtaPhase.ERROR -> updateState.errorMessage ?: "Check failed — tap to retry"
        OtaPhase.IDLE -> "Current version: $currentDisplayVersion"
    }
    SettingsActionRow(
        iconRes = Res.drawable.ic_refresh,
        title = "Check for iOS Updates",
        subtitle = updateSubtitle,
        badgeText = if (updateState.phase == OtaPhase.AVAILABLE ||
            updateState.phase == OtaPhase.READY_TO_INSTALL
        ) {
            "NEW"
        } else {
            null
        },
        onClick = {
            if (updateState.phase == OtaPhase.AVAILABLE ||
                updateState.phase == OtaPhase.DOWNLOADING ||
                updateState.phase == OtaPhase.READY_TO_INSTALL
            ) {
                container.appUpdateManager.openUpdateSheetIfAvailable()
            } else {
                container.appUpdateManager.checkForUpdates(
                    userInitiated = true,
                    onStatusMessage = onStatusMessage
                )
            }
        }
    )
}
