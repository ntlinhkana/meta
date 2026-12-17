package com.kana.meta.data.nativebridge

actual object PascalEngine {
    actual val POW_NOT_IMPLEMENTED: Long = -1L
    actual val POW_CHUNK_EXHAUSTED: Long = -2L

    actual val isAvailable: Boolean = false

    actual fun engineInfo(): String = "Fallback: Kotlin JVM"

    actual fun diagnosticSummary(): String = "Fallback: Kotlin JVM"

    actual fun sha256(input: ByteArray): ByteArray? = null

    actual fun solvePowChunk(
        challengeUtf8: ByteArray,
        difficulty: Int,
        startNonce: Long,
        maxIterations: Int
    ): Long = POW_NOT_IMPLEMENTED

    actual fun loadTagIndex(
        ids: IntArray,
        types: ByteArray,
        counts: IntArray,
        nameOffsets: IntArray,
        nameBytes: ByteArray
    ): Int = 0

    actual fun clearTagIndex() = Unit

    actual fun getTagIndexCount(): Int = 0

    actual fun searchTags(
        queryUtf8: ByteArray,
        typeFilter: Int,
        minCount: Int,
        limit: Int
    ): IntArray = IntArray(0)

    actual fun searchTagsWithScores(
        queryUtf8: ByteArray,
        typeFilter: Int,
        minCount: Int,
        limit: Int
    ): IntArray = IntArray(0)

    actual fun loadGalleryCorpus(
        corpusId: Int,
        ids: IntArray,
        scores: IntArray,
        offsets: IntArray,
        utf8Data: ByteArray
    ): Int = 0

    actual fun searchGalleryCorpus(
        corpusId: Int,
        queryUtf8: ByteArray,
        limit: Int
    ): IntArray = IntArray(0)

    actual fun clearGalleryCorpus(corpusId: Int) = Unit

    actual fun listDownloadRootDirs(rootPathUtf8: ByteArray): ByteArray? = null

    actual fun scanGalleryDirsBatch(
        pathsConcatUtf8: ByteArray,
        pathOffsets: IntArray,
        batchCount: Int,
        probeHeaders: Boolean
    ): ByteArray? = null

    actual fun probeImageFile(
        pathUtf8: ByteArray,
        verifyTail: Boolean
    ): IntArray? = null

    actual fun probeImageBuffer(
        buf: ByteArray,
        len: Int
    ): IntArray? = null

    actual fun analyzePixelBufferCrop(
        pixels: ByteArray,
        width: Int,
        height: Int,
        stride: Int,
        bitmapFormat: Int,
        alphaFlags: Int
    ): IntArray? = null

    actual fun lz4CompressBound(inputSize: Int): Int =
        if (inputSize < 0 || inputSize > 67_108_864) 0 else inputSize + (inputSize / 255) + 16

    actual fun setLz4PresetDict(dict: ByteArray?): Boolean = false

    actual fun lz4Compress(
        input: ByteArray,
        usePresetDict: Boolean
    ): ByteArray? = null

    actual fun lz4Decompress(
        compressed: ByteArray,
        originalLen: Int,
        srcOffset: Int,
        srcLen: Int,
        usePresetDict: Boolean
    ): ByteArray? = null

    actual fun recommendSimilarInCorpus(
        corpusId: Int,
        anchorGalleryId: Int,
        fieldsConcatUtf8: ByteArray?,
        fieldOffsets: IntArray?,
        maxSeries: Int,
        maxSimilar: Int
    ): IntArray? = null

    actual fun computeEntityHistogram(
        corpusId: Int,
        fieldIdx: Int,
        topK: Int,
        mergeNameSwaps: Boolean
    ): ByteArray? = null
}
