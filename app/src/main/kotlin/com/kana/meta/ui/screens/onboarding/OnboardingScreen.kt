package com.kana.meta.ui.screens.onboarding

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import com.kana.meta.R
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.ReadingMode
import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.ThemeMode
import com.kana.meta.core.policy.OnboardingDefaults
import com.kana.meta.core.policy.OnlineQueryCompiler
import com.kana.meta.core.policy.SavedImageConfig
import com.kana.meta.core.util.runSuspendCatching
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.network.OnboardingIspVerdict
import com.kana.meta.ui.components.DirectionalContentTransition
import com.kana.meta.ui.components.FluentCard
import com.kana.meta.ui.components.FluentSegmentedTabPill
import com.kana.meta.ui.components.FluentSwitch
import com.kana.meta.ui.components.FluentTabSegment
import com.kana.meta.ui.components.LocalThemeRevealController
import com.kana.meta.ui.components.LucianTagChip
import com.kana.meta.ui.components.LucianTagChipState
import com.kana.meta.ui.components.MonetLottieAnimation
import com.kana.meta.ui.components.VectorLanguageFlag
import com.kana.meta.ui.components.registerFocusedTextFieldBounds
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens
import com.kana.meta.ui.theme.resolveRawFluentTokens
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private val OnboardingTagWriteMutex = Mutex()

private val StarterOnboardingTags = listOf(
    Tag(33172, "doujinshi", 0, TagType.CATEGORY),
    Tag(33173, "manga", 0, TagType.CATEGORY),
    Tag(20905, "full color", 0, TagType.TAG),
    Tag(12227, "english", 0, TagType.LANGUAGE),
    Tag(2937, "big breasts", 0, TagType.TAG),
    Tag(35762, "sole female", 0, TagType.TAG),
    Tag(35763, "sole male", 0, TagType.TAG),
    Tag(22942, "incest", 0, TagType.TAG),
    Tag(15658, "bondage", 0, TagType.TAG),
    Tag(27553, "rape", 0, TagType.TAG),
    Tag(8653, "netorare", 0, TagType.TAG),
    Tag(19440, "lolicon", 0, TagType.TAG),
    Tag(27473, "mosaic censorship", 0, TagType.TAG),
    Tag(20525, "defloration", 0, TagType.TAG)
)

