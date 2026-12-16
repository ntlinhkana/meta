package com.kana.meta.ui.screens.comments

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.kana.meta.core.model.CaptchaInfo
import com.kana.meta.core.model.CommentItem
import com.kana.meta.core.model.MetaApiError
import com.kana.meta.core.model.MetaApiException
import com.kana.meta.core.model.PowChallenge
import com.kana.meta.core.policy.ApiErrorParser
import com.kana.meta.core.policy.CacheFreshness
import com.kana.meta.core.policy.GalleryCodeJumpPolicy
import com.kana.meta.core.policy.GalleryCodeJumpTarget
import com.kana.meta.core.util.FormattingUtils
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.auth.PowSolveResult
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.ui.components.BookPageTurnStage
import com.kana.meta.ui.components.ChangePageSheet
import com.kana.meta.ui.components.ClipboardFeedbackHelper
import com.kana.meta.ui.components.EditorialScreentoneSurface
import com.kana.meta.ui.components.FloatingPageSwitcherOverlay
import com.kana.meta.ui.components.FluentCard
import com.kana.meta.ui.components.FluentEmptyKind
import com.kana.meta.ui.components.FluentEmptyState
import com.kana.meta.ui.components.FluentInlineNetworkBanner
import com.kana.meta.ui.components.FluentTopBar
import com.kana.meta.ui.components.GlobalImeDismissHost
import com.kana.meta.ui.components.SpinningRefreshIconButton
import com.kana.meta.ui.components.TurnstileWidgetBox
import com.kana.meta.ui.components.registerFocusedTextFieldBounds
import com.kana.meta.ui.theme.LocalFluentColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommentsScreen(
    container: MetaContainer,
    galleryId: Int,
    galleryTitle: String,
    onBack: () -> Unit,
    onOpenUserProfile: (Int, String, String) -> Unit,
    onOpenGalleryById: (Int) -> Unit = {},
    onOpenReaderAtPage: ((Int, Int) -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    val scope = rememberCoroutineScope()
    val account by container.loginManager.accountState.collectAsState()

    var comments by remember(galleryId) { mutableStateOf<List<CommentItem>>(emptyList()) }
    var page by remember(galleryId) { mutableIntStateOf(1) }
    var loadedPage by remember(galleryId) { mutableIntStateOf(1) }
    var failedPage by remember(galleryId) { mutableStateOf<Int?>(null) }
    var requestedPage by remember(galleryId) { mutableIntStateOf(1) }
    var pageDirection by remember(galleryId) { mutableIntStateOf(1) }
    var turningPage by remember(galleryId) { mutableStateOf(false) }
    var totalPages by remember(galleryId) { mutableIntStateOf(1) }
    var totalCount by remember(galleryId) { mutableIntStateOf(0) }
    var loading by remember(galleryId) { mutableStateOf(true) }
    var refreshing by remember(galleryId) { mutableStateOf(false) }
    var loadedOnce by remember(galleryId) { mutableStateOf(false) }
    var errorMessage by remember(galleryId) { mutableStateOf<String?>(null) }
    var showJumpSheet by remember { mutableStateOf(false) }
    var showComposerSheet by remember { mutableStateOf(false) }
    var scrollToTopNonce by remember(galleryId) { mutableIntStateOf(0) }
    val listState = rememberLazyListState()

    LaunchedEffect(scrollToTopNonce) {
        if (scrollToTopNonce > 0) {
            listState.scrollToItem(0, 0)
        }
    }

    fun loadPage(targetPage: Int, forceNetwork: Boolean = false, isRefresh: Boolean = false) {
        val wasSameLoadedPage = loadedOnce && targetPage == loadedPage && comments.isNotEmpty()
        pageDirection = if (targetPage >= page) 1 else -1
        requestedPage = targetPage
        scope.launch {
            val cached = withContext(Dispatchers.IO) {
                container.apiCache.getComments(galleryId, targetPage)
            }
            if (!forceNetwork && cached.freshness == CacheFreshness.FRESH && cached.value != null) {
                comments = cached.value.comments.distinctBy { it.id }
                page = cached.value.page
                loadedPage = cached.value.page
                failedPage = null
                requestedPage = cached.value.page
                totalPages = cached.value.totalPages.coerceAtLeast(1)
                totalCount = cached.value.totalCount
                errorMessage = null
                loading = false
                refreshing = false
                loadedOnce = true
                turningPage = false
                if (!wasSameLoadedPage) {
                    scrollToTopNonce++
                }
                return@launch
            }
            val inPlaceRefresh = (isRefresh || (forceNetwork && wasSameLoadedPage)) && comments.isNotEmpty()
            val isTurn = !inPlaceRefresh && !wasSameLoadedPage && comments.isNotEmpty() && targetPage != loadedPage
            if (isTurn) {
                page = targetPage
                turningPage = true
            }
            loading = !inPlaceRefresh
            refreshing = inPlaceRefresh
            errorMessage = null
            failedPage = null
            val fetchRes = try {
                Result.success(container.api.fetchComments(galleryId, targetPage))
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Result.failure(t)
            }
            fetchRes
                .onSuccess { res ->
                    withContext(Dispatchers.IO) {
                        container.apiCache.putComments(galleryId, targetPage, res)
                    }
                    comments = res.comments.distinctBy { it.id }
                    page = res.page
                    loadedPage = res.page
                    failedPage = null
                    requestedPage = res.page
                    totalPages = res.totalPages.coerceAtLeast(1)
                    totalCount = res.totalCount
                    loading = false
                    refreshing = false
                    loadedOnce = true
                    turningPage = false
                    if (!wasSameLoadedPage) {
                        scrollToTopNonce++
                    }
                }
                .onFailure { err ->
                    val stale = cached.value
                    if (stale != null) {
                        comments = stale.comments.distinctBy { it.id }
                        page = stale.page
                        loadedPage = stale.page
                        failedPage = null
                        requestedPage = stale.page
                        totalPages = stale.totalPages.coerceAtLeast(1)
                        totalCount = stale.totalCount
                        errorMessage = null
                        loadedOnce = true
                    } else {
                        val friendly = NhentaiApi.friendlyErrorMessage(err, "Cannot reach nhentai. Check your network or VPN.")
                        page = loadedPage
                        requestedPage = loadedPage
                        failedPage = targetPage
                        errorMessage = friendly
                        if (comments.isNotEmpty()) {
                            container.statusFeedback.show(friendly, 2200L)
                        }
                    }
                    loading = false
                    refreshing = false
                    turningPage = false
                }
        }
    }

    LaunchedEffect(galleryId) {
        loadPage(1, forceNetwork = false)
    }

    val navBottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
    ) {
        FluentTopBar(
            title = "Comments",
            subtitle = if (totalCount > 0) "$totalCount · $galleryTitle" else galleryTitle,
            onBack = onBack,
            actions = {
                if (account.isSignedIn || account.hasValidApiKey) {
                    IconButton(
                        onClick = {
                            if (account.isSignedIn) {
                                showComposerSheet = true
                            } else {
                                container.statusFeedback.show(
                                    "Posting comments requires a user account (API keys cannot post comments)"
                                )
                            }
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = "Write comment",
                            tint = fluent.accent
                        )
                    }
                }
                SpinningRefreshIconButton(
                    refreshing = loading || refreshing,
                    contentDescription = "Refresh comments",
                    onClick = { loadPage(page, forceNetwork = true, isRefresh = true) }
                )
            }
        )

        FluentInlineNetworkBanner(
            visible = errorMessage != null && comments.isNotEmpty(),
            message = errorMessage.orEmpty(),
            retryLabel = failedPage?.takeIf { it != page }?.let { "Retry Page $it" } ?: "Retry",
            onRetry = { loadPage(failedPage ?: page, forceNetwork = true) },
            onDismiss = {
                errorMessage = null
                failedPage = null
            }
        )

        val isFetchingPage = (loading && comments.isEmpty()) || turningPage
        val settledKey = "comments_${galleryId}_$loadedPage"

        Box(modifier = Modifier.weight(1f)) {
            PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = { loadPage(page, forceNetwork = true, isRefresh = true) },
                modifier = Modifier.fillMaxSize()
            ) {
            BookPageTurnStage(
                pageKey = settledKey,
                pageDirection = pageDirection,
                isLoadingPage = isFetchingPage,
                loadingLabel = if (turningPage) {
                    "Turning to Page $requestedPage..."
                } else {
                    "Loading comments..."
                },
                modifier = Modifier.fillMaxSize()
            ) {
                when {
                    errorMessage != null && comments.isEmpty() -> {
                        FluentEmptyState(
                            title = "Couldn't load comments",
                            subtitle = errorMessage ?: "Check your network connection.",
                            actionLabel = "Retry",
                            emptyKind = FluentEmptyKind.HOME_OFFLINE,
                            onAction = { loadPage(page, forceNetwork = true) }
                        )
                    }
                    comments.isEmpty() -> {
                        if (!loading) {
                            FluentEmptyState(
                                title = "No comments yet",
                                subtitle = "This gallery has no comments on nhentai.",
                                emptyKind = FluentEmptyKind.SEARCH_TAGS_HISTORY
                            )
                        } else {
                            Box(modifier = Modifier.fillMaxSize())
                        }
                    }
                    else -> {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = 14.dp,
                                end = 14.dp,
                                top = 8.dp,
                                bottom = (if (totalPages > 1) 86.dp else 12.dp) + navBottomInset
                            ),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(comments, key = { it.id }, contentType = { "comment_card" }) { comment ->
                                val context = LocalContext.current
                                val haptic = LocalHapticFeedback.current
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
                                    },
                                    onCopyComment = {
                                        ClipboardFeedbackHelper.copyWithFeedback(
                                            context = context,
                                            haptic = haptic,
                                            statusFeedback = container.statusFeedback,
                                            label = "Comment",
                                            rawValue = comment.body,
                                            stripCountSuffix = false
                                        )
                                    },
                                    onOpenJumpTarget = { target ->
                                        val pg = target.pageOneBased
                                        if (pg != null && pg > 0 && onOpenReaderAtPage != null) {
                                            onOpenReaderAtPage(target.galleryId, pg)
                                        } else {
                                            onOpenGalleryById(target.galleryId)
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
            }
            FloatingPageSwitcherOverlay(
                visible = totalPages > 1,
                currentPage = page,
                totalPages = totalPages,
                onSelectPage = { p -> loadPage(p) },
                onOpenJumpSheet = { showJumpSheet = true },
                hostFabMode = false,
                renderAboveSharedCover = false
            )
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

    if (showComposerSheet) {
        CommentComposerSheet(
            container = container,
            galleryId = galleryId,
            onDismiss = { showComposerSheet = false },
            onCommentPosted = { posted ->
                showComposerSheet = false
                comments = (listOf(posted) + comments).distinctBy { it.id }
                totalCount += 1
                scrollToTopNonce += 1
                scope.launch(Dispatchers.IO) {
                    container.apiCache.invalidateComments(galleryId, 1)
                }
                container.statusFeedback.show("Comment posted")
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CommentComposerSheet(
    container: MetaContainer,
    galleryId: Int,
    onDismiss: () -> Unit,
    onCommentPosted: (CommentItem) -> Unit
) {
    val fluent = LocalFluentColors.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var commentText by remember { mutableStateOf("") }
    var captchaInfo by remember { mutableStateOf<CaptchaInfo?>(null) }
    var overrideCaptchaKey by remember { mutableStateOf<String?>(null) }
    var powChallenge by remember { mutableStateOf<PowChallenge?>(null) }
    var loadingGates by remember { mutableStateOf(true) }
    var gateError by remember { mutableStateOf<String?>(null) }
    var turnstileToken by remember { mutableStateOf<String?>(null) }
    var turnstileResetNonce by remember { mutableIntStateOf(0) }
    var submitting by remember { mutableStateOf(false) }
    var submitError by remember { mutableStateOf<String?>(null) }
    var bodyFieldError by remember { mutableStateOf<String?>(null) }

    suspend fun loadCommentGates() {
        loadingGates = true
        gateError = null
        val loaded = try {
            Result.success(
                coroutineScope {
                    val cap = async { container.api.fetchCaptchaInfo() }
                    val pow = async { container.api.fetchPowChallenge("comment") }
                    cap.await() to pow.await()
                }
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
        loadingGates = false
        loaded.onSuccess { (cap, pow) ->
            captchaInfo = cap
            powChallenge = pow
            gateError = null
        }.onFailure { err ->
            gateError = ApiErrorParser.classifyThrowable(err, "Unable to load comment verification").userMessage
        }
    }

    LaunchedEffect(galleryId) {
        loadCommentGates()
    }

    fun submitComment() {
        if (submitting) return
        val trimmed = commentText.trim()
        submitError = null
        bodyFieldError = null
        if (trimmed.length < 10) {
            bodyFieldError = "Comment must be at least 10 characters"
            return
        }
        if (trimmed.length > 1000) {
            bodyFieldError = "Comment must be 1000 characters or fewer"
            return
        }
        submitting = true
        scope.launch {
            try {
                val activePow = powChallenge ?: container.api.fetchPowChallenge("comment").also {
                    powChallenge = it
                }
                when (val solved = container.powSolver.solve(activePow.challenge, activePow.difficulty)) {
                    is PowSolveResult.RequiresImplementation -> {
                        submitError = solved.reason
                        submitting = false
                        return@launch
                    }
                    is PowSolveResult.Solved -> {
                        val created = container.api.postComment(
                            galleryId = galleryId,
                            commentBody = trimmed,
                            powChallenge = solved.challenge,
                            powNonce = solved.nonce,
                            captchaResponse = turnstileToken
                        )
                        submitting = false
                        onCommentPosted(created)
                    }
                }
            } catch (e: MetaApiException) {
                when (val err = e.apiError) {
                    is MetaApiError.ForbiddenCaptcha -> {
                        overrideCaptchaKey = err.captchaPublicKey
                        turnstileToken = null
                        turnstileResetNonce += 1
                        submitError = err.userMessage
                    }
                    is MetaApiError.ValidationError -> {
                        bodyFieldError = err.fieldErrors["body"]
                        submitError = err.userMessage
                        turnstileToken = null
                        turnstileResetNonce += 1
                    }
                    is MetaApiError.ForbiddenBusiness,
                    is MetaApiError.RateLimited,
                    is MetaApiError.FeatureDisabled,
                    is MetaApiError.BadRequest,
                    is MetaApiError.Unauthorized,
                    is MetaApiError.Conflict,
                    is MetaApiError.CloudflareChallenge,
                    is MetaApiError.NetworkTransport,
                    is MetaApiError.ServerError -> {
                        submitError = err.userMessage
                        turnstileToken = null
                        turnstileResetNonce += 1
                    }
                }
                runCatching { container.api.fetchPowChallenge("comment") }.onSuccess {
                    powChallenge = it
                }
                submitting = false
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                submitError = ApiErrorParser.classifyThrowable(e, "Failed to post comment").userMessage
                turnstileToken = null
                turnstileResetNonce += 1
                submitting = false
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = { if (!submitting) onDismiss() },
        sheetState = sheetState,
        containerColor = fluent.surfaceElevated
    ) {
        GlobalImeDismissHost(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Write a Comment",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = fluent.textPrimary
                    )
                    Text(
                        text = "${commentText.trim().length} / 1000",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (commentText.trim().length in 10..1000) fluent.accent else fluent.textTertiary
                    )
                }

                OutlinedTextField(
                    value = commentText,
                    onValueChange = {
                        if (it.length <= 1050) {
                            commentText = it
                            if (bodyFieldError != null) bodyFieldError = null
                        }
                    },
                    label = { Text("Your comment (10–1000 characters)") },
                    minLines = 3,
                    maxLines = 6,
                    isError = bodyFieldError != null,
                    supportingText = bodyFieldError?.let { msg ->
                        { Text(msg, color = fluent.danger) }
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .registerFocusedTextFieldBounds()
                )

                val effectiveSiteKey = overrideCaptchaKey?.takeIf { it.isNotBlank() }
                    ?: captchaInfo?.siteKey?.takeIf { it.isNotBlank() }

                when {
                    loadingGates -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(68.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = fluent.accent
                            )
                            Text(
                                text = "Loading verification...",
                                style = MaterialTheme.typography.bodySmall,
                                color = fluent.textSecondary
                            )
                        }
                    }
                    gateError != null -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = gateError!!,
                                style = MaterialTheme.typography.bodySmall,
                                color = fluent.danger,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = { scope.launch { loadCommentGates() } }) {
                                Text("Retry")
                            }
                        }
                    }
                    effectiveSiteKey != null -> {
                        TurnstileWidgetBox(
                            siteKey = effectiveSiteKey,
                            resetNonce = turnstileResetNonce,
                            onTokenReceived = { tok ->
                                turnstileToken = tok
                                if (submitError?.contains("widget", ignoreCase = true) == true) {
                                    submitError = null
                                }
                            },
                            onTokenExpired = { turnstileToken = null },
                            onWidgetError = {
                                turnstileToken = null
                            },
                            onRetryRequested = {
                                turnstileToken = null
                                submitError = null
                                turnstileResetNonce += 1
                                scope.launch { loadCommentGates() }
                            }
                        )
                    }
                }

                if (!submitError.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = fluent.danger.copy(alpha = 0.10f),
                        border = BorderStroke(1.dp, fluent.danger.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = submitError!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = fluent.danger,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                val canPost = !submitting && !loadingGates && commentText.trim().length in 10..1000
                EditorialScreentoneSurface(
                    shape = RoundedCornerShape(14.dp),
                    onClick = { if (canPost) submitComment() },
                    elevation = if (canPost) 4.dp else 0.dp,
                    containerColor = if (canPost) fluent.accent else fluent.accent.copy(alpha = 0.48f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (submitting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = fluent.onAccent
                            )
                        }
                        Text(
                            text = if (submitting) "Posting..." else "Post Comment",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = fluent.onAccent
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CommentCard(
    comment: CommentItem,
    onPosterClick: () -> Unit,
    onCopyComment: () -> Unit,
    onOpenJumpTarget: (GalleryCodeJumpTarget) -> Unit
) {
    val fluent = LocalFluentColors.current
    val context = LocalContext.current
    val initialChar = comment.posterUsername.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"
    val inlineSpans = remember(comment.body) {
        GalleryCodeJumpPolicy.findInlineJumpSpans(comment.body)
    }
    val annotatedBody = remember(comment.body, inlineSpans, fluent.accent) {
        buildAnnotatedString {
            append(comment.body)
            for (span in inlineSpans) {
                if (span.start in 0 until span.endExclusive && span.endExclusive <= comment.body.length) {
                    addStyle(
                        style = SpanStyle(
                            color = fluent.accent,
                            fontWeight = FontWeight.SemiBold,
                            textDecoration = TextDecoration.Underline
                        ),
                        start = span.start,
                        end = span.endExclusive
                    )
                }
            }
        }
    }
    var textLayoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }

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

        if (inlineSpans.isEmpty()) {
            Text(
                text = comment.body,
                style = MaterialTheme.typography.bodyMedium,
                color = fluent.textPrimary,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .combinedClickable(
                        onClick = {},
                        onLongClick = onCopyComment
                    )
            )
        } else {
            Text(
                text = annotatedBody,
                style = MaterialTheme.typography.bodyMedium,
                color = fluent.textPrimary,
                onTextLayout = { textLayoutResult = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .pointerInput(inlineSpans, onCopyComment) {
                        detectTapGestures(
                            onLongPress = { onCopyComment() },
                            onTap = { tapOffset ->
                                val layout = textLayoutResult ?: return@detectTapGestures
                                val charOffset = layout.getOffsetForPosition(tapOffset)
                                val hit = inlineSpans.firstOrNull { span ->
                                    charOffset in span.start until span.endExclusive
                                }
                                if (hit != null) {
                                    onOpenJumpTarget(hit.target)
                                }
                            }
                        )
                    }
            )
        }
    }
}
