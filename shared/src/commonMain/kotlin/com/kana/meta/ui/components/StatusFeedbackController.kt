package com.kana.meta.ui.components

import androidx.compose.runtime.Immutable
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

@Immutable
data class StatusFeedbackMessage(
    val id: Long,
    val text: String,
    val durationMs: Long = 1000L
)

class StatusFeedbackController {
    private val lock = PlatformLock()
    private var nextId: Long = 0L
    private val _current = MutableStateFlow<StatusFeedbackMessage?>(null)
    val current: StateFlow<StatusFeedbackMessage?> = _current.asStateFlow()

    fun show(text: String, durationMs: Long = 1100L) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val id = lock.withLock {
            nextId += 1L
            nextId
        }
        _current.value = StatusFeedbackMessage(
            id = id,
            text = trimmed,
            durationMs = durationMs.coerceIn(500L, 4000L)
        )
    }

    fun dismiss(expectedId: Long? = null) {
        val cur = _current.value ?: return
        if (expectedId == null || cur.id == expectedId) {
            _current.value = null
        }
    }
}
