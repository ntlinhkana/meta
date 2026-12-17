package com.kana.meta.data.nativebridge

expect object PascalEngine {
    val POW_NOT_IMPLEMENTED: Long
    val POW_CHUNK_EXHAUSTED: Long

    val isAvailable: Boolean

    fun engineInfo(): String

    fun diagnosticSummary(): String

    fun sha256(input: ByteArray): ByteArray?

    fun solvePowChunk(
        challengeUtf8: ByteArray,
        difficulty: Int,
        startNonce: Long,
        maxIterations: Int
    ): Long

    fun loadTagIndex(
        ids: IntArray,
        types: ByteArray,
        counts: IntArray,
        nameOffsets: IntArray,
        nameBytes: ByteArray
    ): Int

    fun clearTagIndex()

    fun getTagIndexCount(): Int

    fun searchTags(
        queryUtf8: ByteArray,
        typeFilter: Int,
        minCount: Int,
        limit: Int
    ): IntArray

    fun searchTagsWithScores(
        queryUtf8: ByteArray,
        typeFilter: Int,
        minCount: Int,
        limit: Int
    ): IntArray

    fun loadGalleryCorpus(
        corpusId: Int,
        ids: IntArray,
        scores: IntArray,
        offsets: IntArray,
        utf8Data: ByteArray
    ): Int

    fun searchGalleryCorpus(
        corpusId: Int,
        queryUtf8: ByteArray,
        limit: Int
    ): IntArray

    fun clearGalleryCorpus(corpusId: Int)

    fun listDownloadRootDirs(rootPathUtf8: ByteArray): ByteArray?

    fun scanGalleryDirsBatch(
        pathsConcatUtf8: ByteArray,
        pathOffsets: IntArray,
        batchCount: Int = (pathOffsets.size - 1).coerceAtLeast(0),
        probeHeaders: Boolean = false
    ): ByteArray?

    fun probeImageFile(
        pathUtf8: ByteArray,
        verifyTail: Boolean = false
    ): IntArray?

    fun probeImageBuffer(
        buf: ByteArray,
        len: Int = buf.size
    ): IntArray?

    fun analyzePixelBufferCrop(
        pixels: ByteArray,
        width: Int,
        height: Int,
        stride: Int = width * 4,
        bitmapFormat: Int = 1,
        alphaFlags: Int = 0
    ): IntArray?

    fun lz4CompressBound(inputSize: Int): Int

    fun setLz4PresetDict(dict: ByteArray?): Boolean

    fun lz4Compress(
        input: ByteArray,
        usePresetDict: Boolean = false
    ): ByteArray?

    fun lz4Decompress(
        compressed: ByteArray,
        originalLen: Int,
        srcOffset: Int = 0,
        srcLen: Int = compressed.size - srcOffset,
        usePresetDict: Boolean = false
    ): ByteArray?

    fun recommendSimilarInCorpus(
        corpusId: Int,
        anchorGalleryId: Int,
        fieldsConcatUtf8: ByteArray?,
        fieldOffsets: IntArray?,
        maxSeries: Int,
        maxSimilar: Int
    ): IntArray?

    fun computeEntityHistogram(
        corpusId: Int,
        fieldIdx: Int,
        topK: Int,
        mergeNameSwaps: Boolean = true
    ): ByteArray?
}