@Composable
fun OnboardingScreen(
    container: MetaContainer,
    onOpenLogin: () -> Unit,
    onOpenApiKey: () -> Unit,
    onFinished: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val settings by container.settingsStore.state.collectAsState()
    val account by container.loginManager.accountState.collectAsState()
    val pagerState = rememberPagerState(pageCount = { OnboardingDefaults.ONBOARDING_STEP_COUNT })
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val lastStepIndex = OnboardingDefaults.ONBOARDING_STEP_COUNT - 1

    LaunchedEffect(Unit) {
        val ua = withContext(Dispatchers.IO) { container.httpProvider.userAgent }
        container.dpiBypassManager.startOnboardingAutoProbeIfNeeded(ua)
    }

    val folderPicker = rememberLauncherForActivityResult(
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
        }
    }

    fun completeOnboarding() {
        container.settingsStore.setOnboardingCompleted(true)
        onFinished()
    }

    BackHandler(enabled = pagerState.currentPage > 0) {
        scope.launch {
            pagerState.animateScrollToPage((pagerState.currentPage - 1).coerceAtLeast(0))
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Step ${pagerState.currentPage + 1} of ${OnboardingDefaults.ONBOARDING_STEP_COUNT}",
                style = MaterialTheme.typography.labelLarge,
                color = fluent.textSecondary
            )
            TextButton(onClick = { completeOnboarding() }) {
                Text("Skip all", color = fluent.textSecondary)
            }
        }

        val targetProgress = ((pagerState.currentPage + 1) / OnboardingDefaults.ONBOARDING_STEP_COUNT.toFloat())
            .coerceIn(0f, 1f)
        val animatedProgress by animateFloatAsState(
            targetValue = targetProgress,
            animationSpec = LucianMotionTokens.tweenOrInstant(
                durationMillis = 280,
                easing = LucianMotionTokens.Ease,
                reduceMotion = reduceMotion
            ),
            label = "onboardingStepProgress"
        )
        LinearProgressIndicator(
            progress = { animatedProgress.coerceIn(0f, 1f) },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp)),
            color = fluent.accent,
            trackColor = fluent.border
        )

        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) { step ->
            when (step) {
                0 -> StepAccountLogin(
                    loggedIn = account.isSignedIn || account.hasValidApiKey,
                    username = account.identity?.username,
                    hasApiKey = account.hasValidApiKey,
                    onOpenLogin = onOpenLogin,
                    onOpenApiKey = onOpenApiKey
                )
                1 -> StepDefaultSort(
                    selected = settings.defaultSortType,
                    onSelect = { container.settingsStore.setDefaultSortType(it) }
                )
                2 -> StepFeedLanguage(
                    selected = settings.feedLanguage,
                    onSelect = { container.settingsStore.setFeedLanguage(it) }
                )
                3 -> StepFavoriteAvoidedTags(container = container)
                4 -> StepPreviewDensity(
                    selectedColumns = settings.detailPreviewColumns,
                    onSelect = { container.settingsStore.setDetailPreviewColumns(it) }
                )
                5 -> StepThemeMode(
                    selected = settings.themeMode,
                    onSelect = { container.settingsStore.setThemeMode(it) }
                )
                6 -> StepReadingStyle(
                    mode = settings.readingMode,
                    useRtl = settings.useRtl,
                    onSelectMode = { container.settingsStore.setReadingMode(it) },
                    onSelectRtl = { container.settingsStore.setUseRtl(it) }
                )
                7 -> StepSavedImageFolder(
                    destination = settings.savedImageMode,
                    customLabel = settings.savedImageTreeLabel,
                    onSelectDestination = { dest ->
                        if (dest == SavedImageConfig.Destination.CUSTOM_SAF) {
                            try {
                                folderPicker.launch(null)
                            } catch (_: ActivityNotFoundException) {
                                container.settingsStore.setSavedImageDestination(SavedImageConfig.Destination.PUBLIC_GALLERY)
                                container.statusFeedback.show("No system folder picker found; using Public Gallery")
                            }
                        } else {
                            container.settingsStore.setSavedImageDestination(dest)
                        }
                    }
                )
                else -> StepNetworkProtection(
                    container = container,
                    ispBypassEnabled = settings.ispBypassEnabled
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (pagerState.currentPage > 0) {
                OutlinedButton(
                    onClick = {
                        scope.launch { pagerState.animateScrollToPage(pagerState.currentPage - 1) }
                    },
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Back")
                }
            }
            TextButton(
                onClick = {
                    if (pagerState.currentPage < lastStepIndex) {
                        scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
                    } else {
                        completeOnboarding()
                    }
                }
            ) {
                Text("Skip", color = fluent.textSecondary)
            }
            Spacer(Modifier.weight(1f))
            Button(
                onClick = {
                    if (pagerState.currentPage < lastStepIndex) {
                        scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
                    } else {
                        completeOnboarding()
                    }
                },
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = fluent.accent,
                    contentColor = fluent.onAccent
                )
            ) {
                Text(if (pagerState.currentPage < lastStepIndex) "Next" else "Finish")
            }
        }
    }
}

@Composable
private fun StepContainer(
    title: String,
    subtitle: String,
    scrollState: androidx.compose.foundation.ScrollState = rememberScrollState(),
    content: @Composable () -> Unit
) {
    val fluent = LocalFluentColors.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            color = fluent.textPrimary
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = fluent.textSecondary
        )
        content()
    }
}

@Composable
private fun StepAccountLogin(
    loggedIn: Boolean,
    username: String?,
    hasApiKey: Boolean,
    onOpenLogin: () -> Unit,
    onOpenApiKey: () -> Unit
) {
    val fluent = LocalFluentColors.current
    StepContainer(
        title = "Sign in to nhentai",
        subtitle = "Optional. Sync your favorites two-way and keep your online tag blacklist active across devices."
    ) {
        FluentCard {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    painter = painterResource(if (loggedIn) R.drawable.ic_check_circle else R.drawable.ic_person),
                    contentDescription = null,
                    tint = if (loggedIn) fluent.success else fluent.accent,
                    modifier = Modifier.size(30.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (loggedIn) (username ?: "Signed in") else "Guest Mode",
                        style = MaterialTheme.typography.titleMedium,
                        color = fluent.textPrimary
                    )
                    Text(
                        text = when {
                            loggedIn && hasApiKey -> "Session & API key connected"
                            loggedIn -> "Account connected"
                            else -> "Browse freely or connect your account anytime"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = fluent.textSecondary
                    )
                }
            }
        }
        Button(
            onClick = onOpenLogin,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = fluent.accent,
                contentColor = fluent.onAccent
            )
        ) {
            Text("Sign In / Create Account")
        }
        OutlinedButton(
            onClick = onOpenApiKey,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text("Use API Key")
        }
    }
}

