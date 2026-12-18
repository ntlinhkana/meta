/* Lucian UX/UI Prompt #432 · MIT License (c) 2026 Seokwoooo · https://lucianlabs.dev/uxui-prompt/#432 */
package com.kana.meta.ui.components

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.kana.meta.R
import com.kana.meta.core.util.FormattingUtils
import com.kana.meta.data.download.MetaExportWorker
import com.kana.meta.ui.theme.FluentColorTokens
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

private const val STAGE_HEIGHT_DP = 236
private const val STAGE_CORNER_DP = 22
private const val STAGE_BORDER_WIDTH_DP = 1.5f
private const val RING_SIZE_DP = 112
private const val DOC_WIDTH_DP = 50
private const val DOC_HEIGHT_DP = 62
private const val CHECK_BADGE_SIZE_DP = 28
private const val PREPARE_BADGE_SIZE_DP = 58
private const val DROP_DURATION_MS = 750
private const val DROP_START_OFFSET_DP = -76f
private const val CHECK_POP_DURATION_MS = 550
private const val CHECK_ALPHA_DURATION_MS = 150
private const val IDLE_FADE_DURATION_MS = 250
private const val IDLE_SCALE_DURATION_MS = 450
private const val BORDER_TRANSITION_MS = 250
private const val RING_COLOR_TRANSITION_MS = 300
private const val RING_SWEEP_TRANSITION_MS = 280
private const val BOB_HALF_CYCLE_MS = 1300
private const val BOB_DISTANCE_DP = -5f
private const val FAILED_MIN_RING_FRACTION = 0.18f
private const val STACKED_ACTION_WIDTH_DP = 310f
private const val STACKED_FONT_SCALE = 1.25f

private val ZipAmberColor = Color(0xFFC27A12)
private val ZipAmberDarkText = Color(0xFFF5A623)
private val PdfCrimsonColor = Color(0xFFE5484D)
private val PdfCrimsonDarkText = Color(0xFFFF7A7E)
private val SheetTopShape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
private val ActionButtonShape = RoundedCornerShape(12.dp)
private val StageShape = RoundedCornerShape(STAGE_CORNER_DP.dp)
private val PrepareBadgeShape = RoundedCornerShape(18.dp)
private val FormatTagPillShape = RoundedCornerShape(4.dp)
private val HeaderFormatChipShape = RoundedCornerShape(8.dp)

private enum class ExportModalPhase {
    PREPARING,
    ACTIVE,
    DONE,
    FAILED
}

@Immutable
private data class ExportAggregateState(
    val phase: ExportModalPhase,
    val progressFraction: Float,
    val donePages: Int,
    val totalPages: Int,
    val completedJobs: Int,
    val totalJobs: Int,
    val activeJobIndex: Int,
    val activeFileName: String,
    val activeFormatTag: String,
    val outputShareUri: String?,
    val outputShareUris: List<String>,
    val outputMimeType: String,
    val outputBytes: Long,
    val errorMessage: String?
) {
    val isDone: Boolean
        get() = phase == ExportModalPhase.DONE

    val isFailed: Boolean
        get() = phase == ExportModalPhase.FAILED

    val isRunningOrPreparing: Boolean
        get() = phase == ExportModalPhase.PREPARING || phase == ExportModalPhase.ACTIVE

    companion object {
        fun initial(totalJobs: Int, fallbackFormatLabel: String): ExportAggregateState {
            val tag = normalizeFormatTag(fallbackFormatLabel)
            return ExportAggregateState(
                phase = ExportModalPhase.PREPARING,
                progressFraction = 0f,
                donePages = 0,
                totalPages = 0,
                completedJobs = 0,
                totalJobs = totalJobs.coerceAtLeast(0),
                activeJobIndex = if (totalJobs > 0) 1 else 0,
                activeFileName = "",
                activeFormatTag = tag,
                outputShareUri = null,
                outputShareUris = emptyList(),
                outputMimeType = resolveFallbackMimeType(tag),
                outputBytes = 0L,
                errorMessage = null
            )
        }
    }
}

private fun normalizeFormatTag(raw: String?): String {
    val cleaned = raw?.trim().orEmpty().uppercase(Locale.ROOT)
    return when {
        cleaned.contains("CBZ") -> "CBZ"
        cleaned.contains("PDF") -> "PDF"
        cleaned.contains("ZIP") -> "ZIP"
        cleaned.isNotEmpty() -> cleaned.take(4)
        else -> "FILE"
    }
}

private fun resolveFallbackMimeType(formatTag: String): String {
    return when (formatTag.uppercase(Locale.ROOT)) {
        "CBZ" -> "application/vnd.comicbook+zip"
        "PDF" -> "application/pdf"
        "ZIP" -> "application/zip"
        else -> "*/*"
    }
}

private fun resolveFormatTagColors(formatTag: String, fluent: FluentColorTokens): Pair<Color, Color> {
    return when (formatTag.uppercase(Locale.ROOT)) {
        "PDF" -> PdfCrimsonColor to Color.White
        "ZIP" -> ZipAmberColor to Color.White
        "CBZ" -> fluent.accent to fluent.onAccent
        else -> fluent.accent to fluent.onAccent
    }
}

private fun resolveFormatChipTextColor(formatTag: String, tagBgColor: Color, fluent: FluentColorTokens): Color {
    if (!fluent.isDark) return tagBgColor
    return when (formatTag.uppercase(Locale.ROOT)) {
        "PDF" -> PdfCrimsonDarkText
        "ZIP" -> ZipAmberDarkText
        "CBZ" -> fluent.accent
        else -> fluent.accent
    }
}

private fun lerpClamped(start: Float, stop: Float, fraction: Float): Float {
    val t = LucianMotionTokens.clampUnit(fraction)
    return start + (stop - start) * t
}

