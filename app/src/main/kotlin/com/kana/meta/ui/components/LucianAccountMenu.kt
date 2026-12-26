/* Lucian UX/UI Prompt #408 · MIT License (c) 2026 Seokwoooo · https://lucianlabs.dev/uxui-prompt/#408 */
package com.kana.meta.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LocalSessionLocked
import com.kana.meta.ui.theme.LocalTabActive
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlin.math.roundToInt

private enum class LucianAccountIconKind {
    PROFILE,
    SYNC,
    API_KEY,
    SIGN_OUT,
    SIGN_IN,
    CREATE_ACCOUNT,
    CHEVRON_DOWN
}

@Composable
fun LucianAccountHeaderCard(
    isSignedIn: Boolean,
    hasValidApiKey: Boolean,
    username: String?,
    avatarUrl: String?,
    onOpenProfile: () -> Unit,
    onSyncFavorites: () -> Unit,
    onOpenApiKey: () -> Unit,
    onSignOut: () -> Unit,
    onOpenLogin: () -> Unit,
    onOpenRegister: () -> Unit,
    modifier: Modifier = Modifier,
    showHeaderInDropdown: Boolean = false,
    isHostInteractive: Boolean = true
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val isTabActive = LocalTabActive.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val layoutDirection = LocalLayoutDirection.current
    val isRtl = layoutDirection == LayoutDirection.Rtl

    val canSync = isSignedIn || hasValidApiKey
    val cleanUsername = username?.trim()?.takeIf { it.isNotEmpty() }
    val displayName = cleanUsername ?: if (canSync) "Signed in" else "Guest Account"
    val statusSubtitle = when {
        isSignedIn && hasValidApiKey -> "Web session + API key active"
        hasValidApiKey -> "API key active"
        isSignedIn -> "Account session active"
        else -> "Sign in to sync favorites & double API limits"
    }

    var expanded by remember { mutableStateOf(false) }
    var menuWidthPx by remember { mutableIntStateOf(0) }

    val isSessionLocked = LocalSessionLocked.current
    LaunchedEffect(isSessionLocked) {
        if (isSessionLocked && expanded) {
            expanded = false
        }
    }

    LaunchedEffect(isTabActive) {
        if (!isTabActive) {
            expanded = false
        }
    }

    LaunchedEffect(isHostInteractive) {
        if (!isHostInteractive && expanded) {
            expanded = false
        }
    }

    BackHandler(enabled = expanded && isTabActive && isHostInteractive) {
        expanded = false
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        expanded = false
    }

    val headerInteractionSource = remember { MutableInteractionSource() }
    val headerPressed by headerInteractionSource.collectIsPressedAsState()

    val avatarScaleState = animateFloatAsState(
        targetValue = if (headerPressed && !reduceMotion) 0.94f else 1f,
        animationSpec = if (headerPressed) {
            LucianMotionTokens.tweenOrInstant(
                durationMillis = 100,
                easing = LucianMotionTokens.Ease,
                reduceMotion = reduceMotion
            )
        } else {
            LucianMotionTokens.tweenOrInstant(
                durationMillis = 450,
                easing = LucianMotionTokens.Spring,
                reduceMotion = reduceMotion
            )
        },
        label = "lucianAccountAvatarScale"
    )

    val ringActiveProgressState = animateFloatAsState(
        targetValue = when {
            expanded -> 1f
            headerPressed -> 0.45f
            else -> 0f
        },
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 300,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "lucianAccountRingActiveProgress"
    )

    val chevronRotationState = animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 300,
            easing = LucianMotionTokens.Spring,
            reduceMotion = reduceMotion
        ),
        label = "lucianAccountChevronRotation"
    )

    val statusDotColorState = animateColorAsState(
        targetValue = if (canSync) fluent.success else fluent.textTertiary,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 220,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "lucianAccountStatusDot"
    )

    val chevronTint by animateColorAsState(
        targetValue = if (expanded) fluent.accent else fluent.textSecondary,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 220,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "lucianAccountChevronTint"
    )

    val accountMenuFsm = rememberAnchoredMenuLifecycleState<Unit>()
    val menuProgress = remember { Animatable(0f) }
    val accountEnterEase = remember { CubicBezierEasing(0.22f, 1f, 0.36f, 1f) }
    val accountExitEase = remember { CubicBezierEasing(0.32f, 0f, 0.67f, 0f) }

    LaunchedEffect(expanded) {
        if (expanded) {
            accountMenuFsm.open(Unit)
        } else if (accountMenuFsm.isMounted) {
            accountMenuFsm.requestClose()
        }
    }

    LaunchedEffect(accountMenuFsm.phase, accountMenuFsm.generation, reduceMotion) {
        val phase = accountMenuFsm.phase
        val gen = accountMenuFsm.generation
        when (phase) {
            AnchoredMenuPhase.ENTERING -> {
                if (reduceMotion) {
                    menuProgress.snapTo(1f)
                } else {
                    menuProgress.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(
                            durationMillis = 280,
                            easing = accountEnterEase
                        )
                    )
                }
                accountMenuFsm.markEntered(gen)
            }
            AnchoredMenuPhase.EXITING -> {
                if (reduceMotion) {
                    menuProgress.snapTo(0f)
                } else {
                    menuProgress.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(
                            durationMillis = 210,
                            easing = accountExitEase
                        )
                    )
                }
                accountMenuFsm.markClosed(gen)
            }
            AnchoredMenuPhase.CLOSED -> {
                if (menuProgress.value != 0f) {
                    menuProgress.snapTo(0f)
                }
            }
            AnchoredMenuPhase.MEASURING, AnchoredMenuPhase.OPEN -> Unit
        }
    }

    val caretCenterXpx = with(density) { 23.dp.toPx() }
    val menuProgressProvider = remember(menuProgress, accountMenuFsm) {
        {
            if (accountMenuFsm.phase == AnchoredMenuPhase.MEASURING) {
                0f
            } else {
                menuProgress.value.coerceIn(0f, 1f)
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .onSizeChanged { menuWidthPx = it.width }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {
                    contentDescription = "$displayName, $statusSubtitle"
                    stateDescription = if (expanded) "Expanded" else "Collapsed"
                }
                .clickable(
                    interactionSource = headerInteractionSource,
                    indication = null,
                    enabled = isHostInteractive,
                    role = Role.Button,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        expanded = !expanded
                    }
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val restingRingColor = if (canSync) {
                fluent.accent.copy(alpha = 0.35f)
            } else {
                fluent.borderStrong
            }
            val latestRestingRingColor = rememberUpdatedState(restingRingColor)
            val latestAccentColor = rememberUpdatedState(fluent.accent)
            val latestSurfaceColor = rememberUpdatedState(fluent.surface)
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .drawWithCache {
                        val restingStrokePx = 1.5.dp.toPx()
                        val activeStrokePx = 2.0.dp.toPx()
                        val restingStroke = Stroke(width = restingStrokePx)
                        val activeStroke = Stroke(width = activeStrokePx)
                        val halfMinDim = size.minDimension * 0.5f
                        onDrawBehind {
                            val clampedRing = LucianMotionTokens.clampUnit(ringActiveProgressState.value)
                            val strokeWidthPx = restingStrokePx + (activeStrokePx - restingStrokePx) * clampedRing
                            val stroke = when {
                                clampedRing <= 0.001f -> restingStroke
                                clampedRing >= 0.999f -> activeStroke
                                else -> Stroke(width = strokeWidthPx)
                            }
                            val ringColor = lerp(
                                latestRestingRingColor.value,
                                latestAccentColor.value,
                                clampedRing
                            )
                            val ringRadius = (halfMinDim - strokeWidthPx * 0.5f).coerceAtLeast(0f)
                            drawCircle(
                                color = ringColor,
                                radius = ringRadius,
                                style = stroke
                            )
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .graphicsLayer {
                            val s = avatarScaleState.value
                            scaleX = s
                            scaleY = s
                        }
                        .clip(CircleShape)
                        .background(fluent.accentContainer),
                    contentAlignment = Alignment.Center
                ) {
                    if (!avatarUrl.isNullOrBlank()) {
                        val avatarReq = remember(context, avatarUrl) {
                            ImageRequest.Builder(context)
                                .data(avatarUrl)
                                .size(128, 128)
                                .build()
                        }
                        AsyncImage(
                            model = avatarReq,
                            contentDescription = displayName,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else if (canSync && cleanUsername != null) {
                        Text(
                            text = cleanUsername.first().uppercaseChar().toString(),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = fluent.accent,
                            maxLines = 1
                        )
                    } else {
                        LucianDefaultAvatarGlyph(
                            primaryColor = fluent.accent,
                            secondaryColor = fluent.accentSecondary,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }

                Spacer(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(12.dp)
                        .drawWithCache {
                            val dotRadius = size.minDimension * 0.5f
                            val outerRadius = dotRadius + 2.5.dp.toPx()
                            onDrawBehind {
                                drawCircle(
                                    color = latestSurfaceColor.value,
                                    radius = outerRadius
                                )
                                drawCircle(
                                    color = statusDotColorState.value,
                                    radius = dotRadius
                                )
                            }
                        }
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = statusSubtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = fluent.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Box(
                modifier = Modifier
                    .size(28.dp)
                    .graphicsLayer {
                        rotationZ = chevronRotationState.value
                    },
                contentAlignment = Alignment.Center
            ) {
                LucianMenuIcon(
                    kind = LucianAccountIconKind.CHEVRON_DOWN,
                    tint = chevronTint,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        if (accountMenuFsm.isMounted) {
            val cardSurface = fluent.surfaceElevated
            val cardBorder = fluent.border
            val slideShiftPx = with(density) { (-6).dp.toPx() }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clipToBounds()
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints)
                        val p = menuProgressProvider()
                        val animatedHeight = (placeable.height * p).roundToInt()
                        layout(placeable.width, animatedHeight) {
                            placeable.placeRelative(0, 0)
                        }
                    }
                    .onSizeChanged { measuredSize ->
                        if (accountMenuFsm.phase == AnchoredMenuPhase.MEASURING &&
                            measuredSize.width > 0 &&
                            measuredSize.height > 0
                        ) {
                            val effectiveW = if (menuWidthPx > 0) menuWidthPx else measuredSize.width
                            val rawCaret = (caretCenterXpx / effectiveW.toFloat()).coerceIn(0.06f, 0.94f)
                            val pivotX = if (isRtl) 1f - rawCaret else rawCaret
                            accountMenuFsm.onMeasured(
                                geometry = FrozenAnchorGeometry(
                                    anchorRectInRoot = Rect.Zero,
                                    contentSizePx = IntSize(measuredSize.width, measuredSize.height),
                                    resolvedOriginPx = Offset.Zero,
                                    transformOrigin = TransformOrigin(pivotX, 0f)
                                )
                            )
                        }
                    }
                    .graphicsLayer {
                        val p = menuProgressProvider()
                        val frozenOrigin = accountMenuFsm.frozenGeometry?.transformOrigin
                            ?: TransformOrigin(if (isRtl) 0.90f else 0.10f, 0f)
                        transformOrigin = frozenOrigin
                        if (reduceMotion) {
                            scaleX = 1f
                            scaleY = 1f
                            translationY = 0f
                            alpha = if (p > 0.01f) 1f else 0f
                        } else {
                            scaleX = lerpUnitClamped(0.95f, 1f, p)
                            scaleY = lerpUnitClamped(0.90f, 1f, p)
                            translationY = (1f - p) * slideShiftPx
                            alpha = clampUnitAlpha(p * 1.45f)
                        }
                    }
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp)
                ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .drawWithCache {
                            val cornerRadiusPx = 16.dp.toPx()
                            val strokePx = 1.dp.toPx()
                            val halfStroke = strokePx * 0.5f
                            val caretSide = 10.dp.toPx()
                            val caretRadius = 2.dp.toPx()
                            val halfCaret = caretSide * 0.5f
                            val caretCenterX = if (isRtl) {
                                size.width - 23.dp.toPx()
                            } else {
                                23.dp.toPx()
                            }
                            val caretCenterY = halfStroke
                            val caretStrokePath = Path().apply {
                                moveTo(-halfCaret + halfStroke, halfCaret - halfStroke)
                                lineTo(-halfCaret + halfStroke, -halfCaret + caretRadius)
                                quadraticTo(
                                    -halfCaret + halfStroke,
                                    -halfCaret + halfStroke,
                                    -halfCaret + caretRadius,
                                    -halfCaret + halfStroke
                                )
                                lineTo(halfCaret - halfStroke, -halfCaret + halfStroke)
                            }
                            val borderStroke = Stroke(width = strokePx)
                            val caretStroke = Stroke(
                                width = strokePx,
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round
                            )
                            val innerBorderCorner = (cornerRadiusPx - halfStroke).coerceAtLeast(0f)

                            onDrawBehind {
                                drawRoundRect(
                                    color = cardSurface,
                                    cornerRadius = CornerRadius(cornerRadiusPx, cornerRadiusPx)
                                )
                                drawRoundRect(
                                    color = cardBorder,
                                    topLeft = Offset(halfStroke, halfStroke),
                                    size = Size(
                                        (size.width - strokePx).coerceAtLeast(0f),
                                        (size.height - strokePx).coerceAtLeast(0f)
                                    ),
                                    cornerRadius = CornerRadius(innerBorderCorner, innerBorderCorner),
                                    style = borderStroke
                                )
                                withTransform({
                                    translate(left = caretCenterX, top = caretCenterY)
                                    rotate(degrees = 45f, pivot = Offset.Zero)
                                }) {
                                    drawRoundRect(
                                        color = cardSurface,
                                        topLeft = Offset(-halfCaret, -halfCaret),
                                        size = Size(caretSide, caretSide),
                                        cornerRadius = CornerRadius(caretRadius, caretRadius)
                                    )
                                    drawPath(
                                        path = caretStrokePath,
                                        color = cardBorder,
                                        style = caretStroke
                                    )
                                }
                            }
                        }
                        .padding(6.dp)
                ) {
                    val slotBaseIndex = if (showHeaderInDropdown) 1 else 0
                    if (canSync) {
                        if (showHeaderInDropdown) {
                            LucianStaggeredMenuSlot(
                                progressProvider = menuProgressProvider,
                                index = 0,
                                reduceMotion = reduceMotion
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = displayName,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = fluent.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (isSignedIn) {
                                            "Active session · Favorites sync ready"
                                        } else {
                                            "API key · 2× rate limit"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = fluent.textTertiary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        LucianStaggeredMenuSlot(
                            progressProvider = menuProgressProvider,
                            index = slotBaseIndex,
                            reduceMotion = reduceMotion
                        ) {
                            LucianAccountMenuRow(
                                label = "Profile",
                                iconKind = LucianAccountIconKind.PROFILE,
                                enabled = expanded,
                                onClick = {
                                    expanded = false
                                    onOpenProfile()
                                }
                            )
                        }

                        LucianStaggeredMenuSlot(
                            progressProvider = menuProgressProvider,
                            index = slotBaseIndex + 1,
                            reduceMotion = reduceMotion
                        ) {
                            LucianAccountMenuRow(
                                label = "Sync Favorites",
                                iconKind = LucianAccountIconKind.SYNC,
                                enabled = expanded,
                                onClick = {
                                    expanded = false
                                    onSyncFavorites()
                                }
                            )
                        }

                        LucianStaggeredMenuSlot(
                            progressProvider = menuProgressProvider,
                            index = slotBaseIndex + 2,
                            reduceMotion = reduceMotion
                        ) {
                            LucianAccountMenuRow(
                                label = "API Key & Access",
                                iconKind = LucianAccountIconKind.API_KEY,
                                enabled = expanded,
                                onClick = {
                                    expanded = false
                                    onOpenApiKey()
                                }
                            )
                        }

                        if (isSignedIn) {
                            LucianStaggeredMenuSlot(
                                progressProvider = menuProgressProvider,
                                index = slotBaseIndex + 3,
                                reduceMotion = reduceMotion
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 4.dp, vertical = 5.dp)
                                        .height(1.dp)
                                        .background(fluent.border)
                                )
                            }

                            LucianStaggeredMenuSlot(
                                progressProvider = menuProgressProvider,
                                index = slotBaseIndex + 4,
                                reduceMotion = reduceMotion
                            ) {
                                LucianAccountMenuRow(
                                    label = "Sign Out",
                                    iconKind = LucianAccountIconKind.SIGN_OUT,
                                    destructive = true,
                                    enabled = expanded,
                                    onClick = {
                                        expanded = false
                                        onSignOut()
                                    }
                                )
                            }
                        }
                    } else {
                        if (showHeaderInDropdown) {
                            LucianStaggeredMenuSlot(
                                progressProvider = menuProgressProvider,
                                index = 0,
                                reduceMotion = reduceMotion
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = "Guest Account",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = fluent.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "Sign in to sync favorites & double API limits",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = fluent.textTertiary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        LucianStaggeredMenuSlot(
                            progressProvider = menuProgressProvider,
                            index = slotBaseIndex,
                            reduceMotion = reduceMotion
                        ) {
                            LucianAccountMenuRow(
                                label = "Sign In",
                                iconKind = LucianAccountIconKind.SIGN_IN,
                                enabled = expanded,
                                onClick = {
                                    expanded = false
                                    onOpenLogin()
                                }
                            )
                        }

                        LucianStaggeredMenuSlot(
                            progressProvider = menuProgressProvider,
                            index = slotBaseIndex + 1,
                            reduceMotion = reduceMotion
                        ) {
                            LucianAccountMenuRow(
                                label = "Create Account",
                                iconKind = LucianAccountIconKind.CREATE_ACCOUNT,
                                enabled = expanded,
                                onClick = {
                                    expanded = false
                                    onOpenRegister()
                                }
                            )
                        }

                        LucianStaggeredMenuSlot(
                            progressProvider = menuProgressProvider,
                            index = slotBaseIndex + 2,
                            reduceMotion = reduceMotion
                        ) {
                            LucianAccountMenuRow(
                                label = "Use API Key",
                                iconKind = LucianAccountIconKind.API_KEY,
                                enabled = expanded,
                                onClick = {
                                    expanded = false
                                    onOpenApiKey()
                                }
                            )
                        }
                    }
                }
                }
            }
        }
    }
}

@Composable
private fun LucianStaggeredMenuSlot(
    progressProvider: () -> Float,
    index: Int,
    reduceMotion: Boolean,
    content: @Composable () -> Unit
) {
    val density = LocalDensity.current
    val initialOffsetPx = with(density) { (-5).dp.toPx() }
    val slotStart = (index.coerceAtMost(6) * 0.08f).coerceAtMost(0.45f)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                val p = progressProvider()
                if (reduceMotion) {
                    alpha = if (p > 0.01f) 1f else 0f
                    translationY = 0f
                } else {
                    val slotProgress = ((p - slotStart) / (1f - slotStart).coerceAtLeast(0.2f))
                        .coerceIn(0f, 1f)
                    alpha = clampUnitAlpha(slotProgress * 1.25f)
                    translationY = (1f - slotProgress) * initialOffsetPx
                }
            }
    ) {
        content()
    }
}

@Composable
private fun LucianAccountMenuRow(
    label: String,
    iconKind: LucianAccountIconKind,
    enabled: Boolean,
    onClick: () -> Unit,
    destructive: Boolean = false
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()

    val targetBg = when {
        pressed && destructive -> fluent.danger.copy(alpha = 0.12f)
        pressed -> fluent.sunken
        else -> Color.Transparent
    }
    val rowBg by animateColorAsState(
        targetValue = targetBg,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 140,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "lucianMenuRowBg"
    )

    val labelColor = if (destructive) fluent.danger else fluent.textPrimary
    val iconColor = if (destructive) fluent.danger else fluent.textSecondary

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(rowBg)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                }
            )
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        LucianMenuIcon(
            kind = iconKind,
            tint = iconColor,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = labelColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun LucianDefaultAvatarGlyph(
    primaryColor: Color,
    secondaryColor: Color,
    modifier: Modifier = Modifier
) {
    val latestPrimary = rememberUpdatedState(primaryColor)
    val latestSecondary = rememberUpdatedState(secondaryColor)
    Spacer(
        modifier = modifier.drawWithCache {
            val sx = size.width / 46f
            val sy = size.height / 46f
            val shoulders = Path().apply {
                moveTo(7f * sx, 46f * sy)
                cubicTo(
                    8.6f * sx,
                    37.4f * sy,
                    14.6f * sx,
                    33f * sy,
                    23f * sx,
                    33f * sy
                )
                cubicTo(
                    31.4f * sx,
                    33f * sy,
                    37.4f * sx,
                    37.4f * sy,
                    39f * sx,
                    46f * sy
                )
                close()
            }
            val headRadius = 8.4f * minOf(sx, sy)
            val headCenter = Offset(23f * sx, 20.5f * sy)
            onDrawBehind {
                drawPath(path = shoulders, color = latestSecondary.value.copy(alpha = 0.85f))
                drawCircle(
                    color = latestPrimary.value,
                    radius = headRadius,
                    center = headCenter
                )
            }
        }
    )
}

@Composable
private fun LucianMenuIcon(
    kind: LucianAccountIconKind,
    tint: Color,
    modifier: Modifier = Modifier
) {
    val latestTint = rememberUpdatedState(tint)
    Spacer(
        modifier = modifier.drawWithCache {
            val sx = size.width / 18f
            val sy = size.height / 18f
            val u = minOf(sx, sy)
            val stroke = Stroke(
                width = 1.6.dp.toPx(),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            )

            when (kind) {
                LucianAccountIconKind.PROFILE -> {
                    val headRadius = 3.2f * u
                    val headCenter = Offset(9f * sx, 6.2f * sy)
                    val body = Path().apply {
                        moveTo(3f * sx, 16f * sy)
                        cubicTo(
                            3.6f * sx,
                            12.8f * sy,
                            6f * sx,
                            11f * sy,
                            9f * sx,
                            11f * sy
                        )
                        cubicTo(
                            12f * sx,
                            11f * sy,
                            14.4f * sx,
                            12.8f * sy,
                            15f * sx,
                            16f * sy
                        )
                    }
                    onDrawBehind {
                        val color = latestTint.value
                        drawCircle(
                            color = color,
                            radius = headRadius,
                            center = headCenter,
                            style = stroke
                        )
                        drawPath(path = body, color = color, style = stroke)
                    }
                }

                LucianAccountIconKind.SYNC -> {
                    val arcSize = Size(11f * sx, 11f * sy)
                    val arcTopLeft = Offset(3.5f * sx, 3.5f * sy)
                    val topHead = Path().apply {
                        moveTo(12.2f * sx, 7.6f * sy)
                        lineTo(14.5f * sx, 7.8f * sy)
                        lineTo(14.5f * sx, 5.4f * sy)
                    }
                    val bottomHead = Path().apply {
                        moveTo(5.8f * sx, 10.4f * sy)
                        lineTo(3.5f * sx, 10.2f * sy)
                        lineTo(3.5f * sx, 12.6f * sy)
                    }
                    onDrawBehind {
                        val color = latestTint.value
                        drawArc(
                            color = color,
                            startAngle = 205f,
                            sweepAngle = 140f,
                            useCenter = false,
                            topLeft = arcTopLeft,
                            size = arcSize,
                            style = stroke
                        )
                        drawArc(
                            color = color,
                            startAngle = 25f,
                            sweepAngle = 140f,
                            useCenter = false,
                            topLeft = arcTopLeft,
                            size = arcSize,
                            style = stroke
                        )
                        drawPath(path = topHead, color = color, style = stroke)
                        drawPath(path = bottomHead, color = color, style = stroke)
                    }
                }

                LucianAccountIconKind.API_KEY -> {
                    val keyRadius = 3.2f * u
                    val keyCenter = Offset(6.2f * sx, 9f * sy)
                    val keyShaft = Path().apply {
                        moveTo(9.4f * sx, 9f * sy)
                        lineTo(15.5f * sx, 9f * sy)
                        moveTo(13f * sx, 9f * sy)
                        lineTo(13f * sx, 11.6f * sy)
                        moveTo(15.5f * sx, 9f * sy)
                        lineTo(15.5f * sx, 11.2f * sy)
                    }
                    onDrawBehind {
                        val color = latestTint.value
                        drawCircle(
                            color = color,
                            radius = keyRadius,
                            center = keyCenter,
                            style = stroke
                        )
                        drawPath(path = keyShaft, color = color, style = stroke)
                    }
                }

                LucianAccountIconKind.SIGN_OUT -> {
                    val door = Path().apply {
                        moveTo(7f * sx, 3f * sy)
                        lineTo(4.5f * sx, 3f * sy)
                        quadraticTo(3f * sx, 3f * sy, 3f * sx, 4.5f * sy)
                        lineTo(3f * sx, 13.5f * sy)
                        quadraticTo(3f * sx, 15f * sy, 4.5f * sx, 15f * sy)
                        lineTo(7f * sx, 15f * sy)
                    }
                    val arrow = Path().apply {
                        moveTo(7.5f * sx, 9f * sy)
                        lineTo(15f * sx, 9f * sy)
                        moveTo(11.5f * sx, 5.5f * sy)
                        lineTo(15f * sx, 9f * sy)
                        lineTo(11.5f * sx, 12.5f * sy)
                    }
                    onDrawBehind {
                        val color = latestTint.value
                        drawPath(path = door, color = color, style = stroke)
                        drawPath(path = arrow, color = color, style = stroke)
                    }
                }

                LucianAccountIconKind.SIGN_IN -> {
                    val door = Path().apply {
                        moveTo(11f * sx, 3f * sy)
                        lineTo(13.5f * sx, 3f * sy)
                        quadraticTo(15f * sx, 3f * sy, 15f * sx, 4.5f * sy)
                        lineTo(15f * sx, 13.5f * sy)
                        quadraticTo(15f * sx, 15f * sy, 13.5f * sx, 15f * sy)
                        lineTo(11f * sx, 15f * sy)
                    }
                    val arrow = Path().apply {
                        moveTo(3f * sx, 9f * sy)
                        lineTo(10.5f * sx, 9f * sy)
                        moveTo(7.3f * sx, 5.8f * sy)
                        lineTo(10.5f * sx, 9f * sy)
                        lineTo(7.3f * sx, 12.2f * sy)
                    }
                    onDrawBehind {
                        val color = latestTint.value
                        drawPath(path = door, color = color, style = stroke)
                        drawPath(path = arrow, color = color, style = stroke)
                    }
                }

                LucianAccountIconKind.CREATE_ACCOUNT -> {
                    val headRadius = 2.8f * u
                    val headCenter = Offset(7.2f * sx, 6.2f * sy)
                    val body = Path().apply {
                        moveTo(2.4f * sx, 15.6f * sy)
                        cubicTo(
                            3f * sx,
                            12.7f * sy,
                            4.9f * sx,
                            11.1f * sy,
                            7.2f * sx,
                            11.1f * sy
                        )
                        cubicTo(
                            9.5f * sx,
                            11.1f * sy,
                            11.4f * sx,
                            12.7f * sy,
                            12f * sx,
                            15.6f * sy
                        )
                    }
                    val plus = Path().apply {
                        moveTo(12.2f * sx, 8.2f * sy)
                        lineTo(16.2f * sx, 8.2f * sy)
                        moveTo(14.2f * sx, 6.2f * sy)
                        lineTo(14.2f * sx, 10.2f * sy)
                    }
                    onDrawBehind {
                        val color = latestTint.value
                        drawCircle(
                            color = color,
                            radius = headRadius,
                            center = headCenter,
                            style = stroke
                        )
                        drawPath(path = body, color = color, style = stroke)
                        drawPath(path = plus, color = color, style = stroke)
                    }
                }

                LucianAccountIconKind.CHEVRON_DOWN -> {
                    val chevron = Path().apply {
                        moveTo(4.8f * sx, 7.2f * sy)
                        lineTo(9f * sx, 11.4f * sy)
                        lineTo(13.2f * sx, 7.2f * sy)
                    }
                    onDrawBehind {
                        drawPath(path = chevron, color = latestTint.value, style = stroke)
                    }
                }
            }
        }
    )
}
