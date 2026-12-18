@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.kana.meta.data.nativebridge

import com.kana.meta.platform.PlatformReadWriteLock
import com.kana.meta.platform.withReadLock
import com.kana.meta.platform.withWriteLock
import com.kana.meta.platform.pascal.meta_pascal_crop_analyze_rgba8888
import com.kana.meta.platform.pascal.meta_pascal_engine_info
import com.kana.meta.platform.pascal.meta_pascal_fuzzy_clear
import com.kana.meta.platform.pascal.meta_pascal_fuzzy_count
import com.kana.meta.platform.pascal.meta_pascal_fuzzy_load
import com.kana.meta.platform.pascal.meta_pascal_fuzzy_search
import com.kana.meta.platform.pascal.meta_pascal_fuzzy_search_with_scores
import com.kana.meta.platform.pascal.meta_pascal_gallery_clear
import com.kana.meta.platform.pascal.meta_pascal_gallery_load
import com.kana.meta.platform.pascal.meta_pascal_gallery_search
import com.kana.meta.platform.pascal.meta_pascal_init
import com.kana.meta.platform.pascal.meta_pascal_library_stats_entity_top
import com.kana.meta.platform.pascal.meta_pascal_library_stats_free
import com.kana.meta.platform.pascal.meta_pascal_list_download_root_dirs
import com.kana.meta.platform.pascal.meta_pascal_lz4_compress
import com.kana.meta.platform.pascal.meta_pascal_lz4_compress_bound
import com.kana.meta.platform.pascal.meta_pascal_lz4_decompress
import com.kana.meta.platform.pascal.meta_pascal_lz4_set_preset_dict
import com.kana.meta.platform.pascal.meta_pascal_probe_image_buffer
import com.kana.meta.platform.pascal.meta_pascal_probe_image_file
import com.kana.meta.platform.pascal.meta_pascal_scan_free
import com.kana.meta.platform.pascal.meta_pascal_scan_gallery_dirs_batch
import com.kana.meta.platform.pascal.meta_pascal_sha256
import com.kana.meta.platform.pascal.meta_pascal_similarity_query
import com.kana.meta.platform.pascal.meta_pascal_solve_pow_chunk
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.LongVar
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value

