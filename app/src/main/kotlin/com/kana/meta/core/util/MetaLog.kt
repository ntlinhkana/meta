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
    private const val TAG = "MetaReader"

    fun d(message: String) {
        runCatching { Log.d(TAG, message) }
    }

    fun i(message: String) {
        runCatching { Log.i(TAG, message) }
    }

    fun w(message: String, throwable: Throwable? = null) {
        runCatching {
            if (throwable != null) Log.w(TAG, message, throwable) else Log.w(TAG, message)
        }
    }

    fun e(message: String, throwable: Throwable? = null) {
        runCatching {
            if (throwable != null) Log.e(TAG, message, throwable) else Log.e(TAG, message)
        }
    }
}
