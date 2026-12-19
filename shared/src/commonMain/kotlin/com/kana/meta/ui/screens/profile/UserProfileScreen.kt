package com.kana.meta.ui.screens.profile

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.UserProfileData
import com.kana.meta.core.policy.ScrollTopCommand
import com.kana.meta.core.policy.ScrollTopDispatchMode
import com.kana.meta.core.policy.ScrollViewportTracker
import com.kana.meta.core.policy.TagFilterPolicy
import com.kana.meta.core.util.FormattingUtils
import com.kana.meta.core.util.runSuspendCatching
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.platform.PlatformCoilSupport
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
import com.kana.meta.ui.components.chromeTapToDismissIfActive
import com.kana.meta.ui.components.recordAndSoftenContentBackdrop
import com.kana.meta.ui.components.rememberContentBackdropState
import com.kana.meta.ui.components.rememberDeterministicListState
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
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
    onOpenSearchOffline: ((String) -> Unit)? = null,
    onOpenGallery: ((GallerySummary) -> Unit)? = null,
    onOpenRelated: ((galleryId: Int, title: String) -> Unit)? = null,
    onSearchOnlineQuery: ((query: String, label: String) -> Unit)? = null,
    onOpenReaderDirect: ((galleryId: Int, page: Int, localPath: String?) -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val haptic = LocalHapticFeedback.current
    val settings by container.settingsStore.state.collectAsState()
    val favRevision by container.favoritesRevision.collectAsState()
    val offlineRecords by container.localLibraryIndex.records.collectAsState()
    val resumeById by container.resumePagesById.collectAsState()
    val platformContext = remember { PlatformCoilSupport.platformContext() }
    val scope = rememberCoroutineScope()

    var profile by remember(userId, slug) { mutableStateOf<UserProfileData?>(null) }
    var loading by remember(userId, slug) { mutableStateOf(true) }
    var refreshing by remember(userId, slug) { mutableStateOf(false) }
    var errorMessage by remember(userId, slug) { mutableStateOf<String?>(null) }
    var loadJob by remember(userId, slug) { mutableStateOf<Job?>(null) }
    var activeMenuTagKey by remember(userId, slug) { mutableStateOf("") }
    var favIdsSet by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var contextMenuTarget by remember { mutableStateOf<GalleryContextMenuTarget?>(null) }
    val backdropState = rememberContentBackdropState()
    val dismissOverlay = { contextMenuTarget = null }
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

    LaunchedEffect(favRevision) {
        favIdsSet = runSuspendCatching { container.database.getAllFavoriteIds().toSet() }.getOrDefault(emptySet())
    }

    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        contextMenuTarget = null
    }

    fun load(isRefresh: Boolean = false) {
        loadJob?.cancel()
        loadJob = scope.launch {
            if (isRefresh && profile != null) {
                refreshing = true
            } else {
                loading = true
            }
            errorMessage = null
            runSuspendCatching { container.api.fetchUserProfile(userId, slug) }
                .onSuccess {
                    profile = it
                    loading = false
                    refreshing = false
                    if (isRefresh) {
                        requestListScrollToTop(animated = true)
                    }
                }
                .onFailure { err ->
                    val msg = NhentaiApi.friendlyErrorMessage(err, "Unable to load profile")
                    if (isRefresh && profile != null) {
                        container.statusFeedback.show(msg)
                    } else {
                        errorMessage = msg
                    }
                    loading = false
                    refreshing = false
                }
        }
    }

    LaunchedEffect(userId, slug) { load() }
    DisposableEffect(userId, slug) {
        onDispose { loadJob?.cancel() }
    }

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
                    onDismiss = dismissOverlay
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

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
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
                    loading && profile == null -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = fluent.accent)
                        }
                    }
                    errorMessage != null && profile == null -> {
                        FluentEmptyState(
                            title = "Unable to load profile",
                            subtitle = errorMessage ?: "This profile may be private or unavailable.",
                            emptyKind = FluentEmptyKind.HOME_OFFLINE,
                            actionLabel = "Retry",
                            onAction = { load() },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    profile != null -> {
                        val p = profile!!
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
                                        val avatarReq = remember(p.avatarUrl) {
                                            ImageRequest.Builder(platformContext)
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
                                    modifier = Modifier.padding(top = 10.dp)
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
                                        val menuKey = "${tag.type.name}:${tag.id}:${tag.name}"
                                        val openTagSearchAction: () -> Unit = {
                                            scope.launch {
                                                val globalTags = if (settings.ignoreOtherTagsOnClick) {
                                                    emptyList()
                                                } else {
                                                    runCatching {
                                                        container.database.getFilteredTags(
                                                            includeAvoided = settings.removeAvoidedGalleries
                                                        )
                                                    }.getOrDefault(emptyList())
                                                }
                                                val q = TagFilterPolicy.buildClickedTagQuery(
                                                    clickedTag = tag,
                                                    ignoreOtherTags = settings.ignoreOtherTagsOnClick,
                                                    globalFilteredTags = globalTags,
                                                    feedLanguage = settings.feedLanguage
                                                )
                                                onOpenTagSearch(q, tag.name)
                                            }
                                        }
                                        Box {
                                            Surface(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .combinedClickable(
                                                        onClick = openTagSearchAction,
                                                        onLongClick = {
                                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                            activeMenuTagKey = menuKey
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
                                            DropdownMenu(
                                                expanded = activeMenuTagKey == menuKey,
                                                onDismissRequest = { activeMenuTagKey = "" }
                                            ) {
                                                DropdownMenuItem(
                                                    text = { Text("Search \"${tag.name}\"") },
                                                    onClick = {
                                                        activeMenuTagKey = ""
                                                        openTagSearchAction()
                                                    }
                                                )
                                                DropdownMenuItem(
                                                    text = { Text("Exclude (- ${tag.name})", color = fluent.danger) },
                                                    onClick = {
                                                        activeMenuTagKey = ""
                                                        val rawTag = tag.toQueryTag().removePrefix("-")
                                                        onOpenTagSearch("-$rawTag", "- ${tag.name}")
                                                    }
                                                )
                                                DropdownMenuItem(
                                                    text = { Text("Search in Offline Library") },
                                                    onClick = {
                                                        activeMenuTagKey = ""
                                                        onOpenSearchOffline?.invoke(tag.name)
                                                    }
                                                )
                                                DropdownMenuItem(
                                                    text = { Text("Copy \"${tag.name}\"") },
                                                    onClick = {
                                                        activeMenuTagKey = ""
                                                        ClipboardFeedbackHelper.copyWithFeedback(
                                                            haptic = haptic,
                                                            statusFeedback = container.statusFeedback,
                                                            rawValue = tag.name,
                                                            stripCountSuffix = false
                                                        )
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (p.recentFavorites.isNotEmpty()) {
                        item(key = "recent_favs") {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = "Recent Favorites",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = fluent.textPrimary
                                )
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    items(p.recentFavorites.distinctBy { it.id }, key = { it.id }, contentType = { "recent_fav" }) { fav ->
                                        val offlineRec = offlineRecords[fav.id]
                                        val savedResume = resumeById[fav.id] ?: 0
                                        val summary = remember(fav) {
                                            GallerySummary(
                                                id = fav.id,
                                                title = fav.title,
                                                thumbnailUrl = fav.thumbnailUrl,
                                                language = Language.UNKNOWN,
                                                pageCount = 0
                                            )
                                        }
                                        FluentGalleryCard(
                                            gallery = summary,
                                            showTitles = settings.showTitles,
                                            enableSharedCover = false,
                                            isDownloaded = offlineRec != null,
                                            localCoverPath = offlineRec?.coverFile?.toString(),
                                            resumePage = savedResume,
                                            isHiddenForPeek = contextMenuTarget?.matchesCard(fav.id, offlineRec?.directory?.toString()) == true,
                                            onResumeClick = if (onOpenReaderDirect != null) {
                                                {
                                                    val lp = offlineRec?.directory?.toString()
                                                    onOpenReaderDirect(fav.id, savedResume.coerceAtLeast(1), lp)
                                                }
                                            } else null,
                                            onClick = {
                                                if (onOpenGallery != null) {
                                                    onOpenGallery(summary)
                                                } else {
                                                    onOpenGalleryById(fav.id)
                                                }
                                            },
                                            onLongClickWithBounds = { bounds ->
                                                contextMenuTarget = GalleryContextMenuTarget(
                                                    gallery = summary,
                                                    anchorBoundsInRoot = bounds,
                                                    localPath = offlineRec?.directory?.toString(),
                                                    isDownloaded = offlineRec != null,
                                                    localCoverPath = offlineRec?.coverFile?.toString(),
                                                    isFavorite = fav.id in favIdsSet,
                                                    resumePage = savedResume,
                                                    showTitles = settings.showTitles
                                                )
                                            },
                                            modifier = Modifier.width(142.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (p.recentComments.isNotEmpty()) {
                        item(key = "recent_comments_title") {
                            Text(
                                text = "Recent Comments",
                                style = MaterialTheme.typography.titleMedium,
                                color = fluent.textPrimary
                            )
                        }
                        items(p.recentComments.distinctBy { it.commentId }, key = { it.commentId }, contentType = { "recent_comment" }) { rc ->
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
                                    color = fluent.textPrimary
                                )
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
                onDismiss = dismissOverlay,
                onReadNow = { galleryId, startPage, localPath ->
                    val lp = localPath ?: offlineRecords[galleryId]?.directory?.toString()
                    if (onOpenReaderDirect != null) {
                        onOpenReaderDirect(galleryId, startPage.coerceAtLeast(1), lp)
                    } else {
                        val picked = profile?.recentFavorites?.firstOrNull { it.id == galleryId }
                        if (picked != null && onOpenGallery != null) {
                            onOpenGallery(
                                GallerySummary(
                                    id = picked.id,
                                    title = picked.title,
                                    thumbnailUrl = picked.thumbnailUrl,
                                    language = Language.UNKNOWN,
                                    pageCount = 0
                                )
                            )
                        } else {
                            onOpenGalleryById(galleryId)
                        }
                    }
                },
                onOpenDetail = { gallery ->
                    if (onOpenGallery != null) {
                        onOpenGallery(gallery)
                    } else {
                        onOpenGalleryById(gallery.id)
                    }
                },
                onFindSimilar = onOpenRelated,
                onSearchArtist = onSearchOnlineQuery
            )
        }
    }
}
