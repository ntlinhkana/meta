package com.kana.meta.ui.screens.auth

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.kana.meta.core.model.CaptchaInfo
import com.kana.meta.core.model.MetaApiError
import com.kana.meta.core.model.MetaApiException
import com.kana.meta.core.model.PowChallenge
import com.kana.meta.core.policy.ApiErrorParser
import com.kana.meta.core.util.runSuspendCatching
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.auth.PowSolveResult
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.platform.PlatformBackHandler
import com.kana.meta.platform.PlatformCloudflareWebView
import com.kana.meta.platform.PlatformPhotosAndShare
import com.kana.meta.resources.Res
import com.kana.meta.resources.ic_check
import com.kana.meta.resources.ic_meta_eye
import com.kana.meta.resources.ic_meta_eye_off
import com.kana.meta.ui.components.ConfirmActionSheet
import com.kana.meta.ui.components.EditorialScreentoneSurface
import com.kana.meta.ui.components.FluentCard
import com.kana.meta.ui.components.FluentIconButton
import com.kana.meta.ui.components.FluentTopBar
import com.kana.meta.ui.components.TurnstileWidgetBox
import com.kana.meta.ui.components.registerFocusedTextFieldBounds
import com.kana.meta.ui.theme.LocalFluentColors
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private enum class AuthFormMode(val label: String, val powAction: String) {
    SIGN_IN("Sign In", "login"),
    REGISTER("Create Account", "register")
}

private val SIMPLE_EMAIL_REGEX = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")

