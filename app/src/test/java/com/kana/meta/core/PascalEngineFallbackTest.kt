package com.kana.meta.core

import com.kana.meta.data.auth.DefaultPoWSolver
import com.kana.meta.data.auth.PascalPoWSolver
import com.kana.meta.data.auth.PowSolveResult
import com.kana.meta.data.nativebridge.PascalEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PascalEngineFallbackTest {

    @Test
    fun pascalEngineReportsSafeFallbackOnPureJvm() {
        assertFalse(PascalEngine.isAvailable)
        assertEquals("Fallback: Kotlin JVM", PascalEngine.engineInfo())
        assertEquals("Fallback: Kotlin JVM", PascalEngine.diagnosticSummary())
        assertNull(PascalEngine.sha256("abc".toByteArray(Charsets.UTF_8)))
        assertEquals(
            PascalEngine.POW_NOT_IMPLEMENTED,
            PascalEngine.solvePowChunk("abc".toByteArray(Charsets.UTF_8), 8, 0L, 1024)
        )
    }

    @Test
    fun pascalPowSolverFallsBackToDefaultSolverWhenNativeUnavailable() = runBlocking {
        val solver = PascalPoWSolver(
            fallback = DefaultPoWSolver(),
            isNativeAvailable = { false }
        )
        val result = solver.solve("meta-fallback-test", 8)
        assertTrue(result is PowSolveResult.Solved)
        val solved = result as PowSolveResult.Solved
        assertEquals("meta-fallback-test", solved.challenge)
        assertTrue(solved.nonce.toLong() >= 0L)
    }

    @Test
    fun pascalPowSolverFallsBackWhenNativeReturnsNotImplementedSentinel() = runBlocking {
        var nativeCalls = 0
        val solver = PascalPoWSolver(
            fallback = DefaultPoWSolver(),
            isNativeAvailable = { true },
            nativeChunkRunner = { _, _, _, _ ->
                nativeCalls++
                PascalEngine.POW_NOT_IMPLEMENTED
            }
        )
        val result = solver.solve("meta-stub-test", 8)
        assertEquals(1, nativeCalls)
        assertTrue(result is PowSolveResult.Solved)
    }

    @Test
    fun pascalPowSolverAdvancesChunksUntilNativeHit() = runBlocking {
        val seenStarts = mutableListOf<Long>()
        val solver = PascalPoWSolver(
            fallback = DefaultPoWSolver(),
            isNativeAvailable = { true },
            nativeChunkRunner = { _, _, startNonce, _ ->
                seenStarts.add(startNonce)
                if (startNonce < 200L) PascalEngine.POW_CHUNK_EXHAUSTED else 242L
            },
            chunkSize = 100
        )
        val result = solver.solve("meta-chunk-test", 17)
        assertEquals(listOf(0L, 100L, 200L), seenStarts)
        assertEquals(PowSolveResult.Solved("meta-chunk-test", "242"), result)
    }

    @Test
    fun pascalPowSolverHandlesZeroDifficultyImmediately() = runBlocking {
        var nativeCalls = 0
        val solver = PascalPoWSolver(
            fallback = DefaultPoWSolver(),
            isNativeAvailable = { true },
            nativeChunkRunner = { _, _, _, _ ->
                nativeCalls++
                PascalEngine.POW_NOT_IMPLEMENTED
            }
        )
        assertEquals(PowSolveResult.Solved("", ""), solver.solve("ignored", 0))
        assertEquals(0, nativeCalls)
    }
}
