package com.kana.meta.core.policy

import com.kana.meta.scalacore.reader.ReaderFacade

object ReaderLocationCoreEngine {
    const val MAX_STACK_DEPTH: Int = 8
    const val MIN_JUMP_DELTA_PAGES: Int = 3
    const val MIN_SECONDS_PER_PAGE: Float = 2.5f
    const val MAX_SECONDS_PER_PAGE: Float = 45f
    const val DEFAULT_SECONDS_PER_PAGE: Float = 8f

    private fun toIntArray(values: List<Int>): IntArray {
        val n = values.size
        if (n == 0) return GalleryBatchCodec.EMPTY_INTS
        val out = IntArray(n)
        for (i in 0 until n) {
            out[i] = values[i]
        }
        return out
    }

    fun recordJump(
        undoPagesOneBased: List<Int>,
        fromPageOneBased: Int,
        toPageOneBased: Int,
        totalPages: Int
    ): List<Int>? {
        val dto = ReaderFacade.locationRecordJump(
            toIntArray(undoPagesOneBased),
            GalleryBatchCodec.EMPTY_INTS,
            0,
            fromPageOneBased,
            toPageOneBased,
            totalPages
        )
        return if (dto.performed) dto.undoPagesOneBased.asList() else null
    }

    fun undo(
        undoPagesOneBased: List<Int>,
        redoPagesOneBased: List<Int>,
        currentPageOneBased: Int,
        totalPages: Int
    ): ReaderLocationStackStep? {
        val dto = ReaderFacade.locationUndoJump(
            toIntArray(undoPagesOneBased),
            toIntArray(redoPagesOneBased),
            0,
            currentPageOneBased,
            totalPages
        )
        if (!dto.performed) return null
        return ReaderLocationStackStep(
            targetPageOneBased = dto.targetPageOneBased,
            undoPagesOneBased = dto.undoPagesOneBased.asList(),
            redoPagesOneBased = dto.redoPagesOneBased.asList()
        )
    }

    fun redo(
        undoPagesOneBased: List<Int>,
        redoPagesOneBased: List<Int>,
        currentPageOneBased: Int,
        totalPages: Int
    ): ReaderLocationStackStep? {
        val dto = ReaderFacade.locationRedoJump(
            toIntArray(undoPagesOneBased),
            toIntArray(redoPagesOneBased),
            0,
            currentPageOneBased,
            totalPages
        )
        if (!dto.performed) return null
        return ReaderLocationStackStep(
            targetPageOneBased = dto.targetPageOneBased,
            undoPagesOneBased = dto.undoPagesOneBased.asList(),
            redoPagesOneBased = dto.redoPagesOneBased.asList()
        )
    }

    fun togglePin(
        pinnedPageOneBased: Int,
        pageOneBased: Int,
        totalPages: Int
    ): Int = ReaderFacade.locationTogglePin(pinnedPageOneBased, pageOneBased, totalPages)

    fun formatEtaLabel(pagesLeft: Int, secondsPerPage: Float): String =
        ReaderFacade.formatEtaLabel(pagesLeft, secondsPerPage)

    fun formatCornerPillText(
        mode: CornerPillReadoutMode,
        currentPageOneBased: Int,
        totalPages: Int,
        secondsPerPage: Float,
        clockText: String
    ): String = ReaderFacade.formatCornerPillText(
        mode.storageKey,
        currentPageOneBased,
        totalPages,
        secondsPerPage,
        clockText
    )
}
