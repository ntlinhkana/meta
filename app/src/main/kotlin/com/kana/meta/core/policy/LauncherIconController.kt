package com.kana.meta.core.policy

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.IconCompat
import androidx.core.graphics.scale
import com.kana.meta.MainActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Locale

enum class LauncherIconPreset(
    val storageKey: String,
    val displayLabel: String,
    val aliasClassName: String,
    val manifestDefaultEnabled: Boolean,
    val bgColorArgb: Long,
    val fgColorArgb: Long
) {
    DEFAULT(
        storageKey = "default",
        displayLabel = "Classic Violet",
        aliasClassName = "com.kana.meta.components.launcher.LauncherReal",
        manifestDefaultEnabled = true,
        bgColorArgb = 0xFF8660C2L,
        fgColorArgb = 0xFFFFFFFFL
    ),
    OLED(
        storageKey = "oled",
        displayLabel = "OLED Black",
        aliasClassName = "com.kana.meta.components.launcher.LauncherOled",
        manifestDefaultEnabled = false,
        bgColorArgb = 0xFF08090CL,
        fgColorArgb = 0xFFF5F7FFL
    ),
    CRIMSON(
        storageKey = "crimson",
        displayLabel = "Editorial Crimson",
        aliasClassName = "com.kana.meta.components.launcher.LauncherCrimson",
        manifestDefaultEnabled = false,
        bgColorArgb = 0xFF9E1F3BL,
        fgColorArgb = 0xFFFFF6F7L
    ),
    COBALT(
        storageKey = "cobalt",
        displayLabel = "Fluent Cobalt",
        aliasClassName = "com.kana.meta.components.launcher.LauncherCobalt",
        manifestDefaultEnabled = false,
        bgColorArgb = 0xFF18468BL,
        fgColorArgb = 0xFFEAF4FFL
    ),
    PAPER(
        storageKey = "paper",
        displayLabel = "Manga Paper",
        aliasClassName = "com.kana.meta.components.launcher.LauncherPaper",
        manifestDefaultEnabled = false,
        bgColorArgb = 0xFFF4EFE6L,
        fgColorArgb = 0xFF1A1715L
    ),
    CALCULATOR(
        storageKey = "calculator",
        displayLabel = "Calculator Disguise",
        aliasClassName = "com.kana.meta.components.launcher.LauncherCalculator",
        manifestDefaultEnabled = false,
        bgColorArgb = 0xFF23272EL,
        fgColorArgb = 0xFF56D364L
    );

    companion object {
        fun fromStorageKey(raw: String?, legacyFakeCalculator: Boolean): LauncherIconPreset {
            if (legacyFakeCalculator && (raw.isNullOrBlank() || raw == CALCULATOR.storageKey)) {
                return CALCULATOR
            }
            val cleaned = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()
            return entries.firstOrNull { it.storageKey == cleaned }
                ?: if (legacyFakeCalculator) CALCULATOR else DEFAULT
        }
    }
}

enum class CustomShortcutCropShape(val label: String) {
    SQUIRCLE("Squircle"),
    CIRCLE("Circle")
}

object LauncherIconController {

    private const val SHORTCUT_TARGET_PX: Int = 256

