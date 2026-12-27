package com.kana.meta.data.root

import android.content.Context
import android.os.ParcelFileDescriptor
import android.os.Process
import android.system.Os
import android.system.OsConstants
import androidx.annotation.Keep
import com.kana.meta.BuildConfig
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

@Keep
class ShizukuUserService : IRootShellService.Stub {

    @Suppress("unused")
    constructor() : super()

    @Suppress("unused", "UNUSED_PARAMETER")
    constructor(context: Context) : super()

    override fun pingUid(): Int {
        return Process.myUid()
    }

    override fun compilePackage(packageName: String?, mode: String?): Int {
        val pkg = packageName?.trim().orEmpty()
        val m = mode?.trim().orEmpty()
        if (pkg != BuildConfig.APPLICATION_ID || !RootCommandPolicy.isValidPackageName(pkg)) {
            return -22
        }
        if (!RootCommandPolicy.isValidArtMode(m)) {
            return -22
        }
        return execAllowlisted(
            cmd = listOf("cmd", "package", "compile", "-m", m, "-f", pkg),
            timeoutSec = 120L
        ).first
    }

    override fun installApkFd(apkFd: ParcelFileDescriptor?, sizeBytes: Long, allowDowngrade: Boolean): Int {
        if (apkFd == null || sizeBytes <= 0L) {
            runCatching { apkFd?.close() }
            return -22
        }
        apkFd.use { pfd ->
            val stat = runCatching { Os.fstat(pfd.fileDescriptor) }.getOrNull() ?: return -9
            if (!OsConstants.S_ISREG(stat.st_mode) || stat.st_size != sizeBytes) {
                return -22
            }

            val createArgs = ArrayList<String>(8).apply {
                add("pm")
                add("install-create")
                add("-r")
                if (allowDowngrade) add("-d")
                add("-S")
                add(sizeBytes.toString())
            }
            val (createRc, createOut) = execAllowlisted(createArgs, timeoutSec = 30L)
            if (createRc != 0) return if (createRc > 0) -createRc else createRc
            val sessionMatch = Regex("\\[(\\d+)\\]").find(createOut) ?: return -5
            val sessionId = sessionMatch.groupValues[1]

            val writeProc = runCatching {
                ProcessBuilder(
                    "pm", "install-write", "-S", sizeBytes.toString(), sessionId, "base.apk", "-"
                ).redirectErrorStream(true).start()
            }.getOrNull() ?: run {
                execAllowlisted(listOf("pm", "install-abandon", sessionId), timeoutSec = 10L)
                return -5
            }

            val drainThread = Thread({
                runCatching {
                    writeProc.inputStream.use { inp ->
                        val sink = ByteArray(4096)
                        while (inp.read(sink) >= 0) {
                            /* Drain pm stdout/stderr concurrently so pipe buffer never blocks install-write */
                        }
                    }
                }
            }, "meta-shizuku-pm-drain").apply {
                isDaemon = true
                start()
            }

            val streamedOk = runCatching {
                ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(pfd.fileDescriptor)).use { input ->
                    writeProc.outputStream.use { output ->
                        input.copyTo(output, bufferSize = 65536)
                        output.flush()
                    }
                }
                val finished = writeProc.waitFor(90L, TimeUnit.SECONDS)
                if (!finished) {
                    writeProc.destroyForcibly()
                    false
                } else {
                    writeProc.exitValue() == 0
                }
            }.getOrDefault(false)
            runCatching { drainThread.join(1_000L) }

            if (!streamedOk) {
                execAllowlisted(listOf("pm", "install-abandon", sessionId), timeoutSec = 10L)
                return -5
            }

            val (commitRc, commitOut) = execAllowlisted(
                cmd = listOf("pm", "install-commit", sessionId),
                timeoutSec = 120L
            )
            return if (commitRc == 0 && commitOut.contains("Success", ignoreCase = true)) {
                0
            } else {
                execAllowlisted(listOf("pm", "install-abandon", sessionId), timeoutSec = 10L)
                if (commitRc != 0) -kotlin.math.abs(commitRc) else -5
            }
        }
    }

    override fun setDozeWhitelist(packageName: String?, exempt: Boolean): Int {
        val pkg = packageName?.trim().orEmpty()
        if (pkg != BuildConfig.APPLICATION_ID || !RootCommandPolicy.isValidPackageName(pkg)) {
            return -22
        }
        val op = if (exempt) "+$pkg" else "-$pkg"
        return execAllowlisted(
            cmd = listOf("dumpsys", "deviceidle", "whitelist", op),
            timeoutSec = 15L
        ).first
    }

    override fun setRunAnyInBackground(packageName: String?, allow: Boolean): Int {
        val pkg = packageName?.trim().orEmpty()
        if (pkg != BuildConfig.APPLICATION_ID || !RootCommandPolicy.isValidPackageName(pkg)) {
            return -22
        }
        val mode = if (allow) "allow" else "default"
        return execAllowlisted(
            cmd = listOf("cmd", "appops", "set", pkg, "RUN_ANY_IN_BACKGROUND", mode),
            timeoutSec = 15L
        ).first
    }

    override fun getRefreshRateSettings(): String {
        val (_, minOut) = execAllowlisted(listOf("settings", "get", "system", "min_refresh_rate"), 8L)
        val (_, peakOut) = execAllowlisted(listOf("settings", "get", "system", "peak_refresh_rate"), 8L)
        return "${minOut.trim()}|${peakOut.trim()}"
    }

    override fun setRefreshRateSettings(minHz: String?, peakHz: String?): Int {
        val minVal = minHz?.trim().orEmpty()
        val peakVal = peakHz?.trim().orEmpty()
        if (!RootCommandPolicy.isValidRefreshRateToken(minVal) ||
            !RootCommandPolicy.isValidRefreshRateToken(peakVal)
        ) {
            return -22
        }
        val rc1 = applySystemSetting("min_refresh_rate", minVal)
        val rc2 = applySystemSetting("peak_refresh_rate", peakVal)
        return if (rc1 == 0 && rc2 == 0) 0 else -5
    }

    override fun destroy() {
        exitProcess(0)
    }

    private fun applySystemSetting(key: String, value: String): Int {
        val cmd = if (value == "null" || value == "delete") {
            listOf("settings", "delete", "system", key)
        } else {
            listOf("settings", "put", "system", key, value)
        }
        return execAllowlisted(cmd, timeoutSec = 8L).first
    }

    private fun execAllowlisted(cmd: List<String>, timeoutSec: Long): Pair<Int, String> {
        return runCatching {
            val proc = ProcessBuilder(cmd)
                .redirectErrorStream(true)
                .start()
            proc.outputStream.close()
            val out = proc.inputStream.bufferedReader().use { it.readText() }
            val finished = proc.waitFor(timeoutSec, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                -110 to ""
            } else {
                proc.exitValue() to out
            }
        }.getOrElse { -5 to (it.message ?: "") }
    }
}
