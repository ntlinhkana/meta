package com.kana.meta.ui.screens.search

import com.kana.meta.core.util.runSuspendCatching

import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.NorthWest
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import coil3.compose.AsyncImage
import com.kana.meta.R
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.Ranges
import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.model.TagType
import com.kana.meta.core.policy.GalleryCodeJumpPolicy
import com.kana.meta.core.policy.GalleryCodeJumpTarget
import com.kana.meta.core.policy.LibraryDisplayMode
import com.kana.meta.core.policy.LibraryShelfPolicy
import com.kana.meta.core.policy.OnlineQueryCompiler
import com.kana.meta.core.policy.SearchHistoryDateFilter
import com.kana.meta.core.policy.SearchHistoryGroupingPolicy
import com.kana.meta.core.policy.TypedTagSuggestion
import com.kana.meta.core.util.FormattingUtils
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.cache.CoverImageRequestFactory
import com.kana.meta.data.prefs.SearchHistoryItem
import com.kana.meta.data.tags.PascalGallerySearchIndex
import com.kana.meta.data.tags.QuerySuggestionSpan
import com.kana.meta.ui.components.ClipboardFeedbackHelper
import com.kana.meta.ui.components.DirectionalContentTransition
import com.kana.meta.ui.components.FluentCard
import com.kana.meta.ui.components.FluentChip
import com.kana.meta.ui.components.FluentEmptyKind
import com.kana.meta.ui.components.FluentEmptyState
import com.kana.meta.ui.components.FluentExpandableSection
import com.kana.meta.ui.components.FluentGalleryDetailedRow
import com.kana.meta.ui.components.FluentIconButton
import com.kana.meta.ui.components.FluentSegmentedTabPill
import com.kana.meta.ui.components.FluentTabSegment
import com.kana.meta.ui.components.GalleryContextMenuOverlay
import com.kana.meta.ui.components.GalleryContextMenuTarget
import com.kana.meta.ui.components.LucianActiveFilterChip
import com.kana.meta.ui.components.LucianEmptySearchRecovery
import com.kana.meta.ui.components.LucianFilterLooseningSuggestion
import com.kana.meta.ui.components.LucianTagChip
import com.kana.meta.ui.components.LucianTagChipState
import com.kana.meta.ui.components.chromeTapToDismissIfActive
import com.kana.meta.ui.components.dismissKeyboardOnInteraction
import com.kana.meta.ui.components.lucianAnimateItem
import com.kana.meta.ui.components.lucianStaggeredFloatIn
import com.kana.meta.ui.components.recordAndSoftenContentBackdrop
import com.kana.meta.ui.components.registerFocusedTextFieldBounds
import com.kana.meta.ui.components.rememberContentBackdropState
import com.kana.meta.ui.theme.DesignBookmarkMotionTokens
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

private enum class SearchScope {
    ONLINE,
    OFFLINE,
    FAVORITES
}

private enum class OnlineSearchStage {
    IDLE_EMPTY,
    IDLE_RECENT,
    LIVE_SUGGESTIONS
}

private data class ScopedEvalKey(
    val query: String,
    val tagKey: List<Pair<Int, TagStatus>>
)

private fun matchesSelectedLocalTags(
    tags: TagList,
    language: Language,
    selected: List<Pair<Tag, TagStatus>>
): Boolean {
    if (selected.isEmpty()) return true
    for ((tag, status) in selected) {
        if (status == TagStatus.DEFAULT) continue
        val matchesLangFallback = tag.type == TagType.LANGUAGE &&
            language != Language.ALL &&
            language != Language.UNKNOWN &&
            language.name.equals(tag.name, ignoreCase = true)
        val hasTag = matchesLangFallback || tags.allTags.any { existing ->
            (tag.id > 0 && existing.id == tag.id) ||
                (existing.type == tag.type && existing.name.equals(tag.name, ignoreCase = true))
        }
        if (status == TagStatus.ACCEPTED && !hasTag) return false
        if (status == TagStatus.AVOIDED && hasTag) return false
    }
    return true
}

private const val HISTORY_ROW_KEY_PREFIX = "history_row_"
private const val HISTORY_SECTION_KEY_PREFIX = "history_section_"

private val AdvancedCategories = listOf(
    TagType.TAG to "Tags",
    TagType.ARTIST to "Artists",
    TagType.PARODY to "Parodies",
    TagType.CHARACTER to "Characters",
    TagType.GROUP to "Groups",
    TagType.LANGUAGE to "Languages",
    TagType.CATEGORY to "Categories"
)

private fun buildHighlightedMatchText(
    fullText: String,
    needle: String,
    highlightColor: Color
): AnnotatedString {
    val cleanNeedle = needle.trim().removeSurrounding("\"")
    if (cleanNeedle.isEmpty() || fullText.isEmpty()) {
        return AnnotatedString(fullText)
    }
    val matchIdx = fullText.indexOf(cleanNeedle, ignoreCase = true)
    if (matchIdx < 0) {
        return AnnotatedString(fullText)
    }
    return buildAnnotatedString {
        append(fullText)
        addStyle(
            style = SpanStyle(
                fontWeight = FontWeight.Bold,
                color = highlightColor
            ),
            start = matchIdx,
            end = (matchIdx + cleanNeedle.length).coerceAtMost(fullText.length)
        )
    }
}

private fun replaceSpanWithQualifierInQuery(
    rawQuery: String,
    span: QuerySuggestionSpan,
    formattedQualifier: String
): String {
    val safeStart = span.startIndex.coerceIn(0, rawQuery.length)
    val safeEnd = span.endIndex.coerceIn(safeStart, rawQuery.length)
    val prefix = rawQuery.substring(0, safeStart).trimEnd()
    val suffix = rawQuery.substring(safeEnd).trimStart()
    return buildString {
        if (prefix.isNotEmpty()) {
            append(prefix)
            append(' ')
        }
        append(formattedQualifier)
        append(' ')
        if (suffix.isNotEmpty()) {
            append(suffix)
        }
    }
}

private fun resolveHistoryRowIndexAtY(
    pointerY: Float,
    visibleItems: List<LazyListItemInfo>,
    keyToFlatIndex: Map<String, Int>,
    snapToNearestWhenOutside: Boolean
): Int? {
    if (visibleItems.isEmpty() || keyToFlatIndex.isEmpty()) return null
    val yInt = pointerY.toInt()
    var firstHistoryItem: Pair<LazyListItemInfo, Int>? = null
    var lastHistoryItem: Pair<LazyListItemInfo, Int>? = null
    var hitSectionHeader = false

    for (info in visibleItems) {
        val k = info.key as? String ?: continue
        if (k.startsWith(HISTORY_ROW_KEY_PREFIX)) {
            val idx = keyToFlatIndex[k.removePrefix(HISTORY_ROW_KEY_PREFIX)] ?: continue
            if (firstHistoryItem == null) firstHistoryItem = info to idx
            lastHistoryItem = info to idx
            if (yInt in info.offset..(info.offset + info.size)) {
                return idx
            }
        } else if (k.startsWith(HISTORY_SECTION_KEY_PREFIX)) {
            if (yInt in info.offset..(info.offset + info.size)) {
                hitSectionHeader = true
            }
        }
    }

    if (firstHistoryItem == null || lastHistoryItem == null) return null
    if (!snapToNearestWhenOutside && !hitSectionHeader) return null

    if (hitSectionHeader) {
        var bestIdx: Int? = null
        var bestDist = Int.MAX_VALUE
        for (info in visibleItems) {
            val k = info.key as? String ?: continue
            if (!k.startsWith(HISTORY_ROW_KEY_PREFIX)) continue
            val idx = keyToFlatIndex[k.removePrefix(HISTORY_ROW_KEY_PREFIX)] ?: continue
            val center = info.offset + info.size / 2
            val dist = abs(center - yInt)
            if (dist < bestDist) {
                bestDist = dist
                bestIdx = idx
            }
        }
        return bestIdx
    }

    return when {
        yInt < firstHistoryItem.first.offset -> firstHistoryItem.second
        yInt > lastHistoryItem.first.offset + lastHistoryItem.first.size -> lastHistoryItem.second
        else -> null
    }
}