@Composable
private fun StepDefaultSort(
    selected: SortType,
    onSelect: (SortType) -> Unit
) {
    StepContainer(
        title = "Default Home Feed Sort",
        subtitle = "Choose which ranking opens automatically every time you launch Meta."
    ) {
        SortType.entries.forEach { sort ->
            OnboardingOptionCard(
                title = sort.displayLabel,
                subtitle = when (sort) {
                    SortType.RECENT_ALL_TIME -> "Newest uploads first"
                    SortType.POPULAR_ALL_TIME -> "Most popular of all time"
                    SortType.POPULAR_WEEKLY -> "Top trending galleries this week"
                    SortType.POPULAR_DAILY -> "Most popular in the last 24 hours"
                    SortType.POPULAR_MONTH -> "Top galleries this month"
                },
                selected = selected == sort,
                onClick = { onSelect(sort) }
            )
        }
    }
}

@Composable
private fun StepFeedLanguage(
    selected: Language,
    onSelect: (Language) -> Unit
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    StepContainer(
        title = "Preferred Feed Language",
        subtitle = "Filter the Home feed by language automatically. You can change this anytime in Settings."
    ) {
        Language.selectable.forEach { lang ->
            val isSelected = selected == lang
            val cardBg by animateColorAsState(
                targetValue = if (isSelected) fluent.accentContainer else fluent.surface,
                animationSpec = LucianMotionTokens.tweenOrInstant(
                    durationMillis = 180,
                    easing = LucianMotionTokens.Ease,
                    reduceMotion = reduceMotion
                ),
                label = "onboardingLangBg"
            )
            val cardBorder by animateColorAsState(
                targetValue = if (isSelected) fluent.accent else fluent.border,
                animationSpec = LucianMotionTokens.tweenOrInstant(
                    durationMillis = 180,
                    easing = LucianMotionTokens.Ease,
                    reduceMotion = reduceMotion
                ),
                label = "onboardingLangBorder"
            )
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { onSelect(lang) },
                shape = RoundedCornerShape(14.dp),
                color = cardBg,
                border = BorderStroke(1.2.dp, cardBorder)
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (lang == Language.ALL) {
                        Icon(
                            painter = painterResource(R.drawable.ic_world),
                            contentDescription = null,
                            tint = fluent.accent,
                            modifier = Modifier.size(22.dp)
                        )
                    } else {
                        VectorLanguageFlag(language = lang, width = 26.dp, height = 18.dp)
                    }
                    Text(
                        text = lang.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        color = fluent.textPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    AnimatedVisibility(
                        visible = isSelected,
                        enter = if (reduceMotion) {
                            fadeIn(tween(110, easing = LucianMotionTokens.Ease))
                        } else {
                            fadeIn(tween(160, easing = LucianMotionTokens.Ease)) +
                                scaleIn(tween(180, easing = LucianMotionTokens.Ease), initialScale = 0.7f)
                        },
                        exit = if (reduceMotion) {
                            fadeOut(tween(90, easing = LucianMotionTokens.Ease))
                        } else {
                            fadeOut(tween(120, easing = LucianMotionTokens.Ease)) +
                                scaleOut(tween(120, easing = LucianMotionTokens.Ease), targetScale = 0.7f)
                        }
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_check_circle),
                            contentDescription = null,
                            tint = fluent.accent,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StepFavoriteAvoidedTags(
    container: MetaContainer
) {
    var query by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<Tag>>(emptyList()) }
    val statusOverrides = remember { mutableStateMapOf<Int, TagStatus>() }

    LaunchedEffect(Unit) {
        val existing = container.database.getFilteredTags(includeAvoided = true)
        existing.forEach { statusOverrides[it.id] = it.status }
    }

    LaunchedEffect(query) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            searchResults = emptyList()
        } else {
            delay(90)
            val fuzzy = container.tagSearchIndex.searchTags(
                query = trimmed,
                type = null,
                minCount = 0,
                limit = 18
            )
            val hits = if (fuzzy.isNotEmpty() || container.tagSearchIndex.indexedCount > 0) {
                fuzzy
            } else {
                container.database.searchTagsAutocomplete(trimmed, 18)
            }
            hits.forEach { if (!statusOverrides.containsKey(it.id)) statusOverrides[it.id] = it.status }
            searchResults = hits
        }
    }

    val reduceMotion = LocalReduceMotion.current
    val showingSearchResults = query.trim().isNotEmpty() && searchResults.isNotEmpty()
    val displayedTags = if (showingSearchResults) {
        searchResults
    } else {
        StarterOnboardingTags
    }

    val stepScrollState = rememberScrollState()
    LaunchedEffect(showingSearchResults, searchResults.firstOrNull()?.id) {
        if (stepScrollState.value > 0) {
            stepScrollState.scrollTo(0)
        }
    }

    StepContainer(
        title = "Favorite & Avoided Tags",
        subtitle = "Tap once to Include (+), tap twice to Avoid (-), tap again to clear.",
        scrollState = stepScrollState
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Search tags...") },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .registerFocusedTextFieldBounds(),
            shape = RoundedCornerShape(14.dp)
        )
        AnimatedContent(
            targetState = showingSearchResults to displayedTags,
            contentKey = { (isSearch, tags) ->
                if (isSearch) "search_${tags.joinToString(",") { it.id.toString() }}" else "starter"
            },
            transitionSpec = {
                fadeIn(
                    tween(
                        durationMillis = if (reduceMotion) 110 else 200,
                        easing = LucianMotionTokens.Ease
                    )
                ) togetherWith fadeOut(
                    tween(
                        durationMillis = if (reduceMotion) 90 else 150,
                        easing = LucianMotionTokens.Ease
                    )
                )
            },
            label = "onboardingTagsSwap"
        ) { (_, tagsToRender) ->
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                tagsToRender.forEach { tag ->
                    val status = statusOverrides[tag.id] ?: tag.status
                    val chipState = when (status) {
                        TagStatus.ACCEPTED -> LucianTagChipState.INCLUDED
                        TagStatus.AVOIDED -> LucianTagChipState.EXCLUDED
                        TagStatus.DEFAULT -> LucianTagChipState.NEUTRAL
                    }
                    val countLabel = if (tag.count > 0) {
                        OnlineQueryCompiler.formatCompactCount(tag.count).ifEmpty { null }
                    } else {
                        null
                    }
                    val stateDesc = when (status) {
                        TagStatus.ACCEPTED -> "Included"
                        TagStatus.AVOIDED -> "Avoided"
                        TagStatus.DEFAULT -> "Not selected"
                    }
                    LucianTagChip(
                        label = tag.name,
                        state = chipState,
                        onClick = {
                            val current = statusOverrides[tag.id] ?: tag.status
                            val next = current.nextCycle()
                            statusOverrides[tag.id] = next
                            container.appScope.launch(start = CoroutineStart.UNDISPATCHED) {
                                OnboardingTagWriteMutex.withLock {
                                    withContext(Dispatchers.IO) {
                                        runSuspendCatching {
                                            container.database.updateTagStatus(tag, next)
                                        }
                                        container.notifyTagFiltersChangedSuspend()
                                    }
                                }
                            }
                        },
                        subtitle = countLabel,
                        stateDescriptionText = stateDesc,
                        strikeThroughExcluded = true
                    )
                }
            }
        }
    }
}

