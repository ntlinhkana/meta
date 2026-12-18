package com.kana.meta.ui.theme

import android.content.Context
import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import com.kana.meta.core.model.ThemeMode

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
    val onDanger: Color,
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
            onDanger = Color.White,
            success = Color(0xFF12805C),
            warning = Color(0xFFB56B00),
            navBarBg = Color(0xFFFFFFFF),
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
            onDanger = Color(0xFF1F0A0A),
            success = Color(0xFF34D399),
            warning = Color(0xFFFBBF24),
            navBarBg = Color(0xFF1A1E25),
            navBarStroke = Color(0x24FFFFFF),
            themeMode = ThemeMode.DARK
        )

        ThemeMode.AMOLED -> FluentColorTokens(
            canvas = Color(0xFF000000),
            surface = Color(0xFF0E1015),
            surfaceElevated = Color(0xFF171B22),
            sunken = Color(0xFF080A0E),
            border = Color(0x2BFFFFFF),
            borderStrong = Color(0x4DFFFFFF),
            textPrimary = Color(0xFFF5F7FA),
            textSecondary = Color(0xFFA5AEBC),
            textTertiary = Color(0xFF7D8696),
            accent = dynamicScheme?.primary ?: CobaltDarkAccent,
            accentSecondary = dynamicScheme?.tertiary ?: CobaltDarkSecondary,
            accentContainer = dynamicScheme?.primaryContainer ?: CobaltDarkContainer,
            onAccent = dynamicScheme?.onPrimary ?: Color(0xFF051326),
            danger = Color(0xFFFF6B6B),
            onDanger = Color(0xFF1F0A0A),
            success = Color(0xFF34D399),
            warning = Color(0xFFFBBF24),
            navBarBg = Color(0xFF0B0D12),
            navBarStroke = Color(0x33FFFFFF),
            themeMode = ThemeMode.AMOLED
        )
    }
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
            error = tokens.danger,
            onError = tokens.onDanger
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
            error = tokens.danger,
            onError = tokens.onDanger
        )
    }
}

val LocalFluentColors = compositionLocalOf {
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
        onDanger = Color(0xFF1F0A0A),
        success = Color(0xFF34D399),
        warning = Color(0xFFFBBF24),
        navBarBg = Color(0xFF1A1E25),
        navBarStroke = Color(0x24FFFFFF),
        themeMode = ThemeMode.DARK
    )
}

val LocalTabActive = compositionLocalOf { true }
