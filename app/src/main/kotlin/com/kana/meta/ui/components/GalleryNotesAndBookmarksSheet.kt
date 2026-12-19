package com.kana.meta.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kana.meta.R
import com.kana.meta.data.prefs.GalleryAnnotation
import com.kana.meta.data.prefs.PageBookmarkEntry
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens

enum class AnnotationSheetSection {
    NOTE,
    BOOKMARKS
}

private val OrderedAnnotationSections = listOf(
    AnnotationSheetSection.BOOKMARKS,
    AnnotationSheetSection.NOTE
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GalleryNotesAndBookmarksSheet(
    annotation: GalleryAnnotation?,
    totalPages: Int,
    defaultPageOneBased: Int,
    onDismiss: () -> Unit,
    onSaveNote: (String) -> Unit,
    onUpsertBookmark: (pageOneBased: Int, label: String) -> Unit,
    onDeleteBookmark: (pageOneBased: Int) -> Unit,
    onJumpToBookmark: (pageOneBased: Int) -> Unit,
    initialSection: AnnotationSheetSection = AnnotationSheetSection.BOOKMARKS
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val safeTotal = totalPages.coerceAtLeast(1)
    val safeDefaultPage = defaultPageOneBased.coerceIn(1, safeTotal)
    val bookmarks = annotation?.bookmarks.orEmpty()
    var selectedSection by rememberSaveable(initialSection) {
        mutableStateOf(initialSection)
    }
    var hasRequestedInitialNoteFocus by remember(initialSection) {
        mutableStateOf(false)
    }
    var noteDraft by rememberSaveable(defaultPageOneBased) {
        mutableStateOf(annotation?.note.orEmpty())
    }
    var bookmarkPageText by rememberSaveable(defaultPageOneBased) {
        mutableStateOf(safeDefaultPage.toString())
    }
    var bookmarkLabelText by rememberSaveable(defaultPageOneBased) {
        val existingLabel = bookmarks
            .firstOrNull { it.pageOneBased == safeDefaultPage }
            ?.label
            .orEmpty()
        mutableStateOf(existingLabel)
    }
    val parsedBookmarkPage = bookmarkPageText.trim().toIntOrNull()
    val resolvedTargetPage = parsedBookmarkPage?.takeIf { it > 0 }?.coerceIn(1, safeTotal)
    val existingTargetBookmark = resolvedTargetPage?.let { target ->
        bookmarks.firstOrNull { it.pageOneBased == target }
    }
    var lastSyncedPage by remember { mutableStateOf(resolvedTargetPage) }
    var lastSyncedLabel by remember { mutableStateOf(existingTargetBookmark?.label) }
    LaunchedEffect(resolvedTargetPage, existingTargetBookmark?.label) {
        val currentLabel = existingTargetBookmark?.label
        if (resolvedTargetPage != lastSyncedPage || currentLabel != lastSyncedLabel) {
            lastSyncedPage = resolvedTargetPage
            lastSyncedLabel = currentLabel
            bookmarkLabelText = currentLabel.orEmpty()
        }
    }
    var lastNonEmptyBookmarks by remember { mutableStateOf<List<PageBookmarkEntry>>(emptyList()) }
    if (bookmarks.isNotEmpty()) {
        lastNonEmptyBookmarks = bookmarks
    }
    val hasSavedOrDraftNote = noteDraft.isNotBlank() || !annotation?.note.isNullOrBlank()
    val sectionSegments = remember(bookmarks.size, hasSavedOrDraftNote) {
        listOf(
            FluentTabSegment(
                key = "page_bookmarks",
                label = "Page Bookmarks",
                badgeCount = bookmarks.size.takeIf { it > 0 }
            ),
            FluentTabSegment(
                key = "gallery_note",
                label = "Gallery Note",
                showModifiedDot = hasSavedOrDraftNote
            )
        )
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
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = when (selectedSection) {
                        AnnotationSheetSection.BOOKMARKS -> "Page Bookmarks"
                        AnnotationSheetSection.NOTE -> "Gallery Note"
                    },
                    style = MaterialTheme.typography.titleLarge,
                    color = fluent.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                FluentSegmentedTabPill(
                    segments = sectionSegments,
                    selectedIndex = OrderedAnnotationSections.indexOf(selectedSection).coerceAtLeast(0),
                    onSelectIndex = { idx ->
                        OrderedAnnotationSections.getOrNull(idx)?.let { picked ->
                            selectedSection = picked
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    scrollable = false,
                    compact = true
                )

                DirectionalContentTransition(
                    targetState = selectedSection,
                    orderSelector = { OrderedAnnotationSections.indexOf(it).coerceAtLeast(0) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false),
                    label = "annotationSheetSectionTransition"
                ) { activeSection ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .animateContentSize(
                                animationSpec = LucianMotionTokens.tweenOrInstant(
                                    durationMillis = 240,
                                    easing = LucianMotionTokens.Ease,
                                    reduceMotion = reduceMotion
                                )
                            ),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        when (activeSection) {
                            AnnotationSheetSection.NOTE -> {
                                val noteFocusRequester = remember { FocusRequester() }
                                LaunchedEffect(initialSection) {
                                    if (initialSection == AnnotationSheetSection.NOTE && !hasRequestedInitialNoteFocus) {
                                        hasRequestedInitialNoteFocus = true
                                        withFrameNanos { }
                                        try {
                                            noteFocusRequester.requestFocus()
                                        } catch (_: IllegalStateException) {
                                        }
                                    }
                                }

                                Text(
                                    text = "Personal Gallery Memo",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = fluent.textSecondary
                                )

                                OutlinedTextField(
                                    value = noteDraft,
                                    onValueChange = { noteDraft = it },
                                    label = { Text("Personal gallery memo") },
                                    placeholder = { Text("Write private notes, favorite scenes, or reminders...") },
                                    minLines = 3,
                                    maxLines = 6,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .focusRequester(noteFocusRequester)
                                        .registerFocusedTextFieldBounds()
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    AnimatedVisibility(
                                        visible = hasSavedOrDraftNote,
                                        enter = if (reduceMotion) {
                                            fadeIn(tween(110, easing = LucianMotionTokens.Ease))
                                        } else {
                                            expandHorizontally(
                                                animationSpec = tween(220, easing = LucianMotionTokens.Ease),
                                                expandFrom = Alignment.Start
                                            ) + fadeIn(tween(180, easing = LucianMotionTokens.Ease))
                                        },
                                        exit = if (reduceMotion) {
                                            fadeOut(tween(90, easing = LucianMotionTokens.Ease))
                                        } else {
                                            shrinkHorizontally(
                                                animationSpec = tween(200, easing = LucianMotionTokens.Ease),
                                                shrinkTowards = Alignment.Start
                                            ) + fadeOut(tween(140, easing = LucianMotionTokens.Ease))
                                        }
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            OutlinedButton(
                                                onClick = {
                                                    noteDraft = ""
                                                    onSaveNote("")
                                                },
                                                shape = RoundedCornerShape(11.dp)
                                            ) {
                                                Text("Clear Memo", maxLines = 1, softWrap = false)
                                            }
                                            Spacer(Modifier.width(8.dp))
                                        }
                                    }
                                    Button(
                                        onClick = { onSaveNote(noteDraft) },
                                        shape = RoundedCornerShape(11.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = fluent.accent,
                                            contentColor = fluent.onAccent
                                        ),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Save Memo", maxLines = 1, softWrap = false)
                                    }
                                }
                            }
                            AnnotationSheetSection.BOOKMARKS -> {
                                Text(
                                    text = "Add Named Page Bookmark",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = fluent.textSecondary
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedTextField(
                                        value = bookmarkPageText,
                                        onValueChange = { raw ->
                                            bookmarkPageText = raw.filter(Char::isDigit).take(4)
                                        },
                                        label = { Text("Page", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .widthIn(min = 104.dp, max = 112.dp)
                                            .registerFocusedTextFieldBounds()
                                    )
                                    OutlinedTextField(
                                        value = bookmarkLabelText,
                                        onValueChange = { bookmarkLabelText = it },
                                        label = { Text("Label (optional)", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                        placeholder = { Text("Double spread, ending...") },
                                        singleLine = true,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .registerFocusedTextFieldBounds()
                                    )
                                }

                                val isTargetPageBookmarked = existingTargetBookmark != null
                                val trimmedLabelDraft = bookmarkLabelText.trim()
                                val hasUpdatedLabel = existingTargetBookmark != null &&
                                    trimmedLabelDraft != existingTargetBookmark.label.trim()
                                val targetPageDisplay = resolvedTargetPage ?: safeDefaultPage
                                val savedActionLabel = if (hasUpdatedLabel) "Update" else "Saved"
                                val bookmarkContentDescription = when {
                                    hasUpdatedLabel -> "Update page $targetPageDisplay bookmark label"
                                    isTargetPageBookmarked -> "Remove page $targetPageDisplay bookmark"
                                    else -> "Bookmark page $targetPageDisplay"
                                }

                                LucianBookmarkRibbonButton(
                                    isBookmarked = isTargetPageBookmarked,
                                    onClick = {
                                        val validPage = resolvedTargetPage
                                        if (validPage != null) {
                                            if (isTargetPageBookmarked && !hasUpdatedLabel) {
                                                onDeleteBookmark(validPage)
                                                bookmarkLabelText = ""
                                            } else {
                                                onUpsertBookmark(validPage, bookmarkLabelText)
                                            }
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    bookmarkCount = bookmarks.size,
                                    compactIconOnly = false,
                                    iconSize = 22.dp,
                                    idleLabel = "Bookmark",
                                    savedLabel = savedActionLabel,
                                    enabled = resolvedTargetPage != null,
                                    contentDescription = bookmarkContentDescription
                                )

                                FluentExpandableSection(visible = bookmarks.isNotEmpty()) {
                                    val shownBookmarks = if (bookmarks.isNotEmpty()) bookmarks else lastNonEmptyBookmarks
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .animateContentSize(
                                                animationSpec = LucianMotionTokens.tweenOrInstant(
                                                    durationMillis = 240,
                                                    easing = LucianMotionTokens.Ease,
                                                    reduceMotion = reduceMotion
                                                )
                                            ),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = "Saved Page Bookmarks (${shownBookmarks.size})",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = fluent.textSecondary
                                        )
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .animateContentSize(
                                                    animationSpec = LucianMotionTokens.tweenOrInstant(
                                                        durationMillis = 220,
                                                        easing = LucianMotionTokens.Ease,
                                                        reduceMotion = reduceMotion
                                                    )
                                                ),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            shownBookmarks.forEach { bm ->
                                                Surface(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clip(RoundedCornerShape(11.dp))
                                                        .clickable {
                                                            onJumpToBookmark(bm.pageOneBased)
                                                            onDismiss()
                                                        },
                                                    shape = RoundedCornerShape(11.dp),
                                                    color = fluent.surface,
                                                    border = BorderStroke(1.dp, fluent.borderStrong)
                                                ) {
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.SpaceBetween
                                                    ) {
                                                        Column(modifier = Modifier.weight(1f)) {
                                                            Text(
                                                                text = if (bm.label.isNotBlank()) {
                                                                    "Page ${bm.pageOneBased} · ${bm.label}"
                                                                } else {
                                                                    "Page ${bm.pageOneBased}"
                                                                },
                                                                style = MaterialTheme.typography.bodyMedium,
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = fluent.textPrimary,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                            Text(
                                                                text = "Tap to open reader at Page ${bm.pageOneBased}",
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = fluent.accent
                                                            )
                                                        }
                                                        FluentIconButton(
                                                            iconRes = R.drawable.ic_delete,
                                                            contentDescription = "Remove page ${bm.pageOneBased} bookmark",
                                                            tint = fluent.danger,
                                                            onClick = { onDeleteBookmark(bm.pageOneBased) },
                                                            size = 36.dp,
                                                            iconSize = 18.dp
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text("Close")
                }
                Spacer(Modifier.height(4.dp))
            }
        }
    }
}
