package com.kana.meta.core.policy

object GalleryCodeJumpPolicy {
    private val BARE_FIVE_OR_SIX_DIGITS = Regex("""^\d{5,6}$""")
    private val HASH_PREFIXED_DIGITS = Regex("""^#\d{1,7}$""")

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

    fun shouldAutoOpenOnSubmit(rawInput: String?, hasActiveAdvancedFilters: Boolean): Int? {
        if (hasActiveAdvancedFilters) return null
        return parseDirectGalleryCode(rawInput)
    }
}
