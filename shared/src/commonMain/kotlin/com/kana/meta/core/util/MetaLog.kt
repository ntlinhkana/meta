package com.kana.meta.core.util

import com.kana.meta.platform.PlatformLog

object MetaLog {
    private const val TAG = "MetaReader"

    fun d(message: String) {
        PlatformLog.d(TAG, message)
    }

    fun i(message: String) {
        PlatformLog.i(TAG, message)
    }

    fun w(message: String, throwable: Throwable? = null) {
        PlatformLog.w(TAG, message, throwable)
    }

    fun e(message: String, throwable: Throwable? = null) {
        PlatformLog.e(TAG, message, throwable)
    }
}
