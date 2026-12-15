package com.kana.meta.data.nativebridge

actual object PascalEngine {
    actual val isAvailable: Boolean = false
    actual val loadError: String? = null

    actual fun engineInfo(): String = "JVM Pure-Kotlin Engine"

    actual fun sha256(input: ByteArray): ByteArray? = null

    actual fun solvePowChunk(
        prefixUtf8: ByteArray,
        difficulty: Int,
        startNonce: Long,
        maxIterations: Int
    ): Long = -1L

    actual fun loadTagIndex(
        ids: IntArray,
        types: ByteArray,
        counts: IntArray,
        nameOffsets: IntArray,
        nameBytes: ByteArray
    ): Int = 0

    actual fun getTagIndexCount(): Int = 0

    actual fun searchTags(
        queryUtf8: ByteArray,
        typeFilter: Int,
        minCount: Int,
        limit: Int
    ): IntArray = IntArray(0)

    actual fun clearTagIndex() {
    }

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

    actual fun clearGalleryCorpus(corpusId: Int) {
    }

    actual fun listDownloadRootDirs(rootPathUtf8: ByteArray): ByteArray? = null

    actual fun scanGalleryDirsBatch(pathsConcatUtf8: ByteArray, pathOffsets: IntArray): ByteArray? = null
}