@Composable
private fun StepPreviewDensity(
    selectedColumns: Int,
    onSelect: (Int) -> Unit
) {
    val fluent = LocalFluentColors.current
    val columnChoices = remember { listOf(1, 2, 3, 4) }
    val columnSegments = remember {
        columnChoices.map { cols ->
            FluentTabSegment(key = "col_$cols", label = "$cols col")
        }
    }
    StepContainer(
        title = "Gallery Detail Preview Density",
        subtitle = "Choose how many page thumbnails appear per row inside Gallery Detail."
    ) {
        FluentSegmentedTabPill(
            segments = columnSegments,
            selectedIndex = columnChoices.indexOf(selectedColumns).coerceAtLeast(0),
            onSelectIndex = { idx ->
                columnChoices.getOrNull(idx)?.let(onSelect)
            },
            modifier = Modifier.fillMaxWidth(),
            scrollable = false,
            compact = false
        )
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = fluent.surface,
            border = BorderStroke(1.dp, fluent.border)
        ) {
            DirectionalContentTransition(
                targetState = selectedColumns.coerceIn(1, 4),
                orderSelector = { it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 18.dp),
                label = "onboardingPreviewDensityCard"
            ) { cols ->
                val iconRes = when (cols) {
                    1 -> R.drawable.ic_view_1
                    2 -> R.drawable.ic_view_2
                    3 -> R.drawable.ic_view_3
                    else -> R.drawable.ic_view_4
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)
                ) {
                    Icon(
                        painter = painterResource(iconRes),
                        contentDescription = null,
                        tint = fluent.accent,
                        modifier = Modifier.size(30.dp)
                    )
                    Text(
                        text = if (cols == 1) "1 thumbnail per row" else "$cols thumbnails per row",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = fluent.textPrimary
                    )
                }
            }
        }
    }
}

