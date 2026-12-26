package com.kana.meta.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.kana.meta.data.prefs.AutoBackupFrequency
import com.kana.meta.data.prefs.RandomHistoryItem
import com.kana.meta.data.storage.BackupRestoreMode
import com.kana.meta.data.storage.LocalBackupEntry
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kana.meta.BuildConfig
import com.kana.meta.R
import com.kana.meta.core.model.ReadingStatus
import com.kana.meta.core.policy.ChangePageDraftPolicy
import kotlinx.coroutines.launch
import com.kana.meta.core.policy.OtaUpdatePolicy
import com.kana.meta.core.util.FormattingUtils
import com.kana.meta.data.update.AppUpdateUiState
import com.kana.meta.data.update.OtaPhase
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LocalSessionLocked
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun FluentSheetDragHandle() {
    val fluent = LocalFluentColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp, bottom = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .width(40.dp)
                .height(4.dp)
                .clip(CircleShape)
                .background(fluent.borderStrong)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FluentModalBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: androidx.compose.material3.SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
    containerColor: Color = LocalFluentColors.current.surfaceElevated,
    contentColor: Color = LocalFluentColors.current.textPrimary,
    dragHandle: (@Composable () -> Unit)? = { FluentSheetDragHandle() },
    dismissEnabled: Boolean = true,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit
) {
    if (LocalSessionLocked.current) return
    val portalHost = LocalModalSheetHost.current
    if (portalHost != null) {
        val sheetId = remember { java.util.UUID.randomUUID().toString() }
        SideEffect {
            portalHost.upsertAndOpen(
                id = sheetId,
                modifier = modifier,
                shape = shape,
                containerColor = containerColor,
                contentColor = contentColor,
                dragHandle = dragHandle,
                dismissEnabled = dismissEnabled,
                onDismissRequest = onDismissRequest,
                content = content
            )
        }
        DisposableEffect(portalHost, sheetId) {
            onDispose {
                portalHost.requestCallerExit(sheetId)
            }
        }
        return
    }
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        sheetState = sheetState,
        shape = shape,
        containerColor = containerColor,
        contentColor = contentColor,
        dragHandle = dragHandle,
        content = content
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChangePageSheet(
    currentPage: Int,
    totalPages: Int,
    onDismiss: () -> Unit,
    onJumpToPage: (Int) -> Unit
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val safeTotal = totalPages.coerceAtLeast(1)
    val safeCurrent = currentPage.coerceIn(1, safeTotal)
    var pageField by remember(safeCurrent, safeTotal) {
        val initialText = safeCurrent.toString()
        mutableStateOf(TextFieldValue(initialText, TextRange(initialText.length)))
    }
    var isFieldFocused by remember { mutableStateOf(false) }
    val pageFieldFocusRequester = remember { FocusRequester() }
    val numberRollOffset = remember { Animatable(0f) }
    val wallNudgeMinus = remember { Animatable(0f) }
    val wallNudgePlus = remember { Animatable(0f) }

    val validDraft = remember(pageField.text, safeTotal) {
        ChangePageDraftPolicy.parseValidDraftPage(pageField.text, safeTotal)
    }
    val outOfRange = remember(pageField.text, safeTotal) {
        ChangePageDraftPolicy.isOutOfRangeInput(pageField.text, safeTotal)
    }
    val canSubmit = remember(pageField.text, safeCurrent, safeTotal) {
        ChangePageDraftPolicy.canSubmitDraft(pageField.text, safeCurrent, safeTotal)
    }
    val effectiveNumeric = validDraft ?: safeCurrent
    val atMin = effectiveNumeric <= 1
    val atMax = effectiveNumeric >= safeTotal

    fun triggerWallNudge(target: Animatable<Float, *>, direction: Float) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        if (reduceMotion) return
        scope.launch {
            target.snapTo(0f)
            target.animateTo(direction * 4f, tween(55, easing = LucianMotionTokens.Ease))
            target.animateTo(0f, tween(160, easing = LucianMotionTokens.Spring))
        }
    }

    fun applySteppedPage(nextPage: Int, rollDir: Int) {
        val clamped = nextPage.coerceIn(1, safeTotal)
        val txt = clamped.toString()
        pageField = TextFieldValue(txt, TextRange(txt.length))
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        if (!isFieldFocused && !reduceMotion && rollDir != 0) {
            scope.launch {
                numberRollOffset.snapTo(rollDir * 14f)
                numberRollOffset.animateTo(0f, tween(210, easing = LucianMotionTokens.Spring))
            }
        }
    }

    fun commitAndClose() {
        val target = validDraft ?: return
        if (!canSubmit) return
        onJumpToPage(target)
        onDismiss()
    }

    val barBorderColor by animateColorAsState(
        targetValue = when {
            outOfRange -> fluent.danger
            isFieldFocused -> fluent.accent
            else -> fluent.border
        },
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 160,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "changePageBarBorder"
    )

    FluentModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = fluent.surfaceElevated,
        contentColor = fluent.textPrimary,
        dragHandle = { FluentSheetDragHandle() },
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
    ) {
        GlobalImeDismissHost(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Jump to Page",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = fluent.textPrimary
                    )
                    Text(
                        text = "of $safeTotal",
                        style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                        color = fluent.textSecondary
                    )
                }

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp),
                    shape = RoundedCornerShape(16.dp),
                    color = fluent.surface,
                    border = BorderStroke(1.dp, barBorderColor)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        ChangePageBoundaryButton(
                            isFirst = true,
                            enabled = !atMin,
                            reduceMotion = reduceMotion,
                            onClick = {
                                if (atMin) {
                                    triggerWallNudge(wallNudgeMinus, -1f)
                                } else {
                                    applySteppedPage(1, -1)
                                }
                            }
                        )
                        ChangePageStepButton(
                            iconRes = R.drawable.ic_remove,
                            contentDescription = "Previous page",
                            enabled = !atMin,
                            reduceMotion = reduceMotion,
                            nudgeX = { wallNudgeMinus.value },
                            onClick = {
                                if (atMin) {
                                    triggerWallNudge(wallNudgeMinus, -1f)
                                } else {
                                    applySteppedPage(effectiveNumeric - 1, -1)
                                }
                            }
                        )
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxSize()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) {
                                    pageFieldFocusRequester.requestFocus()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            BasicTextField(
                                value = pageField,
                                onValueChange = { raw ->
                                    val digitsOnly = raw.text.filter { it.isDigit() }.take(6)
                                    val nextSel = if (digitsOnly.length != raw.text.length) {
                                        TextRange(digitsOnly.length)
                                    } else {
                                        raw.selection
                                    }
                                    pageField = raw.copy(text = digitsOnly, selection = nextSel)
                                },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.headlineSmall.copy(
                                    fontSize = 26.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFeatureSettings = "tnum",
                                    textAlign = TextAlign.Center,
                                    color = if (outOfRange) fluent.danger else fluent.textPrimary
                                ),
                                cursorBrush = SolidColor(fluent.accent),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Number,
                                    imeAction = ImeAction.Go
                                ),
                                keyboardActions = KeyboardActions(
                                    onGo = { commitAndClose() }
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(pageFieldFocusRequester)
                                    .onFocusChanged { state ->
                                        val nowFocused = state.isFocused
                                        if (nowFocused && !isFieldFocused) {
                                            val txt = pageField.text
                                            pageField = pageField.copy(selection = TextRange(0, txt.length))
                                        }
                                        isFieldFocused = nowFocused
                                    }
                                    .registerFocusedTextFieldBounds()
                                    .graphicsLayer {
                                        val off = numberRollOffset.value
                                        translationY = off
                                        alpha = (1f - kotlin.math.abs(off) / 28f).coerceIn(0.35f, 1f)
                                    },
                                decorationBox = { innerTextField ->
                                    Box(
                                        modifier = Modifier.fillMaxWidth(),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (pageField.text.isEmpty()) {
                                            Text(
                                                text = safeCurrent.toString(),
                                                style = MaterialTheme.typography.headlineSmall.copy(
                                                    fontSize = 26.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFeatureSettings = "tnum",
                                                    textAlign = TextAlign.Center
                                                ),
                                                color = fluent.textTertiary.copy(alpha = 0.45f)
                                            )
                                        }
                                        innerTextField()
                                    }
                                }
                            )
                        }
                        ChangePageStepButton(
                            iconRes = R.drawable.ic_add,
                            contentDescription = "Next page",
                            enabled = !atMax,
                            reduceMotion = reduceMotion,
                            nudgeX = { wallNudgePlus.value },
                            onClick = {
                                if (atMax) {
                                    triggerWallNudge(wallNudgePlus, 1f)
                                } else {
                                    applySteppedPage(effectiveNumeric + 1, 1)
                                }
                            }
                        )
                        ChangePageBoundaryButton(
                            isFirst = false,
                            enabled = !atMax,
                            reduceMotion = reduceMotion,
                            onClick = {
                                if (atMax) {
                                    triggerWallNudge(wallNudgePlus, 1f)
                                } else {
                                    applySteppedPage(safeTotal, 1)
                                }
                            }
                        )
                    }
                }

                if (outOfRange) {
                    Text(
                        text = "1 – $safeTotal",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = fluent.danger,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp)
                    )
                }

                if (safeTotal > 2) {
                    Slider(
                        value = effectiveNumeric.toFloat(),
                        onValueChange = { rawValue ->
                            val rounded = kotlin.math.round(rawValue).toInt().coerceIn(1, safeTotal)
                            val txt = rounded.toString()
                            if (pageField.text != txt) {
                                pageField = TextFieldValue(txt, TextRange(txt.length))
                            }
                        },
                        valueRange = 1f..safeTotal.toFloat(),
                        colors = SliderDefaults.colors(
                            thumbColor = fluent.accent,
                            activeTrackColor = fluent.accent,
                            inactiveTrackColor = fluent.borderStrong.copy(alpha = 0.55f)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 14.dp)
                    )
                } else {
                    Spacer(Modifier.height(16.dp))
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, fluent.borderStrong)
                    ) {
                        Text(
                            text = "Cancel",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Button(
                        onClick = { commitAndClose() },
                        enabled = canSubmit,
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = fluent.accent,
                            contentColor = fluent.onAccent
                        )
                    ) {
                        Text(
                            text = if (validDraft != null) "Go to Page $validDraft" else "Go to Page",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
        }
    }
}

