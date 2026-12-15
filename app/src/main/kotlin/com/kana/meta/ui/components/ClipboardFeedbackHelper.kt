package com.kana.meta.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import com.kana.meta.core.policy.ClipboardCopyPolicy

object ClipboardFeedbackHelper {

    fun copyWithFeedback(
        context: Context,
        haptic: HapticFeedback,
        statusFeedback: StatusFeedbackController,
        label: String,
        rawValue: String?,
        stripCountSuffix: Boolean = true,
        rejectPlaceholderCreator: Boolean = false
    ): Boolean {
        val normalized = ClipboardCopyPolicy.normalizeCopyText(
            raw = rawValue,
            stripCountSuffix = stripCountSuffix,
            rejectPlaceholderCreator = rejectPlaceholderCreator
        ) ?: return false
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
        return try {
            cm.setPrimaryClip(ClipData.newPlainText(label, normalized))
            statusFeedback.show(ClipboardCopyPolicy.formatCopiedMessage(normalized))
            true
        } catch (_: SecurityException) {
            statusFeedback.show("Clipboard access denied by system")
            false
        } catch (_: RuntimeException) {
            statusFeedback.show("Unable to copy to system clipboard")
            false
        }
    }
}
