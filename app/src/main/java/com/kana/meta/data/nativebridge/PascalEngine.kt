package com.kana.meta.data.nativebridge

import java.util.concurrent.locks.ReentrantReadWriteLock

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
}
