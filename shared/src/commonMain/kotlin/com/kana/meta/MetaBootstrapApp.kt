package com.kana.meta

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kana.meta.data.MetaContainer
import com.kana.meta.resources.Res
import com.kana.meta.resources.app_name
import com.kana.meta.resources.meta_ios_boot_subtitle
import org.jetbrains.compose.resources.stringResource

object MetaIosRuntimeBridge {
    fun onMemoryWarning() {
        MetaContainer.getOrNull()?.onMemoryWarning()
    }

    fun onEnterBackground() {
        MetaContainer.getOrNull()?.onEnterBackground()
    }

    fun onDeepLink(url: String) {
        if (url.isBlank()) return
        MetaContainer.getOrNull()?.submitDeepLink(url)
    }

    fun shouldHideInMultitasking(): Boolean {
        return MetaContainer.getOrNull()?.settingsStore?.current?.hideMultitasking ?: false
    }

    fun currentThemeBackgroundHex(): Long {
        return MetaContainer.getOrNull()?.currentThemeBackgroundHex() ?: 0xFF000000L
    }
}

@Composable
fun MetaBootstrapApp() {
    val canvas = Color(0xFF141418)
    val surface = Color(0xFF1E1E24)
    val border = Color(0xFF32323D)
    val accent = Color(0xFFEC2854)

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = accent,
            background = canvas,
            surface = surface
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(canvas)
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = surface,
                modifier = Modifier.border(1.dp, border, RoundedCornerShape(16.dp))
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = stringResource(Res.string.app_name),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Text(
                        text = stringResource(Res.string.meta_ios_boot_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFFB8B8C6)
                    )
                }
            }
        }
    }
}
