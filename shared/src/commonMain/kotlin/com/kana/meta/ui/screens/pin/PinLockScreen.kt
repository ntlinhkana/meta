package com.kana.meta.ui.screens.pin

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.kana.meta.core.policy.DisguisePrivacyPolicy
import com.kana.meta.platform.PlatformBackHandler
import com.kana.meta.platform.PlatformBiometricAuthenticator
import com.kana.meta.ui.components.FluentCard
import com.kana.meta.ui.components.LucianSlideToUnlock
import com.kana.meta.ui.components.MetaLottieFiles
import com.kana.meta.ui.components.MonetLottieAnimation
import com.kana.meta.ui.theme.LocalFluentColors

@Composable
fun PinLockScreen(
    disguiseActive: Boolean = false,
    slideToUnlockEnabled: Boolean = true,
    onUnlocked: () -> Unit
) {
    val fluent = LocalFluentColors.current
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var authenticating by remember { mutableStateOf(false) }
    var slideResetNonce by remember { mutableIntStateOf(0) }
    val appDisplayName = DisguisePrivacyPolicy.maskAppName(disguiseActive)

    PlatformBackHandler(enabled = true) {}

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        slideResetNonce += 1
    }

    fun launchBiometricPrompt() {
        if (authenticating) return
        if (!PlatformBiometricAuthenticator.isAvailable()) {
            onUnlocked()
            return
        }
        authenticating = true
        PlatformBiometricAuthenticator.authenticate(
            title = "Unlock $appDisplayName",
            subtitle = "Verify with Face ID, Touch ID, or device passcode to continue"
        ) { success, err ->
            authenticating = false
            if (success) {
                errorMessage = null
                onUnlocked()
            } else {
                errorMessage = err?.takeIf { it.isNotBlank() }
                slideResetNonce += 1
            }
        }
    }

    LaunchedEffect(slideToUnlockEnabled) {
        if (!slideToUnlockEnabled) {
            launchBiometricPrompt()
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
            .semantics { isTraversalGroup = true }
    ) {
        val isCompactHeight = maxHeight < 520.dp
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
                        assetPath = MetaLottieFiles.BIOMETRIC_PULSE,
                        modifier = Modifier.size(if (isCompactHeight) 72.dp else 136.dp)
                    )
                    Text(
                        text = "$appDisplayName is Locked",
                        style = MaterialTheme.typography.headlineSmall,
                        color = fluent.textPrimary
                    )
                    Text(
                        text = errorMessage ?: "Use Face ID, Touch ID, or your device passcode to continue.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (errorMessage != null) fluent.danger else fluent.textSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                    )
                    Spacer(Modifier.height(if (isCompactHeight) 2.dp else 6.dp))
                    if (slideToUnlockEnabled) {
                        LucianSlideToUnlock(
                            label = if (disguiseActive) "Slide to unlock" else "Slide to unlock Meta",
                            confirmedLabel = if (authenticating) "Verifying..." else "Tap to verify",
                            resetNonce = slideResetNonce,
                            onSlideConfirmed = { launchBiometricPrompt() },
                            onConfirmedClick = { launchBiometricPrompt() },
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        Button(
                            onClick = { launchBiometricPrompt() },
                            enabled = !authenticating,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = fluent.accent,
                                contentColor = fluent.onAccent
                            )
                        ) {
                            Text(
                                when {
                                    authenticating -> "Verifying..."
                                    disguiseActive -> "Unlock"
                                    else -> "Unlock Now"
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