actual object PascalEngine {
    actual val POW_NOT_IMPLEMENTED: Long = -1L
    actual val POW_CHUNK_EXHAUSTED: Long = -2L

    private const val GALLERY_SLOT_COUNT = 4
    private const val MAX_SIMILARITY_RESULTS = 64

    private val tagIndexLock = PlatformReadWriteLock()
    private val galleryCorpusLocks = Array(GALLERY_SLOT_COUNT) { PlatformReadWriteLock() }
    private val lz4DictLock = PlatformReadWriteLock()

    actual val isAvailable: Boolean

    init {
        isAvailable = runCatching {
            meta_pascal_init()
            meta_pascal_engine_info()?.toKString()?.isNotBlank() == true
        }.getOrDefault(false)
    }

    actual fun engineInfo(): String {
        if (!isAvailable) return "Fallback: Kotlin Native"
        return runCatching {
            meta_pascal_engine_info()?.toKString()?.takeIf { it.isNotBlank() }
        }.getOrNull() ?: "FPC 3.2.4 (aarch64-ios, static C-ABI v2)"
    }

    actual fun diagnosticSummary(): String {
        if (!isAvailable) return "Fallback: Kotlin Native"
        val info = engineInfo()
        return if (info.startsWith("Fallback:")) info else "Active: $info"
    }

    actual fun sha256(input: ByteArray): ByteArray? {
        if (!isAvailable) return null
        val digest = ByteArray(32)
        digest.usePinned { outPin ->
            val outPtr = outPin.addressOf(0).reinterpret<UByteVar>()
            if (input.isEmpty()) {
                meta_pascal_sha256(null, 0, outPtr)
            } else {
                input.usePinned { inPin ->
                    meta_pascal_sha256(
                        inPin.addressOf(0).reinterpret<UByteVar>(),
                        input.size,
                        outPtr
                    )
                }
            }
        }
        return digest
    }

    actual fun solvePowChunk(
        challengeUtf8: ByteArray,
        difficulty: Int,
        startNonce: Long,
        maxIterations: Int
    ): Long {
        if (!isAvailable) return POW_NOT_IMPLEMENTED
        if (difficulty <= 0) return 0L
        if (challengeUtf8.isEmpty() || startNonce < 0L || maxIterations <= 0) {
            return POW_NOT_IMPLEMENTED
        }
        return challengeUtf8.usePinned { pin ->
            meta_pascal_solve_pow_chunk(
                pin.addressOf(0).reinterpret<UByteVar>(),
                challengeUtf8.size,
                difficulty,
                startNonce,
                maxIterations
            )
        }
    }

    actual fun loadTagIndex(
        ids: IntArray,
        types: ByteArray,
        counts: IntArray,
        nameOffsets: IntArray,
        nameBytes: ByteArray
    ): Int {
        if (!isAvailable) return 0
        if (ids.isEmpty() || types.size < ids.size || counts.size < ids.size || nameOffsets.size < ids.size + 1) {
            return 0
        }
        return tagIndexLock.withWriteLock {
            ids.usePinned { idsPin ->
                types.usePinned { typesPin ->
                    counts.usePinned { countsPin ->
                        nameOffsets.usePinned { offsetsPin ->
                            if (nameBytes.isEmpty()) {
                                meta_pascal_fuzzy_load(
                                    idsPin.addressOf(0),
                                    typesPin.addressOf(0).reinterpret<UByteVar>(),
                                    countsPin.addressOf(0),
                                    offsetsPin.addressOf(0),
                                    ids.size,
                                    null,
                                    0
                                )
                            } else {
                                nameBytes.usePinned { bytesPin ->
                                    meta_pascal_fuzzy_load(
                                        idsPin.addressOf(0),
                                        typesPin.addressOf(0).reinterpret<UByteVar>(),
                                        countsPin.addressOf(0),
                                        offsetsPin.addressOf(0),
                                        ids.size,
                                        bytesPin.addressOf(0).reinterpret<UByteVar>(),
                                        nameBytes.size
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    actual fun clearTagIndex() {
        if (!isAvailable) return
        tagIndexLock.withWriteLock {
            meta_pascal_fuzzy_clear()
        }
    }

    actual fun getTagIndexCount(): Int {
        if (!isAvailable) return 0
        return tagIndexLock.withReadLock {
            meta_pascal_fuzzy_count()
        }
    }

    actual fun searchTags(
        queryUtf8: ByteArray,
        typeFilter: Int,
        minCount: Int,
        limit: Int
    ): IntArray {
        if (!isAvailable || queryUtf8.isEmpty() || limit <= 0) return IntArray(0)
        val clampedLimit = limit.coerceAtMost(512)
        val outIds = IntArray(clampedLimit)
        val found = tagIndexLock.withReadLock {
            queryUtf8.usePinned { qPin ->
                outIds.usePinned { outPin ->
                    meta_pascal_fuzzy_search(
                        qPin.addressOf(0).reinterpret<UByteVar>(),
                        queryUtf8.size,
                        typeFilter,
                        minCount,
                        clampedLimit,
                        outPin.addressOf(0)
                    )
                }
            }
        }
        return if (found <= 0) IntArray(0) else outIds.copyOf(found.coerceAtMost(clampedLimit))
    }

    actual fun searchTagsWithScores(
        queryUtf8: ByteArray,
        typeFilter: Int,
        minCount: Int,
        limit: Int
    ): IntArray {
        if (!isAvailable || queryUtf8.isEmpty() || limit <= 0) return IntArray(0)
        val clampedLimit = limit.coerceAtMost(512)
        val outIds = IntArray(clampedLimit)
        val outScores = IntArray(clampedLimit)
        val found = tagIndexLock.withReadLock {
            queryUtf8.usePinned { qPin ->
                outIds.usePinned { idPin ->
                    outScores.usePinned { scorePin ->
                        meta_pascal_fuzzy_search_with_scores(
                            qPin.addressOf(0).reinterpret<UByteVar>(),
                            queryUtf8.size,
                            typeFilter,
                            minCount,
                            clampedLimit,
                            idPin.addressOf(0),
                            scorePin.addressOf(0)
                        )
                    }
                }
            }
        }
        val count = found.coerceIn(0, clampedLimit)
        if (count == 0) return IntArray(0)
        val packed = IntArray(count * 2)
        for (i in 0 until count) {
            packed[i * 2] = outIds[i]
            packed[i * 2 + 1] = outScores[i]
        }
        return packed
    }

    actual fun loadGalleryCorpus(
        corpusId: Int,
        ids: IntArray,
        scores: IntArray,
        offsets: IntArray,
        utf8Data: ByteArray
    ): Int {
        if (!isAvailable || corpusId !in 0 until GALLERY_SLOT_COUNT) return 0
        if (ids.isEmpty()) {
            return galleryCorpusLocks[corpusId].withWriteLock {
                meta_pascal_gallery_clear(corpusId)
                0
            }
        }
        if (scores.size < ids.size || offsets.size < ids.size * 8 + 1) return 0
        return galleryCorpusLocks[corpusId].withWriteLock {
            ids.usePinned { idsPin ->
                scores.usePinned { scoresPin ->
                    offsets.usePinned { offsetsPin ->
                        if (utf8Data.isEmpty()) {
                            meta_pascal_gallery_load(
                                corpusId,
                                idsPin.addressOf(0),
                                scoresPin.addressOf(0),
                                offsetsPin.addressOf(0),
                                ids.size,
                                null,
                                0
                            )
                        } else {
                            utf8Data.usePinned { bytesPin ->
                                meta_pascal_gallery_load(
                                    corpusId,
                                    idsPin.addressOf(0),
                                    scoresPin.addressOf(0),
                                    offsetsPin.addressOf(0),
                                    ids.size,
                                    bytesPin.addressOf(0).reinterpret<UByteVar>(),
                                    utf8Data.size
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    actual fun searchGalleryCorpus(
        corpusId: Int,
        queryUtf8: ByteArray,
        limit: Int
    ): IntArray {
        if (!isAvailable || corpusId !in 0 until GALLERY_SLOT_COUNT || queryUtf8.isEmpty() || limit <= 0) {
            return IntArray(0)
        }
        val clampedLimit = limit.coerceAtMost(512)
        val outIds = IntArray(clampedLimit)
        val found = galleryCorpusLocks[corpusId].withReadLock {
            queryUtf8.usePinned { qPin ->
                outIds.usePinned { outPin ->
                    meta_pascal_gallery_search(
                        corpusId,
                        qPin.addressOf(0).reinterpret<UByteVar>(),
                        queryUtf8.size,
                        clampedLimit,
                        outPin.addressOf(0)
                    )
                }
            }
        }
        return if (found <= 0) IntArray(0) else outIds.copyOf(found.coerceAtMost(clampedLimit))
    }

    actual fun clearGalleryCorpus(corpusId: Int) {
        if (!isAvailable || corpusId !in 0 until GALLERY_SLOT_COUNT) return
        galleryCorpusLocks[corpusId].withWriteLock {
            meta_pascal_gallery_clear(corpusId)
        }
    }

    actual fun listDownloadRootDirs(rootPathUtf8: ByteArray): ByteArray? {
        if (!isAvailable || rootPathUtf8.isEmpty()) return null
        return memScoped {
            val outBufVar = alloc<CPointerVar<UByteVar>>()
            val outLenVar = alloc<IntVar>()
            val ok = rootPathUtf8.usePinned { pin ->
                meta_pascal_list_download_root_dirs(
                    pin.addressOf(0).reinterpret<UByteVar>(),
                    rootPathUtf8.size,
                    outBufVar.ptr,
                    outLenVar.ptr
                )
            }
            val dataPtr: CPointer<UByteVar>? = outBufVar.value
            val len = outLenVar.value
            try {
                if (ok == 0 || dataPtr == null || len <= 0) {
                    null
                } else {
                    dataPtr.readBytes(len)
                }
            } finally {
                if (dataPtr != null) {
                    meta_pascal_scan_free(dataPtr)
                }
            }
        }
    }

    actual fun scanGalleryDirsBatch(
        pathsConcatUtf8: ByteArray,
        pathOffsets: IntArray,
        batchCount: Int,
        probeHeaders: Boolean
    ): ByteArray? {
        if (!isAvailable || pathsConcatUtf8.isEmpty() || pathOffsets.size < 2 || batchCount <= 0) return null
        val clampedCount = batchCount.coerceAtMost(pathOffsets.size - 1)
        if (clampedCount <= 0) return null
        return memScoped {
            val outBufVar = alloc<CPointerVar<UByteVar>>()
            val outLenVar = alloc<IntVar>()
            val ok = pathsConcatUtf8.usePinned { bytesPin ->
                pathOffsets.usePinned { offsetsPin ->
                    meta_pascal_scan_gallery_dirs_batch(
                        bytesPin.addressOf(0).reinterpret<UByteVar>(),
                        pathsConcatUtf8.size,
                        offsetsPin.addressOf(0),
                        clampedCount,
                        if (probeHeaders) 1 else 0,
                        outBufVar.ptr,
                        outLenVar.ptr
                    )
                }
            }
            val dataPtr: CPointer<UByteVar>? = outBufVar.value
            val len = outLenVar.value
            try {
                if (ok == 0 || dataPtr == null || len <= 0) {
                    null
                } else {
                    dataPtr.readBytes(len)
                }
            } finally {
                if (dataPtr != null) {
                    meta_pascal_scan_free(dataPtr)
                }
            }
        }
    }

    actual fun probeImageFile(
        pathUtf8: ByteArray,
        verifyTail: Boolean
    ): IntArray? {
        if (!isAvailable || pathUtf8.isEmpty()) return null
        val out4 = IntArray(4)
        return memScoped {
            val sizeVar = alloc<LongVar>()
            val ok = pathUtf8.usePinned { pPin ->
                out4.usePinned { oPin ->
                    meta_pascal_probe_image_file(
                        pPin.addressOf(0).reinterpret<UByteVar>(),
                        pathUtf8.size,
                        if (verifyTail) 1 else 0,
                        oPin.addressOf(0),
                        sizeVar.ptr
                    )
                }
            }
            if (ok == 0) {
                null
            } else {
                val fileSize = sizeVar.value
                intArrayOf(
                    out4[0],
                    out4[1],
                    out4[2],
                    out4[3],
                    (fileSize and 0xFFFF_FFFFL).toInt(),
                    (fileSize ushr 32).toInt()
                )
            }
        }
    }

    actual fun probeImageBuffer(
        buf: ByteArray,
        len: Int
    ): IntArray? {
        if (!isAvailable || buf.isEmpty() || len <= 0) return null
        val clampedLen = len.coerceAtMost(buf.size)
        val out4 = IntArray(4)
        val ok = buf.usePinned { bPin ->
            out4.usePinned { oPin ->
                meta_pascal_probe_image_buffer(
                    bPin.addressOf(0).reinterpret<UByteVar>(),
                    clampedLen,
                    oPin.addressOf(0)
                )
            }
        }
        return if (ok == 0) null else out4
    }

    actual fun analyzePixelBufferCrop(
        pixels: ByteArray,
        width: Int,
        height: Int,
        stride: Int,
        bitmapFormat: Int,
        alphaFlags: Int
    ): IntArray? {
        if (!isAvailable || pixels.isEmpty() || width <= 0 || height <= 0 || stride <= 0) return null
        if (bitmapFormat != 1 && bitmapFormat != 4) return null
        val bpp = if (bitmapFormat == 1) 4L else 2L
        val minRowBytes = width.toLong() * bpp
        if (stride.toLong() < minRowBytes) return null
        val requiredBytes = (height.toLong() - 1L) * stride.toLong() + minRowBytes
        if (pixels.size.toLong() < requiredBytes) return null
        val out10 = IntArray(10)
        val ok = pixels.usePinned { pPin ->
            out10.usePinned { oPin ->
                meta_pascal_crop_analyze_rgba8888(
                    pPin.addressOf(0).reinterpret<UByteVar>(),
                    width,
                    height,
                    stride,
                    bitmapFormat,
                    alphaFlags,
                    oPin.addressOf(0)
                )
            }
        }
        return if (ok == 0) null else out10
    }

    actual fun lz4CompressBound(inputSize: Int): Int {
        if (!isAvailable || inputSize < 0) return 0
        return meta_pascal_lz4_compress_bound(inputSize)
    }

    actual fun setLz4PresetDict(dict: ByteArray?): Boolean {
        if (!isAvailable) return false
        return lz4DictLock.withWriteLock {
            if (dict == null || dict.isEmpty()) {
                meta_pascal_lz4_set_preset_dict(null, 0) != 0
            } else {
                dict.usePinned { dPin ->
                    meta_pascal_lz4_set_preset_dict(
                        dPin.addressOf(0).reinterpret<UByteVar>(),
                        dict.size
                    ) != 0
                }
            }
        }
    }

    actual fun lz4Compress(
        input: ByteArray,
        usePresetDict: Boolean
    ): ByteArray? {
        if (!isAvailable || input.isEmpty()) return null
        val bound = meta_pascal_lz4_compress_bound(input.size)
        if (bound <= 0) return null
        val dst = ByteArray(bound)
        val runBlock: () -> ByteArray? = {
            val written = input.usePinned { inPin ->
                dst.usePinned { outPin ->
                    meta_pascal_lz4_compress(
                        inPin.addressOf(0).reinterpret<UByteVar>(),
                        input.size,
                        outPin.addressOf(0).reinterpret<UByteVar>(),
                        bound,
                        if (usePresetDict) 1 else 0
                    )
                }
            }
            if (written <= 0 || written > bound) null else dst.copyOf(written)
        }
        return if (usePresetDict) lz4DictLock.withReadLock(runBlock) else runBlock()
    }

    actual fun lz4Decompress(
        compressed: ByteArray,
        originalLen: Int,
        srcOffset: Int,
        srcLen: Int,
        usePresetDict: Boolean
    ): ByteArray? {
        if (!isAvailable || originalLen <= 0 || srcOffset < 0 || srcLen <= 0 ||
            srcOffset > compressed.size || srcLen > compressed.size - srcOffset
        ) {
            return null
        }
        val dst = ByteArray(originalLen)
        val runBlock: () -> ByteArray? = {
            val decoded = compressed.usePinned { inPin ->
                dst.usePinned { outPin ->
                    meta_pascal_lz4_decompress(
                        inPin.addressOf(srcOffset).reinterpret<UByteVar>(),
                        srcLen,
                        outPin.addressOf(0).reinterpret<UByteVar>(),
                        originalLen,
                        if (usePresetDict) 1 else 0
                    )
                }
            }
            if (decoded == originalLen) dst else null
        }
        return if (usePresetDict) lz4DictLock.withReadLock(runBlock) else runBlock()
    }

    actual fun recommendSimilarInCorpus(
        corpusId: Int,
        anchorGalleryId: Int,
        fieldsConcatUtf8: ByteArray?,
        fieldOffsets: IntArray?,
        maxSeries: Int,
        maxSimilar: Int
    ): IntArray? {
        if (!isAvailable || corpusId !in 0 until GALLERY_SLOT_COUNT || (maxSeries <= 0 && maxSimilar <= 0)) {
            return null
        }
        val seriesCap = maxSeries.coerceIn(0, MAX_SIMILARITY_RESULTS)
        val similarCap = maxSimilar.coerceIn(0, MAX_SIMILARITY_RESULTS)
        val outSeries = IntArray(seriesCap.coerceAtLeast(1))
        val outSimilar = IntArray(similarCap.coerceAtLeast(1))
        val hasExt = fieldsConcatUtf8 != null && fieldOffsets != null &&
            fieldsConcatUtf8.isNotEmpty() && fieldOffsets.size >= 9

        return tagIndexLock.withReadLock {
            galleryCorpusLocks[corpusId].withReadLock {
                memScoped {
                    val seriesCountVar = alloc<IntVar>()
                    val similarCountVar = alloc<IntVar>()
                    val ok = outSeries.usePinned { sPin ->
                        outSimilar.usePinned { mPin ->
                            if (hasExt) {
                                fieldsConcatUtf8!!.usePinned { fPin ->
                                    fieldOffsets!!.usePinned { oPin ->
                                        meta_pascal_similarity_query(
                                            corpusId,
                                            anchorGalleryId,
                                            fPin.addressOf(0).reinterpret<UByteVar>(),
                                            fieldsConcatUtf8.size,
                                            oPin.addressOf(0),
                                            seriesCap,
                                            sPin.addressOf(0),
                                            seriesCountVar.ptr,
                                            similarCap,
                                            mPin.addressOf(0),
                                            similarCountVar.ptr
                                        )
                                    }
                                }
                            } else {
                                meta_pascal_similarity_query(
                                    corpusId,
                                    anchorGalleryId,
                                    null,
                                    0,
                                    null,
                                    seriesCap,
                                    sPin.addressOf(0),
                                    seriesCountVar.ptr,
                                    similarCap,
                                    mPin.addressOf(0),
                                    similarCountVar.ptr
                                )
                            }
                        }
                    }
                    if (ok == 0) {
                        null
                    } else {
                        val sCnt = seriesCountVar.value.coerceIn(0, seriesCap)
                        val mCnt = similarCountVar.value.coerceIn(0, similarCap)
                        val packed = IntArray(2 + sCnt + mCnt)
                        packed[0] = sCnt
                        packed[1] = mCnt
                        for (i in 0 until sCnt) {
                            packed[2 + i] = outSeries[i]
                        }
                        for (i in 0 until mCnt) {
                            packed[2 + sCnt + i] = outSimilar[i]
                        }
                        packed
                    }
                }
            }
        }
    }

    actual fun computeEntityHistogram(
        corpusId: Int,
        fieldIdx: Int,
        topK: Int,
        mergeNameSwaps: Boolean
    ): ByteArray? {
        if (!isAvailable || corpusId !in 0 until GALLERY_SLOT_COUNT || topK <= 0) return null
        return galleryCorpusLocks[corpusId].withReadLock {
            memScoped {
                val outBufVar = alloc<CPointerVar<UByteVar>>()
                val outLenVar = alloc<IntVar>()
                val ok = meta_pascal_library_stats_entity_top(
                    corpusId,
                    fieldIdx,
                    topK,
                    if (mergeNameSwaps) 1 else 0,
                    outBufVar.ptr,
                    outLenVar.ptr
                )
                val dataPtr: CPointer<UByteVar>? = outBufVar.value
                val len = outLenVar.value
                try {
                    if (ok == 0 || dataPtr == null || len <= 0) {
                        null
                    } else {
                        dataPtr.readBytes(len)
                    }
                } finally {
                    if (dataPtr != null) {
                        meta_pascal_library_stats_free(dataPtr)
                    }
                }
            }
        }
    }
}
