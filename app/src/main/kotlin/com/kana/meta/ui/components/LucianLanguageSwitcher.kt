/* Lucian UX/UI Prompt #267 · MIT License (c) 2026 Seokwoooo · https://lucianlabs.dev/uxui-prompt/#267 */
package com.kana.meta.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.kana.meta.R
import com.kana.meta.core.model.Language
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LocalSessionLocked
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val DropdownEnterEase = CubicBezierEasing(0.22f, 1.00f, 0.36f, 1.00f)
private val DropdownExitEase = CubicBezierEasing(0.32f, 0.00f, 0.67f, 0.00f)
private val TextSwapInEase = CubicBezierEasing(0.20f, 0.90f, 0.30f, 1.20f)

private const val DROPDOWN_ENTER_MS = 250
private const val DROPDOWN_EXIT_MS = 180
private const val DROPDOWN_ALPHA_MS = 150
private const val TEXT_SWAP_OUT_MS = 260
private const val TEXT_SWAP_IN_MS = 380
private const val TEXT_SWAP_STAGGER_MS = 45L
private const val CHECKMARK_DURATION_MS = 220

private val LanguagePillShape = RoundedCornerShape(10.dp)
private val LanguageDropdownShape = RoundedCornerShape(14.dp)
private val LanguageOptionRowShape = RoundedCornerShape(9.dp)
private val LanguageFlagShape = RoundedCornerShape(2.5.dp)

private val DropdownWidth = 160.dp
private val DropdownAnchorGap = 6.dp
private val DropdownEdgeMargin = 12.dp

fun lucianLanguageShortCode(language: Language): String = when (language) {
    Language.ENGLISH -> "EN"
    Language.JAPANESE -> "JP"
    Language.CHINESE -> "CN"
    Language.ALL, Language.UNKNOWN -> "ALL"
}

fun lucianLanguageNativeLabel(language: Language): String = when (language) {
    Language.ENGLISH -> "English"
    Language.JAPANESE -> "日本語"
    Language.CHINESE -> "中文"
    Language.ALL, Language.UNKNOWN -> "All Languages"
}

fun lucianLanguageFeedScopeLabel(language: Language): String = when (language) {
    Language.ENGLISH -> "English translated feed"
    Language.JAPANESE -> "Original Japanese feed"
    Language.CHINESE -> "Chinese translated feed"
    Language.ALL, Language.UNKNOWN -> "Global gallery feed"
}

@Composable
fun LucianVerticalTextSwap(
    swapKey: Any,
    text: String,
    modifier: Modifier = Modifier,
    staggerIndex: Int = 0,
    style: TextStyle = MaterialTheme.typography.labelMedium,
    color: Color = LocalFluentColors.current.textPrimary,
    fontWeight: FontWeight? = null,
    maxLines: Int = 1
) {
    val reduceMotion = LocalReduceMotion.current
    val latestText by rememberUpdatedState(text)
    val latestStaggerIndex by rememberUpdatedState(staggerIndex)

    var displayedText by remember { mutableStateOf(text) }
    var lastSwapKey by remember { mutableStateOf(swapKey) }
    var isSwapping by remember { mutableStateOf(false) }

    val offsetFraction = remember { Animatable(0f) }
    val alphaAnim = remember { Animatable(1f) }

    LaunchedEffect(swapKey, reduceMotion) {
        if (swapKey == lastSwapKey) {
            displayedText = latestText
            offsetFraction.snapTo(0f)
            alphaAnim.snapTo(1f)
            return@LaunchedEffect
        }
        if (reduceMotion) {
            displayedText = latestText
            lastSwapKey = swapKey
            offsetFraction.snapTo(0f)
            alphaAnim.snapTo(1f)
            return@LaunchedEffect
        }
        isSwapping = true
        try {
            val staggerDelayMs = latestStaggerIndex.coerceAtLeast(0) * TEXT_SWAP_STAGGER_MS
            if (staggerDelayMs > 0L) {
                delay(staggerDelayMs)
            }
            coroutineScope {
                launch {
                    offsetFraction.animateTo(
                        targetValue = -1f,
                        animationSpec = tween(
                            durationMillis = TEXT_SWAP_OUT_MS,
                            easing = FastOutLinearInEasing
                        )
                    )
                }
                launch {
                    alphaAnim.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(
                            durationMillis = TEXT_SWAP_OUT_MS,
                            easing = FastOutLinearInEasing
                        )
                    )
                }
            }
            displayedText = latestText
            lastSwapKey = swapKey
            offsetFraction.snapTo(1f)
            alphaAnim.snapTo(0f)
            coroutineScope {
                launch {
                    offsetFraction.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(
                            durationMillis = TEXT_SWAP_IN_MS,
                            easing = TextSwapInEase
                        )
                    )
                }
                launch {
                    alphaAnim.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(
                            durationMillis = TEXT_SWAP_IN_MS,
                            easing = TextSwapInEase
                        )
                    )
                }
            }
            displayedText = latestText
        } finally {
            isSwapping = false
        }
    }

    LaunchedEffect(text) {
        if (!isSwapping && swapKey == lastSwapKey) {
            displayedText = text
        }
    }

    Box(modifier = modifier.clipToBounds()) {
        Text(
            text = displayedText,
            style = style,
            color = color,
            fontWeight = fontWeight,
            maxLines = maxLines,
            softWrap = maxLines > 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.graphicsLayer {
                translationY = offsetFraction.value * size.height
                alpha = LucianMotionTokens.clampUnit(alphaAnim.value)
            }
        )
    }
}

