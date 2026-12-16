package com.kana.meta.data.nativebridge

import android.graphics.Bitmap
import android.os.Build
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

object PascalEngine {
    const val POW_NOT_IMPLEMENTED: Long = -1L
    const val POW_CHUNK_EXHAUSTED: Long = -2L

    internal val indexLock = ReentrantReadWriteLock()
    internal val galleryLock = ReentrantReadWriteLock()
    internal val lz4DictLock = ReentrantReadWriteLock()

    val isAvailable: Boolean
    val loadError: String?

    init {
        var loaded = false
        var errorMessage: String? = null
        try {
            System.loadLibrary("meta_pascal")
            val info = nativeGetEngineInfo()
            loaded = info.isNotBlank()
            if (!loaded) {
                errorMessage = "Empty native engine info"
            }
        } catch (e: UnsatisfiedLinkError) {
            errorMessage = e.message ?: "UnsatisfiedLinkError"
        } catch (t: Throwable) {
            errorMessage = t.message ?: t::class.java.simpleName
        }
        isAvailable = loaded
        loadError = errorMessage
    }

    fun engineInfo(): String {
        if (!isAvailable) {
            return "Fallback: Kotlin JVM"
        }
        return try {
            nativeGetEngineInfo().ifBlank { "Fallback: Kotlin JVM" }
        } catch (_: UnsatisfiedLinkError) {
            "Fallback: Kotlin JVM"
        } catch (_: Throwable) {
            "Fallback: Kotlin JVM"
        }
    }

    fun diagnosticSummary(): String {
        if (!isAvailable) {
            return "Fallback: Kotlin JVM"
        }
        return try {
            val info = nativeGetEngineInfo()
            if (info.isBlank()) "Fallback: Kotlin JVM" else "Active: $info"
        } catch (_: UnsatisfiedLinkError) {
            "Fallback: Kotlin JVM"
        } catch (_: Throwable) {
            "Fallback: Kotlin JVM"
        }
    }

    fun sha256(input: ByteArray): ByteArray? {
        if (!isAvailable) {
            return null
        }
        return try {
            nativeSha256(input)
        } catch (_: UnsatisfiedLinkError) {
            null
        } catch (_: Throwable) {
            null
        }
    }

    fun solvePowChunk(
        challengeUtf8: ByteArray,
        difficulty: Int,
        startNonce: Long,
        maxIterations: Int
    ): Long {
        if (!isAvailable) {
            return POW_NOT_IMPLEMENTED
        }
        return try {
            nativeSolvePowChunk(challengeUtf8, difficulty, startNonce, maxIterations)
        } catch (_: UnsatisfiedLinkError) {
            POW_NOT_IMPLEMENTED
        } catch (_: Throwable) {
            POW_NOT_IMPLEMENTED
        }
    }

    fun loadTagIndex(
        ids: IntArray,
        types: ByteArray,
        counts: IntArray,
        nameOffsets: IntArray,
        nameBytes: ByteArray
    ): Int {
        if (!isAvailable) {
            return 0
        }
        return indexLock.write {
            try {
                nativeLoadTagIndex(ids, types, counts, nameOffsets, nameBytes)
            } catch (_: UnsatisfiedLinkError) {
                0
            } catch (_: Throwable) {
                0
            }
        }
    }

    fun clearTagIndex() {
        if (!isAvailable) {
            return
        }
        indexLock.write {
            try {
                nativeClearTagIndex()
            } catch (_: UnsatisfiedLinkError) {
            } catch (_: Throwable) {
            }
        }
    }

    fun getTagIndexCount(): Int {
        if (!isAvailable) {
            return 0
        }
        return indexLock.read {
            try {
                nativeGetTagIndexCount()
            } catch (_: UnsatisfiedLinkError) {
                0
            } catch (_: Throwable) {
                0
            }
        }
    }

    fun searchTags(
        queryUtf8: ByteArray,
        typeFilter: Int,
        minCount: Int,
        limit: Int
    ): IntArray {
        if (!isAvailable || queryUtf8.isEmpty() || limit <= 0) {
            return IntArray(0)
        }
        return indexLock.read {
            try {
                nativeSearchTags(queryUtf8, typeFilter, minCount, limit)
            } catch (_: UnsatisfiedLinkError) {
                IntArray(0)
            } catch (_: Throwable) {
                IntArray(0)
            }
        }
    }

    fun searchTagsWithScores(
        queryUtf8: ByteArray,
        typeFilter: Int,
        minCount: Int,
        limit: Int
    ): IntArray {
        if (!isAvailable || queryUtf8.isEmpty() || limit <= 0) {
            return IntArray(0)
        }
        return indexLock.read {
            try {
                nativeSearchTagsWithScores(queryUtf8, typeFilter, minCount, limit)
            } catch (_: UnsatisfiedLinkError) {
                IntArray(0)
            } catch (_: Throwable) {
                IntArray(0)
            }
        }
    }

