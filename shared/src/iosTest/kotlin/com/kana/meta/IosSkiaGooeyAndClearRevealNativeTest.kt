package com.kana.meta

import com.kana.meta.platform.LUCIAN_GOOEY_SKIA_ALPHA_OFFSET
import com.kana.meta.platform.LUCIAN_GOOEY_SKIA_ALPHA_SCALE
import com.kana.meta.platform.createLucianGooeyRenderEffect
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.BlendMode
import org.jetbrains.skia.Color
import org.jetbrains.skia.ColorFilter
import org.jetbrains.skia.ColorMatrix
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class IosSkiaGooeyAndClearRevealNativeTest {

    @Test
    fun skiaGooeyRenderEffectMergesNearbyCirclesAndClipsOuterHalo() {
        assertNotNull(createLucianGooeyRenderEffect(12f))

        val width = 200
        val height = 120
        val surface = Surface.makeRasterN32Premul(width, height)
        val canvas = surface.canvas
        canvas.clear(Color.TRANSPARENT)

        val blur = ImageFilter.makeBlur(
            sigmaX = 10f,
            sigmaY = 10f,
            mode = FilterTileMode.DECAL
        )
        val matrix = ColorMatrix(
            1f, 0f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f, 0f,
            0f, 0f, 1f, 0f, 0f,
            0f, 0f, 0f, LUCIAN_GOOEY_SKIA_ALPHA_SCALE, LUCIAN_GOOEY_SKIA_ALPHA_OFFSET
        )
        val filter = ColorFilter.makeMatrix(matrix)
        val layerPaint = Paint().apply {
            imageFilter = ImageFilter.makeColorFilter(
                f = filter,
                input = blur,
                crop = null
            )
        }
        val circlePaint = Paint().apply {
            color = Color.makeARGB(255, 255, 255, 255)
            isAntiAlias = true
        }

        canvas.saveLayer(Rect.makeWH(width.toFloat(), height.toFloat()), layerPaint)
        canvas.drawCircle(80f, 60f, 22f, circlePaint)
        canvas.drawCircle(120f, 60f, 22f, circlePaint)
        canvas.restore()

        val bitmap = Bitmap().apply { allocPixels(ImageInfo.makeN32Premul(width, height)) }
        assertTrue(surface.readPixels(bitmap, 0, 0), "Failed to read Skia raster surface")

        val bridgeAlpha = Color.getA(bitmap.getColor(100, 60))
        val haloAlpha = Color.getA(bitmap.getColor(5, 5))
        assertTrue(bridgeAlpha >= 250, "Expected gooey bridge alpha >= 250, got $bridgeAlpha")
        assertEquals(0, haloAlpha, "Expected outer halo alpha == 0, got $haloAlpha")
    }

    @Test
    fun skiaOffscreenBlendModeClearCutsTransparentCircularHole() {
        val width = 128
        val height = 128
        val surface = Surface.makeRasterN32Premul(width, height)
        val canvas = surface.canvas
        canvas.clear(Color.TRANSPARENT)

        val solidPaint = Paint().apply {
            color = Color.makeARGB(255, 32, 36, 48)
        }
        val clearPaint = Paint().apply {
            blendMode = BlendMode.CLEAR
            isAntiAlias = true
        }

        canvas.saveLayer(Rect.makeWH(width.toFloat(), height.toFloat()), null)
        canvas.drawRect(Rect.makeWH(width.toFloat(), height.toFloat()), solidPaint)
        canvas.drawCircle(64f, 64f, 28f, clearPaint)
        canvas.restore()

        val bitmap = Bitmap().apply { allocPixels(ImageInfo.makeN32Premul(width, height)) }
        assertTrue(surface.readPixels(bitmap, 0, 0), "Failed to read Skia clear-reveal surface")

        val centerAlpha = Color.getA(bitmap.getColor(64, 64))
        val cornerAlpha = Color.getA(bitmap.getColor(4, 4))
        assertEquals(0, centerAlpha, "Expected cleared center alpha == 0, got $centerAlpha")
        assertEquals(255, cornerAlpha, "Expected outer pixel alpha == 255, got $cornerAlpha")
    }
}
