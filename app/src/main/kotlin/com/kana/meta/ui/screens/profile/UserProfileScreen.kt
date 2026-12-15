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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.kana.meta.core.model.UserProfileData
import com.kana.meta.core.util.FormattingUtils
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.ui.components.ClipboardFeedbackHelper
import com.kana.meta.ui.components.FluentCard
import com.kana.meta.ui.components.FluentEmptyKind
import com.kana.meta.ui.components.FluentEmptyState
import com.kana.meta.ui.components.FluentInlineNetworkBanner
import com.kana.meta.ui.components.FluentTopBar
import com.kana.meta.ui.components.SpinningRefreshIconButton
import com.kana.meta.ui.theme.LocalFluentColors
import kotlinx.coroutines.CancellationException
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
    onOpenTagSearch: (String, String) -> Unit
) {
    val fluent = LocalFluentColors.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    var profile by remember(userId, slug) { mutableStateOf<UserProfileData?>(null) }
    var loading by remember(userId, slug) { mutableStateOf(true) }
    var errorMessage by remember(userId, slug) { mutableStateOf<String?>(null) }

    fun load() {
        scope.launch {
            loading = true
            errorMessage = null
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
                    loading = false
                }
                .onFailure { err ->
                    val friendly = NhentaiApi.friendlyErrorMessage(err, "Unable to load profile. Check your network or VPN.")
                    errorMessage = friendly
                    if (profile != null) {
                        container.statusFeedback.show(friendly, 2200L)
                    }
                    loading = false
                }
        }
    }

    LaunchedEffect(userId, slug) { load() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
            .navigationBarsPadding()
    ) {
        FluentTopBar(
            title = profile?.username ?: initialUsername.ifBlank { "User Profile" },
            onBack = onBack,
            actions = {
                SpinningRefreshIconButton(
                    refreshing = loading,
                    contentDescription = "Refresh profile",
                    onClick = { load() }
                )
            }
        )

        FluentInlineNetworkBanner(
            visible = errorMessage != null && profile != null,
            message = errorMessage.orEmpty(),
            onRetry = { load() },
            onDismiss = { errorMessage = null }
        )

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
                    modifier = Modifier.weight(1f),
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
                                        val favReq = remember(context, fav.thumbnailUrl) {
                                            ImageRequest.Builder(context)
                                                .data(fav.thumbnailUrl)
                                                .size(320, 448)
                                                .build()
                                        }
                                        Surface(
                                            modifier = Modifier
                                                .width(136.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .combinedClickable(
                                                    onClick = { onOpenGalleryById(fav.id) },
                                                    onLongClick = {
                                                        ClipboardFeedbackHelper.copyWithFeedback(
                                                            context = context,
                                                            haptic = haptic,
                                                            statusFeedback = container.statusFeedback,
                                                            label = "Gallery",
                                                            rawValue = "#${fav.id} ${fav.title}".trim(),
                                                            stripCountSuffix = false
                                                        )
                                                    }
                                                ),
                                            shape = RoundedCornerShape(12.dp),
                                            color = fluent.surface,
                                            border = BorderStroke(1.dp, fluent.border)
                                        ) {
                                            Column {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .aspectRatio(100f / 140f)
                                                        .background(fluent.sunken)
                                                ) {
                                                    AsyncImage(
                                                        model = favReq,
                                                        contentDescription = fav.title,
                                                        contentScale = ContentScale.Fit,
                                                        modifier = Modifier.fillMaxSize()
                                                    )
                                                }
                                                Text(
                                                    text = fav.title,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = fluent.textPrimary,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.padding(7.dp)
                                                )
                                            }
                                        }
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
        }
    }
}
