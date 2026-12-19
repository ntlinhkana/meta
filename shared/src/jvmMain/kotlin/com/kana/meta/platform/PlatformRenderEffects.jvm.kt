package com.kana.meta.platform

import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import org.jetbrains.skia.ColorFilter
import org.jetbrains.skia.ColorMatrix
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.ImageFilter

actual fun createLucianGooeyRenderEffect(blurRadiusPx: Float): RenderEffect? {
    val safeBlur = blurRadiusPx.coerceAtLeast(0.5f)
    return runCatching {
        val blur = ImageFilter.makeBlur(
            sigmaX = safeBlur,
            sigmaY = safeBlur,
            mode = FilterTileMode.DECAL
        )
        val matrix = ColorMatrix(
            1f, 0f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f, 0f,
            0f, 0f, 1f, 0f, 0f,
            0f, 0f, 0f, LUCIAN_GOOEY_SKIA_ALPHA_SCALE, LUCIAN_GOOEY_SKIA_ALPHA_OFFSET
        )
        val filter = ColorFilter.makeMatrix(matrix)
        ImageFilter.makeColorFilter(
            f = filter,
            input = blur,
            crop = null
        ).asComposeRenderEffect()
    }.getOrNull()
}
