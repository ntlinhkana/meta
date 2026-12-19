package com.kana.meta.ui.screens.auth

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.kana.meta.R
import com.kana.meta.core.model.CaptchaInfo
import com.kana.meta.core.model.MetaApiError
import com.kana.meta.core.model.MetaApiException
import com.kana.meta.core.model.PowChallenge
import com.kana.meta.core.policy.ApiErrorParser
import com.kana.meta.core.policy.HostSecurityPolicy
import com.kana.meta.core.util.UrlUtils
import com.kana.meta.core.util.runSuspendCatching
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.auth.PowSolveResult
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.ui.components.ConfirmActionSheet
import com.kana.meta.ui.components.DirectionalContentTransition
import com.kana.meta.ui.components.FluentCard
import com.kana.meta.ui.components.FluentExpandableSection
import com.kana.meta.ui.components.FluentIconButton
import com.kana.meta.ui.components.FluentSegmentedTabPill
import com.kana.meta.ui.components.FluentTabSegment
import com.kana.meta.ui.components.FluentTopBar
import com.kana.meta.ui.components.LucianAuthSubmitButton
import com.kana.meta.ui.components.LucianAuthSubmitState
import com.kana.meta.ui.components.LucianAuthTextField
import com.kana.meta.ui.components.TurnstileWidgetBox
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class AuthFormMode(val label: String, val powAction: String) {
    SIGN_IN("Sign In", "login"),
    REGISTER("Create Account", "register")
}

private val SIMPLE_EMAIL_REGEX = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")

