package com.kana.meta.ui.components

import android.os.SystemClock
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kana.meta.R
import com.kana.meta.ui.theme.DesignBookmarkMotionTokens
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

val FloatingControlHeight: Dp = 52.dp
val FloatingOverlayHorizontalMargin: Dp = 12.dp
val FloatingOverlayClusterGap: Dp = 12.dp
val FloatingHostOverlayBottomOffset: Dp = FluentBottomBarContentClearance + 12.dp
val FloatingChildOverlayBottomOffset: Dp = 14.dp
val FloatingPagerListClearance: Dp = 74.dp
private const val ARROW_COALESCE_WINDOW_MS: Long = 140L

object PagerArrowContrastPolicy {
    fun resolveBorderAlpha(enabled: Boolean, isDark: Boolean): Float {
        return when {
            enabled && isDark -> 0.30f
            enabled -> 0.32f
            isDark -> 0.10f
            else -> 0.10f
        }
    }

    fun resolveIconAlpha(enabled: Boolean): Float {
        return if (enabled) 1.0f else 0.36f
    }
}

@Composable
fun BoxScope.FloatingPageSwitcherOverlay(
    visible: Boolean,
    currentPage: Int,
    totalPages: Int,
    onSelectPage: (Int) -> Unit,
    onOpenJumpSheet: () -> Unit,
    hostFabMode: Boolean,
    renderAboveSharedCover: Boolean = false,
    hostBottomOffset: Dp = FloatingHostOverlayBottomOffset,
    isLoading: Boolean = false,
    loadedPage: Int = currentPage
) {
    val reduceMotion = LocalReduceMotion.current
    val navBarInsets = WindowInsets.navigationBars.only(
        WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom
    )
    val placement = if (hostFabMode) {
        Modifier
            .align(Alignment.BottomStart)
            .fillMaxWidth()
            .windowInsetsPadding(navBarInsets)
            .padding(
                start = FloatingOverlayHorizontalMargin,
                end = FloatingOverlayHorizontalMargin + FloatingControlHeight + FloatingOverlayClusterGap,
                bottom = hostBottomOffset
            )
    } else {
        Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .windowInsetsPadding(navBarInsets)
            .padding(
                horizontal = FloatingOverlayHorizontalMargin,
                vertical = FloatingChildOverlayBottomOffset
            )
    }
    val enterTransition = remember(reduceMotion) {
        if (reduceMotion) {
            fadeIn(tween(150))
        } else {
            fadeIn(tween(240, easing = SmoothOutEasing)) +
                slideInVertically(tween(320, easing = SmoothOutEasing)) { it }
        }
    }
    val exitTransition = remember(reduceMotion) {
        if (reduceMotion) {
            fadeOut(tween(120))
        } else {
            fadeOut(tween(200, easing = SmoothOutEasing)) +
                slideOutVertically(tween(260, easing = SmoothOutEasing)) { it }
        }
    }
    AnimatedVisibility(
        visible = visible && totalPages > 1,
        modifier = placement.renderAboveSharedCoverOverlay(enabled = renderAboveSharedCover),
        enter = enterTransition,
        exit = exitTransition
    ) {
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            ErgonomicPageSwitcher(
                currentPage = currentPage,
                totalPages = totalPages,
                onSelectPage = onSelectPage,
                onOpenJumpSheet = onOpenJumpSheet,
                compactForHostFab = hostFabMode,
                fillCapsuleWidth = hostFabMode,
                isLoading = isLoading,
                loadedPage = loadedPage
            )
        }
    }
}

private val PagerPillShape = RoundedCornerShape(20.dp)

