package com.kana.meta.data.nativebridge

import java.util.concurrent.locks.ReentrantReadWriteLock

object PascalEngine {
    internal val indexLock = ReentrantReadWriteLock()

    val isAvailable: Boolean
    val loadError: String?

    init {
        var loaded = false
        var errorMessage: String? = null
        try {
            System.loadLibrary("meta_pascal")
            loaded = true
        } catch (t: Throwable) {
            errorMessage = t.message ?: t::class.java.simpleName
        }
        isAvailable = loaded
        loadError = errorMessage
    }

    fun engineInfo(): String {
        if (!isAvailable) {
            return "Fallback: Kotlin JVM"
        }
        return runCatching { nativeGetEngineInfo() }.getOrElse { "Fallback: Kotlin JVM" }
    }

    fun diagnosticSummary(): String {
        if (!isAvailable) {
            return "Fallback: Kotlin JVM"
        }
        return runCatching { "Active: ${nativeGetEngineInfo()}" }.getOrElse { "Fallback: Kotlin JVM" }
    }

    @JvmStatic
    external fun nativeGetEngineInfo(): String
}
