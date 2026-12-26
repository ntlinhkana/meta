package com.kana.meta.data.root

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

data class ShellCommandOutput(
    val exitCode: Int,
    val stdout: String
)

class RootShellSession {
    private val mutex = Mutex()
    private val reqCounter = AtomicLong(1L)
    private val consecutiveFailures = AtomicInteger(0)
    private val rng = SecureRandom()

    @Volatile
    private var process: Process? = null

    @Volatile
    private var writer: BufferedWriter? = null

    @Volatile
    private var reader: BufferedReader? = null

    @Volatile
    private var stderrDrainThread: Thread? = null

    @Volatile
    private var nextAllowedSpawnAtMs: Long = 0L

    suspend fun probeRootBackend(): RootBackendKind {
        val res = execTokens(listOf("id"), timeoutMs = 8_000L)
        val out = res.getOrNull() ?: return RootBackendKind.NONE
        if (out.exitCode != 0 || !out.stdout.contains("uid=0")) {
            return RootBackendKind.NONE
        }
        val ver = execTokens(listOf("su", "-v"), timeoutMs = 4_000L).getOrNull()?.stdout.orEmpty()
        return when {
            ver.contains("MAGISK", ignoreCase = true) -> RootBackendKind.MAGISK
            ver.contains("KERNELSU", ignoreCase = true) || ver.contains("KSU", ignoreCase = true) -> RootBackendKind.KERNELSU
            ver.contains("APATCH", ignoreCase = true) -> RootBackendKind.APATCH
            else -> RootBackendKind.GENERIC_SU
        }
    }

    suspend fun execTokens(
        tokens: List<String>,
        timeoutMs: Long = DEFAULT_FAST_TIMEOUT_MS
    ): RootOpResult<ShellCommandOutput> {
        val quoted = RootCommandPolicy.buildQuotedCommand(tokens)
            ?: return RootOpResult.Err(-22, "Command rejected by RootCommandPolicy")
        return execValidatedLine(quoted, timeoutMs)
    }

    internal suspend fun execAllowlistedPipeline(
        commandLine: String,
        timeoutMs: Long = DEFAULT_FAST_TIMEOUT_MS
    ): RootOpResult<ShellCommandOutput> {
        if (!RootCommandPolicy.isSafeControlFree(commandLine)) {
            return RootOpResult.Err(-22, "Control characters rejected")
        }
        return execValidatedLine(commandLine, timeoutMs)
    }

    private suspend fun execValidatedLine(
        commandLine: String,
        timeoutMs: Long
    ): RootOpResult<ShellCommandOutput> = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (!ensureSessionStartedLocked()) {
                return@withContext RootOpResult.Err(-13, "Root shell unavailable or denied")
            }
            val w = writer ?: return@withContext RootOpResult.Err(-5, "Root stdin unavailable")
            val r = reader ?: return@withContext RootOpResult.Err(-5, "Root stdout unavailable")
            val activeProc = process
            val reqId = reqCounter.getAndIncrement()
            val nonce = Integer.toHexString(rng.nextInt())
            val sentinel = "__META_RC_${reqId}_${nonce}__:"
            val timedOut = java.util.concurrent.atomic.AtomicBoolean(false)

            val result: ShellCommandOutput? = coroutineScope {
                val watchdog = launch {
                    delay(timeoutMs.coerceAtLeast(500L))
                    timedOut.set(true)
                    runCatching { activeProc?.destroyForcibly() }
                    runCatching { r.close() }
                    runCatching { w.close() }
                }
                val ioDeferred = async {
                    try {
                        w.write(commandLine)
                        w.write("\nprintf '%s%d\\n' '")
                        w.write(sentinel)
                        w.write("' \$?\n")
                        w.flush()

                        val sb = StringBuilder()
                        var exitCode = -1
                        while (true) {
                            val line = r.readLine() ?: return@async null
                            if (line.startsWith(sentinel)) {
                                exitCode = line.substring(sentinel.length).trim().toIntOrNull() ?: -1
                                break
                            }
                            if (sb.length < MAX_OUTPUT_CHARS) {
                                if (sb.isNotEmpty()) sb.append('\n')
                                sb.append(line)
                            }
                        }
                        ShellCommandOutput(exitCode = exitCode, stdout = sb.toString())
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                }
                try {
                    val out = ioDeferred.await()
                    if (timedOut.get()) null else out
                } finally {
                    watchdog.cancel()
                }
            }

            if (result == null) {
                destroySessionLocked()
                recordFailureBackoff()
                RootOpResult.Err(-110, "Root command timed out or stream broken")
            } else {
                consecutiveFailures.set(0)
                nextAllowedSpawnAtMs = 0L
                RootOpResult.Ok(result)
            }
        }
    }

    suspend fun close() {
        mutex.withLock {
            withContext(Dispatchers.IO) {
                destroySessionLocked()
            }
        }
    }

    private suspend fun ensureSessionStartedLocked(): Boolean {
        val current = process
        if (current != null && isProcessAlive(current) && writer != null && reader != null) {
            return true
        }
        destroySessionLocked()

        val now = System.currentTimeMillis()
        if (now < nextAllowedSpawnAtMs) {
            val waitMs = (nextAllowedSpawnAtMs - now).coerceAtMost(4_000L)
            delay(waitMs)
        }

        val spawned = runCatching {
            val proc = ProcessBuilder("su")
                .redirectErrorStream(false)
                .start()
            val errStream = proc.errorStream
            val errThread = Thread({
                runCatching {
                    val buf = ByteArray(1024)
                    while (errStream.read(buf) >= 0) {
                        /* Drain stderr continuously so su never deadlocks on full pipe */
                    }
                }
            }, "meta-root-su-stderr").apply {
                isDaemon = true
                start()
            }
            process = proc
            stderrDrainThread = errThread
            writer = BufferedWriter(OutputStreamWriter(proc.outputStream, Charsets.UTF_8))
            reader = BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8))
            true
        }.getOrDefault(false)

        if (!spawned) {
            destroySessionLocked()
            recordFailureBackoff()
        }
        return spawned
    }

    private fun recordFailureBackoff() {
        val fails = consecutiveFailures.incrementAndGet().coerceAtMost(6)
        val backoffMs = (250L shl (fails - 1)).coerceAtMost(8_000L)
        nextAllowedSpawnAtMs = System.currentTimeMillis() + backoffMs
    }

    private fun isProcessAlive(proc: Process): Boolean {
        return runCatching {
            proc.exitValue()
            false
        }.getOrDefault(true)
    }

    private fun destroySessionLocked() {
        runCatching { writer?.write("exit\n"); writer?.flush() }
        runCatching { writer?.close() }
        runCatching { reader?.close() }
        runCatching { process?.destroy() }
        runCatching {
            if (process?.let { isProcessAlive(it) } == true) {
                process?.destroyForcibly()
            }
        }
        writer = null
        reader = null
        process = null
        stderrDrainThread = null
    }

    companion object {
        const val DEFAULT_FAST_TIMEOUT_MS: Long = 10_000L
        const val LONG_OP_TIMEOUT_MS: Long = 120_000L
        private const val MAX_OUTPUT_CHARS: Int = 512 * 1024
    }
}
