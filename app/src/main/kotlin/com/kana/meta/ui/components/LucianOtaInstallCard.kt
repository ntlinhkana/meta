/* Lucian UX/UI Prompt #082 · MIT License (c) 2026 Seokwoooo · https://lucianlabs.dev/uxui-prompt/#082 */
package com.kana.meta.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kana.meta.BuildConfig
import com.kana.meta.R
import com.kana.meta.core.util.FormattingUtils
import com.kana.meta.data.update.AppUpdateUiState
import com.kana.meta.data.update.OtaPhase
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.hypot

private val OtaCardShape = RoundedCornerShape(24.dp)
private val OtaIconShape = RoundedCornerShape(30.dp)
private val OtaVeilColor = Color(0x8C0C0A18)
private val OtaRingFillColor = Color(0x800C0A18)
private val OtaRingStrokeColor = Color.White.copy(alpha = 0.9f)
private val MetaBrandViolet = Color(0xFF8660C2)
private val MetaBrandHighlight = Color(0xFFA78BFA)
private val NeutralDisguiseTop = Color(0xFF475569)
private val NeutralDisguiseBottom = Color(0xFF1E293B)
private val NeutralDisguiseGlyph = Color(0xFFF1F5F9)

private const val OTA_PRESS_SQUISH_SCALE = 0.94f
private const val OTA_PRESS_DURATION_MS = 350
private const val OTA_VEIL_FADE_MS = 500
private const val OTA_RING_FADE_MS = 400
private const val OTA_RING_SCALE_MS = 450
private const val OTA_GLYPH_CROSSFADE_MS = 200
private const val OTA_HOP_DURATION_MS = 700
private const val OTA_PROGRESS_SMOOTH_MS = 160

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LucianOtaInstallCard(
    state: AppUpdateUiState,
    candidateVersionLabel: String,
    isCalculatorDisguiseActive: Boolean,
    onTogglePauseResume: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val candidate = state.candidate

    val isDownloading = state.phase == OtaPhase.DOWNLOADING
    val isPaused = state.phase == OtaPhase.PAUSED
    val isActiveDownload = isDownloading || isPaused
    val isReady = state.phase == OtaPhase.READY_TO_INSTALL

    val targetProgress = when (state.phase) {
        OtaPhase.READY_TO_INSTALL -> 1f
        OtaPhase.DOWNLOADING, OtaPhase.PAUSED -> state.progressFraction.coerceIn(0f, 1f)
        else -> 0f
    }
    val displayProgress by animateFloatAsState(
        targetValue = targetProgress,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = OTA_PROGRESS_SMOOTH_MS,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "otaDisplayProgress"
    )
    val clampedProgress = displayProgress.coerceIn(0f, 1f)

    val veilAlpha by animateFloatAsState(
        targetValue = if (isActiveDownload) 1f else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = OTA_VEIL_FADE_MS,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "otaVeilAlpha"
    )
    val ringAlpha by animateFloatAsState(
        targetValue = if (isActiveDownload) 1f else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = OTA_RING_FADE_MS,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "otaRingAlpha"
    )
    val ringScale by animateFloatAsState(
        targetValue = if (isActiveDownload) 1f else 0.4f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = OTA_RING_SCALE_MS,
            easing = LucianMotionTokens.Spring,
            reduceMotion = reduceMotion
        ),
        label = "otaRingScale"
    )
    val pauseGlyphAlpha by animateFloatAsState(
        targetValue = if (isPaused) 0f else 1f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = OTA_GLYPH_CROSSFADE_MS,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "otaPauseGlyphAlpha"
    )
    val playGlyphAlpha by animateFloatAsState(
        targetValue = if (isPaused) 1f else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = OTA_GLYPH_CROSSFADE_MS,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "otaPlayGlyphAlpha"
    )

    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (isPressed && (isActiveDownload || isReady) && !reduceMotion) {
            OTA_PRESS_SQUISH_SCALE
        } else {
            1f
        },
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = OTA_PRESS_DURATION_MS,
            easing = LucianMotionTokens.Spring,
            reduceMotion = reduceMotion
        ),
        label = "otaIconPressScale"
    )

    val hopScale = remember { Animatable(1f) }
    val hopOffsetYDp = remember { Animatable(0f) }
    val doneTapScale = remember { Animatable(1f) }
    var previousPhase by remember { mutableStateOf(state.phase) }

    LaunchedEffect(state.phase, reduceMotion) {
        val enteredReady = state.phase == OtaPhase.READY_TO_INSTALL &&
            previousPhase != OtaPhase.READY_TO_INSTALL
        previousPhase = state.phase
        if (enteredReady) {
            if (reduceMotion) {
                hopScale.snapTo(1f)
                hopOffsetYDp.snapTo(0f)
            } else {
                hopScale.snapTo(1f)
                hopOffsetYDp.snapTo(0f)
                launch {
                    hopScale.animateTo(
                        targetValue = 1f,
                        animationSpec = keyframes {
                            durationMillis = OTA_HOP_DURATION_MS
                            1.0f at 0 using LucianMotionTokens.Spring
                            0.90f at 210 using LucianMotionTokens.Spring
                            1.08f at 420 using LucianMotionTokens.Spring
                            1.0f at OTA_HOP_DURATION_MS
                        }
                    )
                }
                launch {
                    hopOffsetYDp.animateTo(
                        targetValue = 0f,
                        animationSpec = keyframes {
                            durationMillis = OTA_HOP_DURATION_MS
                            0f at 0 using LucianMotionTokens.Spring
                            0f at 210 using LucianMotionTokens.Spring
                            (-4f) at 420 using LucianMotionTokens.Spring
                            0f at OTA_HOP_DURATION_MS
                        }
                    )
                }
            }
        } else if (state.phase != OtaPhase.READY_TO_INSTALL) {
            hopScale.snapTo(1f)
            hopOffsetYDp.snapTo(0f)
        }
    }

    val iconDescription = when {
        isDownloading -> "Pause download"
        isPaused -> "Resume download"
        isReady -> if (isCalculatorDisguiseActive) {
            "Update ready to install"
        } else {
            "Meta update ready to install"
        }
        else -> if (isCalculatorDisguiseActive) {
            "Update available"
        } else {
            "Meta update available"
        }
    }

    val iconInteractiveModifier = when {
        isActiveDownload -> Modifier
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClickLabel = iconDescription
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onTogglePauseResume()
            }
            .semantics {
                contentDescription = iconDescription
            }
        isReady -> Modifier
            .clickable(
                interactionSource = interactionSource,
                indication = null
            ) {
                if (!reduceMotion) {
                    scope.launch {
                        doneTapScale.snapTo(1f)
                        doneTapScale.animateTo(
                            targetValue = 0.92f,
                            animationSpec = tween(140, easing = LucianMotionTokens.Ease)
                        )
                        doneTapScale.animateTo(
                            targetValue = 1f,
                            animationSpec = tween(160, easing = LucianMotionTokens.Spring)
                        )
                    }
                }
            }
            .semantics {
                contentDescription = iconDescription
            }
        else -> Modifier.semantics {
            contentDescription = iconDescription
        }
    }

    val displayVersion = candidate?.displayVersion?.takeIf { it.isNotBlank() }
        ?: candidateVersionLabel
    val displayEdition = if (BuildConfig.IS_CELEBI && !isCalculatorDisguiseActive) {
        "$displayVersion · Celebi"
    } else {
        displayVersion
    }
    val headlineText = if (isCalculatorDisguiseActive) {
        "Update $displayVersion"
    } else {
        "Meta $displayEdition"
    }
    val channelBadgeText = candidate?.channel
        ?.takeIf { it.isNotBlank() && !isCalculatorDisguiseActive }
        ?.uppercase(Locale.US)

    val effectiveCandidateSize = candidate?.effectiveSizeBytes(BuildConfig.IS_CELEBI) ?: 0L
    val statusText = remember(
        state.phase,
        state.downloadedBytes,
        state.totalBytes,
        state.speedBytesPerSec,
        state.errorMessage,
        effectiveCandidateSize,
        candidateVersionLabel
    ) {
        buildOtaStatusText(
            state = state,
            candidateVersionLabel = candidateVersionLabel
        )
    }
    val statusColor = when (state.phase) {
        OtaPhase.ERROR -> fluent.danger
        OtaPhase.READY_TO_INSTALL -> fluent.success
        else -> fluent.textSecondary
    }
    val percentInt = (clampedProgress * 100f).toInt().coerceIn(0, 100)

    Surface(
        modifier = modifier,
        shape = OtaCardShape,
        color = fluent.surface,
        border = BorderStroke(1.dp, fluent.border)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(120.dp)
                    .graphicsLayer {
                        val combinedScale = (pressScale * hopScale.value * doneTapScale.value)
                            .coerceAtLeast(0.5f)
                        scaleX = combinedScale
                        scaleY = combinedScale
                        translationY = hopOffsetYDp.value.dp.toPx()
                    }
                    .clip(OtaIconShape)
                    .border(
                        width = 1.dp,
                        color = if (isCalculatorDisguiseActive) {
                            fluent.borderStrong
                        } else {
                            Color.White.copy(alpha = 0.16f)
                        },
                        shape = OtaIconShape
                    )
                    .then(iconInteractiveModifier),
                contentAlignment = Alignment.Center
            ) {
                OtaAppIconArtwork(
                    isCalculatorDisguiseActive = isCalculatorDisguiseActive,
                    accentColor = fluent.accent,
                    accentSecondary = fluent.accentSecondary,
                    modifier = Modifier.fillMaxSize()
                )

                val clampedVeilAlpha = veilAlpha.coerceIn(0f, 1f)
                if (clampedVeilAlpha > 0.002f) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val sweep = (1f - clampedProgress) * 360f
                        if (sweep > 0.01f) {
                            val diag = hypot(size.width, size.height)
                            val topLeft = Offset(
                                x = (size.width - diag) / 2f,
                                y = (size.height - diag) / 2f
                            )
                            drawArc(
                                color = OtaVeilColor.copy(
                                    alpha = (OtaVeilColor.alpha * clampedVeilAlpha).coerceIn(0f, 1f)
                                ),
                                startAngle = -90f + (clampedProgress * 360f),
                                sweepAngle = sweep,
                                useCenter = true,
                                topLeft = topLeft,
                                size = Size(diag, diag)
                            )
                        }
                    }
                }

                val clampedRingAlpha = ringAlpha.coerceIn(0f, 1f)
                if (clampedRingAlpha > 0.005f) {
                    OtaPauseResumeRing(
                        ringAlpha = clampedRingAlpha,
                        ringScale = ringScale,
                        pauseAlpha = pauseGlyphAlpha.coerceIn(0f, 1f),
                        playAlpha = playGlyphAlpha.coerceIn(0f, 1f)
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically)
            ) {
                Text(
                    text = headlineText,
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = (-0.4).sp
                    ),
                    color = fluent.textPrimary,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (channelBadgeText != null) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = fluent.accentContainer,
                        border = BorderStroke(1.dp, fluent.accent.copy(alpha = 0.5f))
                    ) {
                        Text(
                            text = channelBadgeText,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = fluent.accent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(4.dp))

            Text(
                text = statusText,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = "tnum"
                ),
                color = statusColor,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics {
                        liveRegion = LiveRegionMode.Polite
                    }
            )

            FluentExpandableSection(
                visible = isActiveDownload,
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        modifier = Modifier.semantics(mergeDescendants = true) {
                            progressBarRangeInfo = ProgressBarRangeInfo(
                                current = clampedProgress,
                                range = 0f..1f
                            )
                            contentDescription = "Download progress $percentInt percent"
                        },
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = percentInt.toString(),
                            style = MaterialTheme.typography.displaySmall.copy(
                                fontSize = 28.sp,
                                lineHeight = 32.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = (-0.8).sp,
                                fontFeatureSettings = "tnum"
                            ),
                            color = fluent.textPrimary,
                            maxLines = 1
                        )
                        Text(
                            text = "%",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                fontFeatureSettings = "tnum"
                            ),
                            color = fluent.textTertiary,
                            maxLines = 1,
                            modifier = Modifier.padding(bottom = 3.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OtaAppIconArtwork(
    isCalculatorDisguiseActive: Boolean,
    accentColor: Color,
    accentSecondary: Color,
    modifier: Modifier = Modifier
) {
    val backgroundBrush = remember(isCalculatorDisguiseActive, accentColor, accentSecondary) {
        if (isCalculatorDisguiseActive) {
            Brush.linearGradient(
                colors = listOf(NeutralDisguiseTop, NeutralDisguiseBottom)
            )
        } else {
            Brush.linearGradient(
                colors = listOf(MetaBrandHighlight, MetaBrandViolet, accentSecondary, accentColor)
            )
        }
    }
    Box(
        modifier = modifier.background(backgroundBrush),
        contentAlignment = Alignment.Center
    ) {
        if (isCalculatorDisguiseActive) {
            Icon(
                painter = painterResource(R.drawable.ic_launcher_calculator_foreground),
                contentDescription = null,
                tint = NeutralDisguiseGlyph,
                modifier = Modifier.size(92.dp)
            )
        } else {
            Image(
                painter = painterResource(R.drawable.ic_launcher_foreground),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = 1.44f
                        scaleY = 1.44f
                    }
            )
        }
        Spacer(
            modifier = Modifier
                .fillMaxSize()
                .drawWithCache {
                    val sheenCenter = Offset(size.width * 0.92f, size.height * 0.08f)
                    val sheenRadius = size.width * 0.72f
                    val sheenBrush = Brush.radialGradient(
                        colors = listOf(
                            Color.White.copy(alpha = if (isCalculatorDisguiseActive) 0.16f else 0.28f),
                            Color.Transparent
                        ),
                        center = sheenCenter,
                        radius = sheenRadius
                    )
                    onDrawBehind {
                        drawCircle(
                            brush = sheenBrush,
                            radius = sheenRadius,
                            center = sheenCenter
                        )
                    }
                }
        )
    }
}

