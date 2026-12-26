package com.kana.meta.ui.screens.comments

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.kana.meta.core.model.CommentItem
import com.kana.meta.core.model.MetaApiError
import com.kana.meta.core.model.MetaApiException
import com.kana.meta.core.policy.ApiErrorParser
import com.kana.meta.core.policy.CacheFreshness
import com.kana.meta.core.policy.GalleryCodeJumpPolicy
import com.kana.meta.core.policy.GalleryCodeJumpTarget
import com.kana.meta.core.policy.ScrollTopCommand
import com.kana.meta.core.policy.ScrollTopDispatchMode
import com.kana.meta.core.policy.ScrollViewportTracker
import com.kana.meta.core.util.FormattingUtils
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.auth.PowSolveResult
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.ui.components.BookPageTurnStage
import com.kana.meta.ui.components.ChangePageSheet
import com.kana.meta.ui.components.ClipboardFeedbackHelper
import com.kana.meta.ui.components.FloatingPageSwitcherOverlay
import com.kana.meta.ui.components.FluentAcrylicBackdropSurface
import com.kana.meta.ui.components.FluentCard
import com.kana.meta.ui.components.FluentEmptyKind
import com.kana.meta.ui.components.FluentEmptyState
import com.kana.meta.ui.components.FluentExpandableSection
import com.kana.meta.ui.components.FluentInlineNetworkBanner
import com.kana.meta.ui.components.FluentPullToRefreshBox
import com.kana.meta.ui.components.FluentTopBar
import com.kana.meta.ui.components.GlobalImeDismissHost
import com.kana.meta.ui.components.LucianLoadingDoneButton
import com.kana.meta.ui.components.LucianLoadingDoneDefaults
import com.kana.meta.ui.components.LucianLoadingDoneState
import com.kana.meta.ui.components.TurnstileWidgetBox
import com.kana.meta.ui.components.chromeTapToDismissIfActive
import com.kana.meta.ui.components.lucianAnimateItem
import com.kana.meta.ui.components.recordAndSoftenContentBackdrop
import com.kana.meta.ui.components.registerFocusedTextFieldBounds
import com.kana.meta.ui.components.rememberContentBackdropState
import com.kana.meta.ui.components.LucianBackToTopButton
import com.kana.meta.ui.components.rememberDeterministicListState
import com.kana.meta.ui.theme.LocalSessionLocked
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun CommentsScreen(
    container: MetaContainer,
    galleryId: Int,
    galleryTitle: String,
    onBack: () -> Unit,
    onOpenUserProfile: (Int, String, String) -> Unit,
    onOpenGalleryById: (Int) -> Unit = {},
    onOpenReaderAtPage: ((Int, Int) -> Unit)? = null,
    onOpenLogin: (() -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val haptic = LocalHapticFeedback.current
    val account by container.loginManager.accountState.collectAsState()
    val imeInsets = WindowInsets.ime
    val imeVisible by remember(imeInsets, density) {
        derivedStateOf { imeInsets.getBottom(density) > 0 }
    }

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
    var fetchCommentsJob by remember(galleryId) { mutableStateOf<Job?>(null) }
    var showJumpSheet by remember { mutableStateOf(false) }

    DisposableEffect(galleryId) {
        onDispose {
            fetchCommentsJob?.cancel()
        }
    }
    val scrollTracker = remember(galleryId) { ScrollViewportTracker() }
    var scrollCommand by remember(galleryId) { mutableStateOf(ScrollTopCommand()) }
    val listState = rememberDeterministicListState(
        tracker = scrollTracker,
        command = scrollCommand,
        datasetVersion = Triple(loadedPage, comments.firstOrNull()?.id, comments.size)
    )

    fun requestListScrollToTop(animated: Boolean) {
        val mode = if (animated && !reduceMotion) {
            ScrollTopDispatchMode.ANIMATE
        } else {
            ScrollTopDispatchMode.SNAP
        }
        scrollCommand = scrollTracker.nextCommand(mode)
    }

    var commentText by remember(galleryId) { mutableStateOf("") }
    var composerError by remember(galleryId) { mutableStateOf<String?>(null) }
    var submitting by remember(galleryId) { mutableStateOf(false) }
    var submitMorphState by remember(galleryId) { mutableStateOf(LucianLoadingDoneState.IDLE) }
    var captchaKnownRequired by remember(galleryId) { mutableStateOf(false) }
    var cachedCaptchaSiteKey by remember(galleryId) { mutableStateOf<String?>(null) }
    var showTurnstileModal by remember(galleryId) { mutableStateOf(false) }
    var turnstileResetNonce by remember(galleryId) { mutableIntStateOf(0) }
    var pendingBodyForTurnstile by remember(galleryId) { mutableStateOf("") }
    var turnstileModalError by remember(galleryId) { mutableStateOf<String?>(null) }
    var preSolvedPowDeferred by remember(galleryId) { mutableStateOf<CompletableDeferred<PowSolveResult>?>(null) }
    var preSolveJob by remember(galleryId) { mutableStateOf<Job?>(null) }

    val backdropState = rememberContentBackdropState()

    BackHandler(enabled = showTurnstileModal) {
        if (!submitting) {
            preSolveJob?.cancel()
            preSolvedPowDeferred = null
            showTurnstileModal = false
            turnstileModalError = null
        }
    }

    fun loadPage(targetPage: Int, forceNetwork: Boolean = false, isRefresh: Boolean = false) {
        val wasSameLoadedPage = loadedOnce && targetPage == loadedPage && comments.isNotEmpty()
        if (!forceNetwork && !isRefresh && wasSameLoadedPage) {
            if (fetchCommentsJob?.isActive == true ||
                loading ||
                turningPage ||
                refreshing ||
                page != loadedPage ||
                requestedPage != loadedPage
            ) {
                fetchCommentsJob?.cancel()
                fetchCommentsJob = null
                page = loadedPage
                requestedPage = loadedPage
                loading = false
                turningPage = false
                refreshing = false
            }
            return
        }
        pageDirection = if (targetPage >= page) 1 else -1
        requestedPage = targetPage
        fetchCommentsJob?.cancel()
        fetchCommentsJob = scope.launch {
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
                    requestListScrollToTop(animated = false)
                } else if (isRefresh) {
                    requestListScrollToTop(animated = true)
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
                        requestListScrollToTop(animated = false)
                    } else if (isRefresh) {
                        requestListScrollToTop(animated = true)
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

    fun startFreshPowPreSolve(): CompletableDeferred<PowSolveResult> {
        preSolveJob?.cancel()
        val deferred = CompletableDeferred<PowSolveResult>()
        preSolvedPowDeferred = deferred
        preSolveJob = scope.launch {
            try {
                val freshPow = container.api.fetchPowChallenge("comment")
                val solved = container.powSolver.solve(freshPow.challenge, freshPow.difficulty)
                deferred.complete(solved)
            } catch (ce: CancellationException) {
                deferred.cancel(ce)
                throw ce
            } catch (t: Throwable) {
                deferred.completeExceptionally(t)
            }
        }
        return deferred
    }

    fun openTurnstileVerificationModal(bodyToPost: String, overrideSiteKey: String? = null) {
        submitMorphState = LucianLoadingDoneState.IDLE
        pendingBodyForTurnstile = bodyToPost
        turnstileModalError = null
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        startFreshPowPreSolve()
        val existingKey = overrideSiteKey?.takeIf { it.isNotBlank() }
            ?: cachedCaptchaSiteKey?.takeIf { it.isNotBlank() }
        if (existingKey != null) {
            cachedCaptchaSiteKey = existingKey
            turnstileResetNonce += 1
            showTurnstileModal = true
        } else {
            showTurnstileModal = true
            scope.launch {
                try {
                    val info = container.api.fetchCaptchaInfo()
                    val key = info.siteKey.takeIf { it.isNotBlank() }
                    if (key != null) {
                        cachedCaptchaSiteKey = key
                        turnstileResetNonce += 1
                    } else {
                        turnstileModalError = "Verification key unavailable right now."
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    turnstileModalError = ApiErrorParser.classifyThrowable(t, "Could not load verification").userMessage
                }
            }
        }
    }

    fun handleCommentPosted(created: CommentItem) {
        showTurnstileModal = false
        turnstileModalError = null
        pendingBodyForTurnstile = ""
        preSolveJob?.cancel()
        preSolvedPowDeferred = null
        commentText = ""
        composerError = null
        submitting = false
        submitMorphState = LucianLoadingDoneState.SUCCESS
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        comments = (listOf(created) + comments).distinctBy { it.id }
        totalCount += 1
        requestListScrollToTop(animated = true)
        scope.launch(Dispatchers.IO) {
            container.apiCache.invalidateComments(galleryId, 1)
        }
        container.statusFeedback.show("Comment posted")
    }

    fun submitCommentWithTurnstileToken(token: String) {
        if (submitting) return
        val bodyToPost = pendingBodyForTurnstile.trim().ifEmpty { commentText.trim() }
        if (bodyToPost.length !in 10..1000) {
            showTurnstileModal = false
            composerError = "Comment must be 10–1000 characters"
            submitMorphState = LucianLoadingDoneState.IDLE
            return
        }
        submitting = true
        submitMorphState = LucianLoadingDoneState.LOADING
        turnstileModalError = null
        scope.launch {
            try {
                val solved = try {
                    val pending = preSolvedPowDeferred
                    if (pending != null) {
                        pending.await()
                    } else {
                        val fresh = container.api.fetchPowChallenge("comment")
                        container.powSolver.solve(fresh.challenge, fresh.difficulty)
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    val fresh = container.api.fetchPowChallenge("comment")
                    container.powSolver.solve(fresh.challenge, fresh.difficulty)
                }
                preSolvedPowDeferred = null
                when (solved) {
                    is PowSolveResult.RequiresImplementation -> {
                        turnstileModalError = solved.reason
                        submitting = false
                        submitMorphState = LucianLoadingDoneState.IDLE
                    }
                    is PowSolveResult.Solved -> {
                        val created = container.api.postComment(
                            galleryId = galleryId,
                            commentBody = bodyToPost,
                            powChallenge = solved.challenge,
                            powNonce = solved.nonce,
                            captchaResponse = token
                        )
                        handleCommentPosted(created)
                    }
                }
            } catch (e: MetaApiException) {
                when (val err = e.apiError) {
                    is MetaApiError.ForbiddenCaptcha -> {
                        err.captchaPublicKey?.takeIf { it.isNotBlank() }?.let { cachedCaptchaSiteKey = it }
                        turnstileModalError = err.userMessage
                        startFreshPowPreSolve()
                        turnstileResetNonce += 1
                    }
                    is MetaApiError.ValidationError -> {
                        showTurnstileModal = false
                        composerError = err.fieldErrors["body"] ?: err.userMessage
                    }
                    else -> {
                        showTurnstileModal = false
                        composerError = err.userMessage
                    }
                }
                submitting = false
                submitMorphState = LucianLoadingDoneState.IDLE
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                showTurnstileModal = false
                composerError = ApiErrorParser.classifyThrowable(e, "Failed to post comment").userMessage
                submitting = false
                submitMorphState = LucianLoadingDoneState.IDLE
            }
        }
    }

    fun submitCommentOptimistic() {
        if (submitting || submitMorphState != LucianLoadingDoneState.IDLE) return
        val trimmed = commentText.trim()
        composerError = null
        if (trimmed.length < 10) {
            composerError = "Comment must be at least 10 characters"
            return
        }
        if (trimmed.length > 1000) {
            composerError = "Comment must be 1000 characters or fewer"
            return
        }
        if (captchaKnownRequired) {
            openTurnstileVerificationModal(trimmed)
            return
        }
        submitting = true
        submitMorphState = LucianLoadingDoneState.LOADING
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        scope.launch {
            try {
                val activePow = container.api.fetchPowChallenge("comment")
                when (val solved = container.powSolver.solve(activePow.challenge, activePow.difficulty)) {
                    is PowSolveResult.RequiresImplementation -> {
                        composerError = solved.reason
                        submitting = false
                        submitMorphState = LucianLoadingDoneState.IDLE
                    }
                    is PowSolveResult.Solved -> {
                        val created = container.api.postComment(
                            galleryId = galleryId,
                            commentBody = trimmed,
                            powChallenge = solved.challenge,
                            powNonce = solved.nonce,
                            captchaResponse = null
                        )
                        handleCommentPosted(created)
                    }
                }
            } catch (e: MetaApiException) {
                val err = e.apiError
                val needsCaptcha = err is MetaApiError.ForbiddenCaptcha ||
                    (err is MetaApiError.BadRequest && (
                        err.userMessage.contains("captcha", ignoreCase = true) ||
                            err.userMessage.contains("turnstile", ignoreCase = true)
                        ))
                if (needsCaptcha) {
                    captchaKnownRequired = true
                    submitting = false
                    submitMorphState = LucianLoadingDoneState.IDLE
                    val key = (err as? MetaApiError.ForbiddenCaptcha)?.captchaPublicKey
                    openTurnstileVerificationModal(trimmed, overrideSiteKey = key)
                } else {
                    composerError = when (err) {
                        is MetaApiError.ValidationError -> err.fieldErrors["body"] ?: err.userMessage
                        else -> err.userMessage
                    }
                    submitting = false
                    submitMorphState = LucianLoadingDoneState.IDLE
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                composerError = ApiErrorParser.classifyThrowable(e, "Failed to post comment").userMessage
                submitting = false
                submitMorphState = LucianLoadingDoneState.IDLE
            }
        }
    }

    LaunchedEffect(galleryId, submitMorphState, reduceMotion) {
        if (submitMorphState == LucianLoadingDoneState.SUCCESS) {
            delay(LucianLoadingDoneDefaults.successHoldMs(reduceMotion))
            submitMorphState = LucianLoadingDoneState.IDLE
        }
    }

    LaunchedEffect(galleryId) {
        loadPage(1, forceNetwork = false)
    }

    GlobalImeDismissHost(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding()
                .imePadding()
        ) {
            FluentTopBar(
                title = "Comments",
                subtitle = if (totalCount > 0) "$totalCount · $galleryTitle" else galleryTitle,
                onBack = onBack,
                modifier = Modifier.chromeTapToDismissIfActive(
                    active = showTurnstileModal && !submitting,
                    onDismiss = {
                        preSolveJob?.cancel()
                        preSolvedPowDeferred = null
                        showTurnstileModal = false
                    }
                )
            )

            val turnstileBlurProgress by animateFloatAsState(
                targetValue = if (showTurnstileModal) 1f else 0f,
                animationSpec = LucianMotionTokens.tweenOrInstant(
                    durationMillis = 180,
                    easing = LucianMotionTokens.Ease,
                    reduceMotion = reduceMotion
                ),
                label = "comments_turnstile_blur"
            )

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
                            active = showTurnstileModal || turnstileBlurProgress > 0.001f,
                            blurRadius = 8.dp,
                            canvasColor = fluent.canvas,
                            fallbackProgressProvider = { turnstileBlurProgress }
                        )
                ) {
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
                        FluentPullToRefreshBox(
                            isRefreshing = refreshing,
                            onRefresh = {
                                requestListScrollToTop(animated = true)
                                loadPage(page, forceNetwork = true, isRefresh = true)
                            },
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
                                                bottom = if (totalPages > 1) 96.dp else 16.dp
                                            ),
                                            verticalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            items(comments, key = { it.id }, contentType = { "comment_card" }) { comment ->
                                                val context = LocalContext.current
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
                                                    },
                                                    modifier = lucianAnimateItem()
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        val isCommentsSessionLocked = LocalSessionLocked.current
                        LucianBackToTopButton(
                            visible = scrollTracker.isScrolledDown &&
                                !showTurnstileModal &&
                                !imeVisible &&
                                !isCommentsSessionLocked,
                            progressProvider = { scrollTracker.scrollProgress },
                            onClick = { requestListScrollToTop(animated = true) },
                            isScrollingProvider = { scrollTracker.isScrollInProgress },
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 16.dp, bottom = if (totalPages > 1) 76.dp else 16.dp)
                        )

                        FloatingPageSwitcherOverlay(
                            visible = totalPages > 1 && !showTurnstileModal && !imeVisible,
                            currentPage = page,
                            totalPages = totalPages,
                            onSelectPage = { p -> loadPage(p) },
                            onOpenJumpSheet = { showJumpSheet = true },
                            hostFabMode = false,
                            renderAboveSharedCover = false,
                            isLoading = loading || turningPage,
                            loadedPage = loadedPage.takeIf { it > 0 } ?: page
                        )
                    }

                    val composerBorderColor = fluent.border.copy(alpha = 0.65f)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .zIndex(1f)
                            .background(fluent.surfaceElevated)
                            .drawBehind {
                                val strokePx = 1.dp.toPx()
                                drawLine(
                                    color = composerBorderColor,
                                    start = Offset(0f, strokePx * 0.5f),
                                    end = Offset(size.width, strokePx * 0.5f),
                                    strokeWidth = strokePx
                                )
                            }
                    ) {
                        if (account.isSignedIn) {
                            val trimmedLen = commentText.trim().length
                            val canSend = trimmedLen in 10..1000 && !submitting
                            var lastComposerError by remember(galleryId) { mutableStateOf("") }
                            if (!composerError.isNullOrBlank()) {
                                lastComposerError = composerError!!
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                FluentExpandableSection(
                                    visible = !composerError.isNullOrBlank(),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = composerError?.takeIf { it.isNotBlank() } ?: lastComposerError,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = fluent.danger,
                                        modifier = Modifier.padding(horizontal = 4.dp)
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.Bottom,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedTextField(
                                        value = commentText,
                                        onValueChange = {
                                            if (it.length <= 1050) {
                                                commentText = it
                                                if (composerError != null) composerError = null
                                            }
                                        },
                                        placeholder = {
                                            Text(
                                                text = "Write a comment (10–1000 chars)...",
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        },
                                        minLines = 1,
                                        maxLines = 4,
                                        enabled = !submitting,
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .registerFocusedTextFieldBounds()
                                    )
                                    LucianLoadingDoneButton(
                                        state = submitMorphState,
                                        onClick = { submitCommentOptimistic() },
                                        enabled = canSend && submitMorphState == LucianLoadingDoneState.IDLE,
                                        label = "Post",
                                        loadingStateDescription = "Publishing",
                                        successStateDescription = "Published",
                                        minIdleWidth = 74.dp,
                                        height = 46.dp
                                    )
                                }
                                FluentExpandableSection(
                                    visible = trimmedLen > 0,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 4.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = if (trimmedLen < 10) "At least 10 characters required" else "Ready to post",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (trimmedLen < 10) fluent.textTertiary else fluent.accent
                                        )
                                        Text(
                                            text = "$trimmedLen / 1000",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (trimmedLen in 10..1000) fluent.textSecondary else fluent.danger
                                        )
                                    }
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = if (account.hasValidApiKey) {
                                        "API keys cannot post comments. Sign in with an account."
                                    } else {
                                        "Sign in to write a comment"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = fluent.textSecondary,
                                    modifier = Modifier.weight(1f)
                                )
                                if (onOpenLogin != null) {
                                    TextButton(onClick = onOpenLogin) {
                                        Text("Sign In", fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                    }
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = showTurnstileModal,
                    enter = fadeIn(
                        animationSpec = tween(
                            durationMillis = if (reduceMotion) 100 else 180,
                            easing = LucianMotionTokens.Ease
                        )
                    ),
                    exit = fadeOut(
                        animationSpec = tween(
                            durationMillis = if (reduceMotion) 90 else 150,
                            easing = LucianMotionTokens.Ease
                        )
                    ),
                    modifier = Modifier.fillMaxSize()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.38f))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {
                                    if (!submitting) {
                                        preSolveJob?.cancel()
                                        preSolvedPowDeferred = null
                                        showTurnstileModal = false
                                    }
                                }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        FluentAcrylicBackdropSurface(
                            shape = RoundedCornerShape(22.dp),
                            backdropState = backdropState,
                            elevation = 16.dp,
                            modifier = Modifier
                                .padding(horizontal = 20.dp)
                                .widthIn(max = 360.dp)
                                .fillMaxWidth()
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = {}
                                )
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 18.dp, vertical = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = "Quick Verification",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = fluent.textPrimary
                                )
                                Text(
                                    text = "Complete the check below to post your comment.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = fluent.textSecondary
                                )
                                val modalSiteKey = cachedCaptchaSiteKey?.takeIf { it.isNotBlank() }
                                when {
                                    submitting -> {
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
                                                text = "Posting comment...",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = fluent.textSecondary
                                            )
                                        }
                                    }
                                    modalSiteKey != null -> {
                                        TurnstileWidgetBox(
                                            siteKey = modalSiteKey,
                                            resetNonce = turnstileResetNonce,
                                            onTokenReceived = { tok ->
                                                submitCommentWithTurnstileToken(tok)
                                            },
                                            onTokenExpired = {
                                                turnstileModalError = "Verification expired — please try again."
                                            },
                                            onWidgetError = { msg ->
                                                turnstileModalError = msg
                                            },
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                    turnstileModalError == null -> {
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
                                }
                                var lastTurnstileError by remember(galleryId) { mutableStateOf("") }
                                if (!turnstileModalError.isNullOrBlank()) {
                                    lastTurnstileError = turnstileModalError!!
                                }
                                FluentExpandableSection(
                                    visible = !turnstileModalError.isNullOrBlank(),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = turnstileModalError?.takeIf { it.isNotBlank() } ?: lastTurnstileError,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = fluent.danger
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End
                                ) {
                                    TextButton(
                                        enabled = !submitting,
                                        onClick = {
                                            preSolveJob?.cancel()
                                            preSolvedPowDeferred = null
                                            showTurnstileModal = false
                                            turnstileModalError = null
                                        }
                                    ) {
                                        Text("Cancel")
                                    }
                                }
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CommentCard(
    comment: CommentItem,
    onPosterClick: () -> Unit,
    onCopyComment: () -> Unit,
    onOpenJumpTarget: (GalleryCodeJumpTarget) -> Unit,
    modifier: Modifier = Modifier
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

    FluentCard(modifier = modifier) {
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
