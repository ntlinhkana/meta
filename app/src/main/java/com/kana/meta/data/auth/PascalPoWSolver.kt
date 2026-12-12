package com.kana.meta.data.auth

import com.kana.meta.data.nativebridge.PascalEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

class PascalPoWSolver(
    private val fallback: PoWSolver = DefaultPoWSolver(),
    private val isNativeAvailable: () -> Boolean = { PascalEngine.isAvailable },
    private val nativeChunkRunner: (ByteArray, Int, Long, Int) -> Long = { challengeUtf8, difficulty, startNonce, maxIterations ->
        PascalEngine.solvePowChunk(challengeUtf8, difficulty, startNonce, maxIterations)
    },
    private val chunkSize: Int = DEFAULT_CHUNK_SIZE
) : PoWSolver {

    override suspend fun solve(challenge: String, difficulty: Int): PowSolveResult {
        if (difficulty <= 0) {
            return PowSolveResult.Solved("", "")
        }
        if (challenge.isBlank() || difficulty > MAX_SHA256_BITS) {
            return fallback.solve(challenge, difficulty)
        }
        if (!isNativeAvailable()) {
            return fallback.solve(challenge, difficulty)
        }

        val challengeUtf8 = challenge.toByteArray(Charsets.UTF_8)
        val safeChunk = chunkSize.coerceAtLeast(1)
        val nativeNonce = withContext(Dispatchers.Default) {
            var startNonce = 0L
            while (true) {
                currentCoroutineContext().ensureActive()
                val outcome = nativeChunkRunner(challengeUtf8, difficulty, startNonce, safeChunk)
                when {
                    outcome >= 0L -> return@withContext outcome
                    outcome == PascalEngine.POW_CHUNK_EXHAUSTED -> {
                        if (Long.MAX_VALUE - startNonce < safeChunk) {
                            return@withContext PascalEngine.POW_NOT_IMPLEMENTED
                        }
                        startNonce += safeChunk
                    }
                    else -> return@withContext PascalEngine.POW_NOT_IMPLEMENTED
                }
            }
            @Suppress("UNREACHABLE_CODE")
            PascalEngine.POW_NOT_IMPLEMENTED
        }

        if (nativeNonce >= 0L) {
            return PowSolveResult.Solved(
                challenge = challenge,
                nonce = nativeNonce.toString()
            )
        }
        return fallback.solve(challenge, difficulty)
    }

    companion object {
        private const val MAX_SHA256_BITS = 256
        private const val DEFAULT_CHUNK_SIZE = 65_536
    }
}
