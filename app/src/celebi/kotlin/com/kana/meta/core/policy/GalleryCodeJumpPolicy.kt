package com.kana.meta.core.policy

import com.kana.meta.scalacore.query.QueryFacade

object GalleryCodeJumpPolicy {

    private fun unpack(packed: Long): GalleryCodeJumpTarget? {
        if (packed < 0L) return null
        val id = CelebiMarshal.unpackHiInt(packed)
        val page = CelebiMarshal.unpackLoInt(packed)
        return GalleryCodeJumpTarget(
            galleryId = id,
            pageOneBased = if (page > 0) page else null
        )
    }

    fun parseJumpTarget(rawInput: String?): GalleryCodeJumpTarget? {
        if (rawInput == null) return null
        return unpack(QueryFacade.parseJumpTargetPacked(rawInput))
    }

    fun parseDirectGalleryCode(rawInput: String?): Int? {
        return parseJumpTarget(rawInput)?.galleryId
    }

    fun formatHistoryToken(target: GalleryCodeJumpTarget): String {
        return QueryFacade.formatHistoryToken(target.galleryId, target.pageOneBased ?: 0)
    }

    fun extractClipboardJumpTarget(rawClipboardText: String?): GalleryCodeJumpTarget? {
        if (rawClipboardText == null) return null
        return unpack(QueryFacade.extractClipboardJumpTargetPacked(rawClipboardText))
    }

    fun extractClipboardGalleryCode(rawClipboardText: String?): Int? {
        return extractClipboardJumpTarget(rawClipboardText)?.galleryId
    }

    fun shouldAutoOpenTargetOnSubmit(
        rawInput: String?,
        hasActiveAdvancedFilters: Boolean
    ): GalleryCodeJumpTarget? = unpack(
        QueryFacade.shouldAutoOpenTargetOnSubmitPacked(rawInput, hasActiveAdvancedFilters)
    )

    fun shouldAutoOpenOnSubmit(rawInput: String?, hasActiveAdvancedFilters: Boolean): Int? {
        return shouldAutoOpenTargetOnSubmit(rawInput, hasActiveAdvancedFilters)?.galleryId
    }

    fun findInlineJumpSpans(text: String): List<InlineGalleryJumpSpan> {
        val flat = QueryFacade.findInlineJumpSpansFlat(text)
        if (flat.isEmpty()) return emptyList()
        val count = flat.size / 4
        val out = ArrayList<InlineGalleryJumpSpan>(count)
        var i = 0
        while (i + 3 < flat.size) {
            val start = flat[i]
            val end = flat[i + 1]
            val id = flat[i + 2]
            val pg = flat[i + 3]
            out.add(
                InlineGalleryJumpSpan(
                    start = start,
                    endExclusive = end,
                    target = GalleryCodeJumpTarget(
                        galleryId = id,
                        pageOneBased = if (pg > 0) pg else null
                    )
                )
            )
            i += 4
        }
        return out
    }
}
