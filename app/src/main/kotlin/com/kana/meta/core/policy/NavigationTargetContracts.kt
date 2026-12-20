package com.kana.meta.core.policy

import androidx.compose.runtime.Immutable
import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.TagType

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

sealed interface DeepLinkTarget {
    data object Home : DeepLinkTarget
    data object Favorites : DeepLinkTarget
    data object Random : DeepLinkTarget
    data class Search(val query: String, val sort: SortType) : DeepLinkTarget
    data class TagFeed(val tagType: TagType, val tagSlug: String, val sort: SortType) : DeepLinkTarget
    data class GalleryDetail(val galleryId: Int) : DeepLinkTarget
    data class ReaderPage(val galleryId: Int, val pageOneBased: Int) : DeepLinkTarget
    data class ManageTags(val initialTabIndex: Int) : DeepLinkTarget
}