@Composable
fun LoginScreen(
    container: MetaContainer,
    onBack: () -> Unit,
    initialRegisterMode: Boolean = false
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current

    var mode by rememberSaveable(initialRegisterMode) {
        mutableStateOf(if (initialRegisterMode) AuthFormMode.REGISTER else AuthFormMode.SIGN_IN)
    }
    var username by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var passwordMasked by rememberSaveable { mutableStateOf(true) }

    var captchaInfo by remember { mutableStateOf<CaptchaInfo?>(null) }
    var powChallenge by remember { mutableStateOf<PowChallenge?>(null) }
    var loadingGates by remember { mutableStateOf(true) }
    var gateError by remember { mutableStateOf<String?>(null) }
    var turnstileToken by remember { mutableStateOf<String?>(null) }
    var turnstileResetNonce by remember { mutableIntStateOf(0) }

    var submitButtonState by remember { mutableStateOf(LucianAuthSubmitState.IDLE) }
    val submitting = submitButtonState != LucianAuthSubmitState.IDLE
    var formError by remember { mutableStateOf<String?>(null) }
    var fieldErrors by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var usernameShakeNonce by remember { mutableIntStateOf(0) }
    var emailShakeNonce by remember { mutableIntStateOf(0) }
    var passwordShakeNonce by remember { mutableIntStateOf(0) }

    fun triggerFieldErrorShakes(errors: Map<String, String>) {
        if (errors.containsKey("username")) usernameShakeNonce += 1
        if (errors.containsKey("email")) emailShakeNonce += 1
        if (errors.containsKey("password")) passwordShakeNonce += 1
    }

    suspend fun loadAuthGates(targetMode: AuthFormMode) {
        loadingGates = true
        gateError = null
        val loaded = try {
            Result.success(
                coroutineScope {
                    val capDeferred = async { container.api.fetchCaptchaInfo() }
                    val powDeferred = async { container.api.fetchPowChallenge(targetMode.powAction) }
                    capDeferred.await() to powDeferred.await()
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
            val classified = ApiErrorParser.classifyThrowable(err, "Unable to reach nhentai auth service")
            gateError = classified.userMessage
        }
    }

    LaunchedEffect(mode) {
        formError = null
        fieldErrors = emptyMap()
        turnstileToken = null
        turnstileResetNonce += 1
        loadAuthGates(mode)
    }

    fun validateLocally(): Boolean {
        val errors = LinkedHashMap<String, String>()
        val trimmedUser = username.trim()
        val trimmedEmail = email.trim()
        if (mode == AuthFormMode.SIGN_IN) {
            if (trimmedUser.isEmpty()) errors["username"] = "Enter your username or email"
            if (password.isEmpty()) errors["password"] = "Enter your password"
        } else {
            if (trimmedUser.length !in 3..30) {
                errors["username"] = "Username must be 3 to 30 characters"
            }
            if (!SIMPLE_EMAIL_REGEX.matches(trimmedEmail)) {
                errors["email"] = "Enter a valid email address"
            }
            if (password.length < 8) {
                errors["password"] = "Password must be at least 8 characters"
            }
        }
        fieldErrors = errors
        triggerFieldErrorShakes(errors)
        return errors.isEmpty()
    }

    fun submitForm() {
        if (submitting) return
        focusManager.clearFocus(force = true)
        formError = null
        if (!validateLocally()) return

        val token = turnstileToken?.trim().orEmpty()
        if (token.isEmpty()) {
            formError = "Complete the Cloudflare verification check before continuing."
            return
        }

        submitButtonState = LucianAuthSubmitState.BUSY
        scope.launch {
            try {
                val activePow = powChallenge ?: container.api.fetchPowChallenge(mode.powAction).also {
                    powChallenge = it
                }
                when (val solved = container.powSolver.solve(activePow.challenge, activePow.difficulty)) {
                    is PowSolveResult.RequiresImplementation -> {
                        formError = solved.reason
                        submitButtonState = LucianAuthSubmitState.IDLE
                        return@launch
                    }
                    is PowSolveResult.Solved -> {
                        val session = if (mode == AuthFormMode.SIGN_IN) {
                            container.api.login(
                                username = username.trim(),
                                password = password,
                                powChallenge = solved.challenge,
                                powNonce = solved.nonce,
                                captchaResponse = token
                            )
                        } else {
                            container.api.register(
                                username = username.trim(),
                                email = email.trim(),
                                password = password,
                                powChallenge = solved.challenge,
                                powNonce = solved.nonce,
                                captchaResponse = token
                            )
                        }
                        container.loginManager.onNativeSessionEstablished(session)
                        container.statusFeedback.show("Signed in as ${session.user.username}")
                        submitButtonState = LucianAuthSubmitState.SUCCESS
                        delay(if (reduceMotion) 250L else 700L)
                        onBack()
                    }
                }
            } catch (e: MetaApiException) {
                when (val err = e.apiError) {
                    is MetaApiError.ValidationError -> {
                        fieldErrors = err.fieldErrors
                        triggerFieldErrorShakes(err.fieldErrors)
                        formError = err.userMessage
                    }
                    is MetaApiError.Unauthorized -> {
                        if (mode == AuthFormMode.SIGN_IN) {
                            val authErrors = mapOf("password" to err.userMessage)
                            fieldErrors = authErrors
                            triggerFieldErrorShakes(authErrors)
                            formError = null
                        } else {
                            formError = err.userMessage
                        }
                    }
                    else -> {
                        formError = err.userMessage
                    }
                }
                turnstileToken = null
                turnstileResetNonce += 1
                runSuspendCatching { container.api.fetchPowChallenge(mode.powAction) }.onSuccess {
                    powChallenge = it
                }
                submitButtonState = LucianAuthSubmitState.IDLE
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                formError = ApiErrorParser.classifyThrowable(e, "Unable to complete authentication").userMessage
                turnstileToken = null
                turnstileResetNonce += 1
                submitButtonState = LucianAuthSubmitState.IDLE
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
            .navigationBarsPadding()
            .imePadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FluentIconButton(
                iconRes = R.drawable.ic_arrow_back,
                contentDescription = "Back",
                onClick = onBack
            )
            Spacer(Modifier.width(4.dp))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 4.dp)
            ) {
                DirectionalContentTransition(
                    targetState = mode,
                    orderSelector = { it.ordinal },
                    slideDistance = 20.dp,
                    label = "authHeaderTitle"
                ) { headerMode ->
                    Text(
                        text = if (headerMode == AuthFormMode.SIGN_IN) {
                            "Sign In to nhentai"
                        } else {
                            "Create nhentai Account"
                        },
                        style = MaterialTheme.typography.headlineSmall,
                        color = fluent.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = "Native API v2 authentication",
                    style = MaterialTheme.typography.labelMedium,
                    color = fluent.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        val authModeSegments = remember {
            AuthFormMode.entries.map { tab ->
                FluentTabSegment(key = tab.name, label = tab.label)
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            FluentSegmentedTabPill(
                segments = authModeSegments,
                selectedIndex = mode.ordinal,
                onSelectIndex = { idx ->
                    if (!submitting) {
                        AuthFormMode.entries.getOrNull(idx)?.let { mode = it }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                scrollable = false,
                compact = false
            )

            FluentCard {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        LucianAuthTextField(
                            value = username,
                            onValueChange = {
                                username = it
                                if (fieldErrors.containsKey("username")) {
                                    fieldErrors = fieldErrors - "username"
                                }
                            },
                            label = if (mode == AuthFormMode.SIGN_IN) "Username or Email" else "Username (3–30 chars)",
                            enabled = !submitting,
                            errorText = fieldErrors["username"],
                            errorShakeNonce = usernameShakeNonce,
                            keyboardOptions = KeyboardOptions(
                                imeAction = ImeAction.Next,
                                autoCorrectEnabled = false
                            ),
                            keyboardActions = KeyboardActions(
                                onNext = { focusManager.moveFocus(FocusDirection.Down) }
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )

                        AnimatedVisibility(
                            visible = mode == AuthFormMode.REGISTER,
                            enter = if (reduceMotion) {
                                fadeIn(tween(110, easing = LucianMotionTokens.Ease))
                            } else {
                                expandVertically(tween(240, easing = LucianMotionTokens.Ease)) +
                                    fadeIn(tween(200, easing = LucianMotionTokens.Ease))
                            },
                            exit = if (reduceMotion) {
                                fadeOut(tween(90, easing = LucianMotionTokens.Ease))
                            } else {
                                shrinkVertically(tween(200, easing = LucianMotionTokens.Ease)) +
                                    fadeOut(tween(150, easing = LucianMotionTokens.Ease))
                            }
                        ) {
                            LucianAuthTextField(
                                value = email,
                                onValueChange = {
                                    email = it
                                    if (fieldErrors.containsKey("email")) {
                                        fieldErrors = fieldErrors - "email"
                                    }
                                },
                                label = "Email Address",
                                enabled = !submitting,
                                errorText = fieldErrors["email"],
                                errorShakeNonce = emailShakeNonce,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Email,
                                    imeAction = ImeAction.Next,
                                    autoCorrectEnabled = false
                                ),
                                keyboardActions = KeyboardActions(
                                    onNext = { focusManager.moveFocus(FocusDirection.Down) }
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 12.dp)
                            )
                        }

                        Spacer(Modifier.height(12.dp))

                        LucianAuthTextField(
                            value = password,
                            onValueChange = {
                                password = it
                                if (fieldErrors.containsKey("password")) {
                                    fieldErrors = fieldErrors - "password"
                                }
                            },
                            label = if (mode == AuthFormMode.SIGN_IN) "Password" else "Password (min 8 chars)",
                            enabled = !submitting,
                            isPassword = true,
                            passwordVisible = !passwordMasked,
                            onTogglePasswordVisible = { passwordMasked = !passwordMasked },
                            errorText = fieldErrors["password"],
                            errorShakeNonce = passwordShakeNonce,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Password,
                                imeAction = ImeAction.Done,
                                autoCorrectEnabled = false
                            ),
                            keyboardActions = KeyboardActions(
                                onDone = { submitForm() }
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateContentSize(
                                animationSpec = LucianMotionTokens.tweenOrInstant(
                                    durationMillis = 240,
                                    easing = LucianMotionTokens.Ease,
                                    reduceMotion = reduceMotion
                                )
                            )
                    ) {
                        when {
                            loadingGates -> {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = fluent.surfaceElevated,
                                    border = BorderStroke(1.dp, fluent.border),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 76.dp)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 76.dp)
                                            .padding(horizontal = 12.dp, vertical = 14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp,
                                            color = fluent.accent
                                        )
                                        Text(
                                            text = "Loading verification widget...",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = fluent.textSecondary
                                        )
                                    }
                                }
                            }
                            gateError != null -> {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = fluent.surfaceElevated,
                                    border = BorderStroke(1.dp, fluent.danger.copy(alpha = 0.45f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Text(
                                            text = gateError!!,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = fluent.danger,
                                            modifier = Modifier.weight(1f)
                                        )
                                        TextButton(onClick = { scope.launch { loadAuthGates(mode) } }) {
                                            Text("Retry")
                                        }
                                    }
                                }
                            }
                            !captchaInfo?.siteKey.isNullOrBlank() -> {
                                TurnstileWidgetBox(
                                    siteKey = captchaInfo!!.siteKey,
                                    resetNonce = turnstileResetNonce,
                                    onTokenReceived = { tok ->
                                        turnstileToken = tok
                                        formError = null
                                        if (fieldErrors.containsKey("captcha_response")) {
                                            fieldErrors = fieldErrors - "captcha_response"
                                        }
                                    },
                                    onTokenExpired = {
                                        turnstileToken = null
                                    },
                                    onWidgetError = {
                                        turnstileToken = null
                                    },
                                    onRetryRequested = {
                                        turnstileToken = null
                                        formError = null
                                        turnstileResetNonce += 1
                                        scope.launch { loadAuthGates(mode) }
                                    }
                                )
                            }
                        }
                    }

                    var lastFormError by remember { mutableStateOf("") }
                    if (!formError.isNullOrBlank()) {
                        lastFormError = formError!!
                    }
                    FluentExpandableSection(visible = !formError.isNullOrBlank()) {
                        val shownError = formError?.takeIf { it.isNotBlank() } ?: lastFormError
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = fluent.danger.copy(alpha = 0.10f),
                            border = BorderStroke(1.dp, fluent.danger.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = shownError,
                                style = MaterialTheme.typography.bodySmall,
                                color = fluent.danger,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }

                    LucianAuthSubmitButton(
                        label = when {
                            turnstileToken.isNullOrBlank() -> "Complete verification above"
                            mode == AuthFormMode.SIGN_IN -> "Sign In"
                            else -> "Create Account"
                        },
                        state = submitButtonState,
                        enabled = !loadingGates && !turnstileToken.isNullOrBlank(),
                        onClick = { submitForm() },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
fun ApiKeyScreen(
    container: MetaContainer,
    onBack: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    var apiKey by remember { mutableStateOf(container.authStore.getApiKey().orEmpty()) }
    var masked by remember { mutableStateOf(true) }
    var submitButtonState by remember { mutableStateOf(LucianAuthSubmitState.IDLE) }
    val validating = submitButtonState != LucianAuthSubmitState.IDLE
    var apiKeyError by remember { mutableStateOf<String?>(null) }
    var apiKeyShakeNonce by remember { mutableIntStateOf(0) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var showClearConfirm by remember { mutableStateOf(false) }

    fun verifyAndSaveKey() {
        if (validating) return
        focusManager.clearFocus(force = true)
        val trimmed = apiKey.trim()
        if (trimmed.isEmpty()) {
            apiKeyError = "Enter your nhentai API key"
            apiKeyShakeNonce += 1
            return
        }
        apiKeyError = null
        submitButtonState = LucianAuthSubmitState.BUSY
        statusMessage = "Validating API key..."
        scope.launch {
            val res = try {
                Result.success(container.api.validateApiKey(trimmed))
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Result.failure(t)
            }
            res.onSuccess { ok ->
                if (ok) {
                    container.authStore.saveApiKey(trimmed, valid = true)
                    container.loginManager.refreshLocalFlags()
                    container.loginManager.ensureIdentityLoaded(force = true)
                    container.statusFeedback.show("API key verified and saved")
                    statusMessage = null
                    submitButtonState = LucianAuthSubmitState.SUCCESS
                    delay(if (reduceMotion) 250L else 700L)
                    onBack()
                } else {
                    submitButtonState = LucianAuthSubmitState.IDLE
                    statusMessage = null
                    apiKeyError = "API key was rejected by nhentai. Verify the key and try again."
                    apiKeyShakeNonce += 1
                }
            }.onFailure { err ->
                submitButtonState = LucianAuthSubmitState.IDLE
                statusMessage = NhentaiApi.friendlyErrorMessage(
                    err,
                    "Cannot reach nhentai to verify API key. Check your network or VPN."
                )
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
            .navigationBarsPadding()
    ) {
        FluentTopBar(
            title = "API Key Authentication",
            onBack = onBack
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            FluentCard {
                Text(
                    text = "Connect nhentai v2 API Key",
                    style = MaterialTheme.typography.titleMedium,
                    color = fluent.textPrimary
                )
                Text(
                    text = "Step 1: Generate a personal API key in your nhentai account settings.\nStep 2: Paste it below to validate and enable authenticated favorite and blacklist sync.",
                    style = MaterialTheme.typography.bodySmall,
                    color = fluent.textSecondary,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }

            LucianAuthTextField(
                value = apiKey,
                onValueChange = {
                    apiKey = it
                    if (apiKeyError != null) {
                        apiKeyError = null
                    }
                },
                label = "nhentai API Key",
                enabled = !validating,
                isPassword = true,
                passwordVisible = !masked,
                onTogglePasswordVisible = { masked = !masked },
                trailingContent = {
                    if (apiKey.isBlank()) {
                        TextButton(
                            enabled = !validating,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            onClick = {
                                val pasted = try {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.primaryClip
                                        ?.takeIf { it.itemCount > 0 }
                                        ?.getItemAt(0)
                                        ?.coerceToText(context)
                                        ?.toString()
                                        ?.trim()
                                } catch (_: Throwable) {
                                    null
                                }
                                if (!pasted.isNullOrBlank()) {
                                    apiKey = pasted
                                    apiKeyError = null
                                    statusMessage = "Pasted from clipboard."
                                } else {
                                    statusMessage = "Clipboard is empty."
                                }
                            }
                        ) {
                            Text("Paste")
                        }
                    }
                },
                errorText = apiKeyError,
                errorShakeNonce = apiKeyShakeNonce,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                    autoCorrectEnabled = false
                ),
                keyboardActions = KeyboardActions(
                    onDone = { verifyAndSaveKey() }
                ),
                modifier = Modifier.fillMaxWidth()
            )

            var lastStatusMessage by remember { mutableStateOf("") }
            if (!statusMessage.isNullOrBlank()) {
                lastStatusMessage = statusMessage!!
            }
            FluentExpandableSection(visible = !statusMessage.isNullOrBlank()) {
                val shownStatus = statusMessage?.takeIf { it.isNotBlank() } ?: lastStatusMessage
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = fluent.surfaceElevated,
                    border = BorderStroke(1.dp, fluent.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = shownStatus,
                        style = MaterialTheme.typography.bodySmall,
                        color = fluent.textPrimary,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                LucianAuthSubmitButton(
                    label = "Verify & Save API Key",
                    state = submitButtonState,
                    enabled = apiKey.isNotBlank(),
                    onClick = { verifyAndSaveKey() },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(
                    onClick = {
                        if (!container.authStore.getApiKey().isNullOrBlank() || apiKey.isNotBlank()) {
                            showClearConfirm = true
                        }
                    },
                    enabled = !validating && (!container.authStore.getApiKey().isNullOrBlank() || apiKey.isNotBlank()),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Clear Key")
                }
            }
        }
    }

    if (showClearConfirm) {
        ConfirmActionSheet(
            title = "Remove Saved API Key",
            message = "Clear your nhentai v2 API key from this device?",
            confirmLabel = "Clear Key",
            destructive = true,
            onDismiss = { showClearConfirm = false },
            onConfirm = {
                container.authStore.clearApiKey()
                container.loginManager.refreshLocalFlags()
                apiKey = ""
                apiKeyError = null
                statusMessage = "API key cleared."
                container.statusFeedback.show("API key cleared")
            }
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun CloudflareChallengeOverlay(
    container: MetaContainer
) {
    val isLocked by container.isSessionLocked.collectAsState()
    val challenge by container.cloudflareBridge.activeChallenge.collectAsState()
    if (isLocked || !container.cloudflareBridge.canPresentInteractiveChallenge()) return
    val active = challenge ?: return
    val fluent = LocalFluentColors.current
    var challengeWebView by remember(active.url) { mutableStateOf<WebView?>(null) }

    BackHandler {
        container.cloudflareBridge.complete(false)
    }

    DisposableEffect(active.url) {
        onDispose {
            challengeWebView?.let { wv ->
                wv.stopLoading()
                wv.loadUrl("about:blank")
                wv.destroy()
            }
            challengeWebView = null
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
            .navigationBarsPadding()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            FluentTopBar(
                title = "Security Check",
                subtitle = "Complete verification to continue",
                onBack = { container.cloudflareBridge.complete(false) },
                actions = {
                    FluentIconButton(
                        iconRes = R.drawable.ic_check,
                        contentDescription = "Done",
                        tint = fluent.accent,
                        onClick = {
                            runCatching { CookieManager.getInstance().flush() }
                            container.httpProvider.importWebViewCookies()
                            container.cloudflareBridge.complete(true)
                        }
                    )
                }
            )
            AndroidView(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        challengeWebView = this
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): Boolean {
                                val target = request?.url?.toString().orEmpty()
                                return !HostSecurityPolicy.isAllowedChallengeNavigationUrl(target)
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                val cookies = CookieManager.getInstance().getCookie(UrlUtils.baseUrl()).orEmpty()
                                if (cookies.contains("cf_clearance=")) {
                                    runCatching { CookieManager.getInstance().flush() }
                                    container.httpProvider.importWebViewCookies()
                                    container.cloudflareBridge.complete(true)
                                }
                            }
                        }
                        loadUrl(active.url)
                    }
                }
            )
        }
    }
}
