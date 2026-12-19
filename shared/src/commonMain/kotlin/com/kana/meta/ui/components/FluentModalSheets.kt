package com.kana.meta.ui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.kana.meta.core.model.AutoBackupFrequency
import com.kana.meta.core.model.GalleryExportFormat
import com.kana.meta.core.model.LocalSortConfig
import com.kana.meta.core.model.ReadingStatus
import com.kana.meta.core.policy.ChangePageDraftPolicy
import com.kana.meta.core.policy.ChangePageDraftState
import com.kana.meta.core.policy.OtaUpdatePolicy
import com.kana.meta.core.util.FormattingUtils
import com.kana.meta.data.prefs.RandomHistoryItem
import com.kana.meta.data.storage.BackupDiffPreview
import com.kana.meta.data.storage.BackupRestoreMode
import com.kana.meta.data.storage.LocalBackupEntry
import com.kana.meta.data.update.AppBuildInfo
import com.kana.meta.data.update.AppUpdateUiState
import com.kana.meta.data.update.OtaPhase
import com.kana.meta.platform.PlatformCoilSupport
import com.kana.meta.resources.Res
import com.kana.meta.resources.ic_add
import com.kana.meta.resources.ic_check
import com.kana.meta.resources.ic_folder
import com.kana.meta.resources.ic_remove
import com.kana.meta.ui.theme.LocalFluentColors
import kotlin.math.abs
import org.jetbrains.compose.resources.painterResource
import kotlin.math.roundToInt