    fun loadGalleryCorpus(
        corpusId: Int,
        ids: IntArray,
        scores: IntArray,
        offsets: IntArray,
        utf8Data: ByteArray
    ): Int {
        if (!isAvailable) {
            return 0
        }
        return galleryLock.write {
            try {
                nativeLoadGalleryCorpus(corpusId, ids, scores, offsets, utf8Data)
            } catch (_: UnsatisfiedLinkError) {
                0
            } catch (_: Throwable) {
                0
            }
        }
    }

    fun searchGalleryCorpus(
        corpusId: Int,
        queryUtf8: ByteArray,
        limit: Int
    ): IntArray {
        if (!isAvailable || queryUtf8.isEmpty() || limit <= 0) {
            return IntArray(0)
        }
        return galleryLock.read {
            try {
                nativeSearchGalleryCorpus(corpusId, queryUtf8, limit)
            } catch (_: UnsatisfiedLinkError) {
                IntArray(0)
            } catch (_: Throwable) {
                IntArray(0)
            }
        }
    }

    fun clearGalleryCorpus(corpusId: Int) {
        if (!isAvailable) {
            return
        }
        galleryLock.write {
            try {
                nativeClearGalleryCorpus(corpusId)
            } catch (_: UnsatisfiedLinkError) {
            } catch (_: Throwable) {
            }
        }
    }

    fun listDownloadRootDirs(rootPathUtf8: ByteArray): ByteArray? {
        if (!isAvailable || rootPathUtf8.isEmpty()) {
            return null
        }
        return try {
            nativeListDownloadRootDirs(rootPathUtf8)
        } catch (_: UnsatisfiedLinkError) {
            null
        } catch (_: Throwable) {
            null
        }
    }

    fun scanGalleryDirsBatch(
        pathsConcatUtf8: ByteArray,
        pathOffsets: IntArray,
        probeHeaders: Boolean = false
    ): ByteArray? {
        if (!isAvailable || pathsConcatUtf8.isEmpty() || pathOffsets.size < 2) {
            return null
        }
        return try {
            nativeScanGalleryDirsBatch(pathsConcatUtf8, pathOffsets, probeHeaders)
        } catch (_: UnsatisfiedLinkError) {
            null
        } catch (_: Throwable) {
            null
        }
    }

    fun probeImageFile(
        pathUtf8: ByteArray,
        verifyTail: Boolean = false
    ): IntArray? {
        if (!isAvailable || pathUtf8.isEmpty()) {
            return null
        }
        return try {
            nativeProbeImageFile(pathUtf8, verifyTail)
        } catch (_: UnsatisfiedLinkError) {
            null
        } catch (_: Throwable) {
            null
        }
    }

    fun analyzeBitmapCrop(proxyBitmap: Bitmap): IntArray? {
        if (!isAvailable || proxyBitmap.isRecycled) {
            return null
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && proxyBitmap.config == Bitmap.Config.HARDWARE) {
            return null
        }
        return try {
            nativeAnalyzeBitmapCrop(proxyBitmap)
        } catch (_: UnsatisfiedLinkError) {
            null
        } catch (_: Throwable) {
            null
        }
    }

    internal fun setLz4PresetDict(dict: ByteArray): Boolean {
        if (!isAvailable || dict.size < 4) {
            return false
        }
        return lz4DictLock.write {
            try {
                nativeLz4SetPresetDict(dict)
            } catch (_: UnsatisfiedLinkError) {
                false
            } catch (_: Throwable) {
                false
            }
        }
    }

    fun lz4Compress(input: ByteArray, usePresetDict: Boolean = false): ByteArray? {
        if (!isAvailable || input.isEmpty()) {
            return null
        }
        val run: () -> ByteArray? = {
            try {
                nativeLz4Compress(input, usePresetDict)
            } catch (_: UnsatisfiedLinkError) {
                null
            } catch (_: Throwable) {
                null
            }
        }
        return if (usePresetDict) lz4DictLock.read(run) else run()
    }

    fun lz4Decompress(
        compressed: ByteArray,
        originalLen: Int,
        srcOffset: Int = 0,
        srcLen: Int = compressed.size - srcOffset,
        usePresetDict: Boolean = false
    ): ByteArray? {
        if (!isAvailable || originalLen <= 0 || srcOffset < 0 || srcLen <= 0 ||
            srcOffset > compressed.size || srcLen > compressed.size - srcOffset
        ) {
            return null
        }
        val run: () -> ByteArray? = {
            try {
                nativeLz4Decompress(compressed, srcOffset, srcLen, originalLen, usePresetDict)
            } catch (_: UnsatisfiedLinkError) {
                null
            } catch (_: Throwable) {
                null
            }
        }
        return if (usePresetDict) lz4DictLock.read(run) else run()
    }