@Composable
private fun ChangePageStepButton(
    iconRes: Int,
    contentDescription: String,
    enabled: Boolean,
    reduceMotion: Boolean,
    nudgeX: () -> Float,
    onClick: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled && !reduceMotion) 0.90f else 1f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = if (pressed) 80 else 220,
            easing = if (pressed) LucianMotionTokens.Ease else LucianMotionTokens.Spring,
            reduceMotion = reduceMotion
        ),
        label = "changePageStepScale"
    )
    Box(
        modifier = Modifier
            .size(40.dp)
            .graphicsLayer {
                translationX = nudgeX()
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.36f
            }
            .clip(CircleShape)
            .background(if (pressed && enabled) fluent.accentContainer else fluent.sunken)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClickLabel = contentDescription,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            tint = fluent.textPrimary,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun ChangePageBoundaryButton(
    isFirst: Boolean,
    enabled: Boolean,
    reduceMotion: Boolean,
    onClick: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled && !reduceMotion) 0.90f else 1f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = if (pressed) 80 else 220,
            easing = if (pressed) LucianMotionTokens.Ease else LucianMotionTokens.Spring,
            reduceMotion = reduceMotion
        ),
        label = "changePageBoundaryScale"
    )
    val tint = if (enabled) fluent.textSecondary else fluent.textTertiary
    Box(
        modifier = Modifier
            .size(40.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.34f
            }
            .clip(CircleShape)
            .background(if (pressed && enabled) fluent.sunken else Color.Transparent)
            .semantics {
                contentDescription = if (isFirst) "First page" else "Last page"
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Spacer(
            modifier = Modifier
                .size(16.dp)
                .drawWithCache {
                    val w = size.width
                    val h = size.height
                    val stroke = Stroke(
                        width = 1.8.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                    val path = Path().apply {
                        if (isFirst) {
                            moveTo(w * 0.24f, h * 0.22f)
                            lineTo(w * 0.24f, h * 0.78f)
                            moveTo(w * 0.76f, h * 0.22f)
                            lineTo(w * 0.44f, h * 0.50f)
                            lineTo(w * 0.76f, h * 0.78f)
                        } else {
                            moveTo(w * 0.24f, h * 0.22f)
                            lineTo(w * 0.56f, h * 0.50f)
                            lineTo(w * 0.24f, h * 0.78f)
                            moveTo(w * 0.76f, h * 0.22f)
                            lineTo(w * 0.76f, h * 0.78f)
                        }
                    }
                    onDrawBehind {
                        drawPath(path = path, color = tint, style = stroke)
                    }
                }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RangeDownloadSheet(
    totalPages: Int,
    onDismiss: () -> Unit,
    onConfirmRange: (Int, Int) -> Unit,
    onVerifyAndRepair: (() -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    val safeTotal = totalPages.coerceAtLeast(1)
    var startPage by remember(safeTotal) { mutableIntStateOf(1) }
    var endPage by remember(safeTotal) { mutableIntStateOf(safeTotal) }

    FluentModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = fluent.surfaceElevated,
        contentColor = fluent.textPrimary,
        dragHandle = { FluentSheetDragHandle() },
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Download Page Range",
                style = MaterialTheme.typography.titleLarge,
                color = fluent.textPrimary
            )
            Text(
                text = "Choose the inclusive page range to download.",
                style = MaterialTheme.typography.bodySmall,
                color = fluent.textSecondary
            )
            Text(
                text = "From page",
                style = MaterialTheme.typography.labelLarge,
                color = fluent.textSecondary
            )
            FluentSlider(
                value = startPage.toFloat(),
                onValueChange = { v ->
                    val next = v.roundToInt().coerceIn(1, safeTotal)
                    startPage = next
                    if (endPage < next) endPage = next
                },
                valueRange = 1f..safeTotal.toFloat(),
                valueLabel = "P$startPage"
            )
            Text(
                text = "To page",
                style = MaterialTheme.typography.labelLarge,
                color = fluent.textSecondary
            )
            FluentSlider(
                value = endPage.toFloat(),
                onValueChange = { v ->
                    val next = v.roundToInt().coerceIn(startPage, safeTotal)
                    endPage = next
                },
                valueRange = 1f..safeTotal.toFloat(),
                valueLabel = "P$endPage"
            )
            val downloadLabel = "Download (${endPage - startPage + 1} pages)"
            val downloadButtonColors = ButtonDefaults.buttonColors(
                containerColor = fluent.accent,
                contentColor = fluent.onAccent
            )
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val stackButtons = LocalDensity.current.fontScale >= 1.15f && maxWidth < 420.dp
                if (stackButtons) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                onConfirmRange(startPage, endPage)
                                onDismiss()
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = downloadButtonColors
                        ) {
                            Text(
                                text = downloadLabel,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        OutlinedButton(
                            onClick = onDismiss,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(
                                text = "Cancel",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = onDismiss,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(
                                text = "Cancel",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Button(
                            onClick = {
                                onConfirmRange(startPage, endPage)
                                onDismiss()
                            },
                            modifier = Modifier.weight(1.4f),
                            shape = RoundedCornerShape(12.dp),
                            colors = downloadButtonColors
                        ) {
                            Text(
                                text = downloadLabel,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
            if (onVerifyAndRepair != null) {
                OutlinedButton(
                    onClick = {
                        onVerifyAndRepair()
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Verify & Repair Saved Pages")
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

private data class StatusColorSwatch(
    val name: String,
    val color: Color
)

private val FluentStatusSwatches = listOf(
    StatusColorSwatch("Cobalt", Color(0xFF2563EB)),
    StatusColorSwatch("Emerald", Color(0xFF059669)),
    StatusColorSwatch("Amber", Color(0xFFD97706)),
    StatusColorSwatch("Crimson", Color(0xFFDC2626)),
    StatusColorSwatch("Violet", Color(0xFF7C3AED)),
    StatusColorSwatch("Rose", Color(0xFFDB2777)),
    StatusColorSwatch("Teal", Color(0xFF0891B2)),
    StatusColorSwatch("Indigo", Color(0xFF4F46E5))
)

private fun isSameSwatchColor(firstArgb: Int, secondArgb: Int): Boolean {
    val dr = abs(android.graphics.Color.red(firstArgb) - android.graphics.Color.red(secondArgb))
    val dg = abs(android.graphics.Color.green(firstArgb) - android.graphics.Color.green(secondArgb))
    val db = abs(android.graphics.Color.blue(firstArgb) - android.graphics.Color.blue(secondArgb))
    return dr <= 3 && dg <= 3 && db <= 3
}

private val HueSpectrumBrush = Brush.horizontalGradient(
    listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ReadingStatusSheet(
    statuses: List<ReadingStatus>,
    currentStatusName: String?,
    onDismiss: () -> Unit,
    onSelectStatus: (ReadingStatus?) -> Unit,
    onCreateStatus: (String, Int) -> Unit,
    editingStatus: ReadingStatus? = null,
    onUpdateStatus: ((oldName: String, newName: String, colorArgb: Int) -> Unit)? = null,
    initialCreateMode: Boolean = false
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val editKeyName = editingStatus?.name
    val editKeyColor = editingStatus?.colorArgb
    var showCreate by rememberSaveable(editKeyName, editKeyColor, initialCreateMode) {
        mutableStateOf(editingStatus != null || initialCreateMode)
    }
    var newName by rememberSaveable(editKeyName, editKeyColor) {
        mutableStateOf(editingStatus?.name.orEmpty())
    }
    var hue by rememberSaveable(editKeyName, editKeyColor) {
        val hsv = FloatArray(3)
        if (editingStatus != null) android.graphics.Color.colorToHSV(editingStatus.colorArgb, hsv)
        mutableFloatStateOf(if (editingStatus != null) hsv[0] else 215f)
    }
    var sat by rememberSaveable(editKeyName, editKeyColor) {
        val hsv = FloatArray(3)
        if (editingStatus != null) android.graphics.Color.colorToHSV(editingStatus.colorArgb, hsv)
        mutableFloatStateOf(if (editingStatus != null) hsv[1].coerceIn(0.1f, 1f) else 0.78f)
    }
    var value by rememberSaveable(editKeyName, editKeyColor) {
        val hsv = FloatArray(3)
        if (editingStatus != null) android.graphics.Color.colorToHSV(editingStatus.colorArgb, hsv)
        mutableFloatStateOf(if (editingStatus != null) hsv[2].coerceIn(0.2f, 1f) else 0.88f)
    }
    val pickedColor = remember(hue, sat, value) { Color.hsv(hue, sat, value) }
    val pickedArgb = pickedColor.toArgb()

    FluentModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = fluent.surfaceElevated,
        contentColor = fluent.textPrimary,
        dragHandle = { FluentSheetDragHandle() },
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
    ) {
        GlobalImeDismissHost(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = if (editingStatus != null) "Edit Status" else "Reading Status",
                        style = MaterialTheme.typography.titleLarge,
                        color = fluent.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (editingStatus == null) {
                        TextButton(onClick = { showCreate = !showCreate }) {
                            Text(
                                text = if (showCreate) "Back to list" else "+ New status",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    DirectionalContentTransition(
                        targetState = showCreate,
                        orderSelector = { if (it) 1 else 0 },
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateContentSize(
                                animationSpec = LucianMotionTokens.tweenOrInstant(
                                    durationMillis = 260,
                                    easing = LucianMotionTokens.Ease,
                                    reduceMotion = reduceMotion
                                )
                            ),
                        label = "readingStatusSheetMode"
                    ) { creating ->
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            if (!creating) {
                                StatusRowOption(
                                    name = "No status",
                                    dotColor = fluent.borderStrong,
                                    selected = currentStatusName.isNullOrBlank(),
                                    onClick = {
                                        onSelectStatus(null)
                                        onDismiss()
                                    }
                                )
                                statuses.forEach { st ->
                                    StatusRowOption(
                                        name = st.name,
                                        dotColor = Color(st.colorArgb),
                                        selected = currentStatusName.equals(st.name, ignoreCase = true),
                                        onClick = {
                                            onSelectStatus(st)
                                            onDismiss()
                                        }
                                    )
                                }
                            } else {
                                OutlinedTextField(
                                    value = newName,
                                    onValueChange = { newName = it },
                                    label = { Text("Status name") },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .registerFocusedTextFieldBounds()
                                )
                                Text(
                                    text = "Swatches",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = fluent.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                FlowRow(
                                    modifier = Modifier.selectableGroup(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    FluentStatusSwatches.forEach { swatch ->
                                        val isSelected = isSameSwatchColor(pickedArgb, swatch.color.toArgb())
                                        Box(
                                            modifier = Modifier
                                                .size(36.dp)
                                                .clip(CircleShape)
                                                .background(swatch.color)
                                                .border(
                                                    width = if (isSelected) 2.5.dp else 1.5.dp,
                                                    color = if (isSelected) fluent.textPrimary else fluent.borderStrong,
                                                    shape = CircleShape
                                                )
                                                .selectable(
                                                    selected = isSelected,
                                                    role = Role.RadioButton,
                                                    onClick = {
                                                        val hsv = FloatArray(3)
                                                        android.graphics.Color.colorToHSV(swatch.color.toArgb(), hsv)
                                                        hue = hsv[0]
                                                        sat = hsv[1].coerceIn(0.1f, 1f)
                                                        value = hsv[2].coerceIn(0.2f, 1f)
                                                    }
                                                )
                                                .semantics {
                                                    contentDescription = swatch.name
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (isSelected) {
                                                Icon(
                                                    painter = painterResource(R.drawable.ic_check),
                                                    contentDescription = null,
                                                    tint = Color.White,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clip(CircleShape)
                                            .background(pickedColor)
                                            .border(1.5.dp, fluent.borderStrong, CircleShape)
                                    )
                                    Text(
                                        text = "Custom HSV Color",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = fluent.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(10.dp)
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(HueSpectrumBrush)
                                )
                                Slider(
                                    value = hue,
                                    onValueChange = { hue = it },
                                    valueRange = 0f..360f,
                                    colors = SliderDefaults.colors(
                                        thumbColor = pickedColor,
                                        activeTrackColor = pickedColor
                                    )
                                )
                                FluentSlider(
                                    value = sat,
                                    onValueChange = { sat = it },
                                    valueRange = 0.1f..1f,
                                    valueLabel = "S ${(sat * 100).roundToInt()}%"
                                )
                                FluentSlider(
                                    value = value,
                                    onValueChange = { value = it },
                                    valueRange = 0.2f..1f,
                                    valueLabel = "V ${(value * 100).roundToInt()}%"
                                )
                                Button(
                                    onClick = {
                                        val trimmed = newName.trim()
                                        if (trimmed.isNotEmpty()) {
                                            if (editingStatus != null && onUpdateStatus != null) {
                                                onUpdateStatus(editingStatus.name, trimmed, pickedArgb)
                                                onDismiss()
                                            } else {
                                                onCreateStatus(trimmed, pickedArgb)
                                                showCreate = false
                                                newName = ""
                                            }
                                        }
                                    },
                                    enabled = newName.trim().isNotEmpty(),
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = fluent.accent,
                                        contentColor = fluent.onAccent
                                    )
                                ) {
                                    Text(
                                        text = if (editingStatus != null) "Save Changes" else "Create Status",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
    }
}

@Composable
private fun StatusRowOption(
    name: String,
    dotColor: Color,
    selected: Boolean,
    onClick: () -> Unit
) {
    val fluent = LocalFluentColors.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) fluent.accentContainer else fluent.surfaceElevated,
        border = BorderStroke(1.dp, if (selected) fluent.accent else fluent.border)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(14.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = fluent.textPrimary,
                modifier = Modifier.weight(1f)
            )
            if (selected) {
                Icon(
                    painter = painterResource(R.drawable.ic_check),
                    contentDescription = null,
                    tint = fluent.accent,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FavoriteSyncSheet(
    loggedIn: Boolean,
    syncing: Boolean,
    statusMessage: String,
    onDismiss: () -> Unit,
    onRunTwoWaySync: () -> Unit
) {
    val fluent = LocalFluentColors.current
    FluentModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = fluent.surfaceElevated,
        contentColor = fluent.textPrimary,
        dragHandle = { FluentSheetDragHandle() },
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Favorite Sync",
                style = MaterialTheme.typography.titleLarge,
                color = fluent.textPrimary
            )
            Text(
                text = if (loggedIn) {
                    "Syncs favorites added or removed on this device with your nhentai account in both directions."
                } else {
                    "Sign in with your nhentai account or API key to enable two-way favorite sync."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = fluent.textSecondary
            )
            if (statusMessage.isNotBlank()) {
                FluentCard(backgroundColor = fluent.surfaceElevated) {
                    Text(
                        text = statusMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = fluent.textPrimary
                    )
                }
            }
            Button(
                onClick = onRunTwoWaySync,
                enabled = loggedIn && !syncing,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = fluent.accent,
                    contentColor = fluent.onAccent
                )
            ) {
                Text(if (syncing) "Syncing..." else "Run Two-Way Sync")
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupMigrationSheet(
    onDismiss: () -> Unit,
    onExportZip: () -> Unit,
    onImportZip: (BackupRestoreMode) -> Unit,
    restoreMode: BackupRestoreMode = BackupRestoreMode.MERGE,
    onRestoreModeChange: (BackupRestoreMode) -> Unit = {},
    autoBackupFrequency: AutoBackupFrequency = AutoBackupFrequency.OFF,
    lastAutoBackupMillis: Long = 0L,
    onUpdateAutoBackupFrequency: (AutoBackupFrequency) -> Unit = {},
    onCreateLocalAutoBackupNow: (() -> Unit)? = null,
    localBackups: List<LocalBackupEntry> = emptyList(),
    onRestoreLocalBackup: ((LocalBackupEntry, BackupRestoreMode) -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val frequencySegments = remember {
        AutoBackupFrequency.entries.map { freq ->
            FluentTabSegment(
                key = freq.name,
                label = freq.label
            )
        }
    }
    val selectedFrequencyIndex = AutoBackupFrequency.entries
        .indexOf(autoBackupFrequency)
        .coerceAtLeast(0)
    val restoreCallback = onRestoreLocalBackup

    FluentModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = fluent.surfaceElevated,
        contentColor = fluent.textPrimary,
        dragHandle = { FluentSheetDragHandle() },
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .animateContentSize(
                    animationSpec = LucianMotionTokens.tweenOrInstant(
                        durationMillis = 260,
                        easing = LucianMotionTokens.Ease,
                        reduceMotion = reduceMotion
                    )
                )
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Backup & Restore",
                style = MaterialTheme.typography.titleLarge,
                color = fluent.textPrimary
            )
            Text(
                text = "Verified ZIP backups include all 11 database tables, settings, tag filters, personal notes, bookmarks, and reading insights while staying 100% compatible with legacy NClientV3.",
                style = MaterialTheme.typography.bodySmall,
                color = fluent.textSecondary
            )

            Text(
                text = "Restore Mode",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = fluent.textPrimary
            )
            BackupRestoreModeSelector(
                selectedMode = restoreMode,
                onSelectMode = onRestoreModeChange,
                modifier = Modifier.fillMaxWidth(),
                highlightReplaceDanger = false
            )

            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val stackActionButtons = LocalDensity.current.fontScale >= 1.15f && maxWidth < 420.dp
                if (stackActionButtons) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                onExportZip()
                                onDismiss()
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = fluent.accent,
                                contentColor = fluent.onAccent
                            )
                        ) {
                            Text(
                                text = "Export ZIP",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                onImportZip(restoreMode)
                                onDismiss()
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(
                                text = "Import ZIP",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                onImportZip(restoreMode)
                                onDismiss()
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(
                                text = "Import ZIP",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Button(
                            onClick = {
                                onExportZip()
                                onDismiss()
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = fluent.accent,
                                contentColor = fluent.onAccent
                            )
                        ) {
                            Text(
                                text = "Export ZIP",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Rolling Auto-Backup (Keeps Latest 4)",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = fluent.textPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    if (lastAutoBackupMillis > 0L) {
                        Text(
                            text = "Last: ${FormattingUtils.formatShortDate(lastAutoBackupMillis)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = fluent.textSecondary
                        )
                    }
                }
                FluentSegmentedTabPill(
                    segments = frequencySegments,
                    selectedIndex = selectedFrequencyIndex,
                    onSelectIndex = { index ->
                        AutoBackupFrequency.entries.getOrNull(index)?.let(onUpdateAutoBackupFrequency)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    scrollable = false
                )
                if (onCreateLocalAutoBackupNow != null) {
                    OutlinedButton(
                        onClick = onCreateLocalAutoBackupNow,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            text = "Save Snapshot Now",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            FluentExpandableSection(
                visible = localBackups.isNotEmpty() && restoreCallback != null,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateContentSize(
                            animationSpec = LucianMotionTokens.tweenOrInstant(
                                durationMillis = 260,
                                easing = LucianMotionTokens.Ease,
                                reduceMotion = reduceMotion
                            )
                        ),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Local Snapshots (${localBackups.size})",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = fluent.textPrimary
                    )
                    localBackups.take(6).forEach { entry ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(11.dp),
                            color = fluent.surface,
                            border = BorderStroke(1.dp, fluent.border)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = if (entry.isPreRestoreSnapshot) "Safety · ${entry.name}" else entry.name,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = fluent.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${FormattingUtils.formatByteSize(entry.sizeBytes)} · ${FormattingUtils.formatShortDate(entry.modifiedAtMillis)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = fluent.textSecondary
                                    )
                                }
                                TextButton(
                                    onClick = {
                                        restoreCallback?.invoke(entry, restoreMode)
                                        onDismiss()
                                    }
                                ) {
                                    Text("Restore")
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun BackupRestoreModeSelector(
    selectedMode: BackupRestoreMode,
    onSelectMode: (BackupRestoreMode) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    highlightReplaceDanger: Boolean = false
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val segments = remember(fluent.accent, fluent.danger, fluent.warning, highlightReplaceDanger) {
        listOf(
            FluentTabSegment(
                key = BackupRestoreMode.MERGE.name,
                label = "Merge",
                accentDotColor = fluent.accent
            ),
            FluentTabSegment(
                key = BackupRestoreMode.REPLACE.name,
                label = "Replace All",
                accentDotColor = if (highlightReplaceDanger) fluent.danger else fluent.warning
            )
        )
    }
    val selectedIndex = BackupRestoreMode.entries.indexOf(selectedMode).coerceAtLeast(0)
    val isReplace = selectedMode == BackupRestoreMode.REPLACE
    val cardBg by animateColorAsState(
        targetValue = when {
            isReplace && highlightReplaceDanger -> fluent.danger.copy(alpha = 0.12f)
            isReplace -> fluent.surface
            else -> fluent.accentContainer
        },
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 220,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "backupRestoreModeBg"
    )
    val cardBorder by animateColorAsState(
        targetValue = when {
            isReplace && highlightReplaceDanger -> fluent.danger
            else -> fluent.accent
        },
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 220,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "backupRestoreModeBorder"
    )
    val titleColor by animateColorAsState(
        targetValue = when {
            isReplace && highlightReplaceDanger -> fluent.danger
            else -> fluent.accent
        },
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 220,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "backupRestoreModeTitle"
    )

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FluentSegmentedTabPill(
            segments = segments,
            selectedIndex = selectedIndex,
            onSelectIndex = { idx ->
                if (enabled) {
                    BackupRestoreMode.entries.getOrNull(idx)?.let(onSelectMode)
                }
            },
            modifier = Modifier.fillMaxWidth(),
            scrollable = false
        )
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(
                    animationSpec = LucianMotionTokens.tweenOrInstant(
                        durationMillis = 240,
                        easing = LucianMotionTokens.Ease,
                        reduceMotion = reduceMotion
                    )
                ),
            shape = RoundedCornerShape(12.dp),
            color = cardBg,
            border = BorderStroke(1.dp, cardBorder)
        ) {
            DirectionalContentTransition(
                targetState = selectedMode,
                orderSelector = { it.ordinal },
                modifier = Modifier.fillMaxWidth(),
                slideDistance = 20.dp,
                label = "backupRestoreModeSummary"
            ) { mode ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = mode.label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = titleColor
                    )
                    Text(
                        text = mode.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = fluent.textSecondary
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupRestoreDiffPreviewSheet(
    preview: com.kana.meta.data.storage.BackupDiffPreview,
    selectedMode: BackupRestoreMode,
    onSelectMode: (BackupRestoreMode) -> Unit,
    restoring: Boolean,
    onDismiss: () -> Unit,
    onConfirmRestore: (BackupRestoreMode) -> Unit
) {
    val fluent = LocalFluentColors.current
    FluentModalBottomSheet(
        onDismissRequest = {
            if (!restoring) onDismiss()
        },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = fluent.surfaceElevated,
        contentColor = fluent.textPrimary,
        dragHandle = { FluentSheetDragHandle() },
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = "Confirm Backup Restore",
                    style = MaterialTheme.typography.titleLarge,
                    color = fluent.textPrimary
                )
                Text(
                    text = "${preview.displayName} · ${FormattingUtils.formatByteSize(preview.sizeBytes)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = fluent.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = fluent.surface,
                    border = BorderStroke(1.dp, fluent.border)
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Data Category",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1.3f)
                            )
                            Text(
                                text = "Backup ZIP",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.accent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(0.85f)
                            )
                            Text(
                                text = "This Device",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(0.85f)
                            )
                        }
                        HorizontalDivider(color = fluent.border)
                        BackupDiffMetricRow(
                            label = "Favorites",
                            backupValue = preview.backupCounts.favorites.toString(),
                            deviceValue = preview.deviceCounts.favorites.toString()
                        )
                        BackupDiffMetricRow(
                            label = "Reading History",
                            backupValue = preview.backupCounts.history.toString(),
                            deviceValue = preview.deviceCounts.history.toString()
                        )
                        BackupDiffMetricRow(
                            label = "Reading Statuses",
                            backupValue = preview.backupCounts.statuses.toString(),
                            deviceValue = preview.deviceCounts.statuses.toString()
                        )
                        BackupDiffMetricRow(
                            label = "Notes & Stats",
                            backupValue = "${preview.backupCounts.notesAndBookmarks} / ${preview.backupCounts.insightsDays}d",
                            deviceValue = "${preview.deviceCounts.notesAndBookmarks} / ${preview.deviceCounts.insightsDays}d"
                        )
                    }
                }

                BackupRestoreModeSelector(
                    selectedMode = selectedMode,
                    onSelectMode = onSelectMode,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !restoring,
                    highlightReplaceDanger = true
                )
            }

            val reduceMotion = LocalReduceMotion.current
            val confirmText = when {
                restoring -> "Restoring..."
                selectedMode == BackupRestoreMode.MERGE -> "Merge Backup"
                else -> "Replace All Data"
            }
            val confirmContainerColor by animateColorAsState(
                targetValue = if (selectedMode == BackupRestoreMode.REPLACE) fluent.danger else fluent.accent,
                animationSpec = LucianMotionTokens.tweenOrInstant(
                    durationMillis = 220,
                    easing = LucianMotionTokens.Ease,
                    reduceMotion = reduceMotion
                ),
                label = "backupConfirmBg"
            )
            val confirmContentColor by animateColorAsState(
                targetValue = if (selectedMode == BackupRestoreMode.REPLACE) fluent.onDanger else fluent.onAccent,
                animationSpec = LucianMotionTokens.tweenOrInstant(
                    durationMillis = 220,
                    easing = LucianMotionTokens.Ease,
                    reduceMotion = reduceMotion
                ),
                label = "backupConfirmFg"
            )
            val confirmColors = ButtonDefaults.buttonColors(
                containerColor = confirmContainerColor,
                contentColor = confirmContentColor
            )
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val stackButtons = LocalDensity.current.fontScale >= 1.15f && maxWidth < 420.dp
                if (stackButtons) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { onConfirmRestore(selectedMode) },
                            enabled = !restoring,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = confirmColors
                        ) {
                            Text(confirmText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = onDismiss,
                            enabled = !restoring,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Cancel", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = onDismiss,
                            enabled = !restoring,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Cancel", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Button(
                            onClick = { onConfirmRestore(selectedMode) },
                            enabled = !restoring,
                            modifier = Modifier.weight(1.25f),
                            shape = RoundedCornerShape(12.dp),
                            colors = confirmColors
                        ) {
                            Text(confirmText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
private fun BackupDiffMetricRow(
    label: String,
    backupValue: String,
    deviceValue: String
) {
    val fluent = LocalFluentColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = fluent.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1.3f)
        )
        Text(
            text = backupValue,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = fluent.accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(0.85f)
        )
        Text(
            text = deviceValue,
            style = MaterialTheme.typography.labelLarge,
            color = fluent.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(0.85f)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfirmActionSheet(
    title: String,
    message: String,
    confirmLabel: String,
    destructive: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val fluent = LocalFluentColors.current
    FluentModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = fluent.surfaceElevated,
        contentColor = fluent.textPrimary,
        dragHandle = { FluentSheetDragHandle() },
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = fluent.textPrimary
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = fluent.textSecondary
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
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
                        onConfirm()
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (destructive) fluent.danger else fluent.accent,
                        contentColor = if (destructive) fluent.onDanger else fluent.onAccent
                    )
                ) {
                    Text(confirmLabel)
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResumeOrJumpSheet(
    savedResumePage: Int,
    tappedPage: Int,
    totalPages: Int,
    onDismiss: () -> Unit,
    onContinueSaved: () -> Unit,
    onOpenTappedProtected: () -> Unit
) {
    val fluent = LocalFluentColors.current
    FluentModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = fluent.surfaceElevated,
        contentColor = fluent.textPrimary,
        dragHandle = { FluentSheetDragHandle() },
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Continue reading?",
                style = MaterialTheme.typography.titleLarge,
                color = fluent.textPrimary
            )
            Text(
                text = "You stopped at Page $savedResumePage of $totalPages. Resume from Page $savedResumePage or jump to Page $tappedPage?",
                style = MaterialTheme.typography.bodyMedium,
                color = fluent.textSecondary
            )
            Button(
                onClick = {
                    onDismiss()
                    onContinueSaved()
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = fluent.accent,
                    contentColor = fluent.onAccent
                )
            ) {
                Text("Continue Page $savedResumePage")
            }
            OutlinedButton(
                onClick = {
                    onDismiss()
                    onOpenTappedProtected()
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Open Page $tappedPage")
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun RandomHistorySheet(
    items: List<RandomHistoryItem>,
    activeGalleryId: Int,
    onDismiss: () -> Unit,
    onSelectItem: (RandomHistoryItem) -> Unit,
    onClearHistory: () -> Unit,
    onRemoveItem: ((RandomHistoryItem) -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val uniqueItems = remember(items) { items.distinctBy { it.id } }
    var pendingDeleteItem by remember { mutableStateOf<RandomHistoryItem?>(null) }
    var showClearAllConfirm by remember { mutableStateOf(false) }
    FluentModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = fluent.surfaceElevated,
        contentColor = fluent.textPrimary,
        dragHandle = { FluentSheetDragHandle() },
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Random Roll History (${uniqueItems.size})",
                    style = MaterialTheme.typography.titleLarge,
                    color = fluent.textPrimary
                )
                if (uniqueItems.isNotEmpty()) {
                    TextButton(onClick = { showClearAllConfirm = true }) {
                        Text("Clear", color = fluent.danger)
                    }
                }
            }
            if (uniqueItems.isEmpty()) {
                Text(
                    text = "Shuffled random galleries appear here so you can revisit them anytime.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = fluent.textSecondary,
                    modifier = Modifier.padding(vertical = 16.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(360.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(uniqueItems, key = { it.id }, contentType = { "random_hist_row" }) { item ->
                        val isCurrent = item.id == activeGalleryId
                        val thumbReq = remember(context, item.coverUrl) {
                            ImageRequest.Builder(context)
                                .data(item.coverUrl)
                                .size(120, 168)
                                .build()
                        }
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .combinedClickable(
                                    onClick = {
                                        onDismiss()
                                        onSelectItem(item)
                                    },
                                    onLongClick = if (onRemoveItem != null) {
                                        {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            pendingDeleteItem = item
                                        }
                                    } else {
                                        null
                                    }
                                ),
                            shape = RoundedCornerShape(12.dp),
                            color = if (isCurrent) fluent.accentContainer else fluent.surfaceElevated,
                            border = BorderStroke(1.dp, if (isCurrent) fluent.accent else fluent.border)
                        ) {
                            Row(
                                modifier = Modifier.padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(width = 42.dp, height = 58.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(fluent.sunken)
                                ) {
                                    if (item.coverUrl.isNotBlank()) {
                                        AsyncImage(
                                            model = thumbReq,
                                            contentDescription = item.title,
                                            contentScale = ContentScale.Fit,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = item.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = fluent.textPrimary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = buildString {
                                            append("#${item.id}")
                                            if (item.pageCount > 0) append(" · ${item.pageCount}P")
                                            if (!item.author.isNullOrBlank()) append(" · ${item.author}")
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = fluent.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }

    val deleteTarget = pendingDeleteItem
    if (deleteTarget != null && onRemoveItem != null) {
        ConfirmActionSheet(
            title = "Remove from random history?",
            message = "${deleteTarget.title} (#${deleteTarget.id})",
            confirmLabel = "Remove",
            destructive = true,
            onDismiss = { pendingDeleteItem = null },
            onConfirm = {
                onRemoveItem(deleteTarget)
                pendingDeleteItem = null
            }
        )
    }

    if (showClearAllConfirm) {
        ConfirmActionSheet(
            title = "Clear Random History?",
            message = "Remove all ${uniqueItems.size} entries from Random Roll History? Reading history and favorites are untouched.",
            confirmLabel = "Clear All",
            destructive = true,
            onDismiss = { showClearAllConfirm = false },
            onConfirm = {
                showClearAllConfirm = false
                onClearHistory()
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppUpdateSheet(
    state: AppUpdateUiState,
    canInstallPackages: Boolean,
    onDismiss: () -> Unit,
    onDownloadAndInstall: () -> Unit,
    onInstallReadyApk: () -> Unit,
    onRequestInstallPermission: () -> Unit,
    onCancelDownload: () -> Unit,
    isCalculatorDisguiseActive: Boolean = false,
    onTogglePauseResume: () -> Unit = {},
    onReDownload: () -> Unit = onDownloadAndInstall,
    onDismissLater: () -> Unit = onDismiss
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val candidate = state.candidate ?: return
    val currentDisplay = remember {
        OtaUpdatePolicy.formatInstalledVersionLabel(
            BuildConfig.VERSION_NAME,
            BuildConfig.VERSION_CODE,
            BuildConfig.IS_CELEBI
        )
    }
    val currentShortSha = remember {
        OtaUpdatePolicy.shortCommitSha(BuildConfig.GIT_COMMIT_SHA)
    }
    val candidateShortSha = remember(candidate.commitSha) {
        OtaUpdatePolicy.shortCommitSha(candidate.commitSha)
    }
    val currentVersionLabel = if (currentShortSha.isNotEmpty()) {
        "$currentDisplay · $currentShortSha"
    } else {
        currentDisplay
    }
    val candidateBaseLabel = remember(candidate.displayVersion) {
        if (BuildConfig.IS_CELEBI) "${candidate.displayVersion} · Celebi" else candidate.displayVersion
    }
    val candidateVersionLabel = if (candidateShortSha.isNotEmpty()) {
        "$candidateBaseLabel · $candidateShortSha"
    } else {
        candidateBaseLabel
    }
    val formattedChangelog = remember(candidate.changelog, candidate.commitTitle) {
        OtaUpdatePolicy.formatChangelogForDisplay(candidate.changelog, candidate.commitTitle)
    }
    var expandedNotes by rememberSaveable(candidate.versionCode, candidate.commitSha) {
        mutableStateOf(false)
    }

    val installPopProgress = remember {
        Animatable(if (state.phase == OtaPhase.READY_TO_INSTALL) 1f else 0f)
    }
    var previousPhase by remember { mutableStateOf(state.phase) }
    LaunchedEffect(state.phase, reduceMotion) {
        val enteredReady = state.phase == OtaPhase.READY_TO_INSTALL &&
            previousPhase != OtaPhase.READY_TO_INSTALL
        previousPhase = state.phase
        if (state.phase == OtaPhase.READY_TO_INSTALL) {
            if (enteredReady && !reduceMotion) {
                installPopProgress.snapTo(0f)
                installPopProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = 500,
                        easing = LucianMotionTokens.Spring
                    )
                )
            } else {
                installPopProgress.snapTo(1f)
            }
        } else {
            installPopProgress.snapTo(0f)
        }
    }

    FluentModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = fluent.surfaceElevated,
        contentColor = fluent.textPrimary,
        dragHandle = { FluentSheetDragHandle() },
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                LucianOtaInstallCard(
                    state = state,
                    candidateVersionLabel = candidateVersionLabel,
                    isCalculatorDisguiseActive = isCalculatorDisguiseActive,
                    onTogglePauseResume = onTogglePauseResume,
                    modifier = Modifier.fillMaxWidth()
                )

                val visibleLines = if (expandedNotes) {
                    formattedChangelog.fullLines
                } else {
                    formattedChangelog.summaryBullets
                }
                if (visibleLines.isNotEmpty()) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateContentSize(
                                animationSpec = LucianMotionTokens.tweenOrInstant(
                                    durationMillis = 260,
                                    easing = LucianMotionTokens.Ease,
                                    reduceMotion = reduceMotion
                                )
                            ),
                        shape = RoundedCornerShape(16.dp),
                        color = fluent.surface,
                        border = BorderStroke(1.dp, fluent.border)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "What's new",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = fluent.accent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (formattedChangelog.hasMoreDetails) {
                                    Text(
                                        text = if (expandedNotes) "Show less" else "View full notes",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = fluent.accent,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable { expandedNotes = !expandedNotes }
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Text(
                                text = "$currentVersionLabel  →  $candidateVersionLabel",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFeatureSettings = "tnum"
                                ),
                                color = fluent.textTertiary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                visibleLines.forEach { line ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.Top
                                    ) {
                                        Text(
                                            text = "•",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = fluent.accent
                                        )
                                        Text(
                                            text = line,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = fluent.textSecondary,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                FluentExpandableSection(
                    visible = state.packageMismatchWarning,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = fluent.warning.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, fluent.warning.copy(alpha = 0.5f))
                    ) {
                        Text(
                            text = "You are running ${BuildConfig.APPLICATION_ID}. Installing this release updates ${state.manifest?.applicationId ?: "com.kana.meta"} as a separate package.",
                            style = MaterialTheme.typography.bodySmall,
                            color = fluent.textPrimary,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                val errorText = state.errorMessage?.takeIf { it.isNotBlank() }
                FluentExpandableSection(
                    visible = errorText != null,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (errorText != null) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = fluent.danger.copy(alpha = 0.12f),
                            border = BorderStroke(1.dp, fluent.danger.copy(alpha = 0.45f))
                        ) {
                            Text(
                                text = errorText,
                                style = MaterialTheme.typography.bodySmall,
                                color = fluent.danger,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                }
            }

            val leftLabel = when (state.phase) {
                OtaPhase.DOWNLOADING, OtaPhase.PAUSED -> "Cancel"
                OtaPhase.READY_TO_INSTALL -> "Re-download"
                else -> "Later"
            }
            val leftAction: () -> Unit = when (state.phase) {
                OtaPhase.DOWNLOADING, OtaPhase.PAUSED -> onCancelDownload
                OtaPhase.READY_TO_INSTALL -> onReDownload
                else -> onDismissLater
            }
            val rightLabel = when (state.phase) {
                OtaPhase.DOWNLOADING -> "Pause"
                OtaPhase.PAUSED -> "Resume"
                OtaPhase.READY_TO_INSTALL -> if (canInstallPackages) "Install Update" else "Allow Installs"
                else -> "Download"
            }
            val rightAction: () -> Unit = when (state.phase) {
                OtaPhase.DOWNLOADING, OtaPhase.PAUSED -> onTogglePauseResume
                OtaPhase.READY_TO_INSTALL -> {
                    { if (canInstallPackages) onInstallReadyApk() else onRequestInstallPermission() }
                }
                else -> onDownloadAndInstall
            }
            val rightPopProgress = if (state.phase == OtaPhase.READY_TO_INSTALL) {
                installPopProgress.value
            } else {
                1f
            }

            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val stackButtonsForFontScale = LocalDensity.current.fontScale >= 1.15f && maxWidth < 420.dp
                if (stackButtonsForFontScale) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OtaSheetActionPill(
                            label = rightLabel,
                            primary = true,
                            onClick = rightAction,
                            modifier = Modifier.fillMaxWidth(),
                            popProgress = rightPopProgress
                        )
                        OtaSheetActionPill(
                            label = leftLabel,
                            primary = false,
                            onClick = leftAction,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OtaSheetActionPill(
                            label = leftLabel,
                            primary = false,
                            onClick = leftAction,
                            modifier = Modifier.weight(1f)
                        )
                        OtaSheetActionPill(
                            label = rightLabel,
                            primary = true,
                            onClick = rightAction,
                            modifier = Modifier.weight(1.25f),
                            popProgress = rightPopProgress
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OtaSheetActionPill(
    label: String,
    primary: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    popProgress: Float = 1f
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (isPressed && !reduceMotion) 0.94f else 1f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 300,
            easing = LucianMotionTokens.Spring,
            reduceMotion = reduceMotion
        ),
        label = "otaActionPillPress"
    )
    val popScale = 0.6f + (0.4f * popProgress)
    val pillShape = RoundedCornerShape(999.dp)

    Button(
        onClick = onClick,
        interactionSource = interactionSource,
        modifier = modifier
            .heightIn(min = 44.dp)
            .graphicsLayer {
                val combined = (pressScale * popScale).coerceAtLeast(0.4f)
                scaleX = combined
                scaleY = combined
                alpha = popProgress.coerceIn(0f, 1f)
            },
        shape = pillShape,
        border = if (primary) null else BorderStroke(1.dp, fluent.border),
        colors = if (primary) {
            ButtonDefaults.buttonColors(
                containerColor = fluent.accent,
                contentColor = fluent.onAccent
            )
        } else {
            ButtonDefaults.buttonColors(
                containerColor = fluent.sunken,
                contentColor = fluent.textPrimary
            )
        },
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
