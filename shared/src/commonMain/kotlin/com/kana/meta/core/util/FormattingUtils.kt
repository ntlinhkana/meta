package com.kana.meta.core.util

import com.kana.meta.platform.PlatformTime
import kotlin.math.abs
import kotlin.math.roundToLong

object FormattingUtils {
    private val MONTH_NAMES = arrayOf(
        "Jan", "Feb", "Mar", "Apr", "May", "Jun",
        "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"
    )

    fun formatRelativeDate(epochMillis: Long, nowMillis: Long = PlatformTime.currentTimeMillis()): String {
        if (epochMillis <= 0L) return ""
        val diff = (nowMillis - epochMillis).coerceAtLeast(0L)
        val minutes = diff / 60_000L
        val hours = minutes / 60L
        val days = hours / 24L
        return when {
            minutes < 1 -> "Just now"
            minutes < 60 -> "${minutes}m ago"
            hours < 24 -> "${hours}h ago"
            days < 30 -> "${days}d ago"
            days < 365 -> "${days / 30}mo ago"
            else -> formatShortDate(epochMillis)
        }
    }

    fun formatShortDate(epochMillis: Long): String {
        if (epochMillis <= 0L) return "—"
        val daysSinceEpoch = floorDiv(epochMillis, 86_400_000L)
        val z = daysSinceEpoch + 719_468L
        val era = (if (z >= 0L) z else z - 146_096L) / 146_097L
        val doe = z - era * 146_097L
        val yoe = (doe - doe / 1460L + doe / 36_524L - doe / 146_096L) / 365L
        val y = yoe + era * 400L
        val doy = doe - (365L * yoe + yoe / 4L - yoe / 100L)
        val mp = (5L * doy + 2L) / 153L
        val day = (doy - (153L * mp + 2L) / 5L + 1L).toInt()
        val month = (mp + (if (mp < 10L) 3L else -9L)).toInt()
        val year = (y + (if (month <= 2) 1L else 0L)).toInt()
        val monthLabel = MONTH_NAMES[(month - 1).coerceIn(0, 11)]
        return "$monthLabel $day, $year"
    }

    fun formatFixed1(value: Double): String {
        val scaled = (value * 10.0).roundToLong()
        val sign = if (scaled < 0L) "-" else ""
        val absVal = abs(scaled)
        return "$sign${absVal / 10L}.${absVal % 10L}"
    }

    fun formatFixed2(value: Double): String {
        val scaled = (value * 100.0).roundToLong()
        val sign = if (scaled < 0L) "-" else ""
        val absVal = abs(scaled)
        val frac = (absVal % 100L).toString().padStart(2, '0')
        return "$sign${absVal / 100L}.$frac"
    }

    fun padZero3(number: Int): String = number.toString().padStart(3, '0')

    fun formatByteSize(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return "${formatFixed1(kb)} KB"
        val mb = kb / 1024.0
        if (mb < 1024.0) return "${formatFixed1(mb)} MB"
        return "${formatFixed2(mb / 1024.0)} GB"
    }

    fun cleanLegacySearchHistoryEntry(raw: String): String {
        val firstLine = raw.lineSequence().firstOrNull()?.trim().orEmpty()
        return firstLine.ifEmpty { raw.trim() }
    }

    private fun floorDiv(a: Long, b: Long): Long {
        var r = a / b
        if ((a xor b) < 0L && r * b != a) {
            r--
        }
        return r
    }
}