    fun recommendSimilarInCorpus(
        corpusId: Int,
        anchorGalleryId: Int,
        fieldsConcatUtf8: ByteArray?,
        fieldOffsets: IntArray?,
        maxSeries: Int,
        maxSimilar: Int
    ): IntArray? {
        if (!isAvailable || (maxSeries <= 0 && maxSimilar <= 0)) {
            return null
        }
        return indexLock.read {
            galleryLock.read {
                try {
                    nativeRecommendSimilarInCorpus(
                        corpusId = corpusId,
                        anchorGalleryId = anchorGalleryId,
                        fieldsConcatUtf8 = fieldsConcatUtf8,
                        fieldOffsets = fieldOffsets,
                        maxSeries = maxSeries,
                        maxSimilar = maxSimilar
                    )
                } catch (_: UnsatisfiedLinkError) {
                    null
                } catch (_: Throwable) {
                    null
                }
            }
        }
    }

    fun computeEntityHistogram(
        corpusId: Int,
        fieldIdx: Int,
        topK: Int,
        mergeNameSwaps: Boolean = true
    ): ByteArray? {
        if (!isAvailable || topK <= 0) {
            return null
        }
        return galleryLock.read {
            try {
                nativeComputeEntityHistogram(corpusId, fieldIdx, topK, mergeNameSwaps)
            } catch (_: UnsatisfiedLinkError) {
                null
            } catch (_: Throwable) {
                null
            }
        }
    }

    @JvmStatic
    private external fun nativeGetEngineInfo(): String

    @JvmStatic
    private external fun nativeSha256(input: ByteArray): ByteArray

    @JvmStatic
    private external fun nativeSolvePowChunk(
        challengeUtf8: ByteArray,
        difficulty: Int,
        startNonce: Long,
        maxIterations: Int
    ): Long

    @JvmStatic
    private external fun nativeLoadTagIndex(
        ids: IntArray,
        types: ByteArray,
        counts: IntArray,
        nameOffsets: IntArray,
        nameBytes: ByteArray
    ): Int

    @JvmStatic
    private external fun nativeClearTagIndex()

    @JvmStatic
    private external fun nativeGetTagIndexCount(): Int

    @JvmStatic
    private external fun nativeSearchTags(
        queryUtf8: ByteArray,
        typeFilter: Int,
        minCount: Int,
        limit: Int
    ): IntArray

    @JvmStatic
    private external fun nativeSearchTagsWithScores(
        queryUtf8: ByteArray,
        typeFilter: Int,
        minCount: Int,
        limit: Int
    ): IntArray

    @JvmStatic
    private external fun nativeLoadGalleryCorpus(
        corpusId: Int,
        ids: IntArray,
        scores: IntArray,
        offsets: IntArray,
        utf8Data: ByteArray
    ): Int

    @JvmStatic
    private external fun nativeSearchGalleryCorpus(
        corpusId: Int,
        queryUtf8: ByteArray,
        limit: Int
    ): IntArray

    @JvmStatic
    private external fun nativeClearGalleryCorpus(corpusId: Int)

    @JvmStatic
    private external fun nativeListDownloadRootDirs(rootPathUtf8: ByteArray): ByteArray?

    @JvmStatic
    private external fun nativeScanGalleryDirsBatch(
        pathsConcatUtf8: ByteArray,
        pathOffsets: IntArray,
        probeHeaders: Boolean
    ): ByteArray?

    @JvmStatic
    private external fun nativeProbeImageFile(
        pathUtf8: ByteArray,
        verifyTail: Boolean
    ): IntArray?

    @JvmStatic
    private external fun nativeAnalyzeBitmapCrop(proxyBitmap: Bitmap): IntArray?

    @JvmStatic
    private external fun nativeLz4SetPresetDict(dict: ByteArray): Boolean

    @JvmStatic
    private external fun nativeLz4Compress(src: ByteArray, usePresetDict: Boolean): ByteArray?

    @JvmStatic
    private external fun nativeLz4Decompress(
        src: ByteArray,
        srcOffset: Int,
        srcLen: Int,
        originalLen: Int,
        usePresetDict: Boolean
    ): ByteArray?

    @JvmStatic
    private external fun nativeRecommendSimilarInCorpus(
        corpusId: Int,
        anchorGalleryId: Int,
        fieldsConcatUtf8: ByteArray?,
        fieldOffsets: IntArray?,
        maxSeries: Int,
        maxSimilar: Int
    ): IntArray?

    @JvmStatic
    private external fun nativeComputeEntityHistogram(
        corpusId: Int,
        fieldIdx: Int,
        topK: Int,
        mergeNameSwaps: Boolean
    ): ByteArray?
}
