package com.kana.meta.data.nativebridge

expect object PascalEngine {
    val isAvailable: Boolean
    val loadError: String?
    fun engineInfo(): String
    fun sha256(input: ByteArray): ByteArray?
    fun solvePowChunk(
        prefixUtf8: ByteArray,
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
    fun getTagIndexCount(): Int
    fun searchTags(
        queryUtf8: ByteArray,
        typeFilter: Int,
        minCount: Int,
        limit: Int
    ): IntArray
    fun clearTagIndex()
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
    fun scanGalleryDirsBatch(pathsConcatUtf8: ByteArray, pathOffsets: IntArray): ByteArray?
}