@Composable
private fun OtaPauseResumeRing(
    ringAlpha: Float,
    ringScale: Float,
    pauseAlpha: Float,
    playAlpha: Float,
    modifier: Modifier = Modifier
) {
    val playPath = remember { Path() }
    Box(
        modifier = modifier
            .size(56.dp)
            .graphicsLayer {
                val safeScale = ringScale.coerceAtLeast(0.01f)
                scaleX = safeScale
                scaleY = safeScale
                alpha = ringAlpha.coerceIn(0f, 1f)
            }
            .clip(CircleShape)
            .background(OtaRingFillColor)
            .border(3.dp, OtaRingStrokeColor, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(28.dp)) {
            val sx = size.width / 30f
            val sy = size.height / 30f

            if (pauseAlpha > 0.005f) {
                val barColor = Color.White.copy(alpha = pauseAlpha.coerceIn(0f, 1f))
                val radius = CornerRadius(1.5f * sx, 1.5f * sy)
                drawRoundRect(
                    color = barColor,
                    topLeft = Offset(8f * sx, 7f * sy),
                    size = Size(5f * sx, 16f * sy),
                    cornerRadius = radius
                )
                drawRoundRect(
                    color = barColor,
                    topLeft = Offset(17f * sx, 7f * sy),
                    size = Size(5f * sx, 16f * sy),
                    cornerRadius = radius
                )
            }

            if (playAlpha > 0.005f) {
                playPath.reset()
                playPath.moveTo(10f * sx, 7f * sy)
                playPath.lineTo(24f * sx, 15f * sy)
                playPath.lineTo(10f * sx, 23f * sy)
                playPath.close()
                drawPath(
                    path = playPath,
                    color = Color.White.copy(alpha = playAlpha.coerceIn(0f, 1f))
                )
            }
        }
    }
}

