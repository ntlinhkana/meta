package com.kana.meta.data.auth

sealed interface PowSolveResult {
    data class Solved(
        val challenge: String,
        val nonce: String
    ) : PowSolveResult

    data class RequiresImplementation(
        val difficulty: Int,
        val reason: String
    ) : PowSolveResult
}

interface PoWSolver {
    suspend fun solve(challenge: String, difficulty: Int): PowSolveResult
}

class DefaultPoWSolver : PoWSolver {
    override suspend fun solve(challenge: String, difficulty: Int): PowSolveResult {
        if (difficulty <= 0) {
            return PowSolveResult.Solved(challenge = "", nonce = "")
        }
        return PowSolveResult.RequiresImplementation(
            difficulty = difficulty,
            reason = "Proof-of-work verification (difficulty $difficulty) is not configured yet in DefaultPoWSolver. Use the temporary browser sign-in below or plug in the verified PoW routine."
        )
    }
}
