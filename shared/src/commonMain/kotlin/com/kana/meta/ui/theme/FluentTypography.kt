package com.kana.meta.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

fun buildMetaTypography(fontFamily: FontFamily? = null): Typography {
    if (fontFamily == null || fontFamily == FontFamily.Default) {
        return MetaTypography
    }
    return Typography(
        displaySmall = MetaTypography.displaySmall.copy(fontFamily = fontFamily),
        headlineMedium = MetaTypography.headlineMedium.copy(fontFamily = fontFamily),
        headlineSmall = MetaTypography.headlineSmall.copy(fontFamily = fontFamily),
        titleLarge = MetaTypography.titleLarge.copy(fontFamily = fontFamily),
        titleMedium = MetaTypography.titleMedium.copy(fontFamily = fontFamily),
        titleSmall = MetaTypography.titleSmall.copy(fontFamily = fontFamily),
        bodyLarge = MetaTypography.bodyLarge.copy(fontFamily = fontFamily),
        bodyMedium = MetaTypography.bodyMedium.copy(fontFamily = fontFamily),
        bodySmall = MetaTypography.bodySmall.copy(fontFamily = fontFamily),
        labelLarge = MetaTypography.labelLarge.copy(fontFamily = fontFamily),
        labelMedium = MetaTypography.labelMedium.copy(fontFamily = fontFamily),
        labelSmall = MetaTypography.labelSmall.copy(fontFamily = fontFamily)
    )
}

val MetaTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.4).sp
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.25).sp
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.SemiBold,
        fontSize = 19.sp,
        lineHeight = 24.sp,
        letterSpacing = (-0.15).sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 23.sp,
        letterSpacing = (-0.1).sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Medium,
        fontSize = 13.5.sp,
        lineHeight = 18.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 21.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 19.sp
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 17.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Medium,
        fontSize = 11.5.sp,
        lineHeight = 15.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Medium,
        fontSize = 10.5.sp,
        lineHeight = 13.sp
    )
)
