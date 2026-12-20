package com.kana.meta.core.policy

import com.kana.meta.core.model.Page

enum class GalleryPagesFormat {
    V2_RELATIVE,
    FAVORITE_SUMMARY_JSON,
    LEGACY_ABSOLUTE_URL,
    PRE_V2_COMPACT,
    EMPTY
}

data class DecodedGalleryPages(
    val format: GalleryPagesFormat,
    val declaredCount: Int,
    val coverUrl: String,
    val thumbnailUrl: String,
    val pages: List<Page>,
    val summaryJson: String? = null,
    val needsApiRefresh: Boolean = false
)