private fun buildOtaStatusText(
    state: AppUpdateUiState,
    candidateVersionLabel: String
): String {
    val candidateSize = state.candidate?.effectiveSizeBytes(BuildConfig.IS_CELEBI) ?: 0L
    val total = state.totalBytes.takeIf { it > 0L } ?: candidateSize
    val downloaded = state.downloadedBytes.coerceAtLeast(0L)
    return when (state.phase) {
        OtaPhase.DOWNLOADING -> {
            val bytesPart = if (total > 0L) {
                "${FormattingUtils.formatByteSize(downloaded)} / ${FormattingUtils.formatByteSize(total)}"
            } else {
                FormattingUtils.formatByteSize(downloaded)
            }
            if (state.speedBytesPerSec > 0L) {
                "Downloading · $bytesPart · ${formatOtaSpeed(state.speedBytesPerSec)}"
            } else {
                "Downloading · $bytesPart"
            }
        }
        OtaPhase.PAUSED -> {
            if (total > 0L) {
                "Paused · ${FormattingUtils.formatByteSize(downloaded)} / ${FormattingUtils.formatByteSize(total)}"
            } else {
                "Paused · ${FormattingUtils.formatByteSize(downloaded)}"
            }
        }
        OtaPhase.READY_TO_INSTALL -> {
            val verifiedSize = total.takeIf { it > 0L } ?: downloaded
            if (verifiedSize > 0L) {
                "Verified · ${FormattingUtils.formatByteSize(verifiedSize)} · Ready to install"
            } else {
                "Verified · Ready to install"
            }
        }
        OtaPhase.AVAILABLE -> {
            if (candidateSize > 0L) {
                "Version $candidateVersionLabel · ${FormattingUtils.formatByteSize(candidateSize)}"
            } else {
                "Version $candidateVersionLabel"
            }
        }
        OtaPhase.ERROR -> {
            state.errorMessage?.takeIf { it.isNotBlank() } ?: "Download failed"
        }
        else -> {
            "Version $candidateVersionLabel"
        }
    }
}

private fun formatOtaSpeed(bytesPerSec: Long): String {
    if (bytesPerSec < 1024L) return "$bytesPerSec B/s"
    val kbPerSec = bytesPerSec / 1024.0
    if (kbPerSec < 1024.0) {
        return String.format(Locale.US, "%.0f KB/s", kbPerSec.coerceAtLeast(1.0))
    }
    return String.format(Locale.US, "%.1f MB/s", kbPerSec / 1024.0)
}
