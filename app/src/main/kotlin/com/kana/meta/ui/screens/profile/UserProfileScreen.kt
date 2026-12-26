package com.kana.meta.ui.screens.profile

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.UserProfileData
import com.kana.meta.core.policy.ScrollTopCommand
import com.kana.meta.core.policy.ScrollTopDispatchMode
import com.kana.meta.core.policy.ScrollViewportTracker
import com.kana.meta.core.util.FormattingUtils
import com.kana.meta.core.util.runSuspendCatching
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.ui.components.ClipboardFeedbackHelper
import com.kana.meta.ui.components.FluentCard
import com.kana.meta.ui.components.FluentEmptyKind
import com.kana.meta.ui.components.FluentEmptyState
import com.kana.meta.ui.components.FluentGalleryCard
import com.kana.meta.ui.components.FluentInlineNetworkBanner
import com.kana.meta.ui.components.FluentPullToRefreshBox
import com.kana.meta.ui.components.FluentTopBar
import com.kana.meta.ui.components.GalleryContextMenuOverlay
import com.kana.meta.ui.components.GalleryContextMenuTarget
import com.kana.meta.ui.components.ProvideLucianArcOverlay
import com.kana.meta.ui.components.chromeTapToDismissIfActive
import com.kana.meta.ui.components.recordAndSoftenContentBackdrop
import com.kana.meta.ui.components.rememberContentBackdropState
import com.kana.meta.ui.components.LucianBackToTopButton
import com.kana.meta.ui.components.rememberDeterministicListState
import com.kana.meta.ui.theme.LocalSessionLocked
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun UserProfileScreen(
    container: MetaContainer,
    userId: Int,
    slug: String,
    initialUsername: String,
    onBack: () -> Unit,
    onOpenGalleryById: (Int) -> Unit,
    onOpenTagSearch: (String, String) -> Unit,
    onOpenGallery: ((GallerySummary) -> Unit)? = null,
    onOpenReaderDirect: ((galleryId: Int, page: Int, localPath: String?) -> Unit)? = null,
    onOpenRelated: ((galleryId: Int, title: String) -> Unit)? = null,
    onSearchOnlineQuery: ((String) -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val settings by container.settingsStore.state.collectAsState()
    val localCovers by container.localLibraryIndex.coverPathsById.collectAsState()
    val offlineItems by container.localLibraryIndex.items.collectAsState()
    val resumeById by container.resumePagesById.collectAsState()
    val offlineItemById = remember(offlineItems) {
        val map = HashMap<Int, LocalGalleryItem>(offlineItems.size)
        for (item in offlineItems) {
            if (item.id > 0 && !map.containsKey(item.id)) {
                map[item.id] = item
            }
        }
        map
    }

    var profile by remember(userId, slug) { mutableStateOf<UserProfileData?>(null) }
    var loading by remember(userId, slug) { mutableStateOf(true) }
    var refreshing by remember(userId, slug) { mutableStateOf(false) }
    var errorMessage by remember(userId, slug) { mutableStateOf<String?>(null) }
    var loadJob by remember(userId, slug) { mutableStateOf<Job?>(null) }
    var contextMenuTarget by remember { mutableStateOf<GalleryContextMenuTarget?>(null) }
    var favIdsSnapshot by remember { mutableStateOf<Set<Int>>(emptySet()) }
    val backdropState = rememberContentBackdropState()
    val scrollTracker = remember(userId, slug) { ScrollViewportTracker() }
    var scrollCommand by remember(userId, slug) { mutableStateOf(ScrollTopCommand()) }
    val listState = rememberDeterministicListState(
        tracker = scrollTracker,
        command = scrollCommand,
        datasetVersion = Triple(
            profile?.username,
            profile?.recentComments?.firstOrNull()?.commentId,
            profile?.recentFavorites?.firstOrNull()?.id
        )
    )

    fun requestListScrollToTop(animated: Boolean) {
        val mode = if (animated && !reduceMotion) {
            ScrollTopDispatchMode.ANIMATE
        } else {
            ScrollTopDispatchMode.SNAP
        }
        scrollCommand = scrollTracker.nextCommand(mode)
    }

    LaunchedEffect(Unit) {
        favIdsSnapshot = runSuspendCatching { container.database.getAllFavoriteIds().toSet() }.getOrDefault(emptySet())
    }

    DisposableEffect(userId, slug) {
        onDispose { loadJob?.cancel() }
    }

    fun load(isRefresh: Boolean = false) {
        loadJob?.cancel()
        loadJob = scope.launch {
            loading = true
            refreshing = isRefresh
            if (!isRefresh || profile != null) {
                errorMessage = null
            }
            val res = try {
                Result.success(container.api.fetchUserProfile(userId, slug))
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Result.failure(t)
            }
            res
                .onSuccess {
                    profile = it
                    errorMessage = null
                    loading = false
                    refreshing = false
                    if (isRefresh) {
                        requestListScrollToTop(animated = true)
                    }
                }
                .onFailure { err ->
                    val friendly = NhentaiApi.friendlyErrorMessage(err, "Unable to load profile. Check your network or VPN.")
                    errorMessage = friendly
                    if (profile != null) {
                        container.statusFeedback.show(friendly, 2200L)
                    }
                    loading = false
                    refreshing = false
                }
        }
    }

    LaunchedEffect(userId, slug) { load() }

    ProvideLucianArcOverlay(
        bottomClearanceDp = 24.dp,
        modifier = Modifier.fillMaxSize()
    ) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
            .navigationBarsPadding()
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .chromeTapToDismissIfActive(
                    active = contextMenuTarget != null,
                    onDismiss = { contextMenuTarget = null }
                )
        ) {
            FluentTopBar(
                title = profile?.username ?: initialUsername.ifBlank { "User Profile" },
                onBack = onBack
            )
        }

        FluentInlineNetworkBanner(
            visible = errorMessage != null && profile != null,
            message = errorMessage.orEmpty(),
            onRetry = { load() },
            onDismiss = { errorMessage = null }
        )

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
        FluentPullToRefreshBox(
            isRefreshing = refreshing || (loading && profile != null),
            onRefresh = {
                requestListScrollToTop(animated = true)
                load(isRefresh = true)
            },
            modifier = Modifier
                .fillMaxSize()
                .recordAndSoftenContentBackdrop(
                    backdropState = backdropState,
                    active = contextMenuTarget != null,
                    blurRadius = 6.dp,
                    canvasColor = fluent.canvas
                )
        ) {
        when {
            loading && profile == null && !refreshing -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = fluent.accent)
                }
            }
            errorMessage != null && profile == null -> {
                FluentEmptyState(
                    title = "Unable to load profile",
                    subtitle = errorMessage ?: "This profile may be private or unavailable.",
                    modifier = Modifier.fillMaxSize(),
                    emptyKind = FluentEmptyKind.HOME_OFFLINE,
                    actionLabel = "Retry",
                    onAction = { load() }
                )
            }
            profile != null -> {
                val p = profile!!
                val distinctRecentFavorites = remember(p.recentFavorites) {
                    p.recentFavorites.distinctBy { it.id }
                }
                val distinctRecentComments = remember(p.recentComments) {
                    p.recentComments.distinctBy { it.commentId }
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item(key = "profile_header") {
                        FluentCard {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(64.dp)
                                        .clip(CircleShape)
                                        .background(fluent.accentContainer),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (!p.avatarUrl.isNullOrBlank()) {
                                        val avatarReq = remember(context, p.avatarUrl) {
                                            ImageRequest.Builder(context)
                                                .data(p.avatarUrl)
                                                .size(160, 160)
                                                .build()
                                        }
                                        AsyncImage(
                                            model = avatarReq,
                                            contentDescription = p.username,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Text(
                                            text = p.username.firstOrNull()?.uppercaseChar()?.toString() ?: "?",
                                            style = MaterialTheme.typography.headlineSmall,
                                            color = fluent.accent
                                        )
                                    }
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = p.username,
                                            style = MaterialTheme.typography.titleLarge,
                                            color = fluent.textPrimary
                                        )
                                        if (p.isStaff || p.isSuperuser) {
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = fluent.accentContainer,
                                                border = BorderStroke(1.dp, fluent.accent)
                                            ) {
                                                Text(
                                                    text = "Staff",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = fluent.accent,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        text = "Joined ${FormattingUtils.formatShortDate(p.joinDateMillis)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = fluent.textSecondary
                                    )
                                }
                            }
                            if (p.about.isNotBlank()) {
                                Text(
                                    text = p.about,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = fluent.textPrimary,
                                    modifier = Modifier
                                        .padding(top = 10.dp)
                                        .combinedClickable(
                                            onClick = {},
                                            onLongClick = {
                                                ClipboardFeedbackHelper.copyWithFeedback(
                                                    context = context,
                                                    haptic = haptic,
                                                    statusFeedback = container.statusFeedback,
                                                    label = "Bio",
                                                    rawValue = p.about,
                                                    stripCountSuffix = false
                                                )
                                            }
                                        )
                                )
                            }
                        }
                    }

                    if (p.favoriteTags.isNotEmpty()) {
                        item(key = "fav_tags") {
                            FluentCard {
                                Text(
                                    text = "Favorite Tags",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = fluent.textSecondary,
                                    modifier = Modifier.padding(bottom = 8.dp)
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    p.favoriteTags.forEach { tag ->
                                        Surface(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .combinedClickable(
                                                    onClick = { onOpenTagSearch(tag.toQueryTag(), tag.name) },
                                                    onLongClick = {
                                                        ClipboardFeedbackHelper.copyWithFeedback(
                                                            context = context,
                                                            haptic = haptic,
                                                            statusFeedback = container.statusFeedback,
                                                            label = "Tag",
                                                            rawValue = tag.name,
                                                            stripCountSuffix = false
                                                        )
                                                    }
                                                ),
                                            shape = RoundedCornerShape(8.dp),
                                            color = fluent.surfaceElevated,
                                            border = BorderStroke(1.dp, fluent.border)
                                        ) {
                                            Text(
                                                text = tag.name,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = fluent.textPrimary,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (distinctRecentFavorites.isNotEmpty()) {
                        item(key = "recent_favs") {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = "Recent Favorites",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = fluent.textPrimary
                                )
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    items(distinctRecentFavorites, key = { it.id }, contentType = { "recent_fav" }) { fav ->
                                        val summary = remember(fav) {
                                            GallerySummary(
                                                id = fav.id,
                                                mediaId = 0,
                                                title = fav.title,
                                                thumbnailUrl = fav.thumbnailUrl,
                                                pageCount = fav.pageCount
                                            )
                                        }
                                        val localCover = localCovers[fav.id]
                                        val savedResume = resumeById[fav.id] ?: 0
                                        FluentGalleryCard(
                                            gallery = summary,
                                            modifier = Modifier.width(138.dp),
                                            showTitles = settings.showTitles,
                                            enableSharedCover = false,
                                            isDownloaded = localCover != null,
                                            localCoverPath = localCover?.takeIf { it.isNotEmpty() },
                                            resumePage = savedResume,
                                            isHiddenForPeek = backdropState.isPeekingCard(fav.id) || contextMenuTarget?.matchesCard(fav.id) == true,
                                            onResumeClick = if (onOpenReaderDirect != null) {
                                                {
                                                    val lp = container.localLibraryIndex.getRecord(fav.id)?.directory?.absolutePath
                                                    onOpenReaderDirect(fav.id, savedResume.coerceAtLeast(1), lp)
                                                }
                                            } else null,
                                            onLongClickWithBounds = { bounds ->
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                val lp = container.localLibraryIndex.getRecord(fav.id)?.directory?.absolutePath
                                                contextMenuTarget = GalleryContextMenuTarget(
                                                    gallery = summary,
                                                    anchorBoundsInRoot = bounds,
                                                    localPath = lp,
                                                    isDownloaded = localCover != null,
                                                    localCoverPath = localCover?.takeIf { it.isNotEmpty() },
                                                    isFavorite = fav.id in favIdsSnapshot,
                                                    resumePage = savedResume,
                                                    showTitles = settings.showTitles,
                                                    localItemForExport = offlineItemById[fav.id]
                                                )
                                            },
                                            onClick = {
                                                if (onOpenGallery != null) {
                                                    onOpenGallery(summary)
                                                } else {
                                                    onOpenGalleryById(fav.id)
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (distinctRecentComments.isNotEmpty()) {
                        item(key = "recent_comments_title") {
                            Text(
                                text = "Recent Comments",
                                style = MaterialTheme.typography.titleMedium,
                                color = fluent.textPrimary
                            )
                        }
                        items(distinctRecentComments, key = { it.commentId }, contentType = { "recent_comment" }) { rc ->
                            FluentCard(onClick = { onOpenGalleryById(rc.galleryId) }) {
                                Text(
                                    text = rc.galleryTitle,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = fluent.accent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = FormattingUtils.formatRelativeDate(rc.postDateMillis),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = fluent.textTertiary,
                                    modifier = Modifier.padding(top = 2.dp, bottom = 6.dp)
                                )
                                Text(
                                    text = rc.body,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = fluent.textPrimary,
                                    modifier = Modifier.combinedClickable(
                                        onClick = { onOpenGalleryById(rc.galleryId) },
                                        onLongClick = {
                                            ClipboardFeedbackHelper.copyWithFeedback(
                                                context = context,
                                                haptic = haptic,
                                                statusFeedback = container.statusFeedback,
                                                label = "Comment",
                                                rawValue = rc.body,
                                                stripCountSuffix = false
                                            )
                                        }
                                    )
                                )
                            }
                        }
                    }
                }
            }
            else -> {
                FluentEmptyState(
                    title = "Profile unavailable",
                    subtitle = "This profile may be private or unavailable.",
                    modifier = Modifier.fillMaxSize(),
                    emptyKind = FluentEmptyKind.HOME_OFFLINE,
                    actionLabel = "Retry",
                    onAction = { load() }
                )
            }
        }
        }
        val isProfileSessionLocked = LocalSessionLocked.current
        LucianBackToTopButton(
            visible = scrollTracker.isScrolledDown &&
                contextMenuTarget == null &&
                !backdropState.isOverlayMounted &&
                !isProfileSessionLocked,
            progressProvider = { scrollTracker.scrollProgress },
            onClick = { requestListScrollToTop(animated = true) },
            isScrollingProvider = { scrollTracker.isScrollInProgress },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 16.dp, bottom = 18.dp)
        )
        GalleryContextMenuOverlay(
            target = contextMenuTarget,
            backdropState = backdropState,
            container = container,
            onDismiss = { contextMenuTarget = null },
            onReadNow = { gId, page, lp -> onOpenReaderDirect?.invoke(gId, page, lp) },
            onOpenDetail = { g ->
                if (onOpenGallery != null) {
                    onOpenGallery(g)
                } else {
                    onOpenGalleryById(g.id)
                }
            },
            onFindSimilar = onOpenRelated,
            onSearchArtist = if (onSearchOnlineQuery != null) {
                { q, _ -> onSearchOnlineQuery(q) }
            } else null,
            onFavoriteChanged = { gId, nowFav ->
                favIdsSnapshot = if (nowFav) favIdsSnapshot + gId else favIdsSnapshot - gId
            }
        )
        }
    }
    }
}