@Composable
private fun StepThemeMode(
    selected: ThemeMode,
    onSelect: (ThemeMode) -> Unit
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val themeRevealController = LocalThemeRevealController.current
    val context = LocalContext.current
    val cardShape = remember { RoundedCornerShape(14.dp) }
    val swatchShape = remember { RoundedCornerShape(9.dp) }
    val initialSelected = remember { selected }
    val hasSelectedChanged = remember { booleanArrayOf(false) }
    if (selected != initialSelected) {
        hasSelectedChanged[0] = true
    }
    StepContainer(
        title = stringResource(R.string.onboarding_theme_title),
        subtitle = stringResource(R.string.onboarding_theme_subtitle)
    ) {
        OnboardingDefaults.onboardingThemeModes.forEach { mode ->
            val isSelected = selected == mode
            var cardCoords by remember(mode) { mutableStateOf<LayoutCoordinates?>(null) }
            val previewTokens = remember(context, mode) {
                resolveRawFluentTokens(context, mode)
            }
            val title = when (mode) {
                ThemeMode.LIGHT -> stringResource(R.string.onboarding_theme_light)
                ThemeMode.DARK -> stringResource(R.string.onboarding_theme_dark)
                ThemeMode.AMOLED -> stringResource(R.string.onboarding_theme_amoled)
            }
            val description = when (mode) {
                ThemeMode.LIGHT -> stringResource(R.string.onboarding_theme_light_desc)
                ThemeMode.DARK -> stringResource(R.string.onboarding_theme_dark_desc)
                ThemeMode.AMOLED -> stringResource(R.string.onboarding_theme_amoled_desc)
            }
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .onGloballyPositioned { coords ->
                        cardCoords = if (coords.isAttached) coords else null
                    }
                    .clip(cardShape)
                    .clickable {
                        val clickCenter = cardCoords
                            ?.takeIf { it.isAttached }
                            ?.boundsInRoot()
                            ?.center
                            ?: Offset.Unspecified
                        themeRevealController?.requestThemeChange(mode, clickCenter) ?: onSelect(mode)
                    },
                shape = cardShape,
                color = if (isSelected) fluent.accentContainer else fluent.surface,
                border = BorderStroke(1.2.dp, if (isSelected) fluent.accent else fluent.border)
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 46.dp, height = 34.dp)
                            .clip(swatchShape)
                            .background(previewTokens.canvas)
                            .border(1.dp, previewTokens.borderStrong, swatchShape)
                            .padding(5.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(4.dp))
                                .background(previewTokens.surface)
                                .border(0.75.dp, previewTokens.border, RoundedCornerShape(4.dp))
                                .padding(horizontal = 4.dp, vertical = 3.dp),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(14.dp)
                                        .height(3.dp)
                                        .clip(CircleShape)
                                        .background(previewTokens.textPrimary.copy(alpha = 0.75f))
                                )
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(previewTokens.accent)
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .width(20.dp)
                                    .height(2.5.dp)
                                    .clip(CircleShape)
                                    .background(previewTokens.textSecondary.copy(alpha = 0.65f))
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            color = fluent.textPrimary
                        )
                        Text(
                            text = description,
                            style = MaterialTheme.typography.bodySmall,
                            color = fluent.textSecondary
                        )
                    }
                    if (isSelected) {
                        val badgeRotation = remember(mode) {
                            Animatable(if (hasSelectedChanged[0] && !reduceMotion) 90f else 0f)
                        }
                        LaunchedEffect(mode, reduceMotion) {
                            if (reduceMotion) {
                                badgeRotation.snapTo(0f)
                            } else if (badgeRotation.value != 0f) {
                                badgeRotation.animateTo(
                                    targetValue = 0f,
                                    animationSpec = tween(
                                        durationMillis = 600,
                                        easing = LucianMotionTokens.IconSpinEase
                                    )
                                )
                            }
                        }
                        Icon(
                            painter = painterResource(R.drawable.ic_check_circle),
                            contentDescription = null,
                            tint = fluent.accent,
                            modifier = Modifier
                                .size(20.dp)
                                .graphicsLayer {
                                    rotationZ = badgeRotation.value
                                }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StepReadingStyle(
    mode: ReadingMode,
    useRtl: Boolean,
    onSelectMode: (ReadingMode) -> Unit,
    onSelectRtl: (Boolean) -> Unit
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val directionSegments = remember {
        listOf(
            FluentTabSegment(key = "ltr", label = "Left to Right", subtitle = "Standard LTR"),
            FluentTabSegment(key = "rtl", label = "Right to Left", subtitle = "Manga RTL")
        )
    }
    StepContainer(
        title = "Reading Mode & Direction",
        subtitle = "Pick how pages turn in the reader. Reading direction applies strictly to Paged mode."
    ) {
        ReadingMode.entries.forEach { item ->
            OnboardingOptionCard(
                title = item.displayLabel,
                subtitle = when (item) {
                    ReadingMode.PAGED -> "Swipe horizontally one page at a time"
                    ReadingMode.VERTICAL -> "Scroll vertically page-by-page with spacing"
                    ReadingMode.WEBTOON -> "Continuous seamless vertical strip scrolling"
                },
                selected = mode == item,
                onClick = { onSelectMode(item) }
            )
        }

        AnimatedVisibility(
            visible = mode == ReadingMode.PAGED,
            enter = if (reduceMotion) {
                fadeIn(tween(110, easing = LucianMotionTokens.Ease))
            } else {
                fadeIn(tween(200, easing = LucianMotionTokens.Ease)) +
                    expandVertically(tween(260, easing = LucianMotionTokens.Ease))
            },
            exit = if (reduceMotion) {
                fadeOut(tween(90, easing = LucianMotionTokens.Ease))
            } else {
                fadeOut(tween(150, easing = LucianMotionTokens.Ease)) +
                    shrinkVertically(tween(220, easing = LucianMotionTokens.Ease))
            }
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Paged Reading Direction",
                    style = MaterialTheme.typography.titleSmall,
                    color = fluent.textSecondary,
                    modifier = Modifier.padding(top = 6.dp)
                )
                FluentSegmentedTabPill(
                    segments = directionSegments,
                    selectedIndex = if (useRtl) 1 else 0,
                    onSelectIndex = { idx -> onSelectRtl(idx == 1) },
                    modifier = Modifier.fillMaxWidth(),
                    scrollable = false,
                    compact = false
                )
            }
        }
    }
}

