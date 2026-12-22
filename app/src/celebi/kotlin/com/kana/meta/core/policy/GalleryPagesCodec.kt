package com.kana.meta.core.policy

import com.kana.meta.core.model.Page
import com.kana.meta.core.util.UrlUtils
import com.kana.meta.scalacore.query.DecodedPagesDto
import com.kana.meta.scalacore.query.QueryFacade

object GalleryPagesCodec {
    const val FAVORITE_SUMMARY_PREFIX: String = "favorite-summary:"

    private fun formatFromOrd(ord: Int): GalleryPagesFormat = when (ord) {
        0 -> GalleryPagesFormat.V2_RELATIVE
        1 -> GalleryPagesFormat.FAVORITE_SUMMARY_JSON
        2 -> GalleryPagesFormat.LEGACY_ABSOLUTE_URL
        3 -> GalleryPagesFormat.PRE_V2_COMPACT
        else -> GalleryPagesFormat.EMPTY
    }

    private fun toDecodedPages(dto: DecodedPagesDto): DecodedGalleryPages {
        val imgs = dto.pageImageUrls
        val thumbs = dto.pageThumbUrls
        val pages = if (imgs.isEmpty()) {
            emptyList()
        } else {
            val out = ArrayList<Page>(imgs.size)
            for (i in imgs.indices) {
                out.add(Page(index = i, imageUrl = imgs[i], thumbUrl = thumbs[i]))
            }
            out
        }
        return DecodedGalleryPages(
            format = formatFromOrd(dto.formatOrd),
            declaredCount = dto.declaredCount,
            coverUrl = dto.coverUrl,
            thumbnailUrl = dto.thumbnailUrl,
            pages = pages,
            summaryJson = dto.summaryJson,
            needsApiRefresh = dto.needsApiRefresh
        )
    }

    fun detectFormat(raw: String?): GalleryPagesFormat {
        return formatFromOrd(QueryFacade.detectGalleryPagesFormatOrd(raw.orEmpty()))
    }

    fun encodeV2Relative(coverUrl: String, thumbnailUrl: String, pages: List<Page>): String {
        val n = pages.size
        val urls = CelebiMarshal.allocStrings(n)
        for (i in 0 until n) {
            urls[i] = pages[i].imageUrl
        }
        return QueryFacade.encodeV2RelativePages(coverUrl, thumbnailUrl, urls)
    }

    fun decodeHeaderOnly(raw: String?, mediaId: Int): DecodedGalleryPages {
        return toDecodedPages(
            QueryFacade.decodeGalleryPagesHeaderOnly(
                raw.orEmpty(),
                mediaId,
                UrlUtils.imageHost(),
                UrlUtils.thumbHost(),
                UrlUtils.baseHost(),
                UrlUtils.ORIGINAL_HOST
            )
        )
    }

    fun decode(raw: String?, mediaId: Int): DecodedGalleryPages {
        return toDecodedPages(
            QueryFacade.decodeGalleryPages(
                raw.orEmpty(),
                mediaId,
                UrlUtils.imageHost(),
                UrlUtils.thumbHost(),
                UrlUtils.baseHost(),
                UrlUtils.ORIGINAL_HOST
            )
        )
    }
}