@Composable
fun LucianLanguageSwitcherPill(
    selectedLanguage: Language,
    expanded: Boolean,
    onClick: () -> Unit,
    onBoundsChanged: (Rect) -> Unit,
    modifier: Modifier = Modifier,
    codeStaggerIndex: Int = 0
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()

    val pressScaleState = animateFloatAsState(
        targetValue = if (pressed && !reduceMotion) 0.95f else 1f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 120,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "lucianLangPillPressScale"
    )

    val borderColor by animateColorAsState(
        targetValue = if (expanded) fluent.accent else fluent.border,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 180,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "lucianLangPillBorder"
    )

    val currentLabel = lucianLanguageNativeLabel(selectedLanguage)

    Box(
        modifier = modifier
            .heightIn(min = 44.dp)
            .widthIn(min = 44.dp)
            .semantics(mergeDescendants = true) {
                role = Role.DropdownList
                contentDescription = "Feed language: $currentLabel"
                stateDescription = if (expanded) "Expanded" else "Collapsed"
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.DropdownList,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .height(32.dp)
                .clearAndSetSemantics {}
                .onGloballyPositioned { coords ->
                    if (coords.isAttached) {
                        onBoundsChanged(coords.boundsInRoot())
                    }
                }
                .graphicsLayer {
                    val scale = pressScaleState.value
                    scaleX = scale
                    scaleY = scale
                },
            shape = LanguagePillShape,
            color = fluent.surfaceElevated,
            border = BorderStroke(1.dp, borderColor)
        ) {
            Row(
                modifier = Modifier
                    .animateContentSize(
                        animationSpec = LucianMotionTokens.tweenOrInstant(
                            durationMillis = 220,
                            easing = LucianMotionTokens.Ease,
                            reduceMotion = reduceMotion
                        )
                    )
                    .padding(horizontal = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                LucianLanguageGlobeIcon(
                    tint = fluent.textPrimary,
                    modifier = Modifier.size(14.dp)
                )
                LucianVerticalTextSwap(
                    swapKey = selectedLanguage,
                    text = lucianLanguageShortCode(selectedLanguage),
                    staggerIndex = codeStaggerIndex,
                    style = MaterialTheme.typography.labelMedium,
                    color = fluent.textPrimary,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
fun LucianLanguageSwitcherDropdown(
    expanded: Boolean,
    selectedLanguage: Language,
    anchorBoundsInRoot: Rect,
    rootOriginInRoot: Offset,
    onDismiss: () -> Unit,
    onSelectLanguage: (Language) -> Unit,
    modifier: Modifier = Modifier,
    isSessionLocked: Boolean = false,
    handleBackAndPause: Boolean = true
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val effectiveSessionLocked = isSessionLocked || LocalSessionLocked.current
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val isRtl = layoutDirection == LayoutDirection.Rtl
    val latestOnDismiss by rememberUpdatedState(onDismiss)

    LaunchedEffect(effectiveSessionLocked, expanded) {
        if (effectiveSessionLocked && expanded) {
            latestOnDismiss()
        }
    }
    BackHandler(enabled = expanded && handleBackAndPause) {
        latestOnDismiss()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        if (expanded && handleBackAndPause) {
            latestOnDismiss()
        }
    }

    val menuFsm = rememberAnchoredMenuLifecycleState<Unit>()
    val transformProgress = remember { Animatable(0f) }
    val alphaProgress = remember { Animatable(0f) }

    LaunchedEffect(expanded) {
        if (expanded) {
            menuFsm.open(Unit)
        } else if (menuFsm.isMounted) {
            menuFsm.requestClose()
        }
    }

    LaunchedEffect(menuFsm.phase, menuFsm.generation, reduceMotion) {
        val phase = menuFsm.phase
        val gen = menuFsm.generation
        when (phase) {
            AnchoredMenuPhase.ENTERING -> {
                if (reduceMotion) {
                    transformProgress.snapTo(1f)
                    alphaProgress.snapTo(1f)
                } else {
                    coroutineScope {
                        launch {
                            alphaProgress.animateTo(
                                targetValue = 1f,
                                animationSpec = tween(
                                    durationMillis = DROPDOWN_ALPHA_MS,
                                    easing = LucianMotionTokens.Ease
                                )
                            )
                        }
                        launch {
                            transformProgress.animateTo(
                                targetValue = 1f,
                                animationSpec = tween(
                                    durationMillis = DROPDOWN_ENTER_MS,
                                    easing = DropdownEnterEase
                                )
                            )
                        }
                    }
                }
                menuFsm.markEntered(gen)
            }
            AnchoredMenuPhase.EXITING -> {
                if (reduceMotion) {
                    transformProgress.snapTo(0f)
                    alphaProgress.snapTo(0f)
                } else {
                    coroutineScope {
                        launch {
                            alphaProgress.animateTo(
                                targetValue = 0f,
                                animationSpec = tween(
                                    durationMillis = DROPDOWN_ALPHA_MS,
                                    easing = LucianMotionTokens.Ease
                                )
                            )
                        }
                        launch {
                            transformProgress.animateTo(
                                targetValue = 0f,
                                animationSpec = tween(
                                    durationMillis = DROPDOWN_EXIT_MS,
                                    easing = DropdownExitEase
                                )
                            )
                        }
                    }
                }
                menuFsm.markClosed(gen)
            }
            AnchoredMenuPhase.CLOSED -> {
                transformProgress.snapTo(0f)
                alphaProgress.snapTo(0f)
            }
            AnchoredMenuPhase.MEASURING, AnchoredMenuPhase.OPEN -> Unit
        }
    }

    if (!menuFsm.isMounted) return

    val gapPx = with(density) { DropdownAnchorGap.toPx() }
    val marginPx = with(density) { DropdownEdgeMargin.toPx() }
    val enterShiftPx = with(density) { (-4).dp.toPx() }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .zIndex(8f)
    ) {
        val containerWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val containerHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)

        if (menuFsm.isInteractive) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss
                    )
            )
        }
        Surface(
            modifier = Modifier
                .width(DropdownWidth)
                .onSizeChanged { measuredSize ->
                    if (menuFsm.phase == AnchoredMenuPhase.MEASURING &&
                        measuredSize.width > 0 &&
                        measuredSize.height > 0
                    ) {
                        val geometry = computeClampedAnchoredGeometry(
                            anchorRectInRoot = anchorBoundsInRoot,
                            rootOriginInRoot = rootOriginInRoot,
                            containerWidthPx = containerWidthPx,
                            containerHeightPx = containerHeightPx,
                            contentSizePx = measuredSize,
                            gapPx = gapPx,
                            marginPx = marginPx,
                            alignEndToAnchor = true,
                            isRtl = isRtl
                        )
                        menuFsm.onMeasured(geometry)
                    }
                }
                .graphicsLayer {
                    val frozen = menuFsm.frozenGeometry
                    if (menuFsm.phase == AnchoredMenuPhase.MEASURING || frozen == null) {
                        alpha = 0f
                        return@graphicsLayer
                    }
                    val progress = transformProgress.value.coerceIn(0f, 1f)
                    val scale = lerpUnitClamped(0.92f, 1f, progress)
                    scaleX = scale
                    scaleY = scale
                    val x = frozen.resolvedOriginPx.x
                    translationX = if (isRtl) -(containerWidthPx - x - frozen.contentSizePx.width.toFloat()) else x
                    translationY = frozen.resolvedOriginPx.y + enterShiftPx * (1f - progress)
                    alpha = clampUnitAlpha(alphaProgress.value)
                    transformOrigin = frozen.transformOrigin
                },
            shape = LanguageDropdownShape,
            color = fluent.surfaceElevated,
            border = BorderStroke(1.dp, fluent.border),
            shadowElevation = 12.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(5.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Language.selectable.forEach { lang ->
                    LucianLanguageOptionRow(
                        language = lang,
                        selected = selectedLanguage == lang,
                        enabled = expanded,
                        onClick = { onSelectLanguage(lang) }
                    )
                }
            }
        }
    }
}

@Composable
private fun LucianLanguageOptionRow(
    language: Language,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()

    val targetBackground = when {
        pressed -> fluent.sunken
        selected -> fluent.sunken.copy(alpha = 0.65f)
        else -> Color.Transparent
    }
    val rowBackground by animateColorAsState(
        targetValue = targetBackground,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 140,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "lucianLangOptionBg"
    )

    val nativeLabel = lucianLanguageNativeLabel(language)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 36.dp)
            .clip(LanguageOptionRowShape)
            .background(rowBackground)
            .semantics(mergeDescendants = true) {
                this.selected = selected
            }
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                role = Role.RadioButton,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                }
            )
            .padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        LucianLanguageBadge(
            language = language,
            tint = if (selected) fluent.accent else fluent.textSecondary
        )
        Text(
            text = nativeLabel,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
            color = fluent.textPrimary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        LucianLanguageCheckmark(
            visible = selected,
            tint = fluent.success
        )
    }
}

