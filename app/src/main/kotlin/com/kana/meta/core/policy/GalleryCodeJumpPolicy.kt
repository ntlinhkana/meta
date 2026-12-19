package com.kana.meta.core.policy

import androidx.compose.runtime.Immutable

@Immutable
data class GalleryCodeJumpTarget(
    val galleryId: Int,
    val pageOneBased: Int? = null
)

@Immutable
data class InlineGalleryJumpSpan(
    val start: Int,
    val endExclusive: Int,
    val target: GalleryCodeJumpTarget
)

object GalleryCodeJumpPolicy {
    private val BARE_FIVE_TO_SEVEN_DIGITS = Regex("""^\d{5,7}$""")
    private val HASH_PREFIXED_DIGITS = Regex("""^#(\d{1,7})(?:/(\d{1,4}))?$""")
    private val NHENTAI_GALLERY_URL_REGEX = Regex(
        """(?:https?://)?(?:www\.)?nhentai\.(?:net|to|xxx)/g/(\d{1,7})(?:/(\d{1,4}))?(?:[/?#]|$|\b)""",
        RegexOption.IGNORE_CASE
    )
    private val INLINE_COMMENT_CODE_REGEX = Regex(
        """(?:https?://)?(?:www\.)?nhentai\.(?:net|to|xxx)/g/(\d{1,7})(?:/(\d{1,4}))?/?|(?<![\w/#])#(\d{1,7})\b|(?<![\w/#.\d])(\d{5,7})\b(?![\w.\d])""",
        RegexOption.IGNORE_CASE
    )
    private val PREFIXED_MESSY_CODE_REGEX = Regex(
        """^(?:sauce|code|id|nhentai|nh|magic(?:\s+numbers?)?)\s*(?:[:=#-]|\s)\s*(?:#(\d{1,7})(?:/(\d{1,4}))?|(\d{5,7})|g/(\d{1,7})(?:/(\d{1,4}))?/?|\(\s*(\d{5,7})\s*\)|\[\s*(\d{5,7})\s*\]|\{\s*(\d{5,7})\s*\})$""",
        RegexOption.IGNORE_CASE
    )
    private val WRAPPED_CODE_REGEX = Regex(
        """^(?:\(\s*(\d{5,7})\s*\)|\[\s*(\d{5,7})\s*\]|\{\s*(\d{5,7})\s*\}|g/(\d{1,7})(?:/(\d{1,4}))?/?)$""",
        RegexOption.IGNORE_CASE
    )
    private val NON_GALLERY_NHENTAI_URL_REGEX = Regex(
        """(?:https?://)?(?:www\.)?nhentai\.(?:net|to|xxx)/(?!g/\d)""",
        RegexOption.IGNORE_CASE
    )

    private fun sanitizeValidGalleryId(rawDigits: String, allowFourDigitsOrLess: Boolean): Int? {
        if (rawDigits.isEmpty() || rawDigits.all { it == '0' }) return null
        val parsed = rawDigits.toIntOrNull() ?: return null
        if (parsed !in 1..9_999_999) return null
        if (!allowFourDigitsOrLess && parsed in 1900..2099) return null
        if (!allowFourDigitsOrLess && parsed < 10_000) return null
        return parsed
    }

    fun parseJumpTarget(rawInput: String?): GalleryCodeJumpTarget? {
        val trimmed = rawInput?.trim() ?: return null
        if (trimmed.isEmpty() || trimmed.length > 320) return null
        if (NON_GALLERY_NHENTAI_URL_REGEX.containsMatchIn(trimmed)) return null

        val urlMatch = NHENTAI_GALLERY_URL_REGEX.find(trimmed)
        if (urlMatch != null) {
            val remainder = trimmed.replace(urlMatch.value, "").trim()
            if (remainder.isEmpty() || remainder.all { !it.isLetterOrDigit() }) {
                val id = sanitizeValidGalleryId(urlMatch.groupValues[1], allowFourDigitsOrLess = true)
                    ?: return null
                val page = urlMatch.groupValues.getOrNull(2)
                    ?.takeIf { it.isNotEmpty() }
                    ?.toIntOrNull()
                    ?.takeIf { it in 1..5000 }
                return GalleryCodeJumpTarget(galleryId = id, pageOneBased = page)
            }
        }

        if (BARE_FIVE_TO_SEVEN_DIGITS.matches(trimmed)) {
            val id = sanitizeValidGalleryId(trimmed, allowFourDigitsOrLess = false) ?: return null
            return GalleryCodeJumpTarget(galleryId = id, pageOneBased = null)
        }

        val hashMatch = HASH_PREFIXED_DIGITS.matchEntire(trimmed)
        if (hashMatch != null) {
            val id = sanitizeValidGalleryId(hashMatch.groupValues[1], allowFourDigitsOrLess = true) ?: return null
            val rawPage = hashMatch.groupValues.getOrNull(2).orEmpty()
            val page = if (rawPage.isEmpty()) {
                null
            } else {
                rawPage.toIntOrNull()?.takeIf { it in 1..5000 } ?: return null
            }
            return GalleryCodeJumpTarget(galleryId = id, pageOneBased = page)
        }

        val prefixedMatch = PREFIXED_MESSY_CODE_REGEX.matchEntire(trimmed)
        if (prefixedMatch != null) {
            val hashDigits = prefixedMatch.groupValues[1]
            val hashPage = prefixedMatch.groupValues[2]
            val plainDigits = prefixedMatch.groupValues[3]
            val gPathDigits = prefixedMatch.groupValues[4]
            val gPathPage = prefixedMatch.groupValues[5]
            val wrappedDigits = prefixedMatch.groupValues[6].ifEmpty {
                prefixedMatch.groupValues[7].ifEmpty { prefixedMatch.groupValues[8] }
            }
            val digits = when {
                hashDigits.isNotEmpty() -> hashDigits
                gPathDigits.isNotEmpty() -> gPathDigits
                plainDigits.isNotEmpty() -> plainDigits
                else -> wrappedDigits
            }
            val allowShort = hashDigits.isNotEmpty() || gPathDigits.isNotEmpty()
            val id = sanitizeValidGalleryId(digits, allowFourDigitsOrLess = allowShort) ?: return null
            val rawPage = hashPage.ifEmpty { gPathPage }
            val page = if (rawPage.isEmpty()) {
                null
            } else {
                rawPage.toIntOrNull()?.takeIf { it in 1..5000 } ?: return null
            }
            return GalleryCodeJumpTarget(galleryId = id, pageOneBased = page)
        }

        val wrappedMatch = WRAPPED_CODE_REGEX.matchEntire(trimmed)
        if (wrappedMatch != null) {
            val parenDigits = wrappedMatch.groupValues[1]
            val bracketDigits = wrappedMatch.groupValues[2]
            val braceDigits = wrappedMatch.groupValues[3]
            val gPathDigits = wrappedMatch.groupValues[4]
            val gPathPage = wrappedMatch.groupValues[5]
            val digits = when {
                gPathDigits.isNotEmpty() -> gPathDigits
                parenDigits.isNotEmpty() -> parenDigits
                bracketDigits.isNotEmpty() -> bracketDigits
                else -> braceDigits
            }
            val allowShort = gPathDigits.isNotEmpty()
            val id = sanitizeValidGalleryId(digits, allowFourDigitsOrLess = allowShort) ?: return null
            val page = gPathPage.takeIf { it.isNotEmpty() }?.toIntOrNull()?.takeIf { it in 1..5000 }
            return GalleryCodeJumpTarget(galleryId = id, pageOneBased = page)
        }

        return null
    }

