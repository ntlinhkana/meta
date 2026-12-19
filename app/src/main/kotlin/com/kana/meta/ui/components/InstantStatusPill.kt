package com.kana.meta.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LocalSessionLocked
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

@Immutable
data class StatusFeedbackMessage(
    val id: Long,
    val text: String,
    val durationMs: Long = 1000L
)

class StatusFeedbackController {
    private val nextId = AtomicLong(0L)
    private val _current = MutableStateFlow<StatusFeedbackMessage?>(null)
    val current: StateFlow<StatusFeedbackMessage?> = _current.asStateFlow()

    fun show(text: String, durationMs: Long = 1100L) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        _current.value = StatusFeedbackMessage(
            id = nextId.incrementAndGet(),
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

private val StatusPillShape = RoundedCornerShape(999.dp)

@Composable
fun BoxScope.InstantStatusPillHost(
    controller: StatusFeedbackController
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val isSessionLocked = LocalSessionLocked.current
    val current by controller.current.collectAsState()
    var lastText by remember { mutableStateOf("") }
    val shownText = current?.text ?: lastText
    SideEffect {
        val active = current
        if (active != null && active.text != lastText) {
            lastText = active.text
        }
    }

    LaunchedEffect(current?.id) {
        val msg = current ?: return@LaunchedEffect
        delay(msg.durationMs)
        controller.dismiss(msg.id)
    }

    AnimatedVisibility(
        visible = !isSessionLocked && current != null && shownText.isNotEmpty(),
        modifier = Modifier
            .align(Alignment.TopCenter)
            .zIndex(20f)
            .statusBarsPadding()
            .padding(top = 10.dp, start = 20.dp, end = 20.dp),
        enter = if (reduceMotion) {
            fadeIn(tween(1))
        } else {
            fadeIn(tween(110, easing = FastOutSlowInEasing)) +
                scaleIn(tween(130, easing = FastOutSlowInEasing), initialScale = 0.92f) +
                slideInVertically(tween(130, easing = FastOutSlowInEasing)) { -it / 3 }
        },
        exit = if (reduceMotion) {
            fadeOut(tween(1))
        } else {
            fadeOut(tween(130, easing = FastOutSlowInEasing)) +
                scaleOut(tween(130, easing = FastOutSlowInEasing), targetScale = 0.94f) +
                slideOutVertically(tween(130, easing = FastOutSlowInEasing)) { -it / 3 }
        }
    ) {
        Surface(
            shape = StatusPillShape,
            color = fluent.surfaceElevated.copy(alpha = 0.97f),
            border = BorderStroke(1.dp, fluent.borderStrong),
            shadowElevation = 8.dp
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(fluent.accent)
                )
                Text(
                    text = shownText,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