@Composable
private fun LucianLanguageBadge(
    language: Language,
    tint: Color,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    Box(
        modifier = modifier.size(16.dp),
        contentAlignment = Alignment.Center
    ) {
        val flagRes = when (language) {
            Language.ENGLISH -> R.drawable.ic_flag_gb
            Language.JAPANESE -> R.drawable.ic_flag_jp
            Language.CHINESE -> R.drawable.ic_flag_cn
            Language.ALL, Language.UNKNOWN -> null
        }
        if (flagRes != null) {
            Image(
                painter = painterResource(flagRes),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(width = 16.dp, height = 11.dp)
                    .clip(LanguageFlagShape)
                    .border(0.5.dp, fluent.border, LanguageFlagShape)
            )
        } else {
            LucianLanguageGlobeIcon(
                tint = tint,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun LucianLanguageGlobeIcon(
    tint: Color,
    modifier: Modifier = Modifier
) {
    Spacer(
        modifier = modifier.drawWithCache {
            val scale = size.minDimension / 14f
            val ox = (size.width - size.minDimension) * 0.5f
            val oy = (size.height - size.minDimension) * 0.5f
            val stroke = Stroke(
                width = 1.3f * scale,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            )
            val meridianPath = Path().apply {
                moveTo(ox + 1.5f * scale, oy + 7.0f * scale)
                lineTo(ox + 12.5f * scale, oy + 7.0f * scale)
                moveTo(ox + 7.0f * scale, oy + 1.5f * scale)
                cubicTo(
                    ox + 8.8f * scale, oy + 3.1f * scale,
                    ox + 8.8f * scale, oy + 10.9f * scale,
                    ox + 7.0f * scale, oy + 12.5f * scale
                )
                moveTo(ox + 7.0f * scale, oy + 1.5f * scale)
                cubicTo(
                    ox + 5.2f * scale, oy + 3.1f * scale,
                    ox + 5.2f * scale, oy + 10.9f * scale,
                    ox + 7.0f * scale, oy + 12.5f * scale
                )
            }
            val center = Offset(ox + 7.0f * scale, oy + 7.0f * scale)
            val radius = 5.5f * scale
            onDrawBehind {
                drawCircle(
                    color = tint,
                    radius = radius,
                    center = center,
                    style = stroke
                )
                drawPath(
                    path = meridianPath,
                    color = tint,
                    style = stroke
                )
            }
        }
    )
}

@Composable
private fun LucianLanguageCheckmark(
    visible: Boolean,
    tint: Color,
    modifier: Modifier = Modifier
) {
    val reduceMotion = LocalReduceMotion.current
    val progressState = animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = CHECKMARK_DURATION_MS,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "lucianLangCheckProgress"
    )
    Spacer(
        modifier = modifier
            .size(13.dp)
            .drawWithCache {
                val scale = size.minDimension / 14f
                val ox = (size.width - size.minDimension) * 0.5f
                val oy = (size.height - size.minDimension) * 0.5f
                val fullPath = Path().apply {
                    moveTo(ox + 2.5f * scale, oy + 7.5f * scale)
                    lineTo(ox + 5.5f * scale, oy + 10.5f * scale)
                    lineTo(ox + 11.5f * scale, oy + 4.0f * scale)
                }
                val pathMeasure = PathMeasure().apply {
                    setPath(fullPath, false)
                }
                val totalLength = pathMeasure.length
                val segmentPath = Path()
                val stroke = Stroke(
                    width = 2.0f * scale,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
                onDrawBehind {
                    val fraction = LucianMotionTokens.clampUnit(progressState.value)
                    if (fraction > 0.01f && totalLength > 0f) {
                        segmentPath.reset()
                        pathMeasure.getSegment(
                            startDistance = 0f,
                            stopDistance = totalLength * fraction,
                            destination = segmentPath,
                            startWithMoveTo = true
                        )
                        drawPath(
                            path = segmentPath,
                            color = tint.copy(
                                alpha = LucianMotionTokens.clampUnit(tint.alpha * fraction)
                            ),
                            style = stroke
                        )
                    }
                }
            }
    )
}
