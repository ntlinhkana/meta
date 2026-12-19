/* Lucian UX/UI Prompt #431 · MIT License (c) 2026 Seokwoooo · lucianlabs.dev/uxui-prompt/#431 */
package com.kana.meta.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.kana.meta.core.util.CivilDate
import com.kana.meta.core.util.FormattingUtils
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens

private const val CALENDAR_GRID_CELL_COUNT = 42
private const val CALENDAR_COLUMN_COUNT = 7
private const val CALENDAR_ROW_COUNT = 6
private const val MONTH_SLIDE_DURATION_MS = 420
private const val MONTH_SLIDE_EXIT_DURATION_MS = 300
private const val MONTH_SLIDE_OFFSET_DP = 44
private const val SELECTION_SPRING_DURATION_MS = 500
private const val SELECTION_INITIAL_SCALE = 0.62f
private const val FUTURE_DAY_ALPHA = 0.28f
private const val NAV_DISABLED_ALPHA = 0.25f

private val WEEKDAY_LABELS: List<String> = listOf("Su", "Mo", "Tu", "We", "Th", "Fr", "Sa")
private val MIN_HISTORY_YEAR_MONTH: YearMonthKey = YearMonthKey(2000, 1)

@Immutable
data class YearMonthKey(
    val year: Int,
    val month: Int
) : Comparable<YearMonthKey> {
    init {
        require(month in 1..12) { "month must be 1..12, got $month" }
    }

    val index: Int get() = year * 12 + (month - 1)

    override fun compareTo(other: YearMonthKey): Int = index.compareTo(other.index)

    fun plusMonths(delta: Int): YearMonthKey {
        val next = index + delta
        val y = next.floorDiv(12)
        val m = (next - y * 12) + 1
        return YearMonthKey(y, m)
    }

    fun atDay(day: Int): CivilDate = CivilDate.fromIsoOrNull(
        "${year.toString().padStart(4, '0')}-${month.toString().padStart(2, '0')}-${day.toString().padStart(2, '0')}"
    ) ?: CivilDate.fromIsoOrNull(
        "${year.toString().padStart(4, '0')}-${month.toString().padStart(2, '0')}-01"
    )!!

    fun formatMonthYear(): String {
        val fullName = FormattingUtils.FULL_MONTH_NAMES[(month - 1).coerceIn(0, 11)]
        return "$fullName $year"
    }

    companion object {
        fun fromDate(date: CivilDate): YearMonthKey = YearMonthKey(date.year, date.month)
    }
}

@Immutable
data class CalendarDayCell(
    val date: CivilDate,
    val dayKey: Int,
    val dayOfMonth: Int,
    val inCurrentMonth: Boolean
)

internal fun civilDateToDayKey(date: CivilDate): Int {
    return date.year * 10000 + date.month * 100 + date.day
}

internal fun epochMillisToLocalDayKey(epochMillis: Long): Int {
    return civilDateToDayKey(CivilDate.fromLocalEpochMillis(epochMillis))
}

internal fun dayKeyToCivilDate(dayKey: Int): CivilDate? {
    if (dayKey <= 0) return null
    val year = dayKey / 10000
    val month = (dayKey / 100) % 100
    val day = dayKey % 100
    if (month !in 1..12 || day !in 1..31) return null
    return CivilDate.fromIsoOrNull(
        "${year.toString().padStart(4, '0')}-${month.toString().padStart(2, '0')}-${day.toString().padStart(2, '0')}"
    )
}

internal fun isHistoryDateSelectable(dayKey: Int, todayKey: Int): Boolean {
    return dayKey > 0 && dayKey <= todayKey
}

internal fun canNavigateToNextMonth(displayed: YearMonthKey, todayMonth: YearMonthKey): Boolean {
    return displayed < todayMonth
}

internal fun canNavigateToPreviousMonth(
    displayed: YearMonthKey,
    minMonth: YearMonthKey = MIN_HISTORY_YEAR_MONTH
): Boolean = displayed > minMonth

internal fun sundayBasedDayOfWeek(date: CivilDate): Int {
    val dow = ((date.epochDay + 4L) % 7L + 7L) % 7L
    return dow.toInt()
}

internal fun buildCalendarMonthCells(yearMonth: YearMonthKey): List<CalendarDayCell> {
    val firstOfMonth = yearMonth.atDay(1)
    val leadingDays = sundayBasedDayOfWeek(firstOfMonth)
    val gridStart = firstOfMonth.minusDays(leadingDays.toLong())
    return List(CALENDAR_GRID_CELL_COUNT) { index ->
        val date = gridStart.plusDays(index.toLong())
        CalendarDayCell(
            date = date,
            dayKey = civilDateToDayKey(date),
            dayOfMonth = date.day,
            inCurrentMonth = date.year == yearMonth.year && date.month == yearMonth.month
        )
    }
}

