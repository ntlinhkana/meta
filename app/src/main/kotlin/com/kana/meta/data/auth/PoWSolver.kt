package com.kana.meta.data.auth

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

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
        val challengeBytes = challenge.toByteArray(Charsets.UTF_8)
        val workers = if (difficulty >= PARALLEL_DIFFICULTY_THRESHOLD) {
            resolveParallelWorkerCount()
        } else {
            1
        }
        return withContext(Dispatchers.Default) {
            if (workers <= 1) {
                val found = solveSingleThread(challengeBytes, difficulty)
                if (found >= 0L) {
                    PowSolveResult.Solved(challenge = challenge, nonce = found.toString())
                } else {
                    PowSolveResult.RequiresImplementation(difficulty, "PoW search exhausted.")
                }
            } else {
                solveParallel(challenge, challengeBytes, difficulty, workers)
            }
        }
    }

    private suspend fun solveSingleThread(challengeBytes: ByteArray, difficulty: Int): Long {
        val digest = MessageDigest.getInstance("SHA-256")
        val hashBuffer = ByteArray(SHA256_BYTE_LENGTH)
        val challengeLen = challengeBytes.size
        val combined = ByteArray(challengeLen + MAX_LONG_ASCII_LENGTH)
        System.arraycopy(challengeBytes, 0, combined, 0, challengeLen)
        val fullBytes = difficulty ushr 3
        val remBits = difficulty and 7
        val remMask = if (remBits == 0) 0 else (0xFF shl (8 - remBits)) and 0xFF

        var nonce = 0L
        var nonceLen = writeAsciiLongAt(0L, combined, challengeLen)
        while (true) {
            if ((nonce and CANCEL_CHECK_MASK) == 0L) {
                currentCoroutineContext().ensureActive()
            }
            digest.update(combined, 0, challengeLen + nonceLen)
            digest.digest(hashBuffer, 0, SHA256_BYTE_LENGTH)
            if (matchesLeadingZeroBitsFast(hashBuffer, fullBytes, remMask)) {
                return nonce
            }
            if (nonce == Long.MAX_VALUE) return -1L
            nonce++
            nonceLen = incrementAsciiInPlace(combined, challengeLen, nonceLen)
        }
    }

    private suspend fun solveParallel(
        challenge: String,
        challengeBytes: ByteArray,
        difficulty: Int,
        workerCount: Int
    ): PowSolveResult = coroutineScope {
        val nextStart = AtomicLong(0L)
        val solvedFlag = AtomicBoolean(false)
        val winner = CompletableDeferred<PowSolveResult>()
        val remaining = AtomicInteger(workerCount)
        val fullBytes = difficulty ushr 3
        val remBits = difficulty and 7
        val remMask = if (remBits == 0) 0 else (0xFF shl (8 - remBits)) and 0xFF
        val jobs = ArrayList<Job>(workerCount)

        repeat(workerCount) {
            jobs.add(
                launch(Dispatchers.Default) {
                    try {
                        val digest = MessageDigest.getInstance("SHA-256")
                        val hashBuffer = ByteArray(SHA256_BYTE_LENGTH)
                        val challengeLen = challengeBytes.size
                        val combined = ByteArray(challengeLen + MAX_LONG_ASCII_LENGTH)
                        System.arraycopy(challengeBytes, 0, combined, 0, challengeLen)

                        while (!solvedFlag.get()) {
                            val start = nextStart.getAndAdd(PARALLEL_CHUNK_SIZE)
                            if (start < 0L) break
                            val endExclusive = if (start > Long.MAX_VALUE - PARALLEL_CHUNK_SIZE) {
                                Long.MAX_VALUE
                            } else {
                                start + PARALLEL_CHUNK_SIZE
                            }
                            var nonce = start
                            var nonceLen = writeAsciiLongAt(nonce, combined, challengeLen)
                            while (nonce < endExclusive) {
                                if ((nonce and CANCEL_CHECK_MASK) == 0L) {
                                    if (solvedFlag.get()) return@launch
                                    currentCoroutineContext().ensureActive()
                                }
                                digest.update(combined, 0, challengeLen + nonceLen)
                                digest.digest(hashBuffer, 0, SHA256_BYTE_LENGTH)
                                if (matchesLeadingZeroBitsFast(hashBuffer, fullBytes, remMask)) {
                                    if (solvedFlag.compareAndSet(false, true)) {
                                        winner.complete(PowSolveResult.Solved(challenge, nonce.toString()))
                                    }
                                    return@launch
                                }
                                nonce++
                                if (nonce < endExclusive) {
                                    nonceLen = incrementAsciiInPlace(combined, challengeLen, nonceLen)
                                }
                            }
                        }
                    } finally {
                        if (remaining.decrementAndGet() == 0) {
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
        private const val SHA256_BYTE_LENGTH = 32
        private const val MAX_SHA256_BITS = 256
        private const val MAX_LONG_ASCII_LENGTH = 20
        private const val CANCEL_CHECK_MASK = 0xFFFL
        private const val PARALLEL_DIFFICULTY_THRESHOLD = 14
        private const val PARALLEL_CHUNK_SIZE = 32_768L
        private const val MAX_PARALLEL_WORKERS = 4

        internal fun resolveParallelWorkerCount(
            availableProcessors: Int = Runtime.getRuntime().availableProcessors()
        ): Int {
            if (availableProcessors <= 1) return 1
            return (availableProcessors - 1).coerceIn(1, MAX_PARALLEL_WORKERS)
        }

        internal fun hasLeadingZeroBits(bytes: ByteArray, difficulty: Int): Boolean {
            val fullBytes = difficulty ushr 3
            val remainingBits = difficulty and 7
            if (fullBytes > bytes.size) {
                return false
            }
            for (index in 0 until fullBytes) {
                if (bytes[index].toInt() != 0) {
                    return false
                }
            }
            if (remainingBits > 0 && fullBytes < bytes.size) {
                val mask = (0xFF shl (8 - remainingBits)) and 0xFF
                if ((bytes[fullBytes].toInt() and mask) != 0) {
                    return false
                }
            }
            return true
        }

        private fun matchesLeadingZeroBitsFast(
            bytes: ByteArray,
            fullBytes: Int,
            remMask: Int
        ): Boolean {
            if (fullBytes > 0 && bytes[0].toInt() != 0) {
                return false
            }
            for (index in 1 until fullBytes) {
                if (bytes[index].toInt() != 0) {
                    return false
                }
            }
            if (remMask != 0 && (bytes[fullBytes].toInt() and remMask) != 0) {
                return false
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