@Composable
fun LoginScreen(
    container: MetaContainer,
    onBack: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current

    var modeName by rememberSaveable { mutableStateOf(AuthFormMode.SIGN_IN.name) }
    val mode = remember(modeName) {
        AuthFormMode.entries.firstOrNull { it.name == modeName } ?: AuthFormMode.SIGN_IN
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

    var submitting by remember { mutableStateOf(false) }
    var formError by remember { mutableStateOf<String?>(null) }
    var fieldErrors by remember { mutableStateOf<Map<String, String>>(emptyMap()) }

    suspend fun loadAuthGates(targetMode: AuthFormMode) {
        loadingGates = true
        gateError = null
        val loaded = runSuspendCatching {
            coroutineScope {
                val capDeferred = async { container.api.fetchCaptchaInfo() }
                val powDeferred = async { container.api.fetchPowChallenge(targetMode.powAction) }
                capDeferred.await() to powDeferred.await()
            }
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

        submitting = true
        scope.launch {
            try {
                val activePow = powChallenge ?: container.api.fetchPowChallenge(mode.powAction).also {
                    powChallenge = it
                }
                when (val solved = container.powSolver.solve(activePow.challenge, activePow.difficulty)) {
                    is PowSolveResult.RequiresImplementation -> {
                        formError = solved.reason
                        submitting = false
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
                        submitting = false
                        onBack()
                    }
                }
            } catch (e: MetaApiException) {
                when (val err = e.apiError) {
                    is MetaApiError.ValidationError -> {
                        fieldErrors = err.fieldErrors
                        formError = err.userMessage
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
                submitting = false
            } catch (e: Exception) {
                formError = ApiErrorParser.classifyThrowable(e, "Unable to complete authentication").userMessage
                turnstileToken = null
                turnstileResetNonce += 1
                submitting = false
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
        FluentTopBar(
            title = if (mode == AuthFormMode.SIGN_IN) "Sign In to nhentai" else "Create nhentai Account",
            subtitle = "Native API v2 authentication",
            onBack = onBack
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            AuthModeToggleRow(
                selected = mode,
                onSelect = { next ->
                    if (!submitting) modeName = next.name
                }
            )

            FluentCard {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = username,
                        onValueChange = {
                            username = it
                            if (fieldErrors.containsKey("username")) {
                                fieldErrors = fieldErrors - "username"
                            }
                        },
                        label = {
                            Text(if (mode == AuthFormMode.SIGN_IN) "Username or Email" else "Username (3–30 chars)")
                        },
                        singleLine = true,
                        isError = fieldErrors.containsKey("username"),
                        supportingText = fieldErrors["username"]?.let { msg ->
                            { Text(msg, color = fluent.danger) }
                        },
                        keyboardOptions = KeyboardOptions(
                            imeAction = ImeAction.Next,
                            autoCorrectEnabled = false
                        ),
                        keyboardActions = KeyboardActions(
                            onNext = { focusManager.moveFocus(FocusDirection.Down) }
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .registerFocusedTextFieldBounds()
                    )

                    AnimatedVisibility(
                        visible = mode == AuthFormMode.REGISTER,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        OutlinedTextField(
                            value = email,
                            onValueChange = {
                                email = it
                                if (fieldErrors.containsKey("email")) {
                                    fieldErrors = fieldErrors - "email"
                                }
                            },
                            label = { Text("Email Address") },
                            singleLine = true,
                            isError = fieldErrors.containsKey("email"),
                            supportingText = fieldErrors["email"]?.let { msg ->
                                { Text(msg, color = fluent.danger) }
                            },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Email,
                                imeAction = ImeAction.Next,
                                autoCorrectEnabled = false
                            ),
                            keyboardActions = KeyboardActions(
                                onNext = { focusManager.moveFocus(FocusDirection.Down) }
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .registerFocusedTextFieldBounds()
                        )
                    }

                    OutlinedTextField(
                        value = password,
                        onValueChange = {
                            password = it
                            if (fieldErrors.containsKey("password")) {
                                fieldErrors = fieldErrors - "password"
                            }
                        },
                        label = {
                            Text(if (mode == AuthFormMode.SIGN_IN) "Password" else "Password (min 8 chars)")
                        },
                        singleLine = true,
                        isError = fieldErrors.containsKey("password"),
                        supportingText = fieldErrors["password"]?.let { msg ->
                            { Text(msg, color = fluent.danger) }
                        },
                        visualTransformation = if (passwordMasked) {
                            PasswordVisualTransformation()
                        } else {
                            VisualTransformation.None
                        },
                        trailingIcon = {
                            FluentIconButton(
                                iconRes = if (passwordMasked) Res.drawable.ic_meta_eye else Res.drawable.ic_meta_eye_off,
                                contentDescription = "Toggle password visibility",
                                onClick = { passwordMasked = !passwordMasked },
                                size = 36.dp,
                                iconSize = 18.dp
                            )
                        },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done,
                            autoCorrectEnabled = false
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = { submitForm() }
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .registerFocusedTextFieldBounds()
                    )

                    when {
                        loadingGates -> {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = fluent.surfaceElevated,
                                border = BorderStroke(1.dp, fluent.border),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(74.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxSize(),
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

                    if (!formError.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = fluent.danger.copy(alpha = 0.10f),
                            border = BorderStroke(1.dp, fluent.danger.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = formError!!,
                                style = MaterialTheme.typography.bodySmall,
                                color = fluent.danger,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }

                    val canSubmit = !submitting && !loadingGates && !turnstileToken.isNullOrBlank()
                    EditorialScreentoneSurface(
                        shape = RoundedCornerShape(14.dp),
                        onClick = { if (canSubmit) submitForm() },
                        elevation = if (canSubmit) 4.dp else 0.dp,
                        containerColor = if (canSubmit) fluent.accent else fluent.accent.copy(alpha = 0.48f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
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
                                text = when {
                                    submitting -> if (mode == AuthFormMode.SIGN_IN) "Signing in..." else "Creating account..."
                                    turnstileToken.isNullOrBlank() -> "Complete verification above"
                                    mode == AuthFormMode.SIGN_IN -> "Sign In"
                                    else -> "Create Account"
                                },
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.onAccent
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun AuthModeToggleRow(
    selected: AuthFormMode,
    onSelect: (AuthFormMode) -> Unit
) {
    val fluent = LocalFluentColors.current
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = fluent.surface,
        border = BorderStroke(1.dp, fluent.border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            AuthFormMode.entries.forEach { tab ->
                val active = tab == selected
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (active) fluent.accentContainer else fluent.surface,
                    border = if (active) BorderStroke(1.dp, fluent.accent.copy(alpha = 0.45f)) else null,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onSelect(tab) }
                ) {
                    Box(
                        modifier = Modifier.padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = tab.label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            color = if (active) fluent.textPrimary else fluent.textSecondary
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ApiKeyScreen(
    container: MetaContainer,
    onBack: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val scope = rememberCoroutineScope()
    var apiKey by remember { mutableStateOf(container.authStore.getApiKey().orEmpty()) }
    var masked by remember { mutableStateOf(true) }
    var validating by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var showClearConfirm by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
            .navigationBarsPadding()
            .imePadding()
    ) {
        FluentTopBar(
            title = "API Key Authentication",
            onBack = onBack
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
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

            OutlinedTextField(
                value = apiKey,
                onValueChange = { apiKey = it },
                label = { Text("nhentai API Key") },
                singleLine = true,
                visualTransformation = if (masked) PasswordVisualTransformation() else VisualTransformation.None,
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (apiKey.isBlank()) {
                            TextButton(
                                onClick = {
                                    scope.launch {
                                        val clip = PlatformPhotosAndShare.readClipboardText()?.trim().orEmpty()
                                        if (clip.isNotEmpty()) {
                                            apiKey = clip
                                        } else {
                                            container.statusFeedback.show("Clipboard is empty")
                                        }
                                    }
                                }
                            ) {
                                Text("Paste")
                            }
                        }
                        FluentIconButton(
                            iconRes = if (masked) Res.drawable.ic_meta_eye else Res.drawable.ic_meta_eye_off,
                            contentDescription = "Toggle visibility",
                            onClick = { masked = !masked },
                            size = 36.dp,
                            iconSize = 18.dp
                        )
                    }
                },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .registerFocusedTextFieldBounds()
            )

            if (!statusMessage.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = fluent.surfaceElevated,
                    border = BorderStroke(1.dp, fluent.border)
                ) {
                    Text(
                        text = statusMessage!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = fluent.textPrimary,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        if (!container.authStore.getApiKey().isNullOrBlank() || apiKey.isNotBlank()) {
                            showClearConfirm = true
                        }
                    },
                    enabled = !validating,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Clear Key")
                }
                Button(
                    onClick = {
                        val trimmed = apiKey.trim()
                        if (trimmed.isEmpty()) return@Button
                        validating = true
                        statusMessage = "Validating API key..."
                        scope.launch {
                            val result = runSuspendCatching { container.api.validateApiKey(trimmed) }
                            validating = false
                            result.onSuccess { ok ->
                                if (ok) {
                                    container.authStore.saveApiKey(trimmed, valid = true)
                                    container.loginManager.refreshLocalFlags()
                                    container.loginManager.ensureIdentityLoaded(force = true)
                                    container.statusFeedback.show("API key verified and saved")
                                    onBack()
                                } else {
                                    statusMessage = "API key was rejected by nhentai (401/403). Verify the key and try again."
                                }
                            }.onFailure { err ->
                                statusMessage = NhentaiApi.friendlyErrorMessage(
                                    err,
                                    "Cannot reach nhentai to verify API key. Check your network or VPN."
                                )
                            }
                        }
                    },
                    enabled = !validating && apiKey.isNotBlank(),
                    modifier = Modifier.weight(1.3f),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = fluent.accent,
                        contentColor = fluent.onAccent
                    )
                ) {
                    Text(if (validating) "Validating..." else "Verify & Save")
                }
            }
        }
    }

    if (showClearConfirm) {
        ConfirmActionSheet(
            title = "Clear Saved API Key?",
            message = "This removes your stored nhentai v2 API key from this device.",
            confirmLabel = "Clear Key",
            destructive = true,
            onDismiss = { showClearConfirm = false },
            onConfirm = {
                showClearConfirm = false
                container.authStore.clearApiKey()
                container.loginManager.refreshLocalFlags()
                apiKey = ""
                statusMessage = "API key cleared."
            }
        )
    }
}

@Composable
fun CloudflareChallengeOverlay(
    container: MetaContainer
) {
    val isLocked by container.isSessionLocked.collectAsState()
    if (isLocked || !container.cloudflareBridge.canPresentInteractiveChallenge()) return
    val challenge by container.cloudflareBridge.activeChallenge.collectAsState()
    val active = challenge ?: return
    val fluent = LocalFluentColors.current

    PlatformBackHandler(enabled = true) {
        container.cloudflareBridge.complete(false)
    }

    fun completeWithCookieSync() {
        container.httpProvider.importWebViewCookies {
            container.cloudflareBridge.complete(true)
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
                        iconRes = Res.drawable.ic_check,
                        contentDescription = "Done",
                        tint = fluent.accent,
                        onClick = { completeWithCookieSync() }
                    )
                }
            )
            PlatformCloudflareWebView(
                targetUrl = active.url,
                userAgent = container.httpProvider.userAgent(),
                onClearanceReady = { completeWithCookieSync() },
                onUrlChanged = {},
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            )
        }
    }
}
