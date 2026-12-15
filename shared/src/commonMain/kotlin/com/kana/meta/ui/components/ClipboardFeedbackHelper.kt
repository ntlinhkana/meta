package com.kana.meta.ui.components

import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import com.kana.meta.core.policy.ClipboardCopyPolicy
import com.kana.meta.platform.PlatformPhotosAndShare

object ClipboardFeedbackHelper {

    fun copyWithFeedback(
        haptic: HapticFeedback,
        statusFeedback: StatusFeedbackController,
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
        PlatformPhotosAndShare.copyToClipboard(normalized)
        statusFeedback.show(ClipboardCopyPolicy.formatCopiedMessage(normalized))
        return true
    }
}