internal fun formatHistoryPickerChipLabel(
    dayKey: Int?,
    todayYear: Int = CivilDate.today().year
): String {
    val date = dayKey?.let(::dayKeyToCivilDate) ?: return "Pick Date"
    val shortMonth = FormattingUtils.SHORT_MONTH_NAMES[(date.month - 1).coerceIn(0, 11)]
    return if (date.year == todayYear) "$shortMonth ${date.day}" else "$shortMonth ${date.day}, ${date.year}"
}

internal fun formatHistoryPickerFullDate(dayKey: Int): String {
    val date = dayKeyToCivilDate(dayKey) ?: return "Selected date"
    val shortMonth = FormattingUtils.SHORT_MONTH_NAMES[(date.month - 1).coerceIn(0, 11)]
    return "$shortMonth ${date.day}, ${date.year}"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LucianHistoryDatePickerSheet(
    visible: Boolean,
    selectedDayKey: Int?,
    entryCountsByDayKey: Map<Int, Int>,
    onDismiss: () -> Unit,
    onSelectDayKey: (Int?) -> Unit,
    today: CivilDate = remember { CivilDate.today() }
) {
    if (!visible) return
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val haptic = LocalHapticFeedback.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val density = LocalDensity.current
    val slidePx = with(density) { MONTH_SLIDE_OFFSET_DP.dp.roundToPx() }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val todayKey = remember(today) { civilDateToDayKey(today) }
    val todayMonth = remember(today) { YearMonthKey.fromDate(today) }
    var displayedMonth by remember(selectedDayKey, todayMonth) {
        mutableStateOf(
            selectedDayKey?.let(::dayKeyToCivilDate)?.let(YearMonthKey::fromDate)?.coerceAtMost(todayMonth)
                ?: todayMonth
        )
    }
    var draftDayKey by remember(selectedDayKey) { mutableStateOf(selectedDayKey) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = fluent.surfaceElevated,
        contentColor = fluent.textPrimary,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Filter by Date",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = fluent.textPrimary
                    )
                    Text(
                        text = draftDayKey?.let(::formatHistoryPickerFullDate) ?: "Showing all history dates",
                        style = MaterialTheme.typography.bodySmall,
                        color = fluent.textSecondary
                    )
                }
                if (draftDayKey != null) {
                    Text(
                        text = "Clear",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = fluent.accent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                draftDayKey = null
                                onSelectDayKey(null)
                                onDismiss()
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val yesterdayKey = civilDateToDayKey(today.minusDays(1))
                listOf(
                    "Today" to todayKey,
                    "Yesterday" to yesterdayKey
                ).forEach { (label, key) ->
                    val active = draftDayKey == key
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (active) fluent.accent else fluent.surface,
                        border = BorderStroke(1.dp, if (active) fluent.accent else fluent.border),
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                draftDayKey = key
                                dayKeyToCivilDate(key)?.let { displayedMonth = YearMonthKey.fromDate(it) }
                            }
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (active) fluent.onAccent else fluent.textPrimary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val canPrev = canNavigateToPreviousMonth(displayedMonth)
                val canNext = canNavigateToNextMonth(displayedMonth, todayMonth)
                CalendarChevronButton(
                    pointLeft = !isRtl,
                    enabled = canPrev,
                    description = "Previous month",
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        displayedMonth = displayedMonth.plusMonths(-1)
                    }
                )
                Text(
                    text = displayedMonth.formatMonthYear(),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = fluent.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                CalendarChevronButton(
                    pointLeft = isRtl,
                    enabled = canNext,
                    description = "Next month",
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        displayedMonth = displayedMonth.plusMonths(1)
                    }
                )
            }

            Row(modifier = Modifier.fillMaxWidth()) {
                WEEKDAY_LABELS.forEach { dayName ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(26.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = dayName,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = fluent.textTertiary
                        )
                    }
                }
            }

            AnimatedContent(
                targetState = displayedMonth,
                label = "calendarMonthSlide",
                transitionSpec = {
                    if (reduceMotion) {
                        fadeIn(tween(100)) togetherWith fadeOut(tween(80))
                    } else {
                        val rawDir = if (targetState > initialState) 1 else -1
                        val dir = if (isRtl) -rawDir else rawDir
                        (slideInHorizontally(
                            animationSpec = tween(MONTH_SLIDE_DURATION_MS, easing = LucianMotionTokens.MonthSlideEase),
                            initialOffsetX = { dir * slidePx }
                        ) + fadeIn(tween(240)) togetherWith
                            slideOutHorizontally(
                                animationSpec = tween(MONTH_SLIDE_EXIT_DURATION_MS, easing = LucianMotionTokens.Ease),
                                targetOffsetX = { -dir * slidePx / 2 }
                            ) + fadeOut(tween(180))).using(SizeTransform(clip = false))
                    }
                }
            ) { month ->
                val cells = remember(month) { buildCalendarMonthCells(month) }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (row in 0 until CALENDAR_ROW_COUNT) {
                        Row(modifier = Modifier.fillMaxWidth()) {
                            for (col in 0 until CALENDAR_COLUMN_COUNT) {
                                val cell = cells[row * CALENDAR_COLUMN_COUNT + col]
                                val selectable = isHistoryDateSelectable(cell.dayKey, todayKey)
                                val isSelected = draftDayKey == cell.dayKey
                                val isToday = cell.dayKey == todayKey
                                val count = entryCountsByDayKey[cell.dayKey] ?: 0
                                CalendarDayCellView(
                                    cell = cell,
                                    isSelected = isSelected,
                                    isToday = isToday,
                                    selectable = selectable,
                                    entryCount = count,
                                    reduceMotion = reduceMotion,
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        draftDayKey = if (isSelected) null else cell.dayKey
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Cancel")
                }
                Button(
                    onClick = {
                        onSelectDayKey(draftDayKey)
                        onDismiss()
                    },
                    modifier = Modifier.weight(1.3f),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = fluent.accent,
                        contentColor = fluent.onAccent
                    )
                ) {
                    Text(if (draftDayKey != null) "Apply Date" else "Show All")
                }
            }
        }
    }
}

