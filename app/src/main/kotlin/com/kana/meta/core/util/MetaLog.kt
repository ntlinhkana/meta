package com.kana.meta.core.util

import android.util.Log
import kotlinx.coroutines.CancellationException

inline fun <R> runSuspendCatching(block: () -> R): Result<R> {
    return try {
        Result.success(block())
    } catch (ce: CancellationException) {
        throw ce
    } catch (t: Throwable) {
        Result.failure(t)
    }
}

object MetaLog {
    const val TAG: String = "MetaLog"

    fun d(message: String) {
        runCatching { Log.d(TAG, message) }
    }

    fun i(message: String) {
        runCatching { Log.i(TAG, message) }
    }

    fun i(subsystem: String, message: String) {
        runCatching { Log.i(TAG, "[$subsystem] $message") }
    }

    fun w(message: String, throwable: Throwable? = null) {
        runCatching {
            if (throwable != null) Log.w(TAG, message, throwable) else Log.w(TAG, message)
        }
    }

    fun w(subsystem: String, message: String, throwable: Throwable? = null) {
        runCatching {
            val formatted = "[$subsystem] $message"
            if (throwable != null) Log.w(TAG, formatted, throwable) else Log.w(TAG, formatted)
        }
    }

    fun e(message: String, throwable: Throwable? = null) {
        runCatching {
            if (throwable != null) Log.e(TAG, message, throwable) else Log.e(TAG, message)
        }
    }
}
