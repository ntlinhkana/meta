package com.kana.meta.data.auth

import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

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
            val challengeBytes = challenge.toByteArray(Charsets.UTF_8)
            val digest = MessageDigest.getInstance("SHA-256")
            val hashBuffer = ByteArray(SHA256_BYTE_LENGTH)
            val nonceBuffer = ByteArray(MAX_LONG_ASCII_LENGTH)
            var nonce = 0L
            while (true) {
                if ((nonce and CANCEL_CHECK_MASK) == 0L) {
                    currentCoroutineContext().ensureActive()
                }
                val startIndex = writeAsciiLong(nonce, nonceBuffer)
                digest.update(challengeBytes)
                digest.update(nonceBuffer, startIndex, MAX_LONG_ASCII_LENGTH - startIndex)
                digest.digest(hashBuffer, 0, SHA256_BYTE_LENGTH)
                if (hasLeadingZeroBits(hashBuffer, difficulty)) {
                    return@withContext PowSolveResult.Solved(
                        challenge = challenge,
                        nonce = nonce.toString()
                    )
                }
                nonce++
            }
            @Suppress("UNREACHABLE_CODE")
            PowSolveResult.RequiresImplementation(difficulty, "PoW search terminated.")
        }
    }

    companion object {
        private const val SHA256_BYTE_LENGTH = 32
        private const val MAX_SHA256_BITS = 256
        private const val MAX_LONG_ASCII_LENGTH = 20
        private const val CANCEL_CHECK_MASK = 0xFFFL

        internal fun hasLeadingZeroBits(bytes: ByteArray, difficulty: Int): Boolean {
            val fullBytes = difficulty / 8
            val remainingBits = difficulty % 8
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