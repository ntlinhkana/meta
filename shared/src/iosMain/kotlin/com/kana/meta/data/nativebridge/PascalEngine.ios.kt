package com.kana.meta.data.nativebridge

actual object PascalEngine {
    actual val isAvailable: Boolean = false
    actual val loadError: String? = null

    actual fun engineInfo(): String = "Active: Kotlin/Native ARM64 + Apple CommonCrypto"

    actual fun sha256(input: ByteArray): ByteArray? = null

    actual fun solvePowChunk(
        prefixUtf8: ByteArray,
        difficulty: Int,
        startNonce: Long,
        iterations: Long
    ): Long = -1L

    actual fun loadTagIndex(
        ids: IntArray,
        types: ByteArray,
        counts: IntArray,
        nameOffsets: IntArray,
        nameBytes: ByteArray
    ): Int = 0

    actual fun searchTags(
        queryUtf8: ByteArray,
        typeFilter: Int,
        minCount: Int,
        limit: Int
    ): IntArray = IntArray(0)

    actual fun clearTagIndex() {
    }
}