@Composable
private fun CalendarChevronButton(
    pointLeft: Boolean,
    enabled: Boolean,
    description: String,
    onClick: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val tint = fluent.textPrimary.copy(alpha = if (enabled) 1f else NAV_DISABLED_ALPHA)
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .semantics {
                role = Role.Button
                contentDescription = description
                if (!enabled) disabled()
            }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Spacer(
            modifier = Modifier
                .size(16.dp)
                .drawWithCache {
                    val w = size.width
                    val h = size.height
                    val path = Path().apply {
                        if (pointLeft) {
                            moveTo(w * 0.62f, h * 0.22f)
                            lineTo(w * 0.34f, h * 0.50f)
                            lineTo(w * 0.62f, h * 0.78f)
                        } else {
                            moveTo(w * 0.38f, h * 0.22f)
                            lineTo(w * 0.66f, h * 0.50f)
                            lineTo(w * 0.38f, h * 0.78f)
                        }
                    }
                    val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    onDrawBehind {
                        drawPath(path = path, color = tint, style = stroke)
                    }
                }
        )
    }
}

@Composable
private fun CalendarDayCellView(
    cell: CalendarDayCell,
    isSelected: Boolean,
    isToday: Boolean,
    selectable: Boolean,
    entryCount: Int,
    reduceMotion: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val scaleAnim = remember { Animatable(1f) }
    LaunchedEffect(isSelected, reduceMotion) {
        if (isSelected && !reduceMotion) {
            scaleAnim.snapTo(SELECTION_INITIAL_SCALE)
            scaleAnim.animateTo(
                targetValue = 1f,
                animationSpec = tween(SELECTION_SPRING_DURATION_MS, easing = LucianMotionTokens.CalendarPickEase)
            )
        } else {
            scaleAnim.snapTo(1f)
        }
    }

    val bg by animateColorAsState(
        targetValue = if (isSelected) fluent.accent else Color.Transparent,
        animationSpec = LucianMotionTokens.tweenOrInstant(180, easing = LucianMotionTokens.Ease, reduceMotion = reduceMotion),
        label = "calDayBg"
    )
    val baseText = when {
        isSelected -> fluent.onAccent
        !cell.inCurrentMonth -> fluent.textTertiary
        else -> fluent.textPrimary
    }
    val textColor = if (selectable) baseText else baseText.copy(alpha = FUTURE_DAY_ALPHA)

    Box(
        modifier = modifier
            .heightIn(min = 42.dp)
            .clip(CircleShape)
            .semantics {
                role = Role.Button
                selected = isSelected
                contentDescription = "${cell.date.toIsoString()}${if (entryCount > 0) ", $entryCount entries" else ""}"
                if (!selectable) disabled()
            }
            .clickable(enabled = selectable, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .graphicsLayer {
                    scaleX = scaleAnim.value
                    scaleY = scaleAnim.value
                }
                .clip(CircleShape)
                .background(bg),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = cell.dayOfMonth.toString(),
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    fontWeight = when {
                        isSelected || isToday -> FontWeight.Bold
                        else -> FontWeight.Medium
                    },
                    color = textColor
                )
                if (entryCount > 0 || isToday) {
                    Box(
                        modifier = Modifier
                            .size(4.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    isSelected -> fluent.onAccent
                                    entryCount > 0 -> fluent.accent
                                    else -> fluent.textTertiary
                                }
                            )
                    )
                }
            }
        }
    }
}