private fun aggregateWorkInfos(
    infos: List<WorkInfo?>,
    fallbackFormatLabel: String
): ExportAggregateState {
    val totalJobs = infos.size
    val fallbackTag = normalizeFormatTag(fallbackFormatLabel)
    if (totalJobs == 0) {
        return ExportAggregateState.initial(totalJobs = 0, fallbackFormatLabel = fallbackTag)
    }

    var succeededCount = 0
    var failedCount = 0
    var cancelledCount = 0
    var runningCount = 0
    var progressSum = 0f
    var aggregateDonePages = 0
    var aggregateTotalPages = 0
    var totalOutputBytes = 0L
    var activeFileName = ""
    var completedFileName = ""
    var failedFileName = ""
    var detectedFormat = ""
    var detectedMime = ""
    var firstError: String? = null
    val shareUris = ArrayList<String>(totalJobs)

    for (info in infos) {
        if (info == null) continue
        val progress = info.progress
        val output = info.outputData
        val progressFormat = progress.getString(MetaExportWorker.KEY_EXPORT_FORMAT)
        val outputFormat = output.getString(MetaExportWorker.KEY_EXPORT_FORMAT)
        if (detectedFormat.isEmpty()) {
            detectedFormat = (outputFormat ?: progressFormat).orEmpty()
        }
        when (info.state) {
            WorkInfo.State.SUCCEEDED -> {
                succeededCount++
                progressSum += 1f
                totalOutputBytes += output.getLong(MetaExportWorker.KEY_OUTPUT_BYTES, 0L).coerceAtLeast(0L)
                val outDone = output.getInt(MetaExportWorker.KEY_DONE_PAGES, 0).coerceAtLeast(0)
                val outTotal = output.getInt(MetaExportWorker.KEY_TOTAL_PAGES, outDone).coerceAtLeast(0)
                aggregateDonePages += outDone
                aggregateTotalPages += outTotal
                val uriStr = output.getString(MetaExportWorker.KEY_SHARE_URI)?.trim().orEmpty()
                if (uriStr.isNotEmpty()) {
                    shareUris.add(uriStr)
                }
                if (detectedMime.isEmpty()) {
                    detectedMime = output.getString(MetaExportWorker.KEY_MIME_TYPE)?.trim().orEmpty()
                }
                val fName = output.getString(MetaExportWorker.KEY_FILE_NAME)?.trim().orEmpty()
                if (fName.isNotEmpty()) {
                    completedFileName = fName
                }
            }
            WorkInfo.State.RUNNING -> {
                runningCount++
                val pct = progress.getInt(MetaExportWorker.KEY_PROGRESS_PERCENT, 0).coerceIn(0, 100)
                val done = progress.getInt(MetaExportWorker.KEY_DONE_PAGES, 0).coerceAtLeast(0)
                val total = progress.getInt(MetaExportWorker.KEY_TOTAL_PAGES, 0).coerceAtLeast(0)
                val jobFraction = if (pct > 0) {
                    pct / 100f
                } else if (total > 0) {
                    (done.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                } else {
                    0f
                }
                progressSum += jobFraction
                aggregateDonePages += done
                aggregateTotalPages += total
                val fName = progress.getString(MetaExportWorker.KEY_FILE_NAME)?.trim().orEmpty()
                if (activeFileName.isEmpty() && fName.isNotEmpty()) {
                    activeFileName = fName
                }
            }
            WorkInfo.State.FAILED -> {
                failedCount++
                val err = output.getString(MetaExportWorker.KEY_ERROR_MESSAGE)?.trim().orEmpty()
                if (firstError == null && err.isNotEmpty()) {
                    firstError = err
                }
                val fName = output.getString(MetaExportWorker.KEY_FILE_NAME)?.trim().orEmpty()
                if (failedFileName.isEmpty() && fName.isNotEmpty()) {
                    failedFileName = fName
                }
            }
            WorkInfo.State.CANCELLED -> {
                cancelledCount++
            }
            WorkInfo.State.ENQUEUED,
            WorkInfo.State.BLOCKED -> {
                val fName = progress.getString(MetaExportWorker.KEY_FILE_NAME)?.trim().orEmpty()
                if (activeFileName.isEmpty() && fName.isNotEmpty()) {
                    activeFileName = fName
                }
            }
        }
    }

    val allFinished = infos.all { it != null && it.state.isFinished }
    val resolvedFormatTag = normalizeFormatTag(detectedFormat.ifEmpty { fallbackTag })
    val resolvedMime = detectedMime.ifEmpty { resolveFallbackMimeType(resolvedFormatTag) }
    val resolvedFileName = when {
        activeFileName.isNotEmpty() -> activeFileName
        completedFileName.isNotEmpty() -> completedFileName
        else -> failedFileName
    }

    val finishedCount = succeededCount + failedCount + cancelledCount
    val phase = when {
        allFinished && succeededCount == totalJobs -> ExportModalPhase.DONE
        allFinished && (failedCount > 0 || cancelledCount > 0) -> ExportModalPhase.FAILED
        runningCount > 0 || finishedCount > 0 -> ExportModalPhase.ACTIVE
        else -> ExportModalPhase.PREPARING
    }

    val aggregateProgress = when (phase) {
        ExportModalPhase.DONE -> 1f
        else -> (progressSum / totalJobs.toFloat()).coerceIn(0f, 1f)
    }

    val resolvedError = if (phase == ExportModalPhase.FAILED) {
        when {
            totalJobs > 1 && failedCount > 0 -> {
                if (succeededCount > 0) {
                    "$failedCount of $totalJobs exports failed ($succeededCount completed)"
                } else {
                    firstError ?: "$failedCount of $totalJobs exports failed"
                }
            }
            failedCount > 0 -> firstError ?: "Export failed"
            cancelledCount > 0 -> "Export canceled"
            else -> "Export failed"
        }
    } else {
        null
    }

    return ExportAggregateState(
        phase = phase,
        progressFraction = aggregateProgress,
        donePages = aggregateDonePages,
        totalPages = aggregateTotalPages,
        completedJobs = succeededCount,
        totalJobs = totalJobs,
        activeJobIndex = (finishedCount + 1).coerceIn(1, totalJobs),
        activeFileName = resolvedFileName,
        activeFormatTag = resolvedFormatTag,
        outputShareUri = shareUris.firstOrNull(),
        outputShareUris = shareUris,
        outputMimeType = resolvedMime,
        outputBytes = totalOutputBytes,
        errorMessage = resolvedError
    )
}

private fun shareExportedOutputs(
    context: Context,
    shareUriStrings: List<String>,
    mimeType: String,
    formatTag: String
) {
    if (shareUriStrings.isEmpty()) {
        Toast.makeText(context, "Exported file URI is unavailable for sharing", Toast.LENGTH_SHORT).show()
        return
    }
    val uris = ArrayList<Uri>(shareUriStrings.size)
    for (raw in shareUriStrings) {
        val parsed = runCatching { raw.toUri() }.getOrNull()
        if (parsed != null) {
            uris.add(parsed)
        }
    }
    if (uris.isEmpty()) {
        Toast.makeText(context, "Exported file URI is unavailable for sharing", Toast.LENGTH_SHORT).show()
        return
    }
    val intent = if (uris.size == 1) {
        val singleUri = uris[0]
        Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, singleUri)
            clipData = ClipData.newRawUri(null, singleUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = mimeType
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            val clip = ClipData.newRawUri(null, uris[0])
            for (i in 1 until uris.size) {
                clip.addItem(ClipData.Item(uris[i]))
            }
            clipData = clip
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
    val chooserTitle = if (uris.size == 1) {
        "Share $formatTag"
    } else {
        "Share ${uris.size} $formatTag files"
    }
    val chooserIntent = Intent.createChooser(intent, chooserTitle).apply {
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    try {
        context.startActivity(chooserIntent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "No app available to share this file", Toast.LENGTH_SHORT).show()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LucianFileExportModal(
    exportWorkIds: List<UUID>,
    formatLabel: String,
    titleSummary: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val workManager = remember(context) { WorkManager.getInstance(context.applicationContext) }

    val exportState by produceState(
        initialValue = ExportAggregateState.initial(
            totalJobs = exportWorkIds.size,
            fallbackFormatLabel = formatLabel
        ),
        key1 = exportWorkIds,
        key2 = workManager
    ) {
        if (exportWorkIds.isEmpty()) {
            value = ExportAggregateState.initial(
                totalJobs = 0,
                fallbackFormatLabel = formatLabel
            )
            return@produceState
        }
        val flows = exportWorkIds.map { id ->
            workManager.getWorkInfoByIdFlow(id)
        }
        combine(flows) { infos ->
            aggregateWorkInfos(
                infos = infos.toList(),
                fallbackFormatLabel = formatLabel
            )
        }.collect { aggregated ->
            value = aggregated
        }
    }

    var peakProgress by remember(exportWorkIds) { mutableFloatStateOf(0f) }
    var triggeredDoneHaptic by remember(exportWorkIds) { mutableStateOf(false) }

    LaunchedEffect(exportState.progressFraction, exportState.phase) {
        if (exportState.phase == ExportModalPhase.ACTIVE || exportState.phase == ExportModalPhase.DONE) {
            if (exportState.progressFraction > peakProgress) {
                peakProgress = exportState.progressFraction
            }
        }
        if (exportState.isDone && !triggeredDoneHaptic) {
            triggeredDoneHaptic = true
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }

    val effectiveRingTarget = when (exportState.phase) {
        ExportModalPhase.PREPARING -> 0f
        ExportModalPhase.ACTIVE -> exportState.progressFraction.coerceIn(0f, 1f)
        ExportModalPhase.DONE -> 1f
        ExportModalPhase.FAILED -> peakProgress.coerceIn(FAILED_MIN_RING_FRACTION, 0.95f)
    }

    val animatedRingFractionState = animateFloatAsState(
        targetValue = effectiveRingTarget,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = RING_SWEEP_TRANSITION_MS,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "exportRingSweep"
    )

    val displayPercent = (exportState.progressFraction * 100f).roundToInt().coerceIn(0, 100)
    val formatTag = exportState.activeFormatTag
    val (tagBgColor, tagFgColor) = remember(formatTag, fluent) {
        resolveFormatTagColors(formatTag, fluent)
    }
    val headerChipTextColor = remember(formatTag, tagBgColor, fluent) {
        resolveFormatChipTextColor(formatTag, tagBgColor, fluent)
    }

    val headerTitle = when (exportState.phase) {
        ExportModalPhase.PREPARING -> "Preparing $formatTag"
        ExportModalPhase.ACTIVE -> if (exportState.totalJobs > 1) {
            "Exporting ${exportState.totalJobs} Files"
        } else {
            "Exporting $formatTag"
        }
        ExportModalPhase.DONE -> "Export Complete"
        ExportModalPhase.FAILED -> "Export Failed"
    }

    val announcementBucket = (displayPercent / 25) * 25
    val liveAnnouncement = remember(
        exportState.phase,
        announcementBucket,
        exportState.completedJobs,
        exportState.totalJobs,
        exportState.activeJobIndex,
        exportState.activeFileName,
        exportState.outputBytes,
        exportState.errorMessage,
        formatTag,
        titleSummary
    ) {
        when (exportState.phase) {
            ExportModalPhase.PREPARING -> "Preparing $formatTag export"
            ExportModalPhase.ACTIVE -> if (exportState.totalJobs > 1) {
                "Exporting file ${exportState.activeJobIndex} of ${exportState.totalJobs}, $announcementBucket percent"
            } else {
                "Exporting $formatTag, $announcementBucket percent"
            }
            ExportModalPhase.DONE -> if (exportState.totalJobs > 1) {
                "${exportState.completedJobs} files exported"
            } else {
                val name = exportState.activeFileName.ifBlank { titleSummary }
                val sizeLabel = if (exportState.outputBytes > 0L) {
                    " (${FormattingUtils.formatByteSize(exportState.outputBytes)})"
                } else {
                    ""
                }
                "Export complete: $name$sizeLabel"
            }
            ExportModalPhase.FAILED -> exportState.errorMessage ?: "Export failed"
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = modifier,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = fluent.surfaceElevated,
        contentColor = fluent.textPrimary,
        dragHandle = { FluentSheetDragHandle() },
        shape = SheetTopShape
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = headerTitle,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = fluent.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (titleSummary.isNotBlank()) {
                        Text(
                            text = titleSummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = fluent.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Surface(
                    shape = HeaderFormatChipShape,
                    color = tagBgColor.copy(alpha = if (fluent.isDark) 0.22f else 0.14f),
                    border = BorderStroke(1.dp, tagBgColor.copy(alpha = 0.48f))
                ) {
                    Text(
                        text = formatTag,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = headerChipTextColor,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        maxLines = 1
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ExportStageZone(
                    state = exportState,
                    titleSummary = titleSummary,
                    formatTag = formatTag,
                    tagBgColor = tagBgColor,
                    tagFgColor = tagFgColor,
                    ringSweepFractionState = animatedRingFractionState,
                    displayPercent = displayPercent,
                    dropResetKey = exportWorkIds,
                    liveAnnouncement = liveAnnouncement,
                    fluent = fluent,
                    reduceMotion = reduceMotion,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val stackButtons = maxWidth.value < STACKED_ACTION_WIDTH_DP ||
                    density.fontScale > STACKED_FONT_SCALE

                val readyShareUris = if (exportState.outputShareUris.isNotEmpty()) {
                    exportState.outputShareUris
                } else {
                    listOfNotNull(exportState.outputShareUri)
                }
                val onShareReady: () -> Unit = {
                    shareExportedOutputs(
                        context = context,
                        shareUriStrings = readyShareUris,
                        mimeType = exportState.outputMimeType,
                        formatTag = formatTag
                    )
                }

                when {
                    exportState.isRunningOrPreparing -> {
                        val onCancelExport: () -> Unit = {
                            for (id in exportWorkIds) {
                                workManager.cancelWorkById(id)
                            }
                            onDismiss()
                        }
                        ExportActionPair(
                            stacked = stackButtons,
                            secondaryLabel = "Cancel Export",
                            onSecondaryClick = onCancelExport,
                            primaryLabel = "Run in Background",
                            onPrimaryClick = onDismiss,
                            primaryIconRes = null,
                            secondaryIsDanger = true,
                            fluent = fluent
                        )
                    }
                    exportState.isDone -> {
                        ExportActionPair(
                            stacked = stackButtons,
                            secondaryLabel = "Done",
                            onSecondaryClick = onDismiss,
                            primaryLabel = "Share",
                            onPrimaryClick = onShareReady,
                            primaryIconRes = R.drawable.ic_share,
                            secondaryIsDanger = false,
                            fluent = fluent
                        )
                    }
                    else -> {
                        if (readyShareUris.isNotEmpty()) {
                            val shareReadyLabel = "Share ${readyShareUris.size} Ready"
                            if (onRetry != null) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    ExportActionPair(
                                        stacked = stackButtons,
                                        secondaryLabel = "Retry Failed",
                                        onSecondaryClick = onRetry,
                                        primaryLabel = shareReadyLabel,
                                        onPrimaryClick = onShareReady,
                                        primaryIconRes = R.drawable.ic_share,
                                        secondaryIsDanger = false,
                                        fluent = fluent
                                    )
                                    OutlinedButton(
                                        onClick = onDismiss,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 44.dp),
                                        shape = ActionButtonShape,
                                        border = BorderStroke(1.dp, fluent.borderStrong)
                                    ) {
                                        Text(
                                            text = "Close",
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            } else {
                                ExportActionPair(
                                    stacked = stackButtons,
                                    secondaryLabel = "Close",
                                    onSecondaryClick = onDismiss,
                                    primaryLabel = shareReadyLabel,
                                    onPrimaryClick = onShareReady,
                                    primaryIconRes = R.drawable.ic_share,
                                    secondaryIsDanger = false,
                                    fluent = fluent
                                )
                            }
                        } else if (onRetry != null) {
                            ExportActionPair(
                                stacked = stackButtons,
                                secondaryLabel = "Close",
                                onSecondaryClick = onDismiss,
                                primaryLabel = "Retry",
                                onPrimaryClick = onRetry,
                                primaryIconRes = R.drawable.ic_refresh,
                                secondaryIsDanger = false,
                                fluent = fluent
                            )
                        } else {
                            OutlinedButton(
                                onClick = onDismiss,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp),
                                shape = ActionButtonShape,
                                border = BorderStroke(1.dp, fluent.borderStrong)
                            ) {
                                Text(
                                    text = "Close",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}

@Composable
private fun ExportStageZone(
    state: ExportAggregateState,
    titleSummary: String,
    formatTag: String,
    tagBgColor: Color,
    tagFgColor: Color,
    ringSweepFractionState: State<Float>,
    displayPercent: Int,
    dropResetKey: Any,
    liveAnnouncement: String,
    fluent: FluentColorTokens,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier
) {
    val isPreparing = state.phase == ExportModalPhase.PREPARING
    val isActiveOrTerminal = !isPreparing

    val targetFillColor = when (state.phase) {
        ExportModalPhase.PREPARING -> fluent.textPrimary.copy(alpha = if (fluent.isDark) 0.04f else 0.025f)
        ExportModalPhase.ACTIVE -> fluent.accent.copy(alpha = if (fluent.isDark) 0.10f else 0.06f)
        ExportModalPhase.DONE -> fluent.success.copy(alpha = if (fluent.isDark) 0.11f else 0.07f)
        ExportModalPhase.FAILED -> fluent.danger.copy(alpha = if (fluent.isDark) 0.10f else 0.06f)
    }
    val stageFillColorState = animateColorAsState(
        targetValue = targetFillColor,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = BORDER_TRANSITION_MS,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "exportStageFill"
    )

    val targetSolidBorderColor = when (state.phase) {
        ExportModalPhase.PREPARING -> fluent.borderStrong
        ExportModalPhase.ACTIVE -> fluent.accent
        ExportModalPhase.DONE -> fluent.success
        ExportModalPhase.FAILED -> fluent.danger
    }
    val solidBorderColorState = animateColorAsState(
        targetValue = targetSolidBorderColor,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = BORDER_TRANSITION_MS,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "exportStageBorderColor"
    )

    val borderSolidProgressState = animateFloatAsState(
        targetValue = if (isPreparing) 0f else 1f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = BORDER_TRANSITION_MS,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "exportBorderSolid"
    )

    val idleAlphaState = animateFloatAsState(
        targetValue = if (isPreparing) 1f else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = IDLE_FADE_DURATION_MS,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "exportIdleAlpha"
    )

    val idleScaleState = animateFloatAsState(
        targetValue = if (isPreparing) 1f else 0.85f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = IDLE_SCALE_DURATION_MS,
            easing = LucianMotionTokens.Overshoot15,
            reduceMotion = reduceMotion
        ),
        label = "exportIdleScale"
    )

    val activeLayerAlphaState = animateFloatAsState(
        targetValue = if (isActiveOrTerminal) 1f else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = IDLE_FADE_DURATION_MS,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "exportActiveAlpha"
    )

    val dropClock = remember(dropResetKey) {
        Animatable(if (reduceMotion) 1f else 0f)
    }
    var hasStartedDrop by remember(dropResetKey) { mutableStateOf(false) }
    var dropStartUptimeMs by remember(dropResetKey) { mutableLongStateOf(0L) }
    var showDoneBadge by remember(dropResetKey) { mutableStateOf(state.isDone && reduceMotion) }
    var showFailBadge by remember(dropResetKey) { mutableStateOf(state.isFailed && reduceMotion) }

    LaunchedEffect(isActiveOrTerminal, reduceMotion, dropResetKey) {
        if (!isActiveOrTerminal) {
            hasStartedDrop = false
            dropStartUptimeMs = 0L
            dropClock.snapTo(if (reduceMotion) 1f else 0f)
            return@LaunchedEffect
        }
        if (reduceMotion) {
            hasStartedDrop = true
            dropStartUptimeMs = SystemClock.uptimeMillis()
            dropClock.snapTo(1f)
            return@LaunchedEffect
        }
        if (!hasStartedDrop) {
            hasStartedDrop = true
            dropStartUptimeMs = SystemClock.uptimeMillis()
            dropClock.snapTo(0f)
            dropClock.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = DROP_DURATION_MS,
                    easing = LinearEasing
                )
            )
        }
    }

    LaunchedEffect(state.isDone, state.isFailed, reduceMotion, dropResetKey) {
        if (!state.isDone && !state.isFailed) {
            showDoneBadge = false
            showFailBadge = false
            return@LaunchedEffect
        }
        if (reduceMotion) {
            showDoneBadge = state.isDone
            showFailBadge = state.isFailed
            return@LaunchedEffect
        }
        val startedAt = dropStartUptimeMs
        val elapsed = if (startedAt > 0L) (SystemClock.uptimeMillis() - startedAt).coerceAtLeast(0L) else 0L
        if (elapsed < 260L) {
            delay(260L - elapsed)
        }
        showDoneBadge = state.isDone
        showFailBadge = state.isFailed
    }

    val ringStrokeColorState = animateColorAsState(
        targetValue = when (state.phase) {
            ExportModalPhase.DONE -> fluent.success
            ExportModalPhase.FAILED -> fluent.danger
            ExportModalPhase.PREPARING,
            ExportModalPhase.ACTIVE -> fluent.accent
        },
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = RING_COLOR_TRANSITION_MS,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "exportRingColor"
    )

    val checkBadgeScaleState = animateFloatAsState(
        targetValue = if (showDoneBadge) 1f else 0.2f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = CHECK_POP_DURATION_MS,
            easing = LucianMotionTokens.Overshoot19,
            reduceMotion = reduceMotion
        ),
        label = "exportCheckScale"
    )

    val checkBadgeAlphaState = animateFloatAsState(
        targetValue = if (showDoneBadge) 1f else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = CHECK_ALPHA_DURATION_MS,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "exportCheckAlpha"
    )

    val failBadgeScaleState = animateFloatAsState(
        targetValue = if (showFailBadge) 1f else 0.2f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = CHECK_POP_DURATION_MS,
            easing = LucianMotionTokens.Overshoot19,
            reduceMotion = reduceMotion
        ),
        label = "exportFailScale"
    )

    val failBadgeAlphaState = animateFloatAsState(
        targetValue = if (showFailBadge) 1f else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = CHECK_ALPHA_DURATION_MS,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "exportFailAlpha"
    )

    val primaryLine = remember(
        state.phase,
        state.activeFileName,
        state.completedJobs,
        state.totalJobs,
        titleSummary,
        formatTag
    ) {
        when {
            state.isDone && state.totalJobs > 1 -> "${state.completedJobs} files exported"
            state.activeFileName.isNotBlank() -> state.activeFileName
            titleSummary.isNotBlank() -> titleSummary
            else -> "$formatTag export"
        }
    }

    val statusCaption = remember(
        state.phase,
        state.donePages,
        state.totalPages,
        state.activeJobIndex,
        state.totalJobs,
        state.outputBytes,
        state.errorMessage,
        displayPercent,
        formatTag
    ) {
        when (state.phase) {
            ExportModalPhase.PREPARING -> "Queued for export"
            ExportModalPhase.ACTIVE -> when {
                state.totalJobs > 1 -> "File ${state.activeJobIndex} of ${state.totalJobs} · $displayPercent%"
                state.totalPages > 0 -> {
                    val safeDone = state.donePages.coerceIn(0, state.totalPages)
                    "Exporting page $safeDone / ${state.totalPages} · $displayPercent%"
                }
                else -> "Exporting $formatTag · $displayPercent%"
            }
            ExportModalPhase.DONE -> when {
                state.outputBytes > 0L -> FormattingUtils.formatByteSize(state.outputBytes)
                state.totalJobs > 1 -> "All files ready to share"
                else -> "Ready to share"
            }
            ExportModalPhase.FAILED -> state.errorMessage ?: "Export failed"
        }
    }

    Box(
        modifier = modifier
            .height(STAGE_HEIGHT_DP.dp)
            .clip(StageShape)
            .drawWithCache {
                val strokePx = STAGE_BORDER_WIDTH_DP.dp.toPx()
                val halfStroke = strokePx * 0.5f
                val cornerPx = STAGE_CORNER_DP.dp.toPx()
                val insetCorner = (cornerPx - halfStroke).coerceAtLeast(0f)
                val insetTopLeft = Offset(halfStroke, halfStroke)
                val insetSize = Size(
                    width = (size.width - strokePx).coerceAtLeast(0f),
                    height = (size.height - strokePx).coerceAtLeast(0f)
                )
                val dashPx = 6.dp.toPx()
                val gapPx = 5.dp.toPx()
                val dashedStroke = Stroke(
                    width = strokePx,
                    cap = StrokeCap.Round,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(dashPx, gapPx), 0f)
                )
                val solidStroke = Stroke(width = strokePx)
                val outerRadius = CornerRadius(cornerPx, cornerPx)
                val insetRadius = CornerRadius(insetCorner, insetCorner)
                val dashedBaseColor = fluent.borderStrong

                onDrawBehind {
                    drawRoundRect(
                        color = stageFillColorState.value,
                        topLeft = Offset.Zero,
                        size = size,
                        cornerRadius = outerRadius
                    )
                    val solidFraction = LucianMotionTokens.clampUnit(borderSolidProgressState.value)
                    val dashedFraction = LucianMotionTokens.clampUnit(1f - solidFraction)
                    if (dashedFraction > 0.01f) {
                        val dashAlpha = LucianMotionTokens.clampUnit(dashedBaseColor.alpha * dashedFraction)
                        drawRoundRect(
                            color = dashedBaseColor.copy(alpha = dashAlpha),
                            topLeft = insetTopLeft,
                            size = insetSize,
                            cornerRadius = insetRadius,
                            style = dashedStroke
                        )
                    }
                    if (solidFraction > 0.01f) {
                        val solidColor = solidBorderColorState.value
                        val solidAlpha = LucianMotionTokens.clampUnit(solidColor.alpha * solidFraction)
                        drawRoundRect(
                            color = solidColor.copy(alpha = solidAlpha),
                            topLeft = insetTopLeft,
                            size = insetSize,
                            cornerRadius = insetRadius,
                            style = solidStroke
                        )
                    }
                }
            }
            .padding(horizontal = 18.dp, vertical = 16.dp)
            .semantics {
                liveRegion = LiveRegionMode.Polite
                contentDescription = liveAnnouncement
            },
        contentAlignment = Alignment.Center
    ) {
        if (isPreparing || idleAlphaState.value > 0.01f) {
            PreparingFormatBadgeLayer(
                formatTag = formatTag,
                tagBgColor = tagBgColor,
                totalJobs = state.totalJobs,
                titleSummary = titleSummary,
                animateBob = isPreparing && !reduceMotion,
                fluent = fluent,
                modifier = Modifier
                    .fillMaxWidth()
                    .clearAndSetSemantics {}
                    .graphicsLayer {
                        alpha = LucianMotionTokens.clampUnit(idleAlphaState.value)
                        val safeScale = idleScaleState.value.coerceAtLeast(0.5f)
                        scaleX = safeScale
                        scaleY = safeScale
                    }
            )
        }

        if (isActiveOrTerminal || activeLayerAlphaState.value > 0.01f) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clearAndSetSemantics {}
                    .graphicsLayer {
                        alpha = LucianMotionTokens.clampUnit(activeLayerAlphaState.value)
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box(
                    modifier = Modifier.size(RING_SIZE_DP.dp),
                    contentAlignment = Alignment.Center
                ) {
                    ProgressRingCanvas(
                        sweepFractionState = ringSweepFractionState,
                        trackColor = fluent.border,
                        progressColorState = ringStrokeColorState,
                        modifier = Modifier.fillMaxSize()
                    )

                    FoldedDocumentGlyph(
                        formatTag = formatTag,
                        tagBgColor = tagBgColor,
                        tagFgColor = tagFgColor,
                        dropClockState = dropClock.asState(),
                        reduceMotion = reduceMotion,
                        fluent = fluent
                    )

                    if (showDoneBadge || checkBadgeAlphaState.value > 0.01f) {
                        StatusPopBadge(
                            isSuccess = true,
                            fluent = fluent,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 12.dp, bottom = 10.dp)
                                .graphicsLayer {
                                    alpha = LucianMotionTokens.clampUnit(checkBadgeAlphaState.value)
                                    val s = checkBadgeScaleState.value.coerceAtLeast(0f)
                                    scaleX = s
                                    scaleY = s
                                }
                        )
                    }

                    if (showFailBadge || failBadgeAlphaState.value > 0.01f) {
                        StatusPopBadge(
                            isSuccess = false,
                            fluent = fluent,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 12.dp, bottom = 10.dp)
                                .graphicsLayer {
                                    alpha = LucianMotionTokens.clampUnit(failBadgeAlphaState.value)
                                    val s = failBadgeScaleState.value.coerceAtLeast(0f)
                                    scaleX = s
                                    scaleY = s
                                }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = primaryLine,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 13.5.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.textPrimary,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(3.dp))

                Text(
                    text = statusCaption,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = 12.5.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    fontWeight = if (state.isFailed || state.isDone) FontWeight.SemiBold else FontWeight.Medium,
                    color = when (state.phase) {
                        ExportModalPhase.FAILED -> fluent.danger
                        ExportModalPhase.DONE -> fluent.success
                        ExportModalPhase.PREPARING,
                        ExportModalPhase.ACTIVE -> fluent.textSecondary
                    },
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun PreparingFormatBadgeLayer(
    formatTag: String,
    tagBgColor: Color,
    totalJobs: Int,
    titleSummary: String,
    animateBob: Boolean,
    fluent: FluentColorTokens,
    modifier: Modifier = Modifier
) {
    val bobOffsetState: State<Float> = if (animateBob) {
        val infinite = rememberInfiniteTransition(label = "exportPrepareBob")
        infinite.animateFloat(
            initialValue = 0f,
            targetValue = BOB_DISTANCE_DP,
            animationSpec = infiniteRepeatable(
                animation = tween(
                    durationMillis = BOB_HALF_CYCLE_MS,
                    easing = FastOutSlowInEasing
                ),
                repeatMode = RepeatMode.Reverse
            ),
            label = "exportPrepareBobY"
        )
    } else {
        remember { mutableFloatStateOf(0f) }
    }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(PREPARE_BADGE_SIZE_DP.dp)
                .graphicsLayer {
                    translationY = bobOffsetState.value.dp.toPx()
                    shadowElevation = 6.dp.toPx()
                    shape = PrepareBadgeShape
                    clip = false
                }
                .clip(PrepareBadgeShape)
                .background(if (fluent.isDark) fluent.surfaceElevated else fluent.surface)
                .border(1.dp, fluent.border, PrepareBadgeShape),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .drawWithCache {
                            val sx = size.width / 24f
                            val sy = size.height / 24f
                            val stroke = Stroke(
                                width = 2.dp.toPx(),
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round
                            )
                            val arrowPath = Path().apply {
                                moveTo(12f * sx, 15.5f * sy)
                                lineTo(12f * sx, 5f * sy)
                                moveTo(7.5f * sx, 9.5f * sy)
                                lineTo(12f * sx, 4.8f * sy)
                                lineTo(16.5f * sx, 9.5f * sy)
                            }
                            val trayPath = Path().apply {
                                moveTo(5f * sx, 15f * sy)
                                lineTo(5f * sx, 17.5f * sy)
                                quadraticTo(5f * sx, 20f * sy, 7.5f * sx, 20f * sy)
                                lineTo(16.5f * sx, 20f * sy)
                                quadraticTo(19f * sx, 20f * sy, 19f * sx, 17.5f * sy)
                                lineTo(19f * sx, 15f * sy)
                            }
                            val trayTint = fluent.textSecondary
                            onDrawBehind {
                                drawPath(path = arrowPath, color = tagBgColor, style = stroke)
                                drawPath(path = trayPath, color = trayTint, style = stroke)
                            }
                        }
                )
                Text(
                    text = formatTag,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 8.5.sp,
                        lineHeight = 9.sp,
                        letterSpacing = 0.3.sp
                    ),
                    fontWeight = FontWeight.ExtraBold,
                    color = resolveFormatChipTextColor(formatTag, tagBgColor, fluent),
                    maxLines = 1
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        Text(
            text = if (totalJobs > 1) {
                "Preparing $totalJobs $formatTag files..."
            } else {
                "Preparing $formatTag export..."
            },
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.5.sp),
            fontWeight = FontWeight.SemiBold,
            color = fluent.textPrimary,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        if (titleSummary.isNotBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = titleSummary,
                style = MaterialTheme.typography.bodySmall,
                color = fluent.textTertiary,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun ProgressRingCanvas(
    sweepFractionState: State<Float>,
    trackColor: Color,
    progressColorState: State<Color>,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.drawWithCache {
            val minDim = size.minDimension
            val strokePx = minDim * (4f / 100f)
            val radius = minDim * 0.46f
            val diameter = radius * 2f
            val topLeft = Offset(
                x = (size.width - diameter) * 0.5f,
                y = (size.height - diameter) * 0.5f
            )
            val arcSize = Size(diameter, diameter)
            val trackStroke = Stroke(width = strokePx, cap = StrokeCap.Round)
            val progressStroke = Stroke(width = strokePx, cap = StrokeCap.Round)

            onDrawBehind {
                drawArc(
                    color = trackColor,
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = trackStroke
                )
                val clamped = LucianMotionTokens.clampUnit(sweepFractionState.value)
                val sweepDeg = 360f * clamped
                if (sweepDeg > 0.5f) {
                    drawArc(
                        color = progressColorState.value,
                        startAngle = -90f,
                        sweepAngle = sweepDeg,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = progressStroke
                    )
                }
            }
        }
    )
}

@Composable
private fun FoldedDocumentGlyph(
    formatTag: String,
    tagBgColor: Color,
    tagFgColor: Color,
    dropClockState: State<Float>,
    reduceMotion: Boolean,
    fluent: FluentColorTokens,
    modifier: Modifier = Modifier
) {
    val pageFill = if (fluent.isDark) fluent.surfaceElevated else fluent.surface
    val pageBorder = fluent.borderStrong
    val foldFill = if (fluent.isDark) fluent.borderStrong else fluent.sunken
    val lineFill = fluent.borderStrong

    Box(
        modifier = modifier
            .size(width = DOC_WIDTH_DP.dp, height = DOC_HEIGHT_DP.dp)
            .graphicsLayer {
                if (reduceMotion) {
                    alpha = 1f
                    translationY = 0f
                    rotationZ = 0f
                    scaleX = 1f
                    scaleY = 1f
                } else {
                    val t = LucianMotionTokens.clampUnit(dropClockState.value)
                    val dropAlpha: Float
                    val offsetDp: Float
                    val rotDeg: Float
                    val sx: Float
                    val sy: Float
                    when {
                        t <= 0.45f -> {
                            val seg = LucianMotionTokens.clampUnit(t / 0.45f)
                            val eased = LucianMotionTokens.clampUnit(LucianMotionTokens.DropEase.transform(seg))
                            dropAlpha = eased
                            offsetDp = lerpClamped(DROP_START_OFFSET_DP, 4f, eased)
                            rotDeg = lerpClamped(-14f, 2f, eased)
                            sx = lerpClamped(1f, 1.06f, eased)
                            sy = lerpClamped(1f, 0.90f, eased)
                        }
                        t <= 0.65f -> {
                            val seg = LucianMotionTokens.clampUnit((t - 0.45f) / 0.20f)
                            val eased = LucianMotionTokens.clampUnit(LucianMotionTokens.DropEase.transform(seg))
                            dropAlpha = 1f
                            offsetDp = lerpClamped(4f, -3f, eased)
                            rotDeg = lerpClamped(2f, 0f, eased)
                            sx = lerpClamped(1.06f, 0.98f, eased)
                            sy = lerpClamped(0.90f, 1.03f, eased)
                        }
                        else -> {
                            val seg = LucianMotionTokens.clampUnit((t - 0.65f) / 0.35f)
                            val eased = LucianMotionTokens.clampUnit(LucianMotionTokens.DropEase.transform(seg))
                            dropAlpha = 1f
                            offsetDp = lerpClamped(-3f, 0f, eased)
                            rotDeg = 0f
                            sx = lerpClamped(0.98f, 1f, eased)
                            sy = lerpClamped(1.03f, 1f, eased)
                        }
                    }
                    alpha = LucianMotionTokens.clampUnit(dropAlpha)
                    translationY = offsetDp.dp.toPx()
                    rotationZ = rotDeg
                    scaleX = sx.coerceAtLeast(0.5f)
                    scaleY = sy.coerceAtLeast(0.5f)
                }
            }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithCache {
                    val sx = size.width / 50f
                    val sy = size.height / 62f
                    val strokePx = 1.4f * sx

                    val pagePath = Path().apply {
                        moveTo(6f * sx, 1f * sy)
                        lineTo(32f * sx, 1f * sy)
                        lineTo(47f * sx, 16f * sy)
                        lineTo(47f * sx, 55f * sy)
                        quadraticTo(47f * sx, 61f * sy, 41f * sx, 61f * sy)
                        lineTo(6f * sx, 61f * sy)
                        quadraticTo(0.8f * sx, 61f * sy, 0.8f * sx, 55f * sy)
                        lineTo(0.8f * sx, 7f * sy)
                        quadraticTo(0.8f * sx, 1f * sy, 6f * sx, 1f * sy)
                        close()
                    }

                    val foldPath = Path().apply {
                        moveTo(32f * sx, 1f * sy)
                        lineTo(32f * sx, 11f * sy)
                        quadraticTo(32f * sx, 16f * sy, 37f * sx, 16f * sy)
                        lineTo(47f * sx, 16f * sy)
                        close()
                    }

                    val line1TopLeft = Offset(9f * sx, 22f * sy)
                    val line1Size = Size(24f * sx, 3f * sy)
                    val line2TopLeft = Offset(9f * sx, 29f * sy)
                    val line2Size = Size(30f * sx, 3f * sy)
                    val lineCorner = CornerRadius(1.5f * sx, 1.5f * sy)
                    val borderStroke = Stroke(width = strokePx, join = StrokeJoin.Round)

                    onDrawBehind {
                        drawPath(path = pagePath, color = pageFill)
                        drawPath(path = foldPath, color = foldFill)
                        drawPath(path = pagePath, color = pageBorder, style = borderStroke)
                        drawRoundRect(
                            color = lineFill,
                            topLeft = line1TopLeft,
                            size = line1Size,
                            cornerRadius = lineCorner
                        )
                        drawRoundRect(
                            color = lineFill,
                            topLeft = line2TopLeft,
                            size = line2Size,
                            cornerRadius = lineCorner
                        )
                    }
                }
        )

        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .offset(x = (-4).dp, y = 40.dp)
                .widthIn(min = 30.dp)
                .heightIn(min = 15.dp)
                .clip(FormatTagPillShape)
                .background(tagBgColor)
                .padding(horizontal = 4.dp, vertical = 1.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = formatTag,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 8.5.sp,
                    lineHeight = 9.sp,
                    letterSpacing = 0.25.sp
                ),
                fontWeight = FontWeight.ExtraBold,
                color = tagFgColor,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun StatusPopBadge(
    isSuccess: Boolean,
    fluent: FluentColorTokens,
    modifier: Modifier = Modifier
) {
    val badgeBg = if (isSuccess) fluent.success else fluent.danger
    val iconColor = if (isSuccess) {
        if (fluent.isDark) fluent.sunken else Color.White
    } else {
        fluent.onDanger
    }

    Box(
        modifier = modifier
            .size(CHECK_BADGE_SIZE_DP.dp)
            .clip(CircleShape)
            .background(badgeBg)
            .border(3.dp, fluent.surfaceElevated, CircleShape)
            .drawWithCache {
                val sx = size.width / 24f
                val sy = size.height / 24f
                val stroke = Stroke(
                    width = 2.6.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
                val checkPath = Path().apply {
                    moveTo(7f * sx, 12.4f * sy)
                    lineTo(10.5f * sx, 15.8f * sy)
                    lineTo(17.4f * sx, 8.6f * sy)
                }
                val crossPath = Path().apply {
                    moveTo(8.5f * sx, 8.5f * sy)
                    lineTo(15.5f * sx, 15.5f * sy)
                    moveTo(15.5f * sx, 8.5f * sy)
                    lineTo(8.5f * sx, 15.5f * sy)
                }
                onDrawBehind {
                    drawPath(
                        path = if (isSuccess) checkPath else crossPath,
                        color = iconColor,
                        style = stroke
                    )
                }
            }
    )
}

@Composable
private fun ExportActionPair(
    stacked: Boolean,
    secondaryLabel: String,
    onSecondaryClick: () -> Unit,
    primaryLabel: String,
    onPrimaryClick: () -> Unit,
    primaryIconRes: Int?,
    secondaryIsDanger: Boolean,
    fluent: FluentColorTokens,
    modifier: Modifier = Modifier
) {
    val secondaryBorderColor = if (secondaryIsDanger) {
        fluent.danger.copy(alpha = 0.55f)
    } else {
        fluent.borderStrong
    }
    val secondaryContentColor = if (secondaryIsDanger) {
        fluent.danger
    } else {
        fluent.textPrimary
    }

    if (stacked) {
        Column(
            modifier = modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onPrimaryClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                shape = ActionButtonShape,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = fluent.accent,
                    contentColor = fluent.onAccent
                )
            ) {
                if (primaryIconRes != null) {
                    Icon(
                        painter = painterResource(primaryIconRes),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                }
                Text(
                    text = primaryLabel,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            OutlinedButton(
                onClick = onSecondaryClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                shape = ActionButtonShape,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                border = BorderStroke(1.dp, secondaryBorderColor),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = secondaryContentColor)
            ) {
                Text(
                    text = secondaryLabel,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    } else {
        Row(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = onSecondaryClick,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp),
                shape = ActionButtonShape,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                border = BorderStroke(1.dp, secondaryBorderColor),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = secondaryContentColor)
            ) {
                Text(
                    text = secondaryLabel,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Button(
                onClick = onPrimaryClick,
                modifier = Modifier
                    .weight(1.25f)
                    .heightIn(min = 48.dp),
                shape = ActionButtonShape,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = fluent.accent,
                    contentColor = fluent.onAccent
                )
            ) {
                if (primaryIconRes != null) {
                    Icon(
                        painter = painterResource(primaryIconRes),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                }
                Text(
                    text = primaryLabel,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
