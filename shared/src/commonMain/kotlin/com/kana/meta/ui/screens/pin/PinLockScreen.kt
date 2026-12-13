package com.kana.meta.ui.screens.pin

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.kana.meta.platform.PlatformBackHandler
import com.kana.meta.platform.PlatformBiometricAuthenticator
import com.kana.meta.ui.components.FluentCard
import com.kana.meta.ui.components.MetaLottieFiles
import com.kana.meta.ui.components.MonetLottieAnimation
import com.kana.meta.ui.theme.LocalFluentColors

@Composable
fun PinLockScreen(
    onUnlocked: () -> Unit
) {
    val fluent = LocalFluentColors.current
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var authenticating by remember { mutableStateOf(false) }

    PlatformBackHandler(enabled = true) {}

    fun launchBiometricPrompt() {
        if (authenticating) return
        if (!PlatformBiometricAuthenticator.isAvailable()) {
            onUnlocked()
            return
        }
        authenticating = true
        PlatformBiometricAuthenticator.authenticate(
            title = "Unlock Meta",
            subtitle = "Verify with Face ID, Touch ID, or device passcode to access your library"
        ) { success, err ->
            authenticating = false
            if (success) {
                errorMessage = null
                onUnlocked()
            } else {
                errorMessage = err?.takeIf { it.isNotBlank() } ?: "Authentication failed. Try again."
            }
        }
    }

    LaunchedEffect(Unit) {
        launchBiometricPrompt()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        FluentCard(
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                MonetLottieAnimation(
                    assetPath = MetaLottieFiles.BIOMETRIC_PULSE,
                    modifier = Modifier.size(136.dp)
                )
                Text(
                    text = "Meta is Locked",
                    style = MaterialTheme.typography.headlineSmall,
                    color = fluent.textPrimary
                )
                Text(
                    text = errorMessage ?: "Use Face ID, Touch ID, or your device passcode to continue.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (errorMessage != null) fluent.danger else fluent.textSecondary,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(6.dp))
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
                    Text(if (authenticating) "Verifying..." else "Unlock Now")
                }
            }
        }
    }
}
