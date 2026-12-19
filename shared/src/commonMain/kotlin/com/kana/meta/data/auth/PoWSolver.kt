package com.kana.meta.data.auth

import com.kana.meta.platform.PlatformCpu
import com.kana.meta.platform.PlatformCrypto
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.withLock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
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
        val challengeBytes = challenge.encodeToByteArray()
        val workers = if (difficulty >= PARALLEL_DIFFICULTY_THRESHOLD) {
            resolveParallelWorkerCount(PlatformCpu.coreCount)
        } else {
            1
        }
        return withContext(Dispatchers.Default) {
            if (workers <= 1) {
                val found = solveSingleThread(challengeBytes, difficulty)
                if (found >= 0L) {
                    PowSolveResult.Solved(challenge, found.toString())
                } else {
                    PowSolveResult.RequiresImplementation(difficulty, "PoW search exhausted.")
                }
            } else {
                solveParallel(challenge, challengeBytes, difficulty, workers)
            }
        }
    }

    private suspend fun solveSingleThread(challengeBytes: ByteArray, difficulty: Int): Long {
        val fullBytes = difficulty ushr 3
        val remBits = difficulty and 7
        val remMask = if (remBits == 0) 0 else (0xFF shl (8 - remBits)) and 0xFF
        val challengeLen = challengeBytes.size
        val scratch = ByteArray(challengeLen + MAX_LONG_ASCII_LENGTH)
        challengeBytes.copyInto(scratch, 0, 0, challengeLen)

        var nonce = 0L
        var nonceLen = writeAsciiLongAt(0L, scratch, challengeLen)
        while (true) {
            if ((nonce and CANCEL_CHECK_MASK) == 0L) {
                currentCoroutineContext().ensureActive()
            }
            val input = scratch.copyOf(challengeLen + nonceLen)
            val hash = PlatformCrypto.sha256(input)
            if (hasLeadingZeroBitsFast(hash, fullBytes, remMask)) {
                return nonce
            }
            if (nonce == Long.MAX_VALUE) return -1L
            nonce++
            nonceLen = incrementAsciiInPlace(scratch, challengeLen, nonceLen)
        }
    }

    private suspend fun solveParallel(
        challenge: String,
        challengeBytes: ByteArray,
        difficulty: Int,
        workerCount: Int
    ): PowSolveResult = coroutineScope {
        val fullBytes = difficulty ushr 3
        val remBits = difficulty and 7
        val remMask = if (remBits == 0) 0 else (0xFF shl (8 - remBits)) and 0xFF
        val challengeLen = challengeBytes.size
        val stateLock = PlatformLock()
        var nextStart = 0L
        var solved = false
        var remainingWorkers = workerCount
        val winner = CompletableDeferred<PowSolveResult>()
        val jobs = ArrayList<Job>(workerCount)

        repeat(workerCount) {
            jobs.add(
                launch(Dispatchers.Default) {
                    try {
                        val scratch = ByteArray(challengeLen + MAX_LONG_ASCII_LENGTH)
                        challengeBytes.copyInto(scratch, 0, 0, challengeLen)
                        while (true) {
                            val start = stateLock.withLock {
                                if (solved) -1L else {
                                    val cur = nextStart
                                    if (cur < 0L) -1L else {
                                        nextStart = if (cur > Long.MAX_VALUE - PARALLEL_CHUNK_SIZE) {
                                            -1L
                                        } else {
                                            cur + PARALLEL_CHUNK_SIZE
                                        }
                                        cur
                                    }
                                }
                            }
                            if (start < 0L) break
                            val endExclusive = if (start > Long.MAX_VALUE - PARALLEL_CHUNK_SIZE) {
                                Long.MAX_VALUE
                            } else {
                                start + PARALLEL_CHUNK_SIZE
                            }
                            var nonce = start
                            var nonceLen = writeAsciiLongAt(nonce, scratch, challengeLen)
                            while (nonce < endExclusive) {
                                if ((nonce and CANCEL_CHECK_MASK) == 0L) {
                                    if (stateLock.withLock { solved }) return@launch
                                    currentCoroutineContext().ensureActive()
                                }
                                val input = scratch.copyOf(challengeLen + nonceLen)
                                val hash = PlatformCrypto.sha256(input)
                                if (hasLeadingZeroBitsFast(hash, fullBytes, remMask)) {
                                    val won = stateLock.withLock {
                                        if (!solved) {
                                            solved = true
                                            true
                                        } else {
                                            false
                                        }
                                    }
                                    if (won) {
                                        winner.complete(PowSolveResult.Solved(challenge, nonce.toString()))
                                    }
                                    return@launch
                                }
                                nonce++
                                if (nonce < endExclusive) {
                                    nonceLen = incrementAsciiInPlace(scratch, challengeLen, nonceLen)
                                }
                            }
                        }
                    } finally {
                        val exhaustedAll = stateLock.withLock {
                            remainingWorkers -= 1
                            remainingWorkers <= 0 && !solved
                        }
                        if (exhaustedAll) {
                            winner.complete(PowSolveResult.RequiresImplementation(difficulty, "PoW search exhausted."))
                        }
                    }
                }
            )
        }

        val result = winner.await()
        for (job in jobs) {
            job.cancel()
        }
        result
    }

    companion object {
        private const val MAX_SHA256_BITS = 256
        private const val MAX_LONG_ASCII_LENGTH = 20
        private const val CANCEL_CHECK_MASK = 0xFFFL
        private const val PARALLEL_DIFFICULTY_THRESHOLD = 14
        private const val PARALLEL_CHUNK_SIZE = 32_768L
        private const val MAX_WORKERS = 4

        internal fun resolveParallelWorkerCount(availableCores: Int = PlatformCpu.coreCount): Int {
            if (availableCores <= 1) return 1
            return (availableCores - 1).coerceIn(1, MAX_WORKERS)
        }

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

        internal fun writeAsciiLongAt(value: Long, buffer: ByteArray, offset: Int): Int {
            if (value == 0L) {
                buffer[offset] = '0'.code.toByte()
                return 1
            }
            var remaining = value
            var len = 0
            while (remaining > 0L) {
                val q = remaining / 10L
                val r = (remaining - q * 10L).toInt()
                buffer[offset + len] = ('0'.code + r).toByte()
                len++
                remaining = q
            }
            var lo = offset
            var hi = offset + len - 1
            while (lo < hi) {
                val tmp = buffer[lo]
                buffer[lo] = buffer[hi]
                buffer[hi] = tmp
                lo++
                hi--
            }
            return len
        }

        internal fun incrementAsciiInPlace(buffer: ByteArray, offset: Int, currentLen: Int): Int {
            var pos = offset + currentLen - 1
            while (pos >= offset) {
                val b = buffer[pos].toInt()
                if (b < '9'.code) {
                    buffer[pos] = (b + 1).toByte()
                    return currentLen
                }
                buffer[pos] = '0'.code.toByte()
                pos--
            }
            buffer[offset] = '1'.code.toByte()
            buffer[offset + currentLen] = '0'.code.toByte()
            return currentLen + 1
        }
    }
}