private fun colorToHsv(color: Color): Triple<Float, Float, Float> {
    val r = color.red
    val g = color.green
    val b = color.blue
    val maxVal = maxOf(r, g, b)
    val minVal = minOf(r, g, b)
    val delta = maxVal - minVal
    val h = when {
        delta <= 0.00001f -> 0f
        maxVal == r -> 60f * (((g - b) / delta) % 6f)
        maxVal == g -> 60f * (((b - r) / delta) + 2f)
        else -> 60f * (((r - g) / delta) + 4f)
    }.let { if (it < 0f) it + 360f else it }
    val s = if (maxVal <= 0.00001f) 0f else delta / maxVal
    return Triple(h, s, maxVal)
}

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
fun ChangePageSheet(
    currentPage: Int,
    totalPages: Int,
    onDismiss: () -> Unit,
    onJumpToPage: (Int) -> Unit
) {
    val fluent = LocalFluentColors.current
    val safeTotal = totalPages.coerceAtLeast(1)
    var draft by remember(currentPage, safeTotal) {
        mutableStateOf(ChangePageDraftPolicy.initial(currentPage, safeTotal))
    }
    var pageField by remember(currentPage, safeTotal) {
        val initialText = currentPage.coerceIn(1, safeTotal).toString()
        mutableStateOf(TextFieldValue(initialText, TextRange(initialText.length)))
    }
    val pageFieldFocusRequester = remember { FocusRequester() }

    fun applyDraft(next: ChangePageDraftState) {
        draft = next
        val txt = next.draftPage.toString()
        pageField = TextFieldValue(txt, TextRange(txt.length))
    }

    fun commitAndClose() {
        val committed = ChangePageDraftPolicy.commit(draft)
        onJumpToPage(committed.committedPage ?: committed.draftPage)
        onDismiss()
    }

    ModalBottomSheet(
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
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Jump to Page",
                        style = MaterialTheme.typography.titleLarge,
                        color = fluent.textPrimary
                    )
                    Text(
                        text = "${draft.draftPage} / $safeTotal",
                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        color = fluent.accent
                    )
                }

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = fluent.sunken,
                    border = BorderStroke(1.dp, fluent.border)
                ) {
                    FluentRollingPageStepper(
                        page = draft.draftPage,
                        totalPages = safeTotal,
                        onStepPage = { nextPage ->
                            val nextState = when {
                                nextPage == draft.draftPage - 1 -> ChangePageDraftPolicy.stepMinus(draft)
                                nextPage == draft.draftPage + 1 -> ChangePageDraftPolicy.stepPlus(draft)
                                else -> ChangePageDraftPolicy.fromTextInput(draft, nextPage.toString())
                            }
                            applyDraft(nextState)
                        },
                        onCenterClick = {
                            val txt = draft.draftPage.toString()
                            pageField = TextFieldValue(txt, TextRange(0, txt.length))
                            pageFieldFocusRequester.requestFocus()
                        },
                        onJumpFirst = { applyDraft(ChangePageDraftPolicy.selectFirst(draft)) },
                        onJumpLast = { applyDraft(ChangePageDraftPolicy.selectLast(draft)) },
                        compact = false,
                        fillWidth = true,
                        numberFontSize = 20.sp,
                        suffixFontSize = 15.sp,
                        buttonSize = 40.dp,
                        pillHeight = 44.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 10.dp)
                    )
                }

                OutlinedTextField(
                    value = pageField,
                    onValueChange = { raw ->
                        val filtered = raw.text.filter { it.isDigit() }
                        pageField = raw.copy(text = filtered)
                        if (filtered.isNotEmpty()) {
                            draft = ChangePageDraftPolicy.fromTextInput(draft, filtered)
                        }
                    },
                    singleLine = true,
                    placeholder = {
                        Text(
                            text = "1–$safeTotal",
                            style = MaterialTheme.typography.bodyMedium.copy(
                                textAlign = TextAlign.Center,
                                fontFeatureSettings = "tnum"
                            ),
                            color = fluent.textTertiary,
                            modifier = Modifier.fillMaxWidth()
                        )
                    },
                    textStyle = MaterialTheme.typography.titleMedium.copy(
                        textAlign = TextAlign.Center,
                        fontFeatureSettings = "tnum"
                    ),
                    shape = RoundedCornerShape(12.dp),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(onDone = { commitAndClose() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(pageFieldFocusRequester)
                        .registerFocusedTextFieldBounds()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { applyDraft(ChangePageDraftPolicy.selectFirst(draft)) },
                        shape = RoundedCornerShape(12.dp),
                        color = if (draft.draftPage == 1) fluent.accentContainer else fluent.surfaceElevated,
                        border = BorderStroke(1.dp, if (draft.draftPage == 1) fluent.accent else fluent.borderStrong)
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "First (1)",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { applyDraft(ChangePageDraftPolicy.selectLast(draft)) },
                        shape = RoundedCornerShape(12.dp),
                        color = if (draft.draftPage == safeTotal) fluent.accentContainer else fluent.surfaceElevated,
                        border = BorderStroke(1.dp, if (draft.draftPage == safeTotal) fluent.accent else fluent.borderStrong)
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Last ($safeTotal)",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                FluentSlider(
                    value = draft.draftPage.toFloat(),
                    onValueChange = { v -> applyDraft(ChangePageDraftPolicy.fromSlider(draft, v)) },
                    valueRange = 1f..safeTotal.toFloat(),
                    valueLabel = "${draft.draftPage} / $safeTotal"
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
                        onClick = { commitAndClose() },
                        modifier = Modifier.weight(1.5f),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = fluent.accent,
                            contentColor = fluent.onAccent
                        )
                    ) {
                        Text("Go to Page ${draft.draftPage}")
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
        }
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

    ModalBottomSheet(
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
            if (onVerifyAndRepair != null) {
                OutlinedButton(
                    onClick = {
                        onVerifyAndRepair()
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Verify & Repair Existing Pages")
                }
            }
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val stackButtons = maxWidth < 340.dp || LocalDensity.current.fontScale >= 1.35f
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
                            colors = ButtonDefaults.buttonColors(
                                containerColor = fluent.accent,
                                contentColor = fluent.onAccent
                            )
                        ) {
                            Text("Download (${endPage - startPage + 1} pages)")
                        }
                        OutlinedButton(
                            onClick = onDismiss,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Cancel")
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
                            Text("Cancel")
                        }
                        Button(
                            onClick = {
                                onConfirmRange(startPage, endPage)
                                onDismiss()
                            },
                            modifier = Modifier.weight(1.4f),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = fluent.accent,
                                contentColor = fluent.onAccent
                            )
                        ) {
                            Text("Download (${endPage - startPage + 1} pages)")
                        }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LocalSortAndFolderSheet(
    currentSort: LocalSortConfig,
    availableFolders: List<String>,
    selectedFolder: String?,
    onDismiss: () -> Unit,
    onApplySort: (LocalSortConfig) -> Unit,
    onSelectFolder: (String?) -> Unit
) {
    val fluent = LocalFluentColors.current
    var sortType by remember(currentSort) { mutableStateOf(currentSort.type) }
    var descending by remember(currentSort) { mutableStateOf(currentSort.descending) }

    ModalBottomSheet(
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
                .imePadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Sort & Folder Filter",
                style = MaterialTheme.typography.titleLarge,
                color = fluent.textPrimary
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LocalSortConfig.Type.entries.forEach { type ->
                        FluentChip(
                            label = type.displayLabel,
                            selected = sortType == type,
                            onClick = { sortType = type }
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (descending) "Descending order" else "Ascending order",
                        style = MaterialTheme.typography.bodyMedium,
                        color = fluent.textPrimary
                    )
                    FluentSwitch(
                        checked = descending,
                        onCheckedChange = { descending = it }
                    )
                }
                if (availableFolders.size > 1) {
                    Text(
                        text = "Storage Folder",
                        style = MaterialTheme.typography.titleSmall,
                        color = fluent.textSecondary
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FolderOptionRow(
                            label = "All folders",
                            selected = selectedFolder == null,
                            onClick = { onSelectFolder(null) }
                        )
                        availableFolders.forEach { path ->
                            FolderOptionRow(
                                label = path,
                                selected = selectedFolder == path,
                                onClick = { onSelectFolder(path) }
                            )
                        }
                    }
                }
            }
            Button(
                onClick = {
                    onApplySort(LocalSortConfig(sortType, descending))
                    onDismiss()
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = fluent.accent,
                    contentColor = fluent.onAccent
                )
            ) {
                Text("Apply")
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun FolderOptionRow(
    label: String,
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
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_folder),
                contentDescription = null,
                tint = if (selected) fluent.accent else fluent.textSecondary,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = fluent.textPrimary,
                modifier = Modifier.weight(1f)
            )
            if (selected) {
                Icon(
                    painter = painterResource(Res.drawable.ic_check),
                    contentDescription = null,
                    tint = fluent.accent,
                    modifier = Modifier.size(18.dp)
                )
            }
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
    val dr = abs(((firstArgb ushr 16) and 0xFF) - ((secondArgb ushr 16) and 0xFF))
    val dg = abs(((firstArgb ushr 8) and 0xFF) - ((secondArgb ushr 8) and 0xFF))
    val db = abs((firstArgb and 0xFF) - (secondArgb and 0xFF))
    return dr <= 3 && dg <= 3 && db <= 3
}

private val SegmentedHuePalette = List(24) { idx ->
    Color.hsv(idx * 15f, 0.92f, 0.95f)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ReadingStatusSheet(
    statuses: List<ReadingStatus>,
    currentStatusName: String?,
    onDismiss: () -> Unit,
    onSelectStatus: (ReadingStatus?) -> Unit,
    onCreateStatus: (String, Int) -> Unit,
    initialCreateMode: Boolean = false,
    editingStatus: ReadingStatus? = null
) {
    val fluent = LocalFluentColors.current
    val initialHsv = remember(editingStatus) {
        if (editingStatus != null) colorToHsv(Color(editingStatus.colorArgb)) else Triple(215f, 0.78f, 0.88f)
    }
    val editKeyName = editingStatus?.name
    val editKeyColor = editingStatus?.colorArgb
    val lockedEditorMode = initialCreateMode || editingStatus != null
    var showCreate by rememberSaveable(editKeyName, editKeyColor, initialCreateMode) {
        mutableStateOf(lockedEditorMode)
    }
    var newName by rememberSaveable(editKeyName, editKeyColor) {
        mutableStateOf(editingStatus?.name.orEmpty())
    }
    var hue by rememberSaveable(editKeyName, editKeyColor) { mutableFloatStateOf(initialHsv.first) }
    var sat by rememberSaveable(editKeyName, editKeyColor) { mutableFloatStateOf(initialHsv.second) }
    var value by rememberSaveable(editKeyName, editKeyColor) { mutableFloatStateOf(initialHsv.third) }
    val pickedColor = remember(hue, sat, value) { Color.hsv(hue, sat, value) }
    val pickedArgb = pickedColor.toArgb()

    ModalBottomSheet(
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
                        text = when {
                            editingStatus != null -> "Edit Status"
                            showCreate -> "New Status"
                            else -> "Reading Status"
                        },
                        style = MaterialTheme.typography.titleLarge,
                        color = fluent.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (!lockedEditorMode) {
                        TextButton(onClick = { showCreate = !showCreate }) {
                            Text(if (showCreate) "Back to list" else "+ New status")
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .animateContentSize(animationSpec = tween(220)),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    DirectionalContentTransition(
                        targetState = showCreate,
                        orderSelector = { if (it) 1 else 0 },
                        label = "readingStatusSheetMode"
                    ) { createMode ->
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (!createMode) {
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
                            color = fluent.textSecondary
                        )
                        FlowRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectableGroup(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            FluentStatusSwatches.forEach { swatch ->
                                val (h, s, v) = remember(swatch.color) { colorToHsv(swatch.color) }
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
                                                hue = h
                                                sat = s
                                                value = v
                                            }
                                        )
                                        .semantics {
                                            contentDescription = swatch.name
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (isSelected) {
                                        Icon(
                                            painter = painterResource(Res.drawable.ic_check),
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                        Row(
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
                                color = fluent.textSecondary
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(10.dp)
                                .clip(RoundedCornerShape(5.dp))
                        ) {
                            SegmentedHuePalette.forEach { segColor ->
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .background(segColor)
                                )
                            }
                        }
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
                    }
                    }
                    }
                }
                if (showCreate) {
                    Button(
                        onClick = {
                            val trimmed = newName.trim()
                            if (trimmed.isNotEmpty()) {
                                onCreateStatus(trimmed, pickedArgb)
                                if (lockedEditorMode) {
                                    onDismiss()
                                } else {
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
                        Text(if (editingStatus != null) "Save Changes" else "Create Status")
                    }
                }
                Spacer(Modifier.height(6.dp))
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
                    painter = painterResource(Res.drawable.ic_check),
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
    ModalBottomSheet(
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
                    "Reconciles local and nhentai account favorites using 3-way baseline diffing."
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

@Composable
private fun BackupRestoreModeSelector(
    selectedMode: BackupRestoreMode,
    onSelectMode: (BackupRestoreMode) -> Unit,
    enabled: Boolean = true,
    highlightReplaceDanger: Boolean = false
) {
    val fluent = LocalFluentColors.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BackupRestoreMode.entries.forEach { mode ->
            val selected = selectedMode == mode
            val isDanger = highlightReplaceDanger && mode == BackupRestoreMode.REPLACE
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(enabled = enabled) { onSelectMode(mode) },
                shape = RoundedCornerShape(12.dp),
                color = when {
                    selected && isDanger -> fluent.danger.copy(alpha = 0.12f)
                    selected -> fluent.accentContainer
                    else -> fluent.surface
                },
                border = BorderStroke(
                    1.dp,
                    when {
                        selected && isDanger -> fluent.danger
                        selected -> fluent.accent
                        else -> fluent.border
                    }
                )
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = mode.label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = when {
                            selected && isDanger -> fluent.danger
                            selected -> fluent.accent
                            else -> fluent.textPrimary
                        }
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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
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
    ModalBottomSheet(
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
                .animateContentSize(animationSpec = tween(220))
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Backup & Restore",
                style = MaterialTheme.typography.titleLarge,
                color = fluent.textPrimary
            )
            Text(
                text = "Verified ZIP backups include all 11 database tables, settings, tag filters, archive resumes, and random history while staying 100% compatible with Meta Android and NClientV3.",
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
                highlightReplaceDanger = false
            )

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
                    Text("Import ZIP")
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
                    Text("Export ZIP")
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Rolling Auto-Backup (Keeps Latest 4)",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = fluent.textPrimary
                    )
                    if (lastAutoBackupMillis > 0L) {
                        Text(
                            text = "Last: ${FormattingUtils.formatShortDate(lastAutoBackupMillis)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = fluent.textSecondary
                        )
                    }
                }
                val freqSegments = remember {
                    AutoBackupFrequency.entries.map { FluentTabSegment(key = it.name, label = it.label) }
                }
                FluentSegmentedTabPill(
                    segments = freqSegments,
                    selectedIndex = AutoBackupFrequency.entries.indexOf(autoBackupFrequency).coerceAtLeast(0),
                    onSelectIndex = { idx ->
                        AutoBackupFrequency.entries.getOrNull(idx)?.let(onUpdateAutoBackupFrequency)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    scrollable = AutoBackupFrequency.entries.size > 4,
                    compact = true
                )
                if (onCreateLocalAutoBackupNow != null) {
                    FluentChip(
                        label = "Save Snapshot Now",
                        selected = false,
                        onClick = onCreateLocalAutoBackupNow
                    )
                }
            }

            FluentExpandableSection(visible = localBackups.isNotEmpty() && onRestoreLocalBackup != null) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                                        onRestoreLocalBackup?.invoke(entry, restoreMode)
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupRestoreDiffPreviewSheet(
    preview: BackupDiffPreview,
    selectedMode: BackupRestoreMode,
    onSelectMode: (BackupRestoreMode) -> Unit,
    restoring: Boolean,
    onDismiss: () -> Unit,
    onConfirmRestore: (BackupRestoreMode) -> Unit
) {
    val fluent = LocalFluentColors.current
    val isLargeFont = LocalDensity.current.fontScale >= 1.35f
    ModalBottomSheet(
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
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Data Category",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.textSecondary,
                                modifier = Modifier.weight(1.3f)
                            )
                            Text(
                                text = "Backup ZIP",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.accent,
                                modifier = Modifier.weight(0.85f)
                            )
                            Text(
                                text = "This Device",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.textSecondary,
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
                            label = "Resumes / Random",
                            backupValue = "${preview.backupCounts.archiveResumes} / ${preview.backupCounts.randomRolls}",
                            deviceValue = "${preview.deviceCounts.archiveResumes} / ${preview.deviceCounts.randomRolls}"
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
                    enabled = !restoring,
                    highlightReplaceDanger = true
                )
            }

            val confirmText = when {
                restoring -> "Restoring..."
                selectedMode == BackupRestoreMode.MERGE -> "Merge Backup"
                else -> "Replace All Data"
            }
            val confirmColors = ButtonDefaults.buttonColors(
                containerColor = if (selectedMode == BackupRestoreMode.REPLACE) fluent.danger else fluent.accent,
                contentColor = if (selectedMode == BackupRestoreMode.REPLACE) fluent.onDanger else fluent.onAccent
            )
            if (isLargeFont) {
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
                        Text("Cancel", maxLines = 1)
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
                        Text("Cancel", maxLines = 1)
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
            modifier = Modifier.weight(0.85f)
        )
        Text(
            text = deviceValue,
            style = MaterialTheme.typography.labelLarge,
            color = fluent.textPrimary,
            maxLines = 1,
            modifier = Modifier.weight(0.85f)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocalGalleryToolsSheet(
    title: String,
    onDismiss: () -> Unit,
    onVerifyAndRepair: () -> Unit,
    onExportFormat: (GalleryExportFormat) -> Unit
) {
    val fluent = LocalFluentColors.current
    ModalBottomSheet(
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
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Offline Library Tools",
                style = MaterialTheme.typography.titleLarge,
                color = fluent.textPrimary
            )
            Text(
                text = title,
                style = MaterialTheme.typography.bodySmall,
                color = fluent.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Button(
                onClick = {
                    onVerifyAndRepair()
                    onDismiss()
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = fluent.accent,
                    contentColor = fluent.onAccent
                )
            ) {
                Text("Verify & Repair Pages")
            }
            Text(
                text = "Export & Share",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = fluent.textPrimary
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                GalleryExportFormat.entries.forEach { format ->
                    OutlinedButton(
                        onClick = {
                            onExportFormat(format)
                            onDismiss()
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(format.label)
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
        }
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
    ModalBottomSheet(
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
    ModalBottomSheet(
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
    val haptic = LocalHapticFeedback.current
    val uniqueItems = remember(items) { items.distinctBy { it.id } }
    var pendingDeleteItem by remember { mutableStateOf<RandomHistoryItem?>(null) }
    ModalBottomSheet(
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
                    TextButton(onClick = onClearHistory) {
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
                        val thumbReq = remember(item.coverUrl) {
                            ImageRequest.Builder(PlatformCoilSupport.platformContext())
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
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppUpdateSheet(
    state: AppUpdateUiState,
    isCalculatorDisguiseActive: Boolean = false,
    onDismiss: () -> Unit,
    onDismissLater: () -> Unit = onDismiss,
    onDownloadIpa: () -> Unit,
    onTogglePauseResume: () -> Unit = {},
    onShareReadyIpa: () -> Unit,
    onOpenInSideloader: () -> Unit,
    onCopyUrl: () -> Unit,
    onCancelDownload: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val candidate = state.candidate ?: return
    val currentDisplay = remember {
        OtaUpdatePolicy.formatDisplayVersion(AppBuildInfo.VERSION_NAME, AppBuildInfo.VERSION_CODE)
    }
    val currentShortSha = remember {
        OtaUpdatePolicy.shortCommitSha(AppBuildInfo.GIT_COMMIT_SHA)
    }
    val candidateShortSha = remember(candidate.commitSha) {
        OtaUpdatePolicy.shortCommitSha(candidate.commitSha)
    }
    val currentVersionLabel = if (currentShortSha.isNotEmpty()) {
        "$currentDisplay · $currentShortSha"
    } else {
        currentDisplay
    }
    val candidateVersionLabel = if (candidateShortSha.isNotEmpty()) {
        "${candidate.displayVersion} · $candidateShortSha"
    } else {
        candidate.displayVersion
    }
    val formattedChangelog = remember(candidate.changelog, candidate.commitTitle) {
        OtaUpdatePolicy.formatChangelogForDisplay(candidate.changelog, candidate.commitTitle)
    }
    var expandedNotes by rememberSaveable(candidate.versionCode, candidate.commitSha) { mutableStateOf(false) }

    ModalBottomSheet(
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
                .imePadding()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Update Available",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = fluent.textPrimary
                )
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = fluent.accentContainer,
                    border = BorderStroke(1.dp, fluent.accent.copy(alpha = 0.5f))
                ) {
                    Text(
                        text = candidate.channel.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = fluent.accent,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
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
            LucianOtaInstallCard(
                state = state,
                candidateVersionLabel = candidateVersionLabel,
                isCalculatorDisguiseActive = isCalculatorDisguiseActive,
                onTogglePauseResume = onTogglePauseResume,
                modifier = Modifier.fillMaxWidth()
            )

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = fluent.surface,
                border = BorderStroke(1.dp, fluent.border)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "$currentVersionLabel  →  $candidateVersionLabel",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = fluent.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (candidate.sizeBytes > 0L) {
                        Text(
                            text = "IPA size: ${FormattingUtils.formatByteSize(candidate.sizeBytes)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = fluent.textSecondary
                        )
                    }
                }
            }

            val visibleLines = if (expandedNotes) {
                formattedChangelog.fullLines
            } else {
                formattedChangelog.summaryBullets
            }
            if (visibleLines.isNotEmpty()) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false),
                    shape = RoundedCornerShape(14.dp),
                    color = fluent.surface,
                    border = BorderStroke(1.dp, fluent.border)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "What's new",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.accent
                            )
                            if (formattedChangelog.hasMoreDetails) {
                                Text(
                                    text = if (expandedNotes) "Show less" else "View full notes",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = fluent.accent,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { expandedNotes = !expandedNotes }
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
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

            if (state.packageMismatchWarning) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = fluent.warning.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, fluent.warning.copy(alpha = 0.5f))
                ) {
                    Text(
                        text = "You are running ${AppBuildInfo.APPLICATION_ID}. Installing this release updates ${state.manifest?.applicationId ?: "com.kana.meta"} as a separate package.",
                        style = MaterialTheme.typography.bodySmall,
                        color = fluent.textPrimary,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
            }

            if (state.phase == OtaPhase.DOWNLOADING) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val pct = (state.progressFraction * 100f).toInt().coerceIn(0, 100)
                    val progressLabel = if (state.totalBytes > 0L) {
                        "Downloading $pct% · ${FormattingUtils.formatByteSize(state.downloadedBytes)} / ${FormattingUtils.formatByteSize(state.totalBytes)}"
                    } else {
                        "Downloading ${FormattingUtils.formatByteSize(state.downloadedBytes)}..."
                    }
                    Text(
                        text = progressLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = fluent.textSecondary
                    )
                    LinearProgressIndicator(
                        progress = { state.progressFraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(CircleShape),
                        color = fluent.accent,
                        trackColor = fluent.border
                    )
                }
            }

            if (!state.errorMessage.isNullOrBlank()) {
                Text(
                    text = state.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = fluent.danger
                )
            }

            val stackButtonsForFontScale = LocalDensity.current.fontScale >= 1.35f
            if (stackButtonsForFontScale) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onCopyUrl,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Copy URL", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(
                        onClick = onOpenInSideloader,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("SideStore / Safari", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    when (state.phase) {
                        OtaPhase.DOWNLOADING -> {
                            Button(
                                onClick = onTogglePauseResume,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = fluent.accent,
                                    contentColor = fluent.onAccent
                                )
                            ) {
                                Text("Pause", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        OtaPhase.PAUSED -> {
                            Button(
                                onClick = onTogglePauseResume,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = fluent.accent,
                                    contentColor = fluent.onAccent
                                )
                            ) {
                                Text("Resume", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        OtaPhase.READY_TO_INSTALL -> {
                            Button(
                                onClick = onShareReadyIpa,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = fluent.accent,
                                    contentColor = fluent.onAccent
                                )
                            ) {
                                Text("Share .ipa", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        else -> {
                            Button(
                                onClick = onDownloadIpa,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = fluent.accent,
                                    contentColor = fluent.onAccent
                                )
                            ) {
                                Text("Download .ipa", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            if (state.phase == OtaPhase.DOWNLOADING || state.phase == OtaPhase.PAUSED) {
                                onCancelDownload()
                            } else {
                                onDismissLater()
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            text = if (state.phase == OtaPhase.DOWNLOADING || state.phase == OtaPhase.PAUSED) "Cancel" else "Later",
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
                        onClick = onCopyUrl,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Copy URL", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(
                        onClick = onOpenInSideloader,
                        modifier = Modifier.weight(1.2f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("SideStore / Safari", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            if (state.phase == OtaPhase.DOWNLOADING || state.phase == OtaPhase.PAUSED) {
                                onCancelDownload()
                            } else {
                                onDismissLater()
                            }
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            text = if (state.phase == OtaPhase.DOWNLOADING || state.phase == OtaPhase.PAUSED) "Cancel" else "Later",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    when (state.phase) {
                        OtaPhase.DOWNLOADING -> {
                            Button(
                                onClick = onTogglePauseResume,
                                modifier = Modifier.weight(1.3f),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = fluent.accent,
                                    contentColor = fluent.onAccent
                                )
                            ) {
                                Text("Pause", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        OtaPhase.PAUSED -> {
                            Button(
                                onClick = onTogglePauseResume,
                                modifier = Modifier.weight(1.3f),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = fluent.accent,
                                    contentColor = fluent.onAccent
                                )
                            ) {
                                Text("Resume", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        OtaPhase.READY_TO_INSTALL -> {
                            Button(
                                onClick = onShareReadyIpa,
                                modifier = Modifier.weight(1.3f),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = fluent.accent,
                                    contentColor = fluent.onAccent
                                )
                            ) {
                                Text("Share .ipa", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        else -> {
                            Button(
                                onClick = onDownloadIpa,
                                modifier = Modifier.weight(1.3f),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = fluent.accent,
                                    contentColor = fluent.onAccent
                                )
                            ) {
                                Text("Download .ipa", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}
