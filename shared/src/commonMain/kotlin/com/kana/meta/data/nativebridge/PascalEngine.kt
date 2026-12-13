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
}
