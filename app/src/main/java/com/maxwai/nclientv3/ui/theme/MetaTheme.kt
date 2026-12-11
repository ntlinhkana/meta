package com.maxwai.nclientv3.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.maxwai.nclientv3.core.model.ThemeMode

@Composable
fun MetaTheme(
    themeMode: ThemeMode,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val rawTokens = remember(context, themeMode) {
        resolveRawFluentTokens(context, themeMode)
    }
    val animatedTokens = animateFluentColors(rawTokens)
    val colorScheme = buildMaterialColorScheme(animatedTokens)

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val activity = context.findActivity()
            if (activity != null) {
                val window = activity.window
                window.decorView.setBackgroundColor(rawTokens.canvas.toArgb())
                val insetsController = WindowCompat.getInsetsController(window, view)
                val lightSystemBars = !themeMode.isDark
                insetsController.isAppearanceLightStatusBars = lightSystemBars
                insetsController.isAppearanceLightNavigationBars = lightSystemBars
            }
        }
    }

    CompositionLocalProvider(LocalFluentColors provides animatedTokens) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = MetaTypography,
            content = content
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
