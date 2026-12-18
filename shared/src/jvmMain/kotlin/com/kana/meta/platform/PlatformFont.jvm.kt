package com.kana.meta.platform

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.platform.Font as SkikoFont
import okio.Path
import org.jetbrains.skia.Data
import org.jetbrains.skia.FontMgr

actual object PlatformCustomFontLoader {
    actual fun loadFontFamilyFromBytes(identity: String, bytes: ByteArray): FontFamily? {
        if (bytes.size < 64) return null
        return runCatching {
            val data = Data.makeFromBytes(bytes)
            val typeface = try {
                FontMgr.default.makeFromData(data)
            } finally {
                data.close()
            } ?: return null
            typeface.close()
            FontFamily(SkikoFont(identity = identity, data = bytes))
        }.getOrNull()
    }

    actual fun presentFontImportPicker(onPicked: (pickedPath: Path?, originalName: String?) -> Unit) {
        onPicked(null, null)
    }
}