@Composable
private fun StepSavedImageFolder(
    destination: SavedImageConfig.Destination,
    customLabel: String,
    onSelectDestination: (SavedImageConfig.Destination) -> Unit
) {
    StepContainer(
        title = "Saved Image Folder",
        subtitle = "Choose where individual saved pages from the reader are stored."
    ) {
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            MonetLottieAnimation(
                rawRes = R.raw.lottie_onboarding_done,
                iterations = 1,
                modifier = Modifier.size(96.dp)
            )
        }
        OnboardingOptionCard(
            title = "Public Gallery (Pictures/Meta)",
            subtitle = "Visible immediately in your device Photos & Gallery app",
            selected = destination == SavedImageConfig.Destination.PUBLIC_GALLERY,
            onClick = { onSelectDestination(SavedImageConfig.Destination.PUBLIC_GALLERY) }
        )
        OnboardingOptionCard(
            title = "Custom Folder (SAF)",
            subtitle = if (customLabel.isNotBlank()) "Selected: $customLabel" else "Pick any custom directory via system folder picker",
            selected = destination == SavedImageConfig.Destination.CUSTOM_SAF,
            onClick = { onSelectDestination(SavedImageConfig.Destination.CUSTOM_SAF) }
        )
        OnboardingOptionCard(
            title = "App-Private Folder",
            subtitle = "Stored privately inside Meta without indexing in Photos",
            selected = destination == SavedImageConfig.Destination.APP_PRIVATE,
            onClick = { onSelectDestination(SavedImageConfig.Destination.APP_PRIVATE) }
        )
    }
}

