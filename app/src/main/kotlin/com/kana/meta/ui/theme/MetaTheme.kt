package com.kana.meta.ui.theme

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.core.view.WindowCompat
import com.kana.meta.core.model.ThemeMode
import kotlinx.coroutines.flow.StateFlow

val LocalReduceMotion = compositionLocalOf { false }
val LocalSessionLocked = compositionLocalOf { false }

@Composable
fun MetaTheme(
    themeMode: ThemeMode,
    fontFamily: FontFamily = FontFamily.SansSerif,
    reduceMotion: Boolean = false,
    isSessionLocked: Boolean = false,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val tokens = remember(context, themeMode) {
        resolveRawFluentTokens(context, themeMode)
    }
    val colorScheme = remember(tokens) {
        buildMaterialColorScheme(tokens)
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        LaunchedEffect(themeMode, tokens.canvas) {
            val activity = context.findActivity() ?: return@LaunchedEffect
            val window = activity.window
            window.decorView.setBackgroundColor(tokens.canvas.toArgb())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.isNavigationBarContrastEnforced = false
            }
            val insetsController = WindowCompat.getInsetsController(window, view)
            val lightSystemBars = !themeMode.isDark
            insetsController.isAppearanceLightStatusBars = lightSystemBars
            insetsController.isAppearanceLightNavigationBars = lightSystemBars
        }
    }

    val typography = remember(fontFamily) {
        if (fontFamily == FontFamily.SansSerif) MetaTypography else buildMetaTypography(fontFamily)
    }

    CompositionLocalProvider(
        LocalFluentColors provides tokens,
        LocalReduceMotion provides reduceMotion,
        LocalSessionLocked provides isSessionLocked
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = typography,
            content = content
        )
    }
}

@SuppressLint("StateFlowValueCalledInComposition")
@Composable
fun <T> StateFlow<T>.collectAsStateWhenActive(active: Boolean): T {
    return if (active) collectAsState().value else value
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
