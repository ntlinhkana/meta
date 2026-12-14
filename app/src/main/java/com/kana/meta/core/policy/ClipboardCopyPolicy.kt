package com.kana.meta.core.policy

object ClipboardCopyPolicy {
    private val TRAILING_COUNT_SUFFIX_REGEX = Regex("\\s*\\([0-9,._\\s]+\\)$")
    private const val MAX_PILL_PREVIEW_CHARS = 48

    fun normalizeCopyText(
        raw: String?,
        stripCountSuffix: Boolean = true,
        rejectPlaceholderCreator: Boolean = false
    ): String? {
        if (raw == null) return null
        var text = raw.trim()
        if (text.isEmpty()) return null
        if (stripCountSuffix) {
            text = TRAILING_COUNT_SUFFIX_REGEX.replace(text, "").trim()
        }
        if (text.isEmpty()) return null
        if (rejectPlaceholderCreator && text.equals(GalleryTagClassifier.FALLBACK_CREATOR, ignoreCase = true)) {
            return null
        }
        return text
    }

    fun formatCopiedMessage(cleanText: String): String {
        val preview = if (cleanText.length > MAX_PILL_PREVIEW_CHARS) {
            cleanText.substring(0, MAX_PILL_PREVIEW_CHARS - 1).trimEnd() + "…"
        } else {
            cleanText
        }
        return "Copied \"$preview\""
    }
}