@Composable
private fun rememberCommandPressScale(
    interactionSource: MutableInteractionSource,
    reduceMotion: Boolean
): State<Float> {
    val pressed by interactionSource.collectIsPressedAsState()
    val pressSpec = remember(reduceMotion) {
        DesignBookmarkMotionTokens.CommandButton.pressSpring(reduceMotion = reduceMotion)
    }
    return animateFloatAsState(
        targetValue = if (pressed && !reduceMotion) {
            DesignBookmarkMotionTokens.CommandButton.PRESSED_SCALE
        } else {
            1f
        },
        animationSpec = pressSpec,
        label = "command_button_press_scale"
    )
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun SearchScreen(
    container: MetaContainer,
    initialQuery: String,
    initialSort: SortType,
    initialAdvancedOpen: Boolean,
    onBack: () -> Unit,
    onSubmitSearch: (query: String, sort: SortType) -> Unit,
    onOpenGalleryById: (Int) -> Unit,
    onOpenGallery: ((GallerySummary) -> Unit)? = null,
    onOpenLocalGallery: ((LocalGalleryItem) -> Unit)? = null,
    onOpenReaderDirect: ((galleryId: Int, page: Int, localPath: String?) -> Unit)? = null,
    onOpenRelated: ((galleryId: Int, title: String) -> Unit)? = null,
    initialScopeName: String = "ONLINE"
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val settings by container.settingsStore.state.collectAsState()
    val recentSearches by container.searchHistoryStore.recentSearches.collectAsState()
    val incognitoActive by container.incognitoActive.collectAsState()
    val previousChainedSearch by container.previousChainedSearch.collectAsState()
    val offlineItems by container.localLibraryIndex.items.collectAsState()
    val localCovers by container.localLibraryIndex.coverPathsById.collectAsState()
    val resumeById by container.resumePagesById.collectAsState()
    val archiveResumeByPath by container.archiveResumeStore.pagesByPath.collectAsState()

    val windowHeightDp = with(density) { LocalWindowInfo.current.containerSize.height.toDp() }
    val isCompactHeight = windowHeightDp > 0.dp && windowHeightDp < 460.dp

    var morphedOpen by remember { mutableStateOf(false) }
    var isDismissing by remember { mutableStateOf(false) }
    var dismissJob by remember { mutableStateOf<Job?>(null) }
    var isSearchFieldFocused by remember { mutableStateOf(false) }
    val morphAnimationSpec = remember(reduceMotion) {
        DesignBookmarkMotionTokens.CommandButton.openSpring(
            bounce = DesignBookmarkMotionTokens.CommandButton.DEFAULT_BOUNCE,
            reduceMotion = reduceMotion
        )
    }
    val morphProgressState = animateFloatAsState(
        targetValue = if (morphedOpen) 1f else 0f,
        animationSpec = morphAnimationSpec,
        label = "command_search_morph"
    )
    val stageRevealAnimationSpec = remember(morphedOpen, reduceMotion) {
        tween<Float>(
            durationMillis = if (reduceMotion) 60 else DesignBookmarkMotionTokens.CommandButton.SWAP_DURATION_MS,
            delayMillis = if (morphedOpen && !reduceMotion) DesignBookmarkMotionTokens.CommandButton.SWAP_DELAY_MS else 0,
            easing = DesignBookmarkMotionTokens.CommandButton.SwapEasing
        )
    }
    val stageRevealState = animateFloatAsState(
        targetValue = if (morphedOpen) 1f else 0f,
        animationSpec = stageRevealAnimationSpec,
        label = "command_search_stage_reveal"
    )
    val morphShiftPx = with(density) { 18.dp.toPx() }
    val stageRevealShiftPx = with(density) { 10.dp.toPx() }

    var searchScope by remember(initialScopeName) {
        mutableStateOf(
            when (initialScopeName.uppercase(java.util.Locale.ROOT)) {
                "OFFLINE" -> SearchScope.OFFLINE
                "FAVORITES" -> SearchScope.FAVORITES
                else -> SearchScope.ONLINE
            }
        )
    }
    var favoritePool by remember { mutableStateOf<List<GallerySummary>>(emptyList()) }
    var favoritePoolLoaded by remember(settings.titleType) { mutableStateOf(false) }
    var favoriteTotalCount by remember { mutableIntStateOf(0) }
    var favIdsSnapshot by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var contextMenuTarget by remember { mutableStateOf<GalleryContextMenuTarget?>(null) }
    val backdropState = rememberContentBackdropState()
    val offlineItemById = remember(offlineItems) {
        val map = HashMap<Int, LocalGalleryItem>(offlineItems.size)
        for (item in offlineItems) {
            if (item.id > 0 && !map.containsKey(item.id)) {
                map[item.id] = item
            }
        }
        map
    }
    var scopedOfflineResults by remember { mutableStateOf<List<LocalGalleryItem>>(emptyList()) }
    var scopedFavoriteResults by remember { mutableStateOf<List<GallerySummary>>(emptyList()) }
    var favoriteScopeWasActive by remember { mutableStateOf(false) }
    var evaluatedOfflineKey by remember { mutableStateOf<ScopedEvalKey?>(null) }
    var evaluatedFavoriteKey by remember { mutableStateOf<ScopedEvalKey?>(null) }
    var liveOfflinePreviewMatches by remember { mutableStateOf<List<LocalGalleryItem>>(emptyList()) }
    var clipboardJumpTarget by remember { mutableStateOf<GalleryCodeJumpTarget?>(null) }
    var showSortMenu by remember { mutableStateOf(false) }

    fun refreshClipboardGalleryCode() {
        val target = try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val text = cm?.primaryClip
                ?.takeIf { it.itemCount > 0 }
                ?.getItemAt(0)
                ?.coerceToText(context)
                ?.toString()
            GalleryCodeJumpPolicy.extractClipboardJumpTarget(text)
        } catch (_: SecurityException) {
            null
        } catch (_: Throwable) {
            null
        }
        clipboardJumpTarget = target
    }

    LaunchedEffect(Unit) {
        refreshClipboardGalleryCode()
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        refreshClipboardGalleryCode()
        if (!isDismissing && !morphedOpen) {
            morphedOpen = true
        }
    }

    LaunchedEffect(Unit) {
        val favIds = runSuspendCatching { container.database.getAllFavoriteIds().toSet() }.getOrDefault(emptySet())
        favIdsSnapshot = favIds
        favoriteTotalCount = favIds.size
    }

    LaunchedEffect(searchScope, settings.titleType, favoritePoolLoaded) {
        if (searchScope != SearchScope.ONLINE && !favoritePoolLoaded) {
            val loaded = runSuspendCatching {
                container.database.getFavoritesPage(
                    query = "",
                    sortByTitle = false,
                    titleType = settings.titleType,
                    limit = 5000,
                    offset = 0
                )
            }.getOrDefault(emptyList())
            favoritePool = loaded
            favoriteTotalCount = loaded.size.coerceAtLeast(favoriteTotalCount)
            favoritePoolLoaded = true
        }
    }

    var selectedDateFilter by remember { mutableStateOf(SearchHistoryDateFilter.ALL) }
    val groupedSections = remember(recentSearches, selectedDateFilter) {
        SearchHistoryGroupingPolicy.groupByDate(recentSearches, selectedDateFilter)
    }
    val flatFilteredItems = remember(groupedSections) {
        groupedSections.flatMap { it.items }
    }
    val keyToFlatIndex = remember(flatFilteredItems) {
        flatFilteredItems.mapIndexed { idx, item -> item.normalizedKey to idx }.toMap()
    }

    var selectionMode by remember { mutableStateOf(false) }
    val selectedHistoryKeys = remember { mutableStateMapOf<String, Boolean>() }
    var isDraggingSelection by remember { mutableStateOf(false) }
    var dragAnchorIndex by remember { mutableIntStateOf(-1) }
    var lastDraggedIndex by remember { mutableIntStateOf(-1) }
    var dragPointerY by remember { mutableFloatStateOf(0f) }
    var preDragSelectedKeys by remember { mutableStateOf<Set<String>>(emptySet()) }

    var pendingDeleteSingle by remember { mutableStateOf<SearchHistoryItem?>(null) }
    var pendingClearAll by remember { mutableStateOf(false) }
    var pendingDeleteSelected by remember { mutableStateOf(false) }

    val listState = rememberLazyListState()

    var queryText by remember(initialQuery) { mutableStateOf(initialQuery) }
    var queryFieldValue by remember(initialQuery) {
        mutableStateOf(TextFieldValue(initialQuery, TextRange(initialQuery.length)))
    }
    val searchFocusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    var selectedSort by remember(initialSort) { mutableStateOf(initialSort) }

    fun exitSelectionMode() {
        selectionMode = false
        selectedHistoryKeys.clear()
        isDraggingSelection = false
        dragAnchorIndex = -1
        lastDraggedIndex = -1
    }

    val scopePagerState = rememberPagerState(
        initialPage = searchScope.ordinal,
        pageCount = { SearchScope.entries.size }
    )
    var scopeScrollJob by remember { mutableStateOf<Job?>(null) }

    fun scrollToScopePage(target: SearchScope) {
        val targetPage = target.ordinal
        scopeScrollJob?.cancel()
        scopeScrollJob = coroutineScope.launch {
            if (reduceMotion) {
                scopePagerState.scrollToPage(targetPage)
            } else {
                scopePagerState.animateScrollToPage(targetPage)
            }
        }
    }

    LaunchedEffect(scopePagerState) {
        snapshotFlow { scopePagerState.settledPage to scopePagerState.isScrollInProgress }
            .distinctUntilChanged()
            .collect { (page, isScrolling) ->
                if (!isScrolling) {
                    val next = SearchScope.entries.getOrElse(page) { SearchScope.ONLINE }
                    if (next != SearchScope.ONLINE) {
                        exitSelectionMode()
                    }
                    if (searchScope != next) {
                        searchScope = next
                    }
                }
            }
    }

    LaunchedEffect(scopePagerState) {
        snapshotFlow {
            scopePagerState.isScrollInProgress && abs(scopePagerState.currentPageOffsetFraction) > 0.005f
        }
            .distinctUntilChanged()
            .collect { isSwiping ->
                if (isSwiping) {
                    focusManager.clearFocus(force = true)
                    keyboardController?.hide()
                }
            }
    }

    LaunchedEffect(searchScope, reduceMotion) {
        val targetPage = searchScope.ordinal
        if (searchScope != SearchScope.ONLINE && selectionMode) {
            exitSelectionMode()
        }
        if (scopePagerState.currentPage != targetPage && !scopePagerState.isScrollInProgress) {
            if (scopeScrollJob?.isActive != true) {
                if (reduceMotion) {
                    scopePagerState.scrollToPage(targetPage)
                } else {
                    scopePagerState.animateScrollToPage(targetPage)
                }
            }
        }
    }

    fun cancelPendingDismissAndKeepVisible() {
        dismissJob?.cancel()
        dismissJob = null
        isDismissing = false
        morphedOpen = true
    }

    fun dismissSearch() {
        if (isDismissing) return
        dismissJob?.cancel()
        isDismissing = true
        keyboardController?.hide()
        focusManager.clearFocus(force = true)
        morphedOpen = false
        val job = coroutineScope.launch(start = CoroutineStart.LAZY) {
            try {
                delay(if (reduceMotion) 0L else 160L)
                onBack()
            } finally {
                if (dismissJob === coroutineContext[Job]) {
                    isDismissing = false
                    dismissJob = null
                }
            }
        }
        dismissJob = job
        job.start()
    }

    BackHandler(enabled = true) {
        if (isDismissing) return@BackHandler
        when {
            contextMenuTarget != null -> contextMenuTarget = null
            selectionMode -> exitSelectionMode()
            else -> dismissSearch()
        }
    }

    LaunchedEffect(flatFilteredItems, selectionMode) {
        if (selectionMode) {
            val validKeys = keyToFlatIndex.keys
            val stale = selectedHistoryKeys.keys.filterNot { it in validKeys }
            for (k in stale) {
                selectedHistoryKeys.remove(k)
            }
            if (flatFilteredItems.isEmpty()) {
                exitSelectionMode()
            }
        }
    }

    LaunchedEffect(queryText) {
        if (queryText != queryFieldValue.text) {
            queryFieldValue = TextFieldValue(queryText, TextRange(queryText.length))
        }
        if (queryText.isNotBlank() && selectionMode) {
            exitSelectionMode()
        }
    }

    LaunchedEffect(Unit) {
        withFrameNanos { }
        morphedOpen = true
        if (!initialAdvancedOpen) {
            withFrameNanos { }
            runCatching { searchFocusRequester.requestFocus() }
            keyboardController?.show()
        }
    }

    var advancedOpen by remember(initialAdvancedOpen) { mutableStateOf(initialAdvancedOpen) }
    var activeCategory by remember { mutableStateOf(TagType.TAG) }
    var tagFilterQuery by remember { mutableStateOf("") }
    var tagsByCategory by remember { mutableStateOf<Map<TagType, List<Tag>>>(emptyMap()) }
    var lastAdvancedFilterSig by remember { mutableStateOf<Triple<String, Boolean, Int>?>(null) }
    var typedSuggestions by remember { mutableStateOf<List<TypedTagSuggestion>>(emptyList()) }
    val selectedTags = remember { mutableStateMapOf<Int, Pair<Tag, TagStatus>>() }
    val selectedTagSnapshot = selectedTags.values.toList()
    val currentScopedEvalKey = remember(queryText, selectedTagSnapshot) {
        ScopedEvalKey(
            query = queryText.trim(),
            tagKey = selectedTagSnapshot
                .map { it.first.id to it.second }
                .sortedBy { it.first }
        )
    }
    var localFloatInRevealActive by remember { mutableStateOf(false) }

    var minPageText by remember { mutableStateOf("") }
    var maxPageText by remember { mutableStateOf("") }
    var minDateText by remember { mutableStateOf("") }
    var minDateUnit by remember { mutableStateOf(Ranges.TimeUnit.DAY) }
    var maxDateText by remember { mutableStateOf("") }
    var maxDateUnit by remember { mutableStateOf(Ranges.TimeUnit.DAY) }

    val directJumpTarget = remember(queryText) {
        GalleryCodeJumpPolicy.parseJumpTarget(queryText)
    }

    LaunchedEffect(
        localFloatInRevealActive,
        searchScope,
        scopedOfflineResults.isNotEmpty(),
        scopedFavoriteResults.isNotEmpty()
    ) {
        val revealed = when (searchScope) {
            SearchScope.OFFLINE -> scopedOfflineResults.isNotEmpty()
            SearchScope.FAVORITES -> scopedFavoriteResults.isNotEmpty()
            SearchScope.ONLINE -> false
        }
        if (localFloatInRevealActive && revealed) {
            delay(1200L)
            localFloatInRevealActive = false
        }
    }

    LaunchedEffect(currentScopedEvalKey, offlineItems, selectedTagSnapshot) {
        val trimmed = currentScopedEvalKey.query
        if (trimmed.isEmpty() && selectedTagSnapshot.isEmpty()) {
            scopedOfflineResults = offlineItems.take(80)
            evaluatedOfflineKey = currentScopedEvalKey
            return@LaunchedEffect
        }
        val shouldDebounce = trimmed.isNotEmpty() && evaluatedOfflineKey != null && evaluatedOfflineKey?.query != trimmed
        if (shouldDebounce) {
            delay(80L)
        }
        val results = withContext(Dispatchers.Default) {
            val base = if (trimmed.isEmpty()) {
                offlineItems
            } else {
                container.gallerySearchIndex.searchLocalGalleries(
                    query = trimmed,
                    items = offlineItems,
                    limit = if (selectedTagSnapshot.isEmpty()) 200 else offlineItems.size.coerceAtLeast(500)
                )
            }
            if (selectedTagSnapshot.isEmpty()) {
                base.take(200)
            } else {
                base.filter { matchesSelectedLocalTags(it.tags, it.language, selectedTagSnapshot) }.take(200)
            }
        }
        scopedOfflineResults = results
        evaluatedOfflineKey = currentScopedEvalKey
    }

    LaunchedEffect(searchScope, currentScopedEvalKey, favoritePool, favoritePoolLoaded, selectedTagSnapshot) {
        if (searchScope == SearchScope.ONLINE) {
            favoriteScopeWasActive = false
            return@LaunchedEffect
        }
        if (!favoritePoolLoaded) return@LaunchedEffect
        val enteredScope = !favoriteScopeWasActive
        favoriteScopeWasActive = true
        val trimmed = currentScopedEvalKey.query
        if (trimmed.isEmpty() && selectedTagSnapshot.isEmpty()) {
            scopedFavoriteResults = favoritePool.take(80)
            evaluatedFavoriteKey = currentScopedEvalKey
            return@LaunchedEffect
        }
        val shouldDebounce = !enteredScope && trimmed.isNotEmpty() && evaluatedFavoriteKey?.query != trimmed
        if (shouldDebounce) {
            delay(80L)
        }
        val results = withContext(Dispatchers.Default) {
            val base = if (trimmed.isEmpty()) {
                favoritePool
            } else {
                container.gallerySearchIndex.searchSummaries(
                    corpusId = PascalGallerySearchIndex.CORPUS_FAVORITES,
                    query = trimmed,
                    items = favoritePool,
                    limit = if (selectedTagSnapshot.isEmpty()) 200 else favoritePool.size.coerceAtLeast(500)
                )
            }
            if (selectedTagSnapshot.isEmpty()) {
                base.take(200)
            } else {
                base.filter { matchesSelectedLocalTags(it.tags, it.language, selectedTagSnapshot) }.take(200)
            }
        }
        scopedFavoriteResults = results
        evaluatedFavoriteKey = currentScopedEvalKey
    }

    val activeTypedToken = remember(queryText) {
        OnlineQueryCompiler.parseActiveSearchToken(queryText)
    }

    val activeHighlightNeedle = remember(queryText, activeTypedToken) {
        activeTypedToken?.term?.trim()?.takeIf { it.isNotEmpty() } ?: queryText.trim()
    }

    val matchingRecentSearches = remember(queryText, activeHighlightNeedle, recentSearches) {
        val rawTrim = queryText.trim()
        if (rawTrim.isEmpty()) {
            emptyList()
        } else {
            val needle = activeHighlightNeedle
            recentSearches.asSequence()
                .filter { entry ->
                    entry.query.contains(rawTrim, ignoreCase = true) ||
                        (needle.length >= 2 && entry.query.contains(needle, ignoreCase = true))
                }
                .take(3)
                .toList()
        }
    }

    LaunchedEffect(searchScope, queryText, offlineItems) {
        if (searchScope != SearchScope.ONLINE) {
            liveOfflinePreviewMatches = emptyList()
            return@LaunchedEffect
        }
        val trimmed = queryText.trim()
        if (trimmed.length < 2 || offlineItems.isEmpty()) {
            liveOfflinePreviewMatches = emptyList()
            return@LaunchedEffect
        }
        delay(95L)
        liveOfflinePreviewMatches = withContext(Dispatchers.Default) {
            container.gallerySearchIndex.searchLocalGalleries(
                query = trimmed,
                items = offlineItems,
                limit = 3
            )
        }
    }

    LaunchedEffect(queryText, settings.favoriteTagLimit, settings.exactTagMatch) {
        val rawPrefLimit = settings.favoriteTagLimit
        val suggestionCap = if (rawPrefLimit <= 0) 0 else maxOf(rawPrefLimit, 18).coerceAtMost(24)
        if (suggestionCap <= 0) {
            typedSuggestions = emptyList()
            return@LaunchedEffect
        }
        val parsed = OnlineQueryCompiler.parseActiveSearchToken(queryText)
        if (parsed == null) {
            typedSuggestions = emptyList()
            return@LaunchedEffect
        }
        delay(85L)
        val rawHits = OnlineQueryCompiler.searchTypedSuggestions(
            rawQuery = queryText,
            tagSearchIndex = container.tagSearchIndex,
            limit = if (settings.exactTagMatch) (suggestionCap * 2).coerceAtMost(36) else suggestionCap
        )
        typedSuggestions = if (settings.exactTagMatch) {
            val needle = parsed.term.trim()
            rawHits.filter { needle.isEmpty() || it.tag.name.contains(needle, ignoreCase = true) }
                .take(suggestionCap)
        } else {
            rawHits.take(suggestionCap)
        }
    }

    LaunchedEffect(activeCategory, tagFilterQuery, advancedOpen, settings.exactTagMatch, settings.favoriteTagLimit) {
        if (!advancedOpen) return@LaunchedEffect
        val targetCategory = activeCategory
        val trimmed = tagFilterQuery.trim()
        val blankCap = settings.favoriteTagLimit.coerceIn(6, 36)
        val filterSig = Triple(trimmed, settings.exactTagMatch, blankCap)
        if (trimmed.isNotEmpty() && filterSig != lastAdvancedFilterSig) {
            delay(80L)
        }
        val hits = if (trimmed.isNotEmpty()) {
            if (settings.exactTagMatch) {
                container.database.queryTags(
                    query = trimmed,
                    type = targetCategory,
                    onlineOnly = false,
                    sortByName = false,
                    minCount = 0,
                    limit = 36
                )
            } else {
                val fuzzy = container.tagSearchIndex.searchTags(
                    query = trimmed,
                    type = targetCategory,
                    minCount = 0,
                    limit = 36
                )
                if (fuzzy.isNotEmpty() || container.tagSearchIndex.indexedCount > 0) {
                    fuzzy
                } else {
                    container.database.queryTags(
                        query = trimmed,
                        type = targetCategory,
                        onlineOnly = false,
                        sortByName = false,
                        minCount = 0,
                        limit = 36
                    )
                }
            }
        } else {
            container.database.queryTags(
                query = "",
                type = targetCategory,
                onlineOnly = false,
                sortByName = false,
                minCount = 0,
                limit = blankCap
            )
        }
        tagsByCategory = if (filterSig != lastAdvancedFilterSig) {
            lastAdvancedFilterSig = filterSig
            mapOf(targetCategory to hits)
        } else {
            tagsByCategory + (targetCategory to hits)
        }
    }

    val latestFlatItems by rememberUpdatedState(flatFilteredItems)
    val latestKeyToIndex by rememberUpdatedState(keyToFlatIndex)

    fun applyContiguousRangeSelection(anchorIdx: Int, currentIdx: Int) {
        val items = latestFlatItems
        if (anchorIdx !in items.indices || currentIdx !in items.indices) return
        val lo = minOf(anchorIdx, currentIdx)
        val hi = maxOf(anchorIdx, currentIdx)
        val nextSet = LinkedHashSet<String>(preDragSelectedKeys.size + (hi - lo + 1))
        nextSet.addAll(preDragSelectedKeys)
        for (i in lo..hi) {
            nextSet.add(items[i].normalizedKey)
        }
        val toRemove = selectedHistoryKeys.keys.filterNot { it in nextSet }
        for (k in toRemove) selectedHistoryKeys.remove(k)
        for (k in nextSet) selectedHistoryKeys[k] = true
    }

    val edgeScrollZonePx = with(density) { 64.dp.toPx() }
    val maxAutoScrollPxPerFrame = with(density) { 16.dp.toPx() }

    LaunchedEffect(isDraggingSelection) {
        if (!isDraggingSelection) return@LaunchedEffect
        while (isDraggingSelection) {
            withFrameMillis { }
            val viewportH = listState.layoutInfo.viewportSize.height.toFloat()
            if (viewportH <= 0f) continue
            val delta = when {
                dragPointerY < edgeScrollZonePx -> {
                    val ratio = ((edgeScrollZonePx - dragPointerY) / edgeScrollZonePx).coerceIn(0f, 1f)
                    -maxAutoScrollPxPerFrame * ratio
                }
                dragPointerY > viewportH - edgeScrollZonePx -> {
                    val ratio = ((dragPointerY - (viewportH - edgeScrollZonePx)) / edgeScrollZonePx).coerceIn(0f, 1f)
                    maxAutoScrollPxPerFrame * ratio
                }
                else -> 0f
            }
            if (delta != 0f) {
                listState.scrollBy(delta)
                val beforePad = listState.layoutInfo.beforeContentPadding.toFloat()
                val curIdx = resolveHistoryRowIndexAtY(
                    pointerY = dragPointerY - beforePad,
                    visibleItems = listState.layoutInfo.visibleItemsInfo,
                    keyToFlatIndex = latestKeyToIndex,
                    snapToNearestWhenOutside = true
                )
                if (curIdx != null && dragAnchorIndex >= 0 && curIdx != lastDraggedIndex) {
                    lastDraggedIndex = curIdx
                    applyContiguousRangeSelection(dragAnchorIndex, curIdx)
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
            }
        }
    }

    val activeFilterCount = selectedTags.size +
        (if (minPageText.isNotBlank() || maxPageText.isNotBlank()) 1 else 0) +
        (if (minDateText.isNotBlank() || maxDateText.isNotBlank()) 1 else 0)

    val hasActiveOnlineFilters = searchScope == SearchScope.ONLINE && activeFilterCount > 0

    val directAutoOpenId = remember(queryText, hasActiveOnlineFilters) {
        GalleryCodeJumpPolicy.shouldAutoOpenOnSubmit(
            rawInput = queryText,
            hasActiveAdvancedFilters = hasActiveOnlineFilters
        )
    }

    fun buildCompiledSearchQuery(
        rawInput: String,
        extraEntity: Pair<Tag, TagStatus>? = null
    ): String {
        val parts = mutableListOf<String>()
        val trimmed = FormattingUtils.cleanLegacySearchHistoryEntry(rawInput)
        if (trimmed.isNotEmpty()) {
            val normalized = OnlineQueryCompiler.normalizeExplicitQualifiers(trimmed)
            if (normalized.isNotEmpty()) parts.add(normalized)
        }
        val extraTagId = extraEntity?.first?.id
        selectedTags.values.forEach { (tag, status) ->
            if (tag.id == extraTagId) return@forEach
            if (status == TagStatus.ACCEPTED || status == TagStatus.AVOIDED) {
                parts.add(
                    OnlineQueryCompiler.formatTagForApiV2(
                        tag = tag,
                        excluded = status == TagStatus.AVOIDED
                    )
                )
            }
        }
        if (extraEntity != null && (extraEntity.second == TagStatus.ACCEPTED || extraEntity.second == TagStatus.AVOIDED)) {
            parts.add(
                OnlineQueryCompiler.formatTagForApiV2(
                    tag = extraEntity.first,
                    excluded = extraEntity.second == TagStatus.AVOIDED
                )
            )
        }
        val ranges = Ranges(
            fromPage = minPageText.toIntOrNull() ?: Ranges.UNDEFINED,
            toPage = maxPageText.toIntOrNull() ?: Ranges.UNDEFINED,
            fromDate = minDateText.toIntOrNull() ?: Ranges.UNDEFINED,
            fromDateUnit = if (minDateText.toIntOrNull() != null) minDateUnit else null,
            toDate = maxDateText.toIntOrNull() ?: Ranges.UNDEFINED,
            toDateUnit = if (maxDateText.toIntOrNull() != null) maxDateUnit else null
        )
        if (!ranges.isDefault) {
            val rq = ranges.toQuery()
            if (rq.isNotBlank()) parts.add(rq)
        }
        return parts.joinToString(" ").trim()
    }

    fun submitCompiledQuery(finalQuery: String) {
        val clean = finalQuery.trim()
        if (clean.isEmpty()) return
        cancelPendingDismissAndKeepVisible()
        keyboardController?.hide()
        focusManager.clearFocus(force = true)
        if (!container.incognitoActive.value) {
            container.searchHistoryStore.addSearch(clean, settings.keepSearchHistory)
        }
        onSubmitSearch(clean, selectedSort)
    }

    fun openJumpTarget(target: GalleryCodeJumpTarget) {
        cancelPendingDismissAndKeepVisible()
        keyboardController?.hide()
        focusManager.clearFocus(force = true)
        if (!container.incognitoActive.value) {
            container.searchHistoryStore.addSearch(
                query = GalleryCodeJumpPolicy.formatHistoryToken(target),
                keepHistory = settings.keepSearchHistory
            )
        }
        val targetPage = target.pageOneBased
        if (targetPage != null && targetPage >= 1 && onOpenReaderDirect != null) {
            val localDir = container.localLibraryIndex.getRecord(target.galleryId)?.directory?.absolutePath
            onOpenReaderDirect(target.galleryId, targetPage, localDir)
        } else {
            onOpenGalleryById(target.galleryId)
        }
    }

    fun executeSearch() {
        val autoTarget = GalleryCodeJumpPolicy.shouldAutoOpenTargetOnSubmit(
            rawInput = queryText,
            hasActiveAdvancedFilters = hasActiveOnlineFilters
        )
        if (autoTarget != null) {
            openJumpTarget(autoTarget)
            return
        }
        if (searchScope != SearchScope.ONLINE) {
            keyboardController?.hide()
            focusManager.clearFocus(force = true)
            return
        }
        val finalQuery = buildCompiledSearchQuery(queryText)
        if (finalQuery.isNotEmpty()) {
            submitCompiledQuery(finalQuery)
        } else {
            keyboardController?.hide()
            focusManager.clearFocus(force = true)
        }
    }

    val canDismissOnEmptyScrim = queryText.isBlank() &&
        activeFilterCount == 0 &&
        !selectionMode &&
        !advancedOpen &&
        contextMenuTarget == null

    com.kana.meta.ui.components.ProvideLucianArcOverlay(
        bottomClearanceDp = 76.dp,
        modifier = Modifier.fillMaxSize()
    ) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas.copy(alpha = 0.98f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .graphicsLayer {
                        val p = stageRevealState.value.coerceIn(0f, 1f)
                        alpha = p
                        translationY = if (reduceMotion) 0f else (1f - p) * stageRevealShiftPx
                    }
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .chromeTapToDismissIfActive(
                            active = contextMenuTarget != null,
                            onDismiss = { contextMenuTarget = null }
                        )
                ) {
                    val showCompactInlineBack = isCompactHeight && !selectionMode && previousChainedSearch == null
                    val topBarHeight = if (isCompactHeight) 44.dp else 54.dp
                    if (selectionMode) {
                        val selectedCount = selectedHistoryKeys.size
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(topBarHeight)
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FluentIconButton(
                                iconRes = R.drawable.ic_close,
                                contentDescription = "Exit selection",
                                onClick = { exitSelectionMode() },
                                size = if (isCompactHeight) 36.dp else 42.dp,
                                iconSize = if (isCompactHeight) 20.dp else 22.dp
                            )
                            Text(
                                text = "$selectedCount selected",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.textPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = { pendingClearAll = true },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Text("Clear all", color = fluent.danger)
                            }
                        }
                    } else if (!showCompactInlineBack) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(topBarHeight)
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FluentIconButton(
                                iconRes = R.drawable.ic_arrow_back,
                                contentDescription = "Back",
                                onClick = { dismissSearch() },
                                size = if (isCompactHeight) 36.dp else 42.dp,
                                iconSize = if (isCompactHeight) 20.dp else 22.dp
                            )
                            Text(
                                text = "Search",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            val chainedCrumb = previousChainedSearch
                            if (chainedCrumb != null) {
                                Surface(
                                    modifier = Modifier
                                        .widthIn(max = 185.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable {
                                            cancelPendingDismissAndKeepVisible()
                                            keyboardController?.hide()
                                            focusManager.clearFocus(force = true)
                                            val popped = container.popChainedSearch() ?: chainedCrumb
                                            onSubmitSearch(popped.query, popped.sort)
                                        },
                                    shape = RoundedCornerShape(12.dp),
                                    color = fluent.surfaceElevated,
                                    border = BorderStroke(1.dp, fluent.borderStrong)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_access_time),
                                            contentDescription = null,
                                            tint = fluent.accent,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = "Previous: ${chainedCrumb.displayTitle}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = fluent.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }

        FluentExpandableSection(visible = incognitoActive) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 2.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable {
                        container.setIncognitoActive(false)
                        container.statusFeedback.show("Incognito off")
                    },
                shape = RoundedCornerShape(10.dp),
                color = fluent.accentContainer,
                border = BorderStroke(1.dp, fluent.accent)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Incognito active · Searches won't be saved",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = fluent.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "Exit",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = fluent.accent
                    )
                }
            }
        }

        val scopeSegments = remember(offlineItems.size, favoriteTotalCount) {
            listOf(
                FluentTabSegment(key = "online", label = "Online"),
                FluentTabSegment(key = "offline", label = "Offline", badgeCount = offlineItems.size),
                FluentTabSegment(key = "favorites", label = "Favorites", badgeCount = favoriteTotalCount)
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = if (showCompactInlineBack) 8.dp else 14.dp,
                    end = 14.dp,
                    top = 4.dp,
                    bottom = if (isCompactHeight) 2.dp else 4.dp
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (showCompactInlineBack) 6.dp else 0.dp)
        ) {
            if (showCompactInlineBack) {
                FluentIconButton(
                    iconRes = R.drawable.ic_arrow_back,
                    contentDescription = "Back",
                    onClick = { dismissSearch() },
                    size = 36.dp,
                    iconSize = 20.dp
                )
            }
            FluentSegmentedTabPill(
                segments = scopeSegments,
                selectedIndex = searchScope.ordinal,
                onSelectIndex = { idx ->
                    val nextScope = SearchScope.entries.getOrElse(idx) { SearchScope.ONLINE }
                    if (nextScope != SearchScope.ONLINE) {
                        exitSelectionMode()
                    }
                    searchScope = nextScope
                    scrollToScopePage(nextScope)
                },
                modifier = Modifier.weight(1f),
                scrollable = false,
                compact = isCompactHeight,
                continuousPagePositionProvider = {
                    (scopePagerState.currentPage + scopePagerState.currentPageOffsetFraction).coerceIn(0f, 2f)
                },
                fixedHeight = if (isCompactHeight) 38.dp else 44.dp
            )
        }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .recordAndSoftenContentBackdrop(
                    backdropState = backdropState,
                    active = contextMenuTarget != null,
                    blurRadius = 6.dp,
                    canvasColor = fluent.canvas
                )
        ) {
        HorizontalPager(
            state = scopePagerState,
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.Top,
            userScrollEnabled = !selectionMode && contextMenuTarget == null && !backdropState.isOverlayMounted,
            beyondViewportPageCount = 1
        ) { pageIndex ->
        val activeScope = SearchScope.entries.getOrElse(pageIndex) { SearchScope.ONLINE }
        Column(modifier = Modifier.fillMaxSize()) {
        if (activeScope != SearchScope.ONLINE) {
            val trimmed = queryText.trim()
            val distinctOfflineResults = remember(scopedOfflineResults) {
                scopedOfflineResults.distinctBy { it.folderPath }
            }
            val distinctFavoriteResults = remember(scopedFavoriteResults) {
                scopedFavoriteResults.distinctBy { it.id }
            }
            val hasLocalResults = if (activeScope == SearchScope.OFFLINE) {
                distinctOfflineResults.isNotEmpty()
            } else {
                distinctFavoriteResults.isNotEmpty()
            }
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .dismissKeyboardOnInteraction(),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (directJumpTarget != null) {
                    item(key = "scoped_direct_id_jump") {
                        val jumpLabel = if (directJumpTarget.pageOneBased != null) {
                            "Open Gallery #${directJumpTarget.galleryId} · Page ${directJumpTarget.pageOneBased} directly"
                        } else {
                            "Open Gallery #${directJumpTarget.galleryId} directly"
                        }
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { openJumpTarget(directJumpTarget) },
                            shape = RoundedCornerShape(14.dp),
                            color = fluent.accentContainer,
                            border = BorderStroke(1.dp, fluent.accent)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_hashtag),
                                    contentDescription = null,
                                    tint = fluent.accent,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = jumpLabel,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = fluent.textPrimary,
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(
                                    painter = painterResource(R.drawable.ic_arrow_forward),
                                    contentDescription = null,
                                    tint = fluent.accent,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }

                if (activeScope == SearchScope.OFFLINE) {
                    val offlineEvalPending = evaluatedOfflineKey != currentScopedEvalKey
                    if (distinctOfflineResults.isEmpty()) {
                        if (!offlineEvalPending) {
                        item(key = "offline_scope_empty") {
                            val hasLocalCriteria = trimmed.isNotEmpty() || selectedTagSnapshot.isNotEmpty()
                            if (offlineItems.isNotEmpty() && hasLocalCriteria) {
                                val onlineQuery = buildCompiledSearchQuery(trimmed).ifBlank { trimmed }
                                val activeFilterChips = remember(trimmed, selectedTagSnapshot) {
                                    val chips = ArrayList<LucianActiveFilterChip>()
                                    selectedTagSnapshot.forEach { (tag, status) ->
                                        val prefix = if (status == TagStatus.AVOIDED) "−" else ""
                                        chips.add(
                                            LucianActiveFilterChip(
                                                key = "sc_off_tag_${tag.id}_${status.name}",
                                                label = "$prefix${tag.name}",
                                                onRemove = {
                                                    localFloatInRevealActive = true
                                                    selectedTags.remove(tag.id)
                                                }
                                            )
                                        )
                                    }
                                    if (trimmed.isNotEmpty()) {
                                        val clauses = OnlineQueryCompiler.splitRemovableQueryClauses(trimmed)
                                        if (clauses.isNotEmpty()) {
                                            clauses.forEachIndexed { idx, clause ->
                                                chips.add(
                                                    LucianActiveFilterChip(
                                                        key = "sc_off_q_${idx}_${clause.rawClause}",
                                                        label = clause.displayLabel,
                                                        onRemove = {
                                                            localFloatInRevealActive = true
                                                            queryText = clause.remainingQuery
                                                        }
                                                    )
                                                )
                                            }
                                        } else {
                                            chips.add(
                                                LucianActiveFilterChip(
                                                    key = "sc_off_query_all",
                                                    label = "\"$trimmed\"",
                                                    onRemove = {
                                                        localFloatInRevealActive = true
                                                        queryText = ""
                                                    }
                                                )
                                            )
                                        }
                                    }
                                    chips
                                }
                                var looseningSuggestions by remember(trimmed, selectedTagSnapshot, offlineItems.size) {
                                    mutableStateOf<List<LucianFilterLooseningSuggestion>>(emptyList())
                                }
                                var typoSuggestion by remember(trimmed, selectedTagSnapshot, offlineItems.size) {
                                    mutableStateOf<Pair<String, String>?>(null)
                                }

                                LaunchedEffect(trimmed, selectedTagSnapshot, offlineItems) {
                                    val computed = withContext(Dispatchers.Default) {
                                        val searchLimit = offlineItems.size.coerceAtLeast(500)
                                        val queryMatchedPool = if (trimmed.isEmpty()) {
                                            offlineItems
                                        } else {
                                            container.gallerySearchIndex.searchLocalGalleries(
                                                query = trimmed,
                                                items = offlineItems,
                                                limit = searchLimit
                                            )
                                        }
                                        val candidates = ArrayList<LucianFilterLooseningSuggestion>()
                                        selectedTagSnapshot.forEach { (tag, status) ->
                                            val withoutTag = selectedTagSnapshot.filterNot { it.first.id == tag.id }
                                            val count = queryMatchedPool.count { item ->
                                                matchesSelectedLocalTags(item.tags, item.language, withoutTag)
                                            }
                                            if (count > 0) {
                                                val prefix = if (status == TagStatus.AVOIDED) "−" else ""
                                                candidates.add(
                                                    LucianFilterLooseningSuggestion(
                                                        key = "drop_sc_off_tag_${tag.id}_${status.name}",
                                                        filterLabel = "$prefix${tag.name}",
                                                        predictedCount = count,
                                                        onApply = {
                                                            localFloatInRevealActive = true
                                                            selectedTags.remove(tag.id)
                                                        }
                                                    )
                                                )
                                            }
                                        }

                                        var addedClauseMatch = false
                                        if (trimmed.isNotEmpty()) {
                                            val clauses = OnlineQueryCompiler.splitRemovableQueryClauses(trimmed)
                                            if (clauses.isNotEmpty()) {
                                                clauses.forEachIndexed { idx, clause ->
                                                    val searched = container.gallerySearchIndex.searchLocalGalleries(
                                                        query = clause.remainingQuery,
                                                        items = offlineItems,
                                                        limit = searchLimit
                                                    )
                                                    val count = if (selectedTagSnapshot.isEmpty()) {
                                                        searched.size
                                                    } else {
                                                        searched.count { item ->
                                                            matchesSelectedLocalTags(
                                                                item.tags,
                                                                item.language,
                                                                selectedTagSnapshot
                                                            )
                                                        }
                                                    }
                                                    if (count > 0) {
                                                        addedClauseMatch = true
                                                        candidates.add(
                                                            LucianFilterLooseningSuggestion(
                                                                key = "drop_sc_off_q_${idx}_${clause.rawClause}",
                                                                filterLabel = clause.displayLabel,
                                                                predictedCount = count,
                                                                onApply = {
                                                                    localFloatInRevealActive = true
                                                                    queryText = clause.remainingQuery
                                                                }
                                                            )
                                                        )
                                                    }
                                                }
                                            }
                                            if (!addedClauseMatch) {
                                                val withoutQueryCount = if (selectedTagSnapshot.isEmpty()) {
                                                    offlineItems.size
                                                } else {
                                                    offlineItems.count { item ->
                                                        matchesSelectedLocalTags(
                                                            item.tags,
                                                            item.language,
                                                            selectedTagSnapshot
                                                        )
                                                    }
                                                }
                                                if (withoutQueryCount > 0) {
                                                    candidates.add(
                                                        LucianFilterLooseningSuggestion(
                                                            key = "drop_sc_off_query_all",
                                                            filterLabel = "\"$trimmed\"",
                                                            predictedCount = withoutQueryCount,
                                                            onApply = {
                                                                localFloatInRevealActive = true
                                                                queryText = ""
                                                            }
                                                        )
                                                    )
                                                }
                                            }
                                        }

                                        var resolvedTypo: Pair<String, String>? = null
                                        if (trimmed.isNotEmpty()) {
                                            val recovery = runSuspendCatching {
                                                OnlineQueryCompiler.buildZeroResultRecovery(
                                                    rawQuery = trimmed,
                                                    tagSearchIndex = container.tagSearchIndex,
                                                    limit = 4
                                                )
                                            }.getOrNull()
                                            if (recovery != null) {
                                                val typoCandidates = LinkedHashSet<String>()
                                                recovery.combinedQuery?.compiledQuery?.let { typoCandidates.add(it) }
                                                recovery.suggestedTags.forEach { typoCandidates.add(it.name) }
                                                for (cand in typoCandidates) {
                                                    if (cand.equals(trimmed, ignoreCase = true)) continue
                                                    val searched = container.gallerySearchIndex.searchLocalGalleries(
                                                        query = cand,
                                                        items = offlineItems,
                                                        limit = searchLimit
                                                    )
                                                    val count = if (selectedTagSnapshot.isEmpty()) {
                                                        searched.size
                                                    } else {
                                                        searched.count { item ->
                                                            matchesSelectedLocalTags(
                                                                item.tags,
                                                                item.language,
                                                                selectedTagSnapshot
                                                            )
                                                        }
                                                    }
                                                    if (count > 0) {
                                                        resolvedTypo = "Did you mean \"$cand\"? ($count)" to cand
                                                        break
                                                    }
                                                }
                                            }
                                        }

                                        val topTwo = candidates
                                            .filter { (it.predictedCount ?: 0) > 0 }
                                            .sortedByDescending { it.predictedCount ?: 0 }
                                            .take(2)
                                        topTwo to resolvedTypo
                                    }
                                    looseningSuggestions = computed.first
                                    typoSuggestion = computed.second
                                }

                                val resetOfflineLocalFilters: () -> Unit = {
                                    localFloatInRevealActive = true
                                    queryText = ""
                                    selectedTags.clear()
                                }
                                LucianEmptySearchRecovery(
                                    headline = "No matching offline galleries",
                                    subtitle = when {
                                        looseningSuggestions.isNotEmpty() ->
                                            "0 of ${offlineItems.size} offline galleries match. Remove one filter to reveal matches."
                                        trimmed.isNotEmpty() ->
                                            "0 of ${offlineItems.size} offline galleries matched \"$trimmed\"."
                                        else ->
                                            "0 of ${offlineItems.size} offline galleries matched the selected tags."
                                    },
                                    activeFilters = activeFilterChips,
                                    looseningSuggestions = looseningSuggestions,
                                    typoSuggestionLabel = typoSuggestion?.first,
                                    onApplyTypoSuggestion = typoSuggestion?.second?.let { suggested ->
                                        {
                                            localFloatInRevealActive = true
                                            queryText = suggested
                                        }
                                    },
                                    fallbackActionLabel = if (onlineQuery.isNotEmpty()) {
                                        "Search Online for \"$onlineQuery\""
                                    } else {
                                        null
                                    },
                                    onFallbackAction = if (onlineQuery.isNotEmpty()) {
                                        { submitCompiledQuery(onlineQuery) }
                                    } else {
                                        null
                                    },
                                    onResetFilters = if (activeFilterChips.size >= 2) resetOfflineLocalFilters else null
                                )
                            } else {
                                FluentEmptyState(
                                    title = "No offline galleries",
                                    subtitle = "Downloaded folders and CBZ/ZIP/PDF archives appear here for instant offline search.",
                                    emptyKind = FluentEmptyKind.DOWNLOADED
                                )
                            }
                        }
                        }
                    } else {
                        itemsIndexed(
                            items = distinctOfflineResults,
                            key = { _, it -> "sc_off_${it.folderPath}" },
                            contentType = { _, _ -> "scoped_offline_row" }
                        ) { itemIdx, localItem ->
                            val summary = remember(localItem) { localItem.toSummary() }
                            val subtitleMeta = remember(localItem) {
                                LibraryShelfPolicy.formatLocalItemSubtitle(localItem)
                            }
                            val resolvedResume = LibraryShelfPolicy.resolveResumePageForLocalItem(
                                localItem,
                                resumeById,
                                archiveResumeByPath
                            )
                            FluentGalleryDetailedRow(
                                gallery = summary,
                                modifier = Modifier
                                    .then(lucianAnimateItem())
                                    .lucianStaggeredFloatIn(
                                        index = itemIdx,
                                        enabled = localFloatInRevealActive && itemIdx <= 8
                                    ),
                                enableSharedCover = false,
                                isDownloaded = true,
                                localCoverPath = localItem.coverFilePath,
                                resumePage = resolvedResume,
                                subtitleMeta = subtitleMeta,
                                isHiddenForPeek = backdropState.isPeekingCard(summary.id, localItem.folderPath) || contextMenuTarget?.matchesCard(summary.id, localItem.folderPath) == true,
                                onResumeClick = if (onOpenReaderDirect != null) {
                                    {
                                        cancelPendingDismissAndKeepVisible()
                                        focusManager.clearFocus(force = true)
                                        keyboardController?.hide()
                                        onOpenReaderDirect(
                                            localItem.id.coerceAtLeast(0),
                                            resolvedResume.coerceAtLeast(1),
                                            localItem.folderPath
                                        )
                                    }
                                } else null,
                                onLongClickWithBounds = { bounds ->
                                    focusManager.clearFocus(force = true)
                                    keyboardController?.hide()
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    contextMenuTarget = GalleryContextMenuTarget(
                                        gallery = summary,
                                        anchorBoundsInRoot = bounds,
                                        localPath = localItem.folderPath,
                                        isDownloaded = true,
                                        localCoverPath = localItem.coverFilePath,
                                        isFavorite = localItem.id > 0 && localItem.id in favIdsSnapshot,
                                        resumePage = resolvedResume,
                                        displayMode = LibraryDisplayMode.DETAILED_LIST,
                                        showTitles = settings.showTitles,
                                        subtitleMeta = subtitleMeta,
                                        localItemForExport = localItem
                                    )
                                },
                                onClick = {
                                    cancelPendingDismissAndKeepVisible()
                                    focusManager.clearFocus(force = true)
                                    keyboardController?.hide()
                                    if (onOpenLocalGallery != null) {
                                        onOpenLocalGallery(localItem)
                                    } else if (localItem.id > 0) {
                                        onOpenGalleryById(localItem.id)
                                    }
                                }
                            )
                        }
                    }
                } else {
                    val favoriteEvalPending = !favoritePoolLoaded || evaluatedFavoriteKey != currentScopedEvalKey
                    if (distinctFavoriteResults.isEmpty()) {
                        if (!favoritePoolLoaded) {
                            item(key = "fav_scope_loading") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 48.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(24.dp),
                                        strokeWidth = 2.5.dp,
                                        color = fluent.accent
                                    )
                                }
                            }
                        } else if (!favoriteEvalPending) {
                        item(key = "fav_scope_empty") {
                            val hasLocalCriteria = trimmed.isNotEmpty() || selectedTagSnapshot.isNotEmpty()
                            if (favoritePool.isNotEmpty() && hasLocalCriteria) {
                                val onlineQuery = buildCompiledSearchQuery(trimmed).ifBlank { trimmed }
                                val activeFilterChips = remember(trimmed, selectedTagSnapshot) {
                                    val chips = ArrayList<LucianActiveFilterChip>()
                                    selectedTagSnapshot.forEach { (tag, status) ->
                                        val prefix = if (status == TagStatus.AVOIDED) "−" else ""
                                        chips.add(
                                            LucianActiveFilterChip(
                                                key = "sc_fav_tag_${tag.id}_${status.name}",
                                                label = "$prefix${tag.name}",
                                                onRemove = {
                                                    localFloatInRevealActive = true
                                                    selectedTags.remove(tag.id)
                                                }
                                            )
                                        )
                                    }
                                    if (trimmed.isNotEmpty()) {
                                        val clauses = OnlineQueryCompiler.splitRemovableQueryClauses(trimmed)
                                        if (clauses.isNotEmpty()) {
                                            clauses.forEachIndexed { idx, clause ->
                                                chips.add(
                                                    LucianActiveFilterChip(
                                                        key = "sc_fav_q_${idx}_${clause.rawClause}",
                                                        label = clause.displayLabel,
                                                        onRemove = {
                                                            localFloatInRevealActive = true
                                                            queryText = clause.remainingQuery
                                                        }
                                                    )
                                                )
                                            }
                                        } else {
                                            chips.add(
                                                LucianActiveFilterChip(
                                                    key = "sc_fav_query_all",
                                                    label = "\"$trimmed\"",
                                                    onRemove = {
                                                        localFloatInRevealActive = true
                                                        queryText = ""
                                                    }
                                                )
                                            )
                                        }
                                    }
                                    chips
                                }
                                var looseningSuggestions by remember(trimmed, selectedTagSnapshot, favoritePool.size) {
                                    mutableStateOf<List<LucianFilterLooseningSuggestion>>(emptyList())
                                }
                                var typoSuggestion by remember(trimmed, selectedTagSnapshot, favoritePool.size) {
                                    mutableStateOf<Pair<String, String>?>(null)
                                }

                                LaunchedEffect(trimmed, selectedTagSnapshot, favoritePool) {
                                    val computed = withContext(Dispatchers.Default) {
                                        val searchLimit = favoritePool.size.coerceAtLeast(500)
                                        val queryMatchedPool = if (trimmed.isEmpty()) {
                                            favoritePool
                                        } else {
                                            container.gallerySearchIndex.searchSummaries(
                                                corpusId = PascalGallerySearchIndex.CORPUS_FAVORITES,
                                                query = trimmed,
                                                items = favoritePool,
                                                limit = searchLimit
                                            )
                                        }
                                        val candidates = ArrayList<LucianFilterLooseningSuggestion>()
                                        selectedTagSnapshot.forEach { (tag, status) ->
                                            val withoutTag = selectedTagSnapshot.filterNot { it.first.id == tag.id }
                                            val count = queryMatchedPool.count { item ->
                                                matchesSelectedLocalTags(item.tags, item.language, withoutTag)
                                            }
                                            if (count > 0) {
                                                val prefix = if (status == TagStatus.AVOIDED) "−" else ""
                                                candidates.add(
                                                    LucianFilterLooseningSuggestion(
                                                        key = "drop_sc_fav_tag_${tag.id}_${status.name}",
                                                        filterLabel = "$prefix${tag.name}",
                                                        predictedCount = count,
                                                        onApply = {
                                                            localFloatInRevealActive = true
                                                            selectedTags.remove(tag.id)
                                                        }
                                                    )
                                                )
                                            }
                                        }

                                        var addedClauseMatch = false
                                        if (trimmed.isNotEmpty()) {
                                            val clauses = OnlineQueryCompiler.splitRemovableQueryClauses(trimmed)
                                            if (clauses.isNotEmpty()) {
                                                clauses.forEachIndexed { idx, clause ->
                                                    val searched = container.gallerySearchIndex.searchSummaries(
                                                        corpusId = PascalGallerySearchIndex.CORPUS_FAVORITES,
                                                        query = clause.remainingQuery,
                                                        items = favoritePool,
                                                        limit = searchLimit
                                                    )
                                                    val count = if (selectedTagSnapshot.isEmpty()) {
                                                        searched.size
                                                    } else {
                                                        searched.count { item ->
                                                            matchesSelectedLocalTags(
                                                                item.tags,
                                                                item.language,
                                                                selectedTagSnapshot
                                                            )
                                                        }
                                                    }
                                                    if (count > 0) {
                                                        addedClauseMatch = true
                                                        candidates.add(
                                                            LucianFilterLooseningSuggestion(
                                                                key = "drop_sc_fav_q_${idx}_${clause.rawClause}",
                                                                filterLabel = clause.displayLabel,
                                                                predictedCount = count,
                                                                onApply = {
                                                                    localFloatInRevealActive = true
                                                                    queryText = clause.remainingQuery
                                                                }
                                                            )
                                                        )
                                                    }
                                                }
                                            }
                                            if (!addedClauseMatch) {
                                                val withoutQueryCount = if (selectedTagSnapshot.isEmpty()) {
                                                    favoritePool.size
                                                } else {
                                                    favoritePool.count { item ->
                                                        matchesSelectedLocalTags(
                                                            item.tags,
                                                            item.language,
                                                            selectedTagSnapshot
                                                        )
                                                    }
                                                }
                                                if (withoutQueryCount > 0) {
                                                    candidates.add(
                                                        LucianFilterLooseningSuggestion(
                                                            key = "drop_sc_fav_query_all",
                                                            filterLabel = "\"$trimmed\"",
                                                            predictedCount = withoutQueryCount,
                                                            onApply = {
                                                                localFloatInRevealActive = true
                                                                queryText = ""
                                                            }
                                                        )
                                                    )
                                                }
                                            }
                                        }

                                        var resolvedTypo: Pair<String, String>? = null
                                        if (trimmed.isNotEmpty()) {
                                            val recovery = runSuspendCatching {
                                                OnlineQueryCompiler.buildZeroResultRecovery(
                                                    rawQuery = trimmed,
                                                    tagSearchIndex = container.tagSearchIndex,
                                                    limit = 4
                                                )
                                            }.getOrNull()
                                            if (recovery != null) {
                                                val typoCandidates = LinkedHashSet<String>()
                                                recovery.combinedQuery?.compiledQuery?.let { typoCandidates.add(it) }
                                                recovery.suggestedTags.forEach { typoCandidates.add(it.name) }
                                                for (cand in typoCandidates) {
                                                    if (cand.equals(trimmed, ignoreCase = true)) continue
                                                    val searched = container.gallerySearchIndex.searchSummaries(
                                                        corpusId = PascalGallerySearchIndex.CORPUS_FAVORITES,
                                                        query = cand,
                                                        items = favoritePool,
                                                        limit = searchLimit
                                                    )
                                                    val count = if (selectedTagSnapshot.isEmpty()) {
                                                        searched.size
                                                    } else {
                                                        searched.count { item ->
                                                            matchesSelectedLocalTags(
                                                                item.tags,
                                                                item.language,
                                                                selectedTagSnapshot
                                                            )
                                                        }
                                                    }
                                                    if (count > 0) {
                                                        resolvedTypo = "Did you mean \"$cand\"? ($count)" to cand
                                                        break
                                                    }
                                                }
                                            }
                                        }

                                        val topTwo = candidates
                                            .filter { (it.predictedCount ?: 0) > 0 }
                                            .sortedByDescending { it.predictedCount ?: 0 }
                                            .take(2)
                                        topTwo to resolvedTypo
                                    }
                                    looseningSuggestions = computed.first
                                    typoSuggestion = computed.second
                                }

                                val resetFavoriteLocalFilters: () -> Unit = {
                                    localFloatInRevealActive = true
                                    queryText = ""
                                    selectedTags.clear()
                                }
                                LucianEmptySearchRecovery(
                                    headline = "No matching favorites",
                                    subtitle = when {
                                        looseningSuggestions.isNotEmpty() ->
                                            "0 of ${favoritePool.size} saved favorites match. Remove one filter to reveal matches."
                                        trimmed.isNotEmpty() ->
                                            "No saved favorites matched \"$trimmed\"."
                                        else ->
                                            "No saved favorites matched the selected tags."
                                    },
                                    activeFilters = activeFilterChips,
                                    looseningSuggestions = looseningSuggestions,
                                    typoSuggestionLabel = typoSuggestion?.first,
                                    onApplyTypoSuggestion = typoSuggestion?.second?.let { suggested ->
                                        {
                                            localFloatInRevealActive = true
                                            queryText = suggested
                                        }
                                    },
                                    fallbackActionLabel = if (onlineQuery.isNotEmpty()) {
                                        "Search Online for \"$onlineQuery\""
                                    } else {
                                        null
                                    },
                                    onFallbackAction = if (onlineQuery.isNotEmpty()) {
                                        { submitCompiledQuery(onlineQuery) }
                                    } else {
                                        null
                                    },
                                    onResetFilters = if (activeFilterChips.size >= 2) resetFavoriteLocalFilters else null
                                )
                            } else {
                                FluentEmptyState(
                                    title = "No favorites saved",
                                    subtitle = "Saved favorites appear here for instant offline search.",
                                    emptyKind = FluentEmptyKind.FAVORITES
                                )
                            }
                        }
                        }
                    } else {
                        itemsIndexed(
                            items = distinctFavoriteResults,
                            key = { _, it -> "sc_fav_${it.id}" },
                            contentType = { _, _ -> "scoped_fav_row" }
                        ) { itemIdx, gallery ->
                            val localCover = localCovers[gallery.id]
                            val savedResume = resumeById[gallery.id] ?: 0
                            FluentGalleryDetailedRow(
                                gallery = gallery,
                                modifier = Modifier
                                    .then(lucianAnimateItem())
                                    .lucianStaggeredFloatIn(
                                        index = itemIdx,
                                        enabled = localFloatInRevealActive && itemIdx <= 8
                                    ),
                                enableSharedCover = false,
                                isDownloaded = localCover != null,
                                localCoverPath = localCover?.takeIf { it.isNotEmpty() },
                                resumePage = savedResume,
                                isHiddenForPeek = backdropState.isPeekingCard(gallery.id, gallery.localFolderPath) || contextMenuTarget?.matchesCard(gallery.id, gallery.localFolderPath) == true,
                                onResumeClick = if (onOpenReaderDirect != null) {
                                    {
                                        cancelPendingDismissAndKeepVisible()
                                        focusManager.clearFocus(force = true)
                                        keyboardController?.hide()
                                        val lp = container.localLibraryIndex.getRecord(gallery.id)?.directory?.absolutePath
                                            ?: gallery.localFolderPath
                                        onOpenReaderDirect(gallery.id, savedResume.coerceAtLeast(1), lp)
                                    }
                                } else null,
                                onLongClickWithBounds = { bounds ->
                                    focusManager.clearFocus(force = true)
                                    keyboardController?.hide()
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    val lp = container.localLibraryIndex.getRecord(gallery.id)?.directory?.absolutePath
                                        ?: gallery.localFolderPath
                                    contextMenuTarget = GalleryContextMenuTarget(
                                        gallery = gallery,
                                        anchorBoundsInRoot = bounds,
                                        localPath = lp,
                                        isDownloaded = localCover != null,
                                        localCoverPath = localCover?.takeIf { it.isNotEmpty() },
                                        isFavorite = gallery.id in favIdsSnapshot,
                                        resumePage = savedResume,
                                        displayMode = LibraryDisplayMode.DETAILED_LIST,
                                        showTitles = settings.showTitles,
                                        localItemForExport = offlineItemById[gallery.id]
                                    )
                                },
                                onClick = {
                                    cancelPendingDismissAndKeepVisible()
                                    focusManager.clearFocus(force = true)
                                    keyboardController?.hide()
                                    if (onOpenGallery != null) {
                                        onOpenGallery(gallery)
                                    } else {
                                        onOpenGalleryById(gallery.id)
                                    }
                                }
                            )
                        }
                    }
                }
                if (isCompactHeight && trimmed.isNotEmpty() && hasLocalResults) {
                    item(key = "scoped_search_online_cta") {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { submitCompiledQuery(trimmed) },
                            shape = RoundedCornerShape(12.dp),
                            color = fluent.accentContainer,
                            border = BorderStroke(1.dp, fluent.accent.copy(alpha = 0.55f))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_world),
                                    contentDescription = null,
                                    tint = fluent.accent,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Search Online for \"$trimmed\"",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = fluent.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(
                                    painter = painterResource(R.drawable.ic_arrow_forward),
                                    contentDescription = null,
                                    tint = fluent.accent,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
                if (canDismissOnEmptyScrim &&
                    ((activeScope == SearchScope.OFFLINE && distinctOfflineResults.size <= 2) ||
                        (activeScope == SearchScope.FAVORITES && distinctFavoriteResults.size <= 2))
                ) {
                    item(key = "scoped_empty_scrim_tail") {
                        Spacer(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(140.dp)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = { dismissSearch() }
                                )
                        )
                    }
                }
            }

            var lastOnlineCtaQuery by remember { mutableStateOf("") }
            if (trimmed.isNotEmpty()) {
                lastOnlineCtaQuery = trimmed
            }
            FluentExpandableSection(visible = !isCompactHeight && trimmed.isNotEmpty() && hasLocalResults) {
                val displayCtaQuery = trimmed.ifEmpty { lastOnlineCtaQuery }
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(enabled = trimmed.isNotEmpty()) {
                            if (trimmed.isNotEmpty()) submitCompiledQuery(trimmed)
                        },
                    shape = RoundedCornerShape(12.dp),
                    color = fluent.accentContainer,
                    border = BorderStroke(1.dp, fluent.accent.copy(alpha = 0.55f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_world),
                            contentDescription = null,
                            tint = fluent.accent,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Search Online for \"$displayCtaQuery\"",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = fluent.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            painter = painterResource(R.drawable.ic_arrow_forward),
                            contentDescription = null,
                            tint = fluent.accent,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        } else {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = if (isCompactHeight) 2.dp else 3.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FluentChip(
                label = if (activeFilterCount > 0) "Filters ($activeFilterCount)" else "Filters",
                selected = advancedOpen || activeFilterCount > 0,
                onClick = { advancedOpen = !advancedOpen }
            )
            if (activeFilterCount > 0) {
                FluentChip(
                    label = "Reset",
                    selected = false,
                    onClick = {
                        selectedTags.clear()
                        minPageText = ""
                        maxPageText = ""
                        minDateText = ""
                        maxDateText = ""
                    }
                )
            }
            if (queryText.isNotBlank()) {
                Box {
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { showSortMenu = true },
                        shape = RoundedCornerShape(10.dp),
                        color = fluent.surfaceElevated,
                        border = BorderStroke(1.dp, fluent.borderStrong)
                    ) {
                        Text(
                            text = selectedSort.displayLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = fluent.accent,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = showSortMenu && !com.kana.meta.ui.theme.LocalSessionLocked.current,
                        onDismissRequest = { showSortMenu = false }
                    ) {
                        SortType.entries.forEach { sortOpt ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = sortOpt.displayLabel,
                                        fontWeight = if (selectedSort == sortOpt) FontWeight.Bold else FontWeight.Normal,
                                        color = if (selectedSort == sortOpt) fluent.accent else fluent.textPrimary
                                    )
                                },
                                onClick = {
                                    selectedSort = sortOpt
                                    showSortMenu = false
                                }
                            )
                        }
                    }
                }
            }
        }

        var lastClipboardTarget by remember { mutableStateOf<GalleryCodeJumpTarget?>(null) }
        if (clipboardJumpTarget != null) {
            lastClipboardTarget = clipboardJumpTarget
        }
        FluentExpandableSection(visible = queryText.isBlank() && clipboardJumpTarget != null) {
            val detectedTarget = clipboardJumpTarget ?: lastClipboardTarget
            if (detectedTarget != null) {
                val clipLabel = if (detectedTarget.pageOneBased != null) {
                    "Paste & Open #${detectedTarget.galleryId} · Page ${detectedTarget.pageOneBased} from clipboard"
                } else {
                    "Paste & Open #${detectedTarget.galleryId} from clipboard"
                }
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 3.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { openJumpTarget(detectedTarget) },
                    shape = RoundedCornerShape(12.dp),
                    color = fluent.accentContainer,
                    border = BorderStroke(1.dp, fluent.accent)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_hashtag),
                            contentDescription = null,
                            tint = fluent.accent,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = clipLabel,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = fluent.textPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            painter = painterResource(R.drawable.ic_arrow_forward),
                            contentDescription = null,
                            tint = fluent.accent,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }

        val sortSegments = remember {
            SortType.entries.map { sort ->
                FluentTabSegment(key = sort.prefValue, label = sort.displayLabel)
            }
        }
        val categorySegments = remember {
            AdvancedCategories.map { (type, label) ->
                FluentTabSegment(key = type.id.toString(), label = label)
            }
        }
        val timeUnitSegments = remember {
            Ranges.TimeUnit.entries.map { unit ->
                FluentTabSegment(key = unit.code.toString(), label = unit.label)
            }
        }
        val dateFilterSegments = remember {
            SearchHistoryDateFilter.entries.map { filter ->
                FluentTabSegment(key = filter.name, label = filter.label)
            }
        }

        FluentExpandableSection(visible = queryText.isBlank() && !isCompactHeight) {
            FluentSegmentedTabPill(
                segments = sortSegments,
                selectedIndex = SortType.entries.indexOf(selectedSort).coerceAtLeast(0),
                onSelectIndex = { idx ->
                    SortType.entries.getOrNull(idx)?.let { selectedSort = it }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                scrollable = true,
                compact = true
            )
        }

        val visibleSuggestions = remember(typedSuggestions, selectedTags.size) {
            typedSuggestions
                .filterNot { selectedTags.containsKey(it.tag.id) }
                .distinctBy { Triple(it.tag.type.id, it.tag.id, it.excluded) }
        }
        val distinctMatchingRecent = remember(matchingRecentSearches) {
            matchingRecentSearches.distinctBy { it.normalizedKey }
        }
        val distinctLiveOfflineMatches = remember(liveOfflinePreviewMatches) {
            liveOfflinePreviewMatches.distinctBy { it.folderPath }
        }
        val isActivelyTyping = queryText.isNotBlank()
        val onlineStage = when {
            isActivelyTyping -> OnlineSearchStage.LIVE_SUGGESTIONS
            recentSearches.isNotEmpty() -> OnlineSearchStage.IDLE_RECENT
            else -> OnlineSearchStage.IDLE_EMPTY
        }

        val emitOnlineSharedHeaderItems: LazyListScope.() -> Unit = {
            if (queryText.isBlank() && isCompactHeight) {
                item(key = "compact_sort_row", contentType = "sort_row") {
                    FluentSegmentedTabPill(
                        segments = sortSegments,
                        selectedIndex = SortType.entries.indexOf(selectedSort).coerceAtLeast(0),
                        onSelectIndex = { idx ->
                            SortType.entries.getOrNull(idx)?.let { selectedSort = it }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        scrollable = true,
                        compact = true
                    )
                }
            }
            if (directJumpTarget != null) {
                item(key = "direct_id_jump") {
                    val onlineJumpLabel = if (directJumpTarget.pageOneBased != null) {
                        "Open Gallery #${directJumpTarget.galleryId} · Page ${directJumpTarget.pageOneBased} directly"
                    } else {
                        "Open Gallery #${directJumpTarget.galleryId} directly"
                    }
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { openJumpTarget(directJumpTarget) },
                        shape = RoundedCornerShape(14.dp),
                        color = fluent.accentContainer,
                        border = BorderStroke(1.dp, fluent.accent)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_hashtag),
                                contentDescription = null,
                                tint = fluent.accent,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = onlineJumpLabel,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.textPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                painter = painterResource(R.drawable.ic_arrow_forward),
                                contentDescription = null,
                                tint = fluent.accent,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            item(key = "selected_tags_bar") {
                FluentExpandableSection(visible = selectedTags.isNotEmpty()) {
                    FluentCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Active Tag Filters (${selectedTags.size})",
                                style = MaterialTheme.typography.titleSmall,
                                color = fluent.textPrimary
                            )
                            TextButton(onClick = { selectedTags.clear() }) {
                                Text("Clear")
                            }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            selectedTags.values.forEach { (tag, status) ->
                                val isAvoid = status == TagStatus.AVOIDED
                                val countLabel = OnlineQueryCompiler.formatCompactCount(tag.count).ifEmpty { null }
                                LucianTagChip(
                                    label = tag.name,
                                    state = if (isAvoid) {
                                        LucianTagChipState.EXCLUDED
                                    } else {
                                        LucianTagChipState.INCLUDED
                                    },
                                    onClick = { selectedTags.remove(tag.id) },
                                    subtitle = countLabel,
                                    onLongClick = {
                                        ClipboardFeedbackHelper.copyWithFeedback(
                                            context = context,
                                            haptic = haptic,
                                            statusFeedback = container.statusFeedback,
                                            label = "Tag",
                                            rawValue = tag.name,
                                            stripCountSuffix = false
                                        )
                                    },
                                    stateDescriptionText = if (isAvoid) {
                                        "Excluded, tap to remove"
                                    } else {
                                        "Included, tap to remove"
                                    },
                                    strikeThroughExcluded = true
                                )
                            }
                        }
                    }
                }
            }

            item(key = "advanced_panel") {
                FluentExpandableSection(visible = advancedOpen) {
                    FluentCard {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(
                                text = "Advanced Filters",
                                style = MaterialTheme.typography.titleMedium,
                                color = fluent.textPrimary
                            )
                            FluentSegmentedTabPill(
                                segments = categorySegments,
                                selectedIndex = AdvancedCategories.indexOfFirst { it.first == activeCategory }.coerceAtLeast(0),
                                onSelectIndex = { idx ->
                                    AdvancedCategories.getOrNull(idx)?.let { activeCategory = it.first }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                scrollable = true,
                                compact = true
                            )
                            OutlinedTextField(
                                value = tagFilterQuery,
                                onValueChange = { tagFilterQuery = it },
                                placeholder = { Text("Filter ${activeCategory.single} tags...") },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .registerFocusedTextFieldBounds()
                            )
                            DirectionalContentTransition(
                                targetState = activeCategory,
                                orderSelector = { cat ->
                                    AdvancedCategories.indexOfFirst { it.first == cat }.coerceAtLeast(0)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .animateContentSize(
                                        animationSpec = LucianMotionTokens.tweenOrInstant(
                                            durationMillis = 240,
                                            easing = LucianMotionTokens.Ease,
                                            reduceMotion = reduceMotion
                                        )
                                    ),
                                label = "advanced_autocomplete_tags"
                            ) { category ->
                                val categoryTags = tagsByCategory[category].orEmpty()
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    categoryTags.forEach { tag ->
                                        val status = selectedTags[tag.id]?.second ?: TagStatus.DEFAULT
                                        val chipState = when (status) {
                                            TagStatus.ACCEPTED -> LucianTagChipState.INCLUDED
                                            TagStatus.AVOIDED -> LucianTagChipState.EXCLUDED
                                            TagStatus.DEFAULT -> LucianTagChipState.NEUTRAL
                                        }
                                        val countLabel = OnlineQueryCompiler.formatCompactCount(tag.count).ifEmpty { null }
                                        val stateDesc = when (status) {
                                            TagStatus.ACCEPTED -> "Included"
                                            TagStatus.AVOIDED -> "Excluded"
                                            TagStatus.DEFAULT -> "Not selected"
                                        }
                                        LucianTagChip(
                                            label = tag.name,
                                            state = chipState,
                                            onClick = {
                                                val next = status.nextCycle()
                                                if (next == TagStatus.DEFAULT) {
                                                    selectedTags.remove(tag.id)
                                                } else {
                                                    selectedTags[tag.id] = tag to next
                                                }
                                            },
                                            subtitle = countLabel,
                                            onLongClick = {
                                                ClipboardFeedbackHelper.copyWithFeedback(
                                                    context = context,
                                                    haptic = haptic,
                                                    statusFeedback = container.statusFeedback,
                                                    label = "Tag",
                                                    rawValue = tag.name,
                                                    stripCountSuffix = false
                                                )
                                            },
                                            stateDescriptionText = stateDesc,
                                            strikeThroughExcluded = true
                                        )
                                    }
                                }
                            }

                            Text(
                                text = "Page Count Range",
                                style = MaterialTheme.typography.titleSmall,
                                color = fluent.textSecondary
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedTextField(
                                    value = minPageText,
                                    onValueChange = { minPageText = it.filter(Char::isDigit) },
                                    label = { Text("Min pages") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier
                                        .weight(1f)
                                        .registerFocusedTextFieldBounds()
                                )
                                OutlinedTextField(
                                    value = maxPageText,
                                    onValueChange = { maxPageText = it.filter(Char::isDigit) },
                                    label = { Text("Max pages") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier
                                        .weight(1f)
                                        .registerFocusedTextFieldBounds()
                                )
                            }

                            Text(
                                text = "Upload Date Range",
                                style = MaterialTheme.typography.titleSmall,
                                color = fluent.textSecondary
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedTextField(
                                    value = minDateText,
                                    onValueChange = { minDateText = it.filter(Char::isDigit) },
                                    label = { Text("From (${minDateUnit.label})") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier
                                        .weight(1f)
                                        .registerFocusedTextFieldBounds()
                                )
                                OutlinedTextField(
                                    value = maxDateText,
                                    onValueChange = { maxDateText = it.filter(Char::isDigit) },
                                    label = { Text("To (${maxDateUnit.label})") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier
                                        .weight(1f)
                                        .registerFocusedTextFieldBounds()
                                )
                            }
                            FluentSegmentedTabPill(
                                segments = timeUnitSegments,
                                selectedIndex = Ranges.TimeUnit.entries.indexOf(minDateUnit).coerceAtLeast(0),
                                onSelectIndex = { idx ->
                                    Ranges.TimeUnit.entries.getOrNull(idx)?.let { unit ->
                                        minDateUnit = unit
                                        maxDateUnit = unit
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                scrollable = false,
                                compact = true
                            )
                        }
                    }
                }
            }
        }

        AnimatedContent(
            targetState = onlineStage,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            transitionSpec = {
                fadeIn(
                    LucianMotionTokens.tweenOrInstant(
                        durationMillis = if (reduceMotion) 110 else 200,
                        easing = LucianMotionTokens.Ease,
                        reduceMotion = false
                    )
                ) togetherWith fadeOut(
                    LucianMotionTokens.tweenOrInstant(
                        durationMillis = if (reduceMotion) 90 else 150,
                        easing = LucianMotionTokens.Ease,
                        reduceMotion = false
                    )
                )
            },
            label = "online_search_stage"
        ) { stage ->
            when (stage) {
                OnlineSearchStage.LIVE_SUGGESTIONS -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .dismissKeyboardOnInteraction(),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        emitOnlineSharedHeaderItems()
                        if (distinctMatchingRecent.isNotEmpty()) {
                            item(key = "live_matching_history_hdr", contentType = "live_section_hdr") {
                                Text(
                                    text = "Matching Past Searches",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = fluent.textTertiary,
                                    modifier = Modifier
                                        .then(lucianAnimateItem())
                                        .padding(horizontal = 4.dp, vertical = 2.dp)
                                )
                            }
                            items(
                                items = distinctMatchingRecent,
                                key = { "live_hist_${it.normalizedKey}" },
                                contentType = { "live_history_row" }
                            ) { histItem ->
                                val highlightedHist = remember(histItem.query, activeHighlightNeedle, fluent.accent) {
                                    buildHighlightedMatchText(histItem.query, activeHighlightNeedle, fluent.accent)
                                }
                                Surface(
                                    modifier = Modifier
                                        .then(lucianAnimateItem())
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable {
                                            queryText = histItem.query
                                            val directTarget = GalleryCodeJumpPolicy.parseJumpTarget(histItem.query)
                                            if (directTarget != null && !hasActiveOnlineFilters) {
                                                openJumpTarget(directTarget)
                                            } else {
                                                submitCompiledQuery(histItem.query)
                                            }
                                        },
                                    shape = RoundedCornerShape(12.dp),
                                    color = fluent.surface,
                                    border = BorderStroke(1.dp, fluent.border)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_access_time),
                                            contentDescription = null,
                                            tint = fluent.textTertiary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = highlightedHist,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = fluent.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        IconButton(
                                            onClick = {
                                                val nextVal = "${histItem.query.trimEnd()} "
                                                queryText = nextVal
                                                queryFieldValue = TextFieldValue(nextVal, TextRange(nextVal.length))
                                                runCatching { searchFocusRequester.requestFocus() }
                                                keyboardController?.show()
                                            },
                                            modifier = Modifier.size(40.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.NorthWest,
                                                contentDescription = "Insert into search box",
                                                tint = fluent.textSecondary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (visibleSuggestions.isNotEmpty()) {
                            val isExcluding = visibleSuggestions.firstOrNull()?.excluded == true
                            item(key = "live_entities_hdr", contentType = "live_section_hdr") {
                                Text(
                                    text = if (isExcluding) "Exclude Entities" else "Suggested Entities",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isExcluding) fluent.danger else fluent.textTertiary,
                                    modifier = Modifier
                                        .then(lucianAnimateItem())
                                        .padding(horizontal = 4.dp, vertical = 2.dp)
                                )
                            }
                            items(
                                items = visibleSuggestions,
                                key = { "live_sug_${it.tag.type.id}_${it.tag.id}_${it.excluded}" },
                                contentType = { "live_suggestion_row" }
                            ) { suggestion ->
                                val tag = suggestion.tag
                                val badgeLabel = OnlineQueryCompiler.typeBadgeLabel(tag.type)
                                val countLabel = OnlineQueryCompiler.formatCompactCount(tag.count)
                                var showEntityMenu by remember(tag.type.id, tag.id, suggestion.excluded) { mutableStateOf(false) }
                                val highlightedName = remember(tag.name, activeHighlightNeedle, fluent.accent, fluent.danger, suggestion.excluded) {
                                    buildHighlightedMatchText(
                                        fullText = tag.name,
                                        needle = activeHighlightNeedle,
                                        highlightColor = if (suggestion.excluded) fluent.danger else fluent.accent
                                    )
                                }
                                val rowBg = if (suggestion.excluded) fluent.danger.copy(alpha = 0.10f) else fluent.surface
                                val rowBorder = if (suggestion.excluded) fluent.danger.copy(alpha = 0.55f) else fluent.border
                                val badgeBg = if (suggestion.excluded) fluent.danger.copy(alpha = 0.20f) else fluent.accentContainer
                                val badgeColor = if (suggestion.excluded) fluent.danger else fluent.accent

                                fun insertEntityQualifier(excludedOverride: Boolean) {
                                    val formatted = OnlineQueryCompiler.formatTagForApiV2(tag = tag, excluded = excludedOverride)
                                    val updated = replaceSpanWithQualifierInQuery(
                                        rawQuery = queryText,
                                        span = suggestion.replaceSpan,
                                        formattedQualifier = formatted
                                    )
                                    queryText = updated
                                    queryFieldValue = TextFieldValue(updated, TextRange(updated.length))
                                    runCatching { searchFocusRequester.requestFocus() }
                                    keyboardController?.show()
                                }

                                Box(modifier = Modifier.then(lucianAnimateItem())) {
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 50.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .combinedClickable(
                                                onClick = {
                                                    val status = if (suggestion.excluded) TagStatus.AVOIDED else TagStatus.ACCEPTED
                                                    val remaining = PascalGallerySearchIndex.removeSpanFromQuery(
                                                        queryText,
                                                        suggestion.replaceSpan
                                                    )
                                                    val finalQuery = buildCompiledSearchQuery(
                                                        rawInput = remaining,
                                                        extraEntity = tag to status
                                                    )
                                                    if (finalQuery.isNotEmpty()) {
                                                        submitCompiledQuery(finalQuery)
                                                    }
                                                },
                                                onLongClick = {
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    showEntityMenu = true
                                                }
                                            ),
                                        shape = RoundedCornerShape(12.dp),
                                        color = rowBg,
                                        border = BorderStroke(1.dp, rowBorder)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Surface(
                                                shape = RoundedCornerShape(7.dp),
                                                color = badgeBg
                                            ) {
                                                Text(
                                                    text = if (suggestion.excluded) "- $badgeLabel" else badgeLabel,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = badgeColor,
                                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                                )
                                            }
                                            Text(
                                                text = highlightedName,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = fluent.textPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            if (countLabel.isNotEmpty()) {
                                                Text(
                                                    text = countLabel,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = fluent.textTertiary,
                                                    maxLines = 1
                                                )
                                            }
                                            IconButton(
                                                onClick = { insertEntityQualifier(suggestion.excluded) },
                                                modifier = Modifier.size(40.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.NorthWest,
                                                    contentDescription = "Insert ${tag.name} into query",
                                                    tint = fluent.textSecondary,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                    }
                                    DropdownMenu(
                                        expanded = showEntityMenu && !com.kana.meta.ui.theme.LocalSessionLocked.current,
                                        onDismissRequest = { showEntityMenu = false }
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("Insert + ${tag.name}") },
                                            onClick = {
                                                showEntityMenu = false
                                                insertEntityQualifier(excludedOverride = false)
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Exclude - ${tag.name}", color = fluent.danger) },
                                            onClick = {
                                                showEntityMenu = false
                                                insertEntityQualifier(excludedOverride = true)
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Copy \"${tag.name}\"") },
                                            onClick = {
                                                showEntityMenu = false
                                                ClipboardFeedbackHelper.copyWithFeedback(
                                                    context = context,
                                                    haptic = haptic,
                                                    statusFeedback = container.statusFeedback,
                                                    label = badgeLabel,
                                                    rawValue = tag.name,
                                                    stripCountSuffix = false
                                                )
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        if (distinctLiveOfflineMatches.isNotEmpty()) {
                            item(key = "live_offline_preview_hdr", contentType = "live_section_hdr") {
                                Row(
                                    modifier = Modifier
                                        .then(lucianAnimateItem())
                                        .fillMaxWidth()
                                        .padding(horizontal = 4.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "In Your Offline Library",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = fluent.textTertiary
                                    )
                                    Text(
                                        text = "View all in Offline",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = fluent.accent,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .clickable { searchScope = SearchScope.OFFLINE }
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            items(
                                items = distinctLiveOfflineMatches,
                                key = { "live_off_prev_${it.folderPath}" },
                                contentType = { "live_offline_preview_row" }
                            ) { localItem ->
                                val coverReq = remember(context, localItem.coverFilePath) {
                                    CoverImageRequestFactory.build(context, localItem.coverFilePath.orEmpty())
                                }
                                val resolvedResume = LibraryShelfPolicy.resolveResumePageForLocalItem(
                                    localItem,
                                    resumeById,
                                    archiveResumeByPath
                                )
                                val metaLine = remember(localItem) {
                                    LibraryShelfPolicy.formatLocalItemSubtitle(localItem)
                                }
                                val summary = remember(localItem) { localItem.toSummary() }
                                val rowCoordsRef = remember(localItem.folderPath) { arrayOfNulls<LayoutCoordinates>(1) }
                                val isHiddenForPeek = backdropState.isPeekingCard(summary.id, localItem.folderPath) || contextMenuTarget?.matchesCard(summary.id, localItem.folderPath) == true
                                Surface(
                                    modifier = Modifier
                                        .then(lucianAnimateItem())
                                        .fillMaxWidth()
                                        .onPlaced { rowCoordsRef[0] = it }
                                        .graphicsLayer { alpha = if (isHiddenForPeek) 0f else 1f }
                                        .clip(RoundedCornerShape(12.dp))
                                        .combinedClickable(
                                            onClick = {
                                                cancelPendingDismissAndKeepVisible()
                                                focusManager.clearFocus(force = true)
                                                keyboardController?.hide()
                                                if (onOpenLocalGallery != null) {
                                                    onOpenLocalGallery(localItem)
                                                } else if (localItem.id > 0) {
                                                    onOpenGalleryById(localItem.id)
                                                }
                                            },
                                            onLongClick = {
                                                focusManager.clearFocus(force = true)
                                                keyboardController?.hide()
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                val coords = rowCoordsRef[0]
                                                val bounds = if (coords != null && coords.isAttached) {
                                                    val pos = coords.positionInRoot()
                                                    Rect(
                                                        left = pos.x,
                                                        top = pos.y,
                                                        right = pos.x + coords.size.width.toFloat(),
                                                        bottom = pos.y + coords.size.height.toFloat()
                                                    )
                                                } else {
                                                    Rect.Zero
                                                }
                                                contextMenuTarget = GalleryContextMenuTarget(
                                                    gallery = summary,
                                                    anchorBoundsInRoot = bounds,
                                                    localPath = localItem.folderPath,
                                                    isDownloaded = true,
                                                    localCoverPath = localItem.coverFilePath,
                                                    isFavorite = localItem.id > 0 && localItem.id in favIdsSnapshot,
                                                    resumePage = resolvedResume,
                                                    displayMode = LibraryDisplayMode.DETAILED_LIST,
                                                    showTitles = settings.showTitles,
                                                    subtitleMeta = metaLine,
                                                    localItemForExport = localItem
                                                )
                                            }
                                        ),
                                    shape = RoundedCornerShape(12.dp),
                                    color = fluent.surface,
                                    border = BorderStroke(1.dp, fluent.border)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .width(38.dp)
                                                .aspectRatio(100f / 140f)
                                                .clip(RoundedCornerShape(7.dp))
                                                .background(fluent.sunken)
                                        ) {
                                            if (coverReq != null) {
                                                AsyncImage(
                                                    model = coverReq,
                                                    contentDescription = localItem.title,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                            }
                                        }
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(2.dp)
                                        ) {
                                            Text(
                                                text = localItem.title,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Medium,
                                                color = fluent.textPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = metaLine,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = fluent.textSecondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        if (onOpenReaderDirect != null) {
                                            Surface(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(9.dp))
                                                    .clickable {
                                                        cancelPendingDismissAndKeepVisible()
                                                        focusManager.clearFocus(force = true)
                                                        keyboardController?.hide()
                                                        onOpenReaderDirect(
                                                            localItem.id.coerceAtLeast(0),
                                                            resolvedResume.coerceAtLeast(1),
                                                            localItem.folderPath
                                                        )
                                                    },
                                                shape = RoundedCornerShape(9.dp),
                                                color = fluent.accentContainer,
                                                border = BorderStroke(1.dp, fluent.accent)
                                            ) {
                                                Text(
                                                    text = if (resolvedResume > 1) "P.$resolvedResume ▶" else "Read ▶",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = fluent.accent,
                                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                OnlineSearchStage.IDLE_RECENT -> {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .dismissKeyboardOnInteraction()
                            .pointerInput(listState) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(
                                        requireUnconsumed = false,
                                        pass = PointerEventPass.Initial
                                    )
                                    val initialBeforePad = listState.layoutInfo.beforeContentPadding.toFloat()
                                    val initialAnchor = resolveHistoryRowIndexAtY(
                                        pointerY = down.position.y - initialBeforePad,
                                        visibleItems = listState.layoutInfo.visibleItemsInfo,
                                        keyToFlatIndex = latestKeyToIndex,
                                        snapToNearestWhenOutside = false
                                    )
                                    if (initialAnchor == null || initialAnchor !in latestFlatItems.indices) {
                                        return@awaitEachGesture
                                    }

                                    val touchSlop = viewConfiguration.touchSlop
                                    val longPressTimeoutMs = viewConfiguration.longPressTimeoutMillis
                                    var lastPosition = down.position
                                    var stillDownWithinSlop = true
                                    val endedEarly = withTimeoutOrNull(longPressTimeoutMs) {
                                        while (true) {
                                            val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                                            val change = event.changes.firstOrNull { it.id == down.id }
                                            if (change == null || !change.pressed) {
                                                stillDownWithinSlop = false
                                                return@withTimeoutOrNull true
                                            }
                                            lastPosition = change.position
                                            if ((change.position - down.position).getDistance() > touchSlop) {
                                                stillDownWithinSlop = false
                                                return@withTimeoutOrNull true
                                            }
                                        }
                                    }
                                    if (endedEarly == true || !stillDownWithinSlop) {
                                        return@awaitEachGesture
                                    }

                                    val activeBeforePad = listState.layoutInfo.beforeContentPadding.toFloat()
                                    val anchor = resolveHistoryRowIndexAtY(
                                        pointerY = lastPosition.y - activeBeforePad,
                                        visibleItems = listState.layoutInfo.visibleItemsInfo,
                                        keyToFlatIndex = latestKeyToIndex,
                                        snapToNearestWhenOutside = false
                                    ) ?: return@awaitEachGesture
                                    if (anchor !in latestFlatItems.indices) {
                                        return@awaitEachGesture
                                    }

                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    focusManager.clearFocus(force = true)
                                    keyboardController?.hide()
                                    selectionMode = true
                                    preDragSelectedKeys = selectedHistoryKeys.keys.toSet()
                                    dragAnchorIndex = anchor
                                    lastDraggedIndex = anchor
                                    dragPointerY = lastPosition.y
                                    isDraggingSelection = true
                                    applyContiguousRangeSelection(anchor, anchor)

                                    try {
                                        while (true) {
                                            val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                            change.consume()
                                            if (!change.pressed) {
                                                break
                                            }
                                            dragPointerY = change.position.y
                                            val beforePad = listState.layoutInfo.beforeContentPadding.toFloat()
                                            val curIdx = resolveHistoryRowIndexAtY(
                                                pointerY = dragPointerY - beforePad,
                                                visibleItems = listState.layoutInfo.visibleItemsInfo,
                                                keyToFlatIndex = latestKeyToIndex,
                                                snapToNearestWhenOutside = true
                                            )
                                            if (curIdx != null && curIdx != lastDraggedIndex) {
                                                lastDraggedIndex = curIdx
                                                applyContiguousRangeSelection(dragAnchorIndex, curIdx)
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            }
                                        }
                                    } finally {
                                        isDraggingSelection = false
                                        dragAnchorIndex = -1
                                        lastDraggedIndex = -1
                                    }
                                }
                            },
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        emitOnlineSharedHeaderItems()
                        if (!selectionMode) {
                            item(key = "recent_header") {
                                Text(
                                    text = "Recent Searches (${flatFilteredItems.size})",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = fluent.textSecondary
                                )
                            }
                        }

                        item(key = "recent_date_filter") {
                            FluentSegmentedTabPill(
                                segments = dateFilterSegments,
                                selectedIndex = SearchHistoryDateFilter.entries.indexOf(selectedDateFilter).coerceAtLeast(0),
                                onSelectIndex = { idx ->
                                    SearchHistoryDateFilter.entries.getOrNull(idx)?.let { selectedDateFilter = it }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                scrollable = SearchHistoryDateFilter.entries.size > 4,
                                compact = true
                            )
                        }

                        if (groupedSections.isEmpty()) {
                            item(key = "recent_filter_empty") {
                                Surface(
                                    modifier = Modifier
                                        .then(lucianAnimateItem())
                                        .fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    color = fluent.surface,
                                    border = BorderStroke(1.dp, fluent.border)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = "No recent searches in ${selectedDateFilter.label}",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = fluent.textSecondary,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        TextButton(onClick = { selectedDateFilter = SearchHistoryDateFilter.ALL }) {
                                            Text("Show all")
                                        }
                                    }
                                }
                            }
                        } else {
                            groupedSections.forEach { section ->
                                val distinctSectionItems = section.items.distinctBy { it.normalizedKey }
                                item(
                                    key = "${HISTORY_SECTION_KEY_PREFIX}${section.key}",
                                    contentType = "history_section"
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .then(lucianAnimateItem())
                                            .fillMaxWidth()
                                            .padding(top = 4.dp, start = 4.dp, end = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = section.title,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = fluent.textTertiary
                                        )
                                        Text(
                                            text = "${distinctSectionItems.size}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = fluent.textTertiary
                                        )
                                    }
                                }

                                items(
                                    items = distinctSectionItems,
                                    key = { "${HISTORY_ROW_KEY_PREFIX}${it.normalizedKey}" },
                                    contentType = { "recent_search" }
                                ) { item ->
                                    val isSelected = selectionMode && selectedHistoryKeys.containsKey(item.normalizedKey)
                                    val rowBg = if (isSelected) fluent.accentContainer else fluent.surface
                                    val rowBorder = if (isSelected) {
                                        BorderStroke(1.5.dp, fluent.accent)
                                    } else {
                                        BorderStroke(1.dp, fluent.border)
                                    }
                                    val relativeLabel = remember(item.timestampMs) {
                                        if (SearchHistoryGroupingPolicy.isValidTimestamp(item.timestampMs)) {
                                            FormattingUtils.formatRelativeDate(item.timestampMs)
                                        } else {
                                            ""
                                        }
                                    }

                                    Surface(
                                        modifier = Modifier
                                            .then(lucianAnimateItem())
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable {
                                                if (selectionMode) {
                                                    if (selectedHistoryKeys.containsKey(item.normalizedKey)) {
                                                        selectedHistoryKeys.remove(item.normalizedKey)
                                                    } else {
                                                        selectedHistoryKeys[item.normalizedKey] = true
                                                    }
                                                } else {
                                                    queryText = item.query
                                                    val directTarget = GalleryCodeJumpPolicy.parseJumpTarget(item.query)
                                                    if (directTarget != null && !hasActiveOnlineFilters) {
                                                        openJumpTarget(directTarget)
                                                    } else {
                                                        submitCompiledQuery(item.query)
                                                    }
                                                }
                                            },
                                        shape = RoundedCornerShape(12.dp),
                                        color = rowBg,
                                        border = rowBorder
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            if (selectionMode) {
                                                Icon(
                                                    imageVector = if (isSelected) {
                                                        Icons.Rounded.CheckCircle
                                                    } else {
                                                        Icons.Rounded.RadioButtonUnchecked
                                                    },
                                                    contentDescription = if (isSelected) "Selected" else "Not selected",
                                                    tint = if (isSelected) fluent.accent else fluent.textTertiary,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            } else {
                                                Icon(
                                                    painter = painterResource(R.drawable.ic_access_time),
                                                    contentDescription = null,
                                                    tint = fluent.textTertiary,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }

                                            Column(
                                                modifier = Modifier.weight(1f),
                                                verticalArrangement = Arrangement.spacedBy(1.dp)
                                            ) {
                                                Text(
                                                    text = item.query,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = fluent.textPrimary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                if (relativeLabel.isNotEmpty()) {
                                                    Text(
                                                        text = relativeLabel,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = fluent.textTertiary,
                                                        maxLines = 1
                                                    )
                                                }
                                            }

                                            if (!selectionMode) {
                                                IconButton(
                                                    onClick = {
                                                        queryText = item.query
                                                        queryFieldValue = TextFieldValue(
                                                            item.query,
                                                            TextRange(item.query.length)
                                                        )
                                                        runCatching { searchFocusRequester.requestFocus() }
                                                        keyboardController?.show()
                                                    },
                                                    modifier = Modifier.size(36.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.NorthWest,
                                                        contentDescription = "Edit search query",
                                                        tint = fluent.textSecondary,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                                FluentIconButton(
                                                    iconRes = R.drawable.ic_close,
                                                    contentDescription = "Remove recent search",
                                                    onClick = { pendingDeleteSingle = item },
                                                    size = 36.dp,
                                                    iconSize = 16.dp
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        if (canDismissOnEmptyScrim && flatFilteredItems.size <= 3) {
                            item(key = "empty_scrim_tail") {
                                Spacer(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(160.dp)
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null,
                                            onClick = { dismissSearch() }
                                        )
                                )
                            }
                        }
                    }
                }

                OnlineSearchStage.IDLE_EMPTY -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .dismissKeyboardOnInteraction(),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        emitOnlineSharedHeaderItems()
                        if (canDismissOnEmptyScrim) {
                            item(key = "empty_scrim_dismiss") {
                                Box(
                                    modifier = Modifier
                                        .fillParentMaxSize()
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null,
                                            onClick = { dismissSearch() }
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.padding(horizontal = 28.dp)
                                    ) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_search),
                                            contentDescription = null,
                                            tint = fluent.textTertiary.copy(alpha = 0.55f),
                                            modifier = Modifier.size(28.dp)
                                        )
                                        Text(
                                            text = "Type below to search titles, artists, tags, or #ID",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = fluent.textSecondary
                                        )
                                        Text(
                                            text = "Tap empty space to close",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = fluent.textTertiary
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
        }
        }
        }
        GalleryContextMenuOverlay(
            target = contextMenuTarget,
            backdropState = backdropState,
            container = container,
            onDismiss = { contextMenuTarget = null },
            onReadNow = { gId, page, lp ->
                cancelPendingDismissAndKeepVisible()
                onOpenReaderDirect?.invoke(gId, page, lp)
            },
            onOpenDetail = { g ->
                cancelPendingDismissAndKeepVisible()
                if (onOpenGallery != null) {
                    onOpenGallery(g)
                } else {
                    onOpenGalleryById(g.id)
                }
            },
            onFindSimilar = if (onOpenRelated != null) {
                { gId, title ->
                    cancelPendingDismissAndKeepVisible()
                    onOpenRelated(gId, title)
                }
            } else null,
            onSearchArtist = { artistQuery, _ -> submitCompiledQuery(artistQuery) },
            onFavoriteChanged = { gId, nowFav ->
                favIdsSnapshot = if (nowFav) favIdsSnapshot + gId else favIdsSnapshot - gId
                favoriteTotalCount = favIdsSnapshot.size
                if (!nowFav) {
                    favoritePool = favoritePool.filterNot { it.id == gId }
                } else if (favoritePool.none { it.id == gId }) {
                    favoritePool = emptyList()
                    favoritePoolLoaded = false
                    evaluatedFavoriteKey = null
                }
            }
        )
        }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .chromeTapToDismissIfActive(
                    active = contextMenuTarget != null,
                    onDismiss = { contextMenuTarget = null }
                )
        ) {
            AnimatedContent(
                targetState = selectionMode,
                transitionSpec = {
                    fadeIn(
                        LucianMotionTokens.tweenOrInstant(
                            durationMillis = 180,
                            easing = LucianMotionTokens.Ease,
                            reduceMotion = reduceMotion
                        )
                    ) togetherWith fadeOut(
                        LucianMotionTokens.tweenOrInstant(
                            durationMillis = 140,
                            easing = LucianMotionTokens.Ease,
                            reduceMotion = reduceMotion
                        )
                    )
                },
                label = "search_bottom_bar_mode"
            ) { inSelection ->
                if (inSelection) {
                    val selectedCount = selectedHistoryKeys.size
                    val allVisibleSelected = flatFilteredItems.isNotEmpty() && selectedCount >= flatFilteredItems.size
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = { exitSelectionMode() },
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Text("Cancel")
                        }
                        OutlinedButton(
                            onClick = {
                                if (allVisibleSelected) {
                                    selectedHistoryKeys.clear()
                                } else {
                                    for (it in flatFilteredItems) {
                                        selectedHistoryKeys[it.normalizedKey] = true
                                    }
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Text(if (allVisibleSelected) "None" else "All")
                        }
                        Button(
                            onClick = { pendingDeleteSelected = true },
                            enabled = selectedCount > 0,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = fluent.danger,
                                contentColor = fluent.onDanger
                            )
                        ) {
                            Text("Delete ($selectedCount)")
                        }
                    }
                } else {
                    val isLocalScope = searchScope != SearchScope.ONLINE
                    val canSubmit = if (isLocalScope) {
                        directAutoOpenId != null || queryText.isNotBlank() || isSearchFieldFocused
                    } else {
                        queryText.isNotBlank() || activeFilterCount > 0
                    }
                    val submitPillLabel = when {
                        directAutoOpenId != null -> "#$directAutoOpenId"
                        isLocalScope -> "Done"
                        else -> "Search"
                    }
                    val submitPillIconDescription = if (directAutoOpenId != null) {
                        "Open Gallery #$directAutoOpenId"
                    } else {
                        null
                    }
                    val submitPillIconRes = if (isLocalScope && directAutoOpenId == null) {
                        R.drawable.ic_check
                    } else {
                        R.drawable.ic_arrow_forward
                    }
                    val clearInteraction = remember { MutableInteractionSource() }
                    val clearPressScale = rememberCommandPressScale(clearInteraction, reduceMotion)
                    val cancelInteraction = remember { MutableInteractionSource() }
                    val cancelPressScale = rememberCommandPressScale(cancelInteraction, reduceMotion)
                    val submitInteraction = remember { MutableInteractionSource() }
                    val submitPressScale = rememberCommandPressScale(submitInteraction, reduceMotion)

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                horizontal = 10.dp,
                                vertical = if (isCompactHeight) 4.dp else 10.dp
                            )
                            .graphicsLayer {
                                val p = morphProgressState.value
                                transformOrigin = TransformOrigin(0.92f, 0.5f)
                                if (reduceMotion) {
                                    scaleX = 1f
                                    scaleY = 1f
                                    translationY = 0f
                                    alpha = p.coerceIn(0f, 1f)
                                } else {
                                    scaleX = 0.38f + 0.62f * p
                                    scaleY = 0.86f + 0.14f * p
                                    translationY = (1f - p) * morphShiftPx
                                    alpha = p.coerceIn(0f, 1f)
                                }
                            }
                    ) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .registerFocusedTextFieldBounds(),
                            shape = RoundedCornerShape(20.dp),
                            color = fluent.surfaceElevated,
                            shadowElevation = 6.dp,
                            border = BorderStroke(
                                1.dp,
                                if (isSearchFieldFocused) fluent.accent.copy(alpha = 0.45f) else fluent.borderStrong
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = if (isCompactHeight) 46.dp else 52.dp)
                                    .padding(
                                        start = 12.dp,
                                        end = 6.dp,
                                        top = if (isCompactHeight) 3.dp else 6.dp,
                                        bottom = if (isCompactHeight) 3.dp else 6.dp
                                    ),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_search),
                                    contentDescription = null,
                                    tint = fluent.accent,
                                    modifier = Modifier.size(18.dp)
                                )
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    BasicTextField(
                                        value = queryFieldValue,
                                        onValueChange = { next ->
                                            queryFieldValue = next
                                            if (next.text != queryText) {
                                                queryText = next.text
                                            }
                                        },
                                        singleLine = true,
                                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                                            color = fluent.textPrimary
                                        ),
                                        cursorBrush = SolidColor(fluent.accent),
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                        keyboardActions = KeyboardActions(
                                            onSearch = {
                                                keyboardController?.hide()
                                                focusManager.clearFocus(force = true)
                                                executeSearch()
                                            },
                                            onDone = {
                                                keyboardController?.hide()
                                                focusManager.clearFocus(force = true)
                                                executeSearch()
                                            }
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .onFocusChanged { isSearchFieldFocused = it.isFocused }
                                            .focusRequester(searchFocusRequester),
                                        decorationBox = { innerTextField ->
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(vertical = if (isCompactHeight) 4.dp else 8.dp),
                                                contentAlignment = Alignment.CenterStart
                                            ) {
                                                if (queryFieldValue.text.isEmpty()) {
                                                    Text(
                                                        text = "Search title, artist, tag, or #ID...",
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        color = fluent.textTertiary,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                                innerTextField()
                                            }
                                        }
                                    )
                                    if (queryText.isNotEmpty()) {
                                        Surface(
                                            modifier = Modifier
                                                .size(26.dp)
                                                .graphicsLayer {
                                                    val s = clearPressScale.value
                                                    scaleX = s
                                                    scaleY = s
                                                }
                                                .clip(CircleShape)
                                                .clickable(
                                                    interactionSource = clearInteraction,
                                                    indication = null,
                                                    role = Role.Button
                                                ) {
                                                    queryFieldValue = TextFieldValue("", TextRange.Zero)
                                                    queryText = ""
                                                    runCatching { searchFocusRequester.requestFocus() }
                                                    keyboardController?.show()
                                                },
                                            shape = CircleShape,
                                            color = fluent.textTertiary.copy(alpha = 0.22f)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    painter = painterResource(R.drawable.ic_backspace),
                                                    contentDescription = "Clear search text",
                                                    tint = fluent.textSecondary,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .width(1.dp)
                                        .height(22.dp)
                                        .background(fluent.border)
                                )
                                Surface(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .graphicsLayer {
                                            val s = cancelPressScale.value
                                            scaleX = s
                                            scaleY = s
                                        }
                                        .clip(CircleShape)
                                        .clickable(
                                            interactionSource = cancelInteraction,
                                            indication = null,
                                            role = Role.Button
                                        ) {
                                            dismissSearch()
                                        },
                                    shape = CircleShape,
                                    color = fluent.sunken,
                                    border = BorderStroke(1.dp, fluent.borderStrong)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_close),
                                            contentDescription = "Cancel search",
                                            tint = fluent.textPrimary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                Surface(
                                    modifier = Modifier
                                        .widthIn(max = 116.dp)
                                        .graphicsLayer {
                                            val s = submitPressScale.value
                                            scaleX = s
                                            scaleY = s
                                        }
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable(
                                            enabled = canSubmit,
                                            interactionSource = submitInteraction,
                                            indication = null,
                                            role = Role.Button
                                        ) {
                                            executeSearch()
                                        },
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (canSubmit) fluent.accent else fluent.sunken,
                                    border = if (canSubmit) null else BorderStroke(1.dp, fluent.border)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .heightIn(min = if (isCompactHeight) 36.dp else 40.dp)
                                            .padding(
                                                horizontal = 10.dp,
                                                vertical = if (isCompactHeight) 5.dp else 7.dp
                                            ),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(
                                            text = submitPillLabel,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = if (directAutoOpenId != null) FontWeight.Bold else FontWeight.SemiBold,
                                            color = if (canSubmit) fluent.onAccent else fluent.textTertiary,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        Icon(
                                            painter = painterResource(submitPillIconRes),
                                            contentDescription = submitPillIconDescription,
                                            tint = if (canSubmit) fluent.onAccent else fluent.textTertiary,
                                            modifier = Modifier.size(15.dp)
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
    }
    }

    val searchSessionLocked = com.kana.meta.ui.theme.LocalSessionLocked.current
    val singleTarget = pendingDeleteSingle
    if (!searchSessionLocked && singleTarget != null) {
        AlertDialog(
            onDismissRequest = { pendingDeleteSingle = null },
            containerColor = fluent.surfaceElevated,
            titleContentColor = fluent.textPrimary,
            textContentColor = fluent.textSecondary,
            shape = RoundedCornerShape(18.dp),
            title = { Text("Remove Search History") },
            text = { Text("Delete \"${singleTarget.query}\" from search history?") },
            dismissButton = {
                TextButton(onClick = { pendingDeleteSingle = null }) {
                    Text("Cancel")
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        container.searchHistoryStore.removeSearch(singleTarget)
                        pendingDeleteSingle = null
                        container.statusFeedback.show("Removed from search history")
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = fluent.danger,
                        contentColor = fluent.onDanger
                    )
                ) {
                    Text("Delete")
                }
            }
        )
    }

    if (!searchSessionLocked && pendingClearAll) {
        val totalCount = recentSearches.size
        AlertDialog(
            onDismissRequest = { pendingClearAll = false },
            containerColor = fluent.surfaceElevated,
            titleContentColor = fluent.textPrimary,
            textContentColor = fluent.textSecondary,
            shape = RoundedCornerShape(18.dp),
            title = { Text("Clear Search History") },
            text = { Text("Clear all $totalCount search history ${if (totalCount == 1) "item" else "items"}?") },
            dismissButton = {
                TextButton(onClick = { pendingClearAll = false }) {
                    Text("Cancel")
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        container.searchHistoryStore.clearSearches()
                        exitSelectionMode()
                        pendingClearAll = false
                        container.statusFeedback.show("Cleared search history")
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = fluent.danger,
                        contentColor = fluent.onDanger
                    )
                ) {
                    Text("Clear All")
                }
            }
        )
    }

    if (!searchSessionLocked && pendingDeleteSelected) {
        val itemsToDelete = flatFilteredItems.filter { selectedHistoryKeys.containsKey(it.normalizedKey) }
        val deleteCount = itemsToDelete.size
        AlertDialog(
            onDismissRequest = { pendingDeleteSelected = false },
            containerColor = fluent.surfaceElevated,
            titleContentColor = fluent.textPrimary,
            textContentColor = fluent.textSecondary,
            shape = RoundedCornerShape(18.dp),
            title = { Text("Delete Selected History") },
            text = { Text("Delete $deleteCount selected search history ${if (deleteCount == 1) "item" else "items"}?") },
            dismissButton = {
                TextButton(onClick = { pendingDeleteSelected = false }) {
                    Text("Cancel")
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val removed = container.searchHistoryStore.removeSearches(itemsToDelete)
                        pendingDeleteSelected = false
                        exitSelectionMode()
                        container.statusFeedback.show(
                            "Deleted $removed search history ${if (removed == 1) "item" else "items"}"
                        )
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = fluent.danger,
                        contentColor = fluent.onDanger
                    )
                ) {
                    Text("Delete")
                }
            }
        )
    }
}