    private fun isAliasCurrentlyEnabled(
        pm: PackageManager,
        pkg: String,
        preset: LauncherIconPreset
    ): Boolean {
        val comp = ComponentName(pkg, preset.aliasClassName)
        val state = try {
            pm.getComponentEnabledSetting(comp)
        } catch (_: Throwable) {
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        }
        return when (state) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> preset.manifestDefaultEnabled
            else -> false
        }
    }

    fun applyPendingAliasOnMinimizeIfNeeded(
        context: Context,
        targetPreset: LauncherIconPreset
    ): Boolean {
        val pm = context.packageManager
        val pkg = context.packageName
        val targetAlreadyActive = isAliasCurrentlyEnabled(pm, pkg, targetPreset)
        val anyOtherActive = LauncherIconPreset.entries.any { other ->
            other != targetPreset && isAliasCurrentlyEnabled(pm, pkg, other)
        }
        if (targetAlreadyActive && !anyOtherActive) {
            return false
        }
        return try {
            val targetComp = ComponentName(pkg, targetPreset.aliasClassName)
            pm.setComponentEnabledSetting(
                targetComp,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP
            )
            for (other in LauncherIconPreset.entries) {
                if (other == targetPreset) continue
                val otherComp = ComponentName(pkg, other.aliasClassName)
                pm.setComponentEnabledSetting(
                    otherComp,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP
                )
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    suspend fun decodeShortcutBitmapFromUri(
        context: Context,
        uri: Uri
    ): Result<Bitmap> = withContext(Dispatchers.IO) {
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            } ?: return@withContext Result.failure(IOException("Unable to read selected image"))

            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                return@withContext Result.failure(IOException("Selected file is not a supported image"))
            }

            var sample = 1
            while ((bounds.outWidth / sample) > 1024 || (bounds.outHeight / sample) > 1024) {
                sample = sample shl 1
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val raw = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return@withContext Result.failure(IOException("Could not decode selected image"))

            val side = minOf(raw.width, raw.height).coerceAtLeast(1)
            val cropX = ((raw.width - side) / 2).coerceAtLeast(0)
            val cropY = ((raw.height - side) / 2).coerceAtLeast(0)
            val square = Bitmap.createBitmap(raw, cropX, cropY, side, side)
            val scaled = if (side != SHORTCUT_TARGET_PX) {
                square.scale(SHORTCUT_TARGET_PX, SHORTCUT_TARGET_PX)
            } else {
                square
            }
            if (square !== raw && square !== scaled && !square.isRecycled) square.recycle()
            if (raw !== scaled && !raw.isRecycled) raw.recycle()
            Result.success(scaled)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: SecurityException) {
            Result.failure(IOException("Permission denied while reading selected image"))
        } catch (_: OutOfMemoryError) {
            System.gc()
            Result.failure(IOException("Image is too large to decode"))
        } catch (t: Throwable) {
            Result.failure(IOException(t.message ?: "Could not load selected image"))
        }
    }

    fun renderShapedShortcutBitmap(
        squareSource: Bitmap,
        shape: CustomShortcutCropShape
    ): Bitmap {
        val size = SHORTCUT_TARGET_PX
        val out = createBitmap(size, size)
        val canvas = Canvas(out)
        val shader = BitmapShader(squareSource, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        if (squareSource.width != size || squareSource.height != size) {
            val m = Matrix()
            m.setScale(
                size.toFloat() / squareSource.width.coerceAtLeast(1).toFloat(),
                size.toFloat() / squareSource.height.coerceAtLeast(1).toFloat()
            )
            shader.setLocalMatrix(m)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            this.shader = shader
        }
        val inset = size * 0.04f
        val rect = RectF(inset, inset, size - inset, size - inset)
        when (shape) {
            CustomShortcutCropShape.CIRCLE -> {
                val r = rect.width() / 2f
                canvas.drawCircle(rect.centerX(), rect.centerY(), r, paint)
            }
            CustomShortcutCropShape.SQUIRCLE -> {
                val corner = rect.width() * 0.24f
                canvas.drawRoundRect(rect, corner, corner, paint)
            }
        }
        return out
    }

    fun requestPinCustomHomeIcon(
        context: Context,
        squareSource: Bitmap,
        shape: CustomShortcutCropShape,
        rawLabel: String
    ): Result<Unit> {
        return try {
            if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) {
                return Result.failure(IOException("Your home launcher does not support pinned shortcuts"))
            }
            val cleanLabel = rawLabel.trim().ifEmpty { "Meta" }.take(28)
            val shaped = renderShapedShortcutBitmap(squareSource, shape)
            val icon = IconCompat.createWithBitmap(shaped)
            val launchIntent = Intent(context, MainActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val shortcutId = "meta_custom_icon_${System.currentTimeMillis()}"
            val info = ShortcutInfoCompat.Builder(context, shortcutId)
                .setShortLabel(cleanLabel)
                .setLongLabel(cleanLabel)
                .setIcon(icon)
                .setIntent(launchIntent)
                .build()
            val requested = ShortcutManagerCompat.requestPinShortcut(context, info, null)
            if (requested) {
                Result.success(Unit)
            } else {
                Result.failure(IOException("Home launcher rejected the shortcut request"))
            }
        } catch (t: Throwable) {
            Result.failure(IOException(t.message ?: "Unable to pin home shortcut"))
        }
    }
}
