package com.kana.meta.data.auth

import com.kana.meta.platform.PlatformCpu
import com.kana.meta.platform.PlatformCrypto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile

sealed interface PowSolveResult {
    data class Solved(val challenge: String, val nonce: String) : PowSolveResult
    data class RequiresImplementation(val difficulty: Int, val reason: String) : PowSolveResult
}

interface PoWSolver {
    suspend fun solve(challenge: String, difficulty: Int): PowSolveResult
}

class DefaultPoWSolver : PoWSolver {

    override suspend fun solve(challenge: String, difficulty: Int): PowSolveResult {
        if (difficulty <= 0) {
            return PowSolveResult.Solved("", "")
        }
        if (challenge.isBlank() || difficulty > MAX_SHA256_BITS) {
            return PowSolveResult.RequiresImplementation(
                difficulty = difficulty,
                reason = "Invalid PoW challenge parameters."
            )
        }
        return withContext(Dispatchers.Default) {
            val challengeBytes = challenge.encodeToByteArray()
            val workerCount = PlatformCpu.coreCount.coerceIn(1, MAX_WORKERS)
            if (workerCount == 1 || difficulty <= 12) {
                val found = solveRange(challengeBytes, difficulty, startNonce = 0L, step = 1L) { false }
                if (found >= 0L) {
                    return@withContext PowSolveResult.Solved(challenge, found.toString())
                }
                return@withContext PowSolveResult.RequiresImplementation(difficulty, "PoW search terminated.")
            }

            var winnerNonce = -1L
            val foundFlag = FoundSignal()
            coroutineScope {
                val jobs = (0 until workerCount).map { workerIdx ->
                    async(Dispatchers.Default) {
                        val res = solveRange(
                            challengeBytes = challengeBytes,
                            difficulty = difficulty,
                            startNonce = workerIdx.toLong(),
                            step = workerCount.toLong(),
                            isSolvedElsewhere = { foundFlag.found }
                        )
                        if (res >= 0L) {
                            foundFlag.found = true
                        }
                        res
                    }
                }
                val results = jobs.awaitAll()
                winnerNonce = results.filter { it >= 0L }.minOrNull() ?: -1L
            }
            if (winnerNonce >= 0L) {
                PowSolveResult.Solved(challenge, winnerNonce.toString())
            } else {
                PowSolveResult.RequiresImplementation(difficulty, "PoW search terminated.")
            }
        }
    }

    private class FoundSignal {
        @Volatile
        var found: Boolean = false
    }

    private suspend fun solveRange(
        challengeBytes: ByteArray,
        difficulty: Int,
        startNonce: Long,
        step: Long,
        isSolvedElsewhere: () -> Boolean
    ): Long {
        val fullBytes = difficulty / 8
        val remainingBits = difficulty % 8
        val remMask = if (remainingBits > 0) (0xFF shl (8 - remainingBits)) and 0xFF else 0
        val prefixLen = challengeBytes.size
        val nonceScratch = ByteArray(MAX_LONG_ASCII_LENGTH)
        val combinedByLen = Array(MAX_LONG_ASCII_LENGTH + 1) { len ->
            ByteArray(prefixLen + len).also { arr ->
                challengeBytes.copyInto(arr, 0, 0, prefixLen)
            }
        }
        var nonce = startNonce
        var iterations = 0L
        while (true) {
            if ((iterations and CANCEL_CHECK_MASK) == 0L) {
                if (isSolvedElsewhere()) return -1L
                currentCoroutineContext().ensureActive()
            }
            val startIdx = writeAsciiLong(nonce, nonceScratch)
            val nonceLen = MAX_LONG_ASCII_LENGTH - startIdx
            val input = combinedByLen[nonceLen]
            nonceScratch.copyInto(input, prefixLen, startIdx, MAX_LONG_ASCII_LENGTH)
            val hash = PlatformCrypto.sha256(input)
            if (hasLeadingZeroBitsFast(hash, fullBytes, remMask)) {
                return nonce
            }
            nonce += step
            iterations++
        }
    }

    companion object {
        private const val MAX_SHA256_BITS = 256
        private const val MAX_LONG_ASCII_LENGTH = 20
        private const val CANCEL_CHECK_MASK = 0xFFFL
        private const val MAX_WORKERS = 4

        internal fun hasLeadingZeroBits(bytes: ByteArray, difficulty: Int): Boolean {
            val fullBytes = difficulty / 8
            val remainingBits = difficulty % 8
            if (fullBytes > bytes.size) return false
            val remMask = if (remainingBits > 0) (0xFF shl (8 - remainingBits)) and 0xFF else 0
            return hasLeadingZeroBitsFast(bytes, fullBytes, remMask)
        }

        private fun hasLeadingZeroBitsFast(bytes: ByteArray, fullBytes: Int, remMask: Int): Boolean {
            for (index in 0 until fullBytes) {
                if (bytes[index].toInt() != 0) return false
            }
            if (remMask != 0 && fullBytes < bytes.size) {
                if ((bytes[fullBytes].toInt() and remMask) != 0) return false
            }
            return true
        }

        private fun writeAsciiLong(value: Long, buffer: ByteArray): Int {
            if (value == 0L) {
                buffer[buffer.lastIndex] = '0'.code.toByte()
                return buffer.lastIndex
            }
            var remaining = value
            var index = buffer.size
            while (remaining > 0L) {
                index--
                buffer[index] = ('0'.code + (remaining % 10L).toInt()).toByte()
                remaining /= 10L
            }
            return index
        }
    }
}