private fun nonBlankLabel(value: String?): String? = value?.trim()?.takeIf { it.isNotEmpty() }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StepNetworkProtection(
    container: MetaContainer,
    ispBypassEnabled: Boolean
) {
    val fluent = LocalFluentColors.current
    val probeState by container.dpiBypassManager.onboardingProbeState.collectAsState()
    val isVpnActive by container.networkMonitor.isVpnActive.collectAsState()
    val verdict = probeState.verdict
    val providerLabel = nonBlankLabel(probeState.resolvedProviderLabel)
    val strategyLabel = nonBlankLabel(probeState.resolvedStrategyLabel)
    val headlineText = nonBlankLabel(probeState.headline) ?: when (verdict) {
        OnboardingIspVerdict.IDLE -> "Ready to check network access"
        OnboardingIspVerdict.PROBING -> "Checking connection to nhentai..."
        OnboardingIspVerdict.DIRECT_OK -> "Direct connection works"
        OnboardingIspVerdict.VPN_DETECTED -> "External VPN detected"
        OnboardingIspVerdict.AUTO_ENABLED_FOR_BLOCK -> "ISP block detected · Auto-Bypass enabled"
        OnboardingIspVerdict.OFFLINE_OR_UNREACHABLE -> "Unable to reach nhentai right now"
        OnboardingIspVerdict.USER_DISABLED -> "Built-in ISP Bypass turned off"
    }
    val detailText = nonBlankLabel(probeState.detail) ?: when (verdict) {
        OnboardingIspVerdict.IDLE -> "Tap Re-check to test whether your ISP blocks nhentai."
        OnboardingIspVerdict.PROBING -> "Testing direct access first. If blocked, Meta will automatically find the fastest encrypted route."
        OnboardingIspVerdict.DIRECT_OK -> "Your network reaches nhentai cleanly. Built-in ISP Bypass stays off so browsing stays fast."
        OnboardingIspVerdict.VPN_DETECTED -> "Traffic routes through your active VPN. Built-in ISP Bypass is not needed while your VPN is connected."
        OnboardingIspVerdict.AUTO_ENABLED_FOR_BLOCK -> "Built-in DoH + DPI bypass restored access automatically without a VPN."
        OnboardingIspVerdict.OFFLINE_OR_UNREACHABLE -> "You may be offline or on a restricted network. Tap Re-check once connected, or toggle Built-in ISP Bypass below."
        OnboardingIspVerdict.USER_DISABLED -> "Meta will connect directly or via your own VPN. You can re-enable ISP Bypass anytime in Settings."
    }
    val cardBorderColor = when (verdict) {
        OnboardingIspVerdict.DIRECT_OK -> fluent.success.copy(alpha = 0.55f)
        OnboardingIspVerdict.AUTO_ENABLED_FOR_BLOCK -> fluent.accent
        OnboardingIspVerdict.VPN_DETECTED -> fluent.accent.copy(alpha = 0.55f)
        OnboardingIspVerdict.PROBING -> fluent.accent.copy(alpha = 0.45f)
        OnboardingIspVerdict.OFFLINE_OR_UNREACHABLE -> fluent.warning.copy(alpha = 0.65f)
        OnboardingIspVerdict.IDLE,
        OnboardingIspVerdict.USER_DISABLED -> fluent.border
    }
    val cardBgColor = when (verdict) {
        OnboardingIspVerdict.AUTO_ENABLED_FOR_BLOCK -> fluent.accentContainer.copy(alpha = 0.45f)
        else -> fluent.surface
    }

    StepContainer(
        title = "Network & ISP Access",
        subtitle = "Meta checks whether your network reaches nhentai directly. If your ISP blocks it, built-in DoH + DPI bypass activates automatically."
    ) {
        FluentCard(
            backgroundColor = cardBgColor,
            borderColor = cardBorderColor,
            borderWidth = 1.2.dp
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    when (verdict) {
                        OnboardingIspVerdict.PROBING -> {
                            CircularProgressIndicator(
                                modifier = Modifier.size(24.dp),
                                strokeWidth = 2.4.dp,
                                color = fluent.accent
                            )
                        }
                        OnboardingIspVerdict.DIRECT_OK -> {
                            Icon(
                                painter = painterResource(R.drawable.ic_check_circle),
                                contentDescription = null,
                                tint = fluent.success,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                        OnboardingIspVerdict.AUTO_ENABLED_FOR_BLOCK -> {
                            Icon(
                                painter = painterResource(R.drawable.ic_check_circle),
                                contentDescription = null,
                                tint = fluent.accent,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                        OnboardingIspVerdict.OFFLINE_OR_UNREACHABLE -> {
                            Icon(
                                painter = painterResource(R.drawable.ic_help),
                                contentDescription = null,
                                tint = fluent.warning,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                        OnboardingIspVerdict.VPN_DETECTED -> {
                            Icon(
                                painter = painterResource(R.drawable.ic_world),
                                contentDescription = null,
                                tint = fluent.accent,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                        OnboardingIspVerdict.IDLE,
                        OnboardingIspVerdict.USER_DISABLED -> {
                            Icon(
                                painter = painterResource(R.drawable.ic_world),
                                contentDescription = null,
                                tint = fluent.textSecondary,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = headlineText,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.textPrimary,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (verdict == OnboardingIspVerdict.VPN_DETECTED || isVpnActive) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = fluent.accentContainer,
                                    border = BorderStroke(1.dp, fluent.accent.copy(alpha = 0.45f))
                                ) {
                                    Text(
                                        text = "VPN",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = fluent.accent,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        Text(
                            text = detailText,
                            style = MaterialTheme.typography.bodySmall,
                            color = fluent.textSecondary
                        )
                    }
                }

                if (providerLabel != null || strategyLabel != null) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (strategyLabel != null) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = fluent.surfaceElevated,
                                border = BorderStroke(1.dp, fluent.border)
                            ) {
                                Text(
                                    text = "Strategy: $strategyLabel",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = fluent.textPrimary,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                )
                            }
                        }
                        if (providerLabel != null) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = fluent.surfaceElevated,
                                border = BorderStroke(1.dp, fluent.border)
                            ) {
                                Text(
                                    text = "DoH: $providerLabel",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = fluent.textPrimary,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }

                if (verdict == OnboardingIspVerdict.IDLE || verdict == OnboardingIspVerdict.OFFLINE_OR_UNREACHABLE) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(
                            onClick = {
                                container.dpiBypassManager.startOnboardingAutoProbeIfNeeded(
                                    container.httpProvider.userAgent
                                )
                            }
                        ) {
                            Text("Re-check", color = fluent.accent)
                        }
                    }
                }
            }
        }

        FluentCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        container.dpiBypassManager.setOnboardingManualToggle(
                            !ispBypassEnabled,
                            container.httpProvider.userAgent
                        )
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = "Built-in ISP Bypass (DoH + DPI)",
                        style = MaterialTheme.typography.titleMedium,
                        color = fluent.textPrimary
                    )
                    Text(
                        text = when {
                            isVpnActive && ispBypassEnabled -> "Paused while your VPN is active · Auto-resumes when VPN disconnects"
                            isVpnActive -> "Using your own VPN? Leave this off to route exclusively through your VPN."
                            ispBypassEnabled -> "Active for nhentai & challenge hosts only. Tap to disable."
                            else -> "Off. Turn on if your ISP blocks nhentai, or leave off when using your own VPN."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = fluent.textSecondary
                    )
                }
                FluentSwitch(
                    checked = ispBypassEnabled,
                    onCheckedChange = { enabled ->
                        container.dpiBypassManager.setOnboardingManualToggle(
                            enabled,
                            container.httpProvider.userAgent
                        )
                    }
                )
            }
        }
    }
}

@Composable
private fun OnboardingOptionCard(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val cardBg by animateColorAsState(
        targetValue = if (selected) fluent.accentContainer else fluent.surface,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 180,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "onboardingOptionBg"
    )
    val cardBorder by animateColorAsState(
        targetValue = if (selected) fluent.accent else fluent.border,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 180,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "onboardingOptionBorder"
    )
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = cardBg,
        border = BorderStroke(1.2.dp, cardBorder)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = fluent.textPrimary
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = fluent.textSecondary
                )
            }
            AnimatedVisibility(
                visible = selected,
                enter = if (reduceMotion) {
                    fadeIn(tween(110, easing = LucianMotionTokens.Ease))
                } else {
                    fadeIn(tween(160, easing = LucianMotionTokens.Ease)) +
                        scaleIn(tween(180, easing = LucianMotionTokens.Ease), initialScale = 0.7f)
                },
                exit = if (reduceMotion) {
                    fadeOut(tween(90, easing = LucianMotionTokens.Ease))
                } else {
                    fadeOut(tween(120, easing = LucianMotionTokens.Ease)) +
                        scaleOut(tween(120, easing = LucianMotionTokens.Ease), targetScale = 0.7f)
                }
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_check_circle),
                    contentDescription = null,
                    tint = fluent.accent,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}
