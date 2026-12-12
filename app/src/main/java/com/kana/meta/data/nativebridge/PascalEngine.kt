package com.kana.meta.data.nativebridge

import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

object PascalEngine {
    const val POW_NOT_IMPLEMENTED: Long = -1L
    const val POW_CHUNK_EXHAUSTED: Long = -2L

    internal val indexLock = ReentrantReadWriteLock()

    val isAvailable: Boolean
    val loadError: String?

    init {
        var loaded = false
        var errorMessage: String? = null
        try {
            System.loadLibrary("meta_pascal")
            loaded = true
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
        return runCatching { nativeGetEngineInfo() }.getOrElse { "Fallback: Kotlin JVM" }
    }

    fun diagnosticSummary(): String {
        if (!isAvailable) {
            return "Fallback: Kotlin JVM"
        }
        return runCatching { "Active: ${nativeGetEngineInfo()}" }.getOrElse { "Fallback: Kotlin JVM" }
    }

    fun sha256(input: ByteArray): ByteArray? {
        if (!isAvailable) {
            return null
        }
        return runCatching { nativeSha256(input) }.getOrNull()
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
        return runCatching {
            nativeSolvePowChunk(challengeUtf8, difficulty, startNonce, maxIterations)
        }.getOrElse { POW_NOT_IMPLEMENTED }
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
            runCatching {
                nativeLoadTagIndex(ids, types, counts, nameOffsets, nameBytes)
            }.getOrDefault(0)
        }
    }

    fun clearTagIndex() {
        if (!isAvailable) {
            return
        }
        indexLock.write {
            runCatching { nativeClearTagIndex() }
        }
    }

    fun getTagIndexCount(): Int {
        if (!isAvailable) {
            return 0
        }
        return indexLock.read {
            runCatching { nativeGetTagIndexCount() }.getOrDefault(0)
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
            runCatching {
                nativeSearchTags(queryUtf8, typeFilter, minCount, limit)
            }.getOrElse { IntArray(0) }
        }
    }

    @JvmStatic
    external fun nativeGetEngineInfo(): String

    @JvmStatic
    external fun nativeSha256(input: ByteArray): ByteArray

    @JvmStatic
    external fun nativeSolvePowChunk(
        challengeUtf8: ByteArray,
        difficulty: Int,
        startNonce: Long,
        maxIterations: Int
    ): Long

    @JvmStatic
    external fun nativeLoadTagIndex(
        ids: IntArray,
        types: ByteArray,
        counts: IntArray,
        nameOffsets: IntArray,
        nameBytes: ByteArray
    ): Int

    @JvmStatic
    external fun nativeClearTagIndex()

    @JvmStatic
    external fun nativeGetTagIndexCount(): Int

    @JvmStatic
    external fun nativeSearchTags(
        queryUtf8: ByteArray,
        typeFilter: Int,
        minCount: Int,
        limit: Int
    ): IntArray
}