@Composable
fun FluentRollingPageStepper(
    page: Int,
    totalPages: Int,
    onStepPage: (Int) -> Unit,
    modifier: Modifier = Modifier,
    onCenterClick: (() -> Unit)? = null,
    onJumpFirst: (() -> Unit)? = null,
    onJumpLast: (() -> Unit)? = null,
    compact: Boolean = false,
    fillWidth: Boolean = false,
    numberFontSize: TextUnit = if (compact) 14.5.sp else 15.5.sp,
    suffixFontSize: TextUnit = if (compact) 13.5.sp else 14.5.sp,
    buttonSize: Dp = 40.dp,
    pillHeight: Dp = 40.dp
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    val safeTotal = totalPages.coerceAtLeast(1)
    val safePage = page.coerceIn(1, safeTotal)

    var displayPage by remember { mutableIntStateOf(safePage) }
    var prevDisplayPage by remember { mutableIntStateOf(safePage) }
    var rollDir by remember { mutableIntStateOf(1) }

    val roll = remember { Animatable(0f) }
    val kickMinus = remember { Animatable(0f) }
    val kickPlus = remember { Animatable(0f) }
    val numNudge = remember { Animatable(0f) }

    fun triggerWallFeedback(delta: Int) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        if (reduceMotion) return
        val kick = if (delta < 0) kickMinus else kickPlus
        val buttonVelocity = DesignBookmarkMotionTokens.NumberStepper.WALL_BUTTON_VELOCITY *
            if (delta < 0) -1f else 1f
        val numVelocity = DesignBookmarkMotionTokens.NumberStepper.WALL_NUM_VELOCITY * delta
        scope.launch {
            kick.animateTo(
                targetValue = 0f,
                animationSpec = DesignBookmarkMotionTokens.floatSpring(
                    stiffness = DesignBookmarkMotionTokens.NumberStepper.WALL_BUTTON_K,
                    damping = DesignBookmarkMotionTokens.NumberStepper.WALL_BUTTON_C,
                    visibilityThreshold = 0.15f
                ),
                initialVelocity = buttonVelocity
            )
        }
        scope.launch {
            numNudge.animateTo(
                targetValue = 0f,
                animationSpec = DesignBookmarkMotionTokens.floatSpring(
                    stiffness = DesignBookmarkMotionTokens.NumberStepper.WALL_NUM_K,
                    damping = DesignBookmarkMotionTokens.NumberStepper.WALL_NUM_C,
                    visibilityThreshold = 0.15f
                ),
                initialVelocity = numVelocity
            )
        }
    }

    fun animateRollTo(nextPage: Int, direction: Int) {
        val previous = displayPage
        if (nextPage == previous) return
        prevDisplayPage = previous
        displayPage = nextPage
        rollDir = if (direction >= 0) 1 else -1
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            if (reduceMotion) {
                roll.snapTo(0f)
                if (displayPage == nextPage) {
                    prevDisplayPage = nextPage
                }
            } else {
                roll.snapTo(1f)
                roll.animateTo(
                    targetValue = 0f,
                    animationSpec = DesignBookmarkMotionTokens.floatSpring(
                        stiffness = DesignBookmarkMotionTokens.NumberStepper.ROLL_K,
                        damping = DesignBookmarkMotionTokens.NumberStepper.ROLL_C
                    )
                )
                if (displayPage == nextPage) {
                    prevDisplayPage = nextPage
                }
            }
        }
    }

    LaunchedEffect(safePage, safeTotal) {
        if (safePage != displayPage) {
            val dir = if (safePage >= displayPage) 1 else -1
            animateRollTo(nextPage = safePage, direction = dir)
        }
    }

    fun stepBy(delta: Int) {
        val nextPage = displayPage + delta
        if (nextPage < 1 || nextPage > safeTotal) {
            triggerWallFeedback(delta)
            return
        }
        animateRollTo(nextPage = nextPage, direction = delta)
        onStepPage(nextPage)
    }

    fun jumpToBoundary(isFirst: Boolean) {
        val target = if (isFirst) 1 else safeTotal
        val delta = if (isFirst) -1 else 1
        if (displayPage == target) {
            triggerWallFeedback(delta)
            return
        }
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        animateRollTo(nextPage = target, direction = delta)
        if (isFirst) {
            onJumpFirst?.invoke()
        } else {
            onJumpLast?.invoke()
        }
    }

    val atMinWall = displayPage <= 1
    val atMaxWall = displayPage >= safeTotal
    val iconSize = if (compact) 19.dp else 20.dp
    val centerInteraction = remember { MutableInteractionSource() }

    val numberStyle = MaterialTheme.typography.labelLarge.copy(
        fontSize = numberFontSize,
        lineHeight = (numberFontSize.value * 1.25f).sp,
        fontWeight = FontWeight.Bold,
        fontFeatureSettings = "tnum"
    )
    val suffixStyle = MaterialTheme.typography.labelLarge.copy(
        fontSize = suffixFontSize,
        lineHeight = (suffixFontSize.value * 1.25f).sp,
        fontWeight = FontWeight.Medium,
        fontFeatureSettings = "tnum"
    )

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        StepperCircleButton(
            iconRes = R.drawable.ic_remove,
            contentDescription = if (onJumpFirst != null) {
                "Previous page, hold for first page"
            } else {
                "Previous page"
            },
            atWall = atMinWall,
            buttonSize = buttonSize,
            iconSize = iconSize,
            reduceMotion = reduceMotion,
            kickValue = { kickMinus.value },
            onClick = { stepBy(-1) },
            onLongClick = if (onJumpFirst != null) {
                { jumpToBoundary(isFirst = true) }
            } else {
                null
            }
        )

        val basePillModifier = if (fillWidth) {
            Modifier
                .weight(1f)
                .height(pillHeight)
        } else {
            Modifier
                .widthIn(min = 104.dp)
                .height(pillHeight)
        }
        val pillModifier = if (onCenterClick != null) {
            basePillModifier
                .tactilePressScale(centerInteraction, 0.96f)
                .clip(PagerPillShape)
                .semantics(mergeDescendants = true) {
                    role = Role.Button
                    contentDescription = "Page $displayPage of $safeTotal. Tap to jump"
                }
                .clickable(
                    interactionSource = centerInteraction,
                    indication = null,
                    role = Role.Button,
                    onClick = onCenterClick
                )
        } else {
            basePillModifier
                .clip(PagerPillShape)
                .semantics(mergeDescendants = true) {
                    contentDescription = "Page $displayPage of $safeTotal"
                }
        }

        Surface(
            modifier = pillModifier,
            shape = PagerPillShape,
            color = fluent.accentContainer,
            border = BorderStroke(1.dp, fluent.accent.copy(alpha = 0.48f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .padding(horizontal = if (compact) 10.dp else 14.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    modifier = Modifier
                        .clearAndSetSemantics {}
                        .graphicsLayer {
                            translationX = numNudge.value *
                                DesignBookmarkMotionTokens.NumberStepper.WALL_NUM_SCALE *
                                density
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Box(
                        modifier = Modifier
                            .widthIn(min = 24.dp)
                            .clipToBounds(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = displayPage.toString(),
                            style = numberStyle,
                            color = fluent.textPrimary,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.graphicsLayer {
                                val r = roll.value
                                translationY = rollDir * r * size.height
                                alpha = (1f - abs(r)).coerceIn(0f, 1f)
                            }
                        )
                        if (prevDisplayPage != displayPage) {
                            Text(
                                text = prevDisplayPage.toString(),
                                style = numberStyle,
                                color = fluent.textPrimary,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.graphicsLayer {
                                    val r = roll.value
                                    translationY = (r - 1f) * rollDir * size.height
                                    alpha = r.coerceIn(0f, 1f)
                                }
                            )
                        }
                    }
                    Text(
                        text = " / $safeTotal",
                        style = suffixStyle,
                        color = fluent.textSecondary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        StepperCircleButton(
            iconRes = R.drawable.ic_add,
            contentDescription = if (onJumpLast != null) {
                "Next page, hold for last page"
            } else {
                "Next page"
            },
            atWall = atMaxWall,
            buttonSize = buttonSize,
            iconSize = iconSize,
            reduceMotion = reduceMotion,
            kickValue = { kickPlus.value },
            onClick = { stepBy(1) },
            onLongClick = if (onJumpLast != null) {
                { jumpToBoundary(isFirst = false) }
            } else {
                null
            }
        )
    }
}

@Composable
fun ErgonomicPageSwitcher(
    currentPage: Int,
    totalPages: Int,
    onSelectPage: (Int) -> Unit,
    onOpenJumpSheet: () -> Unit,
    modifier: Modifier = Modifier,
    compactForHostFab: Boolean = false,
    fillCapsuleWidth: Boolean = false,
    isLoading: Boolean = false,
    loadedPage: Int = currentPage
) {
    if (totalPages <= 1) return
    val safeTotal = totalPages.coerceAtLeast(1)
    val safePage = currentPage.coerceIn(1, safeTotal)
    val safeLoadedPage = loadedPage.coerceIn(1, safeTotal)

    var pendingPage by remember { mutableIntStateOf(safePage) }
    var lastObservedPropPage by remember { mutableIntStateOf(safePage) }
    var lastObservedLoadedPage by remember { mutableIntStateOf(safeLoadedPage) }
    var lastCommittedByUser by remember { mutableIntStateOf(-1) }
    var stepRevision by remember { mutableIntStateOf(0) }
    var commitNonce by remember { mutableIntStateOf(0) }
    var debounceInFlight by remember { mutableStateOf(false) }
    var lastArrowTapMs by remember { mutableLongStateOf(0L) }
    var wasLoading by remember { mutableStateOf(isLoading) }

    val latestOnSelectPage by rememberUpdatedState(onSelectPage)
    val latestSafePage by rememberUpdatedState(safePage)
    val latestSafeLoadedPage by rememberUpdatedState(safeLoadedPage)
    val latestSafeTotal by rememberUpdatedState(safeTotal)
    val latestIsLoading by rememberUpdatedState(isLoading)

    fun dispatchImmediate(target: Int) {
        val clamped = target.coerceIn(1, latestSafeTotal)
        pendingPage = clamped
        debounceInFlight = false
        stepRevision = 0
        val effectiveCommitted = if (lastCommittedByUser > 0) {
            lastCommittedByUser
        } else {
            latestSafeLoadedPage
        }
        if (clamped != effectiveCommitted || clamped != latestSafePage) {
            if (clamped == latestSafeLoadedPage && !latestIsLoading) {
                lastCommittedByUser = -1
            } else {
                lastCommittedByUser = clamped
                commitNonce += 1
            }
            latestOnSelectPage(clamped)
        }
    }

    LaunchedEffect(safePage, safeLoadedPage, safeTotal, isLoading) {
        val committedBefore = lastCommittedByUser
        val prevLoaded = lastObservedLoadedPage
        val prevProp = lastObservedPropPage
        val prevLoading = wasLoading
        lastObservedPropPage = safePage
        lastObservedLoadedPage = safeLoadedPage
        wasLoading = isLoading

        if (safeLoadedPage != prevLoaded) {
            if (safeLoadedPage == committedBefore) {
                lastCommittedByUser = -1
                if (!debounceInFlight) {
                    pendingPage = safeLoadedPage
                }
            } else if (!isLoading && committedBefore <= 0) {
                pendingPage = safePage
                debounceInFlight = false
                stepRevision = 0
            }
        }

        if (safePage != prevProp) {
            val isUserEcho = safePage == committedBefore
            if (isUserEcho) {
                if (safeLoadedPage == safePage && !isLoading) {
                    lastCommittedByUser = -1
                }
                if (!debounceInFlight) {
                    pendingPage = safePage
                }
            } else {
                lastCommittedByUser = -1
                pendingPage = safePage
                debounceInFlight = false
                stepRevision = 0
            }
        } else if (prevLoading && !isLoading) {
            if (!debounceInFlight && lastCommittedByUser > 0 && lastCommittedByUser != safeLoadedPage) {
                lastCommittedByUser = -1
                pendingPage = safeLoadedPage
            } else if (!debounceInFlight && lastCommittedByUser == safeLoadedPage) {
                lastCommittedByUser = -1
                pendingPage = safeLoadedPage
            }
        }

        if (pendingPage > safeTotal) {
            pendingPage = safeTotal
        }
    }

    LaunchedEffect(stepRevision) {
        if (stepRevision <= 0) {
            debounceInFlight = false
            return@LaunchedEffect
        }
        delay(ARROW_COALESCE_WINDOW_MS)
        debounceInFlight = false
        val target = pendingPage.coerceIn(1, latestSafeTotal)
        val effectiveCommitted = if (lastCommittedByUser > 0) {
            lastCommittedByUser
        } else {
            latestSafeLoadedPage
        }
        if (target != effectiveCommitted) {
            if (target == latestSafeLoadedPage && !latestIsLoading) {
                lastCommittedByUser = -1
            } else {
                lastCommittedByUser = target
                commitNonce += 1
            }
            latestOnSelectPage(target)
        }
    }

    LaunchedEffect(commitNonce, isLoading) {
        if (commitNonce <= 0 || isLoading) return@LaunchedEffect
        val expectedTarget = lastCommittedByUser
        if (expectedTarget <= 0) return@LaunchedEffect
        delay(3500L)
        if (!debounceInFlight &&
            !latestIsLoading &&
            lastCommittedByUser == expectedTarget &&
            pendingPage != latestSafeLoadedPage
        ) {
            lastCommittedByUser = -1
            pendingPage = latestSafeLoadedPage
        }
    }

    val effectiveLoading = isLoading ||
        (lastCommittedByUser > 0 && lastCommittedByUser != safeLoadedPage)

    LucianPaginationBar(
        currentPage = pendingPage,
        totalPages = safeTotal,
        onSelectPage = { targetPage ->
            val clamped = targetPage.coerceIn(1, safeTotal)
            if (clamped != pendingPage) {
                val nowMs = SystemClock.uptimeMillis()
                val isRapidArrowBurst = lastArrowTapMs > 0L &&
                    (nowMs - lastArrowTapMs) < ARROW_COALESCE_WINDOW_MS
                lastArrowTapMs = nowMs
                if (!isRapidArrowBurst) {
                    dispatchImmediate(clamped)
                } else {
                    pendingPage = clamped
                    debounceInFlight = true
                    stepRevision += 1
                }
            }
        },
        onSelectSlotImmediate = { targetPage ->
            lastArrowTapMs = 0L
            val clamped = targetPage.coerceIn(1, safeTotal)
            if (clamped != pendingPage) {
                dispatchImmediate(clamped)
            }
        },
        onOpenJumpDialog = onOpenJumpSheet,
        isLoading = effectiveLoading,
        compact = compactForHostFab,
        fillWidth = fillCapsuleWidth,
        modifier = modifier
            .height(FloatingControlHeight)
            .let { if (fillCapsuleWidth) it.fillMaxWidth() else it }
    )
}

@Composable
fun CompactInfinitePageIndicatorPill(
    currentPage: Int,
    totalPages: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (totalPages <= 1) return
    val fluent = LocalFluentColors.current
    val safeTotal = totalPages.coerceAtLeast(1)
    val safePage = currentPage.coerceIn(1, safeTotal)
    val pillBg = if (fluent.isAmoled) {
        Color(0xE814161D)
    } else if (fluent.isDark) {
        Color(0xE81E222C)
    } else {
        fluent.surfaceElevated.copy(alpha = 0.94f)
    }

    Surface(
        modifier = modifier
            .heightIn(min = 38.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = pillBg,
        border = BorderStroke(1.dp, fluent.accent.copy(alpha = 0.55f)),
        shadowElevation = 4.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                text = "P.$safePage / $safeTotal",
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.Bold,
                    fontFeatureSettings = "tnum"
                ),
                color = fluent.textPrimary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StepperCircleButton(
    @DrawableRes iconRes: Int,
    contentDescription: String,
    atWall: Boolean,
    buttonSize: Dp,
    iconSize: Dp,
    reduceMotion: Boolean,
    kickValue: () -> Float,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?
) {
    val fluent = LocalFluentColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val buttonAlphaState = animateFloatAsState(
        targetValue = if (atWall) DesignBookmarkMotionTokens.NumberStepper.DISABLED_ALPHA else 1f,
        animationSpec = tween(durationMillis = if (reduceMotion) 0 else 200),
        label = "stepperButtonAlpha"
    )
    val fill = if (fluent.isDark) {
        fluent.accent.copy(alpha = 0.16f)
    } else {
        fluent.accentContainer.copy(alpha = 0.56f)
    }
    val borderBase = if (fluent.isDark) Color.White else Color(0xFF0F172A)
    val borderColor = borderBase.copy(
        alpha = PagerArrowContrastPolicy.resolveBorderAlpha(enabled = true, isDark = fluent.isDark)
    )
    val iconTint = fluent.textPrimary.copy(
        alpha = PagerArrowContrastPolicy.resolveIconAlpha(enabled = true)
    )

    val touchTargetSize = maxOf(buttonSize, 48.dp)

    Box(
        modifier = Modifier
            .size(touchTargetSize)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
                onLongClick = onLongClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(buttonSize)
                .graphicsLayer {
                    translationX = kickValue() *
                        DesignBookmarkMotionTokens.NumberStepper.WALL_BUTTON_SCALE *
                        density
                    alpha = buttonAlphaState.value
                }
                .tactilePressScale(interactionSource, 0.92f)
                .clip(CircleShape)
                .background(fill)
                .border(BorderStroke(1.dp, borderColor), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = contentDescription,
                tint = iconTint,
                modifier = Modifier.size(iconSize)
            )
        }
    }
}
