package com.kana.meta.ui.screens.pin

import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.kana.meta.R
import com.kana.meta.ui.components.FluentCard
import com.kana.meta.ui.components.LucianSlideToUnlock
import com.kana.meta.ui.components.MonetLottieAnimation
import com.kana.meta.ui.theme.LocalFluentColors
import kotlinx.coroutines.CancellationException

@Composable
fun PinLockScreen(
    onUnlocked: () -> Unit,
    disguiseActive: Boolean = false,
    slideToUnlockEnabled: Boolean = true
) {
    val fluent = LocalFluentColors.current
    val context = LocalContext.current
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var slideResetNonce by remember { mutableIntStateOf(0) }

    BackHandler {
        context.findFragmentActivity()?.moveTaskToBack(true)
    }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        slideResetNonce += 1
    }

    fun launchBiometricPrompt() {
        val activity = context.findFragmentActivity()
        if (activity == null) {
            onUnlocked()
            return
        }
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_WEAK or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL
        val canAuth = BiometricManager.from(context).canAuthenticate(authenticators)
        if (canAuth != BiometricManager.BIOMETRIC_SUCCESS) {
            onUnlocked()
            return
        }
        val executor = ContextCompat.getMainExecutor(context)
        val prompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    errorMessage = null
                    onUnlocked()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    val userDismissed = errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                        errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                        errorCode == BiometricPrompt.ERROR_CANCELED
                    errorMessage = if (userDismissed) null else errString.toString()
                    slideResetNonce += 1
                }

                override fun onAuthenticationFailed() {
                    errorMessage = "Authentication failed. Try again."
                    slideResetNonce += 1
                }
            }
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(if (disguiseActive) "Unlock" else "Unlock Meta")
            .setSubtitle(
                if (disguiseActive) "Verify your identity to continue" else "Verify your identity to access your library"
            )
            .setAllowedAuthenticators(authenticators)
            .build()
        try {
            prompt.authenticate(info)
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            errorMessage = t.message ?: "Biometric authentication unavailable on this device."
            slideResetNonce += 1
        }
    }

    LaunchedEffect(slideToUnlockEnabled) {
        if (!slideToUnlockEnabled) {
            launchBiometricPrompt()
        }
    }

    val windowHeightDp = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    val isCompactHeight = windowHeightDp > 0.dp && windowHeightDp < 460.dp

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
            .semantics { isTraversalGroup = true }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            event.changes.forEach { it.consume() }
                        }
                    }
                }
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(
                    horizontal = 24.dp,
                    vertical = if (isCompactHeight) 12.dp else 24.dp
                ),
            contentAlignment = Alignment.Center
        ) {
            FluentCard(
                modifier = Modifier
                    .widthIn(max = 420.dp)
                    .fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = if (isCompactHeight) 4.dp else 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(if (isCompactHeight) 8.dp else 12.dp)
                ) {
                    MonetLottieAnimation(
                        rawRes = R.raw.lottie_biometric_pulse,
                        modifier = Modifier.size(if (isCompactHeight) 72.dp else 136.dp)
                    )
                    Text(
                        text = if (disguiseActive) "Locked" else "Meta is Locked",
                        style = MaterialTheme.typography.headlineSmall,
                        color = fluent.textPrimary
                    )
                    Text(
                        text = errorMessage ?: "Use your fingerprint, face, or device PIN to continue.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (errorMessage != null) fluent.danger else fluent.textSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                    )
                    Spacer(Modifier.height(if (isCompactHeight) 2.dp else 6.dp))
                    if (slideToUnlockEnabled) {
                        LucianSlideToUnlock(
                            label = "Slide to unlock",
                            confirmedLabel = "Verify",
                            resetNonce = slideResetNonce,
                            onSlideConfirmed = { launchBiometricPrompt() },
                            onConfirmedClick = { launchBiometricPrompt() },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = if (isCompactHeight) 2.dp else 6.dp)
                        )
                    } else {
                        Button(
                            onClick = { launchBiometricPrompt() },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = fluent.accent,
                                contentColor = fluent.onAccent
                            )
                        ) {
                            Text("Unlock Now")
                        }
                    }
                }
            }
        }
    }
}

private tailrec fun Context.findFragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.findFragmentActivity()
    else -> null
}
