package com.kana.meta.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.toArgb
import com.kana.meta.core.model.ThemeMode
import com.kana.meta.platform.PlatformSystemChrome
import kotlinx.coroutines.flow.StateFlow

val LocalReduceMotion = compositionLocalOf { false }

@Composable
fun MetaTheme(
    themeMode: ThemeMode,
    reduceMotion: Boolean = false,
    content: @Composable () -> Unit
) {
    val tokens = remember(themeMode) {
        resolveRawFluentTokens(themeMode)
    }
    val colorScheme = remember(tokens) {
        buildMaterialColorScheme(tokens)
    }

    LaunchedEffect(themeMode, tokens.canvas) {
        PlatformSystemChrome.syncAppearance(themeMode, tokens.canvas.toArgb())
    }

    CompositionLocalProvider(
        LocalFluentColors provides tokens,
        LocalReduceMotion provides reduceMotion
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = MetaTypography,
            content = content
        )
    }
}

@Composable
fun <T> StateFlow<T>.collectAsStateWhenActive(active: Boolean): T {
    return if (active) collectAsState().value else value
}
