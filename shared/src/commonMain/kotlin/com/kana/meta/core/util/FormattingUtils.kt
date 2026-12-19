package com.kana.meta.core.util

import androidx.compose.runtime.Immutable
import com.kana.meta.platform.PlatformCalendar
import com.kana.meta.platform.PlatformLocalDate
import com.kana.meta.platform.PlatformTime
import kotlin.math.abs
import kotlin.math.roundToLong

@Immutable
data class CivilDate(
    val year: Int,
    val month: Int,
    val day: Int,
    val epochDay: Long
) : Comparable<CivilDate> {
    override fun compareTo(other: CivilDate): Int = epochDay.compareTo(other.epochDay)

    fun plusDays(days: Long): CivilDate = fromEpochDay(epochDay + days)

    fun minusDays(days: Long): CivilDate = fromEpochDay(epochDay - days)

    fun isBefore(other: CivilDate): Boolean = epochDay < other.epochDay

    val yearMonthKey: Int
        get() = year * 12 + (month - 1)

    fun toIsoString(): String {
        val y = year.toString().padStart(4, '0')
        val m = month.toString().padStart(2, '0')
        val d = day.toString().padStart(2, '0')
        return "$y-$m-$d"
    }

    fun formatMonthYear(): String {
        val fullName = FormattingUtils.FULL_MONTH_NAMES[(month - 1).coerceIn(0, 11)]
        return "$fullName $year"
    }

    companion object {
        fun today(nowMillis: Long = PlatformTime.currentTimeMillis()): CivilDate =
            fromPlatformDate(PlatformCalendar.localDateForEpochMillis(nowMillis))

        fun fromLocalEpochMillis(epochMillis: Long): CivilDate =
            fromPlatformDate(PlatformCalendar.localDateForEpochMillis(epochMillis))

        fun fromPlatformDate(localDate: PlatformLocalDate): CivilDate = CivilDate(
            year = localDate.year,
            month = localDate.month,
            day = localDate.dayOfMonth,
            epochDay = localDate.toEpochDay()
        )

        fun fromEpochMillis(epochMillis: Long): CivilDate {
            val days = floorDiv(epochMillis, 86_400_000L)
            return fromEpochDay(days)
        }

        fun fromEpochDay(epochDay: Long): CivilDate {
            val z = epochDay + 719_468L
            val era = (if (z >= 0L) z else z - 146_096L) / 146_097L
            val doe = z - era * 146_097L
            val yoe = (doe - doe / 1460L + doe / 36_524L - doe / 146_096L) / 365L
            val y = yoe + era * 400L
            val doy = doe - (365L * yoe + yoe / 4L - yoe / 100L)
            val mp = (5L * doy + 2L) / 153L
            val day = (doy - (153L * mp + 2L) / 5L + 1L).toInt()
            val month = (mp + (if (mp < 10L) 3L else -9L)).toInt()
            val year = (y + (if (month <= 2) 1L else 0L)).toInt()
            return CivilDate(year = year, month = month, day = day, epochDay = epochDay)
        }

        fun fromIsoOrNull(iso: String): CivilDate? {
            val trimmed = iso.trim()
            if (trimmed.length != 10 || trimmed[4] != '-' || trimmed[7] != '-') return null
            val year = trimmed.substring(0, 4).toIntOrNull() ?: return null
            val month = trimmed.substring(5, 7).toIntOrNull() ?: return null
            val day = trimmed.substring(8, 10).toIntOrNull() ?: return null
            if (month !in 1..12 || day !in 1..31) return null
            val epochDay = epochDayFromCivil(year, month, day)
            val check = fromEpochDay(epochDay)
            if (check.year != year || check.month != month || check.day != day) return null
            return check
        }

        private fun epochDayFromCivil(yRaw: Int, mRaw: Int, d: Int): Long {
            val y = (if (mRaw <= 2) yRaw - 1 else yRaw).toLong()
            val era = (if (y >= 0L) y else y - 399L) / 400L
            val yoe = y - era * 400L
            val m = mRaw.toLong()
            val doy = (153L * (if (m > 2L) m - 3L else m + 9L) + 2L) / 5L + d.toLong() - 1L
            val doe = yoe * 365L + yoe / 4L - yoe / 100L + doy
            return era * 146_097L + doe - 719_468L
        }

        private fun floorDiv(a: Long, b: Long): Long {
            var r = a / b
            if ((a xor b) < 0L && r * b != a) {
                r--
            }
            return r
        }
    }
}

object FormattingUtils {
    internal val SHORT_MONTH_NAMES = arrayOf(
        "Jan", "Feb", "Mar", "Apr", "May", "Jun",
        "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"
    )
    private val MONTH_NAMES get() = SHORT_MONTH_NAMES
    internal val FULL_MONTH_NAMES = arrayOf(
        "January", "February", "March", "April", "May", "June",
        "July", "August", "September", "October", "November", "December"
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
        val d = CivilDate.fromEpochMillis(epochMillis)
        val monthLabel = MONTH_NAMES[(d.month - 1).coerceIn(0, 11)]
        return "$monthLabel ${d.day}, ${d.year}"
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
