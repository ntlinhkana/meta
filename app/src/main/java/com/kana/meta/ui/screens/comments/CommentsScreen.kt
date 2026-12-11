package com.kana.meta.ui.screens.comments

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.kana.meta.R
import com.kana.meta.core.model.CommentItem
import com.kana.meta.core.util.FormattingUtils
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.ui.components.ChangePageSheet
import com.kana.meta.ui.components.ErgonomicPageSwitcher
import com.kana.meta.ui.components.FluentCard
import com.kana.meta.ui.components.FluentEmptyKind
import com.kana.meta.ui.components.FluentEmptyState
import com.kana.meta.ui.components.FluentIconButton
import com.kana.meta.ui.components.FluentListRowShimmer
import com.kana.meta.ui.components.FluentTopBar
import com.kana.meta.ui.theme.LocalFluentColors
import kotlinx.coroutines.launch

@Composable
fun CommentsScreen(
    container: MetaContainer,
    galleryId: Int,
    galleryTitle: String,
    onBack: () -> Unit,
    onOpenUserProfile: (Int, String, String) -> Unit
) {
    val fluent = LocalFluentColors.current
    val scope = rememberCoroutineScope()

    var comments by remember(galleryId) { mutableStateOf<List<CommentItem>>(emptyList()) }
    var page by remember(galleryId) { mutableIntStateOf(1) }
    var totalPages by remember(galleryId) { mutableIntStateOf(1) }
    var totalCount by remember(galleryId) { mutableIntStateOf(0) }
    var loading by remember(galleryId) { mutableStateOf(true) }
    var errorMessage by remember(galleryId) { mutableStateOf<String?>(null) }
    var showJumpSheet by remember { mutableStateOf(false) }

    fun loadPage(targetPage: Int) {
        scope.launch {
            loading = true
            errorMessage = null
            runCatching { container.api.fetchComments(galleryId, targetPage) }
                .onSuccess { res ->
                    comments = res.comments.distinctBy { it.id }
                    page = res.page
                    totalPages = res.totalPages.coerceAtLeast(1)
                    totalCount = res.totalCount
                    loading = false
                }
                .onFailure { err ->
                    errorMessage = NhentaiApi.friendlyErrorMessage(err, "Unable to load comments")
                    loading = false
                }
        }
    }

    LaunchedEffect(galleryId) {
        loadPage(1)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
            .navigationBarsPadding()
    ) {
        FluentTopBar(
            title = "Comments",
            subtitle = if (totalCount > 0) "$totalCount · $galleryTitle" else galleryTitle,
            onBack = onBack,
            actions = {
                FluentIconButton(
                    iconRes = R.drawable.ic_refresh,
                    contentDescription = "Refresh comments",
                    onClick = { loadPage(page) }
                )
            }
        )

        if (loading && comments.isNotEmpty()) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.5.dp),
                color = fluent.accent,
                trackColor = fluent.border
            )
        }

        when {
            loading && comments.isEmpty() -> {
                FluentListRowShimmer(modifier = Modifier.weight(1f))
            }
            errorMessage != null && comments.isEmpty() -> {
                FluentEmptyState(
                    title = "Couldn't load comments",
                    subtitle = errorMessage ?: "Check your network connection.",
                    actionLabel = "Retry",
                    emptyKind = FluentEmptyKind.HOME_OFFLINE,
                    onAction = { loadPage(page) }
                )
            }
            comments.isEmpty() -> {
                FluentEmptyState(
                    title = "No comments yet",
                    subtitle = "This gallery has no comments on nhentai.",
                    emptyKind = FluentEmptyKind.SEARCH_TAGS_HISTORY
                )
            }
            else -> {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(comments, key = { it.id }, contentType = { "comment_card" }) { comment ->
                        CommentCard(
                            comment = comment,
                            onPosterClick = {
                                if (comment.posterId > 0 && comment.posterSlug.isNotBlank()) {
                                    onOpenUserProfile(
                                        comment.posterId,
                                        comment.posterSlug,
                                        comment.posterUsername
                                    )
                                }
                            }
                        )
                    }
                    if (totalPages > 1) {
                        item(key = "comments_pager", contentType = "pager") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                ErgonomicPageSwitcher(
                                    currentPage = page,
                                    totalPages = totalPages,
                                    onSelectPage = { p -> loadPage(p) },
                                    onOpenJumpSheet = { showJumpSheet = true }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showJumpSheet) {
        ChangePageSheet(
            currentPage = page,
            totalPages = totalPages,
            onDismiss = { showJumpSheet = false },
            onJumpToPage = { p -> loadPage(p) }
        )
    }
}

@Composable
private fun CommentCard(
    comment: CommentItem,
    onPosterClick: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val context = LocalContext.current
    val initialChar = comment.posterUsername.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"

    FluentCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onPosterClick),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(fluent.accentContainer),
                contentAlignment = Alignment.Center
            ) {
                if (!comment.posterAvatarUrl.isNullOrBlank()) {
                    val avatarReq = remember(context, comment.posterAvatarUrl) {
                        ImageRequest.Builder(context)
                            .data(comment.posterAvatarUrl)
                            .size(96, 96)
                            .build()
                    }
                    AsyncImage(
                        model = avatarReq,
                        contentDescription = comment.posterUsername,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Text(
                        text = initialChar,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = fluent.accent
                    )
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = comment.posterUsername,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = fluent.textPrimary
                    )
                    if (comment.isStaff || comment.isSuperuser) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = fluent.accentContainer,
                            border = BorderStroke(1.dp, fluent.accent.copy(alpha = 0.4f))
                        ) {
                            Text(
                                text = "Staff",
                                style = MaterialTheme.typography.labelSmall,
                                color = fluent.accent,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
                Text(
                    text = FormattingUtils.formatRelativeDate(comment.postDateMillis),
                    style = MaterialTheme.typography.labelSmall,
                    color = fluent.textTertiary
                )
            }
        }

        Text(
            text = comment.body,
            style = MaterialTheme.typography.bodyMedium,
            color = fluent.textPrimary,
            modifier = Modifier.padding(top = 8.dp)
        )
    }
}
