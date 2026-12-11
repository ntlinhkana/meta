package com.maxwai.nclientv3.ui.theme

import android.content.Context
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.maxwai.nclientv3.core.model.ThemeMode

@Immutable
data class FluentColorTokens(
    val canvas: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val sunken: Color,
    val border: Color,
    val borderStrong: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val accent: Color,
    val accentSecondary: Color,
    val accentContainer: Color,
    val onAccent: Color,
    val danger: Color,
    val success: Color,
    val warning: Color,
    val navBarBg: Color,
    val navBarStroke: Color,
    val themeMode: ThemeMode
) {
    val isDark: Boolean
        get() = themeMode.isDark

    val isAmoled: Boolean
        get() = themeMode.isAmoled
}

private val CobaltLightAccent = Color(0xFF1D62D6)
private val CobaltLightSecondary = Color(0xFF4F5FD8)
private val CobaltLightContainer = Color(0xFFDCE8FF)

private val CobaltDarkAccent = Color(0xFF7CB2FF)
private val CobaltDarkSecondary = Color(0xFFA29BFF)
private val CobaltDarkContainer = Color(0xFF1A3154)

fun resolveRawFluentTokens(context: Context, mode: ThemeMode): FluentColorTokens {
    val dynamicScheme: ColorScheme? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (mode.isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        null
    }
    return when (mode) {
        ThemeMode.LIGHT -> FluentColorTokens(
            canvas = Color(0xFFF3F5F8),
            surface = Color(0xFFFFFFFF),
            surfaceElevated = Color(0xFFFAFBFD),
            sunken = Color(0xFFE9EEF4),
            border = Color(0x1C0F172A),
            borderStrong = Color(0x3D0F172A),
            textPrimary = Color(0xFF101828),
            textSecondary = Color(0xFF475467),
            textTertiary = Color(0xFF667085),
            accent = dynamicScheme?.primary ?: CobaltLightAccent,
            accentSecondary = dynamicScheme?.tertiary ?: CobaltLightSecondary,
            accentContainer = dynamicScheme?.primaryContainer ?: CobaltLightContainer,
            onAccent = dynamicScheme?.onPrimary ?: Color.White,
            danger = Color(0xFFD92D20),
            success = Color(0xFF12805C),
            warning = Color(0xFFB56B00),
            navBarBg = Color(0xF7FFFFFF),
            navBarStroke = Color(0x220F172A),
            themeMode = ThemeMode.LIGHT
        )

        ThemeMode.DARK -> FluentColorTokens(
            canvas = Color(0xFF121418),
            surface = Color(0xFF1B1F26),
            surfaceElevated = Color(0xFF232933),
            sunken = Color(0xFF0C0E12),
            border = Color(0x1EFFFFFF),
            borderStrong = Color(0x3DFFFFFF),
            textPrimary = Color(0xFFF2F4F7),
            textSecondary = Color(0xFFA7B0BE),
            textTertiary = Color(0xFF7C8696),
            accent = dynamicScheme?.primary ?: CobaltDarkAccent,
            accentSecondary = dynamicScheme?.tertiary ?: CobaltDarkSecondary,
            accentContainer = dynamicScheme?.primaryContainer ?: CobaltDarkContainer,
            onAccent = dynamicScheme?.onPrimary ?: Color(0xFF0A192F),
            danger = Color(0xFFFF6B6B),
            success = Color(0xFF34D399),
            warning = Color(0xFFFBBF24),
            navBarBg = Color(0xF71A1E25),
            navBarStroke = Color(0x24FFFFFF),
            themeMode = ThemeMode.DARK
        )

        ThemeMode.AMOLED -> FluentColorTokens(
            canvas = Color(0xFF000000),
            surface = Color(0xFF0B0C0F),
            surfaceElevated = Color(0xFF14171D),
            sunken = Color(0xFF050507),
            border = Color(0x22FFFFFF),
            borderStrong = Color(0x42FFFFFF),
            textPrimary = Color(0xFFF5F7FA),
            textSecondary = Color(0xFFA5AEBC),
            textTertiary = Color(0xFF77808F),
            accent = dynamicScheme?.primary ?: CobaltDarkAccent,
            accentSecondary = dynamicScheme?.tertiary ?: CobaltDarkSecondary,
            accentContainer = dynamicScheme?.primaryContainer ?: CobaltDarkContainer,
            onAccent = dynamicScheme?.onPrimary ?: Color(0xFF051326),
            danger = Color(0xFFFF6B6B),
            success = Color(0xFF34D399),
            warning = Color(0xFFFBBF24),
            navBarBg = Color(0xF708090C),
            navBarStroke = Color(0x28FFFFFF),
            themeMode = ThemeMode.AMOLED
        )
    }
}

