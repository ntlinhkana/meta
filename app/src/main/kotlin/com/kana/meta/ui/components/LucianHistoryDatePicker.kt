/* Lucian UX/UI Prompt #431 · MIT License (c) 2026 Seokwoooo · https://lucianlabs.dev/uxui-prompt/#431 */
package com.kana.meta.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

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

private val MIN_HISTORY_YEAR_MONTH: YearMonth = YearMonth.of(2000, 1)
private val WEEKDAY_LABELS: List<String> = listOf("Su", "Mo", "Tu", "We", "Th", "Fr", "Sa")
private val MONTH_YEAR_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.US)
private val SHORT_MONTH_YEAR_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM yyyy", Locale.US)
private val CHIP_SAME_YEAR_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d", Locale.US)
private val CHIP_OTHER_YEAR_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)
private val FULL_DATE_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)
private val TALKBACK_DATE_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.US)

@Immutable
data class CalendarDayCell(
    val date: LocalDate,
    val dayKey: Int,
    val dayOfMonth: Int,
    val inCurrentMonth: Boolean
)

internal fun localDateToDayKey(date: LocalDate): Int {
    return date.year * 10000 + date.monthValue * 100 + date.dayOfMonth
}

internal fun toLocalDayKey(
    epochMillis: Long,
    zoneId: ZoneId = ZoneId.systemDefault()
): Int {
    val date = Instant.ofEpochMilli(epochMillis).atZone(zoneId).toLocalDate()
    return localDateToDayKey(date)
}

internal fun dayKeyToLocalDate(dayKey: Int): LocalDate? {
    if (dayKey <= 0) return null
    val year = dayKey / 10000
    val month = (dayKey / 100) % 100
    val day = dayKey % 100
    return runCatching { LocalDate.of(year, month, day) }.getOrNull()
}

internal fun isHistoryDateSelectable(dayKey: Int, todayKey: Int): Boolean {
    return dayKey > 0 && dayKey <= todayKey
}

internal fun canNavigateToNextMonth(
    displayedYearMonth: YearMonth,
    todayMonth: YearMonth
): Boolean {
    return displayedYearMonth.isBefore(todayMonth)
}

internal fun canNavigateToPreviousMonth(
    displayedYearMonth: YearMonth,
    minYearMonth: YearMonth = MIN_HISTORY_YEAR_MONTH
): Boolean {
    return displayedYearMonth.isAfter(minYearMonth)
}

internal fun buildCalendarMonthCells(yearMonth: YearMonth): List<CalendarDayCell> {
    val firstOfMonth = yearMonth.atDay(1)
    val leadingDays = firstOfMonth.dayOfWeek.value % CALENDAR_COLUMN_COUNT
    val gridStart = firstOfMonth.minusDays(leadingDays.toLong())
    return List(CALENDAR_GRID_CELL_COUNT) { index ->
        val date = gridStart.plusDays(index.toLong())
        CalendarDayCell(
            date = date,
            dayKey = localDateToDayKey(date),
            dayOfMonth = date.dayOfMonth,
            inCurrentMonth = date.year == yearMonth.year && date.monthValue == yearMonth.monthValue
        )
    }
}

internal fun formatHistoryPickerChipLabel(
    dayKey: Int?,
    todayYear: Int = LocalDate.now().year,
    locale: Locale = Locale.US
): String {
    val date = dayKey?.let(::dayKeyToLocalDate) ?: return "Pick Date"
    val formatter = if (date.year == todayYear) {
        if (locale == Locale.US) CHIP_SAME_YEAR_FORMATTER else DateTimeFormatter.ofPattern("MMM d", locale)
    } else {
        if (locale == Locale.US) CHIP_OTHER_YEAR_FORMATTER else DateTimeFormatter.ofPattern("MMM d, yyyy", locale)
    }
    return date.format(formatter)
}

internal fun formatHistoryPickerFullDate(
    dayKey: Int,
    locale: Locale = Locale.US
): String {
    val date = dayKeyToLocalDate(dayKey) ?: return "Selected date"
    val formatter = if (locale == Locale.US) FULL_DATE_FORMATTER else DateTimeFormatter.ofPattern("MMM d, yyyy", locale)
    return date.format(formatter)
}

