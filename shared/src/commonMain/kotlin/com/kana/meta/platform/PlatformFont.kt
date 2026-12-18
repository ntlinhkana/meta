package com.kana.meta.platform

import androidx.compose.ui.text.font.FontFamily
import okio.Path

expect object PlatformCustomFontLoader {
    fun loadFontFamilyFromBytes(identity: String, bytes: ByteArray): FontFamily?
    fun presentFontImportPicker(onPicked: (pickedPath: Path?, originalName: String?) -> Unit)
}
