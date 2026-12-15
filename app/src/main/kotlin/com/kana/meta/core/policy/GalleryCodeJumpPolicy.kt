package com.kana.meta.core.policy

object GalleryCodeJumpPolicy {
    private val BARE_FIVE_OR_SIX_DIGITS = Regex("""^\d{5,6}$""")
    private val HASH_PREFIXED_DIGITS = Regex("""^#\d{1,7}$""")
    private val NHENTAI_GALLERY_URL_REGEX = Regex("""(?:https?://)?(?:www\.)?nhentai\.net/g/(\d{1,7})(?:/|\b|$)""", RegexOption.IGNORE_CASE)
    private val CLIPBOARD_CODE_TOKEN_REGEX = Regex("""^(?:#(\d{5,6})|(\d{5,6}))$""")

    fun parseDirectGalleryCode(rawInput: String?): Int? {
        val trimmed = rawInput?.trim() ?: return null
        if (trimmed.isEmpty()) return null
        val digits = when {
            BARE_FIVE_OR_SIX_DIGITS.matches(trimmed) -> trimmed
            HASH_PREFIXED_DIGITS.matches(trimmed) -> trimmed.substring(1)
            else -> return null
        }
        val parsed = digits.toIntOrNull() ?: return null
        return parsed.takeIf { it in 1..9_999_999 }
    }

    fun extractClipboardGalleryCode(rawClipboardText: String?): Int? {
        val sample = rawClipboardText?.trim()?.takeIf { it.isNotEmpty() && it.length <= 240 } ?: return null
        val tokenMatch = CLIPBOARD_CODE_TOKEN_REGEX.matchEntire(sample)
        if (tokenMatch != null) {
            val rawDigits = tokenMatch.groupValues[1].ifEmpty { tokenMatch.groupValues[2] }
            return rawDigits.toIntOrNull()?.takeIf { it in 10_000..999_999 }
        }
        val urlMatch = NHENTAI_GALLERY_URL_REGEX.find(sample)
        if (urlMatch != null) {
            return urlMatch.groupValues[1].toIntOrNull()?.takeIf { it in 1..9_999_999 }
        }
        return null
    }

    fun shouldAutoOpenOnSubmit(rawInput: String?, hasActiveAdvancedFilters: Boolean): Int? {
        if (hasActiveAdvancedFilters) return null
        return parseDirectGalleryCode(rawInput)
    }
}
