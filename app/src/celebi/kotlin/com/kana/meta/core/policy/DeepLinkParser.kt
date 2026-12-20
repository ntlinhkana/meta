package com.kana.meta.core.policy

import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.TagType
import com.kana.meta.core.util.UrlUtils
import com.kana.meta.scalacore.query.QueryFacade

object DeepLinkParser {

    fun parse(rawUrl: String?): DeepLinkTarget? {
        if (rawUrl.isNullOrBlank()) return null
        val dto = QueryFacade.parseDeepLink(rawUrl, UrlUtils.baseHost(), UrlUtils.ORIGINAL_HOST) ?: return null
        return when (dto.kindOrd) {
            0 -> DeepLinkTarget.Home
            1 -> DeepLinkTarget.Favorites
            2 -> DeepLinkTarget.Random
            3 -> DeepLinkTarget.Search(dto.textArg, SortType.fromLegacyOrdinal(dto.sortOrd))
            4 -> DeepLinkTarget.TagFeed(
                tagType = TagType.fromId(dto.tagTypeOrd),
                tagSlug = dto.textArg,
                sort = SortType.fromLegacyOrdinal(dto.sortOrd)
            )
            5 -> DeepLinkTarget.GalleryDetail(dto.intArg1)
            6 -> DeepLinkTarget.ReaderPage(dto.intArg1, dto.intArg2)
            7 -> DeepLinkTarget.ManageTags(dto.intArg1)
            else -> null
        }
    }
}