internal fun formatHistoryDateSemantics(
    date: LocalDate,
    entryCount: Int,
    isSelected: Boolean,
    isToday: Boolean,
    isSelectable: Boolean,
    locale: Locale = Locale.US
): String {
    val formatter = if (locale == Locale.US) TALKBACK_DATE_FORMATTER else DateTimeFormatter.ofPattern("MMMM d, yyyy", locale)
    val dateText = date.format(formatter)
    if (!isSelectable) {
        return "$dateText, Future date, unavailable"
    }
    val parts = ArrayList<String>(4)
    parts.add(dateText)
    if (isToday) {
        parts.add("today")
    }
    if (entryCount > 0) {
        parts.add(if (entryCount == 1) "1 history entry" else "$entryCount history entries")
    } else {
        parts.add("no history entries")
    }
    if (isSelected) {
        parts.add("selected")
    }
    return parts.joinToString(separator = ", ")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LucianHistoryDatePickerSheet(
    visible: Boolean,
    selectedDayKey: Int?,
    entryCountsByDayKey: Map<Int, Int>,
    onSelectDayKey: (Int?) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    zoneId: ZoneId = ZoneId.systemDefault()
) {
    if (!visible) return

    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    val today = remember(zoneId) { LocalDate.now(zoneId) }
    val todayKey = remember(today) { localDateToDayKey(today) }
    val todayMonth = remember(today) { YearMonth.from(today) }

    val initialSelectedKey = remember(selectedDayKey, todayKey) {
        selectedDayKey?.takeIf { isHistoryDateSelectable(it, todayKey) }
    }
    val initialMonth = remember(initialSelectedKey, todayMonth) {
        val candidate = initialSelectedKey?.let(::dayKeyToLocalDate)?.let(YearMonth::from) ?: todayMonth
        when {
            candidate.isAfter(todayMonth) -> todayMonth
            candidate.isBefore(MIN_HISTORY_YEAR_MONTH) -> MIN_HISTORY_YEAR_MONTH
            else -> candidate
        }
    }

    var draftDayKey by remember(initialSelectedKey) { mutableStateOf(initialSelectedKey) }
    var displayedMonth by remember(initialMonth) { mutableStateOf(initialMonth) }

    val canStepPrev = canNavigateToPreviousMonth(displayedMonth)
    val canStepNext = canNavigateToNextMonth(displayedMonth, todayMonth)
    val slideOffsetPx = with(density) { MONTH_SLIDE_OFFSET_DP.dp.roundToPx() }

    val activeDaysInDisplayedMonth = remember(displayedMonth, entryCountsByDayKey) {
        val monthPrefix = displayedMonth.year * 10000 + displayedMonth.monthValue * 100
        val monthMin = monthPrefix + 1
        val monthMax = monthPrefix + 31
        entryCountsByDayKey.entries.count { (key, count) ->
            count > 0 && key in monthMin..monthMax
        }
    }

    val draftDate = remember(draftDayKey) { draftDayKey?.let(::dayKeyToLocalDate) }
    val draftEntryCount = draftDayKey?.let { entryCountsByDayKey[it] ?: 0 } ?: 0
    val canApply = draftDayKey != null || selectedDayKey != null

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = fluent.surfaceElevated,
        contentColor = fluent.textPrimary,
        dragHandle = { FluentSheetDragHandle() },
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "History Date",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                HistoryQuickPill(
                    label = "Today",
                    highlighted = draftDayKey == todayKey,
                    enabled = true,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        displayedMonth = todayMonth
                        draftDayKey = todayKey
                    }
                )
                HistoryQuickPill(
                    label = "Clear",
                    highlighted = false,
                    enabled = draftDayKey != null || selectedDayKey != null,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        draftDayKey = null
                    }
                )
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = fluent.surface,
                border = BorderStroke(1.dp, fluent.border)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 6.dp)
                        ) {
                            AnimatedContent(
                                targetState = displayedMonth,
                                transitionSpec = {
                                    if (reduceMotion) {
                                        fadeIn(
                                            animationSpec = LucianMotionTokens.tweenOrInstant(
                                                durationMillis = 120,
                                                easing = LucianMotionTokens.Ease,
                                                reduceMotion = true
                                            )
                                        ) togetherWith fadeOut(
                                            animationSpec = LucianMotionTokens.tweenOrInstant(
                                                durationMillis = 100,
                                                easing = LucianMotionTokens.Ease,
                                                reduceMotion = true
                                            )
                                        )
                                    } else {
                                        val forward = targetState.isAfter(initialState)
                                        val rollSign = if (forward) 1 else -1
                                        (slideInVertically(
                                            animationSpec = tween(
                                                durationMillis = 320,
                                                easing = LucianMotionTokens.MonthSlideEase
                                            ),
                                            initialOffsetY = { (it * 0.45f).toInt() * rollSign }
                                        ) + fadeIn(
                                            animationSpec = tween(
                                                durationMillis = 320,
                                                easing = LucianMotionTokens.MonthSlideEase
                                            )
                                        )) togetherWith (slideOutVertically(
                                            animationSpec = tween(
                                                durationMillis = 220,
                                                easing = LucianMotionTokens.MonthSlideEase
                                            ),
                                            targetOffsetY = { -(it * 0.45f).toInt() * rollSign }
                                        ) + fadeOut(
                                            animationSpec = tween(
                                                durationMillis = 200,
                                                easing = LucianMotionTokens.MonthSlideEase
                                            )
                                        )) using SizeTransform(clip = true)
                                    }
                                },
                                label = "historyMonthTitleRoll"
                            ) { month ->
                                Text(
                                    text = month.format(MONTH_YEAR_FORMATTER),
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontFeatureSettings = "tnum"
                                    ),
                                    fontWeight = FontWeight.Bold,
                                    color = fluent.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        HistoryMonthNavButton(
                            isNext = false,
                            enabled = canStepPrev,
                            isRtl = isRtl,
                            reduceMotion = reduceMotion,
                            contentDescription = "Previous month",
                            onClick = {
                                if (canStepPrev) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    displayedMonth = displayedMonth.minusMonths(1)
                                }
                            }
                        )
                        HistoryMonthNavButton(
                            isNext = true,
                            enabled = canStepNext,
                            isRtl = isRtl,
                            reduceMotion = reduceMotion,
                            contentDescription = "Next month",
                            onClick = {
                                if (canStepNext) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    displayedMonth = displayedMonth.plusMonths(1)
                                }
                            }
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clearAndSetSemantics {},
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        WEEKDAY_LABELS.forEach { dayLabel ->
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = dayLabel,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFeatureSettings = "tnum"
                                    ),
                                    fontWeight = FontWeight.SemiBold,
                                    color = fluent.textTertiary,
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    AnimatedContent(
                        targetState = displayedMonth,
                        transitionSpec = {
                            if (reduceMotion) {
                                fadeIn(
                                    animationSpec = LucianMotionTokens.tweenOrInstant(
                                        durationMillis = 120,
                                        easing = LucianMotionTokens.Ease,
                                        reduceMotion = true
                                    )
                                ) togetherWith fadeOut(
                                    animationSpec = LucianMotionTokens.tweenOrInstant(
                                        durationMillis = 100,
                                        easing = LucianMotionTokens.Ease,
                                        reduceMotion = true
                                    )
                                )
                            } else {
                                val forward = targetState.isAfter(initialState)
                                val dir = (if (forward) 1 else -1) * (if (isRtl) -1 else 1)
                                (slideInHorizontally(
                                    animationSpec = tween(
                                        durationMillis = MONTH_SLIDE_DURATION_MS,
                                        easing = LucianMotionTokens.MonthSlideEase
                                    ),
                                    initialOffsetX = { dir * slideOffsetPx }
                                ) + fadeIn(
                                    animationSpec = tween(
                                        durationMillis = MONTH_SLIDE_DURATION_MS,
                                        easing = LucianMotionTokens.MonthSlideEase
                                    )
                                )) togetherWith (slideOutHorizontally(
                                    animationSpec = tween(
                                        durationMillis = MONTH_SLIDE_EXIT_DURATION_MS,
                                        easing = LucianMotionTokens.MonthSlideEase
                                    ),
                                    targetOffsetX = { -dir * slideOffsetPx }
                                ) + fadeOut(
                                    animationSpec = tween(
                                        durationMillis = 240,
                                        easing = LucianMotionTokens.MonthSlideEase
                                    )
                                )) using SizeTransform(clip = true)
                            }
                        },
                        label = "historyCalendarMonthSlide"
                    ) { month ->
                        val cells = remember(month) { buildCalendarMonthCells(month) }
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            for (rowIndex in 0 until CALENDAR_ROW_COUNT) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    for (colIndex in 0 until CALENDAR_COLUMN_COUNT) {
                                        val cell = cells[rowIndex * CALENDAR_COLUMN_COUNT + colIndex]
                                        if (!cell.inCurrentMonth) {
                                            Box(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(42.dp)
                                            )
                                        } else {
                                            val selectable = isHistoryDateSelectable(cell.dayKey, todayKey)
                                            val isSelected = draftDayKey == cell.dayKey
                                            val isToday = cell.dayKey == todayKey
                                            val entryCount = entryCountsByDayKey[cell.dayKey] ?: 0
                                            HistoryCalendarDayCell(
                                                cell = cell,
                                                selectable = selectable,
                                                isSelected = isSelected,
                                                isToday = isToday,
                                                entryCount = entryCount,
                                                reduceMotion = reduceMotion,
                                                onClick = {
                                                    if (selectable) {
                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        draftDayKey = cell.dayKey
                                                    }
                                                },
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = fluent.sunken,
                border = BorderStroke(1.dp, fluent.border)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val hasIndicator = draftDate != null && draftEntryCount > 0
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    hasIndicator -> fluent.accent
                                    draftDate != null -> fluent.borderStrong
                                    activeDaysInDisplayedMonth > 0 -> fluent.accent.copy(alpha = 0.55f)
                                    else -> fluent.borderStrong
                                }
                            )
                    )
                    val summaryText = when {
                        draftDate != null && draftEntryCount > 0 -> {
                            val unit = if (draftEntryCount == 1) "entry" else "entries"
                            "${draftDate.format(FULL_DATE_FORMATTER)} \u00B7 $draftEntryCount $unit"
                        }
                        draftDate != null -> {
                            "${draftDate.format(FULL_DATE_FORMATTER)} \u00B7 No history on this date"
                        }
                        selectedDayKey != null -> {
                            "Date filter cleared \u00B7 tap Apply to show all dates"
                        }
                        activeDaysInDisplayedMonth > 0 -> {
                            val unit = if (activeDaysInDisplayedMonth == 1) "active day" else "active days"
                            "$activeDaysInDisplayedMonth $unit in ${displayedMonth.format(SHORT_MONTH_YEAR_FORMATTER)}"
                        }
                        else -> "No history logged in ${displayedMonth.format(SHORT_MONTH_YEAR_FORMATTER)}"
                    }
                    Text(
                        text = summaryText,
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontFeatureSettings = "tnum"
                        ),
                        fontWeight = if (draftDate != null) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (draftDate != null) fluent.textPrimary else fluent.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            val applyLabel = if (draftDayKey == null && selectedDayKey != null) "Show All" else "Apply"
            val clearColors = ButtonDefaults.outlinedButtonColors(
                contentColor = fluent.textPrimary
            )
            val applyColors = ButtonDefaults.buttonColors(
                containerColor = fluent.accent,
                contentColor = fluent.onAccent,
                disabledContainerColor = fluent.sunken,
                disabledContentColor = fluent.textTertiary
            )
            val buttonContentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)

            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val stackButtons = LocalDensity.current.fontScale >= 1.15f && maxWidth < 420.dp
                if (stackButtons) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                onSelectDayKey(draftDayKey)
                                onDismiss()
                            },
                            enabled = canApply,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 46.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = applyColors,
                            contentPadding = buttonContentPadding
                        ) {
                            Text(
                                text = applyLabel,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                onSelectDayKey(null)
                                onDismiss()
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 46.dp),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, fluent.borderStrong),
                            colors = clearColors,
                            contentPadding = buttonContentPadding
                        ) {
                            Text(
                                text = "Clear Date",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = {
                                onSelectDayKey(null)
                                onDismiss()
                            },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 46.dp),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, fluent.borderStrong),
                            colors = clearColors,
                            contentPadding = buttonContentPadding
                        ) {
                            Text(
                                text = "Clear Date",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Button(
                            onClick = {
                                onSelectDayKey(draftDayKey)
                                onDismiss()
                            },
                            enabled = canApply,
                            modifier = Modifier
                                .weight(1.35f)
                                .heightIn(min = 46.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = applyColors,
                            contentPadding = buttonContentPadding
                        ) {
                            Text(
                                text = applyLabel,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}

@Composable
private fun HistoryQuickPill(
    label: String,
    highlighted: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val shape = RoundedCornerShape(999.dp)
    val bgColor = when {
        !enabled -> fluent.sunken
        highlighted -> fluent.accentContainer
        else -> fluent.surface
    }
    val strokeColor = when {
        !enabled -> fluent.border
        highlighted -> fluent.accent
        else -> fluent.borderStrong
    }
    val textColor = when {
        !enabled -> fluent.textTertiary.copy(alpha = 0.45f)
        highlighted -> fluent.accent
        else -> fluent.textSecondary
    }
    Surface(
        modifier = Modifier
            .heightIn(min = 36.dp)
            .clip(shape)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                if (!enabled) disabled()
            }
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClick = onClick
            ),
        shape = shape,
        color = bgColor,
        border = BorderStroke(1.dp, strokeColor)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun HistoryMonthNavButton(
    isNext: Boolean,
    enabled: Boolean,
    isRtl: Boolean,
    reduceMotion: Boolean,
    contentDescription: String,
    onClick: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled && !reduceMotion) 0.86f else 1f,
        animationSpec = if (reduceMotion) {
            LucianMotionTokens.tweenOrInstant(1, reduceMotion = true)
        } else if (pressed) {
            tween(durationMillis = 100, easing = LucianMotionTokens.Ease)
        } else {
            tween(durationMillis = 400, easing = LucianMotionTokens.Overshoot17)
        },
        label = "historyNavPressScale"
    )
    val visualAlpha by animateFloatAsState(
        targetValue = if (enabled) 1f else NAV_DISABLED_ALPHA,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 160,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "historyNavAlpha"
    )
    val tint = if (enabled) fluent.textPrimary else fluent.textTertiary
    val pointsRight = if (isRtl) !isNext else isNext

    Box(
        modifier = Modifier
            .size(44.dp)
            .graphicsLayer {
                val safeScale = scale.coerceAtLeast(0.5f)
                scaleX = safeScale
                scaleY = safeScale
                alpha = LucianMotionTokens.clampUnit(visualAlpha)
            }
            .clip(CircleShape)
            .background(if (enabled) fluent.sunken else Color.Transparent)
            .border(
                width = 1.dp,
                color = if (enabled) fluent.border else Color.Transparent,
                shape = CircleShape
            )
            .semantics(mergeDescendants = true) {
                role = Role.Button
                this.contentDescription = contentDescription
                if (!enabled) disabled()
            }
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Spacer(
            modifier = Modifier
                .size(18.dp)
                .drawWithCache {
                    val strokePx = 2.2.dp.toPx()
                    val cx = size.width * 0.5f
                    val cy = size.height * 0.5f
                    val dx = size.width * 0.16f
                    val dy = size.height * 0.28f
                    val chevron = Path().apply {
                        if (pointsRight) {
                            moveTo(cx - dx, cy - dy)
                            lineTo(cx + dx, cy)
                            lineTo(cx - dx, cy + dy)
                        } else {
                            moveTo(cx + dx, cy - dy)
                            lineTo(cx - dx, cy)
                            lineTo(cx + dx, cy + dy)
                        }
                    }
                    val strokeStyle = Stroke(
                        width = strokePx,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                    onDrawBehind {
                        drawPath(
                            path = chevron,
                            color = tint,
                            style = strokeStyle
                        )
                    }
                }
        )
    }
}

@Composable
private fun HistoryCalendarDayCell(
    cell: CalendarDayCell,
    selectable: Boolean,
    isSelected: Boolean,
    isToday: Boolean,
    entryCount: Int,
    reduceMotion: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()

    val selectionScale = remember { Animatable(if (isSelected) 1f else 0f) }
    val selectionAlpha = remember { Animatable(if (isSelected) 1f else 0f) }
    var previousSelected by remember { mutableStateOf(isSelected) }

    LaunchedEffect(isSelected, reduceMotion) {
        if (isSelected == previousSelected) {
            selectionScale.snapTo(if (isSelected) 1f else 0f)
            selectionAlpha.snapTo(if (isSelected) 1f else 0f)
            return@LaunchedEffect
        }
        previousSelected = isSelected
        if (reduceMotion) {
            selectionScale.snapTo(if (isSelected) 1f else 0f)
            selectionAlpha.snapTo(if (isSelected) 1f else 0f)
        } else if (isSelected) {
            selectionScale.snapTo(SELECTION_INITIAL_SCALE)
            selectionAlpha.snapTo(0f)
            launch {
                selectionScale.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = SELECTION_SPRING_DURATION_MS,
                        easing = LucianMotionTokens.CalendarPickEase
                    )
                )
            }
            launch {
                selectionAlpha.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = 200,
                        easing = LucianMotionTokens.Ease
                    )
                )
            }
        } else {
            launch {
                selectionScale.animateTo(
                    targetValue = SELECTION_INITIAL_SCALE,
                    animationSpec = tween(
                        durationMillis = 160,
                        easing = LucianMotionTokens.Ease
                    )
                )
            }
            launch {
                selectionAlpha.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(
                        durationMillis = 150,
                        easing = LucianMotionTokens.Ease
                    )
                )
            }
        }
    }

    val pressScale by animateFloatAsState(
        targetValue = if (pressed && selectable && !reduceMotion) 0.90f else 1f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 120,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "historyDayPressScale"
    )

    val dayTextColor by animateColorAsState(
        targetValue = when {
            !selectable -> fluent.textTertiary.copy(alpha = FUTURE_DAY_ALPHA)
            isSelected -> fluent.onAccent
            isToday -> fluent.accent
            else -> fluent.textPrimary
        },
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 200,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "historyDayTextColor"
    )

    val dotColor by animateColorAsState(
        targetValue = if (isSelected) fluent.onAccent else fluent.accent,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 200,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "historyDayDotColor"
    )

    val accessibilityLabel = remember(cell.date, entryCount, isSelected, isToday, selectable) {
        formatHistoryDateSemantics(
            date = cell.date,
            entryCount = entryCount,
            isSelected = isSelected,
            isToday = isToday,
            isSelectable = selectable
        )
    }

    val hasActivityDot = selectable && entryCount > 0

    Box(
        modifier = modifier
            .height(42.dp)
            .graphicsLayer {
                val safePress = pressScale.coerceAtLeast(0.75f)
                scaleX = safePress
                scaleY = safePress
            }
            .semantics(mergeDescendants = true) {
                role = Role.Button
                selected = isSelected
                contentDescription = accessibilityLabel
                if (!selectable) disabled()
            }
            .clickable(
                enabled = selectable,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        if (isToday && !isSelected) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .border(
                        width = 1.5.dp,
                        color = fluent.accent.copy(alpha = 0.65f),
                        shape = CircleShape
                    )
            )
        }

        Box(
            modifier = Modifier
                .size(38.dp)
                .graphicsLayer {
                    val s = selectionScale.value.coerceAtLeast(0f)
                    scaleX = s
                    scaleY = s
                    alpha = LucianMotionTokens.clampUnit(selectionAlpha.value)
                }
                .clip(CircleShape)
                .background(fluent.accent)
        )

        Box(
            modifier = Modifier.size(38.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = cell.dayOfMonth.toString(),
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = 13.sp,
                    fontFeatureSettings = "tnum"
                ),
                fontWeight = if (isSelected || isToday) FontWeight.Bold else FontWeight.Medium,
                color = dayTextColor,
                maxLines = 1,
                modifier = Modifier
                    .clearAndSetSemantics {}
                    .padding(bottom = if (hasActivityDot) 3.dp else 0.dp)
            )
            if (hasActivityDot) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 4.dp)
                        .size(4.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
            }
        }
    }
}