@Composable
fun animateFluentColors(target: FluentColorTokens): FluentColorTokens {
    val spec = tween<Color>(durationMillis = 200)
    return FluentColorTokens(
        canvas = animateColorAsState(target.canvas, spec, label = "canvas").value,
        surface = animateColorAsState(target.surface, spec, label = "surface").value,
        surfaceElevated = animateColorAsState(target.surfaceElevated, spec, label = "surfaceElevated").value,
        sunken = animateColorAsState(target.sunken, spec, label = "sunken").value,
        border = animateColorAsState(target.border, spec, label = "border").value,
        borderStrong = animateColorAsState(target.borderStrong, spec, label = "borderStrong").value,
        textPrimary = animateColorAsState(target.textPrimary, spec, label = "textPrimary").value,
        textSecondary = animateColorAsState(target.textSecondary, spec, label = "textSecondary").value,
        textTertiary = animateColorAsState(target.textTertiary, spec, label = "textTertiary").value,
        accent = animateColorAsState(target.accent, spec, label = "accent").value,
        accentSecondary = animateColorAsState(target.accentSecondary, spec, label = "accentSecondary").value,
        accentContainer = animateColorAsState(target.accentContainer, spec, label = "accentContainer").value,
        onAccent = animateColorAsState(target.onAccent, spec, label = "onAccent").value,
        danger = animateColorAsState(target.danger, spec, label = "danger").value,
        success = animateColorAsState(target.success, spec, label = "success").value,
        warning = animateColorAsState(target.warning, spec, label = "warning").value,
        navBarBg = animateColorAsState(target.navBarBg, spec, label = "navBarBg").value,
        navBarStroke = animateColorAsState(target.navBarStroke, spec, label = "navBarStroke").value,
        themeMode = target.themeMode
    )
}

fun buildMaterialColorScheme(tokens: FluentColorTokens): ColorScheme {
    return if (tokens.isDark) {
        darkColorScheme(
            primary = tokens.accent,
            onPrimary = tokens.onAccent,
            primaryContainer = tokens.accentContainer,
            onPrimaryContainer = tokens.textPrimary,
            secondary = tokens.accentSecondary,
            onSecondary = tokens.onAccent,
            tertiary = tokens.accentSecondary,
            background = tokens.canvas,
            onBackground = tokens.textPrimary,
            surface = tokens.surface,
            onSurface = tokens.textPrimary,
            surfaceVariant = tokens.surfaceElevated,
            onSurfaceVariant = tokens.textSecondary,
            surfaceContainerLowest = tokens.sunken,
            surfaceContainerLow = tokens.surface,
            surfaceContainer = tokens.surface,
            surfaceContainerHigh = tokens.surfaceElevated,
            surfaceContainerHighest = tokens.surfaceElevated,
            outline = tokens.borderStrong,
            outlineVariant = tokens.border,
            error = tokens.danger
        )
    } else {
        lightColorScheme(
            primary = tokens.accent,
            onPrimary = tokens.onAccent,
            primaryContainer = tokens.accentContainer,
            onPrimaryContainer = tokens.textPrimary,
            secondary = tokens.accentSecondary,
            onSecondary = tokens.onAccent,
            tertiary = tokens.accentSecondary,
            background = tokens.canvas,
            onBackground = tokens.textPrimary,
            surface = tokens.surface,
            onSurface = tokens.textPrimary,
            surfaceVariant = tokens.sunken,
            onSurfaceVariant = tokens.textSecondary,
            surfaceContainerLowest = tokens.surface,
            surfaceContainerLow = tokens.surfaceElevated,
            surfaceContainer = tokens.surface,
            surfaceContainerHigh = tokens.sunken,
            surfaceContainerHighest = tokens.sunken,
            outline = tokens.borderStrong,
            outlineVariant = tokens.border,
            error = tokens.danger
        )
    }
}

val LocalFluentColors = staticCompositionLocalOf {
    FluentColorTokens(
        canvas = Color(0xFF121418),
        surface = Color(0xFF1B1F26),
        surfaceElevated = Color(0xFF232933),
        sunken = Color(0xFF0C0E12),
        border = Color(0x1EFFFFFF),
        borderStrong = Color(0x3DFFFFFF),
        textPrimary = Color(0xFFF2F4F7),
        textSecondary = Color(0xFFA7B0BE),
        textTertiary = Color(0xFF7C8696),
        accent = CobaltDarkAccent,
        accentSecondary = CobaltDarkSecondary,
        accentContainer = CobaltDarkContainer,
        onAccent = Color(0xFF0A192F),
        danger = Color(0xFFFF6B6B),
        success = Color(0xFF34D399),
        warning = Color(0xFFFBBF24),
        navBarBg = Color(0xF71A1E25),
        navBarStroke = Color(0x24FFFFFF),
        themeMode = ThemeMode.DARK
    )
}
