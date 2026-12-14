package com.kana.meta.core.policy

import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale

object SavedImageConfig {
    const val PREF_KEY_MODE: String = "saved_image_mode"
    const val PREF_KEY_TREE_URI: String = "saved_image_tree_uri"
    const val PREF_KEY_TREE_LABEL: String = "saved_image_tree_label"
    const val PUBLIC_SUBFOLDER: String = "Meta"
    const val PUBLIC_DISPLAY_LABEL: String = "Pictures/Meta"
    const val PRIVATE_DISPLAY_LABEL: String = "NClientV3/Screen"

    enum class Destination(val prefValue: String) {
        PUBLIC_GALLERY("public_gallery"),
        CUSTOM_SAF("custom_saf"),
        APP_PRIVATE("app_private")
    }

    fun defaultDestinationForApi(sdkInt: Int): Destination {
        return if (sdkInt >= 29) Destination.PUBLIC_GALLERY else Destination.APP_PRIVATE
    }

    fun parseDestination(raw: String?, sdkInt: Int): Destination {
        if (raw != null) {
            Destination.entries.firstOrNull { it.prefValue == raw }?.let { return it }
        }
        return defaultDestinationForApi(sdkInt)
    }

    fun resolveEffectiveDestination(configured: Destination, treeUri: String?, sdkInt: Int): Destination {
        if (configured == Destination.CUSTOM_SAF && treeUri.isNullOrBlank()) {
            return defaultDestinationForApi(sdkInt)
        }
        return configured
    }

    fun requiresLegacyWritePermission(destination: Destination, sdkInt: Int): Boolean {
        if (sdkInt >= 29) return false
        return destination != Destination.CUSTOM_SAF
    }

    fun normalizeExtension(fileNameOrExt: String?): String {
        if (fileNameOrExt.isNullOrBlank()) return "jpg"
        val value = fileNameOrExt.trim().substringBefore('?').substringBefore('#')
        val dot = value.lastIndexOf('.')
        val candidate = if (dot >= 0 && dot < value.length - 1) value.substring(dot + 1) else value
        return when (val lower = candidate.lowercase(Locale.ROOT)) {
            "jpg", "jpeg", "png", "webp", "gif" -> lower
            else -> "jpg"
        }
    }

    fun mimeTypeForExtension(ext: String?): String = when (normalizeExtension(ext)) {
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        else -> "image/jpeg"
    }

    fun buildFileName(baseName: String, ext: String?): String = "$baseName.${normalizeExtension(ext)}"

    fun extractDisplayLabelFromTreeUri(treeUriStr: String?): String {
        if (treeUriStr.isNullOrBlank()) return "Custom folder"
        var decoded = runCatching { URLDecoder.decode(treeUriStr, StandardCharsets.UTF_8.name()) }
            .getOrDefault(treeUriStr)
        val treeIdx = decoded.indexOf("/tree/")
        if (treeIdx >= 0) decoded = decoded.substring(treeIdx + "/tree/".length)
        val colon = decoded.lastIndexOf(':')
        if (colon >= 0 && colon < decoded.length - 1) {
            val path = decoded.substring(colon + 1).trim()
            if (path.isNotEmpty()) return path
        }
        val slash = decoded.lastIndexOf('/')
        if (slash >= 0 && slash < decoded.length - 1) {
            val tail = decoded.substring(slash + 1).trim()
            if (tail.isNotEmpty()) return tail
        }
        return "Custom folder"
    }
}
