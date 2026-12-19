package com.kana.meta.data.auth

import com.kana.meta.data.nativebridge.PascalEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

class PascalPoWSolver(
    private val fallback: PoWSolver = DefaultPoWSolver()
) : PoWSolver {
    override suspend fun solve(challenge: String, difficulty: Int): PowSolveResult {
        if (difficulty <= 0) return PowSolveResult.Solved(challenge, "0")
        if (difficulty > 256 || challenge.isBlank()) {
            return PowSolveResult.RequiresImplementation(
                difficulty = difficulty,
                reason = "Unsupported PoW difficulty $difficulty"
            )
        }
        if (!PascalEngine.isAvailable) {
            return fallback.solve(challenge, difficulty)
        }
        return withContext(Dispatchers.Default) {
            val prefixBytes = challenge.encodeToByteArray()
            var start = 0L
            val chunkSize = 100_000
            while (start < Long.MAX_VALUE - chunkSize) {
                currentCoroutineContext().ensureActive()
                val found = PascalEngine.solvePowChunk(prefixBytes, difficulty, start, chunkSize)
                if (found >= 0L) {
                    return@withContext PowSolveResult.Solved(challenge, found.toString())
                }
                if (found == -1L) {
                    return@withContext fallback.solve(challenge, difficulty)
                }
                start += chunkSize.toLong()
            }
            fallback.solve(challenge, difficulty)
        }
    }
}
