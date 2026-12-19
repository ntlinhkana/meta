package com.kana.meta.platform

import androidx.compose.ui.graphics.RenderEffect

internal const val LUCIAN_GOOEY_SKIA_ALPHA_SCALE: Float = 24f
internal const val LUCIAN_GOOEY_SKIA_ALPHA_OFFSET: Float = -11f

expect fun createLucianGooeyRenderEffect(blurRadiusPx: Float): RenderEffect?
