package com.kana.meta.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kana.meta.data.prefs.GalleryAnnotation
import com.kana.meta.data.prefs.PageBookmarkEntry
import com.kana.meta.resources.Res
import com.kana.meta.resources.ic_delete
import com.kana.meta.resources.ic_star
import com.kana.meta.resources.ic_star_border
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens
import org.jetbrains.compose.resources.painterResource

enum class AnnotationSheetSection {
    BOOKMARKS,
    NOTE
}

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
    initialSection: AnnotationSheetSection = AnnotationSheetSection.BOOKMARKS,
    onUpdateRating: ((Int) -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val safeTotal = totalPages.coerceAtLeast(1)
    var activeSectionIndex by rememberSaveable(initialSection) {
        mutableIntStateOf(if (initialSection == AnnotationSheetSection.NOTE) 1 else 0)
    }
    var noteDraft by rememberSaveable(defaultPageOneBased) { mutableStateOf(annotation?.note.orEmpty()) }
    var bookmarkPageText by rememberSaveable(defaultPageOneBased) {
        mutableStateOf(defaultPageOneBased.coerceIn(1, safeTotal).toString())
    }
    var bookmarkLabelText by rememberSaveable(defaultPageOneBased) {
        val existingLabel = annotation?.bookmarks
            ?.firstOrNull { it.pageOneBased == defaultPageOneBased }
            ?.label
            .orEmpty()
        mutableStateOf(existingLabel)
    }
    val noteFocusRequester = remember { FocusRequester() }
    val bookmarks = annotation?.bookmarks.orEmpty()
    var lastNonEmptyBookmarks by remember { mutableStateOf<List<PageBookmarkEntry>>(bookmarks) }
    if (bookmarks.isNotEmpty()) {
        lastNonEmptyBookmarks = bookmarks
    }
    val parsedBookmarkPage = bookmarkPageText.toIntOrNull()
    val isBookmarkPageValid = parsedBookmarkPage != null && parsedBookmarkPage in 1..safeTotal
    val showInvalidBookmarkPageError = bookmarkPageText.isNotEmpty() && !isBookmarkPageValid
    val existingBookmark = remember(bookmarks, parsedBookmarkPage) {
        parsedBookmarkPage?.let { pg -> bookmarks.firstOrNull { it.pageOneBased == pg } }
    }
    val isTargetPageBookmarked = existingBookmark != null
    val hasUpdatedLabel = existingBookmark != null &&
        bookmarkLabelText.trim() != existingBookmark.label.trim()
    val hasSavedOrDraftNote = noteDraft.isNotBlank() || !annotation?.note.isNullOrBlank()
    val scrollState = rememberScrollState()

    LaunchedEffect(initialSection) {
        if (initialSection == AnnotationSheetSection.NOTE) {
            withFrameNanos { }
            runCatching { noteFocusRequester.requestFocus() }
        }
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
                    text = "Bookmarks & Personal Note",
                    style = MaterialTheme.typography.titleLarge,
                    color = fluent.textPrimary
                )

                val sectionSegments = listOf(
                    FluentTabSegment(
                        key = "ann_bookmarks",
                        label = "Page Bookmarks",
                        badgeCount = bookmarks.size
                    ),
                    FluentTabSegment(
                        key = "ann_note",
                        label = "Gallery Note",
                        showModifiedDot = hasSavedOrDraftNote
                    )
                )
                FluentSegmentedTabPill(
                    segments = sectionSegments,
                    selectedIndex = activeSectionIndex.coerceIn(0, 1),
                    onSelectIndex = { activeSectionIndex = it.coerceIn(0, 1) },
                    modifier = Modifier.fillMaxWidth(),
                    scrollable = false,
                    compact = true
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(scrollState)
                        .animateContentSize(
                            LucianMotionTokens.tweenOrInstant(
                                durationMillis = 220,
                                easing = LucianMotionTokens.Ease,
                                reduceMotion = reduceMotion
                            )
                        ),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    DirectionalContentTransition(
                        targetState = activeSectionIndex.coerceIn(0, 1),
                        orderSelector = { it },
                        modifier = Modifier.fillMaxWidth(),
                        label = "annotationSheetSection"
                    ) { sectionIdx ->
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            if (sectionIdx == 0) {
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
                                        isError = showInvalidBookmarkPageError,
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

                                if (showInvalidBookmarkPageError) {
                                    Text(
                                        text = "Enter a page from 1 to $safeTotal",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = fluent.danger,
                                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                                    )
                                }

                                LucianBookmarkRibbonButton(
                                    isSaved = isTargetPageBookmarked,
                                    bookmarkCount = bookmarks.size.takeIf { it > 0 },
                                    compactIconOnly = false,
                                    idleLabel = "Bookmark",
                                    savedLabel = if (hasUpdatedLabel) "Update" else "Saved",
                                    enabled = isBookmarkPageValid,
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = {
                                        val pg = parsedBookmarkPage ?: return@LucianBookmarkRibbonButton
                                        if (pg !in 1..safeTotal) return@LucianBookmarkRibbonButton
                                        if (isTargetPageBookmarked && !hasUpdatedLabel) {
                                            onDeleteBookmark(pg)
                                        } else {
                                            onUpsertBookmark(pg, bookmarkLabelText)
                                            bookmarkLabelText = ""
                                        }
                                    }
                                )

                                FluentExpandableSection(
                                    visible = bookmarks.isNotEmpty(),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    val displayBookmarks = bookmarks.ifEmpty { lastNonEmptyBookmarks }
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(
                                            text = "Saved Page Bookmarks (${displayBookmarks.size})",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = fluent.textSecondary
                                        )
                                        displayBookmarks.forEach { bm ->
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
                                                            fontWeight = FontWeight.Medium,
                                                            color = fluent.textPrimary,
                                                            maxLines = 2,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                    FluentIconButton(
                                                        onClick = { onDeleteBookmark(bm.pageOneBased) },
                                                        iconRes = Res.drawable.ic_delete,
                                                        contentDescription = "Remove page ${bm.pageOneBased} bookmark",
                                                        tint = fluent.danger
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            } else {
                                if (onUpdateRating != null) {
                                    val currentRating = annotation?.rating ?: 0
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = "Personal Rating",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = fluent.textSecondary
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            for (star in 1..5) {
                                                val filled = star <= currentRating
                                                IconButton(
                                                    onClick = { onUpdateRating(if (currentRating == star) 0 else star) },
                                                    modifier = Modifier.size(34.dp)
                                                ) {
                                                    Icon(
                                                        painter = painterResource(
                                                            if (filled) Res.drawable.ic_star else Res.drawable.ic_star_border
                                                        ),
                                                        contentDescription = "Rate $star stars",
                                                        tint = if (filled) fluent.warning else fluent.textTertiary,
                                                        modifier = Modifier.size(20.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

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
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    AnimatedVisibility(
                                        visible = hasSavedOrDraftNote,
                                        enter = expandHorizontally() + fadeIn(),
                                        exit = shrinkHorizontally() + fadeOut()
                                    ) {
                                        OutlinedButton(
                                            onClick = {
                                                noteDraft = ""
                                                onSaveNote("")
                                            },
                                            shape = RoundedCornerShape(11.dp)
                                        ) {
                                            Text("Clear Memo")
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
                                        Text("Save Memo")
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
