package com.kana.meta.ui.components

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kana.meta.data.prefs.GalleryAnnotation
import com.kana.meta.resources.Res
import com.kana.meta.resources.ic_close
import com.kana.meta.resources.ic_star
import com.kana.meta.resources.ic_star_border
import com.kana.meta.ui.theme.LocalFluentColors
import org.jetbrains.compose.resources.painterResource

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
    onUpdateRating: ((Int) -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    val safeTotal = totalPages.coerceAtLeast(1)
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
    val parsedBookmarkPage = bookmarkPageText.toIntOrNull()
    val isBookmarkPageValid = parsedBookmarkPage != null && parsedBookmarkPage in 1..safeTotal
    val showInvalidBookmarkPageError = bookmarkPageText.isNotEmpty() && !isBookmarkPageValid
    val scrollState = rememberScrollState()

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
                    text = "Personal Note & Page Bookmarks",
                    style = MaterialTheme.typography.titleLarge,
                    color = fluent.textPrimary
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(scrollState),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {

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
                    minLines = 2,
                    maxLines = 5,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .registerFocusedTextFieldBounds()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (noteDraft.isNotBlank() || !annotation?.note.isNullOrBlank()) {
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
                        label = { Text("Page") },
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
                        label = { Text("Label (optional)") },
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

                OutlinedButton(
                    onClick = {
                        val pg = parsedBookmarkPage ?: return@OutlinedButton
                        if (pg !in 1..safeTotal) return@OutlinedButton
                        onUpsertBookmark(pg, bookmarkLabelText)
                        bookmarkLabelText = ""
                    },
                    enabled = isBookmarkPageValid,
                    shape = RoundedCornerShape(11.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("+ Save Page Bookmark")
                }

                val bookmarks = annotation?.bookmarks.orEmpty()
                if (bookmarks.isNotEmpty()) {
                    Text(
                        text = "Saved Page Bookmarks (${bookmarks.size})",
                        style = MaterialTheme.typography.titleSmall,
                        color = fluent.textSecondary
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        bookmarks.forEach { bm ->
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
                                    IconButton(
                                        onClick = { onDeleteBookmark(bm.pageOneBased) },
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        Icon(
                                            painter = painterResource(Res.drawable.ic_close),
                                            contentDescription = "Delete bookmark",
                                            tint = fluent.textSecondary,
                                            modifier = Modifier.size(16.dp)
                                        )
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