    fun parseDirectGalleryCode(rawInput: String?): Int? {
        return parseJumpTarget(rawInput)?.galleryId
    }

    fun formatHistoryToken(target: GalleryCodeJumpTarget): String {
        val page = target.pageOneBased
        return if (page != null && page > 1) {
            "#${target.galleryId}/$page"
        } else {
            "#${target.galleryId}"
        }
    }

    fun extractClipboardJumpTarget(rawClipboardText: String?): GalleryCodeJumpTarget? {
        val sample = rawClipboardText?.trim()?.takeIf { it.isNotEmpty() && it.length <= 280 } ?: return null
        parseJumpTarget(sample)?.let { return it }
        if (NON_GALLERY_NHENTAI_URL_REGEX.containsMatchIn(sample)) return null
        val urlMatch = NHENTAI_GALLERY_URL_REGEX.find(sample)
        if (urlMatch != null) {
            val id = sanitizeValidGalleryId(urlMatch.groupValues[1], allowFourDigitsOrLess = true) ?: return null
            val page = urlMatch.groupValues.getOrNull(2)
                ?.takeIf { it.isNotEmpty() }
                ?.toIntOrNull()
                ?.takeIf { it in 1..5000 }
            return GalleryCodeJumpTarget(galleryId = id, pageOneBased = page)
        }
        return null
    }

    fun extractClipboardGalleryCode(rawClipboardText: String?): Int? {
        return extractClipboardJumpTarget(rawClipboardText)?.galleryId
    }

    fun shouldAutoOpenTargetOnSubmit(
        rawInput: String?,
        hasActiveAdvancedFilters: Boolean
    ): GalleryCodeJumpTarget? {
        if (hasActiveAdvancedFilters) return null
        return parseJumpTarget(rawInput)
    }

    fun shouldAutoOpenOnSubmit(rawInput: String?, hasActiveAdvancedFilters: Boolean): Int? {
        return shouldAutoOpenTargetOnSubmit(rawInput, hasActiveAdvancedFilters)?.galleryId
    }

    fun findInlineJumpSpans(text: String): List<InlineGalleryJumpSpan> {
        if (text.isEmpty() || text.length > 16_000) return emptyList()
        val matches = INLINE_COMMENT_CODE_REGEX.findAll(text)
        val out = ArrayList<InlineGalleryJumpSpan>(4)
        for (m in matches) {
            val urlIdRaw = m.groupValues[1]
            val urlPageRaw = m.groupValues[2]
            val hashIdRaw = m.groupValues[3]
            val bareIdRaw = m.groupValues[4]
            val target = when {
                urlIdRaw.isNotEmpty() -> {
                    val id = sanitizeValidGalleryId(urlIdRaw, allowFourDigitsOrLess = true) ?: continue
                    val pg = urlPageRaw.takeIf { it.isNotEmpty() }?.toIntOrNull()?.takeIf { it in 1..5000 }
                    GalleryCodeJumpTarget(galleryId = id, pageOneBased = pg)
                }
                hashIdRaw.isNotEmpty() -> {
                    val id = sanitizeValidGalleryId(hashIdRaw, allowFourDigitsOrLess = true) ?: continue
                    GalleryCodeJumpTarget(galleryId = id, pageOneBased = null)
                }
                bareIdRaw.isNotEmpty() -> {
                    val id = sanitizeValidGalleryId(bareIdRaw, allowFourDigitsOrLess = false) ?: continue
                    if (id > 1_999_999) continue
                    GalleryCodeJumpTarget(galleryId = id, pageOneBased = null)
                }
                else -> continue
            }
            out.add(
                InlineGalleryJumpSpan(
                    start = m.range.first,
                    endExclusive = m.range.last + 1,
                    target = target
                )
            )
        }
        return out
    }
}
